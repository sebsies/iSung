// SPDX-License-Identifier: GPL-3.0-or-later

package ios.isung.sebs;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.widget.Toast;

/** App version and external URL helpers for Settings and exit diagnostics. */
final class UpdateCheck {
    static final String REPO = "sebsies/iSung";

    private UpdateCheck() {}

    static String currentVersion(Context c) {
        try {
            String v = c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName;
            return v != null ? v : "0";
        } catch (PackageManager.NameNotFoundException e) {
            return "0";
        }
    }

    static void open(Context c, String url) {
        try {
            c.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (RuntimeException e) {
            Toast.makeText(c, url, Toast.LENGTH_LONG).show();
        }
    }
}
