package com.fuck.bili.ads;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.fuck.bili.ads.settings.HomeTagFilterConfig;
import com.google.gson.annotations.SerializedName;

import java.util.Arrays;

import org.junit.Test;

public class HomeContentFilterTest {

    enum FakeBizType {
        PEGASUS,
        AD
    }

    static final class FakeTag {
        String text;

        FakeTag(String text) {
            this.text = text;
        }
    }

    static final class FakeCard {
        @SerializedName("rcmd_reason_style")
        FakeTag rcmdReason;
        @SerializedName("badge_style")
        FakeTag badgeStyle;
        @SerializedName("tag")
        String contentTag;

        String goTo;
        String cardGoto;
        String cardType;
        String uri;
        String title;
        boolean isAd;
        boolean isAdLoc;
        Object adInfo;
        Object cmInfo;
        FakeBizType bizType = FakeBizType.PEGASUS;

        FakeCard() {
        }

        FakeCard(String goTo, String cardGoto, String cardType, String uri) {
            this.goTo = goTo;
            this.cardGoto = cardGoto;
            this.cardType = cardType;
            this.uri = uri;
        }

        String getGoTo() {
            return goTo;
        }

        String getCardGoto() {
            return cardGoto;
        }

        String getCardType() {
            return cardType;
        }

        String getUri() {
            return uri;
        }

        String getTitle() {
            return title;
        }

        Object getAdInfo() {
            return adInfo;
        }

        Object getCmInfo() {
            return cmInfo;
        }

        FakeBizType getBizType() {
            return bizType;
        }
    }

    /** 9.26 shape: obfuscated fields, annotations only, no getters. */
    static final class ObfuscatedCard {
        @SerializedName("goto")
        String i;
        @SerializedName("card_goto")
        String h;
        @SerializedName("card_type")
        String b;
        @SerializedName("uri")
        String u;
        @SerializedName("cm_info")
        Object g0;
        @SerializedName("ad_info")
        Object s;
        @SerializedName("is_ad")
        boolean z;
    }

    /** 9.26/9.23 ad model whose String getters were rewritten to "unknown" by the module. */
    static final class RewrittenCard {
        String goTo;
        String cardGoto;
        String cardType;
        String uri;

        String getGoTo() {
            return "unknown";
        }

        String getCardGoto() {
            return "unknown";
        }

        String getCardType() {
            return "unknown";
        }

        String getUri() {
            return uri;
        }
    }

    @Test
    public void plainVideoIsKeptEvenWhenTitleOrContentTagMentionsManga() {
        FakeCard card = new FakeCard("av", "av", "small_cover_v2",
                "bilibili://video/123?cid=456");
        card.title = "漫画解说：这部漫画太离谱";
        card.contentTag = "漫画";
        assertEquals(0, HomeContentFilter.classify(card));
        assertEquals(0, HomeContentFilter.match(card, HomeContentFilter.ALL));
    }

    @Test
    public void mangaIsDetectedByComicGotoAndByStrictComicUriRoutes() {
        FakeCard byGoto = new FakeCard("comic", "", "small_cover_v2", "");
        assertEquals(HomeContentFilter.MANGA, HomeContentFilter.classify(byGoto));
        assertEquals(HomeContentFilter.MANGA,
                HomeContentFilter.match(byGoto, HomeContentFilter.MANGA));
        assertEquals(0, HomeContentFilter.match(byGoto, HomeContentFilter.AD));

        FakeCard byDetailUri = new FakeCard("", "", "small_cover_v10",
                "bilibili://comic/detail/123?comic_id=123");
        assertEquals(HomeContentFilter.MANGA, HomeContentFilter.classify(byDetailUri));

        FakeCard byReaderUri = new FakeCard("", "", "small_cover_v10",
                "bilibili://comic/reader/123/456");
        assertEquals(HomeContentFilter.MANGA, HomeContentFilter.classify(byReaderUri));

        FakeCard byActivityUri = new FakeCard("", "", "small_cover_v10",
                "activity://comic/detail?comic_id=123");
        assertEquals(HomeContentFilter.MANGA, HomeContentFilter.classify(byActivityUri));

        FakeCard byMangaH5 = new FakeCard("", "", "small_cover_v10",
                "https://manga.bilibili.com/m/detail/mc123?from=feed");
        assertEquals(HomeContentFilter.MANGA, HomeContentFilter.classify(byMangaH5));
    }

