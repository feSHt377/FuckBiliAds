package com.fuck.bili.ads;

import com.fuck.bili.ads.core.NativeHooks;
import com.fuck.bili.ads.core.Reflect;
import com.fuck.bili.ads.ui.FbaLog;
import com.fuck.bili.ads.ui.FbaPrefs;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Collections;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Suppresses the 9.26 Compose under-player ad card (shown directly below the
 * player, e.g. the "蔚来 ES8" banner).
 *
 * <p>The new detail page delegates under-player ad mounting to an Android
 * service class (theseus2.ugc.ad.AndroidUnderPlayerAdService). Its two
 * obfuscated methods are located without names:
 * <ul>
 *   <li>"should mount" returns boolean, takes (view-state, Function1&lt;VertexContext, VertexUi&gt;);</li>
 *   <li>"mount" returns void, takes (view-state, Function1, Function1,
 *       AdUnderPlayerScrollBehavior, Function0, boolean).</li>
 * </ul>
 * The service class is found through the unique device-decision key
 * {@code cm.under_video_anim_delay_time} read by the mount method. Returning
 * false from the boolean gate and skipping the mount call keeps the ad card
 * from being attached while leaving the normal page layout intact. Legacy
 * under-player hooks (ViewBindings underplayer_container, VideoRelateAdViewFactory)
 * remain in MainHook / BiliAdSniper for older hosts.
 */
public final class UnderPlayerAdSniper {

    private static final String TAG = "[UNDERPLAYER]";
    /** Unique device-decision key read by the new under-player ad mount method. */
    static final String MOUNT_DELAY_KEY = "cm.under_video_anim_delay_time";

    private static final Set<Method> HOOKED =
            Collections.newSetFromMap(new ConcurrentHashMap<Method, Boolean>());
    private static final AtomicBoolean sLogged = new AtomicBoolean(false);

    private UnderPlayerAdSniper() {
    }

    public static void hookFromDexKit(ClassLoader classLoader, DexKitHelper helper) {
        String candidates = helper.UNDERPLAYER_AD_SERVICE_CLASSES;
        if (candidates == null || candidates.isEmpty()) {
            FbaLog.d(TAG + " 无候选类（旧宿主或 DexKit 未命中）");
            return;
        }
        for (String className : candidates.split(",")) {
            if (className.isEmpty()) {
                continue;
            }
            try {
                Class<?> type = Reflect.findClass(className, classLoader);
                if (install(type)) {
                    FbaLog.i(TAG + " 新版视频下方广告拦截已安装: " + className);
                }
            } catch (Throwable t) {
                FbaLog.d(TAG + " 候选类不可用: " + className + " " + t);
            }
        }
    }

    static boolean install(Class<?> type) {
        Method shouldMount = findShouldMountMethod(type);
        Method mount = findMountMethod(type);
        boolean any = false;
        if (shouldMount != null && HOOKED.add(shouldMount)) {
            try {
                NativeHooks.hook("UnderPlayerAdSniper.ShouldMount", shouldMount, chain -> {
                    if (!FbaPrefs.blockPlay()) {
                        return chain.proceed();
                    }
                    logBlocked();
                    return Boolean.FALSE;
                });
                any = true;
            } catch (Throwable t) {
                HOOKED.remove(shouldMount);
                FbaLog.e(TAG + " shouldMount Hook 安装失败", t);
            }
        }
        if (mount != null && HOOKED.add(mount)) {
            try {
                NativeHooks.hook("UnderPlayerAdSniper.Mount", mount, chain -> {
                    if (!FbaPrefs.blockPlay()) {
                        return chain.proceed();
                    }
                    logBlocked();
                    return null;
                });
                any = true;
            } catch (Throwable t) {
                HOOKED.remove(mount);
                FbaLog.e(TAG + " mount Hook 安装失败", t);
            }
        }
        return any;
    }

    /** Matches: boolean h(ViewState, Function1<VertexContext, VertexUi>). */
    static Method findShouldMountMethod(Class<?> type) {
        if (type == null) {
            return null;
        }
        for (Method method : type.getDeclaredMethods()) {
            if (Modifier.isStatic(method.getModifiers()) || method.getReturnType() != boolean.class) {
                continue;
            }
            Class<?>[] params = method.getParameterTypes();
            if (params.length == 2
                    && params[1].getName().endsWith("Function1")) {
                return method;
            }
        }
        return null;
    }

    /** Matches: void mount(ViewState, Function1, Function1, AdUnderPlayerScrollBehavior, Function0, boolean). */
    static Method findMountMethod(Class<?> type) {
        if (type == null) {
            return null;
        }
        for (Method method : type.getDeclaredMethods()) {
            if (Modifier.isStatic(method.getModifiers()) || method.getReturnType() != void.class) {
                continue;
            }
            Class<?>[] params = method.getParameterTypes();
            if (params.length != 6) {
                continue;
            }
            if (!params[1].getName().endsWith("Function1")
                    || !params[2].getName().endsWith("Function1")
                    || !params[4].getName().endsWith("Function0")
                    || params[5] != boolean.class) {
                continue;
            }
            if (params[3].isEnum()
                    && params[3].getName().endsWith("AdUnderPlayerScrollBehavior")) {
                return method;
            }
        }
        return null;
    }

    private static void logBlocked() {
        if (sLogged.compareAndSet(false, true)) {
            FbaLog.i(TAG + " 已拦截新版视频下方广告挂载");
        } else {
            FbaLog.d(TAG + " 新版视频下方广告挂载已拦截");
        }
    }
}
