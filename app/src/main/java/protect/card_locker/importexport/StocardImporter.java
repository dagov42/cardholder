package protect.card_locker.importexport;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.util.Log;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import protect.card_locker.CatimaBarcode;
import protect.card_locker.DBHelper;
import protect.card_locker.FormatException;
import protect.card_locker.ImageLocationType;
import protect.card_locker.Utils;
import protect.card_locker.company.StocardBarcodeMapper;
import protect.card_locker.company.StocardCompany;
import protect.card_locker.company.StocardCompanyCatalog;

public class StocardImporter implements Importer {
    private static final String TAG = "StocardImporter";
    private static final String PROVIDER_COLLECTION = "/loyalty-card-providers/";
    private static final String CARD_CONTENT_TYPE = "application/x.stocard.LoyaltyCard+json";
    private static final String LEGACY_CARD_CONTENT_TYPE = "application/x.stocard.loyaltycard+json";
    private static final long MAX_DB_BYTES = 2L * 1024 * 1024 * 1024;
    private static final long MAX_IMAGE_BYTES = 32L * 1024 * 1024;
    private static final long MAX_CSV_BYTES = 64L * 1024 * 1024;
    private static final int[] FALLBACK_COLORS = {
            0x2E7D32, 0x1565C0, 0xC62828, 0x6A1B9A, 0xEF6C00, 0x00838F, 0x4527A0, 0xAD1457, 0x283593, 0x558B2F
    };

    private Context context;
    private SQLiteDatabase database;
    private final Set<String> existingKeys = new HashSet<>();
    private final List<File> tempFiles = new ArrayList<>();
    private long lastInsertResult = -1;

    private static final class LocalCardInfo {
        String uuid;
        String customLabel;
        String notes;
        long storeId;
        String inputId;
        String barcodeFormat;
        String barcodeContent;
        String picFront;
        String picBack;
    }

    @Override
    public void importData(Context context, SQLiteDatabase database, File inputFile, char[] password)
            throws IOException, FormatException, InterruptedException {
        this.context = context.getApplicationContext();
        this.database = database;
        this.existingKeys.clear();
        this.tempFiles.clear();
        this.lastInsertResult = -1;

        try {
            loadExistingKeys();
            if (isZipFile(inputFile)) {
                importZip(inputFile);
            } else if (isSqliteFile(inputFile)) {
                importSqliteFile(inputFile);
            } else {
                throw new FormatException("File is neither a Stocard ZIP export nor a Stocard SQLite database");
            }
        } finally {
            for (File file : tempFiles) {
                deleteDbFiles(file);
            }
        }
    }

    private void loadExistingKeys() throws FormatException {
        try (Cursor cursor = database.rawQuery(
                "SELECT " + DBHelper.LoyaltyCardDbIds.STORE + ", " + DBHelper.LoyaltyCardDbIds.CARD_ID
                        + " FROM " + DBHelper.LoyaltyCardDbIds.TABLE, null)) {
            while (cursor.moveToNext()) {
                existingKeys.add(keyFor(cursor.getString(0), cursor.getString(1)));
            }
        } catch (Exception e) {
            throw new FormatException("Unable to read existing CardHolder cards", e);
        }
    }

