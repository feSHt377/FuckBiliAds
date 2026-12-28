package com.fuck.bili.ads.story;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;

import com.fuck.bili.ads.DexKitHelper;
import com.fuck.bili.ads.core.NativeHooks;
import com.fuck.bili.ads.core.Reflect;
import com.fuck.bili.ads.ui.FbaLog;
import com.fuck.bili.ads.ui.FbaPrefs;
import com.fuck.bili.ads.ui.FbaRuntime;

import java.lang.ref.WeakReference;
import java.lang.reflect.Constructor;
import java.lang.reflect.Executable;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Story (small video) ad and content-type filter for the 9.26 Compose player.
 *
 * <p>The new player is backed by {@code com.bilibili.story.feed.FeedScope}; every
 * refresh / append / prepend funnels its {@code List<StoryItem>} through one
 * suspend method which updates the feed state flow. We locate that method by
 * shape (first parameter List, last parameter Continuation, PreloadReason in
 * between) instead of its obfuscated name. Filtering its list argument keeps
 * Story ads and user-disabled content types out of the Compose pager before
 * any page is composed.
 *
 * <p>The legacy {@code StoryPagerPlayer} hooks in {@link StoryAdFilter} remain
 * installed for older players. The host class name used for the early pass is
 * readable; the DexKit fallback finds the class by its "Items must belong to
 * feed " validation message.
 */
public final class StoryComposeFilter {

    private static final String TAG = "story(compose)";
    /** Readable host class name; validated structurally before hooking. */
    private static final String FEED_SCOPE_CLASS = "com.bilibili.story.feed.FeedScope";
    /** Unique validation string referenced by FeedScope.B(List). */
    static final String FEED_SCOPE_MARKER = "Items must belong to feed ";
    /** Readable Compose pager driver used to advance past an ad that slipped through. */
    private static final String SWIPE_DRIVER_CLASS = "com.bilibili.story.page.content.FeedSwipeDriver";
    private static final String STORY_CMP_ACTIVITY = "kntr.common.compose.launcher.StoryVideoCmpActivity";
    private static final long SKIP_INTERVAL_MS = 350L;

    private static final Set<Executable> HOOKED =
            Collections.newSetFromMap(new ConcurrentHashMap<Executable, Boolean>());
    private static final Map<Class<?>, Field[]> STRING_FIELDS =
            new ConcurrentHashMap<Class<?>, Field[]>();
    private static final Field[] NO_FIELDS = new Field[0];
    private static volatile long lastLogAt;
    private static volatile List<Object> sLastItems = Collections.emptyList();
    private static volatile WeakReference<Object> sSwipeDriver;
    private static volatile Method sNextPageMethod;
    private static volatile Field sPagerStateField;
    private static volatile Method sGetCurrentPageMethod;
    private static volatile Method sIsScrollInProgressMethod;
    private static volatile Handler sSkipHandler;
    private static boolean sSkipLoopStarted;
    private static long sLastSkipAt;
    private static Object sLastSkipItem;
    private static int sSkipAttempts;

    private static final Runnable SKIP_TICK = new Runnable() {
        @Override
        public void run() {
            try {
                skipTick();
            } catch (Throwable ignored) {
                // never disturb host playback
            }
            Handler handler = sSkipHandler;
            if (handler != null) {
                handler.postDelayed(this, SKIP_INTERVAL_MS);
            }
        }
    };

    private StoryComposeFilter() {
    }

    public static void hook(ClassLoader classLoader) {
        try {
            Class<?> scope = Reflect.findClassIfExists(FEED_SCOPE_CLASS, classLoader);
            if (scope == null) {
                FbaLog.d(TAG + ": FeedScope 尚未出现，等待 DexKit 特征兜底");
                return;
            }
            if (install(scope)) {
                FbaLog.i(TAG + ": 新小视频过滤已安装: " + scope.getName());
            } else {
                FbaLog.d(TAG + ": FeedScope 结构不匹配，跳过");
            }
            installSwipeDriver(classLoader);
        } catch (Throwable t) {
            FbaLog.w(TAG + ": early install failed: " + t);
        }
    }

