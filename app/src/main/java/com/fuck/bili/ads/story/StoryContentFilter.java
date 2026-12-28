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
