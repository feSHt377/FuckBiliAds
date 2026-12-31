package com.fuck.bili.ads;

import java.lang.annotation.Annotation;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Locale;

/**
 * Classifies Pegasus home-feed cards into user-selectable recommendation types.
 *
 * <p>The home feed items are not a stable class hierarchy across host versions:
 * 9.23/9.25 use BasicIndexItem subclasses while 9.26 uses Gson data classes
 * implementing BasePegasusData. All of them expose the same duck-typed getters
 * and/or fields, so this class uses getter-first reflection and falls back to
 * JSON-named fields instead of hard-coding any obfuscated class name.
 *
 * <p>Classification priority is deliberate:
 * <ol>
 *   <li>ad (before everything else: ad cards can carry any other payload);</li>
 *   <li>structural cardType / goto / cardGoto values (e.g. goto=comic,
 *       cardType=ogv_small_cover);</li>
 *   <li>outer URI route (bilibili://comic/..., bilibili://live/..., ...);</li>
 *   <li>visible badge text for manga only (the badge is the server-provided
 *       rcmd_reason_style.text, never the video title or content tags).</li>
 * </ol>
 * Unknown cards return 0 and are always kept.
 */
public final class HomeContentFilter {

    private static final String SERIALIZED_NAME = "com.google.gson.annotations.SerializedName";
    private static final String JSON_FIELD = "com.alibaba.fastjson.annotation.JSONField";

    public static final int AD = 1;
    public static final int MANGA = 1 << 1;
    public static final int PGC = 1 << 2;
    public static final int LIVE = 1 << 3;
    public static final int COURSE = 1 << 4;
    public static final int ARTICLE = 1 << 5;
    public static final int OPUS = 1 << 6;
    public static final int TOPIC = 1 << 7;
    public static final int GAME = 1 << 8;
    public static final int MALL = 1 << 9;
    public static final int COLLECTION = 1 << 10;
    public static final int STORY = 1 << 11;
    public static final int BANNER = 1 << 12;
    public static final int ALL = AD | MANGA | PGC | LIVE | COURSE | ARTICLE | OPUS
            | TOPIC | GAME | MALL | COLLECTION | STORY | BANNER;
    /** Ads are blocked by default; every other type is opt-in. */
    public static final int DEFAULT_MASK = AD;

    /** UI display order. */
    public static final int[] TYPES = {
            AD, MANGA, PGC, LIVE, COURSE, ARTICLE, OPUS,
            TOPIC, GAME, MALL, COLLECTION, STORY, BANNER
    };

    private HomeContentFilter() {
    }

    public static String label(int bit) {
        switch (bit) {
            case AD:
                return "广告";
            case MANGA:
                return "漫画";
            case PGC:
                return "番剧 / 影视";
            case LIVE:
                return "直播";
            case COURSE:
                return "课程";
            case ARTICLE:
                return "专栏 / 文章";
            case OPUS:
                return "动态 / 图文";
            case TOPIC:
                return "话题 / 活动 / 专题";
            case GAME:
                return "游戏";
            case MALL:
                return "会员购 / 商城";
            case COLLECTION:
                return "UP主 / 合集 / 榜单卡";
            case STORY:
                return "竖屏 / 小视频";
            case BANNER:
                return "横幅 / Banner";
            default:
                return "";
        }
    }

    /** Short field/URI examples shown next to each checkbox. */
    public static String example(int bit) {
        switch (bit) {
            case AD:
                return "ad_info / cm_info / cm_* / ad_*";
            case MANGA:
                return "goto=comic / comic、manga 路由 / 漫画角标";
            case PGC:
                return "bangumi / pgc / ogv";
            case LIVE:
                return "goto=live / live 路由";
            case COURSE:
                return "ketang / cheese";
            case ARTICLE:
                return "article / article_s";
            case OPUS:
                return "opus / dynamic / picture";
            case TOPIC:
                return "topic / special_s / 活动专题";
            case GAME:
                return "game / game_center";
            case MALL:
                return "mall / 商城";
            case COLLECTION:
                return "up_* / multi_item / three_item";
            case STORY:
                return "vertical_* / story_item";
            case BANNER:
                return "banner_v8 / banner_single_v8";
            default:
                return "";
        }
    }

    public static String labels(int mask) {
        StringBuilder sb = new StringBuilder();
        int count = 0;
        for (int bit : TYPES) {
            if ((mask & bit) != 0) {
                if (count++ > 0) {
                    sb.append("、");
                }
                sb.append(label(bit));
            }
        }
        return count == 0 ? "未选择类型" : sb.toString();
    }

