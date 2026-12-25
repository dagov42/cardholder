package protect.card_locker.backup;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import protect.card_locker.importexport.CardHolderFileFormat;

/**
 * Google Drive REST API v3 client for CardHolder automatic backups in the hidden appDataFolder space.
 * Uses plain HTTPS with an OAuth2 Bearer token obtained via Google Play services GoogleAuthUtil.
 */
public final class GoogleDriveBackup {
    public static final String OAUTH_SCOPE = "https://www.googleapis.com/auth/drive.appdata";
    public static final String AUTH_TOKEN_TYPE = "oauth2:" + OAUTH_SCOPE;
    public static final String BACKUP_PREFIX = "cardholder_backup_";
    public static final String BACKUP_SUFFIX = ".cardholder";
    public static final int KEEP_BACKUPS = 3;
    public static final long MAX_BACKUP_BYTES = 512L * 1024 * 1024;

    private static final String API_FILES = "https://www.googleapis.com/drive/v3/files";
    private static final String UPLOAD_FILES = "https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart&fields=id,name,size,modifiedTime,sha256Checksum";
    private static final String LIST_FIELDS = "files(id,name,size,modifiedTime,sha256Checksum),nextPageToken";
    private static final int CONNECT_TIMEOUT_MS = 20000;
    private static final int READ_TIMEOUT_MS = 60000;
    private static final int UPLOAD_READ_TIMEOUT_MS = 180000;
    private static final int MAX_ERROR_TEXT = 220;

    private static final Comparator<DriveBackupFile> NEWEST_FIRST = new Comparator<DriveBackupFile>() {
        @Override
        public int compare(DriveBackupFile a, DriveBackupFile b) {
            String ta = a.modifiedTime != null ? a.modifiedTime : "";
            String tb = b.modifiedTime != null ? b.modifiedTime : "";
            return tb.compareTo(ta);
        }
    };

    public static final class DriveBackupFile {
        public final String id;
        public final String name;
        public final long sizeBytes;
        public final String modifiedTime;
        public final String sha256Checksum;

        public DriveBackupFile(String id, String name, long sizeBytes, String modifiedTime, String sha256Checksum) {
            this.id = id;
            this.name = name;
            this.sizeBytes = sizeBytes;
            this.modifiedTime = modifiedTime;
            this.sha256Checksum = sha256Checksum;
        }
    }

    public static final class UnauthorizedException extends IOException {
        public UnauthorizedException(String message) {
            super(message);
        }
    }

    public GoogleDriveBackup() {
    }

