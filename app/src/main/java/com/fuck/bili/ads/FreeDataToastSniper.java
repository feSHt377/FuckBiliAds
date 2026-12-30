package com.fuck.bili.ads;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import com.fuck.bili.ads.core.Host;
import com.fuck.bili.ads.core.NativeHooks;
import com.fuck.bili.ads.core.Reflect;
import com.fuck.bili.ads.ui.FbaLog;
import com.fuck.bili.ads.ui.FbaPrefs;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Collections;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Blocks the cellular-data prompts and free-data guide card shown while
 * playing.
 *
 * <p>Bilibili 9.26 moved the normal video player to theseus2. The old hook
 * only matched the theseus1 {@code NetworkShowToastService}; the new
 * {@code ...theseus2...NetworkShowToastService} is matched here by shape:
 * its suspend show methods return Kotlin {@code Unit}, and its guide trigger
 * is the only zero-argument void method. Suppressing those before any
 * {@code PlayerToastService} call keeps both the short data-usage toast and
 * the eight-second free-data guide card out of the player.
 *
 * <p>The new Compose "network limited" layer (non-WiFi / data usage panel)
 * asks the player to pause until the user taps Continue. When the layer is
 * about to be shown, its Continue callback is invoked on the main thread so
 * playback continues without putting the panel on screen. Legacy
 * {@code PlayerNetworkService} data-usage toasts are suppressed as well.
 */
public class FreeDataToastSniper {
    private static final String TAG = "[NETWORK]";

    private static final String THESEUS2_TOAST_SERVICE =
            "com.bilibili.ship.theseus2.united.player.mediaplay.network.NetworkShowToastService";
    private static final String THESEUS1_TOAST_SERVICE =
            "com.bilibili.ship.theseus.united.player.mediaplay.network.NetworkShowToastService";
    private static final String PLAYER_NETWORK_SERVICE =
            "com.bilibili.playerbizcommon.features.network.PlayerNetworkService";
    private static final String THESEUS2_LIMIT_SERVICE =
            "com.bilibili.ship.theseus2.united.player.mediaplay.network.PlayerNetworkLimitService";
    private static final String THESEUS1_LIMIT_SERVICE =
            "com.bilibili.ship.theseus.united.player.mediaplay.network.PlayerNetworkLimitService";

    private static final Set<Method> HOOKED =
            Collections.newSetFromMap(new ConcurrentHashMap<Method, Boolean>());
    private static final AtomicBoolean sBlockedLogged = new AtomicBoolean(false);
    private static final AtomicBoolean sAutoSkipLogged = new AtomicBoolean(false);
    private static final Object AUTO_LOCK = new Object();

    private static volatile Handler sMainHandler;
    private static volatile Object sLastAutoState;
    private static volatile long sLastAutoAt;

    private FreeDataToastSniper() {
    }

    /** Installed from onPackageLoaded so the hooks exist before a video opens. */
    public static void hookEarly(ClassLoader classLoader) {
        if (Host.isHd()) {
            return;
        }
        installToastServiceByName(classLoader, THESEUS2_TOAST_SERVICE, "v2");
        installToastServiceByName(classLoader, THESEUS1_TOAST_SERVICE, "v1");
        installLegacyPlayerToast(classLoader);
        installNetworkLimit(classLoader, THESEUS2_LIMIT_SERVICE);
        installNetworkLimit(classLoader, THESEUS1_LIMIT_SERVICE);
    }

