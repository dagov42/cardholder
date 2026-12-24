package protect.card_locker;

import androidx.core.view.GravityCompat;

import static android.os.Looper.getMainLooper;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Color;
import android.net.Uri;
import android.os.Looper;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ApplicationProvider;

import com.google.android.material.tabs.TabLayout;
import com.google.zxing.BarcodeFormat;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadows.ShadowActivity;
import org.robolectric.shadows.ShadowContentResolver;
import org.robolectric.shadows.ShadowToast;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

@RunWith(RobolectricTestRunner.class)
public class MainActivityTest {
    private SharedPreferences prefs;

    @org.junit.Before
    public void setEnglishLocale() {
        TestHelpers.useEnglishLocale(ApplicationProvider.getApplicationContext());
    }

    @Test
    @LooperMode(LooperMode.Mode.PAUSED)
    public void pkpassSharedIntentReadsOffMainThreadAndProcessesOnMainThread() throws Exception {
        Uri uri = Uri.parse("content://test/cloud-backed.pkpass");
        CountDownLatch readStarted = new CountDownLatch(1);
        CountDownLatch streamClosed = new CountDownLatch(1);
        AtomicReference<Looper> readLooper = new AtomicReference<>();
        InputStream pkpass = getClass().getResourceAsStream(
                "pkpass/DCBLN24/DCBLN24-QLUKT-1-passbook.pkpass");
        assertNotNull(pkpass);
        new ShadowContentResolver().registerInputStream(
                uri, new RecordingInputStream(pkpass, readStarted, streamClosed, readLooper));

        Intent intent = new Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.apple.pkpass");
        ActivityController<MainActivity> controller =
                Robolectric.buildActivity(MainActivity.class, intent).create().start().resume().visible();
        MainActivity activity = controller.get();

        // Do NOT idle the main looper here: the read runs on a real background
        // thread, so the latch fires without it, and idling would run the
        // main-thread continuation and defeat the ordering assertion below.
        assertTrue(readStarted.await(5, TimeUnit.SECONDS));
        // The read must not happen on the main looper. This is the property the
        // fix is about; it is asserted directly rather than inferred from
        // ordering. Robolectric drains the main looper during .visible(), so by
        // the time the test regains control the whole import has already run to
        // completion and there is no observable in-between state to assert on.
        assertTrue(readLooper.get() != getMainLooper());
        assertTrue(streamClosed.await(5, TimeUnit.SECONDS));

        waitFor(() -> shadowOf(activity).peekNextStartedActivity() != null);
        Intent editIntent = shadowOf(activity).getNextStartedActivity();
        assertEquals(LoyaltyCardEditActivity.class.getName(), editIntent.getComponent().getClassName());
        assertNotNull(editIntent.getExtras());
        controller.destroy();
    }

    @Test
    @LooperMode(LooperMode.Mode.PAUSED)
    public void destroyingActivityCancelsPendingPkpassResult() throws Exception {
        Uri uri = Uri.parse("content://test/pending-cloud-backed.pkpass");
        CountDownLatch readStarted = new CountDownLatch(1);
        CountDownLatch releaseRead = new CountDownLatch(1);
        CountDownLatch streamClosed = new CountDownLatch(1);
        InputStream pkpass = getClass().getResourceAsStream(
                "pkpass/DCBLN24/DCBLN24-QLUKT-1-passbook.pkpass");
        assertNotNull(pkpass);
        new ShadowContentResolver().registerInputStream(
                uri, new BlockingInputStream(pkpass, readStarted, releaseRead, streamClosed));

        Intent intent = new Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.apple.pkpass");
        ActivityController<MainActivity> controller =
                Robolectric.buildActivity(MainActivity.class, intent).create().start().resume();
        MainActivity activity = controller.get();

        waitFor(() -> readStarted.getCount() == 0);
        controller.destroy();
        releaseRead.countDown();
        assertTrue(streamClosed.await(5, TimeUnit.SECONDS));
        shadowOf(getMainLooper()).idle();

        assertNull(shadowOf(activity).peekNextStartedActivity());
        assertFalse(ShadowToast.showedToast(activity.getString(R.string.errorReadingFile)));
    }

