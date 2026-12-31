package com.fuck.bili.ads.settings;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Typeface;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import com.fuck.bili.ads.HomeTagMatcher;

import java.util.ArrayList;
import java.util.List;

/** Rule editor for hiding home feed videos by visible tags or content tags. */
public final class HomeTagFilterSettings {

    public static void show(Context context) {
        HomeTagFilterConfig.init(context);
        LinearLayout panel = column(context);
        int padding = dp(context, 20);
        panel.setPadding(padding, dp(context, 8), padding, dp(context, 12));

        Switch enabled = new Switch(context);
        enabled.setText("启用标签 / 关键词屏蔽");
        enabled.setPadding(0, dp(context, 12), 0, dp(context, 12));
        enabled.setChecked(HomeTagFilterConfig.load().enabled);
        panel.addView(enabled, rowParams());
        enabled.setOnCheckedChangeListener((button, checked) -> {
            HomeTagFilterConfig.Snapshot current = HomeTagFilterConfig.load();
            if (!HomeTagFilterConfig.save(checked, current.rules)) {
                toast(context, "保存失败，请检查存储空间");
            } else {
                HomeTagMatcher.clearCache();
                toast(context, checked ? "已开启，下拉刷新首页后生效" : "已关闭，下拉刷新首页后生效");
            }
        });

        TextView hint = new TextView(context);
        hint.setText("独立于「主页推荐 → 按类型过滤主页推荐」；按每个视频的标签剔除首页推荐流中的卡片，任一规则命中即隐藏整张卡片。\n"
                + "· 完全匹配：标签文字与规则完全一致（忽略首尾空格和英文大小写）。\n"
                + "· 包含关键字：标签文字包含规则即可命中，例如关键字“游戏”可命中“手机游戏”。\n"
                + "· 标签来源：卡片上显示的推荐/角标文字（如“竖屏”），以及视频内容标签（tag、ai_tags、creation_tags、general_tags、ip_tags、topic、sub_topic）。\n"
                + "· 剔除后会自动继续拉取下一页补足空出的位置，每批最多连续补拉 3 页。\n"
                + "配置自动保存，修改或开关后下拉刷新首页生效。");
        hint.setTextSize(13);
        panel.addView(hint, rowParams());

        Button add = new Button(context);
        add.setText("添加标签 / 关键字规则");
        panel.addView(add, rowParams());
        ScrollView scroll = new ScrollView(context);
        LinearLayout rows = column(context);
        scroll.addView(rows);
        panel.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                Math.min(dp(context, 220), context.getResources().getDisplayMetrics().heightPixels / 4)));

        Runnable refresh = () -> renderRules(context, rows);
        add.setOnClickListener(v -> editRule(context, -1, refresh));
        refresh.run();
        new AlertDialog.Builder(context).setTitle("标签 / 关键词屏蔽")
                .setView(panel).setPositiveButton("完成", null).show();
    }

    private static void renderRules(Context context, LinearLayout rows) {
        rows.removeAllViews();
        List<HomeTagFilterConfig.Rule> rules = HomeTagFilterConfig.load().rules;
        if (rules.isEmpty()) {
            TextView empty = new TextView(context);
            empty.setText("暂无规则，点击上方按钮添加。");
            empty.setPadding(0, dp(context, 16), 0, dp(context, 16));
            rows.addView(empty);
            return;
        }
        for (int i = 0; i < rules.size(); i++) {
            final int index = i;
            HomeTagFilterConfig.Rule rule = rules.get(i);
            TextView row = new TextView(context);
            row.setText((i + 1) + ". [" + (rule.exact ? "完全匹配" : "包含关键字") + "] " + rule.text);
            row.setTextSize(15);
            row.setPadding(0, dp(context, 14), 0, dp(context, 14));
            if (rule.exact) {
                row.setTypeface(Typeface.MONOSPACE);
            }
            row.setContentDescription("规则 " + (i + 1) + "，点击编辑或删除");
            row.setOnClickListener(v -> new AlertDialog.Builder(context)
                    .setTitle("规则 " + (index + 1))
                    .setItems(new String[]{"编辑", "删除"}, (dialog, choice) -> {
                        if (choice == 0) {
                            editRule(context, index, () -> renderRules(context, rows));
                        } else {
                            new AlertDialog.Builder(context).setTitle("删除这条规则？")
                                    .setMessage(rule.text).setNegativeButton("取消", null)
                                    .setPositiveButton("删除", (confirm, which) -> {
                                        HomeTagFilterConfig.Snapshot current = HomeTagFilterConfig.load();
                                        List<HomeTagFilterConfig.Rule> edited = new ArrayList<>(current.rules);
                                        if (index < edited.size()) {
                                            edited.remove(index);
                                        }
                                        if (!HomeTagFilterConfig.save(current.enabled, edited)) {
                                            toast(context, "保存失败");
                                        }
                                        HomeTagMatcher.clearCache();
                                        renderRules(context, rows);
                                    }).show();
                        }
                    }).show());
            rows.addView(row, rowParams());
        }
    }

    private static void editRule(Context context, int index, Runnable refresh) {
        LinearLayout form = column(context);
        int padding = dp(context, 20);
        form.setPadding(padding, dp(context, 8), padding, 0);
        EditText input = new EditText(context);
        input.setHint("输入标签或关键字，例如：竖屏 / 游戏");
        input.setSingleLine(true);
        form.addView(input, rowParams());
        CheckBox exact = new CheckBox(context);
        exact.setText("仅完全匹配整个标签（不勾选则命中包含该文字的标签）");
        form.addView(exact, rowParams());
        HomeTagFilterConfig.Snapshot original = HomeTagFilterConfig.load();
        boolean defaultExact = false;
        if (index >= 0 && index < original.rules.size()) {
            HomeTagFilterConfig.Rule rule = original.rules.get(index);
            input.setText(rule.text);
            defaultExact = rule.exact;
        }
        exact.setChecked(defaultExact);
        AlertDialog dialog = new AlertDialog.Builder(context)
                .setTitle(index < 0 ? "添加标签规则" : "编辑标签规则").setView(form)
                .setNegativeButton("取消", null).setPositiveButton("保存", null).create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    try {
                        HomeTagFilterConfig.Rule rule = new HomeTagFilterConfig.Rule(
                                input.getText().toString(), exact.isChecked());
                        HomeTagFilterConfig.Snapshot current = HomeTagFilterConfig.load();
                        List<HomeTagFilterConfig.Rule> edited = new ArrayList<>(current.rules);
                        boolean duplicate = false;
                        for (int i = 0; i < edited.size(); i++) {
                            HomeTagFilterConfig.Rule existing = edited.get(i);
                            if (i != index && existing.text.equals(rule.text) && existing.exact == rule.exact) {
                                duplicate = true;
                                break;
                            }
                        }
                        if (duplicate) {
                            input.setError("已存在相同的规则");
                            return;
                        }
                        if (index < 0) {
                            edited.add(rule);
                        } else if (index < edited.size()) {
                            edited.set(index, rule);
                        } else {
                            input.setError("规则已变化，请重新打开编辑");
                            return;
                        }
                        if (!HomeTagFilterConfig.save(current.enabled, edited)) {
                            toast(context, "保存失败");
                            return;
                        }
                        HomeTagMatcher.clearCache();
                        dialog.dismiss();
                        refresh.run();
                    } catch (IllegalArgumentException e) {
                        input.setError(e.getMessage());
                    }
                }));
        dialog.show();
    }

    private static LinearLayout column(Context context) {
        LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private static LinearLayout.LayoutParams rowParams() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    private static void toast(Context context, String message) {
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show();
    }

    private HomeTagFilterSettings() {
    }
}