    /** DexKit fallback: classes whose method mentions "Items must belong to feed ". */
    public static void hookFromDexKit(ClassLoader classLoader, DexKitHelper helper) {
        String candidates = helper.STORY_FEED_SCOPE_CLASSES;
        if (candidates == null || candidates.isEmpty()) {
            return;
        }
        for (String className : candidates.split(",")) {
            if (className.isEmpty()) {
                continue;
            }
            try {
                Class<?> type = Reflect.findClass(className, classLoader);
                if (install(type)) {
                    FbaLog.i(TAG + ": 新小视频过滤已安装(特征匹配): " + className);
                }
            } catch (Throwable t) {
                FbaLog.d(TAG + ": FeedScope 候选不可用: " + className + " " + t);
            }
        }
        installSwipeDriver(classLoader);
    }

    static boolean install(Class<?> scope) {
        boolean installed = false;
        // All feed mutations funnel through static FeedScope.A(...):
        // replaceItems(s), appendItems(b), prependItems(k), insertItems(g) and
        // focus(f) call it directly (only s used to be hooked, so the seeded
        // PGC route card and StorySpaceAdService ad insertions bypassed us).
        Method bridge = findBridgeMethod(scope);
        if (bridge != null) {
            installed |= hookUpdate(bridge, 1, 2, "FeedScopeBridge");
        }
        Method update = findUpdateMethod(scope);
        if (update != null) {
            installed |= hookUpdate(update, 0, 1, "FeedScopeUpdate");
        }
        return installed;
    }

    private static boolean hookUpdate(Executable method, int listArg, int indexArg, String owner) {
        if (!HOOKED.add(method)) {
            return true;
        }
        try {
            method.setAccessible(true);
            NativeHooks.hook("StoryComposeFilter." + owner, method, chain -> {
                Object first = chain.getArg(listArg);
                if (!(first instanceof List)) {
                    return chain.proceed();
                }
                List<?> source = (List<?>) first;
                if (source.isEmpty()) {
                    return chain.proceed();
                }
                if (!FbaPrefs.storyFilter()) {
                    sLastItems = Collections.unmodifiableList(new ArrayList<Object>(source));
                    return chain.proceed();
                }
                int mask = FbaPrefs.storyContentMask();
                Object rawIndex = chain.getArg(indexArg);
                int index = rawIndex instanceof Number ? ((Number) rawIndex).intValue() : -1;
                List<Object> kept = new ArrayList<>(source.size());
                Map<String, Integer> removed = new LinkedHashMap<>();
                int removedBefore = 0;
                int removedAd = 0;
                for (int i = 0; i < source.size(); i++) {
                    Object item = source.get(i);
                    String reason = removalReason(item, mask);
                    if (reason != null) {
                        if ("广告".equals(reason)) {
                            removedAd++;
                        }
                        removed.merge(reason, 1, Integer::sum);
                        if (index >= 0 && i < index) {
                            removedBefore++;
                        }
                    } else {
                        kept.add(item);
                    }
                }
                if (removed.isEmpty()) {
                    sLastItems = Collections.unmodifiableList(new ArrayList<Object>(source));
                    return chain.proceed();
                }
                sLastItems = Collections.unmodifiableList(new ArrayList<>(kept));
                Object[] args = chain.getArgs().toArray();
                args[listArg] = kept;
                if (index >= 0) {
                    int newIndex = Math.max(0, index - removedBefore);
                    if (!kept.isEmpty()) {
                        newIndex = Math.min(newIndex, kept.size() - 1);
                    }
                    args[indexArg] = newIndex;
                }
                int total = 0;
                StringBuilder detail = new StringBuilder();
                for (Map.Entry<String, Integer> entry : removed.entrySet()) {
                    total += entry.getValue();
                    if (detail.length() > 0) {
                        detail.append("，");
                    }
                    detail.append(entry.getKey()).append(" *").append(entry.getValue());
                }
                long now = System.currentTimeMillis();
                if (now - lastLogAt > 800L) {
                    lastLogAt = now;
                    FbaLog.i(TAG + ": 剔除 " + total + " 条（" + detail + "）");
                }
                if (removedAd > 0) {
                    FbaLog.d(TAG + ": removed " + removedAd + " ad item(s) from feed batch");
                }
                return chain.proceed(args);
            });
            return true;
        } catch (Throwable t) {
            HOOKED.remove(method);
            FbaLog.w(TAG + ": hook " + owner + " failed: " + t);
            return false;
        }
    }

