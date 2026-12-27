package com.nooelec.pushtuner;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Typeface;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.media.AudioManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowInsets;
import android.widget.GridLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import com.nooelec.pushtuner.audio.RadioEngine;
import com.nooelec.pushtuner.audio.RadioForegroundService;
import com.nooelec.pushtuner.driver.AndroidUsbTransport;
import com.nooelec.pushtuner.driver.KnownRtlDevices;
import com.nooelec.pushtuner.driver.Rtl2832Device;
import com.nooelec.pushtuner.driver.Rtl2832Source;
import com.nooelec.pushtuner.driver.RtlTcpSource;
import com.nooelec.pushtuner.driver.SimulatedSdrSource;
import com.nooelec.pushtuner.model.DemodMode;
import com.nooelec.pushtuner.model.PresetBank;
import com.nooelec.pushtuner.model.PresetChannel;
import com.nooelec.pushtuner.model.PresetStore;
import com.nooelec.pushtuner.ui.DirectKeypadDialog;
import com.nooelec.pushtuner.ui.PresetEditDialog;
import com.nooelec.pushtuner.ui.SettingsDialog;
import com.nooelec.pushtuner.ui.SignalMeterView;
import com.nooelec.pushtuner.ui.SpectrumView;
import com.nooelec.pushtuner.ui.UiHelpers;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

/**
 * Push-button SDR tuner engineered for the Nooelec NESDR SMArt v5 (RTL2832U + R820T2)
 * on the Samsung Galaxy S25 Ultra.
 */
public final class MainActivity extends Activity implements RadioEngine.TelemetryListener {

    private static final String ACTION_USB_PERMISSION = "com.nooelec.pushtuner.USB_PERMISSION";
    private static final long[] STEP_OPTIONS = {
            1_000L, 5_000L, 12_500L, 25_000L, 100_000L, 200_000L, 1_000_000L
    };

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final RadioEngine engine = new RadioEngine();

    private PresetStore store;
    private UsbManager usbManager;
    private List<PresetBank> banks = new ArrayList<>();

    private int activeBankIndex = 0;
    private long currentFreqHz = 101_100_000L;
    private DemodMode currentMode = DemodMode.WFM;
    private long currentStepHz = 200_000L;
    private float squelchDb = -65f;
    private boolean manualGain = false;
    private int gainTenthDb = 297;
    private int ppm = 0;
    private int directPolicyOrd = 0;
    private boolean biasTee = false;
    private boolean showSpectrum = true;
    private String rtlTcpHost = "127.0.0.1";
    private int rtlTcpPort = 1234;
    private boolean isHardwareConnected = false;

    // UI references
    private TextView statusPill;
    private TextView modePill;
    private TextView freqDisplay;
    private TextView unitDisplay;
    private TextView subInfoDisplay;
    private TextView rfPathBadge;
    private TextView signalDbText;
    private TextView squelchStateBadge;
    private SignalMeterView signalMeter;
    private SpectrumView spectrumView;
    private LinearLayout bankStrip;
    private GridLayout presetGrid;
    private LinearLayout stepStrip;
    private TextView muteBtn;
    private TextView seekDownBtn;
    private TextView seekUpBtn;
    private TextView squelchLabel;
    private SeekBar squelchSeek;

    private final List<TextView> bankPills = new ArrayList<>();
    private final List<TextView> stepPills = new ArrayList<>();
    private final List<LinearLayout> presetCards = new ArrayList<>();

    // Press-and-hold step auto-repeat
    private int repeatDirection = 0;
    private final Runnable repeatStepRunnable = new Runnable() {
        @Override
        public void run() {
            if (repeatDirection != 0) {
                stepFrequency(repeatDirection);
                mainHandler.postDelayed(this, 110L);
            }
        }
    };

