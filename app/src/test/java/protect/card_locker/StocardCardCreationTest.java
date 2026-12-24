package protect.card_locker;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.widget.EditText;

import androidx.test.core.app.ApplicationProvider;

import com.google.zxing.BarcodeFormat;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;

import java.lang.reflect.Method;

import protect.card_locker.company.CompanyPickerActivity;
import protect.card_locker.company.StocardCompany;
import protect.card_locker.company.StocardCompanyCatalog;

@RunWith(RobolectricTestRunner.class)
public class StocardCardCreationTest {

    @Test
    public void companySelectionPrefillsAndSavesCardWithLogoAndBarcode() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        TestHelpers.getEmptyDb(context);
        StocardCompany company = StocardCompanyCatalog.findById(context, "796");
        assertNotNull(company);

        try (ActivityController<LoyaltyCardEditActivity> controller =
                     Robolectric.buildActivity(LoyaltyCardEditActivity.class).create().start().resume().visible()) {
            LoyaltyCardEditActivity activity = controller.get();

            Intent selection = new Intent();
            selection.putExtra(CompanyPickerActivity.EXTRA_COMPANY_ID, company.id);
            selection.putExtra(CompanyPickerActivity.EXTRA_COMPANY_NAME, company.name);
            selection.putExtra(CompanyPickerActivity.EXTRA_BARCODE_FORMAT, company.barcodeFormat);
            selection.putExtra(CompanyPickerActivity.EXTRA_KEYBOARD_TYPE, company.keyboardType);
            selection.putExtra(CompanyPickerActivity.EXTRA_CONTENT_TYPE, "NUMERIC");
            selection.putExtra(CompanyPickerActivity.EXTRA_MIN_LENGTH, 13);
            selection.putExtra(CompanyPickerActivity.EXTRA_MAX_LENGTH, 13);
            selection.putExtra(CompanyPickerActivity.EXTRA_LOGO, company.logo);
            selection.putExtra(CompanyPickerActivity.EXTRA_COLOR, 0xFFE4002B);

            Method applyMethod = LoyaltyCardEditActivity.class.getDeclaredMethod("applyCompanySelection", Intent.class);
            applyMethod.setAccessible(true);
            applyMethod.invoke(activity, selection);

            assertEquals("Пятёрочка", activity.viewModel.getLoyaltyCard().store);
            assertEquals(BarcodeFormat.EAN_13, activity.viewModel.getLoyaltyCard().barcodeType.format());
            assertEquals(Integer.valueOf(0xFFE4002B), activity.viewModel.getLoyaltyCard().headerColor);
            assertNotNull(activity.viewModel.getLoyaltyCard().getImageThumbnail(context));
            assertEquals(13, activity.viewModel.getCompanyMinLength());
            assertEquals(13, activity.viewModel.getCompanyMaxLength());

            EditText cardIdView = activity.findViewById(R.id.cardIdView);
            cardIdView.setText("4601234567890");

            assertTrue(activity.findViewById(R.id.fabSave).performClick());

            SQLiteDatabase db = new DBHelper(context).getReadableDatabase();
            try (Cursor cursor = db.rawQuery(
                    "SELECT _id, store, cardid, barcodetype FROM " + DBHelper.LoyaltyCardDbIds.TABLE
                            + " WHERE " + DBHelper.LoyaltyCardDbIds.STORE + " = ?",
                    new String[]{"Пятёрочка"})) {
                assertEquals(1, cursor.getCount());
                cursor.moveToFirst();
                assertEquals("Пятёрочка", cursor.getString(cursor.getColumnIndexOrThrow(DBHelper.LoyaltyCardDbIds.STORE)));
                assertEquals("4601234567890", cursor.getString(cursor.getColumnIndexOrThrow(DBHelper.LoyaltyCardDbIds.CARD_ID)));
                assertEquals("EAN_13", cursor.getString(cursor.getColumnIndexOrThrow(DBHelper.LoyaltyCardDbIds.BARCODE_TYPE)));
                int id = cursor.getInt(0);
                assertTrue(Utils.retrieveCardImageAsFile(context, Utils.getCardImageFileName(id, ImageLocationType.icon)).length() > 0);
            }
        } finally {
            TestHelpers.getEmptyDb(context);
        }
    }
}
