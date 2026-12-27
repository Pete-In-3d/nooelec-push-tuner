package com.nooelec.pushtuner.ui;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Typeface;
import android.text.InputType;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import com.nooelec.pushtuner.model.DemodMode;
import com.nooelec.pushtuner.model.PresetChannel;

/**
 * Long-press dialog on any push-button preset to either store the currently tuned station
 * (classic car-radio hold-to-save) or customize its name, frequency, and demod mode.
 */
public final class PresetEditDialog {

    public interface OnPresetSaved {
        void onPresetSaved(PresetChannel updated);
    }

    private PresetEditDialog() {}

    public static void show(Context ctx, PresetChannel existing,
                            long currentFreqHz, DemodMode currentMode, long currentStepHz,
                            OnPresetSaved callback) {
        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = UiHelpers.dp(ctx, 18);
        root.setPadding(pad, UiHelpers.dp(ctx, 12), pad, UiHelpers.dp(ctx, 8));

        TextView quickSave = new TextView(ctx);
        quickSave.setText("★ STORE CURRENT: " + PresetChannel.formatFrequencyWithUnit(currentFreqHz)
                + " (" + currentMode.shortLabel + ")");
        quickSave.setTextColor(UiHelpers.ACCENT_CYAN);
        quickSave.setTextSize(14f);
        quickSave.setTypeface(Typeface.DEFAULT_BOLD);
        quickSave.setBackground(UiHelpers.tactileButton(
                ctx, UiHelpers.BG_CARD_ACTIVE, UiHelpers.ACCENT_CYAN, 0x4400E5FF, 12, 1.5f));
        int qPad = UiHelpers.dp(ctx, 14);
        quickSave.setPadding(qPad, qPad, qPad, qPad);
        root.addView(quickSave);

        TextView nameLabel = makeFieldLabel(ctx, "Button Name");
        root.addView(nameLabel);
        EditText nameEdit = new EditText(ctx);
        nameEdit.setText(existing.label);
        nameEdit.setSingleLine(true);
        root.addView(nameEdit);

        TextView freqLabel = makeFieldLabel(ctx, "Frequency (MHz)");
        root.addView(freqLabel);
        EditText freqEdit = new EditText(ctx);
        freqEdit.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        freqEdit.setText(String.format("%.4f", existing.freqHz / 1_000_000.0).replaceAll("0+$", "").replaceAll("\\.$", ".0"));
        root.addView(freqEdit);

        TextView modeLabel = makeFieldLabel(ctx, "Demodulation Mode");
        root.addView(modeLabel);
        Spinner modeSpinner = new Spinner(ctx);
        DemodMode[] modes = DemodMode.values();
        String[] modeLabels = new String[modes.length];
        for (int i = 0; i < modes.length; i++) {
            modeLabels[i] = modes[i].shortLabel + " — " + modes[i].description;
        }
        ArrayAdapter<String> adapter = new ArrayAdapter<>(ctx, android.R.layout.simple_spinner_dropdown_item, modeLabels);
        modeSpinner.setAdapter(adapter);
        modeSpinner.setSelection(existing.mode.ordinal());
        root.addView(modeSpinner);

        AlertDialog dialog = new AlertDialog.Builder(ctx, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("Program Preset Button")
                .setView(root)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Save", (d, which) -> {
                    String label = nameEdit.getText().toString().trim();
                    if (label.isEmpty()) label = "PRESET";
                    try {
                        double mhz = Double.parseDouble(freqEdit.getText().toString().trim());
                        long hz = Math.round(mhz * 1_000_000.0);
                        if (hz < 100_000L || hz > 1_750_000_000L) {
                            Toast.makeText(ctx, "Frequency out of range (0.1–1750 MHz)", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        DemodMode chosenMode = modes[modeSpinner.getSelectedItemPosition()];
                        callback.onPresetSaved(new PresetChannel(label, hz, chosenMode, chosenMode.defaultStepHz));
                    } catch (NumberFormatException e) {
                        Toast.makeText(ctx, "Invalid MHz value", Toast.LENGTH_SHORT).show();
                    }
                })
                .create();

        quickSave.setOnClickListener(v -> {
            String autoName = PresetChannel.formatFrequency(currentFreqHz);
            if (currentMode == DemodMode.WFM) autoName = "FM " + autoName;
            callback.onPresetSaved(new PresetChannel(autoName, currentFreqHz, currentMode, currentStepHz));
            Toast.makeText(ctx, "Saved " + PresetChannel.formatFrequencyWithUnit(currentFreqHz), Toast.LENGTH_SHORT).show();
            dialog.dismiss();
        });

        dialog.show();
    }

    private static TextView makeFieldLabel(Context ctx, String text) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextColor(UiHelpers.TEXT_SECONDARY);
        tv.setTextSize(12f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = UiHelpers.dp(ctx, 12);
        tv.setLayoutParams(lp);
        return tv;
    }
}
