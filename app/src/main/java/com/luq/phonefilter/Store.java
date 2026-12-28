package com.luq.phonefilter;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** SharedPreferences 持久化：模式/阈值/个性化规则、统计与最近处理记录。 */
public final class Store {

    private static final String PREFS = "filter_prefs";
    private static final int MAX_RECORDS = 80;

    private Store() {
    }

    public static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    // ---------------- 配置 ----------------
    public static FilterEngine.Profile loadProfile(Context c) {
        SharedPreferences sp = prefs(c);
        FilterEngine.Profile p = new FilterEngine.Profile();
        String mode = sp.getString("mode", "standard");
        if (!"study".equals(mode) && !"strict".equals(mode)) mode = "standard";
        p.mode = mode;
        p.threshold = sp.getFloat("threshold", "strict".equals(mode) ? 0.35f : 0.5f);
        if (p.threshold < 0.2f || p.threshold > 0.9f) p.threshold = 0.5f;
        p.blockFold = sp.getBoolean("blockFold", false);
        p.blockEnt = sp.getBoolean("blockEnt", false);
        p.customBlock = readList(sp, "customBlock");
        p.customPass = readList(sp, "customPass");
        p.blockApps = readList(sp, "blockApps");
        return p;
    }

    public static void saveProfile(Context c, FilterEngine.Profile p) {
        SharedPreferences.Editor e = prefs(c).edit();
        e.putString("mode", p.mode == null ? "standard" : p.mode);
        e.putFloat("threshold", p.threshold);
        e.putBoolean("blockFold", p.blockFold);
        e.putBoolean("blockEnt", p.blockEnt);
        putList(e, "customBlock", p.customBlock);
        putList(e, "customPass", p.customPass);
        putList(e, "blockApps", p.blockApps);
        e.apply();
    }

    private static void putList(SharedPreferences.Editor e, String key, List<String> list) {
        JSONArray arr = new JSONArray();
        if (list != null) {
            for (String s : list) {
                if (s != null && !s.isEmpty()) arr.put(s);
            }
        }
        e.putString(key, arr.toString());
    }

    private static List<String> readList(SharedPreferences sp, String key) {
        List<String> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(sp.getString(key, "[]"));
            for (int i = 0; i < arr.length(); i++) {
                String s = arr.optString(i, "");
                if (!s.isEmpty()) out.add(s);
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    // ---------------- 统计与记录 ----------------
    public static void record(Context c, String app, String sender, String text, FilterEngine.Decision d) {
        SharedPreferences sp = prefs(c);
        int proc = sp.getInt("stat_proc", 0) + 1;
        int block = sp.getInt("stat_block", 0);
        int fold = sp.getInt("stat_fold", 0);
        int pass = sp.getInt("stat_pass", 0);
        if (FilterEngine.ACT_BLOCK.equals(d.action)) block++;
        else if (FilterEngine.ACT_FOLD.equals(d.action)) fold++;
        else pass++;

        JSONArray arr = loadRecords(sp);
        try {
            JSONObject o = new JSONObject();
            o.put("t", System.currentTimeMillis());
            o.put("app", app == null ? "" : app);
            o.put("sender", sender == null ? "" : sender);
            String tx = text == null ? "" : text;
            if (tx.length() > 140) tx = tx.substring(0, 140) + "…";
            o.put("text", tx);
            o.put("action", d.action);
            o.put("p", Math.round(d.p * 10000) / 10000.0);
            o.put("reason", d.reason == null ? "" : d.reason);
            arr.put(o);
            while (arr.length() > MAX_RECORDS) arr.remove(0);
        } catch (Exception ignored) {
        }
        sp.edit().putInt("stat_proc", proc).putInt("stat_block", block).putInt("stat_fold", fold)
                .putInt("stat_pass", pass).putString("records", arr.toString()).apply();
    }

    public static JSONArray loadRecords(Context c) {
        return loadRecords(prefs(c));
    }

    private static JSONArray loadRecords(SharedPreferences sp) {
        try {
            return new JSONArray(sp.getString("records", "[]"));
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    public static int[] loadStats(Context c) {
        SharedPreferences sp = prefs(c);
        return new int[]{sp.getInt("stat_proc", 0), sp.getInt("stat_block", 0), sp.getInt("stat_fold", 0), sp.getInt("stat_pass", 0)};
    }

    public static void resetRecords(Context c) {
        prefs(c).edit().putInt("stat_proc", 0).putInt("stat_block", 0).putInt("stat_fold", 0).putInt("stat_pass", 0)
                .putString("records", "[]").apply();
    }
}