    private void importZip(File zipFile) throws IOException, FormatException, InterruptedException {
        try (ZipFile zip = new ZipFile(zipFile)) {
            ZipIndex index = new ZipIndex(zip);
            ZipEntry csvEntry = index.findExactOrByBasename("mycards.csv");
            ZipEntry syncDbEntry = index.findDatabase("sync_db");
            ZipEntry localDbEntry = index.findDatabase("usercards2016.sqlite");

            Map<String, LocalCardInfo> localByUuid = new HashMap<>();
            List<LocalCardInfo> localCards = new ArrayList<>();
            if (localDbEntry != null) {
                File tempLocal = extractToTemp(zip, localDbEntry, "stocard_local_");
                try (SQLiteDatabase localDb = SQLiteDatabase.openDatabase(tempLocal.getAbsolutePath(), null, SQLiteDatabase.OPEN_READONLY)) {
                    if (hasTable(localDb, "cards")) {
                        localCards = loadLocalCards(localDb);
                        for (LocalCardInfo info : localCards) {
                            if (!info.uuid.isEmpty()) {
                                localByUuid.put(info.uuid, info);
                            }
                        }
                    }
                } catch (Exception e) {
                    Log.w(TAG, "Failed to read local cards database inside Stocard ZIP", e);
                }
            }

            Set<String> syncUuids = new HashSet<>();
            if (syncDbEntry != null) {
                File tempSync = extractToTemp(zip, syncDbEntry, "stocard_sync_");
                try (SQLiteDatabase syncDb = SQLiteDatabase.openDatabase(tempSync.getAbsolutePath(), null, SQLiteDatabase.OPEN_READONLY)) {
                    if (hasTable(syncDb, "synced_resources")) {
                        importFromSyncDb(syncDb, index, localByUuid, syncUuids);
                    }
                } catch (FormatException | InterruptedException e) {
                    throw e;
                } catch (Exception e) {
                    Log.w(TAG, "Failed to import sync_db inside Stocard ZIP", e);
                }
            }

            for (LocalCardInfo info : localCards) {
                if (!info.uuid.isEmpty() && syncUuids.contains(info.uuid)) {
                    continue;
                }
                importLocalCard(info, index);
            }

            if (lastInsertedCount() == 0 && csvEntry != null) {
                importFromCsv(zip, csvEntry, index);
            }
            if (lastInsertedCount() == 0 && syncDbEntry == null && localDbEntry == null && csvEntry == null) {
                throw new FormatException("Stocard archive does not contain sync_db, usercards2016.sqlite or mycards.csv");
            }
        } catch (FormatException | InterruptedException e) {
            throw e;
        } catch (Exception e) {
            Log.e(TAG, "Failed to read Stocard archive", e);
            throw new FormatException("Unable to read Stocard archive", e);
        }
    }

    private void importSqliteFile(File sqliteFile) throws FormatException, InterruptedException {
        try (SQLiteDatabase db = SQLiteDatabase.openDatabase(sqliteFile.getAbsolutePath(), null, SQLiteDatabase.OPEN_READONLY)) {
            if (hasTable(db, "synced_resources")) {
                importFromSyncDb(db, null, new HashMap<>(), new HashSet<>());
            } else if (hasTable(db, "cards")) {
                for (LocalCardInfo info : loadLocalCards(db)) {
                    importLocalCard(info, null);
                }
            } else {
                throw new FormatException("SQLite database contains neither synced_resources nor cards table");
            }
        } catch (FormatException | InterruptedException e) {
            throw e;
        } catch (Exception e) {
            throw new FormatException("Unable to read Stocard SQLite database", e);
        }
    }