    private static void waitFor(BooleanSupplier condition) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!condition.getAsBoolean() && System.nanoTime() < deadline) {
            shadowOf(getMainLooper()).idle();
            Thread.sleep(10);
        }
        shadowOf(getMainLooper()).idle();
        assertTrue("Timed out waiting for asynchronous activity work", condition.getAsBoolean());
    }

    private static class RecordingInputStream extends FilterInputStream {
        private final CountDownLatch readStarted;
        private final CountDownLatch streamClosed;
        private final AtomicReference<Looper> readLooper;

        RecordingInputStream(
                InputStream inputStream,
                CountDownLatch readStarted,
                CountDownLatch streamClosed,
                AtomicReference<Looper> readLooper) {
            super(inputStream);
            this.readStarted = readStarted;
            this.streamClosed = streamClosed;
            this.readLooper = readLooper;
        }

        private void recordRead() {
            readLooper.compareAndSet(null, Looper.myLooper());
            readStarted.countDown();
        }

        @Override
        public int read() throws IOException {
            recordRead();
            return super.read();
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            recordRead();
            return super.read(buffer, offset, length);
        }

        @Override
        public void close() throws IOException {
            try {
                super.close();
            } finally {
                streamClosed.countDown();
            }
        }
    }

    private static class BlockingInputStream extends FilterInputStream {
        private final CountDownLatch readStarted;
        private final CountDownLatch releaseRead;
        private final CountDownLatch streamClosed;

        BlockingInputStream(
                InputStream inputStream,
                CountDownLatch readStarted,
                CountDownLatch releaseRead,
                CountDownLatch streamClosed) {
            super(inputStream);
            this.readStarted = readStarted;
            this.releaseRead = releaseRead;
            this.streamClosed = streamClosed;
        }

        private void awaitRelease() throws IOException {
            readStarted.countDown();
            try {
                if (!releaseRead.await(5, TimeUnit.SECONDS)) {
                    throw new IOException("Timed out waiting to release provider stream");
                }
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new IOException(exception);
            }
        }

        @Override
        public int read() throws IOException {
            awaitRelease();
            return super.read();
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            awaitRelease();
            return super.read(buffer, offset, length);
        }

        @Override
        public void close() throws IOException {
            try {
                super.close();
            } finally {
                streamClosed.countDown();
            }
        }
    }

    @Test
    public void initiallyNoLoyaltyCards() {
        Activity activity = Robolectric.setupActivity(MainActivity.class);
        assertNotNull(activity);

        LinearLayout helpSection = activity.findViewById(R.id.helpSection);
        assertEquals(View.VISIBLE, helpSection.getVisibility());

        TextView noMatchingCardsText = activity.findViewById(R.id.noMatchingCardsText);
        assertEquals(View.GONE, noMatchingCardsText.getVisibility());

        RecyclerView list = activity.findViewById(R.id.list);
        assertEquals(View.GONE, list.getVisibility());
    }

    @Test
    public void onCreateShouldInflateLayout() {
        final MainActivity activity = Robolectric.setupActivity(MainActivity.class);

        final Menu menu = shadowOf(activity).getOptionsMenu();
        assertNotNull(menu);

        assertEquals(menu.size(), 2);
        assertEquals("Sort", menu.findItem(R.id.action_sort).getTitle().toString());
        assertEquals("Display options", menu.findItem(R.id.action_display_options).getTitle().toString());
        for (int i = 0; i < menu.size(); i++) {
            int id = menu.getItem(i).getItemId();
            assertTrue(id == R.id.action_display_options || id == R.id.action_sort);
        }
    }

    @Test
    public void clickAddOpensCardEditorDirectlyAndDrawerCategoriesOpensCategories() {
        final MainActivity activity = Robolectric.setupActivity(MainActivity.class);

        activity.findViewById(R.id.fabAdd).performClick();
        ShadowActivity shadowActivity = shadowOf(activity);
        assertNull(org.robolectric.shadows.ShadowDialog.getLatestDialog());
        Intent editIntent = shadowActivity.getNextStartedActivity();
        assertNotNull(editIntent);
        assertEquals(new ComponentName(activity, LoyaltyCardEditActivity.class), editIntent.getComponent());
        assertFalse(editIntent.getBooleanExtra(LoyaltyCardEditActivity.BUNDLE_AUTO_OPEN_COMPANY_PICKER, false));

        activity.findViewById(R.id.drawerCategories).performClick();
        Intent catIntent = shadowActivity.getNextStartedActivity();
        assertNotNull(catIntent);
        assertEquals(new ComponentName(activity, ManageGroupsActivity.class), catIntent.getComponent());
    }

    @Test
    @LooperMode(LooperMode.Mode.PAUSED)
    public void searchBarExpandsGraduallyAndHonoursZeroAnimationScale() {
        final MainActivity activity = Robolectric.buildActivity(MainActivity.class).create().start().resume().get();
        android.view.View container = activity.findViewById(R.id.inlineSearchContainer);

        activity.findViewById(R.id.bottomSearchButton).performClick();
        assertEquals(View.VISIBLE, container.getVisibility());
        assertEquals(0, container.getLayoutParams().height);
        assertTrue(container.getAlpha() < 1.0f);

        shadowOf(getMainLooper()).idleFor(java.time.Duration.ofMillis(500));
        assertEquals(ViewGroup.LayoutParams.WRAP_CONTENT, container.getLayoutParams().height);
        assertEquals(1.0f, container.getAlpha(), 0.01f);

        activity.getOnBackPressedDispatcher().onBackPressed();
        assertEquals(View.VISIBLE, container.getVisibility());
        assertEquals("", activity.mFilter);
        shadowOf(getMainLooper()).idleFor(java.time.Duration.ofMillis(500));
        assertEquals(View.GONE, container.getVisibility());
        assertFalse(activity.isFinishing());

        android.provider.Settings.Global.putFloat(activity.getContentResolver(), android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 0f);
        try {
            activity.findViewById(R.id.bottomSearchButton).performClick();
            assertEquals(View.VISIBLE, container.getVisibility());
            assertEquals(ViewGroup.LayoutParams.WRAP_CONTENT, container.getLayoutParams().height);
            assertEquals(1.0f, container.getAlpha(), 0.01f);
            activity.getOnBackPressedDispatcher().onBackPressed();
            assertEquals(View.GONE, container.getVisibility());
        } finally {
            android.provider.Settings.Global.putFloat(activity.getContentResolver(), android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f);
        }
    }

    @Test
    @LooperMode(LooperMode.Mode.PAUSED)
    public void bottomPanelAndLeftDrawerWork() throws Exception {
        final MainActivity activity = Robolectric.setupActivity(MainActivity.class);
        androidx.drawerlayout.widget.DrawerLayout drawer = activity.findViewById(R.id.drawerLayout);
        android.view.View drawerPanel = activity.findViewById(R.id.settingsDrawer);

        assertNotNull(drawer);
        assertEquals(activity.getResources().getDisplayMetrics().widthPixels / 3, drawerPanel.getLayoutParams().width);
        assertEquals(3, ((android.widget.LinearLayout) activity.findViewById(R.id.bottomIsland)).getChildCount());
        assertEquals(activity.findViewById(R.id.bottomIsland), activity.findViewById(R.id.fabAdd).getParent());
        assertTrue(!drawer.isDrawerOpen(GravityCompat.START));

        activity.findViewById(R.id.drawerMenuButton).performClick();
        assertTrue(isDrawerOpeningFlagSet(drawerPanel));

        drawer.closeDrawer(GravityCompat.START, false);
        assertTrue(!drawer.isDrawerOpen(GravityCompat.START));

        drawer.openDrawer(GravityCompat.START, false);
        assertTrue(drawer.isDrawerOpen(GravityCompat.START));
        activity.getOnBackPressedDispatcher().onBackPressed();
        assertTrue(!activity.isFinishing());
        drawer.closeDrawer(GravityCompat.START, false);

        activity.findViewById(R.id.bottomSearchButton).performClick();
        shadowOf(getMainLooper()).idleFor(java.time.Duration.ofMillis(400));
        shadowOf(getMainLooper()).idleFor(java.time.Duration.ofMillis(100));
        assertTrue(activity.findViewById(R.id.toolbar) != null);
        assertEquals(View.VISIBLE, activity.findViewById(R.id.inlineSearchContainer).getVisibility());

        activity.findViewById(R.id.drawerImportExport).performClick();
        assertNotNull(shadowOf(activity).peekNextStartedActivity());
        assertEquals(new ComponentName(activity, protect.card_locker.ImportExportActivity.class),
                shadowOf(activity).peekNextStartedActivity().getComponent());
    }

    @Test
    public void addOneLoyaltyCard() {
        ActivityController activityController = Robolectric.buildActivity(MainActivity.class).create();

        Activity mainActivity = (Activity) activityController.get();
        activityController.start();
        activityController.resume();

        LinearLayout helpSection = mainActivity.findViewById(R.id.helpSection);
        TextView noMatchingCardsText = mainActivity.findViewById(R.id.noMatchingCardsText);
        RecyclerView list = mainActivity.findViewById(R.id.list);

        assertEquals(0, list.getAdapter().getItemCount());

        SQLiteDatabase database = TestHelpers.getEmptyDb(mainActivity).getWritableDatabase();
        DBHelper.insertLoyaltyCard(database, "store", "note", null, null, new BigDecimal("0"), null, "cardId", null, CatimaBarcode.fromBarcode(BarcodeFormat.UPC_A), StandardCharsets.ISO_8859_1, Color.BLACK, 0, null,0);

        assertEquals(View.VISIBLE, helpSection.getVisibility());
        assertEquals(View.GONE, noMatchingCardsText.getVisibility());
        assertEquals(View.GONE, list.getVisibility());

        activityController.pause();
        activityController.resume();

        assertEquals(View.GONE, helpSection.getVisibility());
        assertEquals(View.GONE, noMatchingCardsText.getVisibility());
        assertEquals(View.VISIBLE, list.getVisibility());

        assertEquals(1, list.getAdapter().getItemCount());

        database.close();
    }

    @Test
    public void cardIdHiddenByDefault() {
        ActivityController activityController = Robolectric.buildActivity(MainActivity.class).create();

        Activity mainActivity = (Activity) activityController.get();
        activityController.start();
        activityController.resume();
        activityController.visible();

        RecyclerView list = mainActivity.findViewById(R.id.list);

        SQLiteDatabase database = TestHelpers.getEmptyDb(mainActivity).getWritableDatabase();
        DBHelper.insertLoyaltyCard(database, "store", "", null, null, new BigDecimal("0"), null, "1234567890", null, CatimaBarcode.fromBarcode(BarcodeFormat.UPC_A), StandardCharsets.ISO_8859_1, Color.BLACK, 0, null, 0);

        activityController.pause();
        activityController.resume();
        activityController.visible();

        assertEquals(1, list.getAdapter().getItemCount());

        // Make sure there is enough space to render all
        list.measure(0, 0);
        list.layout(0, 0, 100, 1000);

        // Card ID is hidden by default
        TextView cardIdField = list.findViewHolderForAdapterPosition(0).itemView.findViewById(R.id.cardId);
        assertEquals(View.GONE, cardIdField.getVisibility());

        database.close();
    }

    @Test
    public void showCardIdDisplayOption() {
        // The display option is read in the adapter's constructor (during onCreate), so the
        // preference must be set before the activity is built.
        SharedPreferences cardDetailsPref = ApplicationProvider.getApplicationContext().getSharedPreferences(
                ApplicationProvider.getApplicationContext().getString(R.string.sharedpreference_card_details),
                Activity.MODE_PRIVATE);
        cardDetailsPref.edit().putBoolean(
                ApplicationProvider.getApplicationContext().getString(R.string.sharedpreference_card_details_show_card_id), true).apply();

        ActivityController activityController = Robolectric.buildActivity(MainActivity.class).create();

        Activity mainActivity = (Activity) activityController.get();
        activityController.start();
        activityController.resume();
        activityController.visible();

        RecyclerView list = mainActivity.findViewById(R.id.list);

        SQLiteDatabase database = TestHelpers.getEmptyDb(mainActivity).getWritableDatabase();
        DBHelper.insertLoyaltyCard(database, "store", "", null, null, new BigDecimal("0"), null, "1234567890", null, CatimaBarcode.fromBarcode(BarcodeFormat.UPC_A), StandardCharsets.ISO_8859_1, Color.BLACK, 0, null, 0);

        activityController.pause();
        activityController.resume();
        activityController.visible();

        assertEquals(1, list.getAdapter().getItemCount());

        // Make sure there is enough space to render all
        list.measure(0, 0);
        list.layout(0, 0, 100, 1000);

        TextView cardIdField = list.findViewHolderForAdapterPosition(0).itemView.findViewById(R.id.cardId);
        assertEquals(View.VISIBLE, cardIdField.getVisibility());
        assertEquals("1234567890", cardIdField.getText().toString());

        database.close();
    }

    @Test
    public void addFourLoyaltyCardsTwoStarred()  // Main screen showing starred cards on top correctly
    {
        ActivityController activityController = Robolectric.buildActivity(MainActivity.class).create();

        Activity mainActivity = (Activity) activityController.get();
        activityController.start();
        activityController.resume();
        activityController.visible();

        LinearLayout helpSection = mainActivity.findViewById(R.id.helpSection);
        TextView noMatchingCardsText = mainActivity.findViewById(R.id.noMatchingCardsText);
        RecyclerView list = mainActivity.findViewById(R.id.list);

        assertEquals(0, list.getAdapter().getItemCount());

        SQLiteDatabase database = TestHelpers.getEmptyDb(mainActivity).getWritableDatabase();
        DBHelper.insertLoyaltyCard(database, "storeB", "note", null, null, new BigDecimal("0"), null, "cardId", null, CatimaBarcode.fromBarcode(BarcodeFormat.UPC_A), StandardCharsets.ISO_8859_1, Color.BLACK, 0, null,0);
        DBHelper.insertLoyaltyCard(database, "storeA", "note", null, null, new BigDecimal("0"), null, "cardId", null, CatimaBarcode.fromBarcode(BarcodeFormat.UPC_A), StandardCharsets.ISO_8859_1, Color.BLACK, 0, null,0);
        DBHelper.insertLoyaltyCard(database, "storeD", "note", null, null, new BigDecimal("0"), null, "cardId", null, CatimaBarcode.fromBarcode(BarcodeFormat.UPC_A), StandardCharsets.ISO_8859_1, Color.BLACK, 1, null,0);
        DBHelper.insertLoyaltyCard(database, "storeC", "note", null, null, new BigDecimal("0"), null, "cardId", null, CatimaBarcode.fromBarcode(BarcodeFormat.UPC_A), StandardCharsets.ISO_8859_1, Color.BLACK, 1, null,0);

        assertEquals(View.VISIBLE, helpSection.getVisibility());
        assertEquals(View.GONE, noMatchingCardsText.getVisibility());
        assertEquals(View.GONE, list.getVisibility());

        activityController.pause();
        activityController.resume();
        activityController.visible();

        assertEquals(View.GONE, helpSection.getVisibility());
        assertEquals(View.GONE, noMatchingCardsText.getVisibility());
        assertEquals(View.VISIBLE, list.getVisibility());

        assertEquals(4, list.getAdapter().getItemCount());

        // Make sure there is enough space to render all
        list.measure(0, 0);
        list.layout(0, 0, 100, 1000);

        assertEquals("storeC", ((TextView) list.findViewHolderForAdapterPosition(0).itemView.findViewById(R.id.thumbnail_text)).getText());
        assertEquals("storeD", ((TextView) list.findViewHolderForAdapterPosition(1).itemView.findViewById(R.id.thumbnail_text)).getText());
        assertEquals("storeA", ((TextView) list.findViewHolderForAdapterPosition(2).itemView.findViewById(R.id.thumbnail_text)).getText());
        assertEquals("storeB", ((TextView) list.findViewHolderForAdapterPosition(3).itemView.findViewById(R.id.thumbnail_text)).getText());

        database.close();
    }

    @Test
    public void testGroups() {
        ActivityController activityController = Robolectric.buildActivity(MainActivity.class).create();

        Activity mainActivity = (Activity) activityController.get();
        activityController.start();
        activityController.resume();

        SQLiteDatabase database = TestHelpers.getEmptyDb(mainActivity).getWritableDatabase();
        TabLayout groupTabs = mainActivity.findViewById(R.id.groups);
        assertEquals(0, groupTabs.getTabCount());

        int c1 = (int) DBHelper.insertLoyaltyCard(database, "Пятёрочка", "", null, null, new java.math.BigDecimal("0"), null, "c1", null, CatimaBarcode.fromBarcode(BarcodeFormat.EAN_13), java.nio.charset.StandardCharsets.ISO_8859_1, Color.BLACK, 0, null, 0);
        int c2 = (int) DBHelper.insertLoyaltyCard(database, "Ригла", "", null, null, new java.math.BigDecimal("0"), null, "c2", null, CatimaBarcode.fromBarcode(BarcodeFormat.EAN_13), java.nio.charset.StandardCharsets.ISO_8859_1, Color.BLACK, 0, null, 0);

        // Non-category manual group alone does not create category tabs
        DBHelper.insertGroup(database, "ManualGroup");
        activityController.pause().start().resume();
        assertEquals(0, groupTabs.getTabCount());

        protect.card_locker.company.StoreCategory.applyCategoryToCard(database, c1, "Супермаркеты");
        activityController.pause().start().resume();
        assertEquals(2, groupTabs.getTabCount());
        assertEquals(mainActivity.getString(R.string.all), groupTabs.getTabAt(0).getText().toString());
        assertEquals("Супермаркеты", groupTabs.getTabAt(1).getText().toString());

        protect.card_locker.company.StoreCategory.applyCategoryToCard(database, c2, "Аптеки и здоровье");
        activityController.pause().start().resume();
        assertEquals(3, groupTabs.getTabCount());
        assertEquals("Аптеки и здоровье", groupTabs.getTabAt(2).getText().toString());

        protect.card_locker.company.StoreCategory.applyCategoryToCard(database, c1, "Аптеки и здоровье");
        activityController.pause().start().resume();
        assertEquals(2, groupTabs.getTabCount());

        database.close();
    }


    @Test
    public void testFiltering() {
        // FIXME: This test directly sets mFilter instead of using mSearchView, making it not test the search flow correctly
        // It may falsely succeed or fail, but we're leaving it here so we at least test something instead of nothing
        ActivityController activityController = Robolectric.buildActivity(MainActivity.class).create();

        MainActivity mainActivity = (MainActivity) activityController.get();

        activityController.start();
        activityController.resume();

        LinearLayout helpSection = mainActivity.findViewById(R.id.helpSection);
        TextView noMatchingCardsText = mainActivity.findViewById(R.id.noMatchingCardsText);
        RecyclerView list = mainActivity.findViewById(R.id.list);
        TabLayout groupTabs = mainActivity.findViewById(R.id.groups);

        SQLiteDatabase database = TestHelpers.getEmptyDb(mainActivity).getWritableDatabase();
        DBHelper.insertLoyaltyCard(database, "The First Store", "Initial note", null, null, new BigDecimal("0"), null, "cardId", null, CatimaBarcode.fromBarcode(BarcodeFormat.UPC_A), StandardCharsets.ISO_8859_1, Color.BLACK, 0, null,0);
        DBHelper.insertLoyaltyCard(database, "The Second Store", "Secondary note", null, null, new BigDecimal("0"), null, "cardId", null, CatimaBarcode.fromBarcode(BarcodeFormat.UPC_A), StandardCharsets.ISO_8859_1, Color.BLACK, 0, null,0);

        List<Group> groups = new ArrayList<>();
        groups.add(protect.card_locker.company.StoreCategory.ensureGroup(database, "Супермаркеты"));
        DBHelper.setLoyaltyCardGroups(database, 1, groups);

        activityController.pause();
        activityController.resume();

        assertEquals(View.GONE, helpSection.getVisibility());
        assertEquals(View.GONE, noMatchingCardsText.getVisibility());
        assertEquals(View.VISIBLE, list.getVisibility());

        assertEquals(2, list.getAdapter().getItemCount());

        mainActivity.mFilter = "store";

        activityController.pause();
        activityController.resume();

        Configuration configuration = mainActivity.getResources().getConfiguration();
        configuration.orientation = Configuration.ORIENTATION_LANDSCAPE;
        mainActivity.onConfigurationChanged(configuration);

        configuration.orientation = Configuration.ORIENTATION_PORTRAIT;
        mainActivity.onConfigurationChanged(configuration);

        configuration.orientation = Configuration.ORIENTATION_LANDSCAPE;
        mainActivity.onConfigurationChanged(configuration);

        assertEquals(View.GONE, helpSection.getVisibility());
        assertEquals(View.GONE, noMatchingCardsText.getVisibility());
        assertEquals(View.VISIBLE, list.getVisibility());

        assertEquals(2, list.getAdapter().getItemCount());

        // Switch to Group one
        groupTabs.selectTab(groupTabs.getTabAt(1));

        activityController.pause();
        activityController.resume();

        assertEquals(View.GONE, helpSection.getVisibility());
        assertEquals(View.GONE, noMatchingCardsText.getVisibility());
        assertEquals(View.VISIBLE, list.getVisibility());

        assertEquals(1, list.getAdapter().getItemCount());

        // Switch back to all groups
        groupTabs.selectTab(groupTabs.getTabAt(0));

        assertEquals(View.GONE, helpSection.getVisibility());
        assertEquals(View.GONE, noMatchingCardsText.getVisibility());
        assertEquals(View.VISIBLE, list.getVisibility());

        assertEquals(2, list.getAdapter().getItemCount());

        mainActivity.mFilter = "first";

        activityController.pause();
        activityController.resume();

        assertEquals(View.GONE, helpSection.getVisibility());
        assertEquals(View.GONE, noMatchingCardsText.getVisibility());
        assertEquals(View.VISIBLE, list.getVisibility());

        assertEquals(1, list.getAdapter().getItemCount());

        // Switch to Group one
        groupTabs.selectTab(groupTabs.getTabAt(1));

        activityController.pause();
        activityController.resume();

        assertEquals(View.GONE, helpSection.getVisibility());
        assertEquals(View.GONE, noMatchingCardsText.getVisibility());
        assertEquals(View.VISIBLE, list.getVisibility());

        assertEquals(1, list.getAdapter().getItemCount());

        // Switch back to all groups
        groupTabs.selectTab(groupTabs.getTabAt(0));

        assertEquals(View.GONE, helpSection.getVisibility());
        assertEquals(View.GONE, noMatchingCardsText.getVisibility());
        assertEquals(View.VISIBLE, list.getVisibility());

        assertEquals(1, list.getAdapter().getItemCount());

        mainActivity.mFilter = "initial";

        activityController.pause();
        activityController.resume();

        assertEquals(View.GONE, helpSection.getVisibility());
        assertEquals(View.GONE, noMatchingCardsText.getVisibility());
        assertEquals(View.VISIBLE, list.getVisibility());

        assertEquals(1, list.getAdapter().getItemCount());

        // Switch to Group one
        groupTabs.selectTab(groupTabs.getTabAt(1));

        activityController.pause();
        activityController.resume();

        assertEquals(View.GONE, helpSection.getVisibility());
        assertEquals(View.GONE, noMatchingCardsText.getVisibility());
        assertEquals(View.VISIBLE, list.getVisibility());

        assertEquals(1, list.getAdapter().getItemCount());

        // Switch back to all groups
        groupTabs.selectTab(groupTabs.getTabAt(0));

        assertEquals(View.GONE, helpSection.getVisibility());
        assertEquals(View.GONE, noMatchingCardsText.getVisibility());
        assertEquals(View.VISIBLE, list.getVisibility());

        assertEquals(1, list.getAdapter().getItemCount());

        mainActivity.mFilter = "second";

        configuration.orientation = Configuration.ORIENTATION_LANDSCAPE;
        mainActivity.onConfigurationChanged(configuration);

        configuration.orientation = Configuration.ORIENTATION_PORTRAIT;
        mainActivity.onConfigurationChanged(configuration);

        activityController.pause();
        activityController.resume();

        assertEquals(View.GONE, helpSection.getVisibility());
        assertEquals(View.GONE, noMatchingCardsText.getVisibility());
        assertEquals(View.VISIBLE, list.getVisibility());

        assertEquals(1, list.getAdapter().getItemCount());

        // Switch to Group one
        groupTabs.selectTab(groupTabs.getTabAt(1));

        activityController.pause();
        activityController.resume();

        shadowOf(getMainLooper()).idle();

        assertEquals(View.GONE, helpSection.getVisibility());
        assertEquals(View.VISIBLE, noMatchingCardsText.getVisibility());
        assertEquals(View.GONE, list.getVisibility());

        assertEquals(0, list.getAdapter().getItemCount());

        // Switch back to all groups
        groupTabs.selectTab(groupTabs.getTabAt(0));

        assertEquals(View.GONE, helpSection.getVisibility());
        assertEquals(View.GONE, noMatchingCardsText.getVisibility());
        assertEquals(View.VISIBLE, list.getVisibility());

        assertEquals(1, list.getAdapter().getItemCount());

        mainActivity.mFilter = "company";

        // Rotate to landscape (right)
        configuration.orientation = Configuration.ORIENTATION_LANDSCAPE;
        mainActivity.onConfigurationChanged(configuration);

        activityController.pause();
        activityController.resume();

        shadowOf(getMainLooper()).idle();

        assertEquals(View.GONE, helpSection.getVisibility());
        assertEquals(View.VISIBLE, noMatchingCardsText.getVisibility());
        assertEquals(View.GONE, list.getVisibility());

        assertEquals(0, list.getAdapter().getItemCount());

        // Switch to Group one
        groupTabs.selectTab(groupTabs.getTabAt(1));

        activityController.pause();
        activityController.resume();

        shadowOf(getMainLooper()).idle();

        assertEquals(View.GONE, helpSection.getVisibility());
        assertEquals(View.VISIBLE, noMatchingCardsText.getVisibility());
        assertEquals(View.GONE, list.getVisibility());

        assertEquals(0, list.getAdapter().getItemCount());

        // Switch back to all groups
        groupTabs.selectTab(groupTabs.getTabAt(0));

        assertEquals(View.GONE, helpSection.getVisibility());
        assertEquals(View.VISIBLE, noMatchingCardsText.getVisibility());
        assertEquals(View.GONE, list.getVisibility());

        assertEquals(0, list.getAdapter().getItemCount());

        mainActivity.mFilter = "";

        activityController.pause();
        activityController.resume();

        shadowOf(getMainLooper()).idle();

        assertEquals(View.GONE, helpSection.getVisibility());
        assertEquals(View.GONE, noMatchingCardsText.getVisibility());
        assertEquals(View.VISIBLE, list.getVisibility());

        assertEquals(2, list.getAdapter().getItemCount());

        // Switch to Group one
        groupTabs.selectTab(groupTabs.getTabAt(1));

        activityController.pause();
        activityController.resume();

        shadowOf(getMainLooper()).idle();

        assertEquals(View.GONE, helpSection.getVisibility());
        assertEquals(View.GONE, noMatchingCardsText.getVisibility());
        assertEquals(View.VISIBLE, list.getVisibility());

        assertEquals(1, list.getAdapter().getItemCount());

        // Switch back to all groups
        groupTabs.selectTab(groupTabs.getTabAt(0));

        assertEquals(View.GONE, helpSection.getVisibility());
        assertEquals(View.GONE, noMatchingCardsText.getVisibility());
        assertEquals(View.VISIBLE, list.getVisibility());

        assertEquals(2, list.getAdapter().getItemCount());

        database.close();
    }

    @Test
    public void testSearchQueryRestorationAfterNavigatingBack() {
        ActivityController activityController = Robolectric.buildActivity(MainActivity.class).create().start().resume();

        MainActivity mainActivity = (MainActivity) activityController.get();
        mainActivity.findViewById(R.id.bottomSearchButton).performClick();
        shadowOf(getMainLooper()).idleFor(java.time.Duration.ofMillis(400));

        android.widget.EditText searchView = mainActivity.findViewById(R.id.inlineSearchView);
        searchView.setText("store");

        assertEquals("store", searchView.getText().toString());
        assertEquals("store", mainActivity.mFilter);
        assertEquals(View.VISIBLE, mainActivity.findViewById(R.id.inlineSearchContainer).getVisibility());

        mainActivity.getOnBackPressedDispatcher().onBackPressed();
        shadowOf(getMainLooper()).idleFor(java.time.Duration.ofMillis(400));

        assertFalse(mainActivity.isFinishing());
        assertEquals(View.GONE, mainActivity.findViewById(R.id.inlineSearchContainer).getVisibility());
        assertEquals("", mainActivity.mFilter);

        activityController.pause().stop().destroy();
    }

    @Test
    @LooperMode(LooperMode.Mode.PAUSED)
    public void editorFieldsAndScanAutoFillWork() {
        Intent intent = new Intent(ApplicationProvider.getApplicationContext(), LoyaltyCardEditActivity.class);
        final LoyaltyCardEditActivity activity = Robolectric.buildActivity(LoyaltyCardEditActivity.class, intent).setup().get();

        android.widget.AutoCompleteTextView typeField = activity.findViewById(R.id.barcodeTypeField);
        assertEquals(View.GONE, ((android.view.View) activity.findViewById(R.id.barcodeTypeView).getParent()).getVisibility());
        assertEquals(View.GONE, ((android.view.View) activity.findViewById(R.id.barcodeEncodingView).getParent()).getVisibility());
        assertEquals(View.GONE, ((android.view.View) activity.findViewById(R.id.barcodeIdView).getParent()).getVisibility());

        android.widget.EditText noteEdit = activity.findViewById(R.id.noteEdit);
        assertTrue(noteEdit.isShown());
        noteEdit.setText("Заметка для проверки");
        assertEquals("Заметка для проверки", activity.viewModel.getLoyaltyCard().note);

        android.view.View caption = activity.findViewById(R.id.barcodeCaptionText);
        assertEquals(View.GONE, caption.getVisibility());
        assertEquals(View.GONE, activity.findViewById(R.id.barcodeLayout).getVisibility());

        android.view.View captureRow = activity.findViewById(R.id.barcodeCaptureLayout);
        android.view.View cardIdRow = (android.view.View) activity.findViewById(R.id.cardIdField).getParent();
        android.view.ViewGroup partTable = (android.view.ViewGroup) captureRow.getParent();
        assertEquals(partTable, cardIdRow.getParent());
        assertEquals(partTable.indexOfChild(cardIdRow) + 1, partTable.indexOfChild(captureRow));

        android.widget.AutoCompleteTextView encoding = activity.findViewById(R.id.barcodeEncodingField);
        encoding.setText("UTF-8");
        assertEquals("UTF-8", activity.viewModel.getLoyaltyCard().barcodeEncoding.name());

        LoyaltyCard scanned = new LoyaltyCard();
        scanned.setCardId("1234567890128");
        scanned.setBarcodeType(CatimaBarcode.fromBarcode(com.google.zxing.BarcodeFormat.EAN_13));
        scanned.setBarcodeEncoding(java.nio.charset.StandardCharsets.ISO_8859_1);
        android.os.Bundle resultBundle = new ParseResult(ParseResultType.BARCODE_ONLY, scanned).toLoyaltyCardBundle(activity);
        activity.applyCodeResultBundle(resultBundle);
        assertEquals(com.google.zxing.BarcodeFormat.EAN_13, activity.viewModel.getLoyaltyCard().barcodeType.format());
        assertEquals("1234567890128", ((android.widget.TextView) activity.findViewById(R.id.cardIdView)).getText().toString());
        assertEquals(CatimaBarcode.fromBarcode(com.google.zxing.BarcodeFormat.EAN_13).prettyName(), typeField.getText().toString());
        assertEquals(activity.viewModel.getLoyaltyCard().barcodeEncoding.name(), encoding.getText().toString());
        assertEquals(View.VISIBLE, caption.getVisibility());
        CharSequence captionStr = ((android.widget.TextView) caption).getText();
        assertTrue(captionStr.toString().contains("EAN 13") && captionStr.toString().contains(activity.viewModel.getLoyaltyCard().barcodeEncoding.name()));

        activity.findViewById(R.id.enterButton).performClick();
        ShadowActivity.IntentForResult cameraIntent = shadowOf(activity).peekNextStartedActivityForResult();
        assertNotNull(cameraIntent);
        assertEquals(new ComponentName(activity, ScanActivity.class), cameraIntent.intent.getComponent());
        assertFalse(cameraIntent.intent.getBooleanExtra(ScanActivity.EXTRA_OPEN_GALLERY_ON_START, false));

        activity.findViewById(R.id.scanImageCodeButton).performClick();
        ShadowActivity.IntentForResult photoIntent = shadowOf(activity).peekNextStartedActivityForResult();
        assertNotNull(photoIntent);
        assertEquals(new ComponentName(activity, ScanActivity.class), photoIntent.intent.getComponent());
        assertTrue(photoIntent.intent.getBooleanExtra(ScanActivity.EXTRA_OPEN_GALLERY_ON_START, false));
    }

    @Test
    public void russianSearchMatchesYofAndCaseInsensitively() {
        final MainActivity activity = Robolectric.setupActivity(MainActivity.class);
        SQLiteDatabase database = TestHelpers.getEmptyDb(activity).getWritableDatabase();
        DBHelper.insertLoyaltyCard(database, "Пятёрочка", "", null, null, new BigDecimal("0"), null, "cardId1", null, CatimaBarcode.fromBarcode(BarcodeFormat.UPC_A), StandardCharsets.ISO_8859_1, Color.BLACK, 0, null, 0);
        DBHelper.insertLoyaltyCard(database, "Магнит", "Аптека", null, null, new BigDecimal("0"), null, "cardId2", null, CatimaBarcode.fromBarcode(BarcodeFormat.UPC_A), StandardCharsets.ISO_8859_1, Color.BLACK, 0, null, 0);

        try (android.database.Cursor c = DBHelper.getLoyaltyCardCursor(database, "пятерочка", DBHelper.LoyaltyCardArchiveFilter.Unarchived)) {
            assertEquals(1, c.getCount());
        }
        try (android.database.Cursor c = DBHelper.getLoyaltyCardCursor(database, "ПЯТЁРОЧКА", DBHelper.LoyaltyCardArchiveFilter.Unarchived)) {
            assertEquals(1, c.getCount());
        }
        try (android.database.Cursor c = DBHelper.getLoyaltyCardCursor(database, "магнит аптека", DBHelper.LoyaltyCardArchiveFilter.Unarchived)) {
            assertEquals(1, c.getCount());
        }
        try (android.database.Cursor c = DBHelper.getLoyaltyCardCursor(database, "пят\"ё(рочка", DBHelper.LoyaltyCardArchiveFilter.Unarchived)) {
            assertEquals(1, c.getCount());
        }
        database.close();
    }

    private static boolean isDrawerOpeningFlagSet(android.view.View drawerView) throws Exception {
        java.lang.reflect.Field f = drawerView.getLayoutParams().getClass().getDeclaredField("openState");
        f.setAccessible(true);
        int state = f.getInt(drawerView.getLayoutParams());
        return (state & 2) != 0 || (state & 1) != 0;
    }
}
