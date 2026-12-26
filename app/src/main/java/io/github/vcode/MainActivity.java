package io.github.vcode;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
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

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

public class MainActivity extends Activity {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private CursorWebView web;
    private TextView status;
    private boolean loaded;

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
        FrameLayout root = new FrameLayout(this);

        web = new CursorWebView(this);
        web.setVisibility(View.INVISIBLE);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        web.addJavascriptInterface(new Object() {
            @JavascriptInterface
            public void set(String cursor) {
                handler.post(() -> web.showCursor(cursor));
            }
        }, "LcodeCursor");
        web.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                view.evaluateJavascript(CURSOR_SCRIPT, null);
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

    /** Laporkan bentuk kursor elemen di bawah mouse, tanpa perlu diklik. */
    private static final String CURSOR_SCRIPT =
            "(function(){if(window.__lc)return;window.__lc=1;var last='';"
            + "document.addEventListener('mousemove',function(e){var el=e.target;"
            + "if(!(el instanceof Element))return;"
            + "var c=getComputedStyle(el).cursor.split(',').pop().trim();"
            + "if(c==='auto'){c=(el.isContentEditable||/^(INPUT|TEXTAREA)$/.test(el.tagName))"
            + "?'text':'default';}"
            + "if(c!==last){last=c;LcodeCursor.set(c);}},true);})()";

    static class CursorWebView extends WebView {
        private PointerIcon icon;

        CursorWebView(Context context) {
            super(context);
        }

        void showCursor(String css) {
            icon = PointerIcon.getSystemIcon(getContext(), type(css));
            setPointerIcon(icon);
        }

        @Override
        public PointerIcon onResolvePointerIcon(MotionEvent event, int index) {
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
