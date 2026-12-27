package com.fuck.bili.ads;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class HomeGameCenterSniperTest {

    /** Mimics the KHome top-right entry: route stored directly on the item. */
    private static final class TopRightItem {
        String uri;
        int priority;

        TopRightItem(String uri, int priority) {
            this.uri = uri;
            this.priority = priority;
        }
    }

    /** Mimics the nested menu data of the legacy provider. */
    private static final class MenuData {
        String route;
    }

    private static final class LegacyMenuItem {
        MenuData data;
        String title;

        LegacyMenuItem(String route, String title) {
            this.data = new MenuData();
            this.data.route = route;
            this.title = title;
        }
    }

    @Test
    public void khomeListDropsOnlyTheGameCenterEntry() {
        TopRightItem gameCenter = new TopRightItem("bilibili://game_center/home", 1);
        TopRightItem message = new TopRightItem("bilibili://link/im_home", 2);

        List<Object> filtered = HomeGameCenterSniper.withoutGameCenter(
                Arrays.asList(gameCenter, message));

        assertEquals(1, filtered.size());
        assertEquals(message, filtered.get(0));
        assertTrue(HomeGameCenterSniper.referencesGameCenter(gameCenter));
        assertFalse(HomeGameCenterSniper.referencesGameCenter(message));
    }

    @Test
    public void legacyListFindsRouteInsideNestedMenuData() {
        LegacyMenuItem gameCenter = new LegacyMenuItem(
                "action://game_center/home/menu", "游戏中心");
        LegacyMenuItem message = new LegacyMenuItem(
                "action://link/home/menu", "消息");

        List<Object> filtered = HomeGameCenterSniper.withoutGameCenter(
                Arrays.asList(gameCenter, message));

        assertEquals(1, filtered.size());
        assertEquals(message, filtered.get(0));
        assertTrue(HomeGameCenterSniper.referencesGameCenter(gameCenter));
    }

    @Test
    public void sourceListIsNotModifiedInPlace() {
        TopRightItem gameCenter = new TopRightItem("bilibili://game_center/home", 1);
        TopRightItem message = new TopRightItem("bilibili://link/im_home", 2);
        List<TopRightItem> source = new ArrayList<>(Arrays.asList(gameCenter, message));

        List<Object> filtered = HomeGameCenterSniper.withoutGameCenter(source);

        assertEquals(2, source.size());
        assertEquals(1, filtered.size());
        assertEquals(message, filtered.get(0));
    }

    @Test
    public void emptyAndUnrelatedListsStayUntouched() {
        TopRightItem message = new TopRightItem("action://link/home/menu", 2);
        List<Object> filtered = HomeGameCenterSniper.withoutGameCenter(
                Arrays.asList(message));
        assertEquals(1, filtered.size());
        assertEquals(message, filtered.get(0));

        assertTrue(HomeGameCenterSniper.withoutGameCenter(new ArrayList<>()).isEmpty());
        assertFalse(HomeGameCenterSniper.referencesGameCenter(null));
        assertFalse(HomeGameCenterSniper.referencesGameCenter("action://link/home/menu"));
    }
}
