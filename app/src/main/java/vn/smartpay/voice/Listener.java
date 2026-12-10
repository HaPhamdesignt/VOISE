package vn.smartpay.voice;

import android.app.Notification;
import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.util.Log;

import java.util.OptionalLong;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class Listener extends NotificationListenerService {
    private static final String TAG = "SmartPayListener";
    private static final ExecutorService HISTORY_WRITER = Executors.newSingleThreadExecutor();
    private static final String[] TEXT_FIELDS = {
            Notification.EXTRA_TITLE, Notification.EXTRA_TITLE_BIG, Notification.EXTRA_TEXT,
            Notification.EXTRA_BIG_TEXT, Notification.EXTRA_SUB_TEXT, Notification.EXTRA_SUMMARY_TEXT,
            Notification.EXTRA_INFO_TEXT, Notification.EXTRA_CONVERSATION_TITLE
    };

    @Override
    public void onNotificationPosted(StatusBarNotification posted) {
        BankSource source = BankSource.fromPackage(posted.getPackageName());
        if (source == null) {
            return;
        }

        Context app = getApplicationContext();
        SharedPreferences preferences = app.getSharedPreferences("data", Context.MODE_PRIVATE);
        if (!source.isEnabled(preferences)) {
            return;
        }

        Notification notification = posted.getNotification();
        Bundle extras = notification.extras;
        if ((notification.flags & Notification.FLAG_GROUP_SUMMARY) != 0
                || extras == null || hasVerificationText(extras)) {
            return;
        }

        String title = readText(extras, Notification.EXTRA_TITLE_BIG);
        if (title.trim().isEmpty()) {
            title = readText(extras, Notification.EXTRA_TITLE);
        }
        String body = readText(extras, Notification.EXTRA_BIG_TEXT);
        if (body.trim().isEmpty()) {
            body = readText(extras, Notification.EXTRA_TEXT);
        }
        if (body.trim().isEmpty()) {
            CharSequence[] lines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES);
            if (lines != null && lines.length == 1 && lines[0] != null) {
                body = lines[0].toString();
            }
        }

        OptionalLong amount = TransactionParser.incomingAmount(title, body);
        if (amount.isPresent()) {
            recordIncoming(app, preferences, source, amount.getAsLong(), posted, title, body);
        }
    }

    @Override
    public void onListenerDisconnected() {
        ComponentName component = new ComponentName(this, Listener.class);
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager.isNotificationListenerAccessGranted(component)) {
            requestRebind(component);
        }
    }

    private static void recordIncoming(Context app, SharedPreferences preferences, BankSource source,
                                       long amount, StatusBarNotification posted,
                                       String title, String body) {
        long postedAt = posted.getPostTime();
        String key = posted.getKey();
        HISTORY_WRITER.execute(() -> {
            try {
                if (TransactionStore.get(app).record(source, amount, postedAt, key, title, body)
                        && preferences.getBoolean("enabled", true)) {
                    Voice.say(app, amount);
                }
            } catch (RuntimeException ignored) {
                Log.w(TAG, "Could not save incoming transaction");
            }
        });
    }

    private static boolean hasVerificationText(Bundle extras) {
        StringBuilder visibleText = new StringBuilder();
        for (String field : TEXT_FIELDS) {
            visibleText.append(' ').append(readText(extras, field));
        }
        CharSequence[] lines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES);
        if (lines != null) {
            for (CharSequence line : lines) {
                if (line != null) {
                    visibleText.append(' ').append(line);
                }
            }
        }
        return TransactionParser.containsVerificationCode(visibleText.toString());
    }

    private static String readText(Bundle extras, String field) {
        CharSequence value = extras.getCharSequence(field);
        return value == null ? "" : value.toString();
    }
}
