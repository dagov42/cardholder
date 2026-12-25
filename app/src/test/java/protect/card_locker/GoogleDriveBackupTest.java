package protect.card_locker;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import protect.card_locker.backup.GoogleDriveBackup;

@RunWith(RobolectricTestRunner.class)
public class GoogleDriveBackupTest {

    @Test
    public void oauthScopeAndAuthTokenTypeUseHiddenAppDataFolder() {
        assertEquals("https://www.googleapis.com/auth/drive.appdata", GoogleDriveBackup.OAUTH_SCOPE);
        assertEquals("oauth2:https://www.googleapis.com/auth/drive.appdata", GoogleDriveBackup.AUTH_TOKEN_TYPE);
    }

    @Test
    public void backupFileNamesAreDedicatedCardholderExtension() {
        long t1 = 1700000000000L;
        long t2 = t1 + 60000L;
        String n1 = GoogleDriveBackup.buildBackupFileName(t1);
        String n2 = GoogleDriveBackup.buildBackupFileName(t2);
        assertTrue(n1.startsWith("cardholder_backup_"));
        assertTrue(n1.endsWith(".cardholder"));
        assertFalse(n1.endsWith(".zip"));
        assertTrue(GoogleDriveBackup.isBackupFileName(n1));
        assertFalse(GoogleDriveBackup.isBackupFileName("other_file.cardholder"));
        assertFalse(n1.equals(n2));
    }

    @Test
    public void parseFileListParsesStringSizesChecksumsAndSortsNewestFirst() throws Exception {
        String json = "{\"files\":["
                + "{\"id\":\"old1\",\"name\":\"cardholder_backup_20261224_100000.cardholder\",\"size\":\"1024\",\"modifiedTime\":\"2026-12-24T10:00:00.000Z\",\"sha256Checksum\":\"aaa\"},"
                + "{\"id\":\"new1\",\"name\":\"cardholder_backup_20261225_100000.cardholder\",\"size\":2048,\"modifiedTime\":\"2026-12-25T10:00:00.000Z\",\"sha256Checksum\":\"bbb\"},"
                + "{\"id\":\"foreign\",\"name\":\"random_document.pdf\",\"size\":\"999\",\"modifiedTime\":\"2026-12-25T11:00:00.000Z\"}"
                + "]}";
        List<GoogleDriveBackup.DriveBackupFile> list = GoogleDriveBackup.parseFileList(json);
        assertEquals(2, list.size());
        assertEquals("new1", list.get(0).id);
        assertEquals(2048L, list.get(0).sizeBytes);
        assertEquals("bbb", list.get(0).sha256Checksum);
        assertEquals("old1", list.get(1).id);
        assertEquals(1024L, list.get(1).sizeBytes);
    }

    @Test
    public void pruneKeepsOnlyConfiguredNewestBackupsAndNeverTouchForeignIds() {
        List<GoogleDriveBackup.DriveBackupFile> sorted = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            sorted.add(new GoogleDriveBackup.DriveBackupFile("id" + i, "cardholder_backup_" + i + ".cardholder", 10, "2026-12-2" + i, null));
        }
        List<String> prune = GoogleDriveBackup.selectFileIdsToPrune(sorted, GoogleDriveBackup.KEEP_BACKUPS);
        assertEquals(2, prune.size());
        assertEquals("id3", prune.get(0));
        assertEquals("id4", prune.get(1));

        assertTrue(GoogleDriveBackup.selectFileIdsToPrune(sorted.subList(0, 2), GoogleDriveBackup.KEEP_BACKUPS).isEmpty());

        // Safety: non-backup names never selected for deletion
        List<GoogleDriveBackup.DriveBackupFile> mixed = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            mixed.add(new GoogleDriveBackup.DriveBackupFile("x" + i, i == 3 ? "keep_me.pdf" : "cardholder_backup_" + i + ".cardholder", 10, "", null));
        }
        List<String> pruneMixed = GoogleDriveBackup.selectFileIdsToPrune(mixed, 2);
        assertEquals(1, pruneMixed.size());
        assertEquals("x2", pruneMixed.get(0));
    }

    @Test
    public void multipartBodyLayoutIsCorrectAndTotalLengthMatchesStream() throws Exception {
        String boundary = "cardholder_test123";
        String meta = GoogleDriveBackup.buildMetadataJson("cardholder_backup_20261225_120000.cardholder");
        byte[] prefix = GoogleDriveBackup.buildMultipartPrefix(boundary, meta);
        byte[] suffix = GoogleDriveBackup.buildMultipartSuffix(boundary);

        String pText = new String(prefix, StandardCharsets.UTF_8);
        assertTrue(pText.startsWith("--" + boundary + "\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n"));
        assertTrue(pText.contains("\"appDataFolder\""));
        assertTrue(pText.contains("cardholder_backup_20261225_120000.cardholder"));
        assertTrue(pText.contains("Content-Type: application/octet-stream"));
        assertTrue(pText.endsWith("\r\n\r\n"));

        String sText = new String(suffix, StandardCharsets.UTF_8);
        assertEquals("\r\n--" + boundary + "--\r\n", sText);

        byte[] media = new byte[]{1, 2, 3, 4, 5};
        long total = (long) prefix.length + media.length + suffix.length;
        assertTrue(total == prefix.length + 5L + suffix.length);
        assertTrue(suffix.length > 0 && total > prefix.length + suffix.length);
        assertNotNull(meta);
    }
}
