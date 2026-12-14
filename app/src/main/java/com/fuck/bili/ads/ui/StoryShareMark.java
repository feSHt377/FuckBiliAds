package com.fuck.bili.ads.ui;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.fuck.bili.ads.core.NativeHooks;
import com.fuck.bili.ads.core.Reflect;
import com.fuck.bili.ads.story.StoryAdSniper;
import com.fuck.bili.ads.story.StoryDebug;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * "标记广告" chip shown together with the story share sheet.
 *
 * <p>The share sheet is Compose-based and its controller class is obfuscated and
 * renamed on every release ({@code r0} in 9.15, {@code k0} in 9.16). The chip is
 * therefore triggered from a stable, name-cheap anchor: the static share-content
 * builder {@code StoryActionHelper} (matched by method signature, not by name),
 * and it is attached to the topmost window so it stays visible above a dialog
 * based panel.
 *
 * <p>Lifecycle: the chip lives only while the share panel is open. A watchdog
 * moves it onto the panel window once that window appears and hides it as soon
 * as the panel window is gone. It must never re-attach itself to the story page
 * after the panel closed — doing so used to leave an orphan chip floating above
 * every following video until the app was restarted (issue #7).
 */
public final class StoryShareMark {

    private static final String TAG = FbaRuntime.TAG;

    private static final String ACTION_HELPER = "com.bilibili.video.story.helper.StoryActionHelper";
    private static final String COORDINATOR = "kntr.common.share.api.session.ShareSessionCoordinator";
    private static final String[] CONTROLLERS = {
            "com.bilibili.video.story.action.k0",
            "com.bilibili.video.story.action.r0"
    };

    private static final String CHIP_TAG = "fuckbiliads.mark.v2";
    private static final int CHIP_BG = 0xF2FB7299;

    /** Watchdog cadence and bounds. */
    private static final int TICK_INTERVAL_MS = 400;
    /** Grace window for the panel's own window to appear (~6s). */
    private static final int PANEL_WAIT_TICKS = 15;
    /** Total watchdog window (~60s); a panel open longer relies on the dismiss hook. */
    private static final int MAX_TICKS = 150;

    private static final Map<Activity, View> CHIPS = new WeakHashMap<>();

    private StoryShareMark() {
    }

    public static void hook(ClassLoader classLoader) {
        boolean helper = hookActionHelper(classLoader);
        boolean controller = hookControllers(classLoader);
        boolean dismiss = hookDismiss(classLoader);
        hookPause();
        FbaRuntime.mark("分享标记", helper);
        FbaLog.i("share mark hooks: helper=" + helper + " controller=" + controller
                + " dismiss=" + dismiss);
    }

    /**
     * Hooks the static {@code (StoryDetail, StoryShareFrom) -> String} builder.
     * Matching by signature keeps working when the method name changes.
     */
    private static boolean hookActionHelper(ClassLoader classLoader) {
        try {
            Class<?> helper = Reflect.findClass(ACTION_HELPER, classLoader);
            for (final Method method : helper.getDeclaredMethods()) {
                if (!Modifier.isStatic(method.getModifiers())) {
                    continue;
                }
                Class<?>[] params = method.getParameterTypes();
                if (params.length != 2) {
                    continue;
                }
                if (!params[0].getName().endsWith("StoryDetail")
                        || !params[1].getName().endsWith("StoryShareFrom")) {
                    continue;
                }
                NativeHooks.hook("StoryShareMark.ActionHelper", method, chain -> {
                    Object result = chain.proceed();
                    try {
                        Activity activity = storyActivity();
                        if (activity != null) {
                            showChip(activity);
                        }
                    } catch (Throwable t) {
                        FbaLog.d("share mark helper callback failed: " + t);
                    }
                    return result;
                });
                FbaLog.i("share mark anchored on " + method.getDeclaringClass().getName()
                        + "." + method.getName());
                return true;
            }
            FbaLog.w("share mark: no share builder found in " + helper.getName());
            return false;
        } catch (Throwable t) {
            FbaLog.e("share mark: helper missing", t);
            return false;
        }
    }

    private static boolean hookControllers(ClassLoader classLoader) {
        boolean any = false;
        for (String name : CONTROLLERS) {
            try {
                Class<?> controller = Reflect.findClass(name, classLoader);
                NativeHooks.hookAllMethods("StoryShareMark.ControllerN", controller, "n",
                        chain -> {
                            Object result = chain.proceed();
                            try {
                                Activity activity = storyActivity();
                                if (activity != null) {
                                    showChip(activity);
                                }
                            } catch (Throwable t) {
                                FbaLog.d("share mark controller callback failed: " + t);
                            }
                            return result;
                        });
                any = true;
            } catch (Throwable t) {
                FbaLog.d("share controller unavailable: " + name + ": " + t);
            }
        }
        return any;
    }

    private static boolean hookDismiss(ClassLoader classLoader) {
        try {
            Class<?> coordinator = Reflect.findClass(COORDINATOR, classLoader);
            NativeHooks.hookAllMethods("StoryShareMark.Dismiss", coordinator, "b",
                    chain -> {
                        Object result = chain.proceed();
                        hideAll();
                        return result;
                    });
            return true;
        } catch (Throwable t) {
            FbaLog.d("share dismiss hook skipped: " + t);
            return false;
        }
    }

    private static void hookPause() {
        try {
            NativeHooks.hookAllMethods("StoryShareMark.Pause", Activity.class, "onPause",
                    chain -> {
                        Object result = chain.proceed();
                        if (chain.getThisObject() instanceof Activity) {
                            hide((Activity) chain.getThisObject());
                        }
                        return result;
                    });
        } catch (Throwable t) {
            FbaLog.d("share pause hook skipped: " + t);
        }
    }

    private static Activity storyActivity() {
        Activity activity = StoryAdSniper.currentActivity();
        if (activity != null && !activity.isFinishing()) {
            return activity;
        }
        Activity top = FbaRuntime.topActivity();
        if (top == null) {
            return null;
        }
        String name = top.getClass().getName();
        if (name.contains("story") || name.contains("Story")) {
            return top;
        }
        return null;
    }

    private static void showChip(final Activity activity) {
        if (!FbaPrefs.shareMark()) {
            return;
        }
        View existing = CHIPS.get(activity);
        if (existing != null) {
            if (existing.isAttachedToWindow()) {
                return;
            }
            // Stale entry: the chip died together with a closed panel window.
            CHIPS.remove(activity);
        }
        try {
            ViewGroup container = FbaRuntime.topWindow();
            if (container == null) {
                container = (ViewGroup) activity.getWindow().getDecorView();
            }
            final TextView chip = new TextView(activity);
            chip.setTag(CHIP_TAG);
            chip.setText("标记广告");
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            chip.setTypeface(Typeface.DEFAULT_BOLD);
            chip.setTextColor(Color.WHITE);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(dp(activity, 14), dp(activity, 7), dp(activity, 14), dp(activity, 7));
            GradientDrawable background = new GradientDrawable();
            background.setColor(CHIP_BG);
            background.setCornerRadius(dp(activity, 15));
            chip.setBackground(background);
            chip.setElevation(dp(activity, 8));
            chip.setOnClickListener(v -> {
                String snapshot = StoryDebug.mark(activity, "share");
                Toast.makeText(activity, "已标记当前条目，已写入日志", Toast.LENGTH_SHORT).show();
                chip.setText("已标记 ✓");
                chip.postDelayed(() -> chip.setText("标记广告"), 1500L);
                FbaLog.i("manual mark from share sheet: " + snapshot);
            });
            chip.setOnLongClickListener(v -> {
                copy(activity, StoryDebug.snapshot(activity));
                Toast.makeText(activity, "诊断信息已复制", Toast.LENGTH_SHORT).show();
                return true;
            });

            container.addView(chip, layoutParams(activity));
            CHIPS.put(activity, chip);
            // If the panel window already existed when the chip was added, it
            // starts "on the panel": closing the panel must hide it right away.
            keepOnTop(activity, chip, container != decorView(activity));
            // Safety net: never leave an orphan overlay behind.
            chip.postDelayed(() -> hide(activity), 120_000L);
            FbaLog.i("share mark chip shown in " + container.getClass().getName());
        } catch (Throwable t) {
            FbaLog.e("show share mark chip failed", t);
        }
    }

    private static FrameLayout.LayoutParams layoutParams(Activity activity) {
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.gravity = Gravity.TOP | Gravity.END;
        params.topMargin = statusBarHeight(activity) + dp(activity, 52);
        params.rightMargin = dp(activity, 12);
        return params;
    }

    /**
     * The share panel may open in its own dialog window after the trigger ran.
     * Keep moving the chip onto whatever window is currently on top, and hide
     * it once the panel window is gone. The old implementation re-attached the
     * chip to the story page whenever the top window fell back to the decor,
     * which resurrected the chip above subsequent videos after a quick panel
     * close (issue #7).
     */
    private static void keepOnTop(final Activity activity, final View chip,
                                  boolean startsOnPanel) {
        final android.os.Handler handler = FbaRuntime.handler();
        if (handler == null) {
            return;
        }
        final boolean[] movedToPanel = {startsOnPanel};
        final int[] ticks = {0};
        final Runnable[] holder = new Runnable[1];
        holder[0] = new Runnable() {
            @Override
            public void run() {
                boolean entryAlive = CHIPS.get(activity) == chip;
                boolean chipDetached = chip.getParent() != null && !chip.isAttachedToWindow();
                ViewGroup top = FbaRuntime.topWindow();
                ViewGroup decor = decorView(activity);
                WatchdogAction action = watchdogAction(entryAlive, chipDetached, movedToPanel[0],
                        top != null, top != null && top == decor,
                        top != null && chip.getParent() == top, ticks[0]);
                if (action == WatchdogAction.HIDE) {
                    hide(activity);
                    return;
                }
                if (action == WatchdogAction.MOVE && top != null) {
                    try {
                        if (chip.getParent() instanceof ViewGroup) {
                            ((ViewGroup) chip.getParent()).removeView(chip);
                        }
                        top.addView(chip, layoutParams(activity));
                        movedToPanel[0] = true;
                        FbaLog.d("share mark chip moved to " + top.getClass().getName());
                    } catch (Throwable ignore) {
                        // keep trying next tick
                    }
                }
                if (++ticks[0] <= MAX_TICKS) {
                    handler.postDelayed(holder[0], TICK_INTERVAL_MS);
                }
            }
        };
        handler.postDelayed(holder[0], TICK_INTERVAL_MS);
    }

    /**
     * Pure decision for one watchdog tick, extracted so it can be unit-tested.
     *
     * @param entryAlive      the chip is still registered for this activity
     * @param chipDetached    the chip has a parent but its window was destroyed
     * @param movedToPanel    the chip was moved onto a window above the story page
     * @param topAvailable    a top window could be resolved
     * @param topIsPageDecor  the top window is the story activity's own decor view
     * @param chipAlreadyOnTop the chip is already parented to the top window
     * @param ticks           watchdog ticks elapsed so far
     */
    static WatchdogAction watchdogAction(boolean entryAlive, boolean chipDetached,
                                         boolean movedToPanel, boolean topAvailable,
                                         boolean topIsPageDecor, boolean chipAlreadyOnTop,
                                         int ticks) {
        if (!entryAlive) {
            return WatchdogAction.KEEP;
        }
        if (chipDetached) {
            // The window hosting the chip was destroyed underneath it.
            return WatchdogAction.HIDE;
        }
        if (!topAvailable) {
            return WatchdogAction.KEEP;
        }
        if (topIsPageDecor) {
            if (movedToPanel) {
                // The panel window is gone: the share session ended. Hide the
                // chip instead of re-attaching it to the story page.
                return WatchdogAction.HIDE;
            }
            if (ticks > PANEL_WAIT_TICKS) {
                // No separate panel window ever appeared (in-window panel, or
                // the share action was abandoned): bound the overlay lifetime.
                return WatchdogAction.HIDE;
            }
            return WatchdogAction.KEEP;
        }
        if (!chipAlreadyOnTop) {
            return WatchdogAction.MOVE;
        }
        return WatchdogAction.KEEP;
    }

    /** Outcome of one watchdog tick. */
    enum WatchdogAction {
        /** Nothing to do; keep ticking (or stop when the tick budget runs out). */
        KEEP,
        /** Remove the chip: the share session ended. */
        HIDE,
        /** Re-attach the chip onto the current top window. */
        MOVE
    }

    private static void hide(Activity activity) {
        View chip = CHIPS.remove(activity);
        if (chip == null) {
            return;
        }
        try {
            ViewGroup parent = (ViewGroup) chip.getParent();
            if (parent != null) {
                parent.removeView(chip);
            }
        } catch (Throwable ignore) {
            // already detached
        }
    }

    private static void hideAll() {
        for (Activity activity : new java.util.ArrayList<>(CHIPS.keySet())) {
            hide(activity);
        }
    }

    private static void copy(Context context, String text) {
        try {
            ClipboardManager manager = (ClipboardManager)
                    context.getSystemService(Context.CLIPBOARD_SERVICE);
            if (manager != null) {
                manager.setPrimaryClip(ClipData.newPlainText("FuckBiliAds", text));
            }
        } catch (Throwable ignore) {
            // clipboard unavailable
        }
    }

    private static int statusBarHeight(Context context) {
        int id = context.getResources().getIdentifier("status_bar_height", "dimen", "android");
        return id > 0 ? context.getResources().getDimensionPixelSize(id) : dp(context, 24);
    }

    private static ViewGroup decorView(Activity activity) {
        try {
            return (ViewGroup) activity.getWindow().getDecorView();
        } catch (Throwable ignore) {
            return null;
        }
    }

    private static int dp(Context context, float value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
