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
import android.graphics.Rect;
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
import android.view.inputmethod.InputMethodManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.TextView;

import java.io.InputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Scanner;
import java.util.UUID;

public class MainActivity extends Activity {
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
        root.getViewTreeObserver().addOnGlobalLayoutListener(() -> avoidKeyboard(root));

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
            startForegroundService(
                    new Intent(this, ServerService.class).setAction("restart"));
        }
    }

    /** Pada layar penuh, ruang untuk keyboard layar harus diberikan sendiri. */
    private void avoidKeyboard(View root) {
        Rect visible = new Rect();
        root.getWindowVisibleDisplayFrame(visible);
        int[] position = new int[2];
        root.getLocationOnScreen(position);
        int covered = position[1] + root.getHeight() - visible.bottom;
        int padding = covered > root.getHeight() / 5 ? covered : 0;
        if (root.getPaddingBottom() != padding) root.setPadding(0, 0, 0, padding);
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

    /** Selama keyboard fisik terpasang, jangan panggil keyboard layar beserta barnya. */
    private void useHardwareKeyboard(Configuration config) {
        boolean hardware = config.keyboard == Configuration.KEYBOARD_QWERTY
                && config.hardKeyboardHidden != Configuration.HARDKEYBOARDHIDDEN_YES;
        int flag = WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM;
        InputMethodManager input = getSystemService(InputMethodManager.class);
        if (hardware) {
            input.hideSoftInputFromWindow(web.getWindowToken(), 0);
            getWindow().addFlags(flag);
        } else {
            getWindow().clearFlags(flag);
        }
        input.restartInput(web);
        web.requestFocus();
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
