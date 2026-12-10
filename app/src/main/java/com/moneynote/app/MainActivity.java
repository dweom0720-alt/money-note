package com.moneynote.app;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.provider.Settings;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.widget.Toast;

import androidx.core.app.NotificationManagerCompat;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;

public class MainActivity extends Activity {
    private static final int REQ_SMS = 7;
    private static final int REQ_FILE = 8;
    private WebView web;
    private int pendingSmsDays = 0;
    /** 공유받거나 고른 카톡 대화 파일/문자 (화면이 가져갈 때까지 보관) */
    private String pending = "";

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(true);
        web.setBackgroundColor(0xFFF6F7F9);
        web.addJavascriptInterface(new Bridge(), "App");
        web.loadUrl("file:///android_asset/index.html");
        setContentView(web);
        takeIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        takeIntent(i);
        web.evaluateJavascript("window.onShared && onShared()", null);
    }

    /** 카톡 '대화 내보내기' 파일이나 메시지 공유를 받음 */
    private void takeIntent(Intent i) {
        if (i == null || i.getAction() == null) return;
        String a = i.getAction();
        StringBuilder sb = new StringBuilder();
        if (Intent.ACTION_SEND.equals(a)) {
            Uri u = i.getParcelableExtra(Intent.EXTRA_STREAM);
            if (u != null) sb.append(readText(u));
            else {
                CharSequence t = i.getCharSequenceExtra(Intent.EXTRA_TEXT);
                if (t != null) sb.append(t);
            }
        } else if (Intent.ACTION_SEND_MULTIPLE.equals(a)) {
            java.util.ArrayList<Uri> us = i.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (us != null) for (Uri u : us) sb.append(readText(u)).append('\n');
        } else if (Intent.ACTION_VIEW.equals(a) && i.getData() != null) {
            sb.append(readText(i.getData()));
        } else {
            return;
        }
        pending = sb.toString();
        i.setAction(Intent.ACTION_MAIN);
    }

    /** txt 또는 zip(안의 txt 모두) 읽기 */
    private String readText(Uri u) {
        try (InputStream in = getContentResolver().openInputStream(u)) {
            byte[] all = readAll(in);
            if (all.length > 1 && all[0] == 'P' && all[1] == 'K') {
                StringBuilder sb = new StringBuilder();
                try (ZipInputStream z = new ZipInputStream(new java.io.ByteArrayInputStream(all))) {
                    ZipEntry e;
                    while ((e = z.getNextEntry()) != null) {
                        if (e.getName().toLowerCase().endsWith(".txt"))
                            sb.append(new String(readAll(z), StandardCharsets.UTF_8)).append('\n');
                    }
                }
                return sb.toString();
            }
            return new String(all, StandardCharsets.UTF_8);
        } catch (Exception e) {
            toast("파일을 읽지 못했어요");
            return "";
        }
    }

    private static byte[] readAll(InputStream in) throws java.io.IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[65536];
        int n;
        while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
        return b.toByteArray();
    }

    @Override
    protected void onActivityResult(int code, int res, Intent data) {
        super.onActivityResult(code, res, data);
        if (code == REQ_FILE && res == RESULT_OK && data != null && data.getData() != null) {
            pending = readText(data.getData());
            web.evaluateJavascript("window.onShared && onShared()", null);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 배터리 '제한 없음' 없이도 수집이 끊기지 않게: 앱을 열 때마다 알림 수집 재연결
        try {
            if (NotificationManagerCompat.getEnabledListenerPackages(this).contains(getPackageName()))
                android.service.notification.NotificationListenerService.requestRebind(
                        new android.content.ComponentName(this, MoneyListener.class));
        } catch (Exception ignored) {}
        // 문자(농협 등)는 앱을 열 때 최근 40일 문자함에서 빠진 것을 자동 보충 (권한 있을 때만)
        if (checkSelfPermission(Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED) {
            new Thread(() -> {
                int n = importSms(40);
                if (n > 0) runOnUiThread(() -> web.evaluateJavascript("window.onAppResume && onAppResume()", null));
            }).start();
        }
        if (web != null) web.evaluateJavascript("window.onAppResume && onAppResume()", null);
    }

    @Override
    public void onBackPressed() {
        web.evaluateJavascript("window.onBack ? onBack() : false", v -> {
            if (!"true".equals(v)) MainActivity.super.onBackPressed();
        });
    }

    private void toast(String m) { runOnUiThread(() -> Toast.makeText(this, m, Toast.LENGTH_SHORT).show()); }

    /** 문자함에서 금융 문자 가져오기 (과거 내역용) */
    private int importSms(int days) {
        int added = 0, seen = 0, fin = 0;
        long from = System.currentTimeMillis() - days * 86400000L;
        // 1) 짧은 문자(SMS)
        try (Cursor c = getContentResolver().query(Uri.parse("content://sms/inbox"),
                new String[]{"address", "body", "date"}, "date >= ?",
                new String[]{String.valueOf(from)}, "date ASC")) {
            if (c != null) while (c.moveToNext()) {
                seen++;
                String body = c.getString(1);
                if (MoneyListener.isFinancial(body)) {
                    fin++;
                    if (Store.add(this, "sms", c.getString(0), body, c.getLong(2))) added++;
                }
            }
        } catch (Exception e) {
            toast("문자함을 읽지 못했어요");
        }
        // 2) 긴 문자(LMS·MMS): 은행 알림은 길어서 대부분 여기에 저장됨
        try {
            java.util.HashMap<Long, Long> dates = new java.util.HashMap<>();
            try (Cursor c = getContentResolver().query(Uri.parse("content://mms/inbox"),
                    new String[]{"_id", "date"}, "date >= ?",
                    new String[]{String.valueOf(from / 1000)}, null)) {
                if (c != null) while (c.moveToNext()) dates.put(c.getLong(0), c.getLong(1) * 1000L);
            }
            if (!dates.isEmpty()) {
                try (Cursor c = getContentResolver().query(Uri.parse("content://mms/part"),
                        new String[]{"_id", "mid", "ct", "text", "_data"}, "ct = 'text/plain'", null, null)) {
                    if (c != null) while (c.moveToNext()) {
                        Long d = dates.get(c.getLong(1));
                        if (d == null) continue;
                        seen++;
                        String body = c.getString(3);
                        if ((body == null || body.isEmpty()) && c.getString(4) != null) {
                            try (InputStream in = getContentResolver().openInputStream(
                                    Uri.parse("content://mms/part/" + c.getLong(0)))) {
                                body = new String(readAll(in), StandardCharsets.UTF_8);
                            } catch (Exception ignored) {}
                        }
                        if (MoneyListener.isFinancial(body)) {
                            fin++;
                            if (Store.add(this, "sms", "문자", body, d)) added++;
                        }
                    }
                }
            }
        } catch (Exception e) {
            toast("긴 문자(MMS)를 읽지 못했어요");
        }
        lastScan = "문자 " + seen + "건 확인 · 금융 문자 " + fin + "건 · 새로 저장 " + added + "건";
        return added;
    }

    private String lastScan = "";

    @Override
    public void onRequestPermissionsResult(int code, String[] p, int[] r) {
        super.onRequestPermissionsResult(code, p, r);
        if (code == REQ_SMS && r.length > 0 && r[0] == PackageManager.PERMISSION_GRANTED) {
            int n = importSms(pendingSmsDays);
            web.evaluateJavascript("onSmsImported(" + n + ")", null);
        } else if (code == REQ_SMS) {
            toast("문자 읽기 권한이 없어 가져오지 못했어요");
        }
    }

    class Bridge {
        @JavascriptInterface public String getRaw() { return Store.readAll(MainActivity.this).toString(); }

        @JavascriptInterface public boolean addRaw(String text, long ts) {
            return Store.add(MainActivity.this, "paste", "붙여넣기", text, ts);
        }

        /** 여러 건 저장: [{text, ts, src, sender}] → {"ok":n,"dup":n} */
        @JavascriptInterface public String addMany(String json) {
            int ok = 0, dup = 0;
            try {
                JSONArray a = new JSONArray(json);
                for (int i = 0; i < a.length(); i++) {
                    JSONObject o = a.getJSONObject(i);
                    if (Store.add(MainActivity.this, o.optString("src", "paste"), o.optString("sender", ""),
                            o.optString("text"), o.optLong("ts", System.currentTimeMillis()))) ok++;
                    else dup++;
                }
            } catch (Exception ignored) {}
            return "{\"ok\":" + ok + ",\"dup\":" + dup + "}";
        }

        /** 공유받은 내용 꺼내기 (한 번 꺼내면 비움) */
        @JavascriptInterface public String takePending() {
            String p = pending;
            pending = "";
            return p;
        }

        @JavascriptInterface public void pickFile() {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("*/*").putExtra(Intent.EXTRA_MIME_TYPES,
                            new String[]{"text/plain", "application/zip", "application/octet-stream"});
            runOnUiThread(() -> startActivityForResult(i, REQ_FILE));
        }

        @JavascriptInterface public void removeRaw(String idsJson) {
            try {
                JSONArray a = new JSONArray(idsJson);
                Set<String> s = new HashSet<>();
                for (int i = 0; i < a.length(); i++) s.add(a.getString(i));
                Store.remove(MainActivity.this, s);
            } catch (Exception ignored) {}
        }

        @JavascriptInterface public String lastScan() { return lastScan; }

        @JavascriptInterface public String diagLog() { return Store.diagLog(MainActivity.this); }

        @JavascriptInterface public long lastCaptured() { return Store.lastCaptured(MainActivity.this); }

        @JavascriptInterface public void clearAll() { Store.clear(MainActivity.this); }

        @JavascriptInterface public String getPrefs() { return Store.prefs(MainActivity.this); }

        @JavascriptInterface public void setPrefs(String json) { Store.savePrefs(MainActivity.this, json); }

        @JavascriptInterface public boolean listenerOn() {
            return NotificationManagerCompat.getEnabledListenerPackages(MainActivity.this)
                    .contains(getPackageName());
        }

        @JavascriptInterface public void openListenerSettings() {
            startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
        }

        @JavascriptInterface public void openAppSettings() {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + getPackageName())));
        }

        /** -1: 권한 요청 중(결과는 onSmsImported로 전달) */
        @JavascriptInterface public int importSms(int days) {
            if (checkSelfPermission(Manifest.permission.READ_SMS) != PackageManager.PERMISSION_GRANTED) {
                pendingSmsDays = days;
                runOnUiThread(() -> requestPermissions(new String[]{Manifest.permission.READ_SMS}, REQ_SMS));
                return -1;
            }
            return MainActivity.this.importSms(days);
        }

        @JavascriptInterface public void copy(String text) {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("머니노트", text));
            toast("복사했어요");
        }

        /** 카카오톡으로 보내기 (카톡이 없으면 공유 목록) */
        @JavascriptInterface public void shareKakao(String text) {
            Intent i = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text);
            Intent k = new Intent(i).setPackage("com.kakao.talk");
            runOnUiThread(() -> {
                try { startActivity(k); }
                catch (Exception e) { startActivity(Intent.createChooser(i, "보내기")); }
            });
        }

        @JavascriptInterface public void share(String text) {
            Intent i = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text);
            runOnUiThread(() -> startActivity(Intent.createChooser(i, "보내기")));
        }

        /** 다운로드 폴더에 CSV(엑셀에서 열림) 저장 */
        @JavascriptInterface public boolean saveCsv(String name, String content) {
            try {
                ContentValues v = new ContentValues();
                v.put(MediaStore.Downloads.DISPLAY_NAME, name);
                v.put(MediaStore.Downloads.MIME_TYPE, "text/csv");
                v.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/머니노트");
                Uri u = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                if (u == null) return false;
                try (OutputStream o = getContentResolver().openOutputStream(u)) {
                    o.write(new byte[]{(byte) 0xEF, (byte) 0xBB, (byte) 0xBF});
                    o.write(content.getBytes(StandardCharsets.UTF_8));
                }
                toast("다운로드/머니노트에 저장했어요");
                return true;
            } catch (Exception e) {
                toast("저장 실패");
                return false;
            }
        }

        @JavascriptInterface public void toast(String m) { MainActivity.this.toast(m); }
    }
}