    public static String buildBackupFileName(long timestampMs) {
        SimpleDateFormat sdf = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US);
        return BACKUP_PREFIX + sdf.format(new Date(timestampMs)) + BACKUP_SUFFIX;
    }

    public static boolean isBackupFileName(String name) {
        return name != null && name.startsWith(BACKUP_PREFIX) && name.endsWith(BACKUP_SUFFIX);
    }

    public static List<DriveBackupFile> parseFileList(String json) throws JSONException {
        List<DriveBackupFile> list = new ArrayList<>();
        JSONObject root = new JSONObject(json);
        JSONArray files = root.optJSONArray("files");
        if (files != null) {
            for (int i = 0; i < files.length(); i++) {
                JSONObject o = files.getJSONObject(i);
                String id = o.optString("id", "");
                String name = o.optString("name", "");
                if (id.isEmpty() || !isBackupFileName(name)) {
                    continue;
                }
                long size = 0;
                Object sizeObj = o.opt("size");
                if (sizeObj instanceof Number) {
                    size = ((Number) sizeObj).longValue();
                } else if (sizeObj != null) {
                    try {
                        size = Long.parseLong(sizeObj.toString());
                    } catch (NumberFormatException ignored) {
                    }
                }
                String modified = o.isNull("modifiedTime") ? "" : o.optString("modifiedTime", "");
                String sha = o.isNull("sha256Checksum") ? null : o.optString("sha256Checksum", null);
                if (sha != null && sha.isEmpty()) {
                    sha = null;
                }
                list.add(new DriveBackupFile(id, name, size, modified, sha));
            }
        }
        Collections.sort(list, NEWEST_FIRST);
        return list;
    }

    public static List<String> selectFileIdsToPrune(List<DriveBackupFile> sortedNewestFirst, int keep) {
        List<String> toDelete = new ArrayList<>();
        if (sortedNewestFirst == null || keep < 0) {
            return toDelete;
        }
        for (int i = keep; i < sortedNewestFirst.size(); i++) {
            DriveBackupFile f = sortedNewestFirst.get(i);
            if (isBackupFileName(f.name) && f.id != null && !f.id.isEmpty()) {
                toDelete.add(f.id);
            }
        }
        return toDelete;
    }

    public static byte[] buildMultipartPrefix(String boundary, String metadataJson) {
        String s = "--" + boundary + "\r\n"
                + "Content-Type: application/json; charset=UTF-8\r\n\r\n"
                + metadataJson + "\r\n"
                + "--" + boundary + "\r\n"
                + "Content-Type: " + CardHolderFileFormat.MIME_TYPE + "\r\n"
                + "Content-Transfer-Encoding: binary\r\n\r\n";
        return s.getBytes(StandardCharsets.UTF_8);
    }

    public static byte[] buildMultipartSuffix(String boundary) {
        return ("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8);
    }

    public static String buildMetadataJson(String remoteName) throws JSONException {
        JSONObject o = new JSONObject();
        o.put("name", remoteName);
        o.put("parents", new JSONArray().put("appDataFolder"));
        o.put("description", "CardHolder backup (.cardholder with SHA-256 integrity)");
        return o.toString();
    }

    public List<DriveBackupFile> listBackups(String accessToken) throws IOException {
        List<DriveBackupFile> all = new ArrayList<>();
        String pageToken = null;
        for (int page = 0; page < 5; page++) {
            String q = "trashed = false and name contains '" + BACKUP_PREFIX + "'";
            StringBuilder url = new StringBuilder(API_FILES)
                    .append("?spaces=appDataFolder&pageSize=50&fields=")
                    .append(URLEncoder.encode(LIST_FIELDS, StandardCharsets.UTF_8.name()))
                    .append("&q=").append(URLEncoder.encode(q, StandardCharsets.UTF_8.name()));
            if (pageToken != null && !pageToken.isEmpty()) {
                url.append("&pageToken=").append(URLEncoder.encode(pageToken, StandardCharsets.UTF_8.name()));
            }
            HttpURLConnection conn = openConnection(url.toString(), "GET", accessToken, READ_TIMEOUT_MS);
            try {
                int code = conn.getResponseCode();
                String body = readBody(code == 200 ? conn.getInputStream() : conn.getErrorStream());
                if (code == 401) {
                    throw new UnauthorizedException("Google Drive token expired (401)");
                }
                if (code != 200) {
                    throw buildHttpError(code, body, "список резервных копий");
                }
                JSONObject root = new JSONObject(body);
                List<DriveBackupFile> pageList = parseFileList(body);
                all.addAll(pageList);
                pageToken = root.optString("nextPageToken", null);
                if (pageToken == null || pageToken.isEmpty()) {
                    break;
                }
            } catch (JSONException e) {
                throw new IOException("Некорректный ответ Google Диска", e);
            } finally {
                conn.disconnect();
            }
        }
        Collections.sort(all, NEWEST_FIRST);
        return all;
    }

    public DriveBackupFile uploadBackup(String accessToken, File backupFile, String remoteName) throws IOException {
        String boundary = "cardholder_" + Long.toHexString(System.nanoTime());
        byte[] prefix;
        try {
            prefix = buildMultipartPrefix(boundary, buildMetadataJson(remoteName));
        } catch (JSONException e) {
            throw new IOException("Не удалось сформировать метаданные резервной копии", e);
        }
        byte[] suffix = buildMultipartSuffix(boundary);
        long mediaLen = backupFile.length();
        long totalLen = (long) prefix.length + mediaLen + suffix.length;

        HttpURLConnection conn = openConnection(UPLOAD_FILES, "POST", accessToken, UPLOAD_READ_TIMEOUT_MS);
        try {
            conn.setDoOutput(true);
            conn.setFixedLengthStreamingMode(totalLen);
            conn.setRequestProperty("Content-Type", "multipart/related; boundary=" + boundary);
            try (OutputStream out = new BufferedOutputStream(conn.getOutputStream(), 32 * 1024)) {
                out.write(prefix);
                try (BufferedInputStream in = new BufferedInputStream(new FileInputStream(backupFile))) {
                    byte[] buf = new byte[32 * 1024];
                    int n;
                    while ((n = in.read(buf)) != -1) {
                        out.write(buf, 0, n);
                    }
                }
                out.write(suffix);
                out.flush();
            }

            int code = conn.getResponseCode();
            String body = readBody(code == 200 ? conn.getInputStream() : conn.getErrorStream());
            if (code == 401) {
                throw new UnauthorizedException("Google Drive token expired (401)");
            }
            if (code != 200 && code != 201) {
                throw buildHttpError(code, body, "загрузка резервной копии");
            }
            try {
                JSONObject o = new JSONObject(body);
                String id = o.getString("id");
                String name = o.optString("name", remoteName);
                long size = o.has("size") ? Long.parseLong(o.getString("size")) : mediaLen;
                String sha = o.optString("sha256Checksum", null);
                if (sha != null && sha.isEmpty()) {
                    sha = null;
                }
                return new DriveBackupFile(id, name, size, o.optString("modifiedTime", ""), sha);
            } catch (JSONException | NumberFormatException e) {
                throw new IOException("Некорректный ответ при загрузке на Google Диск", e);
            }
        } finally {
            conn.disconnect();
        }
    }

    public void pruneOldBackups(String accessToken, List<DriveBackupFile> allSortedNewestFirst, int keep) throws IOException {
        List<String> ids = selectFileIdsToPrune(allSortedNewestFirst, keep);
        for (String id : ids) {
            deleteFile(accessToken, id);
        }
    }

    public void deleteFile(String accessToken, String fileId) throws IOException {
        HttpURLConnection conn = openConnection(API_FILES + "/" + URLEncoder.encode(fileId, StandardCharsets.UTF_8.name()),
                "DELETE", accessToken, READ_TIMEOUT_MS);
        try {
            int code = conn.getResponseCode();
            if (code == 401) {
                throw new UnauthorizedException("Google Drive token expired (401)");
            }
            if (code != 204 && code != 200 && code != 404) {
                throw buildHttpError(code, readBody(conn.getErrorStream()), "удаление старой копии");
            }
        } finally {
            conn.disconnect();
        }
    }

    public File downloadBackup(String accessToken, DriveBackupFile item, File targetDir) throws IOException {
        if (!targetDir.exists() && !targetDir.mkdirs()) {
            throw new IOException("Не удалось создать папку кэша для резервной копии");
        }
        File target = new File(targetDir, "cardholder_restore_latest.cardholder");
        File part = new File(targetDir, "cardholder_restore_latest.part");
        //noinspection ResultOfMethodCallIgnored
        part.delete();

        String url = API_FILES + "/" + URLEncoder.encode(item.id, StandardCharsets.UTF_8.name()) + "?alt=media";
        HttpURLConnection conn = null;
        try {
            for (int redirects = 0; redirects <= 3; redirects++) {
                conn = openConnection(url, "GET", accessToken, UPLOAD_READ_TIMEOUT_MS);
                int code = conn.getResponseCode();
                if (code == HttpURLConnection.HTTP_MOVED_PERM || code == HttpURLConnection.HTTP_MOVED_TEMP
                        || code == HttpURLConnection.HTTP_SEE_OTHER || code == 307 || code == 308) {
                    String loc = conn.getHeaderField("Location");
                    conn.disconnect();
                    conn = null;
                    if (loc == null || !isAllowedGoogleRedirect(loc)) {
                        throw new IOException("Недоверенный адрес перенаправления Google Диска");
                    }
                    url = loc;
                    continue;
                }
                if (code == 401) {
                    throw new UnauthorizedException("Google Drive token expired (401)");
                }
                if (code != 200) {
                    throw buildHttpError(code, readBody(conn.getErrorStream()), "скачивание резервной копии");
                }

                try (InputStream in = new BufferedInputStream(conn.getInputStream());
                     FileOutputStream out = new FileOutputStream(part)) {
                    byte[] buf = new byte[32 * 1024];
                    int n;
                    long total = 0;
                    while ((n = in.read(buf)) != -1) {
                        total += n;
                        if (total > MAX_BACKUP_BYTES) {
                            throw new IOException("Файл резервной копии слишком большой");
                        }
                        out.write(buf, 0, n);
                    }
                    out.getFD().sync();
                }
                break;
            }
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }

        if (!part.isFile() || part.length() <= 0 || (item.sizeBytes > 0 && part.length() != item.sizeBytes)) {
            //noinspection ResultOfMethodCallIgnored
            part.delete();
            throw new IOException("Скачанная резервная копия неполная");
        }
        if (item.sha256Checksum != null && !item.sha256Checksum.equalsIgnoreCase(sha256Hex(part))) {
            //noinspection ResultOfMethodCallIgnored
            part.delete();
            throw new IOException("Контрольная сумма SHA‑256 скачанного файла не совпадает с данными Google Диска");
        }
        if (!CardHolderFileFormat.isNativeFile(part)) {
            //noinspection ResultOfMethodCallIgnored
            part.delete();
            throw new IOException("Скачанный файл не является файлом CardHolder (.cardholder)");
        }
        if (target.exists() && !target.delete()) {
            //noinspection ResultOfMethodCallIgnored
            part.delete();
            throw new IOException("Не удалось заменить файл резервной копии в кэше");
        }
        if (!part.renameTo(target)) {
            //noinspection ResultOfMethodCallIgnored
            part.delete();
            throw new IOException("Не удалось подготовить скачанную копию");
        }
        return target;
    }

    private static boolean isAllowedGoogleRedirect(String loc) {
        if (!loc.startsWith("https://")) {
            return false;
        }
        try {
            String host = new URL(loc).getHost().toLowerCase(Locale.ROOT);
            return host.endsWith(".googleapis.com") || host.endsWith(".googleusercontent.com")
                    || host.endsWith(".google.com") || host.equals("googleapis.com") || host.equals("google.com");
        } catch (Exception e) {
            return false;
        }
    }

    private static HttpURLConnection openConnection(String url, String method, String token, int readTimeout) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setRequestMethod(method);
        conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
        conn.setReadTimeout(readTimeout);
        conn.setUseCaches(false);
        conn.setInstanceFollowRedirects(false);
        conn.setRequestProperty("Authorization", "Bearer " + token);
        conn.setRequestProperty("Accept", "application/json");
        return conn;
    }

    private static String readBody(InputStream in) throws IOException {
        if (in == null) {
            return "";
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (BufferedInputStream bis = new BufferedInputStream(in)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = bis.read(buf)) != -1) {
                out.write(buf, 0, n);
                if (out.size() > 2 * 1024 * 1024) {
                    break;
                }
            }
        } catch (IOException ignored) {
        }
        return out.toString(StandardCharsets.UTF_8.name());
    }

    private static IOException buildHttpError(int code, String body, String action) {
        String detail = null;
        if (body != null && !body.isEmpty()) {
            try {
                JSONObject root = new JSONObject(body);
                JSONObject err = root.optJSONObject("error");
                if (err != null) {
                    detail = err.optString("message", null);
                }
            } catch (JSONException ignored) {
            }
        }
        String suffix;
        if (detail != null && !detail.trim().isEmpty()) {
            String d = detail.trim();
            if (d.length() > MAX_ERROR_TEXT) {
                d = d.substring(0, MAX_ERROR_TEXT);
            }
            suffix = ": " + d;
        } else {
            suffix = "";
        }
        String ruAction;
        if (code == 403 && body != null && body.contains("storageQuotaExceeded")) {
            return new IOException("Недостаточно свободного места на Google Диске");
        }
        if (code == 403) {
            return new IOException("Google Диск отклонил доступ (HTTP 403). Возможно, доступ был отозван или отключён" + suffix);
        }
        if (code >= 500) {
            return new IOException("Сервис Google Диск временно недоступен (HTTP " + code + ")" + suffix);
        }
        return new IOException("Ошибка при операции «" + action + "» (HTTP " + code + ")" + suffix);
    }

    private static String sha256Hex(File file) throws IOException {
        MessageDigest md;
        try {
            md = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IOException("SHA-256 недоступен", e);
        }
        try (InputStream in = new BufferedInputStream(new FileInputStream(file))) {
            byte[] buf = new byte[32 * 1024];
            int n;
            while ((n = in.read(buf)) != -1) {
                md.update(buf, 0, n);
            }
        }
        StringBuilder sb = new StringBuilder(64);
        for (byte b : md.digest()) {
            sb.append(String.format(Locale.ROOT, "%02x", b & 0xFF));
        }
        return sb.toString();
    }
}
