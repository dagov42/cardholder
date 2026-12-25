package protect.card_locker.backup;

import android.accounts.Account;
import android.accounts.AccountManager;
import android.content.Context;
import android.content.Intent;
import android.provider.Settings;

import java.util.ArrayList;
import java.util.List;

/**
 * Helpers around Android's built-in AccountManager to find and select a Google account
 * without requesting the GET_ACCOUNTS runtime permission (system account chooser is used instead).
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

    public static void invalidateToken(Context context, String token) {
        try {
            AccountManager.get(context).invalidateAuthToken(GOOGLE_ACCOUNT_TYPE, token);
        } catch (Exception ignored) {
        }
    }
}
