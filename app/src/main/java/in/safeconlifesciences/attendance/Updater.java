package in.safeconlifesciences.attendance;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.widget.Toast;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import org.json.JSONArray;
import org.json.JSONObject;

/** Checks GitHub Releases for a new version, downloads it and installs it over this one. */
final class Updater {
    private static long lastCheck;
    private static boolean busy;

    static int installed(Context c) {
        try {
            return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionCode;
        } catch (PackageManager.NameNotFoundException e) {
            return 0;
        }
    }

    static void check(final Activity act, final boolean manual) {
        final String repo = act.getString(R.string.update_repo).trim();
        if (repo.isEmpty()) {
            if (manual) toast(act, "Auto-update works in the app built on GitHub.");
            return;
        }
        long now = System.currentTimeMillis();
        if (busy || (!manual && now - lastCheck < 15 * 60 * 1000L)) return;
        lastCheck = now;
        busy = true;
        new Thread(new Runnable() {
            @Override
            public void run() {
                int latest = 0;
                String apk = null;
                boolean failed = false;
                try {
                    JSONObject json = new JSONObject(text("https://api.github.com/repos/" + repo + "/releases/latest"));
                    latest = Integer.parseInt(json.optString("tag_name").replaceAll("\\D", ""));
                    JSONArray assets = json.getJSONArray("assets");
                    for (int i = 0; i < assets.length() && apk == null; i++) {
                        JSONObject a = assets.getJSONObject(i);
                        if (a.optString("name").endsWith(".apk")) apk = a.getString("browser_download_url");
                    }
                } catch (Exception e) {
                    failed = true;
                }
                final int version = latest;
                final String url = apk;
                final boolean error = failed;
                act.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        busy = false;
                        if (act.isFinishing()) return;
                        if (!error && url != null && version > installed(act)) ask(act, version, url);
                        else if (manual) toast(act, error ? "Could not check for updates. Check your internet." : "You already have the latest version.");
                    }
                });
            }
        }).start();
    }

    private static void ask(final Activity act, int version, final String url) {
        new AlertDialog.Builder(act)
                .setTitle("Update available")
                .setMessage("Version " + version + " is ready (you have " + installed(act) + "). Your login stays safe.")
                .setPositiveButton("Update", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        start(act, url);
                    }
                })
                .setNegativeButton("Later", null)
                .show();
    }

    private static void start(final Activity act, final String url) {
        if (!canInstall(act)) {
            new AlertDialog.Builder(act)
                    .setTitle("One-time permission")
                    .setMessage("On the next screen turn ON \"Allow from this source\", then come back and tap Check for update.")
                    .setPositiveButton("OK", new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface d, int w) {
                            try {
                                act.startActivity(new Intent("android.settings.MANAGE_UNKNOWN_APP_SOURCES", Uri.parse("package:" + act.getPackageName())));
                            } catch (RuntimeException e) {
                                toast(act, "Open Settings and allow SafeTime to install apps.");
                            }
                        }
                    })
                    .setNegativeButton("Later", null)
                    .show();
            return;
        }
        busy = true;
        final AlertDialog dlg = new AlertDialog.Builder(act).setTitle("Downloading update").setMessage("0%").setCancelable(false).show();
        new Thread(new Runnable() {
            @Override
            public void run() {
                String problem = null;
                try {
                    File file = new File(act.getCacheDir(), "update.apk");
                    download(act, dlg, url, file);
                    install(act, file);
                } catch (Exception e) {
                    problem = "Update failed. Please try again.";
                }
                final String message = problem;
                act.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        busy = false;
                        if (!act.isDestroyed() && dlg.isShowing()) dlg.dismiss();
                        if (message != null) toast(act, message);
                    }
                });
            }
        }).start();
    }

    private static void download(Activity act, final AlertDialog dlg, String url, File file) throws IOException {
        HttpURLConnection c = open(url);
        int total = c.getContentLength(), last = -1;
        long done = 0;
        InputStream in = c.getInputStream();
        OutputStream out = new FileOutputStream(file);
        try {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                done += n;
                final int pct = total > 0 ? (int) (done * 100 / total) : 0;
                if (pct == last) continue;
                last = pct;
                act.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (dlg.isShowing()) dlg.setMessage(pct + "%");
                    }
                });
            }
        } finally {
            out.close();
            in.close();
        }
    }

    private static void install(Context c, File apk) throws Exception {
        PackageInstaller installer = c.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams p = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        p.setAppPackageName(c.getPackageName());
        if (Build.VERSION.SDK_INT >= 31) {
            // USER_ACTION_NOT_REQUIRED: no "Install" tap where the phone allows it
            PackageInstaller.SessionParams.class.getMethod("setRequireUserAction", int.class).invoke(p, 2);
        }
        int id = installer.createSession(p);
        PackageInstaller.Session s = installer.openSession(id);
        try {
            OutputStream out = s.openWrite("base.apk", 0, apk.length());
            InputStream in = new FileInputStream(apk);
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            s.fsync(out);
            in.close();
            out.close();
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 31) flags |= 1 << 25; // FLAG_MUTABLE
            s.commit(PendingIntent.getBroadcast(c, id, new Intent(c, InstallReceiver.class), flags).getIntentSender());
        } finally {
            s.close();
        }
    }

    private static boolean canInstall(Context c) {
        if (Build.VERSION.SDK_INT < 26) return true;
        try {
            return (Boolean) PackageManager.class.getMethod("canRequestPackageInstalls").invoke(c.getPackageManager());
        } catch (Exception e) {
            return true; // Android itself asks during the install
        }
    }

    private static HttpURLConnection open(String url) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setRequestProperty("User-Agent", "SafeTime");
        c.setConnectTimeout(20000);
        c.setReadTimeout(30000);
        if (c.getResponseCode() != 200) throw new IOException("HTTP " + c.getResponseCode());
        return c;
    }

    private static String text(String url) throws IOException {
        InputStream in = open(url).getInputStream();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        in.close();
        return out.toString("UTF-8");
    }

    static void toast(Context c, String message) {
        Toast.makeText(c, message, Toast.LENGTH_LONG).show();
    }
}
