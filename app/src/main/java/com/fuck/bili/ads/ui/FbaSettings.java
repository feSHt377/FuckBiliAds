package com.fuck.bili.ads.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import com.fuck.bili.ads.BuildConfig;
import com.fuck.bili.ads.BiliBottomNavSniper;
import com.fuck.bili.ads.BiliUpdateSniper;
import com.fuck.bili.ads.HomeContentFilter;
import com.fuck.bili.ads.HomeTagMatcher;
import com.fuck.bili.ads.core.Host;
import com.fuck.bili.ads.settings.HomeTagFilterConfig;
import com.fuck.bili.ads.settings.HomeTagFilterSettings;
import com.fuck.bili.ads.story.StoryAdFilter;
import com.fuck.bili.ads.story.StoryAdSniper;
import com.fuck.bili.ads.story.StoryContentFilter;
import com.fuck.bili.ads.story.StoryDebug;
import com.fuck.bili.ads.story.StoryDiag;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.Charset;

/**
 * The module's settings page, rendered inside the host process.
 *
 * <p>Everything is built from framework widgets on purpose: no host resources,
 * no androidx types (the module bundles its own copies, which would not be
 * assignable to the host's classes). Colours follow Bilibili's palette so the
 * page looks native next to 更多服务.
 */
public final class FbaSettings {

    private static final int ACCENT = 0xFFFB7299;

    /**
     * One palette per theme. Every colour the page draws comes from here so the
     * light and dark pages stay consistent; the values follow Bilibili's own
     * dark surfaces instead of Android's grey defaults.
     */
    private static final class Theme {
        final boolean night;
        final int bg;
        final int card;
        final int stroke;
        final int title;
        final int sub;
        final int divider;
        final int accent;
        final int track;
        final int arrow;
        final int band;

        Theme(boolean night) {
            this.night = night;
            this.accent = ACCENT;
            if (night) {
                bg = 0xFF0E0F11;
                card = 0xFF1A1B1E;
                stroke = 0x1FFFFFFF;
                title = 0xFFE3E5E7;
                sub = 0xFF8F949C;
                divider = 0x1AFFFFFF;
                track = 0x4DFB7299;
                arrow = 0xFFA9AEB6;
                band = 0x1FFB7299;
            } else {
                bg = 0xFFF3F4F6;
                card = 0xFFFFFFFF;
                stroke = 0x0F000000;
                title = 0xFF18191C;
                sub = 0xFF9499A0;
                divider = 0x12000000;
                track = 0x33FB7299;
                arrow = 0xFF7C828A;
                band = 0x0FFB7299;
            }
        }
    }

    private static final Charset UTF8 = Charset.forName("UTF-8");

    private static Dialog current;

    private FbaSettings() {
    }

