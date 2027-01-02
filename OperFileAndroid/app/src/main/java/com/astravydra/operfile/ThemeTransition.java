package com.astravydra.operfile;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.widget.ImageView;

/**
 * Mengganti tema membuat Activity dibuat ulang. Gambar tampilan lama disimpan,
 * ditaruh di atas tampilan baru, lalu dipudarkan selama 0,5 detik.
 */
final class ThemeTransition {
    private static Bitmap oldTheme;

    private ThemeTransition() {
    }

    static void capture(Activity activity) {
        View screen = activity.getWindow().getDecorView();
        oldTheme = Bitmap.createBitmap(screen.getWidth(), screen.getHeight(), Bitmap.Config.ARGB_8888);
        screen.draw(new Canvas(oldTheme));
    }

    static void play(Activity activity) {
        if (oldTheme == null) return;
        ViewGroup screen = (ViewGroup) activity.getWindow().getDecorView();
        ImageView overlay = new ImageView(activity);
        overlay.setImageBitmap(oldTheme);
        overlay.setScaleType(ImageView.ScaleType.FIT_XY);
        oldTheme = null;
        screen.addView(overlay, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        overlay.animate()
                .alpha(0f)
                .setDuration(200)
                .setInterpolator(new AccelerateDecelerateInterpolator())
                .withEndAction(() -> screen.removeView(overlay));
    }
}

