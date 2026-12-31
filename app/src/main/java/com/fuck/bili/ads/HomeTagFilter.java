package com.fuck.bili.ads;

import android.os.Handler;
import android.os.Looper;

import com.fuck.bili.ads.core.Host;
import com.fuck.bili.ads.core.NativeHooks;
import com.fuck.bili.ads.core.Reflect;
import com.fuck.bili.ads.settings.HomeTagFilterConfig;
import com.fuck.bili.ads.ui.FbaLog;
import com.fuck.bili.ads.ui.FbaPrefs;

import java.lang.ref.WeakReference;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;

/**
 * Hides home feed cards whose tags match user rules and pulls follow-up pages
 * to replace the removed cards.
 *
 * <p>On Bilibili 9.23 the home feed is a Pegasus ViewModel:
 * {@code PegasusViewModel} keeps a {@code pg02} state whose {@code a} field is
 * the immutable {@code mfg0} feed-state wrapper around
 * {@code List<PegasusHolderData>}. Every refresh / load-more / supplement
 * creates a new {@code mfg0} in the reducer.
 * <ul>
 *   <li>We hook that feed-state constructor before it stores the list. When
 *       cards match, a filtered copy is passed instead; the host's
 *       incremental-update callback is dropped so the adapter collector uses
 *       DiffUtil against the actual filtered list.</li>
 *   <li>The same class is found structurally from {@code PegasusViewModel}:
 *       {@code getState()} returns {@code pg02}, and the field of {@code pg02}
 *       shaped as (List + boolean + two Function1) is {@code mfg0}. No
 *       obfuscated class name is hard-coded.</li>
 *   <li>To refill, we hook the synthetic static load/refresh bridge on
 *       {@code PegasusViewModel} (used by the host's own scroll listener with
 *       {@code PULL_UP}) to remember the ViewModel and request context. After
 *       filtered cards are removed and the current response finished, we
 *       invoke that same bridge in load-more mode, up to
 *       {@link #MAX_REFILL_PAGES} consecutive pages per burst.</li>
 * </ul>
 */
public final class HomeTagFilter {

    private static final String TAG = "[TAG]";
    private static final int MAX_REFILL_PAGES = 3;
    private static final long REFILL_DELAY_MS = 450L;
    private static final long REFILL_RETRY_MS = 300L;
    private static final long REFILL_TIMEOUT_MS = 6000L;
    /** Default-parameter mask matching the host's own PULL_UP call (316). */
    private static final int LOAD_MORE_MASK = 316;

    private static final Object LOCK = new Object();
    private static WeakReference<Object> sViewModel;
    private static Method sLoadMore;
    private static Object sPullUp;
    private static int sWindowType;
    private static int sPageType;
    private static boolean sCapturedRequest;

    private static int sDisplayedCards;
    private static int sPendingRemovals;
    private static int sRefillAttempts;
    private static int sBusyWaits;
    private static boolean sAwaitingResponse;
    private static int sGeneration;

    private static Handler sHandler;
    private static Runnable sRefillRunnable;

    private HomeTagFilter() {
    }

    public static void hookEarly(ClassLoader classLoader) {
        try {
            HomeTagFilterConfig.init(Host.currentApplication());
            Class<?> vmClass = Reflect.findClass(
                    "com.bilibili.pegasus.vm.PegasusViewModel", classLoader);
            Class<?> feedStateClass = findFeedStateClass(vmClass);
            if (feedStateClass == null) {
                throw new NoSuchFieldException("Pegasus feed state (mfg0-shaped) not found");
            }
            Constructor<?> feedCtor = findFeedStateConstructor(feedStateClass);
            if (feedCtor == null) {
                throw new NoSuchMethodException("Pegasus feed state constructor not found");
            }
            feedCtor.setAccessible(true);
            NativeHooks.hook("HomeTagFilter.FeedState", feedCtor, chain -> {
                Object[] args = chain.getArgs().toArray();
                if (args.length == 4 && args[0] instanceof List) {
                    if (filterFeedList(args)) {
                        return chain.proceed(args);
                    }
                }
                return chain.proceed();
            });

            Method trigger = findLoadMoreTrigger(vmClass);
            if (trigger == null) {
                throw new NoSuchMethodException("PegasusViewModel load-more bridge not found");
            }
            Object pullUp = findEnumConstant(trigger.getParameterTypes()[2], "PULL_UP");
            if (pullUp == null) {
                throw new IllegalStateException("PegasusFlush.PULL_UP missing");
            }
            trigger.setAccessible(true);
            synchronized (LOCK) {
                sLoadMore = trigger;
                sPullUp = pullUp;
            }
            NativeHooks.hook("HomeTagFilter.LoadTrigger", trigger, chain -> {
                try {
                    Object vm = chain.getArg(0);
                    synchronized (LOCK) {
                        if (vm != null) {
                            sViewModel = new WeakReference<>(vm);
                        }
                        Object window = chain.getArg(7);
                        Object page = chain.getArg(8);
                        if (window instanceof Integer) {
                            sWindowType = (Integer) window;
                        }
                        if (page instanceof Integer) {
                            sPageType = (Integer) page;
                        }
                        if (window instanceof Integer && page instanceof Integer) {
                            sCapturedRequest = true;
                        }
                    }
                } catch (Throwable ignored) {
                    // capturing context must never break the host's own load call
                }
                return chain.proceed();
            });
            FbaLog.i(TAG + " 首页标签屏蔽已安装: state=" + feedStateClass.getName()
                    + " trigger=" + trigger.getName());
        } catch (Throwable t) {
            FbaLog.e(TAG + " 首页标签屏蔽安装失败", t);
            throw new IllegalStateException("HomeTagFilter hook failed", t);
        }
    }

