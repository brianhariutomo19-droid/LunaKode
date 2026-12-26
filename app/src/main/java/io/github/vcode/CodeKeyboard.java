package io.github.vcode;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Keyboard kecil khusus ngoding. Tombolnya dikirim sebagai tombol keyboard fisik. */
class CodeKeyboard extends LinearLayout {
    interface Listener {
        void key(KeyEvent event);

        void run();

        void close();
    }

    private static final String[][] LETTERS = {
            {"Esc", "Tab", "Ctrl", "Alt", "←", "↑", "↓", "→", "▶ Run", "✕"},
            {"q", "w", "e", "r", "t", "y", "u", "i", "o", "p"},
            {"a", "s", "d", "f", "g", "h", "j", "k", "l", "⌫"},
            {"⇧", "z", "x", "c", "v", "b", "n", "m", "↵"},
            {"?123", "(", ")", "Spasi", ";", "\"", "."},
    };

    private static final String[][] SYMBOLS = {
            {"Esc", "Tab", "Ctrl", "Alt", "←", "↑", "↓", "→", "▶ Run", "✕"},
            {"1", "2", "3", "4", "5", "6", "7", "8", "9", "0"},
            {"{", "}", "[", "]", "(", ")", "<", ">", ";", "⌫"},
            {"+", "-", "*", "/", "=", "_", "&", "|", "!", "?", "^", "\\", "~", "`", "↵"},
            {"ABC", "#", "$", "%", "@", "Spasi", ".", ",", ":", "'", "\""},
    };

    private final Listener listener;
    private final KeyCharacterMap map = KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD);
    private boolean symbols;
    private boolean shift;
    private boolean ctrl;
    private boolean alt;
    private float textSize = 28;

    CodeKeyboard(Context context, Listener listener) {
        super(context);
        this.listener = listener;
        setOrientation(VERTICAL);
        setBackgroundColor(Color.rgb(24, 24, 24));
        setClickable(true);
        draw();
    }

    /** Huruf menyesuaikan tinggi terminal. */
    @Override
    protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        super.onSizeChanged(w, h, oldW, oldH);
        float max = 14 * getResources().getDisplayMetrics().scaledDensity;
        textSize = Math.min(max, h / 5f * 0.55f);
        post(this::draw);
    }

    private void draw() {
        removeAllViews();
        for (String[] labels : symbols ? SYMBOLS : LETTERS) {
            LinearLayout row = new LinearLayout(getContext());
            for (String label : labels) {
                row.addView(button(label), new LayoutParams(0, LayoutParams.MATCH_PARENT,
                        label.equals("Spasi") ? 4f : 1f));
            }
            addView(row, new LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f));
        }
    }

    private View button(String label) {
        TextView key = new TextView(getContext());
        key.setText(shift && label.length() == 1 ? label.toUpperCase() : label);
        key.setGravity(Gravity.CENTER);
        key.setTextColor(Color.WHITE);
        key.setTextSize(TypedValue.COMPLEX_UNIT_PX, textSize);
        key.setIncludeFontPadding(false);
        boolean active = (label.equals("⇧") && shift) || (label.equals("Ctrl") && ctrl)
                || (label.equals("Alt") && alt);
        GradientDrawable background = new GradientDrawable();
        background.setColor(active ? Color.rgb(0, 122, 204) : Color.rgb(55, 55, 55));
        background.setCornerRadius(8);
        background.setStroke(3, Color.rgb(24, 24, 24));
        key.setBackground(background);
        // Tombol tidak boleh mengambil fokus dari editor.
        key.setFocusable(false);

        boolean repeats = label.equals("⌫") || "←↑↓→".contains(label);
        if (!repeats) {
            key.setOnClickListener(v -> press(label));
        } else {
            Runnable again = new Runnable() {
                @Override
                public void run() {
                    press(label);
                    key.postDelayed(this, 60);
                }
            };
            key.setOnTouchListener((v, event) -> {
                if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                    press(label);
                    key.postDelayed(again, 400);
                } else if (event.getActionMasked() == MotionEvent.ACTION_UP
                        || event.getActionMasked() == MotionEvent.ACTION_CANCEL) {
                    key.removeCallbacks(again);
                }
                return true;
            });
        }
        return key;
    }

    private void press(String label) {
        switch (label) {
            case "?123": symbols = true; draw(); return;
            case "ABC": symbols = false; draw(); return;
            case "⇧": shift = !shift; draw(); return;
            case "Ctrl": ctrl = !ctrl; draw(); return;
            case "Alt": alt = !alt; draw(); return;
            case "✕": listener.close(); return;
            case "▶ Run": listener.run(); return;
            case "Esc": send(KeyEvent.KEYCODE_ESCAPE); break;
            case "Tab": send(KeyEvent.KEYCODE_TAB); break;
            case "←": send(KeyEvent.KEYCODE_DPAD_LEFT); break;
            case "↑": send(KeyEvent.KEYCODE_DPAD_UP); break;
            case "↓": send(KeyEvent.KEYCODE_DPAD_DOWN); break;
            case "→": send(KeyEvent.KEYCODE_DPAD_RIGHT); break;
            case "⌫": send(KeyEvent.KEYCODE_DEL); break;
            case "↵": send(KeyEvent.KEYCODE_ENTER); break;
            case "Spasi": type(' '); break;
            default: type(shift ? Character.toUpperCase(label.charAt(0)) : label.charAt(0));
        }
        // Shift, Ctrl, dan Alt hanya berlaku untuk satu tombol.
        if (shift || ctrl || alt) {
            shift = ctrl = alt = false;
            draw();
        }
    }

    private int modifiers() {
        int meta = 0;
        if (shift) meta |= KeyEvent.META_SHIFT_ON | KeyEvent.META_SHIFT_LEFT_ON;
        if (ctrl) meta |= KeyEvent.META_CTRL_ON | KeyEvent.META_CTRL_LEFT_ON;
        if (alt) meta |= KeyEvent.META_ALT_ON | KeyEvent.META_ALT_LEFT_ON;
        return meta;
    }

    private void type(char c) {
        KeyEvent[] events = map.getEvents(new char[] {c});
        if (events == null) return;
        if (!ctrl && !alt) {
            for (KeyEvent event : events) listener.key(event);
            return;
        }
        for (KeyEvent event : events) {
            if (!KeyEvent.isModifierKey(event.getKeyCode())) {
                send(event.getKeyCode());
                return;
            }
        }
    }

    private void send(int code) {
        sendKey(listener, code, modifiers());
    }

    static void sendKey(Listener listener, int code, int meta) {
        long now = SystemClock.uptimeMillis();
        for (int action : new int[] {KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP}) {
            listener.key(new KeyEvent(now, now, action, code, 0, meta,
                    KeyCharacterMap.VIRTUAL_KEYBOARD, 0));
        }
    }
}
