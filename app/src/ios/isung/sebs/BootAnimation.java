// SPDX-License-Identifier: GPL-3.0-or-later

package ios.isung.sebs;

import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;

import java.util.concurrent.ThreadLocalRandom;

/**
 * Looping Samsung One UI Blue boot animations shown while iOS starts.
 * Each boot picks one of three animations at random:
 *   0: Expressive Punctuation Chat (9s loop)
 *   1: Android Surprised by Falling Apple, Then Eating It (10s loop)
 *   2: Balancing Act & Tumble (8s loop)
 */
final class BootAnimation {
    /** Seconds after which status text may appear and iOS may fade in once Home Screen is ready. */
    static final float INTRO = 3.5f;
    /** Reference width and vertical bounds in animation units. */
    static final float WIDTH = 260, TOP = -160, BOTTOM = 140;

    private static final int WHITE = 0xFFF5F5F7;
    private static final int ANTENNA_BLUE = 0xFF3A96FF;
    private static final int BUBBLE_DARK = 0xFF141417;

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint blueFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint maskPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final Path body = new Path();
    private final Path headDome = new Path();
    private final Path leftArm = new Path();
    private final Path rightArm = new Path();
    private final Path antennas = new Path();
    private final Path dizzyEyes = new Path();
    private final Path apple = new Path();
    private final Path bubble66 = new Path();
    private final Path bubble72 = new Path();

    private final float[] tmp2 = new float[2];
    private int variant = ThreadLocalRandom.current().nextInt(3);

