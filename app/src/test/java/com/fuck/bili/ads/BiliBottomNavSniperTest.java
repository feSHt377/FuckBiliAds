package com.fuck.bili.ads;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

public class BiliBottomNavSniperTest {

    @Test
    public void mallTabHonoursItsSwitch() {
        assertTrue(BiliBottomNavSniper.matches("bilibili://mall/home", true, false));
        assertFalse(BiliBottomNavSniper.matches("bilibili://mall/home", false, false));
    }

    @Test
    public void publishTabHonoursItsSwitch() {
        assertTrue(BiliBottomNavSniper.matches("bilibili://uper/center_plus", false, true));
        assertFalse(BiliBottomNavSniper.matches("bilibili://uper/center_plus", false, false));
        assertFalse(BiliBottomNavSniper.matches("bilibili://uper/center_plus", true, false));
    }

    @Test
    public void chineseLabelsActAsFallback() {
        assertTrue(BiliBottomNavSniper.matches("会员购", true, false));
        assertTrue(BiliBottomNavSniper.matches("发布", false, true));
        assertFalse(BiliBottomNavSniper.matches("发布", true, false));
    }

    @Test
    public void unrelatedTabsAreKept() {
        assertFalse(BiliBottomNavSniper.matches("bilibili://home", true, true));
        assertFalse(BiliBottomNavSniper.matches("我的", true, true));
        assertFalse(BiliBottomNavSniper.matches(null, true, true));
    }

    @Test
    public void themeIconsFollowKeptTabsWhenBothHidden() {
        List<String> icons = Arrays.asList("home", "follow", "publish", "mall", "mine");
        // 首页, 关注, 我的 remain; the themed publish icon must not land on 关注.
        assertEquals(Arrays.asList("home", "follow", "mine"),
                BiliBottomNavSniper.selectTailIcons(icons, new int[]{0, 1, 4}, 5));
    }

    @Test
    public void themeIconsFollowKeptTabsWhenOnlyMallHidden() {
        List<String> icons = Arrays.asList("home", "follow", "publish", "mall", "mine");
        assertEquals(Arrays.asList("home", "follow", "publish", "mine"),
                BiliBottomNavSniper.selectTailIcons(icons, new int[]{0, 1, 2, 4}, 5));
    }

    @Test
    public void themeIconsFollowKeptTabsWhenOnlyPublishHidden() {
        List<String> icons = Arrays.asList("home", "follow", "publish", "mall", "mine");
        assertEquals(Arrays.asList("home", "follow", "mall", "mine"),
                BiliBottomNavSniper.selectTailIcons(icons, new int[]{0, 1, 3, 4}, 5));
    }

    @Test
    public void themeIconSelectionFallsBackOnMismatchedSource() {
        List<String> icons = Arrays.asList("home", "follow", "publish", "mine");
        assertSame(icons, BiliBottomNavSniper.selectTailIcons(icons, new int[]{0, 1, 2}, 5));
    }

    @Test
    public void themeIconSelectionDropsEmptyPaths() {
        List<String> icons = Arrays.asList("home", "", "publish", "", "mine");
        assertEquals(Arrays.asList("home", "mine"),
                BiliBottomNavSniper.selectTailIcons(icons, new int[]{0, 4}, 5));
    }
}
