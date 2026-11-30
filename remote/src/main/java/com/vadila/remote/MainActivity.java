package com.vadila.remote;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.hardware.ConsumerIrManager;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.net.wifi.WifiManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.view.KeyEvent;
import android.view.View;
import android.view.Window;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * Vadila Remote: the interface is a local web page (assets/www) and this activity gives it
 * the phone's infrared emitter (ConsumerIrManager), vibration, the volume keys, file access,
 * the microphone (to hear an air conditioner's beep during automatic detection) and the home
 * network (to find smart TVs). Nothing is sent to the internet.
 */
public class MainActivity extends Activity {
    private static final int REQ_PICK = 11;
    private static final int REQ_SAVE = 12;
    private static final int REQ_MIC = 13;
    private static final int RATE = 44100;
    private static final int FRAME = 1024;
    private static final String BG_DARK = "#0C0E12";
    private static final String BG_LIGHT = "#F2F3F7";

    private WebView web;
    private ConsumerIrManager ir;
    private Vibrator vibrator;
    private final ExecutorService irThread = Executors.newSingleThreadExecutor();
    private final ExecutorService netThread = Executors.newSingleThreadExecutor();
    private final ExecutorService tvPool = Executors.newCachedThreadPool();
    private final Map<Integer, Ws> sockets = new java.util.concurrent.ConcurrentHashMap<>();
    private volatile boolean listening = false;
    private Thread micThread;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile boolean volumeKeys = false;
    private ValueCallback<Uri[]> fileCallback;
    private String pendingSave;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        ir = (ConsumerIrManager) getSystemService(CONSUMER_IR_SERVICE);
        vibrator = (Vibrator) getSystemService(VIBRATOR_SERVICE);
        applyBars(false);

        web = new WebView(this);
        web.setBackgroundColor(Color.parseColor(BG_DARK));
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        web.setVerticalScrollBarEnabled(false);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setAllowFileAccess(true);
        s.setAllowContentAccess(true);
        s.setTextZoom(100);
        s.setMediaPlaybackRequiresUserGesture(true);

        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return openExternal(request.getUrl());
            }

            @SuppressWarnings("deprecation")
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                return openExternal(Uri.parse(url));
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback, FileChooserParams params) {
                if (fileCallback != null) fileCallback.onReceiveValue(null);
                fileCallback = callback;
                Intent pick = new Intent(Intent.ACTION_GET_CONTENT);
                pick.addCategory(Intent.CATEGORY_OPENABLE);
                pick.setType("*/*");
                try {
                    startActivityForResult(Intent.createChooser(pick, "اختر ملفًا"), REQ_PICK);
                } catch (ActivityNotFoundException e) {
                    fileCallback = null;
                    return false;
                }
                return true;
            }
        });
        web.addJavascriptInterface(new Bridge(), "Android");
        setContentView(web);
        web.loadUrl("file:///android_asset/www/index.html");
    }

    private boolean openExternal(Uri uri) {
        if (uri == null) return false;
        String scheme = uri.getScheme();
        if ("file".equals(scheme)) return false;
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, uri));
        } catch (Exception ignored) {
        }
        return true;
    }

    private void applyBars(boolean light) {
        Window w = getWindow();
        int color = Color.parseColor(light ? BG_LIGHT : BG_DARK);
        w.setStatusBarColor(color);
        w.setNavigationBarColor(color);
        View decor = w.getDecorView();
        int flags = decor.getSystemUiVisibility();
        if (light) flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
        else flags &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
        if (Build.VERSION.SDK_INT >= 26) {
            if (light) flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            else flags &= ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        }
        decor.setSystemUiVisibility(flags);
        if (web != null) web.setBackgroundColor(color);
    }

    private void js(final String code) {
        main.post(new Runnable() {
            @Override
            public void run() {
                if (web != null) web.evaluateJavascript(code, null);
            }
        });
    }

    private boolean hasEmitter() {
        try {
            return ir != null && ir.hasIrEmitter();
        } catch (Exception e) {
            return false;
        }
    }

    /** Methods the page calls as window.Android.* */
    private class Bridge {
        @JavascriptInterface
        public String irInfo() {
            try {
                JSONObject o = new JSONObject();
                boolean has = hasEmitter();
                o.put("has", has);
                JSONArray ranges = new JSONArray();
                if (has) {
                    ConsumerIrManager.CarrierFrequencyRange[] rs = ir.getCarrierFrequencies();
                    if (rs != null) {
                        for (ConsumerIrManager.CarrierFrequencyRange r : rs) {
                            ranges.put(new JSONArray().put(r.getMinFrequency()).put(r.getMaxFrequency()));
                        }
                    }
                }
                o.put("ranges", ranges);
                o.put("model", Build.MANUFACTURER + " " + Build.MODEL);
                return o.toString();
            } catch (Exception e) {
                return "{\"has\":false,\"ranges\":[],\"model\":\"\"}";
            }
        }

        /** Sends one infrared pattern (microseconds, starting with a mark) on a background thread. */
        @JavascriptInterface
        public void transmit(final int id, final int frequency, final String csv) {
            irThread.execute(new Runnable() {
                @Override
                public void run() {
                    boolean ok = false;
                    String error = "";
                    long t0 = SystemClock.elapsedRealtime(), t1 = t0;
                    try {
                        if (!hasEmitter()) throw new IllegalStateException("لا يوجد منفذ أشعة تحت الحمراء");
                        String[] parts = csv.split(",");
                        int[] pattern = new int[parts.length];
                        for (int i = 0; i < parts.length; i++) pattern[i] = Math.max(1, Integer.parseInt(parts[i].trim()));
                        t0 = SystemClock.elapsedRealtime();
                        ir.transmit(frequency, pattern);
                        t1 = SystemClock.elapsedRealtime();
                        ok = true;
                    } catch (Exception e) {
                        error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                    }
                    js("window.irDone&&irDone(" + id + "," + ok + "," + JSONObject.quote(ok ? "" : "تعذّر الإرسال: " + error) + "," + t0 + "," + t1 + ")");
                }
            });
        }

        @JavascriptInterface
        public void vibrate(int ms) {
            try {
                if (vibrator == null || !vibrator.hasVibrator()) return;
                if (Build.VERSION.SDK_INT >= 26) {
                    vibrator.vibrate(VibrationEffect.createOneShot(Math.max(5, ms), VibrationEffect.DEFAULT_AMPLITUDE));
                } else {
                    vibrator.vibrate(Math.max(5, ms));
                }
            } catch (Exception ignored) {
            }
        }

        /** Reads a text file bundled in assets/www (the remote-code database). */
        @JavascriptInterface
        public String asset(String path) {
            if (path == null || path.contains("..")) return "";
            InputStream in = null;
            try {
                in = getAssets().open("www/" + path);
                ByteArrayOutputStream out = new ByteArrayOutputStream(64 * 1024);
                byte[] buf = new byte[64 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                return new String(out.toByteArray(), StandardCharsets.UTF_8);
            } catch (Exception e) {
                return "";
            } finally {
                if (in != null) try {
                    in.close();
                } catch (Exception ignored) {
                }
            }
        }

        @JavascriptInterface
        public void setVolumeKeys(boolean on) {
            volumeKeys = on;
        }

        @JavascriptInterface
        public void setTheme(final String theme) {
            main.post(new Runnable() {
                @Override
                public void run() {
                    applyBars("light".equals(theme));
                }
            });
        }

        @JavascriptInterface
        public String version() {
            try {
                PackageInfo p = getPackageManager().getPackageInfo(getPackageName(), 0);
                return p.versionName;
            } catch (Exception e) {
                return "1.0";
            }
        }

        /** Lets the user choose where to save a text file (backup), then writes it. */
        @JavascriptInterface
        public void saveFile(final String name, final String text) {
            main.post(new Runnable() {
                @Override
                public void run() {
                    pendingSave = text;
                    Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                    i.addCategory(Intent.CATEGORY_OPENABLE);
                    i.setType("application/json");
                    i.putExtra(Intent.EXTRA_TITLE, name);
                    try {
                        startActivityForResult(i, REQ_SAVE);
                    } catch (ActivityNotFoundException e) {
                        pendingSave = null;
                        js("window.toast&&toast('لا يوجد تطبيق ملفات لحفظ النسخة')");
                    }
                }
            });
        }

        /** milliseconds since boot: the clock used for transmit and beep times */
        @JavascriptInterface
        public long now() {
            return SystemClock.elapsedRealtime();
        }

        /** starts/stops listening for an air conditioner's beep (asks for the microphone the first time) */
        @JavascriptInterface
        public void listen(final boolean on) {
            main.post(new Runnable() {
                @Override
                public void run() {
                    if (!on) {
                        stopMic();
                        return;
                    }
                    if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) startMic();
                    else requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC);
                }
            });
        }

        /** looks for smart TVs and media devices on the home Wi-Fi (SSDP/UPnP), answers with onDiscover(id, json) */
        @JavascriptInterface
        public void discover(final int id) {
            netThread.execute(new Runnable() {
                @Override
                public void run() {
                    String json;
                    try {
                        json = discoverNow();
                    } catch (Exception e) {
                        json = "[]";
                    }
                    js("window.onDiscover&&onDiscover(" + id + "," + JSONObject.quote(json) + ")");
                }
            });
        }

        /** opens a WebSocket to a smart TV on the home network; events come back as onWs(id, kind, text) */
        @JavascriptInterface
        public void wsOpen(final int id, final String url) {
            final Ws ws = new Ws(url, new Ws.Listener() {
                @Override
                public void onOpen() {
                    js("window.onWs&&onWs(" + id + ",'open','')");
                }

                @Override
                public void onMessage(String text) {
                    js("window.onWs&&onWs(" + id + ",'msg'," + JSONObject.quote(text) + ")");
                }

                @Override
                public void onClose(String reason) {
                    sockets.remove(id);
                    js("window.onWs&&onWs(" + id + ",'close'," + JSONObject.quote(reason) + ")");
                }
            });
            Ws old = sockets.put(id, ws);
            if (old != null) old.close();
            tvPool.execute(new Runnable() {
                @Override
                public void run() {
                    ws.run(3500);
                }
            });
        }

        @JavascriptInterface
        public boolean wsSend(int id, String text) {
            Ws ws = sockets.get(id);
            return ws != null && ws.send(text);
        }

        @JavascriptInterface
        public void wsClose(int id) {
            final Ws ws = sockets.remove(id);
            if (ws != null) tvPool.execute(new Runnable() {
                @Override
                public void run() {
                    ws.close();
                }
            });
        }

        /** a plain HTTP request to a device on the home network (Roku keys, TV information); answers onHttp(id, status, body) */
        @JavascriptInterface
        public void http(final int id, final String method, final String url, final String body) {
            tvPool.execute(new Runnable() {
                @Override
                public void run() {
                    int status = 0;
                    String text = "";
                    HttpURLConnection c = null;
                    try {
                        URL u = new URL(url);
                        if (!"http".equals(u.getProtocol()) || !Ws.allowed(u.getHost())) throw new IllegalArgumentException("not local");
                        c = (HttpURLConnection) u.openConnection();
                        c.setConnectTimeout(2500);
                        c.setReadTimeout(3000);
                        c.setRequestMethod(method == null || method.isEmpty() ? "GET" : method);
                        if (body != null && !body.isEmpty()) {
                            c.setDoOutput(true);
                            c.setRequestProperty("Content-Type", "application/json");
                            OutputStream o = c.getOutputStream();
                            o.write(body.getBytes(StandardCharsets.UTF_8));
                            o.close();
                        } else if ("POST".equals(method)) {
                            c.setDoOutput(true);
                            c.setFixedLengthStreamingMode(0);
                            c.getOutputStream().close();
                        }
                        status = c.getResponseCode();
                        InputStream in = status >= 400 ? c.getErrorStream() : c.getInputStream();
                        if (in != null) {
                            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                            byte[] b = new byte[8192];
                            int n;
                            while ((n = in.read(b)) > 0 && bytes.size() < 262144) bytes.write(b, 0, n);
                            in.close();
                            text = new String(bytes.toByteArray(), StandardCharsets.UTF_8);
                        }
                    } catch (Exception e) {
                        status = 0;
                        text = String.valueOf(e.getMessage());
                    } finally {
                        if (c != null) c.disconnect();
                    }
                    js("window.onHttp&&onHttp(" + id + "," + status + "," + JSONObject.quote(text) + ")");
                }
            });
        }

        /** Wake-on-LAN: turns on a TV that allows it (Samsung "Power on with mobile", LG "Mobile TV on") */
        @JavascriptInterface
        public void wol(final String mac) {
            tvPool.execute(new Runnable() {
                @Override
                public void run() {
                    wake(mac);
                }
            });
        }

        @JavascriptInterface
        public void openUrl(final String url) {
            main.post(new Runnable() {
                @Override
                public void run() {
                    openExternal(Uri.parse(url));
                }
            });
        }
    }

    private void wake(String mac) {
        String hex = mac == null ? "" : mac.replaceAll("[^0-9A-Fa-f]", "");
        if (hex.length() != 12) return;
        byte[] packet = new byte[102];
        for (int i = 0; i < 6; i++) packet[i] = (byte) 0xFF;
        for (int r = 0; r < 16; r++)
            for (int i = 0; i < 6; i++) packet[6 + r * 6 + i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
        List<InetAddress> targets = new ArrayList<>();
        try {
            targets.add(InetAddress.getByName("255.255.255.255"));
            WifiManager wm = (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
            android.net.DhcpInfo dh = wm != null ? wm.getDhcpInfo() : null;
            if (dh != null && dh.ipAddress != 0 && dh.netmask != 0) {
                int bc = (dh.ipAddress & dh.netmask) | ~dh.netmask;
                targets.add(InetAddress.getByAddress(new byte[]{(byte) bc, (byte) (bc >> 8), (byte) (bc >> 16), (byte) (bc >> 24)}));
            }
        } catch (Exception ignored) {
        }
        DatagramSocket sock = null;
        try {
            sock = new DatagramSocket();
            sock.setBroadcast(true);
            for (int round = 0; round < 3; round++) {
                for (InetAddress a : targets) {
                    for (int port : new int[]{9, 7}) {
                        try {
                            sock.send(new DatagramPacket(packet, packet.length, a, port));
                        } catch (Exception ignored) {
                        }
                    }
                }
                Thread.sleep(100);
            }
        } catch (Exception ignored) {
        } finally {
            if (sock != null) sock.close();
        }
    }

    private void startMic() {
        if (listening) {
            js("window.onMic&&onMic(true,'')");
            return;
        }
        listening = true;
        micThread = new Thread(new Runnable() {
            @Override
            public void run() {
                AudioRecord rec = null;
                try {
                    int min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
                    // VOICE_RECOGNITION avoids the noise suppression that could hide a beep; plain MIC is the fallback
                    rec = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO,
                            AudioFormat.ENCODING_PCM_16BIT, Math.max(min, FRAME * 8));
                    if (rec.getState() != AudioRecord.STATE_INITIALIZED) {
                        rec.release();
                        rec = new AudioRecord(MediaRecorder.AudioSource.MIC, RATE, AudioFormat.CHANNEL_IN_MONO,
                                AudioFormat.ENCODING_PCM_16BIT, Math.max(min, FRAME * 8));
                    }
                    if (rec.getState() != AudioRecord.STATE_INITIALIZED) throw new IllegalStateException("mic");
                    rec.startRecording();
                    js("window.onMic&&onMic(true,'')");
                    BeepDetector det = new BeepDetector(RATE, FRAME);
                    short[] frame = new short[FRAME];
                    int filled = 0, count = 0;
                    while (listening) {
                        int r = rec.read(frame, filled, FRAME - filled);
                        if (r <= 0) continue;
                        filled += r;
                        if (filled < FRAME) continue;
                        filled = 0;
                        long t = SystemClock.elapsedRealtime() - FRAME * 1000L / RATE;
                        long beep = det.process(frame, t);
                        if (beep >= 0) js("window.onBeep&&onBeep(" + beep + ")");
                        if (++count % 5 == 0) js("window.onMicLevel&&onMicLevel(" + Math.round(det.level) + ")");
                    }
                } catch (Exception e) {
                    listening = false;
                    js("window.onMic&&onMic(false,'error')");
                } finally {
                    if (rec != null) {
                        try {
                            rec.stop();
                        } catch (Exception ignored) {
                        }
                        rec.release();
                    }
                }
            }
        }, "beep-listener");
        micThread.start();
    }

    private void stopMic() {
        listening = false;
        micThread = null;
    }

    @Override
    public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        if (request == REQ_MIC) {
            if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) startMic();
            else js("window.onMic&&onMic(false,'denied')");
            return;
        }
        super.onRequestPermissionsResult(request, permissions, results);
    }

    /** SSDP search on the local network, then reads each device's UPnP description (name, maker, model) */
    private String discoverNow() throws Exception {
        WifiManager wm = (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
        WifiManager.MulticastLock lock = null;
        final Map<String, String[]> found = new LinkedHashMap<>();
        DatagramSocket sock = null;
        try {
            if (wm != null) {
                lock = wm.createMulticastLock("vadila-ssdp");
                lock.setReferenceCounted(false);
                lock.acquire();
            }
            sock = new DatagramSocket(null);
            sock.setReuseAddress(true);
            sock.bind(new InetSocketAddress(0));
            sock.setSoTimeout(300);
            InetAddress group = InetAddress.getByName(Ssdp.GROUP);
            byte[] buf = new byte[4096];
            long end = SystemClock.elapsedRealtime() + 3500;
            int rounds = 0;
            long nextSend = 0;
            while (SystemClock.elapsedRealtime() < end) {
                if (rounds < 3 && SystemClock.elapsedRealtime() >= nextSend) {
                    for (String st : Ssdp.TARGETS) {
                        byte[] d = Ssdp.search(st).getBytes(StandardCharsets.UTF_8);
                        sock.send(new DatagramPacket(d, d.length, group, Ssdp.PORT));
                    }
                    rounds++;
                    nextSend = SystemClock.elapsedRealtime() + 600;
                }
                try {
                    DatagramPacket pk = new DatagramPacket(buf, buf.length);
                    sock.receive(pk);
                    String resp = new String(pk.getData(), 0, pk.getLength(), StandardCharsets.UTF_8);
                    String loc = Ssdp.header(resp, "LOCATION");
                    String ip = pk.getAddress().getHostAddress();
                    String key = loc != null ? loc : ip;
                    if (!found.containsKey(key) && found.size() < 40)
                        found.put(key, new String[]{ip, String.valueOf(Ssdp.header(resp, "SERVER")), loc});
                } catch (SocketTimeoutException ignored) {
                }
            }
        } finally {
            if (sock != null) sock.close();
            if (lock != null) lock.release();
        }
        ExecutorService pool = Executors.newFixedThreadPool(8);
        List<Callable<JSONObject>> jobs = new ArrayList<>();
        for (final String[] meta : found.values()) {
            jobs.add(new Callable<JSONObject>() {
                @Override
                public JSONObject call() {
                    return describe(meta);
                }
            });
        }
        JSONArray out = new JSONArray();
        Set<String> seen = new HashSet<>();
        try {
            for (Future<JSONObject> f : pool.invokeAll(jobs, 5, TimeUnit.SECONDS)) {
                try {
                    JSONObject o = f.get();
                    if (o == null) continue;
                    String k = o.optString("ip") + "|" + o.optString("manufacturer") + "|" + o.optString("model");
                    if (seen.add(k)) out.put(o);
                } catch (Exception ignored) {
                }
            }
        } finally {
            pool.shutdownNow();
        }
        return out.toString();
    }

    private static JSONObject describe(String[] meta) {
        JSONObject o = new JSONObject();
        try {
            o.put("ip", meta[0]);
            o.put("server", meta[1]);
            String loc = meta[2];
            if (loc == null) return o;
            URL u = new URL(loc);
            if (!"http".equals(u.getProtocol()) || !Ssdp.isLocal(u.getHost())) return o;
            HttpURLConnection c = (HttpURLConnection) u.openConnection();
            c.setConnectTimeout(1500);
            c.setReadTimeout(1500);
            InputStream in = c.getInputStream();
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            byte[] b = new byte[8192];
            int n;
            while ((n = in.read(b)) > 0 && bytes.size() < 65536) bytes.write(b, 0, n);
            in.close();
            c.disconnect();
            String xml = new String(bytes.toByteArray(), StandardCharsets.UTF_8);
            o.put("name", Ssdp.tag(xml, "friendlyName"));
            o.put("manufacturer", Ssdp.tag(xml, "manufacturer"));
            o.put("model", Ssdp.tag(xml, "modelName"));
            o.put("number", Ssdp.tag(xml, "modelNumber"));
            o.put("type", Ssdp.tag(xml, "deviceType"));
            o.put("desc", Ssdp.tag(xml, "modelDescription"));
        } catch (Exception ignored) {
        }
        return o;
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        if (request == REQ_PICK) {
            if (fileCallback != null) {
                Uri[] picked = null;
                if (result == RESULT_OK && data != null && data.getData() != null) picked = new Uri[]{data.getData()};
                fileCallback.onReceiveValue(picked);
                fileCallback = null;
            }
            return;
        }
        if (request == REQ_SAVE) {
            String text = pendingSave;
            pendingSave = null;
            if (result == RESULT_OK && data != null && data.getData() != null && text != null) {
                OutputStream out = null;
                try {
                    out = getContentResolver().openOutputStream(data.getData());
                    if (out == null) throw new IllegalStateException();
                    out.write(text.getBytes(StandardCharsets.UTF_8));
                    js("window.toast&&toast('تم حفظ النسخة الاحتياطية')");
                } catch (Exception e) {
                    js("window.toast&&toast('تعذّر حفظ الملف')");
                } finally {
                    if (out != null) try {
                        out.close();
                    } catch (Exception ignored) {
                    }
                }
            }
            return;
        }
        super.onActivityResult(request, result, data);
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (volumeKeys && (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN)) {
            js("window.hwKey&&hwKey('" + (keyCode == KeyEvent.KEYCODE_VOLUME_UP ? "vol_up" : "vol_dn") + "')");
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        if (volumeKeys && (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN)) return true;
        return super.onKeyUp(keyCode, event);
    }

    @SuppressWarnings("deprecation")
    @Override
    public void onBackPressed() {
        if (web == null) {
            finish();
            return;
        }
        web.evaluateJavascript("(window.goBack&&goBack())?'yes':'no'", new ValueCallback<String>() {
            @Override
            public void onReceiveValue(String value) {
                if (value == null || !value.contains("yes")) finish();
            }
        });
    }

    @Override
    protected void onPause() {
        super.onPause();
        volumeKeys = false;
        stopMic();
        if (web != null) web.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (web != null) {
            web.onResume();
            web.evaluateJavascript("window.onResumeApp&&onResumeApp()", null);
        }
    }

    @Override
    protected void onDestroy() {
        irThread.shutdownNow();
        netThread.shutdownNow();
        for (Ws ws : sockets.values()) ws.close();
        sockets.clear();
        tvPool.shutdownNow();
        stopMic();
        if (web != null) {
            web.destroy();
            web = null;
        }
        super.onDestroy();
    }
}
