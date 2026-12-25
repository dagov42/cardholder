package protect.card_locker;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AutoCompleteTextView;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.preference.PreferenceManager;
import androidx.test.core.app.ApplicationProvider;

import com.google.zxing.BarcodeFormat;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.android.controller.ActivityController;

import protect.card_locker.company.CompanySuggestionAdapter;
import protect.card_locker.company.StocardCompany;
import protect.card_locker.company.StocardCompanyCatalog;

@RunWith(RobolectricTestRunner.class)
public class CardNameSuggestionTest {

    private static void setRegionRu(Context context) {
        PreferenceManager.getDefaultSharedPreferences(context).edit()
                .putString(context.getString(R.string.settings_key_store_region), "RU")
                .commit();
    }

    private static void pumpUntil(Predicate condition) throws Exception {
        long deadline = System.currentTimeMillis() + 6000;
        while (System.currentTimeMillis() < deadline) {
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            if (condition.check()) {
                return;
            }
            Thread.sleep(40);
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle();
    }

    private interface Predicate {
        boolean check();
    }

    @Test
    public void adapterFiltersByRegionAndRendersLogoAndName() throws Exception {
        Context appContext = ApplicationProvider.getApplicationContext();
        setRegionRu(appContext);
        TestHelpers.getEmptyDb(appContext);
        try (ActivityController<LoyaltyCardEditActivity> controller =
                     Robolectric.buildActivity(LoyaltyCardEditActivity.class).create().start().resume().visible()) {
            Context context = controller.get();
            CompanySuggestionAdapter adapter = new CompanySuggestionAdapter(context);
            adapter.getFilter().filter("пят");
            pumpUntil(() -> adapter.getCount() > 0);

            assertTrue(adapter.getCount() > 0 && adapter.getCount() <= CompanySuggestionAdapter.MAX_SUGGESTIONS);
            boolean hasLogo = false;
            for (int i = 0; i < adapter.getCount(); i++) {
                StocardCompany c = adapter.getItem(i);
                assertNotNull(c);
                assertTrue(c.inRegion("RU"));
                if (c.logo != null) hasLogo = true;
            }
            assertTrue(hasLogo);

            ViewGroup parent = new FrameLayout(context);
            View row = adapter.getView(0, null, parent);
            TextView name = row.findViewById(R.id.suggestionName);
            assertNotNull(name);
            assertFalse(name.getText().toString().isEmpty());
        }
    }

    @Test
    public void explicitSuggestionSelectionAppliesCatalogAndManualEditSwitchesToCustom() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        setRegionRu(context);
        TestHelpers.getEmptyDb(context);

        try (ActivityController<LoyaltyCardEditActivity> controller =
                     Robolectric.buildActivity(LoyaltyCardEditActivity.class).create().start().resume().visible()) {
            LoyaltyCardEditActivity activity = controller.get();
            pumpUntil(() -> true);

            AutoCompleteTextView store = activity.findViewById(R.id.storeNameEdit);
            assertNotNull(store.getOnItemClickListener());

            store.setText("пятёрочка");
            pumpUntil(() -> ((CompanySuggestionAdapter) store.getAdapter()).getCount() > 0);

            CompanySuggestionAdapter adapter = (CompanySuggestionAdapter) store.getAdapter();
            int position = -1;
            for (int i = 0; i < adapter.getCount(); i++) {
                if ("Пятёрочка".equals(adapter.getItem(i).name)) {
                    position = i;
                    break;
                }
            }
            assertTrue(position >= 0);
            store.getOnItemClickListener().onItemClick(null, store, position, adapter.getItemId(position));
            Shadows.shadowOf(Looper.getMainLooper()).idle();

            assertEquals("Пятёрочка", store.getText().toString());
            assertEquals("Пятёрочка", activity.viewModel.getLoyaltyCard().store);
            assertEquals("Пятёрочка", activity.viewModel.getExplicitCompanyName());
            assertNotNull(activity.viewModel.getExplicitCompanyId());
            assertEquals(BarcodeFormat.EAN_13, activity.viewModel.getLoyaltyCard().barcodeType.format());
            assertNotNull(activity.viewModel.getLoyaltyCard().getImageThumbnail(context));
            assertTrue(activity.viewModel.getCompanyMinLength() > 0);
            assertEquals(StocardCompanyCatalog.categoryForCompanyId(context, "796"), activity.viewModel.getCategoryLabel());
            assertFalse(store.isPopupShowing());

            store.setText("Пятёрочка у дома");
            Shadows.shadowOf(Looper.getMainLooper()).idle();

            assertNull(activity.viewModel.getExplicitCompanyName());
            assertNull(activity.viewModel.getExplicitCompanyId());
            assertEquals("Пятёрочка у дома", activity.viewModel.getLoyaltyCard().store);
            assertEquals(-1, activity.viewModel.getCompanyMinLength());
            assertEquals(-1, activity.viewModel.getCompanyMaxLength());
            assertFalse(activity.viewModel.getCompanyNumericOnly());
            assertNull(activity.viewModel.getLoyaltyCard().getImageThumbnail(context));
        }
    }

    @Test
    public void typingExactCatalogNameWithoutPickStaysNewCustomCard() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        setRegionRu(context);
        TestHelpers.getEmptyDb(context);

        try (ActivityController<LoyaltyCardEditActivity> controller =
                     Robolectric.buildActivity(LoyaltyCardEditActivity.class).create().start().resume().visible()) {
            LoyaltyCardEditActivity activity = controller.get();
            pumpUntil(() -> true);
            AutoCompleteTextView store = activity.findViewById(R.id.storeNameEdit);

            store.setText("Пятёрочка");
            Shadows.shadowOf(Looper.getMainLooper()).idle();

            assertNull(activity.viewModel.getExplicitCompanyName());
            assertEquals("Пятёрочка", activity.viewModel.getLoyaltyCard().store);
            assertEquals(-1, activity.viewModel.getCompanyMinLength());
            assertNull(activity.viewModel.getLoyaltyCard().getImageThumbnail(context));
            assertNotNull(activity.viewModel.getLoyaltyCard().headerColor);
        }
    }
}