    private void importFromSyncDb(SQLiteDatabase syncDb, ZipIndex zipIndex, Map<String, LocalCardInfo> localByUuid, Set<String> syncUuids)
            throws FormatException, InterruptedException {
        Map<String, String> providerNames = new HashMap<>();
        try (Cursor cursor = syncDb.rawQuery(
                "SELECT id, CAST(content AS TEXT) FROM synced_resources WHERE collection=? AND deleted=0",
                new String[]{PROVIDER_COLLECTION})) {
            while (cursor.moveToNext()) {
                String name = readNameFromJson(cursor.getString(1));
                if (name != null && !name.isEmpty()) {
                    providerNames.put(cursor.getString(0), name);
                }
            }
        }

        String query = "SELECT collection, id, CAST(content AS TEXT) FROM synced_resources WHERE collection LIKE ? AND content_type IN (?,?) AND deleted=0 ORDER BY rowid";
        try (Cursor cursor = syncDb.rawQuery(query, new String[]{"/users/%/loyalty-cards/", CARD_CONTENT_TYPE, LEGACY_CARD_CONTENT_TYPE})) {
            while (cursor.moveToNext()) {
                if (Thread.currentThread().isInterrupted()) {
                    throw new InterruptedException("Interrupted while importing Stocard cards");
                }
                String collection = ensureTrailingSlash(cursor.getString(0));
                String resourceId = cursor.getString(1);
                syncUuids.add(resourceId);
                try {
                    JSONObject json = new JSONObject(cursor.getString(2));
                    String inputId = clean(json.optString("input_id", ""));
                    if (inputId.isEmpty()) {
                        continue;
                    }
                    String providerRef = "";
                    JSONObject providerObj = json.optJSONObject("input_provider_reference");
                    if (providerObj != null) {
                        providerRef = clean(providerObj.optString("identifier", ""));
                    }
                    String providerId = providerIdFromRef(providerRef);
                    StocardCompany company = StocardCompanyCatalog.findById(context, providerId);
                    LocalCardInfo localInfo = localByUuid.get(resourceId);

                    String store = resolveStoreName(syncDb, providerRef, providerId, company, providerNames);
                    String label = clean(json.optString("label", json.optString("notes", "")));
                    String note = readNote(syncDb, cardPath(collection, resourceId), label, store);
                    if (localInfo != null) {
                        note = joinNote(note, localInfo.notes);
                        note = joinNote(note, localInfo.customLabel.equals(store) ? "" : localInfo.customLabel);
                    }

                    String barcodeFormat = clean(json.optString("input_barcode_format", ""));
                    String inputType = json.optString("input_type", "");
                    CatimaBarcode barcode = null;
                    if (!barcodeFormat.isEmpty()) {
                        barcode = StocardBarcodeMapper.fromStocardName(barcodeFormat);
                    } else if (!"MANUAL".equals(inputType)) {
                        barcode = StocardBarcodeMapper.fromStocardName("CODE_128");
                    }

                    String barcodeId = null;
                    if (localInfo != null && !localInfo.barcodeContent.isEmpty() && !localInfo.barcodeContent.equals(inputId)) {
                        barcodeId = localInfo.barcodeContent;
                    }

                    Integer color = company != null ? company.color : null;
                    if (color == null) {
                        color = fallbackColor(store);
                    }

                    if (!insertCard(store, note, inputId, barcodeId, barcode, color)) {
                        continue;
                    }
                    int newId = (int) lastInsertResult;

                    byte[] front = null;
                    byte[] back = null;
                    String imageCollection = cardPath(collection, resourceId) + "/images/";
                    try (Cursor imgCursor = syncDb.rawQuery(
                            "SELECT id, content FROM synced_resources WHERE collection=? AND id IN ('front','back') AND deleted=0",
                            new String[]{imageCollection})) {
                        while (imgCursor.moveToNext()) {
                            byte[] blob = imgCursor.getBlob(1);
                            if ("front".equals(imgCursor.getString(0))) {
                                front = blob;
                            } else if ("back".equals(imgCursor.getString(0))) {
                                back = blob;
                            }
                        }
                    }
                    if (front == null && localInfo != null && zipIndex != null) {
                        front = zipIndex.readLocalFile(localInfo.picFront);
                    }
                    if (back == null && localInfo != null && zipIndex != null) {
                        back = zipIndex.readLocalFile(localInfo.picBack);
                    }
                    writeImageBytes(newId, ImageLocationType.front, front);
                    writeImageBytes(newId, ImageLocationType.back, back);

                    byte[] icon = null;
                    if (company != null && company.logo != null) {
                        icon = readAssetBytes("company_logos/" + company.logo);
                    }
                    if (icon == null && !providerRef.isEmpty()) {
                        icon = readProviderLogo(syncDb, providerRef);
                    }
                    if (icon != null) {
                        writeImageBytes(newId, ImageLocationType.icon, icon);
                    }
                } catch (JSONException | IOException e) {
                    Log.w(TAG, "Skipping unreadable Stocard card row", e);
                }
            }
        }
    }

    private List<LocalCardInfo> loadLocalCards(SQLiteDatabase localDb) throws FormatException {
        Set<String> cols = tableColumns(localDb, "cards");
        if (!cols.contains("inputId")) {
            throw new FormatException("Local Stocard cards table has no inputId column");
        }
        String sql = "SELECT " + colExpr(cols, "uuid", "''")
                + ", " + colExpr(cols, "customLabel", "''")
                + ", " + colExpr(cols, "notes", "''")
                + ", " + colExpr(cols, "storeId", "0")
                + ", " + colExpr(cols, "inputId", "''")
                + ", " + colExpr(cols, "barcodeFormat", "''")
                + ", " + colExpr(cols, "barcodeContent", "''")
                + ", " + colExpr(cols, "pic_front", "''")
                + ", " + colExpr(cols, "pic_back", "''")
                + " FROM cards";

        List<LocalCardInfo> result = new ArrayList<>();
        try (Cursor cursor = localDb.rawQuery(sql, null)) {
            while (cursor.moveToNext()) {
                LocalCardInfo info = new LocalCardInfo();
                info.uuid = clean(cursor.getString(0));
                info.customLabel = clean(cursor.getString(1));
                info.notes = clean(cursor.getString(2));
                info.storeId = cursor.getLong(3);
                info.inputId = clean(cursor.getString(4));
                info.barcodeFormat = clean(cursor.getString(5));
                info.barcodeContent = clean(cursor.getString(6));
                info.picFront = clean(cursor.getString(7));
                info.picBack = clean(cursor.getString(8));
                result.add(info);
            }
        }
        return result;
    }

