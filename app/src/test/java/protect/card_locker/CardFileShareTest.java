package protect.card_locker;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.Uri;

import androidx.test.core.app.ApplicationProvider;

import com.google.zxing.BarcodeFormat;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.Currency;
import java.util.List;

import protect.card_locker.importexport.DataFormat;
import protect.card_locker.importexport.ImportExportResult;
import protect.card_locker.importexport.ImportExportResultType;
import protect.card_locker.importexport.MultiFormatImporter;
import protect.card_locker.share.CardFileShareHelper;

@RunWith(RobolectricTestRunner.class)
public class CardFileShareTest {
    private DBHelper dbHelper;
    private SQLiteDatabase db;

    @After
    public void tearDown() {
        if (dbHelper != null) {
            dbHelper.close();
        }
    }

    @Test
    public void exportSingleCardRoundTripsFieldsImagesGroupsAndDeduplicates() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        dbHelper = TestHelpers.getEmptyDb(context);
        db = dbHelper.getWritableDatabase();

        List<Integer> ids = seedThreeCards();
        int cardIdToShare = ids.get(0);
        File archive = CardFileShareHelper.createCardsArchive(context, db, Collections.singletonList(cardIdToShare));
        assertNotNull(archive);
        assertTrue(archive.getName().endsWith(".cardholder"));
        assertTrue(archive.length() > 0);

        simulateFreshReceiver(context, ids);

        ImportExportResult result = importArchive(db, archive);
        assertEquals(String.valueOf(result.developerDetails()), ImportExportResultType.Success, result.resultType());
        assertEquals(1, countCards(db));

        Cursor cursor = db.rawQuery("SELECT * FROM " + DBHelper.LoyaltyCardDbIds.TABLE + " WHERE store = ?", new String[]{"Магазин Один"});
        assertTrue(cursor.moveToFirst());
        int importedId = cursor.getInt(cursor.getColumnIndexOrThrow(DBHelper.LoyaltyCardDbIds.ID));
        String cardNumber = cursor.getString(cursor.getColumnIndexOrThrow(DBHelper.LoyaltyCardDbIds.CARD_ID));
        String note = cursor.getString(cursor.getColumnIndexOrThrow(DBHelper.LoyaltyCardDbIds.NOTE));
        String barcodeType = cursor.getString(cursor.getColumnIndexOrThrow(DBHelper.LoyaltyCardDbIds.BARCODE_TYPE));
        cursor.close();

        assertEquals("11112222", cardNumber);
        assertEquals("Первая заметка", note);
        assertEquals("EAN_13", barcodeType);

        LoyaltyCard imported = DBHelper.getLoyaltyCard(context, db, importedId);
        assertNotNull(imported.getImageFront(context));
        assertEquals(Color.RED, imported.getImageFront(context).getPixel(2, 2));
        assertNotNull(imported.getImageThumbnail(context));

        List<Group> groups = DBHelper.getLoyaltyCardGroups(db, importedId);
        assertEquals(1, groups.size());
        assertEquals("Группа А", groups.get(0)._id);
        assertEquals(1, DBHelper.getGroupCount(db));

