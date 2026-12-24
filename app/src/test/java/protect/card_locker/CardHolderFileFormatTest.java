package protect.card_locker;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Bitmap;
import android.graphics.Color;

import androidx.test.core.app.ApplicationProvider;

import com.google.zxing.BarcodeFormat;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Collections;
import java.util.Currency;
import java.util.Date;
import java.util.List;

import protect.card_locker.company.StocardCompany;
import protect.card_locker.company.StocardCompanyCatalog;
import protect.card_locker.importexport.CatimaExporter;
import protect.card_locker.importexport.CardHolderFileFormat;
import protect.card_locker.importexport.DataFormat;
import protect.card_locker.importexport.ImportExportResult;
import protect.card_locker.importexport.ImportExportResultType;
import protect.card_locker.importexport.MultiFormatImporter;
import protect.card_locker.share.CardFileShareHelper;

@RunWith(RobolectricTestRunner.class)
public class CardHolderFileFormatTest {
    private DBHelper dbHelper;
    private SQLiteDatabase db;

    @After
    public void tearDown() {
        if (dbHelper != null) {
            dbHelper.close();
        }
    }

    @Test
    public void containerIsProprietaryNotZipAndOmitsCatalogLogoButRestoresIt() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        dbHelper = TestHelpers.getEmptyDb(context);
        db = dbHelper.getWritableDatabase();

        StocardCompany pyat = findCatalogCompany("Пятёрочка");
        assertNotNull(pyat);
        assertNotNull(pyat.logo);
        byte[] logoBytes = readAsset("company_logos/" + pyat.logo);
        assertTrue(logoBytes.length > 100);

        DBHelper.insertGroup(db, "Супермаркеты");
        long id = insertCardFull(db, "Пятёрочка", "9876543210", "Тестовая заметка", new BigDecimal("42.75"), "RUB", true, false);
        writeBytes((int) id, ImageLocationType.icon, logoBytes);

