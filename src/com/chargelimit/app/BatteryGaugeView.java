package com.chargelimit.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

/** A horizontal battery that shows the current level and where the limit sits. */
public final class BatteryGaugeView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF body = new RectF();
    private final Path clip = new Path();
    private final float dp = getResources().getDisplayMetrics().density;
    private int level;
    private int limit = 80;
    private boolean limitActive;

    public BatteryGaugeView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    void set(int level, int limit, boolean limitActive) {
        if (this.level == level && this.limit == limit && this.limitActive == limitActive) return;
        this.level = level;
        this.limit = limit;
        this.limitActive = limitActive;
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        float cap = 6 * dp;
        float radius = 14 * dp;
        body.set(0, 0, getWidth() - cap - 3 * dp, getHeight());

        paint.setColor(getContext().getColor(R.color.track));
        canvas.drawRoundRect(body.right + 3 * dp, getHeight() * 0.32f, getWidth(), getHeight() * 0.68f,
                3 * dp, 3 * dp, paint);

        clip.rewind();
        clip.addRoundRect(body, radius, radius, Path.Direction.CW);
        canvas.save();
        canvas.clipPath(clip);
        canvas.drawRect(body, paint);
        paint.setColor(getContext().getColor(R.color.accent));
        canvas.drawRect(0, 0, body.width() * level / 100f, body.bottom, paint);
        if (limitActive && limit < 100) {
            float x = body.width() * limit / 100f;
            paint.setColor(getContext().getColor(R.color.card));
            canvas.drawRect(x - 3 * dp, 0, x + 3 * dp, body.bottom, paint);
            paint.setColor(getContext().getColor(R.color.text));
            canvas.drawRect(x - dp, 0, x + dp, body.bottom, paint);
        }
        canvas.restore();
    }
}
