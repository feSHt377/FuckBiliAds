package com.fuck.bili.ads.ui;

import android.app.Activity;

import com.fuck.bili.ads.core.NativeHooks;
import com.fuck.bili.ads.core.Reflect;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * Adds the module entry to the Compose based mine page (mineV2).
 *
 * <p>On tablets, split-screen windows and other wide layouts the host routes
 * {@code bilibili://user_center/mine} to
 * {@code tv.danmaku.bili.ui.main2.mineV2.HomeUserCenterFragmentV2}. That page
 * renders {@code MenuGroupV2} cards through Compose instead of a RecyclerView,
 * so {@link MineServiceEntry}'s adapter lookup never sees it.
 *
 * <p>This class uses two structural hooks that survive host obfuscation:
 * <ul>
 *   <li>every state copy is built by a constructor of the state class held by
 *       the ViewModel's {@code StateFlow}; replacing the {@code List} argument
 *       before that constructor runs makes Compose observe a new state. The
 *       original host list, group and item objects are never modified;</li>
 *   <li>each menu item click is delivered through a {@code Function1} callback
 *       passed to the Compose item renderer. The callback's concrete
 *       {@code invoke(Object)} is hooked after seeing its first instance and
 *       our item is matched by its {@code uri}.</li>
 * </ul>
 */
public final class MineV2ServiceEntry {

    private static final String TAG = FbaRuntime.TAG;

    private static final String VIEW_MODEL =
            "tv.danmaku.bili.ui.main2.mineV2.MineUserCenterViewModelV2";
    private static final String GROUP = "com.bilibili.lib.homepage.mine.MenuGroupV2";
    private static final String ITEM = "com.bilibili.lib.homepage.mine.MenuGroupV2$Item";
    private static final String ITEM_FACTORY =
            "tv.danmaku.bili.ui.main2.mineV2.ui.menuGroups.MineNormalModuleGroupKt";

    static final String HOST_SETTINGS_URI = "activity://main/preference";
    static final String SETTINGS_URI = "bilibili://fuckbiliads/settings";
    static final String ITEM_TITLE = "FuckBiliAds";
    static final long ITEM_ID = 0x4642414CL;

    private static final Set<Class<?>> STATE_HOOKED =
            Collections.newSetFromMap(new WeakHashMap<Class<?>, Boolean>());
    private static final Set<Class<?>> CALLBACK_HOOKED =
            Collections.newSetFromMap(new WeakHashMap<Class<?>, Boolean>());

    private static volatile boolean injectedOnce;
    private static volatile Object kotlinUnit;

    private MineV2ServiceEntry() {
    }

    /** Installs both the state injection and the click interception. */
    public static boolean hook(ClassLoader classLoader) {
        boolean state = false;
        boolean click = false;
        try {
            state = hookState(classLoader);
        } catch (Throwable t) {
            FbaLog.e("[MINEV2] state hook failed", t);
        }
        try {
            click = hookClicks(classLoader);
        } catch (Throwable t) {
            FbaLog.e("[MINEV2] click hook failed", t);
        }
        FbaLog.i("[MINEV2] hooks installed: state=" + state + ", click=" + click);
        return state && click;
    }

    // ------------------------------------------------------------ state hook

    private static boolean hookState(ClassLoader classLoader) throws Throwable {
        Class<?> vm = Reflect.findClass(VIEW_MODEL, classLoader);
        Class<?> groupClass = Reflect.findClass(GROUP, classLoader);
        Class<?> itemClass = Reflect.findClass(ITEM, classLoader);
        Class<?> stateClass = findStateClass(vm, groupClass);
        if (stateClass == null) {
            FbaLog.w("[MINEV2] state class not found in ViewModel");
            return false;
        }
        synchronized (STATE_HOOKED) {
            if (!STATE_HOOKED.add(stateClass)) {
                return true;
            }
        }
        int installed = 0;
        for (Constructor<?> constructor : stateClass.getDeclaredConstructors()) {
            Class<?>[] params = constructor.getParameterTypes();
            int listIndex = -1;
            int listCount = 0;
            for (int i = 0; i < params.length; i++) {
                if (List.class.isAssignableFrom(params[i])) {
                    listIndex = i;
                    listCount++;
                }
            }
            if (listCount != 1) {
                continue;
            }
            final int index = listIndex;
            try {
                NativeHooks.hook("MineV2State", constructor, chain -> {
                    try {
                        Object[] args = chain.getArgs().toArray();
                        if (index < args.length && args[index] instanceof List) {
                            @SuppressWarnings("unchecked")
                            List<Object> groups = (List<Object>) args[index];
                            List<Object> injected = injectGroups(groups, groupClass, itemClass);
                            if (injected != null) {
                                args[index] = injected;
                                if (!injectedOnce) {
                                    injectedOnce = true;
                                    FbaLog.i("[MINEV2] mine entry injected");
                                }
                                return chain.proceed(args);
                            }
                        }
                    } catch (Throwable t) {
                        FbaLog.e("[MINEV2] state inject failed", t);
                    }
                    return chain.proceed();
                });
                installed++;
            } catch (Throwable t) {
                FbaLog.e("[MINEV2] state constructor hook failed", t);
            }
        }
        if (installed == 0) {
            FbaLog.w("[MINEV2] no state constructor with one List parameter");
        }
        return installed > 0;
    }

    /**
     * Finds the state class through the generic value type of the ViewModel's
     * StateFlow fields, then falls back to the field that holds a list of
     * {@code MenuGroupV2}.
     */
    static Class<?> findStateClass(Class<?> vm, Class<?> groupClass) {
        Class<?> fallback = null;
        for (Class<?> type = vm; type != null && type != Object.class; type = type.getSuperclass()) {
            for (Field field : type.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers())) {
                    continue;
                }
                Class<?> raw = field.getType();
                if (isFlowType(raw)) {
                    Class<?> valueType = genericArgument(field);
                    if (valueType != null && hasListOf(valueType, groupClass)) {
                        return valueType;
                    }
                } else if (fallback == null && hasListOf(raw, groupClass)) {
                    fallback = raw;
                }
            }
        }
        return fallback;
    }

    private static boolean isFlowType(Class<?> type) {
        String name = type.getName();
        return name.endsWith(".StateFlow") || name.endsWith(".MutableStateFlow");
    }

    private static Class<?> genericArgument(Field field) {
        Type generic = field.getGenericType();
        if (!(generic instanceof ParameterizedType)) {
            return null;
        }
        Type[] arguments = ((ParameterizedType) generic).getActualTypeArguments();
        if (arguments.length == 1 && arguments[0] instanceof Class) {
            return (Class<?>) arguments[0];
        }
        return null;
    }

    /**
     * Returns a new group list containing our item copied from the host's own
     * settings row, or {@code null} when nothing needs to change.
     */
    @SuppressWarnings("unchecked")
    static List<Object> injectGroups(List<Object> groups, Class<?> groupClass, Class<?> itemClass) {
        if (groups == null || groups.isEmpty()) {
            return null;
        }
        if (containsSettingsItem(groups, itemClass)) {
            return null;
        }
        int anchorGroup = -1;
        int anchorItem = -1;
        Object template = null;
        Object anchor = null;
        List<Object> anchorItems = null;
        for (int gi = 0; gi < groups.size() && template == null; gi++) {
            Object group = groups.get(gi);
            if (group == null || !groupClass.isInstance(group)) {
                continue;
            }
            Field listField = findListField(group.getClass(), itemClass);
            if (listField == null) {
                continue;
            }
            Object value = MineEntryCore.read(listField, group);
            if (!(value instanceof List)) {
                continue;
            }
            List<Object> items = (List<Object>) value;
            for (int ii = 0; ii < items.size(); ii++) {
                Object item = items.get(ii);
                if (item != null && HOST_SETTINGS_URI.equals(MineEntryCore.stringField(item, "uri"))) {
                    anchorGroup = gi;
                    anchorItem = ii;
                    template = item;
                    anchor = group;
                    anchorItems = items;
                    break;
                }
            }
        }
        if (template == null || anchor == null || anchorItems == null) {
            return null;
        }
        Object ours = copySettingsItem(template, itemClass);
        if (ours == null) {
            FbaLog.w("[MINEV2] unable to copy the host settings item");
            return null;
        }
        List<Object> newItems = new ArrayList<>(anchorItems);
        newItems.add(anchorItem + 1, ours);
        Object newGroup = cloneGroupWithItems(anchor, groupClass, itemClass, newItems);
        if (newGroup == null) {
            FbaLog.w("[MINEV2] unable to copy the host menu group");
            return null;
        }
        List<Object> result = new ArrayList<>(groups);
        result.set(anchorGroup, newGroup);
        return result;
    }

    private static boolean containsSettingsItem(List<Object> groups, Class<?> itemClass) {
        for (Object group : groups) {
            if (group == null) {
                continue;
            }
            Field listField = findListField(group.getClass(), itemClass);
            if (listField == null) {
                continue;
            }
            Object value = MineEntryCore.read(listField, group);
            if (!(value instanceof List)) {
                continue;
            }
            for (Object item : (List<?>) value) {
                if (item == null) {
                    continue;
                }
                if (SETTINGS_URI.equals(MineEntryCore.stringField(item, "uri"))) {
                    return true;
                }
                Object id = MineEntryCore.field(item, "id");
                if (id instanceof Number && ((Number) id).longValue() == ITEM_ID) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Creates a fresh Item by copying the host's settings template. */
    private static Object copySettingsItem(Object template, Class<?> itemClass) {
        Object copy = null;
        try {
            copy = copyItemDefault(template, itemClass);
        } catch (Throwable t) {
            FbaLog.d("[MINEV2] Item.copy$default unavailable: " + t);
        }
        if (copy != null && SETTINGS_URI.equals(MineEntryCore.stringField(copy, "uri"))) {
            return copy;
        }
        try {
            copy = cloneFields(template, itemClass);
            if (copy != null
                    && writeField(copy, "id", ITEM_ID)
                    && writeField(copy, "title", ITEM_TITLE)
                    && writeField(copy, "uri", SETTINGS_URI)) {
                return copy;
            }
        } catch (Throwable t) {
            FbaLog.e("[MINEV2] clone settings item failed", t);
        }
        return null;
    }

    /**
     * Uses the data class generated {@code copy$default} with all original
     * fields preserved and only id/title/uri replaced. The first three value
     * parameters of {@code copy$default} are verified as long/String/String.
     */
    private static Object copyItemDefault(Object template, Class<?> itemClass) throws Throwable {
        for (Method method : itemClass.getDeclaredMethods()) {
            if (!"copy$default".equals(method.getName())
                    || !Modifier.isStatic(method.getModifiers())
                    || method.getReturnType() != itemClass) {
                continue;
            }
            Class<?>[] params = method.getParameterTypes();
            if (params.length < 6 || params[0] != itemClass
                    || params[1] != long.class || params[2] != String.class || params[3] != String.class
                    || params[params.length - 2] != int.class
                    || params[params.length - 1] != Object.class) {
                continue;
            }
            int propertyCount = params.length - 3;
            if (propertyCount > 30) {
                continue;
            }
            int mask = ((1 << propertyCount) - 1) & ~0x7;
            Object[] args = new Object[params.length];
            args[0] = template;
            args[1] = ITEM_ID;
            args[2] = ITEM_TITLE;
            args[3] = SETTINGS_URI;
            for (int i = 4; i <= propertyCount; i++) {
                args[i] = defaultValue(params[i]);
            }
            args[propertyCount + 1] = mask;
            args[propertyCount + 2] = null;
            method.setAccessible(true);
            Object result = method.invoke(null, args);
            if (result != null && itemClass.isInstance(result)) {
                return result;
            }
        }
        return null;
    }

    private static Object defaultValue(Class<?> type) {
        if (type == boolean.class) {
            return Boolean.FALSE;
        }
        if (type == int.class) {
            return 0;
        }
        if (type == long.class) {
            return 0L;
        }
        if (type == short.class) {
            return (short) 0;
        }
        if (type == byte.class) {
            return (byte) 0;
        }
        if (type == char.class) {
            return (char) 0;
        }
        if (type == float.class) {
            return 0f;
        }
        if (type == double.class) {
            return 0d;
        }
        return null;
    }

    private static Object cloneGroupWithItems(Object source, Class<?> groupClass,
                                              Class<?> itemClass, List<Object> newItems) {
        try {
            Object copy = cloneFields(source, groupClass);
            if (copy == null) {
                return null;
            }
            Field listField = findListField(groupClass, itemClass);
            if (listField == null) {
                return null;
            }
            listField.setAccessible(true);
            listField.set(copy, newItems);
            return copy;
        } catch (Throwable t) {
            FbaLog.e("[MINEV2] clone menu group failed", t);
            return null;
        }
    }

    private static Object cloneFields(Object source, Class<?> type) throws Throwable {
        Object copy = Reflect.newInstance(type);
        if (copy == null) {
            return null;
        }
        for (Class<?> current = type; current != null && current != Object.class;
             current = current.getSuperclass()) {
            for (Field field : current.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers())) {
                    continue;
                }
                field.setAccessible(true);
                field.set(copy, field.get(source));
            }
        }
        return copy;
    }

    private static boolean writeField(Object target, String name, Object value) {
        for (Field field : MineEntryCore.allFields(target.getClass())) {
            if (!field.getName().equals(name)) {
                continue;
            }
            try {
                field.setAccessible(true);
                Class<?> type = field.getType();
                if (type == long.class && value instanceof Number) {
                    field.setLong(target, ((Number) value).longValue());
                } else if (type == int.class && value instanceof Number) {
                    field.setInt(target, ((Number) value).intValue());
                } else if (!type.isPrimitive()) {
                    field.set(target, value);
                }
                return true;
            } catch (Throwable ignored) {
                return false;
            }
        }
        return false;
    }

    /** Finds the list field of {@code itemClass}, ignoring other lists such as tips. */
    private static Field findListField(Class<?> type, Class<?> itemClass) {
        Field named = null;
        for (Field field : MineEntryCore.allFields(type)) {
            if (Modifier.isStatic(field.getModifiers())
                    || !List.class.isAssignableFrom(field.getType())) {
                continue;
            }
            Type generic = field.getGenericType();
            if (generic instanceof ParameterizedType) {
                Type[] arguments = ((ParameterizedType) generic).getActualTypeArguments();
                if (arguments.length == 1 && arguments[0] instanceof Class
                        && itemClass.isAssignableFrom((Class<?>) arguments[0])) {
                    return field;
                }
            }
            if ("itemList".equals(field.getName())) {
                named = field;
            }
        }
        return named;
    }

    private static boolean hasListOf(Class<?> type, Class<?> elementClass) {
        return findListField(type, elementClass) != null;
    }

    // ------------------------------------------------------------ click hook

    private static boolean hookClicks(ClassLoader classLoader) throws Throwable {
        Class<?> factory = Reflect.findClassIfExists(ITEM_FACTORY, classLoader);
        if (factory == null) {
            FbaLog.w("[MINEV2] item renderer not found");
            return false;
        }
        Class<?> itemClass = Reflect.findClass(ITEM, classLoader);
        int installed = 0;
        for (Method method : factory.getDeclaredMethods()) {
            if (!Modifier.isStatic(method.getModifiers())
                    || method.getReturnType() != void.class) {
                continue;
            }
            Class<?>[] params = method.getParameterTypes();
            int itemIndex = -1;
            int callbackIndex = -1;
            for (int i = 0; i < params.length; i++) {
                if (params[i] == itemClass) {
                    itemIndex = i;
                } else if ("kotlin.jvm.functions.Function1".equals(params[i].getName())) {
                    callbackIndex = i;
                }
            }
            if (itemIndex < 0 || callbackIndex < 0) {
                continue;
            }
            final int callbackAt = callbackIndex;
            try {
                NativeHooks.hook("MineV2Click.entry", method, chain -> {
                    try {
                        Object callback = chain.getArgs().get(callbackAt);
                        if (callback != null) {
                            hookCallback(callback, itemClass, classLoader);
                        }
                    } catch (Throwable t) {
                        FbaLog.e("[MINEV2] callback capture failed", t);
                    }
                    return chain.proceed();
                });
                installed++;
            } catch (Throwable t) {
                FbaLog.e("[MINEV2] renderer hook failed", t);
            }
        }
        return installed > 0;
    }

    private static void hookCallback(Object callback, Class<?> itemClass, ClassLoader classLoader) {
        Class<?> callbackClass = callback.getClass();
        synchronized (CALLBACK_HOOKED) {
            if (!CALLBACK_HOOKED.add(callbackClass)) {
                return;
            }
        }
        Method invoke = findInvoke(callbackClass);
        if (invoke == null) {
            FbaLog.w("[MINEV2] callback has no invoke(Object): " + callbackClass.getName());
            return;
        }
        try {
            NativeHooks.hook("MineV2Click.invoke", invoke, chain -> {
                try {
                    Object event = chain.getArgs().isEmpty() ? null : chain.getArgs().get(0);
                    Object item = findEventItem(event, itemClass);
                    if (item != null
                            && SETTINGS_URI.equals(MineEntryCore.stringField(item, "uri"))) {
                        FbaLog.i("[MINEV2] mine entry clicked");
                        Activity activity = FbaRuntime.topActivity();
                        FbaSettings.show(activity != null ? activity : FbaRuntime.context());
                        return kotlinUnit(callbackClass.getClassLoader(), classLoader);
                    }
                } catch (Throwable t) {
                    FbaLog.e("[MINEV2] mine entry click failed", t);
                }
                return chain.proceed();
            });
            FbaLog.i("[MINEV2] click callback hooked: " + callbackClass.getName());
        } catch (Throwable t) {
            FbaLog.e("[MINEV2] click callback hook failed", t);
        }
    }

    private static Method findInvoke(Class<?> type) {
        for (Class<?> current = type; current != null && current != Object.class;
             current = current.getSuperclass()) {
            try {
                Method method = current.getDeclaredMethod("invoke", Object.class);
                if (!Modifier.isStatic(method.getModifiers())) {
                    method.setAccessible(true);
                    return method;
                }
            } catch (NoSuchMethodException ignored) {
                // keep walking
            }
        }
        return null;
    }

    /**
     * The event object carries the clicked {@code MenuGroupV2.Item} in a field;
     * its obfuscated class and field names change between host versions.
     */
    static Object findEventItem(Object event, Class<?> itemClass) {
        if (event == null) {
            return null;
        }
        if (itemClass.isInstance(event)) {
            return event;
        }
        for (Field field : MineEntryCore.allFields(event.getClass())) {
            if (Modifier.isStatic(field.getModifiers())) {
                continue;
            }
            if (!field.getType().isAssignableFrom(itemClass)
                    && !itemClass.isAssignableFrom(field.getType())) {
                continue;
            }
            Object value = MineEntryCore.read(field, event);
            if (itemClass.isInstance(value)) {
                return value;
            }
        }
        return null;
    }

    private static Object kotlinUnit(ClassLoader first, ClassLoader second) {
        Object cached = kotlinUnit;
        if (cached != null) {
            return cached;
        }
        for (ClassLoader loader : new ClassLoader[]{first, second}) {
            if (loader == null) {
                continue;
            }
            try {
                Class<?> unitClass = Class.forName("kotlin.Unit", false, loader);
                Object instance = unitClass.getField("INSTANCE").get(null);
                if (instance != null) {
                    kotlinUnit = instance;
                    return instance;
                }
            } catch (Throwable ignored) {
                // try the other loader
            }
        }
        return null;
    }
}
