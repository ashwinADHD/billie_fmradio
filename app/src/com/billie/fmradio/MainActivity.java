package com.billie.fmradio;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.StatFs;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private static final String PREFS = "billie_fm_prefs";
    private static final int MIN_KHZ = 87500;
    private static final int MAX_KHZ = 108000;

    private final ExecutorService bg = Executors.newSingleThreadExecutor();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final RootFmController fm = new RootFmController();

    private UiKit uiKit;
    private StationStore store;

    private boolean isPowered, isSpeaker, isMuted, isRecording, isScanning, selectMode, curStereo;
    private int curFreq, curVol, curDbm = -128;
    private long recSecs;
    private String curRdsPs = "";

    private final Set<Integer> selectedFavs = new HashSet<>();
    private final List<StationStore.ScanEntry> scanned = new ArrayList<>();

    private TextView freqTv, statusBadgeTv, signalTv, rdsTv, volTv;
    private TextView recBtn, powerBtn, muteBtn, starBtn, outSpkBtn, outHpBtn;
    private TextView scanBtn, filtBtn, selectFavBtn, clearFavBtn, addCurBtn, recLimitBtn, recInfoTv;
    private DialView dial;
    private LinearLayout signalRow, favListBox, scanListBox;
    private ProgressBar scanProgress;
    private OnBackInvokedCallback backCallback;

    private boolean isVisible = false;
    private long lastVolSentMs = 0;

    private final Runnable pollTask = new Runnable() {
        @Override public void run() {
            if (isVisible && isPowered && !isScanning && fm.hasActiveShell()) {
                bg.execute(() -> {
                    RootFmController.FmState st = fm.readStateIfOpen();
                    if (st != null) ui.post(() -> applyState(st));
                });
            }
            if (isVisible) ui.postDelayed(this, 2500);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        uiKit = new UiKit(this);
        store = new StationStore(getSharedPreferences(PREFS, Context.MODE_PRIVATE));
        curFreq = store.lastFreq();
        curVol = store.lastVol();
        isSpeaker = store.lastSpeaker();

        setContentView(buildUi());
        registerPredictiveBack();
        refreshFavList();
        renderHeaderAndControls();
        // Do NOT request root automatically on cold launch — only when user taps Turn On / Auto Scan!
    }

    @Override
    protected void onResume() {
        super.onResume();
        isVisible = true;
        ui.removeCallbacks(pollTask);
        ui.postDelayed(pollTask, 2500);
    }

    @Override
    protected void onPause() {
        isVisible = false;
        ui.removeCallbacks(pollTask);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        isVisible = false;
        ui.removeCallbacks(pollTask);
        if (Build.VERSION.SDK_INT >= 33 && backCallback != null) {
            getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(backCallback);
        }
        fm.close();
        bg.shutdown();
        super.onDestroy();
    }

    private void registerPredictiveBack() {
        if (Build.VERSION.SDK_INT >= 33) {
            backCallback = () -> {
                if (selectMode) {
                    selectMode = false;
                    selectedFavs.clear();
                    refreshFavList();
                } else {
                    finish();
                }
            };
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    OnBackInvokedDispatcher.PRIORITY_DEFAULT, backCallback);
        }
    }

    private View buildUi() {
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(uiKit.bg);
        sv.setFillViewport(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        final int padH = uiKit.dp(16), padTop = uiKit.dp(12), padBot = uiKit.dp(24);
        root.setPadding(padH, padTop, padH, padBot);
        sv.addView(root);
        sv.setOnApplyWindowInsetsListener((v, insets) -> {
            Insets sb = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            root.setPadding(padH + sb.left, padTop + sb.top, padH + sb.right, padBot + sb.bottom);
            return insets;
        });

        // Material 3 Expressive Top App Bar
        LinearLayout header = uiKit.row(16);
        header.setPadding(uiKit.dp(6), uiKit.dp(4), uiKit.dp(4), uiKit.dp(16));
        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        titleCol.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView title = uiKit.label("FM Radio", uiKit.text, 28, true);
        title.setLetterSpacing(-0.02f);
        titleCol.addView(title);
        titleCol.addView(uiKit.label("Nord N10 5G • Offline Tuner", uiKit.muted, 12, false));
        statusBadgeTv = uiKit.staticChip("OFF", uiKit.surfaceHigh, uiKit.muted, 12, 6);
        header.addView(titleCol);
        header.addView(statusBadgeTv);
        root.addView(header);

        // Hero Tuner Card (M3 Expressive 28dp tonal surface, no border)
        LinearLayout card = uiKit.card(20, 20, 28, 14);
        LinearLayout topRow = uiKit.row(0);
        signalRow = uiKit.row(0);
        signalRow.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        signalTv = uiKit.label("Radio off", uiKit.muted, 12, false);
        signalRow.addView(uiKit.signalBars(-128));
        signalRow.addView(signalTv);
        starBtn = uiKit.pill("☆ Save", uiKit.surfaceHigh, uiKit.text, 14, 7);
        starBtn.setOnClickListener(v -> toggleFavorite());
        topRow.addView(signalRow);
        topRow.addView(starBtn);
        card.addView(topRow);

        // Hero Frequency Display
        LinearLayout freqRow = uiKit.row(0);
        freqRow.setGravity(Gravity.CENTER);
        freqRow.setPadding(0, uiKit.dp(18), 0, uiKit.dp(4));
        TextView prevBtn = uiKit.circleBtn("‹", 50);
        prevBtn.setOnClickListener(v -> stepFreq(-100));
        TextView nextBtn = uiKit.circleBtn("›", 50);
        nextBtn.setOnClickListener(v -> stepFreq(100));

        LinearLayout fCenter = new LinearLayout(this);
        fCenter.setGravity(Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        fCenter.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        fCenter.setOnClickListener(v -> showManualDialog());
        freqTv = uiKit.label(UiKit.fmtFreq(curFreq), uiKit.accent, 60, true);
        freqTv.setLetterSpacing(-0.03f);
        freqTv.setFontFeatureSettings("tnum");
        TextView unitTv = uiKit.label(" MHz", uiKit.muted, 16, false);
        unitTv.setPadding(0, 0, 0, uiKit.dp(11));
        fCenter.addView(freqTv);
        fCenter.addView(unitTv);
        freqRow.addView(prevBtn);
        freqRow.addView(fCenter);
        freqRow.addView(nextBtn);
        card.addView(freqRow);

        rdsTv = uiKit.label("Tap frequency for manual input", uiKit.muted, 12, false);
        rdsTv.setGravity(Gravity.CENTER);
        rdsTv.setPadding(0, 0, 0, uiKit.dp(16));
        rdsTv.setOnClickListener(v -> showManualDialog());
        card.addView(rdsTv);

        // Expressive Sliding Analog Dial
        dial = new DialView(this);
        dial.applyPalette(uiKit.bg, uiKit.accent, uiKit.muted, uiKit.green);
        LinearLayout.LayoutParams dialLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, uiKit.dp(76));
        dialLp.bottomMargin = uiKit.dp(18);
        dial.setFrequency(curFreq);
        dial.setListener(new DialView.Listener() {
            @Override public void onFrequencyChanging(int khz) {
                curFreq = khz;
                freqTv.setText(UiKit.fmtFreq(khz));
            }
            @Override public void onFrequencySelected(int khz) { tuneTo(khz); }
        });
        card.addView(dial, dialLp);

        // Primary Controls: Manual | Hero Power | Record
        LinearLayout ctrlRow = uiKit.row(16);
        TextView manualBtn = uiKit.pill("Manual", uiKit.surfaceHigh, uiKit.text, 0, 0);
        manualBtn.setLayoutParams(new LinearLayout.LayoutParams(0, uiKit.dp(48), 1f));
        manualBtn.setOnClickListener(v -> showManualDialog());

        powerBtn = uiKit.pill("Turn On", uiKit.green, uiKit.onGreen, 0, 0);
        powerBtn.setTextSize(15);
        LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(uiKit.dp(124), uiKit.dp(56));
        pLp.setMargins(uiKit.dp(10), 0, uiKit.dp(10), 0);
        powerBtn.setLayoutParams(pLp);
        powerBtn.setOnClickListener(v -> togglePower());

        recBtn = uiKit.pill("● Rec", uiKit.surfaceHigh, uiKit.text, 0, 0);
        recBtn.setLayoutParams(new LinearLayout.LayoutParams(0, uiKit.dp(48), 1f));
        recBtn.setOnClickListener(v -> toggleRecord());

        ctrlRow.addView(manualBtn);
        ctrlRow.addView(powerBtn);
        ctrlRow.addView(recBtn);
        card.addView(ctrlRow);

        // Segmented Output Capsule (Speaker / Headphones)
        LinearLayout outRow = uiKit.row(0);
        outRow.setBackground(uiKit.capsule(uiKit.bg, 0, false));
        outRow.setPadding(uiKit.dp(4), uiKit.dp(4), uiKit.dp(4), uiKit.dp(4));
        LinearLayout.LayoutParams outLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        outLp.bottomMargin = uiKit.dp(14);
        outSpkBtn = uiKit.pill("Speaker", 0, uiKit.text, 0, 0);
        outSpkBtn.setLayoutParams(new LinearLayout.LayoutParams(0, uiKit.dp(42), 1f));
        outSpkBtn.setOnClickListener(v -> setOutput(true));
        outHpBtn = uiKit.pill("Headphones", 0, uiKit.text, 0, 0);
        outHpBtn.setLayoutParams(new LinearLayout.LayoutParams(0, uiKit.dp(42), 1f));
        outHpBtn.setOnClickListener(v -> setOutput(false));
        outRow.addView(outSpkBtn);
        outRow.addView(outHpBtn);
        card.addView(outRow, outLp);

        // Dynamic Monet Volume Row
        LinearLayout volRow = uiKit.row(0);
        muteBtn = uiKit.pill("Mute", uiKit.surfaceHigh, uiKit.text, 14, 9);
        muteBtn.setOnClickListener(v -> toggleMute());
        SeekBar volSeek = new SeekBar(this);
        volSeek.setMax(100);
        volSeek.setProgress(curVol);
        volSeek.setProgressTintList(ColorStateList.valueOf(uiKit.accent));
        volSeek.setThumbTintList(ColorStateList.valueOf(uiKit.accent));
        volSeek.setProgressBackgroundTintList(ColorStateList.valueOf(uiKit.surfaceHighest));
        LinearLayout.LayoutParams vsLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        vsLp.setMargins(uiKit.dp(8), 0, uiKit.dp(8), 0);
        volSeek.setLayoutParams(vsLp);
        volSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int p, boolean fromUser) {
                curVol = p;
                volTv.setText(p + "%");
                long now = System.currentTimeMillis();
                if (fromUser && isPowered && now - lastVolSentMs > 120) {
                    lastVolSentMs = now;
                    sendCmd("VOL " + p);
                }
            }
            @Override public void onStartTrackingTouch(SeekBar sb) {}
            @Override public void onStopTrackingTouch(SeekBar sb) {
                store.setLastVol(curVol);
                if (isPowered) sendCmd("VOL " + curVol);
            }
        });
        volTv = uiKit.label(curVol + "%", uiKit.muted, 12, true);
        volTv.setMinWidth(uiKit.dp(38));
        volTv.setGravity(Gravity.END);
        volRow.addView(muteBtn);
        volRow.addView(volSeek);
        volRow.addView(volTv);
        card.addView(volRow);
        root.addView(card);

        // Recording Settings & Storage Card
        recLimitBtn = uiKit.pill(recLimitLabel(store.recLimitMin()), uiKit.accentContainer, uiKit.onAccentContainer, 12, 7);
        recLimitBtn.setOnClickListener(v -> cycleRecLimit());
        LinearLayout recCard = uiKit.sectionCard("Recording", recLimitBtn);
        recInfoTv = uiKit.label(buildRecInfo(), uiKit.muted, 12, false);
        recCard.addView(recInfoTv);
        root.addView(recCard);

        // Saved Stations Card
        selectFavBtn = uiKit.pill("Select", uiKit.surfaceHigh, uiKit.text, 12, 7);
        selectFavBtn.setLayoutParams(uiKit.wrapWithRightMargin(6));
        selectFavBtn.setOnClickListener(v -> onSelectFavBtn());
        clearFavBtn = uiKit.pill("Clear", uiKit.surfaceHigh, uiKit.red, 12, 7);
        clearFavBtn.setLayoutParams(uiKit.wrapWithRightMargin(6));
        clearFavBtn.setOnClickListener(v -> onClearOrCancelFavs());
        addCurBtn = uiKit.pill("+ Save", uiKit.accentContainer, uiKit.onAccentContainer, 12, 7);
        addCurBtn.setOnClickListener(v -> showFavoriteDialog(curFreq));
        LinearLayout favActions = uiKit.row(0);
        favActions.addView(selectFavBtn);
        favActions.addView(clearFavBtn);
        favActions.addView(addCurBtn);
        LinearLayout favCard = uiKit.sectionCard("Saved Stations", favActions);
        favListBox = new LinearLayout(this);
        favListBox.setOrientation(LinearLayout.VERTICAL);
        favCard.addView(favListBox);
        root.addView(favCard);

        // Scan Card
        filtBtn = uiKit.pill(filterLabel(store.scanMinDbm()), uiKit.surfaceHigh, uiKit.text, 12, 7);
        filtBtn.setLayoutParams(uiKit.wrapWithRightMargin(6));
        filtBtn.setOnClickListener(v -> cycleScanFilter());
        scanBtn = uiKit.pill("Auto Scan", uiKit.accent, uiKit.onAccent, 14, 7);
        scanBtn.setOnClickListener(v -> startScan());
        LinearLayout scanActions = uiKit.row(0);
        scanActions.addView(filtBtn);
        scanActions.addView(scanBtn);
        LinearLayout scanCard = uiKit.sectionCard("Stations", scanActions);
        scanProgress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        scanProgress.setIndeterminate(true);
        scanProgress.setIndeterminateTintList(ColorStateList.valueOf(uiKit.accent));
        scanProgress.setVisibility(View.GONE);
        scanCard.addView(scanProgress);
        scanListBox = new LinearLayout(this);
        scanListBox.setOrientation(LinearLayout.VERTICAL);
        scanListBox.addView(uiKit.label(
                "Tap Auto Scan to find solid peaks, or Manual for weak minor stations.", uiKit.muted, 12, false));
        scanCard.addView(scanListBox);
        root.addView(scanCard);

        return sv;
    }

    private void renderHeaderAndControls() {
        freqTv.setText(UiKit.fmtFreq(curFreq));
        dial.setFrequency(curFreq);

        signalRow.removeAllViews();
        signalRow.addView(uiKit.signalBars(isPowered ? curDbm : -128));
        if (isPowered) {
            statusBadgeTv.setText(isRecording ? "● REC" : "ON AIR");
            statusBadgeTv.setTextColor(isRecording ? uiKit.red : uiKit.green);
            statusBadgeTv.setBackground(uiKit.capsule(
                    isRecording ? uiKit.redContainer : uiKit.greenContainer, 0, false));
            powerBtn.setText("Turn Off");
            powerBtn.setTextColor(0xFF3B0907);
            powerBtn.setBackground(uiKit.capsule(uiKit.red, 0, true));
            signalTv.setText((curDbm > -128 ? (curDbm + " dBm • ") : "") + (curStereo ? "STEREO" : "MONO"));
        } else {
            statusBadgeTv.setText("OFF");
            statusBadgeTv.setTextColor(uiKit.muted);
            statusBadgeTv.setBackground(uiKit.capsule(uiKit.surfaceHigh, 0, false));
            powerBtn.setText("Turn On");
            powerBtn.setTextColor(uiKit.onGreen);
            powerBtn.setBackground(uiKit.capsule(uiKit.green, 0, true));
            signalTv.setText("Radio off");
        }
        signalRow.addView(signalTv);

        outSpkBtn.setBackground(uiKit.capsule(isSpeaker ? uiKit.accentContainer : 0, 0, true));
        outSpkBtn.setTextColor(isSpeaker ? uiKit.onAccentContainer : uiKit.muted);
        outHpBtn.setBackground(uiKit.capsule(!isSpeaker ? uiKit.accentContainer : 0, 0, true));
        outHpBtn.setTextColor(!isSpeaker ? uiKit.onAccentContainer : uiKit.muted);

        muteBtn.setText(isMuted ? "Muted" : "Mute");
        muteBtn.setBackground(uiKit.capsule(isMuted ? uiKit.redContainer : uiKit.surfaceHigh, 0, true));
        muteBtn.setTextColor(isMuted ? uiKit.red : uiKit.text);

        if (isRecording) {
            int lim = store.recLimitMin();
            String suffix = lim > 0 ? String.format(Locale.US, "/%dm", lim) : "";
            recBtn.setText(String.format(Locale.US, "■ %02d:%02d%s", recSecs / 60, recSecs % 60, suffix));
            recBtn.setBackground(uiKit.capsule(uiKit.redContainer, 0, true));
            recBtn.setTextColor(uiKit.red);
        } else {
            recBtn.setText("● Rec");
            recBtn.setBackground(uiKit.capsule(uiKit.surfaceHigh, 0, true));
            recBtn.setTextColor(uiKit.text);
        }

        boolean saved = store.contains(curFreq);
        starBtn.setText(saved ? "★ Saved" : "☆ Save");
        starBtn.setBackground(uiKit.capsule(saved ? uiKit.accentContainer : uiKit.surfaceHigh, 0, true));
        starBtn.setTextColor(saved ? uiKit.onAccentContainer : uiKit.text);

        Set<Integer> marks = new HashSet<>(store.freqs());
        for (StationStore.ScanEntry s : StationStore.filterCleanPeaks(scanned, store.scanMinDbm())) {
            marks.add(s.freqKhz);
        }
        dial.setMarkers(marks);
    }

    private void refreshFavList() {
        if (store.isEmpty()) {
            selectMode = false;
            selectedFavs.clear();
        }
        if (selectMode) {
            selectFavBtn.setText("Delete (" + selectedFavs.size() + ")");
            selectFavBtn.setBackground(uiKit.capsule(uiKit.redContainer, 0, true));
            selectFavBtn.setTextColor(uiKit.red);
            clearFavBtn.setVisibility(View.VISIBLE);
            clearFavBtn.setText("Clear All");
            clearFavBtn.setTextColor(uiKit.red);
            addCurBtn.setText("Done");
            addCurBtn.setBackground(uiKit.capsule(uiKit.surfaceHighest, 0, true));
            addCurBtn.setTextColor(uiKit.text);
            addCurBtn.setOnClickListener(v -> {
                selectMode = false;
                selectedFavs.clear();
                refreshFavList();
            });
        } else {
            selectFavBtn.setText("Select");
            selectFavBtn.setBackground(uiKit.capsule(uiKit.surfaceHigh, 0, true));
            selectFavBtn.setTextColor(uiKit.text);
            clearFavBtn.setVisibility(View.GONE);
            addCurBtn.setText("+ Save");
            addCurBtn.setBackground(uiKit.capsule(uiKit.accentContainer, 0, true));
            addCurBtn.setTextColor(uiKit.onAccentContainer);
            addCurBtn.setOnClickListener(v -> showFavoriteDialog(curFreq));
        }

        favListBox.removeAllViews();
        if (store.isEmpty()) {
            favListBox.addView(uiKit.label(
                    "No saved stations yet. Tap + Save or ☆ next to a scanned station.", uiKit.muted, 12, false));
            return;
        }
        for (Map.Entry<Integer, String> e : store.all().entrySet()) {
            final int f = e.getKey();
            final boolean active = (f == curFreq);
            final boolean checked = selectedFavs.contains(f);
            String title = UiKit.fmtFreq(f) + " MHz" + (active && isPowered && !selectMode ? "  •  LIVE" : "");

            View[] actions;
            if (selectMode) {
                TextView delBtn = uiKit.pill("✕", uiKit.redContainer, uiKit.red, 11, 6);
                delBtn.setOnClickListener(v -> new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                        .setTitle("Delete " + UiKit.fmtFreq(f) + " MHz?")
                        .setMessage("Remove this station from Saved Stations?")
                        .setPositiveButton("Delete", (d, w) -> {
                            store.remove(f);
                            selectedFavs.remove(f);
                            refreshFavList();
                            renderHeaderAndControls();
                            toast("Deleted " + UiKit.fmtFreq(f) + " MHz");
                        })
                        .setNegativeButton("Cancel", null)
                        .show());
                actions = new View[]{delBtn};
            } else {
                TextView editBtn = uiKit.pill("Edit", uiKit.surfaceHighest, uiKit.text, 12, 6);
                editBtn.setOnClickListener(v -> showFavoriteDialog(f));
                actions = new View[]{editBtn};
            }

            LinearLayout row = uiKit.stationRow(
                    title, e.getValue(), uiKit.muted,
                    active && !selectMode, selectMode && checked,
                    selectMode, checked,
                    (btn, isChecked) -> {
                        if (isChecked) selectedFavs.add(f); else selectedFavs.remove(f);
                        selectFavBtn.setText("Delete (" + selectedFavs.size() + ")");
                    },
                    actions);
            row.setOnClickListener(v -> {
                if (selectMode) {
                    if (selectedFavs.contains(f)) selectedFavs.remove(f); else selectedFavs.add(f);
                    refreshFavList();
                } else {
                    playFrequency(f);
                }
            });
            favListBox.addView(row);
        }
    }

    private void renderScanList() {
        scanListBox.removeAllViews();
        List<StationStore.ScanEntry> clean = StationStore.filterCleanPeaks(scanned, store.scanMinDbm());
        if (clean.isEmpty()) {
            scanListBox.addView(uiKit.label(
                    scanned.isEmpty()
                            ? "No stations found. Plug in a 3.5mm cable as antenna."
                            : "No stations meet " + filterLabel(store.scanMinDbm()) + " filter. Tap filter or Manual.",
                    uiKit.muted, 12, false));
            return;
        }
        TextView saveAllBtn = uiKit.pill("Save " + clean.size() + " Clean Stations", uiKit.accentContainer, uiKit.onAccentContainer, 14, 10);
        LinearLayout.LayoutParams salp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        salp.bottomMargin = uiKit.dp(10);
        saveAllBtn.setLayoutParams(salp);
        saveAllBtn.setOnClickListener(v -> {
            int added = store.addMissing(clean);
            refreshFavList();
            renderHeaderAndControls();
            toast("Saved " + added + " clean stations");
        });
        scanListBox.addView(saveAllBtn);

        for (StationStore.ScanEntry s : clean) {
            final int f = s.freqKhz;
            TextView saveBtn = uiKit.pill(store.contains(f) ? "★" : "☆", uiKit.surfaceHighest, uiKit.accent, 12, 6);
            saveBtn.setOnClickListener(v -> showFavoriteDialog(f));
            LinearLayout row = uiKit.stationRow(
                    UiKit.fmtFreq(f) + " MHz",
                    s.dbm + " dBm • " + (s.stereo ? "STEREO" : "mono"),
                    s.stereo ? uiKit.green : uiKit.muted,
                    f == curFreq && isPowered, false, false, false, null, saveBtn);
            row.setOnClickListener(v -> playFrequency(f));
            scanListBox.addView(row);
        }
    }

    private void onSelectFavBtn() {
        if (!selectMode) {
            if (store.isEmpty()) { toast("No saved stations to select"); return; }
            selectMode = true;
            selectedFavs.clear();
            refreshFavList();
            return;
        }
        if (selectedFavs.isEmpty()) { toast("Select stations to delete"); return; }
        int count = selectedFavs.size();
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Delete Selected?")
                .setMessage("Remove " + count + " selected station" + (count == 1 ? "" : "s") + "?")
                .setPositiveButton("Delete", (d, w) -> {
                    store.removeAll(selectedFavs);
                    selectedFavs.clear();
                    selectMode = false;
                    refreshFavList();
                    renderHeaderAndControls();
                    toast("Deleted " + count + " station" + (count == 1 ? "" : "s"));
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void onClearOrCancelFavs() {
        if (store.isEmpty()) { toast("Saved list is already empty"); return; }
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Clear Saved Stations?")
                .setMessage("Remove all " + store.all().size() + " saved stations?")
                .setPositiveButton("Clear All", (d, w) -> {
                    store.clear();
                    selectedFavs.clear();
                    selectMode = false;
                    refreshFavList();
                    renderHeaderAndControls();
                    toast("Cleared saved stations");
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void toggleFavorite() {
        if (store.contains(curFreq)) {
            store.remove(curFreq);
            refreshFavList();
            renderHeaderAndControls();
            toast("Removed " + UiKit.fmtFreq(curFreq) + " MHz");
        } else {
            showFavoriteDialog(curFreq);
        }
    }

    private void showFavoriteDialog(int freq) {
        EditText et = new EditText(this);
        String initial = store.nameOf(freq);
        if (initial.isEmpty() && freq == curFreq && !curRdsPs.isEmpty()) initial = curRdsPs;
        AlertDialog.Builder b = new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Save " + UiKit.fmtFreq(freq) + " MHz")
                .setView(uiKit.dialogInputBox(et, "Station name (optional)", initial))
                .setPositiveButton("Save", (d, w) -> {
                    store.put(freq, et.getText().toString());
                    refreshFavList();
                    renderHeaderAndControls();
                    renderScanList();
                })
                .setNegativeButton("Cancel", null);
        if (store.contains(freq)) {
            b.setNeutralButton("Delete", (d, w) -> {
                store.remove(freq);
                refreshFavList();
                renderHeaderAndControls();
            });
        }
        b.show();
    }

    private void showManualDialog() {
        EditText et = new EditText(this);
        et.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Manual Frequency (87.5–108.0 MHz)")
                .setMessage("Useful for weak or minor stations skipped by auto-scan.")
                .setView(uiKit.dialogInputBox(et, "e.g. 102.3 or 94.3", UiKit.fmtFreq(curFreq)))
                .setPositiveButton("Tune", (d, w) -> {
                    try {
                        int khz = (int) Math.round(Double.parseDouble(et.getText().toString().trim()) * 1000.0);
                        if (khz < MIN_KHZ || khz > MAX_KHZ) { toast("Enter 87.5 to 108.0 MHz"); return; }
                        playFrequency(khz);
                    } catch (Exception ex) { toast("Invalid frequency"); }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void stepFreq(int delta) {
        int next = curFreq + delta;
        if (next < MIN_KHZ) next = MAX_KHZ;
        if (next > MAX_KHZ) next = MIN_KHZ;
        tuneTo(next);
    }

    private void playFrequency(int khz) {
        curFreq = khz;
        store.setLastFreq(khz);
        if (!isPowered) togglePower(); else tuneTo(khz);
    }

    private void tuneTo(int khz) {
        curFreq = khz;
        store.setLastFreq(khz);
        renderHeaderAndControls();
        refreshFavList();
        if (isPowered) sendCmd("TUNE " + khz);
    }

    private void setOutput(boolean speaker) {
        isSpeaker = speaker;
        store.setLastSpeaker(speaker);
        renderHeaderAndControls();
        if (isPowered) sendCmd("OUT " + (speaker ? "speaker" : "headphones"));
    }

    private void toggleMute() {
        isMuted = !isMuted;
        renderHeaderAndControls();
        if (isPowered) sendCmd("MUTE " + (isMuted ? "1" : "0"));
    }

    private void togglePower() {
        if (isPowered) {
            isPowered = isRecording = isMuted = false;
            renderHeaderAndControls();
            refreshFavList();
            bg.execute(() -> {
                fm.stop();
                ui.post(() -> toast("FM Radio powered off"));
            });
            return;
        }
        isPowered = true;
        isMuted = false;
        renderHeaderAndControls();
        refreshFavList();
        final boolean spk = isSpeaker;
        final int f = curFreq, v = curVol;
        bg.execute(() -> {
            String err = fm.start(spk, f, v);
            if (err != null) {
                ui.post(() -> {
                    isPowered = false;
                    renderHeaderAndControls();
                    refreshFavList();
                    toast(err);
                });
            }
        });
    }

    private void toggleRecord() {
        if (!isPowered) { toast("Turn on FM Radio first"); return; }
        if (isRecording) {
            isRecording = false;
            renderHeaderAndControls();
            bg.execute(fm::stopRecording);
            toast("Saved recording to Music/FM Recordings");
        } else {
            String ts = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
            final String path = RootFmController.REC_DIR + "/FM_" + UiKit.fmtFreq(curFreq) + "MHz_" + ts + ".wav";
            isRecording = true;
            recSecs = 0;
            renderHeaderAndControls();
            bg.execute(() -> fm.startRecording(path));
            toast("Recording started...");
        }
    }

    private void startScan() {
        if (isScanning) return;
        isScanning = true;
        isPowered = isRecording = false;
        scanProgress.setVisibility(View.VISIBLE);
        scanBtn.setText("Scanning...");
        renderHeaderAndControls();
        bg.execute(() -> {
            List<StationStore.ScanEntry> found = fm.scan();
            ui.post(() -> {
                isScanning = false;
                scanProgress.setVisibility(View.GONE);
                scanBtn.setText("Auto Scan");
                scanned.clear();
                scanned.addAll(found);
                renderScanList();
                renderHeaderAndControls();
                int n = StationStore.filterCleanPeaks(scanned, store.scanMinDbm()).size();
                toast("Found " + n + " solid stations");
            });
        });
    }

    private void cycleScanFilter() {
        int cur = store.scanMinDbm();
        int next = (cur == -99) ? -92 : (cur == -92 ? -106 : -99);
        store.setScanMinDbm(next);
        filtBtn.setText(filterLabel(next));
        if (!scanned.isEmpty()) renderScanList();
        renderHeaderAndControls();
        toast("Filter: " + filterLabel(next) + " (≥ " + next + " dBm)");
    }

    private static String filterLabel(int minDbm) {
        if (minDbm >= -92) return "Strong";
        if (minDbm <= -106) return "All";
        return "Normal";
    }

    private void cycleRecLimit() {
        int cur = store.recLimitMin();
        int next = (cur == 30) ? 60 : (cur == 60 ? 0 : 30);
        store.setRecLimitMin(next);
        recLimitBtn.setText(recLimitLabel(next));
        recInfoTv.setText(buildRecInfo());
        renderHeaderAndControls();
        toast("Recording limit: " + recLimitLabel(next));
    }

    private static String recLimitLabel(int mins) {
        if (mins == 0) return "Unlimited";
        return "Limit: " + mins + " min";
    }

    private String buildRecInfo() {
        long freeMb = getFreeStorageMb();
        String freeStr = freeMb >= 1024
                ? String.format(Locale.US, "%.1f GB free (~%.0f hrs)", freeMb / 1024.0, freeMb / 691.2)
                : (freeMb + " MB free");
        int lim = store.recLimitMin();
        String limStr = lim == 0
                ? "Unlimited (up to ~6 hrs / 4 GB per single WAV file)"
                : ("Auto-stops at " + lim + " min (~" + Math.round(lim * 11.52) + " MB)");
        return "Saves to: Internal storage/Music/FM Recordings\n"
                + limStr + "\n"
                + "Format: 48 kHz stereo WAV • " + freeStr;
    }

    private long getFreeStorageMb() {
        try {
            StatFs sf = new StatFs("/sdcard");
            return sf.getAvailableBytes() / (1024L * 1024L);
        } catch (Exception e) {
            return 0;
        }
    }

    private void applyState(RootFmController.FmState st) {
        isPowered = st.powered;
        curDbm = st.dbm;
        curStereo = st.stereo;
        isRecording = st.recording;
        recSecs = st.recSecs;
        curRdsPs = st.ps;
        // Auto-stop when user's selected limit is reached, or free space < 200 MB
        if (isRecording) {
            int lim = store.recLimitMin();
            if (lim > 0 && recSecs >= lim * 60L) {
                isRecording = false;
                bg.execute(fm::stopRecording);
                toast("Reached " + lim + " min limit — recording saved");
            } else if (getFreeStorageMb() > 0 && getFreeStorageMb() < 200) {
                isRecording = false;
                bg.execute(fm::stopRecording);
                toast("Low storage — recording saved");
            }
        }
        if (!st.ps.isEmpty() || !st.rt.isEmpty()) {
            rdsTv.setText(st.ps + (!st.ps.isEmpty() && !st.rt.isEmpty() ? " — " : "") + st.rt);
        } else {
            rdsTv.setText(isPowered ? "Tap frequency for manual input" : "Radio off • Tap Turn On to listen");
        }
        renderHeaderAndControls();
        refreshFavList();
    }

    private void sendCmd(String c) {
        bg.execute(() -> fm.send(c));
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }
}