    /**
     * Matches the static default-parameter bridge:
     * {@code static void A(FeedScope, List, int, PreloadReason, ...)}.
     */
    static Method findBridgeMethod(Class<?> scope) {
        if (scope == null) {
            return null;
        }
        for (Method method : scope.getDeclaredMethods()) {
            if (!Modifier.isStatic(method.getModifiers()) || method.getReturnType() != void.class) {
                continue;
            }
            Class<?>[] params = method.getParameterTypes();
            if (params.length < 12 || params[0] != scope || params[1] != List.class
                    || params[2] != int.class) {
                continue;
            }
            boolean hasPreloadReason = false;
            for (Class<?> type : params) {
                if (type.getName().endsWith("PreloadReason")) {
                    hasPreloadReason = true;
                    break;
                }
            }
            if (hasPreloadReason) {
                return method;
            }
        }
        return null;
    }

    /**
     * Matches the single suspend state-update method on FeedScope:
     * {@code (List, Integer, boolean, PreloadReason, ..., Continuation) -> Object}.
     */
    static Method findUpdateMethod(Class<?> scope) {
        if (scope == null) {
            return null;
        }
        for (Method method : scope.getDeclaredMethods()) {
            if (Modifier.isStatic(method.getModifiers()) || method.getReturnType() != Object.class) {
                continue;
            }
            Class<?>[] params = method.getParameterTypes();
            if (params.length < 12 || params[0] != List.class) {
                continue;
            }
            if (!params[params.length - 1].getName().endsWith("Continuation")) {
                continue;
            }
            boolean hasPreloadReason = false;
            for (Class<?> type : params) {
                if (type.getName().endsWith("PreloadReason")) {
                    hasPreloadReason = true;
                    break;
                }
            }
            if (hasPreloadReason) {
                return method;
            }
        }
        return null;
    }

    /**
     * Captures FeedSwipeDriver and binds its "move by N pages" method so we can
     * advance past a newly inserted ad that bypassed the list filter. Matched
     * by readable class name and method shapes: boolean(int) and void(float).
     */
    private static void installSwipeDriver(ClassLoader classLoader) {
        try {
            Class<?> driver = Reflect.findClassIfExists(SWIPE_DRIVER_CLASS, classLoader);
            if (driver == null) {
                return;
            }
            for (Constructor<?> constructor : driver.getDeclaredConstructors()) {
                Class<?>[] params = constructor.getParameterTypes();
                if (params.length == 2
                        && params[0].getName().endsWith("PagerState")
                        && params[1].getName().endsWith("CoroutineScope")
                        && HOOKED.add(constructor)) {
                    constructor.setAccessible(true);
                    NativeHooks.hook("StoryComposeFilter.SwipeDriverCtor", constructor, chain -> {
                        Object result = chain.proceed();
                        try {
                            Object self = chain.getThisObject();
                            if (self == null && result != null && driver.isInstance(result)) {
                                self = result;
                            }
                            captureSwipeDriver(self);
                        } catch (Throwable ignored) {
                            // best effort: method hooks below also capture the driver
                        }
                        return result;
                    });
                }
            }
            for (Method method : driver.getDeclaredMethods()) {
                if (Modifier.isStatic(method.getModifiers()) || method.getParameterCount() != 1) {
                    continue;
                }
                Class<?>[] params = method.getParameterTypes();
                if (method.getReturnType() == boolean.class && params[0] == int.class) {
                    sNextPageMethod = method;
                    if (HOOKED.add(method)) {
                        method.setAccessible(true);
                        NativeHooks.hook("StoryComposeFilter.SwipeDriverPage", method, chain -> {
                            try {
                                captureSwipeDriver(chain.getThisObject());
                            } catch (Throwable ignored) {
                            }
                            return chain.proceed();
                        });
                    }
                } else if (method.getReturnType() == void.class && params[0] == float.class) {
                    if (HOOKED.add(method)) {
                        method.setAccessible(true);
                        NativeHooks.hook("StoryComposeFilter.SwipeDriverDrag", method, chain -> {
                            try {
                                captureSwipeDriver(chain.getThisObject());
                            } catch (Throwable ignored) {
                            }
                            return chain.proceed();
                        });
                    }
                }
            }
            if (sNextPageMethod != null) {
                FbaLog.i(TAG + ": 新小视频跳过已绑定: " + driver.getName());
            }
        } catch (Throwable t) {
            FbaLog.d(TAG + ": SwipeDriver hook failed: " + t);
        }
    }

