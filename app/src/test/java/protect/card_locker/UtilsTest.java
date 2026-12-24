package protect.card_locker;

import static org.junit.Assert.assertFalse;

import android.content.res.TypedArray;
import android.graphics.Bitmap;
import android.graphics.Color;

import androidx.test.core.app.ActivityScenario;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import protect.card_locker.shared.ForegroundColorHelper;


@RunWith(RobolectricTestRunner.class)
public class UtilsTest {
    /**
     * Ensure all the default card colours (used when a user has not chosen a card colour) use white foreground text
     */
    @Test
    public void allDefaultCardColoursHaveWhiteForegroundTest() {
        try(ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
            scenario.onActivity(activity -> {
                TypedArray colors = activity.getApplicationContext().getResources().obtainTypedArray(R.array.letter_tile_colors);

                for (int i = 0; i < colors.length(); i++) {
                    // Grab white as fallback so that if the retrieval somehow fails the test is guaranteed to fail because a white background will have black foreground
                    int color = colors.getColor(i, Color.WHITE);
                    assertFalse(ForegroundColorHelper.Companion.needsDarkForeground(color));
                }
            });
        }
    }

    @Test
    public void logoBackgroundColorMatchesOpaqueLogoBackground() {
        Bitmap narrowRedLogo = Bitmap.createBitmap(266, 60, Bitmap.Config.ARGB_8888);
        narrowRedLogo.eraseColor(Color.rgb(255, 3, 7));
        for (int x = 20; x < 246; x++) {
            narrowRedLogo.setPixel(x, 30, Color.WHITE);
        }

        Integer sampled = Utils.getLogoBackgroundColor(narrowRedLogo);
        org.junit.Assert.assertEquals(Integer.valueOf(Color.rgb(255, 3, 7)), sampled);

        Bitmap whiteLogo = Bitmap.createBitmap(120, 120, Bitmap.Config.ARGB_8888);
        whiteLogo.eraseColor(Color.WHITE);
        whiteLogo.setPixel(60, 60, Color.BLACK);
        org.junit.Assert.assertEquals(Integer.valueOf(Color.WHITE), Utils.getLogoBackgroundColor(whiteLogo));
    }

    @Test
    public void logoBackgroundColorNullForTransparentLogos() {
        Bitmap transparentLogo = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888);
        transparentLogo.setPixel(50, 50, Color.WHITE);
        org.junit.Assert.assertNull(Utils.getLogoBackgroundColor(transparentLogo));

        android.widget.ImageView iv = new android.widget.ImageView(
                androidx.test.core.app.ApplicationProvider.getApplicationContext());
        Utils.applyIconBackgroundColor(iv, transparentLogo, Color.WHITE);
        org.junit.Assert.assertEquals(Color.BLACK, ((android.graphics.drawable.ColorDrawable) iv.getBackground()).getColor());
    }
}
