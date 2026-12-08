package com.tgbar.probe;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

/**
 * TgBar settings page.
 *
 * v2.2.1: the bar-style picker (system glass vs Telegram
 * frost). The choice is written to this app's
 * SharedPreferences; TgBarSettingsProvider serves it to the
 * module inside WeChat, which polls it (ContentObserver +
 * ~1s ticker). This page never writes through the provider --
 * it IS the provider's app.
 *
 * v2.4.7: the style picker is REMOVED -- the Telegram frost
 * style is gone and the system glass is the only material.
 * In its place this page gains the gradient section
 * (on/off, direction, strength) that layers a linear shade
 * over the sys-glass tint; the three gradient values are
 * ordinary tuning keys through the same channel.
 *
 * v2.4.4 ("parameter-open" build, her call 2026-12-08 13:59):
 * the values that used to be frozen at build time after a
 * sampling session are sliders here instead -- capsule tint
 * (colour + opacity, light/dark), blur radius, indicator fill
 * (colour + opacity, light/dark), capsule height, side and
 * bottom margins, indicator height, edge-light opacity and
 * shadow strength. She tunes them live on her own phone; the
 * module hot-applies every one of them to the running dock
 * (see BUILD-NOTES for the per-item notes and the "values to
 * reclaim" table where her final picks get recorded before a
 * later build freezes them again). Defaults are the v2.4.3
 * shipped values, except the indicator fill, which starts
 * translucent (her 13:52 direction: the v2.4.3 opaque solid
 * read dirty against the capsule).
 *
 * v2.4.5 (her feedback 2026-12-08 14:18, refined 14:20
 * and 14:22): the R/G/B channel sliders were unusable for
 * her ("不会调"), so each colour group now works the way
 * design apps do: a rainbow hue bar and a shade bar
 * (white -> pure hue -> black, redrawn with the current
 * hue) that together reach any colour. There is no preset
 * palette -- instead she keeps her own favourites: a
 * "收藏当前颜色" button per group saves the dialled-in
 * colour into one shared favourites list (this app's local
 * prefs only, never the tuning channel); favourite
 * swatches sit at the top of every group, tap applies to
 * that group, long-press deletes. A per-group lock switch
 * freezes that group's hue bar, shade bar and opacity
 * slider so a finished colour cannot be knocked by a stray
 * touch. Internally the bars drive HSV, converted to the
 * same RGB int the v2.4.4 keys have always carried, so a
 * stored colour is fully preserved and adjustable -- no
 * value is ever silently dropped. Keys, defaults, ranges
 * and the hot-update path are exactly v2.4.4's; only this
 * page's colour widgets changed.
 *
 * v2.4.6 (her idea 2026-12-08 14:34): a "悬浮调参" entry
 * that starts TgBarOverlayService -- a floating panel over
 * WeChat carrying the two current-mode colour groups and
 * the blur slider -- and switches her into WeChat to use
 * it. Without the overlay grant the entry routes to the
 * system permission page instead. Nothing else on this
 * page changed.
 *
 * v2.4.9 (her report 2026-12-08 15:44): "恢复默认" used to
 * remove every tuning key, including the colour and alpha
 * of groups she had LOCKED -- the lock froze the sliders
 * but not the reset. resetTuning() now skips the colour
 * and alpha keys of every locked group (each group judged
 * by its own lock pref), resets everything else as
 * before, and says what it did in a Toast ("N 个锁定组未
 * 动", or "全部颜色组已锁定，未重置颜色" when all four
 * are locked). Lock states themselves and the favourites
 * list stay untouched, as before.
 *
 * The look deliberately echoes FlClash's settings screens
 * (the app she picked as her UI reference): near-black page,
 * slightly lighter rounded cards, one accent colour, rows
 * with a title and a muted subtitle, section labels in small
 * muted caps above each card.
 *
 * Like TgBarSettingsProvider, this class must never load
 * TgBarProbeModule: only its compile-time constants
 * (the KEY, DEF and STYLE constants) are referenced, which
 * javac inlines.
 * The tuning key list below is therefore duplicated as
 * literals; keep it in sync with the module's TUNING_KEYS.
 */
public class TgBarSettingsActivity extends Activity {

    // Page palette (FlClash dark settings, matched by eye).
    private static final int BG = Color.rgb(16, 16, 20);
    private static final int CARD = Color.rgb(30, 30, 36);
    private static final int TEXT = Color.rgb(238, 238, 242);
    private static final int SUBTEXT = Color.rgb(148, 148, 160);
    private static final int ACCENT = Color.rgb(122, 162, 247);
    private static final int DIVIDER = Color.rgb(52, 52, 62);
    private static final int CHIP_BORDER = Color.rgb(90, 90, 104);

    // Favourites (v2.4.5): one shared list for all four
    // colour groups, kept in this app's local prefs as a
    // comma-joined RGB list (order preserved, capped). It is
    // deliberately NOT a tuning key: the module in WeChat
    // never sees it, and "恢复默认" (which removes only
    // ALL_TUNING_KEYS) leaves favourites and locks alone.
    private static final String KEY_FAV_COLORS = "fav_color_list";
    private static final int FAV_MAX = 24;
    // Per-group lock pref key suffix: colorKey + this.
    private static final String LOCK_SUFFIX = "_locked";

    private final java.util.ArrayList<ColorGroup> colorGroups =
            new java.util.ArrayList<>();

    private java.util.ArrayList<Integer> loadFavorites() {
        java.util.ArrayList<Integer> out = new java.util.ArrayList<>();
        String raw = prefs.getString(KEY_FAV_COLORS, "");
        if (raw != null && !raw.isEmpty()) {
            for (String part : raw.split(",")) {
                try {
                    out.add(Integer.parseInt(part) & 0xFFFFFF);
                } catch (NumberFormatException ignored) {
                    // A corrupt entry is skipped, never fatal.
                }
            }
        }
        return out;
    }

