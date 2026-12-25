package protect.card_locker

import android.accounts.Account
import android.accounts.AccountManager
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.util.Log
import android.view.MenuItem
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.graphics.Typeface
import android.widget.Toast
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.widget.Toolbar
import com.google.android.gms.auth.UserRecoverableAuthException
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputLayout
import protect.card_locker.async.TaskHandler
import protect.card_locker.backup.GoogleDriveAuthHelper
import protect.card_locker.backup.GoogleDriveBackup
import protect.card_locker.databinding.ImportExportActivityBinding
import protect.card_locker.importexport.CardHolderFileFormat
import protect.card_locker.importexport.DataFormat
import protect.card_locker.importexport.ImportExportResult
import protect.card_locker.importexport.ImportExportResultType
import protect.card_locker.share.CardFileShareHelper
import protect.card_locker.ui.FrostedWindowBlur
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipFile

class ImportExportActivity : CatimaAppCompatActivity() {
    private lateinit var binding: ImportExportActivityBinding

    private var importExporter: ImportExportTask? = null

    private var importAlertTitle: String? = null
    private var importAlertMessage: String? = null
    private var importDataFormat: DataFormat? = null

    private lateinit var fileOpenLauncher: ActivityResultLauncher<String>
    private lateinit var driveAccountLauncher: ActivityResultLauncher<Intent>
    private lateinit var driveConsentLauncher: ActivityResultLauncher<Intent>

    private var driveConsentContinuation: ((Boolean) -> Unit)? = null
    private var driveAfterAccountPick: (() -> Unit)? = null

    private val driveClient = GoogleDriveBackup()
    private val drivePrefs by lazy { getSharedPreferences(DRIVE_PREFS_NAME, Context.MODE_PRIVATE) }

    private val mTasks = TaskHandler()

    companion object {
        private const val TAG = "CardHolder"
        private const val DRIVE_PREFS_NAME = "drive_backup_prefs"
        private const val KEY_DRIVE_ACCOUNT = "google_account_name"
        private const val KEY_LAST_BACKUP_ANY = "last_backup_ms_any"

        internal fun getExportFilename(): String {
            val sdf = SimpleDateFormat("yyyyMMdd", Locale.US)
            return "cardholder_${sdf.format(Date())}.zip"
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ImportExportActivityBinding.inflate(layoutInflater)
        setTitle(R.string.importExport)
        setContentView(binding.root)
        Utils.applyWindowInsets(binding.root)
        val toolbar: Toolbar = binding.toolbar
        setSupportActionBar(toolbar)
        enableToolbarBackButton()

        handleIncomingIntent(intent)

        fileOpenLauncher =
            registerForActivityResult(ActivityResultContracts.GetContent()) { result ->
                if (result == null) {
                    Log.e(TAG, "Activity returned NULL data")
                    return@registerForActivityResult
                }
                openFileForImport(result, null)
            }

        val exportButton: Button = binding.exportButton
        exportButton.setOnClickListener { CardFileShareHelper.shareAllCards(this) }

        val importFilesystem: Button = binding.importOptionFilesystemButton
        importFilesystem.setOnClickListener { chooseImportType(null) }

        driveAccountLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val data = result.data
            if (result.resultCode == RESULT_OK && data != null) {
                val name = data.getStringExtra(AccountManager.KEY_ACCOUNT_NAME)
                if (!name.isNullOrEmpty()) {
                    drivePrefs.edit().putString(KEY_DRIVE_ACCOUNT, name).apply()
                    refreshDriveSectionUi()
                    val cont = driveAfterAccountPick
                    driveAfterAccountPick = null
                    cont?.invoke()
                } else {
                    driveAfterAccountPick = null
                }
            } else {
                driveAfterAccountPick = null
            }
        }

        driveConsentLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val cont = driveConsentContinuation
            driveConsentContinuation = null
            cont?.invoke(result.resultCode == RESULT_OK)
        }

        binding.driveAccountRow.setOnClickListener { chooseDriveAccount(null) }
        binding.driveBackupButton.setOnClickListener {
            val account = selectedDriveAccount()
            if (account == null) {
                chooseDriveAccount { startGoogleDriveBackup() }
            } else {
                startGoogleDriveBackup()
            }
        }
        binding.driveRestoreButton.setOnClickListener {
            val account = selectedDriveAccount()
            if (account == null) {
                chooseDriveAccount { findGoogleDriveBackups() }
            } else {
                findGoogleDriveBackups()
            }
        }
        refreshDriveSectionUi()