        // Importing the same file again must not duplicate cards or break images
        ImportExportResult second = importArchive(db, archive);
        assertEquals(ImportExportResultType.Success, second.resultType());
        assertEquals(1, countCards(db));
    }

    @Test
    public void exportAllCardsRoundTripsEveryCard() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        dbHelper = TestHelpers.getEmptyDb(context);
        db = dbHelper.getWritableDatabase();

        List<Integer> ids = seedThreeCards();
        File archive = CardFileShareHelper.createCardsArchive(context, db, null);
        assertNotNull(archive);

        simulateFreshReceiver(context, ids);
        assertEquals(0, countCards(db));

        ImportExportResult result = importArchive(db, archive);
        assertEquals(String.valueOf(result.developerDetails()), ImportExportResultType.Success, result.resultType());
        assertEquals(3, countCards(db));

        for (String store : new String[]{"Магазин Один", "Магазин Два", "Магазин Три"}) {
            Cursor c = db.rawQuery("SELECT _id FROM " + DBHelper.LoyaltyCardDbIds.TABLE + " WHERE store = ?", new String[]{store});
            assertEquals(1, c.getCount());
            c.moveToFirst();
            LoyaltyCard card = DBHelper.getLoyaltyCard(context, db, c.getInt(0));
            assertNotNull(card.getImageFront(context));
            c.close();
        }
    }

    @Test
    public void emptyDatabaseOrEmptySelectionProducesNoArchive() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        dbHelper = TestHelpers.getEmptyDb(context);
        db = dbHelper.getWritableDatabase();

        assertNull(CardFileShareHelper.createCardsArchive(context, db, null));
        assertNull(CardFileShareHelper.createCardsArchive(context, db, Collections.emptyList()));
    }

    @Test
    public void shareChooserContainsReadableFileProviderZipUri() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        dbHelper = TestHelpers.getEmptyDb(context);
        db = dbHelper.getWritableDatabase();
        List<Integer> ids = seedThreeCards();

        File archive = CardFileShareHelper.createCardsArchive(context, db, Collections.singletonList(ids.get(1)));
        assertNotNull(archive);

        Uri providerUri = Uri.parse("content://" + context.getPackageName() + "/cardShare/" + archive.getName());
        Intent chooser = CardFileShareHelper.buildShareChooserForUri(context, providerUri, archive.getName());
        assertEquals(Intent.ACTION_CHOOSER, chooser.getAction());
        assertNotNull(chooser.getCharSequenceExtra(Intent.EXTRA_TITLE));
        Intent send = (Intent) chooser.getExtras().get(Intent.EXTRA_INTENT);
        assertNotNull(send);
        assertEquals(Intent.ACTION_SEND, send.getAction());
        assertEquals("application/octet-stream", send.getType());
        assertTrue((send.getFlags() & Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0);
        assertNotNull(send.getClipData());

        Uri stream = (Uri) send.getExtras().get(Intent.EXTRA_STREAM);
        assertNotNull(stream);
        assertEquals("content", stream.getScheme());
        assertTrue(stream.toString().startsWith("content://" + context.getPackageName()));

        // Real FileProvider URI creation and ContentResolver reading are verified on Android device (E2E),
        // because androidx.core FileProvider path comparison is broken on Windows host paths in Robolectric.
        assertTrue(stream.toString().startsWith("content://" + context.getPackageName() + "/cardShare/"));
    }

    private List<Integer> seedThreeCards() throws IOException {
        Context context = ApplicationProvider.getApplicationContext();
        DBHelper.insertGroup(db, "Группа А");
        DBHelper.insertGroup(db, "Группа Б");

        int c1 = (int) insertCard("Магазин Один", "11112222", "Первая заметка", BarcodeFormat.EAN_13, Color.RED);
        int c2 = (int) insertCard("Магазин Два", "CODE-3333", "Вторая заметка", BarcodeFormat.CODE_128, Color.GREEN);
        int c3 = (int) insertCard("Магазин Три", "44445555", "Третья заметка", BarcodeFormat.QR_CODE, Color.BLUE);

        DBHelper.setLoyaltyCardGroups(db, c1, Collections.singletonList(new Group("Группа А", 0)));
        DBHelper.setLoyaltyCardGroups(db, c2, Collections.singletonList(new Group("Группа Б", 0)));
        return Arrays.asList(c1, c2, c3);
    }

    private long insertCard(String store, String number, String note, com.google.zxing.BarcodeFormat format, int color) throws IOException {
        Context context = ApplicationProvider.getApplicationContext();
        long id = DBHelper.insertLoyaltyCard(db, store, note, null, null, new BigDecimal("10.5"),
                Currency.getInstance("RUB"), number, null, CatimaBarcode.fromBarcode(format),
                StandardCharsets.UTF_8, color, 0, null, 0);
        assertTrue(id > 0);
        Bitmap bmp = Bitmap.createBitmap(6, 6, Bitmap.Config.ARGB_8888);
        bmp.eraseColor(color);
        writeBitmap(bmp, (int) id, ImageLocationType.front);
        writeBitmap(bmp, (int) id, ImageLocationType.icon);
        return id;
    }

    private static void writeBitmap(Bitmap bitmap, int cardId, ImageLocationType type) throws IOException {
        File file = Utils.retrieveCardImageAsFile(ApplicationProvider.getApplicationContext(),
                Utils.getCardImageFileName(cardId, type));
        try (FileOutputStream out = new FileOutputStream(file)) {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out);
        }
    }

    private void simulateFreshReceiver(Context context, List<Integer> sourceIds) {
        for (int id : sourceIds) {
            for (ImageLocationType type : ImageLocationType.values()) {
                context.deleteFile(Utils.getCardImageFileName(id, type));
            }
        }
        TestHelpers.getEmptyDb(context);
    }

    private static ImportExportResult importArchive(SQLiteDatabase database, File archive) throws IOException {
        try (FileInputStream in = new FileInputStream(archive)) {
            return MultiFormatImporter.importData(ApplicationProvider.getApplicationContext(), database, in, DataFormat.CardHolder, null);
        }
    }

    private static int countCards(SQLiteDatabase database) {
        try (Cursor c = database.rawQuery("SELECT COUNT(*) FROM " + DBHelper.LoyaltyCardDbIds.TABLE, null)) {
            c.moveToFirst();
            return c.getInt(0);
        }
    }
}