    public static void show(Context context) {
        if (context == null) {
            return;
        }
        if (current != null) {
            if (isDialogUsable(current)) {
                return;
            }
            // The host task/activity may have been rebuilt (for example by the
            // module-update auto restart) while the dialog was open. The old
            // Dialog's isShowing() can stay true even though its window and
            // activity are gone, which used to block every later open().
            Dialog stale = current;
            current = null;
            try {
                if (stale.isShowing()) {
                    stale.dismiss();
                }
            } catch (Throwable ignored) {
                // already detached
            }
        }
        if (activityOf(context) == null) {
            Toast.makeText(context, "请在哔哩哔哩内打开设置", Toast.LENGTH_SHORT).show();
            return;
        }
        HomeTagFilterConfig.init(context);
        try {
            final boolean night = isNight(context);
            final Theme theme = new Theme(night);
            final int bg = theme.bg;
            final int titleColor = theme.title;
            final int subColor = theme.sub;
            final int divider = theme.divider;

            final Dialog dialog = new Dialog(context, night
                    ? android.R.style.Theme_DeviceDefault_NoActionBar
                    : android.R.style.Theme_DeviceDefault_Light_NoActionBar);
            current = dialog;
            dialog.setOnDismissListener(d -> {
                if (current == d) {
                    current = null;
                }
            });

            LinearLayout root = new LinearLayout(context);
            root.setOrientation(LinearLayout.VERTICAL);
            root.setBackgroundColor(bg);

            root.addView(buildTopBar(context, dialog, titleColor, subColor, night));

            ScrollView scroll = new ScrollView(context);
            LinearLayout content = new LinearLayout(context);
            content.setOrientation(LinearLayout.VERTICAL);
            content.setPadding(0, 0, 0, dp(context, 28));
            scroll.addView(content, new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            root.addView(scroll, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

            // ---- 广告拦截 ----
            LinearLayout adCard = card(context, theme);
            cardHeader(context, adCard, theme, "广告拦截",
                    "默认全部开启；关闭后对应广告恢复，重启宿主生效");
            adCard.addView(switchRow(context, "跳过开屏广告",
                    "拦截商业 / 品牌 / 运营开屏请求，并隐藏已缓存的广告开屏页",
                    FbaPrefs.blockSplash(), theme, checked -> FbaPrefs.setBlockSplash(checked)));
            adCard.addView(switchRow(context, "主页信息流广告",
                    "隐藏推荐流中的广告卡片与推广内容",
                    FbaPrefs.blockFeed(), theme, checked -> FbaPrefs.setBlockFeed(checked)));
            adCard.addView(switchRow(context, "播放页与暂停页广告",
                    "屏蔽播放页关联推广与暂停时的广告浮层",
                    FbaPrefs.blockPlay(), theme, checked -> FbaPrefs.setBlockPlay(checked)));
            if (!Host.isHd()) {
                adCard.addView(switchRow(context, "直播间广告",
                        "隐藏直播间列表与房间内的推广位",
                        FbaPrefs.blockLive(), theme, checked -> FbaPrefs.setBlockLive(checked)));
            }
            adCard.addView(switchRow(context, "关注页动态广告",
                    "从关注动态列表里移除广告条目",
                    FbaPrefs.blockFollow(), theme, checked -> FbaPrefs.setBlockFollow(checked)));
            addCard(content, context, adCard);

            if (!Host.isHd()) {
                addCard(content, context, homeRecommendCard(context, theme));
                addCard(content, context, storyCard(context, theme));
            }

            // ---- 界面与手势 ----
            LinearLayout gestureCard = card(context, theme);
            cardHeader(context, gestureCard, theme, "界面与手势",
                    "底边栏入口与常用手势；底边栏修改需重启宿主生效");
            gestureCard.addView(switchRow(context, "隐藏「会员购」入口",
                    "从底边栏移除会员购 tab",
                    FbaPrefs.navHideMall(), theme,
                    checked -> {
                        FbaPrefs.setNavHideMall(checked);
                        promptRestart(context);
                    }));
            gestureCard.addView(switchRow(context, "隐藏「+」发布入口",
                    "从底边栏移除发布入口；默认保留，很多人需要使用",
                    FbaPrefs.navHidePublish(), theme,
                    checked -> {
                        FbaPrefs.setNavHidePublish(checked);
                        promptRestart(context);
                    }));
            gestureCard.addView(switchRow(context, "隐藏右上角「游戏中心」",
                    "从首页右上角移除游戏中心入口；默认保留，重载主界面后生效",
                    FbaPrefs.homeHideGameCenter(), theme,
                    checked -> {
                        FbaPrefs.setHomeHideGameCenter(checked);
                        promptRestart(context, "右上角游戏中心入口");
                    }));
            gestureCard.addView(switchRow(context, "长按复制简介",
                    "关闭后长按简介不再复制，连宿主的「已复制」提示一并屏蔽",
                    FbaPrefs.descCopy(), theme,
                    checked -> FbaPrefs.setDescCopy(checked)));
            if (!Host.isHd()) {
                gestureCard.addView(switchRow(context, "竖屏点头像进入 UP 主页（实验）",
                        "在小视频竖屏页点击 UP 头像直接打开主页；默认关闭",
                        FbaPrefs.storyAvatarJump(), theme,
                        checked -> FbaPrefs.setStoryAvatarJump(checked)));
            }
            addCard(content, context, gestureCard);

            // ---- 启动页 ----
            LinearLayout splashCard = card(context, theme);
            cardHeader(context, splashCard, theme, "启动页", "开屏外观设置，下次启动生效");
            splashCard.addView(actionRow(context, "启动页配色",
                    splashThemeLabel() + " · 可选择跟随系统、浅色或深色",
                    theme, v -> chooseSplashTheme(context)));
            splashCard.addView(switchRow(context, "隐藏品牌开屏立绘",
                    "隐藏「22娘/33娘」本地立绘，不影响广告拦截；默认关闭",
                    FbaPrefs.brandSplashBlock(), theme,
                    checked -> FbaPrefs.setBrandSplashBlock(checked)));
            splashCard.addView(switchRow(context, "启动时显示加载提示",
                    "进入宿主后 Toast 显示各功能安装结果；默认关闭",
                    FbaPrefs.bootToast(), theme,
                    checked -> FbaPrefs.setBootToast(checked)));
            addCard(content, context, splashCard);

            // ---- 模块更新 ----
            LinearLayout updateCard = card(context, theme);
            cardHeader(context, updateCard, theme, "模块更新", "通过 GitHub Releases 检查新版本");
            UpdateChecker.Release update = UpdateChecker.available();
            if (update != null) {
                updateCard.addView(updateBanner(context, update, theme));
            }
            updateCard.addView(switchRow(context, "启动时自动检查更新",
                    "冷启动约 12 秒后查询一次，6 小时内不重复",
                    FbaPrefs.updateAuto(), theme, checked -> FbaPrefs.setUpdateAuto(checked)));
            updateCard.addView(switchRow(context, "接收测试版更新",
                    "将 pre-release 纳入更新检查；关闭后只检查正式版",
                    FbaPrefs.updatePrerelease(), theme,
                    checked -> FbaPrefs.setUpdatePrerelease(checked)));
            updateCard.addView(infoRow(context, "当前安装版本", UpdateChecker.currentVersion(), theme));
            updateCard.addView(infoRow(context, "最近检查结果", UpdateChecker.latestLabel(), theme));
            updateCard.addView(actionRow(context, "立即检查更新", UpdateChecker.statusHint(), theme,
                    v -> UpdateChecker.check(context, true)));
            updateCard.addView(actionRow(context, "查看全部版本", "打开 GitHub Releases 页面", theme,
                    v -> UpdateChecker.openReleasePage(context)));
            addCard(content, context, updateCard);

            // ---- B站内置更新 ----
            LinearLayout hostUpdateCard = card(context, theme);
            cardHeader(context, hostUpdateCard, theme, "B站更新",
                    "接管宿主内置更新；默认走官方安装");
            hostUpdateCard.addView(switchRow(context, "更新包转交 LSPatch 修补",
                    "关闭：走 B 站官方下载与安装（Root + LSPosed 用户建议关闭）。\n开启：保存到 Download/FuckBiliAds/ 并尝试用 LSPatch 打开安装包，需在 LSPatch 内确认修补与安装。",
                    FbaPrefs.hostUpdateLspatch(), theme,
                    checked -> FbaPrefs.setHostUpdateLspatch(checked)));
            addCard(content, context, hostUpdateCard);

            // ---- 调试工具 ----
            LinearLayout debugCard = card(context, theme);
            cardHeader(context, debugCard, theme, "调试工具", "仅在排查问题时使用");
            if (!Host.isHd()) {
                debugCard.addView(actionRow(context, "标记当前小视频条目",
                        "将当前可见条目的 aid、cid、adInfo 写入日志", theme,
                        v -> markCurrent(context)));
            }
            debugCard.addView(actionRow(context, "复制当前页面诊断",
                    "复制页面结构快照，便于反馈问题", theme, v -> copySnapshot(context)));
            debugCard.addView(switchRow(context, "记录详细日志",
                    "记录每轮可见条目判定，可能增加日志量；默认关闭",
                    FbaPrefs.verbose(), theme, checked -> FbaPrefs.setVerbose(checked)));
            debugCard.addView(actionRow(context, "测试宿主 Toast",
                    "验证能否使用 B 站自身的 Toast 提示", theme, v -> testToast(context)));
            if (!Host.isHd()) {
                debugCard.addView(actionRow(context, "测试广告剔除提示",
                        FbaPrefs.storyFilterOffset()
                                ? "模拟「已剔除 3 个内容（后 3 条）」，不修改播放列表"
                                : "模拟「已剔除 3 个内容」，不修改播放列表",
                        theme, v -> StoryAdFilter.debugToast(activityOf(context), 3, 3)));
            }
            debugCard.addView(actionRow(context, "播报模块加载状态",
                    "通过 Toast 显示各项功能的 Hook 安装结果", theme,
                    v -> FbaRuntime.toastNow("FuckBiliAds · " + FbaRuntime.summary())));
            addCard(content, context, debugCard);

            // ---- 日志管理 ----
            LinearLayout logCard = card(context, theme);
            cardHeader(context, logCard, theme, "日志管理", "查看、导出或清理模块日志");
            logCard.addView(actionRow(context, "查看最近日志", lineCountHint(context), theme,
                    v -> showLog(context, night, theme)));
            logCard.addView(actionRow(context, "导出日志",
                    "分享日志文本，或保存至 Download/FuckBiliAds", theme,
                    v -> exportLog(context)));
            logCard.addView(actionRow(context, "清空日志",
                    "删除 events.log；此操作不可撤销", theme,
                    v -> confirmClear(context)));
            addCard(content, context, logCard);

            // ---- 运行诊断 ----
            LinearLayout diagCard = card(context, theme);
            cardHeader(context, diagCard, theme, "运行诊断", "本次启动后的模块运行状态");
            diagCard.addView(infoRow(context, "Hook 安装状态", FbaRuntime.summary(), theme));
            if (!Host.isHd()) {
                diagCard.addView(infoRow(context, "小视频页面扫描", StoryDiag.describe(), theme));
                diagCard.addView(infoRow(context, "广告剔除统计", StoryAdFilter.stats(), theme));
            }
            diagCard.addView(infoRow(context, "日志文件状态",
                    FbaLog.fileOk() ? "正常写入" : ("写入失败：" + FbaLog.lastError()), theme));
            addCard(content, context, diagCard);

            // ---- 关于模块 ----
            LinearLayout aboutCard = card(context, theme);
            cardHeader(context, aboutCard, theme, "关于模块", null);
            View versionRow = infoRow(context, "模块版本", versionName(context), theme);
            // 长按重置版本记录，便于验证「更新后首次启动自动重启」。
            versionRow.setOnLongClickListener(v -> {
                FbaPrefs.setLastModuleCode(0);
                Toast.makeText(context, "已重置版本记录，下次启动将提示重启",
                        Toast.LENGTH_SHORT).show();
                return true;
            });
            aboutCard.addView(versionRow);
            aboutCard.addView(infoRow(context, "宿主版本", hostVersion(context), theme));
            aboutCard.addView(infoRow(context, "小视频 Hook",
                    StoryAdSniper.isReady() ? "已就绪" : "未就绪", theme));
            File log = FbaLog.file();
            aboutCard.addView(infoRow(context, "日志保存路径",
                    log == null ? "-" : log.getAbsolutePath(), theme));
            addCard(content, context, aboutCard);

            dialog.setContentView(root);
            Window window = dialog.getWindow();
            if (window != null) {
                window.setBackgroundDrawable(new ColorDrawable(bg));
                window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            }
            dialog.show();
            if (window != null) {
                window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            }
            maybeShowPatchModeNotice(context);
            FbaLog.i("settings opened");
        } catch (Throwable t) {
            current = null;
            FbaLog.e("settings panel failed", t);
            Toast.makeText(context, "设置页打开失败：" + t, Toast.LENGTH_SHORT).show();
        }
    }

    // ---------------------------------------------------------------- top bar

    private static View buildTopBar(Context context, final Dialog dialog,
                                    int titleColor, int subColor, boolean night) {
        LinearLayout bar = new LinearLayout(context);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(context, 8), statusBarHeight(context) + dp(context, 6),
                dp(context, 16), dp(context, 6));

        TextView back = new TextView(context);
        back.setText("←");
        back.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        back.setTextColor(titleColor);
        back.setGravity(Gravity.CENTER);
        int size = dp(context, 40);
        back.setLayoutParams(new LinearLayout.LayoutParams(size, size));
        back.setOnClickListener(v -> dialog.dismiss());
        bar.addView(back);

        TextView title = new TextView(context);
        title.setText("FuckBiliAds");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(titleColor);
        title.setPadding(dp(context, 4), 0, 0, 0);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        bar.addView(title, titleParams);

        TextView version = new TextView(context);
        UpdateChecker.Release update = UpdateChecker.available();
        if (update != null) {
            version.setText(versionName(context) + " · 可更新");
            version.setTextColor(ACCENT);
            version.setPadding(0, dp(context, 4), 0, dp(context, 4));
            version.setOnClickListener(v -> UpdateChecker.showDialog(context, update));
        } else {
            version.setText(versionName(context));
            version.setTextColor(subColor);
        }
        version.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        bar.addView(version);
        return bar;
    }

    // ------------------------------------------------------------------- cards

    private static LinearLayout card(Context context, Theme t) {
        LinearLayout box = new LinearLayout(context);
        box.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(t.card);
        shape.setCornerRadius(dp(context, 14));
        shape.setStroke(Math.max(1, dp(context, 0.5f)), t.stroke);
        box.setBackground(shape);
        return box;
    }

    private static void addCard(LinearLayout content, Context context, View card) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(context, 12);
        lp.rightMargin = dp(context, 12);
        lp.topMargin = dp(context, 12);
        content.addView(card, lp);
    }