    private void importLocalCard(LocalCardInfo info, ZipIndex zipIndex) throws IOException {
        if (info.inputId.isEmpty()) {
            return;
        }
        StocardCompany company = info.storeId > 0
                ? StocardCompanyCatalog.findById(context, String.valueOf(info.storeId)) : null;
        String store = company != null ? company.name : (!info.customLabel.isEmpty() ? info.customLabel : "Stocard");
        String note = joinNote(info.notes, info.customLabel.equals(store) ? "" : info.customLabel);
        CatimaBarcode barcode = StocardBarcodeMapper.fromStocardName(info.barcodeFormat);
        String barcodeId = !info.barcodeContent.isEmpty() && !info.barcodeContent.equals(info.inputId) ? info.barcodeContent : null;
        Integer color = company != null && company.color != null ? company.color : fallbackColor(store);

        if (!insertCard(store, note, info.inputId, barcodeId, barcode, color)) {
            return;
        }
        int newId = (int) lastInsertResult;
        if (zipIndex != null) {
            writeImageBytes(newId, ImageLocationType.front, zipIndex.readLocalFile(info.picFront));
            writeImageBytes(newId, ImageLocationType.back, zipIndex.readLocalFile(info.picBack));
        }
        byte[] icon = company != null && company.logo != null
                ? readAssetBytes("company_logos/" + company.logo) : null;
        if (icon != null) {
            writeImageBytes(newId, ImageLocationType.icon, icon);
        }
    }

    private void importFromCsv(ZipFile zip, ZipEntry csvEntry, ZipIndex index)
            throws IOException, FormatException, InterruptedException {
        String csvText = new String(readEntryBytes(zip, csvEntry, MAX_CSV_BYTES), StandardCharsets.UTF_8);
        Map<String, String> frontEntries = new HashMap<>();
        Map<String, String> backEntries = new HashMap<>();
        List<String[]> cardRows = new ArrayList<>();

        try (CSVParser parser = CSVParser.parse(new StringReader(csvText), CSVFormat.RFC4180.builder().setHeader().setSkipHeaderRecord(true).build())) {
            for (CSVRecord record : parser) {
                String kind = recordValue(record, "kind");
                if ("card".equals(kind)) {
                    if ("1".equals(recordValue(record, "deleted"))) {
                        continue;
                    }
                    cardRows.add(new String[]{
                            recordValue(record, "store"),
                            recordValue(record, "description"),
                            recordValue(record, "input_id"),
                            recordValue(record, "barcode_format"),
                            recordValue(record, "provider_reference"),
                            recordValue(record, "card_id")
                    });
                } else if ("sync_image".equals(kind)) {
                    String cardId = recordValue(record, "card_id");
                    String id = recordValue(record, "id");
                    String path = recordValue(record, "archive_path");
                    if ("front".equals(id)) {
                        frontEntries.put(cardId, path);
                    } else if ("back".equals(id)) {
                        backEntries.put(cardId, path);
                    }
                }
            }
        } catch (Exception e) {
            throw new FormatException("Invalid mycards.csv in Stocard archive", e);
        }

        for (String[] row : cardRows) {
            if (Thread.currentThread().isInterrupted()) {
                throw new InterruptedException("Interrupted during Stocard CSV import");
            }
            String inputId = row[2];
            if (inputId.isEmpty()) {
                continue;
            }
            String providerId = providerIdFromRef(row[4]);
            StocardCompany company = StocardCompanyCatalog.findById(context, providerId);
            String store = company != null ? company.name : (!row[0].isEmpty() ? row[0] : "Stocard");
            CatimaBarcode barcode = StocardBarcodeMapper.fromStocardName(row[3]);
            Integer color = company != null && company.color != null ? company.color : fallbackColor(store);
            if (!insertCard(store, row[1], inputId, null, barcode, color)) {
                continue;
            }
            int newId = (int) lastInsertResult;
            ZipEntry frontEntry = index.findExactOrByBasename(frontEntries.get(row[5]));
            ZipEntry backEntry = index.findExactOrByBasename(backEntries.get(row[5]));
            if (frontEntry != null) {
                writeImageBytes(newId, ImageLocationType.front, readEntryBytes(zip, frontEntry, MAX_IMAGE_BYTES));
            }
            if (backEntry != null) {
                writeImageBytes(newId, ImageLocationType.back, readEntryBytes(zip, backEntry, MAX_IMAGE_BYTES));
            }
            if (company != null && company.logo != null) {
                byte[] icon = readAssetBytes("company_logos/" + company.logo);
                if (icon != null) {
                    writeImageBytes(newId, ImageLocationType.icon, icon);
                }
            }
        }
    }