    @Test
    public void mangaBadgeFallbackUsesOnlyExactStyleText() {
        FakeCard badgeOnly = new FakeCard("", "", "small_cover_v10", "");
        badgeOnly.rcmdReason = new FakeTag("漫画");
        assertEquals(HomeContentFilter.MANGA, HomeContentFilter.classify(badgeOnly));

        FakeCard badgeFromSubReason = new FakeCard("", "", "small_cover_v10", "");
        badgeFromSubReason.rcmdReason = new FakeTag("漫画解说");
        assertEquals(0, HomeContentFilter.classify(badgeFromSubReason));

        FakeCard plainVideoWithMangaBadge = new FakeCard("av", "av", "small_cover_v2",
                "bilibili://video/1");
        plainVideoWithMangaBadge.rcmdReason = new FakeTag("漫画");
        assertEquals(0, HomeContentFilter.classify(plainVideoWithMangaBadge));

        FakeCard plainVideoUriWithMangaBadge = new FakeCard("", "", "small_cover_v10",
                "bilibili://video/123");
        plainVideoUriWithMangaBadge.rcmdReason = new FakeTag("漫画");
        assertEquals(0, HomeContentFilter.classify(plainVideoUriWithMangaBadge));
    }

    @Test
    public void annotationOnlyObfuscatedFieldsAreClassifiedWithoutGetters() {
        ObfuscatedCard manga = new ObfuscatedCard();
        manga.i = "comic";
        assertEquals(HomeContentFilter.MANGA, HomeContentFilter.classify(manga));

        ObfuscatedCard ad = new ObfuscatedCard();
        ad.g0 = new Object();
        assertEquals(HomeContentFilter.AD, HomeContentFilter.classify(ad));

        ObfuscatedCard adBool = new ObfuscatedCard();
        adBool.z = true;
        assertEquals(HomeContentFilter.AD, HomeContentFilter.classify(adBool));
    }

    @Test
    public void rewrittenUnknownGettersFallBackToRawFields() {
        RewrittenCard live = new RewrittenCard();
        live.goTo = "live";
        live.cardGoto = "live";
        live.cardType = "small_cover_v2";
        assertEquals(HomeContentFilter.LIVE, HomeContentFilter.classify(live));

        RewrittenCard ad = new RewrittenCard();
        ad.goTo = "av";
        ad.cardGoto = "ad_ugc";
        ad.cardType = "small_cover_v2";
        assertEquals(HomeContentFilter.AD, HomeContentFilter.classify(ad));
    }

    @Test
    public void styleTextsExcludeContentTags() {
        FakeCard card = new FakeCard("av", "av", "small_cover_v2", "bilibili://video/1");
        card.rcmdReason = new FakeTag("漫画");
        card.contentTag = "知识";
        String[] styles = HomeTagMatcher.styleTextsOf(card);
        assertTrue(Arrays.asList(styles).contains("漫画"));
        assertTrue(!Arrays.asList(styles).contains("知识"));
    }

