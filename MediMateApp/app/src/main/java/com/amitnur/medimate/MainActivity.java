package com.amitnur.medimate;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.net.wifi.WifiNetworkSpecifier;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

public class MainActivity extends Activity {

    // ---- Must match the firmware (AP_SSID / AP_PASSWORD / AP_IP) ----
    static final String HOTSPOT_SSID = "Medi Mate";
    static final String HOTSPOT_PASS = "amit nur";
    static final String HOTSPOT_URL  = "http://192.168.1.1";
    // ------------------------------------------------------------------

    static final int BLUE = 0xFF004BB3;
    static final int TEAL = 0xFF00BFA5;

    WebView web;
    LinearLayout panel;
    TextView msg;
    ProgressBar spin;
    Button bFind, bWifi, bManual;

    SharedPreferences sp;
    ConnectivityManager cm;
    ConnectivityManager.NetworkCallback hotspotCb;
    final Handler ui = new Handler(Looper.getMainLooper());
    final ExecutorService pool = Executors.newFixedThreadPool(48);
    volatile boolean busy = false;
    String base = null;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        sp = getSharedPreferences("medimate", MODE_PRIVATE);
        cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
        getWindow().setStatusBarColor(BLUE);
        getWindow().setNavigationBarColor(BLUE);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(BLUE);

        web = new WebView(this);
        web.setVisibility(View.GONE);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        CookieManager.getInstance().setAcceptCookie(true);
        web.setWebChromeClient(new WebChromeClient());
        web.setWebViewClient(new WebViewClient() {
            @Override
            public void onReceivedError(WebView v, WebResourceRequest r, WebResourceError e) {
                if (r.isForMainFrame()) {
                    showPanel("Lost connection to Medi Mate.", false);
                }
            }
        });
        root.addView(web, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setGravity(Gravity.CENTER);
        panel.setBackgroundColor(BLUE);
        int pad = dp(28);
        panel.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText("Medi Mate");
        title.setTextColor(Color.WHITE);
        title.setTextSize(32);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setGravity(Gravity.CENTER);
        panel.addView(title);

        msg = new TextView(this);
        msg.setTextColor(Color.WHITE);
        msg.setTextSize(16);
        msg.setGravity(Gravity.CENTER);
        msg.setPadding(0, dp(16), 0, dp(16));
        panel.addView(msg);

        spin = new ProgressBar(this);
        panel.addView(spin);

        bFind = mkButton("Find Medi Mate again");
        bWifi = mkButton("Connect to Medi Mate Wi-Fi");
        bManual = mkButton("Enter address manually");
        bFind.setOnClickListener(v -> startSearch());
        bWifi.setOnClickListener(v -> connectHotspot());
        bManual.setOnClickListener(v -> askManual());
        panel.addView(bFind);
        panel.addView(bWifi);
        panel.addView(bManual);

        root.addView(panel, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(root);

        startSearch();
    }

    int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    Button mkButton(String t) {
        Button b = new Button(this);
        b.setText(t);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        b.setTextSize(16);
        GradientDrawable g = new GradientDrawable();
        g.setColor(TEAL);
        g.setCornerRadius(dp(14));
        b.setBackground(g);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(52));
        lp.topMargin = dp(12);
        b.setLayoutParams(lp);
        return b;
    }

    // ---------------------------------------------------------------- UI helpers

    void showPanel(final String text, final boolean searching) {
        ui.post(() -> {
            web.setVisibility(View.GONE);
            panel.setVisibility(View.VISIBLE);
            msg.setText(text);
            spin.setVisibility(searching ? View.VISIBLE : View.GONE);
            int v = searching ? View.GONE : View.VISIBLE;
            bFind.setVisibility(v);
            bWifi.setVisibility(v);
            bManual.setVisibility(v);
        });
    }

    void setMsg(final String text) {
        ui.post(() -> msg.setText(text));
    }

    void openDevice(String url) {
        base = url;
        sp.edit().putString("base", url).apply();
        panel.setVisibility(View.GONE);
        web.setVisibility(View.VISIBLE);
        web.loadUrl(url);
    }

    // ---------------------------------------------------------------- search

