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
            + "|토스뱅크|농협[\\s\\S]{0,80}(입금|출금|이체|지급|인출|송금|대체)|(입금|출금|이체)[\\s\\S]{0,80}농협"
            + "|NH투자증권|삼성증권|분배금|배당금");

    // 법인카드는 모으지 않음 (사용자 요청)
    static final Pattern CORP = Pattern.compile("(^|\\n)\\s*(삼성\\s*법인|현대\\s*\\S*법인)");

    static final Pattern TRADE = Pattern.compile("체결|매수|매도|주문");

    static boolean isFinancial(String t) {
        if (t == null || !AMT.matcher(t).find() || !FIN.matcher(t).find() || CORP.matcher(t).find()) return false;
        // 증권사 매수·매도 체결 안내는 저장하지 않음 (배당금·분배금 안내만)
        if (TRADE.matcher(t).find() && !t.contains("배당금") && !t.contains("분배금")) return false;
        return true;
    }

    // 카톡 알림톡 채널 이름(알림 제목)으로 금융 알림인지 판단
    static final Pattern CHANNEL = Pattern.compile("삼성카드|현대카드|토스|NH투자|나무|삼성증권|농협|카드|은행|뱅크|증권");

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        try {
            if (!APPS.contains(sbn.getPackageName())) return;
            Notification n = sbn.getNotification();
            if (n == null) return;
            Bundle ex = n.extras;
            if (ex == null) return;
            String title = str(ex.getCharSequence(Notification.EXTRA_TITLE));
            String conv = str(ex.getCharSequence("android.conversationTitle"));
            List<String> texts = new ArrayList<>();
            // 대화형 알림(카톡): 메시지마다 전체 내용
            for (String key : new String[]{Notification.EXTRA_MESSAGES, "android.messages.historic"}) {
                Parcelable[] msgs = ex.getParcelableArray(key);
                if (msgs == null) continue;
                for (Parcelable p : msgs) {
                    if (!(p instanceof Bundle)) continue;
                    Bundle b = (Bundle) p;
                    texts.add(str(b.getCharSequence("text")));
                    if (conv.isEmpty()) conv = str(b.getCharSequence("sender"));
                }
            }
            // 여러 줄 묶음 알림
            CharSequence[] lines = ex.getCharSequenceArray(Notification.EXTRA_TEXT_LINES);
            if (lines != null) for (CharSequence l : lines) texts.add(str(l));
            String big = str(ex.getCharSequence(Notification.EXTRA_BIG_TEXT));
            String txt = str(ex.getCharSequence(Notification.EXTRA_TEXT));
            texts.add(big.length() >= txt.length() ? big : txt);

            String src = "com.kakao.talk".equals(sbn.getPackageName()) ? "kakao" : "sms";
            long ts = sbn.getPostTime();
            String who = title + (conv.isEmpty() || conv.equals(title) ? "" : " / " + conv);
            boolean channel = CHANNEL.matcher(who).find();
            String result = null, sample = "";
            for (String t : texts) {
                if (t == null || t.trim().isEmpty()) continue;
                boolean fin = isFinancial(t) || (channel && AMT.matcher(t).find() && !CORP.matcher(t).find()
                        && !(TRADE.matcher(t).find() && !t.contains("배당금") && !t.contains("분배금")));
                if (fin) {
                    if (Store.add(this, src, who, t, ts)) { Store.markCaptured(this); result = "저장"; }
                    else if (result == null) result = "이미 있음";
                    sample = t;
                } else if (channel && result == null) {
                    result = AMT.matcher(t).find() ? "제외(법인·체결 등)" : "내용 잘림/금액 없음";
                    sample = t;
                }
            }
            // 진단 기록: 금융 채널·금융 알림만 (일반 대화는 남기지 않음)
            if (result != null) Store.diag(this, ts, sbn.getPackageName(), who, result, sample);
        } catch (Exception ignored) {
        }
    }

    private static String str(CharSequence c) { return c == null ? "" : c.toString(); }
}
