package com.fuck.bili.ads.settings;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import com.fuck.bili.ads.core.Host;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * User rules for hiding home feed cards by their visible tag or content tags.
 * Stored in the host app's private preferences so the module needs no storage
 * permission and the rules follow the host account/device backup.
 */
public final class HomeTagFilterConfig {
    public static final String PREFS_NAME = "fuck_bili_ads_home_tag_filter";
    private static final String TAG = "HomeTagFilter";
    private static final String ENABLED_KEY = "enabled";
    private static final String RULES_KEY = "rules_json";
    private static volatile Context appContext;
    private static volatile Snapshot cached;

    /** One matching rule: exact tag name or a keyword contained in a tag. */
    public static final class Rule {
        public final String text;
        public final boolean exact;
        private final String lower;

        public Rule(String text, boolean exact) {
            if (text == null || text.trim().isEmpty()) {
                throw new IllegalArgumentException("标签不能为空");
            }
            this.text = text.trim();
            this.exact = exact;
            this.lower = this.text.toLowerCase(Locale.ROOT);
        }

        /** Case-insensitive comparison against a single tag value. */
        public boolean matches(String tag) {
            if (tag == null) {
                return false;
            }
            String value = tag.trim().toLowerCase(Locale.ROOT);
            return exact ? value.equals(lower) : value.contains(lower);
        }
    }

    public static final class Snapshot {
        public final boolean enabled;
        public final List<Rule> rules;
        private final String encoded;

        private Snapshot(boolean enabled, List<Rule> rules, String encoded) {
            this.enabled = enabled;
            this.rules = Collections.unmodifiableList(new ArrayList<>(rules));
            this.encoded = encoded;
        }

        /** Active only when enabled and at least one rule exists. */
        public boolean active() {
            return enabled && !rules.isEmpty();
        }
    }

    public static void init(Context context) {
        if (context == null) {
            return;
        }
        Context application = context.getApplicationContext();
        appContext = application != null ? application : context;
    }

    private static SharedPreferences preferences() {
        Context context = appContext;
        if (context == null) {
            context = Host.currentApplication();
            if (context != null) {
                init(context);
            }
        }
        if (context == null) {
            throw new IllegalStateException("Application context is not available yet");
        }
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public static synchronized Snapshot load() {
        final SharedPreferences prefs;
        try {
            prefs = preferences();
        } catch (IllegalStateException e) {
            return new Snapshot(false, Collections.<Rule>emptyList(), "[]");
        }
        String encoded = prefs.getString(RULES_KEY, "[]");
        boolean enabled = prefs.getBoolean(ENABLED_KEY, false);
        Snapshot previous = cached;
        if (previous != null && previous.enabled == enabled && previous.encoded.equals(encoded)) {
            return previous;
        }
        List<Rule> rules = new ArrayList<>();
        try {
            JSONArray array = new JSONArray(encoded);
            for (int i = 0; i < array.length(); i++) {
                try {
                    JSONObject object = array.getJSONObject(i);
                    rules.add(new Rule(object.getString("text"), object.optBoolean("exact", false)));
                } catch (Exception e) {
                    Log.e(TAG, "Ignoring invalid stored rule at index " + i, e);
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "Unable to read stored rules", e);
        }
        cached = new Snapshot(enabled, rules, encoded);
        return cached;
    }

    public static synchronized boolean save(boolean enabled, List<Rule> rules) {
        try {
            JSONArray array = new JSONArray();
            for (Rule rule : rules) {
                JSONObject object = new JSONObject();
                object.put("text", rule.text);
                object.put("exact", rule.exact);
                array.put(object);
            }
            String encoded = array.toString();
            boolean saved = preferences().edit().putString(RULES_KEY, encoded)
                    .putBoolean(ENABLED_KEY, enabled).commit();
            // SharedPreferences updates its in-memory map even if the disk write fails.
            cached = null;
            if (!saved) {
                Log.e(TAG, "Configuration disk write failed");
            }
            return saved;
        } catch (Exception e) {
            Log.e(TAG, "Configuration save failed", e);
            return false;
        }
    }

    public static String summary() {
        Snapshot snapshot = load();
        if (!snapshot.enabled) {
            return "未启用 · 可按标签或关键字剔除首页视频";
        }
        if (snapshot.rules.isEmpty()) {
            return "已启用 · 尚未添加标签规则";
        }
        return "已启用 · " + snapshot.rules.size() + " 条规则，剔除后自动补拉";
    }

    private HomeTagFilterConfig() {
    }
}
