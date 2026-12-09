package com.moneynote.app;

import android.app.Notification;
import android.os.Bundle;
import android.os.Parcelable;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 카톡·문자 알림 중 '금융 알림'만 골라 저장한다.
 * 일반 대화는 저장하지 않는다(아래 FIN 규칙에 맞는 것만).
 */
public class MoneyListener extends NotificationListenerService {
    static final Set<String> APPS = new HashSet<>(Arrays.asList(
            "com.kakao.talk",
            "com.samsung.android.messaging",
            "com.google.android.apps.messaging",
            "com.android.mms",
            "viva.republica.toss"));

    // 금액(원)이 있고, 카드·은행·증권 알림의 표시가 있는 것만
    static final Pattern AMT = Pattern.compile("[\\d,]+\\s*원");
    static final Pattern FIN = Pattern.compile(
            "(^|\\n|\\s)(삼성\\s*(법인|체크|가족)?\\s*\\d{4}|현대(카드)?\\s*\\S*\\s*(승인|취소))"
            + "|토스뱅크|^\\s*(\\[Web발신\\]\\s*)?농협|NH투자증권|삼성증권|분배금|배당금");

    // 법인카드는 모으지 않음 (사용자 요청)
    static final Pattern CORP = Pattern.compile("(^|\\n)\\s*(삼성\\s*법인|현대\\s*\\S*법인)");

    static final Pattern TRADE = Pattern.compile("체결|매수|매도|주문");

    static boolean isFinancial(String t) {
        if (t == null || !AMT.matcher(t).find() || !FIN.matcher(t).find() || CORP.matcher(t).find()) return false;
        // 증권사 매수·매도 체결 안내는 저장하지 않음 (배당금·분배금 안내만)
        if (TRADE.matcher(t).find() && !t.contains("배당금") && !t.contains("분배금")) return false;
        return true;
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        try {
            if (!APPS.contains(sbn.getPackageName())) return;
            Notification n = sbn.getNotification();
            if (n == null || (n.flags & Notification.FLAG_GROUP_SUMMARY) != 0) return;
            Bundle ex = n.extras;
            if (ex == null) return;
            String title = str(ex.getCharSequence(Notification.EXTRA_TITLE));
            List<String> texts = new ArrayList<>();
            Parcelable[] msgs = ex.getParcelableArray(Notification.EXTRA_MESSAGES);
            if (msgs != null) {
                for (Parcelable p : msgs) {
                    if (p instanceof Bundle) texts.add(str(((Bundle) p).getCharSequence("text")));
                }
            }
            String big = str(ex.getCharSequence(Notification.EXTRA_BIG_TEXT));
            String txt = str(ex.getCharSequence(Notification.EXTRA_TEXT));
            texts.add(big.length() >= txt.length() ? big : txt);
            String src = "com.kakao.talk".equals(sbn.getPackageName()) ? "kakao" : "sms";
            long ts = sbn.getPostTime();
            for (String t : texts) {
                if (isFinancial(t) && Store.add(this, src, title, t, ts)) Store.markCaptured(this);
            }
        } catch (Exception ignored) {
        }
    }

    private static String str(CharSequence c) { return c == null ? "" : c.toString(); }
}
