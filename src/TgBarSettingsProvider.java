package com.tgbar.probe;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Process;

/**
 * TgBar settings channel (v2.2.1, extended in v2.4.4): a
 * read-only ContentProvider that serves the module's settings
 * to the module running inside WeChat.
 *
 * Why this exists: v2.2 used libxposed remote preferences, and
 * the on-device verdict was unambiguous -- Vector 2.2 does NOT
 * push remote-pref updates into an already-running host
 * process (the settings page wrote tg_frost; the module kept
 * reading the process-start value live_glass for 3+ minutes,
 * no CHANGED line ever fired). A ContentProvider query is a
 * live IPC every time: the module polls it (~1s ticker +
 * patrol) and registers a ContentObserver on the authority
 * root, so a tap in the settings page lands in WeChat in well
 * under the 2s budget.
 *
 * Data path: the settings activity keeps writing this app's
 * SharedPreferences group "tgbar_settings" directly (same app,
 * no IPC needed on the write side); this provider reads that
 * same group. A preference-change listener registered in
 * onCreate() re-broadcasts every write as a notifyChange on
 * both URIs below, which is what wakes the module's observer
 * instantly. (Providers are instantiated when the app process
 * starts, before any activity, so the listener is live
 * whenever the settings page can be used.)
 *
 * v2.4.7 note: the bar-style row is still served (STYLE_URI)
 * for older readers, but the module no longer queries it --
 * the Telegram frost style was removed and the system glass
 * is the only material. TUNING_URI gained the three gradient
 * keys (gradient_on / gradient_dir / gradient_strength_pct).
 *
 * v2.4.4 extension: besides the bar style (STYLE_URI, one
 * row, unchanged since v2.2.1), TUNING_URI serves the user
 * tuning keys -- one (key, value) row per key in
 * TUNING_KEY_LIST below, values stringified, defaults filled
 * in for unset keys so the reader always sees a complete set.
 * The module parses and clamps them; this provider only
 * ferries strings.
 *
 * Exposure, as tight as the architecture allows:
 *  - The provider is exported (the consumer runs as WeChat's
 *    UID, so cross-app reachability is the whole point), but
 *    query() enforces a calling-UID allowlist: only this app
 *    itself and com.tencent.mm may read. Anyone else gets a
 *    SecurityException. (Unchanged by the v2.4.4 extension.)
 *  - The surface is READ-ONLY: insert/update/delete throw.
 *    The values served are UI style/tuning values -- nothing
 *    sensitive is exposed even to the allowlisted reader.
 *  - A signature-level permission CANNOT protect this
 *    provider: the reader is WeChat (Tencent's signature),
 *    which can never hold a permission defined by our
 *    certificate. The UID allowlist is the strongest check
 *    available here, and it is documented as such in
 *    BUILD-NOTES.
 */
public class TgBarSettingsProvider extends ContentProvider {

    public static final String AUTHORITY = "com.tgbar.probe.settings";
    public static final Uri STYLE_URI =
            Uri.parse("content://" + AUTHORITY + "/bar_style");
    public static final Uri TUNING_URI =
            Uri.parse("content://" + AUTHORITY + "/tuning");
    private static final String HOST_PKG = "com.tencent.mm";
    private static final String[] COLUMNS = {"key", "value"};
    // The tuning key list, duplicated as literals ON PURPOSE:
    // this class runs in the settings-app process, which must
    // never load TgBarProbeModule (its xposed-framework types
    // are not on this process's classpath). Only compile-time
    // constants (the KEY and DEF constants) may be referenced
    // from it -- those
    // are inlined by javac and load nothing. Keep this list in
    // sync with TgBarProbeModule.TUNING_KEYS.
    private static final String[] TUNING_KEY_LIST = {
            "tint_light_color", "tint_light_alpha",
            "tint_d_color", "tint_d_alpha",
            "blur_dp_x10",
            "lens_light_color", "lens_light_alpha",
            "lens_d_color", "lens_d_alpha",
            "bar_h_dp_x10", "edge_m_dp_x10",
            "bottom_dp_x10", "lens_h_dp_x10",
            "edge_alpha_pct", "shadow_alpha_pct",
            // v2.4.7 gradient option (over the sys-glass tint).
            "gradient_on", "gradient_dir", "gradient_strength_pct",
    };

