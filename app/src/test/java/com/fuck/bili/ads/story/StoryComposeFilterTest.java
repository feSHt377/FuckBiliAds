package com.fuck.bili.ads.story;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.lang.reflect.Method;
import java.util.List;

public class StoryComposeFilterTest {

    interface PreloadReason {
    }

    interface Continuation {
    }

    static final class FakeFeedScope {
        public Object s(List<Object> list, Integer index, boolean z1, PreloadReason reason,
                        boolean z2, boolean z3, String s1, Integer i1, Object o1, Object o2,
                        String s2, Object o3, Object o4, Object o5, Boolean b1, Boolean b2,
                        Continuation continuation) {
            return null;
        }

        public static void A(FakeFeedScope scope, List<Object> list, int i, PreloadReason reason,
                             boolean z1, boolean z2, boolean z3, String s1, Integer i1,
                             Object o1, Object o2, String s2, Object o3, Object o4, Object o5,
                             boolean b1, boolean b2, Object state, boolean z4, Object unused) {
        }
    }

    static final class NotFeedScope {
        public Object s(List<Object> list, int index) {
            return null;
        }
    }

    static final class RenamedStoryItem {
        @SuppressWarnings("unused")
        private final String f;
        @SuppressWarnings("unused")
        private final String T;

        RenamedStoryItem(String type, String adJson) {
            this.f = type;
            this.T = adJson;
        }
    }

    enum BusinessKind {
        AD, OGV, CHEESE, LIVE, GAME, UGC, UNKNOWN
    }

    enum StoryItemKind {
        VIDEO, LIVE, IMAGE, PREVIEW, PLACEHOLDER, UNKNOWN
    }

    static final class BusinessHolder {
        @SuppressWarnings("unused")
        private final BusinessKind d;

        BusinessHolder(BusinessKind kind) {
            this.d = kind;
        }
    }

    /** Mimics 9.26 o5q2: gotoType may be absent/renamed, BusinessKind is nested. */
    static final class NewStoryItem {
        @SuppressWarnings("unused")
        private final String f;
        @SuppressWarnings("unused")
        private final BusinessHolder g;
        @SuppressWarnings("unused")
        private final StoryItemKind b;

        NewStoryItem(String type, BusinessKind business, StoryItemKind kind) {
            this.f = type;
            this.g = new BusinessHolder(business);
            this.b = kind;
        }
    }

    @Test
    public void feedScopeUpdateMethodIsMatchedByShapeNotName() {
        Method update = StoryComposeFilter.findUpdateMethod(FakeFeedScope.class);
        assertNotNull(update);
        assertEquals("s", update.getName());
        assertEquals(17, update.getParameterCount());
        assertNull(StoryComposeFilter.findUpdateMethod(NotFeedScope.class));
        assertNull(StoryComposeFilter.findUpdateMethod(null));
    }

    @Test
    public void feedScopeStaticBridgeIsMatchedByShape() {
        Method bridge = StoryComposeFilter.findBridgeMethod(FakeFeedScope.class);
        assertNotNull(bridge);
        assertEquals("A", bridge.getName());
        assertEquals(void.class, bridge.getReturnType());
        assertEquals(20, bridge.getParameterCount());
        assertNull(StoryComposeFilter.findBridgeMethod(NotFeedScope.class));
        assertNull(StoryComposeFilter.findBridgeMethod(null));
    }

    @Test
    public void renamedFieldContentTypeIsRemovedWhenEnabled() {
        Object pgc = new RenamedStoryItem("vertical_pgc", null);
        assertEquals("影视/番剧", StoryComposeFilter.removalReason(pgc, StoryContentFilter.PGC));
        assertNull(StoryComposeFilter.removalReason(pgc, StoryContentFilter.LIVE));
        assertNull(StoryComposeFilter.removalReason(pgc, 0));
        Object normal = new RenamedStoryItem("vertical_av", null);
        assertNull(StoryComposeFilter.removalReason(normal, StoryContentFilter.ALL));
    }

    @Test
    public void adInfoJsonMarkerIsDetectedInAnyStringField() {
        Object ad = new RenamedStoryItem("vertical_av", "{\"feedIsAd\":true,\"avid\":1}");
        assertTrue(StoryComposeFilter.isAdItem(ad));
        assertEquals("广告", StoryComposeFilter.removalReason(ad, 0));
        assertFalse(StoryComposeFilter.isAdItem(new RenamedStoryItem("vertical_av", null)));
        assertTrue(StoryComposeFilter.containsFeedIsAdTrue("{\"feedIsAd\": 1}"));
        assertTrue(StoryComposeFilter.containsFeedIsAdTrue("{\"is_ad\":1}"));
        assertFalse(StoryComposeFilter.containsFeedIsAdTrue("{\"feedIsAd\":false}"));
        assertFalse(StoryComposeFilter.containsFeedIsAdTrue(null));
    }

    @Test
    public void businessKindOgvIsRemovedAsPgcEvenWithoutGotoType() {
        Object pgc = new NewStoryItem(null, BusinessKind.OGV, StoryItemKind.VIDEO);
        assertEquals("OGV", StoryContentFilter.businessKindOf(pgc));
        assertEquals(StoryContentFilter.PGC,
                StoryContentFilter.match(pgc, StoryContentFilter.ALL));
        assertEquals("影视/番剧",
                StoryComposeFilter.removalReason(pgc, StoryContentFilter.PGC));
        assertNull(StoryComposeFilter.removalReason(pgc, StoryContentFilter.LIVE));
    }

    @Test
    public void businessKindAdIsDetectedAsAdWithoutJsonMarker() {
        Object ad = new NewStoryItem("vertical_ad_av", BusinessKind.AD, StoryItemKind.VIDEO);
        assertEquals("AD", StoryContentFilter.businessKindOf(ad));
        assertTrue(StoryComposeFilter.isAdItem(ad));
        assertEquals("广告", StoryComposeFilter.removalReason(ad, 0));
        assertEquals(0, StoryContentFilter.match(ad, StoryContentFilter.ALL));
    }

    @Test
    public void businessKindLiveAndPreviewKindsAreMapped() {
        Object live = new NewStoryItem(null, BusinessKind.LIVE, StoryItemKind.LIVE);
        assertEquals(StoryContentFilter.LIVE,
                StoryContentFilter.match(live, StoryContentFilter.ALL));
        Object preview = new NewStoryItem(null, BusinessKind.UGC, StoryItemKind.PREVIEW);
        assertEquals("PREVIEW", StoryContentFilter.itemKindOf(preview));
        assertEquals(StoryContentFilter.PREVIEW,
                StoryContentFilter.match(preview, StoryContentFilter.ALL));
        Object cheese = new NewStoryItem("vertical_course", BusinessKind.CHEESE, StoryItemKind.VIDEO);
        assertEquals(StoryContentFilter.COURSE,
                StoryContentFilter.match(cheese, StoryContentFilter.ALL));
    }
}
