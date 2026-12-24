package protect.card_locker;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.content.ComponentName;
import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.view.GravityCompat;
import androidx.drawerlayout.widget.DrawerLayout;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ApplicationProvider;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.LooperMode;

import protect.card_locker.company.StoreCategory;

@RunWith(RobolectricTestRunner.class)
public class ManageGroupsActivityTest {

    @Test
    @LooperMode(LooperMode.Mode.PAUSED)
    public void categoriesScreenShowsCategoryRowsAndBottomBarSearchAndDrawer() {
        Context context = ApplicationProvider.getApplicationContext();
        TestHelpers.getEmptyDb(context);
        SQLiteDatabase db = new DBHelper(context).getWritableDatabase();

        int cardId = (int) DBHelper.insertLoyaltyCard(db, "Пятёрочка", "", null, null, new java.math.BigDecimal("0"), null, "123", null, CatimaBarcode.fromBarcode(com.google.zxing.BarcodeFormat.EAN_13), java.nio.charset.StandardCharsets.ISO_8859_1, android.graphics.Color.BLACK, 0, null, 0);
        StoreCategory.applyCategoryToCard(db, cardId, "Супермаркеты");

        final ManageGroupsActivity activity = Robolectric.buildActivity(ManageGroupsActivity.class).setup().get();

        LinearLayout island = activity.findViewById(R.id.bottomIsland);
        assertNotNull(island);
        assertEquals(3, island.getChildCount());
        assertEquals(island, activity.findViewById(R.id.fabAdd).getParent());

        assertEquals(activity.getString(R.string.store_categories_title), activity.getTitle().toString());

        RecyclerView list = activity.findViewById(R.id.list);
        assertEquals(StoreCategory.LABELS.size(), list.getAdapter().getItemCount());

        // Verify count text of first category (Супермаркеты) is 1 карта
        RecyclerView.Adapter rawAdapter = list.getAdapter();
        RecyclerView.ViewHolder holder = rawAdapter.onCreateViewHolder(list, 0);
        rawAdapter.onBindViewHolder(holder, 0);
        TextView countView = holder.itemView.findViewById(R.id.categoryCount);
        assertEquals(activity.getResources().getQuantityString(R.plurals.groupCardCount, 1, 1), countView.getText().toString());

        // Click row opens MainActivity filtered by category
        holder.itemView.performClick();
        android.content.Intent opened = shadowOf(activity).peekNextStartedActivity();
        assertNotNull(opened);
        assertEquals(new ComponentName(activity, MainActivity.class), opened.getComponent());
        assertEquals("Супермаркеты", opened.getStringExtra(MainActivity.EXTRA_OPEN_CATEGORY));

        // Plus button in bar opens new card editor
        activity.findViewById(R.id.fabAdd).performClick();
        android.content.Intent addIntent = shadowOf(activity).peekNextStartedActivity();
        assertNotNull(addIntent);
        assertEquals(new ComponentName(activity, LoyaltyCardEditActivity.class), addIntent.getComponent());

        // Search lens filters categories by Russian name
        activity.findViewById(R.id.bottomSearchButton).performClick();
        shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(400));
        assertEquals(View.VISIBLE, activity.findViewById(R.id.inlineSearchContainer).getVisibility());
        EditText search = activity.findViewById(R.id.inlineSearchView);
        search.setText("аптек");
        assertEquals(1, list.getAdapter().getItemCount());
        rawAdapter.onBindViewHolder(holder, 0);
        assertEquals("Аптеки и здоровье", ((TextView) holder.itemView.findViewById(R.id.categoryName)).getText().toString());

        activity.getOnBackPressedDispatcher().onBackPressed();
        shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(400));
        assertFalse(activity.isFinishing());
        assertEquals(View.GONE, activity.findViewById(R.id.inlineSearchContainer).getVisibility());
        assertEquals(StoreCategory.LABELS.size(), list.getAdapter().getItemCount());

        // Drawer width 1/3 and same items
        DrawerLayout drawer = activity.findViewById(R.id.drawerLayout);
        View drawerPanel = activity.findViewById(R.id.settingsDrawer);
        assertEquals(activity.getResources().getDisplayMetrics().widthPixels / 3, drawerPanel.getLayoutParams().width);
        drawer.openDrawer(GravityCompat.START, false);
        assertTrue(drawer.isDrawerOpen(GravityCompat.START));
        drawer.closeDrawer(GravityCompat.START, false);

        activity.findViewById(R.id.drawerImportExport).performClick();
        assertNotNull(shadowOf(activity).peekNextStartedActivity());
        assertEquals(new ComponentName(activity, ImportExportActivity.class),
                shadowOf(activity).peekNextStartedActivity().getComponent());

        db.close();
    }
}
