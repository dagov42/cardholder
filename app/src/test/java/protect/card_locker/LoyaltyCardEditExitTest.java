package protect.card_locker;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.content.Intent;
import android.widget.EditText;

import androidx.test.core.app.ApplicationProvider;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;

@RunWith(RobolectricTestRunner.class)
public class LoyaltyCardEditExitTest {

    private static Intent newCardIntent() {
        return new Intent(ApplicationProvider.getApplicationContext(), LoyaltyCardEditActivity.class);
    }

    @Test
    public void untouchedNewCardClosesImmediatelyWithoutDialogOnBack() {
        LoyaltyCardEditActivity activity = Robolectric.buildActivity(LoyaltyCardEditActivity.class, newCardIntent()).setup().get();
        activity.getOnBackPressedDispatcher().onBackPressed();
        assertTrue(activity.isFinishing());
        assertNull(activity.confirmExitDialog);

        LoyaltyCardEditActivity second = Robolectric.buildActivity(LoyaltyCardEditActivity.class, newCardIntent()).setup().get();
        shadowOf(second).clickMenuItem(android.R.id.home);
        assertTrue(second.isFinishing());
        assertNull(second.confirmExitDialog);
    }

    @Test
    public void programmaticHasChangedFlagAloneStillDoesNotPromptOnUntouchedNewCard() {
        LoyaltyCardEditActivity activity = Robolectric.buildActivity(LoyaltyCardEditActivity.class, newCardIntent()).setup().get();
        activity.viewModel.setHasChanged(true);
        activity.getOnBackPressedDispatcher().onBackPressed();
        assertTrue(activity.isFinishing());
        assertNull(activity.confirmExitDialog);
    }

    @Test
    public void filledNewCardStillAsksBeforeDiscarding() {
        LoyaltyCardEditActivity activity = Robolectric.buildActivity(LoyaltyCardEditActivity.class, newCardIntent()).setup().get();
        EditText store = activity.findViewById(R.id.storeNameEdit);
        store.setText("Пятёрочка");
        activity.getOnBackPressedDispatcher().onBackPressed();
        assertFalse(activity.isFinishing());
        assertNotNullDialog(activity);
    }

    private static void assertNotNullDialog(LoyaltyCardEditActivity activity) {
        assertTrue(activity.confirmExitDialog != null && activity.confirmExitDialog.isShowing());
    }
}