    private int lastInsertedCount() {
        return importedCount;
    }

    private int importedCount = 0;

    private boolean insertCard(String store, String note, String cardId, String barcodeId, CatimaBarcode barcode, Integer color) {
        String key = keyFor(store, cardId);
        if (existingKeys.contains(key)) {
            return false;
        }
        long newId = DBHelper.insertLoyaltyCard(database, store, note != null ? note : "", null, null,
                BigDecimal.ZERO, null, cardId, barcodeId, barcode, StandardCharsets.ISO_8859_1, color, 0, null, 0);
        if (newId < 0) {
            return false;
        }
        lastInsertResult = newId;
        existingKeys.add(key);
        importedCount++;
        return true;
    }

    private String resolveStoreName(SQLiteDatabase syncDb, String providerRef, String providerId,
                                    StocardCompany company, Map<String, String> providerNames) {
        if (providerRef.startsWith(PROVIDER_COLLECTION)) {
            if (company != null) {
                return company.name;
            }
            String name = providerNames.get(providerId);
            if (name != null && !name.isEmpty()) {
                return name;
            }
            name = providerNames.get(resourceIdOfIdentifier(providerRef));
            if (name != null && !name.isEmpty()) {
                return name;
            }
        } else {
            String name = readProviderNameByIdentifier(syncDb, providerRef);
            if (name != null && !name.isEmpty()) {
                return name;
            }
            if (company != null) {
                return company.name;
            }
        }
        return "Stocard";
    }

    private String readProviderNameByIdentifier(SQLiteDatabase db, String identifier) {
        if (identifier == null || identifier.isEmpty()) {
            return null;
        }
        String trimmed = identifier.endsWith("/") ? identifier.substring(0, identifier.length() - 1) : identifier;
        int slash = trimmed.lastIndexOf('/');
        if (slash < 0 || slash + 1 >= trimmed.length()) {
            return null;
        }
        String collection = trimmed.substring(0, slash + 1);
        String id = trimmed.substring(slash + 1);
        return readTextRow(db, "SELECT CAST(content AS TEXT) FROM synced_resources WHERE collection=? AND id=? AND deleted=0 LIMIT 1",
                new String[]{collection, id});
    }

    private byte[] readProviderLogo(SQLiteDatabase db, String providerRef) {
        String collection = ensureTrailingSlash(providerRef);
        byte[] bytes = readBlobRow(db, "SELECT content FROM synced_resources WHERE collection=? AND id='logo' AND deleted=0 LIMIT 1",
                new String[]{collection});
        if (bytes == null || bytes.length == 0) {
            bytes = readBlobRow(db, "SELECT content FROM synced_resources WHERE collection=? AND content_type LIKE 'image/%' AND deleted=0 LIMIT 1",
                    new String[]{collection});
        }
        return bytes;
    }

    private String readNote(SQLiteDatabase syncDb, String cardResourcePath, String label, String store) {
        String noteText = "";
        try (Cursor cursor = syncDb.rawQuery(
                "SELECT CAST(content AS TEXT) FROM synced_resources WHERE collection=? AND id='default' AND deleted=0 LIMIT 1",
                new String[]{cardResourcePath + "/notes/"})) {
            if (cursor.moveToFirst()) {
                noteText = clean(cursor.getString(0));
            }
        }
        String content = "";
        if (!noteText.isEmpty()) {
            try {
                content = clean(new JSONObject(noteText).optString("content", ""));
            } catch (JSONException ignored) {
                content = noteText;
            }
        }
        return joinNote(content, label.equals(store) ? "" : label);
    }

    private static String joinNote(String first, String second) {
        LinkedHashSet<String> parts = new LinkedHashSet<>();
        if (first != null && !first.trim().isEmpty()) {
            parts.add(first.trim());
        }
        if (second != null && !second.trim().isEmpty()) {
            parts.add(second.trim());
        }
        return String.join("\n", parts);
    }

