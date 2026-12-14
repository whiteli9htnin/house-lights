package com.houselights.app;

import android.Manifest;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.webkit.GeolocationPermissions;
import android.webkit.WebChromeClient;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.util.ArrayDeque;
import android.app.DownloadManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.Environment;
import android.webkit.JavascriptInterface;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

public class MainActivity extends Activity {
    private WebView web;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(Color.parseColor("#06070a"));
        getWindow().setNavigationBarColor(Color.parseColor("#06070a"));
        web = new WebView(this);
        web.setBackgroundColor(Color.parseColor("#06070a"));
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(true);
        // The bundled page talks to the WLED controllers on the home network over plain HTTP.
        s.setAllowUniversalAccessFromFileURLs(true);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        s.setGeolocationEnabled(true);
        // "Use my location" for sunset times: ask Android for rough location the first time
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onGeolocationPermissionsShowPrompt(String origin, GeolocationPermissions.Callback cb) {
                if (checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED) { cb.invoke(origin, true, false); return; }
                geoCb = cb; geoOrigin = origin;
                requestPermissions(new String[]{Manifest.permission.ACCESS_COARSE_LOCATION}, 7);
            }
        });
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                if ("file".equals(u.getScheme())) return false;
                // Links such as "open full WLED settings" go to the phone's browser.
                startActivity(new Intent(Intent.ACTION_VIEW, u));
                return true;
            }
        });
        web.addJavascriptInterface(new Bridge(), "Android");
        setContentView(web);
        IntentFilter f = new IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(dlDone, f, Context.RECEIVER_EXPORTED); else registerReceiver(dlDone, f);
        if (state != null) web.restoreState(state);
        else web.loadUrl("file:///android_asset/index.html");
    }

    /* Self-update: the page checks GitHub Releases and calls Android.update(apkUrl).
       We download the APK with DownloadManager, then hand it to the system installer. */
    private long dlId = -1;
    private final BroadcastReceiver dlDone = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            if (i.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -2) != dlId) return;
            DownloadManager dm = (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
            Uri apk = dm.getUriForDownloadedFile(dlId);
            if (apk == null) { js("updateFailed()"); return; }
            Intent in = new Intent(Intent.ACTION_VIEW);
            in.setDataAndType(apk, "application/vnd.android.package-archive");
            in.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(in);
        }
    };
    private void js(String code) { runOnUiThread(() -> web.evaluateJavascript(code, null)); }

    private GeolocationPermissions.Callback geoCb; private String geoOrigin;
    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        if (code == 7 && geoCb != null) { geoCb.invoke(geoOrigin, res.length > 0 && res[0] == PackageManager.PERMISSION_GRANTED, false); geoCb = null; }
    }

    /* Finding lights: WLED controllers announce themselves as _wled._tcp. Each one found is resolved to its
       address (one at a time; Android allows only one resolve at once) and handed to the page. */
    private NsdManager nsd;
    private NsdManager.DiscoveryListener disc;
    private final ArrayDeque<NsdServiceInfo> queue = new ArrayDeque<>();
    private boolean resolving;
    private int nsdRun;
    private void startNsd() {
        if (nsd == null) nsd = (NsdManager) getSystemService(NSD_SERVICE);
        stopNsd();
        final int run = ++nsdRun;
        disc = new NsdManager.DiscoveryListener() {
            public void onDiscoveryStarted(String t) {}
            public void onDiscoveryStopped(String t) {}
            public void onStartDiscoveryFailed(String t, int e) {}
            public void onStopDiscoveryFailed(String t, int e) {}
            public void onServiceLost(NsdServiceInfo i) {}
            public void onServiceFound(NsdServiceInfo i) { synchronized (queue) { queue.add(i); } resolveNext(); }
        };
        try { nsd.discoverServices("_wled._tcp", NsdManager.PROTOCOL_DNS_SD, disc); } catch (Exception e) { disc = null; return; }
        web.postDelayed(() -> { if (run == nsdRun) stopNsd(); }, 25000);
    }
    private void stopNsd() {
        if (disc != null) { try { nsd.stopServiceDiscovery(disc); } catch (Exception ignored) {} disc = null; }
    }
    private void resolveNext() {
        NsdServiceInfo next;
        synchronized (queue) { if (resolving || queue.isEmpty()) return; resolving = true; next = queue.poll(); }
        try {
            nsd.resolveService(next, new NsdManager.ResolveListener() {
                public void onResolveFailed(NsdServiceInfo i, int e) { done(); }
                public void onServiceResolved(NsdServiceInfo i) {
                    InetAddress h = i.getHost();
                    if (h instanceof Inet4Address) js("window.foundLight&&foundLight('" + h.getHostAddress() + "')");
                    done();
                }
                void done() { synchronized (queue) { resolving = false; } resolveNext(); }
            });
        } catch (Exception e) { synchronized (queue) { resolving = false; } }
    }

    class Bridge {
        @JavascriptInterface public void discover() { runOnUiThread(MainActivity.this::startNsd); }
        // this phone's address on the Wi-Fi, so the page knows which addresses to check
        @JavascriptInterface public String wifiIp() {
            try {
                ConnectivityManager cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
                LinkProperties lp = cm.getLinkProperties(cm.getActiveNetwork());
                for (LinkAddress a : lp.getLinkAddresses())
                    if (a.getAddress() instanceof Inet4Address && !a.getAddress().isLoopbackAddress()) return a.getAddress().getHostAddress();
            } catch (Exception ignored) {}
            return "";
        }
        @JavascriptInterface public String version() {
            try { return getPackageManager().getPackageInfo(getPackageName(), 0).versionName; } catch (Exception e) { return "0"; }
        }
        @JavascriptInterface public void update(String url) {
            if (!url.startsWith("https://github.com/") && !url.startsWith("https://objects.githubusercontent.com/")) return;
            DownloadManager dm = (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
            DownloadManager.Request r = new DownloadManager.Request(Uri.parse(url));
            r.setTitle("House Lights update");
            r.setMimeType("application/vnd.android.package-archive");
            r.setDestinationInExternalFilesDir(MainActivity.this, Environment.DIRECTORY_DOWNLOADS, "HouseLights-" + System.currentTimeMillis() + ".apk");
            r.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE);
            dlId = dm.enqueue(r);
        }
    }

    @Override
    protected void onDestroy() {
        try { unregisterReceiver(dlDone); } catch (Exception ignored) {}
        stopNsd();
        super.onDestroy();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        web.saveState(out);
    }

    @Override
    protected void onResume() {
        super.onResume();
        // refresh status when coming back to the app
        web.evaluateJavascript("typeof refreshStates==='function'&&refreshStates()", null);
    }

    @Override
    public void onBackPressed() {
        if (web.canGoBack()) web.goBack(); else super.onBackPressed();
    }
}
