package com.fuck.bili.ads;

import android.util.Log;

import com.fuck.bili.ads.core.NativeHooks;
import com.fuck.bili.ads.core.Reflect;
import com.fuck.bili.ads.ui.FbaPrefs;
import com.fuck.bili.ads.ui.FbaLog;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class BiliBottomNavSniper {

    private static final String TAG = "BiliBottomNavTracker";
    private static final String TARGET_CLASS = "tv.danmaku.bili.ui.main2.basic.BaseMainFrameFragment";
    private static final String GARB_CLASS = "com.bilibili.lib.ui.garb.Garb";

    /**
     * Index mapping from the original host bottom-tab order to the tabs the
     * module keeps. The host's themed bottom bar (Garb) assumes it may only
     * shrink the icon list around its center; deleting 会员购/发布 from the tab
     * list therefore shifts the themed icons (关注 ends up with 发布's icon).
     * When the host asks its tab-theme helper to adapt the icon list, we
     * replace the result with the icons that actually match the kept tabs.
     */
    private static volatile int[] sIconKeptIndices;
    private static volatile int sIconSourceCount;
    private static volatile String sIconRemapLogged;

    /**
     * Rebuilds the host main page so a tab toggle takes effect without killing
     * the process. The tab views are inflated once per fragment, so a fresh
     * Activity (about a second) is the cheapest reliable refresh.
     */
    public static void reloadHostUi(final android.app.Activity activity) {
        if (activity == null) {
            return;
        }
        android.os.Handler handler = new android.os.Handler(android.os.Looper.getMainLooper());
        handler.postDelayed(() -> {
            try {
                activity.recreate();
                Log.d(TAG, "host main page recreated for tab change");
            } catch (Throwable t) {
                Log.w(TAG, "recreate failed: " + t);
            }
        }, 400L);
    }

    public static void hook(final ClassLoader classLoader) {
        try {
            final Class<?> targetClass = Reflect.findClass(TARGET_CLASS, classLoader);
            Log.d(TAG, "Successfully found BaseMainFrameFragment. Injecting data filters...");
            hookGarbIconRemap(classLoader, targetClass);

            String[] targetMethods = {"onCreate", "onViewCreated", "onActivityCreated"};
            for (String methodName : targetMethods) {
                try {
                    NativeHooks.hookAllMethods("BiliBottomNavSniper." + methodName,
                            targetClass, methodName, chain -> {
                                // before
                                cleanBottomNavList(chain.getThisObject(), targetClass,
                                        methodName + " (before)");
                                Object result = chain.proceed();
                                // after
                                cleanBottomNavList(chain.getThisObject(), targetClass,
                                        methodName + " (after)");
                                return result;
                            });
                } catch (Throwable t) {
                    Log.e(TAG, "Failed to hook method: " + methodName, t);
                }
            }

            Log.d(TAG, "Bottom Navigation data filters applied successfully.");
        } catch (Throwable t) {
            Log.e(TAG, "Failed to initialize BaseMainFrameFragment hook.", t);
        }
    }

    /**
     * Locates the host's tab-theme helper structurally instead of by its
     * obfuscated class/method name: it is the field type on the main frame
     * that keeps a Garb model plus two icon lists and has a
     * {@code (Garb, int) -> void} method.
     */
    private static void hookGarbIconRemap(ClassLoader classLoader, Class<?> frameClass) {
        try {
            final Class<?> garbClass = Reflect.findClassIfExists(GARB_CLASS, classLoader);
            if (garbClass == null) {
                FbaLog.w("[NAV] 未找到 Garb 类，跳过底栏装扮图标重排 hook");
                return;
            }
            Class<?> helperClass = null;
            Method iconRemap = null;
            for (Field field : frameClass.getDeclaredFields()) {
                Class<?> type = field.getType();
                if (type.isPrimitive() || type.getName().startsWith("android.")
                        || type.getName().startsWith("java.")) {
                    continue;
                }
                int listFields = 0;
                boolean hasGarbField = false;
                for (Field candidate : type.getDeclaredFields()) {
                    if (List.class.isAssignableFrom(candidate.getType())) {
                        listFields++;
                    }
                    if (candidate.getType() == garbClass) {
                        hasGarbField = true;
                    }
                }
                if (!hasGarbField || listFields < 2) {
                    continue;
                }
                for (Method method : type.getDeclaredMethods()) {
                    Class<?>[] params = method.getParameterTypes();
                    if (params.length == 2 && params[0] == garbClass
                            && params[1] == int.class && method.getReturnType() == void.class) {
                        helperClass = type;
                        iconRemap = method;
                        break;
                    }
                }
                if (iconRemap != null) {
                    break;
                }
            }
            if (helperClass == null || iconRemap == null) {
                FbaLog.w("[NAV] 未找到底栏装扮图标重排方法，跳过");
                return;
            }
            NativeHooks.hook("BiliBottomNavSniper.GarbIconRemap", iconRemap, chain -> {
                Object result = chain.proceed();
                try {
                    Object helper = chain.getThisObject();
                    Object garb = chain.getArg(0);
                    Object count = chain.getArg(1);
                    if (garb != null && count instanceof Integer) {
                        remapThemeIcons(helper, garb, (Integer) count);
                    }
                } catch (Throwable t) {
                    FbaLog.w("[NAV] 底栏装扮图标重排异常: " + t);
                }
                return result;
            });
            FbaLog.i("[NAV] 底栏装扮图标重排 hook 已安装: " + helperClass.getName());
        } catch (Throwable t) {
            FbaLog.w("[NAV] 底栏装扮图标重排 hook 安装失败: " + t);
        }
    }

    @SuppressWarnings("unchecked")
    private static void remapThemeIcons(Object helper, Object garb, int tabCount) throws Throwable {
        int[] kept = sIconKeptIndices;
        int sourceCount = sIconSourceCount;
        if (helper == null || kept == null || sourceCount <= 0
                || kept.length != tabCount) {
            return;
        }
        Object unselectedObj = Reflect.callMethod(garb, "getTailIconPath");
        Object selectedObj = Reflect.callMethod(garb, "getTailIconSelectedPath");
        if (!(unselectedObj instanceof List) || !(selectedObj instanceof List)) {
            return;
        }
        List<String> fullUnselected = (List<String>) unselectedObj;
        List<String> fullSelected = (List<String>) selectedObj;
        if (fullUnselected.size() != sourceCount || fullSelected.size() != sourceCount) {
            return;
        }
        List<String> desiredUnselected = selectTailIcons(fullUnselected, kept, sourceCount);
        List<String> desiredSelected = selectTailIcons(fullSelected, kept, sourceCount);
        if (desiredUnselected == null || desiredSelected == null) {
            return;
        }

        List<Field> listFields = new ArrayList<>();
        for (Field field : helper.getClass().getDeclaredFields()) {
            if (List.class.isAssignableFrom(field.getType())) {
                field.setAccessible(true);
                listFields.add(field);
            }
        }
        if (listFields.size() != 2) {
            return;
        }
        List<?> first = (List<?>) listFields.get(0).get(helper);
        List<?> second = (List<?>) listFields.get(1).get(helper);
        int unselectedIndex = pickUnselectedField(first, second, fullUnselected, fullSelected);
        List<String> unselectedTarget = (List<String>) (unselectedIndex == 0 ? first : second);
        List<String> selectedTarget = (List<String>) (unselectedIndex == 0 ? second : first);
        if (unselectedTarget == null || selectedTarget == null) {
            return;
        }
        unselectedTarget.clear();
        unselectedTarget.addAll(desiredUnselected);
        selectedTarget.clear();
        selectedTarget.addAll(desiredSelected);

        String key = Arrays.toString(kept) + "/" + sourceCount;
        if (!key.equals(sIconRemapLogged)) {
            sIconRemapLogged = key;
            FbaLog.i("[NAV] 已按保留 tab 重排装扮图标索引: " + key);
        }
    }

    /** Chooses which of the helper's two icon lists is the unselected one. */
    private static int pickUnselectedField(List<?> first, List<?> second,
                                           List<String> fullUnselected, List<String> fullSelected) {
        int firstScore = matchScore(first, fullUnselected) - matchScore(first, fullSelected);
        int secondScore = matchScore(second, fullUnselected) - matchScore(second, fullSelected);
        if (firstScore == secondScore) {
            return 0; // Declaration order in the host helper: unselected list first.
        }
        return firstScore > secondScore ? 0 : 1;
    }

    private static int matchScore(List<?> values, List<String> source) {
        if (values == null || source == null) {
            return 0;
        }
        int score = 0;
        for (Object value : values) {
            if (value instanceof String && source.contains(value)) {
                score++;
            }
        }
        return score;
    }

    /**
     * Picks the icon paths at the kept original tab positions. Returns the
     * original list when the mapping cannot be applied safely (for example
     * when the theme supplies a different number of icons).
     */
    static List<String> selectTailIcons(List<String> paths, int[] keptIndices, int sourceCount) {
        if (paths == null || keptIndices == null || sourceCount <= 0
                || paths.size() != sourceCount) {
            return paths;
        }
        List<String> out = new ArrayList<>(keptIndices.length);
        for (int index : keptIndices) {
            if (index < 0 || index >= paths.size()) {
                return paths;
            }
            String path = paths.get(index);
            if (path != null && !path.isEmpty()) {
                out.add(path);
            }
        }
        return out;
    }

    /**
     * 核心修复：直接扫描指定的 baseClass 的声明字段，而不是实例运行时的 getClass()
     */
    private static void cleanBottomNavList(Object fragmentInstance, Class<?> baseClass, String phase) {
        if (fragmentInstance == null || baseClass == null) return;

        try {
            if (!FbaPrefs.navHideMall() && !FbaPrefs.navHidePublish()) {
                sIconKeptIndices = null;
                sIconSourceCount = 0;
                sIconRemapLogged = null;
                return;
            }
            // 这里使用 baseClass.getDeclaredFields()，确保能拿到 BaseMainFrameFragment 里的 f493935a0
            for (Field field : baseClass.getDeclaredFields()) {
                if (List.class.isAssignableFrom(field.getType())) {
                    field.setAccessible(true);
                    List<?> list = (List<?>) field.get(fragmentInstance);

                    if (list != null && !list.isEmpty()) {
                        boolean hasRemoved = false;
                        int originalSize = list.size();
                        boolean[] removed = new boolean[originalSize];

                        for (int i = originalSize - 1; i >= 0; i--) {
                            Object item = list.get(i);
                            if (isUnwantedTab(item)) {
                                Log.d(TAG, "Intercepted and removed unwanted tab at index [" + i + "] during " + phase);
                                list.remove(i);
                                removed[i] = true;
                                hasRemoved = true;
                            }
                        }

                        if (hasRemoved) {
                            Log.d(TAG, "List cleanup complete during " + phase + ". Remaining tabs: " + list.size());
                            int keptCount = 0;
                            for (boolean wasRemoved : removed) {
                                if (!wasRemoved) keptCount++;
                            }
                            int[] kept = new int[keptCount];
                            int at = 0;
                            for (int i = 0; i < originalSize; i++) {
                                if (!removed[i]) kept[at++] = i;
                            }
                            sIconKeptIndices = kept;
                            sIconSourceCount = originalSize;
                            sIconRemapLogged = null;
                            FbaLog.i("[NAV] 底栏保留 tab 的原始索引: " + Arrays.toString(kept)
                                    + " / " + originalSize + " (" + phase + ")");
                        }
                    }
                }
            }
        } catch (Throwable t) {
            Log.e(TAG, "Error while cleaning tab list during " + phase, t);
        }
    }

    private static boolean isUnwantedTab(Object obj) {
        if (obj == null) return false;
        final boolean hideMall = FbaPrefs.navHideMall();
        final boolean hidePublish = FbaPrefs.navHidePublish();
        if (!hideMall && !hidePublish) {
            return false;
        }

        try {
            for (Field field : obj.getClass().getDeclaredFields()) {
                field.setAccessible(true);
                Object val = field.get(obj);

                if (val instanceof String) {
                    if (matches((String) val, hideMall, hidePublish)) return true;
                } else if (val != null && !val.getClass().isPrimitive() && !val.getClass().getName().startsWith("java.")) {
                    for (Field innerField : val.getClass().getDeclaredFields()) {
                        innerField.setAccessible(true);
                        Object innerVal = innerField.get(val);
                        if (innerVal instanceof String) {
                            if (matches((String) innerVal, hideMall, hidePublish)) return true;
                        }
                    }
                }
            }
        } catch (Throwable t) {
            Log.d(TAG, "tab reflection failed: " + t);
        }
        return false;
    }

    /** Path keywords first (9.18.0 still uses them), Chinese labels as fallback. */
    static boolean matches(String str, boolean hideMall, boolean hidePublish) {
        if (str == null) {
            return false;
        }
        if (hidePublish && (str.contains("uper/center_plus") || str.contains("发布"))) {
            return true;
        }
        if (hideMall && (str.contains("mall/home") || str.contains("会员购"))) {
            return true;
        }
        return false;
    }
}
