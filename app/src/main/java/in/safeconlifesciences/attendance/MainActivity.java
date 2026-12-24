package in.safeconlifesciences.attendance;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ContentValues;
import android.content.DialogInterface;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.util.Base64;
import android.util.SparseArray;
import android.webkit.JavascriptInterface;
import android.webkit.JsResult;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Shows the portal page packed inside the app. All data comes from the Apps Script web app. */
public class MainActivity extends Activity {
    static final int PICK = 7;
    static final int SAVE = 8;
    WebView web;
    ValueCallback<Uri[]> picking;
    File memory;
    byte[] saving; // file waiting for the user to choose a place (Android 9 and older)
    final SparseArray<String> replies = new SparseArray<String>();
    final ExecutorService pool = Executors.newFixedThreadPool(4);
    final ExecutorService disk = Executors.newSingleThreadExecutor(); // one by one, in order

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        memory = new File(getFilesDir(), "screens");
        web = new WebView(this);
        web.setBackgroundColor(0xff2e2a78);
        web.setOverScrollMode(WebView.OVER_SCROLL_NEVER);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false);
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> result, FileChooserParams params) {
                return pickFile(result);
            }

            @Override
            public boolean onJsAlert(WebView v, String url, String message, JsResult result) {
                return ask(message, result, false);
            }

            @Override
            public boolean onJsConfirm(WebView v, String url, String message, JsResult result) {
                return ask(message, result, true);
            }
        });
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, String url) {
                return true; // only the bundled page may ever load
            }
        });
        web.addJavascriptInterface(new Bridge(), "AndroidApp");
        setContentView(web);
        web.loadUrl("file:///android_asset/index.html");
    }

    /** alert() and confirm() of the page, without "The page at file:// says". */
    boolean ask(String message, final JsResult result, boolean two) {
        if (isFinishing()) return false;
        AlertDialog.Builder b = new AlertDialog.Builder(this).setMessage(message)
                .setPositiveButton("OK", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        result.confirm();
                    }
                })
                .setOnCancelListener(new DialogInterface.OnCancelListener() {
                    @Override
                    public void onCancel(DialogInterface d) {
                        result.cancel();
                    }
                });
        if (two) {
            b.setNegativeButton("Cancel", new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface d, int w) {
                    result.cancel();
                }
            });
        }
        b.show();
        return true;
    }

    /** Profile photo. */
    boolean pickFile(ValueCallback<Uri[]> result) {
        if (picking != null) picking.onReceiveValue(null);
        picking = result;
        Intent pick = new Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*");
        try {
            startActivityForResult(Intent.createChooser(pick, "Choose a photo"), PICK);
        } catch (ActivityNotFoundException e) {
            picking = null;
            return false;
        }
        return true;
    }

    /** CSV or salary slip PDF. Android 10 and later: Downloads folder. Older: the user chooses the place. */
    void save(String name, String mime, byte[] data) {
        if (Build.VERSION.SDK_INT < 29) {
            saving = data;
            try {
                startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                        .setType(mime).putExtra(Intent.EXTRA_TITLE, name), SAVE);
            } catch (ActivityNotFoundException e) {
                saving = null;
                Updater.toast(this, "Could not save the file.");
            }
            return;
        }
        ContentValues info = new ContentValues();
        info.put("_display_name", name);
        info.put("mime_type", mime);
        info.put("relative_path", "Download/");
        Uri file = null;
        try {
            file = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, info);
        } catch (RuntimeException e) {
            // reported below
        }
        if (file != null && write(file, data)) open(file, mime, "Saved in Downloads: " + name);
    }

    boolean write(Uri file, byte[] data) {
        try {
            OutputStream out = getContentResolver().openOutputStream(file);
            if (out == null) throw new IOException("no stream");
            try {
                out.write(data);
            } finally {
                out.close();
            }
            return true;
        } catch (IOException e) {
            Updater.toast(this, "Could not save the file.");
        } catch (RuntimeException e) {
            Updater.toast(this, "Could not save the file.");
        }
        return false;
    }

    void open(Uri file, String mime, String message) {
        Updater.toast(this, message);
        try {
            startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(file, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
        } catch (RuntimeException e) {
            // no app for this file type: it is saved anyway
        }
    }

    @Override
    protected void onActivityResult(int request, int code, Intent data) {
        super.onActivityResult(request, code, data);
        Uri uri = code == RESULT_OK && data != null ? data.getData() : null;
        if (request == PICK && picking != null) {
            picking.onReceiveValue(uri == null ? null : new Uri[] {uri});
            picking = null;
        } else if (request == SAVE) {
            byte[] bytes = saving;
            saving = null;
            if (uri != null && bytes != null && write(uri, bytes)) Updater.toast(this, "File saved.");
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        web.onResume();
        Updater.check(this, false);
    }

    @Override
    protected void onPause() {
        web.onPause();
        super.onPause();
    }

    @Override
    public void onBackPressed() {
        web.evaluateJavascript("window.appBack ? appBack() : false", new ValueCallback<String>() {
            @Override
            public void onReceiveValue(String handled) {
                if (!"true".equals(handled)) moveTaskToBack(true);
            }
        });
    }

    @Override
    protected void onDestroy() {
        pool.shutdown();
        disk.shutdown();
        web.destroy();
        web = null;
        super.onDestroy();
    }

    File memoryFile(String key) {
        return new File(memory, key.split("~")[0].replaceAll("\\W", "") + "_" + Integer.toHexString(key.hashCode()) + "_" + key.length());
    }

    /** What the page can call. */
    class Bridge {
        @JavascriptInterface
        public String version() {
            return String.valueOf(Updater.installed(MainActivity.this));
        }

        @JavascriptInterface
        public void checkUpdate() {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    Updater.check(MainActivity.this, true);
                }
            });
        }

        @JavascriptInterface
        public void call(final int id, final String body) {
            final String url = getString(R.string.server_url);
            pool.execute(new Runnable() {
                @Override
                public void run() {
                    String text = Api.post(url, body);
                    synchronized (replies) {
                        replies.put(id, text);
                    }
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (web != null) web.evaluateJavascript("__reply(" + id + ")", null);
                        }
                    });
                }
            });
        }

        /** The page collects a reply here: a full month of attendance can be several MB. */
        @JavascriptInterface
        public String take(int id) {
            synchronized (replies) {
                String text = replies.get(id);
                replies.remove(id);
                return text;
            }
        }

        /** Last data of a screen, kept in the app's private folder so that it opens at once next time. */
        @JavascriptInterface
        public String recall(String key) {
            synchronized (memory) {
                try {
                    FileInputStream in = new FileInputStream(memoryFile(key));
                    try {
                        return Api.read(in);
                    } finally {
                        in.close();
                    }
                } catch (IOException e) {
                    return "";
                }
            }
        }

        @JavascriptInterface
        public void remember(final String key, final String text) {
            disk.execute(new Runnable() {
                @Override
                public void run() {
                    synchronized (memory) {
                        File file = memoryFile(key), part = new File(file.getPath() + ".part");
                        try {
                            memory.mkdirs();
                            OutputStream out = new FileOutputStream(part);
                            try {
                                out.write(text.getBytes("UTF-8"));
                            } finally {
                                out.close();
                            }
                            if (!part.renameTo(file)) part.delete();
                        } catch (IOException e) {
                            part.delete();
                        }
                    }
                }
            });
        }

        /** Forgets every screen whose key starts with this function name. Empty: everything (logout). */
        @JavascriptInterface
        public void forget(final String name) {
            disk.execute(new Runnable() {
                @Override
                public void run() {
                    synchronized (memory) {
                        File[] files = memory.listFiles();
                        if (files == null) return;
                        for (File f : files) if (f.getName().startsWith(name)) f.delete();
                    }
                }
            });
        }

        @JavascriptInterface
        public void saveFile(final String name, final String mime, String base64) {
            final byte[] data = Base64.decode(base64, Base64.DEFAULT);
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    save(name, mime, data);
                }
            });
        }
    }
}
