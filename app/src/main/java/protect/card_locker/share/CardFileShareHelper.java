package protect.card_locker.share;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.database.sqlite.SQLiteDatabase;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.annotation.Nullable;
import androidx.core.content.FileProvider;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.List;
import java.util.Locale;

import protect.card_locker.DBHelper;
import protect.card_locker.R;
import protect.card_locker.importexport.CardHolderFileFormat;

public final class CardFileShareHelper {
    public static final String MIME_TYPE = "application/octet-stream";
    public static final String MIME_TYPE_CUSTOM = "application/x-cardholder";
    private static final String ARCHIVE_DIR = "shared_exports";

    private CardFileShareHelper() {
    }

    public static void shareAllCards(Activity activity) {
        shareCards(activity, null);
    }

    public static void shareCards(final Activity activity, @Nullable List<Integer> cardIds) {
        final List<Integer> idsCopy = cardIds == null ? null : new ArrayList<>(cardIds);
        if (idsCopy != null && idsCopy.isEmpty()) {
            Toast.makeText(activity, R.string.no_cards_to_share, Toast.LENGTH_SHORT).show();
            return;
        }

        DBHelper dbHelper = new DBHelper(activity);
        try {
            SQLiteDatabase db = dbHelper.getReadableDatabase();
            if (idsCopy == null && DBHelper.getLoyaltyCardCount(db) == 0) {
                Toast.makeText(activity, R.string.no_cards_to_share, Toast.LENGTH_SHORT).show();
                return;
            }
        } finally {
            dbHelper.close();
        }

        int pad = dpToPx(activity, 24);
        LinearLayout layout = new LinearLayout(activity);
        layout.setOrientation(LinearLayout.HORIZONTAL);
        layout.setGravity(Gravity.CENTER_VERTICAL);
        layout.setPadding(pad, dpToPx(activity, 16), pad, 0);

        ProgressBar progressBar = new ProgressBar(activity);
        layout.addView(progressBar);

        TextView text = new TextView(activity);
        text.setText(R.string.preparing_share_file);
        text.setPadding(dpToPx(activity, 16), 0, 0, 0);
        layout.addView(text);

        final AlertDialog progressDialog = new MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.preparing_share_file)
                .setView(layout)
                .setCancelable(false)
                .create();
        progressDialog.show();

        final Handler mainHandler = new Handler(Looper.getMainLooper());
        final Context appContext = activity.getApplicationContext();

        new Thread(() -> {
            File archive = null;
            Exception error = null;
            DBHelper workerDb = new DBHelper(appContext);
            try {
                archive = createCardsArchive(appContext, workerDb.getReadableDatabase(), idsCopy);
            } catch (Exception e) {
                error = e;
            } finally {
                workerDb.close();
            }

            final File resultArchive = archive;
            final Exception resultError = error;
            mainHandler.post(() -> {
                if (progressDialog.isShowing()) {
                    progressDialog.dismiss();
                }
                if (activity.isFinishing() || activity.isDestroyed()) {
                    return;
                }
                if (resultArchive != null && resultError == null) {
                    try {
                        Intent chooser = buildShareChooserIntent(activity, resultArchive);
                        activity.startActivity(chooser);
                    } catch (ActivityNotFoundException e) {
                        Toast.makeText(activity, R.string.failedOpeningFileManager, Toast.LENGTH_LONG).show();
                    }
                } else {
                    Toast.makeText(activity, R.string.share_file_failed, Toast.LENGTH_LONG).show();
                }
            });
        }, "CardFileShare").start();
    }

    @Nullable
    public static File createCardsArchive(Context context, SQLiteDatabase database, @Nullable Collection<Integer> cardIds)
            throws IOException, InterruptedException {
        if (cardIds != null && cardIds.isEmpty()) {
            return null;
        }
        if (cardIds == null && DBHelper.getLoyaltyCardCount(database) == 0) {
            return null;
        }

        File dir = new File(context.getCacheDir(), ARCHIVE_DIR);
        if (!dir.exists() && !dir.mkdirs()) {
            throw new IOException("Unable to create shared export directory");
        }

        long cutoff = System.currentTimeMillis() - 24L * 60 * 60 * 1000;
        File[] existing = dir.listFiles();
        if (existing != null) {
            for (File old : existing) {
                if (old.isFile() && old.lastModified() < cutoff) {
                    old.delete();
                }
            }
        }

        String timestamp = new SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(new Date());
        String unique = String.valueOf(Math.abs(System.nanoTime() % 1000000));
        File archiveFile = new File(dir, "cardholder_" + timestamp + "_" + unique + CardHolderFileFormat.FILE_EXTENSION);
        File partialFile = new File(dir, "cardholder_" + timestamp + "_" + unique + ".part");

        try (FileOutputStream out = new FileOutputStream(partialFile)) {
            CardHolderFileFormat.export(context, database, cardIds, out);
        } catch (org.json.JSONException e) {
            partialFile.delete();
            throw new IOException("Failed to build CardHolder container", e);
        } catch (InterruptedException e) {
            partialFile.delete();
            throw e;
        } catch (IOException e) {
            partialFile.delete();
            throw e;
        }

        if (partialFile.renameTo(archiveFile)) {
            return archiveFile;
        }
        partialFile.delete();
        throw new IOException("Unable to finalize shared card archive");
    }

    public static Intent buildShareChooserIntent(Context context, File archiveFile) {
        Uri uri = FileProvider.getUriForFile(context, context.getPackageName(), archiveFile);
        return buildShareChooserForUri(context, uri, archiveFile.getName());
    }

    public static Intent buildShareChooserForUri(Context context, Uri uri, String fileName) {
        Intent sendIntent = new Intent(Intent.ACTION_SEND);
        sendIntent.setType(MIME_TYPE);
        sendIntent.putExtra(Intent.EXTRA_STREAM, uri);
        sendIntent.putExtra(Intent.EXTRA_SUBJECT, context.getString(R.string.app_name));
        sendIntent.putExtra(Intent.EXTRA_TITLE, fileName);
        sendIntent.setClipData(ClipData.newRawUri(fileName, uri));
        sendIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);

        try {
            PackageManager pm = context.getPackageManager();
            List<ResolveInfo> handlers = pm.queryIntentActivities(new Intent(sendIntent), PackageManager.MATCH_DEFAULT_ONLY);
            for (ResolveInfo info : handlers) {
                if (info.activityInfo != null) {
                    context.grantUriPermission(info.activityInfo.packageName, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                }
            }
        } catch (Exception ignored) {
        }

        Intent chooser = Intent.createChooser(sendIntent, context.getString(R.string.share_file_chooser_title));
        chooser.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        return chooser;
    }

    private static int dpToPx(Context context, int dp) {
        return Math.round(dp * context.getResources().getDisplayMetrics().density);
    }
}
