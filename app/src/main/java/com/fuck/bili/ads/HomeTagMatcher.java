package com.fuck.bili.ads;

import com.fuck.bili.ads.settings.HomeTagFilterConfig;

import java.lang.annotation.Annotation;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.net.URLDecoder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Extracts and matches the tags carried by a Pegasus home feed card.
 *
 * <p>Two independent sources are used on the Bilibili 9.23 home feed:
 * <ul>
 *   <li>Visible pills next to the card title: Gson fields whose JSON names
 *       are {@code rcmd_reason_style} / {@code badge_style} /
 *       {@code left_bottom_rcmd_reason_style} / {@code off_badge_style} /
 *       {@code cover_badge_style}; each holds an object with a {@code text}
 *       string (for example "竖屏").</li>
 *   <li>Content tags delivered inside the card's {@code uri}:
 *       {@code ?player_preload=<json>} where the JSON contains a string
 *       field {@code qn_feature} with {@code tag}, {@code ai_tags},
 *       {@code creation_tags}, {@code general_tags}, {@code ip_tags},
 *       {@code topic} and {@code sub_topic} (comma separated values).</li>
 * </ul>
 *
 * The class is pure Java so tag extraction and rule matching stay unit
 * testable without the host app.
 */
public final class HomeTagMatcher {

    private static final String[] PRELOAD_TAG_FIELDS = {
            "topic", "sub_topic", "tag", "ai_tags", "creation_tags", "general_tags", "ip_tags"
    };

    /** JSON names of the card badge / recommendation-reason pills. */
    private static final Set<String> STYLE_FIELD_NAMES = new HashSet<>(Arrays.asList(
            "badge_style",
            "rcmd_reason_style",
            "rcmd_reason_style_2",
            "rcmd_reason_style_3",
            "sub_rcmd_reason",
            "bottom_rcmd_reason",
            "left_bottom_rcmd_reason_style",
            "left_cover_badge_new_style",
            "off_badge_style",
            "cover_badge_style"
    ));

    private static final String SERIALIZED_NAME = "com.google.gson.annotations.SerializedName";
    private static final String JSON_FIELD = "com.alibaba.fastjson.annotation.JSONField";

    /** Per-card-instance tag cache; identity keys avoid host data-class equals(). */
    private static final Map<Object, String[]> CACHE =
            Collections.synchronizedMap(new IdentityHashMap<Object, String[]>());
    private static final int CACHE_LIMIT = 256;

    private HomeTagMatcher() {
    }

    /**
     * Returns the first tag of {@code card} matched by a rule, or {@code null}.
     */
    public static String firstMatch(Object card, HomeTagFilterConfig.Snapshot snapshot) {
        if (card == null || snapshot == null || !snapshot.tagsActive()) {
            return null;
        }
        for (String tag : tagsOf(card)) {
            for (HomeTagFilterConfig.Rule rule : snapshot.rules) {
                if (rule.matches(tag)) {
                    return tag;
                }
            }
        }
        return null;
    }

    public static String[] tagsOf(Object card) {
        if (card == null) {
            return new String[0];
        }
        synchronized (CACHE) {
            String[] cached = CACHE.get(card);
            if (cached != null) {
                return cached;
            }
        }
        List<String> collected = new ArrayList<>();
        try {
            collectStyleTexts(card, collected, true);
        } catch (Throwable ignored) {
            // A malformed card must never break feed rendering.
        }
        try {
            collectPreloadTags(stringGetter(card, "getUri"), collected);
        } catch (Throwable ignored) {
            // ignore malformed uri/player_preload
        }
        LinkedHashSet<String> unique = new LinkedHashSet<>();
        for (String tag : collected) {
            if (tag != null) {
                String trimmed = tag.trim();
                if (!trimmed.isEmpty()) {
                    unique.add(trimmed);
                }
            }
        }
        String[] tags = unique.toArray(new String[0]);
        synchronized (CACHE) {
            if (CACHE.size() >= CACHE_LIMIT) {
                CACHE.clear();
            }
            CACHE.put(card, tags);
        }
        return tags;
    }

