package io.vidstudio.app;

import android.Manifest;
import android.app.Activity;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.Base64;
import android.view.WindowManager;
import android.webkit.*;
import android.widget.Toast;
import androidx.core.content.FileProvider;
import androidx.webkit.WebViewAssetLoader;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayInputStream;
import java.io.FilterInputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;

public class MainActivity extends Activity {
    private WebView web;
    private ValueCallback<Uri[]> chooser;
    private PermissionRequest pendingPerm;
    private OutputStream dl;
    private OutputStream shareOut;
    private File shareFile;
    private String dlName;
    private File dlTemp;
    private static final int REQ_FILE = 11, REQ_MIC = 12, REQ_MEDIA = 13;
    private String pendingKind = "";

    /** Bridge: the page hands finished files here in small base64 pieces. */
    class Bridge {
        @JavascriptInterface public void begin(String name) {
            try { end(false); dlName = name; dlTemp = File.createTempFile("dl", ".tmp", getCacheDir()); dl = new FileOutputStream(dlTemp); }
            catch (Exception e) { dl = null; }
        }
        @JavascriptInterface public void chunk(String b64) {
            try { if (dl != null) dl.write(Base64.decode(b64, Base64.DEFAULT)); } catch (Exception e) { dl = null; }
        }
        @JavascriptInterface public void finish() { end(true); }
        @JavascriptInterface public void shareBegin(String name) {
            try {
                File d = new File(getCacheDir(), "share"); d.mkdirs();
                File[] old = d.listFiles(); if (old != null) for (File o : old) o.delete();
                shareFile = new File(d, name.replaceAll("[^A-Za-z0-9._-]", "_"));
                shareOut = new FileOutputStream(shareFile);
            } catch (Exception e) { shareOut = null; }
        }
        @JavascriptInterface public void shareChunk(String b64) {
            try { if (shareOut != null) shareOut.write(Base64.decode(b64, Base64.DEFAULT)); } catch (Exception e) { shareOut = null; }
        }
        @JavascriptInterface public void shareEnd(final String mime, final String pkg) {
            try { if (shareOut != null) shareOut.close(); } catch (Exception ignored) {}
            final boolean ok = shareOut != null; shareOut = null; final File f = shareFile;
            runOnUiThread(() -> {
                if (!ok || f == null) { Toast.makeText(MainActivity.this, "Paylaşılamadı", Toast.LENGTH_LONG).show(); return; }
                try {
                    Uri u = FileProvider.getUriForFile(MainActivity.this, "io.vidstudio.app.files", f);
                    Intent i = new Intent(Intent.ACTION_SEND);
                    i.setType(mime); i.putExtra(Intent.EXTRA_STREAM, u);
                    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    if (pkg != null && !pkg.isEmpty()) { i.setPackage(pkg); startActivity(i); }
                    else startActivity(Intent.createChooser(i, f.getName()));
                } catch (android.content.ActivityNotFoundException e) {
                    Toast.makeText(MainActivity.this, "Uygulama yüklü değil", Toast.LENGTH_LONG).show();
                } catch (Exception e) {
                    Toast.makeText(MainActivity.this, "Paylaşılamadı", Toast.LENGTH_LONG).show();
                }
            });
        }
        @JavascriptInterface public void fail() { end(false); }
    }


    /** Bridge: lists the videos / music on the phone (after the user allowed it). */
    class MediaBridge {
        @JavascriptInterface public void fullscreen(final boolean on, final boolean landscape) {
            runOnUiThread(() -> {
                setRequestedOrientation(on && landscape ? android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE : android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
                android.view.View d = getWindow().getDecorView();
                d.setSystemUiVisibility(on ? (android.view.View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | android.view.View.SYSTEM_UI_FLAG_FULLSCREEN | android.view.View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | android.view.View.SYSTEM_UI_FLAG_LAYOUT_STABLE | android.view.View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | android.view.View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION) : android.view.View.SYSTEM_UI_FLAG_VISIBLE);
            });
        }
        @JavascriptInterface public void request(final String kind) {
            runOnUiThread(() -> {
                String perm = permFor(kind);
                if (checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED) { ready(kind, true); return; }
                pendingKind = kind;
                requestPermissions(new String[]{perm}, REQ_MEDIA);
            });
        }
        @JavascriptInterface public String list(String kind) {
            JSONArray out = new JSONArray();
            boolean audio = "audio".equals(kind);
            Uri base = audio ? MediaStore.Audio.Media.EXTERNAL_CONTENT_URI : MediaStore.Video.Media.EXTERNAL_CONTENT_URI;
            String[] cols = {MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.MIME_TYPE, MediaStore.MediaColumns.SIZE, audio ? MediaStore.Audio.Media.DURATION : MediaStore.Video.Media.DURATION};
            try (Cursor c = getContentResolver().query(base, cols, null, null, MediaStore.MediaColumns.DATE_ADDED + " DESC")) {
                while (c != null && c.moveToNext() && out.length() < 5000) {
                    JSONObject o = new JSONObject();
                    o.put("id", c.getLong(0)); o.put("name", c.getString(1)); o.put("mime", c.getString(2));
                    o.put("size", c.getLong(3)); o.put("dur", c.getLong(4));
                    out.put(o);
                }
            } catch (Exception ignored) {}
            return out.toString();
        }
    }

