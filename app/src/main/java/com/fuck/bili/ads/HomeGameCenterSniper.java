package com.fuck.bili.ads;

import com.fuck.bili.ads.core.NativeHooks;
import com.fuck.bili.ads.core.Reflect;
import com.fuck.bili.ads.ui.FbaLog;
import com.fuck.bili.ads.ui.FbaPrefs;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Removes the game-center entry from the top-right corner of the home page.
 *
 * <p>The host ships two home frames depending on its remote switches:
 * <ul>
 *   <li>KHome (Compose): a suspend lambda maps the tab data list to top-right
 *       icon models. Filtering the list before that mapping removes the icon
 *       without touching the rendering state.</li>
 *   <li>Legacy main frame: a menu provider builds the top-right menu items.
 *       Its {@code List} result is filtered before the caller renders it.</li>
 * </ul>
 *
 * <p>The home top bar is inflated soon after process start, before a full
 * DexKit scan can finish. {@link #hookEarly(ClassLoader)} therefore installs
 * both hooks synchronously using readable (non-obfuscated) host class names
 * and signature matching in {@code onPackageLoaded}. {@link #hook} re-runs the
 * lookup through DexKit results as a fallback in case a future host renames
 * those classes. The preference is checked on every call, so toggling it only
 * needs the host to rebuild its main UI.
 */
public final class HomeGameCenterSniper {

    private static final String TAG = "[HOME]";
    /** Route fragment shared by every game-center top-right entry. */
    private static final String GAME_CENTER_ROUTE = "game_center";
    /** How deep to look for the route in host data objects (menu item -> data). */
    private static final int MAX_DATA_DEPTH = 2;

    /** Readable host names kept by the host's own keep rules. */
    private static final String LEGACY_PROVIDER_CLASS =
            "tv.danmaku.bili.ui.main2.HomeFragmentV2$HomeMenuDataProvider";
    private static final String KHOME_MAPPER_CLASS =
            "tv.danmaku.bili.home.components.topbar.TopRightComponent$initTopRight$1$1";

    /** Methods already hooked, so the early pass and the DexKit fallback never stack hooks. */
    private static final Set<Method> HOOKED =
            Collections.newSetFromMap(new ConcurrentHashMap<Method, Boolean>());
    private static volatile boolean sComposeHooked;
    private static volatile boolean sLegacyHooked;

    private HomeGameCenterSniper() {
    }

    /**
     * Installs the hooks before the host builds its home top bar. Must run on
     * the main process; failures are contained so the rest of the module boots.
     */
    public static void hookEarly(ClassLoader classLoader) {
        boolean legacy = false;
        boolean compose = false;
        try {
            Class<?> provider = Reflect.findClassIfExists(LEGACY_PROVIDER_CLASS, classLoader);
            legacy = provider != null && installLegacy(provider, null);
        } catch (Throwable t) {
            FbaLog.e(TAG + " 旧框架提前挂载失败", t);
        }
        try {
            Class<?> mapper = Reflect.findClassIfExists(KHOME_MAPPER_CLASS, classLoader);
            compose = mapper != null && installCompose(mapper);
        } catch (Throwable t) {
            FbaLog.e(TAG + " KHome 提前挂载失败", t);
        }
        FbaLog.i(TAG + " 提前挂载: 旧框架=" + legacy + " KHome=" + compose);
    }

    /** DexKit fallback; runs once the asynchronous scan has resolved host names. */
    public static void hook(ClassLoader classLoader, DexKitHelper helper) {
        boolean compose = tryDexKitCompose(classLoader, helper);
        boolean legacy = tryDexKitLegacy(classLoader, helper);
        if (!sComposeHooked && !compose) {
            FbaLog.w(TAG + " 未找到可挂载的 KHome 右上角映射类");
        }
        if (!sLegacyHooked && !legacy) {
            FbaLog.w(TAG + " 未找到可挂载的旧首页菜单提供者");
        }
    }

    // ------------------------------------------------------------ KHome path

    private static boolean tryDexKitCompose(ClassLoader classLoader, DexKitHelper helper) {
        if (sComposeHooked) {
            return true;
        }
        String candidates = helper.HOME_GAME_CENTER_MENU_CLASSES;
        if (candidates == null || candidates.isEmpty()) {
            return false;
        }
        for (String className : candidates.split(",")) {
            if (className.isEmpty()) {
                continue;
            }
            try {
                Class<?> type = Reflect.findClass(className, classLoader);
                if (installCompose(type)) {
                    return true;
                }
            } catch (Throwable t) {
                FbaLog.e(TAG + " KHome 候选类加载失败: " + className, t);
            }
        }
        return false;
    }

    private static boolean installCompose(Class<?> type) {
        if (!isSuspendLambda(type)) {
            return false;
        }
        Method invoke = findListInvoke(type);
        if (invoke == null) {
            return false;
        }
        if (!HOOKED.add(invoke)) {
            sComposeHooked = true;
            return true;
        }
        try {
            NativeHooks.hook("首页右上角游戏中心", invoke, chain -> {
                Object first = chain.getArg(0);
                if (!FbaPrefs.homeHideGameCenter() || !(first instanceof List)) {
                    return chain.proceed();
                }
                List<?> source = (List<?>) first;
                List<Object> filtered = withoutGameCenter(source);
                if (filtered.size() == source.size()) {
                    return chain.proceed();
                }
                FbaLog.i(TAG + " 已隐藏右上角游戏中心入口（KHome）");
                Object[] args = chain.getArgs().toArray();
                args[0] = filtered;
                return chain.proceed(args);
            });
            sComposeHooked = true;
            FbaLog.i(TAG + " KHome 右上角过滤已安装: " + type.getName());
            return true;
        } catch (Throwable t) {
            HOOKED.remove(invoke);
            FbaLog.e(TAG + " KHome 过滤安装失败: " + type.getName(), t);
            return false;
        }
    }

    private static boolean isSuspendLambda(Class<?> type) {
        for (Class<?> current = type; current != null && current != Object.class;
             current = current.getSuperclass()) {
            String name = current.getName();
            if ("kotlin.coroutines.jvm.internal.SuspendLambda".equals(name)
                    || name.endsWith(".SuspendLambda")) {
                return true;
            }
        }
        return false;
    }

    /**
     * Kotlin compiles a {@code suspend (List<T>) -> Unit} lambda to
     * {@code invoke(List, Continuation)}. Matching that shape keeps unrelated
     * classes that merely mention the route string out of the hook.
     */
    private static Method findListInvoke(Class<?> type) {
        for (Method method : type.getDeclaredMethods()) {
            if (!"invoke".equals(method.getName()) || Modifier.isStatic(method.getModifiers())) {
                continue;
            }
            Class<?>[] params = method.getParameterTypes();
            if (params.length != 2) {
                continue;
            }
            if (params[0] != List.class && !List.class.isAssignableFrom(params[0])) {
                continue;
            }
            String second = params[1].getName();
            if (second.equals("kotlin.coroutines.Continuation") || second.endsWith(".Continuation")) {
                return method;
            }
        }
        return null;
    }

    // ------------------------------------------------------------ legacy path

    private static boolean tryDexKitLegacy(ClassLoader classLoader, DexKitHelper helper) {
        if (sLegacyHooked) {
            return true;
        }
        String className = helper.HOME_MENU_PROVIDER_CLASS;
        String methodName = helper.HOME_MENU_PROVIDER_METHOD;
        if (className == null || className.isEmpty() || methodName == null || methodName.isEmpty()) {
            return false;
        }
        try {
            Class<?> type = Reflect.findClass(className, classLoader);
            return installLegacy(type, methodName);
        } catch (Throwable t) {
            FbaLog.e(TAG + " 旧首页提供者加载失败: " + className, t);
            return false;
        }
    }

    /**
     * @param methodName obfuscated name resolved by DexKit, or {@code null} to
     *                   match solely by the {@code (Context) -> List} signature.
     */
    private static boolean installLegacy(Class<?> type, String methodName) {
        Method target = null;
        for (Method method : type.getDeclaredMethods()) {
            if (methodName != null && !method.getName().equals(methodName)) {
                continue;
            }
            Class<?>[] params = method.getParameterTypes();
            if (params.length == 1
                    && "android.content.Context".equals(params[0].getName())
                    && List.class.isAssignableFrom(method.getReturnType())) {
                target = method;
                break;
            }
        }
        if (target == null) {
            return false;
        }
        if (!HOOKED.add(target)) {
            sLegacyHooked = true;
            return true;
        }
        try {
            NativeHooks.hook("旧首页右上角菜单", target, chain -> {
                Object result = chain.proceed();
                if (!FbaPrefs.homeHideGameCenter() || !(result instanceof List)) {
                    return result;
                }
                List<?> source = (List<?>) result;
                List<Object> filtered = withoutGameCenter(source);
                if (filtered.size() == source.size()) {
                    return result;
                }
                FbaLog.i(TAG + " 已隐藏右上角游戏中心入口（旧框架）");
                return filtered;
            });
            sLegacyHooked = true;
            FbaLog.i(TAG + " 旧首页右上角过滤已安装: " + type.getName());
            return true;
        } catch (Throwable t) {
            HOOKED.remove(target);
            FbaLog.e(TAG + " 旧首页过滤安装失败: " + type.getName(), t);
            return false;
        }
    }

    // ----------------------------------------------------------- shared filter

    /**
     * Returns a new list without items that point at the game-center route.
     * The source list is never modified in place because the host may still
     * own it as cached menu data.
     */
    static List<Object> withoutGameCenter(List<?> source) {
        List<Object> out = new ArrayList<>(source.size());
        for (Object item : source) {
            if (item == null || !referencesGameCenter(item)) {
                out.add(item);
            }
        }
        return out;
    }

    /**
     * Walks the host item's data fields for the route. Field names are
     * obfuscated, so detection is by string value rather than by field name.
     */
    static boolean referencesGameCenter(Object value) {
        return scansGameCenter(value, 0);
    }

    private static boolean scansGameCenter(Object value, int depth) {
        if (value == null || depth > MAX_DATA_DEPTH) {
            return false;
        }
        if (value instanceof CharSequence) {
            return value.toString().contains(GAME_CENTER_ROUTE);
        }
        Class<?> type = value.getClass();
        if (type.isPrimitive() || type.isArray()) {
            return false;
        }
        for (Class<?> current = type; current != null && current != Object.class;
             current = current.getSuperclass()) {
            for (Field field : current.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers()) || field.isSynthetic()) {
                    continue;
                }
                Class<?> fieldType = field.getType();
                if (fieldType == String.class) {
                    try {
                        field.setAccessible(true);
                        Object fieldValue = field.get(value);
                        if (fieldValue instanceof String
                                && ((String) fieldValue).contains(GAME_CENTER_ROUTE)) {
                            return true;
                        }
                    } catch (Throwable ignored) {
                        // Inaccessible fields are simply skipped.
                    }
                } else if (depth < MAX_DATA_DEPTH && isHostDataClass(fieldType)) {
                    try {
                        field.setAccessible(true);
                        Object fieldValue = field.get(value);
                        if (fieldValue != null && scansGameCenter(fieldValue, depth + 1)) {
                            return true;
                        }
                    } catch (Throwable ignored) {
                        // Inaccessible fields are simply skipped.
                    }
                }
            }
        }
        return false;
    }

    private static boolean isHostDataClass(Class<?> type) {
        if (type.isPrimitive() || type.isArray() || type.isEnum()) {
            return false;
        }
        String name = type.getName();
        return !name.startsWith("java.")
                && !name.startsWith("javax.")
                && !name.startsWith("android.")
                && !name.startsWith("androidx.")
                && !name.startsWith("kotlin.")
                && !name.startsWith("kotlinx.");
    }
}
