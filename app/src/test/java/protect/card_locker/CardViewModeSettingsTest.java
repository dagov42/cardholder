package protect.card_locker;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import androidx.fragment.app.Fragment;
import androidx.preference.ListPreference;
import androidx.preference.Preference;
import androidx.preference.PreferenceManager;
import androidx.test.core.app.ApplicationProvider;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;

import protect.card_locker.preferences.Settings;
import protect.card_locker.preferences.SettingsActivity;

@RunWith(RobolectricTestRunner.class)
public class CardViewModeSettingsTest {

    private static SettingsActivity launchSettings() {
        return Robolectric.buildActivity(SettingsActivity.class).setup().get();
    }

    private static Preference findPref(SettingsActivity activity, String key) {
        for (Fragment f : activity.getSupportFragmentManager().getFragments()) {
            if (f instanceof SettingsActivity.SettingsFragment) {
                return ((SettingsActivity.SettingsFragment) f).findPreference(key);
            }
        }
        return null;
    }

    @Test
    public void defaultCardViewModeIsGrid() {
        Context context = ApplicationProvider.getApplicationContext();
        assertEquals(Settings.CARD_VIEW_GRID, new Settings(context).getCardViewMode());

        ListPreference pref = (ListPreference) findPref(launchSettings(), context.getString(R.string.settings_key_card_view_mode));
        assertNotNull(pref);
        assertEquals(2, pref.getEntryValues().length);
        assertEquals("grid", pref.getEntryValues()[0]);
        assertEquals("stack", pref.getEntryValues()[1]);
    }

    @Test
    public void stackModeHidesColumnCountPreferencesAndApplies() {
        Context context = ApplicationProvider.getApplicationContext();
        String key = context.getString(R.string.settings_key_card_view_mode);

        PreferenceManager.getDefaultSharedPreferences(context).edit().putString(key, "stack").commit();
        assertEquals(Settings.CARD_VIEW_STACK, new Settings(context).getCardViewMode());
        SettingsActivity stackSettings = launchSettings();
        assertFalse(findPref(stackSettings, context.getString(R.string.setting_key_column_count_portrait)).isVisible());
        assertFalse(findPref(stackSettings, context.getString(R.string.setting_key_column_count_landscape)).isVisible());
        assertFalse(findPref(stackSettings, context.getString(R.string.settings_key_category_cards_overview)).isVisible());

        PreferenceManager.getDefaultSharedPreferences(context).edit().putString(key, "grid").commit();
        assertEquals(Settings.CARD_VIEW_GRID, new Settings(context).getCardViewMode());
        SettingsActivity gridSettings = launchSettings();
        assertTrue(findPref(gridSettings, context.getString(R.string.setting_key_column_count_portrait)).isVisible());
        assertTrue(findPref(gridSettings, context.getString(R.string.setting_key_column_count_landscape)).isVisible());
        assertTrue(findPref(gridSettings, context.getString(R.string.settings_key_category_cards_overview)).isVisible());

        PreferenceManager.getDefaultSharedPreferences(context).edit().remove(key).commit();
    }
}