    void startSearch() {
        if (busy) return;
        busy = true;
        showPanel("Looking for your Medi Mate...", true);
        new Thread(() -> {
            String url = null;
            try {
                url = findDevice();
            } catch (Exception ignored) {
            }
            busy = false;
            if (url != null) {
                final String u = url;
                ui.post(() -> openDevice(u));
            } else {
                showPanel("Medi Mate was not found.\n\n"
                        + "1. Make sure Medi Mate is powered on.\n"
                        + "2. Turn on Wi-Fi on this phone.\n"
                        + "3. Tap \"Connect to Medi Mate Wi-Fi\" below.", false);
            }
        }).start();
    }

    String findDevice() {
        List<Network> wifis = wifiNetworks();
        if (wifis.isEmpty()) return null;
        String saved = sp.getString("base", null);

        // 1) Quick checks: last used address, then the Medi Mate hotspot address
        setMsg("Checking known addresses...");
        for (Network n : wifis) {
            cm.bindProcessToNetwork(n);
            if (saved != null && isMedi(saved)) return saved;
            if (isMedi(HOTSPOT_URL)) return HOTSPOT_URL;
        }

        // 2) mDNS / NSD discovery (finds the device on the home router, no IP needed)
        setMsg("Searching your Wi-Fi network...");
        String found = nsdFind();
        if (found != null) {
            for (Network n : wifis) {
                cm.bindProcessToNetwork(n);
                if (isMedi(found)) return found;
            }
        }

        // 3) Scan the local network
        setMsg("Scanning your Wi-Fi network...");
        for (Network n : wifis) {
            cm.bindProcessToNetwork(n);
            String s = scan(n);
            if (s != null) return s;
        }

        cm.bindProcessToNetwork(null);
        return null;
    }

    List<Network> wifiNetworks() {
        List<Network> r = new ArrayList<>();
        for (Network n : cm.getAllNetworks()) {
            NetworkCapabilities c = cm.getNetworkCapabilities(n);
            if (c != null && c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) r.add(n);
        }
        return r;
    }

