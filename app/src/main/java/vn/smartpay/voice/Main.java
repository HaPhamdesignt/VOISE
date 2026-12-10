package vn.smartpay.voice;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.app.NotificationManager;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.database.sqlite.SQLiteException;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.media.AudioManager;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.math.BigInteger;
import java.text.NumberFormat;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class Main extends Activity {
    private static final Locale VIETNAMESE = new Locale("vi", "VN");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern(
            "EEEE, d 'tháng' M", VIETNAMESE);
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss");
    private static final String[] THEME_IDS = {"system", "light", "dark"};
    private static final String[] THEME_LABELS = {"Theo hệ thống", "Sáng", "Tối"};
    private static final int HISTORY_PAGE_SIZE = 30;
    private static final long PREVIEW_AMOUNT = 250_000;

    private enum Page {
        OVERVIEW("Tổng quan", R.drawable.ic_overview),
        HISTORY("Lịch sử", R.drawable.ic_history),
        SETTINGS("Cài đặt", R.drawable.ic_settings);

        final String label;
        final int icon;

        Page(String label, int icon) {
            this.label = label;
            this.icon = icon;
        }
    }

    private final ExecutorService historyWorker = Executors.newSingleThreadExecutor();
    private final Runnable historyObserver = this::loadHistory;
    private final BroadcastReceiver dayChanges = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (page != Page.SETTINGS) {
                renderPage(false);
            }
        }
    };
    private SharedPreferences prefs;
    private TransactionStore store;
    private Palette colors;
    private Page page = Page.OVERVIEW;
    private LocalDate reportDay;
    private int historyLimit = HISTORY_PAGE_SIZE;
    private List<TransactionStore.Entry> history = Collections.emptyList();
    private boolean historyLoaded;
    private boolean historyUnavailable;
    private int historyRequest;
    private LinearLayout navigation;
    private LinearLayout content;
    private ScrollView scroll;
    private Voice.Status voiceStatus;
    private Button voicePicker;
    private TextView voiceHint;

    @Override
    protected void onCreate(Bundle state) {
        prefs = getSharedPreferences("data", MODE_PRIVATE);
        String theme = prefs.getString("theme", THEME_IDS[0]);
        boolean systemDark = (getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        boolean dark = THEME_IDS[2].equals(theme) || (THEME_IDS[0].equals(theme) && systemDark);
        setTheme(dark ? R.style.SmartPayTheme_Dark : R.style.SmartPayTheme_Light);
        super.onCreate(state);

        if (state != null) {
            page = Page.valueOf(state.getString("page", Page.OVERVIEW.name()));
            String day = state.getString("reportDay");
            reportDay = day == null ? null : LocalDate.parse(day);
            historyLimit = state.getInt("historyLimit", HISTORY_PAGE_SIZE);
        }
        if (Build.VERSION.SDK_INT >= 33) {
            setRecentsScreenshotEnabled(false);
        }
        setVolumeControlStream(AudioManager.STREAM_MUSIC);

        store = TransactionStore.get(this);
        colors = new Palette(dark);
        createLayout();
        renderNavigation();
        renderPage(true);
    }

    @Override
    protected void onStart() {
        super.onStart();
        IntentFilter dates = new IntentFilter(Intent.ACTION_DATE_CHANGED);
        dates.addAction(Intent.ACTION_TIMEZONE_CHANGED);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(dayChanges, dates, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(dayChanges, dates);
        }
        store.observe(historyObserver);
        loadHistory();
    }

    @Override
    protected void onResume() {
        super.onResume();
        renderPage(false);
        if (page == Page.SETTINGS) {
            inspectVoice();
        }
    }

    @Override
    protected void onStop() {
        unregisterReceiver(dayChanges);
        store.removeObserver(historyObserver);
        historyRequest++;
        super.onStop();
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        state.putString("page", page.name());
        if (reportDay != null) {
            state.putString("reportDay", reportDay.toString());
        }
        state.putInt("historyLimit", historyLimit);
        super.onSaveInstanceState(state);
    }

    @Override
    protected void onDestroy() {
        historyWorker.shutdownNow();
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (page != Page.OVERVIEW) {
            openPage(Page.OVERVIEW);
        } else {
            super.onBackPressed();
        }
    }

    private void createLayout() {
        LinearLayout screen = column();
        screen.setBackgroundColor(colors.background);

        LinearLayout header = row();
        header.setBackgroundColor(colors.surface);
        header.setPadding(dp(18), dp(10), dp(18), dp(10));
        ImageView brand = new ImageView(this);
        brand.setImageResource(R.drawable.ic_smartpay);
        brand.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        header.addView(brand, new LinearLayout.LayoutParams(dp(39), dp(39)));
        TextView title = text("SmartPay Voice", 21, colors.text, true);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
        titleParams.setMarginStart(dp(11));
        header.addView(title, titleParams);
        add(screen, header, 0);
        addDivider(screen);

        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        content = column();
        content.setPadding(dp(16), dp(16), dp(16), dp(20));
        scroll.addView(content);
        screen.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));

        addDivider(screen);
        navigation = row();
        navigation.setBackgroundColor(colors.surface);
        navigation.setPadding(dp(8), dp(3), dp(8), dp(3));
        add(screen, navigation, 0);
        setContentView(screen);
    }

    private void renderNavigation() {
        navigation.removeAllViews();
        for (Page destination : Page.values()) {
            boolean active = page == destination;
            int tint = active ? colors.accent : colors.muted;
            LinearLayout tab = column();
            tab.setGravity(Gravity.CENTER);
            tab.setPadding(dp(3), dp(5), dp(3), dp(5));
            tab.setMinimumHeight(dp(58));
            tab.setBackground(ripple(Color.TRANSPARENT, 14, colors.touch));
            tab.setSelected(active);
            tab.setFocusable(true);
            tab.setContentDescription(destination.label);
            tab.setOnClickListener(view -> openPage(destination));

            FrameLayout iconSlot = new FrameLayout(this);
            iconSlot.setBackground(rounded(active ? colors.tint : Color.TRANSPARENT, 16));
            iconSlot.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            ImageView icon = new ImageView(this);
            icon.setImageResource(destination.icon);
            icon.setImageTintList(ColorStateList.valueOf(tint));
            iconSlot.addView(icon, new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER));
            tab.addView(iconSlot, new LinearLayout.LayoutParams(dp(52), dp(28)));

            TextView label = text(destination.label, 12, tint, active);
            label.setGravity(Gravity.CENTER);
            label.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            add(tab, label, 3);
            navigation.addView(tab, new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.MATCH_PARENT, 1));
        }
    }

    private void openPage(Page destination) {
        if (page == destination) {
            return;
        }
        page = destination;
        renderNavigation();
        renderPage(true);
        if (page == Page.SETTINGS) {
            inspectVoice();
        }
    }

    private void renderPage(boolean resetScroll) {
        int position = resetScroll ? 0 : scroll.getScrollY();
        Page currentPage = page;
        voicePicker = null;
        voiceHint = null;
        content.removeAllViews();
        switch (page) {
            case OVERVIEW:
                renderOverview();
                break;
            case HISTORY:
                renderHistory();
                break;
            case SETTINGS:
                renderSettings();
                break;
        }
        scroll.post(() -> {
            if (currentPage == page) {
                scroll.scrollTo(0, position);
            }
        });
    }

    private void loadHistory() {
        int request = ++historyRequest;
        historyWorker.execute(() -> {
            try {
                List<TransactionStore.Entry> result = store.readHistory();
                runOnUiThread(() -> showHistoryResult(request, result));
            } catch (SQLiteException | DateTimeException unavailable) {
                runOnUiThread(() -> showHistoryResult(request, null));
            }
        });
    }

    private void showHistoryResult(int request, List<TransactionStore.Entry> result) {
        if (request != historyRequest || isDestroyed()) {
            return;
        }
        historyUnavailable = result == null;
        if (result != null) {
            history = result;
            historyLoaded = true;
        }
        if (page != Page.SETTINGS) {
            renderPage(false);
        }
    }

    private void renderOverview() {
        LocalDate today = LocalDate.now();
        List<TransactionStore.Entry> todayRows = entriesOn(today);
        LinearLayout hero = column();
        GradientDrawable heroBackground = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR, new int[]{0xff143b33, 0xff0e5d4d});
        heroBackground.setCornerRadius(dp(25));
        hero.setBackground(heroBackground);
        hero.setPadding(dp(20), dp(19), dp(20), dp(17));
        int onHero = 0xffceebe2;

        add(hero, text(today.format(DAY), 13, onHero, false), 0);
        add(hero, heading("Tiền nhận hôm nay", 17, Color.WHITE), 11);
        TextView amount = text(historyLoaded ? money(total(todayRows)) : "—", 40, Color.WHITE, true);
        amount.setMaxLines(1);
        amount.setAutoSizeTextTypeUniformWithConfiguration(18, 40, 1, TypedValue.COMPLEX_UNIT_SP);
        add(hero, amount, 4);

        LinearLayout footer = row();
        TextView count = text(historyCount(todayRows.size()), 14, onHero, false);
        footer.addView(count, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        Button report = action("Xem báo cáo", Color.WHITE, 0x30ffffff, () -> {
            reportDay = LocalDate.now();
            historyLimit = HISTORY_PAGE_SIZE;
            openPage(Page.HISTORY);
        });
        footer.addView(report);
        add(hero, footer, 8);
        add(content, hero, 0);

        renderPermissionCard();
        add(content, action("Nghe thử " + money(PREVIEW_AMOUNT), colors.accent, colors.tint,
                this::previewVoice), 12);

        add(content, heading("Giao dịch gần đây", 21, colors.text), 22);
        add(content, transactionList(history, 4, "Các khoản tiền nhận sẽ xuất hiện ở đây."), 9);
    }

    private void renderPermissionCard() {
        boolean granted = listenerAllowed();
        LinearLayout box = panel();
        LinearLayout header = row();
        TextView title = heading("Thông báo giao dịch", 16, colors.text);
        header.addView(title, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        TextView status = text(granted ? "Đã cấp quyền" : "Chưa cấp quyền", 12,
                granted ? colors.accent : colors.warningText, true);
        status.setBackground(rounded(granted ? colors.tint : colors.warningSurface, 20));
        status.setPadding(dp(9), dp(5), dp(9), dp(5));
        header.addView(status);
        add(box, header, 0);
        if (!granted) {
            add(box, text("Bật quyền để SmartPay Voice nhận thông báo từ các ứng dụng đã chọn.",
                    14, colors.muted, false), 7);
        }
        add(box, action(granted ? "Quản lý quyền" : "Mở cài đặt quyền",
                colors.accent, colors.tint, this::openListenerSettings), 10);
        add(content, box, 14);
    }

    private void renderHistory() {
        add(content, heading("Lịch sử giao dịch", 25, colors.text), 0);

        LinearLayout filters = row();
        buttonInRow(filters, action("Tất cả", reportDay == null ? colors.onAccent : colors.accent,
                reportDay == null ? colors.accent : colors.tint, () -> showReport(null)), 0);
        buttonInRow(filters, action("Theo ngày", reportDay != null ? colors.onAccent : colors.accent,
                reportDay != null ? colors.accent : colors.tint,
                () -> showReport(reportDay == null ? LocalDate.now() : reportDay)), 8);
        add(content, filters, 10);

        List<TransactionStore.Entry> rows = history;
        if (reportDay != null) {
            rows = entriesOn(reportDay);
            LinearLayout report = panel();
            add(report, heading("Báo cáo ngày", 17, colors.text), 0);
            LinearLayout dates = row();
            Button previous = action("‹", colors.accent, colors.tint, () -> showReport(reportDay.minusDays(1)));
            previous.setContentDescription("Ngày trước");
            dates.addView(previous, new LinearLayout.LayoutParams(dp(48), dp(48)));
            Button select = action(reportDay.format(DATE), colors.accent, colors.tint, this::chooseDate);
            select.setContentDescription("Chọn ngày, " + reportDay.format(DATE));
            buttonInRow(dates, select, 7);
            Button next = action("›", colors.accent, colors.tint, () -> showReport(reportDay.plusDays(1)));
            next.setContentDescription("Ngày tiếp theo");
            next.setEnabled(reportDay.isBefore(LocalDate.now()));
            next.setAlpha(next.isEnabled() ? 1f : 0.45f);
            LinearLayout.LayoutParams nextParams = new LinearLayout.LayoutParams(dp(48), dp(48));
            nextParams.setMarginStart(dp(7));
            dates.addView(next, nextParams);
            add(report, dates, 8);
            add(report, text(historyLoaded ? money(total(rows)) : "—", 31, colors.text, true), 12);
            add(report, text(historyCount(rows.size()), 14, colors.muted, false), 3);
            add(content, report, 12);
        }

        String empty = reportDay == null ? "Chưa có khoản tiền nhận nào." : "Chưa có khoản tiền nhận trong ngày này.";
        add(content, transactionList(rows, historyLimit, empty), 12);
        if (rows.size() > historyLimit) {
            add(content, action("Xem thêm", colors.accent, colors.tint, () -> {
                historyLimit += HISTORY_PAGE_SIZE;
                renderPage(false);
            }), 10);
        }
    }

    private void showReport(LocalDate day) {
        reportDay = day;
        historyLimit = HISTORY_PAGE_SIZE;
        renderPage(true);
    }

    private void chooseDate() {
        LocalDate selected = reportDay;
        DatePickerDialog picker = new DatePickerDialog(this, (view, year, month, day) ->
                showReport(LocalDate.of(year, month + 1, day)),
                selected.getYear(), selected.getMonthValue() - 1, selected.getDayOfMonth());
        picker.getDatePicker().setMaxDate(System.currentTimeMillis());
        picker.show();
    }

    private View transactionList(List<TransactionStore.Entry> entries, int limit, String emptyMessage) {
        LinearLayout list = panel();
        if (historyUnavailable) {
            add(list, text("Không cập nhật được lịch sử.", 14, colors.warningText, false), 0);
            add(list, action("Thử lại", colors.accent, colors.tint, this::loadHistory), 8);
        }
        if (!historyLoaded || entries.isEmpty()) {
            if (!historyUnavailable) {
                add(list, text(historyLoaded ? emptyMessage : "Đang tải lịch sử…", 14, colors.muted, false), 0);
            }
            return list;
        }
        int visible = Math.min(limit, entries.size());
        for (int i = 0; i < visible; i++) {
            TransactionStore.Entry entry = entries.get(i);
            if (i != 0) {
                addDivider(list);
            }
            LinearLayout item = row();
            item.setPadding(0, dp(11), 0, dp(11));
            LinearLayout details = column();
            add(details, text(entry.source, 16, colors.text, true), 0);
            add(details, text(entry.day.format(DATE) + " · " + entry.time.format(TIME),
                    12, colors.muted, false), 3);
            item.addView(details, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            TextView amount = text("+" + money(entry.amount), 16, colors.accent, true);
            amount.setGravity(Gravity.END);
            amount.setMaxWidth(dp(156));
            LinearLayout.LayoutParams amountParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            amountParams.setMarginStart(dp(8));
            item.addView(amount, amountParams);
            add(list, item, 0);
        }
        return list;
    }

    private void renderSettings() {
        add(content, heading("Cài đặt", 25, colors.text), 0);
        add(content, heading("Giọng đọc", 18, colors.text), 16);

        LinearLayout audio = panel();
        Switch enabled = new Switch(this);
        enabled.setText("Tự động đọc tiền nhận");
        enabled.setTextColor(colors.text);
        enabled.setTextSize(16);
        enabled.setMinHeight(dp(48));
        enabled.setChecked(prefs.getBoolean("enabled", true));
        enabled.setOnCheckedChangeListener((button, checked) -> prefs.edit().putBoolean("enabled", checked).apply());
        add(audio, enabled, 0);
        addDivider(audio);

        addSlider(audio, "Âm lượng giọng đọc", Math.round(Voice.volume(this) * 20), 20,
                progress -> (progress * 5) + "%", progress -> Voice.setVolume(this, progress / 20f));
        addSlider(audio, "Tốc độ đọc", Math.round((Voice.rate(this) - 0.5f) * 20), 30,
                progress -> String.format(VIETNAMESE, "%.2f×", 0.5f + progress / 20f),
                progress -> Voice.setRate(this, 0.5f + progress / 20f));

        voicePicker = action("", colors.accent, colors.tint, this::chooseVoice);
        add(audio, voicePicker, 10);
        voiceHint = text("", 14, colors.muted, false);
        add(audio, voiceHint, 8);
        add(audio, action("Cài đặt bộ đọc của Android", colors.accent, colors.tint,
                this::openSpeechSettings), 8);
        add(audio, action("Nghe thử " + money(PREVIEW_AMOUNT), colors.onAccent, colors.accent,
                this::previewVoice), 8);
        updateVoiceSettings();
        add(content, audio, 8);

        add(content, heading("Nguồn theo dõi", 18, colors.text), 19);
        LinearLayout sources = panel();
        for (BankSource source : BankSource.values()) {
            Switch toggle = new Switch(this);
            toggle.setText(source.label);
            toggle.setTextColor(colors.text);
            toggle.setTextSize(16);
            toggle.setMinHeight(dp(48));
            toggle.setChecked(source.isEnabled(prefs));
            toggle.setOnCheckedChangeListener((button, checked) -> source.setEnabled(prefs, checked));
            boolean installed = sourceInstalled(source);
            LinearLayout sourceRow = row();
            sourceRow.addView(toggle, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            TextView installation = text(installed ? "Đã cài" : "Chưa cài", 12,
                    installed ? colors.accent : colors.muted, false);
            LinearLayout.LayoutParams installationParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            installationParams.setMarginStart(dp(11));
            sourceRow.addView(installation, installationParams);
            add(sources, sourceRow, 0);
        }
        add(content, sources, 8);

        add(content, heading("Giao diện", 18, colors.text), 19);
        LinearLayout appearance = panel();
        add(appearance, action("Chế độ hiển thị · " + THEME_LABELS[themeIndex()],
                colors.accent, colors.tint, this::chooseTheme), 0);
        add(content, appearance, 8);

        add(content, heading("Dữ liệu trên thiết bị", 18, colors.text), 19);
        LinearLayout privacy = panel();
        add(privacy, text("Lịch sử lưu nguồn, số tiền và thời điểm trên điện thoại. "
                + "Mã xác thực được bỏ qua.", 14, colors.muted, false), 0);
        add(content, privacy, 8);
    }

    private interface SliderLabel {
        String format(int progress);
    }

    private interface SliderChange {
        void update(int progress);
    }

    private void addSlider(LinearLayout box, String label, int current, int maximum,
                           SliderLabel display, SliderChange change) {
        LinearLayout heading = row();
        TextView title = text(label, 15, colors.text, true);
        TextView value = text(display.format(current), 14, colors.accent, true);
        heading.addView(title, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        heading.addView(value);
        add(box, heading, 12);

        SeekBar slider = new SeekBar(this);
        slider.setMax(maximum);
        slider.setProgress(current);
        slider.setMinHeight(dp(48));
        slider.setContentDescription(label);
        if (Build.VERSION.SDK_INT >= 30) {
            slider.setStateDescription(value.getText());
        }
        slider.setProgressTintList(ColorStateList.valueOf(colors.accent));
        slider.setThumbTintList(ColorStateList.valueOf(colors.accent));
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar view, int progress, boolean fromUser) {
                value.setText(display.format(progress));
                if (Build.VERSION.SDK_INT >= 30) {
                    view.setStateDescription(value.getText());
                }
                if (fromUser) {
                    change.update(progress);
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar view) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar view) {
            }
        });
        add(box, slider, 0);
    }

    private boolean sourceInstalled(BankSource source) {
        try {
            getPackageManager().getApplicationInfo(source.packageName, 0);
            return true;
        } catch (PackageManager.NameNotFoundException unavailable) {
            return false;
        }
    }

    private void inspectVoice() {
        Voice.inspect(this, status -> {
            if (isDestroyed()) {
                return;
            }
            voiceStatus = status;
            updateVoiceSettings();
        });
    }

    private void updateVoiceSettings() {
        if (voicePicker == null) {
            return;
        }
        String label = "Tự động";
        String current = Voice.voiceId(this);
        if (voiceStatus != null) {
            for (Voice.Option option : voiceStatus.voices) {
                if (option.id.equals(current)) {
                    label = option.label;
                    break;
                }
            }
        }
        voicePicker.setText("Giọng đọc · " + label);
        if (voiceStatus == null) {
            voiceHint.setText("Đang kiểm tra giọng tiếng Việt…");
        } else if (voiceStatus.ready) {
            voiceHint.setText("Giọng tiếng Việt có thể phát ngoại tuyến.");
        } else {
            voiceHint.setText("Cài giọng tiếng Việt ngoại tuyến trong bộ đọc của Android.");
        }
    }

    private void chooseVoice() {
        String selected = Voice.voiceId(this);
        List<Voice.Option> voices = voiceStatus == null ? Collections.emptyList() : voiceStatus.voices;
        String[] labels = new String[voices.size() + 1];
        labels[0] = "Tự động";
        int checked = 0;
        for (int i = 0; i < voices.size(); i++) {
            Voice.Option voice = voices.get(i);
            labels[i + 1] = voice.label;
            if (voice.id.equals(selected)) {
                checked = i + 1;
            }
        }
        new AlertDialog.Builder(this)
                .setTitle("Giọng đọc")
                .setSingleChoiceItems(labels, checked, (dialog, choice) -> {
                    Voice.setVoiceId(this, choice == 0 ? "" : voices.get(choice - 1).id);
                    updateVoiceSettings();
                    dialog.dismiss();
                })
                .setNegativeButton("Đóng", null)
                .show();
    }

    private void previewVoice() {
        Voice.preview(this, PREVIEW_AMOUNT, status -> {
            if (!isFinishing() && !isDestroyed() && !status.ready) {
                Toast.makeText(this, "Cần giọng tiếng Việt ngoại tuyến để phát mẫu.", Toast.LENGTH_LONG).show();
            }
        });
    }

    private int themeIndex() {
        String theme = prefs.getString("theme", THEME_IDS[0]);
        for (int i = 0; i < THEME_IDS.length; i++) {
            if (THEME_IDS[i].equals(theme)) {
                return i;
            }
        }
        return 0;
    }

    private void chooseTheme() {
        new AlertDialog.Builder(this)
                .setTitle("Chế độ hiển thị")
                .setSingleChoiceItems(THEME_LABELS, themeIndex(), (dialog, choice) -> {
                    dialog.dismiss();
                    if (choice != themeIndex()) {
                        prefs.edit().putString("theme", THEME_IDS[choice]).apply();
                        recreate();
                    }
                })
                .setNegativeButton("Đóng", null)
                .show();
    }

    private ComponentName listenerComponent() {
        return new ComponentName(this, Listener.class);
    }

    private boolean listenerAllowed() {
        return getSystemService(NotificationManager.class)
                .isNotificationListenerAccessGranted(listenerComponent());
    }

    private void openListenerSettings() {
        if (Build.VERSION.SDK_INT >= 30) {
            Intent detail = new Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                    .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                            listenerComponent().flattenToString());
            if (openSettings(detail)) {
                return;
            }
        }
        if (!openSettings(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))) {
            Toast.makeText(this, "Thiết bị không mở được cài đặt quyền đọc thông báo.", Toast.LENGTH_LONG).show();
        }
    }

    private void openSpeechSettings() {
        if (!openSettings(new Intent("com.android.settings.TTS_SETTINGS"))) {
            openSettings(new Intent(Settings.ACTION_SETTINGS));
        }
    }

    private boolean openSettings(Intent intent) {
        try {
            startActivity(intent);
            return true;
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            return false;
        }
    }

    private List<TransactionStore.Entry> entriesOn(LocalDate day) {
        List<TransactionStore.Entry> matches = new ArrayList<>();
        for (TransactionStore.Entry entry : history) {
            if (entry.day.equals(day)) {
                matches.add(entry);
            }
        }
        return matches;
    }

    private static BigInteger total(List<TransactionStore.Entry> rows) {
        BigInteger sum = BigInteger.ZERO;
        for (TransactionStore.Entry entry : rows) {
            sum = sum.add(BigInteger.valueOf(entry.amount));
        }
        return sum;
    }

    private static String money(Number value) {
        return NumberFormat.getIntegerInstance(VIETNAMESE).format(value) + "\u00a0₫";
    }

    private String historyCount(int count) {
        if (!historyLoaded) {
            return historyUnavailable ? "Chưa tải được lịch sử" : "Đang tải";
        }
        return NumberFormat.getIntegerInstance(VIETNAMESE).format(count) + " giao dịch";
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private LinearLayout row() {
        LinearLayout layout = new LinearLayout(this);
        layout.setGravity(Gravity.CENTER_VERTICAL);
        return layout;
    }

    private LinearLayout panel() {
        LinearLayout layout = column();
        GradientDrawable background = rounded(colors.surface, 19);
        background.setStroke(dp(1), colors.border);
        layout.setBackground(background);
        layout.setPadding(dp(15), dp(12), dp(15), dp(12));
        return layout;
    }

    private TextView text(CharSequence value, int size, int color, boolean strong) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        if (strong) {
            view.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        }
        return view;
    }

    private TextView heading(String value, int size, int color) {
        TextView view = text(value, size, color, true);
        view.setAccessibilityHeading(true);
        return view;
    }

    private Button action(String label, int foreground, int background, Runnable callback) {
        Button button = new Button(this, null, android.R.attr.borderlessButtonStyle);
        button.setStateListAnimator(null);
        button.setBackground(ripple(background, 13, colors.touch));
        button.setText(label);
        button.setAllCaps(false);
        button.setTextColor(foreground);
        button.setTextSize(14);
        button.setMinHeight(dp(48));
        button.setMinimumHeight(dp(48));
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setPadding(dp(10), dp(4), dp(10), dp(4));
        button.setOnClickListener(view -> callback.run());
        return button;
    }

    private void add(LinearLayout target, View view, int top) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(top);
        target.addView(view, params);
    }

    private void buttonInRow(LinearLayout target, Button button, int start) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
        params.setMarginStart(dp(start));
        target.addView(button, params);
    }

    private void addDivider(LinearLayout layout) {
        View divider = new View(this);
        divider.setBackgroundColor(colors.border);
        layout.addView(divider, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)));
    }

    private GradientDrawable rounded(int color, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radius));
        return shape;
    }

    private RippleDrawable ripple(int fill, int radius, int highlight) {
        return new RippleDrawable(ColorStateList.valueOf(highlight), rounded(fill, radius),
                rounded(Color.WHITE, radius));
    }

    private int dp(float amount) {
        return Math.round(amount * getResources().getDisplayMetrics().density);
    }

    private static final class Palette {
        final int background;
        final int surface;
        final int border;
        final int text;
        final int muted;
        final int accent;
        final int onAccent;
        final int tint;
        final int touch;
        final int warningSurface;
        final int warningText;

        Palette(boolean dark) {
            background = dark ? 0xff0c1715 : 0xfff3f7f6;
            surface = dark ? 0xff142320 : Color.WHITE;
            border = dark ? 0xff2a413a : 0xffdfe9e5;
            text = dark ? 0xffe5f2ed : 0xff102823;
            muted = dark ? 0xffa8bfb7 : 0xff506762;
            accent = dark ? 0xff75dfbf : 0xff006e5e;
            onAccent = dark ? 0xff0c2721 : Color.WHITE;
            tint = dark ? 0xff1e3b32 : 0xffe2f5ef;
            touch = dark ? 0x30ffffff : 0x24102c24;
            warningSurface = dark ? 0xff3f3120 : 0xfffff1d6;
            warningText = dark ? 0xfff5ce91 : 0xff825016;
        }
    }
}