    /** Returns the first matching category bit, or 0 for an ordinary/unknown card. */
    public static int classify(Object card) {
        if (card == null) {
            return 0;
        }
        try {
            if (isAd(card)) {
                return AD;
            }
            String goTo = text(card, "getGoTo", "getGoto", "goTo", "goto");
            String cardGoto = text(card, "getCardGoto", "cardGoto", "card_goto");
            String cardType = text(card, "getCardType", "cardType", "card_type");
            String uri = text(card, "getUri", "uri");
            String go = lower(goTo);
            String cg = lower(cardGoto);
            String ct = lower(cardType);

            int type = classifyStructural(go, cg, ct);
            if (type != 0) {
                return type;
            }
            type = classifyUri(uri);
            if (type != 0) {
                return type;
            }
            // A server-side "漫画" badge is the fallback for hosts where the
            // content type is not present in goto (e.g. an old custom card).
            // Never run this against the video title or content tags, and
            // never override an explicit non-manga content type.
            if (!isExplicitNonManga(go, cg) && !isExplicitNonMangaUri(uri)
                    && hasStyleText(card, "漫画", "漫畫")) {
                return MANGA;
            }
        } catch (Throwable ignored) {
            // A malformed host card must never break feed rendering.
        }
        return 0;
    }

    /** Returns the matched category bit only when it is enabled in {@code mask}. */
    public static int match(Object card, int mask) {
        if (mask == 0) {
            return 0;
        }
        int bit = classify(card);
        return bit != 0 && (mask & bit) != 0 ? bit : 0;
    }

    // ------------------------------------------------------------- structural

    static int classifyStructural(String go, String cardGoto, String cardType) {
        if (isAdValue(go) || isAdValue(cardGoto) || isAdCardType(cardType)) {
            return AD;
        }
        if ("comic".equals(go) || "manga".equals(go)
                || "comic".equals(cardGoto) || "manga".equals(cardGoto)) {
            return MANGA;
        }
        if (go.startsWith("vertical_")) {
            String suffix = go.substring("vertical_".length());
            if (suffix.contains("ad")) {
                return AD;
            }
            if (suffix.contains("pgc") || suffix.contains("bangumi")
                    || suffix.contains("ogv")) {
                return PGC;
            }
            if (suffix.contains("live")) {
                return LIVE;
            }
            if (suffix.contains("course") || suffix.contains("cheese")) {
                return COURSE;
            }
            return STORY;
        }
        if (equalsAny(go, cardGoto, "bangumi", "bangumi_rcmd", "pgc", "ogv")
                || go.startsWith("bangumi_") || cardGoto.startsWith("bangumi_")
                || "ogv_small_cover".equals(cardType) || cardType.startsWith("ogv_")) {
            return PGC;
        }
        if ("live".equals(go) || "live".equals(cardGoto)
                || go.startsWith("live_") || cardGoto.startsWith("live_")) {
            return LIVE;
        }
        if (equalsAny(go, cardGoto, "ketang", "cheese", "course")
                || go.startsWith("cheese_") || cardGoto.startsWith("cheese_")
                || go.startsWith("ketang_")) {
            return COURSE;
        }
        if (equalsAny(go, cardGoto, "article", "article_s")
                || go.startsWith("article_") || cardGoto.startsWith("article_")) {
            return ARTICLE;
        }
        if (equalsAny(go, cardGoto, "opus", "dynamic", "picture")
                || go.startsWith("opus_") || go.startsWith("dynamic_")
                || cardGoto.startsWith("opus_") || cardGoto.startsWith("dynamic_")) {
            return OPUS;
        }
        if (equalsAny(go, cardGoto, "topic", "special", "special_s", "activity",
                "hot_card", "h5", "hot_detail")
                || go.startsWith("topic_") || cardGoto.startsWith("topic_")
                || go.startsWith("special_") || cardGoto.startsWith("special_")
                || go.startsWith("activity_") || "hot_topic_list".equals(cardType)
                || cardType.startsWith("special_channel") || cardType.startsWith("activity_card")) {
            return TOPIC;
        }
        if ("banner".equals(go) || "banner".equals(cardGoto)
                || cardType.startsWith("banner_") || cardType.startsWith("overseas_banner")
                || "top_stick".equals(cardType)) {
            return BANNER;
        }
        if (equalsAny(go, cardGoto, "game", "game_center", "biligame")
                || go.startsWith("game_") || cardGoto.startsWith("game_")
                || cardType.startsWith("game")) {
            return GAME;
        }
        if (equalsAny(go, cardGoto, "mall", "goods", "product")
                || go.startsWith("mall_") || cardGoto.startsWith("mall_")
                || cardType.startsWith("mall")) {
            return MALL;
        }
        if ("story_item".equals(cardType) || "story_v2".equals(cardType)
                || "story_item".equals(go) || "ai_story".equals(go)) {
            return STORY;
        }
        if (isCollectionCardType(cardType)) {
            return COLLECTION;
        }
        return 0;
    }

