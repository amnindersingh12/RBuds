// SPDX-License-Identifier: GPL-3.0-or-later
package app.budscontrol;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.*;
import android.view.View;

/** One ceramic earbud inside its battery ring. Moves only when the charge changes, so it costs nothing at rest. */
final class BudView extends View {
    private final boolean right;
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG), p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path body = new Path();
    private final RectF arc = new RectF();
    private float shown;
    private int raw = Buds.UNKNOWN;

    BudView(Context c, boolean right) {
        super(c);
        this.right = right;
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeCap(Paint.Cap.ROUND);
        // Drawn on a 100 by 100 grid, as the left bud: a round head that runs into a slim stem.
        body.addOval(27, 17, 65, 55, Path.Direction.CW);
        Path stem = new Path();
        stem.moveTo(65, 34);
        stem.cubicTo(66, 50, 65, 66, 63.5f, 80);
        stem.cubicTo(62.5f, 87, 51.5f, 87, 51, 80);
        stem.cubicTo(50.5f, 70, 49, 58, 42, 52);
        stem.lineTo(50, 25);
        stem.close();
        body.op(stem, Path.Op.UNION);
    }

    void show(int value) {
        if (value == raw) return;
        raw = value;
        float to = Buds.known(raw) ? Buds.percent(raw) / 100f : 0;
        if (!isAttachedToWindow() || !ValueAnimator.areAnimatorsEnabled()) { shown = to; invalidate(); return; }
        ValueAnimator a = ValueAnimator.ofFloat(shown, to).setDuration(600);
        a.setInterpolator(new android.view.animation.DecelerateInterpolator(2));
        a.addUpdateListener(x -> { shown = (float) x.getAnimatedValue(); invalidate(); });
        a.start();
    }

    @Override protected void onDraw(Canvas c) {
        float s = Math.min(getWidth(), getHeight()), w = s * .055f;
        c.translate((getWidth() - s) / 2, (getHeight() - s) / 2);
        arc.set(w, w, s - w, s - w);
        ring.setStrokeWidth(w);
        ring.setColor(Look.color(getContext(), R.color.well));
        c.drawArc(arc, 0, 360, false, ring);
        if (shown > 0) {
            ring.setColor(Look.color(getContext(), Buds.charging(raw) ? R.color.good : Buds.isLow(raw, 20) ? R.color.low : R.color.accent));
            // The arc brightens towards its tip, and a faint glow sits behind the bud. Both are still pictures.
            int lit = ring.getColor();
            SweepGradient g = new SweepGradient(s / 2, s / 2, new int[]{Look.mix(lit, 0xFF000000, .38f), lit, lit}, new float[]{0, Math.min(.98f, shown), 1});
            Matrix up = new Matrix();
            up.setRotate(-97, s / 2, s / 2);
            g.setLocalMatrix(up);
            p.setShader(new RadialGradient(s / 2, s / 2, s * .42f, lit & 0xFFFFFF | 0x38000000, lit & 0xFFFFFF, Shader.TileMode.CLAMP));
            c.drawCircle(s / 2, s / 2, s * .42f, p);
            ring.setShader(g);
            c.drawArc(arc, -90, 360 * shown, false, ring);
            ring.setShader(null);
        }
        c.scale(s / 100, s / 100);
        c.scale(.84f, .84f, 50, 50);
        if (right) c.scale(-1, 1, 50, 50);
        c.translate(5, -1);

        // Silicone tip, behind the head.
        c.save();
        c.rotate(-24, 30, 42);
        p.setShader(new LinearGradient(17, 0, 36, 0, 0xFF6E5F69, 0xFF9D8C97, Shader.TileMode.CLAMP));
        c.drawRoundRect(17, 31, 38, 54, 9, 10, p);
        c.restore();
        // Glazed body: light falls from the upper left.
        p.setShader(new LinearGradient(28, 18, 70, 84, new int[]{0xFFFFFFFF, 0xFFF6E9ED, 0xFFD9B9C3}, new float[]{0, .45f, 1}, Shader.TileMode.CLAMP));
        c.drawPath(body, p);
        p.setShader(new RadialGradient(41, 29, 26, new int[]{0x00FFFFFF, 0x00B78C99, 0x55A36F80}, new float[]{0, .62f, 1}, Shader.TileMode.CLAMP));
        c.save();
        c.clipPath(body);
        c.drawCircle(46, 36, 19, p);
        c.restore();
        p.setShader(null);
        p.setColor(0xE6FFFFFF);
        c.save();
        c.rotate(-32, 39, 27);
        c.drawOval(33, 24.5f, 45, 29.5f, p);
        c.restore();
        c.drawRoundRect(60.4f, 42, 62.2f, 70, 1, 1, p);
        // Rose band at the foot and the microphone slot.
        c.save();
        c.clipPath(body);
        p.setColor(Look.color(getContext(), R.color.accent));
        c.drawRect(48, 77.5f, 68, 80, p);
        c.restore();
        p.setColor(0xFF5E4651);
        c.drawRoundRect(54, 45, 59, 47.4f, 1.2f, 1.2f, p);
    }
}