    public static void hook(ClassLoader classLoader, DexKitHelper helper) {
        try {
            if (Host.isHd()) {
                installHd(classLoader);
                return;
            }
            hookEarly(classLoader);

            // Legacy fallback for hosts whose network toast service is obfuscated.
            final Object unitInstance = unitInstance(classLoader);
            if (unitInstance == null) {
                return;
            }
            Class<?> service = Reflect.findClassIfExists(
                    helper.NETWORK_SHOW_TOAST_SERVICE_CLASS_NAME, classLoader);
            if (service == null) {
                FbaLog.d(TAG + " 旧版网络提示服务不存在: "
                        + helper.NETWORK_SHOW_TOAST_SERVICE_CLASS_NAME);
                return;
            }
            Method method = NativeHooks.method(service,
                    helper.NETWORK_SHOW_TOAST_SERVICE_METHOD_NAME,
                    Reflect.findClass("kotlin.coroutines.jvm.internal.ContinuationImpl", classLoader));
            if (HOOKED.add(method)) {
                method.setAccessible(true);
                NativeHooks.hook("FreeDataToastSniper.legacy",
                        method, chain -> {
                            if (!FbaPrefs.blockPlay()) {
                                return chain.proceed();
                            }
                            logBlocked();
                            return unitInstance;
                        });
                FbaLog.i(TAG + " 旧版免流提示拦截已安装: " + service.getName()
                        + "#" + method.getName());
            }
        } catch (Throwable t) {
            FbaLog.w(TAG + " 网络提示 Hook 注册失败: " + t);
        }
    }

    private static void installHd(ClassLoader classLoader) {
        try {
            Class<?> type = Reflect.findClassIfExists(THESEUS1_TOAST_SERVICE, classLoader);
            if (type == null) {
                FbaLog.w(TAG + " HD 网络提示服务不存在");
                return;
            }
            final Object unit = unitInstance(classLoader);
            int count = 0;
            for (Method method : type.getDeclaredMethods()) {
                // HD: showCellularToast(String, boolean, Continuation).
                if (Modifier.isStatic(method.getModifiers())) {
                    continue;
                }
                Class<?>[] params = method.getParameterTypes();
                if (params.length == 3
                        && params[0] == String.class
                        && params[1] == boolean.class) {
                    count++;
                    if (HOOKED.add(method)) {
                        method.setAccessible(true);
                        NativeHooks.hook("FreeDataToastSniper.HD", method, chain -> {
                            if (!FbaPrefs.blockPlay()) {
                                return chain.proceed();
                            }
                            logBlocked();
                            return unit;
                        });
                    }
                }
            }
            FbaLog.i("[HD] 免流提示拦截方法=" + count);
        } catch (Throwable t) {
            FbaLog.w(TAG + " HD 网络提示 Hook 注册失败: " + t);
        }
    }

    private static void installToastServiceByName(
            ClassLoader classLoader, String className, String label) {
        try {
            Class<?> type = Reflect.findClassIfExists(className, classLoader);
            if (type == null) {
                FbaLog.d(TAG + " 网络提示服务尚未加载: " + className);
                return;
            }
            int matched = installToastService(type, classLoader, label);
            if (matched > 0) {
                FbaLog.i(TAG + " 网络提示拦截已安装(" + label + "): "
                        + className + " 方法数=" + matched);
            } else {
                FbaLog.w(TAG + " 网络提示服务结构未匹配(" + label + "): " + className);
            }
        } catch (Throwable t) {
            FbaLog.d(TAG + " 网络提示服务不可用: " + className + " " + t);
        }
    }

    /** Hooks the guide trigger and every suspend show method of a toast service. */
    static int installToastService(Class<?> type, ClassLoader classLoader, String label) {
        final Object unit = unitInstance(classLoader);
        int matched = 0;
        for (Method method : type.getDeclaredMethods()) {
            if (isGuideTriggerMethod(method)) {
                matched++;
                if (HOOKED.add(method)) {
                    method.setAccessible(true);
                    NativeHooks.hook("FreeDataToastSniper." + label + "." + method.getName(),
                            method, chain -> {
                                if (!FbaPrefs.blockPlay()) {
                                    return chain.proceed();
                                }
                                logBlocked();
                                return null;
                            });
                }
            } else if (isToastSuspendMethod(method)) {
                matched++;
                if (HOOKED.add(method)) {
                    if (unit == null) {
                        FbaLog.w(TAG + " kotlin.Unit 不可用，跳过 " + method);
                        continue;
                    }
                    method.setAccessible(true);
                    NativeHooks.hook("FreeDataToastSniper." + label + "." + method.getName(),
                            method, chain -> {
                                if (!FbaPrefs.blockPlay()) {
                                    return chain.proceed();
                                }
                                logBlocked();
                                return unit;
                            });
                }
            }
        }
        return matched;
    }

