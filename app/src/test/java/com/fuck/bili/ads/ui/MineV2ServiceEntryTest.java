package com.fuck.bili.ads.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

/**
 * Guards the structural lookups and copy-on-write injection used by mineV2.
 *
 * <p>Host class names in this path are stable models ({@code MenuGroupV2}) but
 * the state class and Compose event class are obfuscated, so the production
 * code only uses field types, generic list element types and method shapes.
 */
public class MineV2ServiceEntryTest {

    static final class FakeItem {
        long id;
        String title;
        String uri;
        String icon;
        int iconResId;
        int visible;
        int needLogin;

        FakeItem() {
        }

        FakeItem(long id, String title, String uri, int iconResId) {
            this.id = id;
            this.title = title;
            this.uri = uri;
            this.iconResId = iconResId;
            this.visible = 1;
            this.needLogin = 0;
        }
    }

    static final class FakeGroup {
        String title;
        List<String> tags = new ArrayList<>();
        List<FakeItem> itemList = new ArrayList<>();
        int viewType;

        FakeGroup() {
        }

        FakeGroup(String title, int viewType, FakeItem... items) {
            this.title = title;
            this.viewType = viewType;
            for (FakeItem item : items) {
                itemList.add(item);
            }
        }
    }

    static final class FakeEvent {
        FakeItem a;
        int b;

        FakeEvent(FakeItem a, int b) {
            this.a = a;
            this.b = b;
        }
    }

    static final class UnrelatedEvent {
        String a = "x";
    }

    /** Mirrors a data class with generated copy$default but minimal fields. */
    static final class CopyItem {
        long id;
        String title;
        String uri;
        int iconResId;
        int visible;

        CopyItem() {
        }

        CopyItem(long id, String title, String uri, int iconResId, int visible) {
            this.id = id;
            this.title = title;
            this.uri = uri;
            this.iconResId = iconResId;
            this.visible = visible;
        }

        static CopyItem copy$default(CopyItem self, long id, String title, String uri,
                                     int iconResId, int visible, int mask, Object marker) {
            return new CopyItem(
                    (mask & 1) != 0 ? self.id : id,
                    (mask & 2) != 0 ? self.title : title,
                    (mask & 4) != 0 ? self.uri : uri,
                    (mask & 8) != 0 ? self.iconResId : iconResId,
                    (mask & 16) != 0 ? self.visible : visible);
        }
    }

    static final class CopyGroup {
        String title;
        List<CopyItem> itemList = new ArrayList<>();
        int viewType;
    }

    private static FakeItem hostSettings() {
        return new FakeItem(10L, "设置", MineV2ServiceEntry.HOST_SETTINGS_URI, 2131235769);
    }

    @Test
    public void injectsCopyOfHostSettingsAfterTemplateWithoutMutatingHost() {
        FakeItem template = hostSettings();
        FakeGroup hostGroup = new FakeGroup("服务", 3, template,
                new FakeItem(11L, "其他", "bilibili://other", 7));
        hostGroup.tags.add("keep-me");
        List<Object> groups = new ArrayList<>();
        groups.add(hostGroup);

        List<Object> result = MineV2ServiceEntry.injectGroups(
                groups, FakeGroup.class, FakeItem.class);

        assertNotNull(result);
        assertNotSame(groups, result);
        assertEquals(1, groups.size());
        assertSame(hostGroup, groups.get(0));
        assertEquals(2, hostGroup.itemList.size());
        assertSame(template, hostGroup.itemList.get(0));

        FakeGroup injectedGroup = (FakeGroup) result.get(0);
        assertNotSame(hostGroup, injectedGroup);
        assertEquals("服务", injectedGroup.title);
        assertEquals(3, injectedGroup.viewType);
        assertEquals(hostGroup.tags, injectedGroup.tags);
        assertEquals(3, injectedGroup.itemList.size());

        FakeItem ours = injectedGroup.itemList.get(1);
        assertNotSame(template, ours);
        assertEquals(MineV2ServiceEntry.ITEM_ID, ours.id);
        assertEquals(MineV2ServiceEntry.ITEM_TITLE, ours.title);
        assertEquals(MineV2ServiceEntry.SETTINGS_URI, ours.uri);
        assertEquals(template.iconResId, ours.iconResId);
        assertEquals(template.visible, ours.visible);
        assertEquals(template.needLogin, ours.needLogin);
        assertEquals("bilibili://other", injectedGroup.itemList.get(2).uri);
    }

