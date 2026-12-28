package com.fuck.bili.ads.story;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;

/**
 * Stable, semantic story item type used by the user-configurable playlist filter.
 * Values are read from the host model's {@code goto} field, never obfuscated classes.
 */
public final class StoryContentFilter {

    public static final int AD = 1;
    public static final int LIVE = 1 << 1;
    public static final int PGC = 1 << 2;
    public static final int COURSE = 1 << 3;
    public static final int PREVIEW = 1 << 4;
    public static final int ALL = AD | LIVE | PGC | COURSE | PREVIEW;
    public static final int DEFAULT = AD;

    private StoryContentFilter() {
    }

    /** Returns the enabled filter bit, or zero when this item should be retained. */
    public static int match(Object item, int mask) {
        String type = gotoOf(item);
        if ("vertical_live".equals(type)) {
            return mask & LIVE;
        }
        if ("vertical_pgc".equals(type)) {
            return mask & PGC;
        }
        if ("vertical_course".equals(type)) {
            return mask & COURSE;
        }
        if ("vertical_preview_av".equals(type) || "vertical_preview_av_v2".equals(type)) {
            return mask & PREVIEW;
        }
        // 9.26 Compose story items: BusinessKind is the authoritative semantic
        // type produced by jaq2 when mapping the wire item (gotoType) to o5q2.
        // It lives in a nested object, so look for the enum by type name rather
        // than relying on an obfuscated field name.
        String business = businessKindOf(item);
        if ("LIVE".equals(business)) {
            return mask & LIVE;
        }
        if ("OGV".equals(business)) {
            return mask & PGC;
        }
        if ("CHEESE".equals(business)) {
            return mask & COURSE;
        }
        if ("AD".equals(business)) {
            // Ads are filtered independently; never classify them as content.
            return 0;
        }
        String itemKind = itemKindOf(item);
        if ("PREVIEW".equals(itemKind)) {
            return mask & PREVIEW;
        }
        return 0;
    }

    public static String gotoOf(Object item) {
        Object value = StoryView.fieldValue(item, "goto");
        if (value instanceof String && !((String) value).isEmpty()) {
            return (String) value;
        }
        // 9.26 Compose story items keep the semantic type in a renamed field
        // (gotoType). Find it by value instead of hard-coding an obfuscated name.
        if (item == null) {
            return "";
        }
        for (Class<?> current = item.getClass();
             current != null && current != Object.class;
             current = current.getSuperclass()) {
            for (Field field : current.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers()) || field.getType() != String.class) {
                    continue;
                }
                try {
                    field.setAccessible(true);
                    Object fieldValue = field.get(item);
                    if (fieldValue instanceof String) {
                        String text = (String) fieldValue;
                        if (isVerticalType(text)) {
                            return text;
                        }
                    }
                } catch (Throwable ignored) {
                    // inaccessible field: continue scanning
                }
            }
        }
        return "";
    }

    static boolean isVerticalType(String value) {
        return "vertical_live".equals(value)
                || "vertical_pgc".equals(value)
                || "vertical_course".equals(value)
                || "vertical_preview_av".equals(value)
                || "vertical_preview_av_v2".equals(value);
    }

    /**
     * Reads the new story item's BusinessKind enum (AD / OGV / LIVE / CHEESE /
     * GAME / UGC / UNKNOWN) from the item or its nested business object.
     * Returns an empty string for legacy items or when unavailable.
     */
    public static String businessKindOf(Object item) {
        return enumFieldDeep(item, "BusinessKind", 1);
    }

    /** Reads the new story item's StoryItemKind enum (VIDEO / LIVE / PREVIEW / ...). */
    public static String itemKindOf(Object item) {
        return enumFieldDeep(item, "StoryItemKind", 0);
    }

    private static String enumFieldDeep(Object item, String kindSuffix, int depth) {
        if (item == null) {
            return "";
        }
        for (Class<?> current = item.getClass();
             current != null && current != Object.class;
             current = current.getSuperclass()) {
            for (Field field : current.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers()) || field.isSynthetic()) {
                    continue;
                }
                Class<?> type = field.getType();
                if (type.isPrimitive() || type.isArray()) {
                    continue;
                }
                try {
                    field.setAccessible(true);
                    Object value = field.get(item);
                    if (value == null) {
                        continue;
                    }
                    String direct = enumConstantName(value, kindSuffix);
                    if (direct != null) {
                        return direct;
                    }
                    if (depth > 0 && isHostObject(value)) {
                        String nested = enumInObject(value, kindSuffix);
                        if (nested != null) {
                            return nested;
                        }
                    }
                } catch (Throwable ignored) {
                    // inaccessible field: continue scanning
                }
            }
        }
        return "";
    }

    private static String enumInObject(Object holder, String kindSuffix) {
        for (Class<?> current = holder.getClass();
             current != null && current != Object.class;
             current = current.getSuperclass()) {
            for (Field field : current.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers()) || field.isSynthetic()) {
                    continue;
                }
                try {
                    field.setAccessible(true);
                    String name = enumConstantName(field.get(holder), kindSuffix);
                    if (name != null) {
                        return name;
                    }
                } catch (Throwable ignored) {
                    // continue scanning
                }
            }
        }
        return null;
    }

    private static String enumConstantName(Object value, String kindSuffix) {
        if (!(value instanceof Enum)) {
            return null;
        }
        String typeName = value.getClass().getName();
        if (typeName.equals(kindSuffix) || typeName.endsWith("$" + kindSuffix)
                || typeName.endsWith("." + kindSuffix)) {
            return ((Enum<?>) value).name();
        }
        return null;
    }

    private static boolean isHostObject(Object value) {
        if (value == null) {
            return false;
        }
        String name = value.getClass().getName();
        return !name.startsWith("java.")
                && !name.startsWith("javax.")
                && !name.startsWith("android.")
                && !name.startsWith("androidx.")
                && !name.startsWith("kotlin.")
                && !name.startsWith("kotlinx.");
    }

    public static String label(int bit) {
        switch (bit) {
            case AD:
                return "广告";
            case LIVE:
                return "直播";
            case PGC:
                return "影视/番剧";
            case COURSE:
                return "课程";
            case PREVIEW:
                return "充电/预览视频";
            default:
                return "其他内容";
        }
    }
}
