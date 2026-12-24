package protect.card_locker;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.robolectric.Shadows.shadowOf;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;

import androidx.test.core.app.ApplicationProvider;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.shadows.ShadowActivity;

@RunWith(RobolectricTestRunner.class)
public class AboutProjectTest {

    @Test
    public void drawerInfoItemOpensProjectAboutActivityFromMainAndCategoriesScreens() {
        try (ActivityController<MainActivity> controller =
                     Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity activity = controller.get();
            android.view.View item = activity.findViewById(R.id.drawerAbout);
            assertNotNull(item);
            item.performClick();
            ShadowActivity shadow = shadowOf(activity);
            Intent next = shadow.getNextStartedActivity();
            assertNotNull(next);
            assertEquals(new ComponentName(activity, AboutActivity.class), next.getComponent());
        }

        try (ActivityController<ManageGroupsActivity> controller =
                     Robolectric.buildActivity(ManageGroupsActivity.class).setup()) {
            ManageGroupsActivity activity = controller.get();
            android.view.View item = activity.findViewById(R.id.drawerAbout);
            assertNotNull(item);
            item.performClick();
            Intent next = shadowOf(activity).getNextStartedActivity();
            assertNotNull(next);
            assertEquals(new ComponentName(activity, AboutActivity.class), next.getComponent());
        }
    }

    @Test
    public void projectAboutContentUsesRussianProjectStringsAndRepositoryConstants() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        AboutContent content = new AboutContent(context);

        String pageTitle = content.getPageTitle();
        assertNotNull(pageTitle);
        assertFalse(pageTitle.contains("Catima"));

        String label = content.getVersionLabel();
        assertNotNull(label);
        assertFalse(label.isEmpty());

        assertEquals("https://github.com/dagov42/cardholder", AboutActivity.GITHUB_REPO_URL);
        assertEquals("https://github.com/dagov42/cardholder/releases", AboutActivity.GITHUB_RELEASES_URL);
        assertFalse(AboutActivity.GITHUB_REPO_URL.contains("Catima"));

        android.content.res.Configuration cfg = new android.content.res.Configuration(context.getResources().getConfiguration());
        cfg.setLocale(new java.util.Locale("ru"));
        Context ru = context.createConfigurationContext(cfg);
        assertEquals("Отправить отчет об ошибке", ru.getString(R.string.report_error));
        String lic = ru.getString(R.string.app_license);
        org.junit.Assert.assertFalse(lic.contains("лево"));
        org.junit.Assert.assertTrue(lic.contains("GPL v3.0"));
        String relText = ru.getString(R.string.releases_and_updates_text);
        org.junit.Assert.assertFalse(relText.startsWith("http"));

        String licenseHtml = content.getLicenseHtml();
        assertNotNull(licenseHtml);
    }
}