    BootAnimation() {
        blueFill.setShader(new LinearGradient(
                -100f, -150f, 100f, 100f,
                new int[]{0xFF4AA3FF, 0xFF2275F5, 0xFF1454D4},
                new float[]{0f, 0.55f, 1f},
                Shader.TileMode.CLAMP));

        body.addRoundRect(-84f, -44f, 84f, 74f,
                new float[]{0f, 0f, 0f, 0f, 34f, 34f, 34f, 34f}, Path.Direction.CW);
        headDome.addArc(-84f, -136f, 84f, 32f, 180f, 180f);
        headDome.close();
        leftArm.addRoundRect(-116f, -44f, -92f, 40f, 12f, 12f, Path.Direction.CW);
        rightArm.addRoundRect(92f, -44f, 116f, 40f, 12f, 12f, Path.Direction.CW);

        antennas.moveTo(-40f, -119f);
        antennas.lineTo(-56.4f, -149.9f);
        antennas.moveTo(40f, -119f);
        antennas.lineTo(56.4f, -149.9f);

        dizzyEyes.moveTo(-46f, -97f);
        dizzyEyes.lineTo(-31f, -90f);
        dizzyEyes.lineTo(-46f, -83f);
        dizzyEyes.moveTo(46f, -97f);
        dizzyEyes.lineTo(31f, -90f);
        dizzyEyes.lineTo(46f, -83f);

        Path whole = new Path();
        whole.moveTo(0f, -58f);
        whole.cubicTo(14f, -58f, 22f, -84f, 48f, -84f);
        whole.cubicTo(80f, -84f, 100f, -52f, 100f, -10f);
        whole.cubicTo(100f, 38f, 72f, 96f, 40f, 96f);
        whole.cubicTo(26f, 96f, 14f, 88f, 0f, 88f);
        whole.cubicTo(-14f, 88f, -26f, 96f, -40f, 96f);
        whole.cubicTo(-72f, 96f, -100f, 38f, -100f, -10f);
        whole.cubicTo(-100f, -52f, -80f, -84f, -48f, -84f);
        whole.cubicTo(-22f, -84f, -14f, -58f, 0f, -58f);
        whole.close();
        Path bite = new Path();
        bite.addCircle(-116f, -8f, 38f, Path.Direction.CW);
        apple.op(whole, bite, Path.Op.DIFFERENCE);
        apple.moveTo(-4f, -52f);
        apple.cubicTo(-5f, -80f, -11f, -98f, -21f, -110f);
        apple.lineTo(-10f, -117f);
        apple.cubicTo(0f, -100f, 5f, -80f, 5f, -52f);
        apple.close();
        apple.moveTo(-1f, -86f);
        apple.cubicTo(8f, -106f, 32f, -117f, 50f, -113f);
        apple.cubicTo(43f, -96f, 23f, -80f, -1f, -86f);
        apple.close();

        buildBubble(bubble66, 66f);
        buildBubble(bubble72, 72f);

        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setStrokeJoin(Paint.Join.ROUND);

        maskPaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_OUT));

        textPaint.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTextSize(38f);
    }

    private static void buildBubble(Path out, float hw) {
        float r = 18f;
        out.moveTo(-hw + r, -36f);
        out.lineTo(hw - r, -36f);
        out.arcTo(new RectF(hw - 2 * r, -36f, hw, -36f + 2 * r), -90f, 90f, false);
        out.lineTo(hw, 28f - r);
        out.arcTo(new RectF(hw - 2 * r, 28f - 2 * r, hw, 28f), 0f, 90f, false);
        out.lineTo(12f, 28f);
        out.lineTo(0f, 44f);
        out.lineTo(-12f, 28f);
        out.lineTo(-hw + r, 28f);
        out.arcTo(new RectF(-hw, 28f - 2 * r, -hw + 2 * r, 28f), 90f, 90f, false);
        out.lineTo(-hw, -36f + r);
        out.arcTo(new RectF(-hw, -36f, -hw + 2 * r, -36f + 2 * r), 180f, 90f, false);
        out.close();
    }

    /** Picks one of the 3 animations at random for a new boot. */
    void pickRandom() {
        variant = ThreadLocalRandom.current().nextInt(3);
    }

    /** Draws the selected animation looping seamlessly at `t` seconds. */
    void draw(Canvas c, float cx, float cy, float unit, float t) {
        c.save();
        c.translate(cx, cy);
        c.scale(unit, unit);
        switch (variant) {
            case 0:
                drawChat(c, (t % 9f) / 9f);
                break;
            case 1:
                drawEating(c, (t % 10f) / 10f);
                break;
            default:
                drawBalancing(c, (t % 8f) / 8f);
                break;
        }
        c.restore();
    }

    private void drawRobotBase(Canvas c, float headRot, float eyeSy, float leftArmRot, float rightArmRot,
                               float normalEyeAlpha, float dizzyEyeAlpha) {
        c.drawPath(body, blueFill);

        c.save();
        c.rotate(headRot, 84f, -52f);
        stroke.setColor(ANTENNA_BLUE);
        stroke.setStrokeWidth(8.4f);
        c.drawPath(antennas, stroke);
        c.drawPath(headDome, blueFill);

        if (normalEyeAlpha > 0.005f) {
            c.save();
            c.translate(0f, -90f);
            c.scale(1f, eyeSy);
            c.translate(0f, 90f);
            fill.setColor(WHITE);
            fill.setAlpha(Math.round(255f * normalEyeAlpha));
            c.drawCircle(-37f, -90f, 8.8f, fill);
            c.drawCircle(37f, -90f, 8.8f, fill);
            c.restore();
        }
        if (dizzyEyeAlpha > 0.005f) {
            stroke.setColor(WHITE);
            stroke.setAlpha(Math.round(255f * dizzyEyeAlpha));
            stroke.setStrokeWidth(6f);
            c.drawPath(dizzyEyes, stroke);
            stroke.setAlpha(255);
        }
        c.restore();

        c.save();
        c.rotate(leftArmRot, -104f, -32f);
        c.drawPath(leftArm, blueFill);
        c.restore();

        c.save();
        c.rotate(rightArmRot, 104f, -32f);
        c.drawPath(rightArm, blueFill);
        c.restore();
    }

    // ---- Animation 0: Expressive Punctuation Chat (9s) ----

    private void drawChat(Canvas c, float u) {
        float masterOp = eval1D(u, CHAT_OP_KT, CHAT_OP_V, CHAT_OP_SP);
        if (masterOp <= 0.004f) return;
        int alpha = Math.min(255, Math.max(0, Math.round(255f * masterOp)));
        int saved = alpha < 255 ? c.saveLayerAlpha(-200f, -200f, 200f, 200f, alpha) : c.save();

        // Android Robot (left)
        c.save();
        c.translate(-74f, 52f);
        c.scale(0.68f, 0.68f);
        c.translate(0f, 74f);
        eval2D(u, CHAT_ROB_SCALE_KT, CHAT_ROB_SCALE_V, CHAT_ROB_SCALE_SP, tmp2);
        c.scale(tmp2[0], tmp2[1]);
        c.translate(0f, -74f);
        float headRot = eval1D(u, CHAT_HEAD_KT, CHAT_HEAD_V, CHAT_HEAD_SP);
        float eyeSy = eval1D(u, CHAT_EYE_KT, CHAT_EYE_V, null);
        float lArm = eval1D(u, CHAT_LARM_KT, CHAT_LARM_V, CHAT_LARM_SP);
        float rArm = eval1D(u, CHAT_RARM_KT, CHAT_RARM_V, CHAT_RARM_SP);
        drawRobotBase(c, headRot, eyeSy, lArm, rArm, 1f, 0f);
        c.restore();

        // Apple (right)
        c.save();
        c.translate(82f, 54f);
        c.scale(0.52f, 0.52f);
        eval2D(u, CHAT_APP_TR_KT, CHAT_APP_TR_V, CHAT_APP_TR_SP, tmp2);
        c.translate(tmp2[0], tmp2[1]);
        c.rotate(eval1D(u, CHAT_APP_ROT_KT, CHAT_APP_ROT_V, CHAT_APP_ROT_SP));
        eval2D(u, CHAT_APP_SC_KT, CHAT_APP_SC_V, CHAT_APP_SC_SP, tmp2);
        c.scale(tmp2[0], tmp2[1]);
        fill.setColor(WHITE);
        fill.setAlpha(255);
        c.drawPath(apple, fill);
        c.restore();

        // Speech Bubble 1: Apple "..."
        drawBubble(c, 82f, -52f, u, CHAT_B1_OP_KT, CHAT_B1_OP_V, CHAT_B1_SC_KT, CHAT_B1_SC_V,
                bubble66, true, null);
        // Speech Bubble 2: Robot "???"
        drawBubble(c, -74f, -86f, u, CHAT_B2_OP_KT, CHAT_B2_OP_V, CHAT_B2_SC_KT, CHAT_B2_SC_V,
                bubble72, false, "???");
        // Speech Bubble 3: Apple "!!!"
        drawBubble(c, 82f, -56f, u, CHAT_B3_OP_KT, CHAT_B3_OP_V, CHAT_B3_SC_KT, CHAT_B3_SC_V,
                bubble66, true, "!!!");
        // Speech Bubble 4: Robot "!?"
        drawBubble(c, -74f, -86f, u, CHAT_B4_OP_KT, CHAT_B4_OP_V, CHAT_B4_SC_KT, CHAT_B4_SC_V,
                bubble66, false, "!?");

        c.restoreToCount(saved);
    }

    private void drawBubble(Canvas c, float x, float y, float u,
                            float[] opKt, float[] opV, float[] scKt, float[] scV,
                            Path bubblePath, boolean isWhite, String label) {
        float op = eval1D(u, opKt, opV, null);
        if (op <= 0.004f) return;
        int alpha = Math.min(255, Math.max(0, Math.round(255f * op)));
        int saved = alpha < 255 ? c.saveLayerAlpha(-200f, -200f, 200f, 200f, alpha) : c.save();
        c.translate(x, y);
        float sc = eval1D(u, scKt, scV, CHAT_BUB_SP);
        c.scale(sc, sc);
        if (isWhite) {
            fill.setColor(WHITE);
            fill.setAlpha(255);
            c.drawPath(bubblePath, fill);
        } else {
            c.drawPath(bubblePath, blueFill);
        }
        if (label == null) {
            fill.setColor(BUBBLE_DARK);
            fill.setAlpha(255);
            c.drawCircle(-22f, -4f, 6f, fill);
            c.drawCircle(0f, -4f, 6f, fill);
            c.drawCircle(22f, -4f, 6f, fill);
        } else {
            textPaint.setColor(isWhite ? BUBBLE_DARK : WHITE);
            textPaint.setLetterSpacing("!!!".equals(label) ? 0.08f : 0.05f);
            c.drawText(label, 0f, 9f, textPaint);
        }
        c.restoreToCount(saved);
    }

    // ---- Animation 1: Android Surprised by Falling Apple, Then Eating It (10s) ----

    private void drawEating(Canvas c, float u) {
        float masterOp = eval1D(u, EAT_OP_KT, EAT_OP_V, EAT_OP_SP);
        if (masterOp <= 0.004f) return;
        int alpha = Math.min(255, Math.max(0, Math.round(255f * masterOp)));
        int saved = alpha < 255 ? c.saveLayerAlpha(-200f, -200f, 200f, 200f, alpha) : c.save();

        c.save();
        c.translate(0f, 38f);
        c.translate(0f, 74f);
        eval2D(u, EAT_ROB_SC_KT, EAT_ROB_SC_V, EAT_ROB_SC_SP, tmp2);
        c.scale(tmp2[0], tmp2[1]);
        c.translate(0f, -74f);

        float headRot = eval1D(u, EAT_HEAD_KT, EAT_HEAD_V, EAT_HEAD_SP);
        float eyeSy = eval1D(u, EAT_EYE_KT, EAT_EYE_V, null);
        float lArm = eval1D(u, EAT_LARM_KT, EAT_LARM_V, EAT_LARM_SP);
        float rArm = eval1D(u, EAT_RARM_KT, EAT_RARM_V, EAT_RARM_SP);
        drawRobotBase(c, headRot, eyeSy, lArm, rArm, 1f, 0f);

        float appleOp = eval1D(u, EAT_APP_OP_KT, EAT_APP_OP_V, null);
        if (appleOp > 0.004f) {
            int appAlpha = Math.min(255, Math.max(0, Math.round(255f * appleOp)));
            int appSaved = appAlpha < 255 ? c.saveLayerAlpha(-200f, -200f, 200f, 200f, appAlpha) : c.save();
            eval2D(u, EAT_APP_TR_KT, EAT_APP_TR_V, EAT_APP_TR_SP, tmp2);
            c.translate(tmp2[0], tmp2[1]);
            c.rotate(eval1D(u, EAT_APP_ROT_KT, EAT_APP_ROT_V, EAT_APP_ROT_SP));
            eval2D(u, EAT_APP_SC_KT, EAT_APP_SC_V, EAT_APP_SC_SP, tmp2);
            c.scale(tmp2[0], tmp2[1]);

            float b1 = eval1D(u, EAT_BITE1_KT, EAT_BITE1_V, null);
            float b2 = eval1D(u, EAT_BITE2_KT, EAT_BITE2_V, null);
            float b3 = eval1D(u, EAT_BITE3_KT, EAT_BITE3_V, null);
            float b4 = eval1D(u, EAT_BITE4_KT, EAT_BITE4_V, null);
            boolean masked = b1 > 0.01f || b2 > 0.01f || b3 > 0.01f || b4 > 0.01f;
            int maskSaved = masked ? c.saveLayer(-140f, -140f, 140f, 140f, null) : c.save();
            fill.setColor(WHITE);
            fill.setAlpha(255);
            c.drawPath(apple, fill);
            if (masked) {
                if (b1 > 0.01f) c.drawCircle(52f, -38f, b1, maskPaint);
                if (b2 > 0.01f) c.drawCircle(-48f, -35f, b2, maskPaint);
                if (b3 > 0.01f) c.drawCircle(38f, 36f, b3, maskPaint);
                if (b4 > 0.01f) c.drawCircle(-15f, 18f, b4, maskPaint);
            }
            c.restoreToCount(maskSaved);
            c.restoreToCount(appSaved);
        }

        c.restore();
        c.restoreToCount(saved);
    }

    // ---- Animation 2: Balancing Act & Tumble (8s) ----

    private void drawBalancing(Canvas c, float u) {
        float masterOp = eval1D(u, BAL_OP_KT, BAL_OP_V, BAL_OP_SP);
        if (masterOp <= 0.004f) return;
        int alpha = Math.min(255, Math.max(0, Math.round(255f * masterOp)));
        int saved = alpha < 255 ? c.saveLayerAlpha(-200f, -200f, 200f, 200f, alpha) : c.save();

        // Android Robot
        c.save();
        eval2D(u, BAL_ROB_TR_KT, BAL_ROB_TR_V, BAL_ROB_TR_SP, tmp2);
        c.translate(tmp2[0], tmp2[1]);
        c.rotate(eval1D(u, BAL_ROB_ROT_KT, BAL_ROB_ROT_V, BAL_ROB_ROT_SP), 0f, 74f);
        c.translate(0f, 74f);
        eval2D(u, BAL_ROB_SC_KT, BAL_ROB_SC_V, BAL_ROB_SC_SP, tmp2);
        c.scale(tmp2[0], tmp2[1]);
        c.translate(0f, -74f);
        float normalEyeOp = eval1D(u, BAL_NEYE_KT, BAL_NEYE_V, null);
        float dizzyEyeOp = eval1D(u, BAL_DEYE_KT, BAL_DEYE_V, null);
        float eyeSy = eval1D(u, BAL_BLINK_KT, BAL_BLINK_V, null);
        float lArm = eval1D(u, BAL_LARM_KT, BAL_LARM_V, BAL_LARM_SP);
        float rArm = eval1D(u, BAL_RARM_KT, BAL_RARM_V, BAL_RARM_SP);
        drawRobotBase(c, 0f, eyeSy, lArm, rArm, normalEyeOp, dizzyEyeOp);
        c.restore();

        // Hopping Apple
        c.save();
        eval2D(u, BAL_APP_TR_KT, BAL_APP_TR_V, BAL_APP_TR_SP, tmp2);
        c.translate(tmp2[0], tmp2[1]);
        c.rotate(eval1D(u, BAL_APP_ROT_KT, BAL_APP_ROT_V, BAL_APP_ROT_SP));
        eval2D(u, BAL_APP_SC_KT, BAL_APP_SC_V, BAL_APP_SC_SP, tmp2);
        c.scale(tmp2[0], tmp2[1]);
        fill.setColor(WHITE);
        fill.setAlpha(255);
        c.drawPath(apple, fill);
        c.restore();

        c.restoreToCount(saved);
    }

    // ---- SMIL Keyframe & Cubic-Bezier Evaluators ----

    private static float eval1D(float u, float[] kt, float[] vals, float[] sp) {
        if (u <= kt[0]) return vals[0];
        int last = kt.length - 1;
        if (u >= kt[last]) return vals[last];
        for (int i = 0; i < last; i++) {
            float t0 = kt[i], t1 = kt[i + 1];
            if (u <= t1) {
                float span = t1 - t0;
                float frac = span > 0f ? (u - t0) / span : 0f;
                if (sp != null) {
                    int s = i * 4;
                    frac = cubicBezier(frac, sp[s], sp[s + 1], sp[s + 2], sp[s + 3]);
                }
                return vals[i] + (vals[i + 1] - vals[i]) * frac;
            }
        }
        return vals[last];
    }

    private static void eval2D(float u, float[] kt, float[] vals, float[] sp, float[] out) {
        if (u <= kt[0]) {
            out[0] = vals[0];
            out[1] = vals[1];
            return;
        }
        int last = kt.length - 1;
        if (u >= kt[last]) {
            out[0] = vals[last * 2];
            out[1] = vals[last * 2 + 1];
            return;
        }
        for (int i = 0; i < last; i++) {
            float t0 = kt[i], t1 = kt[i + 1];
            if (u <= t1) {
                float span = t1 - t0;
                float frac = span > 0f ? (u - t0) / span : 0f;
                if (sp != null) {
                    int s = i * 4;
                    frac = cubicBezier(frac, sp[s], sp[s + 1], sp[s + 2], sp[s + 3]);
                }
                int v = i * 2;
                out[0] = vals[v] + (vals[v + 2] - vals[v]) * frac;
                out[1] = vals[v + 1] + (vals[v + 3] - vals[v + 1]) * frac;
                return;
            }
        }
    }

    private static float cubicBezier(float x, float x1, float y1, float x2, float y2) {
        if (x <= 0f) return 0f;
        if (x >= 1f) return 1f;
        float lo = 0f, hi = 1f, t = x;
        for (int i = 0; i < 8; i++) {
            float omt = 1f - t;
            float bx = 3f * omt * omt * t * x1 + 3f * omt * t * t * x2 + t * t * t;
            if (bx < x) lo = t;
            else hi = t;
            t = 0.5f * (lo + hi);
        }
        float omt = 1f - t;
        return 3f * omt * omt * t * y1 + 3f * omt * t * t * y2 + t * t * t;
    }

    private static float[] repeatSpline(int count, float x1, float y1, float x2, float y2) {
        float[] out = new float[count * 4];
        for (int i = 0; i < count; i++) {
            int o = i * 4;
            out[o] = x1;
            out[o + 1] = y1;
            out[o + 2] = x2;
            out[o + 3] = y2;
        }
        return out;
    }

    // ---- Keyframes: Animation 0 (Chat, 9s) ----

    private static final float[] CHAT_OP_KT = {0f, 0.06f, 0.90f, 0.98f, 1f};
    private static final float[] CHAT_OP_V = {0f, 1f, 1f, 0f, 0f};
    private static final float[] CHAT_OP_SP = {0.2f, 0f, 0.2f, 1f, 0f, 0f, 1f, 1f, 0.4f, 0f, 0.8f, 1f, 0f, 0f, 1f, 1f};

    private static final float[] CHAT_ROB_SCALE_KT = {
            0f, 0.04f, 0.08f, 0.25f, 0.29f, 0.34f, 0.39f, 0.43f, 0.46f, 0.49f, 0.53f,
            0.63f, 0.66f, 0.70f, 0.74f, 0.78f, 0.81f, 0.85f, 1f};
    private static final float[] CHAT_ROB_SCALE_V = {
            0.9f, 0.9f, 1.04f, 0.96f, 1f, 1f, 1f, 1f, 0.96f, 1.05f, 1.04f, 0.96f, 0.97f, 1.03f, 1f, 1f,
            1f, 1f, 1.07f, 0.93f, 1f, 1f, 1f, 1f, 1.09f, 0.91f, 0.95f, 1.06f, 1.06f, 0.94f, 1f, 1f,
            1.05f, 0.95f, 1f, 1f, 1f, 1f};
    private static final float[] CHAT_ROB_SCALE_SP = repeatSpline(18, 0.3f, 0f, 0.2f, 1f);

    private static final float[] CHAT_HEAD_KT = {
            0f, 0.25f, 0.28f, 0.32f, 0.36f, 0.40f, 0.43f, 0.63f, 0.66f, 0.69f, 0.73f, 0.77f, 0.81f, 1f};
    private static final float[] CHAT_HEAD_V = {
            0f, 0f, 11f, 2f, 10f, 1f, 0f, 0f, 16f, 2f, 14f, 1f, 6f, 0f};
    private static final float[] CHAT_HEAD_SP = repeatSpline(13, 0.25f, 0.1f, 0.25f, 1f);

    private static final float[] CHAT_EYE_KT = {0f, 0.15f, 0.17f, 0.19f, 0.58f, 0.60f, 0.62f, 0.82f, 0.84f, 0.86f, 1f};
    private static final float[] CHAT_EYE_V = {1f, 1f, 0.05f, 1f, 1f, 0.05f, 1f, 1f, 0.05f, 1f, 1f};

    private static final float[] CHAT_LARM_KT = {
            0f, 0.25f, 0.29f, 0.34f, 0.39f, 0.43f, 0.63f, 0.66f, 0.70f, 0.74f, 0.79f, 0.84f, 1f};
    private static final float[] CHAT_LARM_V = {0f, 0f, 42f, 28f, 46f, 0f, 0f, 56f, 22f, 60f, 15f, 0f, 0f};
    private static final float[] CHAT_LARM_SP = repeatSpline(12, 0.25f, 0.1f, 0.25f, 1f);

    private static final float[] CHAT_RARM_KT = CHAT_LARM_KT;
    private static final float[] CHAT_RARM_V = {0f, 0f, -48f, -32f, -52f, 0f, 0f, -68f, -28f, -72f, -18f, 0f, 0f};
    private static final float[] CHAT_RARM_SP = CHAT_LARM_SP;

    private static final float[] CHAT_APP_TR_KT = {
            0f, 0.08f, 0.11f, 0.14f, 0.17f, 0.20f, 0.23f, 0.44f, 0.48f, 0.52f, 0.56f, 0.60f, 0.62f,
            0.78f, 0.81f, 0.85f, 1f};
    private static final float[] CHAT_APP_TR_V = {
            0f, 0f, 0f, 0f, 0f, -16f, 0f, 0f, 0f, -12f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, -38f,
            0f, 0f, 0f, -28f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, -14f, 0f, 0f, 0f, 0f};
    private static final float[] CHAT_APP_TR_SP = {
            0.25f, 0.1f, 0.25f, 1f, 0.2f, 0.6f, 0.4f, 1f, 0.55f, 0f, 0.9f, 0.4f,
            0.2f, 0.6f, 0.4f, 1f, 0.55f, 0f, 0.9f, 0.4f, 0.25f, 0.1f, 0.25f, 1f,
            0.25f, 0.1f, 0.25f, 1f, 0.2f, 0.6f, 0.4f, 1f, 0.55f, 0f, 0.9f, 0.4f,
            0.2f, 0.6f, 0.4f, 1f, 0.55f, 0f, 0.9f, 0.4f, 0.25f, 0.1f, 0.25f, 1f,
            0.25f, 0.1f, 0.25f, 1f, 0.2f, 0.6f, 0.4f, 1f, 0.55f, 0f, 0.9f, 0.4f,
            0.25f, 0.1f, 0.25f, 1f};

    private static final float[] CHAT_APP_ROT_KT = {
            0f, 0.08f, 0.12f, 0.17f, 0.23f, 0.44f, 0.48f, 0.52f, 0.56f, 0.62f, 0.78f, 0.81f, 0.86f, 1f};
    private static final float[] CHAT_APP_ROT_V = {0f, 0f, -8f, 6f, 0f, 0f, -14f, 10f, -10f, 0f, 0f, -7f, 0f, 0f};
    private static final float[] CHAT_APP_ROT_SP = repeatSpline(13, 0.25f, 0.1f, 0.25f, 1f);

    private static final float[] CHAT_APP_SC_KT = {
            0f, 0.08f, 0.095f, 0.125f, 0.145f, 0.16f, 0.20f, 0.23f, 0.44f, 0.455f, 0.48f, 0.52f,
            0.54f, 0.56f, 0.60f, 0.62f, 0.78f, 0.80f, 0.85f, 1f};
    private static final float[] CHAT_APP_SC_V = {
            1f, 1f, 1f, 1f, 1.10f, 0.90f, 0.90f, 1.11f, 1.11f, 0.89f, 0.92f, 1.09f, 1.08f, 0.92f, 1f, 1f,
            1f, 1f, 1.14f, 0.86f, 0.86f, 1.16f, 1.16f, 0.84f, 0.88f, 1.13f, 0.90f, 1.11f, 1.12f, 0.88f, 1f, 1f,
            1f, 1f, 1.08f, 0.92f, 1f, 1f, 1f, 1f};
    private static final float[] CHAT_APP_SC_SP = repeatSpline(19, 0.25f, 0.1f, 0.25f, 1f);

    private static final float[] CHAT_B1_OP_KT = {0f, 0.08f, 0.10f, 0.22f, 0.25f, 1f};
    private static final float[] CHAT_B1_OP_V = {0f, 0f, 1f, 1f, 0f, 0f};
    private static final float[] CHAT_B1_SC_KT = {0f, 0.08f, 0.11f, 0.13f, 0.22f, 0.25f, 1f};
    private static final float[] CHAT_B1_SC_V = {0.4f, 0.4f, 1.08f, 1f, 1f, 0.6f, 0.6f};

    private static final float[] CHAT_B2_OP_KT = {0f, 0.25f, 0.27f, 0.41f, 0.44f, 1f};
    private static final float[] CHAT_B2_OP_V = {0f, 0f, 1f, 1f, 0f, 0f};
    private static final float[] CHAT_B2_SC_KT = {0f, 0.25f, 0.28f, 0.30f, 0.41f, 0.44f, 1f};
    private static final float[] CHAT_B2_SC_V = {0.4f, 0.4f, 1.08f, 1f, 1f, 0.6f, 0.6f};

    private static final float[] CHAT_B3_OP_KT = {0f, 0.44f, 0.46f, 0.60f, 0.63f, 1f};
    private static final float[] CHAT_B3_OP_V = {0f, 0f, 1f, 1f, 0f, 0f};
    private static final float[] CHAT_B3_SC_KT = {0f, 0.44f, 0.47f, 0.49f, 0.60f, 0.63f, 1f};
    private static final float[] CHAT_B3_SC_V = {0.4f, 0.4f, 1.12f, 1f, 1f, 0.6f, 0.6f};

    private static final float[] CHAT_B4_OP_KT = {0f, 0.63f, 0.65f, 0.82f, 0.85f, 1f};
    private static final float[] CHAT_B4_OP_V = {0f, 0f, 1f, 1f, 0f, 0f};
    private static final float[] CHAT_B4_SC_KT = {0f, 0.63f, 0.66f, 0.68f, 0.82f, 0.85f, 1f};
    private static final float[] CHAT_B4_SC_V = {0.4f, 0.4f, 1.12f, 1f, 1f, 0.6f, 0.6f};
    private static final float[] CHAT_BUB_SP = repeatSpline(6, 0.25f, 0.1f, 0.25f, 1f);

    // ---- Keyframes: Animation 1 (Eating, 10s) ----

    private static final float[] EAT_OP_KT = {0f, 0.06f, 0.92f, 0.99f, 1f};
    private static final float[] EAT_OP_V = {0f, 1f, 1f, 0f, 0f};
    private static final float[] EAT_OP_SP = CHAT_OP_SP;

    private static final float[] EAT_ROB_SC_KT = {
            0f, 0.04f, 0.07f, 0.10f, 0.16f, 0.18f, 0.21f, 0.25f, 0.29f, 0.31f, 0.33f, 0.36f, 0.39f,
            0.43f, 0.45f, 0.47f, 0.50f, 0.53f, 0.57f, 0.59f, 0.61f, 0.64f, 0.67f, 0.71f, 0.73f, 0.75f,
            0.78f, 0.81f, 0.85f, 0.87f, 0.90f, 0.94f, 1f};
    private static final float[] EAT_ROB_SC_V = {
            0.86f, 0.86f, 1.04f, 0.96f, 0.98f, 1.02f, 1f, 1f, 1f, 1f, 1.12f, 0.88f, 0.95f, 1.06f, 1f, 1f,
            0.97f, 1.04f, 1.08f, 0.92f, 0.97f, 1.03f, 1.02f, 0.98f, 1f, 1f, 0.97f, 1.04f, 1.08f, 0.92f,
            0.97f, 1.03f, 1.02f, 0.98f, 1f, 1f, 0.97f, 1.04f, 1.08f, 0.92f, 0.97f, 1.03f, 1.02f, 0.98f,
            1f, 1f, 0.96f, 1.05f, 1.11f, 0.89f, 0.95f, 1.06f, 1.03f, 0.97f, 1f, 1f, 1f, 1f,
            1.05f, 0.95f, 0.98f, 1.02f, 1f, 1f, 0.93f, 0.93f};
    private static final float[] EAT_ROB_SC_SP = repeatSpline(32, 0.25f, 0.1f, 0.25f, 1f);

    private static final float[] EAT_HEAD_KT = {
            0f, 0.13f, 0.16f, 0.19f, 0.22f, 0.25f, 0.28f, 0.31f, 0.33f, 0.35f, 0.37f, 0.39f, 0.41f,
            0.43f, 0.45f, 0.47f, 0.49f, 0.51f, 0.53f, 0.55f, 0.57f, 0.59f, 0.61f, 0.63f, 0.65f, 0.67f,
            0.69f, 0.71f, 0.73f, 0.75f, 0.78f, 0.80f, 0.83f, 0.86f, 1f};
    private static final float[] EAT_HEAD_V = {
            0f, 0f, 14f, -4f, 3f, 0f, 25f, -4f, 3f, 8f, -1f, 6f, 0f, 25f, -4f, 3f, 8f, -1f, 6f, 0f,
            25f, -4f, 3f, 8f, -1f, 6f, 0f, 28f, -5f, 4f, 9f, -2f, 5f, 0f, 0f};
    private static final float[] EAT_HEAD_SP = repeatSpline(34, 0.3f, 0f, 0.2f, 1f);

    private static final float[] EAT_EYE_KT = {0f, 0.23f, 0.245f, 0.26f, 0.54f, 0.555f, 0.57f, 0.87f, 0.885f, 0.90f, 1f};
    private static final float[] EAT_EYE_V = {1f, 1f, 0.05f, 1f, 1f, 0.05f, 1f, 1f, 0.05f, 1f, 1f};

    private static final float[] EAT_LARM_KT = {
            0f, 0.13f, 0.16f, 0.19f, 0.22f, 0.25f, 0.29f, 0.31f, 0.34f, 0.38f, 0.43f, 0.45f, 0.48f,
            0.52f, 0.57f, 0.59f, 0.62f, 0.66f, 0.71f, 0.73f, 0.76f, 0.83f, 0.86f, 0.89f, 1f};
    private static final float[] EAT_LARM_V = {
            0f, 0f, -82f, -44f, -66f, -60f, -66f, -48f, -62f, -60f, -66f, -48f, -62f, -60f, -66f,
            -48f, -62f, -60f, -68f, -46f, -58f, 10f, -4f, 0f, 0f};
    private static final float[] EAT_LARM_SP = repeatSpline(24, 0.25f, 0.1f, 0.25f, 1f);

    private static final float[] EAT_RARM_KT = EAT_LARM_KT;
    private static final float[] EAT_RARM_V = {
            0f, 0f, 82f, 44f, 66f, 60f, 66f, 48f, 62f, 60f, 66f, 48f, 62f, 60f, 66f,
            48f, 62f, 60f, 68f, 46f, 58f, -10f, 4f, 0f, 0f};
    private static final float[] EAT_RARM_SP = EAT_LARM_SP;

    private static final float[] EAT_APP_OP_KT = {0f, 0.08f, 0.10f, 0.74f, 0.76f, 1f};
    private static final float[] EAT_APP_OP_V = {0f, 0f, 1f, 1f, 0f, 0f};

    private static final float[] EAT_APP_TR_KT = {
            0f, 0.09f, 0.17f, 0.19f, 0.22f, 0.25f, 0.29f, 0.31f, 0.34f, 0.38f, 0.43f, 0.45f, 0.48f,
            0.52f, 0.57f, 0.59f, 0.62f, 0.66f, 0.71f, 0.73f, 1f};
    private static final float[] EAT_APP_TR_V = {
            0f, -290f, 0f, -290f, 0f, -24f, 0f, -6f, 0f, -28f, 0f, -22f, 0f, -28f, 0f, -14f,
            0f, -24f, 0f, -22f, 0f, -28f, 0f, -14f, 0f, -24f, 0f, -22f, 0f, -28f, 0f, -14f,
            0f, -24f, 0f, -22f, 0f, -30f, 0f, -12f, 0f, -12f};
    private static final float[] EAT_APP_TR_SP = {
            0.25f, 0.1f, 0.25f, 1f, 0.55f, 0f, 0.85f, 0.3f,
            0.25f, 0.1f, 0.25f, 1f, 0.25f, 0.1f, 0.25f, 1f, 0.25f, 0.1f, 0.25f, 1f,
            0.25f, 0.1f, 0.25f, 1f, 0.25f, 0.1f, 0.25f, 1f, 0.25f, 0.1f, 0.25f, 1f,
            0.25f, 0.1f, 0.25f, 1f, 0.25f, 0.1f, 0.25f, 1f, 0.25f, 0.1f, 0.25f, 1f,
            0.25f, 0.1f, 0.25f, 1f, 0.25f, 0.1f, 0.25f, 1f, 0.25f, 0.1f, 0.25f, 1f,
            0.25f, 0.1f, 0.25f, 1f, 0.25f, 0.1f, 0.25f, 1f, 0.25f, 0.1f, 0.25f, 1f,
            0.25f, 0.1f, 0.25f, 1f, 0.25f, 0.1f, 0.25f, 1f, 0.25f, 0.1f, 0.25f, 1f};

    private static final float[] EAT_APP_ROT_KT = {
            0f, 0.09f, 0.17f, 0.19f, 0.22f, 0.25f, 0.31f, 0.34f, 0.45f, 0.48f, 0.59f, 0.62f, 0.73f, 1f};
    private static final float[] EAT_APP_ROT_V = {-22f, -22f, 8f, -10f, 4f, 0f, -7f, 0f, 7f, 0f, -7f, 0f, 8f, 8f};
    private static final float[] EAT_APP_ROT_SP = repeatSpline(13, 0.25f, 0.1f, 0.25f, 1f);

    private static final float[] EAT_APP_SC_KT = {
            0f, 0.16f, 0.18f, 0.20f, 0.23f, 0.30f, 0.32f, 0.35f, 0.44f, 0.46f, 0.49f, 0.58f, 0.60f,
            0.63f, 0.72f, 0.74f, 1f};
    private static final float[] EAT_APP_SC_V = {
            0.42f, 0.42f, 0.40f, 0.45f, 0.50f, 0.34f, 0.39f, 0.45f, 0.42f, 0.42f, 0.42f, 0.42f,
            0.47f, 0.37f, 0.42f, 0.42f, 0.42f, 0.42f, 0.47f, 0.37f, 0.42f, 0.42f, 0.42f, 0.42f,
            0.47f, 0.37f, 0.42f, 0.42f, 0.42f, 0.42f, 0.48f, 0.35f, 0.48f, 0.35f};
    private static final float[] EAT_APP_SC_SP = repeatSpline(16, 0.25f, 0.1f, 0.25f, 1f);

    private static final float[] EAT_BITE1_KT = {0f, 0.305f, 0.33f, 1f};
    private static final float[] EAT_BITE1_V = {0f, 0f, 58f, 58f};
    private static final float[] EAT_BITE2_KT = {0f, 0.445f, 0.47f, 1f};
    private static final float[] EAT_BITE2_V = {0f, 0f, 62f, 62f};
    private static final float[] EAT_BITE3_KT = {0f, 0.585f, 0.61f, 1f};
    private static final float[] EAT_BITE3_V = {0f, 0f, 68f, 68f};
    private static final float[] EAT_BITE4_KT = {0f, 0.725f, 0.75f, 1f};
    private static final float[] EAT_BITE4_V = {0f, 0f, 135f, 135f};

    // ---- Keyframes: Animation 2 (Balancing Act & Tumble, 8s) ----

    private static final float[] BAL_OP_KT = {0f, 0.06f, 0.90f, 0.98f, 1f};
    private static final float[] BAL_OP_V = {0f, 1f, 1f, 0f, 0f};
    private static final float[] BAL_OP_SP = CHAT_OP_SP;

    private static final float[] BAL_ROB_TR_KT = {0f, 0.14f, 0.24f, 0.34f, 0.44f, 0.54f, 0.60f, 0.70f, 0.73f, 1f};
    private static final float[] BAL_ROB_TR_V = {
            0f, 42f, 0f, 42f, 6f, 42f, -8f, 42f, 10f, 42f, 14f, 42f, 8f, 42f, -72f, 20f, -70f, 22f, -70f, 22f};
    private static final float[] BAL_ROB_TR_SP = repeatSpline(9, 0.4f, 0f, 0.2f, 1f);

    private static final float[] BAL_ROB_ROT_KT = {
            0f, 0.13f, 0.20f, 0.26f, 0.33f, 0.40f, 0.48f, 0.55f, 0.60f, 0.70f, 0.73f, 0.76f, 1f};
    private static final float[] BAL_ROB_ROT_V = {0f, 0f, 6f, -3f, -10f, 5f, 14f, -7f, 18f, 88f, 83f, 87f, 87f};
    private static final float[] BAL_ROB_ROT_SP = {
            0.4f, 0f, 0.2f, 1f, 0.4f, 0f, 0.2f, 1f, 0.4f, 0f, 0.2f, 1f, 0.4f, 0f, 0.2f, 1f,
            0.4f, 0f, 0.2f, 1f, 0.4f, 0f, 0.2f, 1f, 0.4f, 0f, 0.2f, 1f, 0.4f, 0f, 0.2f, 1f,
            0.55f, 0f, 0.95f, 0.45f, 0.4f, 0f, 0.2f, 1f, 0.4f, 0f, 0.2f, 1f, 0.4f, 0f, 0.2f, 1f};

    private static final float[] BAL_ROB_SC_KT = {
            0f, 0.04f, 0.08f, 0.15f, 0.19f, 0.24f, 0.29f, 0.33f, 0.38f, 0.43f, 0.47f, 0.52f, 0.68f, 0.71f, 0.75f, 1f};
    private static final float[] BAL_ROB_SC_V = {
            0.90f, 0.90f, 1.03f, 0.97f, 1f, 1f, 1f, 1f, 1.05f, 0.95f, 1f, 1f, 1f, 1f, 1.06f, 0.94f,
            1f, 1f, 1f, 1f, 1.07f, 0.93f, 1f, 1f, 1f, 1f, 1.11f, 0.89f, 0.97f, 1.03f, 1f, 1f};
    private static final float[] BAL_ROB_SC_SP = repeatSpline(15, 0.3f, 0f, 0.2f, 1f);

    private static final float[] BAL_NEYE_KT = {0f, 0.68f, 0.70f, 0.96f, 0.98f, 1f};
    private static final float[] BAL_NEYE_V = {1f, 1f, 0f, 0f, 1f, 1f};
    private static final float[] BAL_DEYE_KT = {0f, 0.68f, 0.70f, 0.95f, 0.98f, 1f};
    private static final float[] BAL_DEYE_V = {0f, 0f, 1f, 1f, 0f, 0f};
    private static final float[] BAL_BLINK_KT = {0f, 0.08f, 0.095f, 0.11f, 1f};
    private static final float[] BAL_BLINK_V = {1f, 1f, 0.05f, 1f, 1f};

    private static final float[] BAL_LARM_KT = {0f, 0.14f, 0.22f, 0.30f, 0.38f, 0.46f, 0.55f, 0.63f, 0.70f, 0.74f, 1f};
    private static final float[] BAL_LARM_V = {0f, 0f, 38f, 15f, 58f, 22f, 72f, 45f, 10f, 4f, 4f};
    private static final float[] BAL_LARM_SP = repeatSpline(10, 0.35f, 0f, 0.25f, 1f);

    private static final float[] BAL_RARM_KT = BAL_LARM_KT;
    private static final float[] BAL_RARM_V = {0f, 0f, -42f, -14f, -62f, -20f, -76f, -40f, -8f, -4f, -4f};
    private static final float[] BAL_RARM_SP = BAL_LARM_SP;

    private static final float[] BAL_APP_TR_KT = {
            0f, 0.13f, 0.14f, 0.18f, 0.22f, 0.25f, 0.30f, 0.35f, 0.38f, 0.43f, 0.48f, 0.51f, 0.57f,
            0.69f, 0.73f, 0.76f, 0.79f, 1f};
    private static final float[] BAL_APP_TR_V = {
            0f, -128f, 0f, -128f, 2f, -125f, 8f, -172f, 12f, -123f, 12f, -120f, -4f, -176f, -16f, -122f,
            -16f, -119f, 8f, -180f, 24f, -116f, 26f, -112f, 52f, -152f, 108f, 144f, 116f, 122f,
            122f, 144f, 125f, 144f, 125f, 144f};
    private static final float[] BAL_APP_TR_SP = {
            0.3f, 0f, 0.2f, 1f, 0.3f, 0f, 0.2f, 1f, 0.2f, 0.6f, 0.4f, 1f, 0.55f, 0f, 0.9f, 0.4f,
            0.3f, 0f, 0.2f, 1f, 0.2f, 0.6f, 0.4f, 1f, 0.55f, 0f, 0.9f, 0.4f, 0.3f, 0f, 0.2f, 1f,
            0.2f, 0.6f, 0.4f, 1f, 0.55f, 0f, 0.9f, 0.4f, 0.3f, 0f, 0.2f, 1f, 0.2f, 0.6f, 0.4f, 1f,
            0.55f, 0f, 0.9f, 0.4f, 0.55f, 0f, 0.9f, 0.4f, 0.2f, 0.6f, 0.4f, 1f, 0.55f, 0f, 0.9f, 0.4f,
            0.3f, 0f, 0.2f, 1f};

    private static final float[] BAL_APP_ROT_KT = {
            0f, 0.13f, 0.18f, 0.22f, 0.30f, 0.35f, 0.43f, 0.48f, 0.57f, 0.69f, 0.73f, 0.76f, 1f};
    private static final float[] BAL_APP_ROT_V = {0f, 0f, 6f, 10f, -8f, -12f, 10f, 16f, 32f, 98f, 112f, 118f, 118f};
    private static final float[] BAL_APP_ROT_SP = repeatSpline(12, 0.3f, 0f, 0.2f, 1f);

    private static final float[] BAL_APP_SC_KT = {
            0f, 0.13f, 0.145f, 0.18f, 0.22f, 0.235f, 0.265f, 0.30f, 0.35f, 0.365f, 0.395f, 0.43f,
            0.48f, 0.495f, 0.68f, 0.70f, 0.73f, 0.76f, 1f};
    private static final float[] BAL_APP_SC_V = {
            0.38f, 0.38f, 0.38f, 0.38f, 0.44f, 0.32f, 0.35f, 0.42f, 0.44f, 0.32f, 0.38f, 0.38f,
            0.44f, 0.32f, 0.35f, 0.42f, 0.44f, 0.32f, 0.38f, 0.38f, 0.44f, 0.32f, 0.35f, 0.42f,
            0.45f, 0.31f, 0.38f, 0.38f, 0.36f, 0.41f, 0.45f, 0.31f, 0.37f, 0.39f, 0.38f, 0.38f,
            0.38f, 0.38f};
    private static final float[] BAL_APP_SC_SP = repeatSpline(18, 0.3f, 0f, 0.2f, 1f);
}
