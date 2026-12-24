package protect.card_locker.importexport;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.math.BigDecimal;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Currency;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.InflaterInputStream;

import protect.card_locker.CatimaBarcode;
import protect.card_locker.DBHelper;
import protect.card_locker.FormatException;
import protect.card_locker.Group;
import protect.card_locker.ImageLocationType;
import protect.card_locker.LoyaltyCard;
import protect.card_locker.Utils;
import protect.card_locker.company.StocardCompany;
import protect.card_locker.company.StocardCompanyCatalog;

/**
 * Native proprietary binary container for CardHolder (".cardholder").
 *
 * Layout (all integers big-endian):
 *   [0..8)   magic ASCII "CHLDCARD" (NOT a ZIP header)
 *   [8..12)  int32 format version (= 1)
 *   [12..16) int32 compressed manifest length (N)
 *   [16..16+N) N bytes of zlib-compressed UTF-8 JSON manifest
 *   next 4 bytes: int32 image blob count (B)
 *   next B entries: int32 byte length (L) + L raw bytes (custom icons / front & back photos)
 *   last 32 bytes: SHA-256 over everything preceding the digest
 *
 * Catalog store logos that live in the app catalog are NOT embedded: manifest carries
 * companyId and store name for mapping, and importer attaches the local catalog logo.
 */
public final class CardHolderFileFormat {
    public static final String FILE_EXTENSION = ".cardholder";
    public static final String MIME_TYPE = "application/octet-stream";
    public static final String MIME_TYPE_CUSTOM = "application/x-cardholder";
    public static final String FORMAT_ID = "cardholder-binary";
    public static final int FORMAT_VERSION = 1;

    private static final byte[] MAGIC = new byte[]{'C', 'H', 'L', 'D', 'C', 'A', 'R', 'D'};
    private static final int HEADER_BYTES = 8 + 4 + 4;
    private static final long MAX_FILE_BYTES = 512L * 1024 * 1024;
    private static final int MAX_COMPRESSED_MANIFEST = 32 * 1024 * 1024;
    private static final int MAX_UNCOMPRESSED_MANIFEST = 48 * 1024 * 1024;
    private static final int MAX_IMAGE_BYTES = 32 * 1024 * 1024;
    private static final int MAX_CARDS = 100000;
    private static final int MAX_GROUP_NAME = 500;
    private static final String SEP = "\u001F";

    private CardHolderFileFormat() {
    }

    public static final class Importer implements protect.card_locker.importexport.Importer {
        @Override
        public void importData(Context context, SQLiteDatabase database, File inputFile, char[] password)
                throws IOException, FormatException, InterruptedException, JSONException {
            if (isNativeFile(inputFile)) {
                importNative(context, database, inputFile);
            } else if (isZipFile(inputFile)) {
                // Backward compatibility: legacy CardHolder / Catima ZIP archives (catima.csv)
                new CatimaImporter().importData(context, database, inputFile, password);
            } else {
                throw new FormatException("Файл не является контейнером CardHolder (.cardholder или старый ZIP‑архив)");
            }
        }
    }

    private static boolean isZipFile(File file) {
        if (file == null || !file.isFile() || file.length() < 4) {
            return false;
        }
        byte[] head = new byte[4];
        try (FileInputStream in = new FileInputStream(file)) {
            int read = in.read(head);
            return read == 4 && head[0] == 'P' && head[1] == 'K' && head[2] == 3 && head[3] == 4;
        } catch (IOException e) {
            return false;
        }
    }

    public static boolean isNativeFile(File file) {
        if (file == null || !file.isFile() || file.length() < MAGIC.length) {
            return false;
        }
        byte[] head = new byte[MAGIC.length];
        try (FileInputStream in = new FileInputStream(file)) {
            int read = 0;
            while (read < head.length) {
                int r = in.read(head, read, head.length - read);
                if (r < 0) {
                    break;
                }
                read += r;
            }
            return read == head.length && MessageDigest.isEqual(head, MAGIC);
        } catch (IOException e) {
            return false;
        }
    }

