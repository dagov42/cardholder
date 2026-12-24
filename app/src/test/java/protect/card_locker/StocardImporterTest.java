package protect.card_locker;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Bitmap;
import android.graphics.Color;

import androidx.test.core.app.ApplicationProvider;

import org.json.JSONException;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.shadows.ShadowLog;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import protect.card_locker.importexport.DataFormat;
import protect.card_locker.importexport.ImportExportResult;
import protect.card_locker.importexport.ImportExportResultType;
import protect.card_locker.importexport.MultiFormatImporter;

@RunWith(RobolectricTestRunner.class)
public class StocardImporterTest {
    private final List<File> cleanupFiles = new ArrayList<>();
    private DBHelper dbHelper;

    @org.junit.Before
    public void enableLogs() {
        ShadowLog.stream = System.out;
    }
    private final List<File> extraFiles = new ArrayList<>();

    @After
    public void tearDown() {
        if (dbHelper != null) {
            dbHelper.close();
        }
        for (File file : cleanupFiles) {
            deleteWithCompanions(file);
        }
        for (File file : extraFiles) {
            deleteWithCompanions(file);
        }
    }

    @Test
    public void importsSyncDbLocalDbNotesImagesAndDeduplicates() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        byte[] frontPng = pngBytes(Color.RED);
        byte[] backPng = pngBytes(Color.BLUE);
        byte[] localFrontPng = pngBytes(Color.GREEN);

        File syncFile = createSyncDb(context, frontPng, backPng);
        File localFile = createLocalDb(context);
        File zipFile = new File(context.getCacheDir(), "mycards_test_" + System.nanoTime() + ".zip");
        cleanupFiles.add(zipFile);

