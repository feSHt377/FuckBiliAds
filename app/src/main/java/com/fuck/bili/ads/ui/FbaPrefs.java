package com.fuck.bili.ads.ui;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import com.fuck.bili.ads.core.Host;

/**
 * Module preferences, stored in the host app's own data dir.
 *
 * <p>All UI runs inside the Bilibili process, so plain SharedPreferences is
 * enough — no cross-process file tricks.
 */
public final class FbaPrefs {

    private static final String TAG = "FuckBiliAds";
    private static final String NAME = "fuck_bili_ads";

    private static final String KEY_STORY_SKIP = "story_skip";
    private static final String KEY_STORY_TOAST = "story_toast";
    private static final String KEY_STORY_FILTER = "story_filter";
    private static final String KEY_STORY_FILTER_TOAST = "story_filter_toast";
    private static final String KEY_STORY_FILTER_OFFSET = "story_filter_offset";
    private static final String KEY_STORY_CONTENT_MASK = "story_content_mask";
    private static final String KEY_STORY_FILTER_VERBOSE = "story_filter_verbose";
    private static final String KEY_VERBOSE = "verbose";
    private static final String KEY_SHARE_MARK = "share_mark";
    private static final String KEY_SPLASH_THEME = "splash_theme";
    private static final String KEY_BRAND_SPLASH_BLOCK = "brand_splash_block";
    /** "已加载 · …" toast on host start; off by default. */
    private static final String KEY_BOOT_TOAST = "boot_toast";

    // ---- 广告拦截分项开关：默认全开（保持原有行为），可单独关掉 ----
    private static final String KEY_BLOCK_SPLASH = "block_splash";
    private static final String KEY_BLOCK_FEED = "block_feed";
    private static final String KEY_BLOCK_PLAY = "block_play";
    private static final String KEY_BLOCK_LIVE = "block_live";
    private static final String KEY_BLOCK_FOLLOW = "block_follow";

    // ---- 界面精简 / 手势 ----
    private static final String KEY_NAV_HIDE_MALL = "nav_hide_mall";
    private static final String KEY_NAV_HIDE_PUBLISH = "nav_hide_publish";
    private static final String KEY_HOME_HIDE_GAME_CENTER = "home_hide_game_center";
    private static final String KEY_DESC_COPY = "desc_copy";
    private static final String KEY_LAST_MODULE_CODE = "last_module_code";
    private static final String KEY_STORY_AVATAR_JUMP = "story_avatar_jump";

    // ---- update checker ----
    private static final String KEY_UPDATE_AUTO = "update_auto";
    private static final String KEY_UPDATE_PRERELEASE = "update_prerelease";
    private static final String KEY_UPDATE_CHECKED_AT = "update_checked_at";
    private static final String KEY_UPDATE_DISMISSED = "update_dismissed";
    private static final String KEY_UPDATE_LATEST = "update_latest";
    private static final String KEY_UPDATE_AVAILABLE = "update_available";
    private static final String KEY_UPDATE_ERROR = "update_error";
    private static final String KEY_HOST_UPDATE_LSPATCH = "host_update_lspatch";
    private static final String KEY_PATCH_MODE_NOTICE_VERSION = "patch_mode_notice_version";

    private static Context context;

    private FbaPrefs() {
    }

    public static void init(Context ctx) {
        if (ctx != null) {
            context = ctx.getApplicationContext();
        }
    }

    private static SharedPreferences prefs() {
        Context ctx = context;
        if (ctx == null) {
            try {
                ctx = Host.currentApplication();
                context = ctx;
            } catch (Throwable ignore) {
                // keep null
            }
        }
        return ctx == null ? null : ctx.getSharedPreferences(NAME, Context.MODE_PRIVATE);
    }

    public static boolean storySkip() {
        return getBoolean(KEY_STORY_SKIP, true);
    }

    public static void setStorySkip(boolean value) {
        putBoolean(KEY_STORY_SKIP, value);
    }

