package protect.card_locker

import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.os.Bundle
import android.view.LayoutInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.core.view.GravityCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import protect.card_locker.company.StoreCategory
import protect.card_locker.company.StocardCompanyCatalog
import protect.card_locker.databinding.ManageGroupsActivityBinding
import protect.card_locker.preferences.SettingsActivity
import protect.card_locker.ui.FrostedWindowBlur
import protect.card_locker.ui.InlineSearchAnimator

class ManageGroupsActivity : CatimaAppCompatActivity() {
    private lateinit var binding: ManageGroupsActivityBinding
    private lateinit var mDatabase: SQLiteDatabase
    private lateinit var mHelpText: TextView
    private lateinit var mGroupList: RecyclerView
    private lateinit var mAdapter: CategoryAdapter
    private lateinit var mSettingsLauncher: ActivityResultLauncher<Intent>

    private var allCategories: List<String> = StoreCategory.LABELS

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        binding = ManageGroupsActivityBinding.inflate(layoutInflater)
        setTitle(R.string.store_categories_title)
        setContentView(binding.root)
        Utils.applyWindowInsets(binding.root)
        setSupportActionBar(binding.toolbar)
        enableToolbarBackButton()

        val drawerParams = binding.settingsDrawer.layoutParams
        drawerParams.width = resources.displayMetrics.widthPixels / 3
        binding.settingsDrawer.layoutParams = drawerParams

        mDatabase = DBHelper(this).writableDatabase

        mGroupList = binding.include.list
        mHelpText = binding.include.helpText
        mGroupList.layoutManager = LinearLayoutManager(applicationContext)
        mAdapter = CategoryAdapter()
        mGroupList.adapter = mAdapter

        mSettingsLauncher = registerForActivityResult(StartActivityForResult()) { result ->
            val data = result.data
            if (result.resultCode == RESULT_OK && data != null && data.getBooleanExtra(MainActivity.RESTART_ACTIVITY_INTENT, false)) {
                recreate()
            }
        }

        setupInlineSearch()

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
        binding.bottomSearchButton.setOnClickListener {
            toggleInlineSearch()
        }

        binding.drawerCategories.setOnClickListener {
            binding.drawerLayout.closeDrawer(GravityCompat.START)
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

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    binding.drawerLayout.isDrawerOpen(GravityCompat.START) -> binding.drawerLayout.closeDrawer(GravityCompat.START)
                    InlineSearchAnimator.isOpen(binding.inlineSearchContainer) -> hideInlineSearch()
                    else -> finish()
                }
            }
        })
    }

    override fun onResume() {
        super.onResume()
        updateCategoryList()
    }

    private fun setupInlineSearch() {
        val edit = binding.inlineSearchView
        edit.addTextChangedListener(object : SimpleTextWatcher() {
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                updateCategoryList()
            }
        })
        binding.inlineSearchCloseButton.setOnClickListener {
            hideInlineSearch()
        }
    }

    private fun toggleInlineSearch() {
        InlineSearchAnimator.toggle(binding.inlineSearchContainer, binding.inlineSearchView) {
            clearCategoryFilter()
        }
    }

    private fun hideInlineSearch() {
        InlineSearchAnimator.hide(binding.inlineSearchContainer, binding.inlineSearchView) {
            clearCategoryFilter()
        }
    }

    private fun clearCategoryFilter() {
        if (binding.inlineSearchView.text?.isNotEmpty() == true) {
            binding.inlineSearchView.setText("")
        } else {
            updateCategoryList()
        }
        binding.inlineSearchView.clearFocus()
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(binding.root.windowToken, 0)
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

    private fun updateCategoryList() {
        val query = StocardCompanyCatalog.normalizeSearch(binding.inlineSearchView.text?.toString())
        val filtered = if (query.isEmpty()) {
            allCategories
        } else {
            allCategories.filter { StocardCompanyCatalog.normalizeSearch(it).contains(query) }
        }
        mAdapter.submitList(filtered)

        if (filtered.isEmpty()) {
            mGroupList.visibility = View.GONE
            mHelpText.visibility = View.VISIBLE
            mHelpText.setText(R.string.noMatchingGiftCards)
        } else {
            mGroupList.visibility = View.VISIBLE
            mHelpText.visibility = View.GONE
        }
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == android.R.id.home) {
            onBackPressedDispatcher.onBackPressed()
            return true
        }
        return super.onOptionsItemSelected(item)
    }

    private inner class CategoryAdapter : RecyclerView.Adapter<CategoryAdapter.Holder>() {
        private var items: List<String> = allCategories

        fun submitList(newItems: List<String>) {
            items = newItems
            notifyDataSetChanged()
        }

        inner class Holder(view: View) : RecyclerView.ViewHolder(view)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val v = LayoutInflater.from(parent.context).inflate(R.layout.item_category_row, parent, false)
            return Holder(v)
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val label = items[position]
            val view = holder.itemView
            val badge = view.findViewById<TextView>(R.id.categoryBadge)
            badge.text = label.take(1)
            badge.background.mutate().setTint(StoreCategory.colorFor(label))
            view.findViewById<TextView>(R.id.categoryName).text = label

            val count = DBHelper.getGroupCardCount(mDatabase, label)
            view.findViewById<TextView>(R.id.categoryCount).text =
                resources.getQuantityString(R.plurals.groupCardCount, count, count)

            view.setOnClickListener {
                StoreCategory.ensureGroup(mDatabase, label)
                val intent = Intent(applicationContext, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                    putExtra(MainActivity.EXTRA_OPEN_CATEGORY, label)
                }
                startActivity(intent)
            }
        }

        override fun getItemCount(): Int = items.size
    }
}
