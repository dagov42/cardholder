package protect.card_locker;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import androidx.test.core.app.ApplicationProvider;

import com.google.android.gms.auth.GoogleAuthException;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;

import java.io.IOException;

import protect.card_locker.backup.GoogleDriveAuthHelper;

@RunWith(RobolectricTestRunner.class)
public class GoogleDriveAuthHelperTest {

    @Test
    public void detectsUnregisteredOnApiConsoleInCauseChainAndVariants() {
        assertTrue(GoogleDriveAuthHelper.isUnregisteredOnApiConsole(
                new GoogleAuthException("UnregisteredOnApiConsole")));
        assertTrue(GoogleDriveAuthHelper.isUnregisteredOnApiConsole(
                new IOException("wrapper", new RuntimeException("status: UNREGISTERED_ON_API_CONSOLE"))));
        assertFalse(GoogleDriveAuthHelper.isUnregisteredOnApiConsole(new IOException("timeout")));
        assertFalse(GoogleDriveAuthHelper.isUnregisteredOnApiConsole(new Exception((String) null)));
    }

    @Test
    public void appSha1FingerprintIsUppercaseHexPairsWithColons() {
        Context context = ApplicationProvider.getApplicationContext();
        String sha1 = GoogleDriveAuthHelper.getAppSha1Fingerprint(context);
        if (sha1 != null) {
            assertTrue(sha1.matches("([0-9A-F]{2}:){19}[0-9A-F]{2}"));
        }
    }

    @Test
    public void oauthSetupDialogBuildsWithoutCrashing() {
        ImportExportActivity activity = Robolectric.buildActivity(ImportExportActivity.class).setup().get();
        activity.showDriveOAuthSetupDialog();
        assertNotNull(activity);
    }
}
