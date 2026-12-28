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

        public static Object A(FakeFeedScope scope, List<Object> list, int i, PreloadReason reason,
                               boolean z1, boolean z2, boolean z3, String s1, Integer i1,
                               Object o1, Object o2, String s2, Object o3, Object o4, Object o5,
                               boolean b1, boolean b2, Object state, boolean z4, Object unused) {
            return null;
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
}
