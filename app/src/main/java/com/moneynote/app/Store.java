package com.moneynote.app;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.Set;

/** 받은 금융 알림 원문을 폰 내부 저장소(앱 전용 폴더)에만 저장한다. 인터넷으로 나가지 않음. */
public final class Store {
    private static final String RAW = "raw.jsonl";
    private static final String PREFS = "prefs.json";
    private static Set<String> ids;

    private Store() {}

    /** 같은 문자는 한 번만 저장 (공백 무시한 본문 기준). */
    public static String idOf(String text) {
        String n = text.replaceAll("\\s+", "");
        return Integer.toHexString(n.hashCode()) + Integer.toHexString(n.length());
    }

    private static synchronized Set<String> ids(Context c) {
        if (ids == null) {
            ids = new HashSet<>();
            try {
                JSONArray a = readAll(c);
                for (int i = 0; i < a.length(); i++) ids.add(a.getJSONObject(i).optString("id"));
            } catch (Exception ignored) {}
        }
        return ids;
    }

    /** @return 새로 저장했으면 true, 이미 있던 문자면 false */
    public static synchronized boolean add(Context c, String src, String sender, String text, long ts) {
        if (text == null || text.trim().isEmpty()) return false;
        String id = idOf(text);
        if (ids(c).contains(id)) return false;
        try {
            JSONObject o = new JSONObject();
            o.put("id", id).put("src", src).put("sender", sender == null ? "" : sender)
             .put("text", text).put("ts", ts);
            try (FileOutputStream f = new FileOutputStream(new File(c.getFilesDir(), RAW), true)) {
                f.write((o.toString() + "\n").getBytes(StandardCharsets.UTF_8));
            }
            ids.add(id);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public static synchronized JSONArray readAll(Context c) {
        JSONArray out = new JSONArray();
        File f = new File(c.getFilesDir(), RAW);
        if (!f.exists()) return out;
        try {
            for (String line : Files.readAllLines(f.toPath(), StandardCharsets.UTF_8)) {
                if (line.trim().isEmpty()) continue;
                try { out.put(new JSONObject(line)); } catch (Exception ignored) {}
            }
        } catch (Exception ignored) {}
        return out;
    }

    /** 지정한 원문 삭제 */
    public static synchronized void remove(Context c, Set<String> del) {
        JSONArray all = readAll(c);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < all.length(); i++) {
            JSONObject o = all.optJSONObject(i);
            if (o == null || del.contains(o.optString("id"))) continue;
            sb.append(o.toString()).append('\n');
        }
        write(c, RAW, sb.toString());
        ids = null;
    }

    public static synchronized void clear(Context c) {
        new File(c.getFilesDir(), RAW).delete();
        ids = null;
    }

    /** 알림으로 마지막에 수집한 시각 (수집이 살아있는지 점검용) */
    public static void markCaptured(Context c) {
        c.getSharedPreferences("mn", Context.MODE_PRIVATE).edit().putLong("last", System.currentTimeMillis()).apply();
    }

    public static long lastCaptured(Context c) {
        return c.getSharedPreferences("mn", Context.MODE_PRIVATE).getLong("last", 0);
    }

    /** 최근 금융 알림 수집 결과 30건 (수집 진단용, 앞 40자만) */
    public static synchronized void diag(Context c, long ts, String pkg, String who, String result, String text) {
        try {
            android.content.SharedPreferences sp = c.getSharedPreferences("mn", Context.MODE_PRIVATE);
            JSONArray a = new JSONArray(sp.getString("diag", "[]"));
            String t = text == null ? "" : text.replaceAll("\\s+", " ");
            a.put(new JSONObject().put("ts", ts).put("app", pkg.contains("kakao") ? "카톡" : "문자")
                    .put("who", who).put("r", result).put("t", t.length() > 40 ? t.substring(0, 40) + "…" : t));
            JSONArray b = new JSONArray();
            for (int i = Math.max(0, a.length() - 30); i < a.length(); i++) b.put(a.get(i));
            sp.edit().putString("diag", b.toString()).apply();
        } catch (Exception ignored) {}
    }

    public static String diagLog(Context c) {
        return c.getSharedPreferences("mn", Context.MODE_PRIVATE).getString("diag", "[]");
    }

    public static synchronized String prefs(Context c) {
        File f = new File(c.getFilesDir(), PREFS);
        try {
            return f.exists() ? new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8) : "{}";
        } catch (Exception e) {
            return "{}";
        }
    }

    public static synchronized void savePrefs(Context c, String json) { write(c, PREFS, json); }

    private static void write(Context c, String name, String s) {
        File tmp = new File(c.getFilesDir(), name + ".tmp");
        try (FileOutputStream f = new FileOutputStream(tmp)) {
            f.write(s.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) { return; }
        tmp.renameTo(new File(c.getFilesDir(), name));
    }
}