        Bitmap photo = Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888);
        photo.eraseColor(Color.RED);
        writeBitmap((int) id, ImageLocationType.front, photo);
        DBHelper.setLoyaltyCardGroups(db, (int) id, Collections.singletonList(new Group("Супермаркеты", 0)));

        File nativeFile = exportNative(context, null);
        byte[] fileBytes = Files.readAllBytes(nativeFile.toPath());

        assertTrue(CardHolderFileFormat.isNativeFile(nativeFile));
        assertEquals('C', (char) fileBytes[0]);
        assertEquals('H', (char) fileBytes[1]);
        assertFalse(fileBytes[0] == 'P' && fileBytes[1] == 'K');
        assertTrue(nativeFile.getName().endsWith(".cardholder"));
        assertEquals(-1, indexOfBytes(fileBytes, logoBytes));

        resetDb(context, new int[]{(int) id});
        assertEquals(0, countCards(db));

        ImportExportResult result = importNative(context, db, nativeFile, DataFormat.CardHolder);
        assertEquals(String.valueOf(result.developerDetails()), ImportExportResultType.Success, result.resultType());
        assertEquals(1, countCards(db));

        LoyaltyCard imported = queryOnlyCard(context, db);
        assertEquals("Пятёрочка", imported.store);
        assertEquals("9876543210", imported.cardId);
        assertEquals("Тестовая заметка", imported.note);
        assertEquals(0, imported.balance.compareTo(new BigDecimal("42.75")));
        assertEquals("RUB", imported.balanceType.getCurrencyCode());
        assertEquals(1, imported.starStatus);
        assertEquals(Integer.valueOf(Color.MAGENTA), imported.headerColor);

        assertNotNull(imported.getImageThumbnail(context));
        assertNotNull(imported.getImageFront(context));
        assertEquals(Color.RED, imported.getImageFront(context).getPixel(2, 2));

        List<Group> groups = DBHelper.getLoyaltyCardGroups(db, imported.id);
        assertEquals(1, groups.size());
        assertEquals("Супермаркеты", groups.get(0)._id);

        ImportExportResult second = importNative(context, db, nativeFile, DataFormat.CardHolder);
        assertEquals(ImportExportResultType.Success, second.resultType());
        assertEquals(1, countCards(db));
    }

    @Test
    public void customIconDifferentFromCatalogLogoIsEmbeddedAndPreserved() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        dbHelper = TestHelpers.getEmptyDb(context);
        db = dbHelper.getWritableDatabase();

        long id = insertCardFull(db, "Пятёрочка", "55556666", "", new BigDecimal("0"), null, false, false);
        Bitmap customIcon = Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888);
        customIcon.eraseColor(Color.CYAN);
        writeBitmap((int) id, ImageLocationType.icon, customIcon);

        File nativeFile = exportNative(context, Collections.singletonList((int) id));
        resetDb(context, new int[]{(int) id});

        ImportExportResult result = importNative(context, db, nativeFile, DataFormat.CardHolder);
        assertEquals(String.valueOf(result.developerDetails()), ImportExportResultType.Success, result.resultType());
        LoyaltyCard imported = queryOnlyCard(context, db);
        assertNotNull(imported.getImageThumbnail(context));
        assertEquals(Color.CYAN, imported.getImageThumbnail(context).getPixel(3, 3));
    }

    @Test
    public void tamperedChecksumPayloadOrTruncationIsRejectedAndDatabaseStaysEmpty() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        dbHelper = TestHelpers.getEmptyDb(context);
        db = dbHelper.getWritableDatabase();

        long id1 = insertCardFull(db, "Магазин Один", "1111", "a", new BigDecimal("1"), "RUB", false, false);
        long id2 = insertCardFull(db, "Магазин Два", "2222", "b", new BigDecimal("2"), "RUB", false, false);
        writeBitmap((int) id1, ImageLocationType.icon, solidBitmap(Color.RED));
        writeBitmap((int) id2, ImageLocationType.front, solidBitmap(Color.BLUE));

        File good = exportNative(context, null);
        byte[] goodBytes = Files.readAllBytes(good.toPath());
        assertTrue(goodBytes.length > 80);
        resetDb(context, new int[]{(int) id1, (int) id2});

        byte[] badFooter = goodBytes.clone();
        badFooter[badFooter.length - 1] ^= 0x5A;
        assertImportFailsAndLeavesDbEmpty(context, writeTempContainer("bad_footer", badFooter));

        byte[] badPayload = goodBytes.clone();
        badPayload[20] ^= 0x01;
        assertImportFailsAndLeavesDbEmpty(context, writeTempContainer("bad_payload", badPayload));

        byte[] trunc = new byte[goodBytes.length - 10];
        System.arraycopy(goodBytes, 0, trunc, 0, trunc.length);
        assertImportFailsAndLeavesDbEmpty(context, writeTempContainer("trunc", trunc));

        byte[] garbage = "not a cardholder backup, just random text 12345".getBytes(StandardCharsets.UTF_8);
        assertImportFailsAndLeavesDbEmpty(context, writeTempContainer("garbage", garbage));
    }

    @Test
    public void nativeFileRecognizedByMagicEvenIfAnotherFormatSelectedAndLegacyZipStillImports() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        dbHelper = TestHelpers.getEmptyDb(context);
        db = dbHelper.getWritableDatabase();

        long id = insertCardFull(db, "Супермаркет Тест", "77778888", "n", new BigDecimal("5"), "RUB", false, false);
        writeBitmap((int) id, ImageLocationType.icon, solidBitmap(Color.GREEN));

        File nativeFile = exportNative(context, null);
        resetDb(context, new int[]{(int) id});

        ImportExportResult res = importNative(context, db, nativeFile, DataFormat.Stocard);
        assertEquals(String.valueOf(res.developerDetails()), ImportExportResultType.Success, res.resultType());
        assertEquals(1, countCards(db));

        File legacyZip = makeLegacyZip(context);
        assertFalse(CardHolderFileFormat.isNativeFile(legacyZip));
        resetDb(context, new int[]{(int) id});
        ImportExportResult legacy = importNative(context, db, legacyZip, DataFormat.CardHolder);
        assertEquals(String.valueOf(legacy.developerDetails()), ImportExportResultType.Success, legacy.resultType());
        assertEquals(1, countCards(db));
    }

    @Test
    public void shareHelperProducesDotCardholderFiles() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        dbHelper = TestHelpers.getEmptyDb(context);
        db = dbHelper.getWritableDatabase();
        long id = insertCardFull(db, "Магазин", "12345", "", new BigDecimal("0"), null, false, false);
        writeBitmap((int) id, ImageLocationType.icon, solidBitmap(Color.GRAY));

        File archive = CardFileShareHelper.createCardsArchive(context, db, Collections.singletonList((int) id));
        assertNotNull(archive);
        assertTrue(archive.getName().endsWith(".cardholder"));
        assertTrue(CardHolderFileFormat.isNativeFile(archive));
    }

    private void assertImportFailsAndLeavesDbEmpty(Context context, File badFile) throws IOException {
        ImportExportResult r = importNative(context, db, badFile, DataFormat.CardHolder);
        assertEquals(String.valueOf(r.developerDetails()), ImportExportResultType.GenericFailure, r.resultType());
        assertEquals(0, countCards(db));
        assertEquals(0, DBHelper.getGroupCount(db));
    }

    private File exportNative(Context context, List<Integer> ids) throws Exception {
        File out = File.createTempFile("native_test_", ".cardholder", context.getCacheDir());
        try (FileOutputStream fos = new FileOutputStream(out)) {
            CardHolderFileFormat.export(context, db, ids, fos);
        }
        return out;
    }

    private File makeLegacyZip(Context context) throws Exception {
        DBHelper readerHelper = new DBHelper(context);
        File z = File.createTempFile("legacy_test_", ".zip", context.getCacheDir());
        try (FileOutputStream fos = new FileOutputStream(z)) {
            new CatimaExporter().exportData(context, readerHelper.getReadableDatabase(), fos, new char[0], null);
        }
        readerHelper.close();
        return z;
    }

    private static ImportExportResult importNative(Context context, SQLiteDatabase database, File f, DataFormat format) throws IOException {
        try (FileInputStream in = new FileInputStream(f)) {
            return MultiFormatImporter.importData(context, database, in, format, null);
        }
    }

    private static File writeTempContainer(String prefix, byte[] data) throws IOException {
        File f = File.createTempFile(prefix, ".cardholder", ApplicationProvider.getApplicationContext().getCacheDir());
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write(data);
        }
        return f;
    }

    private void resetDb(Context context, int[] oldIds) {
        for (int id : oldIds) {
            for (ImageLocationType t : ImageLocationType.values()) {
                context.deleteFile(Utils.getCardImageFileName(id, t));
            }
        }
        if (dbHelper != null) {
            dbHelper.close();
        }
        dbHelper = TestHelpers.getEmptyDb(context);
        db = dbHelper.getWritableDatabase();
    }

    private static long insertCardFull(SQLiteDatabase database, String store, String number, String note,
                                       BigDecimal balance, String currency, boolean star, boolean archived) {
        long id = DBHelper.insertLoyaltyCard(database, store, note, new Date(1700000000000L), new Date(1800000000000L),
                balance, currency != null ? Currency.getInstance(currency) : null, number, null,
                CatimaBarcode.fromBarcode(BarcodeFormat.CODE_128), StandardCharsets.UTF_8, Color.MAGENTA,
                star ? 1 : 0, null, archived ? 1 : 0);
        assertTrue(id > 0);
        return id;
    }

    private static StocardCompany findCatalogCompany(String name) {
        Context context = ApplicationProvider.getApplicationContext();
        for (StocardCompany c : StocardCompanyCatalog.get(context)) {
            if (name.equals(c.name)) {
                return c;
            }
        }
        return null;
    }

    private static byte[] readAsset(String path) throws IOException {
        Context context = ApplicationProvider.getApplicationContext();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (InputStream in = context.getAssets().open(path)) {
            byte[] b = new byte[8192];
            int n;
            while ((n = in.read(b)) != -1) {
                out.write(b, 0, n);
            }
        }
        return out.toByteArray();
    }

    private static void writeBytes(int cardId, ImageLocationType type, byte[] bytes) throws IOException {
        File f = Utils.retrieveCardImageAsFile(ApplicationProvider.getApplicationContext(),
                Utils.getCardImageFileName(cardId, type));
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write(bytes);
        }
    }

    private static void writeBitmap(int cardId, ImageLocationType type, Bitmap bmp) throws IOException {
        File f = Utils.retrieveCardImageAsFile(ApplicationProvider.getApplicationContext(),
                Utils.getCardImageFileName(cardId, type));
        try (FileOutputStream out = new FileOutputStream(f)) {
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out);
        }
    }

    private static Bitmap solidBitmap(int color) {
        Bitmap b = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888);
        b.eraseColor(color);
        return b;
    }

    private static LoyaltyCard queryOnlyCard(Context context, SQLiteDatabase database) {
        Cursor c = database.rawQuery("SELECT _id FROM " + DBHelper.LoyaltyCardDbIds.TABLE, null);
        c.moveToFirst();
        int id = c.getInt(0);
        c.close();
        return DBHelper.getLoyaltyCard(context, database, id);
    }

    private static int countCards(SQLiteDatabase database) {
        try (Cursor c = database.rawQuery("SELECT COUNT(*) FROM " + DBHelper.LoyaltyCardDbIds.TABLE, null)) {
            c.moveToFirst();
            return c.getInt(0);
        }
    }

    private static int indexOfBytes(byte[] haystack, byte[] needle) {
        outer:
        for (int i = 0; i <= haystack.length - needle.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (haystack[i + j] != needle[j]) {
                    continue outer;
                }
            }
            return i;
        }
        return -1;
    }
}