    private static void cardHeader(Context context, LinearLayout card, Theme t,
                                   String title, String subtitle) {
        LinearLayout head = new LinearLayout(context);
        head.setOrientation(LinearLayout.VERTICAL);
        head.setPadding(dp(context, 16), dp(context, 14), dp(context, 16), dp(context, 8));

        TextView name = new TextView(context);
        name.setText(title);
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        name.setTextColor(t.title);
        head.addView(name);

        if (!TextUtils.isEmpty(subtitle)) {
            TextView hint = new TextView(context);
            hint.setText(subtitle);
            hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            hint.setTextColor(t.sub);
            hint.setPadding(0, dp(context, 3), 0, 0);
            head.addView(hint);
        }
        card.addView(head);
    }

    /**
     * 小视频设置：三个关键开关直接露出，「剔除时显示提示」单独高亮并标注可关闭，
     * 细节项收进「更多选项」，避免用户找不到或误以为没有开关。
     */
    private static View storyCard(Context context, Theme t) {
        LinearLayout box = card(context, t);
        cardHeader(context, box, t, "小视频广告",
                "自动跳过、剔除与提示；提示可随时关闭");

        box.addView(switchRow(context, "自动跳过广告",
                "检测到当前条目为广告时，自动滑动到下一条",
                FbaPrefs.storySkip(), t, checked -> FbaPrefs.setStorySkip(checked)));
        box.addView(switchRow(context, "跳过时显示提示",
                "自动跳过后显示「检测到广告，已跳过」Toast",
                FbaPrefs.storyToast(), t, checked -> FbaPrefs.setStoryToast(checked)));

        final Switch filterSwitch = newSwitch(context, t);
        filterSwitch.setChecked(FbaPrefs.storyFilter());
        box.addView(row(context, "从播放列表剔除广告（实验）",
                "在列表入口摘掉广告卡，不再进入播放列表",
                filterSwitch, t, null));

        final Switch toneSwitch = newSwitch(context, t);
        toneSwitch.setChecked(FbaPrefs.storyFilterToast());
        box.addView(highlightedRow(context, "剔除时显示提示",
                "每次剔除后用 Toast 报告数量；默认关闭，可在此开启",
                toneSwitch, t));

        final LinearLayout more = collapsibleBody(context);
        more.addView(switchRow(context, "显示详细剔除内容",
                "在提示中追加各类型数量，例如「广告 *1，直播 *2」；默认关闭",
                FbaPrefs.storyFilterVerbose(), t,
                checked -> FbaPrefs.setStoryFilterVerbose(checked)));
        more.addView(switchRow(context, "提示中显示内容位置",
                "在剔除提示后追加距当前内容的「（后 N 条）」；默认关闭",
                FbaPrefs.storyFilterOffset(), t,
                checked -> FbaPrefs.setStoryFilterOffset(checked)));
        more.addView(contentFilterOptions(context, t, filterSwitch.isChecked()));
        more.addView(switchRow(context, "分享面板显示「标记广告」",
                "在小视频分享面板添加入口，将当前条目信息写入日志",
                FbaPrefs.shareMark(), t, checked -> FbaPrefs.setShareMark(checked)));
        box.addView(collapsible(context, t, "更多选项", "详细提示、自定义剔除类型、分享入口", more));

        filterSwitch.setOnCheckedChangeListener((button, value) -> {
            FbaPrefs.setStoryFilter(value);
            FbaLog.i("pref 从列表剔除广告及所选内容 = " + value);
            toneSwitch.setEnabled(value);
        });
        toneSwitch.setEnabled(filterSwitch.isChecked());
        toneSwitch.setOnCheckedChangeListener((button, value) -> {
            FbaPrefs.setStoryFilterToast(value);
            FbaLog.i("pref 剔除时显示提示 = " + value);
        });
        return box;
    }