    private static void captureSwipeDriver(Object driver) {
        if (driver == null) {
            return;
        }
        sSwipeDriver = new WeakReference<>(driver);
        if (sPagerStateField == null) {
            for (Field field : driver.getClass().getDeclaredFields()) {
                if (field.getType().getName().endsWith("PagerState")) {
                    try {
                        field.setAccessible(true);
                        sPagerStateField = field;
                        sGetCurrentPageMethod = field.getType().getMethod("getCurrentPage");
                        sIsScrollInProgressMethod = field.getType().getMethod("isScrollInProgress");
                    } catch (Throwable ignored) {
                        sPagerStateField = null;
                        sGetCurrentPageMethod = null;
                        sIsScrollInProgressMethod = null;
                    }
                    break;
                }
            }
        }
        ensureSkipLoop();
    }

    private static void ensureSkipLoop() {
        synchronized (StoryComposeFilter.class) {
            if (sSkipLoopStarted) {
                return;
            }
            sSkipLoopStarted = true;
        }
        try {
            sSkipHandler = new Handler(Looper.getMainLooper());
            sSkipHandler.postDelayed(SKIP_TICK, 600L);
        } catch (Throwable t) {
            sSkipHandler = null;
        }
    }

    /**
     * Story skip fallback: only acts while the new Compose story activity is
     * on top, the current page item is still classified as an ad, and the user
     * enabled the auto-skip preference. Normal feeds have all ads filtered by
     * the FeedScope hook, so this only fires for items that slipped in later.
     */
    private static void skipTick() throws Throwable {
        if (!FbaPrefs.storySkip()) {
            return;
        }
        Object driver = sSwipeDriver != null ? sSwipeDriver.get() : null;
        if (driver == null || sNextPageMethod == null
                || sPagerStateField == null || sGetCurrentPageMethod == null) {
            return;
        }
        Activity activity = FbaRuntime.topActivity();
        if (activity == null) {
            return;
        }
        String activityName = activity.getClass().getName();
        if (!STORY_CMP_ACTIVITY.equals(activityName) && !activityName.contains("StoryVideoCmpActivity")) {
            return;
        }
        List<Object> items = sLastItems;
        if (items.isEmpty()) {
            return;
        }
        Object pager = sPagerStateField.get(driver);
        if (pager == null) {
            return;
        }
        if (sIsScrollInProgressMethod != null) {
            Object scrolling = sIsScrollInProgressMethod.invoke(pager);
            if (Boolean.TRUE.equals(scrolling)) {
                return;
            }
        }
        Object pageValue = sGetCurrentPageMethod.invoke(pager);
        if (!(pageValue instanceof Integer)) {
            return;
        }
        int page = (Integer) pageValue;
        if (page < 0 || page >= items.size()) {
            return;
        }
        Object item = items.get(page);
        if (!isAdItem(item)) {
            if (sLastSkipItem != null) {
                sLastSkipItem = null;
                sSkipAttempts = 0;
            }
            return;
        }
        long now = System.currentTimeMillis();
        if (now - sLastSkipAt < 700L) {
            return;
        }
        if (sLastSkipItem == item && sSkipAttempts >= 3) {
            return;
        }
        if (sLastSkipItem != item) {
            sLastSkipItem = item;
            sSkipAttempts = 0;
        }
        Object advanced = sNextPageMethod.invoke(driver, 1);
        if (Boolean.TRUE.equals(advanced)) {
            sLastSkipAt = now;
            sSkipAttempts++;
            FbaLog.i(TAG + ": 检测到广告，跳过 index=" + page
                    + "（第 " + sSkipAttempts + " 次）");
            if (FbaPrefs.storyToast()) {
                HostToast.show(activity, StoryAdSniper.TOAST_TEXT);
            }
        }
    }

