package protect.card_locker;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.Intent;
import android.database.sqlite.SQLiteDatabase;
import android.widget.AutoCompleteTextView;
import android.widget.EditText;

import androidx.test.core.app.ApplicationProvider;

import com.google.zxing.BarcodeFormat;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;

import protect.card_locker.company.StoreCategory;
import protect.card_locker.company.StocardCompany;
import protect.card_locker.company.StocardCompanyCatalog;

@RunWith(RobolectricTestRunner.class)
public class StoreCategoryTest {

    @Test
    public void catalogCompaniesHaveMappedCategoriesAndKnownBrandsCorrect() {
        Context context = ApplicationProvider.getApplicationContext();
        TestHelpers.getEmptyDb(context);

        for (StocardCompany c : StocardCompanyCatalog.get(context)) {
            assertNotNull(c.category);
            assertTrue("Unknown category " + c.category, StoreCategory.isCategory(c.category));
        }

        StocardCompany pyaterochka = findByName("Пятёрочка");
        assertNotNull(pyaterochka);
        assertEquals("Супермаркеты", pyaterochka.category);

        StocardCompany magnitCosmetic = findByName("Магнит Косметик");
        assertNotNull(magnitCosmetic);
        assertEquals("Красота и косметика", magnitCosmetic.category);

        assertEquals("Супермаркеты", StoreCategory.inferForStoreName(context, "пятерочка"));
        assertEquals("Аптеки и здоровье", StoreCategory.inferForStoreName(context, "Аптека на углу"));
        assertEquals("Аптеки и здоровье", StoreCategory.inferForStoreName(context, "Аптека Ригла №5"));
        assertEquals("Красота и косметика", StoreCategory.inferForStoreName(context, "Азбука Красоты"));
        assertEquals(StoreCategory.OTHER, StoreCategory.inferForStoreName(context, "НеизвестнаяМелкаяЛавкаХхх123"));
    }

    @Test
    public void existingCardsAreAutoCategorizedByStoreName() {
        Context context = ApplicationProvider.getApplicationContext();
        TestHelpers.getEmptyDb(context);
        SQLiteDatabase db = new DBHelper(context).getWritableDatabase();

        int c1 = (int) DBHelper.insertLoyaltyCard(db, "Пятёрочка", "", null, null, new BigDecimal("0"), null, "111", null, CatimaBarcode.fromBarcode(BarcodeFormat.EAN_13), StandardCharsets.ISO_8859_1, android.graphics.Color.BLACK, 0, null, 0);
        int c2 = (int) DBHelper.insertLoyaltyCard(db, "Ригла", "", null, null, new BigDecimal("0"), null, "222", null, CatimaBarcode.fromBarcode(BarcodeFormat.EAN_13), StandardCharsets.ISO_8859_1, android.graphics.Color.BLACK, 0, null, 0);

        assertEquals(null, StoreCategory.categoryForCard(db, c1));
        StoreCategory.migrateExistingCards(context, db, true);

        assertEquals("Супермаркеты", StoreCategory.categoryForCard(db, c1));
        assertEquals("Аптеки и здоровье", StoreCategory.categoryForCard(db, c2));
        db.close();
    }

    @Test
    public void editorAutoAssignsCategoryByStoreAndAllowsDropdownOverride() {
        Intent intent = new Intent(ApplicationProvider.getApplicationContext(), LoyaltyCardEditActivity.class);
        LoyaltyCardEditActivity activity = Robolectric.buildActivity(LoyaltyCardEditActivity.class, intent).setup().get();

        EditText storeEdit = activity.findViewById(R.id.storeNameEdit);
        storeEdit.setText("Аптека Ригла");
        AutoCompleteTextView categoryField = activity.findViewById(R.id.categoryField);
        assertEquals("Аптеки и здоровье", categoryField.getText().toString());

        // User picks override from dropdown: should stick even if store changes later
        int idx = StoreCategory.LABELS.indexOf("Одежда и обувь");
        categoryField.getOnItemClickListener().onItemClick(null, categoryField, idx, 0);
        assertEquals("Одежда и обувь", categoryField.getText().toString());

        storeEdit.setText("Аптека Вита");
        assertEquals("Одежда и обувь", categoryField.getText().toString());

        activity.findViewById(R.id.cardIdView).performClick();
        ((EditText) activity.findViewById(R.id.cardIdView)).setText("123456");
        activity.findViewById(R.id.fabSave).performClick();

        SQLiteDatabase checkDb = new DBHelper(activity).getWritableDatabase();
        String savedCategory = null;
        try (android.database.Cursor c = DBHelper.getLoyaltyCardCursor(checkDb)) {
            while (c.moveToNext()) {
                LoyaltyCard card = LoyaltyCard.fromCursor(activity, c);
                if ("123456".equals(card.cardId) && "Аптека Вита".equals(card.store)) {
                    savedCategory = StoreCategory.categoryForCard(checkDb, card.id);
                }
            }
        }
        assertEquals("Одежда и обувь", savedCategory);
        checkDb.close();
    }

    private static StocardCompany findByName(String target) {
        for (StocardCompany c : StocardCompanyCatalog.get(ApplicationProvider.getApplicationContext())) {
            if (target.equals(c.name.trim())) {
                return c;
            }
        }
        return null;
    }
}
