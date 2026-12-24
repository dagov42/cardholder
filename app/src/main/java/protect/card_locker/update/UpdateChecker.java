package protect.card_locker.update;

import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.net.Uri;
import android.os.Build;
import android.util.Log;

import androidx.core.content.FileProvider;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class UpdateChecker {
    public static final String GITHUB_OWNER = "dagov42";
    public static final String GITHUB_REPO = "cardholder";
    public static final String LATEST_RELEASE_URL =
            "https://api.github.com/repos/" + GITHUB_OWNER + "/" + GITHUB_REPO + "/releases/latest";
    public static final String APK_MIME = "application/vnd.android.package-archive";

    private static final String TAG = "UpdateChecker";
    private static final int TIMEOUT_MS = 20000;
    private static final Pattern VERSION_PATTERN = Pattern.compile("(\\d+)(?:\\.(\\d+))?(?:\\.(\\d+))?(?:\\.(\\d+))?");
    private static final Pattern HEX64_PATTERN = Pattern.compile("^[0-9a-fA-F]{64}$");
    private static final Pattern UPDATE_NAME_PATTERN = Pattern.compile("cardholder-update(-[a-z0-9]{1,16})?\\.apk");
    private static final Pattern SUMS_LINE_PATTERN = Pattern.compile("^([0-9a-fA-F]{64})\\s+\\*?(\\S.*?)\\s*$");

    public interface ProgressCallback {
        void onProgress(int percent);
    }

    public static final class ReleaseInfo {
        public final String tagName;
        public final String version;
        public final String apkUrl;
        public final String apkApiUrl;
        public final String apkName;
        public final long sizeBytes;
        public final String digestSha256;
        public final String hashUrl;
        public final String hashApiUrl;
        public final String sumsUrl;
        public final String sumsApiUrl;
        public final String notes;
        public final String htmlUrl;

        public ReleaseInfo(String tagName, String version, String apkUrl, String apkApiUrl, String apkName,
                           long sizeBytes, String digestSha256, String hashUrl, String hashApiUrl,
                           String sumsUrl, String sumsApiUrl, String notes, String htmlUrl) {
            this.tagName = tagName;
            this.version = version;
            this.apkUrl = apkUrl;
            this.apkApiUrl = apkApiUrl;
            this.apkName = apkName;
            this.sizeBytes = sizeBytes;
            this.digestSha256 = digestSha256;
            this.hashUrl = hashUrl;
            this.hashApiUrl = hashApiUrl;
            this.sumsUrl = sumsUrl;
            this.sumsApiUrl = sumsApiUrl;
            this.notes = notes;
            this.htmlUrl = htmlUrl;
        }
    }

    public static final class DownloadedApk {
        public final File file;
        public final String expectedSha256;

        public DownloadedApk(File file, String expectedSha256) {
            this.file = file;
            this.expectedSha256 = expectedSha256;
        }
    }

    private UpdateChecker() {
    }

    public static boolean nameOk(String fileName) {
        return fileName != null && UPDATE_NAME_PATTERN.matcher(fileName).matches();
    }

    public static boolean hashOk(String sha256) {
        return sha256 != null && HEX64_PATTERN.matcher(sha256).matches();
    }

    public static String readChecksum(String text) {
        if (text == null) {
            return null;
        }
        String trimmed = text.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        String first = trimmed.split("\\s+")[0];
        return hashOk(first) ? first.toLowerCase(Locale.ROOT) : null;
    }

    public static String hashFromSums(String text, String apkName) {
        if (text == null || apkName == null) {
            return null;
        }
        for (String line : text.split("\\r?\\n")) {
            Matcher m = SUMS_LINE_PATTERN.matcher(line.trim());
            if (m.matches() && m.group(2).equals(apkName)) {
                return m.group(1).toLowerCase(Locale.ROOT);
            }
        }
        return null;
    }

    public static ReleaseInfo parseReleaseJson(String json) throws JSONException {
        JSONObject root = new JSONObject(json);
        String tag = root.optString("tag_name", "").trim();
        if (tag.isEmpty()) {
            throw new JSONException("Release tag_name is empty");
        }

        JSONArray assets = root.optJSONArray("assets");
        JSONObject bestApk = null;
        JSONObject bestHash = null;
        JSONObject sums = null;

        if (assets != null) {
            for (int i = 0; i < assets.length(); i++) {
                JSONObject a = assets.getJSONObject(i);
                String name = a.optString("name", "");
                String lower = name.toLowerCase(Locale.ROOT);
                if (lower.equals("cardholder.apk")) {
                    bestApk = a;
                } else if (bestApk == null && lower.endsWith(".apk")) {
                    bestApk = a;
                }
                if (lower.matches("sha256sums")) {
                    sums = a;
                }
            }
            if (bestApk != null) {
                String expectedHashName = bestApk.optString("name", "") + ".sha256";
                for (int i = 0; i < assets.length(); i++) {
                    JSONObject a = assets.getJSONObject(i);
                    if (a.optString("name", "").equals(expectedHashName)) {
                        bestHash = a;
                        break;
                    }
                }
            }
        }

        if (bestApk == null) {
            throw new JSONException("Release has no .apk asset");
        }
        if (bestHash == null && sums == null) {
            throw new JSONException("Release has neither SHA256SUMS nor per-APK .sha256 asset");
        }

        String apkUrl = bestApk.getString("browser_download_url");
        String apkApiUrl = bestApk.optString("url", null);
        String apkName = new File(bestApk.optString("name", "cardholder.apk")).getName();
        if (!apkUrl.startsWith("https://")) {
            throw new JSONException("APK download URL must use HTTPS");
        }

        String digestHex = null;
        String digest = bestApk.optString("digest", "");
        if (digest.toLowerCase(Locale.ROOT).startsWith("sha256:")) {
            String hex = digest.substring(7);
            if (hashOk(hex)) {
                digestHex = hex.toLowerCase(Locale.ROOT);
            }
        }

        String hashUrl = bestHash != null ? httpsOrNull(bestHash.optString("browser_download_url", null)) : null;
        String hashApiUrl = bestHash != null ? httpsOrNull(bestHash.optString("url", null)) : null;
        String sumsUrl = sums != null ? httpsOrNull(sums.optString("browser_download_url", null)) : null;
        String sumsApiUrl = sums != null ? httpsOrNull(sums.optString("url", null)) : null;

        return new ReleaseInfo(
                tag,
                normalizeVersionString(tag),
                apkUrl,
                httpsOrNull(apkApiUrl),
                apkName,
                bestApk.optLong("size", -1),
                digestHex,
                hashUrl,
                hashApiUrl,
                sumsUrl,
                sumsApiUrl,
                root.optString("body", ""),
                root.optString("html_url", "")
        );
    }

    private static String httpsOrNull(String url) {
        return url != null && url.startsWith("https://") ? url : null;
    }

    private static String normalizeVersionString(String tag) {
        String v = tag.trim();
        if (v.startsWith("v") || v.startsWith("V")) {
            v = v.substring(1).trim();
        }
        return v;
    }

    public static boolean isNewerVersion(String remoteVersion, String currentVersion) {
        int[] r = parseVersionParts(remoteVersion);
        int[] c = parseVersionParts(currentVersion);
        if (r == null || c == null) {
            return false;
        }
        for (int i = 0; i < 4; i++) {
            if (r[i] != c[i]) {
                return r[i] > c[i];
            }
        }
        return false;
    }

    private static int[] parseVersionParts(String value) {
        if (value == null) {
            return null;
        }
        String cleaned = value.trim();
        if (cleaned.startsWith("v") || cleaned.startsWith("V")) {
            cleaned = cleaned.substring(1);
        }
        Matcher m = VERSION_PATTERN.matcher(cleaned);
        if (!m.find()) {
            return null;
        }
        int[] parts = new int[4];
        for (int i = 1; i <= 4; i++) {
            String g = m.group(i);
            parts[i - 1] = g != null ? Integer.parseInt(g) : 0;
        }
        return parts;
    }

    public static ReleaseInfo fetchLatestRelease() throws IOException, JSONException {
        String body = httpGetText(LATEST_RELEASE_URL, "application/vnd.github+json");
        return parseReleaseJson(body);
    }

    /**
     * Expected SHA-256 from the release checksum files (per-APK .sha256 with SHA256SUMS cross-check,
     * API asset URL fallbacks like openGym). Never returns a missing/unverified hash.
     */
    public static String fetchExpectedSha256(ReleaseInfo info) throws IOException {
        String fromHashFile = null;
        if (info.hashUrl != null) {
            fromHashFile = readChecksumQuietly(httpGetTextOrNull(info.hashUrl, "text/plain"));
        }
        if (fromHashFile == null && info.hashApiUrl != null) {
            fromHashFile = readChecksumQuietly(httpGetTextOrNull(info.hashApiUrl, "application/octet-stream"));
        }

        String fromSums = null;
        if (info.sumsUrl != null) {
            fromSums = sumsTextToHashQuietly(httpGetTextOrNull(info.sumsUrl, "text/plain"), info.apkName);
        }
        if (fromSums == null && info.sumsApiUrl != null) {
            fromSums = sumsTextToHashQuietly(httpGetTextOrNull(info.sumsApiUrl, "application/octet-stream"), info.apkName);
        }

        String expected;
        if (fromHashFile != null && fromSums != null) {
            if (!fromHashFile.equals(fromSums)) {
                throw new SecurityException(".sha256 and SHA256SUMS disagree for " + info.apkName);
            }
            expected = fromHashFile;
        } else if (fromHashFile != null) {
            expected = fromHashFile;
        } else {
            expected = fromSums;
        }

        if (!hashOk(expected)) {
            throw new SecurityException("SHA256SUMS checksum is required and could not be read for " + info.apkName);
        }
        expected = expected.toLowerCase(Locale.ROOT);
        if (info.digestSha256 != null && !info.digestSha256.equals(expected)) {
            throw new SecurityException("SHA256SUMS checksum disagrees with GitHub asset digest");
        }
        return expected;
    }

    private static String readChecksumQuietly(String text) {
        return text != null ? readChecksum(text) : null;
    }

    private static String sumsTextToHashQuietly(String text, String apkName) {
        return text != null ? hashFromSums(text, apkName) : null;
    }

    private static String httpGetTextOrNull(String url, String accept) {
        try {
            return httpGetText(url, accept);
        } catch (Exception e) {
            Log.w(TAG, "Checksum fetch failed from " + url + ": " + e.getMessage());
            return null;
        }
    }

    public static DownloadedApk downloadApk(Context context, ReleaseInfo info, ProgressCallback callback) throws IOException {
        final String expectedSha = fetchExpectedSha256(info);

        File dir = new File(context.getCacheDir(), "updates");
        if (!dir.exists() && !dir.mkdirs()) {
            throw new IOException("Unable to create updates cache directory");
        }
        String fileName = "cardholder-update-" + expectedSha.substring(0, 12) + ".apk";
        if (!nameOk(fileName)) {
            throw new SecurityException("Unexpected update file name");
        }
        File target = new File(dir, fileName);

        if (target.isFile() && target.length() > 0) {
            try {
                verifyBeforeInstall(context, target, expectedSha);
                if (callback != null) {
                    callback.onProgress(100);
                }
                return new DownloadedApk(target, expectedSha);
            } catch (SecurityException e) {
                Log.w(TAG, "Cached update APK failed verification, will download afresh", e);
                //noinspection ResultOfMethodCallIgnored
                target.delete();
            }
        }

        try {
            downloadAndVerify(info.apkUrl, target, dir, info.sizeBytes, expectedSha, context, callback);
        } catch (Exception firstError) {
            if (info.apkApiUrl == null) {
                if (firstError instanceof IOException) {
                    throw (IOException) firstError;
                }
                throw new SecurityException(firstError.getMessage(), firstError);
            }
            Log.w(TAG, "Browser download link failed, retrying GitHub API asset URL", firstError);
            downloadAndVerify(info.apkApiUrl, target, dir, info.sizeBytes, expectedSha, context, callback);
        }

        return new DownloadedApk(target, expectedSha);
    }

    private static void downloadAndVerify(String startUrl, File target, File dir, long sizeHint,
                                          String expectedSha, Context context, ProgressCallback callback) throws IOException {
        File part = new File(dir, target.getName() + ".part");
        //noinspection ResultOfMethodCallIgnored
        part.delete();

        String currentUrl = startUrl;
        HttpURLConnection conn = null;
        boolean completed = false;
        try {
            for (int redirects = 0; redirects <= 5; redirects++) {
                conn = openConnection(currentUrl, "application/octet-stream");
                int code = conn.getResponseCode();
                if (isRedirect(code)) {
                    String loc = conn.getHeaderField("Location");
                    conn.disconnect();
                    conn = null;
                    if (loc == null || loc.isEmpty()) {
                        throw new IOException("Redirect without Location header");
                    }
                    currentUrl = new URL(new URL(currentUrl), loc).toString();
                    continue;
                }
                if (code != HttpURLConnection.HTTP_OK) {
                    throw new IOException("APK download returned HTTP " + code);
                }

                long total = conn.getContentLengthLong();
                if (total <= 0) {
                    total = sizeHint;
                }
                try (InputStream in = new BufferedInputStream(conn.getInputStream());
                     FileOutputStream out = new FileOutputStream(part)) {
                    byte[] buffer = new byte[32 * 1024];
                    long downloaded = 0;
                    int read;
                    int lastPercent = -1;
                    while ((read = in.read(buffer)) != -1) {
                        out.write(buffer, 0, read);
                        downloaded += read;
                        if (callback != null && total > 0) {
                            int percent = (int) Math.min(100, (downloaded * 100) / total);
                            if (percent != lastPercent) {
                                lastPercent = percent;
                                callback.onProgress(percent);
                            }
                        }
                    }
                    out.getFD().sync();
                }
                completed = true;
                break;
            }
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }

        if (!completed || !part.isFile() || part.length() == 0) {
            //noinspection ResultOfMethodCallIgnored
            part.delete();
            throw new IOException("Downloaded APK file is incomplete");
        }

        if (!expectedSha.equalsIgnoreCase(sha256Hex(part))) {
            //noinspection ResultOfMethodCallIgnored
            part.delete();
            throw new SecurityException("SHA-256 mismatch: the download may be corrupted or tampered with");
        }

        if (target.exists() && !target.delete()) {
            //noinspection ResultOfMethodCallIgnored
            part.delete();
            throw new IOException("Unable to replace old update APK");
        }
        if (!part.renameTo(target)) {
            //noinspection ResultOfMethodCallIgnored
            part.delete();
            throw new IOException("Unable to finalize downloaded APK file");
        }

        try {
            verifyBeforeInstall(context, target, expectedSha);
        } catch (SecurityException e) {
            //noinspection ResultOfMethodCallIgnored
            target.delete();
            throw e;
        }
    }

    private static boolean isRedirect(int code) {
        return code == HttpURLConnection.HTTP_MOVED_PERM || code == HttpURLConnection.HTTP_MOVED_TEMP
                || code == HttpURLConnection.HTTP_SEE_OTHER || code == 307 || code == 308;
    }

    private static String httpGetText(String url, String accept) throws IOException {
        HttpURLConnection conn = null;
        String currentUrl = url;
        try {
            for (int redirects = 0; redirects <= 5; redirects++) {
                conn = openConnection(currentUrl, accept);
                int code = conn.getResponseCode();
                if (isRedirect(code)) {
                    String loc = conn.getHeaderField("Location");
                    conn.disconnect();
                    conn = null;
                    if (loc == null || loc.isEmpty()) {
                        throw new IOException("Redirect without Location header");
                    }
                    currentUrl = new URL(new URL(currentUrl), loc).toString();
                    continue;
                }
                if (code != HttpURLConnection.HTTP_OK) {
                    throw new IOException("HTTP " + code + " downloading " + url);
                }
                return readText(conn.getInputStream());
            }
            throw new IOException("Too many redirects");
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private static HttpURLConnection openConnection(String url, String accept) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(TIMEOUT_MS);
        conn.setReadTimeout(TIMEOUT_MS);
        conn.setRequestProperty("User-Agent", "CardHolder-Updater");
        if (accept != null) {
            conn.setRequestProperty("Accept", accept);
        }
        conn.setInstanceFollowRedirects(false);
        return conn;
    }

    private static String readText(InputStream in) throws IOException {
        try (BufferedInputStream bis = new BufferedInputStream(in)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            int total = 0;
            while ((n = bis.read(buf)) != -1) {
                total += n;
                if (total > 5 * 1024 * 1024) {
                    throw new IOException("Response too large");
                }
                out.write(buf, 0, n);
            }
            return out.toString(StandardCharsets.UTF_8.name());
        }
    }

    public static String sha256Hex(File file) throws IOException {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            try (InputStream in = new BufferedInputStream(new FileInputStream(file))) {
                byte[] buf = new byte[32 * 1024];
                int n;
                while ((n = in.read(buf)) != -1) {
                    md.update(buf, 0, n);
                }
            }
            return toHex(md.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IOException("SHA-256 unavailable", e);
        }
    }

    private static String toHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(String.format(Locale.ROOT, "%02x", b & 0xFF));
        }
        return sb.toString();
    }

    /** Re-checks file name, SHA-256 against SHA256SUMS-derived hash and APK signature immediately before install. */
    public static void verifyBeforeInstall(Context context, File file, String expectedSha) throws SecurityException {
        if (expectedSha == null || !hashOk(expectedSha)) {
            throw new SecurityException("SHA256SUMS checksum is required before install");
        }
        if (!nameOk(file.getName())) {
            throw new SecurityException("File is not a CardHolder update package name");
        }
        try {
            if (!expectedSha.equalsIgnoreCase(sha256Hex(file))) {
                //noinspection ResultOfMethodCallIgnored
                file.delete();
                throw new SecurityException("SHA-256 mismatch before install: file may have been modified");
            }
        } catch (IOException e) {
            throw new SecurityException("Could not hash update APK before install: " + e.getMessage(), e);
        }
        verifyApkForInstall(context, file);
    }

    public static void verifyApkForInstall(Context context, File apkFile) throws SecurityException {
        PackageManager pm = context.getPackageManager();
        String packageName = context.getPackageName();

        Set<String> installedSigs = installedCertHashes(pm, packageName);
        if (installedSigs.isEmpty()) {
            throw new SecurityException("Unable to read installed app signature");
        }

        PackageInfo archiveInfo;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            archiveInfo = pm.getPackageArchiveInfo(apkFile.getAbsolutePath(), PackageManager.GET_SIGNING_CERTIFICATES);
            if (archiveInfo == null || archiveInfo.signingInfo == null
                    || archiveInfo.signingInfo.getApkContentsSigners() == null) {
                throw new SecurityException("Downloaded file is not a valid signed APK");
            }
            Set<String> archiveSigs = new HashSet<>();
            for (Signature sig : archiveInfo.signingInfo.getApkContentsSigners()) {
                archiveSigs.add(certSha256(sig.toByteArray()));
            }
            if (!archiveInfo.packageName.equals(packageName) || !archiveSigs.equals(installedSigs)) {
                throw new SecurityException("Downloaded APK package or signature does not match CardHolder");
            }
        } else {
            //noinspection deprecation
            archiveInfo = pm.getPackageArchiveInfo(apkFile.getAbsolutePath(), PackageManager.GET_SIGNATURES);
            //noinspection deprecation
            Signature[] sigs = archiveInfo != null ? archiveInfo.signatures : null;
            if (archiveInfo == null || sigs == null || sigs.length == 0) {
                throw new SecurityException("Downloaded file is not a valid signed APK");
            }
            Set<String> archiveSigs = new HashSet<>();
            for (Signature sig : sigs) {
                archiveSigs.add(certSha256(sig.toByteArray()));
            }
            if (!archiveInfo.packageName.equals(packageName) || !archiveSigs.equals(installedSigs)) {
                throw new SecurityException("Downloaded APK package or signature does not match CardHolder");
            }
        }
    }

    private static Set<String> installedCertHashes(PackageManager pm, String packageName) throws SecurityException {
        Set<String> result = new HashSet<>();
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                PackageInfo info = pm.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES);
                if (info.signingInfo != null && info.signingInfo.getApkContentsSigners() != null) {
                    for (Signature sig : info.signingInfo.getApkContentsSigners()) {
                        result.add(certSha256(sig.toByteArray()));
                    }
                }
            } else {
                //noinspection deprecation
                PackageInfo info = pm.getPackageInfo(packageName, PackageManager.GET_SIGNATURES);
                //noinspection deprecation
                if (info.signatures != null) {
                    for (Signature sig : info.signatures) {
                        result.add(certSha256(sig.toByteArray()));
                    }
                }
            }
        } catch (PackageManager.NameNotFoundException e) {
            throw new SecurityException("Installed package info not found", e);
        }
        return result;
    }

    private static String certSha256(byte[] certBytes) throws SecurityException {
        try {
            return toHex(MessageDigest.getInstance("SHA-256").digest(certBytes));
        } catch (NoSuchAlgorithmException e) {
            throw new SecurityException("SHA-256 unavailable", e);
        }
    }

    public static Intent buildInstallIntent(Context context, File apkFile) {
        Uri uri = FileProvider.getUriForFile(context, context.getPackageName(), apkFile);
        return buildInstallIntentForUri(uri);
    }

    public static Intent buildInstallIntentForUri(Uri uri) {
        Intent intent = new Intent(Intent.ACTION_VIEW);
        intent.setDataAndType(uri, APK_MIME);
        intent.setClipData(ClipData.newRawUri("apk", uri));
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        return intent;
    }
}