    private static boolean isCollectionCardType(String cardType) {
        return "up_rcmd_cover".equals(cardType)
                || "up_small_cover".equals(cardType)
                || "up_card_single_v2".equals(cardType)
                || "multi_item".equals(cardType)
                || "multi_item_h".equals(cardType)
                || "two_item_h_v1".equals(cardType)
                || "three_item_h_v4".equals(cardType)
                || "three_item_h_v5".equals(cardType)
                || "three_item_v1".equals(cardType)
                || "three_item_all_v2".equals(cardType)
                || "rcmd_one_item".equals(cardType)
                || "popular_top_entrance".equals(cardType);
    }

    /** Outer URI classification only; never inspect nested preload/query params. */
    static int classifyUri(String uri) {
        if (uri == null) {
            return 0;
        }
        String value = uri.trim();
        int sep = value.indexOf("://");
        if (sep <= 0) {
            return 0;
        }
        String scheme = value.substring(0, sep).toLowerCase(Locale.ROOT);
        String rest = value.substring(sep + 3);
        int end = rest.length();
        for (int i = 0; i < rest.length(); i++) {
            char c = rest.charAt(i);
            if (c == '?' || c == '#' || c == '/') {
                end = i;
                break;
            }
        }
        String host = rest.substring(0, end).toLowerCase(Locale.ROOT);
        String path = "";
        if (end < rest.length() && rest.charAt(end) == '/') {
            int pathEnd = rest.length();
            int q = rest.indexOf('?', end);
            int h = rest.indexOf('#', end);
            if (q >= 0) {
                pathEnd = q;
            }
            if (h >= 0 && h < pathEnd) {
                pathEnd = h;
            }
            path = rest.substring(end, pathEnd).toLowerCase(Locale.ROOT);
        }
        if ("bilibili".equals(scheme) || "activity".equals(scheme)) {
            if ("comic".equals(host) || "manga".equals(host)) {
                return MANGA;
            }
            if ("bangumi".equals(host) || "pgc".equals(host) || "ogv".equals(host)) {
                return PGC;
            }
            if ("live".equals(host)) {
                return LIVE;
            }
            if ("cheese".equals(host) || "ketang".equals(host)) {
                return COURSE;
            }
            if ("article".equals(host) || "read".equals(host)) {
                return ARTICLE;
            }
            if ("opus".equals(host) || "dynamic".equals(host) || "album".equals(host)) {
                return OPUS;
            }
            if ("story".equals(host)) {
                return STORY;
            }
            if ("topic".equals(host) || "special".equals(host)
                    || "activity_center".equals(host) || "activity".equals(host)) {
                return TOPIC;
            }
            if ("game".equals(host) || "game_center".equals(host) || "biligame".equals(host)) {
                return GAME;
            }
            if ("mall".equals(host)) {
                return MALL;
            }
            if (host.endsWith("bilibili.com")) {
                return classifyBilibiliPath(path);
            }
            return 0;
        }
        if ("http".equals(scheme) || "https".equals(scheme)) {
            if ("manga.bilibili.com".equals(host)) {
                return MANGA;
            }
            if ("live.bilibili.com".equals(host)) {
                return LIVE;
            }
            if (host.endsWith("bilibili.com")) {
                return classifyBilibiliPath(path);
            }
        }
        return 0;
    }

    private static int classifyBilibiliPath(String path) {
        if (path.startsWith("/bangumi")) {
            return PGC;
        }
        if (path.startsWith("/cheese")) {
            return COURSE;
        }
        if (path.startsWith("/read") || path.startsWith("/article")) {
            return ARTICLE;
        }
        if (path.startsWith("/opus") || path.startsWith("/dynamic")) {
            return OPUS;
        }
        if (path.startsWith("/game")) {
            return GAME;
        }
        return 0;
    }

