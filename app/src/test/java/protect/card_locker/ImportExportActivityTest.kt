package protect.card_locker

import android.app.Activity
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.ResolveInfo
import android.content.res.Configuration
import android.widget.Button
import android.widget.TextView
import android.view.View
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import java.util.Locale
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class ImportExportActivityTest {

    private fun registerIntentHandler(handler: String) {
        // Add something that will 'handle' the given intent type
        val packageManager = RuntimeEnvironment.application.packageManager

        val info = ResolveInfo().apply {
            isDefault = true
            activityInfo = ActivityInfo().apply {
                applicationInfo = ApplicationInfo().apply {
                    packageName = "does.not.matter"
                }
                name = "DoesNotMatter"
                exported = true
            }
        }

        val intent = Intent(handler)

        if (handler == Intent.ACTION_GET_CONTENT) {
            intent.addCategory(Intent.CATEGORY_OPENABLE)
            intent.type = "*/*"
        }

        shadowOf(packageManager).addResolveInfoForIntent(intent, info)
    }

    private fun checkVisibility(
        activity: Activity,
        state: Int,
        divider: Int,
        title: Int,
        message: Int,
        button: Int
    ) {
        val dividerView = activity.findViewById<View>(divider)
        val titleView = activity.findViewById<View>(title)
        val messageView = activity.findViewById<View>(message)
        val buttonView = activity.findViewById<View>(button)

        assertEquals(state, dividerView.visibility)
        assertEquals(state, titleView.visibility)
        assertEquals(state, messageView.visibility)
        assertEquals(state, buttonView.visibility)
    }

    @Test
    fun testExportFilenameHasTimestamp() {
        val filename = ImportExportActivity.getExportFilename()
        assertTrue(filename.matches(Regex("cardholder_\\d{8}\\.zip")))
    }

    @Test
    fun testAllOptionsAvailable() {
        registerIntentHandler(Intent.ACTION_PICK)
        registerIntentHandler(Intent.ACTION_GET_CONTENT)

        val activity = Robolectric.setupActivity(ImportExportActivity::class.java)

        checkVisibility(
            activity, View.VISIBLE, R.id.dividerImportFilesystem,
            R.id.importOptionFilesystemTitle, R.id.importOptionFilesystemExplanation,
            R.id.importOptionFilesystemButton
        )
    }

    @Test
    fun exportIsSingleButtonWithoutPasswordPromptAndCaptionsAreSmall() {
        registerIntentHandler(Intent.ACTION_PICK)
        registerIntentHandler(Intent.ACTION_GET_CONTENT)

        val activity = Robolectric.setupActivity(ImportExportActivity::class.java)

        val rootLinear = activity.findViewById<android.view.View>(R.id.dividerExport).parent as android.view.ViewGroup
        val startIdx = rootLinear.indexOfChild(activity.findViewById(R.id.dividerExport))
        val endIdx = rootLinear.indexOfChild(activity.findViewById(R.id.dividerImportFilesystem))
        var exportButtons = 0
        for (i in startIdx until endIdx) {
            if (rootLinear.getChildAt(i) is Button) {
                exportButtons++
            }
        }
        assertEquals(1, exportButtons)

        val exportButton = activity.findViewById<Button>(R.id.exportButton)
        assertEquals("Экспортировать все карты", activity.createConfigurationContext(
            Configuration(activity.resources.configuration).apply { setLocale(Locale("ru")) }
        ).getString(R.string.exportAllButton))
        exportButton.performClick()
        val dialog = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog()
        org.junit.Assert.assertTrue(dialog == null || !dialog.isShowing)

        val importExplanation = activity.findViewById<TextView>(R.id.importOptionFilesystemExplanation)
        val importTitle = activity.findViewById<TextView>(R.id.importOptionFilesystemTitle)
        assertTrue(importExplanation.textSize < importTitle.textSize)
        assertTrue(activity.findViewById<TextView>(R.id.exportOptionExplanation).textSize < importTitle.textSize)

        val ruConfig = Configuration(activity.resources.configuration).apply { setLocale(Locale("ru")) }
        val ruContext = activity.createConfigurationContext(ruConfig)
        org.junit.Assert.assertEquals("Выберите файл для импорта", ruContext.getString(R.string.importOptionFilesystemExplanation))
    }
    @Test
    fun googleDriveBackupSectionIsVisibleAndAccountRowSafeWithoutAccounts() {
        registerIntentHandler(Intent.ACTION_PICK)
        registerIntentHandler(Intent.ACTION_GET_CONTENT)

        val activity = Robolectric.setupActivity(ImportExportActivity::class.java)
        assertEquals(android.view.View.VISIBLE, activity.findViewById<android.view.View>(R.id.driveBackupButton).visibility)
        assertEquals(android.view.View.VISIBLE, activity.findViewById<android.view.View>(R.id.driveRestoreButton).visibility)
        assertEquals(android.view.View.VISIBLE, activity.findViewById<android.view.View>(R.id.driveAccountRow).visibility)
        assertTrue(activity.findViewById<android.widget.Button>(R.id.driveBackupButton).text.isNotEmpty())
        activity.findViewById<android.view.View>(R.id.driveAccountRow).performClick()
    }
}
