package com.nooelec.pushtuner;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.Typeface;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.media.AudioManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowInsets;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import com.nooelec.pushtuner.audio.RadioEngine;
import com.nooelec.pushtuner.audio.RadioForegroundService;
import com.nooelec.pushtuner.decoders.DecodedTextMessage;
import com.nooelec.pushtuner.decoders.SstvDecoder;
import com.nooelec.pushtuner.decoders.UtilityMeterDecoder;
import com.nooelec.pushtuner.driver.AndroidUsbTransport;
import com.nooelec.pushtuner.driver.KnownRtlDevices;
import com.nooelec.pushtuner.driver.Rtl2832Device;
import com.nooelec.pushtuner.driver.Rtl2832Source;
import com.nooelec.pushtuner.driver.RtlTcpSource;
import com.nooelec.pushtuner.driver.SimulatedSdrSource;
import com.nooelec.pushtuner.model.AntennaAdvisor;
import com.nooelec.pushtuner.model.DemodMode;
import com.nooelec.pushtuner.model.PresetBank;
import com.nooelec.pushtuner.model.PresetChannel;
import com.nooelec.pushtuner.model.PresetStore;
import com.nooelec.pushtuner.ui.AntennaGuideView;
import com.nooelec.pushtuner.ui.ConstellationView;
import com.nooelec.pushtuner.ui.DirectKeypadDialog;
import com.nooelec.pushtuner.ui.GallerySaver;
import com.nooelec.pushtuner.ui.PresetEditDialog;
import com.nooelec.pushtuner.ui.RadioImageView;
import com.nooelec.pushtuner.ui.SettingsDialog;
import com.nooelec.pushtuner.ui.SignalMeterView;
import com.nooelec.pushtuner.ui.SpectrumView;
import com.nooelec.pushtuner.ui.UiHelpers;
import com.nooelec.pushtuner.ui.WaterfallView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Nooelec Push Tuner v2.0 for Samsung Galaxy S25 Ultra & Nooelec NESDR SMArt v5.
 * Combines giant push-button tuning with live Sound (WFM/NFM/AM/SSB), Text (RDS/APRS/POCSAG/CW),
 * Imagery (SSTV/HF WEFAX/APT/Waterfall), 900 MHz Utility Meter Finder, and live Antenna Renderings.
 */
public final class MainActivity extends Activity implements RadioEngine.TelemetryListener {

    private static final String ACTION_USB_PERMISSION = "com.nooelec.pushtuner.USB_PERMISSION";
    private static final long[] STEP_OPTIONS = {
            1_000L, 5_000L, 12_500L, 25_000L, 100_000L, 200_000L, 1_000_000L
    };

    private static final int TAB_TUNER   = 0;
    private static final int TAB_TEXT    = 1;
    private static final int TAB_IMAGE   = 2;
    private static final int TAB_METERS  = 3;
    private static final int TAB_ANTENNA = 4;

    private static final class MeterTrack {
        UtilityMeterDecoder.MeterReading latest;
        long firstConsumption;
        int packetCount;
        float bestRssiDb;
        boolean pinned;

        MeterTrack(UtilityMeterDecoder.MeterReading first) {
            this.latest = first;
            this.firstConsumption = first.consumption;
            this.packetCount = 1;
            this.bestRssiDb = first.rssiDb;
        }
    }

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final RadioEngine engine = new RadioEngine();

    private PresetStore store;
    private UsbManager usbManager;
    private List<PresetBank> banks = new ArrayList<>();

    private int activeTab = TAB_TUNER;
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

    private volatile boolean isHardwareConnected = false;
    private volatile boolean isActivityResumed = false;

    // Text & Meter runtime caches
    private final List<DecodedTextMessage> textMessages = new ArrayList<>();
    private final Map<Long, MeterTrack> discoveredMeters = new LinkedHashMap<>();
    private String meterFilterDigits = "";

    // Header & Spectrum views
    private TextView statusPill;
    private TextView modePill;
    private TextView freqDisplay;
    private TextView unitDisplay;
    private TextView subInfoDisplay;
    private TextView rfPathBadge;
    private TextView antennaQuickChip;
    private TextView signalDbText;
    private TextView squelchStateBadge;
    private SignalMeterView signalMeter;
    private SpectrumView spectrumView;

    // Workspace tabs & panels
    private final List<TextView> tabButtons = new ArrayList<>();
    private final View[] tabPanels = new View[5];

    // Tuner tab views
    private GridLayout presetGrid;
    private final List<TextView> bankPills = new ArrayList<>();
    private final List<TextView> stepPills = new ArrayList<>();
    private final List<LinearLayout> presetCards = new ArrayList<>();

    // Text tab views
    private TextView rdsStationTv;
    private TextView rdsRadioTextTv;
    private LinearLayout textLogContainer;
    private final List<TextView> textModePills = new ArrayList<>();

    // Image tab views
    private RadioImageView radioImageView;
    private WaterfallView waterfallView;
    private ConstellationView constellationView;
    private TextView imageStatusTv;
    private TextView recIqBtn;
    private LinearLayout sstvSubBar;
    private LinearLayout lrptSubBar;
    private LinearLayout wefaxSubBar;
    private final List<TextView> imageModePills = new ArrayList<>();

    // Meters tab views
    private TextView meterScanToggleBtn;
    private TextView meterSummaryTv;
    private LinearLayout meterListContainer;

    // Antenna tab views
    private AntennaGuideView antennaGuideView;
    private TextView antennaTitleTv;
    private TextView antennaLengthTv;
    private TextView antennaOrientTv;
    private TextView antennaPlacementTv;

