package protect.card_locker.ui;

import android.app.Dialog;
import android.content.Context;
import android.os.Build;
import android.view.Window;
import android.view.WindowManager;

import androidx.annotation.RequiresApi;

import java.util.function.Consumer;

/**
 * Platform cross-window blur for dialogs, adapted from material-3-frosted WindowBlur (MIT).
 * Dialog backgrounds stay solid M3 surface colors, so the non-blurred fallback is always legible.
 */
public final class FrostedWindowBlur {
    private static final int BACKGROUND_BLUR_RADIUS_PX = 80;
    private static final int BLUR_BEHIND_RADIUS_PX = 20;
    private static final int MAX_BLUR_RADIUS_PX = 150;

    private FrostedWindowBlur() {
    }

    public static void applyAndShow(Dialog dialog) {
        applyBlur(dialog);
        dialog.show();
    }

    public static void applyBlur(final Dialog dialog) {
        final Window window = dialog.getWindow();
        if (window == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            return;
        }

        final Context context = window.getContext();
        final WindowManager windowManager =
                (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
        if (windowManager == null) {
            return;
        }

        final Consumer<Boolean> listener = enabled -> applyWindowState(window, enabled);
        windowManager.addCrossWindowBlurEnabledListener(listener);
        applyWindowState(window, windowManager.isCrossWindowBlurEnabled());

        dialog.setOnDismissListener(d -> {
            windowManager.removeCrossWindowBlurEnabledListener(listener);
            window.setBackgroundBlurRadius(0);
            window.clearFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND);
            WindowManager.LayoutParams lp = withBlurBehind(window.getAttributes(), 0);
            window.setAttributes(lp);
        });
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private static void applyWindowState(Window window, boolean blursEnabled) {
        window.setBackgroundBlurRadius(blursEnabled ? BACKGROUND_BLUR_RADIUS_PX : 0);
        if (blursEnabled) {
            window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND);
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND);
        }
        WindowManager.LayoutParams lp = withBlurBehind(
                window.getAttributes(), blursEnabled ? BLUR_BEHIND_RADIUS_PX : 0);
        window.setAttributes(lp);
        window.setDimAmount(blursEnabled ? 0.14f : 0.4f);
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private static WindowManager.LayoutParams withBlurBehind(WindowManager.LayoutParams lp, int radius) {
        lp.setBlurBehindRadius(Math.min(radius, MAX_BLUR_RADIUS_PX));
        return lp;
    }
}
