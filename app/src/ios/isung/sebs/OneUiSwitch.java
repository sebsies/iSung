// SPDX-License-Identifier: GPL-3.0-or-later

package ios.isung.sebs;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.animation.PathInterpolator;
import android.widget.CompoundButton;

/**
 * Custom-drawn One UI 8.5 / 9 pill toggle switch: 46x26dp capsule track, crisp 20dp circular
 * thumb with soft shadow and subtle horizontal micro-stretch while pressed or moving, smooth
 * color interpolation, and haptic clock-tick feedback on user toggle.
 */
class OneUiSwitch extends CompoundButton {
    private static final PathInterpolator EASE = new PathInterpolator(0.2f, 0.9f, 0.2f, 1.0f);

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbShadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF trackRect = new RectF();
    private final RectF thumbRect = new RectF();

    private final int trackWidth;
    private final int trackHeight;
    private final int thumbDiameter;
    private final int thumbInset;
    private final int viewWidth;
    private final int viewHeight;
    private final int stretchMax;

    private final int accentColor;
    private final int trackOffColor;
    private final int thumbColor;
    private final int offBorderColor;
    private final float strokeWidth;

    private float progress;
    private float stretch;
    private ValueAnimator animator;
    private ValueAnimator stretchAnimator;

    OneUiSwitch(Context context) {
        super(context);
        trackWidth = OneUi.dp(context, 46);
        trackHeight = OneUi.dp(context, 26);
        thumbDiameter = OneUi.dp(context, 20);
        thumbInset = OneUi.dp(context, 3);
        viewWidth = OneUi.dp(context, 50);
        viewHeight = OneUi.dp(context, 32);
        stretchMax = OneUi.dp(context, 3);
        strokeWidth = Math.max(1f, OneUi.dp(context, 1));

        accentColor = context.getColor(R.color.accent);
        trackOffColor = context.getColor(R.color.switch_track_off);
        thumbColor = context.getColor(R.color.switch_thumb);
        offBorderColor = OneUi.isDark(context) ? 0x26FFFFFF : 0x16000000;

        trackPaint.setStyle(Paint.Style.FILL);
        borderPaint.setStyle(Paint.Style.STROKE);
        borderPaint.setStrokeWidth(strokeWidth);
        thumbShadowPaint.setStyle(Paint.Style.FILL);
        thumbPaint.setStyle(Paint.Style.FILL);
        thumbPaint.setColor(thumbColor);

        setClickable(true);
        setFocusable(true);
        setBackground(null);
        progress = isChecked() ? 1f : 0f;
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        setMeasuredDimension(
                resolveSize(viewWidth, widthMeasureSpec),
                resolveSize(viewHeight, heightMeasureSpec));
    }

    @Override
    public void setChecked(boolean checked) {
        boolean changed = checked != isChecked();
        super.setChecked(checked);
        float target = checked ? 1f : 0f;
        if (animator != null) {
            animator.cancel();
            animator = null;
        }
        if (changed && isAttachedToWindow() && isLaidOut()) {
            final float start = progress;
            animator = ValueAnimator.ofFloat(start, target);
            animator.setDuration(220);
            animator.setInterpolator(EASE);
            animator.addUpdateListener(a -> {
                progress = (Float) a.getAnimatedValue();
                invalidate();
            });
            animator.start();
        } else {
            progress = target;
            invalidate();
        }
    }

    @Override
    public void setEnabled(boolean enabled) {
        super.setEnabled(enabled);
        setAlpha(enabled ? 1f : 0.42f);
    }

    @Override
    public boolean performClick() {
        boolean handled = super.performClick();
        if (handled) {
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        }
        return handled;
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (!isEnabled()) return super.onTouchEvent(event);
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            animateStretch(1f, 90);
        } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            animateStretch(0f, 180);
        }
        return super.onTouchEvent(event);
    }

    private void animateStretch(float target, long durationMs) {
        if (stretchAnimator != null) stretchAnimator.cancel();
        stretchAnimator = ValueAnimator.ofFloat(stretch, target);
        stretchAnimator.setDuration(durationMs);
        stretchAnimator.setInterpolator(EASE);
        stretchAnimator.addUpdateListener(a -> {
            stretch = (Float) a.getAnimatedValue();
            invalidate();
        });
        stretchAnimator.start();
    }

    @Override
    protected void onDetachedFromWindow() {
        if (animator != null) animator.cancel();
        if (stretchAnimator != null) stretchAnimator.cancel();
        super.onDetachedFromWindow();
    }

    @Override
    public CharSequence getAccessibilityClassName() {
        return "android.widget.Switch";
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float w = getWidth();
        float h = getHeight();
        float left = (w - trackWidth) / 2f;
        float top = (h - trackHeight) / 2f;
        float radius = trackHeight / 2f;

        trackRect.set(left, top, left + trackWidth, top + trackHeight);
        trackPaint.setColor(OneUi.lerpColor(trackOffColor, accentColor, progress));
        canvas.drawRoundRect(trackRect, radius, radius, trackPaint);

        if (progress < 0.99f) {
            int alpha = Math.round(android.graphics.Color.alpha(offBorderColor) * (1f - progress));
            borderPaint.setColor((offBorderColor & 0x00FFFFFF) | (alpha << 24));
            float half = strokeWidth / 2f;
            trackRect.inset(half, half);
            canvas.drawRoundRect(trackRect, radius - half, radius - half, borderPaint);
        }

        // Micro-stretch peaks during press and mid-travel, matching One UI 8.5 / 9 physics.
        float travelStretch = (float) Math.sin(progress * Math.PI) * 0.65f;
        float extra = stretchMax * Math.max(stretch, travelStretch);
        float thumbW = thumbDiameter + extra;
        float maxTravel = trackWidth - thumbInset * 2 - thumbW;

        boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
        float effectiveProgress = rtl ? 1f - progress : progress;
        float thumbLeft = left + thumbInset + maxTravel * effectiveProgress;
        float thumbTop = top + (trackHeight - thumbDiameter) / 2f;
        float thumbRadius = thumbDiameter / 2f;

        // Soft drop shadow beneath the thumb without triggering a software layer.
        float shadowOffset = Math.max(1f, strokeWidth);
        thumbRect.set(thumbLeft, thumbTop + shadowOffset, thumbLeft + thumbW, thumbTop + thumbDiameter + shadowOffset * 1.4f);
        thumbShadowPaint.setColor(OneUi.isDark(getContext()) ? 0x42000000 : 0x26000000);
        canvas.drawRoundRect(thumbRect, thumbRadius, thumbRadius, thumbShadowPaint);

        thumbRect.set(thumbLeft, thumbTop, thumbLeft + thumbW, thumbTop + thumbDiameter);
        canvas.drawRoundRect(thumbRect, thumbRadius, thumbRadius, thumbPaint);
    }
}
