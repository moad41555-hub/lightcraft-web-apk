package com.lightcraft.webapk;

import android.app.Activity;
import android.app.DownloadManager;
import android.content.ContentValues;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.Base64;
import android.util.Log;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.webkit.WebViewAssetLoader;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Unofficial Android wrapper for the open-source LightCraft 0.23.0 WebAssembly engine
 * (MIT OR Apache-2.0). Serves the bundled files from assets on
 * https://appassets.androidplatform.net so OPFS, Web Workers and WebGL2 get a secure origin.
 *
 * The UI is our own mobile shell layered over the engine's canvas (data-host="page"):
 * no third-party or Adobe assets are used.
 */
public class MainActivity extends Activity {
    private static final String TAG = "LightCraftApp";
    private static final int REQ_FILE_CHOOSER = 1001;
    private static final String BASE_URL = "https://appassets.androidplatform.net/assets/web/index.html?workers=2";

    private WebView webView;
    private ValueCallback<Uri[]> filePathCallback;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // Full edge-to-edge layout: the web shell owns status bar / cutout / gesture insets.
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= 28) {
            getWindow().getAttributes().layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            getWindow().setAttributes(getWindow().getAttributes());
        }
        WindowInsetsControllerCompat controller =
                WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        controller.setAppearanceLightStatusBars(false);
        controller.setAppearanceLightNavigationBars(false);

        webView = new WebView(this);
        webView.setBackgroundColor(Color.rgb(18, 22, 28));
        setContentView(webView);

        WebViewAssetLoader assetLoader = new WebViewAssetLoader.Builder()
                .setDomain("appassets.androidplatform.net")
                .addPathHandler("/assets/", new WebViewAssetLoader.AssetsPathHandler(this))
                .build();

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(true);
        settings.setCacheMode(WebSettings.LOAD_DEFAULT);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setBuiltInZoomControls(false);
        settings.setSupportZoom(false);

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public android.webkit.WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                return assetLoader.shouldInterceptRequest(request.getUrl());
            }
        });

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback, FileChooserParams params) {
                if (filePathCallback != null) {
                    filePathCallback.onReceiveValue(null);
                }
                filePathCallback = callback;
                Intent intent = params.createIntent();
                // RAW formats (DNG, CR2, ARW, NEF, RAF...) often have no Android MIME type.
                intent.setType("*/*");
                intent.removeExtra(Intent.EXTRA_MIME_TYPES);
                try {
                    startActivityForResult(Intent.createChooser(intent, "Choose photos"), REQ_FILE_CHOOSER);
                    return true;
                } catch (Exception e) {
                    filePathCallback = null;
                    return false;
                }
            }
        });

        webView.addJavascriptInterface(new ExportBridge(), "LightCraftExport");

        // Deliver full insets (status/navigation bars + display cutout) to CSS and JS.
        ViewCompat.setOnApplyWindowInsetsListener(webView, (view, insets) -> {
            int types = WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout();
            WindowInsetsCompat.Insets bars = insets.getInsets(types);
            WindowInsetsCompat.Insets cutout = insets.getInsets(WindowInsetsCompat.Type.displayCutout());
            float density = Math.max(getResources().getDisplayMetrics().density, 0.01f);
            int top = (int) Math.ceil(Math.max(bars.top, cutout.top) / density);
            int bottom = (int) Math.ceil(Math.max(bars.bottom, cutout.bottom) / density);
            int left = (int) Math.ceil(Math.max(bars.left, cutout.left) / density);
            int right = (int) Math.ceil(Math.max(bars.right, cutout.right) / density);
            String js = "(function(){var n=window.LightCraftNative;if(n)n.setInsets("
                    + top + "," + right + "," + bottom + "," + left + ");})();";
            webView.evaluateJavascript(js, null);
            return insets;
        });

        // Exports and library backups arrive through the `lightcraft:save` CustomEvent bridge
        // (data-host="page") straight to ExportBridge.saveBytes. This listener is only a fallback
        // for any blob:/data: download created outside that bridge.
        setFallbackDownloadListener();

        webView.loadUrl(BASE_URL);
    }

    private void setFallbackDownloadListener() {
        webView.setDownloadListener((url, userAgent, contentDisposition, mimeType, contentLength) -> {
            String name = extractFilename(contentDisposition, "lightcraft-export.jpg");
            String mime = (mimeType == null || mimeType.isEmpty()) ? "application/octet-stream" : mimeType;
            if (url.startsWith("blob:") || url.startsWith("data:")) {
                String js = "(function(){"
                        + "fetch(" + JSONObject.quote(url) + ")"
                        + ".then(function(r){return r.blob();})"
                        + ".then(function(b){var fr=new FileReader();"
                        + "fr.onload=function(){window.LightCraftExport.saveBase64("
                        + JSONObject.quote(name) + "," + JSONObject.quote(mime) + ",fr.result);};"
                        + "fr.readAsDataURL(b);});})();";
                webView.evaluateJavascript(js, null);
            } else if (url.startsWith("http://") || url.startsWith("https://")) {
                DownloadManager.Request req = new DownloadManager.Request(Uri.parse(url));
                req.setTitle(name);
                req.setMimeType(mime);
                req.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
                req.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, "LightCraft/" + name);
                try {
                    DownloadManager dm = (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
                    if (dm != null) dm.enqueue(req);
                } catch (Exception e) {
                    Log.e(TAG, "Download failed", e);
                }
            }
        });
    }

    private void toast(final String message) {
        runOnUiThread(() -> Toast.makeText(this, message, Toast.LENGTH_SHORT).show());
    }

    private class ExportBridge {
        /** Direct byte[] transfer from an ArrayBuffer: avoids doubling peak memory with Base64. */
        @JavascriptInterface
        public void saveBytes(String name, String mime, byte[] bytes) {
            if (bytes == null) return;
            saveData(name, mime, bytes);
        }

        @JavascriptInterface
        public void saveBase64(String name, String mime, String dataUrl) {
            try {
                int comma = dataUrl.indexOf(',');
                byte[] bytes = Base64.decode(dataUrl.substring(comma + 1), Base64.DEFAULT);
                saveData(name, mime, bytes);
            } catch (Exception e) {
                Log.e(TAG, "Base64 save failed", e);
                toast("تعذّر حفظ الملف");
            }
        }

        @JavascriptInterface
        public void toast(String message) {
            MainActivity.this.toast(message == null ? "" : message);
        }

        @JavascriptInterface
        public void exitApp() {
            runOnUiThread(MainActivity.this::finish);
        }

        private void saveData(String name, String mime, byte[] bytes) {
            try {
                String safe = sanitize(name);
                if (safe.isEmpty()) safe = "lightcraft-export.jpg";
                if (mime == null || mime.isEmpty()) mime = "application/octet-stream";
                if (Build.VERSION.SDK_INT >= 29) {
                    ContentValues values = new ContentValues();
                    values.put(MediaStore.Downloads.DISPLAY_NAME, safe);
                    values.put(MediaStore.Downloads.MIME_TYPE, mime);
                    values.put(MediaStore.Downloads.RELATIVE_PATH,
                            Environment.DIRECTORY_DOWNLOADS + "/LightCraft");
                    values.put(MediaStore.Downloads.IS_PENDING, 1);
                    Uri dest = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                    if (dest == null) {
                        toast("تعذّر إنشاء الملف");
                        return;
                    }
                    try (java.io.OutputStream os = getContentResolver().openOutputStream(dest)) {
                        if (os == null) return;
                        os.write(bytes);
                    }
                    ContentValues done = new ContentValues();
                    done.put(MediaStore.Downloads.IS_PENDING, 0);
                    getContentResolver().update(dest, done, null, null);
                    Log.i(TAG, "Saved " + safe + " (" + bytes.length + " bytes)");
                    toast("تم الحفظ: " + safe);
                } else {
                    File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "LightCraft");
                    if (!dir.exists() && !dir.mkdirs()) {
                        Log.e(TAG, "Cannot create " + dir);
                        return;
                    }
                    File out = new File(dir, safe);
                    try (FileOutputStream fos = new FileOutputStream(out)) {
                        fos.write(bytes);
                    }
                    MediaStore.Images.Media.insertImage(getContentResolver(), out.getAbsolutePath(), safe, "LightCraft");
                    Log.i(TAG, "Saved " + out.getAbsolutePath());
                    toast("تم الحفظ: " + safe);
                }
            } catch (Exception e) {
                Log.e(TAG, "Save failed", e);
                toast("تعذّر حفظ الملف (ذاكرة أو مساحة)");
            }
        }
    }

    private static String extractFilename(String disposition, String fallback) {
        if (disposition == null) return fallback;
        Matcher m = Pattern.compile("filename\\*?=\"?([^\";]+)\"?").matcher(disposition);
        return m.find() ? sanitize(m.group(1)) : fallback;
    }

    private static String sanitize(String name) {
        if (name == null) return "";
        return name.replace('\\', '_').replace('/', '_').replace("..", "_").trim();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_FILE_CHOOSER && filePathCallback != null) {
            Uri[] results = null;
            if (resultCode == RESULT_OK && data != null) {
                Uri uri = data.getData();
                if (uri != null) {
                    try {
                        int flags = data.getFlags() & (Intent.FLAG_GRANT_READ_URI_PERMISSION
                                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                        getContentResolver().takePersistableUriPermission(uri, flags);
                    } catch (Exception ignored) {
                        // Some providers do not support persistable grants; WebView may still read it.
                    }
                    results = new Uri[]{uri};
                } else if (data.getClipData() != null) {
                    int count = data.getClipData().getItemCount();
                    results = new Uri[count];
                    for (int i = 0; i < count; i++) results[i] = data.getClipData().getItemAt(i).getUri();
                }
            }
            filePathCallback.onReceiveValue(results);
            filePathCallback = null;
        }
    }

    @Override
    public void onBackPressed() {
        if (webView != null) {
            webView.evaluateJavascript(
                    "(function(){return !!(window.LightCraftUI && window.LightCraftUI.onSystemBack());})()",
                    value -> {
                        if (!"true".equals(value)) finish();
                    });
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onDestroy() {
        if (webView != null) {
            webView.removeJavascriptInterface("LightCraftExport");
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }
}
