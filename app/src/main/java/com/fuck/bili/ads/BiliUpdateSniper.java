package com.fuck.bili.ads;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.text.TextUtils;

import com.fuck.bili.ads.core.NativeHooks;
import com.fuck.bili.ads.core.Reflect;
import com.fuck.bili.ads.ui.FbaLog;
import com.fuck.bili.ads.ui.FbaPrefs;
import com.fuck.bili.ads.ui.FbaRuntime;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Locale;

/**
 * Handles Bilibili's built-in updater.
 *
 * <p>Default: the official installer path is left untouched (Root + LSPosed
 * users can update Bilibili normally). Optional: intercept the final install
 * call, copy the downloaded APK into Download/FuckBiliAds and hand it to
 * LSPatch's VIEW handler, which opens its patch screen with the APK selected.
 * LSPatch has no exported "patch and install automatically" API, so the user
 * still confirms patch + install inside LSPatch.
 */
public final class BiliUpdateSniper {

    private static final String UPDATE_APK_CLASS =
            "tv.danmaku.bili.update.internal.persist.files.UpdateApk";
    private static final String INSTALL_METHOD = "installApk";
    private static final String LSPATCH_PACKAGE = "org.lsposed.lspatch";
    private static final String APK_MIME = "application/vnd.android.package-archive";
    static final String EXPORT_FOLDER = "FuckBiliAds";
    private static final String CHANNEL_ID = "fuckbiliads_host_update";
    private static final int NOTIFICATION_ID = 0x46424155;

    private BiliUpdateSniper() {
    }

    /**
     * True when Bilibili itself is running as an LSPatch-patched package.
     * LSPatch stamps the patched manifest with a {@code lspatch} meta-data
     * entry and its component factory; the framework name is a fallback for
     * variants that do not expose the metadata.
     */
    public static boolean isLspatchEnvironment(Context context) {
        if (context == null) {
            return false;
        }
        try {
            ApplicationInfo info = context.getApplicationInfo();
            if (info != null) {
                if (info.metaData != null && info.metaData.containsKey("lspatch")) {
                    return true;
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                        && info.appComponentFactory != null
                        && info.appComponentFactory.startsWith("org.lsposed.lspatch")) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
            // fall through to the framework/class checks
        }
        try {
            if (Reflect.findClassIfExists(
                    "org.lsposed.lspatch.metaloader.LSPAppComponentFactoryStub",
                    context.getClassLoader()) != null) {
                return true;
            }
        } catch (Throwable ignored) {
            // not patched
        }
        String framework = FbaRuntime.frameworkName();
        return frameworkIsLspatch(framework);
    }

    static boolean frameworkIsLspatch(String frameworkName) {
        return frameworkName != null
                && frameworkName.toLowerCase(Locale.ROOT).contains("lspatch");
    }

    /**
     * True until the notice has been recorded once. Any positive stored value
     * (including version codes written by older module versions) counts as
     * already shown, so later module updates never show it again.
     */
    public static boolean shouldShowPatchNotice(long lastShownVersion) {
        return lastShownVersion <= 0L;
    }

    public static void hook(ClassLoader classLoader) {
        try {
            Class<?> updateApk = Reflect.findClass(UPDATE_APK_CLASS, classLoader);
            Method install = NativeHooks.method(updateApk, INSTALL_METHOD,
                    Context.class, File.class);
            NativeHooks.hook("BiliUpdateSniper.installApk", install, chain -> {
                if (!FbaPrefs.hostUpdateLspatch()) {
                    return chain.proceed();
                }
                Object contextArg = chain.getArg(0);
                Object fileArg = chain.getArg(1);
                if (!(contextArg instanceof Context) || !(fileArg instanceof File)) {
                    FbaLog.w("[HOST-UPDATE] 更新安装参数异常，保留官方流程");
                    return chain.proceed();
                }
                File apk = (File) fileArg;
                // UpdateService2 merges incremental delta patches into the final
                // <versionCode>.apk before calling installApk(); full downloads
                // arrive here as the same complete APK, so only this file is saved.
                FbaLog.i("[HOST-UPDATE] 拦截 B站官方安装（增量更新已合并为完整 APK），转存更新包: "
                        + apk.getName() + " (" + apk.length() + " B)");
                exportForLspatch((Context) contextArg, apk);
                return null;
            });
            FbaLog.i("[HOST-UPDATE] B站内置更新 hook 已安装");
        } catch (Throwable t) {
            FbaLog.w("[HOST-UPDATE] B站内置更新 hook 安装失败: " + t);
        }
    }

    private static void exportForLspatch(final Context context, final File source) {
        final Context app = context.getApplicationContext() != null
                ? context.getApplicationContext() : context;
        new Thread(() -> {
            ExportResult result = null;
            String displayName = null;
            try {
                displayName = apkDisplayName(app, source);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    try {
                        result = saveViaMediaStore(app, source, displayName);
                    } catch (Throwable t) {
                        FbaLog.w("[HOST-UPDATE] MediaStore 转存失败，尝试旧路径: " + t);
                    }
                }
                if (result == null) {
                    try {
                        result = saveLegacy(app, source, displayName);
                    } catch (Throwable t) {
                        FbaLog.e("[HOST-UPDATE] 旧路径转存失败", t);
                    }
                }
            } catch (Throwable t) {
                FbaLog.e("[HOST-UPDATE] 更新包转存异常", t);
            }
            final ExportResult saved = result;
            if (saved == null) {
                FbaRuntime.onMain(() -> FbaRuntime.toastNow(
                        "B站更新包保存失败，请查看模块日志"));
                return;
            }
            FbaLog.i("[HOST-UPDATE] 更新包已保存: " + saved.path);
            FbaRuntime.onMain(() -> announceSaved(app, saved));
        }, "fba-host-update").start();
    }