        // FIXME: The importer/exporter is currently quite broken
        // To prevent the screen from turning off during import/export and some devices killing Catima as it's no longer foregrounded, force the screen to stay on here
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun handleIncomingIntent(fileIntent: Intent?) {
        if (fileIntent == null) {
            return
        }
        val uri: Uri? = when (fileIntent.action) {
            Intent.ACTION_VIEW -> fileIntent.data
            Intent.ACTION_SEND -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    fileIntent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    fileIntent.getParcelableExtra(Intent.EXTRA_STREAM)
                }
            }
            else -> null
        }

        if (uri == null) {
            if (fileIntent.type != null) {
                chooseImportType(fileIntent.data)
            }
            return
        }

        val action = fileIntent.action
        if (action != Intent.ACTION_VIEW && action != Intent.ACTION_SEND) {
            return
        }

        Thread {
            val tempCopy = try {
                contentResolver.openInputStream(uri)?.use { input ->
                    Utils.copyToTempFile(applicationContext, input, "incoming_cardholder.zip")
                }
            } catch (e: Exception) {
                Log.w(TAG, "Unable to inspect incoming card archive", e)
                null
            }

            val isCardHolderFile = tempCopy != null &&
                    (CardHolderFileFormat.isNativeFile(tempCopy) || isCardHolderZip(tempCopy))
            if (isCardHolderFile) {
                val stream = try {
                    FileInputStream(tempCopy)
                } catch (e: IOException) {
                    Log.w(TAG, "Unable to open inspected archive", e)
                    null
                }
                if (stream != null) {
                    runOnUiThread {
                        importAlertTitle = getString(R.string.importCardHolder)
                        importAlertMessage = getString(R.string.importCardHolderMessage)
                        importDataFormat = DataFormat.CardHolder
                        startImport(stream, uri, DataFormat.CardHolder, null, true)
                    }
                } else {
                    tempCopy?.delete()
                }
            } else {
                runOnUiThread {
                    val looksLikeCardHolder = fileIntent.type == CardHolderFileFormat.MIME_TYPE_CUSTOM ||
                            uri.lastPathSegment?.endsWith(CardHolderFileFormat.FILE_EXTENSION, ignoreCase = true) == true
                    if (looksLikeCardHolder || action == Intent.ACTION_SEND) {
                        importAlertTitle = getString(R.string.importCardHolder)
                        importAlertMessage = getString(R.string.importCardHolderMessage)
                        importDataFormat = if (looksLikeCardHolder) DataFormat.CardHolder else DataFormat.Catima
                        openFileForImport(uri, null)
                    } else {
                        chooseImportType(uri)
                    }
                }
            }
        }.start()
    }

    private fun isCardHolderZip(file: File): Boolean {
        return try {
            ZipFile(file).use { zip -> zip.getEntry("catima.csv") != null }
        } catch (e: Exception) {
            false
        }
    }

    private fun openFileForImport(uri: Uri, password: CharArray?) {
        // Running this in a thread prevents Android from throwing a NetworkOnMainThreadException for large files
        // FIXME: This is still suboptimal, because showing that the import started is delayed until the network request finishes
        Thread {
            try {
                val reader = contentResolver.openInputStream(uri)
                Log.d(TAG, "Starting file import with: $uri")
                startImport(reader, uri, importDataFormat, password, true)
            } catch (e: IOException) {
                Log.e(TAG, "Failed to import file: $uri", e)
                onImportComplete(
                    ImportExportResult(
                        ImportExportResultType.GenericFailure,
                        e.toString()
                    ), uri, importDataFormat
                )
            }
        }.start()
    }

    private data class ImportSource(
        val format: DataFormat,
        val titleRes: Int,
        val messageRes: Int,
        val beta: Boolean = false
    )

    private fun chooseImportType(fileData: Uri?) {
        // Supports native CardHolder (.cardholder and legacy .zip) plus imports from other card apps
        val sources = listOf(
            ImportSource(DataFormat.CardHolder, R.string.importCardHolder, R.string.importCardHolderMessage),
            ImportSource(DataFormat.Stocard, R.string.importStocard, R.string.importStocardMessage),
            ImportSource(DataFormat.Catima, R.string.importCatima, R.string.importCatimaMessage),
            ImportSource(DataFormat.Fidme, R.string.importFidme, R.string.importFidmeMessage, beta = true),
            ImportSource(DataFormat.Catima, R.string.importLoyaltyCardKeychain, R.string.importLoyaltyCardKeychainMessage),
            ImportSource(DataFormat.VoucherVault, R.string.importVoucherVault, R.string.importVoucherVaultMessage)
        )

        val labels = sources.map { src ->
            val base = getString(src.titleRes)
            if (src.beta) "$base (BETA)" else base
        }.toTypedArray()

        val builder = MaterialAlertDialogBuilder(this)
        builder.setTitle(R.string.chooseImportType)
            .setItems(labels) { _, which ->
                val src = sources[which]
                importAlertTitle = getString(src.titleRes)
                importAlertMessage = getString(src.messageRes)
                importDataFormat = src.format

                if (fileData != null) {
                    openFileForImport(fileData, null)
                    return@setItems
                }

                MaterialAlertDialogBuilder(this)
                    .setTitle(importAlertTitle)
                    .setMessage(importAlertMessage)
                    .setPositiveButton(R.string.ok) { _, _ ->
                        try {
                            fileOpenLauncher.launch("*/*")
                        } catch (e: ActivityNotFoundException) {
                            Toast.makeText(
                                applicationContext,
                                R.string.failedOpeningFileManager,
                                Toast.LENGTH_LONG
                            ).show()
                            Log.e(TAG, "No activity found to handle intent", e)
                        }
                    }
                    .setNegativeButton(R.string.cancel, null)
                    .create()
                    .let { dialog -> FrostedWindowBlur.applyAndShow(dialog) }
            }
        FrostedWindowBlur.applyAndShow(builder.create())
    }

    private fun startImport(
        target: InputStream?,
        targetUri: Uri,
        dataFormat: DataFormat?,
        password: CharArray?,
        closeWhenDone: Boolean
    ) {
        mTasks.flushTaskList(TaskHandler.TYPE.IMPORT, true, false, false)
        val listener = ImportExportTask.TaskCompleteListener { result, dataFormat ->
            onImportComplete(result, targetUri, dataFormat)
            if (closeWhenDone) {
                try {
                    target?.close()
                } catch (ioException: IOException) {
                    ioException.printStackTrace()
                }
            }
        }

        importExporter = ImportExportTask(
            this@ImportExportActivity,
            dataFormat, target, password, listener
        )
        mTasks.executeTask(TaskHandler.TYPE.IMPORT, importExporter)
    }

    override fun onDestroy() {
        mTasks.flushTaskList(TaskHandler.TYPE.IMPORT, true, false, false)
        mTasks.flushTaskList(TaskHandler.TYPE.EXPORT, true, false, false)
        super.onDestroy()
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        val id = item.itemId

        if (id == android.R.id.home) {
            finish()
            return true
        }

        return super.onOptionsItemSelected(item)
    }

    private fun retryWithPassword(dataFormat: DataFormat, uri: Uri) {
        val builder = MaterialAlertDialogBuilder(this)
        builder.setTitle(R.string.passwordRequired)

        val container = FrameLayout(this@ImportExportActivity)

        val textInputLayout = TextInputLayout(this@ImportExportActivity).apply {
            endIconMode = TextInputLayout.END_ICON_PASSWORD_TOGGLE
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                setMargins(50, 10, 50, 0)
            }
        }

        val input = EditText(this@ImportExportActivity).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setHint(R.string.exportPasswordHint)
        }

        textInputLayout.addView(input)
        container.addView(textInputLayout)
        builder.setView(container)

        builder.setPositiveButton(R.string.ok) { _, _ ->
            openFileForImport(uri, input.text.toString().toCharArray())
        }
        builder.setNegativeButton(R.string.cancel) { dialogInterface, _ -> dialogInterface.cancel() }

        FrostedWindowBlur.applyAndShow(builder.create())
    }

    private fun buildResultDialogMessage(result: ImportExportResult, isImport: Boolean): String {
        val messageId = if (result.resultType() == ImportExportResultType.Success) {
            if (isImport) R.string.importSuccessful else R.string.exportSuccessful
        } else {
            if (isImport) R.string.importFailed else R.string.exportFailed
        }

        val messageBuilder = StringBuilder(resources.getString(messageId))
        if (result.developerDetails() != null) {
            messageBuilder.append("\n\n")
            messageBuilder.append(resources.getString(R.string.include_if_asking_support))
            messageBuilder.append("\n\n")
            messageBuilder.append(result.developerDetails())
        }

        return messageBuilder.toString()
    }

    private fun onImportComplete(result: ImportExportResult, path: Uri, dataFormat: DataFormat?) {
        val resultType = result.resultType()

        if (resultType == ImportExportResultType.BadPassword) {
            retryWithPassword(dataFormat!!, path)
            return
        }

        val builder = MaterialAlertDialogBuilder(this)
        builder.setTitle(if (resultType == ImportExportResultType.Success) R.string.importSuccessfulTitle else R.string.importFailedTitle)
        builder.setMessage(buildResultDialogMessage(result, true))
        builder.setNeutralButton(R.string.ok) { dialog, _ -> dialog.dismiss() }

        builder.create().show()
    }

    override fun onResume() {
        super.onResume()
        refreshDriveSectionUi()
    }

    private fun selectedDriveAccount(): String? {
        val saved = drivePrefs.getString(KEY_DRIVE_ACCOUNT, null)
        return if (!saved.isNullOrBlank()) saved else null
    }

    private fun refreshDriveSectionUi() {
        if (!::binding.isInitialized) return
        val account = selectedDriveAccount()
        binding.driveAccountValue.text = account ?: getString(R.string.drive_account_none)
        val ts = if (account != null) {
            drivePrefs.getLong("last_backup_ms_$account", 0L)
        } else {
            drivePrefs.getLong(KEY_LAST_BACKUP_ANY, 0L)
        }
        binding.driveLastBackupText.text = if (ts > 0L) {
            val formatted = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault()).format(Date(ts))
            getString(R.string.drive_last_backup_at, formatted)
        } else {
            getString(R.string.drive_last_backup_never)
        }
    }

    private fun chooseDriveAccount(onPicked: (() -> Unit)?) {
        driveAfterAccountPick = onPicked
        try {
            val preferred = selectedDriveAccount()
            val intent = GoogleDriveAuthHelper.buildAccountChooserIntent(preferred)
            driveAccountLauncher.launch(intent)
        } catch (e: ActivityNotFoundException) {
            driveAfterAccountPick = null
            showAddGoogleAccountFallback()
        }
    }

    private fun showAddGoogleAccountFallback() {
        val accounts = GoogleDriveAuthHelper.getGoogleAccountNames(this)
        if (accounts.isNotEmpty()) {
            val builder = MaterialAlertDialogBuilder(this)
            builder.setTitle(R.string.drive_account_label)
                .setItems(accounts.toTypedArray()) { _, which ->
                    val name = accounts[which]
                    drivePrefs.edit().putString(KEY_DRIVE_ACCOUNT, name).apply()
                    refreshDriveSectionUi()
                    val cont = driveAfterAccountPick
                    driveAfterAccountPick = null
                    cont?.invoke()
                }
                .setNegativeButton(R.string.cancel) { _, _ -> driveAfterAccountPick = null }
            FrostedWindowBlur.applyAndShow(builder.create())
            return
        }

        val builder = MaterialAlertDialogBuilder(this)
        builder.setTitle(R.string.drive_no_account_title)
            .setMessage(R.string.drive_no_account_message)
            .setPositiveButton(R.string.drive_add_account) { _, _ ->
                driveAfterAccountPick = null
                try {
                    startActivity(GoogleDriveAuthHelper.buildAddGoogleAccountIntent())
                } catch (e: ActivityNotFoundException) {
                    try {
                        startActivity(Intent(Settings.ACTION_SYNC_SETTINGS))
                    } catch (e2: ActivityNotFoundException) {
                        Toast.makeText(applicationContext, R.string.failedOpeningFileManager, Toast.LENGTH_LONG).show()
                    }
                }
            }
            .setNegativeButton(R.string.cancel) { _, _ -> driveAfterAccountPick = null }
        FrostedWindowBlur.applyAndShow(builder.create())
    }

    private fun withDriveToken(
        accountName: String,
        allowConsent: Boolean,
        onToken: (String) -> Unit,
        onError: (String) -> Unit,
        onUnregistered: (() -> Unit)? = null
    ) {
        val mainHandler = Handler(Looper.getMainLooper())
        Thread {
            try {
                val token = GoogleDriveAuthHelper.fetchTokenBlocking(applicationContext, accountName)
                mainHandler.post {
                    if (!token.isNullOrEmpty()) {
                        onToken(token)
                    } else {
                        onError(getString(R.string.drive_token_error, "empty token"))
                    }
                }
            } catch (e: UserRecoverableAuthException) {
                mainHandler.post {
                    val consentIntent = e.intent
                    if (consentIntent != null && allowConsent && !isFinishing && !isDestroyed) {
                        driveConsentContinuation = { granted ->
                            if (granted) {
                                withDriveToken(accountName, false, onToken, onError, onUnregistered)
                            } else {
                                onError(getString(R.string.drive_access_denied))
                            }
                        }
                        try {
                            driveConsentLauncher.launch(consentIntent)
                        } catch (ex: Exception) {
                            driveConsentContinuation = null
                            onError(getString(R.string.drive_token_error, ex.message ?: ex.javaClass.simpleName))
                        }
                    } else {
                        onError(getString(R.string.drive_access_denied))
                    }
                }
            } catch (e: Exception) {
                mainHandler.post {
                    if (GoogleDriveAuthHelper.isUnregisteredOnApiConsole(e) && onUnregistered != null) {
                        if (!isFinishing && !isDestroyed) onUnregistered.invoke()
                    } else {
                        onError(getString(R.string.drive_token_error, e.message ?: e.javaClass.simpleName))
                    }
                }
            }
        }.apply { isDaemon = true; start() }
    }

    private fun <T> executeDriveTask(
        accountName: String,
        titleRes: Int,
        initialMsgRes: Int,
        work: (String, (Int) -> Unit) -> T,
        onSuccess: (T) -> Unit
    ) {
        val progressDialog = MaterialAlertDialogBuilder(this)
            .setTitle(titleRes)
            .setMessage(initialMsgRes)
            .setCancelable(false)
            .create()
        progressDialog.show()

        val setMsg = { resId: Int ->
            runOnUiThread {
                if (progressDialog.isShowing && !isFinishing && !isDestroyed) {
                    progressDialog.setMessage(getString(resId))
                }
            }
        }

        val failOnce: (String) -> Unit = { msg ->
            runOnUiThread {
                dismissDriveDialog(progressDialog)
                if (!isFinishing && !isDestroyed) {
                    showDriveMessage(getString(R.string.drive_error_title), msg)
                }
            }
        }

        val onUnregistered: () -> Unit = {
            dismissDriveDialog(progressDialog)
            if (!isFinishing && !isDestroyed) {
                showDriveOAuthSetupDialog()
            }
        }

        lateinit var startWithToken: (String, Boolean) -> Unit
        startWithToken = { token, firstAttempt ->
            Thread {
                try {
                    val result = work(token, setMsg)
                    runOnUiThread {
                        dismissDriveDialog(progressDialog)
                        if (!isFinishing && !isDestroyed) onSuccess(result)
                    }
                } catch (e: GoogleDriveBackup.UnauthorizedException) {
                    GoogleDriveAuthHelper.invalidateToken(this, token)
                    if (firstAttempt) {
                        runOnUiThread {
                            if (isFinishing || isDestroyed) {
                                dismissDriveDialog(progressDialog)
                                return@runOnUiThread
                            }
                            withDriveToken(accountName, true, { newToken -> startWithToken(newToken, false) }, failOnce, onUnregistered)
                        }
                    } else {
                        failOnce(getString(R.string.drive_access_denied))
                    }
                } catch (e: Exception) {
                    val msg = e.message ?: e.javaClass.simpleName
                    failOnce(msg)
                }
            }.apply { isDaemon = true; start() }
        }

        withDriveToken(accountName, true, { token -> startWithToken(token, true) }, failOnce, onUnregistered)
    }

    private fun startGoogleDriveBackup() {
        val account = selectedDriveAccount() ?: run {
            chooseDriveAccount { startGoogleDriveBackup() }
            return
        }

        executeDriveTask(
            account,
            R.string.drive_backing_up_title,
            R.string.drive_progress_preparing,
            work = { token, setMsg ->
                val dir = File(cacheDir, "drive_backups")
                if (!dir.exists() && !dir.mkdirs()) throw java.io.IOException("Cannot create backup cache directory")
                val remoteName = GoogleDriveBackup.buildBackupFileName(System.currentTimeMillis())
                val localFile = File(dir, remoteName)

                val dbHelper = DBHelper(this)
                try {
                    FileOutputStream(localFile).use { out ->
                        CardHolderFileFormat.export(this, dbHelper.writableDatabase, null, out)
                    }
                } finally {
                    dbHelper.close()
                }
                if (!CardHolderFileFormat.isNativeFile(localFile) || localFile.length() <= 0) {
                    localFile.delete()
                    throw java.io.IOException("Не удалось создать локальную резервную копию")
                }

                setMsg(R.string.drive_progress_uploading)
                driveClient.uploadBackup(token, localFile, remoteName)
                try {
                    val existing = driveClient.listBackups(token)
                    driveClient.pruneOldBackups(token, existing, GoogleDriveBackup.KEEP_BACKUPS)
                } catch (e: Exception) {
                    Log.w(TAG, "Old backup pruning skipped", e)
                }
                localFile.delete()
            },
            onSuccess = {
                val now = System.currentTimeMillis()
                drivePrefs.edit()
                    .putLong("last_backup_ms_$account", now)
                    .putLong(KEY_LAST_BACKUP_ANY, now)
                    .apply()
                refreshDriveSectionUi()
                val formatted = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault()).format(Date(now))
                showDriveMessage(
                    getString(R.string.drive_backup_success_title),
                    getString(R.string.drive_backup_success_message, formatted, account)
                )
            }
        )
    }

    private fun findGoogleDriveBackups() {
        val account = selectedDriveAccount() ?: run {
            chooseDriveAccount { findGoogleDriveBackups() }
            return
        }

        executeDriveTask(
            account,
            R.string.drive_restoring_title,
            R.string.drive_progress_checking,
            work = { token, _ -> driveClient.listBackups(token) },
            onSuccess = { backups ->
                if (backups.isEmpty()) {
                    showDriveMessage(
                        getString(R.string.drive_restore_none_title),
                        getString(R.string.drive_restore_none_message)
                    )
                } else {
                    val newest = backups[0]
                    val dateStr = formatDriveDate(newest.modifiedTime)
                    val mbStr = String.format(Locale.ROOT, "%.1f", newest.sizeBytes / 1048576.0)
                    val msg = getString(R.string.drive_restore_confirm_message, dateStr, mbStr, account)
                    MaterialAlertDialogBuilder(this)
                        .setTitle(R.string.drive_restore_confirm_title)
                        .setMessage(msg)
                        .setPositiveButton(R.string.drive_restore_confirm_ok) { _, _ ->
                            restoreGoogleDriveBackup(account, newest)
                        }
                        .setNegativeButton(R.string.cancel, null)
                        .create()
                        .show()
                }
            }
        )
    }

    private fun restoreGoogleDriveBackup(account: String, item: GoogleDriveBackup.DriveBackupFile) {
        executeDriveTask(
            account,
            R.string.drive_restoring_title,
            R.string.drive_progress_downloading,
            work = { token, _ -> driveClient.downloadBackup(token, item, File(cacheDir, "drive_restore")) },
            onSuccess = { downloadedFile ->
                try {
                    val stream = FileInputStream(downloadedFile)
                    importAlertTitle = getString(R.string.importCardHolder)
                    importAlertMessage = getString(R.string.importCardHolderMessage)
                    importDataFormat = DataFormat.CardHolder
                    startImport(stream, Uri.parse("file://" + downloadedFile.absolutePath), DataFormat.CardHolder, null, true)
                } catch (e: Exception) {
                    showDriveMessage(getString(R.string.drive_error_title), e.message ?: e.javaClass.simpleName)
                }
            }
        )
    }

    private fun formatDriveDate(iso: String): String {
        if (iso.isNullOrBlank()) return ""
        val patterns = arrayOf("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", "yyyy-MM-dd'T'HH:mm:ss'Z'")
        for (p in patterns) {
            try {
                val sdf = SimpleDateFormat(p, Locale.US)
                val d = sdf.parse(iso)
                if (d != null) {
                    return SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault()).format(d)
                }
            } catch (ignored: Exception) {
            }
        }
        return iso
    }

    private fun dismissDriveDialog(dialog: androidx.appcompat.app.AlertDialog) {
        try {
            if (dialog.isShowing) dialog.dismiss()
        } catch (ignored: Exception) {
        }
    }

    fun showDriveOAuthSetupDialog() {
        val dp = resources.displayMetrics.density
        fun dpx(v: Int): Int = (v * dp).toInt()

        val scroll = ScrollView(this)
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dpx(20), dpx(4), dpx(20), dpx(8))
        }
        scroll.addView(column)

        val sha1 = GoogleDriveAuthHelper.getAppSha1Fingerprint(applicationContext) ?: "—"
        val pkg = applicationContext.packageName

        fun addValueRow(labelRes: Int, value: String) {
            val label = android.widget.TextView(this).apply {
                text = getString(labelRes)
                textSize = 13f
                alpha = 0.8f
                setPadding(0, dpx(10), 0, 0)
            }
            column.addView(label)
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
            }
            val valueView = android.widget.TextView(this).apply {
                text = value
                textSize = 13f
                typeface = Typeface.MONOSPACE
                setTextIsSelectable(true)
            }
            row.addView(valueView, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            val copyBtn = com.google.android.material.button.MaterialButton(this).apply {
                text = getString(R.string.drive_oauth_copy)
                textSize = 12f
                minimumWidth = 0
                minimumHeight = 0
                setPadding(dpx(10), dpx(4), dpx(10), dpx(4))
                setOnClickListener {
                    val cm = getSystemService(ClipboardManager::class.java)
                    cm.setPrimaryClip(ClipData.newPlainText("cardholder_oauth", value))
                    Toast.makeText(applicationContext, R.string.copied_to_clipboard, Toast.LENGTH_SHORT).show()
                }
            }
            row.addView(copyBtn)
            column.addView(row)
        }

        val intro = android.widget.TextView(this).apply {
            text = getString(R.string.drive_oauth_setup_intro)
            textSize = 14f
        }
        column.addView(intro)

        addValueRow(R.string.drive_oauth_package_label, pkg)
        addValueRow(R.string.drive_oauth_sha1_label, sha1)

        val steps = android.widget.TextView(this).apply {
            text = getString(R.string.drive_oauth_setup_steps)
            textSize = 13f
            setPadding(0, dpx(14), 0, dpx(6))
        }
        column.addView(steps)

        fun addLinkButton(labelRes: Int, url: String) {
            val btn = com.google.android.material.button.MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                text = getString(labelRes)
                textSize = 13f
                setOnClickListener {
                    try {
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                    } catch (e: Exception) {
                        Toast.makeText(applicationContext, R.string.failedOpeningFileManager, Toast.LENGTH_LONG).show()
                    }
                }
            }
            val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dpx(6)
            }
            column.addView(btn, lp)
        }

        addLinkButton(R.string.drive_oauth_open_drive_api, "https://console.cloud.google.com/apis/library/drive.googleapis.com")
        addLinkButton(R.string.drive_oauth_open_scopes, "https://console.cloud.google.com/auth/scopes")
        addLinkButton(R.string.drive_oauth_open_clients, "https://console.cloud.google.com/auth/clients/create")

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.drive_oauth_setup_title)
            .setView(scroll)
            .setPositiveButton(R.string.ok, null)
            .show()
    }

    private fun showDriveMessage(title: String, message: String) {
        MaterialAlertDialogBuilder(this)
            .setTitle(title)
            .setMessage(message)
            .setNeutralButton(R.string.ok, null)
            .create()
            .show()
    }
}