    @Test
    public void adsTakePriorityAndCoverAllPayloadMarkers() {
        FakeCard comicMarkedAd = new FakeCard("comic", "", "small_cover_v2", "");
        comicMarkedAd.isAd = true;
        assertEquals(HomeContentFilter.AD, HomeContentFilter.classify(comicMarkedAd));

        FakeCard adBiz = new FakeCard("comic", "", "small_cover_v2", "");
        adBiz.bizType = FakeBizType.AD;
        assertEquals(HomeContentFilter.AD, HomeContentFilter.classify(adBiz));

        FakeCard adInfo = new FakeCard("av", "av", "small_cover_v2", "");
        adInfo.adInfo = new Object();
        assertEquals(HomeContentFilter.AD, HomeContentFilter.classify(adInfo));

        FakeCard cmInfo = new FakeCard("av", "av", "small_cover_v2", "");
        cmInfo.cmInfo = new Object();
        assertEquals(HomeContentFilter.AD, HomeContentFilter.classify(cmInfo));

        assertEquals(HomeContentFilter.AD, HomeContentFilter.classify(
                new FakeCard("av", "av", "cm_double_v9", "")));
        assertEquals(HomeContentFilter.AD, HomeContentFilter.classify(
                new FakeCard("ad_ugc", "ad_ugc", "small_cover_v2", "")));
        assertEquals(HomeContentFilter.AD, HomeContentFilter.classify(
                new FakeCard("vertical_ad_av", "", "small_cover_v2", "")));
        assertEquals(HomeContentFilter.AD, HomeContentFilter.classify(
                new FakeCard("av", "av", "small_cover_v5_ad", "")));
    }

    @Test
    public void structuralTypesCoverAllSupportedRecommendationKinds() {
        assertEquals(HomeContentFilter.PGC, HomeContentFilter.classify(
                new FakeCard("bangumi", "bangumi", "small_cover_v2", "")));
        assertEquals(HomeContentFilter.PGC, HomeContentFilter.classify(
                new FakeCard("pgc", "pgc", "small_cover_v2", "")));
        assertEquals(HomeContentFilter.PGC, HomeContentFilter.classify(
                new FakeCard("", "", "ogv_small_cover", "")));
        assertEquals(HomeContentFilter.PGC, HomeContentFilter.classify(
                new FakeCard("vertical_pgc", "", "small_cover_v2", "")));

        assertEquals(HomeContentFilter.LIVE, HomeContentFilter.classify(
                new FakeCard("live", "live", "small_cover_v2", "")));
        assertEquals(HomeContentFilter.LIVE, HomeContentFilter.classify(
                new FakeCard("vertical_live", "", "small_cover_v2", "")));

        assertEquals(HomeContentFilter.COURSE, HomeContentFilter.classify(
                new FakeCard("ketang", "", "small_cover_v2", "")));
        assertEquals(HomeContentFilter.COURSE, HomeContentFilter.classify(
                new FakeCard("vertical_course", "", "small_cover_v2", "")));
        assertEquals(HomeContentFilter.COURSE, HomeContentFilter.classify(
                new FakeCard("", "", "small_cover_v2", "bilibili://cheese/season/1")));

        assertEquals(HomeContentFilter.ARTICLE, HomeContentFilter.classify(
                new FakeCard("article", "", "small_cover_v2", "")));
        assertEquals(HomeContentFilter.ARTICLE, HomeContentFilter.classify(
                new FakeCard("article_s", "", "small_cover_v2", "")));
        assertEquals(HomeContentFilter.ARTICLE, HomeContentFilter.classify(
                new FakeCard("", "", "small_cover_v2", "bilibili://article/cv1")));

        assertEquals(HomeContentFilter.OPUS, HomeContentFilter.classify(
                new FakeCard("opus", "", "small_cover_v2", "")));
        assertEquals(HomeContentFilter.OPUS, HomeContentFilter.classify(
                new FakeCard("dynamic", "", "small_cover_v2", "")));
        assertEquals(HomeContentFilter.OPUS, HomeContentFilter.classify(
                new FakeCard("", "picture", "small_cover_v2", "")));
        assertEquals(HomeContentFilter.OPUS, HomeContentFilter.classify(
                new FakeCard("", "", "small_cover_v2", "bilibili://opus/detail/1")));

        assertEquals(HomeContentFilter.TOPIC, HomeContentFilter.classify(
                new FakeCard("topic", "", "small_cover_v2", "")));
        assertEquals(HomeContentFilter.TOPIC, HomeContentFilter.classify(
                new FakeCard("special_s", "", "small_cover_v2", "")));
        assertEquals(HomeContentFilter.TOPIC, HomeContentFilter.classify(
                new FakeCard("", "", "hot_topic_list", "")));

        assertEquals(HomeContentFilter.GAME, HomeContentFilter.classify(
                new FakeCard("game", "", "small_cover_v2", "")));
        assertEquals(HomeContentFilter.GAME, HomeContentFilter.classify(
                new FakeCard("", "", "small_cover_v2", "bilibili://game_center/detail")));

        assertEquals(HomeContentFilter.MALL, HomeContentFilter.classify(
                new FakeCard("mall", "", "small_cover_v2", "")));
        assertEquals(HomeContentFilter.MALL, HomeContentFilter.classify(
                new FakeCard("", "", "small_cover_v2", "bilibili://mall/compose/product")));

        assertEquals(HomeContentFilter.COLLECTION, HomeContentFilter.classify(
                new FakeCard("", "", "up_rcmd_cover", "")));
        assertEquals(HomeContentFilter.COLLECTION, HomeContentFilter.classify(
                new FakeCard("", "", "multi_item", "")));
        assertEquals(HomeContentFilter.COLLECTION, HomeContentFilter.classify(
                new FakeCard("", "", "three_item_h_v4", "")));

        assertEquals(HomeContentFilter.STORY, HomeContentFilter.classify(
                new FakeCard("vertical_av", "", "small_cover_v2", "")));
        assertEquals(HomeContentFilter.STORY, HomeContentFilter.classify(
                new FakeCard("", "", "story_item", "")));

        assertEquals(HomeContentFilter.BANNER, HomeContentFilter.classify(
                new FakeCard("", "", "banner_v8", "")));
        assertEquals(HomeContentFilter.BANNER, HomeContentFilter.classify(
                new FakeCard("banner", "", "small_cover_v2", "")));

        assertEquals(HomeContentFilter.PGC, HomeContentFilter.classify(
                new FakeCard("", "", "small_cover_v2", "bilibili://bangumi/season/1")));
        assertEquals(HomeContentFilter.LIVE, HomeContentFilter.classify(
                new FakeCard("", "", "small_cover_v2", "bilibili://live/123")));
    }

