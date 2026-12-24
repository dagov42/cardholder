package protect.card_locker.company;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.content.Context;
import android.content.Intent;
import android.os.Looper;
import android.widget.EditText;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.LooperMode;

import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.function.BooleanSupplier;

import protect.card_locker.LoyaltyCardEditActivity;
import protect.card_locker.R;
import protect.card_locker.TestHelpers;

@RunWith(RobolectricTestRunner.class)
@LooperMode(LooperMode.Mode.PAUSED)
public class CompanyPickerActivityTest {
    private Locale previousLocale;

    @After
    public void tearDown() {
        if (previousLocale != null) {
            Locale.setDefault(previousLocale);
        }
    }

    @Test
    public void pickerSearchesByNameAndReturnsCompany() throws Exception {
        previousLocale = Locale.getDefault();
        Locale.setDefault(new Locale("ru", "RU"));

        try (ActivityController<CompanyPickerActivity> controller =
                     Robolectric.buildActivity(CompanyPickerActivity.class).setup()) {
            CompanyPickerActivity activity = controller.get();
            RecyclerView recyclerView = activity.findViewById(R.id.companiesRecyclerView);

            awaitCondition(() -> {
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(150));
                return recyclerView.getAdapter() != null && recyclerView.getAdapter().getItemCount() > 500;
            }, 20000);

            assertEquals("Country spinner for stores must be removed", 0, countSpinners(activity.getWindow().getDecorView()));
            assertTrue("Catalog is restricted to selected region, not all countries", recyclerView.getAdapter().getItemCount() < 5000);

            EditText searchInput = activity.findViewById(R.id.searchInput);
            // Lidl is not a RU-region store, so it must NOT be selectable in RU region
            searchInput.setText("Lidl");
            awaitCondition(() -> {
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200));
                return recyclerView.getAdapter().getItemCount() == 0;
            }, 10000);
            searchInput.setText("пятерочка");

            awaitCondition(() -> {
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200));
                int count = recyclerView.getAdapter().getItemCount();
                return count > 0 && count < 20 && "Пятёрочка".contentEquals(firstRowTitle(recyclerView));
            }, 10000);

            RecyclerView.Adapter rawAdapter = recyclerView.getAdapter();
            RecyclerView.ViewHolder holder = rawAdapter.onCreateViewHolder(recyclerView, 0);
            rawAdapter.onBindViewHolder(holder, 0);
            TextView nameView = holder.itemView.findViewById(R.id.companyName);
            assertEquals("Пятёрочка", nameView.getText().toString());

            holder.itemView.performClick();

            assertTrue(activity.isFinishing());
            assertEquals(CompanyPickerActivity.RESULT_OK, shadowOf(activity).getResultCode());
            Intent result = shadowOf(activity).getResultIntent();
            assertNotNull(result);
            assertEquals("Пятёрочка", result.getStringExtra(CompanyPickerActivity.EXTRA_COMPANY_NAME));
            assertEquals("EAN_13", result.getStringExtra(CompanyPickerActivity.EXTRA_BARCODE_FORMAT));
            assertEquals("NUMERIC", result.getStringExtra(CompanyPickerActivity.EXTRA_KEYBOARD_TYPE));
            assertNotNull(result.getStringExtra(CompanyPickerActivity.EXTRA_LOGO));
        }
    }

    @Test
    public void editCardScreenOpensCompanyPicker() throws Exception {
        previousLocale = Locale.getDefault();
        try (ActivityController<LoyaltyCardEditActivity> controller =
                     Robolectric.buildActivity(LoyaltyCardEditActivity.class).create().start().resume().visible()) {
            LoyaltyCardEditActivity activity = controller.get();
            android.view.View button = activity.findViewById(R.id.chooseCompanyButton);
            assertNotNull(button);
            assertTrue("Button must be laid out with non-zero size", button.getWidth() > 0 && button.getHeight() > 0);
            assertTrue(button.performClick());

            Intent next = shadowOf(activity).getNextStartedActivity();
            assertNotNull(next);
            assertEquals(CompanyPickerActivity.class.getName(), next.getComponent().getClassName());
        }
    }

    private static CharSequence firstRowTitle(RecyclerView recyclerView) {
        @SuppressWarnings("rawtypes")
        RecyclerView.Adapter raw = recyclerView.getAdapter();
        RecyclerView.ViewHolder h = raw.onCreateViewHolder(recyclerView, 0);
        raw.onBindViewHolder(h, 0);
        return ((TextView) h.itemView.findViewById(R.id.companyName)).getText();
    }

    private static int countSpinners(android.view.View view) {
        if (view instanceof android.widget.Spinner) {
            return 1;
        }
        int count = 0;
        if (view instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                count += countSpinners(group.getChildAt(i));
            }
        }
        return count;
    }

    private static void awaitCondition(BooleanSupplier condition, long timeoutMs) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50));
            if (condition.getAsBoolean()) {
                return;
            }
            Thread.sleep(20);
        }
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200));
        assertTrue("Condition not met within timeout", condition.getAsBoolean());
    }


    @Test
    public void regionSettingHidesSevenElevenAndUpdatesOnResume() throws Exception {
        previousLocale = Locale.getDefault();
        Locale.setDefault(new Locale("ru", "RU"));
        Context context = ApplicationProvider.getApplicationContext();
        TestHelpers.getEmptyDb(context);
        androidx.preference.PreferenceManager.getDefaultSharedPreferences(context)
                .edit().putString(context.getString(R.string.settings_key_store_region), "RU").commit();

        try (ActivityController<CompanyPickerActivity> controller =
                     Robolectric.buildActivity(CompanyPickerActivity.class).setup()) {
            CompanyPickerActivity activity = controller.get();
            RecyclerView recyclerView = activity.findViewById(R.id.companiesRecyclerView);
            EditText searchInput = activity.findViewById(R.id.searchInput);

            awaitCondition(() -> recyclerView.getAdapter().getItemCount() > 500, 20000);

            searchInput.setText("Eleven");
            awaitCondition(() -> {
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200));
                return recyclerView.getAdapter().getItemCount() == 0;
            }, 15000);

            controller.pause();
            androidx.preference.PreferenceManager.getDefaultSharedPreferences(context)
                    .edit().putString(context.getString(R.string.settings_key_store_region), "US").commit();
            controller.resume();

            searchInput.setText("Seven Eleven");
            awaitCondition(() -> {
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200));
                return recyclerView.getAdapter().getItemCount() > 0;
            }, 10000);
        }
    }

    @Test
    public void filterPrioritizesRussianNames() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        TestHelpers.getEmptyDb(context);
        List<StocardCompany> all = StocardCompanyCatalog.get(context);
        List<StocardCompany> filtered = StocardCompanyCatalog.filter(all, "пятерочка", StocardCompanyCatalog.REGION_ALL, "RU");
        org.junit.Assert.assertFalse(filtered.isEmpty());
        org.junit.Assert.assertTrue(filtered.get(0).name.contains("Пят"));
        assertEquals("Пятёрочка", filtered.get(0).name);
    }

    @Test
    public void catalogContainsModernRussianBrandsAndNormalizedSearch() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        TestHelpers.getEmptyDb(context);
        List<StocardCompany> all = StocardCompanyCatalog.get(context);

        List<StocardCompany> goldApple = StocardCompanyCatalog.filter(all, "Золотое яблоко", "RU", "RU");
        org.junit.Assert.assertFalse(goldApple.isEmpty());
        assertEquals("Золотое Яблоко", goldApple.get(0).name);

        List<StocardCompany> goldAppleLatin = StocardCompanyCatalog.filter(all, "Gold Apple", "RU", "RU");
        org.junit.Assert.assertFalse(goldAppleLatin.isEmpty());
        assertEquals("Золотое Яблоко", goldAppleLatin.get(0).name);

        org.junit.Assert.assertFalse(StocardCompanyCatalog.filter(all, "OZON", "RU", "RU").isEmpty());
        org.junit.Assert.assertFalse(StocardCompanyCatalog.filter(all, "X5", "RU", "RU").isEmpty());

        assertEquals("дочки сыночки", StocardCompanyCatalog.normalizeSearch("Дочки-Сыночки"));
        org.junit.Assert.assertFalse(StocardCompanyCatalog.filter(all, "Дочки-Сыночки", "RU", "RU").isEmpty());
        assertEquals("лэтуаль", StocardCompanyCatalog.normalizeSearch("Л'Этуаль"));
        org.junit.Assert.assertFalse(StocardCompanyCatalog.filter(all, "Л'Этуаль", "RU", "RU").isEmpty());
        org.junit.Assert.assertFalse(StocardCompanyCatalog.filter(all, "Лэтуаль", "RU", "RU").isEmpty());
    }
}
