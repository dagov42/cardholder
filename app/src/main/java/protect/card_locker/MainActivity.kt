package protect.card_locker

import androidx.core.view.GravityCompat

import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import android.database.CursorIndexOutOfBoundsException
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.DisplayMetrics
import android.util.Log
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.ActivityResult
import androidx.activity.result.ActivityResultCallback
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.appcompat.view.ActionMode
import androidx.core.content.edit
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.tabs.TabLayout
import com.google.android.material.tabs.TabLayout.OnTabSelectedListener
import protect.card_locker.DBHelper.LoyaltyCardOrder
import protect.card_locker.DBHelper.LoyaltyCardOrderDirection
import protect.card_locker.LoyaltyCardCursorAdapter.CardAdapterListener
import protect.card_locker.cardview.LoyaltyCardViewActivity
import protect.card_locker.company.StoreCategory
import protect.card_locker.share.CardFileShareHelper
import protect.card_locker.ui.FrostedWindowBlur
import protect.card_locker.ui.InlineSearchAnimator
import protect.card_locker.update.UpdateManager
import protect.card_locker.databinding.ContentMainBinding
import protect.card_locker.databinding.MainActivityBinding
import protect.card_locker.databinding.SortingOptionBinding
import protect.card_locker.preferences.Settings
import protect.card_locker.preferences.SettingsActivity
import protect.card_locker.wearos.WearSyncPermissionRequester
import java.io.UnsupportedEncodingException
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : CatimaAppCompatActivity(), CardAdapterListener {
    private lateinit var binding: MainActivityBinding
    private lateinit var contentMainBinding: ContentMainBinding
    private lateinit var mDatabase: SQLiteDatabase
    private lateinit var mAdapter: LoyaltyCardCursorAdapter
    private var mCurrentActionMode: ActionMode? = null
    private var mSearchView: EditText? = null
    private var mLoyaltyCardCount = 0
    @JvmField
    var mFilter: String = ""
    private var mGroup: Any? = null
    private var mOrder: LoyaltyCardOrder = LoyaltyCardOrder.Alpha
    private var mOrderDirection: LoyaltyCardOrderDirection = LoyaltyCardOrderDirection.Ascending
    private var selectedTab: Int = 0
    private lateinit var groupsTabLayout: TabLayout
    private lateinit var mUpdateLoyaltyCardListRunnable: Runnable
    private lateinit var mSettingsLauncher: ActivityResultLauncher<Intent>
    private lateinit var mWearSyncPermissionRequester: WearSyncPermissionRequester

    private val mCurrentActionModeCallback: ActionMode.Callback = object : ActionMode.Callback {
        override fun onCreateActionMode(inputMode: ActionMode, inputMenu: Menu?): Boolean {
            inputMode.menuInflater.inflate(R.menu.card_longclick_menu, inputMenu)
            return true
        }

        override fun onPrepareActionMode(inputMode: ActionMode?, inputMenu: Menu?): Boolean {
            return false
        }

        override fun onActionItemClicked(inputMode: ActionMode, inputItem: MenuItem): Boolean {
            when (inputItem.itemId) {
                R.id.action_share -> {
                    try {
                        ImportURIHelper(this@MainActivity).startShareIntent(mAdapter.getSelectedItems())
                    } catch (e: UnsupportedEncodingException) {
                        Toast.makeText(
                            this@MainActivity,
                            R.string.failedGeneratingShareURL,
                            Toast.LENGTH_LONG
                        ).show()
                        e.printStackTrace()
                    }
                    inputMode.finish()
                    return true
                }
                R.id.action_share_file -> {
                    val ids = mAdapter.getSelectedItems().map { it.id }
                    inputMode.finish()
                    CardFileShareHelper.shareCards(this@MainActivity, ids)
                    return true
                }
                R.id.action_edit -> {
                    require(mAdapter.selectedItemCount == 1) { "Cannot edit more than 1 card at a time" }

                    startActivity(
                        Intent(applicationContext, LoyaltyCardEditActivity::class.java).apply {
                            putExtras(Bundle().apply {
                                putInt(
                                    LoyaltyCardEditActivity.BUNDLE_ID,
                                    mAdapter.getSelectedItems()[0].id
                                )
                                putBoolean(LoyaltyCardEditActivity.BUNDLE_UPDATE, true)
                            })
                        }
                    )

                    inputMode.finish()
                    return true
                }
                R.id.action_duplicate -> {
                    require(mAdapter.selectedItemCount == 1) { "Cannot duplicate more than 1 card at a time" }

                    startActivity(
                        Intent(applicationContext, LoyaltyCardEditActivity::class.java).apply {
                            putExtras(Bundle().apply {
                                putInt(
                                    LoyaltyCardEditActivity.BUNDLE_ID,
                                    mAdapter.getSelectedItems()[0].id
                                )
                                putBoolean(LoyaltyCardEditActivity.BUNDLE_DUPLICATE_ID, true)
                            })
                        }
                    )

                    inputMode.finish()
                    return true
                }
                R.id.action_delete -> {
                    MaterialAlertDialogBuilder(this@MainActivity).apply {
                        // The following may seem weird, but it is necessary to give translators enough flexibility.
                        // For example, in Russian, Android's plural quantity "one" actually refers to "any number ending on 1 but not ending in 11".
                        // So while in English the extra non-plural form seems unnecessary duplication, it is necessary to give translators enough flexibility.
                        // In here, we use the plain string when meaning exactly 1, and otherwise use the plural forms
                        if (mAdapter.selectedItemCount == 1) {
                            setTitle(R.string.deleteTitle)
                            setMessage(R.string.deleteConfirmation)
                        } else {
                            setTitle(
                                getResources().getQuantityString(
                                    R.plurals.deleteCardsTitle,
                                    mAdapter.selectedItemCount,
                                    mAdapter.selectedItemCount
                                )
                            )
                            setMessage(
                                getResources().getQuantityString(
                                    R.plurals.deleteCardsConfirmation,
                                    mAdapter.selectedItemCount,
                                    mAdapter.selectedItemCount
                                )
                            )
                        }

                        setPositiveButton(
                            R.string.confirm
                        ) { dialog, _ ->
                            for (loyaltyCard in mAdapter.getSelectedItems()) {
                                Log.d(TAG, "Deleting card: " + loyaltyCard.id)

                                DBHelper.deleteLoyaltyCard(mDatabase, this@MainActivity, loyaltyCard.id)
                            }
                            val tab = groupsTabLayout.getTabAt(selectedTab)
                            mGroup = tab?.tag

                            updateLoyaltyCardList(true)
                            dialog.dismiss()
                        }

                        setNegativeButton(R.string.cancel) { dialog, _ ->
                            dialog.dismiss()
                        }
                    }.create().show()

                    return true
                }
                R.id.action_archive -> {
                    for (loyaltyCard in mAdapter.getSelectedItems()) {
                        Log.d(TAG, "Archiving card: " + loyaltyCard.id)
                        DBHelper.updateLoyaltyCardArchiveStatus(mDatabase, loyaltyCard.id, 1)
                        updateLoyaltyCardList(false)
                        inputMode.finish()
                        invalidateOptionsMenu()
                    }
                    return true
                }
                R.id.action_unarchive -> {
                    for (loyaltyCard in mAdapter.getSelectedItems()) {
                        Log.d(TAG, "Unarchiving card: " + loyaltyCard.id)
                        DBHelper.updateLoyaltyCardArchiveStatus(mDatabase, loyaltyCard.id, 0)
                        updateLoyaltyCardList(false)
                        inputMode.finish()
                        invalidateOptionsMenu()
                    }
                    return true
                }
                R.id.action_star -> {
                    for (loyaltyCard in mAdapter.getSelectedItems()) {
                        Log.d(TAG, "Starring card: " + loyaltyCard.id)
                        DBHelper.updateLoyaltyCardStarStatus(mDatabase, loyaltyCard.id, 1)
                        updateLoyaltyCardList(false)
                        inputMode.finish()
                    }
                    return true
                }
                R.id.action_unstar -> {
                    for (loyaltyCard in mAdapter.getSelectedItems()) {
                        Log.d(TAG, "Unstarring card: " + loyaltyCard.id)
                        DBHelper.updateLoyaltyCardStarStatus(mDatabase, loyaltyCard.id, 0)
                        updateLoyaltyCardList(false)
                        inputMode.finish()
                    }
                    return true
                }
            }

            return false
        }

        override fun onDestroyActionMode(inputMode: ActionMode?) {
            mAdapter.clearSelections()
            mCurrentActionMode = null
        }
    }

    override fun onCreate(inputSavedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(inputSavedInstanceState)

        // Delete old cache files
        // These could be temporary images for the cropper, temporary images in LoyaltyCard toBundle/writeParcel/ etc.
        Thread {
            val twentyFourHoursAgo = System.currentTimeMillis() - (1000 * 60 * 60 * 24)
            val tempFiles = cacheDir.listFiles()

            if (tempFiles == null) {
                Log.e(
                    TAG,
                    "getCacheDir().listFiles() somehow returned null, this should never happen... Skipping cache cleanup..."
                )
                return@Thread
            }
            for (file in tempFiles) {
                if (file.lastModified() < twentyFourHoursAgo) {
                    if (!file.delete()) {
                        Log.w(TAG, "Failed to delete cache file " + file.path)
                    }
                }
            }
        }.start()

        // We should extract the share intent after we called the super.onCreate as it may need to spawn a dialog window and the app needs to be initialized to not crash
        extractIntentFields(intent)

        binding = MainActivityBinding.inflate(layoutInflater)
        setContentView(binding.getRoot())
        Utils.applyWindowInsets(binding.getRoot())
        setSupportActionBar(binding.toolbar)
        title = getString(R.string.main_screen_title)
        val drawerParams = binding.settingsDrawer.layoutParams
        drawerParams.width = resources.displayMetrics.widthPixels / 3
        binding.settingsDrawer.layoutParams = drawerParams
        groupsTabLayout = binding.groups
        contentMainBinding = ContentMainBinding.bind(binding.include.getRoot())
        setupInlineSearch()

        mDatabase = DBHelper(this).writableDatabase
        StoreCategory.migrateExistingCards(this, mDatabase)

        mUpdateLoyaltyCardListRunnable = Runnable {
            updateLoyaltyCardList(false)
        }

        groupsTabLayout.addOnTabSelectedListener(object : OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) {
                selectedTab = tab.position
                Log.d("onTabSelected", "Tab Position " + tab.position)
                mGroup = tab.tag
                updateLoyaltyCardList(false)
                // Store active tab in Shared Preference to restore next app launch
                applicationContext.getSharedPreferences(
                    getString(R.string.sharedpreference_active_tab),
                    MODE_PRIVATE
                ).edit {
                    putInt(
                        getString(R.string.sharedpreference_active_tab),
                        tab.position
                    )
                }
            }

            override fun onTabUnselected(tab: TabLayout.Tab?) {
            }

            override fun onTabReselected(tab: TabLayout.Tab?) {
            }
        })

        mAdapter = LoyaltyCardCursorAdapter(this, null, this, mUpdateLoyaltyCardListRunnable)
        contentMainBinding.list.setAdapter(mAdapter)
        registerForContextMenu(contentMainBinding.list)
        contentMainBinding.cardStackView.listener = object : StackCardsView.Listener {
            override fun onStackCardDetails(cardId: Int) {
                openLoyaltyCardDetails(cardId)
            }

            override fun onStackCardEdit(cardId: Int) {
                openLoyaltyCardEdit(cardId)
            }
        }

        mSettingsLauncher = registerForActivityResult(
            StartActivityForResult()
        ) { result: ActivityResult? ->
            if (result?.resultCode == RESULT_OK) {
                val intent = result.data
                if (intent != null && intent.getBooleanExtra(RESTART_ACTIVITY_INTENT, false)) {
                    recreate()
                }
            }
        }

        mWearSyncPermissionRequester = WearSyncPermissionRequester(this, this)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (binding.drawerLayout.isDrawerOpen(GravityCompat.START)) {
                    binding.drawerLayout.closeDrawer(GravityCompat.START)
                } else if (contentMainBinding.cardStackView.closeOpenCard()) {
                    return
                } else if (InlineSearchAnimator.isOpen(binding.inlineSearchContainer)) {
                    hideInlineSearch()
                } else {
                    finish()
                }
            }
        })

        if (!BuildConfig.DEBUG) {
            UpdateManager.checkAutomatically(this)
        }
    }

    override fun onResume() {
        super.onResume()

        if (mCurrentActionMode != null) {
            mAdapter.clearSelections()
            mCurrentActionMode!!.finish()
        }

        if (binding.inlineSearchContainer.visibility == View.VISIBLE && mSearchView != null) {
            mFilter = mSearchView!!.text.toString()
        }
        // Start of active tab logic
        updateTabGroups(groupsTabLayout)

        // Restore selected tab from Shared Preference
        selectedTab = applicationContext.getSharedPreferences(
            getString(R.string.sharedpreference_active_tab),
            MODE_PRIVATE
        ).getInt(getString(R.string.sharedpreference_active_tab), 0)

        // Restore sort preferences from Shared Preferences
        mOrder = Utils.getLoyaltyCardOrder(this)
        mOrderDirection = Utils.getLoyaltyCardOrderDirection(this)

        mGroup = null

        if (groupsTabLayout.tabCount != 0) {
            var tab = groupsTabLayout.getTabAt(selectedTab)
            if (tab == null) {
                tab = groupsTabLayout.getTabAt(0)
            }

            groupsTabLayout.selectTab(tab)
            checkNotNull(tab)
            mGroup = tab.tag
        } else {
            scaleScreen()
        }

        updateLoyaltyCardList(true)

        // End of active tab logic

        binding.fabAdd.setOnClickListener {
            startActivity(Intent(applicationContext, LoyaltyCardEditActivity::class.java))
        }

        binding.drawerMenuButton.setOnClickListener {
            if (binding.drawerLayout.isDrawerOpen(GravityCompat.START)) {
                binding.drawerLayout.closeDrawer(GravityCompat.START)
            } else {
                binding.drawerLayout.openDrawer(GravityCompat.START)
            }
        }
        binding.drawerCategories.setOnClickListener {
            binding.drawerLayout.closeDrawer(GravityCompat.START)
            startActivity(Intent(applicationContext, ManageGroupsActivity::class.java))
        }
        binding.drawerImportExport.setOnClickListener {
            binding.drawerLayout.closeDrawer(GravityCompat.START)
            startActivity(Intent(applicationContext, ImportExportActivity::class.java))
        }
        binding.drawerSettings.setOnClickListener {
            binding.drawerLayout.closeDrawer(GravityCompat.START)
            mSettingsLauncher.launch(Intent(applicationContext, SettingsActivity::class.java))
        }
        binding.drawerHelp.setOnClickListener {
            binding.drawerLayout.closeDrawer(GravityCompat.START)
            showHelpDialog()
        }

        binding.drawerAbout.setOnClickListener {
            binding.drawerLayout.closeDrawer(GravityCompat.START)
            startActivity(Intent(applicationContext, AboutActivity::class.java))
        }
        binding.bottomSearchButton.setOnClickListener {
            toggleInlineSearch()
        }

        // Apply column count setting to card list
        val layoutManager = contentMainBinding.list.layoutManager as GridLayoutManager?
        if (layoutManager != null) {
            val settings = Settings(this)
            layoutManager.setSpanCount(settings.getPreferredColumnCount())
        }

        mWearSyncPermissionRequester.synchronize()
        handleCategoryIntent()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
    }

    private fun handleCategoryIntent() {
        val category = intent.getStringExtra(EXTRA_OPEN_CATEGORY)
        if (category != null && StoreCategory.isCategory(category)) {
            var foundTab = false
            for (i in 0 until groupsTabLayout.tabCount) {
                val tab = groupsTabLayout.getTabAt(i)
                val g = tab?.tag as? Group
                if (g != null && g._id == category) {
                    groupsTabLayout.selectTab(tab)
                    selectedTab = i
                    foundTab = true
                    break
                }
            }
            if (!foundTab) {
                mGroup = StoreCategory.ensureGroup(mDatabase, category)
                updateLoyaltyCardList(false)
            }
            intent.removeExtra(EXTRA_OPEN_CATEGORY)
        }
    }

    private fun displayCardSetupOptions(menu: Menu, shouldShow: Boolean) {
        for (id in intArrayOf(R.id.action_display_options, R.id.action_sort)) {
            menu.findItem(id).isVisible = shouldShow
        }
    }

    private fun showHelpDialog() {
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.drawer_help)
            .setMessage(R.string.help_dialog_body)
            .setPositiveButton(R.string.drawer_about) { _, _ ->
                startActivity(Intent(applicationContext, AboutActivity::class.java))
            }
            .setNegativeButton(R.string.close_dialog, null)
            .create()
        FrostedWindowBlur.applyAndShow(dialog)
    }

    private fun updateLoyaltyCardCount() {
        mLoyaltyCardCount = DBHelper.getLoyaltyCardCount(mDatabase)
    }

    private fun updateLoyaltyCardList(updateCount: Boolean) {
        var group: Group? = null
        if (mGroup != null) {
            group = mGroup as Group
        }

        mAdapter.swapCursor(
            DBHelper.getLoyaltyCardCursor(
                mDatabase,
                mFilter,
                group,
                mOrder,
                mOrderDirection,
                if (mAdapter.showingArchivedCards()) DBHelper.LoyaltyCardArchiveFilter.All else DBHelper.LoyaltyCardArchiveFilter.Unarchived
            )
        )

        if (updateCount) {
            updateLoyaltyCardCount()
            // Update menu icons if necessary
            invalidateOptionsMenu()
        }

        val settings = Settings(this)
        val isStackView = settings.getCardViewMode() == Settings.CARD_VIEW_STACK
        if (contentMainBinding.list.layoutManager is GridLayoutManager) {
            (contentMainBinding.list.layoutManager as GridLayoutManager).spanCount = settings.getPreferredColumnCount()
        }
        contentMainBinding.cardStackView.visibility = if (isStackView && mLoyaltyCardCount > 0 && mAdapter.itemCount > 0) View.VISIBLE else View.GONE

        if (mLoyaltyCardCount > 0) {
            // We want the cardList to be visible regardless of the filtered match count
            // to ensure that the noMatchingCardsText doesn't end up being shown below
            // the keyboard
            contentMainBinding.helpSection.visibility = View.GONE
            contentMainBinding.noGroupCardsText.visibility = View.GONE

            if (mAdapter.itemCount > 0) {
                contentMainBinding.list.visibility = if (isStackView) View.GONE else View.VISIBLE
                contentMainBinding.noMatchingCardsText.visibility = View.GONE
                if (isStackView) {
                    val stackCards = ArrayList<LoyaltyCard>()
                    for (i in 0 until mAdapter.itemCount) {
                        stackCards.add(mAdapter.getCard(i))
                    }
                    contentMainBinding.cardStackView.setCards(stackCards)
                }
            } else {
                contentMainBinding.list.visibility = View.GONE
                if (!mFilter.isEmpty()) {
                    // Actual Empty Search Result
                    contentMainBinding.noMatchingCardsText.visibility = View.VISIBLE
                    contentMainBinding.noGroupCardsText.visibility = View.GONE
                } else {
                    // Group Tab with no Group Cards
                    contentMainBinding.noMatchingCardsText.visibility = View.GONE
                    contentMainBinding.noGroupCardsText.visibility = View.VISIBLE
                }
            }
        } else {
            contentMainBinding.list.visibility = View.GONE
            contentMainBinding.helpSection.visibility = View.VISIBLE

            contentMainBinding.noMatchingCardsText.visibility = View.GONE
            contentMainBinding.noGroupCardsText.visibility = View.GONE
        }

        if (mCurrentActionMode != null) {
            mCurrentActionMode!!.finish()
        }

        ListWidget().updateAll(mAdapter.mContext)
        ShortcutHelper.updateShortcuts(mAdapter.mContext)
    }

    private fun processParseResultList(parseResultList: MutableList<ParseResult?>) {
        require(!parseResultList.isEmpty()) { "parseResultList may not be empty" }

        Utils.makeUserChooseParseResultFromList(
            this@MainActivity,
            parseResultList,
            object : ParseResultListDisambiguatorCallback {
                override fun onUserChoseParseResult(parseResult: ParseResult) {
                    val intent =
                        Intent(applicationContext, LoyaltyCardEditActivity::class.java)
                    val bundle = parseResult.toLoyaltyCardBundle(this@MainActivity)
                    intent.putExtras(bundle)
                    startActivity(intent)
                }

                override fun onUserDismissedSelector() {
                    finish()
                }
            })
    }

    private fun onSharedIntent(intent: Intent) {
        val receivedAction = intent.action
        val receivedType = intent.type

        if (receivedAction == null || receivedType == null) {
            return
        }

        // Check for shared text
        if (receivedAction == Intent.ACTION_SEND && receivedType == "text/plain") {
            val loyaltyCard = LoyaltyCard()
            loyaltyCard.setCardId(intent.getStringExtra(Intent.EXTRA_TEXT)!!)
            processParseResultList(mutableListOf(ParseResult(ParseResultType.BARCODE_ONLY, loyaltyCard)))
        } else {
            // Parse whatever file was sent, regardless of opening or sharing
            val data: Uri? = when (receivedAction) {
                Intent.ACTION_VIEW -> {
                    intent.data
                }
                Intent.ACTION_SEND -> {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                }
                else -> {
                    Log.e(TAG, "Wrong action type to parse intent")
                    return
                }
            }

            importFile(data, receivedType)
        }
    }

    private fun importFile(data: Uri?, receivedType: String) {
        lifecycleScope.launch {
            val parseResultList: MutableList<ParseResult?> = withContext(Dispatchers.IO) {
                try {
                    when {
                        receivedType.startsWith("image/") ->
                            Utils.retrieveBarcodesFromImage(this@MainActivity, data)

                        receivedType == "application/pdf" ->
                            Utils.retrieveBarcodesFromPdf(this@MainActivity, data)

                        receivedType == "application/vnd.apple.pkpass" ||
                                receivedType == "application/vnd-com.apple.pkpass" ->
                            Utils.retrieveBarcodesFromPkPass(this@MainActivity, data)
                        // FIXME: espass is not pkpass
                        // However, several users stated in https://github.com/CatimaLoyalty/Android/issues/2197 that the formats are extremely similar to the point they could rename an .espass file to .pkpass and have it imported
                        // So it makes sense to "unofficially" treat it as a PKPASS for now, even though not completely correct
                        receivedType == "application/vnd.espass-espass" ->
                            Utils.retrieveBarcodesFromPkPass(this@MainActivity, data)

                        receivedType == "application/vnd.apple.pkpasses" ->
                            Utils.retrieveBarcodesFromPkPasses(this@MainActivity, data)

                        else -> {
                            Log.e(TAG, "Wrong mime-type")
                            return@withContext null
                        }
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Parsing failed: $e");
                    e.printStackTrace();
                    Utils.showToast(this@MainActivity, R.string.errorReadingFile, Toast.LENGTH_LONG);
                    return@withContext null;
                }
            } ?: return@launch

            if (parseResultList.isEmpty()) {
                Utils.showToast(this@MainActivity, R.string.noBarcodeFound, Toast.LENGTH_LONG);
                finish()
                return@launch
            }

            processParseResultList(parseResultList)
        }
    }

    private fun extractIntentFields(intent: Intent) {
        onSharedIntent(intent)
    }

    fun updateTabGroups(groupsTabLayout: TabLayout) {
        val newGroups = DBHelper.getGroups(mDatabase)
            .filter { StoreCategory.isCategory(it._id) && DBHelper.getGroupCardCount(mDatabase, it._id) > 0 }
            .sortedBy { StoreCategory.indexOf(it._id) }

        if (newGroups.isEmpty()) {
            groupsTabLayout.removeAllTabs()
            groupsTabLayout.visibility = View.GONE
            return
        }

        groupsTabLayout.removeAllTabs()
        groupsTabLayout.addTab(
            groupsTabLayout.newTab().apply {
                setText(R.string.all)
                tag = null
            },
            false
        )

        for (group in newGroups) {
            groupsTabLayout.addTab(
                groupsTabLayout.newTab().apply {
                    text = group._id
                    tag = group
                },
                false
            )
        }

        groupsTabLayout.visibility = View.VISIBLE
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_SEARCH_QUERY, mSearchView?.text?.toString() ?: "")
    }

    override fun onRestoreInstanceState(savedInstanceState: Bundle) {
        super.onRestoreInstanceState(savedInstanceState)
        val restoredQuery = savedInstanceState.getString(STATE_SEARCH_QUERY, "") ?: ""
        mFilter = restoredQuery
        if (restoredQuery.isNotEmpty()) {
            binding.inlineSearchContainer.visibility = View.VISIBLE
            mSearchView?.setText(restoredQuery)
        }
    }

    override fun onCreateOptionsMenu(inputMenu: Menu): Boolean {
        menuInflater.inflate(R.menu.main_menu, inputMenu)
        displayCardSetupOptions(inputMenu, mLoyaltyCardCount > 0)
        return super.onCreateOptionsMenu(inputMenu)
    }

    override fun onOptionsItemSelected(inputItem: MenuItem): Boolean {
        when (inputItem.itemId) {
            android.R.id.home -> {
                onBackPressedDispatcher.onBackPressed()
            }
            R.id.action_display_options -> {
                mAdapter.showDisplayOptionsDialog()
                invalidateOptionsMenu()
                return true
            }
            R.id.action_sort -> {
                val currentIndex = AtomicInteger()
                val loyaltyCardOrders = listOf<LoyaltyCardOrder?>(*LoyaltyCardOrder.entries.toTypedArray())
                for (i in loyaltyCardOrders.indices) {
                    if (mOrder == loyaltyCardOrders[i]) {
                        currentIndex.set(i)
                        break
                    }
                }

                MaterialAlertDialogBuilder(this@MainActivity).apply {
                    setTitle(R.string.sort_by)

                    val sortingOptionBinding = SortingOptionBinding.inflate(LayoutInflater.from(this@MainActivity), null, false)
                    val customLayout: View = sortingOptionBinding.getRoot()
                    setView(customLayout)

                    val showReversed = sortingOptionBinding.checkBoxReverse

                    showReversed.isChecked = mOrderDirection == LoyaltyCardOrderDirection.Descending

                    setSingleChoiceItems(
                        R.array.sort_types_array,
                        currentIndex.get()
                    ) { _: DialogInterface?, which: Int ->
                        currentIndex.set(which)
                    }

                    setPositiveButton(
                        R.string.sort
                    ) { dialog, _ ->
                        setSort(
                            loyaltyCardOrders[currentIndex.get()]!!,
                            if (showReversed.isChecked) LoyaltyCardOrderDirection.Descending else LoyaltyCardOrderDirection.Ascending
                        )
                        ListWidget().updateAll(this@MainActivity)
                        dialog?.dismiss()
                    }

                    setNegativeButton(R.string.cancel) { dialog, _ ->
                        dialog.dismiss()
                    }
                }.create().show()

                return true
            }
        }

        return super.onOptionsItemSelected(inputItem)
    }

    private fun setupInlineSearch() {
        val edit = binding.inlineSearchView
        mSearchView = edit
        edit.addTextChangedListener(object : SimpleTextWatcher() {
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                mFilter = s?.toString() ?: ""
                val currentTab = groupsTabLayout.getTabAt(groupsTabLayout.selectedTabPosition)
                mGroup = currentTab?.tag
                updateLoyaltyCardList(false)
            }
        })
        edit.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                hideKeyboard()
                true
            } else {
                false
            }
        }
        binding.inlineSearchCloseButton.setOnClickListener {
            hideInlineSearch()
        }
    }

    private fun toggleInlineSearch() {
        InlineSearchAnimator.toggle(binding.inlineSearchContainer, binding.inlineSearchView) {
            clearInlineFilter()
        }
    }

    private fun hideInlineSearch() {
        InlineSearchAnimator.hide(binding.inlineSearchContainer, binding.inlineSearchView) {
            clearInlineFilter()
        }
    }

    private fun clearInlineFilter() {
        mFilter = ""
        mSearchView?.let { edit ->
            if (edit.text.isNotEmpty()) {
                edit.setText("")
            }
            edit.clearFocus()
        }
        updateLoyaltyCardList(false)
        hideKeyboard()
    }

    private fun hideKeyboard() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(binding.root.windowToken, 0)
    }

    private fun setSort(order: LoyaltyCardOrder, direction: LoyaltyCardOrderDirection) {
        // Update values
        mOrder = order
        mOrderDirection = direction

        // Store in Shared Preference to restore next app launch
        applicationContext.getSharedPreferences(
            getString(R.string.sharedpreference_sort),
            MODE_PRIVATE
        ).edit {
            putString(
                getString(R.string.sharedpreference_sort_order),
                order.name
            )
            putString(
                getString(R.string.sharedpreference_sort_direction),
                direction.name
            )
        }

        // Update card list
        updateLoyaltyCardList(false)
    }

    override fun onRowLongClicked(inputPosition: Int) {
        enableActionMode(inputPosition)
    }

    private fun enableActionMode(inputPosition: Int) {
        if (mCurrentActionMode == null) {
            mCurrentActionMode = startSupportActionMode(mCurrentActionModeCallback)
        }
        toggleSelection(inputPosition)
    }

    private fun scaleScreen() {
        val displayMetrics = DisplayMetrics()
        windowManager.defaultDisplay.getMetrics(displayMetrics)
        val screenHeight = displayMetrics.heightPixels
        val mediumSizePx = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            MEDIUM_SCALE_FACTOR_DIP.toFloat(),
            getResources().displayMetrics
        )
        val shouldScaleSmaller = screenHeight < mediumSizePx

        binding.include.welcomeIcon.visibility = if (shouldScaleSmaller) View.GONE else View.VISIBLE
    }

    private fun toggleSelection(inputPosition: Int) {
        mAdapter.toggleSelection(inputPosition)
        val count = mAdapter.selectedItemCount

        if (count == 0) {
            mCurrentActionMode!!.finish()
        } else {
            mCurrentActionMode!!.title = getResources().getQuantityString(
                R.plurals.selectedCardCount,
                count,
                count
            )

            val editItem = mCurrentActionMode!!.menu.findItem(R.id.action_edit)
            val duplicateItem = mCurrentActionMode!!.menu.findItem(R.id.action_duplicate)
            val archiveItem = mCurrentActionMode!!.menu.findItem(R.id.action_archive)
            val unarchiveItem = mCurrentActionMode!!.menu.findItem(R.id.action_unarchive)
            val starItem = mCurrentActionMode!!.menu.findItem(R.id.action_star)
            val unstarItem = mCurrentActionMode!!.menu.findItem(R.id.action_unstar)

            var hasStarred = false
            var hasUnstarred = false
            var hasArchived = false
            var hasUnarchived = false

            for (loyaltyCard in mAdapter.getSelectedItems()) {
                if (loyaltyCard.starStatus == 1) {
                    hasStarred = true
                } else {
                    hasUnstarred = true
                }

                if (loyaltyCard.archiveStatus == 1) {
                    hasArchived = true
                } else {
                    hasUnarchived = true
                }

                // We have all types, no need to keep checking
                if (hasStarred && hasUnstarred && hasArchived && hasUnarchived) {
                    break
                }
            }

            unarchiveItem.isVisible = hasArchived
            archiveItem.isVisible = hasUnarchived

            if (count == 1) {
                starItem.isVisible = !hasStarred
                unstarItem.isVisible = !hasUnstarred
                editItem.isVisible = true
                editItem.isEnabled = true
                duplicateItem.isVisible = true
                duplicateItem.isEnabled = true
            } else {
                starItem.isVisible = hasUnstarred
                unstarItem.isVisible = hasStarred

                editItem.isVisible = false
                editItem.isEnabled = false
                duplicateItem.isVisible = false
                duplicateItem.isEnabled = false
            }

            mCurrentActionMode!!.invalidate()
        }
    }


    override fun onRowClicked(inputPosition: Int) {
        if (mAdapter.selectedItemCount > 0) {
            enableActionMode(inputPosition)
        } else {
            // FIXME
            //
            // There is a really nasty edge case that can happen when someone taps a card but right
            // after it swipes (very small window, hard to reproduce). The cursor gets replaced and
            // may not have a card at the ID number that is returned from onRowClicked.
            //
            // The proper fix, obviously, would involve makes sure an onFling can't happen while a
            // click is being processed. Sadly, I have not yet found a way to make that possible.
            val loyaltyCard: LoyaltyCard
            try {
                loyaltyCard = mAdapter.getCard(inputPosition)
            } catch (e: CursorIndexOutOfBoundsException) {
                Log.w(TAG, "Prevented crash from tap + swipe on ID $inputPosition: $e")
                return
            }

            startActivity(
                Intent(this, LoyaltyCardViewActivity::class.java).apply {
                    action = ""
                    putExtras(Bundle().apply {
                        putInt(LoyaltyCardViewActivity.BUNDLE_ID, loyaltyCard.id)

                        putIntegerArrayList(LoyaltyCardViewActivity.BUNDLE_CARDLIST, currentCardIdList())
                    })
                }
            )
        }
    }

    private fun currentCardIdList(): ArrayList<Int?> {
        val cardList = ArrayList<Int?>()
        for (i in 0..<mAdapter.itemCount) {
            cardList.add(mAdapter.getCard(i).id)
        }
        return cardList
    }

    private fun openLoyaltyCardDetails(cardId: Int) {
        startActivity(
            Intent(this, LoyaltyCardViewActivity::class.java).apply {
                action = ""
                putExtras(Bundle().apply {
                    putInt(LoyaltyCardViewActivity.BUNDLE_ID, cardId)
                    putIntegerArrayList(LoyaltyCardViewActivity.BUNDLE_CARDLIST, currentCardIdList())
                })
            }
        )
    }

    private fun openLoyaltyCardEdit(cardId: Int) {
        startActivity(
            Intent(this, LoyaltyCardEditActivity::class.java).apply {
                putExtra(LoyaltyCardEditActivity.BUNDLE_ID, cardId)
                putExtra(LoyaltyCardEditActivity.BUNDLE_UPDATE, true)
            }
        )
    }

    companion object {
        private const val TAG = "Catima"
        const val RESTART_ACTIVITY_INTENT: String = "restart_activity_intent"
        const val EXTRA_OPEN_CATEGORY: String = "openCategory"

        private const val MEDIUM_SCALE_FACTOR_DIP = 460
        const val STATE_SEARCH_QUERY: String = "SEARCH_QUERY"
    }
}
