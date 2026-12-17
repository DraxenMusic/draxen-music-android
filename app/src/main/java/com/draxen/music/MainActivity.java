package com.draxen.music;

import android.app.Activity;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.res.AssetFileDescriptor;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.Icon;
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
import android.view.View;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import java.io.ByteArrayInputStream;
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
 * Draxen: carga app/src/main/assets/index.html en un WebView, sin internet.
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
                if (path.startsWith("/media/") || path.startsWith("/cover/") || path.startsWith("/cache/")) return serveNative(path, request.getRequestHeaders());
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

    /** Entrega solo los primeros n bytes (para respuestas parciales de audio). */
    private static class LimitedStream extends java.io.FilterInputStream {
        private long left;

        LimitedStream(InputStream in, long n) {
            super(in);
            left = n;
        }

        @Override
        public int read() throws java.io.IOException {
            if (left <= 0) return -1;
            int r = super.read();
            if (r >= 0) left--;
            return r;
        }

        @Override
        public int read(byte[] b, int off, int len) throws java.io.IOException {
            if (left <= 0) return -1;
            int r = super.read(b, off, (int) Math.min(len, left));
            if (r > 0) left -= r;
            return r;
        }
    }

    private WebResourceResponse notFound() {
        return new WebResourceResponse("text/plain", "utf-8", 404, "Not Found", null, new ByteArrayInputStream(new byte[0]));
    }

    /** /media/<id> = cancion del telefono, /cover/<albumId> = portada, /cache/<archivo> = audio extraido. */
    private WebResourceResponse serveNative(String path, Map<String, String> rh) {
        try {
            if (path.startsWith("/media/")) {
                long id = Long.parseLong(path.substring(7));
                Uri mu = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id);
                AssetFileDescriptor afd = getContentResolver().openAssetFileDescriptor(mu, "r");
                long len = afd.getLength();
                String rg = rh == null ? null : rh.get("Range");
                Map<String, String> hd = new HashMap<>();
                hd.put("Accept-Ranges", "bytes");
                if (rg != null && rg.startsWith("bytes=") && len > 0) {
                    String[] pr = rg.substring(6).split("-");
                    long a = Long.parseLong(pr[0].trim());
                    long b = (pr.length > 1 && !pr[1].trim().isEmpty()) ? Long.parseLong(pr[1].trim()) : len - 1;
                    if (b >= len) b = len - 1;
                    InputStream is = afd.createInputStream();
                    long sk = 0;
                    while (sk < a) {
                        long n = is.skip(a - sk);
                        if (n <= 0) break;
                        sk += n;
                    }
                    hd.put("Content-Range", "bytes " + a + "-" + b + "/" + len);
                    hd.put("Content-Length", String.valueOf(b - a + 1));
                    return new WebResourceResponse("audio/mpeg", null, 206, "Partial Content", hd, new LimitedStream(is, b - a + 1));
                }
                if (len > 0) hd.put("Content-Length", String.valueOf(len));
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

    /** Abre una direccion en Google Chrome (o en el navegador predeterminado si Chrome no esta). */
    private void openUrl(String url) {
        Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
        i.setPackage("com.android.chrome");
        try {
            startActivity(i);
        } catch (Exception e) {
            try {
                i.setPackage(null);
                startActivity(i);
            } catch (Exception e2) {
                callJs("toast('No se pudo abrir el navegador',4000)");
            }
        }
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
        String js = "(function(){var m=document.querySelectorAll('.modal.open');"
                + "if(m.length){m[m.length-1].classList.remove('open');return 1}if(window.hasMenu&&hasMenu()){goBack();return 1}return 0})()";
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
            runOnUiThread(() -> MainActivity.this.openUrl("https://www.google.com/search?tbm=isch&q=" + Uri.encode(q + " portada album")));
        }

        @JavascriptInterface
        public void openChrome(final String url) {
            runOnUiThread(() -> MainActivity.this.openUrl(url));
        }

        @JavascriptInterface
        public void pinShortcut(final String label, final String dataUrl) {
            runOnUiThread(() -> {
                try {
                    ShortcutManager sm = getSystemService(ShortcutManager.class);
                    if (sm == null || !sm.isRequestPinShortcutSupported()) {
                        callJs("toast('Tu launcher no permite crear accesos directos',4000)");
                        return;
                    }
                    Icon icon;
                    int comma = dataUrl == null ? -1 : dataUrl.indexOf(',');
                    if (comma > 0) {
                        byte[] raw = Base64.decode(dataUrl.substring(comma + 1), Base64.DEFAULT);
                        icon = Icon.createWithBitmap(BitmapFactory.decodeByteArray(raw, 0, raw.length));
                    } else {
                        icon = Icon.createWithResource(MainActivity.this, R.mipmap.ic_launcher);
                    }
                    Intent li = new Intent(MainActivity.this, MainActivity.class);
                    li.setAction(Intent.ACTION_MAIN);
                    ShortcutInfo si = new ShortcutInfo.Builder(MainActivity.this, "draxen_" + System.currentTimeMillis())
                            .setShortLabel(label == null || label.isEmpty() ? "Draxen" : label)
                            .setIcon(icon)
                            .setIntent(li)
                            .build();
                    sm.requestPinShortcut(si, null);
                } catch (Exception e) {
                    callJs("toast('No se pudo crear el acceso directo',4000)");
                }
            });
        }

        @JavascriptInterface
        public void landscape(final boolean on) {
            runOnUiThread(() -> setRequestedOrientation(on
                    ? ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                    : ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED));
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
            nm.notify(ExportService.ID, ExportService.build(MainActivity.this, pct, "Exportando en Draxen - " + pct + "%", text, true));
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
