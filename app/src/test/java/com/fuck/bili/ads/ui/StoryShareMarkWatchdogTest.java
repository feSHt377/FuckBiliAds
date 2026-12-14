package com.fuck.bili.ads.ui;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/**
 * 分享标记看门狗决策：面板关闭后必须隐藏芯片，绝不能把它重新挂回故事页
 * （issue #7：芯片残留在后续视频上方，只能重启进程恢复）。
 */
public class StoryShareMarkWatchdogTest {

    private static final boolean ALIVE = true;
    private static final boolean DETACHED = false;
    private static final boolean TOP_OK = true;
    private static final boolean ON_TOP = false;

    @Test
    public void panelClosedAfterMoveHidesChip() {
        // 芯片已跟随到面板窗口，现在顶窗回落到故事页 DecorView：
        // 必须隐藏，而不是把芯片重新挂回页面（旧实现在这里复活了芯片）。
        assertEquals(StoryShareMark.WatchdogAction.HIDE,
                StoryShareMark.watchdogAction(ALIVE, DETACHED, true, TOP_OK, true, ON_TOP, 3));
    }

    @Test
    public void panelOpenKeepsChipOnPanelWindow() {
        // 面板独立窗口在顶，芯片已经挂在上面：保持不动。
        assertEquals(StoryShareMark.WatchdogAction.KEEP,
                StoryShareMark.watchdogAction(ALIVE, DETACHED, true, TOP_OK, false, true, 3));
    }

    @Test
    public void panelWindowAppearsMovesChipOntoIt() {
        // 面板独立窗口在顶，芯片还在故事页 DecorView 上：移动过去。
        assertEquals(StoryShareMark.WatchdogAction.MOVE,
                StoryShareMark.watchdogAction(ALIVE, DETACHED, false, TOP_OK, false, false, 1));
    }

    @Test
    public void waitingForPanelWindowKeepsChip() {
        // 触发后面板窗口还没出现（顶窗仍是故事页），宽限期内继续等待。
        assertEquals(StoryShareMark.WatchdogAction.KEEP,
                StoryShareMark.watchdogAction(ALIVE, DETACHED, false, TOP_OK, true, false, 5));
    }

    @Test
    public void missingPanelWindowHidesAfterGracePeriod() {
        // 宽限期（15 tick ≈ 6s）过去仍没有独立面板窗口：限时隐藏，避免残留。
        assertEquals(StoryShareMark.WatchdogAction.HIDE,
                StoryShareMark.watchdogAction(ALIVE, DETACHED, false, TOP_OK, true, false, 16));
    }

    @Test
    public void chipWindowDestroyedHidesChip() {
        // 芯片所在窗口已销毁（parent 还在但视图已脱离窗口）：清理条目。
        assertEquals(StoryShareMark.WatchdogAction.HIDE,
                StoryShareMark.watchdogAction(ALIVE, true, true, TOP_OK, false, false, 2));
    }

    @Test
    public void deadEntryIsNoop() {
        // 条目已被移除：看门狗直接退出，不再做任何事。
        assertEquals(StoryShareMark.WatchdogAction.KEEP,
                StoryShareMark.watchdogAction(false, DETACHED, true, TOP_OK, true, false, 2));
    }

    @Test
    public void noTopWindowKeepsTicking() {
        // 顶窗解析失败：不误杀，等下一轮。
        assertEquals(StoryShareMark.WatchdogAction.KEEP,
                StoryShareMark.watchdogAction(ALIVE, DETACHED, true, false, false, false, 2));
    }
}