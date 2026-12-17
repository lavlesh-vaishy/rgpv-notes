package com.lavlesh.rgpvnotes;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Insets;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.Base64;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.webkit.GeolocationPermissions;
import android.webkit.PermissionRequest;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.URLUtil;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.Toast;
import android.window.OnBackInvokedDispatcher;

import androidx.core.content.FileProvider;
import androidx.webkit.JavaScriptReplyProxy;
import androidx.webkit.WebMessageCompat;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.util.Collections;
import java.util.regex.Pattern;

/**
 * RGPV Notes: a WebView shell for https://lavlesh-vaishy.github.io/rgpv-notes/
 * Security: only that site opens inside the app; everything else (other sites, PDFs, mailto, tel,
 * WhatsApp) opens in an external app. No file/content access, no JavaScript interface; generated
 * PDF notes reach the app only through an origin-restricted WebMessageListener (main frame only).
 */
public class MainActivity extends Activity {
  static final String HOST = "lavlesh-vaishy.github.io";
  static final String ORIGIN = "https://" + HOST;
  static final String PATH = "/rgpv-notes";
  static final String HOME = ORIGIN + PATH + "/";
  static final Pattern BLOB = Pattern.compile("^blob:https://lavlesh-vaishy\\.github\\.io/[0-9A-Fa-f-]{8,64}$");
  static final String PDF_PREFIX = "data:application/pdf;base64,";
  static final int MAX_PDF_CHARS = 60 * 1024 * 1024;
  static final int REQ_STORAGE = 21;

  FrameLayout root;
  WebView web;
  byte[] pendingPdf;
  String pendingName;

