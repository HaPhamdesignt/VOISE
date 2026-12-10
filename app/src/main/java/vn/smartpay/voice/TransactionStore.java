package vn.smartpay.voice;

import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

final class TransactionStore extends SQLiteOpenHelper {
    private static final long REPLAY_WINDOW_MILLIS = 90_000;
    private static final Pattern WHITESPACE = Pattern.compile("[\\p{Z}\\s]+");
    private static final String TABLE = "incoming_transactions";

    private static TransactionStore instance;
    private final SharedPreferences preferences;
    private final SecretKeySpec fingerprintKey;
    private final Handler main = new Handler(Looper.getMainLooper());
    // Activities add and remove observers on the main thread.
    private final Set<Runnable> observers = new LinkedHashSet<>();

    static synchronized TransactionStore get(Context context) {
        if (instance == null) {
            instance = new TransactionStore(context.getApplicationContext());
        }
        return instance;
    }

    private TransactionStore(Context context) {
        super(context, "smartpay.db", null, 1);
        preferences = context.getSharedPreferences("data", Context.MODE_PRIVATE);
        fingerprintKey = loadFingerprintKey(
                context.getSharedPreferences("deduplication", Context.MODE_PRIVATE));
    }

    static final class Entry {
        final long amount;
        final String source;
        final LocalDate day;
        final LocalTime time;

        Entry(long amount, String source, LocalDate day, LocalTime time) {
            this.amount = amount;
            this.source = source;
            this.day = day;
            this.time = time;
        }
    }

    @Override
    public void onCreate(SQLiteDatabase database) {
        database.execSQL("CREATE TABLE " + TABLE + " ("
                + "_id INTEGER PRIMARY KEY, amount INTEGER NOT NULL CHECK(amount > 0), "
                + "source TEXT NOT NULL, local_day TEXT NOT NULL, local_time TEXT NOT NULL, "
                + "posted_at INTEGER NOT NULL, delivery_id TEXT NOT NULL UNIQUE, replay_id TEXT)");
        database.execSQL("CREATE INDEX incoming_posted_at ON " + TABLE + "(posted_at)");
        database.execSQL("CREATE INDEX incoming_replay ON " + TABLE + "(replay_id, posted_at)");
        migrateLegacyHistory(database);
    }

    @Override
    public void onOpen(SQLiteDatabase database) {
        super.onOpen(database);
        if (!database.isReadOnly() && preferences.contains("rows")) {
            // onOpen runs after the database creation transaction has committed.
            preferences.edit().remove("rows").apply();
        }
    }

    @Override
    public void onUpgrade(SQLiteDatabase database, int oldVersion, int newVersion) {
        throw new IllegalStateException("Unsupported transaction database upgrade");
    }

    void observe(Runnable observer) {
        observers.add(observer);
    }

    void removeObserver(Runnable observer) {
        observers.remove(observer);
    }