    private final BroadcastReceiver usbReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();
            if (ACTION_USB_PERMISSION.equals(action)) {
                UsbDevice device = getUsbDeviceFromIntent(intent);
                boolean granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false);
                if (granted && device != null) {
                    openRtlUsbDevice(device);
                } else {
                    Toast.makeText(context, "USB permission denied — running Demo RF mode", Toast.LENGTH_SHORT).show();
                    startDemoMode();
                }
            } else if (UsbManager.ACTION_USB_DEVICE_ATTACHED.equals(action)) {
                UsbDevice device = getUsbDeviceFromIntent(intent);
                if (KnownRtlDevices.isRtlSdr(device)) {
                    connectUsbOrRequestPermission(device);
                }
            } else if (UsbManager.ACTION_USB_DEVICE_DETACHED.equals(action)) {
                UsbDevice device = getUsbDeviceFromIntent(intent);
                if (KnownRtlDevices.isRtlSdr(device) && isHardwareConnected) {
                    isHardwareConnected = false;
                    Toast.makeText(context, "Nooelec RTL-SDR disconnected", Toast.LENGTH_SHORT).show();
                    startDemoMode();
                }
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setVolumeControlStream(AudioManager.STREAM_MUSIC);

        store = new PresetStore(this);
        usbManager = (UsbManager) getSystemService(Context.USB_SERVICE);

        loadSavedState();
        buildUi();
        registerUsbReceivers();

        engine.setListener(this);
        engine.setMode(currentMode);
        engine.setSquelchDb(squelchDb);
        engine.applyRfSettings(manualGain, gainTenthDb, ppm, getDirectPolicy(), biasTee);
        engine.tune(currentFreqHz);

        refreshAllUi();

        // Auto-connect if a Nooelec RTL-SDR is already plugged in, else start Demo RF so UI is live
        UsbDevice attached = findConnectedRtlDevice(getIntent());
        if (attached != null) {
            connectUsbOrRequestPermission(attached);
        } else {
            startDemoMode();
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        UsbDevice attached = findConnectedRtlDevice(intent);
        if (attached != null) {
            connectUsbOrRequestPermission(attached);
        }
    }

    @Override
    protected void onDestroy() {
        repeatDirection = 0;
        mainHandler.removeCallbacks(repeatStepRunnable);
        try { unregisterReceiver(usbReceiver); } catch (Throwable ignored) {}
        engine.stop();
        RadioForegroundService.stop(this);
        super.onDestroy();
    }

    private void loadSavedState() {
        banks = store.loadBanks();
        activeBankIndex = Math.max(0, Math.min(banks.size() - 1, store.getLastBankIndex()));
        currentFreqHz = store.getLastFreqHz();
        currentMode = store.getLastMode();
        currentStepHz = store.getLastStepHz();
        squelchDb = store.getSquelchDb();
        manualGain = store.isManualGain();
        gainTenthDb = store.getGainTenthDb();
        ppm = store.getPpm();
        directPolicyOrd = store.getDirectPolicyOrdinal();
        biasTee = store.isBiasTee();
        showSpectrum = store.isShowSpectrum();
        rtlTcpHost = store.getRtlTcpHost();
        rtlTcpPort = store.getRtlTcpPort();
    }

    private Rtl2832Device.DirectSamplingPolicy getDirectPolicy() {
        Rtl2832Device.DirectSamplingPolicy[] all = Rtl2832Device.DirectSamplingPolicy.values();
        return all[Math.max(0, Math.min(all.length - 1, directPolicyOrd))];
    }

    private void registerUsbReceivers() {
        IntentFilter filter = new IntentFilter();
        filter.addAction(ACTION_USB_PERMISSION);
        filter.addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED);
        filter.addAction(UsbManager.ACTION_USB_DEVICE_DETACHED);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(usbReceiver, filter, Context.RECEIVER_EXPORTED);
        } else {
            registerReceiver(usbReceiver, filter);
        }
    }

    @SuppressWarnings("deprecation")
    private static UsbDevice getUsbDeviceFromIntent(Intent intent) {
        if (intent == null) return null;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice.class);
        }
        return intent.getParcelableExtra(UsbManager.EXTRA_DEVICE);
    }

    private UsbDevice findConnectedRtlDevice(Intent launchIntent) {
        UsbDevice fromIntent = getUsbDeviceFromIntent(launchIntent);
        if (KnownRtlDevices.isRtlSdr(fromIntent)) {
            return fromIntent;
        }
        if (usbManager == null) return null;
        HashMap<String, UsbDevice> list = usbManager.getDeviceList();
        if (list == null) return null;
        for (UsbDevice dev : list.values()) {
            if (KnownRtlDevices.isRtlSdr(dev)) {
                return dev;
            }
        }
        return null;
    }

    private void connectUsbOrRequestPermission(UsbDevice device) {
        if (usbManager == null || device == null) {
            Toast.makeText(this, "Plug in Nooelec NESDR SMArt v5 via USB-C OTG adapter", Toast.LENGTH_LONG).show();
            return;
        }
        if (usbManager.hasPermission(device)) {
            openRtlUsbDevice(device);
        } else {
            Intent permIntent = new Intent(ACTION_USB_PERMISSION);
            // Android 14+ requires explicit package on FLAG_MUTABLE PendingIntents
            permIntent.setPackage(getPackageName());
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                flags |= PendingIntent.FLAG_MUTABLE;
            }
            PendingIntent pi = PendingIntent.getBroadcast(this, 0, permIntent, flags);
            usbManager.requestPermission(device, pi);
        }
    }

    private void openRtlUsbDevice(UsbDevice device) {
        statusPill.setText("● CONNECTING NESDR...");
        statusPill.setTextColor(UiHelpers.ACCENT_AMBER);
        new Thread(() -> {
            try {
                AndroidUsbTransport transport = AndroidUsbTransport.open(usbManager, device);
                Rtl2832Device rtl = new Rtl2832Device(transport);
                rtl.initialize();
                Rtl2832Source src = new Rtl2832Source(rtl, KnownRtlDevices.friendlyName(device));
                isHardwareConnected = true;
                engine.start(src);
                mainHandler.post(() -> {
                    Toast.makeText(this, "Connected: " + src.getSourceName(), Toast.LENGTH_SHORT).show();
                    updateForegroundService();
                });
            } catch (Throwable t) {
                isHardwareConnected = false;
                mainHandler.post(() -> {
                    Toast.makeText(this, "USB open failed: " + t.getMessage(), Toast.LENGTH_LONG).show();
                    startDemoMode();
                });
            }
        }, "UsbOpenThread").start();
    }

    private void connectRtlTcp(String host, int port) {
        statusPill.setText("● CONNECTING TCP...");
        statusPill.setTextColor(UiHelpers.ACCENT_AMBER);
        new Thread(() -> {
            try {
                RtlTcpSource src = new RtlTcpSource(host, port);
                isHardwareConnected = true;
                engine.start(src);
                mainHandler.post(() -> {
                    Toast.makeText(this, "Connected to " + host + ":" + port, Toast.LENGTH_SHORT).show();
                    updateForegroundService();
                });
            } catch (Throwable t) {
                isHardwareConnected = false;
                mainHandler.post(() -> {
                    Toast.makeText(this, "RTL-TCP failed: " + t.getMessage(), Toast.LENGTH_LONG).show();
                    startDemoMode();
                });
            }
        }, "TcpOpenThread").start();
    }

    private void startDemoMode() {
        isHardwareConnected = false;
        engine.start(new SimulatedSdrSource());
        RadioForegroundService.stop(this);
    }

    // ==================== UI CONSTRUCTION ====================

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(UiHelpers.BG_ROOT);

        // Edge-to-edge safe insets for Samsung Galaxy S25 Ultra status + navigation gesture bars
        int baseSide = UiHelpers.dp(this, 12);
        root.setPadding(baseSide, UiHelpers.dp(this, 10), baseSide, UiHelpers.dp(this, 10));
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            int top = insets.getSystemWindowInsetTop();
            int bottom = insets.getSystemWindowInsetBottom();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                android.graphics.Insets sys = insets.getInsets(WindowInsets.Type.systemBars());
                top = sys.top;
                bottom = sys.bottom;
            }
            v.setPadding(baseSide, top + UiHelpers.dp(this, 6), baseSide, bottom + UiHelpers.dp(this, 8));
            return insets;
        });

        // 1. Top Status & Mode Bar
        root.addView(buildTopBar());

        // 2. Hero Frequency Display + S-Meter + Mini-Spectrum Card
        root.addView(buildTunerDisplayCard());

        // 3. Band Selector Strip
        root.addView(buildBandSelector());

        // 4. Giant 3x4 Push-Button Preset Grid (fills main viewport!)
        presetGrid = new GridLayout(this);
        presetGrid.setColumnCount(3);
        presetGrid.setRowCount(4);
        LinearLayout.LayoutParams gridLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        gridLp.topMargin = UiHelpers.dp(this, 6);
        gridLp.bottomMargin = UiHelpers.dp(this, 6);
        root.addView(presetGrid, gridLp);

        // 5. Step Size Strip + Big Push-Button Step/Seek Deck + Squelch/Mute/Keypad Bar
        root.addView(buildBottomControlDeck());

        setContentView(root);
    }

    private View buildTopBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = UiHelpers.dp(this, 6);
        bar.setLayoutParams(lp);

        statusPill = new TextView(this);
        statusPill.setText("● CONNECT USB");
        statusPill.setTextColor(UiHelpers.ACCENT_AMBER);
        statusPill.setTextSize(12f);
        statusPill.setTypeface(Typeface.DEFAULT_BOLD);
        statusPill.setSingleLine(true);
        statusPill.setBackground(UiHelpers.tactileButton(
                this, UiHelpers.BG_SURFACE, UiHelpers.BORDER_SUBTLE, 0x3300E5FF, 20, 1));
        int hPad = UiHelpers.dp(this, 12);
        int vPad = UiHelpers.dp(this, 7);
        statusPill.setPadding(hPad, vPad, hPad, vPad);
        statusPill.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            UsbDevice dev = findConnectedRtlDevice(null);
            if (dev != null) {
                connectUsbOrRequestPermission(dev);
            } else {
                Toast.makeText(this, "No RTL-SDR found — plug in Nooelec NESDR v5 via USB-C OTG", Toast.LENGTH_LONG).show();
            }
        });
        bar.addView(statusPill, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        modePill = new TextView(this);
        modePill.setText("WFM");
        modePill.setTextColor(UiHelpers.ACCENT_CYAN);
        modePill.setTextSize(13f);
        modePill.setTypeface(Typeface.DEFAULT_BOLD);
        modePill.setGravity(Gravity.CENTER);
        modePill.setBackground(UiHelpers.tactileButton(
                this, UiHelpers.BG_CARD_ACTIVE, UiHelpers.ACCENT_CYAN, 0x4400E5FF, 20, 1.3f));
        modePill.setPadding(UiHelpers.dp(this, 14), vPad, UiHelpers.dp(this, 14), vPad);
        modePill.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            setMode(currentMode.next());
        });
        LinearLayout.LayoutParams modeLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        modeLp.leftMargin = UiHelpers.dp(this, 8);
        bar.addView(modePill, modeLp);

        TextView settingsBtn = new TextView(this);
        settingsBtn.setText("⚙");
        settingsBtn.setTextColor(UiHelpers.TEXT_PRIMARY);
        settingsBtn.setTextSize(18f);
        settingsBtn.setGravity(Gravity.CENTER);
        settingsBtn.setBackground(UiHelpers.tactileButton(
                this, UiHelpers.BG_SURFACE, UiHelpers.BORDER_SUBTLE, 0x33FFFFFF, 20, 1));
        LinearLayout.LayoutParams setLp = new LinearLayout.LayoutParams(
                UiHelpers.dp(this, 40), UiHelpers.dp(this, 36));
        setLp.leftMargin = UiHelpers.dp(this, 8);
        settingsBtn.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            openSettingsDialog();
        });
        bar.addView(settingsBtn, setLp);

        return bar;
    }

    private View buildTunerDisplayCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(UiHelpers.roundedCard(
                this, UiHelpers.BG_SURFACE, UiHelpers.BORDER_SUBTLE, 18, 1.2f));
        int pad = UiHelpers.dp(this, 12);
        card.setPadding(pad, UiHelpers.dp(this, 10), pad, UiHelpers.dp(this, 10));

        // Frequency readout row (tappable to open giant keypad!)
        LinearLayout freqRow = new LinearLayout(this);
        freqRow.setOrientation(LinearLayout.HORIZONTAL);
        freqRow.setGravity(Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        freqRow.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            openKeypad();
        });

        freqDisplay = new TextView(this);
        freqDisplay.setText("101.100");
        freqDisplay.setTextColor(UiHelpers.ACCENT_CYAN);
        freqDisplay.setTextSize(42f);
        freqDisplay.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        freqDisplay.setIncludeFontPadding(false);
        freqRow.addView(freqDisplay);

        unitDisplay = new TextView(this);
        unitDisplay.setText(" MHz");
        unitDisplay.setTextColor(UiHelpers.TEXT_SECONDARY);
        unitDisplay.setTextSize(17f);
        unitDisplay.setTypeface(Typeface.DEFAULT_BOLD);
        freqRow.addView(unitDisplay);
        card.addView(freqRow);

        // Info + RF Path row
        LinearLayout infoRow = new LinearLayout(this);
        infoRow.setOrientation(LinearLayout.HORIZONTAL);
        infoRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams infoLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        infoLp.topMargin = UiHelpers.dp(this, 2);
        infoRow.setLayoutParams(infoLp);

        subInfoDisplay = new TextView(this);
        subInfoDisplay.setText("Tap frequency for keypad • Hold any button to save");
        subInfoDisplay.setTextColor(UiHelpers.TEXT_SECONDARY);
        subInfoDisplay.setTextSize(11f);
        subInfoDisplay.setSingleLine(true);
        infoRow.addView(subInfoDisplay, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        rfPathBadge = new TextView(this);
        rfPathBadge.setText("R820T2");
        rfPathBadge.setTextColor(UiHelpers.ACCENT_CYAN);
        rfPathBadge.setTextSize(10f);
        rfPathBadge.setTypeface(Typeface.DEFAULT_BOLD);
        rfPathBadge.setPadding(UiHelpers.dp(this, 6), UiHelpers.dp(this, 2), UiHelpers.dp(this, 6), UiHelpers.dp(this, 2));
        rfPathBadge.setBackground(UiHelpers.roundedCard(this, UiHelpers.BG_ROOT, UiHelpers.BORDER_SUBTLE, 6, 1));
        infoRow.addView(rfPathBadge);
        card.addView(infoRow);

        // S-Meter + dBFS + Squelch open/closed badge
        LinearLayout meterRow = new LinearLayout(this);
        meterRow.setOrientation(LinearLayout.HORIZONTAL);
        meterRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams mLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        mLp.topMargin = UiHelpers.dp(this, 8);
        meterRow.setLayoutParams(mLp);

        signalMeter = new SignalMeterView(this);
        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(0, UiHelpers.dp(this, 16), 1f);
        barLp.rightMargin = UiHelpers.dp(this, 8);
        meterRow.addView(signalMeter, barLp);

        signalDbText = new TextView(this);
        signalDbText.setText("-90 dB");
        signalDbText.setTextColor(UiHelpers.TEXT_SECONDARY);
        signalDbText.setTextSize(11f);
        signalDbText.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        meterRow.addView(signalDbText);

        squelchStateBadge = new TextView(this);
        squelchStateBadge.setText("SQL");
        squelchStateBadge.setTextColor(UiHelpers.TEXT_MUTED);
        squelchStateBadge.setTextSize(10f);
        squelchStateBadge.setTypeface(Typeface.DEFAULT_BOLD);
        squelchStateBadge.setPadding(UiHelpers.dp(this, 6), UiHelpers.dp(this, 2), UiHelpers.dp(this, 6), UiHelpers.dp(this, 2));
        squelchStateBadge.setBackground(UiHelpers.roundedCard(this, UiHelpers.BG_ROOT, UiHelpers.BORDER_SUBTLE, 6, 1));
        LinearLayout.LayoutParams sqBLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        sqBLp.leftMargin = UiHelpers.dp(this, 6);
        meterRow.addView(squelchStateBadge, sqBLp);
        card.addView(meterRow);

        // Compact Live RF Mini-Spectrum
        spectrumView = new SpectrumView(this);
        spectrumView.setOnFrequencyOffsetSelected(deltaHz -> {
            spectrumView.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            long snapped = Math.round((currentFreqHz + deltaHz) / (double) currentStepHz) * currentStepHz;
            tuneTo(snapped, currentMode, currentStepHz);
        });
        LinearLayout.LayoutParams specLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, UiHelpers.dp(this, 78));
        specLp.topMargin = UiHelpers.dp(this, 8);
        card.addView(spectrumView, specLp);
        spectrumView.setVisibility(showSpectrum ? View.VISIBLE : View.GONE);

        return card;
    }

    private View buildBandSelector() {
        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);
        LinearLayout.LayoutParams scLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        scLp.topMargin = UiHelpers.dp(this, 8);
        scroll.setLayoutParams(scLp);

        bankStrip = new LinearLayout(this);
        bankStrip.setOrientation(LinearLayout.HORIZONTAL);
        scroll.addView(bankStrip);

        bankPills.clear();
        for (int i = 0; i < banks.size(); i++) {
            final int idx = i;
            PresetBank bank = banks.get(i);
            TextView pill = new TextView(this);
            pill.setText(bank.shortName);
            pill.setTextSize(13f);
            pill.setTypeface(Typeface.DEFAULT_BOLD);
            pill.setGravity(Gravity.CENTER);
            int hp = UiHelpers.dp(this, 14);
            int vp = UiHelpers.dp(this, 9);
            pill.setPadding(hp, vp, hp, vp);
            pill.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                selectBank(idx);
            });
            LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            pLp.rightMargin = UiHelpers.dp(this, 6);
            bankStrip.addView(pill, pLp);
            bankPills.add(pill);
        }
        return scroll;
    }

    private void rebuildPresetButtons() {
        presetGrid.removeAllViews();
        presetCards.clear();

        PresetBank bank = banks.get(activeBankIndex);
        int margin = UiHelpers.dp(this, 4);

        for (int i = 0; i < bank.channels.size(); i++) {
            final int slotIdx = i;
            PresetChannel ch = bank.channels.get(i);

            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setGravity(Gravity.CENTER);
            int pad = UiHelpers.dp(this, 6);
            card.setPadding(pad, pad, pad, pad);

            TextView labelTv = new TextView(this);
            labelTv.setText(ch.label);
            labelTv.setTextColor(UiHelpers.TEXT_PRIMARY);
            labelTv.setTextSize(13f);
            labelTv.setTypeface(Typeface.DEFAULT_BOLD);
            labelTv.setSingleLine(true);
            labelTv.setGravity(Gravity.CENTER);
            card.addView(labelTv);

            TextView freqTv = new TextView(this);
            freqTv.setText(PresetChannel.formatFrequency(ch.freqHz));
            freqTv.setTextColor(UiHelpers.ACCENT_CYAN);
            freqTv.setTextSize(16f);
            freqTv.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
            freqTv.setSingleLine(true);
            freqTv.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams fLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            fLp.topMargin = UiHelpers.dp(this, 2);
            card.addView(freqTv, fLp);

            TextView modeTv = new TextView(this);
            modeTv.setText(ch.mode.shortLabel);
            modeTv.setTextColor(UiHelpers.TEXT_MUTED);
            modeTv.setTextSize(10f);
            modeTv.setTypeface(Typeface.DEFAULT_BOLD);
            modeTv.setGravity(Gravity.CENTER);
            card.addView(modeTv);

            card.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                tuneTo(ch.freqHz, ch.mode, ch.stepHz);
            });

            card.setOnLongClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                PresetEditDialog.show(this, ch, currentFreqHz, currentMode, currentStepHz, updated -> {
                    bank.channels.set(slotIdx, updated);
                    store.saveBanks(banks);
                    rebuildPresetButtons();
                    updatePresetHighlights();
                });
                return true;
            });

            GridLayout.LayoutParams glp = new GridLayout.LayoutParams();
            glp.width = 0;
            glp.height = 0;
            glp.columnSpec = GridLayout.spec(i % 3, 1f);
            glp.rowSpec = GridLayout.spec(i / 3, 1f);
            glp.setMargins(margin, margin, margin, margin);
            presetGrid.addView(card, glp);
            presetCards.add(card);
        }
        updatePresetHighlights();
    }

    private View buildBottomControlDeck() {
        LinearLayout deck = new LinearLayout(this);
        deck.setOrientation(LinearLayout.VERTICAL);
        deck.setBackground(UiHelpers.roundedCard(
                this, UiHelpers.BG_SURFACE, UiHelpers.BORDER_SUBTLE, 18, 1.2f));
        int pad = UiHelpers.dp(this, 10);
        deck.setPadding(pad, UiHelpers.dp(this, 8), pad, UiHelpers.dp(this, 10));

        // Step size selector pills
        HorizontalScrollView stepScroll = new HorizontalScrollView(this);
        stepScroll.setHorizontalScrollBarEnabled(false);
        stepStrip = new LinearLayout(this);
        stepStrip.setOrientation(LinearLayout.HORIZONTAL);
        stepScroll.addView(stepStrip);

        stepPills.clear();
        for (long step : STEP_OPTIONS) {
            TextView pill = new TextView(this);
            pill.setText(PresetChannel.formatStep(step));
            pill.setTextSize(11.5f);
            pill.setTypeface(Typeface.DEFAULT_BOLD);
            pill.setGravity(Gravity.CENTER);
            int hp = UiHelpers.dp(this, 11);
            int vp = UiHelpers.dp(this, 6);
            pill.setPadding(hp, vp, hp, vp);
            pill.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                currentStepHz = step;
                store.saveTuningState(currentFreqHz, currentMode, currentStepHz, activeBankIndex);
                updateStepHighlights();
            });
            LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            pLp.rightMargin = UiHelpers.dp(this, 5);
            stepStrip.addView(pill, pLp);
            stepPills.add(pill);
        }
        deck.addView(stepScroll);

        // Giant Thumb Tuning Row: [ ◀◀ ] [  −  ] [  +  ] [ ▶▶ ]
        LinearLayout tuneRow = new LinearLayout(this);
        tuneRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, UiHelpers.dp(this, 58));
        tLp.topMargin = UiHelpers.dp(this, 8);
        tuneRow.setLayoutParams(tLp);

        seekDownBtn = makeDeckButton("◀◀\nSEEK", 12f, UiHelpers.BG_CARD, UiHelpers.ACCENT_AMBER);
        seekDownBtn.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            toggleSeek(-1);
        });

        TextView stepDownBtn = makeDeckButton("−", 30f, UiHelpers.BG_CARD_ACTIVE, UiHelpers.ACCENT_CYAN);
        attachHoldRepeat(stepDownBtn, -1);

        TextView stepUpBtn = makeDeckButton("+", 30f, UiHelpers.BG_CARD_ACTIVE, UiHelpers.ACCENT_CYAN);
        attachHoldRepeat(stepUpBtn, +1);

        seekUpBtn = makeDeckButton("▶▶\nSEEK", 12f, UiHelpers.BG_CARD, UiHelpers.ACCENT_AMBER);
        seekUpBtn.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            toggleSeek(+1);
        });

        tuneRow.addView(seekDownBtn, deckWeightLp(0.95f));
        tuneRow.addView(stepDownBtn, deckWeightLp(1.3f));
        tuneRow.addView(stepUpBtn, deckWeightLp(1.3f));
        tuneRow.addView(seekUpBtn, deckWeightLp(0.95f));
        deck.addView(tuneRow);

        // Quick Audio Mute + Keypad + Squelch Slider Row
        LinearLayout audioRow = new LinearLayout(this);
        audioRow.setOrientation(LinearLayout.HORIZONTAL);
        audioRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams aLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        aLp.topMargin = UiHelpers.dp(this, 8);
        audioRow.setLayoutParams(aLp);

        muteBtn = makeDeckButton("🔊 ON", 13f, UiHelpers.BG_CARD, UiHelpers.ACCENT_GREEN);
        muteBtn.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            boolean nextMute = !engine.isMuted();
            engine.setMuted(nextMute);
            updateMuteButton();
        });
        LinearLayout.LayoutParams muteLp = new LinearLayout.LayoutParams(
                UiHelpers.dp(this, 78), UiHelpers.dp(this, 42));
        muteLp.rightMargin = UiHelpers.dp(this, 6);
        audioRow.addView(muteBtn, muteLp);

        TextView keypadBtn = makeDeckButton("⌨ 123", 13f, UiHelpers.BG_CARD, UiHelpers.TEXT_PRIMARY);
        keypadBtn.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            openKeypad();
        });
        LinearLayout.LayoutParams keyLp = new LinearLayout.LayoutParams(
                UiHelpers.dp(this, 74), UiHelpers.dp(this, 42));
        keyLp.rightMargin = UiHelpers.dp(this, 8);
        audioRow.addView(keypadBtn, keyLp);

        LinearLayout sqBox = new LinearLayout(this);
        sqBox.setOrientation(LinearLayout.VERTICAL);
        squelchLabel = new TextView(this);
        squelchLabel.setTextColor(UiHelpers.TEXT_SECONDARY);
        squelchLabel.setTextSize(10.5f);
        squelchLabel.setTypeface(Typeface.DEFAULT_BOLD);
        sqBox.addView(squelchLabel);

        squelchSeek = new SeekBar(this);
        squelchSeek.setMax(75); // -100 dB (OFF) to -25 dB
        squelchSeek.setProgress(Math.max(0, Math.min(75, Math.round(squelchDb + 100f))));
        squelchSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                squelchDb = -100f + progress;
                engine.setSquelchDb(squelchDb);
                updateSquelchLabel();
            }
            @Override public void onStartTrackingTouch(SeekBar sb) {}
            @Override public void onStopTrackingTouch(SeekBar sb) {
                store.saveSquelchDb(squelchDb);
            }
        });
        sqBox.addView(squelchSeek);
        audioRow.addView(sqBox, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        deck.addView(audioRow);
        return deck;
    }

    private TextView makeDeckButton(String text, float sp, int bg, int fg) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(fg);
        tv.setTextSize(sp);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setGravity(Gravity.CENTER);
        tv.setBackground(UiHelpers.tactileButton(this, bg, UiHelpers.BORDER_SUBTLE, 0x4400E5FF, 14, 1.2f));
        return tv;
    }

    private LinearLayout.LayoutParams deckWeightLp(float weight) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, weight);
        int m = UiHelpers.dp(this, 3);
        lp.setMargins(m, 0, m, 0);
        return lp;
    }

    private void attachHoldRepeat(TextView btn, int dir) {
        btn.setOnTouchListener((v, event) -> {
            int action = event.getAction();
            if (action == MotionEvent.ACTION_DOWN) {
                v.setPressed(true);
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                stepFrequency(dir);
                repeatDirection = dir;
                mainHandler.removeCallbacks(repeatStepRunnable);
                mainHandler.postDelayed(repeatStepRunnable, 360L);
                return true;
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                v.setPressed(false);
                repeatDirection = 0;
                mainHandler.removeCallbacks(repeatStepRunnable);
                return true;
            }
            return false;
        });
    }

    // ==================== ACTIONS & STATE UPDATES ====================

    private void selectBank(int idx) {
        activeBankIndex = Math.max(0, Math.min(banks.size() - 1, idx));
        PresetBank bank = banks.get(activeBankIndex);
        subInfoDisplay.setText(bank.fullName);
        store.saveTuningState(currentFreqHz, currentMode, currentStepHz, activeBankIndex);
        updateBankHighlights();
        rebuildPresetButtons();
    }

    private void tuneTo(long freqHz, DemodMode mode, long stepHz) {
        currentFreqHz = Math.max(100_000L, Math.min(1_750_000_000L, freqHz));
        currentMode = mode;
        currentStepHz = stepHz;
        engine.setMode(mode);
        engine.tune(currentFreqHz);
        store.saveTuningState(currentFreqHz, currentMode, currentStepHz, activeBankIndex);
        updateFrequencyHeader();
        updateStepHighlights();
        updatePresetHighlights();
        updateForegroundService();
    }

    private void setMode(DemodMode mode) {
        currentMode = mode;
        engine.setMode(mode);
        store.saveTuningState(currentFreqHz, currentMode, currentStepHz, activeBankIndex);
        updateFrequencyHeader();
        updateForegroundService();
    }

    private void stepFrequency(int dir) {
        long next = currentFreqHz + (dir * currentStepHz);
        PresetBank bank = banks.get(activeBankIndex);
        // Gently wrap inside broadcast FM band if currently on the FM bank
        if ("fm".equals(bank.id)) {
            if (next > bank.maxFreqHz) next = bank.minFreqHz;
            if (next < bank.minFreqHz) next = bank.maxFreqHz;
        }
        tuneTo(next, currentMode, currentStepHz);
    }

    private void toggleSeek(int dir) {
        if (engine.isSeeking()) {
            engine.stopSeek();
            subInfoDisplay.setText(banks.get(activeBankIndex).fullName);
            return;
        }
        PresetBank bank = banks.get(activeBankIndex);
        long minHz = bank.minFreqHz;
        long maxHz = bank.maxFreqHz;
        if ("favs".equals(bank.id)) {
            // Seek within the neighborhood of the current frequency when on Favorites bank
            if (currentFreqHz >= 87_500_000L && currentFreqHz <= 108_000_000L) {
                minHz = 87_500_000L;
                maxHz = 108_000_000L;
            } else {
                minHz = Math.max(100_000L, currentFreqHz - 5_000_000L);
                maxHz = Math.min(1_750_000_000L, currentFreqHz + 5_000_000L);
            }
        }
        engine.startSeek(dir, currentStepHz, minHz, maxHz);
        subInfoDisplay.setText(dir > 0 ? "SEEKING UP... (Tap SEEK to stop)" : "SEEKING DOWN... (Tap SEEK to stop)");
    }

    private void openKeypad() {
        DirectKeypadDialog.show(this, currentFreqHz, enteredHz -> {
            DemodMode autoMode = inferModeForFrequency(enteredHz);
            tuneTo(enteredHz, autoMode, autoMode.defaultStepHz);
        });
    }

    private DemodMode inferModeForFrequency(long hz) {
        if (hz >= 87_500_000L && hz <= 108_000_000L) return DemodMode.WFM;
        if (hz >= 118_000_000L && hz <= 137_000_000L) return DemodMode.AM;
        if (hz < 30_000_000L) return DemodMode.AM;
        return DemodMode.NFM;
    }

    private void openSettingsDialog() {
        SettingsDialog.show(this, manualGain, gainTenthDb, ppm, directPolicyOrd, biasTee,
                showSpectrum, rtlTcpHost, rtlTcpPort, new SettingsDialog.Callback() {
                    @Override
                    public void onSettingsSaved(boolean mGain, int gTenth, int newPpm,
                                                int dPolicy, boolean bTee, boolean showSpec,
                                                String host, int port) {
                        manualGain = mGain;
                        gainTenthDb = gTenth;
                        ppm = newPpm;
                        directPolicyOrd = dPolicy;
                        biasTee = bTee;
                        showSpectrum = showSpec;
                        rtlTcpHost = host;
                        rtlTcpPort = port;

                        store.saveRfSettings(manualGain, gainTenthDb, ppm, directPolicyOrd, biasTee, rtlTcpHost, rtlTcpPort);
                        store.saveShowSpectrum(showSpectrum);

                        spectrumView.setVisibility(showSpectrum ? View.VISIBLE : View.GONE);
                        engine.applyRfSettings(manualGain, gainTenthDb, ppm, getDirectPolicy(), biasTee);
                    }

                    @Override
                    public void onConnectUsb() {
                        UsbDevice dev = findConnectedRtlDevice(null);
                        if (dev != null) {
                            connectUsbOrRequestPermission(dev);
                        } else {
                            Toast.makeText(MainActivity.this,
                                    "Plug in your Nooelec NESDR SMArt v5 via USB-C OTG adapter",
                                    Toast.LENGTH_LONG).show();
                        }
                    }

                    @Override
                    public void onConnectRtlTcp(String host, int port) {
                        rtlTcpHost = host;
                        rtlTcpPort = port;
                        store.saveRfSettings(manualGain, gainTenthDb, ppm, directPolicyOrd, biasTee, host, port);
                        connectRtlTcp(host, port);
                    }

                    @Override
                    public void onStartDemo() {
                        startDemoMode();
                    }

                    @Override
                    public void onResetPresets() {
                        store.resetBanksToDefault();
                        banks = store.loadBanks();
                        rebuildPresetButtons();
                        Toast.makeText(MainActivity.this, "Presets reset to defaults", Toast.LENGTH_SHORT).show();
                    }
                });
    }

    private void refreshAllUi() {
        updateFrequencyHeader();
        updateBankHighlights();
        rebuildPresetButtons();
        updateStepHighlights();
        updateMuteButton();
        updateSquelchLabel();
    }

    private void updateFrequencyHeader() {
        if (currentFreqHz >= 1_000_000L) {
            freqDisplay.setText(PresetChannel.formatFrequency(currentFreqHz));
            unitDisplay.setText(" MHz");
        } else {
            freqDisplay.setText(String.format("%.1f", currentFreqHz / 1000.0));
            unitDisplay.setText(" kHz");
        }
        modePill.setText(currentMode.shortLabel);
    }

    private void updateBankHighlights() {
        for (int i = 0; i < bankPills.size(); i++) {
            TextView pill = bankPills.get(i);
            boolean active = (i == activeBankIndex);
            pill.setTextColor(active ? UiHelpers.BG_ROOT : UiHelpers.TEXT_SECONDARY);
            pill.setBackground(UiHelpers.tactileButton(
                    this,
                    active ? UiHelpers.ACCENT_CYAN : UiHelpers.BG_SURFACE,
                    active ? UiHelpers.ACCENT_CYAN : UiHelpers.BORDER_SUBTLE,
                    0x44FFFFFF, 18, 1));
        }
    }

    private void updateStepHighlights() {
        for (int i = 0; i < stepPills.size(); i++) {
            TextView pill = stepPills.get(i);
            boolean active = (STEP_OPTIONS[i] == currentStepHz);
            pill.setTextColor(active ? UiHelpers.ACCENT_CYAN : UiHelpers.TEXT_SECONDARY);
            pill.setBackground(UiHelpers.tactileButton(
                    this,
                    active ? UiHelpers.BG_CARD_ACTIVE : UiHelpers.BG_ROOT,
                    active ? UiHelpers.ACCENT_CYAN : UiHelpers.BORDER_SUBTLE,
                    0x3300E5FF, 12, 1));
        }
    }

    private void updatePresetHighlights() {
        PresetBank bank = banks.get(activeBankIndex);
        for (int i = 0; i < presetCards.size() && i < bank.channels.size(); i++) {
            PresetChannel ch = bank.channels.get(i);
            boolean active = Math.abs(ch.freqHz - currentFreqHz) < 500L && ch.mode == currentMode;
            LinearLayout card = presetCards.get(i);
            card.setBackground(UiHelpers.tactileButton(
                    this,
                    active ? UiHelpers.BG_CARD_ACTIVE : UiHelpers.BG_CARD,
                    active ? UiHelpers.ACCENT_CYAN : UiHelpers.BORDER_SUBTLE,
                    0x4400E5FF, 14, active ? 2.0f : 1.0f));
        }
    }

    private void updateMuteButton() {
        boolean muted = engine.isMuted();
        muteBtn.setText(muted ? "🔇 MUTE" : "🔊 ON");
        muteBtn.setTextColor(muted ? UiHelpers.ACCENT_RED : UiHelpers.ACCENT_GREEN);
    }

    private void updateSquelchLabel() {
        if (squelchDb <= -98f) {
            squelchLabel.setText("SQUELCH: OFF (OPEN)");
        } else {
            squelchLabel.setText(String.format("SQUELCH: %.0f dB", squelchDb));
        }
    }

    private void updateForegroundService() {
        if (isHardwareConnected) {
            RadioForegroundService.startOrUpdate(
                    this,
                    PresetChannel.formatFrequencyWithUnit(currentFreqHz) + " • " + currentMode.shortLabel);
        }
    }

    // ==================== TELEMETRY CALLBACKS ====================

    @Override
    public void onTelemetry(float signalDb, boolean squelchOpen, float[] spectrumDb,
                            int activeDirectSampling, boolean seeking, long freqHz) {
        mainHandler.post(() -> {
            if (freqHz != currentFreqHz) {
                currentFreqHz = freqHz;
                updateFrequencyHeader();
                updatePresetHighlights();
            }
            signalMeter.setLevels(signalDb, squelchDb);
            signalDbText.setText(String.format("%4.0f dB", signalDb));

            boolean open = squelchOpen || squelchDb <= -98f;
            squelchStateBadge.setText(open ? "OPEN" : "SQL");
            squelchStateBadge.setTextColor(open ? UiHelpers.ACCENT_GREEN : UiHelpers.TEXT_MUTED);

            if (activeDirectSampling == 2) {
                rfPathBadge.setText("HF Q-DIRECT");
                rfPathBadge.setTextColor(UiHelpers.ACCENT_AMBER);
            } else if (activeDirectSampling == 1) {
                rfPathBadge.setText("HF I-DIRECT");
                rfPathBadge.setTextColor(UiHelpers.ACCENT_AMBER);
            } else {
                rfPathBadge.setText("R820T2");
                rfPathBadge.setTextColor(UiHelpers.ACCENT_CYAN);
            }

            if (showSpectrum && spectrumDb != null) {
                spectrumView.updateSpectrum(spectrumDb, squelchDb, Rtl2832Device.DEFAULT_SAMPLE_RATE);
            }
            if (!seeking && subInfoDisplay.getText().toString().startsWith("SEEKING")) {
                subInfoDisplay.setText(banks.get(activeBankIndex).fullName);
            }
        });
    }

    @Override
    public void onSourceConnected(String sourceName) {
        mainHandler.post(() -> {
            if (isHardwareConnected) {
                statusPill.setText("● " + sourceName);
                statusPill.setTextColor(UiHelpers.ACCENT_GREEN);
            } else {
                statusPill.setText("● DEMO MODE (Tap for USB)");
                statusPill.setTextColor(UiHelpers.ACCENT_AMBER);
            }
        });
    }

    @Override
    public void onSourceError(String message) {
        mainHandler.post(() -> {
            statusPill.setText("● DISCONNECTED (Tap USB)");
            statusPill.setTextColor(UiHelpers.ACCENT_RED);
            Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
        });
    }
}
