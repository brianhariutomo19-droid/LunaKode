package io.github.vcode;

import android.app.Activity;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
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
    private WebView web;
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

        web = new WebView(this);
        web.setVisibility(View.INVISIBLE);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        web.setWebViewClient(new WebViewClient() {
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
        startServer();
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
