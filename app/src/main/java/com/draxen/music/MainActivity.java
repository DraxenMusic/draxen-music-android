package com.draxen.music;

import android.app.Activity;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.res.AssetFileDescriptor;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.app.NotificationManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.util.Size;
import org.json.JSONArray;
import org.json.JSONObject;
import android.util.Base64;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import java.io.ByteArrayInputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.HashMap;
import java.util.Map;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * Draxen Music: carga app/src/main/assets/index.html en un WebView, sin internet.
 * La app web esta en index.html; aqui solo vive lo nativo:
 *  - selector de archivos (+ Cancion, + Sample, Importar)
 *  - guardado en Descargas/Draxen
 *  - pantalla completa y pantalla encendida
 */
public class MainActivity extends Activity {
    private static final int REQ_FILE = 1001;
    private static final int REQ_SONG = 2002;
    private static final int REQ_VIDEO = 3003;
    private static final int REQ_PERM = 7;
    private static final String HOST = "appassets.androidplatform.net";

    private WebView web;
    private ValueCallback<Uri[]> chooser;
    private OutputStream out;
    private Uri outUri;
    private File outFile;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        web = new WebView(this);
        setContentView(web);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(false);

        // Sirve /assets como https://appassets.androidplatform.net/ (origen seguro: IndexedDB, WebCodecs, audio)
        web.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                Uri u = request.getUrl();
                if (!HOST.equals(u.getHost())) return null;
                String path = u.getPath();
                if (path == null || path.equals("/")) path = "/index.html";
                if (path.startsWith("/media/") || path.startsWith("/cover/") || path.startsWith("/cache/")) return serveNative(path);
                try {
                    InputStream is = getAssets().open(path.substring(1));
                    return new WebResourceResponse(mime(path), "utf-8", is);
                } catch (Exception e) {
                    return new WebResourceResponse("text/plain", "utf-8", 404, "Not Found", null,
                            new ByteArrayInputStream(new byte[0]));
                }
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
        askPerms();
        web.loadUrl("https://" + HOST + "/index.html");
    }

    private WebResourceResponse notFound() {
        return new WebResourceResponse("text/plain", "utf-8", 404, "Not Found", null, new ByteArrayInputStream(new byte[0]));
    }

    /** /media/<id> = cancion del telefono, /cover/<albumId> = portada, /cache/<archivo> = audio extraido. */
    private WebResourceResponse serveNative(String path) {
        try {
            if (path.startsWith("/media/")) {
                long id = Long.parseLong(path.substring(7));
                Uri mu = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id);
                AssetFileDescriptor afd = getContentResolver().openAssetFileDescriptor(mu, "r");
                Map<String, String> hd = new HashMap<>();
                if (afd.getLength() > 0) hd.put("Content-Length", String.valueOf(afd.getLength()));
                return new WebResourceResponse("audio/mpeg", null, 200, "OK", hd, afd.createInputStream());
            }
            if (path.startsWith("/cover/")) {
                long id = Long.parseLong(path.substring(7));
                Uri au = ContentUris.withAppendedId(MediaStore.Audio.Albums.EXTERNAL_CONTENT_URI, id);
                Bitmap bm = getContentResolver().loadThumbnail(au, new Size(160, 160), null);
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                bm.compress(Bitmap.CompressFormat.JPEG, 82, bo);
                return new WebResourceResponse("image/jpeg", null, new ByteArrayInputStream(bo.toByteArray()));
            }
            String n = new File(path.substring(7)).getName();
            return new WebResourceResponse("audio/mp4", null, new FileInputStream(new File(getCacheDir(), n)));
        } catch (Exception e) {
            return notFound();
        }
    }

    private void askPerms() {
        java.util.ArrayList<String> need = new java.util.ArrayList<>();
        String[] want = Build.VERSION.SDK_INT >= 33
                ? new String[]{"android.permission.READ_MEDIA_AUDIO", "android.permission.READ_MEDIA_VIDEO", "android.permission.POST_NOTIFICATIONS"}
                : new String[]{"android.permission.READ_EXTERNAL_STORAGE"};
        for (String p : want) {
            if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) need.add(p);
        }
        if (!need.isEmpty()) requestPermissions(need.toArray(new String[0]), REQ_PERM);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_PERM) {
            web.post(() -> web.evaluateJavascript("window.draxenPerms&&window.draxenPerms()", null));
        }
    }

    private String displayName(Uri uri) {
        String n = null;
        try (Cursor c = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) n = c.getString(0);
        } catch (Exception e) {
            // ignorar
        }
        if (n == null) {
            n = uri.getLastPathSegment();
            if (n == null) n = "audio";
            int i = n.lastIndexOf('/');
            if (i >= 0) n = n.substring(i + 1);
        }
        int d = n.lastIndexOf('.');
        return d > 0 ? n.substring(0, d) : n;
    }

    private void callJs(final String js) {
        runOnUiThread(() -> web.evaluateJavascript(js, null));
    }

    /** Saca la pista de audio de un video (sin recodificar) y la guarda como .m4a en la cache. */
    private void extractAudio(final Uri uri) {
        new Thread(() -> {
            MediaExtractor ex = new MediaExtractor();
            File f = null;
            String err = null;
            try {
                ex.setDataSource(MainActivity.this, uri, null);
                int tr = -1;
                for (int i = 0; i < ex.getTrackCount(); i++) {
                    String m = ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME);
                    if (m != null && m.startsWith("audio/")) {
                        tr = i;
                        break;
                    }
                }
                if (tr < 0) throw new Exception("El video no tiene audio");
                ex.selectTrack(tr);
                f = new File(getCacheDir(), "ext_" + System.currentTimeMillis() + ".m4a");
                MediaMuxer mx = new MediaMuxer(f.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
                int t = mx.addTrack(ex.getTrackFormat(tr));
                mx.start();
                ByteBuffer buf = ByteBuffer.allocate(1 << 20);
                MediaCodec.BufferInfo bi = new MediaCodec.BufferInfo();
                while (true) {
                    int n = ex.readSampleData(buf, 0);
                    if (n < 0) break;
                    bi.offset = 0;
                    bi.size = n;
                    bi.presentationTimeUs = ex.getSampleTime();
                    bi.flags = ex.getSampleFlags();
                    mx.writeSampleData(t, buf, bi);
                    ex.advance();
                }
                mx.stop();
                mx.release();
            } catch (Exception e) {
                err = e.getMessage() == null ? "formato de audio no compatible" : e.getMessage();
                f = null;
            } finally {
                ex.release();
            }
            if (f != null) {
                callJs("window.draxenExtracted(true," + JSONObject.quote(f.getName()) + "," + JSONObject.quote(displayName(uri)) + ")");
            } else {
                callJs("window.draxenExtracted(false," + JSONObject.quote(err) + ",'')");
            }
        }).start();
    }

    /** Compatibilidad: lee una cancion y la manda a window.draxenLoadBase64(nombre, base64). */
    private void sendSongBase64(final Uri uri) {
        new Thread(() -> {
            try {
                InputStream is = getContentResolver().openInputStream(uri);
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                byte[] b = new byte[8192];
                int n;
                while ((n = is.read(b)) != -1) bo.write(b, 0, n);
                is.close();
                String b64 = Base64.encodeToString(bo.toByteArray(), Base64.NO_WRAP);
                callJs("window.draxenLoadBase64(" + JSONObject.quote(displayName(uri)) + "," + JSONObject.quote(b64) + ")");
            } catch (Exception e) {
                callJs("toast(" + JSONObject.quote("Error leyendo: " + e.getMessage()) + ",6000)");
            }
        }).start();
    }

    private void pick(String type, int req) {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType(type);
        startActivityForResult(i, req);
    }

    private FrameLayout browserBox;
    private WebView bweb;
    private static final String PICK_JS = "(function(){if(window.__dx)return;window.__dx=1;"
            + "document.addEventListener('click',function(e){var t=e.target,im=null;"
            + "if(t&&t.tagName==='IMG')im=t;else if(t&&t.querySelector)im=t.querySelector('img');"
            + "if(!im&&t&&t.closest){var a=t.closest('a,div');if(a&&a.querySelector)im=a.querySelector('img')}"
            + "if(!im)return;var u=im.currentSrc||im.src||'';"
            + "if(u.indexOf('http')===0||u.indexOf('data:image')===0){e.preventDefault();e.stopPropagation();DraxenPick.pick(u)}"
            + "},true)})()";

    /** Navegador integrado: busca imagenes y al tocar una la manda a window.draxenCover(dataUrl). */
    public class PickBridge {
        @JavascriptInterface
        public void pick(String url) {
            onPick(url);
        }
    }

    private void showBrowser(String q) {
        if (browserBox != null) return;
        browserBox = new FrameLayout(this);
        browserBox.setBackgroundColor(0xFF000000);
        bweb = new WebView(this);
        WebSettings bs = bweb.getSettings();
        bs.setJavaScriptEnabled(true);
        bs.setDomStorageEnabled(true);
        bweb.addJavascriptInterface(new PickBridge(), "DraxenPick");
        bweb.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView v, String url) {
                v.evaluateJavascript(PICK_JS, null);
            }
        });
        browserBox.addView(bweb, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        Button x = new Button(this);
        x.setText("✕ Cerrar");
        x.setOnClickListener(v -> closeBrowser());
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END);
        lp.setMargins(16, 16, 16, 16);
        browserBox.addView(x, lp);
        addContentView(browserBox, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        try {
            bweb.loadUrl("https://www.bing.com/images/search?q=" + URLEncoder.encode(q + " portada album", "UTF-8"));
        } catch (Exception e) {
            closeBrowser();
        }
    }

    private void closeBrowser() {
        if (browserBox == null) return;
        ViewGroup p = (ViewGroup) browserBox.getParent();
        if (p != null) p.removeView(browserBox);
        if (bweb != null) bweb.destroy();
        browserBox = null;
        bweb = null;
    }

    private void onPick(final String url) {
        runOnUiThread(() -> closeBrowser());
        new Thread(() -> {
            try {
                String data = url;
                if (!url.startsWith("data:")) {
                    HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                    c.setConnectTimeout(15000);
                    c.setReadTimeout(20000);
                    c.setRequestProperty("User-Agent", "Mozilla/5.0");
                    InputStream is = c.getInputStream();
                    ByteArrayOutputStream bo = new ByteArrayOutputStream();
                    byte[] b = new byte[8192];
                    int n;
                    while ((n = is.read(b)) != -1) bo.write(b, 0, n);
                    is.close();
                    String ct = c.getContentType();
                    if (ct == null || !ct.startsWith("image/")) ct = "image/jpeg";
                    int sc = ct.indexOf(';');
                    if (sc > 0) ct = ct.substring(0, sc);
                    data = "data:" + ct + ";base64," + Base64.encodeToString(bo.toByteArray(), Base64.NO_WRAP);
                }
                callJs("window.draxenCover(" + JSONObject.quote(data) + ")");
            } catch (Exception e) {
                callJs("toast(" + JSONObject.quote("No se pudo descargar la imagen") + ",5000)");
            }
        }).start();
    }

    private static String mime(String path) {
        if (path.endsWith(".html")) return "text/html";
        if (path.endsWith(".js")) return "application/javascript";
        if (path.endsWith(".css")) return "text/css";
        if (path.endsWith(".json")) return "application/json";
        if (path.endsWith(".png")) return "image/png";
        if (path.endsWith(".svg")) return "image/svg+xml";
        return "application/octet-stream";
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if ((requestCode == REQ_SONG || requestCode == REQ_VIDEO) && resultCode == RESULT_OK && data != null && data.getData() != null) {
            if (requestCode == REQ_VIDEO) extractAudio(data.getData());
            else sendSongBase64(data.getData());
            return;
        }
        if (requestCode == REQ_FILE) {
            if (chooser != null) {
                chooser.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(resultCode, data));
                chooser = null;
            }
            return;
        }
        super.onActivityResult(requestCode, resultCode, data);
    }

    @Override
    public void onBackPressed() {
        if (browserBox != null) {
            if (bweb != null && bweb.canGoBack()) bweb.goBack();
            else closeBrowser();
            return;
        }
        String js = "(function(){var m=document.querySelectorAll('.modal.open');"
                + "if(m.length){m[m.length-1].classList.remove('open');return 1}return 0})()";
        web.evaluateJavascript(js, value -> {
            if (!"1".equals(value)) finish();
        });
    }

    /** Puente JS -> Android: en la web es window.DraxenAndroid. */
    public class Bridge {
        @JavascriptInterface
        public boolean begin(String name, String mime) {
            return beginSub("", name, mime);
        }

        @JavascriptInterface
        public boolean beginSub(String sub, String name, String mime) {
            try {
                abort();
                if (Build.VERSION.SDK_INT >= 29) {
                    ContentValues v = new ContentValues();
                    v.put(MediaStore.Downloads.DISPLAY_NAME, name);
                    v.put(MediaStore.Downloads.MIME_TYPE, mime);
                    v.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Draxen" + (sub.isEmpty() ? "" : "/" + sub));
                    v.put(MediaStore.Downloads.IS_PENDING, 1);
                    ContentResolver cr = getContentResolver();
                    outUri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                    if (outUri == null) return false;
                    out = cr.openOutputStream(outUri);
                } else {
                    File dir = new File(Environment.getExternalStoragePublicDirectory(
                            Environment.DIRECTORY_DOWNLOADS), "Draxen" + (sub.isEmpty() ? "" : "/" + sub));
                    if (!dir.exists()) dir.mkdirs();
                    outFile = new File(dir, name);
                    out = new FileOutputStream(outFile);
                }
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
                if (outUri != null) {
                    ContentValues v = new ContentValues();
                    v.put(MediaStore.Downloads.IS_PENDING, 0);
                    getContentResolver().update(outUri, v, null, null);
                }
            } catch (Exception e) {
                // ignorar
            }
            out = null;
            outUri = null;
            outFile = null;
        }

        @JavascriptInterface
        public void abort() {
            try {
                if (out != null) out.close();
                if (outUri != null) getContentResolver().delete(outUri, null, null);
                if (outFile != null) outFile.delete();
            } catch (Exception e) {
                // ignorar
            }
            out = null;
            outUri = null;
            outFile = null;
        }

        @JavascriptInterface
        public String listSongs() {
            JSONArray a = new JSONArray();
            String[] cols = {MediaStore.Audio.Media._ID, MediaStore.Audio.Media.ALBUM_ID, MediaStore.Audio.Media.TITLE,
                    MediaStore.Audio.Media.ARTIST, MediaStore.Audio.Media.DURATION};
            try (Cursor c = getContentResolver().query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, cols,
                    MediaStore.Audio.Media.DURATION + ">10000", null, MediaStore.Audio.Media.DATE_ADDED + " DESC")) {
                if (c != null) {
                    while (c.moveToNext()) {
                        JSONObject o = new JSONObject();
                        o.put("id", c.getLong(0));
                        o.put("album", c.getLong(1));
                        o.put("name", c.getString(2));
                        o.put("artist", c.getString(3));
                        o.put("dur", c.getLong(4));
                        a.put(o);
                    }
                }
            } catch (Exception e) {
                // devolver lo que haya
            }
            return a.toString();
        }

        @JavascriptInterface
        public void askPerms() {
            runOnUiThread(() -> MainActivity.this.askPerms());
        }

        @JavascriptInterface
        public void openBrowser(final String q) {
            runOnUiThread(() -> MainActivity.this.showBrowser(q));
        }

        @JavascriptInterface
        public void pickSong() {
            runOnUiThread(() -> pick("audio/*", REQ_SONG));
        }

        @JavascriptInterface
        public void pickVideo() {
            runOnUiThread(() -> pick("video/*", REQ_VIDEO));
        }

        @JavascriptInterface
        public void exportStart() {
            Intent i = new Intent(MainActivity.this, ExportService.class);
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i);
            else startService(i);
        }

        @JavascriptInterface
        public void exportProgress(int pct, String text) {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            nm.notify(ExportService.ID, ExportService.build(MainActivity.this, pct, "Exportando en Draxen Music - " + pct + "%", text, true));
        }

        @JavascriptInterface
        public void exportDone(boolean ok, String text) {
            stopService(new Intent(MainActivity.this, ExportService.class));
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            nm.cancel(ExportService.ID);
            nm.notify(ExportService.ID + 1, ExportService.build(MainActivity.this, 100, ok ? "Exportación lista" : "Exportación cancelada", text, false));
        }

        @JavascriptInterface
        public void keepAwake(final boolean on) {
            runOnUiThread(() -> web.setKeepScreenOn(on));
        }

        @JavascriptInterface
        public void fullscreen(final boolean on) {
            runOnUiThread(() -> {
                View d = getWindow().getDecorView();
                if (on) {
                    d.setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
                } else {
                    d.setSystemUiVisibility(View.SYSTEM_UI_FLAG_VISIBLE);
                }
            });
        }
    }
}
