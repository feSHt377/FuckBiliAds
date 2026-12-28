package com.fuck.bili.ads.story;

import com.fuck.bili.ads.DexKitHelper;
import com.fuck.bili.ads.core.NativeHooks;
import com.fuck.bili.ads.core.Reflect;
import com.fuck.bili.ads.ui.FbaLog;
import com.fuck.bili.ads.ui.FbaPrefs;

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

    private static final Set<Method> HOOKED =
            Collections.newSetFromMap(new ConcurrentHashMap<Method, Boolean>());
    private static final Map<Class<?>, Field[]> STRING_FIELDS =
            new ConcurrentHashMap<Class<?>, Field[]>();
    private static final Field[] NO_FIELDS = new Field[0];
    private static volatile long lastLogAt;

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
    }

    static boolean install(Class<?> scope) {
        Method update = findUpdateMethod(scope);
        if (update == null) {
            return false;
        }
        if (!HOOKED.add(update)) {
            return true;
        }
        try {
            NativeHooks.hook("StoryComposeFilter.FeedScopeUpdate", update, chain -> {
                if (!FbaPrefs.storyFilter()) {
                    return chain.proceed();
                }
                Object first = chain.getArg(0);
                if (!(first instanceof List) || ((List<?>) first).isEmpty()) {
                    return chain.proceed();
                }
                List<?> source = (List<?>) first;
                int mask = FbaPrefs.storyContentMask();
                int index = chain.getArg(1) instanceof Integer ? (Integer) chain.getArg(1) : -1;
                List<Object> kept = new ArrayList<>(source.size());
                Map<String, Integer> removed = new LinkedHashMap<>();
                int removedBefore = 0;
                int removedAd = 0;
                for (int i = 0; i < source.size(); i++) {
                    Object item = source.get(i);
                    String reason = removalReason(item, mask);
                    if (reason != null) {
                        if (reason.equals("广告")) {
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
                    return chain.proceed();
                }
                Object[] args = chain.getArgs().toArray();
                args[0] = kept;
                if (index >= 0) {
                    int newIndex = Math.max(0, index - removedBefore);
                    if (!kept.isEmpty()) {
                        newIndex = Math.min(newIndex, kept.size() - 1);
                    }
                    args[1] = newIndex;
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
            HOOKED.remove(update);
            FbaLog.w(TAG + ": hook FeedScope update failed: " + t);
            return false;
        }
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