    private SharedPreferences prefs;
    // SharedPreferences keeps its listeners in a WEAK map --
    // this field is the strong reference that keeps ours alive.
    private SharedPreferences.OnSharedPreferenceChangeListener prefsListener;
    private volatile int hostUid = -2;   // -2 = unresolved, -1 = not found

    @Override
    public boolean onCreate() {
        Context ctx = getContext();
        if (ctx == null) return false;
        prefs = ctx.getSharedPreferences(
                TgBarProbeModule.PREFS_GROUP, Context.MODE_PRIVATE);
        prefsListener = (sp, key) -> {
            // v2.4.4: ANY settings write (style or any tuning
            // key) wakes the module's observer on both URIs.
            try {
                ctx.getContentResolver().notifyChange(STYLE_URI, null);
                ctx.getContentResolver().notifyChange(TUNING_URI, null);
            } catch (Throwable ignored) {
                // Notification is a latency optimisation; the
                // module's 1s poll reaches the same value anyway.
            }
        };
        prefs.registerOnSharedPreferenceChangeListener(prefsListener);
        return true;
    }

    /**
     * Only this app and WeChat may read. The check is on the
     * Binder calling UID, resolved once per call (cheap) with
     * the host UID cached after the first successful
     * resolution.
     */
    private void enforceCaller() {
        int uid = Binder.getCallingUid();
        if (uid == Process.myUid()) return;
        int host = hostUid;
        if (host == -2) {
            host = -1;
            try {
                Context ctx = getContext();
                if (ctx != null) {
                    host = ctx.getPackageManager().getPackageUid(HOST_PKG, 0);
                }
            } catch (PackageManager.NameNotFoundException ignored) {
                // WeChat not installed: nobody external may read.
            }
            hostUid = host;
        }
        if (host < 0 || uid != host) {
            throw new SecurityException(
                    "TgBar settings are readable only by " + HOST_PKG);
        }
    }