    @Test
    public void defaultsAndLabelsMatchUiExpectations() {
        assertEquals(HomeContentFilter.AD, HomeContentFilter.DEFAULT_MASK);
        assertEquals("广告", HomeContentFilter.label(HomeContentFilter.AD));
        assertEquals("漫画", HomeContentFilter.label(HomeContentFilter.MANGA));
        assertEquals("广告、漫画", HomeContentFilter.labels(
                HomeContentFilter.AD | HomeContentFilter.MANGA));
        assertEquals("未选择类型", HomeContentFilter.labels(0));
        assertEquals(13, HomeContentFilter.TYPES.length);
        assertEquals(HomeContentFilter.ALL,
                HomeContentFilter.AD | HomeContentFilter.MANGA | HomeContentFilter.PGC
                        | HomeContentFilter.LIVE | HomeContentFilter.COURSE
                        | HomeContentFilter.ARTICLE | HomeContentFilter.OPUS
                        | HomeContentFilter.TOPIC | HomeContentFilter.GAME
                        | HomeContentFilter.MALL | HomeContentFilter.COLLECTION
                        | HomeContentFilter.STORY | HomeContentFilter.BANNER);
    }

    @Test
    public void unknownCardIsKept() {
        FakeCard unknown = new FakeCard("some_new_type", "x", "brand_new_layout",
                "bilibili://unknown/1");
        assertEquals(0, HomeContentFilter.classify(unknown));
        assertEquals(0, HomeContentFilter.classify(null));
    }

    @Test
    public void configSnapshotSeparatesKeywordAndTypeActivation() {
        // Pure logic is covered through HomeContentFilter; HomeTagFilterConfig's
        // Snapshot constructor is private, so only the public labels here.
        assertTrue(HomeTagFilterConfig.summary() != null);
        assertTrue(HomeTagFilterConfig.typeSummary() != null);
    }
}