    /**
     * Homepage recommendation filter: type checkboxes (ads on by default),
     * plus the entry to the existing tag/keyword rule editor.
     */
    private static View homeRecommendCard(Context context, final Theme t) {
        LinearLayout box = card(context, t);
        cardHeader(context, box, t, "主页推荐",
                "按推荐类型与标签/关键词剔除首页视频，剔除后自动补拉下一页");

        final LinearLayout types = new LinearLayout(context);
        types.setOrientation(LinearLayout.VERTICAL);
        final boolean typeEnabled = HomeTagFilterConfig.load().typeEnabled;

        box.addView(switchRow(context, "按类型过滤主页推荐",
                "默认只屏蔽广告；漫画、番剧、直播等在下方按需勾选；修改后下拉刷新首页生效",
                typeEnabled, t, checked -> {
                    HomeTagFilterConfig.Snapshot current = HomeTagFilterConfig.load();
                    if (!HomeTagFilterConfig.saveTypes(checked, current.contentMask)) {
                        Toast.makeText(context, "保存失败，请检查存储空间", Toast.LENGTH_SHORT).show();
                    } else {
                        setViewEnabled(types, checked);
                        types.setAlpha(checked ? 1f : 0.45f);
                        HomeTagMatcher.clearCache();
                    }
                }));
        populateHomeContentOptions(context, t, types);
        setViewEnabled(types, typeEnabled);
        types.setAlpha(typeEnabled ? 1f : 0.45f);
        box.addView(types);

        box.addView(actionRow(context, "按标签 / 关键词屏蔽首页视频",
                HomeTagFilterConfig.summary(), t,
                v -> HomeTagFilterSettings.show(context)));
        return box;
    }

    /** Type multi-select for the homepage filter (mirrors story contentFilterOptions). */
    private static void populateHomeContentOptions(Context context, Theme t, LinearLayout group) {
        group.setPadding(dp(context, 16), dp(context, 8), dp(context, 16), dp(context, 4));

        TextView title = new TextView(context);
        title.setText("屏蔽的推荐类型");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(t.title);
        group.addView(title);

        TextView hint = new TextView(context);
        hint.setText("广告默认屏蔽（与「广告拦截 → 主页信息流广告」联动）；其余类型按需开启。"
                + "只剔除对应卡片，普通视频与未知新卡始终保留。");
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        hint.setTextColor(t.sub);
        hint.setPadding(0, dp(context, 3), 0, dp(context, 4));
        group.addView(hint);

        HomeTagFilterConfig.Snapshot snapshot = HomeTagFilterConfig.load();
        for (final int bit : HomeContentFilter.TYPES) {
            CheckBox check = new CheckBox(context);
            check.setText(HomeContentFilter.label(bit) + "  ·  " + HomeContentFilter.example(bit));
            check.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            check.setTextColor(t.title);
            check.setButtonTintList(ColorStateList.valueOf(ACCENT));
            check.setPadding(dp(context, 4), dp(context, 5), dp(context, 4), dp(context, 5));
            if (bit == HomeContentFilter.AD) {
                check.setChecked(FbaPrefs.blockFeed());
            } else {
                check.setChecked((snapshot.contentMask & bit) != 0);
            }
            check.setOnCheckedChangeListener((button, checked) -> {
                HomeTagFilterConfig.Snapshot current = HomeTagFilterConfig.load();
                int mask = current.contentMask;
                mask = checked ? (mask | bit) : (mask & ~bit);
                if (!HomeTagFilterConfig.saveTypes(current.typeEnabled, mask)) {
                    Toast.makeText(context, "保存失败，请检查存储空间", Toast.LENGTH_SHORT).show();
                } else {
                    if (bit == HomeContentFilter.AD) {
                        FbaPrefs.setBlockFeed(checked);
                    }
                    HomeTagMatcher.clearCache();
                    FbaLog.i("pref 主页屏蔽类型 = " + HomeContentFilter.labels(mask));
                }
            });
            group.addView(check);
        }
    }

