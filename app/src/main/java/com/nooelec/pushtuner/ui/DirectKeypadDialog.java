package com.nooelec.pushtuner.ui;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.Window;
import android.widget.GridLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Giant thumb-friendly direct-entry numeric keypad for entering any frequency
 * in MHz or kHz (e.g. "101.1 MHz", "162.55 MHz", "880 kHz").
 */
public final class DirectKeypadDialog {

    public interface OnFrequencyEntered {
        void onFrequencyEntered(long freqHz);
    }

    private DirectKeypadDialog() {}

    public static void show(Context ctx, long currentFreqHz, OnFrequencyEntered callback) {
        Dialog dialog = new Dialog(ctx);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(UiHelpers.roundedCard(ctx, UiHelpers.BG_SURFACE, UiHelpers.BORDER_SUBTLE, 20, 1.5f));
        int pad = UiHelpers.dp(ctx, 16);
        root.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(ctx);
        title.setText("DIRECT FREQUENCY ENTRY");
        title.setTextColor(UiHelpers.TEXT_SECONDARY);
        title.setTextSize(12f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setGravity(Gravity.CENTER);
        root.addView(title);

        StringBuilder input = new StringBuilder();
        TextView display = new TextView(ctx);
        display.setText(String.format("%.3f", currentFreqHz / 1_000_000.0));
        display.setTextColor(UiHelpers.ACCENT_CYAN);
        display.setTextSize(34f);
        display.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        display.setGravity(Gravity.CENTER);
        display.setBackground(UiHelpers.roundedCard(ctx, UiHelpers.BG_ROOT, UiHelpers.BORDER_SUBTLE, 14, 1));
        int dPad = UiHelpers.dp(ctx, 14);
        display.setPadding(dPad, dPad, dPad, dPad);
        LinearLayout.LayoutParams dispLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        dispLp.topMargin = UiHelpers.dp(ctx, 10);
        dispLp.bottomMargin = UiHelpers.dp(ctx, 12);
        root.addView(display, dispLp);

        GridLayout grid = new GridLayout(ctx);
        grid.setColumnCount(3);
        grid.setRowCount(4);

        String[] keys = {"1", "2", "3", "4", "5", "6", "7", "8", "9", ".", "0", "⌫"};
        int keyMargin = UiHelpers.dp(ctx, 5);
        int keyHeight = UiHelpers.dp(ctx, 60);

        for (String key : keys) {
            TextView btn = new TextView(ctx);
            btn.setText(key);
            btn.setTextColor(UiHelpers.TEXT_PRIMARY);
            btn.setTextSize(24f);
            btn.setTypeface(Typeface.DEFAULT_BOLD);
            btn.setGravity(Gravity.CENTER);
            btn.setBackground(UiHelpers.tactileButton(
                    ctx, UiHelpers.BG_CARD, UiHelpers.BORDER_SUBTLE, 0x4400E5FF, 14, 1));
            btn.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                if ("⌫".equals(key)) {
                    if (input.length() > 0) {
                        input.deleteCharAt(input.length() - 1);
                    }
                } else if (".".equals(key)) {
                    if (input.indexOf(".") < 0) {
                        if (input.length() == 0) input.append("0");
                        input.append(".");
                    }
                } else if (input.length() < 9) {
                    input.append(key);
                }
                display.setText(input.length() == 0 ? "0.000" : input.toString());
            });

            GridLayout.LayoutParams glp = new GridLayout.LayoutParams();
            glp.width = 0;
            glp.height = keyHeight;
            glp.columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f);
            glp.setMargins(keyMargin, keyMargin, keyMargin, keyMargin);
            grid.addView(btn, glp);
        }
        root.addView(grid, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        // Bottom unit action row: CANCEL | kHz | MHz
        LinearLayout actionRow = new LinearLayout(ctx);
        actionRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rowLp.topMargin = UiHelpers.dp(ctx, 12);

        TextView cancelBtn = makeActionKey(ctx, "CANCEL", UiHelpers.BG_CARD, UiHelpers.TEXT_SECONDARY);
        cancelBtn.setOnClickListener(v -> dialog.dismiss());

        TextView khzBtn = makeActionKey(ctx, "TUNE kHz", 0xFF2B2312, UiHelpers.ACCENT_AMBER);
        khzBtn.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            submitFrequency(ctx, input.toString(), 1_000.0, callback, dialog);
        });

        TextView mhzBtn = makeActionKey(ctx, "TUNE MHz", UiHelpers.BG_CARD_ACTIVE, UiHelpers.ACCENT_CYAN);
        mhzBtn.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            submitFrequency(ctx, input.toString(), 1_000_000.0, callback, dialog);
        });

        actionRow.addView(cancelBtn, weightLp(ctx, 1f));
        actionRow.addView(khzBtn, weightLp(ctx, 1.1f));
        actionRow.addView(mhzBtn, weightLp(ctx, 1.25f));
        root.addView(actionRow, rowLp);

        dialog.setContentView(root);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawableResource(android.R.color.transparent);
            dialog.getWindow().setLayout(
                    (int) (ctx.getResources().getDisplayMetrics().widthPixels * 0.92f),
                    LinearLayout.LayoutParams.WRAP_CONTENT);
        }
        dialog.show();
    }

    private static void submitFrequency(Context ctx, String text, double multiplier,
                                        OnFrequencyEntered callback, Dialog dialog) {
        if (text == null || text.trim().isEmpty()) {
            dialog.dismiss();
            return;
        }
        try {
            double val = Double.parseDouble(text.trim());
            long hz = Math.round(val * multiplier);
            if (hz < 100_000L || hz > 1_750_000_000L) {
                Toast.makeText(ctx, "Range: 0.1 MHz to 1750 MHz", Toast.LENGTH_SHORT).show();
                return;
            }
            callback.onFrequencyEntered(hz);
            dialog.dismiss();
        } catch (NumberFormatException e) {
            Toast.makeText(ctx, "Invalid frequency", Toast.LENGTH_SHORT).show();
        }
    }

    private static TextView makeActionKey(Context ctx, String label, int bg, int fg) {
        TextView tv = new TextView(ctx);
        tv.setText(label);
        tv.setTextColor(fg);
        tv.setTextSize(14f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setGravity(Gravity.CENTER);
        tv.setBackground(UiHelpers.tactileButton(ctx, bg, fg, 0x44FFFFFF, 14, 1.5f));
        return tv;
    }

    private static LinearLayout.LayoutParams weightLp(Context ctx, float w) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, UiHelpers.dp(ctx, 54), w);
        int m = UiHelpers.dp(ctx, 4);
        lp.setMargins(m, 0, m, 0);
        return lp;
    }
}