    // Bottom deck views
    private TextView muteBtn;
    private TextView squelchLabel;
    private SeekBar squelchSeek;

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
            if (intent == null) return;
            String action = intent.getAction();
            if (ACTION_USB_PERMISSION.equals(action)) {
                UsbDevice device = getUsbDeviceFromIntent(intent);
                boolean granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false);
                if (granted && device != null) {
                    openRtlUsbDevice(device);
                } else {
                    Toast.makeText(context, "USB permission denied — running Demo RF mode", Toast.LENGTH_SHORT).show();
                    startDemoModeAsync();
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
                    startDemoModeAsync();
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
        selectTab(TAB_TUNER);

        UsbDevice attached = findConnectedRtlDevice(getIntent());
        if (attached != null) {
            connectUsbOrRequestPermission(attached);
        } else {
            startDemoModeAsync();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        isActivityResumed = true;
        updateForegroundService();
    }

    @Override
    protected void onPause() {
        isActivityResumed = false;
        super.onPause();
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
                    startDemoModeAsync();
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
                    startDemoModeAsync();
                });
            }
        }, "TcpOpenThread").start();
    }

    private void startDemoModeAsync() {
        isHardwareConnected = false;
        RadioForegroundService.stop(this);
        new Thread(() -> engine.start(new SimulatedSdrSource()), "DemoStartThread").start();
    }

    // ==================== UI CONSTRUCTION ====================

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(UiHelpers.BG_ROOT);

        int baseSide = UiHelpers.dp(this, 11);
        root.setPadding(baseSide, UiHelpers.dp(this, 8), baseSide, UiHelpers.dp(this, 8));
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            int top = insets.getSystemWindowInsetTop();
            int bottom = insets.getSystemWindowInsetBottom();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                android.graphics.Insets sys = insets.getInsets(WindowInsets.Type.systemBars());
                top = sys.top;
                bottom = sys.bottom;
            }
            v.setPadding(baseSide, top + UiHelpers.dp(this, 5), baseSide, bottom + UiHelpers.dp(this, 6));
            return insets;
        });

        // 1. Top Status + Mode + Settings Bar
        root.addView(buildTopBar());

        // 2. Compact Frequency Hero Card + S-Meter + Clickable Antenna Chip
        root.addView(buildTunerDisplayCard());

        // 3. 5-Tab Mode Switcher: TUNER | TEXT | IMAGE | METERS | ANTENNA
        root.addView(buildWorkspaceTabBar());

        // 4. Center Workspace Container (holds the active tab panel)
        FrameLayout workspace = new FrameLayout(this);
        LinearLayout.LayoutParams wsLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        wsLp.topMargin = UiHelpers.dp(this, 6);
        wsLp.bottomMargin = UiHelpers.dp(this, 6);
        root.addView(workspace, wsLp);

        tabPanels[TAB_TUNER]   = buildTunerPanel();
        tabPanels[TAB_TEXT]    = buildTextPanel();
        tabPanels[TAB_IMAGE]   = buildImagePanel();
        tabPanels[TAB_METERS]  = buildMetersPanel();
        tabPanels[TAB_ANTENNA] = buildAntennaPanel();

        for (View panel : tabPanels) {
            workspace.addView(panel, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        }

        // 5. Persistent Bottom Thumb-Zone Push-Button Control Deck
        root.addView(buildBottomControlDeck());

        setContentView(root);
    }

    private View buildTopBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = UiHelpers.dp(this, 5);
        bar.setLayoutParams(lp);

        statusPill = new TextView(this);
        statusPill.setText("● CONNECT USB");
        statusPill.setTextColor(UiHelpers.ACCENT_AMBER);
        statusPill.setTextSize(11.5f);
        statusPill.setTypeface(Typeface.DEFAULT_BOLD);
        statusPill.setSingleLine(true);
        statusPill.setBackground(UiHelpers.tactileButton(
                this, UiHelpers.BG_SURFACE, UiHelpers.BORDER_SUBTLE, 0x3300E5FF, 18, 1));
        int hPad = UiHelpers.dp(this, 10);
        int vPad = UiHelpers.dp(this, 6);
        statusPill.setPadding(hPad, vPad, hPad, vPad);
        statusPill.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            UsbDevice dev = findConnectedRtlDevice(null);
            if (dev != null) {
                connectUsbOrRequestPermission(dev);
            } else {
                Toast.makeText(this, "Plug in Nooelec NESDR SMArt v5 via USB-C OTG adapter", Toast.LENGTH_LONG).show();
            }
        });
        bar.addView(statusPill, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        modePill = new TextView(this);
        modePill.setText("WFM");
        modePill.setTextColor(UiHelpers.ACCENT_CYAN);
        modePill.setTextSize(12.5f);
        modePill.setTypeface(Typeface.DEFAULT_BOLD);
        modePill.setGravity(Gravity.CENTER);
        modePill.setBackground(UiHelpers.tactileButton(
                this, UiHelpers.BG_CARD_ACTIVE, UiHelpers.ACCENT_CYAN, 0x4400E5FF, 18, 1.2f));
        modePill.setPadding(UiHelpers.dp(this, 12), vPad, UiHelpers.dp(this, 12), vPad);
        modePill.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            setMode(currentMode.next());
        });
        LinearLayout.LayoutParams modeLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        modeLp.leftMargin = UiHelpers.dp(this, 6);
        bar.addView(modePill, modeLp);

        TextView settingsBtn = new TextView(this);
        settingsBtn.setText("⚙");
        settingsBtn.setTextColor(UiHelpers.TEXT_PRIMARY);
        settingsBtn.setTextSize(17f);
        settingsBtn.setGravity(Gravity.CENTER);
        settingsBtn.setBackground(UiHelpers.tactileButton(
                this, UiHelpers.BG_SURFACE, UiHelpers.BORDER_SUBTLE, 0x33FFFFFF, 18, 1));
        LinearLayout.LayoutParams setLp = new LinearLayout.LayoutParams(
                UiHelpers.dp(this, 36), UiHelpers.dp(this, 33));
        setLp.leftMargin = UiHelpers.dp(this, 6);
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
                this, UiHelpers.BG_SURFACE, UiHelpers.BORDER_SUBTLE, 16, 1.2f));
        int pad = UiHelpers.dp(this, 10);
        card.setPadding(pad, UiHelpers.dp(this, 8), pad, UiHelpers.dp(this, 8));

        // Frequency readout row (tap for keypad, OR drag left/right to fine-tune like a VFO dial!)
        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout freqRow = new LinearLayout(this);
        freqRow.setOrientation(LinearLayout.HORIZONTAL);
        freqRow.setGravity(Gravity.BOTTOM);
        attachFrequencyDisplayDragTuner(freqRow);

        freqDisplay = new TextView(this);
        freqDisplay.setText("101.100");
        freqDisplay.setTextColor(UiHelpers.ACCENT_CYAN);
        freqDisplay.setTextSize(34f);
        freqDisplay.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        freqDisplay.setIncludeFontPadding(false);
        freqRow.addView(freqDisplay);

        unitDisplay = new TextView(this);
        unitDisplay.setText(" MHz");
        unitDisplay.setTextColor(UiHelpers.TEXT_SECONDARY);
        unitDisplay.setTextSize(15f);
        unitDisplay.setTypeface(Typeface.DEFAULT_BOLD);
        freqRow.addView(unitDisplay);
        topRow.addView(freqRow, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        rfPathBadge = new TextView(this);
        rfPathBadge.setText("R820T2");
        rfPathBadge.setTextColor(UiHelpers.ACCENT_CYAN);
        rfPathBadge.setTextSize(10f);
        rfPathBadge.setTypeface(Typeface.DEFAULT_BOLD);
        rfPathBadge.setPadding(UiHelpers.dp(this, 6), UiHelpers.dp(this, 3), UiHelpers.dp(this, 6), UiHelpers.dp(this, 3));
        rfPathBadge.setBackground(UiHelpers.roundedCard(this, UiHelpers.BG_ROOT, UiHelpers.BORDER_SUBTLE, 6, 1));
        topRow.addView(rfPathBadge);
        card.addView(topRow);

        // Live recommended antenna length quick chip (tap to open full Antenna Blueprint Rendering!)
        antennaQuickChip = new TextView(this);
        antennaQuickChip.setText("📡 Telescopic • 16.9\" (43.0 cm)");
        antennaQuickChip.setTextColor(UiHelpers.ACCENT_AMBER);
        antennaQuickChip.setTextSize(11f);
        antennaQuickChip.setTypeface(Typeface.DEFAULT_BOLD);
        antennaQuickChip.setSingleLine(true);
        antennaQuickChip.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            selectTab(TAB_ANTENNA);
        });
        LinearLayout.LayoutParams antLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        antLp.topMargin = UiHelpers.dp(this, 2);
        card.addView(antennaQuickChip, antLp);

        subInfoDisplay = new TextView(this);
        subInfoDisplay.setText("◀ Drag frequency or spectrum to fine-tune • Tap for keypad ▶");
        subInfoDisplay.setTextColor(UiHelpers.TEXT_SECONDARY);
        subInfoDisplay.setTextSize(10.5f);
        subInfoDisplay.setSingleLine(true);
        card.addView(subInfoDisplay);

        // S-Meter + dBFS + SQL badge
        LinearLayout meterRow = new LinearLayout(this);
        meterRow.setOrientation(LinearLayout.HORIZONTAL);
        meterRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams mLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        mLp.topMargin = UiHelpers.dp(this, 5);
        meterRow.setLayoutParams(mLp);

        signalMeter = new SignalMeterView(this);
        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(0, UiHelpers.dp(this, 13), 1f);
        barLp.rightMargin = UiHelpers.dp(this, 6);
        meterRow.addView(signalMeter, barLp);

        signalDbText = new TextView(this);
        signalDbText.setText("-90 dB");
        signalDbText.setTextColor(UiHelpers.TEXT_SECONDARY);
        signalDbText.setTextSize(10.5f);
        signalDbText.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        meterRow.addView(signalDbText);

        squelchStateBadge = new TextView(this);
        squelchStateBadge.setText("SQL");
        squelchStateBadge.setTextColor(UiHelpers.TEXT_MUTED);
        squelchStateBadge.setTextSize(9.5f);
        squelchStateBadge.setTypeface(Typeface.DEFAULT_BOLD);
        squelchStateBadge.setPadding(UiHelpers.dp(this, 5), UiHelpers.dp(this, 2), UiHelpers.dp(this, 5), UiHelpers.dp(this, 2));
        squelchStateBadge.setBackground(UiHelpers.roundedCard(this, UiHelpers.BG_ROOT, UiHelpers.BORDER_SUBTLE, 5, 1));
        LinearLayout.LayoutParams sqBLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        sqBLp.leftMargin = UiHelpers.dp(this, 5);
        meterRow.addView(squelchStateBadge, sqBLp);
        card.addView(meterRow);

        return card;
    }

    private View buildWorkspaceTabBar() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = UiHelpers.dp(this, 6);
        row.setLayoutParams(lp);

        String[] labels = {"🎛 TUNER", "💬 TEXT", "🖼 IMAGE", "⚡ METERS", "📡 ANT"};
        tabButtons.clear();
        for (int i = 0; i < labels.length; i++) {
            final int tabIdx = i;
            TextView tv = new TextView(this);
            tv.setText(labels[i]);
            tv.setTextSize(11f);
            tv.setTypeface(Typeface.DEFAULT_BOLD);
            tv.setGravity(Gravity.CENTER);
            tv.setSingleLine(true);
            int vp = UiHelpers.dp(this, 8);
            tv.setPadding(UiHelpers.dp(this, 4), vp, UiHelpers.dp(this, 4), vp);
            tv.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                selectTab(tabIdx);
            });
            LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            int m = UiHelpers.dp(this, 2);
            tLp.setMargins(m, 0, m, 0);
            row.addView(tv, tLp);
            tabButtons.add(tv);
        }
        return row;
    }

    // ---- TAB 0: PUSH-BUTTON TUNER PANEL ----
    private View buildTunerPanel() {
        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);

        // Compact live RF Mini-Spectrum (tap peak to jump, drag left/right to smoothly fine-tune!)
        spectrumView = new SpectrumView(this);
        spectrumView.setOnFrequencyOffsetSelected(deltaHz -> {
            spectrumView.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            long snapped = Math.round((currentFreqHz + deltaHz) / (double) currentStepHz) * currentStepHz;
            tuneTo(snapped, currentMode, currentStepHz);
        });
        spectrumView.setOnFrequencyDragged(deltaHz -> fineTuneByDelta(spectrumView, deltaHz));
        LinearLayout.LayoutParams specLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, UiHelpers.dp(this, 62));
        specLp.bottomMargin = UiHelpers.dp(this, 6);
        container.addView(spectrumView, specLp);
        spectrumView.setVisibility(showSpectrum ? View.VISIBLE : View.GONE);

        // Band Selector Strip
        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);
        LinearLayout bankStrip = new LinearLayout(this);
        bankStrip.setOrientation(LinearLayout.HORIZONTAL);
        scroll.addView(bankStrip);

        bankPills.clear();
        for (int i = 0; i < banks.size(); i++) {
            final int idx = i;
            PresetBank bank = banks.get(i);
            TextView pill = new TextView(this);
            pill.setText(bank.shortName);
            pill.setTextSize(12f);
            pill.setTypeface(Typeface.DEFAULT_BOLD);
            pill.setGravity(Gravity.CENTER);
            int hp = UiHelpers.dp(this, 12);
            int vp = UiHelpers.dp(this, 7);
            pill.setPadding(hp, vp, hp, vp);
            pill.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                selectBank(idx);
            });
            LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            pLp.rightMargin = UiHelpers.dp(this, 5);
            bankStrip.addView(pill, pLp);
            bankPills.add(pill);
        }
        LinearLayout.LayoutParams scLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        scLp.bottomMargin = UiHelpers.dp(this, 5);
        container.addView(scroll, scLp);

        // Giant 3x4 Push-Button Preset Grid
        presetGrid = new GridLayout(this);
        presetGrid.setColumnCount(3);
        presetGrid.setRowCount(4);
        container.addView(presetGrid, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        return container;
    }

    // ---- TAB 1: LIVE TEXT DECODER PANEL (RDS / APRS / POCSAG / MORSE CW) ----
    private View buildTextPanel() {
        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);

        // Decoder mode selector + Copy / Clear
        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);
        textModePills.clear();
        for (RadioEngine.TextDecoderMode mode : RadioEngine.TextDecoderMode.values()) {
            TextView pill = new TextView(this);
            pill.setText(mode.label);
            pill.setTextSize(10.5f);
            pill.setTypeface(Typeface.DEFAULT_BOLD);
            pill.setGravity(Gravity.CENTER);
            pill.setPadding(UiHelpers.dp(this, 8), UiHelpers.dp(this, 6), UiHelpers.dp(this, 8), UiHelpers.dp(this, 6));
            pill.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                engine.setTextDecoderMode(mode);
                updateTextModePills();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            lp.setMargins(UiHelpers.dp(this, 2), 0, UiHelpers.dp(this, 2), 0);
            topRow.addView(pill, lp);
            textModePills.add(pill);
        }
        container.addView(topRow);

        // Live FM RDS Banner Card
        LinearLayout rdsCard = new LinearLayout(this);
        rdsCard.setOrientation(LinearLayout.VERTICAL);
        rdsCard.setBackground(UiHelpers.roundedCard(this, UiHelpers.BG_CARD, UiHelpers.BORDER_SUBTLE, 12, 1));
        int p = UiHelpers.dp(this, 10);
        rdsCard.setPadding(p, UiHelpers.dp(this, 8), p, UiHelpers.dp(this, 8));
        LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rLp.topMargin = UiHelpers.dp(this, 6);
        rLp.bottomMargin = UiHelpers.dp(this, 6);

        rdsStationTv = new TextView(this);
        rdsStationTv.setText("FM RDS: Waiting for broadcast FM station (88–108 MHz)...");
        rdsStationTv.setTextColor(UiHelpers.ACCENT_CYAN);
        rdsStationTv.setTextSize(13f);
        rdsStationTv.setTypeface(Typeface.DEFAULT_BOLD);
        rdsCard.addView(rdsStationTv);

        rdsRadioTextTv = new TextView(this);
        rdsRadioTextTv.setText("Tune any FM station for live song/artist text, or 144.390 MHz NFM for APRS packets.");
        rdsRadioTextTv.setTextColor(UiHelpers.TEXT_SECONDARY);
        rdsRadioTextTv.setTextSize(12f);
        rdsCard.addView(rdsRadioTextTv);
        container.addView(rdsCard, rLp);

        // Quick jump buttons + Copy / Clear
        LinearLayout quickRow = new LinearLayout(this);
        quickRow.setOrientation(LinearLayout.HORIZONTAL);
        TextView qAprs = makeMiniChip("APRS 144.390", UiHelpers.ACCENT_GREEN);
        qAprs.setOnClickListener(v -> {
            engine.setTextDecoderMode(RadioEngine.TextDecoderMode.APRS);
            updateTextModePills();
            tuneTo(144_390_000L, DemodMode.NFM, 5_000L);
        });
        TextView qRds = makeMiniChip("FM RDS 101.1", UiHelpers.ACCENT_CYAN);
        qRds.setOnClickListener(v -> {
            engine.setTextDecoderMode(RadioEngine.TextDecoderMode.RDS);
            updateTextModePills();
            tuneTo(101_100_000L, DemodMode.WFM, 200_000L);
        });
        TextView copyBtn = makeMiniChip("COPY", UiHelpers.TEXT_PRIMARY);
        copyBtn.setOnClickListener(v -> copyTextFeedToClipboard());
        TextView clearBtn = makeMiniChip("CLEAR", UiHelpers.ACCENT_AMBER);
        clearBtn.setOnClickListener(v -> {
            textMessages.clear();
            renderTextLog();
        });
        quickRow.addView(qAprs, chipLp());
        quickRow.addView(qRds, chipLp());
        quickRow.addView(copyBtn, chipLp());
        quickRow.addView(clearBtn, chipLp());
        LinearLayout.LayoutParams qLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        qLp.bottomMargin = UiHelpers.dp(this, 6);
        container.addView(quickRow, qLp);

        // Scrolling Decoded Radio Text Feed
        ScrollView scroll = new ScrollView(this);
        scroll.setBackground(UiHelpers.roundedCard(this, UiHelpers.BG_SURFACE, UiHelpers.BORDER_SUBTLE, 12, 1));
        textLogContainer = new LinearLayout(this);
        textLogContainer.setOrientation(LinearLayout.VERTICAL);
        textLogContainer.setPadding(p, p, p, p);
        scroll.addView(textLogContainer);
        container.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        updateTextModePills();
        renderTextLog();
        return container;
    }

    // ---- TAB 2: LIVE RADIO IMAGERY PANEL (SSTV / HF WEFAX / APT / WATERFALL) ----
    private View buildImagePanel() {
        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);

        // Image mode switcher pills
        LinearLayout modeRow = new LinearLayout(this);
        modeRow.setOrientation(LinearLayout.HORIZONTAL);
        imageModePills.clear();
        for (RadioEngine.ImageDecoderMode mode : RadioEngine.ImageDecoderMode.values()) {
            TextView pill = new TextView(this);
            pill.setText(mode.label);
            pill.setTextSize(11f);
            pill.setTypeface(Typeface.DEFAULT_BOLD);
            pill.setGravity(Gravity.CENTER);
            pill.setPadding(UiHelpers.dp(this, 6), UiHelpers.dp(this, 7), UiHelpers.dp(this, 6), UiHelpers.dp(this, 7));
            pill.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                setImageMode(mode);
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            lp.setMargins(UiHelpers.dp(this, 2), 0, UiHelpers.dp(this, 2), 0);
            modeRow.addView(pill, lp);
            imageModePills.add(pill);
        }
        container.addView(modeRow);

        // Sub-bar for SSTV (ISS UHF 437.550 Robot 36 + ISS VHF 145.800 + Doppler +/-2.5k!)
        sstvSubBar = new LinearLayout(this);
        sstvSubBar.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = UiHelpers.dp(this, 5);
        TextView issUhfBtn = makeMiniChip("🛰 437.55", UiHelpers.ACCENT_CYAN);
        issUhfBtn.setOnClickListener(v -> {
            engine.setSstvManualMode(SstvDecoder.Mode.ROBOT_36, true);
            tuneTo(437_550_000L, DemodMode.NFM, 2_500L);
        });
        TextView issVhfBtn = makeMiniChip("145.80", UiHelpers.ACCENT_AMBER);
        issVhfBtn.setOnClickListener(v -> {
            engine.setSstvManualMode(SstvDecoder.Mode.PD120, true);
            tuneTo(145_800_000L, DemodMode.NFM, 2_500L);
        });
        TextView dopMinus = makeMiniChip("DOP −2.5k", UiHelpers.TEXT_PRIMARY);
        dopMinus.setOnClickListener(v -> fineTuneByDelta(v, -2_500L));
        TextView dopPlus = makeMiniChip("DOP +2.5k", UiHelpers.TEXT_PRIMARY);
        dopPlus.setOnClickListener(v -> fineTuneByDelta(v, +2_500L));
        TextView r36Btn = makeMiniChip("R36", UiHelpers.ACCENT_GREEN);
        r36Btn.setOnClickListener(v -> engine.setSstvManualMode(SstvDecoder.Mode.ROBOT_36, true));
        sstvSubBar.addView(issUhfBtn, chipLp());
        sstvSubBar.addView(issVhfBtn, chipLp());
        sstvSubBar.addView(dopMinus, chipLp());
        sstvSubBar.addView(dopPlus, chipLp());
        sstvSubBar.addView(r36Btn, chipLp());
        container.addView(sstvSubBar, subLp);

        // Sub-bar for Meteor-M2-3 / M2-4 LRPT Weather Satellites (137.9 / 137.1 MHz + 72k/80k + REC SAT IQ)
        lrptSubBar = new LinearLayout(this);
        lrptSubBar.setOrientation(LinearLayout.HORIZONTAL);
        TextView m1379Btn = makeMiniChip("🛰 137.9", UiHelpers.ACCENT_CYAN);
        m1379Btn.setOnClickListener(v -> tuneTo(137_900_000L, DemodMode.NFM, 5_000L));
        TextView m1371Btn = makeMiniChip("137.1", UiHelpers.ACCENT_AMBER);
        m1371Btn.setOnClickListener(v -> tuneTo(137_100_000L, DemodMode.NFM, 5_000L));
        TextView sym72Btn = makeMiniChip("72k", UiHelpers.TEXT_PRIMARY);
        sym72Btn.setOnClickListener(v -> {
            engine.setLrptSymbolRate(72_000.0);
            Toast.makeText(this, "Meteor LRPT set to 72 kSym/s", Toast.LENGTH_SHORT).show();
        });
        TextView sym80Btn = makeMiniChip("80k", UiHelpers.TEXT_PRIMARY);
        sym80Btn.setOnClickListener(v -> {
            engine.setLrptSymbolRate(80_000.0);
            Toast.makeText(this, "Meteor LRPT set to 80 kSym/s", Toast.LENGTH_SHORT).show();
        });
        recIqBtn = makeMiniChip("⏺ REC IQ", UiHelpers.ACCENT_RED);
        recIqBtn.setOnClickListener(v -> toggleIqRecording());
        lrptSubBar.addView(m1379Btn, chipLp());
        lrptSubBar.addView(m1371Btn, chipLp());
        lrptSubBar.addView(sym72Btn, chipLp());
        lrptSubBar.addView(sym80Btn, chipLp());
        lrptSubBar.addView(recIqBtn, chipLp());
        container.addView(lrptSubBar, subLp);

        // Sub-bar for HF WEFAX (quick USCG frequencies + phase align nudge)
        wefaxSubBar = new LinearLayout(this);
        wefaxSubBar.setOrientation(LinearLayout.HORIZONTAL);
        TextView nmc8Btn = makeMiniChip("NMC 8.682", UiHelpers.ACCENT_CYAN);
        nmc8Btn.setOnClickListener(v -> tuneTo(8_682_000L, DemodMode.USB, 1_000L));
        TextView nmf9Btn = makeMiniChip("NMF 9.110", UiHelpers.ACCENT_CYAN);
        nmf9Btn.setOnClickListener(v -> tuneTo(9_110_000L, DemodMode.USB, 1_000L));
        TextView phaseLeft = makeMiniChip("◀ PHASE", UiHelpers.ACCENT_AMBER);
        phaseLeft.setOnClickListener(v -> engine.nudgeWefaxPhase(-1200));
        TextView phaseRight = makeMiniChip("PHASE ▶", UiHelpers.ACCENT_AMBER);
        phaseRight.setOnClickListener(v -> engine.nudgeWefaxPhase(+1200));
        wefaxSubBar.addView(nmc8Btn, chipLp());
        wefaxSubBar.addView(nmf9Btn, chipLp());
        wefaxSubBar.addView(phaseLeft, chipLp());
        wefaxSubBar.addView(phaseRight, chipLp());
        container.addView(wefaxSubBar, subLp);

        // Live Image / LRPT Constellation / Waterfall Display Canvas
        FrameLayout canvasHost = new FrameLayout(this);
        canvasHost.setBackground(UiHelpers.roundedCard(this, 0xFF0A0F18, UiHelpers.BORDER_SUBTLE, 12, 1.2f));
        int cPad = UiHelpers.dp(this, 3);
        canvasHost.setPadding(cPad, cPad, cPad, cPad);
        LinearLayout.LayoutParams chLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        chLp.topMargin = UiHelpers.dp(this, 5);
        chLp.bottomMargin = UiHelpers.dp(this, 5);

        radioImageView = new RadioImageView(this);
        waterfallView = new WaterfallView(this);
        waterfallView.setOnFrequencyOffsetSelected(deltaHz -> {
            long snapped = Math.round((currentFreqHz + deltaHz) / (double) currentStepHz) * currentStepHz;
            tuneTo(snapped, currentMode, currentStepHz);
        });
        waterfallView.setOnFrequencyDragged(deltaHz -> fineTuneByDelta(waterfallView, deltaHz));
        constellationView = new ConstellationView(this);
        canvasHost.addView(radioImageView);
        canvasHost.addView(waterfallView);
        canvasHost.addView(constellationView);
        container.addView(canvasHost, chLp);

        // Status + Save PNG to Gallery + Clear Row
        LinearLayout actionRow = new LinearLayout(this);
        actionRow.setOrientation(LinearLayout.HORIZONTAL);
        actionRow.setGravity(Gravity.CENTER_VERTICAL);

        imageStatusTv = new TextView(this);
        imageStatusTv.setText("SSTV Ready • Auto VIS Detect");
        imageStatusTv.setTextColor(UiHelpers.TEXT_SECONDARY);
        imageStatusTv.setTextSize(11f);
        imageStatusTv.setSingleLine(true);
        actionRow.addView(imageStatusTv, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView clearImgBtn = makeMiniChip("CLEAR", UiHelpers.ACCENT_AMBER);
        clearImgBtn.setOnClickListener(v -> {
            engine.resetActiveImage();
            radioImageView.clear(null);
            waterfallView.clear();
        });
        TextView saveImgBtn = makeMiniChip("💾 SAVE PNG", UiHelpers.ACCENT_GREEN);
        saveImgBtn.setOnClickListener(v -> saveActiveImageToGallery());
        actionRow.addView(clearImgBtn, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams svLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        svLp.leftMargin = UiHelpers.dp(this, 6);
        actionRow.addView(saveImgBtn, svLp);
        container.addView(actionRow);

        setImageMode(RadioEngine.ImageDecoderMode.SSTV);
        return container;
    }

    // ---- TAB 3: UTILITY METER BROADCAST FINDER (902-928 MHz ERT SCM) ----
    private View buildMetersPanel() {
        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);

        // Top action row: AUTO-HOP SCAN + TUNE 912.6 + CLEAR
        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);

        meterScanToggleBtn = makeMiniChip("▶ AUTO-HOP 902–928 MHz", UiHelpers.ACCENT_GREEN);
        meterScanToggleBtn.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            boolean nextHop = !engine.isMeterAutoHop();
            if (nextHop && (currentFreqHz < 902_000_000L || currentFreqHz > 928_000_000L)) {
                tuneTo(912_600_000L, DemodMode.AM, 100_000L);
            }
            engine.setMeterScannerActive(true, nextHop);
            updateMeterScanButton();
        });
        TextView tune912Btn = makeMiniChip("912.6 MHz", UiHelpers.ACCENT_CYAN);
        tune912Btn.setOnClickListener(v -> {
            engine.setMeterScannerActive(true, false);
            tuneTo(912_600_000L, DemodMode.AM, 100_000L);
            updateMeterScanButton();
        });
        TextView clearBtn = makeMiniChip("CLEAR", UiHelpers.ACCENT_AMBER);
        clearBtn.setOnClickListener(v -> {
            discoveredMeters.clear();
            renderMeterList();
        });

        LinearLayout.LayoutParams hopLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.8f);
        hopLp.rightMargin = UiHelpers.dp(this, 5);
        topRow.addView(meterScanToggleBtn, hopLp);
        topRow.addView(tune912Btn, chipLp());
        topRow.addView(clearBtn, chipLp());
        container.addView(topRow);

        // "Find My Meter" ID Filter Input
        EditText idFilterEdit = new EditText(this);
        idFilterEdit.setHint("Type digits printed on YOUR house meter to highlight it...");
        idFilterEdit.setHintTextColor(UiHelpers.TEXT_MUTED);
        idFilterEdit.setTextColor(UiHelpers.TEXT_PRIMARY);
        idFilterEdit.setTextSize(13f);
        idFilterEdit.setSingleLine(true);
        idFilterEdit.setBackground(UiHelpers.roundedCard(this, UiHelpers.BG_SURFACE, UiHelpers.BORDER_SUBTLE, 10, 1));
        int ePad = UiHelpers.dp(this, 9);
        idFilterEdit.setPadding(ePad, ePad, ePad, ePad);
        idFilterEdit.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                meterFilterDigits = s != null ? s.toString().trim() : "";
                renderMeterList();
            }
            @Override public void afterTextChanged(Editable s) {}
        });
        LinearLayout.LayoutParams fLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        fLp.topMargin = UiHelpers.dp(this, 5);
        fLp.bottomMargin = UiHelpers.dp(this, 5);
        container.addView(idFilterEdit, fLp);

        meterSummaryTv = new TextView(this);
        meterSummaryTv.setText("Sorted by STRONGEST signal first — your own meter is usually #1 at top!");
        meterSummaryTv.setTextColor(UiHelpers.ACCENT_AMBER);
        meterSummaryTv.setTextSize(11f);
        meterSummaryTv.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        sLp.bottomMargin = UiHelpers.dp(this, 4);
        container.addView(meterSummaryTv, sLp);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackground(UiHelpers.roundedCard(this, UiHelpers.BG_SURFACE, UiHelpers.BORDER_SUBTLE, 12, 1));
        meterListContainer = new LinearLayout(this);
        meterListContainer.setOrientation(LinearLayout.VERTICAL);
        int mPad = UiHelpers.dp(this, 8);
        meterListContainer.setPadding(mPad, mPad, mPad, mPad);
        scroll.addView(meterListContainer);
        container.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        renderMeterList();
        return container;
    }

    // ---- TAB 4: LIVE ANTENNA RENDERING & LENGTH GUIDE PANEL ----
    private View buildAntennaPanel() {
        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);

        antennaGuideView = new AntennaGuideView(this);
        LinearLayout.LayoutParams gLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1.35f);
        gLp.bottomMargin = UiHelpers.dp(this, 6);
        container.addView(antennaGuideView, gLp);

        ScrollView infoScroll = new ScrollView(this);
        infoScroll.setBackground(UiHelpers.roundedCard(this, UiHelpers.BG_SURFACE, UiHelpers.BORDER_SUBTLE, 14, 1));
        LinearLayout infoBox = new LinearLayout(this);
        infoBox.setOrientation(LinearLayout.VERTICAL);
        int p = UiHelpers.dp(this, 12);
        infoBox.setPadding(p, p, p, p);

        antennaTitleTv = new TextView(this);
        antennaTitleTv.setTextColor(UiHelpers.ACCENT_CYAN);
        antennaTitleTv.setTextSize(15f);
        antennaTitleTv.setTypeface(Typeface.DEFAULT_BOLD);
        infoBox.addView(antennaTitleTv);

        antennaLengthTv = new TextView(this);
        antennaLengthTv.setTextColor(UiHelpers.ACCENT_AMBER);
        antennaLengthTv.setTextSize(13.5f);
        antennaLengthTv.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        LinearLayout.LayoutParams lLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lLp.topMargin = UiHelpers.dp(this, 4);
        infoBox.addView(antennaLengthTv, lLp);

        antennaOrientTv = new TextView(this);
        antennaOrientTv.setTextColor(UiHelpers.TEXT_PRIMARY);
        antennaOrientTv.setTextSize(12.5f);
        LinearLayout.LayoutParams oLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        oLp.topMargin = UiHelpers.dp(this, 6);
        infoBox.addView(antennaOrientTv, oLp);

        antennaPlacementTv = new TextView(this);
        antennaPlacementTv.setTextColor(UiHelpers.TEXT_SECONDARY);
        antennaPlacementTv.setTextSize(12f);
        LinearLayout.LayoutParams plLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        plLp.topMargin = UiHelpers.dp(this, 6);
        infoBox.addView(antennaPlacementTv, plLp);

        infoScroll.addView(infoBox);
        container.addView(infoScroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 0.85f));

        return container;
    }

    private View buildBottomControlDeck() {
        LinearLayout deck = new LinearLayout(this);
        deck.setOrientation(LinearLayout.VERTICAL);
        deck.setBackground(UiHelpers.roundedCard(
                this, UiHelpers.BG_SURFACE, UiHelpers.BORDER_SUBTLE, 16, 1.2f));
        int pad = UiHelpers.dp(this, 8);
        deck.setPadding(pad, UiHelpers.dp(this, 6), pad, UiHelpers.dp(this, 8));

        // Step size selector pills
        HorizontalScrollView stepScroll = new HorizontalScrollView(this);
        stepScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout stepStrip = new LinearLayout(this);
        stepStrip.setOrientation(LinearLayout.HORIZONTAL);
        stepScroll.addView(stepStrip);

        stepPills.clear();
        for (long step : STEP_OPTIONS) {
            TextView pill = new TextView(this);
            pill.setText(PresetChannel.formatStep(step));
            pill.setTextSize(11f);
            pill.setTypeface(Typeface.DEFAULT_BOLD);
            pill.setGravity(Gravity.CENTER);
            int hp = UiHelpers.dp(this, 10);
            int vp = UiHelpers.dp(this, 5);
            pill.setPadding(hp, vp, hp, vp);
            pill.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                currentStepHz = step;
                store.saveTuningState(currentFreqHz, currentMode, currentStepHz, activeBankIndex);
                updateStepHighlights();
            });
            LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            pLp.rightMargin = UiHelpers.dp(this, 4);
            stepStrip.addView(pill, pLp);
            stepPills.add(pill);
        }
        deck.addView(stepScroll);

        // Giant Thumb Tuning Row: [ ◀◀ ] [  −  ] [  +  ] [ ▶▶ ]
        LinearLayout tuneRow = new LinearLayout(this);
        tuneRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, UiHelpers.dp(this, 50));
        tLp.topMargin = UiHelpers.dp(this, 6);
        tuneRow.setLayoutParams(tLp);

        TextView seekDownBtn = makeDeckButton("◀◀\nSEEK", 11f, UiHelpers.BG_CARD, UiHelpers.ACCENT_AMBER);
        seekDownBtn.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            toggleSeek(-1);
        });

        TextView stepDownBtn = makeDeckButton("−", 28f, UiHelpers.BG_CARD_ACTIVE, UiHelpers.ACCENT_CYAN);
        attachHoldRepeat(stepDownBtn, -1);

        TextView stepUpBtn = makeDeckButton("+", 28f, UiHelpers.BG_CARD_ACTIVE, UiHelpers.ACCENT_CYAN);
        attachHoldRepeat(stepUpBtn, +1);

        TextView seekUpBtn = makeDeckButton("▶▶\nSEEK", 11f, UiHelpers.BG_CARD, UiHelpers.ACCENT_AMBER);
        seekUpBtn.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            toggleSeek(+1);
        });

        tuneRow.addView(seekDownBtn, deckWeightLp(0.95f));
        tuneRow.addView(stepDownBtn, deckWeightLp(1.3f));
        tuneRow.addView(stepUpBtn, deckWeightLp(1.3f));
        tuneRow.addView(seekUpBtn, deckWeightLp(0.95f));
        deck.addView(tuneRow);

        // Mute + Keypad + Squelch Row
        LinearLayout audioRow = new LinearLayout(this);
        audioRow.setOrientation(LinearLayout.HORIZONTAL);
        audioRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams aLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        aLp.topMargin = UiHelpers.dp(this, 6);
        audioRow.setLayoutParams(aLp);

        muteBtn = makeDeckButton("🔊 ON", 12f, UiHelpers.BG_CARD, UiHelpers.ACCENT_GREEN);
        muteBtn.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            engine.setMuted(!engine.isMuted());
            updateMuteButton();
        });
        LinearLayout.LayoutParams muteLp = new LinearLayout.LayoutParams(
                UiHelpers.dp(this, 72), UiHelpers.dp(this, 38));
        muteLp.rightMargin = UiHelpers.dp(this, 5);
        audioRow.addView(muteBtn, muteLp);

        TextView keypadBtn = makeDeckButton("⌨ 123", 12f, UiHelpers.BG_CARD, UiHelpers.TEXT_PRIMARY);
        keypadBtn.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            openKeypad();
        });
        LinearLayout.LayoutParams keyLp = new LinearLayout.LayoutParams(
                UiHelpers.dp(this, 68), UiHelpers.dp(this, 38));
        keyLp.rightMargin = UiHelpers.dp(this, 6);
        audioRow.addView(keypadBtn, keyLp);

        LinearLayout sqBox = new LinearLayout(this);
        sqBox.setOrientation(LinearLayout.VERTICAL);
        squelchLabel = new TextView(this);
        squelchLabel.setTextColor(UiHelpers.TEXT_SECONDARY);
        squelchLabel.setTextSize(10f);
        squelchLabel.setTypeface(Typeface.DEFAULT_BOLD);
        sqBox.addView(squelchLabel);

        squelchSeek = new SeekBar(this);
        squelchSeek.setMax(75);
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
        tv.setBackground(UiHelpers.tactileButton(this, bg, UiHelpers.BORDER_SUBTLE, 0x4400E5FF, 12, 1.1f));
        return tv;
    }

    private TextView makeMiniChip(String text, int accent) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(accent);
        tv.setTextSize(11f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setGravity(Gravity.CENTER);
        tv.setSingleLine(true);
        tv.setBackground(UiHelpers.tactileButton(this, UiHelpers.BG_CARD, UiHelpers.BORDER_SUBTLE, 0x33FFFFFF, 10, 1));
        int hp = UiHelpers.dp(this, 8);
        int vp = UiHelpers.dp(this, 7);
        tv.setPadding(hp, vp, hp, vp);
        return tv;
    }

    private LinearLayout.LayoutParams chipLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        int m = UiHelpers.dp(this, 2);
        lp.setMargins(m, 0, m, 0);
        return lp;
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

    private long lastDragTuneHwMs = 0L;

    /**
     * Turns the big Frequency Readout into a silky VFO fine-tuning dial:
     *  - Short tap (<10 dp): opens Direct Entry Keypad
     *  - Drag left/right: fine-tunes smoothly in fine increments with haptic ticks!
     */
    private void attachFrequencyDisplayDragTuner(View target) {
        final float slopPx = UiHelpers.dp(this, 10f);
        final float pxPerNotch = UiHelpers.dp(this, 11f);
        final float[] state = new float[3]; // [0]=downX, [1]=accumDx, [2]=dragging(0/1)

        target.setOnTouchListener((v, event) -> {
            int action = event.getAction();
            if (action == MotionEvent.ACTION_DOWN) {
                state[0] = event.getX();
                state[1] = 0f;
                state[2] = 0f;
                return true;
            } else if (action == MotionEvent.ACTION_MOVE) {
                float x = event.getX();
                float totalDx = x - state[0];
                if (state[2] == 0f && Math.abs(totalDx) > slopPx) {
                    state[2] = 1f;
                    state[0] = x;
                    state[1] = 0f;
                    subInfoDisplay.setText("FINE TUNING  (Step: " + PresetChannel.formatStep(getFineTuneStepHz()) + ")");
                }
                if (state[2] == 1f) {
                    float dx = x - state[0];
                    state[0] = x;
                    state[1] += dx;
                    int notches = (int) (state[1] / pxPerNotch);
                    if (notches != 0) {
                        state[1] -= notches * pxPerNotch;
                        long fineStep = getFineTuneStepHz();
                        fineTuneByDelta(v, notches * fineStep);
                    }
                }
                return true;
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                if (state[2] == 0f && action == MotionEvent.ACTION_UP) {
                    v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                    openKeypad();
                } else if (state[2] == 1f) {
                    // Final exact commit to hardware & storage when finger lifts
                    engine.tune(currentFreqHz);
                    store.saveTuningState(currentFreqHz, currentMode, currentStepHz, activeBankIndex);
                    subInfoDisplay.setText("◀ Drag frequency or spectrum to fine-tune • Tap for keypad ▶");
                }
                state[2] = 0f;
                return true;
            }
            return false;
        });
    }

    private long getFineTuneStepHz() {
        if (currentMode == DemodMode.USB || currentMode == DemodMode.LSB) return 200L;
        if (currentMode == DemodMode.WFM) return 10_000L;
        if (currentStepHz <= 5_000L) return 500L;
        return Math.max(1_000L, currentStepHz / 10L);
    }

    private void fineTuneByDelta(View feedbackView, long deltaHz) {
        if (deltaHz == 0L) return;
        long next = Math.max(100_000L, Math.min(1_750_000_000L, currentFreqHz + deltaHz));
        // Round cleanly to 100 Hz for neat display
        next = Math.round(next / 100.0) * 100L;
        if (next == currentFreqHz) return;
        currentFreqHz = next;

        long now = System.currentTimeMillis();
        if (now - lastDragTuneHwMs >= 32L) {
            lastDragTuneHwMs = now;
            if (feedbackView != null) {
                feedbackView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            }
            engine.tune(currentFreqHz);
        }
        updateFrequencyHeader();
        updateAntennaViews();
        updatePresetHighlights();
    }

    // ==================== TAB & TUNING ACTIONS ====================

    private void selectTab(int tabIdx) {
        activeTab = tabIdx;
        for (int i = 0; i < tabPanels.length; i++) {
            tabPanels[i].setVisibility(i == tabIdx ? View.VISIBLE : View.GONE);
            TextView btn = tabButtons.get(i);
            boolean sel = (i == tabIdx);
            btn.setTextColor(sel ? UiHelpers.BG_ROOT : UiHelpers.TEXT_SECONDARY);
            btn.setBackground(UiHelpers.tactileButton(
                    this,
                    sel ? UiHelpers.ACCENT_CYAN : UiHelpers.BG_SURFACE,
                    sel ? UiHelpers.ACCENT_CYAN : UiHelpers.BORDER_SUBTLE,
                    0x44FFFFFF, 12, 1));
        }

        if (tabIdx == TAB_METERS) {
            engine.setMeterScannerActive(true, engine.isMeterAutoHop());
            if (currentFreqHz < 900_000_000L || currentFreqHz > 930_000_000L) {
                tuneTo(912_600_000L, DemodMode.AM, 100_000L);
            }
            updateMeterScanButton();
        } else {
            engine.setMeterScannerActive(false, false);
        }

        if (tabIdx == TAB_ANTENNA) {
            updateAntennaViews();
        }
    }

    private void setImageMode(RadioEngine.ImageDecoderMode mode) {
        engine.setImageDecoderMode(mode);
        boolean isWf = (mode == RadioEngine.ImageDecoderMode.WATERFALL);
        boolean isLrpt = (mode == RadioEngine.ImageDecoderMode.LRPT);
        waterfallView.setVisibility(isWf ? View.VISIBLE : View.GONE);
        constellationView.setVisibility(isLrpt ? View.VISIBLE : View.GONE);
        radioImageView.setVisibility((!isWf && !isLrpt) ? View.VISIBLE : View.GONE);
        sstvSubBar.setVisibility(mode == RadioEngine.ImageDecoderMode.SSTV ? View.VISIBLE : View.GONE);
        lrptSubBar.setVisibility(isLrpt ? View.VISIBLE : View.GONE);
        wefaxSubBar.setVisibility(mode == RadioEngine.ImageDecoderMode.WEFAX ? View.VISIBLE : View.GONE);

        if (mode == RadioEngine.ImageDecoderMode.SSTV) {
            imageStatusTv.setText("SAT SSTV Ready • Auto VIS (ISS 437.55 R36 / 145.80 PD120)");
        } else if (isLrpt) {
            imageStatusTv.setText("Meteor-M2-3/M2-4 LRPT (137.9 / 137.1) • Tap ⏺ REC IQ for SatDump");
        } else if (mode == RadioEngine.ImageDecoderMode.WEFAX) {
            imageStatusTv.setText("HF WEFAX 120 LPM Ready • Tune USCG 8.682 / 9.110 MHz USB");
        } else {
            imageStatusTv.setText("Live RF Waterfall Spectrogram (±480 kHz • Drag or tap to tune)");
        }

        RadioEngine.ImageDecoderMode[] all = RadioEngine.ImageDecoderMode.values();
        for (int i = 0; i < imageModePills.size() && i < all.length; i++) {
            boolean sel = (all[i] == mode);
            TextView pill = imageModePills.get(i);
            pill.setTextColor(sel ? UiHelpers.ACCENT_CYAN : UiHelpers.TEXT_SECONDARY);
            pill.setBackground(UiHelpers.tactileButton(
                    this,
                    sel ? UiHelpers.BG_CARD_ACTIVE : UiHelpers.BG_SURFACE,
                    sel ? UiHelpers.ACCENT_CYAN : UiHelpers.BORDER_SUBTLE,
                    0x3300E5FF, 10, 1));
        }
    }

    private void toggleIqRecording() {
        if (engine.isRecordingIq()) {
            String saved = engine.stopIqRecording();
            recIqBtn.setText("⏺ REC IQ");
            recIqBtn.setTextColor(UiHelpers.ACCENT_RED);
            Toast.makeText(this, "Saved baseband IQ to Downloads/NooelecTuner/" + saved, Toast.LENGTH_LONG).show();
        } else {
            try {
                String name = engine.startIqRecording(this);
                recIqBtn.setText("■ STOP REC");
                recIqBtn.setTextColor(UiHelpers.ACCENT_GREEN);
                Toast.makeText(this, "Recording IQ: " + name, Toast.LENGTH_SHORT).show();
            } catch (Throwable t) {
                Toast.makeText(this, "IQ Record failed: " + t.getMessage(), Toast.LENGTH_LONG).show();
            }
        }
    }

    private void updateTextModePills() {
        RadioEngine.TextDecoderMode cur = engine.getTextMode();
        RadioEngine.TextDecoderMode[] all = RadioEngine.TextDecoderMode.values();
        for (int i = 0; i < textModePills.size() && i < all.length; i++) {
            boolean sel = (all[i] == cur);
            TextView pill = textModePills.get(i);
            pill.setTextColor(sel ? UiHelpers.ACCENT_CYAN : UiHelpers.TEXT_SECONDARY);
            pill.setBackground(UiHelpers.tactileButton(
                    this,
                    sel ? UiHelpers.BG_CARD_ACTIVE : UiHelpers.BG_SURFACE,
                    sel ? UiHelpers.ACCENT_CYAN : UiHelpers.BORDER_SUBTLE,
                    0x3300E5FF, 10, 1));
        }
    }

    private void selectBank(int idx) {
        activeBankIndex = Math.max(0, Math.min(banks.size() - 1, idx));
        PresetBank bank = banks.get(activeBankIndex);
        subInfoDisplay.setText(bank.fullName);
        store.saveTuningState(currentFreqHz, currentMode, currentStepHz, activeBankIndex);
        updateBankHighlights();
        rebuildPresetButtons();
    }

    private void rebuildPresetButtons() {
        presetGrid.removeAllViews();
        presetCards.clear();

        PresetBank bank = banks.get(activeBankIndex);
        int margin = UiHelpers.dp(this, 3.5f);

        for (int i = 0; i < bank.channels.size(); i++) {
            final int slotIdx = i;
            PresetChannel ch = bank.channels.get(i);

            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setGravity(Gravity.CENTER);
            int pad = UiHelpers.dp(this, 5);
            card.setPadding(pad, pad, pad, pad);

            TextView labelTv = new TextView(this);
            labelTv.setText(ch.label);
            labelTv.setTextColor(UiHelpers.TEXT_PRIMARY);
            labelTv.setTextSize(12.5f);
            labelTv.setTypeface(Typeface.DEFAULT_BOLD);
            labelTv.setSingleLine(true);
            labelTv.setGravity(Gravity.CENTER);
            card.addView(labelTv);

            TextView freqTv = new TextView(this);
            freqTv.setText(PresetChannel.formatFrequency(ch.freqHz));
            freqTv.setTextColor(UiHelpers.ACCENT_CYAN);
            freqTv.setTextSize(15f);
            freqTv.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
            freqTv.setSingleLine(true);
            freqTv.setGravity(Gravity.CENTER);
            card.addView(freqTv);

            TextView modeTv = new TextView(this);
            modeTv.setText(ch.mode.shortLabel);
            modeTv.setTextColor(UiHelpers.TEXT_MUTED);
            modeTv.setTextSize(9.5f);
            modeTv.setTypeface(Typeface.DEFAULT_BOLD);
            modeTv.setGravity(Gravity.CENTER);
            card.addView(modeTv);

            card.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                tuneTo(ch.freqHz, ch.mode, ch.stepHz);
                autoConfigureDecoderForPreset(bank.id, ch);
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

    private void autoConfigureDecoderForPreset(String bankId, PresetChannel ch) {
        if ("sats".equals(bankId) || "image".equals(bankId)
                || ch.label.contains("SSTV") || ch.label.contains("FAX")
                || ch.label.contains("METEOR") || ch.label.contains("PD50")) {
            if (ch.label.contains("APRS")) {
                engine.setTextDecoderMode(RadioEngine.TextDecoderMode.APRS);
                updateTextModePills();
                selectTab(TAB_TEXT);
                return;
            }
            if (ch.label.contains("VOICE")) {
                return;
            }
            if (ch.label.contains("METEOR")) {
                setImageMode(RadioEngine.ImageDecoderMode.LRPT);
            } else if (ch.label.contains("FAX")) {
                setImageMode(RadioEngine.ImageDecoderMode.WEFAX);
            } else {
                if (ch.label.contains("UHF") || ch.label.contains("RS")) {
                    engine.setSstvManualMode(SstvDecoder.Mode.ROBOT_36, true);
                } else if (ch.label.contains("PD50")) {
                    engine.setSstvManualMode(SstvDecoder.Mode.PD50, true);
                } else if (ch.label.contains("VHF")) {
                    engine.setSstvManualMode(SstvDecoder.Mode.PD120, true);
                }
                setImageMode(RadioEngine.ImageDecoderMode.SSTV);
            }
            if ("image".equals(bankId) || "sats".equals(bankId)) {
                selectTab(TAB_IMAGE);
            }
        } else if ("meters".equals(bankId)) {
            selectTab(TAB_METERS);
        } else if ("text".equals(bankId)) {
            if (ch.label.contains("CW")) engine.setTextDecoderMode(RadioEngine.TextDecoderMode.CW);
            else if (ch.label.contains("POCSAG")) engine.setTextDecoderMode(RadioEngine.TextDecoderMode.POCSAG);
            else if (ch.label.contains("APRS") || ch.label.contains("PACKET")) engine.setTextDecoderMode(RadioEngine.TextDecoderMode.APRS);
            else if (ch.label.contains("RDS")) engine.setTextDecoderMode(RadioEngine.TextDecoderMode.RDS);
            updateTextModePills();
            selectTab(TAB_TEXT);
        }
    }

    private void tuneTo(long freqHz, DemodMode mode, long stepHz) {
        currentFreqHz = Math.max(100_000L, Math.min(1_750_000_000L, freqHz));
        currentMode = mode;
        currentStepHz = stepHz;
        engine.setMode(mode);
        engine.tune(currentFreqHz);
        store.saveTuningState(currentFreqHz, currentMode, currentStepHz, activeBankIndex);
        updateFrequencyHeader();
        updateAntennaViews();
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
        if (hz >= 900_000_000L && hz <= 928_000_000L) return DemodMode.AM;
        if (hz < 30_000_000L) return DemodMode.USB;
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
                        if (dev != null) connectUsbOrRequestPermission(dev);
                        else Toast.makeText(MainActivity.this,
                                "Plug in your Nooelec NESDR SMArt v5 via USB-C OTG adapter", Toast.LENGTH_LONG).show();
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
                        startDemoModeAsync();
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

    private void saveActiveImageToGallery() {
        Bitmap bmp = (engine.getImageMode() == RadioEngine.ImageDecoderMode.WATERFALL)
                ? waterfallView.exportBitmap()
                : radioImageView.exportBitmap();
        if (bmp == null) {
            Toast.makeText(this, "No radio image captured yet", Toast.LENGTH_SHORT).show();
            return;
        }
        String prefix = engine.getImageMode().name().toLowerCase();
        try {
            String saved = GallerySaver.savePngToGallery(this, bmp, "nooelec_" + prefix);
            Toast.makeText(this, "Saved to Gallery: Pictures/NooelecTuner/" + saved, Toast.LENGTH_LONG).show();
        } catch (Throwable t) {
            Toast.makeText(this, "Save failed: " + t.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void copyTextFeedToClipboard() {
        StringBuilder sb = new StringBuilder();
        for (DecodedTextMessage m : textMessages) {
            sb.append("[").append(m.formattedTime()).append("] ")
                    .append(m.protocol).append(" ").append(m.sender).append(": ")
                    .append(m.body).append("\n");
        }
        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("Nooelec Radio Text", sb.toString()));
            Toast.makeText(this, "Copied " + textMessages.size() + " radio messages", Toast.LENGTH_SHORT).show();
        }
    }

    // ==================== UI REFRESH HELPERS ====================

    private void refreshAllUi() {
        updateFrequencyHeader();
        updateAntennaViews();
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

    private void updateAntennaViews() {
        AntennaAdvisor.Recommendation rec = AntennaAdvisor.recommend(currentFreqHz);
        antennaQuickChip.setText(rec.compactBarText() + "  ▸ Diagram");
        if (antennaGuideView != null) {
            antennaGuideView.setFrequency(currentFreqHz);
            antennaTitleTv.setText(rec.antennaName + " — " + rec.bandSummary);
            antennaLengthTv.setText("LENGTH: " + rec.lengthCallout);
            antennaOrientTv.setText("ORIENTATION: " + rec.orientationTip);
            antennaPlacementTv.setText("TIP: " + rec.placementTip);
        }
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
                    0x44FFFFFF, 16, 1));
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
                    0x3300E5FF, 10, 1));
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
                    0x4400E5FF, 12, active ? 2.0f : 1.0f));
        }
    }

    private void updateMuteButton() {
        boolean muted = engine.isMuted();
        muteBtn.setText(muted ? "🔇 MUTE" : "🔊 ON");
        muteBtn.setTextColor(muted ? UiHelpers.ACCENT_RED : UiHelpers.ACCENT_GREEN);
    }

    private void updateSquelchLabel() {
        if (squelchDb <= -98f) squelchLabel.setText("SQUELCH: OFF");
        else squelchLabel.setText(String.format("SQUELCH: %.0f dB", squelchDb));
    }

    private void updateMeterScanButton() {
        boolean hopping = engine.isMeterAutoHop();
        meterScanToggleBtn.setText(hopping ? "■ STOP HOP SCAN" : "▶ AUTO-HOP 902–928 MHz");
        meterScanToggleBtn.setTextColor(hopping ? UiHelpers.ACCENT_RED : UiHelpers.ACCENT_GREEN);
    }

    private void renderTextLog() {
        textLogContainer.removeAllViews();
        if (textMessages.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("Listening for over-the-air radio text...\n\n• Broadcast FM (88–108 MHz): Live RDS station & song titles\n• 144.390 MHz NFM: Live APRS ham packets & weather stations\n• 152/454/929 MHz NFM: POCSAG pager text\n• HF USB/CW: Morse code beacons");
            empty.setTextColor(UiHelpers.TEXT_SECONDARY);
            empty.setTextSize(12.5f);
            textLogContainer.addView(empty);
            return;
        }
        int pad = UiHelpers.dp(this, 8);
        for (int i = textMessages.size() - 1; i >= 0; i--) {
            DecodedTextMessage m = textMessages.get(i);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setBackground(UiHelpers.roundedCard(this, UiHelpers.BG_CARD, UiHelpers.BORDER_SUBTLE, 10, 1));
            row.setPadding(pad, UiHelpers.dp(this, 6), pad, UiHelpers.dp(this, 6));

            TextView head = new TextView(this);
            head.setText(m.formattedTime() + "  [" + m.protocol + "]  " + m.sender);
            head.setTextColor("APRS".equals(m.protocol) ? UiHelpers.ACCENT_GREEN
                    : ("RDS".equals(m.protocol) ? UiHelpers.ACCENT_CYAN : UiHelpers.ACCENT_AMBER));
            head.setTextSize(11f);
            head.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
            row.addView(head);

            TextView body = new TextView(this);
            body.setText(m.body);
            body.setTextColor(UiHelpers.TEXT_PRIMARY);
            body.setTextSize(13f);
            row.addView(body);

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = UiHelpers.dp(this, 6);
            textLogContainer.addView(row, lp);
        }
    }

    private void renderMeterList() {
        meterListContainer.removeAllViews();
        if (discoveredMeters.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("Listening for 900 MHz Utility Meter broadcasts (Itron ERT SCM)...\n\nHOW TO FIND YOUR OWN METER:\n1. Collapse the whip to ~3.1\" (7.8 cm) — check the 📡 ANT tab.\n2. Tap ▶ AUTO-HOP 902–928 MHz (or stay on 912.6 / 915.0 MHz).\n3. Stand near the wall facing your electric, gas, or water meter.\n4. Meters appear here sorted by STRONGEST signal — your own meter is usually #1 at the top! Match the Meter ID against the barcode sticker on your meter.");
            empty.setTextColor(UiHelpers.TEXT_SECONDARY);
            empty.setTextSize(12f);
            meterListContainer.addView(empty);
            meterSummaryTv.setText("0 meters detected yet • Tap ▶ AUTO-HOP to scan 902–928 MHz");
            return;
        }

        List<MeterTrack> sorted = new ArrayList<>(discoveredMeters.values());
        Collections.sort(sorted, (a, b) -> {
            if (a.pinned != b.pinned) return a.pinned ? -1 : 1;
            return Float.compare(b.bestRssiDb, a.bestRssiDb);
        });

        meterSummaryTv.setText(sorted.size() + " meter(s) heard • Sorted by STRONGEST signal (tap any meter to pin as MY METER)");

        int pad = UiHelpers.dp(this, 9);
        for (int i = 0; i < sorted.size(); i++) {
            MeterTrack mt = sorted.get(i);
            UtilityMeterDecoder.MeterReading r = mt.latest;
            String idStr = String.valueOf(r.meterId);
            boolean matchesFilter = !meterFilterDigits.isEmpty() && idStr.contains(meterFilterDigits);
            if (!meterFilterDigits.isEmpty() && !matchesFilter) {
                continue;
            }

            boolean highlightMine = mt.pinned || matchesFilter || (i == 0 && r.rssiDb > -20f);
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackground(UiHelpers.tactileButton(
                    this,
                    highlightMine ? 0xFF103126 : UiHelpers.BG_CARD,
                    highlightMine ? UiHelpers.ACCENT_GREEN : UiHelpers.BORDER_SUBTLE,
                    0x3300E676, 12, highlightMine ? 1.8f : 1f));
            card.setPadding(pad, UiHelpers.dp(this, 7), pad, UiHelpers.dp(this, 7));

            String rankTag = mt.pinned ? "★ MY METER  " : (i == 0 ? "📶 CLOSEST  " : "");
            TextView title = new TextView(this);
            title.setText(rankTag + r.commodity.label + "  •  ID: " + idStr);
            title.setTextColor(highlightMine ? UiHelpers.ACCENT_GREEN : r.commodity.color);
            title.setTextSize(13.5f);
            title.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
            card.addView(title);

            long delta = r.consumption - mt.firstConsumption;
            TextView reading = new TextView(this);
            reading.setText(String.format("Reading: %,d %s  (%+,d)   |   RSSI: %.1f dB   |   %d pkts",
                    r.consumption, r.commodity.unit, delta, r.rssiDb, mt.packetCount));
            reading.setTextColor(UiHelpers.TEXT_PRIMARY);
            reading.setTextSize(12f);
            card.addView(reading);

            TextView meta = new TextView(this);
            meta.setText(String.format("Freq: %s  •  Type #%d  •  Tap to %s",
                    PresetChannel.formatFrequencyWithUnit(r.freqHz), r.typeCode,
                    mt.pinned ? "unpin" : "pin as MY METER"));
            meta.setTextColor(UiHelpers.TEXT_SECONDARY);
            meta.setTextSize(10.5f);
            card.addView(meta);

            card.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                mt.pinned = !mt.pinned;
                renderMeterList();
            });

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = UiHelpers.dp(this, 6);
            meterListContainer.addView(card, lp);
        }
    }

    private void updateForegroundService() {
        // Android 15 safe: only promote foreground service when Activity is actively resumed
        if (isHardwareConnected && isActivityResumed) {
            RadioForegroundService.startOrUpdate(
                    this,
                    PresetChannel.formatFrequencyWithUnit(currentFreqHz) + " • " + currentMode.shortLabel);
        }
    }

    // ==================== TELEMETRY & DECODER CALLBACKS ====================

    @Override
    public void onTelemetry(float signalDb, boolean squelchOpen, float[] spectrumDb,
                            int activeDirectSampling, boolean seeking, long freqHz) {
        mainHandler.post(() -> {
            if (freqHz != currentFreqHz) {
                currentFreqHz = freqHz;
                updateFrequencyHeader();
                updateAntennaViews();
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

            if (spectrumDb != null) {
                if (showSpectrum && activeTab == TAB_TUNER) {
                    spectrumView.updateSpectrum(spectrumDb, squelchDb, Rtl2832Device.DEFAULT_SAMPLE_RATE);
                }
                if (activeTab == TAB_IMAGE && engine.getImageMode() == RadioEngine.ImageDecoderMode.WATERFALL) {
                    waterfallView.pushSpectrumRow(spectrumDb, Rtl2832Device.DEFAULT_SAMPLE_RATE);
                }
            }
            if (!seeking && subInfoDisplay.getText().toString().startsWith("SEEKING")) {
                subInfoDisplay.setText(banks.get(activeBankIndex).fullName);
            }
        });
    }

    @Override
    public void onRdsUpdate(String piHex, String stationName, String radioText, String ptyName) {
        mainHandler.post(() -> {
            String ps = stationName.isEmpty() ? ("PI " + piHex) : stationName;
            String ptySuffix = ptyName.isEmpty() ? "" : ("  [" + ptyName + "]");
            rdsStationTv.setText("FM RDS: " + ps + ptySuffix);
            if (!radioText.isEmpty()) {
                rdsRadioTextTv.setText(radioText);
                subInfoDisplay.setText("RDS: " + ps + " — " + radioText);
            }
        });
    }

    @Override
    public void onDecodedText(DecodedTextMessage msg) {
        mainHandler.post(() -> {
            // Avoid repeating identical consecutive RDS messages
            if (!textMessages.isEmpty()) {
                DecodedTextMessage last = textMessages.get(textMessages.size() - 1);
                if (last.protocol.equals(msg.protocol) && last.body.equals(msg.body) && last.sender.equals(msg.sender)) {
                    return;
                }
            }
            textMessages.add(msg);
            if (textMessages.size() > 60) {
                textMessages.remove(0);
            }
            if (activeTab == TAB_TEXT) {
                renderTextLog();
            }
        });
    }

    @Override
    public void onImageUpdate(int[] pixels, int width, int height, int currentLine, String modeLabel) {
        mainHandler.post(() -> {
            radioImageView.updateFrame(pixels, width, height, currentLine);
            imageStatusTv.setText(modeLabel + "  •  Line " + currentLine + " / " + height);
        });
    }

    @Override
    public void onConstellation(float[] iPts, float[] qPts, int count, float snrDb, boolean locked) {
        mainHandler.post(() -> {
            constellationView.update(iPts, qPts, count, snrDb, locked);
            if (engine.isRecordingIq()) {
                double mb = engine.getRecordedBytes() / (1024.0 * 1024.0);
                imageStatusTv.setText(String.format("⏺ REC SAT IQ: %.1f MB (%ds) • QPSK SNR %.1f dB",
                        mb, engine.getRecordedSeconds(), snrDb));
            } else if (engine.getImageMode() == RadioEngine.ImageDecoderMode.LRPT) {
                imageStatusTv.setText(String.format("Meteor LRPT • %s (SNR %.1f dB) • Tap ⏺ REC IQ to capture pass",
                        locked ? "QPSK LOCKED" : "SEARCHING", snrDb));
            }
        });
    }

    @Override
    public void onMeterReading(UtilityMeterDecoder.MeterReading reading) {
        mainHandler.post(() -> {
            MeterTrack existing = discoveredMeters.get(reading.meterId);
            if (existing == null) {
                discoveredMeters.put(reading.meterId, new MeterTrack(reading));
            } else {
                existing.latest = reading;
                existing.packetCount++;
                existing.bestRssiDb = Math.max(existing.bestRssiDb, reading.rssiDb);
            }
            if (activeTab == TAB_METERS) {
                renderMeterList();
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