    /**
     * Visible badge / recommendation-reason texts only (never content tags or
     * player_preload tags). Used by {@link HomeContentFilter} for the exact
     * "漫画" badge fallback so that a video discussing manga is not hidden.
     */
    public static String[] styleTextsOf(Object card) {
        if (card == null) {
            return new String[0];
        }
        List<String> collected = new ArrayList<>();
        try {
            collectStyleTexts(card, collected, false);
        } catch (Throwable ignored) {
            // ignore malformed style objects
        }
        LinkedHashSet<String> unique = new LinkedHashSet<>();
        for (String text : collected) {
            if (text != null) {
                String trimmed = text.trim();
                if (!trimmed.isEmpty()) {
                    unique.add(trimmed);
                }
            }
        }
        return unique.toArray(new String[0]);
    }

    /** Drops cached tag arrays; used when rules change if a refresh is not yet done. */
    public static void clearCache() {
        synchronized (CACHE) {
            CACHE.clear();
        }
    }

    // --------------------------------------------------------- visible badges

    private static void collectStyleTexts(Object card, List<String> out, boolean includeDirectTags) {
        for (Class<?> current = card.getClass();
             current != null && current != Object.class;
             current = current.getSuperclass()) {
            for (Field field : current.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers()) || field.isSynthetic()) {
                    continue;
                }
                String name = jsonName(field);
                if (name == null) {
                    continue;
                }
                boolean style = STYLE_FIELD_NAMES.contains(name);
                boolean directTag = includeDirectTags
                        && ("tag".equals(name) || "tags".equals(name));
                if (!style && !directTag) {
                    continue;
                }
                field.setAccessible(true);
                Object value;
                try {
                    value = field.get(card);
                } catch (Throwable ignored) {
                    continue;
                }
                if (value == null) {
                    continue;
                }
                if (style) {
                    String text = textOfTagObject(value);
                    if (text != null && !text.trim().isEmpty()) {
                        out.add(text.trim());
                    }
                } else if (value instanceof CharSequence) {
                    out.add(value.toString().trim());
                } else if (value instanceof Iterable) {
                    for (Object item : (Iterable<?>) value) {
                        String text = textOfTagObject(item);
                        if (text != null && !text.trim().isEmpty()) {
                            out.add(text.trim());
                        }
                    }
                }
            }
        }
    }

    /** Reads the {@code text} property of a Tag / FeedTag style object. */
    private static String textOfTagObject(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof CharSequence) {
            return value.toString();
        }
        if (value instanceof Iterable) {
            for (Object item : (Iterable<?>) value) {
                String text = textOfTagObject(item);
                if (text != null) {
                    return text;
                }
            }
            return null;
        }
        String classPrefix = "java.";
        if (value.getClass().getName().startsWith(classPrefix)) {
            return null;
        }
        // Prefer a field annotated as JSON "text"; fall back to a field literally named text.
        Field plainText = null;
        for (Class<?> current = value.getClass();
             current != null && current != Object.class;
             current = current.getSuperclass()) {
            for (Field field : current.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers()) || field.isSynthetic()) {
                    continue;
                }
                if (field.getType() != String.class) {
                    continue;
                }
                String name = jsonName(field);
                if ("text".equals(name)) {
                    field.setAccessible(true);
                    try {
                        Object text = field.get(value);
                        return text instanceof String ? (String) text : null;
                    } catch (Throwable ignored) {
                        return null;
                    }
                }
                if (plainText == null && "text".equals(field.getName())) {
                    plainText = field;
                }
            }
        }
        if (plainText != null) {
            try {
                plainText.setAccessible(true);
                Object text = plainText.get(value);
                return text instanceof String ? (String) text : null;
            } catch (Throwable ignored) {
                return null;
            }
        }
        return null;
    }

    /** JSON property name from Gson @SerializedName or Fastjson @JSONField. */
    private static String jsonName(Field field) {
        Annotation[] annotations;
        try {
            annotations = field.getAnnotations();
        } catch (Throwable ignored) {
            return null;
        }
        for (Annotation annotation : annotations) {
            Class<? extends Annotation> type = annotation.annotationType();
            String typeName = type.getName();
            try {
                if (SERIALIZED_NAME.equals(typeName)) {
                    Object value = type.getMethod("value").invoke(annotation);
                    return value instanceof String ? (String) value : null;
                }
                if (JSON_FIELD.equals(typeName)) {
                    Object value = type.getMethod("name").invoke(annotation);
                    return value instanceof String ? (String) value : null;
                }
            } catch (Throwable ignored) {
                // fall through to other annotations
            }
        }
        return null;
    }

    // ---------------------------------------------------- player_preload tags

    /**
     * Parses content tags from the card {@code uri}:
     * {@code bilibili://video/<aid>?cid=...&player_preload=<urlencoded json>}
     * where the decoded JSON has a string field {@code qn_feature} that is
     * itself a JSON object string with the tag fields.
     */
    static void collectPreloadTags(String uri, List<String> out) {
        if (uri == null || !uri.startsWith("bilibili://")) {
            return;
        }
        String preload = queryParameter(uri, "player_preload");
        if (preload == null || preload.isEmpty()) {
            return;
        }
        String feature = MiniJson.topLevelString(preload, "qn_feature");
        if (feature == null || feature.isEmpty()) {
            return;
        }
        Map<String, String> fields = MiniJson.topLevelStrings(feature);
        for (String key : PRELOAD_TAG_FIELDS) {
            String raw = fields.get(key);
            if (raw == null || raw.isEmpty()) {
                continue;
            }
            for (String part : raw.split("[,，]")) {
                String tag = part.trim();
                if (!tag.isEmpty()) {
                    out.add(tag);
                }
            }
        }
    }

    /** Minimal query-string decoder without android.net.Uri, so tests run on the JVM. */
    static String queryParameter(String uri, String name) {
        if (uri == null || name == null) {
            return null;
        }
        int start = uri.indexOf('?');
        if (start < 0) {
            return null;
        }
        int end = uri.indexOf('#', start);
        if (end < 0) {
            end = uri.length();
        }
        String query = uri.substring(start + 1, end);
        for (String pair : query.split("&")) {
            int eq = pair.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            if (name.equals(pair.substring(0, eq))) {
                String raw = pair.substring(eq + 1);
                try {
                    return URLDecoder.decode(raw, "UTF-8");
                } catch (Throwable ignored) {
                    return raw;
                }
            }
        }
        return null;
    }

    // --------------------------------------------------------- content cards

    /** True for loading footers and pull-down tips inserted by the host reducer. */
    static boolean isAuxiliaryCard(Object item) {
        String type = stringGetter(item, "getCardType");
        return type != null && (type.startsWith("footer_") || type.startsWith("pull_down_tip"));
    }

    /** Counts real feed content cards (videos, live rooms, banners, ...) in a list. */
    static int countContentCards(List<?> list) {
        if (list == null) {
            return 0;
        }
        int count = 0;
        for (Object item : list) {
            if (isContentCard(item)) {
                count++;
            }
        }
        return count;
    }

    static boolean isContentCard(Object item) {
        if (item == null || isAuxiliaryCard(item)) {
            return false;
        }
        String title = stringGetter(item, "getTitle");
        if (title != null && !title.trim().isEmpty()) {
            return true;
        }
        String uri = stringGetter(item, "getUri");
        return uri != null && !uri.isEmpty();
    }

    /** True when the last item is the host's "footer_loading" placeholder. */
    static boolean hasLoadingFooter(List<?> list) {
        if (list == null || list.isEmpty()) {
            return false;
        }
        String type = stringGetter(list.get(list.size() - 1), "getCardType");
        return "footer_loading".equals(type);
    }

    static String stringGetter(Object target, String name) {
        if (target == null || name == null) {
            return null;
        }
        try {
            Method method = target.getClass().getMethod(name);
            Object value = method.invoke(target);
            return value instanceof String ? (String) value : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    // ------------------------------------------------------------- mini JSON

    /**
     * Tiny JSON reader for top-level string fields of an object. Full JSON
     * libraries are Android-backed in this module and unavailable in local
     * JVM tests, while the payload here is a flat object with string values
     * nested inside a much larger preload object.
     */
    static final class MiniJson {
        private MiniJson() {
        }

        static String topLevelString(String json, String targetKey) {
            if (json == null || targetKey == null) {
                return null;
            }
            int length = json.length();
            int i = skipWs(json, 0);
            if (i >= length || json.charAt(i) != '{') {
                return null;
            }
            i++;
            while (i < length) {
                i = skipWs(json, i);
                if (i >= length) {
                    return null;
                }
                char c = json.charAt(i);
                if (c == '}') {
                    return null;
                }
                if (c == ',') {
                    i++;
                    continue;
                }
                if (c != '"') {
                    i++;
                    continue;
                }
                StringBuilder key = new StringBuilder();
                i = readString(json, i, key);
                if (i < 0) {
                    return null;
                }
                i = skipWs(json, i);
                if (i >= length || json.charAt(i) != ':') {
                    continue;
                }
                i = skipWs(json, i + 1);
                if (i >= length) {
                    return null;
                }
                if (json.charAt(i) == '"') {
                    StringBuilder value = new StringBuilder();
                    int next = readString(json, i, value);
                    if (next < 0) {
                        return null;
                    }
                    if (targetKey.equals(key.toString())) {
                        return value.toString();
                    }
                    i = next;
                } else {
                    i = skipValue(json, i);
                }
            }
            return null;
        }

        static Map<String, String> topLevelStrings(String json) {
            Map<String, String> result = new java.util.HashMap<>();
            if (json == null) {
                return result;
            }
            int length = json.length();
            int i = skipWs(json, 0);
            if (i >= length || json.charAt(i) != '{') {
                return result;
            }
            i++;
            while (i < length) {
                i = skipWs(json, i);
                if (i >= length) {
                    return result;
                }
                char c = json.charAt(i);
                if (c == '}') {
                    return result;
                }
                if (c == ',') {
                    i++;
                    continue;
                }
                if (c != '"') {
                    i++;
                    continue;
                }
                StringBuilder key = new StringBuilder();
                i = readString(json, i, key);
                if (i < 0) {
                    return result;
                }
                i = skipWs(json, i);
                if (i >= length || json.charAt(i) != ':') {
                    continue;
                }
                i = skipWs(json, i + 1);
                if (i >= length) {
                    return result;
                }
                if (json.charAt(i) == '"') {
                    StringBuilder value = new StringBuilder();
                    int next = readString(json, i, value);
                    if (next < 0) {
                        return result;
                    }
                    result.put(key.toString(), value.toString());
                    i = next;
                } else {
                    i = skipValue(json, i);
                }
            }
            return result;
        }

        private static int skipWs(String s, int i) {
            while (i < s.length()) {
                char c = s.charAt(i);
                if (c == ' ' || c == '\t' || c == '\r' || c == '\n') {
                    i++;
                } else {
                    break;
                }
            }
            return i;
        }

        /** Reads a JSON string starting at the opening quote; returns index after closing quote. */
        private static int readString(String s, int i, StringBuilder out) {
            int length = s.length();
            if (i >= length || s.charAt(i) != '"') {
                return -1;
            }
            i++;
            while (i < length) {
                char c = s.charAt(i++);
                if (c == '"') {
                    return i;
                }
                if (c != '\\') {
                    if (out != null) {
                        out.append(c);
                    }
                    continue;
                }
                if (i >= length) {
                    return -1;
                }
                char escape = s.charAt(i++);
                char decoded;
                switch (escape) {
                    case '"':
                        decoded = '"';
                        break;
                    case '\\':
                        decoded = '\\';
                        break;
                    case '/':
                        decoded = '/';
                        break;
                    case 'b':
                        decoded = '\b';
                        break;
                    case 'f':
                        decoded = '\f';
                        break;
                    case 'n':
                        decoded = '\n';
                        break;
                    case 'r':
                        decoded = '\r';
                        break;
                    case 't':
                        decoded = '\t';
                        break;
                    case 'u':
                        if (i + 4 > length) {
                            return -1;
                        }
                        try {
                            decoded = (char) Integer.parseInt(s.substring(i, i + 4), 16);
                        } catch (NumberFormatException e) {
                            return -1;
                        }
                        i += 4;
                        break;
                    default:
                        decoded = escape;
                        break;
                }
                if (out != null) {
                    out.append(decoded);
                }
            }
            return -1;
        }

        /** Skips one JSON value; returns the index of the next delimiter. */
        private static int skipValue(String s, int i) {
            int length = s.length();
            i = skipWs(s, i);
            if (i >= length) {
                return length;
            }
            char c = s.charAt(i);
            if (c == '"') {
                int next = readString(s, i, null);
                return next < 0 ? length : next;
            }
            if (c == '{' || c == '[') {
                int depth = 0;
                while (i < length) {
                    char ch = s.charAt(i);
                    if (ch == '"') {
                        int next = readString(s, i, null);
                        if (next < 0) {
                            return length;
                        }
                        i = next;
                        continue;
                    }
                    if (ch == '{' || ch == '[') {
                        depth++;
                    } else if (ch == '}' || ch == ']') {
                        depth--;
                        i++;
                        if (depth <= 0) {
                            return i;
                        }
                        continue;
                    }
                    i++;
                }
                return length;
            }
            while (i < length) {
                char ch = s.charAt(i);
                if (ch == ',' || ch == '}' || ch == ']') {
                    return i;
                }
                i++;
            }
            return length;
        }
    }
}
