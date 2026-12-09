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

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;

public class MainActivity extends Activity {
    private static final int REQ_SMS = 7;
    private WebView web;
    private int pendingSmsDays = 0;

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
    }

    @Override
    protected void onResume() {
        super.onResume();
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
        int added = 0;
        long from = System.currentTimeMillis() - days * 86400000L;
        try (Cursor c = getContentResolver().query(Uri.parse("content://sms/inbox"),
                new String[]{"address", "body", "date"}, "date >= ?",
                new String[]{String.valueOf(from)}, "date ASC")) {
            if (c == null) return 0;
            while (c.moveToNext()) {
                String body = c.getString(1);
                if (MoneyListener.isFinancial(body)
                        && Store.add(this, "sms", c.getString(0), body, c.getLong(2))) added++;
            }
        } catch (Exception e) {
            toast("문자함을 읽지 못했어요");
        }
        return added;
    }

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

        @JavascriptInterface public void removeRaw(String idsJson) {
            try {
                JSONArray a = new JSONArray(idsJson);
                Set<String> s = new HashSet<>();
                for (int i = 0; i < a.length(); i++) s.add(a.getString(i));
                Store.remove(MainActivity.this, s);
            } catch (Exception ignored) {}
        }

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