    private static String permFor(String kind) {
        if (Build.VERSION.SDK_INT >= 33) return "audio".equals(kind) ? Manifest.permission.READ_MEDIA_AUDIO : Manifest.permission.READ_MEDIA_VIDEO;
        return Manifest.permission.READ_EXTERNAL_STORAGE;
    }

    private void ready(String kind, boolean ok) {
        web.evaluateJavascript("window.__mediaReady&&window.__mediaReady('" + kind + "'," + ok + ")", null);
    }

    /** Stream of a phone media file for the page, with Range support (needed for seeking). */
    private WebResourceResponse media(WebResourceRequest r) {
        try {
            String[] seg = r.getUrl().getPath().split("/");
            boolean audio = "audio".equals(seg[2]);
            Uri u = ContentUris.withAppendedId(audio ? MediaStore.Audio.Media.EXTERNAL_CONTENT_URI : MediaStore.Video.Media.EXTERNAL_CONTENT_URI, Long.parseLong(seg[3]));
            AssetFileDescriptor fd = getContentResolver().openAssetFileDescriptor(u, "r");
            long total = fd.getLength();
            String mime = getContentResolver().getType(u);
            if (mime == null) mime = "application/octet-stream";
            String range = null;
            for (Map.Entry<String, String> e : r.getRequestHeaders().entrySet()) if ("Range".equalsIgnoreCase(e.getKey())) range = e.getValue();
            long start = 0, end = total - 1; boolean partial = false;
            if (range != null && range.startsWith("bytes=") && total > 0) {
                String[] p = range.substring(6).split("-", 2);
                if (!p[0].isEmpty()) { start = Long.parseLong(p[0]); if (p.length > 1 && !p[1].isEmpty()) end = Long.parseLong(p[1]); }
                else if (p.length > 1 && !p[1].isEmpty()) start = Math.max(0, total - Long.parseLong(p[1]));
                end = Math.min(end, total - 1); partial = true;
            }
            InputStream in = fd.createInputStream();
            long skipped = 0;
            while (skipped < start) { long n = in.skip(start - skipped); if (n <= 0) break; skipped += n; }
            Map<String, String> h = new HashMap<>();
            h.put("Accept-Ranges", "bytes");
            InputStream body = in;
            if (total > 0) {
                final long len = end - start + 1;
                h.put("Content-Length", String.valueOf(len));
                if (partial) h.put("Content-Range", "bytes " + start + "-" + end + "/" + total);
                body = new FilterInputStream(in) {
                    long left = len;
                    @Override public int read() throws java.io.IOException { if (left <= 0) return -1; int b = super.read(); if (b >= 0) left--; return b; }
                    @Override public int read(byte[] buf, int off, int n) throws java.io.IOException { if (left <= 0) return -1; int k = super.read(buf, off, (int) Math.min(n, left)); if (k > 0) left -= k; return k; }
                };
            }
            return new WebResourceResponse(mime, null, partial ? 206 : 200, partial ? "Partial Content" : "OK", h, body);
        } catch (Exception e) {
            return new WebResourceResponse("text/plain", "utf-8", 404, "Not Found", new HashMap<String, String>(), new ByteArrayInputStream(new byte[0]));
        }
    }

    private void end(boolean save) {
        try { if (dl != null) dl.close(); } catch (Exception ignored) {}
        boolean had = dl != null; dl = null;
        if (save && had && dlTemp != null) {
            final String name = dlName; final File tmp = dlTemp;
            new Thread(() -> {
                String where = store(name, tmp);
                runOnUiThread(() -> Toast.makeText(this, where != null ? ("✓ Downloads/" + name) : "Kaydedilemedi", Toast.LENGTH_LONG).show());
                tmp.delete();
            }).start();
        } else if (dlTemp != null) dlTemp.delete();
    }

