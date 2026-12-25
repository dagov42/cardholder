package protect.card_locker.backup;

import android.accounts.Account;
import android.accounts.AccountManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;

import com.google.android.gms.auth.GoogleAuthException;
import com.google.android.gms.auth.GoogleAuthUtil;
import com.google.android.gms.auth.UserRecoverableAuthException;

import java.io.IOException;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Helpers for selecting a Google account and obtaining OAuth2 tokens via Google Play services
 * (GoogleAuthUtil, the same mechanism WhatsApp uses) instead of raw AccountManager.getAuthToken,
 * which fails with UnregisteredOnApiConsole for apps without a console-registered OAuth client.
 */
public final class GoogleDriveAuthHelper {
    public static final String GOOGLE_ACCOUNT_TYPE = "com.google";

    private GoogleDriveAuthHelper() {
    }

    public static List<String> getGoogleAccountNames(Context context) {
        List<String> names = new ArrayList<>();
        try {
            AccountManager am = AccountManager.get(context);
            Account[] accounts = am.getAccountsByType(GOOGLE_ACCOUNT_TYPE);
            if (accounts != null) {
                for (Account a : accounts) {
                    if (a != null && a.name != null && !a.name.isEmpty()) {
                        names.add(a.name);
                    }
                }
            }
        } catch (SecurityException ignored) {
            // Without GET_ACCOUNTS some Android versions hide account names: system chooser is still used.
        }
        return names;
    }

    public static Intent buildAccountChooserIntent(String preferredAccount) {
        Account preferred = preferredAccount != null ? new Account(preferredAccount, GOOGLE_ACCOUNT_TYPE) : null;
        return AccountManager.newChooseAccountIntent(
                preferred, null, new String[]{GOOGLE_ACCOUNT_TYPE}, null, null, null, null);
    }

    public static Intent buildAddGoogleAccountIntent() {
        Intent intent = new Intent(Settings.ACTION_ADD_ACCOUNT);
        intent.putExtra(Settings.EXTRA_ACCOUNT_TYPES, new String[]{GOOGLE_ACCOUNT_TYPE});
        return intent;
    }

    public static String fetchTokenBlocking(Context context, String accountName)
            throws IOException, UserRecoverableAuthException, GoogleAuthException {
        Account account = new Account(accountName, GOOGLE_ACCOUNT_TYPE);
        Bundle extras = new Bundle();
        extras.putBoolean(GoogleAuthUtil.KEY_SUPPRESS_PROGRESS_SCREEN, true);
        return GoogleAuthUtil.getToken(
                context.getApplicationContext(), account, GoogleDriveBackup.AUTH_TOKEN_TYPE, extras);
    }

    public static boolean isUnregisteredOnApiConsole(Throwable error) {
        Throwable current = error;
        while (current != null) {
            String message = current.getMessage();
            if (message != null) {
                String lower = message.toLowerCase(Locale.ROOT);
                if (lower.contains("unregisteredonapiconsole") || lower.contains("unregistered_on_api_console")) {
                    return true;
                }
            }
            current = current.getCause();
        }
        return false;
    }

    public static String getAppSha1Fingerprint(Context context) {
        try {
            PackageManager pm = context.getPackageManager();
            String packageName = context.getPackageName();
            Signature[] signatures;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                PackageInfo info = pm.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES);
                SigningInfo signingInfo = info.signingInfo;
                if (signingInfo == null) {
                    return null;
                }
                signatures = signingInfo.getApkContentsSigners();
            } else {
                PackageInfo info = pm.getPackageInfo(packageName, PackageManager.GET_SIGNATURES);
                signatures = info.signatures;
            }
            if (signatures == null || signatures.length == 0 || signatures[0] == null) {
                return null;
            }
            byte[] digest = MessageDigest.getInstance("SHA-1").digest(signatures[0].toByteArray());
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < digest.length; i++) {
                if (i > 0) {
                    sb.append(':');
                }
                sb.append(String.format(Locale.US, "%02X", digest[i]));
            }
            return sb.toString();
        } catch (Exception e) {
            return null;
        }
    }

    @android.annotation.SuppressLint("MissingPermission")
    public static void invalidateToken(Context context, String token) {
        try {
            GoogleAuthUtil.invalidateToken(context.getApplicationContext(), token);
        } catch (Exception ignored) {
            // GMS handles MANAGE_ACCOUNTS internally; if unavailable the next getToken fetches fresh state.
        }
    }
}
