package com.tgbar.probe;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.IBinder;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Floating tuning panel (v2.4.6, her idea 2026-12-08 14:34;
 * full-coverage layout settled 14:43).
 *
 * The settings page made her switch back and forth between
 * the page and WeChat to judge a change; this panel removes
 * the trip: a TYPE_APPLICATION_OVERLAY window owned by this
 * app floats over WeChat, and every drag writes through the
 * exact same prefs -> provider -> module hot-update path the
 * settings page uses (v2.4.4), so the capsule under the
 * panel changes live while she watches it.
 *
 * Coverage is the whole settings page (14:43: "设置页有的
 * 都要能在面板里调"), organised as three collapsible
 * sections so the panel stays small: 颜色 (capsule tint and
 * indicator fill for the current light/dark mode -- the
 * v2.4.5 hue bar + shade bar + opacity slider -- plus the
 * blur radius) starts expanded; 大小 (capsule height, side
 * margin, bottom margin, indicator height) and 其他 (edge
 * opacity, shadow strength) start collapsed behind their
 * titles. All sliders write the same tuning keys with the
 * same ranges as the settings page. Favourites are not
 * here (no room; a colour dialled in here can be collected
 * from the settings page afterwards), but the colour-group
 * lock IS honoured: a locked group shows a lock tag and its
 * controls stay disabled, same as on the page. The size and
 * misc sections have no locks, matching the page.
 *
 * Lifecycle is hers to control: started from the settings
 * page, closed from the panel's own close button (which
 * stops the service). Nothing autostarts, nothing stays
 * resident. The only system setup is the one-time
 * "display over other apps" grant; the settings page entry
 * routes her to the system page when it is missing.
 *
 * Like the settings activity, this class references only
 * TgBarProbeModule's compile-time constants (javac inlines
 * them); the module class itself is never loaded here.
 */
public class TgBarOverlayService extends Service {

    // Same palette as the settings page.
    private static final int BG = Color.rgb(16, 16, 20);
    private static final int CARD = Color.rgb(30, 30, 36);
    private static final int TEXT = Color.rgb(238, 238, 242);
    private static final int SUBTEXT = Color.rgb(148, 148, 160);
    private static final int ACCENT = Color.rgb(122, 162, 247);
    private static final int CHIP_BORDER = Color.rgb(90, 90, 104);
    private static final String LOCK_SUFFIX = "_locked";

    // Tuning keys (literals; keep in sync with the module's
    // TUNING_KEYS, same rule as the settings activity).
    private static final String KEY_TINT_LIGHT_COLOR = "tint_light_color";
    private static final String KEY_TINT_LIGHT_ALPHA = "tint_light_alpha";
    private static final String KEY_TINT_DARK_COLOR = "tint_d_color";
    private static final String KEY_TINT_DARK_ALPHA = "tint_d_alpha";
    private static final String KEY_BLUR_DP_X10 = "blur_dp_x10";
    private static final String KEY_LENS_LIGHT_COLOR = "lens_light_color";
    private static final String KEY_LENS_LIGHT_ALPHA = "lens_light_alpha";
    private static final String KEY_LENS_DARK_COLOR = "lens_d_color";
    private static final String KEY_LENS_DARK_ALPHA = "lens_d_alpha";
    private static final String KEY_BAR_HEIGHT_DP_X10 = "bar_h_dp_x10";
    private static final String KEY_EDGE_MARGIN_DP_X10 = "edge_m_dp_x10";
    private static final String KEY_BOTTOM_DP_X10 = "bottom_dp_x10";
    private static final String KEY_LENS_HEIGHT_DP_X10 = "lens_h_dp_x10";
    private static final String KEY_EDGE_ALPHA_PCT = "edge_alpha_pct";
    private static final String KEY_SHADOW_ALPHA_PCT = "shadow_alpha_pct";
    private static final String KEY_GRADIENT_ON = "gradient_on";
    private static final String KEY_GRADIENT_DIR = "gradient_dir";
    private static final String KEY_GRADIENT_STRENGTH_PCT = "gradient_strength_pct";