    /** Default string value for a tuning key (mirrors the
     * module's DEF_* constants; the module re-derives and
     * clamps on its side regardless). */
    private static String tuningDefault(String key) {
        switch (key) {
            case TgBarProbeModule.KEY_TINT_LIGHT_COLOR:
                return String.valueOf(TgBarProbeModule.DEF_TINT_LIGHT_COLOR);
            case TgBarProbeModule.KEY_TINT_LIGHT_ALPHA:
                return String.valueOf(TgBarProbeModule.DEF_TINT_LIGHT_ALPHA);
            case TgBarProbeModule.KEY_TINT_DARK_COLOR:
                return String.valueOf(TgBarProbeModule.DEF_TINT_DARK_COLOR);
            case TgBarProbeModule.KEY_TINT_DARK_ALPHA:
                return String.valueOf(TgBarProbeModule.DEF_TINT_DARK_ALPHA);
            case TgBarProbeModule.KEY_BLUR_DP_X10:
                return String.valueOf(TgBarProbeModule.DEF_BLUR_DP_X10);
            case TgBarProbeModule.KEY_LENS_LIGHT_COLOR:
                return String.valueOf(TgBarProbeModule.DEF_LENS_LIGHT_COLOR);
            case TgBarProbeModule.KEY_LENS_LIGHT_ALPHA:
                return String.valueOf(TgBarProbeModule.DEF_LENS_LIGHT_ALPHA);
            case TgBarProbeModule.KEY_LENS_DARK_COLOR:
                return String.valueOf(TgBarProbeModule.DEF_LENS_DARK_COLOR);
            case TgBarProbeModule.KEY_LENS_DARK_ALPHA:
                return String.valueOf(TgBarProbeModule.DEF_LENS_DARK_ALPHA);
            case TgBarProbeModule.KEY_BAR_HEIGHT_DP_X10:
                return String.valueOf(TgBarProbeModule.DEF_BAR_HEIGHT_DP_X10);
            case TgBarProbeModule.KEY_EDGE_MARGIN_DP_X10:
                return String.valueOf(TgBarProbeModule.DEF_EDGE_MARGIN_DP_X10);
            case TgBarProbeModule.KEY_BOTTOM_DP_X10:
                return String.valueOf(TgBarProbeModule.DEF_BOTTOM_DP_X10);
            case TgBarProbeModule.KEY_LENS_HEIGHT_DP_X10:
                return String.valueOf(TgBarProbeModule.DEF_LENS_HEIGHT_DP_X10);
            case TgBarProbeModule.KEY_EDGE_ALPHA_PCT:
                return String.valueOf(TgBarProbeModule.DEF_EDGE_ALPHA_PCT);
            case TgBarProbeModule.KEY_SHADOW_ALPHA_PCT:
                return String.valueOf(TgBarProbeModule.DEF_SHADOW_ALPHA_PCT);
            case TgBarProbeModule.KEY_GRADIENT_ON:
                return String.valueOf(TgBarProbeModule.DEF_GRADIENT_ON);
            case TgBarProbeModule.KEY_GRADIENT_DIR:
                return String.valueOf(TgBarProbeModule.DEF_GRADIENT_DIR);
            case TgBarProbeModule.KEY_GRADIENT_STRENGTH_PCT:
                return String.valueOf(TgBarProbeModule.DEF_GRADIENT_STRENGTH_PCT);
            default:
                return "";
        }
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection,
                        String[] selectionArgs, String sortOrder) {
        enforceCaller();
        boolean wantStyle = STYLE_URI.equals(uri);
        boolean wantTuning = TUNING_URI.equals(uri);
        boolean wantRoot = uri.toString().equals("content://" + AUTHORITY);
        if (!wantStyle && !wantTuning && !wantRoot) {
            throw new IllegalArgumentException("unknown uri: " + uri);
        }
        MatrixCursor cursor = new MatrixCursor(COLUMNS);
        Context ctx = getContext();
        if (wantStyle || wantRoot) {
            String value = TgBarProbeModule.STYLE_SYS_GLASS;
            if (prefs != null) {
                value = prefs.getString(TgBarProbeModule.KEY_BAR_STYLE, value);
            }
            cursor.addRow(new Object[]{TgBarProbeModule.KEY_BAR_STYLE, value});
        }
        if (wantTuning || wantRoot) {
            java.util.Map<String, ?> all =
                    prefs == null ? null : prefs.getAll();
            for (String key : TUNING_KEY_LIST) {
                Object v = all == null ? null : all.get(key);
                cursor.addRow(new Object[]{key,
                        v == null ? tuningDefault(key) : String.valueOf(v)});
            }
        }
        if (ctx != null) {
            cursor.setNotificationUri(ctx.getContentResolver(),
                    wantTuning ? TUNING_URI : STYLE_URI);
        }
        return cursor;
    }

    @Override
    public String getType(Uri uri) {
        return "vnd.android.cursor.item/vnd.com.tgbar.probe.settings";
    }

    // Read-only surface: writes happen inside this app only,
    // through SharedPreferences (settings activity). External
    // writes are not merely permission-denied, they do not exist.
    @Override
    public Uri insert(Uri uri, ContentValues values) {
        throw new UnsupportedOperationException("TgBar settings provider is read-only");
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection,
                      String[] selectionArgs) {
        throw new UnsupportedOperationException("TgBar settings provider is read-only");
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException("TgBar settings provider is read-only");
    }
}
