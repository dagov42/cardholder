package protect.card_locker.update;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;

import androidx.test.core.app.ApplicationProvider;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

@RunWith(RobolectricTestRunner.class)
public class UpdateCheckerTest {

    @Test
    public void versionComparisonHandlesPrefixesAndNumericSegments() {
        assertTrue(UpdateChecker.isNewerVersion("v1.0.1", "1.0.0"));
        assertTrue(UpdateChecker.isNewerVersion("1.2.0", "1.1.9"));
        assertTrue(UpdateChecker.isNewerVersion("2.0", "1.9.9"));
        assertTrue(UpdateChecker.isNewerVersion("v2.0.0", "1.9.9"));
        assertFalse(UpdateChecker.isNewerVersion("1.0.0", "1.0.0"));
        assertFalse(UpdateChecker.isNewerVersion("v1.0.0", "1.0.0"));
        assertFalse(UpdateChecker.isNewerVersion("1.0", "1.0.0"));
        assertFalse(UpdateChecker.isNewerVersion("1.2.0", "1.10.0"));
        assertFalse(UpdateChecker.isNewerVersion(null, "1.0.0"));
        assertFalse(UpdateChecker.isNewerVersion("invalid", "1.0.0"));
        assertFalse(UpdateChecker.isNewerVersion("1.1.0", null));
    }

    @Test
    public void hashAndFileRulesRequireStrictSha256AndUpdateName() {
        assertTrue(UpdateChecker.hashOk("a".repeat(64)));
        assertFalse(UpdateChecker.hashOk("abc"));
        assertFalse(UpdateChecker.hashOk(null));

        assertTrue(UpdateChecker.nameOk("cardholder-update.apk"));
        assertTrue(UpdateChecker.nameOk("cardholder-update-1a2b3c4d.apk"));
        assertFalse(UpdateChecker.nameOk("../cardholder-update.apk"));
        assertFalse(UpdateChecker.nameOk("other.apk"));

        String hex = "0123456789abcdef".repeat(4);
        assertEquals(hex.toLowerCase(), UpdateChecker.readChecksum("  " + hex + "  cardholder.apk\n"));
        assertNull(UpdateChecker.readChecksum("not a checksum file"));
        assertNull(UpdateChecker.readChecksum(null));

        String sums = "1111111111111111111111111111111111111111111111111111111111111111  other.apk\n"
                + hex + "  *cardholder.apk\n";
        assertEquals(hex.toLowerCase(), UpdateChecker.hashFromSums(sums, "cardholder.apk"));
        assertEquals("1111111111111111111111111111111111111111111111111111111111111111",
                UpdateChecker.hashFromSums(sums, "other.apk"));
        assertNull(UpdateChecker.hashFromSums(sums, "missing.apk"));
    }

    @Test
    public void parseReleaseJsonPicksSha256SumsAndPerApkHashAndApiLinks() throws Exception {
        String json = "{\"tag_name\":\"v1.2.0\",\"body\":\"Notes text\","
                + "\"html_url\":\"https://github.com/dagov42/cardholder/releases/tag/v1.2.0\","
                + "\"assets\":["
                + "{\"name\":\"SHA256SUMS.txt\",\"browser_download_url\":\"https://github.com/dagov42/cardholder/releases/download/v1.2.0/SHA256SUMS.txt\"},"
                + "{\"name\":\"cardholder.apk\",\"browser_download_url\":\"https://github.com/dagov42/cardholder/releases/download/v1.2.0/cardholder.apk\",\"url\":\"https://api.github.com/repos/dagov42/cardholder/releases/assets/11\",\"size\":23000000,\"digest\":\"sha256:ABCDEF0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF0123456789\"},"
                + "{\"name\":\"cardholder.apk.sha256\",\"browser_download_url\":\"https://github.com/dagov42/cardholder/releases/download/v1.2.0/cardholder.apk.sha256\",\"url\":\"https://api.github.com/repos/dagov42/cardholder/releases/assets/12\"},"
                + "{\"name\":\"SHA256SUMS\",\"browser_download_url\":\"https://github.com/dagov42/cardholder/releases/download/v1.2.0/SHA256SUMS\",\"url\":\"https://api.github.com/repos/dagov42/cardholder/releases/assets/13\"}"
                + "]}";
        UpdateChecker.ReleaseInfo info = UpdateChecker.parseReleaseJson(json);
        assertEquals("v1.2.0", info.tagName);
        assertEquals("1.2.0", info.version);
        assertEquals("cardholder.apk", info.apkName);
        assertEquals(23000000L, info.sizeBytes);
        assertEquals("abcdef0123456789abcdef0123456789abcdef0123456789abcdef0123456789", info.digestSha256);
        assertNotNull(info.hashUrl);
        assertTrue(info.hashUrl.endsWith("/cardholder.apk.sha256"));
        assertNotNull(info.hashApiUrl);
        assertNotNull(info.sumsUrl);
        assertTrue(info.sumsUrl.endsWith("/SHA256SUMS"));
        assertNotNull(info.sumsApiUrl);
        assertNotNull(info.apkApiUrl);
        assertEquals("Notes text", info.notes);
    }

    @Test
    public void parseReleaseJsonSumsOnlyFallbackAndRejectsNoChecksumAssets() throws Exception {
        String sumsOnly = "{\"tag_name\":\"1.1.0\",\"assets\":["
                + "{\"name\":\"cardholder.apk\",\"browser_download_url\":\"https://github.com/dagov42/cardholder/releases/download/1.1.0/cardholder.apk\",\"size\":100},"
                + "{\"name\":\"SHA256SUMS\",\"browser_download_url\":\"https://github.com/dagov42/cardholder/releases/download/1.1.0/SHA256SUMS\"}"
                + "]}";
        UpdateChecker.ReleaseInfo info = UpdateChecker.parseReleaseJson(sumsOnly);
        assertNull(info.hashUrl);
        assertNotNull(info.sumsUrl);

        String none = "{\"tag_name\":\"1.1.0\",\"assets\":["
                + "{\"name\":\"cardholder.apk\",\"browser_download_url\":\"https://github.com/dagov42/cardholder/releases/download/1.1.0/cardholder.apk\",\"size\":100}"
                + "]}";
        try {
            UpdateChecker.parseReleaseJson(none);
            org.junit.Assert.fail("Release without SHA256SUMS or .sha256 must be rejected");
        } catch (org.json.JSONException expected) {
            assertTrue(expected.getMessage().contains("SHA256SUMS"));
        }
    }

    @Test
    public void sha256HexKnownVectorMatches() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        File f = new File(context.getCacheDir(), "sha_vec.bin");
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write("abc".getBytes(StandardCharsets.UTF_8));
        }
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
                UpdateChecker.sha256Hex(f));
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    @Test
    public void installIntentUsesContentUriAndReadGrantFlags() {
        Uri uri = Uri.parse("content://com.cardholder.app/cachePath/updates/cardholder-update-abcdef.apk");
        Intent intent = UpdateChecker.buildInstallIntentForUri(uri);
        assertEquals(Intent.ACTION_VIEW, intent.getAction());
        assertEquals("content", intent.getData().getScheme());
        assertEquals("application/vnd.android.package-archive", intent.getType());
        assertTrue((intent.getFlags() & Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0);
        assertTrue((intent.getFlags() & Intent.FLAG_ACTIVITY_NEW_TASK) != 0);
        assertNotNull(intent.getClipData());
    }
}
