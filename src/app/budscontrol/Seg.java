// SPDX-License-Identifier: GPL-3.0-or-later
package app.budscontrol;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.content.res.ColorStateList;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.TextView;
import java.util.function.IntConsumer;

/** A row of choices with a highlight that slides to the picked one. */
final class Seg extends LinearLayout {
    private final Paint thumb = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final float dp = getResources().getDisplayMetrics().density;
    private int picked = -1;
    private float at = -1;
    private ValueAnimator slide;

    /** icons may be null. The listener gets the position of the tapped choice. */
    Seg(Context c, String what, String[] names, int[] icons, IntConsumer tap) {
        super(c);
        setPadding(px(4), px(4), px(4), px(4));
        setBackground(round(Look.color(c, R.color.well), 18 * dp));
        thumb.setColor(Look.color(c, R.color.accent));
        setWillNotDraw(false);
        setBaselineAligned(false);
        for (int i = 0; i < names.length; i++) {
            int n = i;
            TextView t = new TextView(c);
            t.setText(names[i]);
            t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            t.setMaxLines(1);
            t.setTextSize(13);
            t.setGravity(Gravity.CENTER);
            t.setPadding(0, icons == null ? 0 : px(12), 0, icons == null ? 0 : px(8));
            t.setBackground(new RippleDrawable(ColorStateList.valueOf(Look.color(c, R.color.track)), null, round(-1, 14 * dp)));
            t.setContentDescription(what + ", " + names[i]);
            if (icons != null) {
                Drawable d = c.getDrawable(icons[i]).mutate();
                d.setBounds(0, 0, px(26), px(26));
                t.setCompoundDrawables(null, d, null, null);
            }
            t.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                tap.accept(n);
            });
            t.setAccessibilityDelegate(new AccessibilityDelegate() {
                @Override public void onInitializeAccessibilityNodeInfo(View v, AccessibilityNodeInfo i) {
                    super.onInitializeAccessibilityNodeInfo(v, i);
                    i.setClassName(RadioButton.class.getName());
                    i.setCheckable(true);
                    i.setChecked(n == picked);
                }
            });
            addView(t, new LayoutParams(0, icons == null ? px(46) : px(72), 1));
        }
        pick(-1);
    }

    /** Big system fonts shrink the whole row alike, so no label is cut and none stands out. */
    @Override protected void onMeasure(int w, int h) {
        float room = (MeasureSpec.getSize(w) - getPaddingLeft() * 2f) / getChildCount() - px(6), widest = 1;
        float size = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 13, getResources().getDisplayMetrics());
        for (int i = 0; i < getChildCount(); i++) {
            TextView t = (TextView) getChildAt(i);
            t.setTextSize(TypedValue.COMPLEX_UNIT_PX, size);
            widest = Math.max(widest, t.getPaint().measureText(t.getText().toString()));
        }
        if (widest > room) for (int i = 0; i < getChildCount(); i++) ((TextView) getChildAt(i)).setTextSize(TypedValue.COMPLEX_UNIT_PX, size * room / widest);
        super.onMeasure(w, h);
    }

    void pick(int n) {
        for (int i = 0; i < getChildCount(); i++) {
            TextView t = (TextView) getChildAt(i);
            int color = Look.color(getContext(), i == n ? R.color.on_accent : R.color.ink);
            t.setSelected(i == n);
            t.setTextColor(color);
            if (t.getCompoundDrawables()[1] != null) t.getCompoundDrawables()[1].setTint(color);
        }
        if (n == picked) return;
        boolean jump = picked < 0 || n < 0 || !isLaidOut() || !ValueAnimator.areAnimatorsEnabled();
        picked = n;
        if (slide != null) slide.cancel();
        if (jump) { at = n; invalidate(); return; }
        slide = ValueAnimator.ofFloat(at, n).setDuration(200);
        slide.addUpdateListener(a -> { at = (float) a.getAnimatedValue(); invalidate(); });
        slide.start();
    }

    @Override protected void onDraw(Canvas c) {
        if (at < 0) return;
        float w = (getWidth() - getPaddingLeft() * 2f) / getChildCount();
        float x = getLayoutDirection() == LAYOUT_DIRECTION_RTL ? getWidth() - getPaddingLeft() - w * (at + 1) : getPaddingLeft() + w * at;
        r.set(x, getPaddingTop(), x + w, getHeight() - getPaddingBottom());
        int lit = Look.color(getContext(), R.color.accent);
        // A soft sheen on pale accents. Dark ones stay flat, so white text on them keeps its contrast.
        thumb.setShader(new LinearGradient(0, r.top, 0, r.bottom, Color.luminance(lit) > .3f ? Look.mix(lit, 0xFFFFFFFF, .16f) : lit, lit, Shader.TileMode.CLAMP));
        c.drawRoundRect(r, 14 * dp, 14 * dp, thumb);
    }

    private int px(int v) { return Math.round(v * dp); }

    static GradientDrawable round(int color, float radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(radius);
        return g;
    }
}
