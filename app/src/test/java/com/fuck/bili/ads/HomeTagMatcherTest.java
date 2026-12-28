package com.fuck.bili.ads;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.fuck.bili.ads.settings.HomeTagFilterConfig;

import org.junit.Test;

import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

public class HomeTagMatcherTest {

    @Test
    public void parsesContentTagsFromPlayerPreloadQnFeature() throws Exception {
        String feature = "{"
                + "\"title\":\"标题不应被当成标签\","
                + "\"up_id\":123,"
                + "\"topic\":\"知识\","
                + "\"sub_topic\":\"社会观察\","
                + "\"tag\":\"吃瓜第一线, 勇哥，热点\","
                + "\"ai_tags\":\"知识-社会观察-社会事件,人工智能-aigc\","
                + "\"creation_tags\":\"知识-解读评析\","
                + "\"general_tags\":\"\","
                + "\"ip_tags\":\"\","
                + "\"duration_level\":\"10min+\""
                + "}";
        String preload = "{"
                + "\"expire_time\":1798353600,"
                + "\"dash\":{\"video\":[{\"id\":64,\"note\":\"} not an end\"}]},"
                + "\"audio\":[1,2,3],"
                + "\"qn_feature\":\"" + escapeJson(feature) + "\","
                + "\"extra_info\":{\"asr_language\":\"cmn\"}"
                + "}";
        String uri = "bilibili://video/117790165959628?cid=44475680221&player_height=1080"
                + "&player_preload=" + URLEncoder.encode(preload, "UTF-8")
                + "&trackid=all_0.router";

        List<String> tags = new ArrayList<>();
        HomeTagMatcher.collectPreloadTags(uri, tags);

        assertTrue(tags.contains("知识"));
        assertTrue(tags.contains("社会观察"));
        assertTrue(tags.contains("吃瓜第一线"));
        assertTrue(tags.contains("勇哥"));
        assertTrue(tags.contains("热点"));
        assertTrue(tags.contains("知识-社会观察-社会事件"));
        assertTrue(tags.contains("人工智能-aigc"));
        assertTrue(tags.contains("知识-解读评析"));
        assertFalse(tags.contains("标题不应被当成标签"));
        assertFalse(tags.contains("10min+"));
        assertFalse(tags.contains(""));
        assertEquals(8, tags.size());
    }

    @Test
    public void queryParameterDecodesUrlEncodedValues() throws Exception {
        String value = "{\"a\":\"b&c=d\"}";
        String uri = "bilibili://video/1?foo=1&player_preload="
                + URLEncoder.encode(value, "UTF-8") + "#frag";
        assertEquals(value, HomeTagMatcher.queryParameter(uri, "player_preload"));
        assertNull(HomeTagMatcher.queryParameter(uri, "missing"));
        assertNull(HomeTagMatcher.queryParameter("bilibili://video/1", "player_preload"));
    }

    @Test
    public void malformedPreloadIsIgnored() {
        List<String> tags = new ArrayList<>();
        HomeTagMatcher.collectPreloadTags(null, tags);
        HomeTagMatcher.collectPreloadTags("bilibili://video/1", tags);
        HomeTagMatcher.collectPreloadTags("bilibili://video/1?player_preload=not-json", tags);
        HomeTagMatcher.collectPreloadTags("bilibili://video/1?player_preload=%7B%22qn_feature%22%3A%22%7Bbroken%22%7D", tags);
        assertTrue(tags.isEmpty());
    }

    @Test
    public void exactRuleMatchesWholeTagOnly() {
        HomeTagFilterConfig.Rule exact = new HomeTagFilterConfig.Rule(" 竖屏 ", true);
        assertTrue(exact.matches("竖屏"));
        assertTrue(exact.matches("  竖屏  "));
        assertFalse(exact.matches("竖屏精选"));
        assertFalse(exact.matches("非竖屏"));
        assertFalse(exact.matches(null));
    }

    @Test
    public void containsRuleMatchesKeywordInsideTag() {
        HomeTagFilterConfig.Rule contains = new HomeTagFilterConfig.Rule("游戏", false);
        assertTrue(contains.matches("手机游戏"));
        assertTrue(contains.matches("游戏"));
        assertFalse(contains.matches("知识"));
        assertFalse(contains.matches(""));
    }

    @Test
    public void matchingIsCaseInsensitiveForLatinKeywords() {
        assertTrue(new HomeTagFilterConfig.Rule("cpu-z", false).matches("CPU-Z稳定性测试"));
        assertTrue(new HomeTagFilterConfig.Rule("CPU", true).matches("cpu"));
        assertFalse(new HomeTagFilterConfig.Rule("CPU", true).matches("CPU-Z"));
    }

    @Test
    public void blankRuleIsRejected() {
        try {
            new HomeTagFilterConfig.Rule("   ", false);
            throw new AssertionError("expected IllegalArgumentException");
        } catch (IllegalArgumentException expected) {
            assertEquals("标签不能为空", expected.getMessage());
        }
    }

    @Test
    public void miniJsonReadsOnlyTopLevelStringFields() {
        String json = "{\"a\":{\"k\":\"v\"},\"arr\":[1,{\"x\":\"y\"}],"
                + "\"qn_feature\":\"{\\\"tag\\\":\\\"A,B\\\",\\\"topic\\\":\\\"知识\\\"}\","
                + "\"z\":\"line\\nbreak\"}";
        assertEquals("{\"tag\":\"A,B\",\"topic\":\"知识\"}",
                HomeTagMatcher.MiniJson.topLevelString(json, "qn_feature"));
        Map<String, String> fields = HomeTagMatcher.MiniJson.topLevelStrings(
                "{\"topic\":\"知识\",\"nested\":{\"tag\":\"inner\"},\"tag\":\"A,B\",\"empty\":\"\",\"num\":3}");
        assertEquals("知识", fields.get("topic"));
        assertEquals("A,B", fields.get("tag"));
        assertEquals("", fields.get("empty"));
        assertFalse(fields.containsKey("nested"));
        assertFalse(fields.containsKey("num"));
    }

    @Test
    public void unicodeEscapesInTagTextAreDecoded() {
        String json = "{\"tag\":\"\\u77e5\\u8bc6,\\u6e38\\u620f\"}";
        assertEquals("知识,游戏", HomeTagMatcher.MiniJson.topLevelString(json, "tag"));
    }

    @Test
    public void auxiliaryFooterCardsAreNotContentCards() {
        assertEquals(0, HomeTagMatcher.countContentCards(Arrays.asList(
                new FakeCard("footer_loading", null),
                new FakeCard("pull_down_tip_v2", null),
                null)));
        assertEquals(1, HomeTagMatcher.countContentCards(Arrays.asList(
                new FakeCard("av", "真的视频"),
                new FakeCard("footer_loading", null))));
        assertTrue(HomeTagMatcher.hasLoadingFooter(Arrays.asList(
                new FakeCard("av", "a"), new FakeCard("footer_loading", null))));
        assertFalse(HomeTagMatcher.hasLoadingFooter(Arrays.asList(
                new FakeCard("footer_loading", null), new FakeCard("av", "a"))));
    }

    private static String escapeJson(String value) {
        return value.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    public static final class FakeCard {
        private final String cardType;
        private final String title;

        public FakeCard(String cardType, String title) {
            this.cardType = cardType;
            this.title = title;
        }

        public String getCardType() {
            return cardType;
        }

        public String getTitle() {
            return title;
        }
    }
}
