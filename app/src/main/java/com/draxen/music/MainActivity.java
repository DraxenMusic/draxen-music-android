package com.draxen.music;

import android.app.Activity;
import android.content.ContentUris;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.webkit.JavascriptInterface;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import android.util.Base64;

public class MainActivity extends Activity {
    private WebView webView;
    private ValueCallback<Uri[]> filePathCallback;
    private static final int FILE_CHOOSER_REQUEST = 1001;
    private static final int PERM_REQ = 2001;
    private java.util.HashMap<Long,String> fileMap = new java.util.HashMap<>();
    private java.util.HashMap<Long,String> uriMap = new java.util.HashMap<>();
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
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                try {
                    String path = request.getUrl().getPath();
                    if (path != null && path.startsWith("/media/")) {
                        long id = Long.parseLong(path.substring("/media/".length()));
                        String fp = fileMap.get(id);
                        if (fp != null) {
                            try { InputStream fin = new java.io.FileInputStream(new File(fp)); if (fin != null) return new WebResourceResponse("audio/mpeg", "UTF-8", fin); } catch (Exception e) {}
                        }
                        String um = uriMap.get(id);
                        if (um != null) {
                            try {
                                Uri u2 = null;
                                if (um.startsWith("files:")) u2 = ContentUris.withAppendedId(MediaStore.Files.getContentUri("external"), Long.parseLong(um.substring(6)));
                                else if (um.startsWith("audio:")) u2 = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, Long.parseLong(um.substring(6)));
                                if (u2 != null) { InputStream in2 = getContentResolver().openInputStream(u2); if (in2 != null) return new WebResourceResponse("audio/mpeg", "UTF-8", in2); }
                            } catch (Exception e) {}
                        }
                        Uri uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id);
                        InputStream in = getContentResolver().openInputStream(uri);
                        if (in != null) return new WebResourceResponse("audio/mpeg", "UTF-8", in);
                    }
                    if (path != null && path.startsWith("/cover/")) {
                        // Sin arte por ahora: el JS lo oculta con onerror. No rompe la lista.
                        return null;
                    }
                } catch (Exception e) {}
                return super.shouldInterceptRequest(view, request);
            }
        });
        webView.addJavascriptInterface(new DraxenBridge(), "DraxenAndroid");
        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView w, ValueCallback<Uri[]> cb, FileChooserParams params) {
                if (filePathCallback != null) filePathCallback.onReceiveValue(null);
                filePathCallback = cb;
                Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType("audio/*");
                intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                Intent chooser = Intent.createChooser(intent, "Elegir música");
                startActivityForResult(chooser, FILE_CHOOSER_REQUEST);
                return true;
            }
        });
        webView.loadUrl("file:///android_asset/index.html");
        // V33: pedir permiso al abrir, para que la lista no quede en 0
        webView.postDelayed(() -> { try { if (!hasAudioPerm()) requestPermissions(new String[]{audioPerm()}, PERM_REQ); } catch (Exception e) {} }, 1200);
    }

    private String audioPerm() {
        if (Build.VERSION.SDK_INT >= 33) return android.Manifest.permission.READ_MEDIA_AUDIO;
        return android.Manifest.permission.READ_EXTERNAL_STORAGE;
    }
    private boolean hasAudioPerm() {
        return checkSelfPermission(audioPerm()) == PackageManager.PERMISSION_GRANTED;
    }
    private void notifyPermsGranted() {
        runOnUiThread(() -> {
            try { webView.evaluateJavascript("if(window.draxenPermsGranted) window.draxenPermsGranted(); if(window.draxenPerms) window.draxenPerms();", null); } catch (Exception e) {}
        });
    }
    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == PERM_REQ) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) notifyPermsGranted();
            else runOnUiThread(() -> { try { webView.evaluateJavascript("if(window.draxenPermsDenied) window.draxenPermsDenied();", null); } catch (Exception e) {} });
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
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

    private static String esc(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ").replace("\r", " ");
    }

    public class DraxenBridge {
        @JavascriptInterface
        public void openBrowser(String query) {
            try {
                String q = query == null ? "" : query;
                String url;
                if (q.startsWith("http")) url = q;
                else if (q.contains("%")) url = "https://www.google.com/search?tbm=isch&q=" + q;
                else url = "https://www.google.com/search?tbm=isch&q=" + Uri.encode(q);
                Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
                i.setPackage("com.android.chrome");
                try { startActivity(i); } catch (Exception e) {
                    Intent fallback = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
                    startActivity(fallback);
                }
            } catch (Exception e) {}
        }
        @JavascriptInterface
        public void openChromeSearch(String q) { openBrowser(q); }

        @JavascriptInterface
        public boolean hasPerm() { try { return hasAudioPerm(); } catch (Exception e) { return false; } }
        @JavascriptInterface
        public void askPerms() {
            try {
                if (hasAudioPerm()) { notifyPermsGranted(); return; }
                requestPermissions(new String[]{audioPerm()}, PERM_REQ);
            } catch (Exception e) {}
        }

        @JavascriptInterface
        public String listSongs() {
            char Q = (char)34;
            StringBuilder sb = new StringBuilder("[");
            boolean[] first = new boolean[]{true};
            // Pasada 1: MediaStore Audio sin filtro IS_MUSIC
            try {
                String[] proj = { MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.ARTIST, MediaStore.Audio.Media.ALBUM, MediaStore.Audio.Media.DURATION };
                Cursor c = getContentResolver().query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, proj, null, null, MediaStore.Audio.Media.TITLE + " ASC");
                if (c != null) {
                    int iId = c.getColumnIndex(MediaStore.Audio.Media._ID);
                    int iTitle = c.getColumnIndex(MediaStore.Audio.Media.TITLE);
                    int iArtist = c.getColumnIndex(MediaStore.Audio.Media.ARTIST);
                    int iAlbum = c.getColumnIndex(MediaStore.Audio.Media.ALBUM);
                    int iDur = c.getColumnIndex(MediaStore.Audio.Media.DURATION);
                    while (c.moveToNext()) {
                        try {
                            long dur = (iDur >= 0) ? c.getLong(iDur) : 0;
                            String ttl = (iTitle >= 0) ? c.getString(iTitle) : null;
                            if (ttl == null) continue;
                            if (!first[0]) sb.append(",");
                            first[0] = false;
                            String art = (iArtist >= 0 && c.getString(iArtist) != null) ? c.getString(iArtist) : "Archivo local";
                            long id = (iId >= 0) ? c.getLong(iId) : 0;
                            sb.append("{").append(Q).append("id").append(Q).append(":").append(id)
                              .append(",").append(Q).append("name").append(Q).append(":").append(Q).append(esc(ttl)).append(Q)
                              .append(",").append(Q).append("artist").append(Q).append(":").append(Q).append(esc(art)).append(Q)
                              .append(",").append(Q).append("album").append(Q).append(":0")
                              .append(",").append(Q).append("dur").append(Q).append(":").append(dur).append("}");
                        } catch (Exception e) {}
                    }
                    try { c.close(); } catch (Exception e) {}
                }
            } catch (Exception e) {}
            // Pasada 2: MediaStore Files audio/* con DISPLAY_NAME (TITLE no existe seguro en Files)
            try {
                String[] projF = { MediaStore.Files.FileColumns._ID, MediaStore.Files.FileColumns.DISPLAY_NAME, MediaStore.Files.FileColumns.MIME_TYPE };
                String selF = MediaStore.Files.FileColumns.MIME_TYPE + " LIKE 'audio/%'";
                Cursor cf = getContentResolver().query(MediaStore.Files.getContentUri("external"), projF, selF, null, MediaStore.Files.FileColumns.DISPLAY_NAME + " ASC");
                if (cf != null) {
                    int fId = cf.getColumnIndex(MediaStore.Files.FileColumns._ID);
                    int fName = cf.getColumnIndex(MediaStore.Files.FileColumns.DISPLAY_NAME);
                    java.util.HashSet<String> seen = new java.util.HashSet<>();
                    String curLower = sb.toString().toLowerCase();
                    while (cf.moveToNext()) {
                        try {
                            String disp = (fName >= 0) ? cf.getString(fName) : null;
                            if (disp == null) continue;
                            String key = disp.toLowerCase();
                            if (seen.contains(key)) continue;
                            if (curLower.contains(esc(disp).toLowerCase())) continue;
                            seen.add(key);
                            long fid = (fId >= 0) ? cf.getLong(fId) : 0;
                            long nid = 2000000000L + fid;
                            uriMap.put(nid, "files:" + fid);
                            if (!first[0]) sb.append(",");
                            first[0] = false;
                            String clean = disp.replaceAll("(?i)\\.(mp3|m4a|wav|flac|ogg|aac)$", "");
                            sb.append("{").append(Q).append("id").append(Q).append(":").append(nid)
                              .append(",").append(Q).append("name").append(Q).append(":").append(Q).append(esc(clean)).append(Q)
                              .append(",").append(Q).append("artist").append(Q).append(":").append(Q).append("Archivo local").append(Q)
                              .append(",").append(Q).append("album").append(Q).append(":0")
                              .append(",").append(Q).append("dur").append(Q).append(":180000}");
                        } catch (Exception e) {}
                    }
                    try { cf.close(); } catch (Exception e) {}
                }
            } catch (Exception e) {}
            // Pasada 3: escaneo directo de carpetas (solo si tiene acceso, si no, no rompe nada)
            try {
                if (first[0]) {
                    java.util.ArrayList<File> roots = new java.util.ArrayList<>();
                    roots.add(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS));
                    roots.add(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC));
                    for (File root : roots) {
                        if (root == null || !root.exists()) continue;
                        File[] kids = null;
                        try { kids = root.listFiles(); } catch (Exception e) {}
                        if (kids == null) continue;
                        for (File k : kids) {
                            try {
                                if (k.isDirectory()) continue;
                                String n = k.getName().toLowerCase();
                                if (n.endsWith(".mp3") || n.endsWith(".m4a") || n.endsWith(".wav") || n.endsWith(".flac") || n.endsWith(".ogg") || n.endsWith(".aac")) {
                                    long id = 900000000L + Math.abs((long)k.getAbsolutePath().hashCode());
                                    fileMap.put(id, k.getAbsolutePath());
                                    if (!first[0]) sb.append(",");
                                    first[0] = false;
                                    String title = k.getName().replaceAll("(?i)\\.(mp3|m4a|wav|flac|ogg|aac)$", "");
                                    sb.append("{").append(Q).append("id").append(Q).append(":").append(id)
                                      .append(",").append(Q).append("name").append(Q).append(":").append(Q).append(esc(title)).append(Q)
                                      .append(",").append(Q).append("artist").append(Q).append(":").append(Q).append("Archivo local").append(Q)
                                      .append(",").append(Q).append("album").append(Q).append(":0")
                                      .append(",").append(Q).append("dur").append(Q).append(":180000}");
                                }
                            } catch (Exception e) {}
                        }
                        if (!first[0]) break;
                    }
                }
            } catch (Exception e) {}
            sb.append("]");
            return sb.toString();
        }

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