    private static boolean isExplicitNonManga(String go, String cardGoto) {
        if (go.isEmpty() && cardGoto.isEmpty()) {
            return false;
        }
        String[] values = {go, cardGoto};
        for (String value : values) {
            if (value.isEmpty() || "unknown".equals(value)) {
                continue;
            }
            if ("av".equals(value) || "ugc".equals(value)
                    || "vertical_av".equals(value) || "live".equals(value)
                    || "bangumi".equals(value) || "pgc".equals(value)
                    || "ogv".equals(value) || "ketang".equals(value)
                    || "cheese".equals(value) || "article".equals(value)
                    || "article_s".equals(value) || "picture".equals(value)
                    || "opus".equals(value) || "dynamic".equals(value)
                    || "game".equals(value) || "mall".equals(value)
                    || "topic".equals(value) || "special".equals(value)
                    || "special_s".equals(value) || "banner".equals(value)) {
                return true;
            }
        }
        return false;
    }

    // -------------------------------------------------------------------- ads

    static boolean isAd(Object card) {
        try {
            Object biz = invokeNoArg(card, "getBizType");
            if (biz instanceof Enum && "AD".equalsIgnoreCase(((Enum<?>) biz).name())) {
                return true;
            }
        } catch (Throwable ignored) {
            // continue with payload checks
        }
        try {
            Object adInfo = invokeNoArg(card, "getAdInfo");
            if (adInfo != null) {
                return true;
            }
        } catch (Throwable ignored) {
            // not all data classes expose getAdInfo
        }
        try {
            Object cmInfo = invokeNoArg(card, "getCmInfo");
            if (cmInfo != null) {
                return true;
            }
        } catch (Throwable ignored) {
            // optional
        }
        if (bool(card, "isAd", "is_ad", "isAdLoc", "is_ad_loc")) {
            return true;
        }
        try {
            Object adCard = invokeNoArg(card, "isAdCard");
            if (Boolean.TRUE.equals(adCard)) {
                return true;
            }
        } catch (Throwable ignored) {
            // optional
        }
        if (field(card, "adInfo", "ad_info") != null
                || field(card, "cmInfo", "cm_info") != null
                || field(card, "ad_cb") != null) {
            return true;
        }
        return false;
    }

    private static boolean isAdValue(String value) {
        if (value == null || value.isEmpty() || "unknown".equals(value)) {
            return false;
        }
        return "ad".equals(value) || value.startsWith("ad_")
                || "av_ad".equals(value) || "ad_ugc".equals(value)
                || "vertical_ad".equals(value);
    }

    private static boolean isAdCardType(String value) {
        if (value == null || value.isEmpty() || "unknown".equals(value)) {
            return false;
        }
        return "cm".equals(value) || value.startsWith("cm_")
                || "ad".equals(value) || value.startsWith("ad_")
                || "small_cover_v5_ad".equals(value);
    }

    // --------------------------------------------------------------- reflection

    private static String text(Object target, String... methodOrFieldNames) {
        for (String name : methodOrFieldNames) {
            try {
                Object value = invokeNoArg(target, name);
                if (value instanceof CharSequence) {
                    String text = value.toString();
                    if (!"unknown".equalsIgnoreCase(text.trim())) {
                        return text;
                    }
                }
            } catch (Throwable ignored) {
                // try field below
            }
        }
        for (String name : methodOrFieldNames) {
            Object value = field(target, name);
            if (value instanceof CharSequence) {
                String text = value.toString();
                if (!"unknown".equalsIgnoreCase(text.trim())) {
                    return text;
                }
            }
        }
        return null;
    }

    private static Object invokeNoArg(Object target, String methodName) throws Throwable {
        Method method;
        try {
            method = target.getClass().getMethod(methodName);
        } catch (NoSuchMethodException e) {
            method = target.getClass().getDeclaredMethod(methodName);
        }
        method.setAccessible(true);
        return method.invoke(target);
    }