  @Override protected void onCreate(Bundle b) {
    super.onCreate(b);
    WebView.setWebContentsDebuggingEnabled(false);
    root = new FrameLayout(this);
    root.setBackgroundColor(Color.rgb(0x3B, 0x2F, 0xC9));
    setContentView(root);
    // Edge-to-edge (Android 15+): keep the page clear of status/navigation bars, cutout and keyboard.
    if (Build.VERSION.SDK_INT >= 30) {
      root.setOnApplyWindowInsetsListener((v, ins) -> {
        Insets i = ins.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.ime() | WindowInsets.Type.displayCutout());
        v.setPadding(i.left, i.top, i.right, i.bottom);
        return WindowInsets.CONSUMED;
      });
    }
    if (Build.VERSION.SDK_INT >= 33) {
      getOnBackInvokedDispatcher().registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::handleBack);
    }
    createWebView();
    if (b != null && web.restoreState(b) != null) return;
    web.loadUrl(HOME);
  }

  void createWebView() {
    web = new WebView(this);
    root.addView(web, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    WebSettings s = web.getSettings();
    s.setJavaScriptEnabled(true);
    s.setDomStorageEnabled(true);          // site keeps bookmarks/settings in localStorage
    s.setAllowFileAccess(false);
    s.setAllowContentAccess(false);
    s.setAllowFileAccessFromFileURLs(false);
    s.setAllowUniversalAccessFromFileURLs(false);
    s.setGeolocationEnabled(false);
    s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
    s.setJavaScriptCanOpenWindowsAutomatically(false);
    s.setSupportMultipleWindows(false);    // target=_blank goes through shouldOverrideUrlLoading
    s.setMediaPlaybackRequiresUserGesture(true);
    if (Build.VERSION.SDK_INT >= 26) s.setSafeBrowsingEnabled(true);
    s.setUserAgentString(s.getUserAgentString() + " RGPVNotesApp/1.0");

    web.setWebViewClient(new WebViewClient() {
      @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
        if (!r.isForMainFrame()) return false;
        Uri u = r.getUrl();
        if (isInApp(u)) return false;
        openExternal(u);
        return true;
      }
      @Override public void onReceivedError(WebView v, WebResourceRequest r, WebResourceError e) {
        if (r.isForMainFrame()) showOffline();
      }
      @Override public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail d) {
        // Recover instead of crashing the whole app.
        root.removeView(web); web.destroy(); web = null;
        createWebView(); web.loadUrl(HOME);
        return true;
      }
    });
    web.setWebChromeClient(new WebChromeClient() {
      @Override public void onPermissionRequest(PermissionRequest req) { req.deny(); }
      @Override public void onGeolocationPermissionsShowPrompt(String origin, GeolocationPermissions.Callback cb) { cb.invoke(origin, false, false); }
    });

    // Generated PDFs (html2pdf -> blob:) are read in the page and posted to this origin-restricted listener.
    final boolean canSave = WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER);
    if (canSave) {
      WebViewCompat.addWebMessageListener(web, "RGPVNotesSave", Collections.singleton(ORIGIN),
          (WebView view, WebMessageCompat msg, Uri origin, boolean isMainFrame, JavaScriptReplyProxy reply) -> {
            if (!isMainFrame || origin == null || !ORIGIN.equals(origin.getScheme() + "://" + origin.getHost())) return;
            String cur = view.getUrl();
            if (cur == null || !isInApp(Uri.parse(cur))) return;
            String data = msg.getData();
            if (data == null || data.length() > MAX_PDF_CHARS) return;
            int bar = data.indexOf('|');
            if (bar < 1 || bar > 120) return;
            String name = safeName(data.substring(0, bar));
            String url = data.substring(bar + 1);
            if (!url.startsWith(PDF_PREFIX)) { toast("Sirf PDF save ho sakti hai"); return; }
            final byte[] bytes;
            try { bytes = Base64.decode(url.substring(PDF_PREFIX.length()), Base64.DEFAULT); } catch (Exception e) { toast("Download failed"); return; }
            savePdf(bytes, name);
          });
    }
    web.setDownloadListener((url, ua, cd, mime, len) -> {
      if (url == null) return;
      if (url.startsWith("blob:")) {
        if (!canSave) { toast("PDF save ke liye Android System WebView update karein"); return; }
        if (!BLOB.matcher(url).matches()) return;   // only our own page's blobs; never interpolate anything else
        String name = (cd != null && cd.contains("filename")) ? URLUtil.guessFileName(url, cd, "application/pdf") : "";
        String js = "(async()=>{try{const b=await (await fetch('" + url + "')).blob();const r=new FileReader();"
            + "r.onload=()=>RGPVNotesSave.postMessage(" + quote(name) + "+'|'+r.result);r.readAsDataURL(b)}catch(e){}})()";
        web.evaluateJavascript(js, null);
      } else if (url.startsWith("https://")) {
        openExternal(Uri.parse(url));
      }
    });
  }

  static boolean isInApp(Uri u) {
    if (u == null || !"https".equalsIgnoreCase(u.getScheme()) || !HOST.equalsIgnoreCase(u.getHost())) return false;
    if (u.getPort() != -1 && u.getPort() != 443) return false;
    String p = u.getPath() == null ? "" : u.getPath();
    if (!(p.equals(PATH) || p.startsWith(PATH + "/"))) return false;
    return !p.toLowerCase().endsWith(".pdf");      // question-paper PDFs open in the phone's PDF viewer/browser
  }

  void openExternal(Uri u) {
    String sc = u.getScheme() == null ? "" : u.getScheme().toLowerCase();
    Intent i;
    switch (sc) {
      case "https": case "http": case "mailto": case "tel": case "whatsapp": case "sms": case "upi":
        i = new Intent(Intent.ACTION_VIEW, u); break;
      case "intent":
        try {
          i = Intent.parseUri(u.toString(), Intent.URI_INTENT_SCHEME);
          i.setComponent(null); i.setSelector(null); i.setPackage(null);
          i.addCategory(Intent.CATEGORY_BROWSABLE);
          i.setFlags(i.getFlags() & ~(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
              | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION));
        } catch (Exception e) { return; }
        break;
      default: return;   // javascript:, file:, content:, data: etc. are ignored
    }
    i.addCategory(Intent.CATEGORY_BROWSABLE);
    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    try { startActivity(i); } catch (ActivityNotFoundException e) { toast("Is link ko kholne ke liye koi app nahi mila"); }
  }

  void savePdf(byte[] bytes, String name) {
    if (Build.VERSION.SDK_INT < 29 && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
      pendingPdf = bytes; pendingName = name;
      requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, REQ_STORAGE);
      return;
    }
    new Thread(() -> {
      try {
        Uri uri;
        if (Build.VERSION.SDK_INT >= 29) {
          ContentResolver cr = getContentResolver();
          ContentValues v = new ContentValues();
          v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
          v.put(MediaStore.MediaColumns.MIME_TYPE, "application/pdf");
          v.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
          v.put(MediaStore.MediaColumns.IS_PENDING, 1);
          uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
          if (uri == null) throw new Exception("insert");
          try (OutputStream o = cr.openOutputStream(uri)) { o.write(bytes); }
          v.clear(); v.put(MediaStore.MediaColumns.IS_PENDING, 0);
          cr.update(uri, v, null, null);
        } else {
          File dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
          if (!dir.exists()) dir.mkdirs();
          File f = new File(dir, name);
          try (FileOutputStream o = new FileOutputStream(f)) { o.write(bytes); }
          MediaScannerConnection.scanFile(this, new String[]{f.getAbsolutePath()}, new String[]{"application/pdf"}, null);
          uri = FileProvider.getUriForFile(this, "com.lavlesh.rgpvnotes.files", f);
        }
        final Uri fu = uri;
        runOnUiThread(() -> {
          toast("PDF Downloads mein save ho gayi ✅");
          Intent i = new Intent(Intent.ACTION_VIEW);
          i.setDataAndType(fu, "application/pdf");
          i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
          try { startActivity(i); } catch (Exception ignored) { }
        });
      } catch (Exception e) {
        runOnUiThread(() -> toast("PDF save nahi ho payi"));
      }
    }).start();
  }

  static String safeName(String n) {
    n = n == null ? "" : n.replaceAll("[^A-Za-z0-9._-]+", "_");
    if (n.length() > 80) n = n.substring(0, 80);
    if (n.isEmpty() || n.equals(".pdf") || n.startsWith(".")) n = "RGPV-Notes-" + System.currentTimeMillis() + ".pdf";
    if (!n.toLowerCase().endsWith(".pdf")) n = n + ".pdf";
    return n;
  }

  static String quote(String s) {   // JS string literal from a value already limited to [A-Za-z0-9._-]
    return "'" + (s == null ? "" : s.replaceAll("[^A-Za-z0-9._-]", "")) + "'";
  }

  void showOffline() {
    String html = "<html><head><meta name=viewport content='width=device-width,initial-scale=1'></head>"
        + "<body style='font-family:sans-serif;text-align:center;padding:48px 20px;color:#222;background:#f5f6fb'>"
        + "<div style='font-size:48px'>📶</div><h2>Internet nahi hai</h2><p>Internet on karke dobara try karein.</p>"
        + "<p><a href='" + HOME + "' style='display:inline-block;background:#3b2fc9;color:#fff;padding:12px 22px;border-radius:10px;text-decoration:none'>Dobara try karein</a></p></body></html>";
    web.loadDataWithBaseURL(null, html, "text/html", "utf-8", null);
  }

  void toast(String m) { Toast.makeText(this, m, Toast.LENGTH_SHORT).show(); }

  void handleBack() {
    if (web != null && web.canGoBack()) web.goBack(); else finish();
  }

  @SuppressWarnings("deprecation")
  @Override public void onBackPressed() { handleBack(); }

  @Override public void onRequestPermissionsResult(int req, String[] perms, int[] res) {
    if (req == REQ_STORAGE) {
      byte[] b = pendingPdf; String n = pendingName; pendingPdf = null; pendingName = null;
      if (res.length > 0 && res[0] == PackageManager.PERMISSION_GRANTED && b != null) savePdf(b, n);
      else toast("Storage permission ke bina PDF save nahi ho sakti");
    }
  }

  @Override protected void onSaveInstanceState(Bundle b) { super.onSaveInstanceState(b); if (web != null) web.saveState(b); }

  @Override protected void onDestroy() {
    if (web != null) { root.removeView(web); web.destroy(); web = null; }
    super.onDestroy();
  }
}
