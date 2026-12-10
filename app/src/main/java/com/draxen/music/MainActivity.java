package com.draxen.music;

import android.app.Activity;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.Base64;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.webkit.JavascriptInterface;

import androidx.webkit.WebViewAssetLoader;

import java.io.OutputStream;

/**
 * Draxen Music: envuelve la app web (app/src/main/assets/index.html) en un WebView.
 * Funciona sin internet. Para agregar funciones, edita index.html.
 * Este archivo solo contiene lo "nativo": selector de archivos y guardado en Descargas.
 */
public class MainActivity extends Activity {
    private static final int REQ_FILE = 1;
    private WebView web;
    private ValueCallback<Uri[]> chooser;
    private OutputStream out;
    private Uri outUri;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        web = new WebView(this);
        setContentView(web);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(false);

        final WebViewAssetLoader loader = new WebViewAssetLoader.Builder()
                .addPathHandler("/assets/", new WebViewAssetLoader.AssetsPathHandler(this))
                .build();
        web.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                return loader.shouldInterceptRequest(request.getUrl());
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView w, ValueCallback<Uri[]> cb, FileChooserParams params) {
                if (chooser != null) chooser.onReceiveValue(null);
                chooser = cb;
                try {
                    startActivityForResult(params.createIntent(), REQ_FILE);
                } catch (Exception e) {
                    chooser = null;
                    return false;
                }
                return true;
            }
        });
        web.addJavascriptInterface(new Bridge(), "DraxenAndroid");
        web.loadUrl("https://appassets.androidplatform.net/assets/index.html");
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode == REQ_FILE && chooser != null) {
            chooser.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(resultCode, data));
            chooser = null;
        } else {
            super.onActivityResult(requestCode, resultCode, data);
        }
    }

    @Override
    public void onBackPressed() {
        String js = "(function(){var m=document.querySelectorAll('.modal.open');"
                + "if(m.length){m[m.length-1].classList.remove('open');return 1}return 0})()";
        web.evaluateJavascript(js, value -> {
            if (!"1".equals(value)) finish();
        });
    }

    /** Puente JS -> Android. En la web se usa como window.DraxenAndroid. */
    private class Bridge {
        @JavascriptInterface
        public boolean begin(String name, String mime) {
            try {
                abort();
                ContentValues v = new ContentValues();
                v.put(MediaStore.Downloads.DISPLAY_NAME, name);
                v.put(MediaStore.Downloads.MIME_TYPE, mime);
                v.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Draxen");
                v.put(MediaStore.Downloads.IS_PENDING, 1);
                ContentResolver cr = getContentResolver();
                outUri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                if (outUri == null) return false;
                out = cr.openOutputStream(outUri);
                return out != null;
            } catch (Exception e) {
                return false;
            }
        }

        @JavascriptInterface
        public boolean write(String base64) {
            try {
                out.write(Base64.decode(base64, Base64.DEFAULT));
                return true;
            } catch (Exception e) {
                return false;
            }
        }

        @JavascriptInterface
        public void end() {
            try {
                if (out != null) out.close();
                ContentValues v = new ContentValues();
                v.put(MediaStore.Downloads.IS_PENDING, 0);
                getContentResolver().update(outUri, v, null, null);
            } catch (Exception e) {
                // ignorar
            }
            out = null;
            outUri = null;
        }

        @JavascriptInterface
        public void abort() {
            try {
                if (out != null) out.close();
                if (outUri != null) getContentResolver().delete(outUri, null, null);
            } catch (Exception e) {
                // ignorar
            }
            out = null;
            outUri = null;
        }

        @JavascriptInterface
        public void keepAwake(final boolean on) {
            runOnUiThread(() -> web.setKeepScreenOn(on));
        }
    }
}
