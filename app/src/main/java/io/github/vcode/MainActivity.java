package io.github.vcode;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.content.res.Configuration;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.KeyEvent;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.PointerIcon;
import android.view.View;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.InputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Scanner;
import java.util.UUID;

public class MainActivity extends Activity implements CodeKeyboard.Listener {
    private CodeKeyboard keyboard;
    private ImageView toggle;
    private boolean hardware;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private CursorWebView web;
    private TextView status;
    private boolean loaded;
    /** Hanya skrip di halaman utama yang tahu token ini, jadi iframe tidak bisa membaca clipboard. */
    private final String token = UUID.randomUUID().toString();
    private String script = "";

    private final Runnable poll = new Runnable() {
        @Override
        public void run() {
            if (ServerService.ready && !loaded) {
                loaded = true;
                openEditor();
            }
            if (!loaded) status.setText(ServerService.status);
            else updateLayout();
            handler.postDelayed(this, 500);
        }
    };

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        applyOrientation();
        try (InputStream in = getAssets().open("bridge.js")) {
            script = new Scanner(in, "UTF-8").useDelimiter("\\A").next()
                    .replace("__TOKEN__", token);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        FrameLayout root = new FrameLayout(this);

        web = new CursorWebView(this);
        web.setVisibility(View.INVISIBLE);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        web.addJavascriptInterface(new Bridge(), "Lcode");
        web.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                view.evaluateJavascript(script, null);
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                if ("127.0.0.1".equals(request.getUrl().getHost())) return false;
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, request.getUrl()));
                } catch (Exception ignored) {
                }
                return true;
            }
        });

        status = new TextView(this);
        status.setGravity(Gravity.CENTER);
        status.setPadding(48, 48, 48, 48);
        status.setOnClickListener(v -> startServer());

        root.addView(web);
        root.addView(status);
        setContentView(root);
        addKeyboard(root);

        useHardwareKeyboard(getResources().getConfiguration());
        // Server baru dinyalakan setelah izin dijawab, agar file HP ikut terpasang.
        if (checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                == PackageManager.PERMISSION_GRANTED) {
            startServer();
        } else {
            requestPermissions(new String[] {
                    Manifest.permission.READ_EXTERNAL_STORAGE,
                    Manifest.permission.WRITE_EXTERNAL_STORAGE}, 1);
        }
        handler.post(poll);
        openSettingsIfAsked(getIntent());
    }

    private class Bridge {
        @JavascriptInterface
        public void cursor(String css) {
            handler.post(() -> web.showCursor(css));
        }

        @JavascriptInterface
        public String paste(String key) {
            if (!token.equals(key)) return "";
            ClipData clip = getSystemService(ClipboardManager.class).getPrimaryClip();
            if (clip == null || clip.getItemCount() == 0) return "";
            CharSequence text = clip.getItemAt(0).coerceToText(MainActivity.this);
            return text == null ? "" : text.toString();
        }

        @JavascriptInterface
        public void copy(String key, String text) {
            if (!token.equals(key)) return;
            getSystemService(ClipboardManager.class)
                    .setPrimaryClip(ClipData.newPlainText("Lcode", text));
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        openSettingsIfAsked(intent);
    }

    private void openSettingsIfAsked(Intent intent) {
        if (!"settings".equals(intent.getAction())) return;
        intent.setAction(Intent.ACTION_MAIN);
        showSettings();
    }

    /** Ctrl+Alt+S membuka pengaturan Lcode. */
    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getKeyCode() == KeyEvent.KEYCODE_S && event.isCtrlPressed()
                && event.isAltPressed()) {
            if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                showSettings();
            }
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    private void showSettings() {
        String[] items = {"Layar: otomatis (ikuti HP)", "Layar: kunci potrait",
                "Layar: kunci landscape", "Izin penyimpanan", "Cek kursor"};
        int current = getPreferences(MODE_PRIVATE).getInt("orientation", 0);
        items[current] = "\u2713 " + items[current];
        new AlertDialog.Builder(this)
                .setTitle("Pengaturan Lcode")
                .setItems(items, (dialog, which) -> {
                    if (which == 3) {
                        startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.parse("package:" + getPackageName())));
                        return;
                    }
                    if (which == 4) {
                        new AlertDialog.Builder(this)
                                .setTitle("Cek kursor")
                                .setMessage("Gerakan mouse: " + web.hovers
                                        + "\nDijawab halaman: " + web.answers
                                        + "\nDiminta Android: " + web.resolves
                                        + "\nKursor terakhir: " + web.css)
                                .setPositiveButton("OK", null)
                                .show();
                        return;
                    }
                    getPreferences(MODE_PRIVATE).edit().putInt("orientation", which).apply();
                    applyOrientation();
                })
                .show();
    }

    private void applyOrientation() {
        int choice = getPreferences(MODE_PRIVATE).getInt("orientation", 0);
        setRequestedOrientation(choice == 1 ? ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                : choice == 2 ? ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                : ActivityInfo.SCREEN_ORIENTATION_FULL_USER);
    }

    /** Izin yang baru diberikan lewat Setelan butuh server dinyalakan ulang. */
    @Override
    protected void onResume() {
        super.onResume();
        if (ServerService.ready && !ServerService.mounted
                && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                == PackageManager.PERMISSION_GRANTED) {
            ServerService.ready = false;
            loaded = false;
            web.setVisibility(View.INVISIBLE);
            status.setVisibility(View.VISIBLE);
            hideKeyboard();
            toggle.setVisibility(View.GONE);
            startForegroundService(
                    new Intent(this, ServerService.class).setAction("restart"));
        }
    }

    /** Sembunyikan bar status dan navigasi; geser dari tepi untuk memunculkannya. */
    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (!hasFocus) return;
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        startServer();
    }

    static class CursorWebView extends WebView {
        private PointerIcon icon;
        private float hoverX;
        private float hoverY;
        private boolean asking;
        int hovers;
        int answers;
        int resolves;
        String css = "-";

        CursorWebView(Context context) {
            super(context);
        }

        /** Baca posisi mouse langsung dari Android, lalu tanyakan elemennya ke halaman. */
        @Override
        public boolean dispatchHoverEvent(MotionEvent event) {
            if (event.getActionMasked() != MotionEvent.ACTION_HOVER_EXIT) {
                hovers++;
                hoverX = event.getX();
                hoverY = event.getY();
                if (!asking) {
                    asking = true;
                    postDelayed(this::ask, 40);
                }
            }
            return super.dispatchHoverEvent(event);
        }

        private void ask() {
            asking = false;
            if (getWidth() == 0 || getHeight() == 0) return;
            evaluateJavascript("window.__lcodeAt ? __lcodeAt(" + hoverX / getWidth() + ","
                    + hoverY / getHeight() + ") : null", result -> {
                if (result == null || result.length() < 2 || !result.startsWith("\"")) return;
                answers++;
                showCursor(result.substring(1, result.length() - 1));
            });
        }

        void showCursor(String css) {
            this.css = css;
            icon = PointerIcon.getSystemIcon(getContext(), type(css));
            setPointerIcon(icon);
        }

        @Override
        public PointerIcon onResolvePointerIcon(MotionEvent event, int index) {
            resolves++;
            return icon != null ? icon : super.onResolvePointerIcon(event, index);
        }

        private static int type(String css) {
            switch (css) {
                case "pointer": return PointerIcon.TYPE_HAND;
                case "text": return PointerIcon.TYPE_TEXT;
                case "vertical-text": return PointerIcon.TYPE_VERTICAL_TEXT;
                case "col-resize":
                case "ew-resize":
                case "e-resize":
                case "w-resize": return PointerIcon.TYPE_HORIZONTAL_DOUBLE_ARROW;
                case "row-resize":
                case "ns-resize":
                case "n-resize":
                case "s-resize": return PointerIcon.TYPE_VERTICAL_DOUBLE_ARROW;
                case "nwse-resize": return PointerIcon.TYPE_TOP_LEFT_DIAGONAL_DOUBLE_ARROW;
                case "nesw-resize": return PointerIcon.TYPE_TOP_RIGHT_DIAGONAL_DOUBLE_ARROW;
                case "grab": return PointerIcon.TYPE_GRAB;
                case "grabbing": return PointerIcon.TYPE_GRABBING;
                case "crosshair": return PointerIcon.TYPE_CROSSHAIR;
                case "not-allowed": return PointerIcon.TYPE_NO_DROP;
                case "wait": return PointerIcon.TYPE_WAIT;
                case "copy": return PointerIcon.TYPE_COPY;
                default: return PointerIcon.TYPE_ARROW;
            }
        }
    }

    @Override
    public void onConfigurationChanged(Configuration config) {
        super.onConfigurationChanged(config);
        useHardwareKeyboard(config);
    }

    /** Keyboard HP tidak dipakai; keyboard bawaan disembunyikan saat ada keyboard fisik. */
    private void useHardwareKeyboard(Configuration config) {
        hardware = config.keyboard == Configuration.KEYBOARD_QWERTY
                && config.hardKeyboardHidden != Configuration.HARDKEYBOARDHIDDEN_YES;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM);
        if (hardware) hideKeyboard();
        if (toggle != null) toggle.setVisibility(loaded && !hardware ? View.VISIBLE : View.GONE);
        web.requestFocus();
    }

    private void addKeyboard(FrameLayout root) {
        keyboard = new CodeKeyboard(this, this);
        keyboard.setVisibility(View.GONE);
        root.addView(keyboard);

        toggle = new ImageView(this);
        toggle.setImageResource(R.drawable.keyboard);
        toggle.setBackgroundColor(Color.TRANSPARENT);
        toggle.setFocusable(false);
        toggle.setVisibility(View.GONE);
        toggle.setOnClickListener(v -> {
            if (keyboard.getVisibility() == View.VISIBLE) hideKeyboard();
            else showKeyboard();
        });
        root.addView(toggle);
    }

    private void showKeyboard() {
        keyboard.setVisibility(View.VISIBLE);
        updateLayout();
        web.requestFocus();
    }

    private void hideKeyboard() {
        if (keyboard == null) return;
        keyboard.setVisibility(View.GONE);
        setWebBottom(0);
    }

    /** Ikuti posisi terminal: ikon di samping "bash", keyboard pas menutup isi terminal. */
    private void updateLayout() {
        if (!loaded) return;
        web.evaluateJavascript("window.__lcodeLayout ? __lcodeLayout() : null", result -> {
            int width = web.getWidth();
            // Tinggi penuh, termasuk ruang yang sedang dipakai keyboard.
            int height = ((View) web.getParent()).getHeight();
            int webHeight = web.getHeight();
            if (width == 0 || webHeight == 0) return;
            JSONArray terminal = null;
            JSONArray actions = null;
            try {
                JSONObject layout = new JSONObject(result);
                terminal = layout.optJSONArray("terminal");
                actions = layout.optJSONArray("actions");
            } catch (JSONException ignored) {
                // Halaman belum siap.
            }

            int size = (int) (32 * getResources().getDisplayMetrics().density);
            if (actions != null) {
                int top = (int) ((actions.optDouble(1) + actions.optDouble(3) / 2) * webHeight);
                place(toggle, (int) (actions.optDouble(0) * width) - size, top - size / 2,
                        size, size);
            } else {
                // Terminal tertutup: ikon tetap ada di bawah agar keyboard bisa dibuka.
                place(toggle, (width - size) / 2, height - size, size, size);
            }

            if (keyboard.getVisibility() != View.VISIBLE) return;
            if (terminal != null) {
                setWebBottom(0);
                place(keyboard, (int) Math.round(terminal.optDouble(0) * width),
                        (int) Math.round(terminal.optDouble(1) * webHeight),
                        (int) Math.round(terminal.optDouble(2) * width),
                        (int) Math.round(terminal.optDouble(3) * webHeight));
            } else {
                int h = (int) (height * 0.45f);
                setWebBottom(h);
                place(keyboard, 0, height - h, width, h);
            }
        });
    }

    private static void place(View view, int left, int top, int width, int height) {
        FrameLayout.LayoutParams p = (FrameLayout.LayoutParams) view.getLayoutParams();
        if (p.leftMargin == left && p.topMargin == top && p.width == width
                && p.height == height) return;
        p.gravity = Gravity.TOP | Gravity.LEFT;
        p.leftMargin = left;
        p.topMargin = top;
        p.width = width;
        p.height = height;
        view.setLayoutParams(p);
    }

    private void setWebBottom(int margin) {
        FrameLayout.LayoutParams p = (FrameLayout.LayoutParams) web.getLayoutParams();
        if (p.bottomMargin == margin) return;
        p.bottomMargin = margin;
        web.setLayoutParams(p);
    }

    @Override
    public void key(KeyEvent event) {
        web.dispatchKeyEvent(event);
    }

    /** Tutup keyboard, lalu jalankan file yang terbuka lewat pintasan Ctrl+Alt+R. */
    @Override
    public void run() {
        hideKeyboard();
        web.requestFocus();
        CodeKeyboard.sendKey(this, KeyEvent.KEYCODE_R,
                KeyEvent.META_CTRL_ON | KeyEvent.META_CTRL_LEFT_ON
                        | KeyEvent.META_ALT_ON | KeyEvent.META_ALT_LEFT_ON);
    }

    @Override
    public void close() {
        hideKeyboard();
    }

    private void startServer() {
        startForegroundService(new Intent(this, ServerService.class));
    }

    private void openEditor() {
        try {
            String body = "password=" + URLEncoder.encode(ServerService.password, "UTF-8");
            web.postUrl("http://127.0.0.1:" + ServerService.port + "/login",
                    body.getBytes(StandardCharsets.UTF_8));
            web.setVisibility(View.VISIBLE);
            status.setVisibility(View.GONE);
            toggle.setVisibility(hardware ? View.GONE : View.VISIBLE);
        } catch (Exception e) {
            status.setText(e.toString());
        }
    }

    @Override
    public void onBackPressed() {
        moveTaskToBack(true);
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacks(poll);
        web.destroy();
        super.onDestroy();
    }
}
