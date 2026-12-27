package com.nooelec.pushtuner.ui;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.util.TypedValue;

/**
 * Shared dark-AMOLED palette and tactile rounded-button drawables for Samsung S25 Ultra.
 */
public final class UiHelpers {
    public static final int BG_ROOT         = 0xFF090D14;
    public static final int BG_SURFACE      = 0xFF121A27;
    public static final int BG_CARD         = 0xFF182334;
    public static final int BG_CARD_PRESSED = 0xFF22334B;
    public static final int BG_CARD_ACTIVE  = 0xFF103144;
    public static final int BORDER_SUBTLE   = 0xFF26364D;
    public static final int ACCENT_CYAN     = 0xFF00E5FF;
    public static final int ACCENT_AMBER    = 0xFFFFB300;
    public static final int ACCENT_GREEN    = 0xFF00E676;
    public static final int ACCENT_RED      = 0xFFFF5252;
    public static final int TEXT_PRIMARY    = 0xFFF4F8FF;
    public static final int TEXT_SECONDARY  = 0xFF8FA3BF;
    public static final int TEXT_MUTED      = 0xFF5D708B;

    private UiHelpers() {}

    public static int dp(Context ctx, float dp) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, dp, ctx.getResources().getDisplayMetrics()));
    }

    public static Drawable roundedCard(Context ctx, int fillColor, int strokeColor, float radiusDp, float strokeDp) {
        GradientDrawable gd = new GradientDrawable();
        gd.setShape(GradientDrawable.RECTANGLE);
        gd.setColor(fillColor);
        gd.setCornerRadius(dp(ctx, radiusDp));
        if (strokeDp > 0f) {
            gd.setStroke(dp(ctx, strokeDp), strokeColor);
        }
        return gd;
    }

    public static Drawable tactileButton(Context ctx, int fillColor, int strokeColor,
                                         int rippleColor, float radiusDp, float strokeDp) {
        Drawable content = roundedCard(ctx, fillColor, strokeColor, radiusDp, strokeDp);
        return new RippleDrawable(ColorStateList.valueOf(rippleColor), content, content);
    }
}