    boolean isMedi(String b) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(b + "/setupState").openConnection();
            c.setConnectTimeout(1200);
            c.setReadTimeout(1500);
            c.setUseCaches(false);
            if (c.getResponseCode() != 200) return false;
            BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream()));
            char[] buf = new char[400];
            int n = r.read(buf);
            if (n <= 0) return false;
            String t = new String(buf, 0, n);
            return t.contains("\"stage\"") && t.contains("\"pw\"");
        } catch (Exception e) {
            return false;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    String nsdFind() {
        final NsdManager nsd = (NsdManager) getSystemService(NSD_SERVICE);
        if (nsd == null) return null;
        final String[] found = new String[1];
        final CountDownLatch latch = new CountDownLatch(1);
        NsdManager.DiscoveryListener dl = new NsdManager.DiscoveryListener() {
            @Override public void onStartDiscoveryFailed(String t, int e) { latch.countDown(); }
            @Override public void onStopDiscoveryFailed(String t, int e) { }
            @Override public void onDiscoveryStarted(String t) { }
            @Override public void onDiscoveryStopped(String t) { }
            @Override public void onServiceLost(NsdServiceInfo i) { }
            @Override public void onServiceFound(NsdServiceInfo i) {
                nsd.resolveService(i, new NsdManager.ResolveListener() {
                    @Override public void onResolveFailed(NsdServiceInfo r, int e) { }
                    @Override public void onServiceResolved(NsdServiceInfo r) {
                        InetAddress h = r.getHost();
                        if (h instanceof Inet4Address) {
                            found[0] = "http://" + h.getHostAddress() + ":" + r.getPort();
                            latch.countDown();
                        }
                    }
                });
            }
        };
        try {
            nsd.discoverServices("_medimate._tcp.", NsdManager.PROTOCOL_DNS_SD, dl);
            latch.await(4, TimeUnit.SECONDS);
        } catch (Exception ignored) {
        }
        try { nsd.stopServiceDiscovery(dl); } catch (Exception ignored) { }
        String u = found[0];
        if (u != null && u.endsWith(":80")) u = u.substring(0, u.length() - 3);
        return u;
    }

    String scan(Network n) {
        LinkProperties lp = cm.getLinkProperties(n);
        if (lp == null) return null;
        byte[] ip = null;
        for (LinkAddress la : lp.getLinkAddresses()) {
            InetAddress a = la.getAddress();
            if (a instanceof Inet4Address) { ip = a.getAddress(); break; }
        }
        if (ip == null) return null;
        final String prefix = (ip[0] & 255) + "." + (ip[1] & 255) + "." + (ip[2] & 255) + ".";
        final int self = ip[3] & 255;
        final AtomicReference<String> hit = new AtomicReference<>();
        List<Callable<Void>> tasks = new ArrayList<>();
        for (int i = 1; i <= 254; i++) {
            if (i == self) continue;
            final String host = prefix + i;
            tasks.add(() -> {
                if (hit.get() != null) return null;
                Socket s = new Socket();
                try {
                    s.connect(new InetSocketAddress(host, 80), 500);
                } catch (Exception e) {
                    return null;
                } finally {
                    try { s.close(); } catch (Exception ignored) { }
                }
                String b = "http://" + host;
                if (isMedi(b)) hit.compareAndSet(null, b);
                return null;
            });
        }
        try {
            pool.invokeAll(tasks);
        } catch (InterruptedException ignored) {
        }
        return hit.get();
    }

    // ---------------------------------------------------------------- hotspot

    void connectHotspot() {
        String perm = Build.VERSION.SDK_INT >= 33
                ? Manifest.permission.NEARBY_WIFI_DEVICES
                : Manifest.permission.ACCESS_FINE_LOCATION;
        if (checkSelfPermission(perm) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{perm}, 7);
            return;
        }
        doConnectHotspot();
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] p, int[] r) {
        super.onRequestPermissionsResult(code, p, r);
        if (code == 7) {
            if (r.length > 0 && r[0] == PackageManager.PERMISSION_GRANTED) doConnectHotspot();
            else showPanel("Permission is needed to join the Medi Mate Wi-Fi.", false);
        }
    }

    void doConnectHotspot() {
        showPanel("Connecting to \"" + HOTSPOT_SSID + "\"...\nIf Android asks, tap Connect.", true);
        if (hotspotCb != null) {
            try { cm.unregisterNetworkCallback(hotspotCb); } catch (Exception ignored) { }
        }
        WifiNetworkSpecifier spec = new WifiNetworkSpecifier.Builder()
                .setSsid(HOTSPOT_SSID)
                .setWpa2Passphrase(HOTSPOT_PASS)
                .build();
        NetworkRequest req = new NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .setNetworkSpecifier(spec)
                .build();
        hotspotCb = new ConnectivityManager.NetworkCallback() {
            @Override
            public void onAvailable(Network n) {
                cm.bindProcessToNetwork(n);
                new Thread(() -> {
                    boolean ok = false;
                    for (int i = 0; i < 6 && !ok; i++) {
                        ok = isMedi(HOTSPOT_URL);
                        if (!ok) {
                            try { Thread.sleep(800); } catch (InterruptedException ignored) { }
                        }
                    }
                    if (ok) ui.post(() -> openDevice(HOTSPOT_URL));
                    else showPanel("Connected to Wi-Fi, but Medi Mate did not answer. Try again.", false);
                }).start();
            }

            @Override
            public void onUnavailable() {
                showPanel("Could not connect to \"" + HOTSPOT_SSID
                        + "\". Make sure Medi Mate is powered on and close to this phone.", false);
            }
        };
        cm.requestNetwork(req, hotspotCb, 30000);
    }

    // ---------------------------------------------------------------- manual address

    void askManual() {
        final EditText et = new EditText(this);
        et.setHint("192.168.1.50");
        et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        new AlertDialog.Builder(this)
                .setTitle("Medi Mate address")
                .setView(et)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Open", (d, w) -> {
                    String t = et.getText().toString().trim();
                    if (t.isEmpty()) return;
                    final String u = t.startsWith("http") ? t : "http://" + t;
                    showPanel("Checking " + u + " ...", true);
                    new Thread(() -> {
                        boolean ok = isMedi(u);
                        if (ok) ui.post(() -> openDevice(u));
                        else showPanel("No Medi Mate found at " + u, false);
                    }).start();
                })
                .show();
    }

    // ---------------------------------------------------------------- lifecycle

    @Override
    protected void onResume() {
        super.onResume();
        if (base != null && web != null && web.getVisibility() == View.VISIBLE && !busy) {
            new Thread(() -> {
                if (!isMedi(base)) ui.post(this::startSearch);
            }).start();
        }
    }

    @Override
    public void onBackPressed() {
        if (web.getVisibility() == View.VISIBLE && web.canGoBack()) web.goBack();
        else super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        if (hotspotCb != null) {
            try { cm.unregisterNetworkCallback(hotspotCb); } catch (Exception ignored) { }
        }
        pool.shutdownNow();
        super.onDestroy();
    }
}
