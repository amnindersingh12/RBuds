// SPDX-License-Identifier: GPL-3.0-or-later
package app.budscontrol;

import android.content.Context;
import android.graphics.*;
import android.os.Bundle;
import android.view.*;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.SeekBar;
import java.util.function.Consumer;

/** Ten bands on one curve. Drag a dot up or down. Each band is also a slider for TalkBack and keyboards. */
final class EqView extends ViewGroup {
    static final String[] HZ = {"31", "62", "125", "250", "500", "1k", "2k", "4k", "8k", "16k"};
    private static final int MAX = 6;

    private final float dp = getResources().getDisplayMetrics().density, sp = getResources().getDisplayMetrics().scaledDensity;
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG), fill = new Paint(Paint.ANTI_ALIAS_FLAG), text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final boolean small;
    private int[] db = new int[10];
    private int drag = -1;
    private float grab;
    private Consumer<int[]> changed;

    /** The small one is a picture of a saved curve and can't be moved. */
    EqView(Context c, boolean small, Consumer<int[]> changed) {
        super(c);
        this.small = small;
        this.changed = changed;
        setWillNotDraw(false);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeCap(Paint.Cap.ROUND);
        text.setTextAlign(Paint.Align.CENTER);
        if (small) { setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS); return; }
        for (int i = 0; i < 10; i++) addView(new Band(c, i));
    }

    void show(int[] now) {
        if (drag >= 0) return;                                  // a finger is on it
        db = now.clone();
        for (int i = 0; i < getChildCount(); i++) getChildAt(i).setContentDescription(name(i));
        invalidate();
    }

    static int[] move(int[] from, int band, int to) {
        int[] n = from.clone();
        n[band] = Math.max(-MAX, Math.min(MAX, to));
        return n;
    }

    private void set(int band, int to) {
        int[] n = move(db, band, to);
        if (n[band] == db[band]) return;
        db = n;
        getChildAt(band).setContentDescription(name(band));
        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        invalidate();
        changed.accept(db.clone());
    }

    private static String sign(int v) { return v > 0 ? "+" + v : v < 0 ? "\u2212" + -v : "0"; }
    private String name(int i) { return HZ[i].replace("k", " kilo").replaceFirst("(\\d)$", "$1 ") + "hertz, " + db[i] + " decibels"; }

    // Geometry
    private float top() { return small ? 4 * dp : 26 * dp; }
    private float bottom() { return getHeight() - (small ? 4 * dp : 26 * dp); }
    private float x(int i) { float w = getWidth() / 10f; return small ? 3 * dp + i * (getWidth() - 6 * dp) / 9f : w * (i + .5f); }
    private float y(float v) { return (top() + bottom()) / 2 - v / MAX * (bottom() - top()) / 2; }

    /** Smooth through each dot, but level at peaks and dips, so the line never swings past a value. */
    private float slope(int i) {
        if (i == 0) return db[1] - db[0];
        if (i == 9) return db[9] - db[8];
        float a = db[i] - db[i - 1], b = db[i + 1] - db[i];
        return a * b <= 0 ? 0 : 2 * a * b / (a + b);
    }

    @Override protected void onMeasure(int w, int h) {
        setMeasuredDimension(MeasureSpec.getSize(w), resolveSize(Math.round((small ? 40 : 236) * dp), h));
        for (int i = 0; i < getChildCount(); i++)
            getChildAt(i).measure(MeasureSpec.makeMeasureSpec(getMeasuredWidth() / 10, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(getMeasuredHeight(), MeasureSpec.EXACTLY));
    }

    @Override protected void onLayout(boolean c, int l, int t, int r, int b) {
        for (int i = 0; i < getChildCount(); i++) getChildAt(i).layout((r - l) * i / 10, 0, (r - l) * (i + 1) / 10, b - t);
        int accent = Look.color(getContext(), R.color.accent) & 0xFFFFFF;
        fill.setShader(new LinearGradient(0, top(), 0, bottom(), 0x66000000 | accent, 0x08000000 | accent, Shader.TileMode.CLAMP));
    }

    @Override protected void onDraw(Canvas c) {
        int accent = Look.color(getContext(), R.color.accent), grid = Look.color(getContext(), R.color.track), soft = Look.color(getContext(), R.color.soft);
        Path curve = new Path();
        curve.moveTo(x(0), y(db[0]));
        float third = (x(1) - x(0)) / 3;
        for (int i = 1; i < 10; i++)
            curve.cubicTo(x(i - 1) + third, y(db[i - 1] + slope(i - 1) / 3), x(i) - third, y(db[i] - slope(i) / 3), x(i), y(db[i]));
        if (!small) {
            line.setStrokeWidth(dp);
            line.setColor(grid);
            for (int v = -MAX; v <= MAX; v += 3) c.drawLine(x(0), y(v), x(9), y(v), line);
        }
        Path area = new Path(curve);
        area.lineTo(x(9), bottom());
        area.lineTo(x(0), bottom());
        area.close();
        c.drawPath(area, fill);
        line.setColor(accent);
        line.setStrokeWidth((small ? 2 : 3) * dp);
        c.drawPath(curve, line);
        if (small) return;
        for (int i = 0; i < 10; i++) {
            text.setTypeface(Typeface.DEFAULT);
            text.setTextSize(Math.min(11 * sp, getWidth() / 10f * .42f));
            text.setColor(soft);
            c.drawText(HZ[i], x(i), getHeight() - 6 * dp, text);
            text.setColor(Look.color(getContext(), R.color.ink));
            text.setTypeface(Typeface.DEFAULT_BOLD);
            c.drawText(sign(db[i]), x(i), 14 * dp, text);
            boolean on = i == drag || getChildAt(i).isFocused();
            text.setColor(accent);
            c.drawCircle(x(i), y(db[i]), (on ? 12 : 8) * dp, text);
            text.setColor(Look.color(getContext(), R.color.card));
            c.drawCircle(x(i), y(db[i]), (on ? 5 : 4) * dp, text);
        }
    }

    @Override public boolean onInterceptTouchEvent(MotionEvent e) { return !small; }

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (small || !isEnabled()) return false;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                int i = Math.max(0, Math.min(9, (int) (e.getX() / (getWidth() / 10f))));
                if (Math.abs(e.getY() - y(db[i])) > 32 * dp) return false;  // not on a dot: let the page scroll
                drag = i;
                grab = e.getY() - y(db[i]);
                getParent().requestDisallowInterceptTouchEvent(true);
                invalidate();
                return true;
            case MotionEvent.ACTION_MOVE:
                if (drag >= 0) set(drag, Math.round(((top() + bottom()) / 2 - (e.getY() - grab)) / ((bottom() - top()) / 2) * MAX));
                return true;
            default:
                drag = -1;
                invalidate();
                return true;
        }
    }

    private final class Band extends View {
        final int i;
        Band(Context c, int i) {
            super(c);
            this.i = i;
            setFocusable(true);
            setDefaultFocusHighlightEnabled(false);
        }
        @Override protected void onFocusChanged(boolean on, int d, Rect r) { super.onFocusChanged(on, d, r); EqView.this.invalidate(); }
        @Override public boolean onKeyDown(int k, KeyEvent e) {
            if (!EqView.this.isEnabled() || k != KeyEvent.KEYCODE_PLUS && k != KeyEvent.KEYCODE_EQUALS && k != KeyEvent.KEYCODE_MINUS) return super.onKeyDown(k, e);
            set(i, db[i] + (k == KeyEvent.KEYCODE_MINUS ? -1 : 1));
            return true;
        }
        @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo n) {
            super.onInitializeAccessibilityNodeInfo(n);
            n.setClassName(SeekBar.class.getName());
            n.setRangeInfo(AccessibilityNodeInfo.RangeInfo.obtain(AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_INT, -MAX, MAX, db[i]));
            if (!EqView.this.isEnabled()) return;
            if (db[i] < MAX) n.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD);
            if (db[i] > -MAX) n.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD);
        }
        @Override public boolean performAccessibilityAction(int a, Bundle b) {
            if (a != AccessibilityNodeInfo.ACTION_SCROLL_FORWARD && a != AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) return super.performAccessibilityAction(a, b);
            if (!EqView.this.isEnabled()) return false;
            set(i, db[i] + (a == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD ? 1 : -1));
            sendAccessibilityEvent(AccessibilityEvent.TYPE_VIEW_SELECTED);
            return true;
        }
    }
}