        try (ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(zipFile))) {
            putFileEntry(zip, "databases/sync_db", syncFile);
            putFileEntry(zip, "databases/usercards2016.sqlite", localFile);
            putBytesEntry(zip, "files/pics/local_only.png", localFrontPng);
            String csvHeader = "format_version,kind,archive_path,db_name,file_name,collection,id,content_type,deleted,state_hash,content_length,card_id,store,description,input_id,barcode_format,provider_reference\n";
            putBytesEntry(zip, "mycards.csv", csvHeader.getBytes(StandardCharsets.UTF_8));
        }

        mDatabase = TestHelpers.getEmptyDb(context).getWritableDatabase();
        ImportExportResult first = importFile(zipFile);
        assertEquals(String.valueOf(first.developerDetails()), ImportExportResultType.Success, first.resultType());
        assertEquals(3, countCards(mDatabase));

        Map<String, Map<String, Object>> byCardId = cardsByNumber(mDatabase);

        Map<String, Object> mainCard = byCardId.get("2200123456789012");
        assertNotNull(mainCard);
        assertEquals("Пятёрочка", mainCard.get("store"));
        assertEquals("EAN_13", mainCard.get("barcodetype"));
        String mainNote = (String) mainCard.get("note");
        assertTrue(mainNote.contains("PIN 1234"));
        assertTrue(mainNote.contains("Основная карта"));
        int mainId = (int) mainCard.get("_id");
        assertArrayEquals(frontPng, Files.readAllBytes(Utils.retrieveCardImageAsFile(context, Utils.getCardImageFileName(mainId, ImageLocationType.front)).toPath()));
        assertArrayEquals(backPng, Files.readAllBytes(Utils.retrieveCardImageAsFile(context, Utils.getCardImageFileName(mainId, ImageLocationType.back)).toPath()));
        assertTrue(Utils.retrieveCardImageAsFile(context, Utils.getCardImageFileName(mainId, ImageLocationType.icon)).length() > 0);

        Map<String, Object> customCard = byCardId.get("700000000000004");
        assertNotNull(customCard);
        assertEquals("Моя кофейня", customCard.get("store"));
        assertEquals("QR_CODE", customCard.get("barcodetype"));

        Map<String, Object> localOnlyCard = byCardId.get("9900887766");
        assertNotNull(localOnlyCard);
        assertEquals("Пятёрочка", localOnlyCard.get("store"));
        int localId = (int) localOnlyCard.get("_id");
        assertArrayEquals(localFrontPng, Files.readAllBytes(Utils.retrieveCardImageAsFile(context, Utils.getCardImageFileName(localId, ImageLocationType.front)).toPath()));

        ImportExportResult second = importFile(zipFile);
        assertEquals(ImportExportResultType.Success, second.resultType());
        assertEquals("Second import must be idempotent", 3, countCards(mDatabase));
    }

    @Test
    public void importsCsvOnlyZipWithQuotedFields() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        byte[] frontPng = pngBytes(Color.MAGENTA);
        File zipFile = new File(context.getCacheDir(), "csv_only_" + System.nanoTime() + ".zip");
        cleanupFiles.add(zipFile);

        String csv = "format_version,kind,archive_path,db_name,file_name,collection,id,content_type,deleted,state_hash,content_length,card_id,store,description,input_id,barcode_format,provider_reference\n"
                + "1,card,,,,/users/u/loyalty-cards/,c100,application/x.stocard.LoyaltyCard+json,0,,0,c100,\"Магазин, Тест\",Примечание,55001122,CODE_128,/loyalty-card-providers/999999/\n"
                + "1,sync_image,images/front.png,,,/users/u/loyalty-cards/c100/images/,front,image/png,0,,0,c100,,,,,\n";

        try (ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(zipFile))) {
            putBytesEntry(zip, "mycards.csv", csv.getBytes(StandardCharsets.UTF_8));
            putBytesEntry(zip, "images/front.png", frontPng);
        }

        mDatabase = TestHelpers.getEmptyDb(context).getWritableDatabase();
        ImportExportResult result = importFile(zipFile);
        assertEquals(String.valueOf(result.developerDetails()), ImportExportResultType.Success, result.resultType());
        assertEquals(1, countCards(mDatabase));

        Map<String, Map<String, Object>> cards = cardsByNumber(mDatabase);
        Map<String, Object> card = cards.get("55001122");
        assertNotNull(card);
        assertEquals("Магазин, Тест", card.get("store"));
        assertEquals("Примечание", card.get("note"));
        assertEquals("CODE_128", card.get("barcodetype"));
        int id = (int) card.get("_id");
        assertArrayEquals(frontPng, Files.readAllBytes(Utils.retrieveCardImageAsFile(context, Utils.getCardImageFileName(id, ImageLocationType.front)).toPath()));
    }

    @Test
    public void importsBareSyncDbSqliteFile() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        File syncFile = createSyncDb(context, pngBytes(Color.RED), null);
        mDatabase = TestHelpers.getEmptyDb(context).getWritableDatabase();

        ImportExportResult result = importFile(syncFile);
        assertEquals(String.valueOf(result.developerDetails()), ImportExportResultType.Success, result.resultType());
        assertEquals(2, countCards(mDatabase));
        assertFalse(isZipFile(syncFile));
    }

    private SQLiteDatabase mDatabase;

    private ImportExportResult importFile(File file) throws IOException {
        try (FileInputStream in = new FileInputStream(file)) {
            return MultiFormatImporter.importData(ApplicationProvider.getApplicationContext(), mDatabase, in, DataFormat.Stocard, new char[0]);
        }
    }

    private static File createSyncDb(Context context, byte[] frontPng, byte[] backPng) throws Exception {
        File file = new File(context.getCacheDir(), "fixture_sync_" + System.nanoTime() + ".sqlite");
        try (SQLiteDatabase db = SQLiteDatabase.openOrCreateDatabase(file, null)) {
            try (Cursor ignored = db.rawQuery("PRAGMA journal_mode=DELETE", null)) { ignored.moveToFirst(); }
            db.execSQL("CREATE TABLE synced_resources (collection TEXT, id TEXT, content_type TEXT, content BLOB, deleted INTEGER, state_hash TEXT, synced_hash TEXT, revision TEXT)");
            insertResource(db, "/loyalty-card-providers/", "fixture-custom", "application/x.stocard.loyaltycardprovider+json",
                    "{\"name\":\"Ignored for custom\"}".getBytes(StandardCharsets.UTF_8));
            insertResource(db, "/custom-providers/", "cust1", "application/json",
                    "{\"name\":\"Моя кофейня\"}".getBytes(StandardCharsets.UTF_8));

            JSONObject json1 = cardJson("2200123456789012", "EAN_13", "/loyalty-card-providers/796/", "Основная карта");
            insertResource(db, "/users/user1/loyalty-cards/", "card-uuid-1", "application/x.stocard.LoyaltyCard+json", json1.toString().getBytes(StandardCharsets.UTF_8));
            insertResource(db, "/users/user1/loyalty-cards/card-uuid-1/notes/", "default", "application/x.stocard.LoyaltyCardNote+json",
                    "{\"content\":\"PIN 1234\"}".getBytes(StandardCharsets.UTF_8));
            insertResource(db, "/users/user1/loyalty-cards/card-uuid-1/images/", "front", "image/png", frontPng);
            if (backPng != null) {
                insertResource(db, "/users/user1/loyalty-cards/card-uuid-1/images/", "back", "image/png", backPng);
            }

            JSONObject json2 = cardJson("700000000000004", "QR_CODE", "/custom-providers/cust1/", "");
            insertResource(db, "/users/user1/loyalty-cards/", "card-uuid-2", "application/x.stocard.LoyaltyCard+json", json2.toString().getBytes(StandardCharsets.UTF_8));
        }
        return file;
    }

    private File createLocalDb(Context context) throws IOException {
        File file = new File(context.getCacheDir(), "fixture_local_" + System.nanoTime() + ".sqlite");
        try (SQLiteDatabase db = SQLiteDatabase.openOrCreateDatabase(file, null)) {
            try (Cursor ignored = db.rawQuery("PRAGMA journal_mode=DELETE", null)) { ignored.moveToFirst(); }
            db.execSQL("CREATE TABLE cards (_id INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT,uuid TEXT NOT NULL,customLabel TEXT,customerId TEXT,notes TEXT,storeId INTEGER NOT NULL,inputId TEXT,barcodeFormat TEXT NOT NULL,barcodeContent TEXT,barcodeId TEXT,formattedBarcodeIdAfterRewrite TEXT,formattedCustomerIdAfterRewrite TEXT,barcodeFormatAfterRewrite TEXT,pic_front TEXT,pic_back TEXT,inputSource TEXT)");
            ContentValues values = new ContentValues();
            values.put("uuid", "local-only-uuid");
            values.put("customLabel", "");
            values.put("notes", "Локальная заметка");
            values.put("storeId", 796);
            values.put("inputId", "9900887766");
            values.put("barcodeFormat", "CODE_128");
            values.put("barcodeContent", "9900887766");
            values.put("pic_front", "pics/local_only.png");
            values.put("pic_back", "");
            values.put("inputSource", "LOCAL");
            db.insertOrThrow("cards", null, values);
        }
        extraFiles.add(file);
        return file;
    }

    private static JSONObject cardJson(String inputId, String format, String providerRef, String label) throws JSONException {
        JSONObject json = new JSONObject();
        json.put("input_id", inputId);
        json.put("input_barcode_format", format);
        JSONObject provider = new JSONObject();
        provider.put("identifier", providerRef);
        json.put("input_provider_reference", provider);
        json.put("input_type", "BARCODE_SCANNER");
        if (!label.isEmpty()) {
            json.put("label", label);
        }
        return json;
    }

    private static void insertResource(SQLiteDatabase db, String collection, String id, String contentType, byte[] content) {
        ContentValues values = new ContentValues();
        values.put("collection", collection);
        values.put("id", id);
        values.put("content_type", contentType);
        values.put("content", content);
        values.put("deleted", 0);
        values.put("state_hash", "hash");
        values.put("synced_hash", "hash");
        values.put("revision", "1");
        db.insertOrThrow("synced_resources", null, values);
    }

    private static byte[] pngBytes(int color) throws IOException {
        Bitmap bitmap = Bitmap.createBitmap(6, 6, Bitmap.Config.ARGB_8888);
        bitmap.eraseColor(color);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out);
        return out.toByteArray();
    }

    private static void putFileEntry(ZipOutputStream zip, String name, File file) throws IOException {
        putBytesEntry(zip, name, Files.readAllBytes(file.toPath()));
    }

    private static void putBytesEntry(ZipOutputStream zip, String name, byte[] bytes) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(bytes);
        zip.closeEntry();
    }

    private static int countCards(SQLiteDatabase db) {
        try (Cursor cursor = db.rawQuery("SELECT COUNT(*) FROM " + DBHelper.LoyaltyCardDbIds.TABLE, null)) {
            cursor.moveToFirst();
            return cursor.getInt(0);
        }
    }

    private static Map<String, Map<String, Object>> cardsByNumber(SQLiteDatabase db) {
        Map<String, Map<String, Object>> result = new HashMap<>();
        try (Cursor cursor = db.rawQuery("SELECT * FROM " + DBHelper.LoyaltyCardDbIds.TABLE, null)) {
            while (cursor.moveToNext()) {
                Map<String, Object> row = new HashMap<>();
                row.put("_id", cursor.getInt(cursor.getColumnIndexOrThrow("_id")));
                for (String col : new String[]{"store", "note", "barcodetype"}) {
                    row.put(col, cursor.getString(cursor.getColumnIndexOrThrow(col)));
                }
                result.put(cursor.getString(cursor.getColumnIndexOrThrow("cardid")), row);
            }
        }
        return result;
    }

    private static boolean isZipFile(File file) throws IOException {
        byte[] head = Files.readAllBytes(file.toPath());
        return head.length >= 2 && head[0] == 'P' && head[1] == 'K';
    }

    private static void deleteWithCompanions(File base) {
        for (String suffix : new String[]{"", "-wal", "-shm", "-journal"}) {
            File f = new File(base.getAbsolutePath() + suffix);
            if (f.exists()) {
                f.delete();
            }
        }
    }
}