    public static void export(Context context, SQLiteDatabase database, Collection<Integer> selectedIds, OutputStream out)
            throws IOException, InterruptedException, JSONException {
        Context appContext = context.getApplicationContext();
        CatalogLookup catalog = new CatalogLookup(appContext);

        List<File> tempBlobs = new ArrayList<>();
        List<Long> blobSizes = new ArrayList<>();
        JSONArray cardsJson = new JSONArray();

        File tempDir = new File(appContext.getCacheDir(), "ch_export_tmp");
        if (!tempDir.exists() && !tempDir.mkdirs()) {
            throw new IOException("Unable to create export temp directory");
        }

        try {
            Cursor cardCursor = DBHelper.getLoyaltyCardCursor(database);
            try {
                while (cardCursor.moveToNext()) {
                    if (Thread.currentThread().isInterrupted()) {
                        throw new InterruptedException();
                    }
                    LoyaltyCard card = LoyaltyCard.fromCursor(appContext, cardCursor);
                    if (selectedIds != null && !selectedIds.contains(card.id)) {
                        continue;
                    }

                    JSONObject cj = new JSONObject();
                    cj.put("store", card.store != null ? card.store : "");
                    StocardCompany company = catalog.findCompany(card.store);
                    cj.put("companyId", company != null ? company.id : JSONObject.NULL);
                    cj.put("note", card.note != null ? card.note : "");
                    putNullableLong(cj, "validFrom", card.validFrom != null ? card.validFrom.getTime() : null);
                    putNullableLong(cj, "expiry", card.expiry != null ? card.expiry.getTime() : null);
                    cj.put("balance", card.balance != null ? card.balance.toPlainString() : "0");
                    cj.put("balanceType", card.balanceType != null ? card.balanceType.getCurrencyCode() : JSONObject.NULL);
                    cj.put("cardId", card.cardId != null ? card.cardId : "");
                    cj.put("barcodeId", card.barcodeId != null ? card.barcodeId : JSONObject.NULL);
                    cj.put("barcodeType", card.barcodeType != null ? card.barcodeType.name() : JSONObject.NULL);
                    cj.put("barcodeEncoding", card.barcodeEncoding != null ? card.barcodeEncoding.name() : "ISO-8859-1");
                    if (card.headerColor != null) {
                        cj.put("headerColor", card.headerColor.intValue());
                    } else {
                        cj.put("headerColor", JSONObject.NULL);
                    }
                    cj.put("starStatus", card.starStatus);
                    cj.put("lastUsed", card.lastUsed);
                    cj.put("archiveStatus", card.archiveStatus);

                    JSONArray groupsJson = new JSONArray();
                    List<Group> cardGroups = DBHelper.getLoyaltyCardGroups(database, card.id);
                    for (Group g : cardGroups) {
                        groupsJson.put(g._id);
                    }
                    cj.put("groups", groupsJson);

                    JSONArray imagesJson = new JSONArray();
                    boolean iconIncluded = false;

                    // Icon: omit catalog logo when card uses it (or has no icon); include only custom icon
                    Bitmap catalogLogoBmp = company != null && company.logo != null ? catalog.loadLogoBitmap(company.logo) : null;
                    File iconFile = imageFile(appContext, card.id, ImageLocationType.icon);
                    if (iconFile != null && iconFile.isFile()) {
                        boolean sameAsCatalog = false;
                        if (catalogLogoBmp != null) {
                            Bitmap iconBmp = BitmapFactory.decodeFile(iconFile.getAbsolutePath());
                            sameAsCatalog = iconBmp != null && bitmapsSimilar(iconBmp, catalogLogoBmp);
                        }
                        if (!sameAsCatalog) {
                            addBlobToManifest(iconFile, ImageLocationType.icon, imagesJson, tempBlobs, blobSizes, tempDir);
                            iconIncluded = true;
                        }
                    } else if (catalogLogoBmp != null) {
                        // No icon on disk: treat as catalog logo to be restored on import
                        iconIncluded = false;
                    }

                    for (ImageLocationType type : new ImageLocationType[]{ImageLocationType.front, ImageLocationType.back}) {
                        File f = imageFile(appContext, card.id, type);
                        if (f != null && f.isFile() && f.length() > 0) {
                            if (f.length() > MAX_IMAGE_BYTES) {
                                throw new IOException("Image is too large to export");
                            }
                            addBlobToManifest(f, type, imagesJson, tempBlobs, blobSizes, tempDir);
                        }
                    }
                    cj.put("images", imagesJson);
                    cardsJson.put(cj);
                }
            } finally {
                cardCursor.close();
            }

            JSONObject manifest = new JSONObject();
            manifest.put("app", "CardHolder");
            manifest.put("format", FORMAT_ID);
            manifest.put("version", FORMAT_VERSION);
            manifest.put("exportedAt", System.currentTimeMillis());
            manifest.put("cards", cardsJson);

            byte[] jsonBytes = manifest.toString().getBytes(StandardCharsets.UTF_8);
            if (jsonBytes.length > MAX_UNCOMPRESSED_MANIFEST) {
                throw new IOException("Manifest is too large");
            }
            ByteArrayOutputStream compOut = new ByteArrayOutputStream();
            try (DeflaterOutputStream deflater = new DeflaterOutputStream(compOut)) {
                deflater.write(jsonBytes);
            }
            byte[] compressed = compOut.toByteArray();
            if (compressed.length > MAX_COMPRESSED_MANIFEST) {
                throw new IOException("Compressed manifest is too large");
            }

            BufferedOutputStream buffered = new BufferedOutputStream(out, 32 * 1024);
            MessageDigest digest = newSha256();
            java.io.DataOutputStream digestStream = new java.io.DataOutputStream(new DigestOutputStream(buffered, digest));

            digestStream.write(MAGIC);
            digestStream.writeInt(FORMAT_VERSION);
            digestStream.writeInt(compressed.length);
            digestStream.write(compressed);
            digestStream.writeInt(tempBlobs.size());

            for (int i = 0; i < tempBlobs.size(); i++) {
                File blob = tempBlobs.get(i);
                long size = blobSizes.get(i);
                if (size <= 0 || size > MAX_IMAGE_BYTES) {
                    throw new IOException("Invalid blob size");
                }
                digestStream.writeInt((int) size);
                try (FileInputStream in = new FileInputStream(blob)) {
                    copyStream(in, digestStream, (int) size);
                }
            }
            digestStream.flush();
            buffered.write(digest.digest());
            buffered.flush();
        } finally {
            for (File f : tempBlobs) {
                //noinspection ResultOfMethodCallIgnored
                f.delete();
            }
            //noinspection ResultOfMethodCallIgnored
            tempDir.delete();
        }
    }

