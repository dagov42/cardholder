package protect.card_locker.update;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.io.File;
import java.util.Locale;

import protect.card_locker.BuildConfig;
import protect.card_locker.R;

public final class UpdateManager {
    private static final String TAG = "UpdateManager";
    private static final String PREFS_NAME = "update_checker";
    private static final String KEY_LAST_AUTO_CHECK = "last_auto_check_ms";
    private static final long AUTO_CHECK_INTERVAL_MS = 24L * 60L * 60L * 1000L;
    private static final int MAX_NOTES_CHARS = 1200;

    private UpdateManager() {
    }

    public static void checkAutomatically(final Activity activity) {
        final SharedPreferences prefs = activity.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        long now = System.currentTimeMillis();
        if (now - prefs.getLong(KEY_LAST_AUTO_CHECK, 0L) < AUTO_CHECK_INTERVAL_MS) {
            return;
        }
        prefs.edit().putLong(KEY_LAST_AUTO_CHECK, now).apply();

        runDaemon(new Runnable() {
            @Override
            public void run() {
                try {
                    final UpdateChecker.ReleaseInfo info = UpdateChecker.fetchLatestRelease();
                    if (!UpdateChecker.isNewerVersion(info.tagName, BuildConfig.VERSION_NAME)) {
                        return;
                    }
                    activity.runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (isActivityGone(activity)) {
                                return;
                            }
                            showUpdateDialog(activity, info);
                        }
                    });
                } catch (Exception e) {
                    Log.d(TAG, "Automatic update check skipped: " + e.getMessage());
                }
            }
        });
    }

    public static void checkManually(final Activity activity) {
        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(activity);
        builder.setTitle(R.string.update_checking_title)
                .setMessage(R.string.update_checking_message)
                .setCancelable(false);
        final AlertDialog progressDialog = builder.create();
        progressDialog.show();

        runDaemon(new Runnable() {
            @Override
            public void run() {
                try {
                    final UpdateChecker.ReleaseInfo info = UpdateChecker.fetchLatestRelease();
                    activity.runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            dismissQuietly(progressDialog);
                            if (isActivityGone(activity)) {
                                return;
                            }
                            if (UpdateChecker.isNewerVersion(info.tagName, BuildConfig.VERSION_NAME)) {
                                showUpdateDialog(activity, info);
                            } else {
                                showMessage(activity, activity.getString(R.string.update_up_to_date_title),
                                        activity.getString(R.string.update_up_to_date_message, BuildConfig.VERSION_NAME));
                            }
                        }
                    });
                } catch (final Exception e) {
                    activity.runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            dismissQuietly(progressDialog);
                            if (isActivityGone(activity)) {
                                return;
                            }
                            showMessage(activity, activity.getString(R.string.update_check_failed_title),
                                    friendlyError(activity, e));
                        }
                    });
                }
            }
        });
    }

    private static void showUpdateDialog(final Activity activity, final UpdateChecker.ReleaseInfo info) {
        StringBuilder msg = new StringBuilder();
        msg.append(activity.getString(R.string.update_available_message,
                info.version, BuildConfig.VERSION_NAME));
        if (info.sizeBytes > 0) {
            msg.append('\n').append(activity.getString(R.string.update_size_label,
                    String.format(Locale.ROOT, "%.1f", info.sizeBytes / 1048576.0)));
        }
        if (info.notes != null && !info.notes.trim().isEmpty()) {
            String notes = info.notes.trim();
            if (notes.length() > MAX_NOTES_CHARS) {
                notes = notes.substring(0, MAX_NOTES_CHARS) + "…";
            }
            msg.append("\n\n").append(notes);
        }

        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(activity);
        builder.setTitle(activity.getString(R.string.update_available_title, info.version))
                .setMessage(msg.toString())
                .setPositiveButton(R.string.update_download_and_install, (dialog, which) -> startDownload(activity, info))
                .setNegativeButton(R.string.update_later, null)
                .show();
    }

    private static void startDownload(final Activity activity, final UpdateChecker.ReleaseInfo info) {
        int pad = dp(activity, 24);
        LinearLayout layout = new LinearLayout(activity);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(pad, dp(activity, 12), pad, 0);

        final ProgressBar progressBar = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(100);
        layout.addView(progressBar);

        final TextView percentText = new TextView(activity);
        percentText.setText(activity.getString(R.string.update_preparing_download));
        percentText.setPadding(0, dp(activity, 8), 0, 0);
        layout.addView(percentText);

        final AlertDialog progressDialog = new MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.update_downloading_title)
                .setView(layout)
                .setCancelable(false)
                .create();
        progressDialog.show();

        final Handler mainHandler = new Handler(Looper.getMainLooper());
        runDaemon(new Runnable() {
            @Override
            public void run() {
                try {
                    final UpdateChecker.DownloadedApk downloaded = UpdateChecker.downloadApk(activity, info, percent -> mainHandler.post(() -> {
                        if (percent >= 0) {
                            progressBar.setIndeterminate(false);
                            progressBar.setProgress(percent);
                            percentText.setText(String.format(Locale.ROOT, "%d%%", percent));
                        } else {
                            progressBar.setIndeterminate(true);
                        }
                    }));
                    mainHandler.post(() -> {
                        dismissQuietly(progressDialog);
                        if (isActivityGone(activity)) {
                            return;
                        }
                        recheckBeforeInstaller(activity, downloaded);
                    });
                } catch (final Exception e) {
                    Log.e(TAG, "Update download failed", e);
                    mainHandler.post(() -> {
                        dismissQuietly(progressDialog);
                        if (isActivityGone(activity)) {
                            return;
                        }
                        showMessage(activity, activity.getString(R.string.update_download_failed_title),
                                friendlyError(activity, e));
                    });
                }
            }
        });
    }

    private static void recheckBeforeInstaller(final Activity activity, final UpdateChecker.DownloadedApk downloaded) {
        final ProgressBar bar = new ProgressBar(activity);
        bar.setIndeterminate(true);
        final LinearLayout wrap = new LinearLayout(activity);
        int pad = dp(activity, 24);
        wrap.setPadding(pad, dp(activity, 16), pad, 0);
        wrap.addView(bar);
        final AlertDialog checkingDialog = new MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.update_verifying_title)
                .setView(wrap)
                .setCancelable(false)
                .create();
        checkingDialog.show();

        runDaemon(new Runnable() {
            @Override
            public void run() {
                try {
                    UpdateChecker.verifyBeforeInstall(activity, downloaded.file, downloaded.expectedSha256);
                    activity.runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            dismissQuietly(checkingDialog);
                            if (!isActivityGone(activity)) {
                                offerInstallOrPermission(activity, downloaded);
                            }
                        }
                    });
                } catch (final SecurityException e) {
                    activity.runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            dismissQuietly(checkingDialog);
                            if (!isActivityGone(activity)) {
                                showMessage(activity, activity.getString(R.string.update_download_failed_title),
                                        friendlyError(activity, e));
                            }
                        }
                    });
                }
            }
        });
    }

    private static void offerInstallOrPermission(final Activity activity, final UpdateChecker.DownloadedApk downloaded) {
        PackageManager pm = activity.getPackageManager();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !pm.canRequestPackageInstalls()) {
            new MaterialAlertDialogBuilder(activity)
                    .setTitle(R.string.update_permission_title)
                    .setMessage(R.string.update_permission_message)
                    .setPositiveButton(R.string.update_open_settings, (dialog, which) -> {
                        try {
                            Intent intent = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                    Uri.parse("package:" + activity.getPackageName()));
                            activity.startActivity(intent);
                        } catch (ActivityNotFoundException e) {
                            showMessage(activity, activity.getString(R.string.update_download_failed_title),
                                    e.getMessage());
                        }
                    })
                    .setNegativeButton(R.string.update_later, null)
                    .show();
            return;
        }

        try {
            activity.startActivity(UpdateChecker.buildInstallIntent(activity, downloaded.file));
        } catch (Exception e) {
            showMessage(activity, activity.getString(R.string.update_download_failed_title),
                    e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName());
        }
    }

    private static void showMessage(Activity activity, String title, String message) {
        new MaterialAlertDialogBuilder(activity)
                .setTitle(title)
                .setMessage(message != null ? message : "")
                .setNeutralButton(R.string.ok, null)
                .show();
    }

    private static String friendlyError(Activity activity, Exception e) {
        String msg = e.getMessage();
        if (msg != null && msg.contains("404")) {
            return activity.getString(R.string.update_no_release_yet);
        }
        if (msg == null || msg.trim().isEmpty()) {
            msg = e.getClass().getSimpleName();
        }
        if (msg.length() > 240) {
            msg = msg.substring(0, 240);
        }
        return activity.getString(R.string.update_error_details, msg);
    }

    private static void dismissQuietly(AlertDialog dialog) {
        try {
            if (dialog.isShowing()) {
                dialog.dismiss();
            }
        } catch (Exception ignored) {
        }
    }

    private static boolean isActivityGone(Activity activity) {
        return activity.isFinishing() || activity.isDestroyed();
    }

    private static void runDaemon(Runnable r) {
        Thread t = new Thread(r, "CardHolder-Update");
        t.setDaemon(true);
        t.start();
    }

    private static int dp(Activity activity, int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }
}