    /**
     * Returns the removal reason label, or null when the item must be kept.
     * Content-type filtering is delegated to {@link StoryContentFilter} (which
     * understands both old goto and new renamed gotoType fields).
     */
    static String removalReason(Object item, int mask) {
        if (item == null) {
            return null;
        }
        if (isAdItem(item)) {
            return "广告";
        }
        int bit = StoryContentFilter.match(item, mask);
        return bit == 0 ? null : StoryContentFilter.label(bit);
    }

    /**
     * New story items carry the ad payload as a JSON string field
     * (adInfoJson). Detect the feedIsAd marker in any String field so the
     * renamed field does not need to be hard-coded. Old items are checked via
     * StoryAdFilter.isAd for compatibility.
     */
    static boolean isAdItem(Object item) {
        if (item == null) {
            return false;
        }
        if (StoryAdFilter.isAd(item)) {
            return true;
        }
        // 9.26 StoryItem: BusinessKind.AD is produced for every ad gotoType when
        // ad data is present (vertical_ad_av / vertical_ad_live /
        // vertical_ad_picture / vertical_ad_placeholder_rewarded / vertical_iaa_rewarded).
        if ("AD".equals(StoryContentFilter.businessKindOf(item))) {
            return true;
        }
        String text = findAdInfoJson(item);
        return text != null && containsFeedIsAdTrue(text);
    }

    private static String findAdInfoJson(Object item) {
        Field[] fields = STRING_FIELDS.get(item.getClass());
        if (fields == null) {
            List<Field> collected = new ArrayList<>();
            for (Class<?> current = item.getClass();
                 current != null && current != Object.class;
                 current = current.getSuperclass()) {
                for (Field field : current.getDeclaredFields()) {
                    if (Modifier.isStatic(field.getModifiers()) || field.getType() != String.class) {
                        continue;
                    }
                    try {
                        field.setAccessible(true);
                        collected.add(field);
                    } catch (Throwable ignored) {
                        // skip inaccessible fields
                    }
                }
            }
            fields = collected.isEmpty() ? NO_FIELDS : collected.toArray(new Field[0]);
            STRING_FIELDS.put(item.getClass(), fields);
        }
        String fallback = null;
        for (Field field : fields) {
            try {
                Object value = field.get(item);
                if (!(value instanceof String)) {
                    continue;
                }
                String text = (String) value;
                if (text.contains("feedIsAd")) {
                    return text;
                }
                if (fallback == null && text.startsWith("{") && text.length() > 2) {
                    fallback = text;
                }
            } catch (Throwable ignored) {
                // continue scanning other fields
            }
        }
        return fallback;
    }

    static boolean containsFeedIsAdTrue(String json) {
        if (json == null) {
            return false;
        }
        String compact = json.replace(" ", "").replace("\t", "").replace("\n", "").replace("\r", "");
        return compact.contains("\"feedIsAd\":true")
                || compact.contains("\"feedIsAd\":1")
                || compact.contains("\"is_ad\":1")
                || compact.contains("\"isAd\":true");
    }
}