    public static boolean storyToast() {
        return getBoolean(KEY_STORY_TOAST, true);
    }

    public static void setStoryToast(boolean value) {
        putBoolean(KEY_STORY_TOAST, value);
    }

    /** Drop ad cards from the playlist on arrival instead of scrolling past them. */
    public static boolean storyFilter() {
        return getBoolean(KEY_STORY_FILTER, true);
    }

    public static void setStoryFilter(boolean value) {
        putBoolean(KEY_STORY_FILTER, value);
    }

    /** Toast how many ad cards were dropped from the playlist; off by default. */
    public static boolean storyFilterToast() {
        return getBoolean(KEY_STORY_FILTER_TOAST, false);
    }

    public static void setStoryFilterToast(boolean value) {
        putBoolean(KEY_STORY_FILTER_TOAST, value);
    }

    /** 剔除提示后追加“（后x条）”。默认关闭，避免提示过长。 */
    public static boolean storyFilterOffset() {
        return getBoolean(KEY_STORY_FILTER_OFFSET, false);
    }

    public static void setStoryFilterOffset(boolean value) {
        putBoolean(KEY_STORY_FILTER_OFFSET, value);
    }

    /** Additional non-ad story types selected by the user; zero disables content filtering. */
    public static int storyContentMask() {
        long value = getLong(KEY_STORY_CONTENT_MASK, 1L);
        return (int) (value & 0x7fffffffL);
    }

    public static void setStoryContentMask(int value) {
        putLong(KEY_STORY_CONTENT_MASK, value & 0x7fffffffL);
    }

    /** Show the count per selected type in the removal toast. */
    public static boolean storyFilterVerbose() {
        return getBoolean(KEY_STORY_FILTER_VERBOSE, false);
    }

    public static void setStoryFilterVerbose(boolean value) {
        putBoolean(KEY_STORY_FILTER_VERBOSE, value);
    }

    public static boolean verbose() {
        return getBoolean(KEY_VERBOSE, false);
    }

    public static void setVerbose(boolean value) {
        putBoolean(KEY_VERBOSE, value);
    }

    public static boolean shareMark() {
        return getBoolean(KEY_SHARE_MARK, true);
    }

    public static void setShareMark(boolean value) {
        putBoolean(KEY_SHARE_MARK, value);
    }

    // ------------------------------------------------------------ splash theme

    /** Startup page palette: "auto" (follow system), "light" or "dark". */
    public static String splashTheme() {
        return getString(KEY_SPLASH_THEME, "auto");
    }

    public static void setSplashTheme(String mode) {
        putString(KEY_SPLASH_THEME, mode == null ? "auto" : mode);
    }

    /** 是否隐藏品牌开屏（本地立绘）。默认关闭：很多用户想看个性化开屏动画。 */
    public static boolean brandSplashBlock() {
        return getBoolean(KEY_BRAND_SPLASH_BLOCK, false);
    }

    public static void setBrandSplashBlock(boolean value) {
        putBoolean(KEY_BRAND_SPLASH_BLOCK, value);
    }

    /** "已加载 · …" toast when the host starts; noisy, so off by default. */
    public static boolean bootToast() {
        return getBoolean(KEY_BOOT_TOAST, false);
    }

