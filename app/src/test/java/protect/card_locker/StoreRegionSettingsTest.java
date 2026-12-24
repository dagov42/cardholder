package protect.card_locker;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import androidx.fragment.app.Fragment;
import androidx.preference.ListPreference;
import androidx.preference.PreferenceManager;
import androidx.test.core.app.ApplicationProvider;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import protect.card_locker.preferences.SettingsActivity;

@RunWith(RobolectricTestRunner.class)
public class StoreRegionSettingsTest {

    @Test
    public void storeRegionPreferenceListsCountriesWithoutAirlinePseudoRegion() {
        Context context = ApplicationProvider.getApplicationContext();
        PreferenceManager.getDefaultSharedPreferences(context).edit()
                .putString(context.getString(R.string.settings_key_store_region), "RU").commit();

        SettingsActivity activity = Robolectric.buildActivity(SettingsActivity.class).setup().get();
        ListPreference pref = null;
        for (Fragment f : activity.getSupportFragmentManager().getFragments()) {
            if (f instanceof SettingsActivity.SettingsFragment) {
                pref = ((SettingsActivity.SettingsFragment) f)
                        .findPreference(context.getString(R.string.settings_key_store_region));
            }
        }
        assertNotNull(pref);
        List<CharSequence> values = Arrays.asList(pref.getEntryValues());
        assertTrue(values.contains("RU"));
        assertEquals(false, values.contains("AIRLINE"));
        for (CharSequence v : values) {
            assertEquals(2, v.length());
        }
        assertEquals("RU", pref.getValue());
        assertNotNull(pref.getSummary());
        assertTrue(pref.getSummary().toString().contains("RU"));
    }
}