    @Test
    public void injectionIsIdempotentByUri() {
        FakeGroup hostGroup = new FakeGroup("服务", 3, hostSettings());
        List<Object> groups = new ArrayList<>();
        groups.add(hostGroup);
        List<Object> first = MineV2ServiceEntry.injectGroups(
                groups, FakeGroup.class, FakeItem.class);
        assertNotNull(first);

        assertNull(MineV2ServiceEntry.injectGroups(first, FakeGroup.class, FakeItem.class));
    }

    @Test
    public void injectionIsIdempotentById() {
        FakeItem ours = new FakeItem(MineV2ServiceEntry.ITEM_ID, "FuckBiliAds",
                "bilibili://fuckbiliads/other", 1);
        FakeGroup group = new FakeGroup("服务", 3, ours);
        List<Object> groups = new ArrayList<>();
        groups.add(group);

        assertNull(MineV2ServiceEntry.injectGroups(groups, FakeGroup.class, FakeItem.class));
    }

    @Test
    public void noHostSettingsTemplateLeavesHostStateAlone() {
        FakeGroup group = new FakeGroup("服务", 3,
                new FakeItem(11L, "其他", "bilibili://other", 7));
        List<Object> groups = new ArrayList<>();
        groups.add(group);

        assertNull(MineV2ServiceEntry.injectGroups(groups, FakeGroup.class, FakeItem.class));
        assertEquals(1, group.itemList.size());
    }

    @Test
    public void skipsEmptyGroupList() {
        assertNull(MineV2ServiceEntry.injectGroups(
                new ArrayList<>(), FakeGroup.class, FakeItem.class));
    }

    @Test
    public void usesKotlinDataClassCopyDefaultWhenAvailable() {
        CopyItem template = new CopyItem(10L, "设置",
                MineV2ServiceEntry.HOST_SETTINGS_URI, 99, 1);
        CopyGroup group = new CopyGroup();
        group.title = "服务";
        group.viewType = 2;
        group.itemList.add(template);
        List<Object> groups = new ArrayList<>();
        groups.add(group);

        List<Object> result = MineV2ServiceEntry.injectGroups(
                groups, CopyGroup.class, CopyItem.class);

        assertNotNull(result);
        CopyGroup copy = (CopyGroup) result.get(0);
        assertEquals(2, copy.itemList.size());
        CopyItem ours = copy.itemList.get(1);
        assertEquals(MineV2ServiceEntry.ITEM_ID, ours.id);
        assertEquals(MineV2ServiceEntry.ITEM_TITLE, ours.title);
        assertEquals(MineV2ServiceEntry.SETTINGS_URI, ours.uri);
        assertEquals(99, ours.iconResId);
        assertEquals(1, ours.visible);
        assertEquals(1, group.itemList.size());
    }

    @Test
    public void findsClickedItemThroughEventFieldType() {
        FakeItem item = hostSettings();
        assertSame(item, MineV2ServiceEntry.findEventItem(
                new FakeEvent(item, 2), FakeItem.class));
        assertNull(MineV2ServiceEntry.findEventItem(
                new UnrelatedEvent(), FakeItem.class));
        assertNull(MineV2ServiceEntry.findEventItem(null, FakeItem.class));
    }

    @Test
    public void eventWithNullItemDoesNotMatch() {
        assertNull(MineV2ServiceEntry.findEventItem(
                new FakeEvent(null, 0), FakeItem.class));
        assertFalse(MineV2ServiceEntry.SETTINGS_URI.equals(
                new UnrelatedEvent().a));
    }
}