    private void writeImageBytes(int cardId, ImageLocationType type, byte[] bytes) throws IOException {
        if (bytes == null || bytes.length == 0) {
            return;
        }
        String fileName = Utils.getCardImageFileName(cardId, type);
        try (FileOutputStream out = new FileOutputStream(Utils.retrieveCardImageAsFile(context, fileName))) {
            out.write(bytes);
        }
    }

    private byte[] readAssetBytes(String assetName) {
        try (InputStream in = context.getAssets().open(assetName)) {
            return readStreamBounded(in, MAX_IMAGE_BYTES);
        } catch (IOException e) {
            return null;
        }
    }

    private File extractToTemp(ZipFile zip, ZipEntry entry, String prefix) throws IOException, FormatException {
        if (entry.getSize() > MAX_DB_BYTES) {
            throw new FormatException("Database entry in Stocard archive is too large");
        }
        File temp = File.createTempFile(prefix, ".sqlite", context.getCacheDir());
        tempFiles.add(temp);
        try (InputStream in = zip.getInputStream(entry); FileOutputStream out = new FileOutputStream(temp)) {
            copyBounded(in, out, MAX_DB_BYTES);
        }
        return temp;
    }

    private static byte[] readEntryBytes(ZipFile zip, ZipEntry entry, long maxBytes) throws IOException {
        try (InputStream in = zip.getInputStream(entry)) {
            return readStreamBounded(in, maxBytes);
        }
    }

