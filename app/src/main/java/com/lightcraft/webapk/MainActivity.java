package com.lightcraft.webapk;

import android.app.Activity;
import android.app.DownloadManager;
import android.content.ContentValues;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.Base64;
import android.util.Log;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import androidx.webkit.DownloadException;
import androidx.webkit.DownloadHandler;
import androidx.webkit.WebDownload;
import androidx.webkit.WebViewAssetLoader;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;
import androidx.webkit.WebViewOutcomeReceiver;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Unofficial Android wrapper for the official LightCraft WebAssembly build (v0.23.0).
 * Serves the bundled site from assets on https://appassets.androidplatform.net so that
 * OPFS, Web Workers and WebGL2 get a secure origin.
 */
public class MainActivity extends Activity {
    private static final String TAG = "LightCraftWebAPK";
    private static final int REQ_FILE_CHOOSER = 1001;

    private WebView webView;
    private ValueCallback<Uri[]> filePathCallback;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        webView = new WebView(this);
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

        boolean useDownloadHandler = Build.VERSION.SDK_INT >= 29
                && WebViewFeature.isFeatureSupported(WebViewFeature.DOWNLOAD_HANDLER_EXPERIMENTAL_V1);
        if (useDownloadHandler) {
            try {
                // WebView itself carries out the download, including blob: exports and backups.
                WebViewCompat.setDownloadHandler(webView, Runnable::run, new DownloadHandler() {
                    @Override
                    public void onDownloadRequested(WebView view, WebDownload download) {
                        saveWithDownloadHandler(download);
                    }
                });
            } catch (Exception e) {
                Log.w(TAG, "DownloadHandler unavailable, using fallback", e);
                setFallbackDownloadListener();
            }
        } else {
            setFallbackDownloadListener();
        }

        webView.loadUrl("https://appassets.androidplatform.net/assets/web/index.html");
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

    private void saveWithDownloadHandler(WebDownload download) {
        String suggested = sanitize(download.getSuggestedFilename());
        final String name = suggested.isEmpty() ? "lightcraft-export.jpg" : suggested;
        ContentValues values = new ContentValues();
        values.put(MediaStore.Downloads.DISPLAY_NAME, name);
        values.put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream");
        values.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/LightCraft");
        if (Build.VERSION.SDK_INT >= 29) {
            values.put(MediaStore.Downloads.IS_PENDING, 1);
        }
        Uri dest = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
        if (dest == null) {
            download.cancel();
            return;
        }
        download.saveTo(dest, Runnable::run, new WebViewOutcomeReceiver<Long, DownloadException>() {
            @Override
            public void onResult(Long bytes) {
                if (Build.VERSION.SDK_INT >= 29) {
                    ContentValues done = new ContentValues();
                    done.put(MediaStore.Downloads.IS_PENDING, 0);
                    getContentResolver().update(dest, done, null, null);
                }
                Log.i(TAG, "Saved " + name + " (" + bytes + " bytes)");
            }

            @Override
            public void onError(DownloadException error) {
                getContentResolver().delete(dest, null, null);
                Log.e(TAG, "Save failed: " + error.getErrorCode());
            }
        });
    }

    private class ExportBridge {
        @JavascriptInterface
        public void saveBase64(String name, String mime, String dataUrl) {
            try {
                String safe = sanitize(name);
                if (safe.isEmpty()) safe = "lightcraft-export.jpg";
                int comma = dataUrl.indexOf(',');
                byte[] bytes = Base64.decode(dataUrl.substring(comma + 1), Base64.DEFAULT);
                if (Build.VERSION.SDK_INT >= 29) {
                    ContentValues values = new ContentValues();
                    values.put(MediaStore.Downloads.DISPLAY_NAME, safe);
                    values.put(MediaStore.Downloads.MIME_TYPE, mime);
                    values.put(MediaStore.Downloads.RELATIVE_PATH,
                            Environment.DIRECTORY_DOWNLOADS + "/LightCraft");
                    values.put(MediaStore.Downloads.IS_PENDING, 1);
                    Uri dest = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                    if (dest == null) return;
                    try (java.io.OutputStream os = getContentResolver().openOutputStream(dest)) {
                        if (os == null) return;
                        os.write(bytes);
                    }
                    ContentValues done = new ContentValues();
                    done.put(MediaStore.Downloads.IS_PENDING, 0);
                    getContentResolver().update(dest, done, null, null);
                    Log.i(TAG, "Saved " + safe + " (" + bytes.length + " bytes)");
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
                    MediaStore.Images.Media.insertImage(getContentResolver(), out.getAbsolutePath(), safe, "LightCraft export");
                    Log.i(TAG, "Saved " + out.getAbsolutePath());
                }
            } catch (Exception e) {
                Log.e(TAG, "Base64 save failed", e);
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
        if (webView != null && webView.canGoBack()) {
            webView.goBack();
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onDestroy() {
        if (webView != null) {
            webView.destroy();
        }
        super.onDestroy();
    }
}