    private static void putNullableLong(JSONObject o, String key, Long value) throws JSONException {
        if (value != null) {
            o.put(key, value.longValue());
        } else {
            o.put(key, JSONObject.NULL);
        }
    }

    private static void addBlobToManifest(File file, ImageLocationType type, JSONArray imagesJson,
                                          List<File> tempBlobs, List<Long> blobSizes, File tempDir) throws IOException, JSONException {
        int index = tempBlobs.size();
        File exportCopy = File.createTempFile("chb_", ".bin", tempDir);
        long total = 0;
        try (FileInputStream in = new FileInputStream(file); FileOutputStream out = new FileOutputStream(exportCopy)) {
            byte[] buf = new byte[32 * 1024];
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
                total += n;
                if (total > MAX_IMAGE_BYTES) {
                    throw new IOException("Image exceeds maximum size");
                }
            }
        }
        tempBlobs.add(exportCopy);
        blobSizes.add(total);

        JSONObject entry = new JSONObject();
        entry.put("type", type.name());
        entry.put("index", index);
        entry.put("size", total);
        entry.put("sha256", sha256Hex(file));
        imagesJson.put(entry);
    }

    private static void importNative(Context context, SQLiteDatabase database, File file)
            throws IOException, FormatException, InterruptedException, JSONException {
        Context appContext = context.getApplicationContext();
        long fileLen = file.length();
        if (fileLen > MAX_FILE_BYTES || fileLen < HEADER_BYTES + 4 + 1 + 32) {
            throw new FormatException("Некорректный размер файла CardHolder");
        }

        // Pass 1: verify container SHA-256, structure and per-blob SHA-256 without touching the DB
        ParsedContainer parsed = validateContainer(file);

        // Pass 2: insert cards inside caller's transaction
        Set<String> existingKeys = new HashSet<>();
        try (Cursor c = database.rawQuery("SELECT " + DBHelper.LoyaltyCardDbIds.STORE + ", "
                + DBHelper.LoyaltyCardDbIds.CARD_ID + " FROM " + DBHelper.LoyaltyCardDbIds.TABLE, null)) {
            while (c.moveToNext()) {
                String s = c.getString(0);
                String cid = c.isNull(1) ? "" : c.getString(1);
                existingKeys.add(keyFor(s, cid));
            }
        }

        CatalogLookup catalog = new CatalogLookup(appContext);
        JSONObject manifest = parsed.manifest;
        JSONArray cards = manifest.getJSONArray("cards");

        try (RandomAccessFile raf = new RandomAccessFile(file, "r")) {
            for (int i = 0; i < cards.length(); i++) {
                if (Thread.currentThread().isInterrupted()) {
                    throw new InterruptedException();
                }
                JSONObject cj = cards.getJSONObject(i);
                String store = cj.getString("store");
                String cardId = cj.getString("cardId");
                String dedupKey = keyFor(store, cardId);
                if (existingKeys.contains(dedupKey)) {
                    continue;
                }

                BigDecimal balance = new BigDecimal(cj.optString("balance", "0"));
                Currency currency = null;
                if (!cj.isNull("balanceType")) {
                    String code = cj.getString("balanceType");
                    try {
                        currency = Currency.getInstance(code);
                    } catch (IllegalArgumentException ignored) {
                    }
                }
                Date validFrom = cj.isNull("validFrom") ? null : new Date(cj.getLong("validFrom"));
                Date expiry = cj.isNull("expiry") ? null : new Date(cj.getLong("expiry"));
                String barcodeId = cj.isNull("barcodeId") ? null : cj.getString("barcodeId");
                CatimaBarcode barcodeType = null;
                if (!cj.isNull("barcodeType")) {
                    String bt = cj.getString("barcodeType");
                    try {
                        barcodeType = CatimaBarcode.fromName(bt);
                    } catch (IllegalArgumentException e) {
                        barcodeType = null;
                    }
                }
                Charset encoding = StandardCharsets.ISO_8859_1;
                try {
                    encoding = Charset.forName(cj.getString("barcodeEncoding"));
                } catch (Exception ignored) {
                }
                Integer headerColor = cj.isNull("headerColor") ? null : cj.getInt("headerColor");
                String note = cj.isNull("note") ? "" : cj.getString("note");
                Long lastUsed = cj.has("lastUsed") ? cj.getLong("lastUsed") : null;
                int starStatus = cj.optInt("starStatus", 0);
                int archiveStatus = cj.optInt("archiveStatus", 0);

                long newId = DBHelper.insertLoyaltyCard(database, store, note, validFrom, expiry, balance, currency,
                        cardId, barcodeId, barcodeType, encoding, headerColor, starStatus, lastUsed, archiveStatus);
                if (newId < 0) {
                    throw new IOException("Не удалось сохранить карту при импорте");
                }
                existingKeys.add(dedupKey);

                // Groups (including category groups)
                JSONArray groupsArr = cj.optJSONArray("groups");
                if (groupsArr != null && groupsArr.length() > 0) {
                    Map<String, Group> groupMap = new LinkedHashMap<>();
                    for (int g = 0; g < groupsArr.length(); g++) {
                        String gName = groupsArr.getString(g);
                        if (gName == null || gName.isEmpty() || gName.length() > MAX_GROUP_NAME) {
                            continue;
                        }
                        Group group = DBHelper.getGroup(database, gName);
                        if (group == null) {
                            DBHelper.insertGroup(database, gName);
                            group = DBHelper.getGroup(database, gName);
                        }
                        if (group != null) {
                            groupMap.put(group._id, group);
                        }
                    }
                    List<Group> finalGroups = new ArrayList<>(groupMap.values());
                    if (!finalGroups.isEmpty()) {
                        DBHelper.setLoyaltyCardGroups(database, (int) newId, finalGroups);
                    }
                }

                // Images: blobs (custom icons + photos) and catalog logo fallback for omitted icons
                boolean iconWritten = false;
                JSONArray images = cj.optJSONArray("images");
                if (images != null) {
                    for (int k = 0; k < images.length(); k++) {
                        JSONObject entry = images.getJSONObject(k);
                        int blobIndex = entry.getInt("index");
                        String typeStr = entry.getString("type");
                        ImageLocationType type;
                        try {
                            type = ImageLocationType.valueOf(typeStr);
                        } catch (IllegalArgumentException e) {
                            throw new FormatException("Unknown image type in container");
                        }
                        long offset = parsed.blobOffsets[blobIndex];
                        int length = parsed.blobLengths[blobIndex];
                        byte[] bytes = readBlobAt(raf, offset, length);
                        if (!sha256Hex(bytes).equals(entry.getString("sha256"))) {
                            throw new FormatException("Повреждено вложение изображения");
                        }
                        writeImageBytes(appContext, (int) newId, type, bytes);
                        if (type == ImageLocationType.icon) {
                            iconWritten = true;
                        }
                    }
                }

                if (!iconWritten) {
                    StocardCompany company = null;
                    if (!cj.isNull("companyId")) {
                        company = StocardCompanyCatalog.findById(appContext, cj.getString("companyId"));
                    }
                    if (company == null) {
                        company = catalog.findCompany(store);
                    }
                    if (company != null && company.logo != null) {
                        byte[] logoBytes = readAssetBytes(appContext, "company_logos/" + company.logo);
                        if (logoBytes != null && logoBytes.length > 0) {
                            writeImageBytes(appContext, (int) newId, ImageLocationType.icon, logoBytes);
                        }
                    }
                }
            }
        }
    }

    private static final class ParsedContainer {
        JSONObject manifest;
        long[] blobOffsets;
        int[] blobLengths;
    }

    private static ParsedContainer validateContainer(File file) throws IOException, FormatException {
        long fileLen = file.length();
        try (RandomAccessFile raf = new RandomAccessFile(file, "r")) {
            // 1. Verify trailing SHA-256 over entire preceding file
            byte[] expectedDigest = new byte[32];
            raf.seek(fileLen - 32);
            raf.readFully(expectedDigest);

            MessageDigest digest = newSha256();
            raf.seek(0);
            long toHash = fileLen - 32;
            byte[] buf = new byte[64 * 1024];
            long hashed = 0;
            while (hashed < toHash) {
                int toRead = (int) Math.min(buf.length, toHash - hashed);
                raf.readFully(buf, 0, toRead);
                digest.update(buf, 0, toRead);
                hashed += toRead;
            }
            if (!MessageDigest.isEqual(expectedDigest, digest.digest())) {
                throw new FormatException("Файл повреждён: контрольная сумма SHA‑256 не совпадает");
            }

            // 2. Header and manifest
            raf.seek(0);
            byte[] magic = new byte[MAGIC.length];
            raf.readFully(magic);
            if (!MessageDigest.isEqual(magic, MAGIC)) {
                throw new FormatException("Это не файл формата CardHolder");
            }
            int version = raf.readInt();
            if (version != FORMAT_VERSION) {
                throw new FormatException("Неподдерживаемая версия формата CardHolder: " + version);
            }
            int manifestLen = raf.readInt();
            if (manifestLen <= 0 || manifestLen > MAX_COMPRESSED_MANIFEST || manifestLen > fileLen - HEADER_BYTES - 4 - 32) {
                throw new FormatException("Некорректная длина манифеста контейнера");
            }
            byte[] compressed = new byte[manifestLen];
            raf.readFully(compressed);

            byte[] manifestBytes = inflateBounded(compressed, MAX_UNCOMPRESSED_MANIFEST);
            String jsonText = new String(manifestBytes, StandardCharsets.UTF_8);

            JSONObject manifest;
            try {
                manifest = new JSONObject(jsonText);
                if (!FORMAT_ID.equals(manifest.getString("format")) || manifest.getInt("version") != FORMAT_VERSION) {
                    throw new FormatException("Неверный формат манифеста CardHolder");
                }
            } catch (JSONException e) {
                throw new FormatException("Повреждён манифест CardHolder", e);
            }

            JSONArray cards;
            try {
                cards = manifest.getJSONArray("cards");
            } catch (JSONException e) {
                throw new FormatException("Манифест не содержит список карт", e);
            }
            if (cards.length() > MAX_CARDS) {
                throw new FormatException("Слишком много карт в файле");
            }

            Map<Integer, String> expectedBlobHashes = new HashMap<>();
            try {
                for (int i = 0; i < cards.length(); i++) {
                    JSONObject cj = cards.getJSONObject(i);
                    String store = cj.getString("store");
                    String cardId = cj.getString("cardId");
                    if (store.isEmpty() || store.length() > 500 || cardId.length() > 20000) {
                        throw new FormatException("Некорректные поля карты в манифесте");
                    }
                    if (!cj.has("images")) {
                        continue;
                    }
                    JSONArray imgs = cj.getJSONArray("images");
                    if (imgs.length() > 3) {
                        throw new FormatException("Слишком много изображений у карты");
                    }
                    for (int k = 0; k < imgs.length(); k++) {
                        JSONObject entry = imgs.getJSONObject(k);
                        int idx = entry.getInt("index");
                        String sha = entry.getString("sha256");
                        long size = entry.getLong("size");
                        if (!hashHexOk(sha) || idx < 0 || idx >= MAX_CARDS * 3 || size <= 0 || size > MAX_IMAGE_BYTES) {
                            throw new FormatException("Некорректное описание изображения");
                        }
                        if (expectedBlobHashes.put(idx, sha.toLowerCase(Locale.ROOT)) != null) {
                            throw new FormatException("Дублирующийся индекс изображения");
                        }
                    }
                }
            } catch (JSONException e) {
                throw new FormatException("Некорректная структура манифеста карт", e);
            }

            int blobCount = raf.readInt();
            if (blobCount < 0 || blobCount > MAX_CARDS * 3 || blobCount != expectedBlobHashes.size()) {
                throw new FormatException("Несовпадение числа вложений и манифеста");
            }

            long[] offsets = new long[blobCount];
            int[] lengths = new int[blobCount];
            for (int b = 0; b < blobCount; b++) {
                int len = raf.readInt();
                if (len <= 0 || len > MAX_IMAGE_BYTES || raf.length() - raf.getFilePointer() - 32 < len) {
                    throw new FormatException("Повреждён блок изображений контейнера");
                }
                offsets[b] = raf.getFilePointer();
                lengths[b] = len;
                raf.seek(raf.getFilePointer() + len);
            }
            if (raf.getFilePointer() != fileLen - 32) {
                throw new FormatException("Лишние данные после блоков изображений");
            }

            // 3. Verify each blob's SHA-256 against manifest entry
            for (Map.Entry<Integer, String> entry : expectedBlobHashes.entrySet()) {
                int idx = entry.getKey();
                if (idx < 0 || idx >= blobCount) {
                    throw new FormatException("Ссылка на несуществующее вложение");
                }
                String actual = sha256Region(raf, offsets[idx], lengths[idx]);
                if (!actual.equals(entry.getValue())) {
                    throw new FormatException("Контрольная сумма вложения не совпадает");
                }
            }

            ParsedContainer parsed = new ParsedContainer();
            parsed.manifest = manifest;
            parsed.blobOffsets = offsets;
            parsed.blobLengths = lengths;
            return parsed;
        }
    }

    private static byte[] readBlobAt(RandomAccessFile raf, long offset, int length) throws IOException {
        byte[] data = new byte[length];
        raf.seek(offset);
        raf.readFully(data);
        return data;
    }

    private static byte[] inflateBounded(byte[] compressed, int maxBytes) throws IOException, FormatException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (InflaterInputStream in = new InflaterInputStream(new java.io.ByteArrayInputStream(compressed))) {
            byte[] buf = new byte[8192];
            int n;
            int total = 0;
            while ((n = in.read(buf)) != -1) {
                total += n;
                if (total > maxBytes) {
                    throw new FormatException("Распакованный манифест слишком большой");
                }
                out.write(buf, 0, n);
            }
        } catch (FormatException e) {
            throw e;
        } catch (IOException e) {
            throw new FormatException("Не удалось распаковать манифест CardHolder", e);
        }
        return out.toByteArray();
    }

    private static void copyStream(java.io.InputStream in, OutputStream out, int expectedLen) throws IOException {
        byte[] buf = new byte[32 * 1024];
        int copied = 0;
        int n;
        while (copied < expectedLen && (n = in.read(buf, 0, Math.min(buf.length, expectedLen - copied))) != -1) {
            out.write(buf, 0, n);
            copied += n;
        }
        if (copied != expectedLen) {
            throw new IOException("Blob copy incomplete");
        }
    }

    private static void writeImageBytes(Context context, int cardId, ImageLocationType type, byte[] bytes) throws IOException {
        File outFile = Utils.retrieveCardImageAsFile(context, Utils.getCardImageFileName(cardId, type));
        try (FileOutputStream out = new FileOutputStream(outFile)) {
            out.write(bytes);
        }
    }

    private static File imageFile(Context context, int cardId, ImageLocationType type) {
        return Utils.retrieveCardImageAsFile(context, Utils.getCardImageFileName(cardId, type));
    }

    private static byte[] readAssetBytes(Context context, String assetPath) {
        try (java.io.InputStream in = context.getAssets().open(assetPath)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
                if (out.size() > MAX_IMAGE_BYTES) {
                    return null;
                }
            }
            return out.toByteArray();
        } catch (IOException e) {
            return null;
        }
    }

    private static String keyFor(String store, String cardId) {
        return (store != null ? store.trim() : "") + SEP + (cardId != null ? cardId : "");
    }

    private static MessageDigest newSha256() throws IOException {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IOException("SHA-256 unavailable", e);
        }
    }

    private static String sha256Hex(File file) throws IOException {
        MessageDigest md = newSha256();
        try (FileInputStream in = new FileInputStream(file)) {
            byte[] buf = new byte[32 * 1024];
            int n;
            while ((n = in.read(buf)) != -1) {
                md.update(buf, 0, n);
            }
        }
        return hex(md.digest());
    }

    private static String sha256Hex(byte[] bytes) throws IOException {
        MessageDigest md = newSha256();
        md.update(bytes);
        return hex(md.digest());
    }

    private static String sha256Region(RandomAccessFile raf, long offset, int length) throws IOException {
        MessageDigest md = newSha256();
        raf.seek(offset);
        int remaining = length;
        byte[] buf = new byte[32 * 1024];
        while (remaining > 0) {
            int n = raf.read(buf, 0, Math.min(buf.length, remaining));
            if (n < 0) {
                throw new IOException("Unexpected EOF while hashing blob");
            }
            md.update(buf, 0, n);
            remaining -= n;
        }
        return hex(md.digest());
    }

    private static String hex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(String.format(Locale.ROOT, "%02x", b & 0xFF));
        }
        return sb.toString();
    }

    private static boolean hashHexOk(String s) {
        return s != null && s.matches("[0-9a-fA-F]{64}");
    }

    private static boolean bitmapsSimilar(Bitmap a, Bitmap b) {
        Bitmap sa = Bitmap.createScaledBitmap(a, 32, 32, true);
        Bitmap sb = Bitmap.createScaledBitmap(b, 32, 32, true);
        int[] pa = new int[32 * 32];
        int[] pb = new int[32 * 32];
        sa.getPixels(pa, 0, 32, 0, 0, 32, 32);
        sb.getPixels(pb, 0, 32, 0, 0, 32, 32);
        long sum = 0;
        int count = 0;
        for (int i = 0; i < pa.length; i++) {
            int ca = pa[i];
            int cb = pb[i];
            sum += Math.abs(android.graphics.Color.red(ca) - android.graphics.Color.red(cb));
            sum += Math.abs(android.graphics.Color.green(ca) - android.graphics.Color.green(cb));
            sum += Math.abs(android.graphics.Color.blue(ca) - android.graphics.Color.blue(cb));
            count += 3;
        }
        return ((double) sum / count) < 6.0;
    }

    private static final class CatalogLookup {
        private final Context context;
        private final Map<String, StocardCompany> byNormName = new HashMap<>();

        CatalogLookup(Context context) {
            this.context = context.getApplicationContext();
            List<StocardCompany> all = StocardCompanyCatalog.get(this.context);
            for (StocardCompany c : all) {
                String key = StocardCompanyCatalog.normalizeSearch(c.name);
                if (key.isEmpty()) {
                    continue;
                }
                StocardCompany prev = byNormName.get(key);
                if (prev == null || (c.regions.contains("RU") && !prev.regions.contains("RU"))) {
                    byNormName.put(key, c);
                }
            }
        }

        StocardCompany findCompany(String store) {
            if (store == null) {
                return null;
            }
            return byNormName.get(StocardCompanyCatalog.normalizeSearch(store));
        }

        Bitmap loadLogoBitmap(String logoFile) {
            if (logoFile == null) {
                return null;
            }
            try (java.io.InputStream in = context.getAssets().open("company_logos/" + logoFile)) {
                return BitmapFactory.decodeStream(in);
            } catch (IOException e) {
                return null;
            }
        }
    }
}
