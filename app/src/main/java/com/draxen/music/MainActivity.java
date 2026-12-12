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
import android.database.Cursor;
import android.provider.MediaStore;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaCodec;
import android.media.MediaMuxer;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.ByteArrayOutputStream;
import android.util.Base64;
import org.json.JSONArray;
import org.json.JSONObject;

public class MainActivity extends Activity {
    private WebView webView;
    private ValueCallback<Uri[]> filePathCallback;
    private static final int FILE_CHOOSER_REQUEST = 1001;
    private static final int NATIVE_PICK = 2002;
    private static final int PICK_VIDEO_EXTRACT = 2003;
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
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType("audio/*");
                intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
                startActivityForResult(Intent.createChooser(intent, "Elegir musica"), FILE_CHOOSER_REQUEST);
                return true;
            }
        });
        webView.loadUrl("file:///android_asset/index.html");
    }

    public void pickNative() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("audio/*");
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        startActivityForResult(Intent.createChooser(intent, "Elegir musica"), NATIVE_PICK);
    }
    public void pickVideoForExtract() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("video/*");
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        startActivityForResult(Intent.createChooser(intent, "Elegir video para extraer audio"), PICK_VIDEO_EXTRACT);
    }

    private void sendToJs(String js){
        if(webView!=null) webView.post(() -> webView.evaluateJavascript(js, null));
    }
    private String readUriToBase64(Uri uri) throws Exception {
        try { getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION); } catch(Exception e){}
        InputStream is = getContentResolver().openInputStream(uri);
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192]; int n; while((n=is.read(buf))!=-1) baos.write(buf,0,n); is.close();
        return Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP);
    }
    private String safeName(String name){
        if(name==null) return "audio.mp3";
        if(name.contains("/")) name=name.substring(name.lastIndexOf("/")+1);
        return name.replace("'","").replace("\"","").replace("\n","").replace("\r","");
    }
    // Extrae pista de audio de un video y la guarda como .m4a en Download/Draxen/Samples
    private File extractAudioToSample(Uri videoUri, String baseName) throws Exception {
        File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "Draxen/Samples");
        if(!dir.exists()) dir.mkdirs();
        String outName = baseName.replaceAll("[^a-zA-Z0-9-_ ]","").trim();
        if(outName.isEmpty()) outName="sample";
        File out = new File(dir, outName + ".m4a");
        MediaExtractor ex = new MediaExtractor();
        ex.setDataSource(this, videoUri, null);
        int track=-1; MediaFormat fmt=null;
        for(int i=0;i<ex.getTrackCount();i++){ MediaFormat f=ex.getTrackFormat(i); String mime=f.getString(MediaFormat.KEY_MIME); if(mime!=null && mime.startsWith("audio/")){ track=i; fmt=f; break; } }
        if(track<0) throw new Exception("Este video no tiene audio");
        ex.selectTrack(track);
        MediaMuxer muxer = new MediaMuxer(out.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        int outTrack = muxer.addTrack(fmt);
        muxer.start();
        java.nio.ByteBuffer buffer = java.nio.ByteBuffer.allocate(1024*256);
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        while(true){
            int sz = ex.readSampleData(buffer, 0);
            if(sz<0) break;
            info.offset=0; info.size=sz; info.presentationTimeUs=ex.getSampleTime(); info.flags=ex.getSampleFlags();
            muxer.writeSampleData(outTrack, buffer, info);
            ex.advance();
        }
        muxer.stop(); muxer.release(); ex.release();
        return out;
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == NATIVE_PICK) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                try {
                    Uri uri = data.getData();
                    String b64 = readUriToBase64(uri);
                    String name = safeName(uri.getLastPathSegment());
                    sendToJs("window.draxenLoadBase64('"+name+"','"+b64+"')");
                } catch (Exception e) { sendToJs("alert('Error leyendo: "+e.getMessage().replace("'","")+"')"); }
            }
            return;
        }
        if (requestCode == PICK_VIDEO_EXTRACT) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                try {
                    Uri uri = data.getData();
                    String base = safeName(uri.getLastPathSegment());
                    File out = extractAudioToSample(uri, base);
                    // Leer el sample y mandarlo al JS para que elija: timeline o solo guardar
                    FileInputStream fis = new FileInputStream(out);
                    ByteArrayOutputStream baos = new ByteArrayOutputStream();
                    byte[] buf=new byte[8192]; int n; while((n=fis.read(buf))!=-1) baos.write(buf,0,n); fis.close();
                    String b64 = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP);
                    String js = "window.draxenOnAudioExtracted && window.draxenOnAudioExtracted('"+safeName(out.getName())+"','"+b64+"','"+out.getAbsolutePath().replace("'","")+"')";
                    sendToJs(js);
                } catch (Exception e) { sendToJs("alert('No se pudo extraer audio: "+e.getMessage().replace("'","")+"')"); }
            }
            return;
        }
        if (requestCode == FILE_CHOOSER_REQUEST) {
            Uri[] results = null;
            if (resultCode == RESULT_OK && data != null) {
                try{ if(data.getData()!=null) getContentResolver().takePersistableUriPermission(data.getData(), Intent.FLAG_GRANT_READ_URI_PERMISSION); }catch(Exception e){}
                if (data.getClipData() != null) {
                    int n = data.getClipData().getItemCount();
                    results = new Uri[n];
                    for (int i = 0; i < n; i++) results[i] = data.getClipData().getItemAt(i).getUri();
                } else if (data.getData() != null) {
                    results = new Uri[]{data.getData()};
                }
            }
            if (filePathCallback != null) { filePathCallback.onReceiveValue(results); filePathCallback = null; }
        }
    }

    @Override
    public void onBackPressed() {
        if (webView.canGoBack()) webView.goBack();
        else super.onBackPressed();
    }

    public class DraxenBridge {
        @JavascriptInterface
        public void pickSong() { pickNative(); }
        @JavascriptInterface
        public void pickVideoExtract() { pickVideoForExtract(); }

        @JavascriptInterface
        public String listSongs() {
            try {
                JSONArray arr = new JSONArray();
                String[] proj = {MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.ARTIST, MediaStore.Audio.Media.DURATION, MediaStore.Audio.Media.DATA, MediaStore.Audio.Media.ALBUM_ID};
                Cursor c = getContentResolver().query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, proj, MediaStore.Audio.Media.IS_MUSIC + "=1", null, MediaStore.Audio.Media.TITLE + " ASC");
                if(c!=null){
                    while(c.moveToNext()){
                        JSONObject o = new JSONObject();
                        long id = c.getLong(0);
                        o.put("id", id);
                        o.put("title", c.getString(1)==null?"Sin titulo":c.getString(1));
                        o.put("artist", c.getString(2)==null?"Artista desconocido":c.getString(2));
                        o.put("duration", c.getLong(3));
                        o.put("path", c.getString(4)==null?"":c.getString(4));
                        o.put("uri", "content://media/external/audio/media/"+id);
                        o.put("albumId", c.getLong(5));
                        arr.put(o);
                    }
                    c.close();
                }
                return arr.toString();
            } catch(Exception e){ return "[]"; }
        }
        @JavascriptInterface
        public String loadSongById(String idStr) {
            try {
                long id = Long.parseLong(idStr);
                Uri uri = Uri.withAppendedPath(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, String.valueOf(id));
                String b64 = readUriToBase64(uri);
                // Nombre
                String name="cancion.mp3";
                Cursor c = getContentResolver().query(uri, new String[]{MediaStore.Audio.Media.TITLE}, null, null, null);
                if(c!=null && c.moveToFirst()){ name = c.getString(0)+".mp3"; c.close(); }
                JSONObject o = new JSONObject();
                o.put("name", safeName(name));
                o.put("b64", b64);
                return o.toString();
            } catch(Exception e){ return "{\"error\":\""+e.getMessage().replace("\"","")+"\"}"; }
        }
        @JavascriptInterface
        public String listSamples() {
            try {
                File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "Draxen/Samples");
                JSONArray arr = new JSONArray();
                if(dir.exists()){
                    File[] files = dir.listFiles();
                    if(files!=null) for(File f: files){
                        JSONObject o=new JSONObject(); o.put("name", f.getName()); o.put("path", f.getAbsolutePath()); o.put("size", f.length()); arr.put(o);
                    }
                }
                return arr.toString();
            } catch(Exception e){ return "[]"; }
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