    private SharedPreferences prefs;
    private WindowManager wm;
    private WindowManager.LayoutParams params;
    private View rootView;          // expanded panel
    private View bubbleView;        // collapsed round button
    private ScrollView scroll;
    private LinearLayout bodyBox;
    private TextView modeBtn;
    private boolean dark;
    private boolean added;

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "还没开悬浮窗权限，先在设置页开启",
                    Toast.LENGTH_LONG).show();
            stopSelf();
            return;
        }
        prefs = getSharedPreferences(
                TgBarProbeModule.PREFS_GROUP, Context.MODE_PRIVATE);
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        int night = getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK;
        dark = night == Configuration.UI_MODE_NIGHT_YES;

        int screenW = getResources().getDisplayMetrics().widthPixels;
        int screenH = getResources().getDisplayMetrics().heightPixels;
        int panelW = Math.round(screenW * 0.85f);

        rootView = buildPanel();
        bubbleView = buildBubble();

        params = new WindowManager.LayoutParams(
                panelW,
                WindowManager.LayoutParams.WRAP_CONTENT,
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                        ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                        : WindowManager.LayoutParams.TYPE_PHONE,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.START;
        params.x = Math.max(0, (screenW - panelW) / 2);
        // Upper part of the screen: the capsule she is tuning
        // sits at the bottom and must stay visible.
        params.y = Math.round(screenH * 0.08f);
        wm.addView(rootView, params);
        added = true;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        if (added && wm != null) {
            try {
                wm.removeViewImmediate(
                        bubbleView.getParent() != null ? bubbleView : rootView);
            } catch (Throwable ignored) {
                // Already gone; closing must never crash.
            }
            added = false;
        }
        super.onDestroy();
    }

    // ------------------------------------------------------------ data

    private int getInt(String key, int def) {
        try {
            return prefs.getInt(key, def);
        } catch (Throwable t) {
            return def;
        }
    }

    private void putInt(String key, int value) {
        prefs.edit().putInt(key, value).apply();
        try {
            getContentResolver().notifyChange(
                    TgBarSettingsProvider.TUNING_URI, null);
        } catch (Throwable ignored) {
            // The module's 1s poll picks the value up regardless.
        }
    }

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private static String fmtHex(int rgb) {
        return String.format("#%06X", rgb & 0xFFFFFF);
    }

    private static String fmtAlphaPct(int alpha) {
        return Math.round(alpha * 100f / 255f) + "%";
    }

    private static String fmtDp(int x10) {
        return x10 % 10 == 0
                ? (x10 / 10) + "dp"
                : (x10 / 10) + "." + (x10 % 10) + "dp";
    }

    // ------------------------------------------------------------ panel

    private View buildPanel() {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(BG);
        bg.setCornerRadius(dp(20));
        bg.setStroke(Math.max(1, dp(1) / 2), CHIP_BORDER);
        panel.setBackground(bg);
        panel.setPadding(dp(14), dp(10), dp(14), dp(12));

        // Header: drag handle + title + mode toggle + fold + close.
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(2), dp(2), 0, dp(6));
        TextView title = new TextView(this);
        title.setText("悬浮调参");
        title.setTextColor(TEXT);
        title.setTextSize(15.5f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        head.addView(title, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        modeBtn = headerBtn(dark ? "深色" : "浅色");
        modeBtn.setOnClickListener(v -> {
            dark = !dark;
            modeBtn.setText(dark ? "深色" : "浅色");
            colorSection.rebuild();
            fitScroll();
        });
        head.addView(modeBtn);
        TextView foldBtn = headerBtn("收起");
        foldBtn.setOnClickListener(v -> collapse());
        head.addView(foldBtn);
        TextView closeBtn = headerBtn("✕");
        closeBtn.setOnClickListener(v -> stopSelf());
        head.addView(closeBtn);
        attachDrag(head);
        panel.addView(head);

        scroll = new ScrollView(this);
        bodyBox = new LinearLayout(this);
        bodyBox.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(bodyBox, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        panel.addView(scroll);

        colorSection = new Section("颜色", true, box -> fillColorSection(box));
        bodyBox.addView(colorSection.view);
        Section sizeSection = new Section("大小", false, box -> fillSizeSection(box));
        bodyBox.addView(sizeSection.view);
        Section miscSection = new Section("其他", false, box -> fillMiscSection(box));
        bodyBox.addView(miscSection.view);
        fitScroll();
        return panel;
    }

    private Section colorSection;

    /** Keeps the scroll area no taller than ~58% of the
     * screen, and shorter when the expanded sections need
     * less room, so a mostly-collapsed panel stays small. */
    private void fitScroll() {
        if (scroll == null || bodyBox == null) return;
        bodyBox.post(() -> {
            int cap = Math.round(
                    getResources().getDisplayMetrics().heightPixels * 0.58f);
            int want = bodyBox.getHeight();
            ViewGroup.LayoutParams lp = scroll.getLayoutParams();
            int target = Math.min(want, cap);
            if (lp != null && lp.height != target && target > 0) {
                lp.height = target;
                scroll.setLayoutParams(lp);
                try {
                    wm.updateViewLayout(rootView, params);
                } catch (Throwable ignored) {
                }
            }
        });
    }

    private TextView headerBtn(String text) {
        TextView b = new TextView(this);
        b.setText(text);
        b.setTextColor(ACCENT);
        b.setTextSize(13.5f);
        b.setClickable(true);
        b.setPadding(dp(10), dp(6), dp(10), dp(6));
        return b;
    }

    /** Dragging the header moves the whole window. */
    private void attachDrag(View handle) {
        handle.setOnTouchListener(new View.OnTouchListener() {
            private int startX, startY;
            private float downX, downY;

            @Override
            public boolean onTouch(View v, MotionEvent ev) {
                // The header's buttons are children and consume
                // their own touches first; anything landing on
                // the title or the gaps reaches this listener,
                // which must consume DOWN or the MOVE stream
                // never arrives and the panel cannot be dragged.
                switch (ev.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        startX = params.x;
                        startY = params.y;
                        downX = ev.getRawX();
                        downY = ev.getRawY();
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        params.x = startX + Math.round(ev.getRawX() - downX);
                        params.y = startY + Math.round(ev.getRawY() - downY);
                        try {
                            wm.updateViewLayout(
                                    bubbleView.getParent() != null
                                            ? bubbleView : rootView,
                                    params);
                        } catch (Throwable ignored) {
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        return true;
                    default:
                        return false;
                }
            }
        });
    }

    private View buildBubble() {
        TextView bubble = new TextView(this);
        bubble.setText("调");
        bubble.setTextColor(TEXT);
        bubble.setTextSize(17f);
        bubble.setTypeface(Typeface.DEFAULT_BOLD);
        bubble.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(CARD);
        bg.setStroke(dp(1.2f), ACCENT);
        bubble.setBackground(bg);
        bubble.setOnClickListener(v -> expand());
        return bubble;
    }

    private void collapse() {
        try {
            wm.removeViewImmediate(rootView);
            params.width = dp(52);
            params.height = dp(52);
            wm.addView(bubbleView, params);
        } catch (Throwable ignored) {
        }
    }

    private void expand() {
        try {
            wm.removeViewImmediate(bubbleView);
            int screenW = getResources().getDisplayMetrics().widthPixels;
            params.width = Math.round(screenW * 0.85f);
            params.height = WindowManager.LayoutParams.WRAP_CONTENT;
            wm.addView(rootView, params);
            fitScroll();
        } catch (Throwable ignored) {
        }
    }

    // ------------------------------------------------------------ sections

    private interface SectionFiller {
        void fill(LinearLayout box);
    }

    /**
     * One collapsible section: a title row (name + ▸/▾) and
     * a content box that is rebuilt by its filler whenever
     * the mode toggle needs fresh values. Tapping the title
     * folds or unfolds the content; the panel's scroll area
     * re-fits afterwards.
     */
    private final class Section {
        final LinearLayout view;
        private final LinearLayout content;
        private final TextView arrow;
        private final SectionFiller filler;
        private boolean open;

        Section(String title, boolean startOpen, SectionFiller filler) {
            this.filler = filler;
            this.open = startOpen;
            view = new LinearLayout(TgBarOverlayService.this);
            view.setOrientation(LinearLayout.VERTICAL);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(CARD);
            bg.setCornerRadius(dp(14));
            view.setBackground(bg);
            LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            vlp.setMargins(0, dp(8), 0, 0);
            view.setLayoutParams(vlp);

            LinearLayout head = new LinearLayout(TgBarOverlayService.this);
            head.setOrientation(LinearLayout.HORIZONTAL);
            head.setGravity(Gravity.CENTER_VERTICAL);
            head.setPadding(dp(14), dp(11), dp(14), dp(11));
            head.setClickable(true);
            TextView name = new TextView(TgBarOverlayService.this);
            name.setText(title);
            name.setTextColor(TEXT);
            name.setTextSize(15f);
            name.setTypeface(Typeface.DEFAULT_BOLD);
            head.addView(name, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            arrow = new TextView(TgBarOverlayService.this);
            arrow.setTextColor(SUBTEXT);
            arrow.setTextSize(14f);
            head.addView(arrow);
            head.setOnClickListener(v -> {
                open = !open;
                applyOpen();
                fitScroll();
            });
            view.addView(head);

            content = new LinearLayout(TgBarOverlayService.this);
            content.setOrientation(LinearLayout.VERTICAL);
            content.setPadding(dp(14), 0, dp(14), dp(10));
            view.addView(content);
            rebuild();
            applyOpen();
        }

        void rebuild() {
            content.removeAllViews();
            filler.fill(content);
        }

        private void applyOpen() {
            content.setVisibility(open ? View.VISIBLE : View.GONE);
            arrow.setText(open ? "▾" : "▸");
        }
    }

    private void fillColorSection(LinearLayout box) {
        ColorPair tint = dark
                ? new ColorPair("胶囊染色", KEY_TINT_DARK_COLOR, KEY_TINT_DARK_ALPHA,
                        TgBarProbeModule.DEF_TINT_DARK_COLOR,
                        TgBarProbeModule.DEF_TINT_DARK_ALPHA)
                : new ColorPair("胶囊染色", KEY_TINT_LIGHT_COLOR, KEY_TINT_LIGHT_ALPHA,
                        TgBarProbeModule.DEF_TINT_LIGHT_COLOR,
                        TgBarProbeModule.DEF_TINT_LIGHT_ALPHA);
        box.addView(tint.view);
        ColorPair lens = dark
                ? new ColorPair("选中指示器", KEY_LENS_DARK_COLOR, KEY_LENS_DARK_ALPHA,
                        TgBarProbeModule.DEF_LENS_DARK_COLOR,
                        TgBarProbeModule.DEF_LENS_DARK_ALPHA)
                : new ColorPair("选中指示器", KEY_LENS_LIGHT_COLOR, KEY_LENS_LIGHT_ALPHA,
                        TgBarProbeModule.DEF_LENS_LIGHT_COLOR,
                        TgBarProbeModule.DEF_LENS_LIGHT_ALPHA);
        box.addView(lens.view);
        box.addView(new PanelSlider(
                "模糊半径", KEY_BLUR_DP_X10,
                TgBarProbeModule.DEF_BLUR_DP_X10,
                0, 90, p -> p * 5, x10 -> (x10 + 2) / 5,
                TgBarOverlayService::fmtDp).view);
        // v2.4.7 gradient option (task: the panel carries it
        // in the colour section). The three values are global
        // (not per light/dark mode -- the gradient rides on
        // whichever tint the theme selects), so the mode
        // toggle does not change what these show.
        box.addView(new ToggleRow(
                "渐变", KEY_GRADIENT_ON, TgBarProbeModule.DEF_GRADIENT_ON,
                "开", "关").view);
        box.addView(new ToggleRow(
                "渐变方向", KEY_GRADIENT_DIR, TgBarProbeModule.DEF_GRADIENT_DIR,
                "上暗下亮", "上亮下暗").view);
        box.addView(new PanelSlider(
                "渐变强度", KEY_GRADIENT_STRENGTH_PCT,
                TgBarProbeModule.DEF_GRADIENT_STRENGTH_PCT,
                0, 40, p -> p, v -> v, v -> v + "%").view);
        TextView hint = new TextView(this);
        hint.setText("调好的颜色回设置页可以收藏；锁定的组在这里也不能调");
        hint.setTextColor(SUBTEXT);
        hint.setTextSize(12f);
        hint.setPadding(dp(2), dp(8), dp(2), dp(2));
        box.addView(hint);
    }

    private void fillSizeSection(LinearLayout box) {
        box.addView(new PanelSlider(
                "胶囊高度", KEY_BAR_HEIGHT_DP_X10,
                TgBarProbeModule.DEF_BAR_HEIGHT_DP_X10,
                0, 56, p -> 440 + p * 5, x10 -> (x10 - 440 + 2) / 5,
                TgBarOverlayService::fmtDp).view);
        box.addView(new PanelSlider(
                "左右边距", KEY_EDGE_MARGIN_DP_X10,
                TgBarProbeModule.DEF_EDGE_MARGIN_DP_X10,
                0, 80, p -> 80 + p * 5, x10 -> (x10 - 80 + 2) / 5,
                TgBarOverlayService::fmtDp).view);
        box.addView(new PanelSlider(
                "底部边距", KEY_BOTTOM_DP_X10,
                TgBarProbeModule.DEF_BOTTOM_DP_X10,
                0, 80, p -> 80 + p * 5, x10 -> (x10 - 80 + 2) / 5,
                TgBarOverlayService::fmtDp).view);
        box.addView(new PanelSlider(
                "指示器高度", KEY_LENS_HEIGHT_DP_X10,
                TgBarProbeModule.DEF_LENS_HEIGHT_DP_X10,
                0, 48, p -> 300 + p * 5, x10 -> (x10 - 300 + 2) / 5,
                TgBarOverlayService::fmtDp).view);
    }

    private void fillMiscSection(LinearLayout box) {
        box.addView(new PanelSlider(
                "描边不透明度", KEY_EDGE_ALPHA_PCT,
                TgBarProbeModule.DEF_EDGE_ALPHA_PCT,
                0, 200, p -> p, v -> v, v -> v + "%").view);
        box.addView(new PanelSlider(
                "阴影强度", KEY_SHADOW_ALPHA_PCT,
                TgBarProbeModule.DEF_SHADOW_ALPHA_PCT,
                0, 300, p -> p, v -> v, v -> v + "%").view);
    }

    // ------------------------------------------------------------ widgets

    private interface IntMap {
        int apply(int v);
    }

    private interface StrMap {
        String apply(int v);
    }

    /**
     * A two-state row for the panel's int toggles (v2.4.7
     * gradient on/off and direction): a label and a tappable
     * state chip showing the CURRENT state's label; tapping
     * flips the stored int (0 <-> 1) through the same putInt
     * path as every other panel control. The constructor
     * takes (oneLabel, zeroLabel): the label shown when the
     * stored value is 1, and when it is 0. Callers: gradient
     * on/off = ("开", "关"); gradient direction =
     * ("上暗下亮", "上亮下暗") because dir 0 is the
     * top-light default and dir 1 its reverse.
     */
    private final class ToggleRow {
        final LinearLayout view;
        private final TextView stateView;
        private int value;

        ToggleRow(String label, final String key, int def,
                  String oneLabel, String zeroLabel) {
            value = getInt(key, def) == 1 ? 1 : 0;
            view = new LinearLayout(TgBarOverlayService.this);
            view.setOrientation(LinearLayout.HORIZONTAL);
            view.setGravity(Gravity.CENTER_VERTICAL);
            view.setPadding(0, dp(9), 0, dp(3));
            TextView name = new TextView(TgBarOverlayService.this);
            name.setText(label);
            name.setTextColor(TEXT);
            name.setTextSize(14.5f);
            view.addView(name, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            stateView = new TextView(TgBarOverlayService.this);
            stateView.setTextColor(ACCENT);
            stateView.setTextSize(13.5f);
            stateView.setClickable(true);
            stateView.setPadding(dp(10), dp(6), dp(10), dp(6));
            stateView.setText(value == 1 ? oneLabel : zeroLabel);
            stateView.setOnClickListener(v -> {
                value = value == 1 ? 0 : 1;
                putInt(key, value);
                stateView.setText(value == 1 ? oneLabel : zeroLabel);
            });
            view.addView(stateView);
        }
    }

    /**
     * One labelled slider row writing a tuning key directly.
     * Progress and semantic value are related by the two
     * maps, exactly as the settings page's SliderRow
     * (half-dp steps for the x10-dp keys, identity for the
     * percentage keys); the sink is putInt on the key.
     * Programmatic initialisation never writes.
     */
    private final class PanelSlider {
        final LinearLayout view;

        PanelSlider(String label, final String key, int def,
                    int progressMin, int progressMax,
                    final IntMap toValue, IntMap toProgress,
                    final StrMap format) {
            int initial = getInt(key, def);
            view = new LinearLayout(TgBarOverlayService.this);
            view.setOrientation(LinearLayout.VERTICAL);
            view.setPadding(0, dp(7), 0, dp(1));

            LinearLayout head = new LinearLayout(TgBarOverlayService.this);
            head.setOrientation(LinearLayout.HORIZONTAL);
            head.setGravity(Gravity.CENTER_VERTICAL);
            TextView name = new TextView(TgBarOverlayService.this);
            name.setText(label);
            name.setTextColor(TEXT);
            name.setTextSize(14.5f);
            head.addView(name, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            final TextView val = new TextView(TgBarOverlayService.this);
            val.setTextColor(SUBTEXT);
            val.setTextSize(13f);
            val.setText(format.apply(initial));
            head.addView(val);
            view.addView(head);

            SeekBar bar = new SeekBar(TgBarOverlayService.this);
            bar.setMax(progressMax - progressMin);
            final boolean[] binding = {true};
            bar.setProgress(toProgress.apply(initial) - progressMin);
            binding[0] = false;
            bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                    if (binding[0]) return;
                    int value = toValue.apply(progress + progressMin);
                    val.setText(format.apply(value));
                    if (fromUser) putInt(key, value);
                }

                @Override
                public void onStartTrackingTouch(SeekBar sb) {
                }

                @Override
                public void onStopTrackingTouch(SeekBar sb) {
                }
            });
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            blp.setMargins(-dp(8), 0, -dp(8), 0);
            bar.setLayoutParams(blp);
            view.addView(bar);
        }
    }

    /**
     * Compact colour + opacity group for the panel: header
     * (name, readout, preview chip, lock tag when locked),
     * hue bar, shade bar, opacity slider. Same HSV semantics
     * as the settings page's ColorGroup (v2.4.5), including
     * the WYSIWYG shade path; same prefs keys, same write
     * path. A group locked on the settings page is locked
     * here too: controls disabled and dimmed.
     */
    private final class ColorPair {
        final LinearLayout view;
        private final String colorKey;
        private final String alphaKey;
        private int rgb;
        private int alpha;
        private final boolean locked;
        private final float[] hsv = new float[3];
        private final GradientDrawable chipBg = new GradientDrawable();
        private final TextView hexView;
        private final PanelBar hueBar;
        private final PanelBar shadeBar;
        private final SeekBar alphaBar;
        private final java.util.ArrayList<DotView> quickDots =
                new java.util.ArrayList<>();

        ColorPair(String title, String colorKey, String alphaKey,
                  int defColor, int defAlpha) {
            this.colorKey = colorKey;
            this.alphaKey = alphaKey;
            rgb = getInt(colorKey, defColor) & 0xFFFFFF;
            alpha = getInt(alphaKey, defAlpha);
            locked = prefs.getBoolean(colorKey + LOCK_SUFFIX, false);
            Color.colorToHSV(0xFF000000 | rgb, hsv);

            LinearLayout wrap = new LinearLayout(TgBarOverlayService.this);
            wrap.setOrientation(LinearLayout.VERTICAL);
            wrap.setPadding(0, dp(4), 0, dp(2));
            view = wrap;

            LinearLayout head = new LinearLayout(TgBarOverlayService.this);
            head.setOrientation(LinearLayout.HORIZONTAL);
            head.setGravity(Gravity.CENTER_VERTICAL);
            TextView name = new TextView(TgBarOverlayService.this);
            name.setText(title);
            name.setTextColor(TEXT);
            name.setTextSize(14.5f);
            head.addView(name, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            if (locked) {
                TextView lockTag = new TextView(TgBarOverlayService.this);
                lockTag.setText("🔒已锁定");
                lockTag.setTextColor(SUBTEXT);
                lockTag.setTextSize(12f);
                head.addView(lockTag);
            }
            hexView = new TextView(TgBarOverlayService.this);
            hexView.setTextColor(SUBTEXT);
            hexView.setTextSize(12.5f);
            head.addView(hexView);
            View chip = new View(TgBarOverlayService.this);
            chipBg.setCornerRadius(dp(8));
            chipBg.setStroke(Math.max(1, dp(1) / 2), CHIP_BORDER);
            chip.setBackground(chipBg);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(dp(26), dp(26));
            clp.setMargins(dp(8), 0, 0, 0);
            chip.setLayoutParams(clp);
            head.addView(chip);
            wrap.addView(head);

            // Quick achromatic dots (v2.4.8): white / grey /
            // black in one tap, mirroring the settings page --
            // the hue bar has no white and the shade path
            // cannot land on a pure grey. Locked groups show
            // them disabled and dimmed, like the bars.
            LinearLayout quickRow = new LinearLayout(TgBarOverlayService.this);
            quickRow.setOrientation(LinearLayout.HORIZONTAL);
            quickRow.setGravity(Gravity.CENTER_VERTICAL);
            quickRow.setPadding(0, dp(5), 0, dp(1));
            TextView quickLabel = new TextView(TgBarOverlayService.this);
            quickLabel.setText("快捷");
            quickLabel.setTextColor(SUBTEXT);
            quickLabel.setTextSize(12f);
            quickLabel.setPadding(0, 0, dp(8), 0);
            quickRow.addView(quickLabel);
            final int[] quickValues = {0xFFFFFF, 0x8A8A8A, 0x000000};
            final String[] quickNames = {"白", "灰", "黑"};
            for (int i = 0; i < quickValues.length; i++) {
                final int value = quickValues[i];
                DotView dot = new DotView(value, quickNames[i]);
                dot.setOnClickListener(v -> {
                    if (locked) return;
                    applyAchromatic(value);
                });
                LinearLayout.LayoutParams dlp =
                        new LinearLayout.LayoutParams(dp(30), dp(30));
                dlp.setMargins(0, 0, dp(4), 0);
                quickRow.addView(dot, dlp);
                quickDots.add(dot);
            }
            wrap.addView(quickRow);

            hueBar = new PanelBar(true);
            hueBar.listener = p -> {
                hsv[0] = Math.min(p * 360f, 359.9f);
                rgb = Color.HSVToColor(hsv) & 0xFFFFFF;
                writeColor();
            };
            wrap.addView(barLabel("色相"));
            wrap.addView(hueBar, barLp());

            shadeBar = new PanelBar(false);
            shadeBar.listener = p -> {
                if (p <= 0.5f) {
                    hsv[1] = p * 2f;
                    hsv[2] = 1f;
                } else {
                    hsv[1] = 1f;
                    hsv[2] = 1f - (p - 0.5f) * 2f;
                }
                rgb = Color.HSVToColor(hsv) & 0xFFFFFF;
                writeColor();
            };
            wrap.addView(barLabel("明暗"));
            wrap.addView(shadeBar, barLp());

            LinearLayout aHead = new LinearLayout(TgBarOverlayService.this);
            aHead.setOrientation(LinearLayout.HORIZONTAL);
            aHead.setGravity(Gravity.CENTER_VERTICAL);
            aHead.setPadding(0, dp(4), 0, 0);
            TextView aName = new TextView(TgBarOverlayService.this);
            aName.setText("不透明度");
            aName.setTextColor(TEXT);
            aName.setTextSize(14.5f);
            aHead.addView(aName);
            wrap.addView(aHead);
            alphaBar = new SeekBar(TgBarOverlayService.this);
            alphaBar.setMax(255);
            alphaBar.setProgress(alpha);
            alphaBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                    if (fromUser) {
                        alpha = progress;
                        putInt(alphaKey, alpha);
                        refreshChip();
                    }
                }

                @Override
                public void onStartTrackingTouch(SeekBar sb) {
                }

                @Override
                public void onStopTrackingTouch(SeekBar sb) {
                }
            });
            LinearLayout.LayoutParams ablp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            ablp.setMargins(-dp(8), 0, -dp(8), 0);
            alphaBar.setLayoutParams(ablp);
            wrap.addView(alphaBar);

            if (locked) {
                hueBar.setEnabled(false);
                shadeBar.setEnabled(false);
                alphaBar.setEnabled(false);
                alphaBar.setAlpha(0.4f);
                for (DotView d : quickDots) {
                    d.setEnabled(false);
                    d.setAlpha(0.4f);
                }
            }
            refreshChip();
        }

        private TextView barLabel(String text) {
            TextView label = new TextView(TgBarOverlayService.this);
            label.setText(text);
            label.setTextColor(TEXT);
            label.setTextSize(13.5f);
            label.setPadding(0, dp(6), 0, 0);
            return label;
        }

        private LinearLayout.LayoutParams barLp() {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(32));
            lp.setMargins(0, dp(1), 0, dp(2));
            return lp;
        }

        private float shadePos() {
            if (hsv[1] <= 0.02f) return 1f - hsv[2];
            if (hsv[2] >= 0.995f) return hsv[1] / 2f;
            return 0.5f + (1f - hsv[2]) / 2f;
        }

        private void refreshChip() {
            chipBg.setColor((alpha << 24) | rgb);
            hexView.setText(fmtHex(rgb) + " · " + fmtAlphaPct(alpha));
            hueBar.setState(hsv[0] / 360f,
                    Color.HSVToColor(new float[]{hsv[0], 1f, 1f}));
            shadeBar.setHue(hsv[0]);
            shadeBar.setState(shadePos(), 0xFF000000 | rgb);
            for (DotView d : quickDots) d.refreshPicked();
        }

        /** Applies one of the achromatic quick dots, same
         * semantics as the settings page: the current hue is
         * preserved (an achromatic colour has no hue), the
         * shade thumb parks at the brightness-matched
         * position via shadePos(). */
        private void applyAchromatic(int value) {
            float keepHue = hsv[0];
            rgb = value;
            Color.colorToHSV(0xFF000000 | rgb, hsv);
            hsv[0] = keepHue;
            writeColor();
        }

        private void writeColor() {
            putInt(colorKey, rgb);
            refreshChip();
        }

        /**
         * One quick-dot circle (v2.4.8): filled disc in its
         * colour with a hairline border (so the white dot
         * stays visible), plus an accent ring when it equals
         * this pair's current colour. Mirrors the settings
         * page's SwatchView drawing.
         */
        private final class DotView extends View {
            private final int value;
            private final android.graphics.Paint paint =
                    new android.graphics.Paint(
                            android.graphics.Paint.ANTI_ALIAS_FLAG);

            DotView(int value, String label) {
                super(TgBarOverlayService.this);
                this.value = value;
                setContentDescription(label);
                setClickable(true);
            }

            void refreshPicked() {
                invalidate();
            }

            @Override
            protected void onDraw(android.graphics.Canvas canvas) {
                float cx = getWidth() / 2f;
                float cy = getHeight() / 2f;
                float outer = Math.min(cx, cy);
                if (value == rgb) {
                    paint.setStyle(android.graphics.Paint.Style.STROKE);
                    paint.setStrokeWidth(dp(2.5f));
                    paint.setColor(ACCENT);
                    canvas.drawCircle(cx, cy, outer - dp(2f), paint);
                }
                paint.setStyle(android.graphics.Paint.Style.FILL);
                paint.setColor(0xFF000000 | value);
                canvas.drawCircle(cx, cy, outer - dp(5f), paint);
                paint.setStyle(android.graphics.Paint.Style.STROKE);
                paint.setStrokeWidth(Math.max(1, dp(1) / 2));
                paint.setColor(CHIP_BORDER);
                canvas.drawCircle(cx, cy, outer - dp(5f), paint);
            }
        }
    }

    /** Position callback for PanelBar (same pattern as the
     * settings page: declared at class level because an
     * inner class may not declare interfaces). */
    private interface BarListener {
        void onInput(float p);
    }

    /**
     * The v2.4.5 gradient drag bar, re-based on a plain
     * Context so the overlay service can use it: hue mode
     * draws the full rainbow; shade mode draws white -> pure
     * hue -> black and is redrawn when the hue moves. Touch
     * reports through {@link #listener}; programmatic sync
     * through {@link #setState} never fires it.
     */
    private final class PanelBar extends View {
        private final boolean hueMode;
        private final android.graphics.Paint paint =
                new android.graphics.Paint(
                        android.graphics.Paint.ANTI_ALIAS_FLAG);
        private float pos;
        private float hue;
        private int thumbColor = 0xFFFFFFFF;
        BarListener listener;

        PanelBar(boolean hueMode) {
            super(TgBarOverlayService.this);
            this.hueMode = hueMode;
            setClickable(true);
        }

        void setState(float p, int thumbColor) {
            pos = Math.max(0f, Math.min(1f, p));
            this.thumbColor = thumbColor;
            invalidate();
        }

        void setHue(float h) {
            hue = h;
            invalidate();
        }

        @Override
        public void setEnabled(boolean enabled) {
            super.setEnabled(enabled);
            setAlpha(enabled ? 1f : 0.4f);
        }

        private float trackLeft() {
            return dp(11);
        }

        private float trackRight() {
            return getWidth() - dp(11);
        }

        private void handleTouch(float x) {
            float l = trackLeft();
            float r = trackRight();
            if (r <= l) return;
            pos = Math.max(0f, Math.min(1f, (x - l) / (r - l)));
            invalidate();
            if (listener != null) listener.onInput(pos);
        }

        @Override
        public boolean onTouchEvent(MotionEvent ev) {
            if (!isEnabled()) return false;
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    if (getParent() != null) {
                        getParent().requestDisallowInterceptTouchEvent(true);
                    }
                    handleTouch(ev.getX());
                    return true;
                case MotionEvent.ACTION_MOVE:
                    handleTouch(ev.getX());
                    return true;
                case MotionEvent.ACTION_UP:
                    if (getParent() != null) {
                        getParent().requestDisallowInterceptTouchEvent(false);
                    }
                    performClick();
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    if (getParent() != null) {
                        getParent().requestDisallowInterceptTouchEvent(false);
                    }
                    return true;
                default:
                    return super.onTouchEvent(ev);
            }
        }

        @Override
        public boolean performClick() {
            super.performClick();
            return true;
        }

        @Override
        protected void onDraw(android.graphics.Canvas canvas) {
            float l = trackLeft();
            float r = trackRight();
            float cy = getHeight() / 2f;
            float half = dp(9);
            int[] colors;
            float[] stops;
            if (hueMode) {
                colors = new int[]{
                        0xFFFF0000, 0xFFFFFF00, 0xFF00FF00, 0xFF00FFFF,
                        0xFF0000FF, 0xFFFF00FF, 0xFFFF0000};
                stops = null;
            } else {
                int pure = Color.HSVToColor(new float[]{hue, 1f, 1f});
                colors = new int[]{0xFFFFFFFF, pure, 0xFF000000};
                stops = new float[]{0f, 0.5f, 1f};
            }
            paint.setStyle(android.graphics.Paint.Style.FILL);
            paint.setShader(new android.graphics.LinearGradient(
                    l, 0, r, 0, colors, stops,
                    android.graphics.Shader.TileMode.CLAMP));
            canvas.drawRoundRect(
                    new android.graphics.RectF(l, cy - half, r, cy + half),
                    half, half, paint);
            paint.setShader(null);
            paint.setStyle(android.graphics.Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(1, dp(1) / 2));
            paint.setColor(CHIP_BORDER);
            canvas.drawRoundRect(
                    new android.graphics.RectF(l, cy - half, r, cy + half),
                    half, half, paint);

            float cx = l + pos * (r - l);
            float thumbR = dp(11);
            paint.setStyle(android.graphics.Paint.Style.FILL);
            paint.setColor(0xFFFFFFFF);
            canvas.drawCircle(cx, cy, thumbR, paint);
            paint.setColor(thumbColor);
            canvas.drawCircle(cx, cy, thumbR - dp(3.5f), paint);
            paint.setStyle(android.graphics.Paint.Style.STROKE);
            paint.setStrokeWidth(dp(1.2f));
            paint.setColor(CHIP_BORDER);
            canvas.drawCircle(cx, cy, thumbR, paint);
        }
    }
}
