package com.draxen.music;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.webkit.JavascriptInterface;
import android.os.Environment;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import android.util.Base64;

public class MainActivity extends Activity {
    private WebView webView;
    private ValueCallback<Uri[]> filePathCallback;
    private static final int FILE_CHOOSER_REQUEST = 1001;
    private String currentFileName;
    private FileOutputStream currentOut;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        webView = new WebView(this);
        setContentView(webView);
        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setAllowFileAccess(true);
        s.setAllowContentAccess(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        webView.setWebViewClient(new WebViewClient());
        webView.addJavascriptInterface(new DraxenBridge(), "DraxenAndroid");
        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView w, ValueCallback<Uri[]> cb, FileChooserParams params) {
                if (filePathCallback != null) filePathCallback.onReceiveValue(null);
                filePathCallback = cb;
                Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE); intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
                intent.setType("audio/*");
                intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                Intent chooser = Intent.createChooser(intent, "Elegir música");
                startActivityForResult(chooser, FILE_CHOOSER_REQUEST);
                return true;
            }
        });
        webView.loadUrl("file:///android_asset/index.html");
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == 2002) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                try {
                    android.net.Uri uri = data.getData();
                    getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    java.io.InputStream is = getContentResolver().openInputStream(uri);
                    java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
                    byte[] buf = new byte[8192]; int n; while ((n = is.read(buf)) != -1) baos.write(buf, 0, n); is.close();
                    String b64 = android.util.Base64.encodeToString(baos.toByteArray(), android.util.Base64.NO_WRAP);
                    String name = uri.getLastPathSegment(); if (name != null && name.contains("/")) name = name.substring(name.lastIndexOf("/")+1);
                    String js = "window.draxenLoadBase64('" + name.replace("'", "") + "','" + b64 + "')";
                    webView.post(() -> webView.evaluateJavascript(js, null));
                } catch (Exception e) { webView.post(() -> webView.evaluateJavascript("alert('Error leyendo: "+e.getMessage()+"')", null)); }
            }
            return;
        }
        if (requestCode == FILE_CHOOSER_REQUEST) {
            Uri[] results = null;
            if (resultCode == RESULT_OK && data != null) {
                if (data.getClipData() != null) {
                    int n = data.getClipData().getItemCount();
                    results = new Uri[n];
                    for (int i = 0; i < n; i++) results[i] = data.getClipData().getItemAt(i).getUri();
                } else if (data.getData() != null) {
                    results = new Uri[]{data.getData()};
                }
            }
            if (filePathCallback != null) {
                filePathCallback.onReceiveValue(results);
                filePathCallback = null;
            }
        }
    }

    @Override
    public void onBackPressed() {
        if (webView.canGoBack()) webView.goBack();
        else super.onBackPressed();
    }

    public void pickNative() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("audio/*");
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        startActivityForResult(Intent.createChooser(intent, "Elegir musica"), 2002);
    }
    public class DraxenBridge {
        @android.webkit.JavascriptInterface
        public void pickSong() { pickNative(); }
    
        @JavascriptInterface
        public boolean begin(String name, String type) {
            try {
                File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "Draxen");
                if (!dir.exists()) dir.mkdirs();
                File f = new File(dir, name);
                currentFileName = f.getAbsolutePath();
                currentOut = new FileOutputStream(f);
                return true;
            } catch (Exception e) { return false; }
        }
        @JavascriptInterface
        public boolean write(String base64) {
            try {
                if (currentOut == null) return false;
                byte[] b = Base64.decode(base64, Base64.DEFAULT);
                currentOut.write(b);
                return true;
            } catch (Exception e) { return false; }
        }
        @JavascriptInterface
        public void end() {
            try { if (currentOut != null) { currentOut.close(); currentOut = null; } } catch (Exception e) {}
        }
        @JavascriptInterface
        public void abort() {
            try { if (currentOut != null) { currentOut.close(); currentOut = null; } if (currentFileName != null) new File(currentFileName).delete(); } catch (Exception e) {}
        }
    }
}
