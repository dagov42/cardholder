package protect.card_locker;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.util.Log;

import java.io.IOException;

public class AboutContent {
    private static final String TAG = "AboutContent";

    private final Context context;

    public AboutContent(Context context) {
        this.context = context;
    }

    public void destroy() {
        // context is Activity-owned for the lifetime of the screen
    }

    public String getPageTitle() {
        return context.getString(R.string.about_project_title);
    }

    public String getAppVersion() {
        String version = "?";
        try {
            PackageInfo pi = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
            version = pi.versionName;
        } catch (PackageManager.NameNotFoundException e) {
            Log.w(TAG, "Package name not found", e);
        }
        return version != null ? version : "?";
    }

    public String getVersionLabel() {
        return String.format(context.getString(R.string.debug_version_fmt), getAppVersion());
    }

    public String getLicenseHtml() {
        try {
            return Utils.linkify(Utils.basicMDToHTML(Utils.readTextFile(context, R.raw.license)))
                    .replace("\n", "<br />");
        } catch (IOException ignored) {
            return "";
        }
    }
}
