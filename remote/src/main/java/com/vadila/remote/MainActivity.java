package com.vadila.remote;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.graphics.Color;
import android.hardware.ConsumerIrManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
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
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Vadila Remote: the interface is a local web page (assets/www) and this activity gives it
 * the phone's infrared emitter (ConsumerIrManager), vibration, the volume keys and file access.
 * Nothing goes to the internet.
 */
public class MainActivity extends Activity {
    private static final int REQ_PICK = 11;
    private static final int REQ_SAVE = 12;
    private static final String BG_DARK = "#0C0E12";
    private static final String BG_LIGHT = "#F2F3F7";

    private WebView web;
    private ConsumerIrManager ir;
    private Vibrator vibrator;
    private final ExecutorService irThread = Executors.newSingleThreadExecutor();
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
                    try {
                        if (!hasEmitter()) throw new IllegalStateException("لا يوجد منفذ أشعة تحت الحمراء");
                        String[] parts = csv.split(",");
                        int[] pattern = new int[parts.length];
                        for (int i = 0; i < parts.length; i++) pattern[i] = Math.max(1, Integer.parseInt(parts[i].trim()));
                        ir.transmit(frequency, pattern);
                        ok = true;
                    } catch (Exception e) {
                        error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                    }
                    js("window.irDone&&irDone(" + id + "," + ok + "," + JSONObject.quote(ok ? "" : "تعذّر الإرسال: " + error) + ")");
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
        if (web != null) {
            web.destroy();
            web = null;
        }
        super.onDestroy();
    }
}
