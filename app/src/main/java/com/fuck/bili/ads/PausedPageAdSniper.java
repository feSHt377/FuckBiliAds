package com.fuck.bili.ads;

import com.fuck.bili.ads.core.NativeHooks;
import com.fuck.bili.ads.core.Reflect;
import com.fuck.bili.ads.ui.FbaLog;
import com.fuck.bili.ads.ui.FbaPrefs;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Collections;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Blocks the new (theseus2) paused-page ad flow used by Bilibili 9.25/9.26.
 *
 * <p>The new player asks a {@code PausedPageAdFlow} implementation for an ad
 * through its suspend {@code request(PausedPageAdRequest, Continuation)}
 * method (and {@code fromViewEndPage} for the view-end pause page). The
 * result is a sealed {@code PausedPageAdResult}: returning its {@code NoAd}
 * variant ends the flow naturally before any countdown overlay or full-screen
 * ad panel is created, so the normal paused page stays usable.
 *
 * <p>Discovery is feature based: the early pass uses the readable host class
 * name and validates the method shapes; the DexKit fallback finds candidate
 * classes by the unique report string {@code paused_page_countdown_show}.
 * The legacy {@code AdPausedPagePanel} / {@code VDPausedPage} hooks remain in
 * {@code MainHook.removeAdUnderPlayer} for older hosts.
 */
public final class PausedPageAdSniper {

    private static final String TAG = "[PAUSE]";
    /** Readable host class name; still validated structurally before hooking. */
    private static final String EARLY_FLOW_CLASS =
            "kntr.app.ad.biz.videodetail.pausedpage.PausedPageAdFlowImpl";
    /** Unique reporting event emitted by PausedPageAdFlowImpl#countdownShown(). */
    static final String COUNTDOWN_REPORT_STRING = "paused_page_countdown_show";

    private static final Set<Method> HOOKED =
            Collections.newSetFromMap(new ConcurrentHashMap<Method, Boolean>());
    private static final AtomicBoolean sLogged = new AtomicBoolean(false);

    private PausedPageAdSniper() {
    }

    /** Installed from onPackageLoaded before the user can open a video. */
    public static void hookEarly(ClassLoader classLoader) {
        try {
            Class<?> flow = Reflect.findClassIfExists(EARLY_FLOW_CLASS, classLoader);
            if (flow == null) {
                FbaLog.d(TAG + " 新版暂停广告 Flow 尚未出现，等待 DexKit 特征兜底");
                return;
            }
            if (install(flow)) {
                FbaLog.i(TAG + " 新版暂停页广告拦截已安装: " + flow.getName());
            } else {
                FbaLog.d(TAG + " 类不符合暂停广告 Flow 结构，跳过: " + flow.getName());
            }
        } catch (Throwable t) {
            FbaLog.w(TAG + " 新版暂停页广告提前安装失败: " + t);
        }
    }

    /** DexKit fallback: candidate classes referencing the countdown report string. */
    public static void hookFromDexKit(ClassLoader classLoader, DexKitHelper helper) {
        String candidates = helper.PAUSE_AD_FLOW_CLASSES;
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
                    FbaLog.i(TAG + " 新版暂停页广告拦截已安装(特征匹配): " + className);
                }
            } catch (Throwable t) {
                FbaLog.d(TAG + " 暂停广告候选类不可用: " + className + " " + t);
            }
        }
    }

    /**
     * Installs hooks when {@code type} has both a suspend request method and a
     * view-end method whose return type carries a {@code NoAd} singleton.
     */
    static boolean install(Class<?> type) {
        Method request = findRequestMethod(type);
        Method fromEnd = findFromViewEndPageMethod(type);
        if (request == null || fromEnd == null) {
            return false;
        }
        final Object noAd = findNoAd(fromEnd.getReturnType());
        if (noAd == null) {
            return false;
        }
        if (HOOKED.add(request)) {
            try {
                NativeHooks.hook("PausedPageAdSniper.Request", request, chain -> {
                    if (!FbaPrefs.blockPlay()) {
                        return chain.proceed();
                    }
                    logBlocked();
                    return noAd;
                });
            } catch (Throwable t) {
                HOOKED.remove(request);
                FbaLog.e(TAG + " request Hook 安装失败", t);
            }
        }
        if (HOOKED.add(fromEnd)) {
            try {
                NativeHooks.hook("PausedPageAdSniper.ViewEndPage", fromEnd, chain -> {
                    if (!FbaPrefs.blockPlay()) {
                        return chain.proceed();
                    }
                    logBlocked();
                    return noAd;
                });
            } catch (Throwable t) {
                HOOKED.remove(fromEnd);
                FbaLog.e(TAG + " fromViewEndPage Hook 安装失败", t);
            }
        }
        return HOOKED.contains(request) && HOOKED.contains(fromEnd);
    }

    /** Matches PausedPageAdFlow#request(PausedPageAdRequest, Continuation): Object. */
    static Method findRequestMethod(Class<?> type) {
        if (type == null) {
            return null;
        }
        for (Method method : type.getDeclaredMethods()) {
            if (Modifier.isStatic(method.getModifiers())) {
                continue;
            }
            if (!"request".equals(method.getName()) || method.getReturnType() != Object.class) {
                continue;
            }
            Class<?>[] params = method.getParameterTypes();
            if (params.length == 2
                    && params[0].getName().endsWith("PausedPageAdRequest")
                    && params[1].getName().endsWith("Continuation")) {
                return method;
            }
        }
        return null;
    }

    /** Matches PausedPageAdFlow#fromViewEndPage(byte[], PausedPagePlayerOrientation). */
    static Method findFromViewEndPageMethod(Class<?> type) {
        if (type == null) {
            return null;
        }
        for (Method method : type.getDeclaredMethods()) {
            if (Modifier.isStatic(method.getModifiers())
                    || Modifier.isAbstract(method.getModifiers())) {
                continue;
            }
            if (!"fromViewEndPage".equals(method.getName())) {
                continue;
            }
            Class<?>[] params = method.getParameterTypes();
            if (params.length == 2
                    && params[0] == byte[].class
                    && params[1].getName().endsWith("PausedPagePlayerOrientation")
                    && method.getReturnType() != void.class) {
                return method;
            }
        }
        return null;
    }

    /**
     * Finds the {@code NoAd} variant nested in the result sealed interface and
     * returns its Kotlin {@code INSTANCE} (or creates it if no singleton).
     */
    static Object findNoAd(Class<?> resultType) {
        if (resultType == null) {
            return null;
        }
        for (Class<?> nested : resultType.getDeclaredClasses()) {
            if (!"NoAd".equals(nested.getSimpleName())) {
                continue;
            }
            try {
                for (Field field : nested.getDeclaredFields()) {
                    if (Modifier.isStatic(field.getModifiers())
                            && field.getType() == nested
                            && "INSTANCE".equals(field.getName())) {
                        field.setAccessible(true);
                        Object value = field.get(null);
                        if (value != null) {
                            return value;
                        }
                    }
                }
            } catch (Throwable ignored) {
                // fall back to reflective construction below
            }
            try {
                Constructor<?> constructor = nested.getDeclaredConstructor();
                constructor.setAccessible(true);
                return constructor.newInstance();
            } catch (Throwable ignored) {
                return null;
            }
        }
        return null;
    }

    private static void logBlocked() {
        if (sLogged.compareAndSet(false, true)) {
            FbaLog.i(TAG + " 已拦截新版暂停页广告（倒计时与广告面板均不再展示）");
        } else {
            FbaLog.d(TAG + " 新版暂停页广告请求已拦截");
        }
    }
}