    private static void setViewEnabled(View view, boolean enabled) {
        view.setEnabled(enabled);
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                setViewEnabled(group.getChildAt(i), enabled);
            }
        }
    }

    /** 高亮行：浅色底 + 左侧强调色竖条，用于「容易被忽略但可关闭」的开关。 */
    private static View highlightedRow(Context context, String title, String subtitle,
                                       View right, Theme t) {
        LinearLayout wrap = new LinearLayout(context);
        wrap.setOrientation(LinearLayout.HORIZONTAL);
        wrap.setBackgroundColor(t.band);

        View bar = new View(context);
        bar.setBackgroundColor(ACCENT);
        wrap.addView(bar, new LinearLayout.LayoutParams(dp(context, 3),
                ViewGroup.LayoutParams.MATCH_PARENT));
        wrap.addView(row(context, title, subtitle, right, t, null),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return wrap;
    }

    private static LinearLayout collapsibleBody(Context context) {
        LinearLayout body = new LinearLayout(context);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setVisibility(View.GONE);
        return body;
    }

    private static View collapsible(Context context, Theme t, String title,
                                    String subtitle, final View body) {
        LinearLayout wrap = new LinearLayout(context);
        wrap.setOrientation(LinearLayout.VERTICAL);

        final LinearLayout head = new LinearLayout(context);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(context, 16), dp(context, 12), dp(context, 16), dp(context, 12));
        head.setClickable(true);
        head.setFocusable(true);

        LinearLayout texts = new LinearLayout(context);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView name = new TextView(context);
        name.setText(title);
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        name.setTextColor(t.title);
        texts.addView(name);
        TextView hint = new TextView(context);
        hint.setText(subtitle);
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        hint.setTextColor(t.sub);
        hint.setPadding(0, dp(context, 2), 0, 0);
        texts.addView(hint);
        head.addView(texts, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final TextView arrow = new TextView(context);
        arrow.setText("▾");
        arrow.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        arrow.setTextColor(t.arrow);
        head.addView(arrow);

        head.setOnClickListener(v -> {
            boolean show = body.getVisibility() != View.VISIBLE;
            body.setVisibility(show ? View.VISIBLE : View.GONE);
            arrow.setText(show ? "▴" : "▾");
        });

        wrap.addView(head);
        wrap.addView(body);
        return wrap;
    }

    /** 剔除类型多选：依附于上面的「剔除」开关，关闭时整体置灰。 */
    private static View contentFilterOptions(Context context, Theme t, boolean enabled) {
        LinearLayout group = new LinearLayout(context);
        group.setOrientation(LinearLayout.VERTICAL);
        group.setPadding(dp(context, 16), dp(context, 8), dp(context, 16), dp(context, 4));

        TextView title = new TextView(context);
        title.setText("自定义剔除类型");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(t.title);
        group.addView(title);

        TextView hint = new TextView(context);
        hint.setText("广告默认勾选；其余类型按需开启，当前播放的条目不会被移除");
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        hint.setTextColor(t.sub);
        hint.setPadding(0, dp(context, 3), 0, dp(context, 4));
        group.addView(hint);

        final int[] bits = {StoryContentFilter.AD, StoryContentFilter.LIVE,
                StoryContentFilter.PGC, StoryContentFilter.COURSE, StoryContentFilter.PREVIEW};
        final String[] labels = {"广告（默认）", "直播推荐", "影视 / 番剧", "课程", "充电 / 预览视频"};
        final String[] descriptions = {"adInfo.feedIsAd", "vertical_live", "vertical_pgc",
                "vertical_course", "vertical_preview_av"};

        for (int i = 0; i < bits.length; i++) {
            final int bit = bits[i];
            CheckBox check = new CheckBox(context);
            check.setText(labels[i] + "  ·  " + descriptions[i]);
            check.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            check.setTextColor(t.title);
            check.setButtonTintList(ColorStateList.valueOf(ACCENT));
            check.setPadding(dp(context, 4), dp(context, 6), dp(context, 4), dp(context, 6));
            check.setChecked((FbaPrefs.storyContentMask() & bit) != 0);
            check.setEnabled(enabled);
            check.setOnCheckedChangeListener((button, checked) -> {
                int mask = FbaPrefs.storyContentMask();
                FbaPrefs.setStoryContentMask(checked ? mask | bit : mask & ~bit);
                FbaLog.i("pref 自定义剔除内容 = " + contentFilterSummary());
            });
            group.addView(check);
        }
        group.setAlpha(enabled ? 1f : 0.45f);
        return group;
    }

    private static String contentFilterSummary() {
        int mask = FbaPrefs.storyContentMask();
        if (mask == 0) {
            return "未选择类型";
        }
        StringBuilder text = new StringBuilder();
        int count = 0;
        int[] bits = {StoryContentFilter.AD, StoryContentFilter.LIVE, StoryContentFilter.PGC,
                StoryContentFilter.COURSE, StoryContentFilter.PREVIEW};
        for (int bit : bits) {
            if ((mask & bit) != 0) {
                if (count++ > 0) {
                    text.append("、");
                }
                text.append(StoryContentFilter.label(bit));
            }
        }
        return text.toString();
    }

    private interface OnSwitch {
        void onChanged(boolean checked);
    }

    private static Switch newSwitch(Context context, Theme t) {
        Switch toggle = new Switch(context);
        // The platform draws its "on" track at ~30% alpha, which reads as washed
        // out; use a solid pill so the enabled state is unmistakable.
        GradientDrawable on = new GradientDrawable();
        on.setColor(ACCENT);
        on.setCornerRadius(dp(context, 16));
        GradientDrawable off = new GradientDrawable();
        off.setColor(t.night ? 0xFF3C4046 : 0xFFD5D9DE);
        off.setCornerRadius(dp(context, 16));
        StateListDrawable track = new StateListDrawable();
        track.addState(new int[]{android.R.attr.state_checked}, on);
        track.addState(new int[]{}, off);
        toggle.setTrackDrawable(track);
        toggle.setThumbTintList(ColorStateList.valueOf(0xFFFFFFFF));
        return toggle;
    }

    private static View switchRow(Context context, String title, String subtitle,
                                  boolean checked, Theme t, final OnSwitch listener) {
        Switch toggle = newSwitch(context, t);
        toggle.setChecked(checked);
        toggle.setOnCheckedChangeListener((button, value) -> {
            listener.onChanged(value);
            FbaLog.i("pref " + title + " = " + value);
        });
        return row(context, title, subtitle, toggle, t, null);
    }

    private static View actionRow(Context context, String title, String subtitle,
                                  Theme t, View.OnClickListener click) {
        TextView arrow = new TextView(context);
        arrow.setText("›");
        arrow.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        arrow.setTextColor(t.arrow);
        return row(context, title, subtitle, arrow, t, click);
    }

    private static View infoRow(Context context, String title, String value, Theme t) {
        TextView tv = new TextView(context);
        tv.setText(value);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tv.setTextColor(t.sub);
        tv.setSingleLine(true);
        tv.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        tv.setMaxWidth(dp(context, 200));
        return row(context, title, null, tv, t, null);
    }

    /** Accent banner with the "前往下载" button, only when a newer release exists. */
    private static View updateBanner(final Context context,
                                     final UpdateChecker.Release release, Theme t) {
        LinearLayout wrap = new LinearLayout(context);
        wrap.setOrientation(LinearLayout.VERTICAL);

        LinearLayout banner = new LinearLayout(context);
        banner.setOrientation(LinearLayout.HORIZONTAL);
        banner.setGravity(Gravity.CENTER_VERTICAL);
        banner.setBackgroundColor(t.band);
        banner.setPadding(dp(context, 16), dp(context, 14), dp(context, 16), dp(context, 14));

        LinearLayout texts = new LinearLayout(context);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView title = new TextView(context);
        title.setText("发现新版本 " + release.version());
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(ACCENT);
        texts.addView(title);

        TextView sub = new TextView(context);
        sub.setText(release.channel() + " · " + release.dateText());
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        sub.setTextColor(t.sub);
        sub.setPadding(0, dp(context, 2), 0, 0);
        texts.addView(sub);
        banner.addView(texts);

        TextView button = pill(context, "前往下载");
        button.setOnClickListener(v -> UpdateChecker.open(context, release.url));
        LinearLayout.LayoutParams buttonParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        buttonParams.leftMargin = dp(context, 12);
        banner.addView(button, buttonParams);

        banner.setClickable(true);
        banner.setOnClickListener(v -> UpdateChecker.showDialog(context, release));
        wrap.addView(banner);

        View lineDivider = new View(context);
        lineDivider.setBackgroundColor(t.divider);
        LinearLayout.LayoutParams dividerParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(context, 0.5f)));
        dividerParams.leftMargin = dp(context, 16);
        wrap.addView(lineDivider, dividerParams);
        return wrap;
    }

    /** Small accent-filled call-to-action chip. */
    private static TextView pill(Context context, String text) {
        TextView view = new TextView(context);
        view.setText(text);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        view.setTypeface(Typeface.DEFAULT_BOLD);
        view.setTextColor(Color.WHITE);
        view.setGravity(Gravity.CENTER);
        view.setPadding(dp(context, 14), dp(context, 7), dp(context, 14), dp(context, 7));
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(ACCENT);
        shape.setCornerRadius(dp(context, 18));
        view.setBackground(shape);
        view.setClickable(true);
        return view;
    }

    private static View row(final Context context, String title, String subtitle, View right,
                            Theme t, View.OnClickListener click) {
        LinearLayout wrap = new LinearLayout(context);
        wrap.setOrientation(LinearLayout.VERTICAL);

        LinearLayout line = new LinearLayout(context);
        line.setOrientation(LinearLayout.HORIZONTAL);
        line.setGravity(Gravity.CENTER_VERTICAL);
        line.setPadding(dp(context, 16), dp(context, 12), dp(context, 16), dp(context, 12));

        LinearLayout texts = new LinearLayout(context);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        texts.setLayoutParams(textParams);

        TextView titleView = new TextView(context);
        titleView.setText(title);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        titleView.setTextColor(t.title);
        texts.addView(titleView);

        if (!TextUtils.isEmpty(subtitle)) {
            TextView subView = new TextView(context);
            subView.setText(subtitle);
            subView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            subView.setTextColor(t.sub);
            subView.setPadding(0, dp(context, 2), 0, 0);
            texts.addView(subView);
        }
        line.addView(texts);
        if (right != null) {
            LinearLayout.LayoutParams rightParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rightParams.leftMargin = dp(context, 12);
            line.addView(right, rightParams);
        }
        wrap.addView(line);

        if (click != null) {
            line.setClickable(true);
            line.setFocusable(true);
            line.setOnClickListener(click);
        }

        View lineDivider = new View(context);
        lineDivider.setBackgroundColor(t.divider);
        LinearLayout.LayoutParams dividerParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(context, 0.5f)));
        dividerParams.leftMargin = dp(context, 16);
        wrap.addView(lineDivider, dividerParams);
        return wrap;
    }

    // ---------------------------------------------------------------- actions

    private static String splashThemeLabel() {
        String mode = FbaPrefs.splashTheme();
        if ("light".equals(mode)) {
            return "浅色";
        }
        if ("dark".equals(mode)) {
            return "深色";
        }
        return "跟随系统";
    }

    private static void chooseSplashTheme(final Context context) {
        final String[] values = {"auto", "light", "dark"};
        String mode = FbaPrefs.splashTheme();
        int checked = 0;
        for (int i = 0; i < values.length; i++) {
            if (values[i].equals(mode)) {
                checked = i;
            }
        }
        new AlertDialog.Builder(context)
                .setTitle("启动页配色")
                .setSingleChoiceItems(new String[]{"跟随系统", "浅色", "深色"}, checked, (dialog, which) -> {
                    FbaPrefs.setSplashTheme(values[which]);
                    FbaLog.i("pref 启动页配色 = " + values[which]);
                    dialog.dismiss();
                    if (current != null && current.isShowing()) {
                        current.dismiss();
                    }
                    show(context);
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /**
     * Shows the LSPatch-mode notice once per module version. The version
     * marker is written before the dialog is displayed, so dismissing it via
     * back/outside still counts as seen.
     */
    private static void maybeShowPatchModeNotice(final Context context) {
        if (!BiliUpdateSniper.shouldShowPatchNotice(
                FbaPrefs.patchModeNoticeVersion(), BuildConfig.VERSION_CODE)) {
            return;
        }
        if (!BiliUpdateSniper.isLspatchEnvironment(context)) {
            return;
        }
        FbaPrefs.setPatchModeNoticeVersion(BuildConfig.VERSION_CODE);
        boolean alreadyEnabled = FbaPrefs.hostUpdateLspatch();
        AlertDialog.Builder builder = new AlertDialog.Builder(context)
                .setTitle("检测到 LSPatch 修补包模式");
        if (alreadyEnabled) {
            builder.setMessage("当前哔哩哔哩是 LSPatch 修补包。已开启「更新包转交 LSPatch 修补」：\n\n"
                            + "B站内置更新（包括增量更新）在本地合并出的完整安装包会保存到 "
                            + "Download/FuckBiliAds/，随后尝试用 LSPatch 打开修补页面。")
                    .setPositiveButton("知道了", null);
        } else {
            builder.setMessage("当前哔哩哔哩是 LSPatch 修补包，B站内置更新无法直接覆盖修补包。\n\n"
                            + "可以开启「B站更新 → 更新包转交 LSPatch 修补」：B站下载的更新包"
                            + "（增量更新会在本地合并为完整 APK）会保存到 Download/FuckBiliAds/，"
                            + "并自动尝试用 LSPatch 打开修补页面；最后仍需在 LSPatch 内确认修补与安装。\n\n"
                            + "是否现在开启？")
                    .setNegativeButton("暂不开启", null)
                    .setPositiveButton("开启", (dialog, which) -> {
                        FbaPrefs.setHostUpdateLspatch(true);
                        FbaLog.i("[PATCH-MODE] 用户确认开启 B站更新包转交 LSPatch");
                        Toast.makeText(context, "已开启，可在「B站更新」中查看",
                                Toast.LENGTH_SHORT).show();
                        reopenSettings(context);
                    });
        }
        builder.show();
        FbaLog.i("[PATCH-MODE] LSPatch 环境提示已显示，versionCode="
                + BuildConfig.VERSION_CODE);
    }

    private static void reopenSettings(final Context context) {
        if (current != null) {
            try {
                if (current.isShowing()) {
                    current.dismiss();
                }
            } catch (Throwable ignored) {
                // already dismissed
            }
            current = null;
        }
        new android.os.Handler(android.os.Looper.getMainLooper())
                .postDelayed(() -> show(context), 200L);
    }

    /**
     * 底边栏 tab 由宿主在 fragment 创建时一次性生成，改开关后必须重建主界面。
     * 提供「立即重载」（recreate，约 1 秒、不退出登录）或稍后自行重启。
     */
    private static void promptRestart(final Context context) {
        promptRestart(context, "底边栏入口");
    }

    /** Shared reload prompt for settings the host only reads while building the main UI. */
    private static void promptRestart(final Context context, final String subject) {
        final Activity activity = activityOf(context);
        new AlertDialog.Builder(context)
                .setTitle("需要重启生效")
                .setMessage(subject + "的修改已保存，需要重启哔哩哔哩后生效。\n\n"
                        + "点「立即重载」会重新加载主界面（约 1 秒），不会退出登录；"
                        + "也可以点「稍后」，下次打开宿主时自动生效。")
                .setPositiveButton("立即重载", (dialog, which) -> {
                    if (current != null && current.isShowing()) {
                        current.dismiss();
                        current = null;
                    }
                    Toast.makeText(context, "正在重载主界面…", Toast.LENGTH_SHORT).show();
                    BiliBottomNavSniper.reloadHostUi(activity);
                })
                .setNegativeButton("稍后", null)
                .show();
    }

    private static void markCurrent(Context context) {
        Activity activity = activityOf(context);
        String snapshot = StoryDebug.mark(activity, "settings");
        Toast.makeText(context, "已写入日志", Toast.LENGTH_SHORT).show();
        showText(context, "标记结果", snapshot);
    }

    private static void copySnapshot(Context context) {
        Activity activity = activityOf(context);
        String snapshot = StoryDebug.snapshot(activity);
        try {
            ClipboardManager manager = (ClipboardManager)
                    context.getSystemService(Context.CLIPBOARD_SERVICE);
            if (manager != null) {
                manager.setPrimaryClip(ClipData.newPlainText("FuckBiliAds", snapshot));
                Toast.makeText(context, "诊断信息已复制", Toast.LENGTH_SHORT).show();
            }
        } catch (Throwable t) {
            Toast.makeText(context, "复制失败：" + t, Toast.LENGTH_SHORT).show();
        }
        FbaLog.i("[DIAG] " + snapshot);
    }

    private static void testToast(Context context) {
        try {
            StoryDebug.testHostToast(activityOf(context));
            Toast.makeText(context, "已请求宿主 Toast", Toast.LENGTH_SHORT).show();
        } catch (Throwable t) {
            Toast.makeText(context, "宿主 Toast 失败：" + t, Toast.LENGTH_SHORT).show();
        }
    }

    private static void confirmClear(final Context context) {
        new AlertDialog.Builder(context)
                .setTitle("清空日志")
                .setMessage("将删除当前全部事件日志，无法恢复。")
                .setNegativeButton("取消", null)
                .setPositiveButton("清空", (d, w) -> {
                    FbaLog.clear();
                    Toast.makeText(context, "日志已清空", Toast.LENGTH_SHORT).show();
                })
                .show();
    }

    private static void showLog(Context context, boolean night, Theme t) {
        String content = logText();
        if (content.isEmpty()) {
            Toast.makeText(context, "暂无日志", Toast.LENGTH_SHORT).show();
            return;
        }
        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(t.bg);

        TextView title = new TextView(context);
        title.setText("最近日志");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        title.setTextColor(t.title);
        title.setPadding(dp(context, 16), statusBarHeight(context) + dp(context, 12),
                dp(context, 16), dp(context, 8));
        root.addView(title);

        ScrollView scroll = new ScrollView(context);
        TextView body = new TextView(context);
        body.setText(content);
        body.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        body.setTextColor(t.sub);
        body.setTypeface(Typeface.MONOSPACE);
        body.setPadding(dp(context, 16), dp(context, 8), dp(context, 16), dp(context, 16));
        body.setTextIsSelectable(true);
        scroll.addView(body);
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        Button copy = new Button(context);
        copy.setText("复制全部");
        copy.setOnClickListener(v -> {
            ClipboardManager manager = (ClipboardManager)
                    context.getSystemService(Context.CLIPBOARD_SERVICE);
            if (manager != null) {
                manager.setPrimaryClip(ClipData.newPlainText("FuckBiliAds log", content));
                Toast.makeText(context, "日志已复制", Toast.LENGTH_SHORT).show();
            }
        });
        root.addView(copy, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        Dialog dialog = new Dialog(context, night
                ? android.R.style.Theme_DeviceDefault_NoActionBar
                : android.R.style.Theme_DeviceDefault_Light_NoActionBar);
        dialog.setContentView(root);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(t.bg));
        }
        dialog.show();
        if (window != null) {
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        }
    }

    /** Current-run ring buffer first, then the persistent file, both tail limited. */
    private static String logText() {
        String recent = FbaLog.recent();
        String file = FbaLog.read();
        StringBuilder sb = new StringBuilder();
        if (!recent.isEmpty()) {
            sb.append("=== 本次运行 ===\n").append(recent);
        }
        if (!file.isEmpty()) {
            sb.append("\n=== 历史日志 ===\n").append(file);
        }
        String all = sb.toString();
        int limit = 300 * 1024;
        return all.length() > limit ? all.substring(all.length() - limit) : all;
    }

    private static void exportLog(Context context) {
        String content = logText();
        if (content.isEmpty()) {
            Toast.makeText(context, "暂无日志", Toast.LENGTH_SHORT).show();
            return;
        }
        String name = FbaLog.exportFileName();

        // 1) save a copy where the user can find it
        String saved = saveToDownloads(context, name, content);

        // 2) and offer the share sheet with the same text
        try {
            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType("text/plain");
            send.putExtra(Intent.EXTRA_SUBJECT, "FuckBiliAds log " + name);
            send.putExtra(Intent.EXTRA_TEXT, content);
            send.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(Intent.createChooser(send, "导出日志")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Throwable t) {
            FbaLog.e("share log failed", t);
        }
        if (saved != null) {
            Toast.makeText(context, "已保存到 " + saved, Toast.LENGTH_LONG).show();
        }
    }

    /** Returns a human readable location, or null when writing failed. */
    private static String saveToDownloads(Context context, String name, String content) {
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues values = new ContentValues();
                values.put(MediaStore.Downloads.DISPLAY_NAME, name);
                values.put(MediaStore.Downloads.MIME_TYPE, "text/plain");
                values.put(MediaStore.Downloads.RELATIVE_PATH,
                        Environment.DIRECTORY_DOWNLOADS + "/FuckBiliAds");
                Uri uri = context.getContentResolver()
                        .insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                if (uri == null) {
                    return null;
                }
                OutputStream out = context.getContentResolver().openOutputStream(uri);
                if (out == null) {
                    return null;
                }
                try {
                    out.write(content.getBytes(UTF8));
                } finally {
                    out.close();
                }
                return "Download/FuckBiliAds/" + name;
            }
            File dir = new File(context.getExternalFilesDir(null), "FuckBiliAds");
            if (!dir.exists() && !dir.mkdirs()) {
                return null;
            }
            File out = new File(dir, name);
            FileOutputStream stream = new FileOutputStream(out);
            try {
                stream.write(content.getBytes(UTF8));
            } finally {
                stream.close();
            }
            return out.getAbsolutePath();
        } catch (Throwable t) {
            FbaLog.e("save log failed", t);
            return null;
        }
    }

    private static void showText(Context context, String title, String content) {
        TextView view = new TextView(context);
        view.setText(content);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        view.setTypeface(Typeface.MONOSPACE);
        view.setTextIsSelectable(true);
        int pad = dp(context, 16);
        view.setPadding(pad, pad, pad, pad);
        ScrollView scroll = new ScrollView(context);
        scroll.addView(view);
        new AlertDialog.Builder(context)
                .setTitle(title)
                .setView(scroll)
                .setPositiveButton("确定", null)
                .show();
    }

    // ------------------------------------------------------------------ util

    private static String lineCountHint(Context context) {
        String content = logText();
        if (content.isEmpty()) {
            return "暂无日志";
        }
        int lines = 1;
        for (int i = 0; i < content.length(); i++) {
            if (content.charAt(i) == '\n') {
                lines++;
            }
        }
        return lines + " 行 · " + (content.length() / 1024) + " KB";
    }

    private static String versionName(Context context) {
        // 模块自身版本，必须读模块的 BuildConfig（context 通常是宿主 Activity）。
        try {
            return BuildConfig.VERSION_NAME;
        } catch (Throwable t) {
            return "1.0.7";
        }
    }

    private static String hostVersion(Context context) {
        try {
            String pkg = context.getPackageName();
            return pkg + " " + context.getPackageManager().getPackageInfo(pkg, 0).versionName;
        } catch (Throwable t) {
            return "?";
        }
    }

    private static Activity activityOf(Context context) {
        Context c = context;
        for (int i = 0; i < 4 && c != null; i++) {
            if (c instanceof Activity) {
                return (Activity) c;
            }
            if (!(c instanceof android.content.ContextWrapper)) {
                return null;
            }
            c = ((android.content.ContextWrapper) c).getBaseContext();
        }
        return null;
    }

    private static boolean isDialogUsable(Dialog dialog) {
        try {
            if (dialog == null || !dialog.isShowing()) {
                return false;
            }
            Activity owner = activityOf(dialog.getContext());
            if (owner == null || owner.isFinishing() || owner.isDestroyed()) {
                return false;
            }
            Window window = dialog.getWindow();
            if (window == null) {
                return false;
            }
            View decor = window.getDecorView();
            return decor != null && decor.isAttachedToWindow();
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * Closes an active settings dialog before the host task is rebuilt by the
     * module-update auto restart. Must be called on the main thread.
     */
    public static void dismissActive() {
        Dialog dialog = current;
        current = null;
        if (dialog == null) {
            return;
        }
        try {
            if (dialog.isShowing()) {
                dialog.dismiss();
            }
        } catch (Throwable ignored) {
            // window already gone
        }
    }

    private static boolean isNight(Context context) {
        return (context.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
    }

    private static int statusBarHeight(Context context) {
        int id = context.getResources().getIdentifier("status_bar_height", "dimen", "android");
        return id > 0 ? context.getResources().getDimensionPixelSize(id) : dp(context, 24);
    }

    private static int dp(Context context, float value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