    private static byte[] readStreamBounded(InputStream in, long maxBytes) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        copyBounded(in, out, maxBytes);
        return out.toByteArray();
    }

    private static void copyBounded(InputStream in, java.io.OutputStream out, long maxBytes) throws IOException {
        byte[] buffer = new byte[32768];
        long total = 0;
        int read;
        while ((read = in.read(buffer)) != -1) {
            total += read;
            if (total > maxBytes) {
                throw new IOException("Entry exceeds allowed size");
            }
            out.write(buffer, 0, read);
        }
    }

    private static String colExpr(Set<String> cols, String name, String fallback) {
        return cols.contains(name) ? name : fallback;
    }

    private static Set<String> tableColumns(SQLiteDatabase db, String table) {
        Set<String> cols = new HashSet<>();
        try (Cursor cursor = db.rawQuery("PRAGMA table_info(" + table + ")", null)) {
            while (cursor.moveToNext()) {
                cols.add(cursor.getString(1));
            }
        }
        return cols;
    }

    private static boolean hasTable(SQLiteDatabase db, String table) {
        try (Cursor cursor = db.rawQuery("SELECT name FROM sqlite_master WHERE type='table' AND name=?", new String[]{table})) {
            return cursor.moveToFirst();
        }
    }

    private static String readNameFromJson(String text) {
        try {
            return clean(new JSONObject(text).optString("name", ""));
        } catch (Exception e) {
            return null;
        }
    }

    private static String readTextRow(SQLiteDatabase db, String sql, String[] args) {
        try (Cursor cursor = db.rawQuery(sql, args)) {
            if (cursor.moveToFirst() && !cursor.isNull(0)) {
                return readNameFromJson(cursor.getString(0));
            }
        }
        return null;
    }

    private static byte[] readBlobRow(SQLiteDatabase db, String sql, String[] args) {
        try (Cursor cursor = db.rawQuery(sql, args)) {
            if (cursor.moveToFirst() && !cursor.isNull(0)) {
                return cursor.getBlob(0);
            }
        }
        return null;
    }

    private static String recordValue(CSVRecord record, String header) {
        try {
            return record.isMapped(header) && record.get(header) != null ? record.get(header).trim() : "";
        } catch (Exception e) {
            return "";
        }
    }

    private static String providerIdFromRef(String ref) {
        if (ref == null || !ref.startsWith(PROVIDER_COLLECTION)) {
            return "";
        }
        String rest = ref.substring(PROVIDER_COLLECTION.length());
        int slash = rest.indexOf('/');
        return slash >= 0 ? rest.substring(0, slash) : rest;
    }

    private static String resourceIdOfIdentifier(String identifier) {
        if (identifier == null) {
            return "";
        }
        String trimmed = identifier.endsWith("/") ? identifier.substring(0, identifier.length() - 1) : identifier;
        int slash = trimmed.lastIndexOf('/');
        return slash >= 0 ? trimmed.substring(slash + 1) : trimmed;
    }

    private static String cardPath(String collection, String id) {
        return ensureTrailingSlash(collection) + id;
    }

    private static String ensureTrailingSlash(String value) {
        if (value == null || value.isEmpty() || value.endsWith("/")) {
            return value == null ? "" : value;
        }
        return value + "/";
    }

    private static String clean(String value) {
        return value == null ? "" : value.trim();
    }

    private static String keyFor(String store, String cardId) {
        return (store == null ? "" : store) + '\u0000' + (cardId == null ? "" : cardId);
    }

    private static Integer fallbackColor(String seed) {
        int h = (seed != null ? seed : "").hashCode();
        int rgb = FALLBACK_COLORS[Math.floorMod(h, FALLBACK_COLORS.length)];
        return 0xFF000000 | rgb;
    }

    private static boolean isZipFile(File file) {
        byte[] head = readHead(file, 4);
        return head != null && head.length == 4 && head[0] == 'P' && head[1] == 'K' && head[2] == 3 && head[3] == 4;
    }

    private static boolean isSqliteFile(File file) {
        byte[] head = readHead(file, 16);
        return head != null && head.length == 16 && new String(head, StandardCharsets.US_ASCII).equals("SQLite format 3\u0000");
    }

    private static byte[] readHead(File file, int len) {
        try (InputStream in = new FileInputStream(file)) {
            byte[] buf = new byte[len];
            int off = 0;
            int r;
            while (off < len && (r = in.read(buf, off, len - off)) != -1) {
                off += r;
            }
            return Arrays.copyOf(buf, off);
        } catch (IOException e) {
            return null;
        }
    }

    private static void deleteDbFiles(File base) {
        for (String suffix : new String[]{"", "-wal", "-shm", "-journal"}) {
            File f = new File(base.getAbsolutePath() + suffix);
            if (f.exists() && !f.delete()) {
                Log.w(TAG, "Unable to delete temp file " + f.getAbsolutePath());
            }
        }
    }

    private static final class ZipIndex {
        final ZipFile zip;
        final Map<String, ZipEntry> byLowerName = new HashMap<>();
        final Map<String, ZipEntry> byLowerBasename = new HashMap<>();

        ZipIndex(ZipFile zip) {
            this.zip = zip;
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                if (entry.isDirectory()) {
                    continue;
                }
                String name = entry.getName();
                byLowerName.put(name.toLowerCase(Locale.ROOT), entry);
                int slash = name.lastIndexOf('/');
                String base = (slash >= 0 ? name.substring(slash + 1) : name).toLowerCase(Locale.ROOT);
                byLowerBasename.putIfAbsent(base, entry);
            }
        }

        ZipEntry findExactOrByBasename(String path) {
            if (path == null || path.isEmpty()) {
                return null;
            }
            String cleanPath = path.replace('\\', '/');
            ZipEntry direct = byLowerName.get(cleanPath.toLowerCase(Locale.ROOT));
            if (direct != null) {
                return direct;
            }
            int slash = cleanPath.lastIndexOf('/');
            String base = slash >= 0 ? cleanPath.substring(slash + 1) : cleanPath;
            return byLowerBasename.get(base.toLowerCase(Locale.ROOT));
        }

        ZipEntry findDatabase(String dbName) {
            for (Map.Entry<String, ZipEntry> entry : byLowerName.entrySet()) {
                String name = entry.getKey();
                int slash = name.lastIndexOf('/');
                String base = slash >= 0 ? name.substring(slash + 1) : name;
                if (base.equals(dbName)) {
                    return entry.getValue();
                }
            }
            return null;
        }

        byte[] readLocalFile(String path) {
            if (path == null || path.trim().isEmpty()) {
                return null;
            }
            String cleanPath = path.trim().replace('\\', '/');
            while (cleanPath.startsWith("/")) {
                cleanPath = cleanPath.substring(1);
            }
            ZipEntry entry = byLowerName.get(("files/" + cleanPath).toLowerCase(Locale.ROOT));
            if (entry == null) {
                entry = byLowerName.get(cleanPath.toLowerCase(Locale.ROOT));
            }
            if (entry == null) {
                entry = findExactOrByBasename(cleanPath);
            }
            if (entry == null) {
                return null;
            }
            try {
                return readEntryBytes(zip, entry, MAX_IMAGE_BYTES);
            } catch (IOException e) {
                return null;
            }
        }
    }
}