    public static void setBootToast(boolean value) {
        putBoolean(KEY_BOOT_TOAST, value);
    }
    /** Resolved night flag for the startup page. */
    public static boolean splashNight() {
        String mode = splashTheme();
        if ("dark".equals(mode)) {
            return true;
        }
        if ("light".equals(mode)) {
            return false;
        }
        int uiMode = android.content.res.Resources.getSystem().getConfiguration().uiMode;
        return (uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                == android.content.res.Configuration.UI_MODE_NIGHT_YES;
    }

    // ------------------------------------------------------- 广告拦截分项开关
    // 默认全开：装上即按原行为拦截；用户可在设置里逐项关掉。

    /** 开屏广告（商业 / 品牌 / 运营三类请求 + 决策层兜底）。 */
    public static boolean blockSplash() {
        return getBoolean(KEY_BLOCK_SPLASH, true);
    }

    public static void setBlockSplash(boolean value) {
        putBoolean(KEY_BLOCK_SPLASH, value);
    }

    /** 主页信息流广告卡片。 */
    public static boolean blockFeed() {
        return getBoolean(KEY_BLOCK_FEED, true);
    }

    public static void setBlockFeed(boolean value) {
        putBoolean(KEY_BLOCK_FEED, value);
    }

    /** 播放页与暂停页广告。 */
    public static boolean blockPlay() {
        return getBoolean(KEY_BLOCK_PLAY, true);
    }

    public static void setBlockPlay(boolean value) {
        putBoolean(KEY_BLOCK_PLAY, value);
    }

    /** 直播间广告。 */
    public static boolean blockLive() {
        return getBoolean(KEY_BLOCK_LIVE, true);
    }

    public static void setBlockLive(boolean value) {
        putBoolean(KEY_BLOCK_LIVE, value);
    }

    /** 关注页动态广告。 */
    public static boolean blockFollow() {
        return getBoolean(KEY_BLOCK_FOLLOW, true);
    }

    public static void setBlockFollow(boolean value) {
        putBoolean(KEY_BLOCK_FOLLOW, value);
    }

    // ------------------------------------------------------------ 界面 / 手势

    /** 底边栏隐藏「会员购」入口；默认保留。 */
    public static boolean navHideMall() {
        return getBoolean(KEY_NAV_HIDE_MALL, false);
    }

    public static void setNavHideMall(boolean value) {
        putBoolean(KEY_NAV_HIDE_MALL, value);
    }

    /** 底边栏隐藏「+」发布入口；默认保留，很多人要用。 */
    public static boolean navHidePublish() {
        return getBoolean(KEY_NAV_HIDE_PUBLISH, false);
    }

    public static void setNavHidePublish(boolean value) {
        putBoolean(KEY_NAV_HIDE_PUBLISH, value);
    }

    /** Hide the game-center entry at the top-right corner of the home page; keep it by default. */
    public static boolean homeHideGameCenter() {
        return getBoolean(KEY_HOME_HIDE_GAME_CENTER, false);
    }

    public static void setHomeHideGameCenter(boolean value) {
        putBoolean(KEY_HOME_HIDE_GAME_CENTER, value);
    }

    /** 长按简介复制整段文字。 */
    public static boolean descCopy() {
        return getBoolean(KEY_DESC_COPY, true);
    }

    public static void setDescCopy(boolean value) {
        putBoolean(KEY_DESC_COPY, value);
    }

    /** 上次运行时的模块 versionCode，用于更新后首次加载自动重启宿主。 */
    public static int lastModuleCode() {
        return (int) getLong(KEY_LAST_MODULE_CODE, 0L);
    }

    public static void setLastModuleCode(int value) {
        putLong(KEY_LAST_MODULE_CODE, value);
    }
    /** 竖屏页点头像进入 UP 主页（实验，默认关闭）。 */
    public static boolean storyAvatarJump() {
        return getBoolean(KEY_STORY_AVATAR_JUMP, false);
    }

    public static void setStoryAvatarJump(boolean value) {
        putBoolean(KEY_STORY_AVATAR_JUMP, value);
    }

    // ------------------------------------------------------------- host update

    /**
     * Save Bilibili's downloaded update APK for LSPatch instead of launching
     * the system installer. Off by default: Root + LSPosed users keep the
     * official update flow.
     */
    public static boolean hostUpdateLspatch() {
        return getBoolean(KEY_HOST_UPDATE_LSPATCH, false);
    }

    public static void setHostUpdateLspatch(boolean value) {
        putBoolean(KEY_HOST_UPDATE_LSPATCH, value);
    }

    /** Marker for the LSPatch-mode notice: 0 = never shown, > 0 = already shown once. */
    public static long patchModeNoticeVersion() {
        return getLong(KEY_PATCH_MODE_NOTICE_VERSION, 0L);
    }

    public static void setPatchModeNoticeVersion(long value) {
        putLong(KEY_PATCH_MODE_NOTICE_VERSION, value);
    }

    // ------------------------------------------------------------- update check

    /** Query GitHub for a newer release shortly after the host starts. */
    public static boolean updateAuto() {
        return getBoolean(KEY_UPDATE_AUTO, true);
    }

    public static void setUpdateAuto(boolean value) {
        putBoolean(KEY_UPDATE_AUTO, value);
    }

    /** Include pre-releases in the comparison. */
    public static boolean updatePrerelease() {
        return getBoolean(KEY_UPDATE_PRERELEASE, false);
    }

    public static void setUpdatePrerelease(boolean value) {
        putBoolean(KEY_UPDATE_PRERELEASE, value);
    }

    public static long updateCheckedAt() {
        return getLong(KEY_UPDATE_CHECKED_AT, 0L);
    }

    public static void setUpdateCheckedAt(long value) {
        putLong(KEY_UPDATE_CHECKED_AT, value);
    }

    /** Tag the user asked to skip; it stays reachable from the release page. */
    public static String updateDismissed() {
        return getString(KEY_UPDATE_DISMISSED, "");
    }

    public static void setUpdateDismissed(String tag) {
        putString(KEY_UPDATE_DISMISSED, tag == null ? "" : tag);
    }

    /** Newest release seen by the last successful check, as JSON. */
    public static String updateLatest() {
        return getString(KEY_UPDATE_LATEST, "");
    }

    public static void setUpdateLatest(String json) {
        putString(KEY_UPDATE_LATEST, json);
    }

    /** Release that was newer than this build at the last check, as JSON. */
    public static String updateAvailable() {
        return getString(KEY_UPDATE_AVAILABLE, "");
    }

    public static void setUpdateAvailable(String json) {
        putString(KEY_UPDATE_AVAILABLE, json);
    }

    public static String updateError() {
        return getString(KEY_UPDATE_ERROR, "");
    }

    public static void setUpdateError(String message) {
        putString(KEY_UPDATE_ERROR, message == null ? "" : message);
    }

    private static boolean getBoolean(String key, boolean def) {
        try {
            SharedPreferences sp = prefs();
            return sp == null ? def : sp.getBoolean(key, def);
        } catch (Throwable t) {
            Log.d(TAG, "prefs read failed: " + t);
            return def;
        }
    }

    private static void putBoolean(String key, boolean value) {
        try {
            SharedPreferences sp = prefs();
            if (sp != null) {
                sp.edit().putBoolean(key, value).apply();
            }
        } catch (Throwable t) {
            Log.d(TAG, "prefs write failed: " + t);
        }
    }

    private static long getLong(String key, long def) {
        try {
            SharedPreferences sp = prefs();
            return sp == null ? def : sp.getLong(key, def);
        } catch (Throwable t) {
            Log.d(TAG, "prefs read failed: " + t);
            return def;
        }
    }

    private static void putLong(String key, long value) {
        try {
            SharedPreferences sp = prefs();
            if (sp != null) {
                sp.edit().putLong(key, value).apply();
            }
        } catch (Throwable t) {
            Log.d(TAG, "prefs write failed: " + t);
        }
    }

    private static String getString(String key, String def) {
        try {
            SharedPreferences sp = prefs();
            String value = sp == null ? null : sp.getString(key, def);
            return value == null ? def : value;
        } catch (Throwable t) {
            Log.d(TAG, "prefs read failed: " + t);
            return def;
        }
    }

    private static void putString(String key, String value) {
        try {
            SharedPreferences sp = prefs();
            if (sp != null) {
                sp.edit().putString(key, value).apply();
            }
        } catch (Throwable t) {
            Log.d(TAG, "prefs write failed: " + t);
        }
    }
}
