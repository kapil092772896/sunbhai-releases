package in.sunbhai.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;

/**
 * Crisp 0% -> 100% rounded circular progress ring painted around the SunBhai logo.
 * Visually matches the shared website loader (assets/css/sunbhai-loader.css).
 */
public class CircularLogoProgressView extends View {

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arcPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF bounds = new RectF();
    private int progress = 0;

    public CircularLogoProgressView(Context context) {
        super(context);
        init();
    }

    public CircularLogoProgressView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    public CircularLogoProgressView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init();
    }

    private void init() {
        float stroke = 7f * getResources().getDisplayMetrics().density;
        trackPaint.setStyle(Paint.Style.STROKE);
        trackPaint.setStrokeWidth(stroke);
        trackPaint.setColor(0xFFE4EEF7);

        arcPaint.setStyle(Paint.Style.STROKE);
        arcPaint.setStrokeWidth(stroke);
        arcPaint.setStrokeCap(Paint.Cap.ROUND);
        arcPaint.setColor(0xFFFF6A0D);
    }

    public void setProgress(int value) {
        int clamped = Math.max(0, Math.min(100, value));
        if (clamped != this.progress) {
            this.progress = clamped;
            invalidate();
        }
    }

    public int getProgress() {
        return progress;
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        float half = arcPaint.getStrokeWidth() / 2f + 2f;
        bounds.set(half, half, w - half, h - half);
        arcPaint.setShader(new LinearGradient(
                0f, 0f, w, h,
                0xFFFF6A0D,
                0xFF0C406B,
                Shader.TileMode.CLAMP
        ));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        canvas.drawArc(bounds, 0f, 360f, false, trackPaint);
        float sweep = (progress / 100f) * 360f;
        if (sweep > 0f) {
            canvas.drawArc(bounds, -90f, sweep, false, arcPaint);
        }
    }
}