    // ------------------------------------------------------ structural lookup

    private static Class<?> findFeedStateClass(Class<?> vmClass) {
        Class<?> stateClass = null;
        try {
            Method getState = vmClass.getMethod("getState");
            stateClass = getState.getReturnType();
        } catch (Throwable ignored) {
            // fall back to scanning declared methods below
        }
        if (stateClass == null) {
            for (Method method : vmClass.getDeclaredMethods()) {
                if (method.getParameterTypes().length == 0
                        && method.getReturnType() != void.class
                        && "getState".equals(method.getName())) {
                    stateClass = method.getReturnType();
                    break;
                }
            }
        }
        if (stateClass == null) {
            return null;
        }
        for (Field field : stateClass.getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers())) {
                continue;
            }
            if (isFeedStateShape(field.getType())) {
                return field.getType();
            }
        }
        return null;
    }

    /** mfg0 shape: List field, boolean field and two Function1 callbacks. */
    private static boolean isFeedStateShape(Class<?> type) {
        if (type == null || type.isPrimitive() || type.getName().startsWith("java.")) {
            return false;
        }
        boolean hasList = false;
        boolean hasBoolean = false;
        int functions = 0;
        for (Field field : type.getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers())) {
                continue;
            }
            Class<?> fieldType = field.getType();
            if (List.class.isAssignableFrom(fieldType)) {
                hasList = true;
            } else if (fieldType == boolean.class) {
                hasBoolean = true;
            } else if ("kotlin.jvm.functions.Function1".equals(fieldType.getName())) {
                functions++;
            }
        }
        return hasList && hasBoolean && functions >= 2;
    }

    private static Constructor<?> findFeedStateConstructor(Class<?> type) {
        for (Constructor<?> constructor : type.getDeclaredConstructors()) {
            Class<?>[] params = constructor.getParameterTypes();
            if (params.length == 4
                    && params[0] == List.class
                    && params[1].getName().equals("kotlin.jvm.functions.Function1")
                    && params[2].getName().equals("kotlin.jvm.functions.Function1")
                    && params[3] == boolean.class) {
                return constructor;
            }
        }
        return null;
    }

    /** Static synthetic bridge taking (ViewModel, boolean, PegasusFlush, ..., int, int, Function0, int). */
    private static Method findLoadMoreTrigger(Class<?> vmClass) {
        for (Method method : vmClass.getDeclaredMethods()) {
            if (!Modifier.isStatic(method.getModifiers())) {
                continue;
            }
            Class<?>[] p = method.getParameterTypes();
            if (p.length == 11
                    && p[0] == vmClass
                    && p[1] == boolean.class
                    && p[2].isEnum()
                    && "java.lang.String".equals(p[3].getName())
                    && "java.lang.String".equals(p[4].getName())
                    && "java.lang.String".equals(p[6].getName())
                    && p[7] == int.class
                    && p[8] == int.class
                    && p[9].getName().equals("kotlin.jvm.functions.Function0")
                    && p[10] == int.class) {
                return method;
            }
        }
        return null;
    }

    private static Object findEnumConstant(Class<?> enumType, String name) {
        Object[] constants = enumType.getEnumConstants();
        if (constants == null) {
            return null;
        }
        for (Object constant : constants) {
            if (constant instanceof Enum && name.equals(((Enum<?>) constant).name())) {
                return constant;
            }
        }
        return null;
    }

    // ------------------------------------------------------------ feed filter

    /**
     * Called before the feed-state constructor stores its list. Returns true
     * when constructor arguments must be replaced by the filtered copy.
     */
    private static boolean filterFeedList(Object[] args) {
        List<?> source = (List<?>) args[0];
        HomeTagFilterConfig.Snapshot snapshot;
        try {
            snapshot = HomeTagFilterConfig.load();
        } catch (Throwable t) {
            return false;
        }
        int typeMask = snapshot.typeEnabled ? snapshot.contentMask : 0;
        if (FbaPrefs.blockFeed()) {
            typeMask |= HomeContentFilter.AD;
        } else {
            typeMask &= ~HomeContentFilter.AD;
        }
        if (!snapshot.tagsActive() && typeMask == 0) {
            synchronized (LOCK) {
                resetStateLocked();
            }
            return false;
        }
        List<Object> kept = new ArrayList<>(source.size());
        int removed = 0;
        String summary = "";
        for (Object item : source) {
            if (HomeTagMatcher.isAuxiliaryCard(item)) {
                kept.add(item);
                continue;
            }
            int matchedBit = typeMask != 0 ? HomeContentFilter.match(item, typeMask) : 0;
            String matchedTag = matchedBit == 0
                    ? HomeTagMatcher.firstMatch(item, snapshot) : null;
            if (matchedBit == 0 && matchedTag == null) {
                kept.add(item);
                continue;
            }
            removed++;
            if (removed <= 3) {
                String title = HomeTagMatcher.stringGetter(item, "getTitle");
                if (summary.length() > 0) {
                    summary += "；";
                }
                if (matchedBit != 0) {
                    summary += "类型「" + HomeContentFilter.label(matchedBit) + "」";
                } else {
                    summary += "标签「" + matchedTag + "」";
                }
                if (title != null && !title.trim().isEmpty()) {
                    summary += " ← " + clip(title.trim(), 18);
                }
            }
        }
        int contentCards = HomeTagMatcher.countContentCards(kept);
        boolean footer = HomeTagMatcher.hasLoadingFooter(source);
        boolean schedule = false;
        int timeoutGeneration = -1;
        synchronized (LOCK) {
            boolean responseArrived = sAwaitingResponse && !footer;
            if (responseArrived) {
                int added = Math.max(0, contentCards - sDisplayedCards);
                if (added > 0) {
                    sPendingRemovals = Math.max(0, sPendingRemovals - added);
                }
                sAwaitingResponse = false;
                // Cancel any pending timeout for this generation.
                sGeneration++;
            } else if (!sAwaitingResponse && footer) {
                // The host's own scroll listener started a load-more.
                sAwaitingResponse = true;
                timeoutGeneration = ++sGeneration;
            }
            sDisplayedCards = contentCards;
            if (removed > 0) {
                sPendingRemovals += removed;
            }
            if (sPendingRemovals <= 0) {
                sRefillAttempts = 0;
                sBusyWaits = 0;
            } else if (!sAwaitingResponse) {
                if (sRefillAttempts >= MAX_REFILL_PAGES) {
                    FbaLog.w(TAG + " 已连续补拉 " + sRefillAttempts + " 页，暂停继续补拉");
                    sPendingRemovals = 0;
                    sRefillAttempts = 0;
                    sBusyWaits = 0;
                } else {
                    schedule = true;
                }
            }
        }
        if (removed > 0) {
            FbaLog.i(TAG + " 首页按类型/标签剔除 " + removed + " 条: " + summary);
        }
        if (schedule) {
            scheduleRefill(REFILL_DELAY_MS);
        }
        if (timeoutGeneration >= 0) {
            scheduleResponseTimeout(timeoutGeneration);
        }
        if (removed == 0) {
            return false;
        }
        args[0] = kept;
        // Drop the host's incremental notify callback: its index counts assume
        // the unfiltered list, so let the adapter collector run DiffUtil instead.
        args[1] = null;
        return true;
    }

    private static void resetStateLocked() {
        sDisplayedCards = 0;
        sPendingRemovals = 0;
        sRefillAttempts = 0;
        sBusyWaits = 0;
        sAwaitingResponse = false;
        sGeneration++;
    }

    // ----------------------------------------------------------- feed refill

    private static void scheduleRefill(long delay) {
        synchronized (LOCK) {
            Handler handler = handlerLocked();
            if (handler == null) {
                return;
            }
            if (sRefillRunnable == null) {
                sRefillRunnable = HomeTagFilter::runRefill;
            }
            handler.removeCallbacks(sRefillRunnable);
            handler.postDelayed(sRefillRunnable, delay);
        }
    }

    private static Handler handlerLocked() {
        if (sHandler != null) {
            return sHandler;
        }
        try {
            sHandler = new Handler(Looper.getMainLooper());
        } catch (Throwable ignored) {
            sHandler = null;
        }
        return sHandler;
    }

    private static void runRefill() {
        Object vm;
        int windowType;
        int pageType;
        int attempt;
        int generation;
        synchronized (LOCK) {
            if (!HomeTagFilterConfig.load().active()
                    || sPendingRemovals <= 0
                    || sAwaitingResponse
                    || sLoadMore == null
                    || sPullUp == null) {
                return;
            }
            if (sViewModel == null) {
                return;
            }
            vm = sViewModel.get();
            if (vm == null) {
                return;
            }
            if (isBusy(vm)) {
                if (++sBusyWaits > 12) {
                    FbaLog.w(TAG + " 宿主持续忙碌，暂停本次补拉");
                    sBusyWaits = 0;
                    sPendingRemovals = 0;
                    sRefillAttempts = 0;
                    return;
                }
                scheduleRefill(REFILL_RETRY_MS);
                return;
            }
            sBusyWaits = 0;
            if (!sCapturedRequest) {
                return;
            }
            windowType = sWindowType;
            pageType = sPageType;
            sRefillAttempts++;
            attempt = sRefillAttempts;
            sAwaitingResponse = true;
            generation = ++sGeneration;
        }
        try {
            Object[] call = new Object[]{
                    vm, Boolean.FALSE, sPullUp, null, null, null, null,
                    windowType, pageType, null, LOAD_MORE_MASK
            };
            sLoadMore.invoke(null, call);
            FbaLog.d(TAG + " 补拉首页视频（第 " + attempt + " 页）");
        } catch (Throwable t) {
            synchronized (LOCK) {
                sAwaitingResponse = false;
                sRefillAttempts = Math.max(0, sRefillAttempts - 1);
            }
            FbaLog.w(TAG + " 补拉首页视频失败: " + t);
            return;
        }
        final int expected = generation;
        scheduleResponseTimeout(expected);
    }

    /** Bounds every awaiting-response window, including host-initiated load-more. */
    private static void scheduleResponseTimeout(final int expected) {
        Handler handler;
        synchronized (LOCK) {
            handler = handlerLocked();
        }
        if (handler != null) {
            handler.postDelayed(() -> {
                boolean retry = false;
                synchronized (LOCK) {
                    if (sGeneration == expected && sAwaitingResponse) {
                        sAwaitingResponse = false;
                        sGeneration++;
                        if (sPendingRemovals > 0) {
                            if (sRefillAttempts < MAX_REFILL_PAGES) {
                                retry = true;
                            } else {
                                sPendingRemovals = 0;
                                sRefillAttempts = 0;
                                sBusyWaits = 0;
                            }
                        }
                    }
                }
                if (retry) {
                    scheduleRefill(REFILL_RETRY_MS);
                }
            }, REFILL_TIMEOUT_MS);
        }
    }

    /** True while the host is refreshing or loading more (either boolean state field is set). */
    private static boolean isBusy(Object vm) {
        try {
            Method getState = vm.getClass().getMethod("getState");
            Object state = getState.invoke(vm);
            if (state == null) {
                return false;
            }
            for (Field field : state.getClass().getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers())) {
                    continue;
                }
                if (field.getType() == boolean.class) {
                    field.setAccessible(true);
                    if (field.getBoolean(state)) {
                        return true;
                    }
                }
            }
        } catch (Throwable ignored) {
            // treat unknown state as not busy; host remains protected by timeout
        }
        return false;
    }

    private static String clip(String text, int max) {
        if (text == null) {
            return "";
        }
        String single = text.replace('\n', ' ').replace('\r', ' ').trim();
        return single.length() > max ? single.substring(0, max) + "…" : single;
    }
}
