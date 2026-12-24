package protect.card_locker

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.util.Log
import android.view.MenuItem
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.widget.Toolbar
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputLayout
import protect.card_locker.async.TaskHandler
import protect.card_locker.databinding.ImportExportActivityBinding
import protect.card_locker.importexport.DataFormat
import protect.card_locker.importexport.ImportExportResult
import protect.card_locker.importexport.ImportExportResultType
import protect.card_locker.share.CardFileShareHelper
import protect.card_locker.ui.FrostedWindowBlur
import java.io.File
import java.io.FileInputStream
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

    private val mTasks = TaskHandler()

    companion object {
        private const val TAG = "Catima"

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

            if (tempCopy != null && isCardHolderZip(tempCopy)) {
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
                        importDataFormat = DataFormat.Catima
                        startImport(stream, uri, DataFormat.Catima, null, true)
                    }
                } else {
                    tempCopy.delete()
                }
            } else {
                runOnUiThread {
                    if (action == Intent.ACTION_VIEW) {
                        chooseImportType(uri)
                    } else {
                        importAlertTitle = getString(R.string.importCardHolder)
                        importAlertMessage = getString(R.string.importCardHolderMessage)
                        importDataFormat = DataFormat.Catima
                        openFileForImport(uri, null)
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

    private fun chooseImportType(fileData: Uri?) {
        val betaImportOptions = mutableListOf<CharSequence>()
        betaImportOptions.add("Fidme")
        val importOptions = mutableListOf<CharSequence>()

        for (importOption in resources.getStringArray(R.array.import_types_array)) {
            var option = importOption
            if (betaImportOptions.contains(importOption)) {
                option = "$importOption (BETA)"
            }
            importOptions.add(option)
        }

        val builder = MaterialAlertDialogBuilder(this)
        builder.setTitle(R.string.chooseImportType)
            .setItems(importOptions.toTypedArray()) { _, which ->
                when (which) {
                    // Catima
                    0 -> {
                        importAlertTitle = getString(R.string.importCatima)
                        importAlertMessage = getString(R.string.importCatimaMessage)
                        importDataFormat = DataFormat.Catima
                    }
                    // Fidme
                    1 -> {
                        importAlertTitle = getString(R.string.importFidme)
                        importAlertMessage = getString(R.string.importFidmeMessage)
                        importDataFormat = DataFormat.Fidme
                    }
                    // Loyalty Card Keychain
                    2 -> {
                        importAlertTitle = getString(R.string.importLoyaltyCardKeychain)
                        importAlertMessage = getString(R.string.importLoyaltyCardKeychainMessage)
                        importDataFormat = DataFormat.Catima
                    }
                    // Voucher Vault
                    3 -> {
                        importAlertTitle = getString(R.string.importVoucherVault)
                        importAlertMessage = getString(R.string.importVoucherVaultMessage)
                        importDataFormat = DataFormat.VoucherVault
                    }
                    // Stocard
                    4 -> {
                        importAlertTitle = getString(R.string.importStocard)
                        importAlertMessage = getString(R.string.importStocardMessage)
                        importDataFormat = DataFormat.Stocard
                    }
                    // CardHolder
                    5 -> {
                        importAlertTitle = getString(R.string.importCardHolder)
                        importAlertMessage = getString(R.string.importCardHolderMessage)
                        importDataFormat = DataFormat.Catima
                    }

                    else -> throw IllegalArgumentException("Unknown DataFormat")
                }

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
}
