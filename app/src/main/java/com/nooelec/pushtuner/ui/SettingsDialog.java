package com.nooelec.pushtuner.ui;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Typeface;
import android.text.InputType;
import android.widget.ArrayAdapter;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.TextView;

import com.nooelec.pushtuner.driver.R82xxTuner;

/**
 * RF & Source Settings dialog: USB OTG / RTL-TCP / Demo source switcher,
 * R820T2 gain control, PPM correction, HF Direct Sampling policy, Bias-T, and spectrum toggle.
 */
public final class SettingsDialog {

    public interface Callback {
        void onSettingsSaved(boolean manualGain, int gainTenthDb, int ppm,
                             int directPolicyOrd, boolean biasTee,
                             boolean showSpectrum, String rtlTcpHost, int rtlTcpPort);
        void onConnectUsb();
        void onConnectRtlTcp(String host, int port);
        void onStartDemo();
        void onResetPresets();
    }

    private SettingsDialog() {}

    public static void show(Context ctx,
                            boolean manualGain, int gainTenthDb, int ppm,
                            int directPolicyOrd, boolean biasTee, boolean showSpectrum,
                            String rtlTcpHost, int rtlTcpPort,
                            Callback callback) {
        ScrollView scroll = new ScrollView(ctx);
        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = UiHelpers.dp(ctx, 18);
        root.setPadding(pad, UiHelpers.dp(ctx, 10), pad, UiHelpers.dp(ctx, 10));
        scroll.addView(root);

        // Source quick-connect row
        root.addView(sectionHeader(ctx, "RF INPUT SOURCE"));
        LinearLayout srcRow = new LinearLayout(ctx);
        srcRow.setOrientation(LinearLayout.HORIZONTAL);
        TextView btnUsb = miniButton(ctx, "USB NESDR v5", UiHelpers.ACCENT_GREEN);
        TextView btnTcp = miniButton(ctx, "RTL-TCP", UiHelpers.ACCENT_CYAN);
        TextView btnDemo = miniButton(ctx, "DEMO RF", UiHelpers.ACCENT_AMBER);
        srcRow.addView(btnUsb, wLp(ctx));
        srcRow.addView(btnTcp, wLp(ctx));
        srcRow.addView(btnDemo, wLp(ctx));
        root.addView(srcRow);

        // Gain controls
        root.addView(sectionHeader(ctx, "R820T2 RF GAIN"));
        CheckBox manualGainCb = new CheckBox(ctx);
        manualGainCb.setText("Manual RF Gain (uncheck for Auto AGC)");
        manualGainCb.setChecked(manualGain);
        root.addView(manualGainCb);

        int[] gainSteps = R82xxTuner.GAIN_STEPS_TENTH_DB;
        int initGainIdx = findNearestIndex(gainSteps, gainTenthDb);
        TextView gainValueTv = new TextView(ctx);
        gainValueTv.setText(String.format("Gain: %.1f dB", gainSteps[initGainIdx] / 10.0));
        gainValueTv.setTextColor(UiHelpers.ACCENT_CYAN);
        root.addView(gainValueTv);

        SeekBar gainSeek = new SeekBar(ctx);
        gainSeek.setMax(gainSteps.length - 1);
        gainSeek.setProgress(initGainIdx);
        gainSeek.setEnabled(manualGain);
        gainSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int p, boolean fromUser) {
                gainValueTv.setText(String.format("Gain: %.1f dB", gainSteps[p] / 10.0));
            }
            @Override public void onStartTrackingTouch(SeekBar sb) {}
            @Override public void onStopTrackingTouch(SeekBar sb) {}
        });
        manualGainCb.setOnCheckedChangeListener((b, checked) -> gainSeek.setEnabled(checked));
        root.addView(gainSeek);

        // Direct Sampling policy (Nooelec NESDR SMArt v5 uses Q-branch < 24 MHz)
        root.addView(sectionHeader(ctx, "HF DIRECT SAMPLING (NESDR v5)"));
        Spinner directSpinner = new Spinner(ctx);
        String[] directLabels = {
                "Auto: Q-Branch below 24 MHz (Recommended for NESDR v5)",
                "Quadrature Tuner Only (24 MHz – 1.75 GHz)",
                "Force Direct Sampling Q-Branch (HF)",
                "Force Direct Sampling I-Branch"
        };
        directSpinner.setAdapter(new ArrayAdapter<>(ctx, android.R.layout.simple_spinner_dropdown_item, directLabels));
        directSpinner.setSelection(Math.max(0, Math.min(directLabels.length - 1, directPolicyOrd)));
        root.addView(directSpinner);

        // PPM Correction
        root.addView(sectionHeader(ctx, "TCXO PPM CORRECTION (NESDR v5 = 0.5 PPM)"));
        EditText ppmEdit = new EditText(ctx);
        ppmEdit.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_SIGNED);
        ppmEdit.setText(String.valueOf(ppm));
        root.addView(ppmEdit);

        // Bias-T & Spectrum toggles
        CheckBox biasTeeCb = new CheckBox(ctx);
        biasTeeCb.setText("Enable Bias-T (only if using powered external LNA)");
        biasTeeCb.setChecked(biasTee);
        root.addView(biasTeeCb);

        CheckBox spectrumCb = new CheckBox(ctx);
        spectrumCb.setText("Show Live RF Mini-Spectrum");
        spectrumCb.setChecked(showSpectrum);
        root.addView(spectrumCb);

        // Optional RTL-TCP endpoint
        root.addView(sectionHeader(ctx, "OPTIONAL RTL-TCP SERVER"));
        LinearLayout tcpRow = new LinearLayout(ctx);
        tcpRow.setOrientation(LinearLayout.HORIZONTAL);
        EditText hostEdit = new EditText(ctx);
        hostEdit.setHint("127.0.0.1");
        hostEdit.setText(rtlTcpHost);
        EditText portEdit = new EditText(ctx);
        portEdit.setHint("1234");
        portEdit.setInputType(InputType.TYPE_CLASS_NUMBER);
        portEdit.setText(String.valueOf(rtlTcpPort));
        tcpRow.addView(hostEdit, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 2f));
        tcpRow.addView(portEdit, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(tcpRow);

        AlertDialog dialog = new AlertDialog.Builder(ctx, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("Nooelec SDR Settings")
                .setView(scroll)
                .setNeutralButton("Reset Presets", (d, w) -> callback.onResetPresets())
                .setNegativeButton("Close", null)
                .setPositiveButton("Apply", (d, w) -> {
                    int parsedPpm = parseIntSafe(ppmEdit.getText().toString(), 0);
                    int parsedPort = parseIntSafe(portEdit.getText().toString(), 1234);
                    String host = hostEdit.getText().toString().trim();
                    if (host.isEmpty()) host = "127.0.0.1";
                    callback.onSettingsSaved(
                            manualGainCb.isChecked(),
                            gainSteps[gainSeek.getProgress()],
                            Math.max(-200, Math.min(200, parsedPpm)),
                            directSpinner.getSelectedItemPosition(),
                            biasTeeCb.isChecked(),
                            spectrumCb.isChecked(),
                            host,
                            parsedPort
                    );
                })
                .create();

        btnUsb.setOnClickListener(v -> { dialog.dismiss(); callback.onConnectUsb(); });
        btnTcp.setOnClickListener(v -> {
            String host = hostEdit.getText().toString().trim();
            if (host.isEmpty()) host = "127.0.0.1";
            int port = parseIntSafe(portEdit.getText().toString(), 1234);
            dialog.dismiss();
            callback.onConnectRtlTcp(host, port);
        });
        btnDemo.setOnClickListener(v -> { dialog.dismiss(); callback.onStartDemo(); });

        dialog.show();
    }

    private static TextView sectionHeader(Context ctx, String title) {
        TextView tv = new TextView(ctx);
        tv.setText(title);
        tv.setTextColor(UiHelpers.ACCENT_AMBER);
        tv.setTextSize(11f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = UiHelpers.dp(ctx, 14);
        lp.bottomMargin = UiHelpers.dp(ctx, 4);
        tv.setLayoutParams(lp);
        return tv;
    }

    private static TextView miniButton(Context ctx, String text, int accent) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextColor(accent);
        tv.setTextSize(12f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setGravity(android.view.Gravity.CENTER);
        tv.setBackground(UiHelpers.tactileButton(ctx, UiHelpers.BG_CARD, accent, 0x44FFFFFF, 10, 1.2f));
        int p = UiHelpers.dp(ctx, 10);
        tv.setPadding(p, p, p, p);
        return tv;
    }

    private static LinearLayout.LayoutParams wLp(Context ctx) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        int m = UiHelpers.dp(ctx, 3);
        lp.setMargins(m, 0, m, 0);
        return lp;
    }

    private static int findNearestIndex(int[] arr, int target) {
        int best = 0;
        int bestDiff = Integer.MAX_VALUE;
        for (int i = 0; i < arr.length; i++) {
            int diff = Math.abs(arr[i] - target);
            if (diff < bestDiff) {
                bestDiff = diff;
                best = i;
            }
        }
        return best;
    }

    private static int parseIntSafe(String s, int fallback) {
        try { return Integer.parseInt(s.trim()); } catch (Exception e) { return fallback; }
    }
}