    private static void announceSaved(Context app, ExportResult saved) {
        Intent lspatchIntent = saved.uri == null ? null : buildLspatchIntent(app, saved.uri);
        boolean opened = false;
        if (lspatchIntent != null) {
            try {
                app.startActivity(lspatchIntent);
                opened = true;
            } catch (Throwable t) {
                FbaLog.w("[HOST-UPDATE] 打开 LSPatch 失败: " + t);
            }
        }
        String message = opened
                ? "安装包已保存到 " + saved.path + "，已打开 LSPatch，请确认修补并安装"
                : "安装包已保存到 " + saved.path + "，请用 LSPatch 修补安装";
        FbaRuntime.toastNow(message);
        notifySaved(app, saved, lspatchIntent);
    }

    /** Opens LSPatch's patch screen with this APK, when LSPatch is installed. */
    private static Intent buildLspatchIntent(Context app, Uri uri) {
        try {
            Intent probe = new Intent(Intent.ACTION_VIEW);
            probe.addCategory(Intent.CATEGORY_DEFAULT);
            probe.setDataAndType(uri, APK_MIME);
            probe.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            PackageManager pm = app.getPackageManager();
            if (pm == null) {
                return null;
            }
            List<ResolveInfo> resolved = pm.queryIntentActivities(probe,
                    PackageManager.MATCH_DEFAULT_ONLY);
            ComponentName target = null;
            for (ResolveInfo info : resolved) {
                if (info != null && info.activityInfo != null
                        && LSPATCH_PACKAGE.equals(info.activityInfo.packageName)) {
                    target = new ComponentName(info.activityInfo.packageName,
                            info.activityInfo.name);
                    break;
                }
            }
            if (target == null) {
                return null;
            }
            app.grantUriPermission(LSPATCH_PACKAGE, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            probe.setComponent(target);
            probe.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            return probe;
        } catch (Throwable t) {
            FbaLog.w("[HOST-UPDATE] 查询 LSPatch 失败: " + t);
            return null;
        }
    }

    private static void notifySaved(Context app, ExportResult saved, Intent openIntent) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                    && app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
                return;
            }
            NotificationManager nm = (NotificationManager) app.getSystemService(
                    Context.NOTIFICATION_SERVICE);
            if (nm == null) {
                return;
            }
            NotificationChannel channel = new NotificationChannel(CHANNEL_ID,
                    "B站更新包", NotificationManager.IMPORTANCE_DEFAULT);
            channel.setDescription("B站内置更新包保存后的提醒");
            nm.createNotificationChannel(channel);
            String text = openIntent != null
                    ? "已保存到 " + saved.path + "，点击用 LSPatch 打开并修补安装"
                    : "已保存到 " + saved.path + "，请用 LSPatch 修补安装";
            Notification.Builder builder = new Notification.Builder(app, CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.stat_sys_download_done)
                    .setContentTitle("B站安装包已保存")
                    .setContentText(saved.path)
                    .setStyle(new Notification.BigTextStyle().bigText(text))
                    .setAutoCancel(true);
            if (openIntent != null) {
                PendingIntent pending = PendingIntent.getActivity(app, 4201, openIntent,
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
                builder.setContentIntent(pending);
            }
            nm.notify(NOTIFICATION_ID, builder.build());
        } catch (Throwable t) {
            FbaLog.w("[HOST-UPDATE] 保存提醒通知失败: " + t);
        }
    }

    private static ExportResult saveViaMediaStore(Context app, File source, String displayName)
            throws Exception {
        ContentResolver resolver = app.getContentResolver();
        if (resolver == null) {
            return null;
        }
        ContentValues values = new ContentValues();
        values.put(MediaStore.MediaColumns.DISPLAY_NAME, displayName);
        values.put(MediaStore.MediaColumns.MIME_TYPE, APK_MIME);
        values.put(MediaStore.MediaColumns.RELATIVE_PATH,
                Environment.DIRECTORY_DOWNLOADS + "/" + EXPORT_FOLDER);
        values.put(MediaStore.MediaColumns.IS_PENDING, 1);
        Uri uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
        if (uri == null) {
            return null;
        }
        try {
            try (InputStream in = new FileInputStream(source);
                 OutputStream out = resolver.openOutputStream(uri)) {
                if (out == null) {
                    throw new IOException("openOutputStream returned null");
                }
                copy(in, out);
            }
            ContentValues done = new ContentValues();
            done.put(MediaStore.MediaColumns.IS_PENDING, 0);
            resolver.update(uri, done, null, null);
        } catch (Throwable t) {
            try {
                resolver.delete(uri, null, null);
            } catch (Throwable ignored) {
                // best effort cleanup
            }
            throw t;
        }
        String finalName = queryDisplayName(resolver, uri, displayName);
        return new ExportResult(uri,
                "Download/" + EXPORT_FOLDER + "/" + finalName);
    }

    private static String queryDisplayName(ContentResolver resolver, Uri uri, String fallback) {
        try (Cursor cursor = resolver.query(uri,
                new String[]{MediaStore.MediaColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                String name = cursor.getString(0);
                if (!TextUtils.isEmpty(name)) {
                    return name;
                }
            }
        } catch (Throwable ignored) {
            // keep the requested name
        }
        return fallback;
    }

    private static ExportResult saveLegacy(Context app, File source, String displayName)
            throws IOException {
        File publicDir = new File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                EXPORT_FOLDER);
        if ((publicDir.exists() || publicDir.mkdirs()) && publicDir.canWrite()) {
            try {
                File dest = uniqueFile(publicDir, displayName);
                copyToFile(source, dest);
                return new ExportResult(null,
                        "Download/" + EXPORT_FOLDER + "/" + dest.getName());
            } catch (Throwable t) {
                FbaLog.w("[HOST-UPDATE] 公共下载目录写入失败，改存应用目录: " + t);
            }
        }
        File fallbackDir = app.getExternalFilesDir(EXPORT_FOLDER);
        if (fallbackDir == null) {
            fallbackDir = new File(app.getFilesDir(), "updates");
        }
        if (!fallbackDir.exists() && !fallbackDir.mkdirs()) {
            throw new IOException("cannot create " + fallbackDir);
        }
        File dest = uniqueFile(fallbackDir, displayName);
        copyToFile(source, dest);
        return new ExportResult(null, dest.getAbsolutePath());
    }

    private static File uniqueFile(File dir, String displayName) {
        File candidate = new File(dir, displayName);
        if (!candidate.exists()) {
            return candidate;
        }
        int dot = displayName.lastIndexOf('.');
        String base = dot > 0 ? displayName.substring(0, dot) : displayName;
        String ext = dot > 0 ? displayName.substring(dot) : "";
        for (int i = 1; i < 100; i++) {
            candidate = new File(dir, base + " (" + i + ")" + ext);
            if (!candidate.exists()) {
                return candidate;
            }
        }
        return new File(dir, base + "-" + System.currentTimeMillis() + ext);
    }

    private static void copyToFile(File source, File dest) throws IOException {
        try (InputStream in = new FileInputStream(source);
             OutputStream out = new FileOutputStream(dest)) {
            copy(in, out);
        }
    }

    private static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] buffer = new byte[64 * 1024];
        int count;
        while ((count = in.read(buffer)) != -1) {
            out.write(buffer, 0, count);
        }
        out.flush();
    }

    private static String apkDisplayName(Context context, File source) {
        String version = null;
        try {
            PackageInfo info = context.getPackageManager()
                    .getPackageArchiveInfo(source.getAbsolutePath(), 0);
            if (info != null) {
                version = info.versionName;
            }
        } catch (Throwable t) {
            FbaLog.w("[HOST-UPDATE] 读取更新包版本失败: " + t);
        }
        return apkDisplayName(version, source.getName());
    }

    static String apkDisplayName(String versionName, String fallbackName) {
        String raw = versionName;
        if (raw == null || raw.trim().isEmpty()) {
            raw = fallbackName;
        }
        if (raw == null || raw.trim().isEmpty()) {
            raw = "update";
        }
        raw = raw.trim();
        if (raw.toLowerCase(Locale.ROOT).endsWith(".apk")) {
            raw = raw.substring(0, raw.length() - 4);
        }
        raw = raw.replaceAll("[^A-Za-z0-9._-]", "_");
        if (raw.isEmpty()) {
            raw = "update";
        }
        return raw.startsWith("bilibili-") ? raw + ".apk" : "bilibili-" + raw + ".apk";
    }

    private static final class ExportResult {
        final Uri uri;
        final String path;

        ExportResult(Uri uri, String path) {
            this.uri = uri;
            this.path = path;
        }
    }
}