    private void saveFavorites(java.util.ArrayList<Integer> favs) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < favs.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(favs.get(i));
        }
        prefs.edit().putString(KEY_FAV_COLORS, sb.toString()).apply();
    }

    /** Adds rgb to the shared favourites (deduplicated,
     * capped); returns false when it was already there or
     * the list is full. Refreshes every group's row. */
    private boolean addFavorite(int rgb) {
        java.util.ArrayList<Integer> favs = loadFavorites();
        if (favs.contains(rgb & 0xFFFFFF) || favs.size() >= FAV_MAX) {
            return false;
        }
        favs.add(rgb & 0xFFFFFF);
        saveFavorites(favs);
        for (ColorGroup g : colorGroups) g.rebuildFavorites();
        return true;
    }

    private void deleteFavorite(int rgb) {
        java.util.ArrayList<Integer> favs = loadFavorites();
        favs.remove(Integer.valueOf(rgb & 0xFFFFFF));
        saveFavorites(favs);
        for (ColorGroup g : colorGroups) g.rebuildFavorites();
    }

    // Tuning keys (literals; see the class comment).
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
    private static final String[] ALL_TUNING_KEYS = {
            KEY_TINT_LIGHT_COLOR, KEY_TINT_LIGHT_ALPHA,
            KEY_TINT_DARK_COLOR, KEY_TINT_DARK_ALPHA,
            KEY_BLUR_DP_X10,
            KEY_LENS_LIGHT_COLOR, KEY_LENS_LIGHT_ALPHA,
            KEY_LENS_DARK_COLOR, KEY_LENS_DARK_ALPHA,
            KEY_BAR_HEIGHT_DP_X10, KEY_EDGE_MARGIN_DP_X10,
            KEY_BOTTOM_DP_X10, KEY_LENS_HEIGHT_DP_X10,
            KEY_EDGE_ALPHA_PCT, KEY_SHADOW_ALPHA_PCT,
            KEY_GRADIENT_ON, KEY_GRADIENT_DIR, KEY_GRADIENT_STRENGTH_PCT,
    };

    // The four colour groups as (colour key, alpha key)
    // pairs, in page order. v2.4.9: "恢复默认" consults each
    // group's own lock pref (colourKey + LOCK_SUFFIX) and
    // leaves a locked group's pair in place.
    private static final String[][] COLOR_GROUP_KEYS = {
            {KEY_TINT_LIGHT_COLOR, KEY_TINT_LIGHT_ALPHA},
            {KEY_TINT_DARK_COLOR, KEY_TINT_DARK_ALPHA},
            {KEY_LENS_LIGHT_COLOR, KEY_LENS_LIGHT_ALPHA},
            {KEY_LENS_DARK_COLOR, KEY_LENS_DARK_ALPHA},
    };

    private SharedPreferences prefs;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences(
                TgBarProbeModule.PREFS_GROUP, Context.MODE_PRIVATE);
        setContentView(buildUi());
    }

    // ------------------------------------------------------------ data

    private int getInt(String key, int def) {
        try {
            return prefs.getInt(key, def);
        } catch (Throwable t) {
            return def;   // a mistyped stored value never wedges the page
        }
    }

    private void putInt(String key, int value) {
        prefs.edit().putInt(key, value).apply();
        // The provider's prefs listener re-broadcasts this as
        // notifyChange on both URIs; this direct call is the
        // belt to those suspenders (same pattern as the style
        // write below).
        try {
            getContentResolver().notifyChange(
                    TgBarSettingsProvider.TUNING_URI, null);
        } catch (Throwable ignored) {
            // The module's 1s poll picks the value up regardless.
        }
    }

    // v2.4.7: the bar-style picker is gone (the Telegram
    // frost style was removed; the system glass is the only
    // material). The gradient option's on/off and direction
    // are plain tuning ints written through putInt, picked
    // with the same OptionRow widget the style picker used.
    private void selectGradient(boolean on, OptionRow onRow, OptionRow offRow) {
        putInt(KEY_GRADIENT_ON, on ? 1 : 0);
        onRow.setPicked(on);
        offRow.setPicked(!on);
    }

    private void selectGradientDir(int dir, OptionRow ldRow, OptionRow dlRow) {
        putInt(KEY_GRADIENT_DIR, dir);
        ldRow.setPicked(dir == 0);
        dlRow.setPicked(dir == 1);
    }

    /**
     * v2.4.6: the floating panel entry. With the overlay
     * grant in place it starts TgBarOverlayService and hands
     * her straight over to WeChat, where the panel floats;
     * without it, it routes to the system overlay-permission
     * page for this app (the one manual step -- on her phone
     * the grant was applied directly during the v2.4.6 build,
     * so this branch is a fallback for a fresh install).
     */
    private void openOverlayPanel() {
        if (Settings.canDrawOverlays(this)) {
            startService(new Intent(this, TgBarOverlayService.class));
            Intent wx = getPackageManager()
                    .getLaunchIntentForPackage("com.tencent.mm");
            if (wx != null) {
                startActivity(wx);
            }
        } else {
            android.widget.Toast.makeText(this,
                    "先给「TgBar 胶囊底栏」打开「显示悬浮窗」，再回来点一次",
                    android.widget.Toast.LENGTH_LONG).show();
            try {
                startActivity(new Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName())));
            } catch (Throwable t) {
                startActivity(new Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION));
            }
        }
    }

    private void resetTuning() {
        // v2.4.9: a locked colour group keeps its colour and
        // alpha -- the lock has to hold against the reset
        // too, not just against the sliders. Every other key
        // (unlocked groups, blur, geometry, gradient, edge,
        // shadow) resets exactly as before. Lock prefs and
        // the favourites list are local, never tuning keys,
        // so they are untouched either way.
        java.util.HashSet<String> keep = new java.util.HashSet<>();
        int lockedGroups = 0;
        for (String[] pair : COLOR_GROUP_KEYS) {
            if (prefs.getBoolean(pair[0] + LOCK_SUFFIX, false)) {
                keep.add(pair[0]);
                keep.add(pair[1]);
                lockedGroups++;
            }
        }
        SharedPreferences.Editor e = prefs.edit();
        for (String key : ALL_TUNING_KEYS) {
            if (!keep.contains(key)) e.remove(key);
        }
        e.apply();
        try {
            getContentResolver().notifyChange(
                    TgBarSettingsProvider.TUNING_URI, null);
        } catch (Throwable ignored) {
            // Poll fallback covers it.
        }
        String msg;
        if (lockedGroups == 0) {
            msg = "已恢复默认";
        } else if (lockedGroups >= COLOR_GROUP_KEYS.length) {
            msg = "全部颜色组已锁定，未重置颜色（其余参数已恢复默认）";
        } else {
            msg = "已恢复默认（" + lockedGroups + " 个锁定组未动）";
        }
        android.widget.Toast.makeText(this, msg,
                android.widget.Toast.LENGTH_LONG).show();
        recreate();
    }

    // ------------------------------------------------------------ UI

    private View buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BG);
        scroll.setFillViewport(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(28), dp(20), dp(36));
        scroll.addView(root, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView title = new TextView(this);
        title.setText("微信胶囊底栏");
        title.setTextColor(TEXT);
        title.setTextSize(26);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);

        TextView subtitle = new TextView(this);
        subtitle.setText("模块设置 · 改动即时生效，无需重启微信");
        subtitle.setTextColor(SUBTEXT);
        subtitle.setTextSize(13.5f);
        subtitle.setPadding(0, dp(6), 0, dp(22));
        root.addView(subtitle);

        // ---- floating tuning panel (v2.4.6) ----
        root.addView(sectionLabel("悬浮调参"));
        LinearLayout overlayCard = card(root);
        OptionRow overlayRow = new OptionRow(
                "在微信里边看边调",
                "悬浮面板盖在微信界面上，拖动时胶囊实时变化；"
                        + "第一次用需要开「显示悬浮窗」权限，没开点这里会先跳过去开");
        overlayCard.addView(overlayRow);
        overlayRow.setOnClickListener(v -> openOverlayPanel());

        // ---- capsule tint ----
        root.addView(sectionLabel("胶囊染色 · 系统玻璃"));
        root.addView(new ColorGroup(
                "浅色染色", KEY_TINT_LIGHT_COLOR, KEY_TINT_LIGHT_ALPHA,
                TgBarProbeModule.DEF_TINT_LIGHT_COLOR,
                TgBarProbeModule.DEF_TINT_LIGHT_ALPHA).view);
        root.addView(new ColorGroup(
                "深色染色", KEY_TINT_DARK_COLOR, KEY_TINT_DARK_ALPHA,
                TgBarProbeModule.DEF_TINT_DARK_COLOR,
                TgBarProbeModule.DEF_TINT_DARK_ALPHA).view);

        // ---- indicator fill ----
        root.addView(sectionLabel("选中指示器填充"));
        root.addView(new ColorGroup(
                "浅色指示器", KEY_LENS_LIGHT_COLOR, KEY_LENS_LIGHT_ALPHA,
                TgBarProbeModule.DEF_LENS_LIGHT_COLOR,
                TgBarProbeModule.DEF_LENS_LIGHT_ALPHA).view);
        root.addView(new ColorGroup(
                "深色指示器", KEY_LENS_DARK_COLOR, KEY_LENS_DARK_ALPHA,
                TgBarProbeModule.DEF_LENS_DARK_COLOR,
                TgBarProbeModule.DEF_LENS_DARK_ALPHA).view);

        // ---- blur ----
        root.addView(sectionLabel("模糊"));
        LinearLayout blurCard = card(root);
        blurCard.addView(new SliderRow(
                "模糊半径", getInt(KEY_BLUR_DP_X10,
                        TgBarProbeModule.DEF_BLUR_DP_X10),
                0, 90, p -> p * 5, x10 -> (x10 + 2) / 5,
                TgBarSettingsActivity::fmtDp,
                v -> putInt(KEY_BLUR_DP_X10, v)).view);

        // ---- gradient (v2.4.7) ----
        root.addView(sectionLabel("渐变 · 叠在染色之上"));
        LinearLayout gradCard = card(root);
        final OptionRow gradOnRow = new OptionRow(
                "开启渐变",
                "胶囊表面带一层上下明暗渐变（Telegram 式）");
        final OptionRow gradOffRow = new OptionRow(
                "关闭渐变",
                "纯平染色，就是一直以来的样子");
        gradCard.addView(gradOnRow);
        gradCard.addView(divider());
        gradCard.addView(gradOffRow);
        boolean gradOn = getInt(KEY_GRADIENT_ON,
                TgBarProbeModule.DEF_GRADIENT_ON) != 0;
        gradOnRow.setPicked(gradOn);
        gradOffRow.setPicked(!gradOn);
        gradOnRow.setOnClickListener(v ->
                selectGradient(true, gradOnRow, gradOffRow));
        gradOffRow.setOnClickListener(v ->
                selectGradient(false, gradOnRow, gradOffRow));
        gradCard.addView(divider());
        final OptionRow gradLdRow = new OptionRow(
                "上亮下暗",
                "上面亮、下面暗（Telegram 的方向）");
        final OptionRow gradDlRow = new OptionRow(
                "上暗下亮",
                "反过来：上面暗、下面亮");
        gradCard.addView(gradLdRow);
        gradCard.addView(divider());
        gradCard.addView(gradDlRow);
        int gradDir = getInt(KEY_GRADIENT_DIR,
                TgBarProbeModule.DEF_GRADIENT_DIR);
        gradLdRow.setPicked(gradDir == 0);
        gradDlRow.setPicked(gradDir == 1);
        gradLdRow.setOnClickListener(v ->
                selectGradientDir(0, gradLdRow, gradDlRow));
        gradDlRow.setOnClickListener(v ->
                selectGradientDir(1, gradLdRow, gradDlRow));
        gradCard.addView(divider());
        gradCard.addView(new SliderRow(
                "渐变强度", getInt(KEY_GRADIENT_STRENGTH_PCT,
                        TgBarProbeModule.DEF_GRADIENT_STRENGTH_PCT),
                0, 40, p -> p, v -> v, v -> v + "%",
                v -> putInt(KEY_GRADIENT_STRENGTH_PCT, v)).view);

        // ---- geometry ----
        root.addView(sectionLabel("几何"));
        LinearLayout geoCard = card(root);
        geoCard.addView(new SliderRow(
                "胶囊高度", getInt(KEY_BAR_HEIGHT_DP_X10,
                        TgBarProbeModule.DEF_BAR_HEIGHT_DP_X10),
                0, 56, p -> 440 + p * 5, x10 -> (x10 - 440 + 2) / 5,
                TgBarSettingsActivity::fmtDp,
                v -> putInt(KEY_BAR_HEIGHT_DP_X10, v)).view);
        geoCard.addView(divider());
        geoCard.addView(new SliderRow(
                "左右边距", getInt(KEY_EDGE_MARGIN_DP_X10,
                        TgBarProbeModule.DEF_EDGE_MARGIN_DP_X10),
                0, 80, p -> 80 + p * 5, x10 -> (x10 - 80 + 2) / 5,
                TgBarSettingsActivity::fmtDp,
                v -> putInt(KEY_EDGE_MARGIN_DP_X10, v)).view);
        geoCard.addView(divider());
        geoCard.addView(new SliderRow(
                "底部边距", getInt(KEY_BOTTOM_DP_X10,
                        TgBarProbeModule.DEF_BOTTOM_DP_X10),
                0, 80, p -> 80 + p * 5, x10 -> (x10 - 80 + 2) / 5,
                TgBarSettingsActivity::fmtDp,
                v -> putInt(KEY_BOTTOM_DP_X10, v)).view);
        geoCard.addView(divider());
        geoCard.addView(new SliderRow(
                "指示器高度", getInt(KEY_LENS_HEIGHT_DP_X10,
                        TgBarProbeModule.DEF_LENS_HEIGHT_DP_X10),
                0, 48, p -> 300 + p * 5, x10 -> (x10 - 300 + 2) / 5,
                TgBarSettingsActivity::fmtDp,
                v -> putInt(KEY_LENS_HEIGHT_DP_X10, v)).view);

        // ---- edge & shadow ----
        root.addView(sectionLabel("描边与阴影"));
        LinearLayout fxCard = card(root);
        fxCard.addView(new SliderRow(
                "描边不透明度", getInt(KEY_EDGE_ALPHA_PCT,
                        TgBarProbeModule.DEF_EDGE_ALPHA_PCT),
                0, 200, p -> p, v -> v, v -> v + "%",
                v -> putInt(KEY_EDGE_ALPHA_PCT, v)).view);
        fxCard.addView(divider());
        fxCard.addView(new SliderRow(
                "阴影强度", getInt(KEY_SHADOW_ALPHA_PCT,
                        TgBarProbeModule.DEF_SHADOW_ALPHA_PCT),
                0, 300, p -> p, v -> v, v -> v + "%",
                v -> putInt(KEY_SHADOW_ALPHA_PCT, v)).view);

        // ---- reset ----
        root.addView(sectionLabel("默认"));
        LinearLayout resetCard = card(root);
        TextView reset = new TextView(this);
        reset.setText("恢复默认");
        reset.setTextColor(ACCENT);
        reset.setTextSize(15.5f);
        reset.setGravity(Gravity.CENTER);
        reset.setPadding(0, dp(15), 0, dp(15));
        reset.setOnClickListener(v -> resetTuning());
        resetCard.addView(reset);
        TextView resetSub = new TextView(this);
        resetSub.setText("把上面所有参数调回出厂值（收藏不重置；锁定的颜色组保持现值）");
        resetSub.setTextColor(SUBTEXT);
        resetSub.setTextSize(12.5f);
        resetSub.setGravity(Gravity.CENTER);
        resetSub.setPadding(dp(16), 0, dp(16), dp(13));
        resetCard.addView(resetSub);

        // ---- about ----
        root.addView(sectionLabel("关于"));
        LinearLayout aboutCard = card(root);
        aboutCard.addView(infoRow("作用范围", "仅微信 · 底栏胶囊化"));
        aboutCard.addView(divider());
        aboutCard.addView(infoRow("生效方式", "全部即时生效，无需重启微信"));
        aboutCard.addView(divider());
        aboutCard.addView(infoRow("版本", "v0.24.1"));

        return scroll;
    }

    private TextView sectionLabel(String text) {
        TextView label = new TextView(this);
        label.setText(text);
        label.setTextColor(SUBTEXT);
        label.setTextSize(12.5f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(4), dp(20), 0, dp(8));
        label.setLayoutParams(lp);
        return label;
    }

    private LinearLayout card(LinearLayout root) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(CARD);
        bg.setCornerRadius(dp(18));
        card.setBackground(bg);
        root.addView(card, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        return card;
    }

    private View divider() {
        View line = new View(this);
        line.setBackgroundColor(DIVIDER);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1) / 2));
        lp.setMargins(dp(18), 0, dp(18), 0);
        line.setLayoutParams(lp);
        return line;
    }

    private View infoRow(String name, String value) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(18), dp(14), dp(18), dp(14));
        TextView n = new TextView(this);
        n.setText(name);
        n.setTextColor(TEXT);
        n.setTextSize(14.5f);
        row.addView(n, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView v = new TextView(this);
        v.setText(value);
        v.setTextColor(SUBTEXT);
        v.setTextSize(13.5f);
        row.addView(v);
        return row;
    }

    private static String fmtDp(int x10) {
        return x10 % 10 == 0
                ? (x10 / 10) + "dp"
                : (x10 / 10) + "." + (x10 % 10) + "dp";
    }

    private static String fmtAlphaPct(int alpha) {
        return Math.round(alpha * 100f / 255f) + "%";
    }

    private static String fmtHex(int rgb) {
        return String.format("#%06X", rgb & 0xFFFFFF);
    }

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    // ------------------------------------------------------------ widgets

    private interface IntMap {
        int apply(int v);
    }

    private interface StrMap {
        String apply(int v);
    }

    private interface ValueSink {
        void accept(int value);
    }

    /** Position callback for GradientBarView (declared at
     * this level: a nested interface is implicitly static,
     * which an inner class may not declare). */
    private interface BarListener {
        void onInput(float p);
    }

    /**
     * One labelled slider row. The SeekBar progress and the
     * semantic value are related by the two maps (identity for
     * percentages and 0-255 channels; half-dp steps for the
     * x10-dp values). The sink receives user-driven changes
     * only -- programmatic initialisation never writes.
     */
    private final class SliderRow {
        final LinearLayout view;
        private final SeekBar bar;

        /** Enables/disables the slider (colour-group lock);
         * a disabled bar is also dimmed so the state reads
         * at a glance. */
        void setEnabledAll(boolean enabled) {
            bar.setEnabled(enabled);
            bar.setAlpha(enabled ? 1f : 0.4f);
        }

        SliderRow(String label, int initialValue,
                  int progressMin, int progressMax,
                  final IntMap toValue, IntMap toProgress,
                  final StrMap format, final ValueSink sink) {
            view = new LinearLayout(TgBarSettingsActivity.this);
            view.setOrientation(LinearLayout.VERTICAL);
            view.setPadding(dp(18), dp(11), dp(18), dp(5));

            LinearLayout head = new LinearLayout(TgBarSettingsActivity.this);
            head.setOrientation(LinearLayout.HORIZONTAL);
            head.setGravity(Gravity.CENTER_VERTICAL);
            TextView name = new TextView(TgBarSettingsActivity.this);
            name.setText(label);
            name.setTextColor(TEXT);
            name.setTextSize(14.5f);
            head.addView(name, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            final TextView valueView = new TextView(TgBarSettingsActivity.this);
            valueView.setTextColor(SUBTEXT);
            valueView.setTextSize(13.5f);
            valueView.setText(format.apply(initialValue));
            head.addView(valueView);
            view.addView(head);

            bar = new SeekBar(TgBarSettingsActivity.this);
            bar.setMax(progressMax - progressMin);
            final boolean[] binding = {true};
            bar.setProgress(toProgress.apply(initialValue) - progressMin);
            binding[0] = false;
            bar.setOnSeekBarChangeListener(
                    new SeekBar.OnSeekBarChangeListener() {
                        @Override
                        public void onProgressChanged(SeekBar sb, int progress,
                                                      boolean fromUser) {
                            if (binding[0]) return;
                            int value = toValue.apply(progress + progressMin);
                            valueView.setText(format.apply(value));
                            if (fromUser) sink.accept(value);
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
     * A colour + opacity group (v2.4.5): header with a live
     * preview chip and readout, an action row (collect +
     * lock), the shared favourites row, a quick-dots row
     * (v2.4.8: white / grey / black in one tap -- the two
     * bars cannot reach pure white or a neutral grey), a hue bar and a shade
     * bar (the design-app pair: rainbow for hue, white ->
     * pure hue -> black for shade), and the opacity slider.
     * Writes a colour key (RGB int) and an alpha key (0-255)
     * through the same prefs path as every other control on
     * this page.
     *
     * The bars drive an HSV state converted from / to the
     * stored RGB int, so any stored colour is shown
     * faithfully and stays adjustable; applying a favourite
     * re-derives the HSV state and both bars follow. The
     * shade bar is WYSIWYG: its gradient is white -> pure
     * hue -> black and dragging drops the colour on that
     * path (tint on the left half, v pinned to 1; shade on
     * the right half, s pinned to 1). An achromatic colour
     * has no exact spot on that gradient; its thumb parks
     * at the brightness-matched position (1 - v) until the
     * bar is dragged. Pure greys are reached through
     * favourites and the defaults, not this bar.
     *
     * Lock: a local boolean pref (colorKey + "_locked",
     * never a tuning key). While locked, the hue bar, shade
     * bar and opacity slider are disabled and dimmed, and
     * favourite taps do not apply -- a finished colour
     * cannot be knocked by a stray touch. Collecting the
     * current colour into favourites stays available.
     */
    private final class ColorGroup {
        final LinearLayout view;
        private final String colorKey;
        private final String alphaKey;
        private int rgb;
        private int a;
        private boolean locked;
        private final float[] hsv = new float[3];
        private final GradientDrawable chipBg = new GradientDrawable();
        private final TextView hexView;
        private final TextView lockBtn;
        private final LinearLayout favRows;
        private final java.util.ArrayList<SwatchView> favSwatches =
                new java.util.ArrayList<>();
        private final java.util.ArrayList<SwatchView> quickDots =
                new java.util.ArrayList<>();
        private final GradientBarView hueBar;
        private final GradientBarView shadeBar;
        private final SliderRow alphaRow;

        ColorGroup(String title, String colorKey, String alphaKey,
                   int defColor, int defAlpha) {
            this.colorKey = colorKey;
            this.alphaKey = alphaKey;
            rgb = getInt(colorKey, defColor) & 0xFFFFFF;
            a = getInt(alphaKey, defAlpha);
            locked = prefs.getBoolean(colorKey + LOCK_SUFFIX, false);
            Color.colorToHSV(0xFF000000 | rgb, hsv);

            LinearLayout wrap = new LinearLayout(TgBarSettingsActivity.this);
            wrap.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            wlp.setMargins(0, 0, 0, dp(10));
            wrap.setLayoutParams(wlp);
            view = wrap;

            LinearLayout cardLayout = new LinearLayout(TgBarSettingsActivity.this);
            cardLayout.setOrientation(LinearLayout.VERTICAL);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(CARD);
            bg.setCornerRadius(dp(18));
            cardLayout.setBackground(bg);
            wrap.addView(cardLayout);

            LinearLayout head = new LinearLayout(TgBarSettingsActivity.this);
            head.setOrientation(LinearLayout.HORIZONTAL);
            head.setGravity(Gravity.CENTER_VERTICAL);
            head.setPadding(dp(18), dp(13), dp(18), dp(0));
            TextView name = new TextView(TgBarSettingsActivity.this);
            name.setText(title);
            name.setTextColor(TEXT);
            name.setTextSize(15f);
            head.addView(name, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            hexView = new TextView(TgBarSettingsActivity.this);
            hexView.setTextColor(SUBTEXT);
            hexView.setTextSize(13f);
            head.addView(hexView);
            View chip = new View(TgBarSettingsActivity.this);
            chipBg.setCornerRadius(dp(9));
            chipBg.setStroke(Math.max(1, dp(1) / 2), CHIP_BORDER);
            chip.setBackground(chipBg);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    dp(30), dp(30));
            clp.setMargins(dp(10), 0, 0, 0);
            chip.setLayoutParams(clp);
            head.addView(chip);
            cardLayout.addView(head);

            // Action row: collect the current colour into the
            // shared favourites, and the lock toggle.
            LinearLayout actions = new LinearLayout(TgBarSettingsActivity.this);
            actions.setOrientation(LinearLayout.HORIZONTAL);
            actions.setGravity(Gravity.CENTER_VERTICAL);
            actions.setPadding(dp(18), dp(10), dp(18), dp(0));
            TextView collect = new TextView(TgBarSettingsActivity.this);
            collect.setText("收藏当前颜色");
            collect.setTextColor(ACCENT);
            collect.setTextSize(14f);
            collect.setPadding(0, dp(6), dp(12), dp(6));
            collect.setClickable(true);
            collect.setOnClickListener(v -> {
                if (addFavorite(rgb)) {
                    toast("已收藏 " + fmtHex(rgb));
                } else {
                    toast("这个颜色已在收藏里（或收藏已满）");
                }
            });
            actions.addView(collect, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            lockBtn = new TextView(TgBarSettingsActivity.this);
            lockBtn.setTextSize(13f);
            lockBtn.setClickable(true);
            lockBtn.setPadding(dp(13), dp(5), dp(13), dp(5));
            lockBtn.setOnClickListener(v -> {
                locked = !locked;
                prefs.edit()
                        .putBoolean(colorKey + LOCK_SUFFIX, locked)
                        .apply();
                applyLock();
            });
            actions.addView(lockBtn);
            cardLayout.addView(actions);

            // Shared favourites, mirrored into every group:
            // tap applies to this group, long-press deletes.
            TextView favLabel = new TextView(TgBarSettingsActivity.this);
            favLabel.setText("我的收藏（点一下应用 · 长按删除）");
            favLabel.setTextColor(SUBTEXT);
            favLabel.setTextSize(12.5f);
            favLabel.setPadding(dp(18), dp(10), dp(18), dp(0));
            cardLayout.addView(favLabel);
            favRows = new LinearLayout(TgBarSettingsActivity.this);
            favRows.setOrientation(LinearLayout.VERTICAL);
            favRows.setPadding(dp(18), dp(4), dp(18), dp(2));
            cardLayout.addView(favRows);

            // Quick achromatic dots (v2.4.8): white / grey /
            // black in one tap. The hue bar carries no white
            // and the shade bar's WYSIWYG path cannot land on
            // a pure grey, so these three staples get their own
            // row. Same lock rule as a favourite tap.
            LinearLayout quickRow = new LinearLayout(TgBarSettingsActivity.this);
            quickRow.setOrientation(LinearLayout.HORIZONTAL);
            quickRow.setGravity(Gravity.CENTER_VERTICAL);
            quickRow.setPadding(dp(18), dp(6), dp(18), dp(2));
            TextView quickLabel = new TextView(TgBarSettingsActivity.this);
            quickLabel.setText("快捷");
            quickLabel.setTextColor(SUBTEXT);
            quickLabel.setTextSize(12.5f);
            quickLabel.setPadding(0, 0, dp(10), 0);
            quickRow.addView(quickLabel);
            final int[] quickValues = {0xFFFFFF, 0x8A8A8A, 0x000000};
            final String[] quickNames = {"白", "灰", "黑"};
            for (int i = 0; i < quickValues.length; i++) {
                final int value = quickValues[i];
                SwatchView dot = new SwatchView(value, quickNames[i]);
                dot.setOnClickListener(v -> {
                    if (locked) {
                        toast("已锁定，先解锁再换颜色");
                        return;
                    }
                    applyAchromatic(value);
                });
                LinearLayout.LayoutParams dlp =
                        new LinearLayout.LayoutParams(dp(38), dp(38));
                dlp.setMargins(0, dp(2), dp(4), dp(2));
                quickRow.addView(dot, dlp);
                quickDots.add(dot);
            }
            cardLayout.addView(quickRow);

            // Hue bar: full rainbow; dragging sets hsv[0] and
            // leaves saturation / value alone (a grey stays
            // grey -- its shade is the other bar's job).
            cardLayout.addView(barLabel("色相"));
            hueBar = new GradientBarView(true);
            hueBar.listener = p -> {
                // Clamp instead of wrapping at 360: both ends
                // are red, and a wrap would teleport the thumb
                // back to the left end mid-drag.
                hsv[0] = Math.min(p * 360f, 359.9f);
                rgb = Color.HSVToColor(hsv) & 0xFFFFFF;
                writeColor();
            };
            cardLayout.addView(hueBar, barLp());

            // Shade bar: gradient follows the hue; dragging
            // walks the tint -> pure -> shade path exactly
            // as drawn (white -> pure hue -> black), which
            // is also the only way out of a grey: a grey has
            // no saturation for the hue bar to bite on, so
            // the shade bar is where chromatic colours are
            // born. Pure greys live in favourites / defaults.
            cardLayout.addView(barLabel("明暗"));
            shadeBar = new GradientBarView(false);
            shadeBar.listener = p -> {
                if (p <= 0.5f) {
                    hsv[1] = p * 2f;             // tint half
                    hsv[2] = 1f;
                } else {
                    hsv[1] = 1f;                 // shade half
                    hsv[2] = 1f - (p - 0.5f) * 2f;
                }
                rgb = Color.HSVToColor(hsv) & 0xFFFFFF;
                writeColor();
            };
            cardLayout.addView(shadeBar, barLp());

            alphaRow = new SliderRow("不透明度", a, 0, 255,
                    p -> p, v -> v, TgBarSettingsActivity::fmtAlphaPct,
                    v -> {
                        a = v;
                        writeAlpha();
                    });
            cardLayout.addView(alphaRow.view);

            colorGroups.add(this);
            applyLock();
            rebuildFavorites();
            refreshChip();
        }

        private void toast(String text) {
            android.widget.Toast.makeText(
                    TgBarSettingsActivity.this, text,
                    android.widget.Toast.LENGTH_SHORT).show();
        }

        /** Rebuilds this group's favourites row from the
         * shared list (called on every group after any
         * add/delete, so all four rows stay in sync). */
        void rebuildFavorites() {
            favRows.removeAllViews();
            favSwatches.clear();
            java.util.ArrayList<Integer> favs = loadFavorites();
            if (favs.isEmpty()) {
                TextView empty = new TextView(TgBarSettingsActivity.this);
                empty.setText("还没收藏颜色，调好后点「收藏当前颜色」");
                empty.setTextColor(SUBTEXT);
                empty.setTextSize(12.5f);
                empty.setPadding(0, dp(4), 0, dp(4));
                favRows.addView(empty);
                return;
            }
            LinearLayout row = null;
            for (int i = 0; i < favs.size(); i++) {
                if (i % 7 == 0) {
                    row = new LinearLayout(TgBarSettingsActivity.this);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    favRows.addView(row);
                }
                final int value = favs.get(i);
                SwatchView sw = new SwatchView(value, fmtHex(value));
                sw.setOnClickListener(v -> {
                    if (locked) {
                        toast("已锁定，先解锁再换颜色");
                        return;
                    }
                    rgb = value;
                    Color.colorToHSV(0xFF000000 | rgb, hsv);
                    writeColor();
                });
                sw.setOnLongClickListener(v -> {
                    deleteFavorite(value);
                    toast("已删除收藏 " + fmtHex(value));
                    return true;
                });
                LinearLayout.LayoutParams slp =
                        new LinearLayout.LayoutParams(dp(38), dp(38));
                slp.setMargins(0, dp(2), dp(4), dp(2));
                row.addView(sw, slp);
                favSwatches.add(sw);
            }
        }

        private void applyLock() {
            hueBar.setEnabled(!locked);
            shadeBar.setEnabled(!locked);
            alphaRow.setEnabledAll(!locked);
            GradientDrawable lbg = new GradientDrawable();
            lbg.setCornerRadius(dp(12));
            if (locked) {
                lbg.setColor(ACCENT);
                lockBtn.setText("已锁定");
                lockBtn.setTextColor(BG);
            } else {
                lbg.setColor(Color.TRANSPARENT);
                lbg.setStroke(Math.max(1, dp(1) / 2), CHIP_BORDER);
                lockBtn.setText("锁定");
                lockBtn.setTextColor(SUBTEXT);
            }
            lockBtn.setBackground(lbg);
        }

        private TextView barLabel(String text) {
            TextView label = new TextView(TgBarSettingsActivity.this);
            label.setText(text);
            label.setTextColor(TEXT);
            label.setTextSize(14.5f);
            label.setPadding(dp(18), dp(9), dp(18), 0);
            return label;
        }

        private LinearLayout.LayoutParams barLp() {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(36));
            lp.setMargins(dp(18), dp(1), dp(18), dp(3));
            return lp;
        }

        /** Shade-bar position for the current HSV state
         * (inverse of the drag mapping in the listener). */
        private float shadePos() {
            if (hsv[1] <= 0.02f) return 1f - hsv[2];
            if (hsv[2] >= 0.995f) return hsv[1] / 2f;
            return 0.5f + (1f - hsv[2]) / 2f;
        }

        private void refreshChip() {
            chipBg.setColor((a << 24) | rgb);
            boolean isFav = loadFavorites().contains(rgb);
            hexView.setText(fmtHex(rgb) + " · " + fmtAlphaPct(a)
                    + (isFav ? " · 已收藏" : ""));
            for (SwatchView sw : favSwatches) sw.refreshPicked();
            for (SwatchView sw : quickDots) sw.refreshPicked();
            hueBar.setState(hsv[0] / 360f,
                    Color.HSVToColor(new float[]{hsv[0], 1f, 1f}));
            shadeBar.setHue(hsv[0]);
            shadeBar.setState(shadePos(), 0xFF000000 | rgb);
        }

        /** Applies one of the achromatic quick dots. An
         * achromatic colour has no hue of its own, so the
         * current hue is preserved across the apply: the hue
         * thumb stays where it was, and shadePos() parks the
         * shade thumb at the brightness-matched position
         * (1 - v) -- white at the far left, black at the far
         * right, grey in between. */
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

        private void writeAlpha() {
            putInt(alphaKey, a);
            refreshChip();
        }

        /**
         * One favourites circle: filled disc in its colour
         * with a hairline border (so near-white swatches stay
         * visible on the dark card); when it equals this
         * group's current colour it gets a clear accent ring
         * outside the disc.
         */
        private final class SwatchView extends View {
            private final int value;
            private final android.graphics.Paint paint =
                    new android.graphics.Paint(
                            android.graphics.Paint.ANTI_ALIAS_FLAG);

            SwatchView(int value, String label) {
                super(TgBarSettingsActivity.this);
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
                boolean picked = (value == rgb);
                if (picked) {
                    paint.setStyle(android.graphics.Paint.Style.STROKE);
                    paint.setStrokeWidth(dp(2.5f));
                    paint.setColor(ACCENT);
                    canvas.drawCircle(cx, cy, outer - dp(2f), paint);
                }
                paint.setStyle(android.graphics.Paint.Style.FILL);
                paint.setColor(0xFF000000 | value);
                canvas.drawCircle(cx, cy, outer - dp(6f), paint);
                paint.setStyle(android.graphics.Paint.Style.STROKE);
                paint.setStrokeWidth(Math.max(1, dp(1) / 2));
                paint.setColor(CHIP_BORDER);
                canvas.drawCircle(cx, cy, outer - dp(6f), paint);
            }
        }
    }

    /**
     * A gradient drag bar (v2.4.5): in hue mode the track is
     * the full rainbow; in shade mode it is white -> the pure
     * current hue -> black, redrawn whenever the hue moves.
     * The thumb is a white ring filled with the colour it
     * currently stands for. Touch input reports positions
     * through {@link #listener}; programmatic sync goes
     * through {@link #setState} and never fires the listener,
     * so the bars and the readouts can mirror each other
     * without feedback loops. While dragging, the bar asks
     * its parent not to intercept, so the settings page does
     * not scroll out from under the finger.
     */
    private final class GradientBarView extends View {
        private final boolean hueMode;
        private final android.graphics.Paint paint =
                new android.graphics.Paint(
                        android.graphics.Paint.ANTI_ALIAS_FLAG);
        private float pos;
        private float hue;
        private int thumbColor = 0xFFFFFFFF;
        BarListener listener;

        GradientBarView(boolean hueMode) {
            super(TgBarSettingsActivity.this);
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

        /** Locked colour groups disable their bars: input
         * is ignored and the bar dims so the state reads at
         * a glance. */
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
        public boolean onTouchEvent(android.view.MotionEvent ev) {
            if (!isEnabled()) return false;
            switch (ev.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    if (getParent() != null) {
                        getParent().requestDisallowInterceptTouchEvent(true);
                    }
                    handleTouch(ev.getX());
                    return true;
                case android.view.MotionEvent.ACTION_MOVE:
                    handleTouch(ev.getX());
                    return true;
                case android.view.MotionEvent.ACTION_UP:
                    if (getParent() != null) {
                        getParent().requestDisallowInterceptTouchEvent(false);
                    }
                    performClick();
                    return true;
                case android.view.MotionEvent.ACTION_CANCEL:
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
                stops = null;   // evenly spaced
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

    /** Radio dot drawn on a Canvas: a stroked ring plus a
     * filled centre when picked. (v2.4.4 first cut composed the
     * dot from two GradientDrawable ovals overlapped with a
     * negative margin; on-device the ring rendered clipped on
     * one side, so the dot is drawn directly now.) */
    private final class RadioDot extends View {
        private final android.graphics.Paint paint =
                new android.graphics.Paint(
                        android.graphics.Paint.ANTI_ALIAS_FLAG);
        private boolean picked;

        RadioDot() {
            super(TgBarSettingsActivity.this);
        }

        void setPicked(boolean p) {
            picked = p;
            invalidate();
        }

        @Override
        protected void onDraw(android.graphics.Canvas canvas) {
            float cx = getWidth() / 2f;
            float cy = getHeight() / 2f;
            float r = Math.min(cx, cy) - dp(1.5f);
            paint.setStyle(android.graphics.Paint.Style.STROKE);
            paint.setStrokeWidth(dp(1.5f));
            paint.setColor(SUBTEXT);
            canvas.drawCircle(cx, cy, r, paint);
            if (picked) {
                paint.setStyle(android.graphics.Paint.Style.FILL);
                paint.setColor(ACCENT);
                canvas.drawCircle(cx, cy, r * 0.52f, paint);
            }
        }
    }

    /** One selectable option row with a radio dot on the right. */
    private final class OptionRow extends LinearLayout {
        private final RadioDot dot;

        OptionRow(String title, String subtitle) {
            super(TgBarSettingsActivity.this);
            setOrientation(HORIZONTAL);
            setGravity(Gravity.CENTER_VERTICAL);
            setPadding(dp(18), dp(15), dp(18), dp(15));
            setClickable(true);

            LinearLayout texts = new LinearLayout(TgBarSettingsActivity.this);
            texts.setOrientation(VERTICAL);
            TextView t = new TextView(TgBarSettingsActivity.this);
            t.setText(title);
            t.setTextColor(TEXT);
            t.setTextSize(15.5f);
            texts.addView(t);
            TextView s = new TextView(TgBarSettingsActivity.this);
            s.setText(subtitle);
            s.setTextColor(SUBTEXT);
            s.setTextSize(12.5f);
            s.setPadding(0, dp(3), 0, 0);
            texts.addView(s);
            addView(texts, new LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            dot = new RadioDot();
            LayoutParams dlp = new LayoutParams(dp(22), dp(22));
            dlp.setMargins(dp(12), 0, 0, 0);
            addView(dot, dlp);
        }

        void setPicked(boolean selected) {
            dot.setPicked(selected);
        }
    }
}
