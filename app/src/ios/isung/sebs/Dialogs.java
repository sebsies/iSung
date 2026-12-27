// SPDX-License-Identifier: GPL-3.0-or-later

package ios.isung.sebs;

import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.TextView;

/**
 * The single entry point for the app's One UI 8.5 / 9 alert dialogs. Every builder carries
 * {@code R.style.Idroid_Dialog}, anchors near the bottom edge for one-handed reachability,
 * enables subtle cross-window background blur on API 31+, and styles title/body/buttons with
 * One UI Sans without overwriting caller-supplied {@code OnShowListener}s.
 */
final class Dialogs {
    private Dialogs() {
    }

    static AlertDialog.Builder builder(Context context) {
        return new OneUiAlertBuilder(context);
    }

    /** Colour the positive button for an action that deletes data or stops a running system. */
    static AlertDialog danger(AlertDialog dialog) {
        return tint(dialog, DialogInterface.BUTTON_POSITIVE, R.color.error);
    }

    /** Recolour one of the dialog's buttons, e.g. a neutral "clear" action. */
    static AlertDialog tint(AlertDialog dialog, int whichButton, int colorRes) {
        if (dialog == null) return null;
        Button button = dialog.getButton(whichButton);
        if (button != null) button.setTextColor(dialog.getContext().getColor(colorRes));
        return dialog;
    }

    /** Applies One UI 8.5 / 9 bottom-anchored placement, blur, and typography to any dialog window. */
    static void styleBottomWindow(Window w, Context c, int maxWidthDp) {
        if (w == null) return;
        int screenW = c.getResources().getDisplayMetrics().widthPixels;
        int width = Math.min(screenW - OneUi.dp(c, 20), OneUi.dp(c, maxWidthDp));
        WindowManager.LayoutParams lp = w.getAttributes();
        lp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        lp.y = OneUi.dp(c, 12);
        lp.width = width;
        lp.height = WindowManager.LayoutParams.WRAP_CONTENT;
        if (Build.VERSION.SDK_INT >= 31) {
            WindowManager wm = c.getSystemService(WindowManager.class);
            if (wm != null && wm.isCrossWindowBlurEnabled()) {
                lp.flags |= WindowManager.LayoutParams.FLAG_BLUR_BEHIND;
                lp.setBlurBehindRadius(OneUi.dp(c, 24));
            }
        }
        w.setAttributes(lp);
        w.setLayout(width, WindowManager.LayoutParams.WRAP_CONTENT);
    }

    private static void polishAlertViews(AlertDialog dialog) {
        Context c = dialog.getContext();
        Window w = dialog.getWindow();
        if (w == null) return;
        styleBottomWindow(w, c, 420);

        int titleId = c.getResources().getIdentifier("alertTitle", "id", "android");
        if (titleId != 0) {
            View titleView = dialog.findViewById(titleId);
            if (titleView instanceof TextView) {
                TextView tv = (TextView) titleView;
                tv.setTypeface(OneUi.font(600));
                tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
                tv.setLetterSpacing(0f);
            }
        }
        View msg = dialog.findViewById(android.R.id.message);
        if (msg instanceof TextView) {
            TextView tv = (TextView) msg;
            tv.setTypeface(OneUi.font(400));
            tv.setLetterSpacing(0f);
        }

        int rippleColor = OneUi.isDark(c) ? 0x24FFFFFF : 0x16000000;
        int radius = OneUi.dp(c, 22);
        int[] buttons = {
                DialogInterface.BUTTON_NEGATIVE,
                DialogInterface.BUTTON_NEUTRAL,
                DialogInterface.BUTTON_POSITIVE
        };
        for (int which : buttons) {
            Button b = dialog.getButton(which);
            if (b == null) continue;
            b.setAllCaps(false);
            b.setTypeface(OneUi.font(600));
            b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
            b.setLetterSpacing(0f);
            GradientDrawable mask = new GradientDrawable();
            mask.setColor(Color.WHITE);
            mask.setCornerRadius(radius);
            b.setBackground(new RippleDrawable(ColorStateList.valueOf(rippleColor), null, mask));
            OneUi.pressable(b, 0.96f);
        }
    }

    private static final class OneUiAlertBuilder extends AlertDialog.Builder {
        OneUiAlertBuilder(Context context) {
            super(context, R.style.Idroid_Dialog);
        }

        @Override
        public AlertDialog create() {
            final AlertDialog dialog = super.create();
            Window w = dialog.getWindow();
            if (w != null) {
                styleBottomWindow(w, dialog.getContext(), 420);
                w.getDecorView().addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                    @Override public void onViewAttachedToWindow(View v) {
                        polishAlertViews(dialog);
                    }
                    @Override public void onViewDetachedFromWindow(View v) { }
                });
            }
            return dialog;
        }
    }
}