    List<Entry> readHistory() {
        List<Entry> entries = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().query(TABLE,
                new String[]{"amount", "source", "local_day", "local_time"},
                null, null, null, null, "posted_at DESC, _id DESC")) {
            while (cursor.moveToNext()) {
                entries.add(new Entry(cursor.getLong(0), cursor.getString(1),
                        LocalDate.parse(cursor.getString(2)), LocalTime.parse(cursor.getString(3))));
            }
        }
        return entries;
    }

    boolean record(BankSource source, long amount, long postedAt, String notificationKey,
                   String title, String body) {
        LocalDateTime timestamp = LocalDateTime.ofInstant(
                Instant.ofEpochMilli(postedAt), ZoneId.systemDefault());
        String deliveryId = deliveryFingerprint(notificationKey, postedAt, amount);
        String replayId = fingerprint("replay\n" + notificationKey + "\n" + amount + "\n"
                + normalize(title) + "\n" + normalize(body));
        ContentValues row = values(
                new Entry(amount, source.label, timestamp.toLocalDate(), timestamp.toLocalTime()),
                postedAt, deliveryId);
        row.put("replay_id", replayId);
        SQLiteDatabase database = getWritableDatabase();
        boolean inserted;
        database.beginTransactionNonExclusive();
        try {
            inserted = !isRecentReplay(database, replayId, postedAt)
                    && database.insertWithOnConflict(TABLE, null, row, SQLiteDatabase.CONFLICT_IGNORE) != -1;
            database.setTransactionSuccessful();
        } finally {
            database.endTransaction();
        }
        if (inserted) {
            main.post(() -> new ArrayList<>(observers).forEach(Runnable::run));
        }
        return inserted;
    }

    private static boolean isRecentReplay(SQLiteDatabase database, String replayId, long postedAt) {
        try (Cursor cursor = database.query(TABLE, new String[]{"_id"},
                "replay_id = ? AND posted_at BETWEEN ? AND ?",
                new String[]{replayId, Long.toString(postedAt - REPLAY_WINDOW_MILLIS),
                        Long.toString(postedAt + REPLAY_WINDOW_MILLIS)},
                null, null, null, "1")) {
            return cursor.moveToFirst();
        }
    }

    private void migrateLegacyHistory(SQLiteDatabase database) {
        JSONArray rows;
        try {
            rows = new JSONArray(preferences.getString("rows", "[]"));
        } catch (JSONException ignored) {
            return;
        }
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            if (row == null) {
                continue;
            }
            try {
                migrateLegacyRow(database, row);
            } catch (JSONException | DateTimeParseException | NumberFormatException ignored) {
                // Keep valid rows when an old entry is incomplete.
            }
        }
    }

    private void migrateLegacyRow(SQLiteDatabase database, JSONObject row) throws JSONException {
        String oldKey = row.getString("key");
        int amountSeparator = oldKey.lastIndexOf(':');
        if (amountSeparator < 0) {
            return;
        }
        int dateSeparator = oldKey.lastIndexOf(':', amountSeparator - 1);
        long amount = row.getLong("amount");
        if (dateSeparator < 0 || amount <= 0) {
            return;
        }
        String notificationKey = oldKey.substring(0, dateSeparator);
        long postedAt = Long.parseLong(oldKey.substring(dateSeparator + 1, amountSeparator));
        String[] keyParts = notificationKey.split("\\|", 3);
        BankSource source = keyParts.length > 1 ? BankSource.fromPackage(keyParts[1]) : null;
        Entry entry = new Entry(amount, source == null ? "Nguồn trước đây" : source.label,
                LocalDate.parse(row.getString("day")), LocalTime.parse(row.getString("time")));
        database.insertWithOnConflict(TABLE, null,
                values(entry, postedAt, deliveryFingerprint(notificationKey, postedAt, amount)),
                SQLiteDatabase.CONFLICT_IGNORE);
    }

    private static ContentValues values(Entry entry, long postedAt, String deliveryId) {
        ContentValues values = new ContentValues();
        values.put("amount", entry.amount);
        values.put("source", entry.source);
        values.put("local_day", entry.day.toString());
        values.put("local_time", entry.time.toString());
        values.put("posted_at", postedAt);
        values.put("delivery_id", deliveryId);
        return values;
    }

    private String deliveryFingerprint(String key, long postedAt, long amount) {
        return fingerprint("delivery\n" + key + "\n" + postedAt + "\n" + amount);
    }

    private static String normalize(String text) {
        return WHITESPACE.matcher(text.toLowerCase(Locale.ROOT)).replaceAll(" ").trim();
    }

    private String fingerprint(String value) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(fingerprintKey);
            return Base64.getEncoder().encodeToString(
                    mac.doFinal(value.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException error) {
            throw new IllegalStateException("Transaction fingerprint unavailable", error);
        }
    }

    private static SecretKeySpec loadFingerprintKey(SharedPreferences preferences) {
        String encodedKey = preferences.getString("key", null);
        if (encodedKey != null) {
            return new SecretKeySpec(Base64.getDecoder().decode(encodedKey), "HmacSHA256");
        }
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        if (!preferences.edit().putString("key", Base64.getEncoder().encodeToString(key)).commit()) {
            throw new IllegalStateException("Could not persist transaction fingerprint key");
        }
        return new SecretKeySpec(key, "HmacSHA256");
    }
}
