package in.sunbhai.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DownloadManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.widget.Toast;

import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Lightweight zero-dependency GitHub Releases in-app updater for SunBhai.in.
 * Checks https://api.github.com/repos/kapil092772896/sunbhai-releases/releases/latest
 * on app open and offers 1-tap Download & In-Place Update (no manual uninstall once signed
 * with the persistent release keystore).
 */
public final class AppUpdater {

    private static final String LATEST_RELEASE_API =
            "https://api.github.com/repos/kapil092772896/sunbhai-releases/releases/latest";
    private static final String UPDATE_FILE_NAME = "sunbhai-update.apk";
    private static final long CHECK_COOLDOWN_MS = 120_000L; // 2 min throttle for resume & scroll checks

    private static BroadcastReceiver activeReceiver;
    private static volatile boolean checkingInProgress = false;
    private static volatile long lastCheckMs = 0L;
    private static volatile boolean dialogShowing = false;
    private static volatile String dismissedVersion = "";

    private AppUpdater() {}

    public static void checkForUpdate(Activity activity) {
        checkForUpdate(activity, false);
    }

    public static void checkForUpdate(Activity activity, boolean force) {
        final String currentVersion = getInstalledVersionName(activity);
        if (currentVersion == null || currentVersion.isEmpty()) return;
        long now = System.currentTimeMillis();
        if (checkingInProgress || dialogShowing) return;
        if (!force && (now - lastCheckMs) < CHECK_COOLDOWN_MS) return;
        checkingInProgress = true;
        lastCheckMs = now;

        new Thread(() -> {
            HttpURLConnection conn = null;
            try {
                URL url = new URL(LATEST_RELEASE_API);
                conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(6000);
                conn.setReadTimeout(6000);
                conn.setRequestProperty("Accept", "application/vnd.github+json");
                conn.setRequestProperty("User-Agent", "SunBhaiAndroid/" + currentVersion);

                if (conn.getResponseCode() != 200) return;

                StringBuilder sb = new StringBuilder();
                try (BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream()))) {
                    String line;
                    while ((line = br.readLine()) != null) {
                        sb.append(line);
                    }
                }

                JSONObject json = new JSONObject(sb.toString());
                String tag = json.optString("tag_name", "").trim();
                String remoteVersion = normalizeVersion(tag);
                if (!isNewerVersion(remoteVersion, normalizeVersion(currentVersion))) {
                    return;
                }
                if (!force && remoteVersion.equals(dismissedVersion)) {
                    return;
                }

                String apkUrl = "";
                JSONArray assets = json.optJSONArray("assets");
                if (assets != null) {
                    for (int i = 0; i < assets.length(); i++) {
                        JSONObject asset = assets.getJSONObject(i);
                        String name = asset.optString("name", "").toLowerCase();
                        String dl = asset.optString("browser_download_url", "");
                        if (name.endsWith(".apk") && dl.startsWith("https://github.com/")) {
                            apkUrl = dl;
                            break;
                        }
                    }
                }
                if (apkUrl.isEmpty()) return;

                String body = json.optString("body", "").trim();
                if (body.length() > 260) {
                    body = body.substring(0, 260) + "…";
                }
                final String finalApkUrl = apkUrl;
                final String finalNotes = body.isEmpty()
                        ? "Performance improvements and bug fixes."
                        : body;

                new Handler(Looper.getMainLooper()).post(() -> {
                    if (activity.isFinishing() || activity.isDestroyed() || dialogShowing) return;
                    showUpdateDialog(activity, currentVersion, remoteVersion, finalNotes, finalApkUrl);
                });
            } catch (Exception ignored) {
                // Silent fail if offline or rate-limited — never disturb user experience
            } finally {
                checkingInProgress = false;
                if (conn != null) conn.disconnect();
            }
        }).start();
    }

    private static void showUpdateDialog(Activity activity, String currentVersion,
                                         String newVersion, String notes, String apkUrl) {
        dialogShowing = true;
        new AlertDialog.Builder(activity)
                .setTitle("New Update Available (v" + newVersion + ")")
                .setMessage("Installed: v" + currentVersion + "\n\n" + notes +
                        "\n\nTap Update Now to install smoothly without losing your login.")
                .setCancelable(true)
                .setNegativeButton("Later", (d, w) -> dismissedVersion = newVersion)
                .setPositiveButton("Update Now", (d, w) -> startDownloadAndInstall(activity, apkUrl, newVersion))
                .setOnDismissListener(d -> dialogShowing = false)
                .show();
    }

    private static void startDownloadAndInstall(Activity activity, String apkUrl, String newVersion) {
        // On Android 8+, ensure unknown-source install toggle is enabled for in-app updates
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                !activity.getPackageManager().canRequestPackageInstalls()) {
            Toast.makeText(activity,
                    "Please allow 'Install unknown apps' for SunBhai, then tap Update again.",
                    Toast.LENGTH_LONG).show();
            try {
                Intent permIntent = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + activity.getPackageName()));
                activity.startActivity(permIntent);
            } catch (Exception e) {
                openBrowserFallback(activity, apkUrl);
            }
            return;
        }

        try {
            File dir = activity.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
            if (dir == null) {
                openBrowserFallback(activity, apkUrl);
                return;
            }
            File outFile = new File(dir, UPDATE_FILE_NAME);
            if (outFile.exists()) {
                //noinspection ResultOfMethodCallIgnored
                outFile.delete();
            }

            DownloadManager dm = (DownloadManager) activity.getSystemService(Context.DOWNLOAD_SERVICE);
            if (dm == null) {
                openBrowserFallback(activity, apkUrl);
                return;
            }

            DownloadManager.Request req = new DownloadManager.Request(Uri.parse(apkUrl))
                    .setTitle("Updating SunBhai to v" + newVersion)
                    .setDescription("Downloading official SunBhai APK…")
                    .setMimeType("application/vnd.android.package-archive")
                    .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                    .setDestinationInExternalFilesDir(activity, Environment.DIRECTORY_DOWNLOADS, UPDATE_FILE_NAME);

            final long downloadId = dm.enqueue(req);
            Toast.makeText(activity, "Downloading SunBhai v" + newVersion + "…", Toast.LENGTH_SHORT).show();

            unregisterReceiver(activity);
            activeReceiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context ctx, Intent intent) {
                    long id = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L);
                    if (id == downloadId) {
                        unregisterReceiver(activity);
                        launchInstaller(activity, outFile, apkUrl);
                    }
                }
            };
            ContextCompat.registerReceiver(
                    activity,
                    activeReceiver,
                    new IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE),
                    ContextCompat.RECEIVER_EXPORTED
            );
        } catch (Exception e) {
            openBrowserFallback(activity, apkUrl);
        }
    }

    private static void launchInstaller(Activity activity, File apkFile, String fallbackUrl) {
        if (apkFile == null || !apkFile.exists()) {
            openBrowserFallback(activity, fallbackUrl);
            return;
        }
        try {
            Uri apkUri = FileProvider.getUriForFile(
                    activity,
                    activity.getPackageName() + ".fileprovider",
                    apkFile
            );
            Intent installIntent = new Intent(Intent.ACTION_VIEW);
            installIntent.setDataAndType(apkUri, "application/vnd.android.package-archive");
            installIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            activity.startActivity(installIntent);
        } catch (Exception e) {
            openBrowserFallback(activity, fallbackUrl);
        }
    }

    public static void unregisterReceiver(Context ctx) {
        if (activeReceiver != null) {
            try {
                ctx.unregisterReceiver(activeReceiver);
            } catch (Exception ignored) {}
            activeReceiver = null;
        }
    }

    private static void openBrowserFallback(Context ctx, String url) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(i);
        } catch (Exception ignored) {}
    }

    private static String getInstalledVersionName(Context ctx) {
        try {
            PackageInfo pi = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
            return pi.versionName;
        } catch (Exception e) {
            return null;
        }
    }

    private static String normalizeVersion(String v) {
        if (v == null) return "0";
        v = v.trim();
        if (v.startsWith("v") || v.startsWith("V")) {
            v = v.substring(1);
        }
        return v;
    }

    private static boolean isNewerVersion(String remote, String local) {
        String[] rParts = remote.split("\\.");
        String[] lParts = local.split("\\.");
        int len = Math.max(rParts.length, lParts.length);
        for (int i = 0; i < len; i++) {
            int r = i < rParts.length ? parseIntSafe(rParts[i]) : 0;
            int l = i < lParts.length ? parseIntSafe(lParts[i]) : 0;
            if (r > l) return true;
            if (r < l) return false;
        }
        return false;
    }

    private static int parseIntSafe(String s) {
        try {
            return Integer.parseInt(s.replaceAll("[^0-9]", ""));
        } catch (Exception e) {
            return 0;
        }
    }
}