    private String store(String name, File src) {
        try {
            String ext = name.contains(".") ? name.substring(name.lastIndexOf('.') + 1).toLowerCase() : "";
            String mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
            if (mime == null) mime = "application/octet-stream";
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues v = new ContentValues();
                v.put(MediaStore.Downloads.DISPLAY_NAME, name);
                v.put(MediaStore.Downloads.MIME_TYPE, mime);
                v.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                Uri u = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                try (OutputStream o = getContentResolver().openOutputStream(u); java.io.InputStream i = new java.io.FileInputStream(src)) { copy(i, o); }
            } else {
                File d = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS); d.mkdirs();
                try (OutputStream o = new FileOutputStream(new File(d, name)); java.io.InputStream i = new java.io.FileInputStream(src)) { copy(i, o); }
            }
            return name;
        } catch (Exception e) { return null; }
    }
    private static void copy(java.io.InputStream i, OutputStream o) throws java.io.IOException { byte[] b = new byte[65536]; int n; while ((n = i.read(b)) > 0) o.write(b, 0, n); }

    /** Replaces "download a blob" in the page with a call to the bridge. */
    private static final String HOOK =
        "(function(){if(window.__hook)return;window.__hook=1;" +
        "const old=HTMLAnchorElement.prototype.click;" +
        "HTMLAnchorElement.prototype.click=function(){const a=this;if(a.download&&a.href.startsWith('blob:')){(async()=>{try{" +
        "const b=await (await fetch(a.href)).blob();AndroidDL.begin(a.download);const S=3*1024*1024;" +
        "for(let o=0;o<b.size;o+=S){const u=new Uint8Array(await b.slice(o,o+S).arrayBuffer());let s='';for(let i=0;i<u.length;i+=32768)s+=String.fromCharCode.apply(null,u.subarray(i,i+32768));AndroidDL.chunk(btoa(s))}" +
        "AndroidDL.finish()}catch(e){AndroidDL.fail()}})();return}return old.call(a)};})();";

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        web = new WebView(this);
        web.setBackgroundColor(0xFFF4F0FF);
        setContentView(web);
        final WebViewAssetLoader loader = new WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", new WebViewAssetLoader.AssetsPathHandler(this)).build();
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true); s.setDomStorageEnabled(true); s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(false); s.setAllowContentAccess(true);
        web.addJavascriptInterface(new Bridge(), "AndroidDL");
        web.addJavascriptInterface(new MediaBridge(), "AndroidMedia");
        web.setWebViewClient(new WebViewClient() {
            @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                if ("appassets.androidplatform.net".equals(u.getHost()) && u.getPath() != null && u.getPath().startsWith("/media/")) return media(r);
                return loader.shouldInterceptRequest(u);
            }
            @Override public void onPageStarted(WebView v, String url, android.graphics.Bitmap f) { v.evaluateJavascript(HOOK, null); }
            @Override public void onPageFinished(WebView v, String url) { v.evaluateJavascript(HOOK, null); }
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                if ("appassets.androidplatform.net".equals(u.getHost())) return false;
                try { startActivity(new Intent(Intent.ACTION_VIEW, u)); } catch (Exception ignored) {}
                return true;
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams p) {
                if (chooser != null) chooser.onReceiveValue(null);
                chooser = cb;
                try {
                    Intent i = new Intent(Intent.ACTION_GET_CONTENT);
                    i.addCategory(Intent.CATEGORY_OPENABLE);
                    i.setType("*/*");
                    List<String> mimes = new ArrayList<>();
                    for (String t : p.getAcceptTypes()) for (String x : t.split(",")) if (x.contains("/")) mimes.add(x.trim());
                    if (!mimes.isEmpty()) i.putExtra(Intent.EXTRA_MIME_TYPES, mimes.toArray(new String[0]));
                    i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, p.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE);
                    startActivityForResult(i, REQ_FILE);
                } catch (Exception e) { chooser = null; return false; }
                return true;
            }
            @Override public void onPermissionRequest(PermissionRequest req) {
                if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) { req.grant(req.getResources()); return; }
                pendingPerm = req; requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC);
            }
        });
        web.loadUrl("https://appassets.androidplatform.net/assets/index.html");
    }

    @Override public void onRequestPermissionsResult(int c, String[] p, int[] g) {
        if (c == REQ_MEDIA) { ready(pendingKind, g.length > 0 && g[0] == PackageManager.PERMISSION_GRANTED); return; }
        if (c == REQ_MIC && pendingPerm != null) {
            if (g.length > 0 && g[0] == PackageManager.PERMISSION_GRANTED) pendingPerm.grant(pendingPerm.getResources()); else pendingPerm.deny();
            pendingPerm = null;
        }
    }

    @Override protected void onActivityResult(int c, int r, Intent d) {
        if (c == REQ_FILE && chooser != null) { chooser.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(r, d)); chooser = null; }
    }

    /** Back button: go to the app's home screen first, leave the app only from there. */
    @Override public void onBackPressed() {
        web.evaluateJavascript("(function(){const fs=document.querySelector('#pstage.full');if(fs){document.getElementById('pfsx').click();return 'ok'}const h=document.getElementById('home');if(h&&!h.hidden)return 'exit';const o=[...document.querySelectorAll('[data-back]')].filter(b=>b.offsetParent&&!b.disabled);if(o.length){o[o.length-1].click();return 'ok'}const b=document.getElementById('gohome');if(b&&b.offsetParent){b.click();return 'ok'}return 'exit'})()", v -> {
            if (v != null && v.contains("exit")) finish();
        });
    }
}