    static boolean isGuideTriggerMethod(Method method) {
        if (method == null || Modifier.isStatic(method.getModifiers())
                || method.isSynthetic() || method.isBridge()) {
            return false;
        }
        return method.getReturnType() == void.class && method.getParameterCount() == 0;
    }

    static boolean isToastSuspendMethod(Method method) {
        if (method == null || Modifier.isStatic(method.getModifiers())
                || method.isSynthetic() || method.isBridge()) {
            return false;
        }
        if (method.getReturnType() != Object.class) {
            return false;
        }
        for (Class<?> param : method.getParameterTypes()) {
            if (isContinuation(param)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isContinuation(Class<?> type) {
        if (type == null) {
            return false;
        }
        String name = type.getName();
        return name.endsWith("Continuation") || name.endsWith("ContinuationImpl");
    }

    private static void installLegacyPlayerToast(ClassLoader classLoader) {
        try {
            Class<?> type = Reflect.findClassIfExists(PLAYER_NETWORK_SERVICE, classLoader);
            if (type == null) {
                return;
            }
            int count = 0;
            for (Method method : type.getDeclaredMethods()) {
                if (!isLegacyToastMethod(method)) {
                    continue;
                }
                count++;
                if (HOOKED.add(method)) {
                    method.setAccessible(true);
                    NativeHooks.hook("FreeDataToastSniper.legacyPlayer", method, chain -> {
                        if (!FbaPrefs.blockPlay()) {
                            return chain.proceed();
                        }
                        logBlocked();
                        return null;
                    });
                }
            }
            if (count > 0) {
                FbaLog.i(TAG + " 旧播放器流量提示拦截方法=" + count);
            }
        } catch (Throwable t) {
            FbaLog.d(TAG + " 旧播放器网络提示不可用: " + t);
        }
    }

    static boolean isLegacyToastMethod(Method method) {
        if (method == null || Modifier.isStatic(method.getModifiers())
                || method.isSynthetic() || method.isBridge()) {
            return false;
        }
        Class<?>[] params = method.getParameterTypes();
        return method.getReturnType() == void.class
                && params.length == 3
                && params[0] == String.class
                && params[1] == boolean.class
                && params[2] == boolean.class;
    }

    /**
     * Hooks the state update of the new network-limited Compose layer. The
     * update method is the only void method taking the state object, and a
     * zero-argument getter for that state confirms the structural match.
     */
    private static void installNetworkLimit(ClassLoader classLoader, String className) {
        try {
            Class<?> type = Reflect.findClassIfExists(className, classLoader);
            if (type == null) {
                return;
            }
            Method update = null;
            Method clear = null;
            for (Method method : type.getDeclaredMethods()) {
                if (Modifier.isStatic(method.getModifiers()) || method.isSynthetic()
                        || method.isBridge() || method.getReturnType() != void.class
                        || method.getParameterCount() != 1) {
                    continue;
                }
                Class<?> stateType = method.getParameterTypes()[0];
                if (stateType.isPrimitive()) {
                    continue;
                }
                for (Method getter : type.getDeclaredMethods()) {
                    if (!Modifier.isStatic(getter.getModifiers())
                            && getter.getParameterCount() == 0
                            && getter.getReturnType() == stateType) {
                        update = method;
                        break;
                    }
                }
                if (update != null) {
                    break;
                }
            }
            for (Method method : type.getDeclaredMethods()) {
                if (!Modifier.isStatic(method.getModifiers()) && !method.isSynthetic()
                        && !method.isBridge() && method.getReturnType() == void.class
                        && method.getParameterCount() == 0) {
                    clear = method;
                    break;
                }
            }
            if (update == null) {
                FbaLog.d(TAG + " 网络限制状态更新方法未匹配: " + className);
                return;
            }
            if (!HOOKED.add(update)) {
                return;
            }
            final String owner = "FreeDataToastSniper.networkLimit." + type.getSimpleName();
            final Method clearMethod = clear;
            update.setAccessible(true);
            if (clearMethod != null) {
                clearMethod.setAccessible(true);
            }
            NativeHooks.hook(owner, update, chain -> {
                Object result = chain.proceed();
                if (!FbaPrefs.blockPlay()) {
                    return result;
                }
                try {
                    Object service = chain.getThisObject();
                    Object state = chain.getArg(0);
                    if (service != null && state != null
                            && findContinueCallback(state) != null) {
                        scheduleAutoContinue(state, service, clearMethod);
                    }
                } catch (Throwable t) {
                    FbaLog.d(TAG + " 网络限制自动继续调度失败: " + t);
                }
                return result;
            });
            FbaLog.i(TAG + " 网络限制浮层自动继续已安装: " + className);
        } catch (Throwable t) {
            FbaLog.d(TAG + " 网络限制 Hook 不可用: " + className + " " + t);
        }
    }

    private static void scheduleAutoContinue(
            final Object state, final Object service, final Method clearMethod) {
        synchronized (AUTO_LOCK) {
            long now = SystemClock.uptimeMillis();
            if (sLastAutoState == state || now - sLastAutoAt < 1000L) {
                return;
            }
            sLastAutoState = state;
            sLastAutoAt = now;
        }
        Handler handler = mainHandler();
        for (long delay : new long[]{50L, 350L, 900L}) {
            handler.postDelayed(() -> runAutoContinue(state, service, clearMethod), delay);
        }
    }

    private static void runAutoContinue(Object state, Object service, Method clearMethod) {
        if (!FbaPrefs.blockPlay()) {
            return;
        }
        Field field = findContinueCallbackField(state);
        if (field == null) {
            return;
        }
        Object callback;
        try {
            callback = field.get(state);
        } catch (Throwable t) {
            return;
        }
        if (callback == null) {
            return;
        }
        try {
            try {
                Method invoke = callback.getClass().getMethod("invoke", Object.class);
                invoke.setAccessible(true);
                // false = continue this time without flipping the host's
                // "always auto play on cellular" preference.
                invoke.invoke(callback, Boolean.FALSE);
            } finally {
                // Clear the layer active flag even if the callback's own job
                // was already cancelled between updates, so the panel cannot
                // linger.
                if (clearMethod != null) {
                    try {
                        clearMethod.invoke(service);
                    } catch (Throwable ignored) {
                        // best effort
                    }
                }
            }
            if (sAutoSkipLogged.compareAndSet(false, true)) {
                FbaLog.i(TAG + " 非WiFi流量消耗提醒已自动跳过并继续播放");
            } else {
                FbaLog.d(TAG + " 非WiFi流量提醒自动继续回调已执行");
            }
        } catch (Throwable t) {
            FbaLog.d(TAG + " 网络限制自动继续回调失败: " + t);
        }
    }

    private static Object findContinueCallback(Object state) {
        Field field = findContinueCallbackField(state);
        if (field == null) {
            return null;
        }
        try {
            return field.get(state);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Field findContinueCallbackField(Object state) {
        if (state == null) {
            return null;
        }
        for (Field field : state.getClass().getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers())) {
                continue;
            }
            String typeName = field.getType().getName();
            if (typeName.equals("kotlin.jvm.functions.Function1")
                    || typeName.endsWith(".Function1")) {
                field.setAccessible(true);
                return field;
            }
        }
        return null;
    }

    private static Handler mainHandler() {
        Handler handler = sMainHandler;
        if (handler == null) {
            synchronized (AUTO_LOCK) {
                handler = sMainHandler;
                if (handler == null) {
                    handler = new Handler(Looper.getMainLooper());
                    sMainHandler = handler;
                }
            }
        }
        return handler;
    }

    private static Object unitInstance(ClassLoader classLoader) {
        try {
            Class<?> unitClass = Reflect.findClass("kotlin.Unit", classLoader);
            return Reflect.getStaticObjectField(unitClass, "INSTANCE");
        } catch (Throwable t) {
            return null;
        }
    }

    private static void logBlocked() {
        if (sBlockedLogged.compareAndSet(false, true)) {
            FbaLog.i(TAG + " 已拦截流量消耗 / 免流引导浮窗与提示");
        } else {
            FbaLog.d(TAG + " 流量消耗提示已拦截");
        }
    }
}