    /** Matches by Java field name or @SerializedName / @JSONField JSON name. */
    private static Object field(Object target, String... names) {
        if (target == null || names == null || names.length == 0) {
            return null;
        }
        for (Class<?> current = target.getClass();
             current != null && current != Object.class;
             current = current.getSuperclass()) {
            for (Field f : current.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers()) || f.isSynthetic()) {
                    continue;
                }
                boolean match = false;
                for (String name : names) {
                    if (f.getName().equals(name) || name.equals(jsonName(f))) {
                        match = true;
                        break;
                    }
                }
                if (!match) {
                    continue;
                }
                try {
                    f.setAccessible(true);
                    Object value = f.get(target);
                    if (value != null) {
                        return value;
                    }
                } catch (Throwable ignored) {
                    // try next field
                }
            }
        }
        return null;
    }

    private static String jsonName(Field field) {
        try {
            for (Annotation annotation : field.getAnnotations()) {
                Class<? extends Annotation> type = annotation.annotationType();
                String typeName = type.getName();
                if (SERIALIZED_NAME.equals(typeName)) {
                    Object value = type.getMethod("value").invoke(annotation);
                    return value instanceof String ? (String) value : null;
                }
                if (JSON_FIELD.equals(typeName)) {
                    Object value = type.getMethod("name").invoke(annotation);
                    return value instanceof String ? (String) value : null;
                }
            }
        } catch (Throwable ignored) {
            // absent / broken annotation
        }
        return null;
    }

    private static boolean bool(Object target, String... fieldNames) {
        for (String name : fieldNames) {
            Object value = field(target, name);
            if (value instanceof Boolean && (Boolean) value) {
                return true;
            }
        }
        return false;
    }

    private static String lower(String value) {
        if (value == null) {
            return "";
        }
        String v = value.trim().toLowerCase(Locale.ROOT);
        return "unknown".equals(v) ? "" : v;
    }

    private static boolean equalsAny(String go, String cardGoto, String... values) {
        for (String value : values) {
            if (value.equals(go) || value.equals(cardGoto)) {
                return true;
            }
        }
        return false;
    }

    /** A non-empty top-level URI that clearly points to another content type vetoes the manga badge fallback. */
    private static boolean isExplicitNonMangaUri(String uri) {
        if (uri == null) {
            return false;
        }
        String value = uri.trim();
        int sep = value.indexOf("://");
        if (sep <= 0) {
            return false;
        }
        String scheme = value.substring(0, sep).toLowerCase(Locale.ROOT);
        String rest = value.substring(sep + 3);
        int end = rest.length();
        for (int i = 0; i < rest.length(); i++) {
            char c = rest.charAt(i);
            if (c == '?' || c == '#' || c == '/') {
                end = i;
                break;
            }
        }
        String host = rest.substring(0, end).toLowerCase(Locale.ROOT);
        String path = "";
        if (end < rest.length() && rest.charAt(end) == '/') {
            int pathEnd = rest.length();
            int q = rest.indexOf('?', end);
            int h = rest.indexOf('#', end);
            if (q >= 0) {
                pathEnd = q;
            }
            if (h >= 0 && h < pathEnd) {
                pathEnd = h;
            }
            path = rest.substring(end, pathEnd).toLowerCase(Locale.ROOT);
        }
        if ("bilibili".equals(scheme) || "activity".equals(scheme)) {
            return "video".equals(host) || "av".equals(host) || "live".equals(host)
                    || "bangumi".equals(host) || "pgc".equals(host) || "ogv".equals(host)
                    || "cheese".equals(host) || "ketang".equals(host)
                    || "article".equals(host) || "read".equals(host)
                    || "opus".equals(host) || "dynamic".equals(host) || "album".equals(host)
                    || "story".equals(host) || "topic".equals(host)
                    || "special".equals(host) || "activity".equals(host)
                    || "activity_center".equals(host) || "game".equals(host)
                    || "game_center".equals(host) || "biligame".equals(host)
                    || "mall".equals(host);
        }
        if ("http".equals(scheme) || "https".equals(scheme)) {
            if ("live.bilibili.com".equals(host)) {
                return true;
            }
            if (host.endsWith("bilibili.com")) {
                return path.startsWith("/video") || path.startsWith("/bangumi")
                        || path.startsWith("/cheese") || path.startsWith("/read")
                        || path.startsWith("/article") || path.startsWith("/opus")
                        || path.startsWith("/dynamic") || path.startsWith("/game")
                        || path.startsWith("/v/");
            }
        }
        return false;
    }

    private static boolean hasStyleText(Object card, String... expected) {
        try {
            for (String text : HomeTagMatcher.styleTextsOf(card)) {
                for (String e : expected) {
                    if (e.equals(text)) {
                        return true;
                    }
                }
            }
        } catch (Throwable ignored) {
            // ignore malformed cards
        }
        return false;
    }

}
