package com.tgbar.probe;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.ContentResolver;
import android.content.Context;
import android.content.res.Configuration;
import android.database.ContentObserver;
import android.database.Cursor;
import android.graphics.BlendMode;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.Choreographer;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.AbsListView;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import io.github.libxposed.api.XposedModule;
import io.github.libxposed.api.XposedModuleInterface;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileWriter;
import java.lang.ref.WeakReference;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * TgBar v2.4 (0.13): Telegram/FlClash-Dock style floating
 * capsule bottom bar for WeChat 8.0.80, built on the TgBar
 * v2.3-probe (0.12) base.
 *
 * v2.4 (0.13) changes -- the system-blur probe graduates and
 * the Miuix parameter set (miuix-params.md) lands:
 *
 * (0g) MIUIX GEOMETRY + MATERIAL. The dock switches to the
 * Miuix glass navigation bar's geometry: height -> 54dp
 * (the constant said 62dp through v2.3-probe, but the drawn
 * pill was really ~64dp: the dock wrapped the bar's own
 * ~166px box, which drove its height -- v2.4 fixes the
 * dock's height at pill + 2x room and centres the bar's box
 * on the pill, so 54dp is now the pill's true height),
 * side margins 21 -> 24dp, and the bottom margin follows the
 * Miuix rule on the system bottom inset (inset <= 16dp:
 * 20dp; >= 28dp: the inset itself; between: 12dp + inset)
 * instead of the old max(21dp, inset). The list clearance
 * follows the geometry while keeping v2.2.4's chosen feel,
 * from measured values: the old 190px clearance parked the
 * last row 62px behind a pill top that sat at 252px; the
 * new pill top sits at 220px (59 + 161), so the clearance
 * becomes 158px ~ 53dp for the same 62px tuck (the
 * fill logic of items 0c/0d paints whatever window the
 * padding opens, unchanged). The sys-glass tint is a
 * single-colour approximation of puredThinGlass's three
 * blend layers (see SYS_TINT_*; the sampled-glass fallback
 * keeps its own tints). The shadow becomes the Miuix Float
 * shadow -- ONE layer, black 5%, ~8dp blur, no offset (the
 * 30dp shadow room now has slack; it stays, so the dock's
 * layout math does not move) -- and the rim becomes the
 * Miuix edge stroke approximated in two passes: a 0.8dp
 * white-10% base plus a directional top light fading down
 * the sides (the true bidirectional edge light is a shader
 * effect; see BUILD-NOTES for the gap). Shadow and rim are
 * drawn by the shared dock drawable, so all three faces
 * wear them; the two non-glass materials are otherwise
 * untouched.
 *
 * (0h) MIUIX INDICATOR. The lens is rebuilt as an animated
 * indicator. Geometry per the parameter table: 48dp tall
 * (54 - 2x3dp vertical inset), overhanging its cell by 5dp
 * on each side, full-pill corners. Fill: the theme tint at
 * 6% (light: black) / 12% (dark: white) in the two glass
 * styles; the Telegram frost style keeps its opaque platter
 * colours (its material identity) on the same animated
 * geometry. The indicator is painted by a dedicated
 * drawable inside a full-grid lens view, so per-frame
 * motion costs an invalidate, never a layout; it never
 * intercepts touches and the native icons/badges/red dots
 * are untouched. Motion: a reflective
 * ViewPager.OnPageChangeListener (a Proxy created in the
 * pager's own classloader, attached in capturePager) feeds
 * fractional positions. While the finger drags
 * (SCROLL_STATE_DRAGGING) both edges chase the fractional
 * span on the drag spring (zeta 1.0, response 0.15s ->
 * k 1755). On selection the indicator LANDS on the dual
 * springs: the edge in the direction of travel runs the
 * front spring (zeta 0.7 / 0.4s -> k 247), the other the
 * back spring (zeta 0.75 / 0.5s -> k 158) -- the lag
 * difference is what stretches the pill mid-flight. The
 * setTo hook still lands the indicator whenever the pager
 * is not finger-driving, and is the only driver if the
 * pager listener cannot be attached (logged once). Springs
 * integrate on a Choreographer ticker that runs only while
 * unsettled; mid-flight reversals and rapid re-taps just
 * retarget the same two springs, so the indicator cannot
 * be lost or left offset. The pressed-state fill from the
 * table (16%/26%) is NOT implemented: there is no press
 * signal to read without intercepting touches, which this
 * module never does.
 *
 * v2.3-probe (0.12) changes -- ONE experiment on top of v2.2.4:
 * a third bar style, "sys_glass" (item 0f), which tries to swap
 * the sampled glass face for the compositor's own background
 * blur (BackgroundBlurDrawable). Everything else is v2.2.4
 * verbatim. (v2.4: the style is a first-class style now --
 * the probe naming is gone from code and UI, the creation
 * path and the fallback are item 0f's, verbatim.)
 *
 * (0f) SYSTEM-BLUR PROBE. The settings page grows a third style,
 * sys_glass. In it, CapsuleDock tries to create a
 * BackgroundBlurDrawable through the window's ViewRootImpl
 * (reflection; two routes to the ViewRootImpl, every step
 * probe-logged) configured with the Miuix blur radius (20dp),
 * the glass tint colour and the pill corner radius, and
 * GlassDockDrawable draws it in place of the sampled bitmap.
 * The dock swaps to a HARDWARE layer in this style (the drawable
 * degrades to a flat colour on a software canvas). Sampling is
 * NOT idled in probe mode: it keeps the fallback face live, so
 * any creation failure -- hidden-API block, null factory, dead
 * setters -- simply leaves the sampled glass in place and the
 * pill is never bare. Verdict criteria live in BUILD-NOTES.
 *
 * (0e) CLEARANCE 83dp -> 64dp. The v1.1 clearance (pill height
 * + pill bottom offset, ~83dp, 246px on her phone) parks the
 * last row exactly at the pill's top edge -- geometrically
 * exact, but to her eye the empty run below the last row reads
 * too tall. She chose the tighter value knowingly: at 64dp
 * (~190px) the last row tucks slightly BEHIND the pill's lower
 * edge at full scroll and stays readable through the glass.
 * The clearance is now a fixed CLEARANCE_DP constant instead
 * of being derived from the pill geometry, so the pill itself
 * neither moves nor resizes -- only the padding shrinks. The
 * list-end fill (items 0c/0d) paints whatever window the
 * padding opens, so it follows the smaller window unchanged.
 *
 * v2.2.3 (0.10) changes -- ONE fix on top of v2.2.2: branch 3 of
 * the list-end fill learns to COMPARE colours (item 0d).
 * Everything else is v2.2.2 verbatim.
 *
 * (0d) AN OPAQUE HOST BACKGROUND IS ONLY SKIPPED IF ITS COLOUR
 * ALREADY IS THE FILL. The v2.2.2 install test closed the open
 * question its notes had flagged: on 8.0.80 the conversation,
 * contacts and discover lists DO carry an opaque ColorDrawable
 * background -- #EDEDED in light mode -- so all three took
 * branch 3 and were skipped (12 skip lines in the log), and the
 * fill was never painted. But "the host background covers the
 * whole list" does NOT mean "no band can show": the rows are
 * item-drawn white, the list's own background is only ever
 * visible where no row covers it -- which is precisely the
 * 246px padding window. The band WAS the list's own background
 * colour. (Page 3 took the fill branch and its target happens
 * to be #EDEDED itself, so it looked identical either way.)
 * Fix: branch 3 reads the host colour and compares it with the
 * page's target fill for the CURRENT theme (nothing is keyed
 * to #EDEDED; a dark host colour is compared against the dark
 * target the same way). Equal: skip, as before. Different: the
 * fill is layered OVER the host background (LayerDrawable,
 * fill on top). The host drawable object is neither mutated
 * nor replaced -- mutating its colour in place was rejected
 * because a host ColorDrawable may be a shared instance whose
 * colour other surfaces also read; wrapping it costs one
 * drawable and leaves the host's own state byte-identical,
 * it simply stops being the colour that shows in the window.
 * The comparison re-runs on every patrol pass, so a theme flip
 * or WeChat painting its background back is re-covered within
 * a tick, always rebuilt from the CURRENT background -- our
 * layers never stack.
 *
 * v2.2.2 (0.9) changes -- ONE fix: the grey band under the capsule
 * at a list's end (the last surviving piece of "之前导航栏留下的底").
 * Everything else is v2.2.1 verbatim.
 *
 * (0c) THE BAND IS THE PADDING WINDOW, NOT THE BLUR BAND. The
 * v2.2.1 install test pixel-proved what v2.2's item (A) got wrong:
 * with the blur band already held at 0, the band under the capsule
 * at list end is IDENTICAL in position and colour to v2.1's (left
 * sliver scan of the list-bottom screenshot: rows #FFFFFF down to
 * device y=2410, then #EDEDED to the bottom; her own screenshot
 * shows the same step at the same scaled offset). 2410 + 246 = the
 * screen's bottom edge, and 246px is EXACTLY the v1.1 clearance
 * padding (83dp) applyPageInsets adds to each page's list: the
 * window below the last row is the padding itself, and what shows
 * through it is the PAGE background (#EDEDED light) instead of the
 * row surface the eye expects to continue. (The blur-band zeroing
 * of item (A) stays -- it removes the band's own backdrop slab and
 * keeps the glass sample clean -- but it was never this band's
 * painter.) Fix: each padded list gets a background FILL in the
 * colour its own bottom window should continue, layered UNDER any
 * background the host already had (LayerDrawable), so host
 * background semantics are untouched; a host that already paints
 * an opaque ColorDrawable over the whole list is left alone ONLY
 * if that colour already is the fill -- v2.2.2 skipped it
 * unconditionally, which is the defect item (0d) fixes.
 * Per-page colours, pixel-sampled from the project's own
 * verification screenshots (see BUILD-NOTES): the two full-bleed
 * lists (conversations, contacts) continue their ROW surface
 * (#FFFFFF light / #191919 dark); the two card pages (discover,
 * profile) sit on the page background between cards, so their
 * window continues the PAGE colour (#EDEDED light / #111111
 * dark -- filling them with the card colour would flood the gaps
 * between every card group, a far bigger change). The fill is
 * re-asserted by the same patrol-driven applyPageInsets pass that
 * re-asserts the padding, and recolours in place on a theme flip.
 *
 * v2.2.1 (0.8) changes -- the two channel-level failures of v2.2,
 * root-caused by its install test, fixed and nothing else touched:
 *
 * (0a) SETTINGS CHANNEL: remote preferences -> ContentProvider.
 * v2.2 read the style through libxposed remote preferences; on
 * device, Vector 2.2 never pushed the update into the running
 * WeChat process (settings wrote tg_frost, the module read
 * live_glass for 3+ minutes, no CHANGED line ever fired). The
 * remote-prefs code is GONE. The module app now exposes a
 * read-only ContentProvider (TgBarSettingsProvider, authority
 * com.tgbar.probe.settings) over the same SharedPreferences group;
 * the module queries it live -- a 1s Handler ticker plus the patrol,
 * and a ContentObserver on the style URI for an instant wake when
 * the settings page writes (the provider re-broadcasts writes as
 * notifyChange). Budget: tap -> CHANGED log + re-style <= 2s.
 * Provider exposure is minimal: exported for reachability (the
 * reader runs as WeChat's UID), query() enforces a calling-UID
 * allowlist (this app + com.tencent.mm only), writes do not exist
 * on the surface, and a signature permission is unusable here by
 * construction (WeChat can never hold our signature's permission)
 * -- see BUILD-NOTES.
 *
 * (0b) GATE REWORK (the v2.2 capsule-vanishing bug). v2.2's gate
 * hid the dock when WeChat merely went to the BACKGROUND (it used
 * the bar's window visibility, which says nothing about the bar's
 * state), then locked itself out forever: the ancestor walk started
 * at the bar, whose parent is the dock, so once the dock was GONE
 * the walk always found "ancestor CapsuleDock visibility=GONE" and
 * the restore branch was unreachable; separately, a 1.5px transient
 * translation tripped the 0.5px threshold during plain foreground
 * use. The rework: the walk SKIPS the CapsuleDock itself and starts
 * from the dock's parent chain; the window-visibility signal is
 * DELETED; the translation threshold is 6px AND a displacement must
 * hold for 3 consecutive evaluations before the dock hides; the
 * global-visible-rect check is skipped while the dock is hidden
 * (a GONE parent makes the child's rect meaningless, so restore
 * depends only on WeChat ancestors' own properties, never on the
 * hidden subtree); and LauncherUI resume FORCE-restores the dock
 * first, then lets the gate re-evaluate from a clean state --
 * self-lock is structurally impossible.
 *
 * v2.2 (0.7) changes -- a settings page with two switchable faces,
 * plus the two issues the user caught in daily use of v2.1:
 *
 * (0) SETTINGS + DUAL STYLE. The module app grows a launcher
 * settings activity (TgBarSettingsActivity, styled after FlClash's
 * design language) with one choice: bar style = "live glass" (the
 * v2/v2.1 sampled glass) or "Telegram frost" (new). The choice is
 * stored in the module app's SharedPreferences group "tgbar_settings"
 * and read from inside WeChat. (v2.2 read it through libxposed
 * remote preferences; v2.2.1 replaced that channel -- see (0a).)
 * The patrol polls it (~1s); a change is logged with its value and
 * applied to the dock in place -- no reinstall, no WeChat restart.
 * "Telegram frost" is a FIXED material face in the spirit of the
 * Telegram pill in the user's reference screenshot: an opaque,
 * theme-aware material gradient (dark #343434 -> #282828 around the
 * Dock block tone, light #FFFFFF -> #F0F0F3 around the Dock card
 * tone) under the same specular highlight, edge light and two-layer
 * shadow as the glass, with the lens as an opaque platter one tone
 * up. It is a fixed material: no backdrop sampling, no refresh
 * latency, no flicker -- traded for not showing the live backdrop.
 * (v2.4.2: the sampled "live glass" style that used to sit beside
 * these two is removed entirely, sampling pipeline and all; the
 * system glass falls back to this frost face when the compositor
 * blur drawable cannot be created.)
 *
 * (A) SLAB UNDER THE DOCK AT LIST END ("之前导航栏留下的底").
 * Root cause (screenshot geometry + API evidence): each
 * FrostedContentView page paints a bottom blur band whose height is
 * exactly the STOCK bar's height (getBottomBlurAreaHeight() = 166px
 * = the stock LauncherUIBottomTabView's measured height). That band
 * is the stock bar's backdrop: blurred content under a tinted mask.
 * Mid-list it hides behind our dock and the scrolling content; at
 * the list's end there is no content left under it, so its tinted
 * base reads as a solid full-width slab under/around the pill --
 * literally the old navigation bar's base, left behind. The stock
 * bar no longer lives there, so the band has no job: v2.2 sets each
 * page's bottom blur area height to 0 (reflective
 * setBottomBlurAreaHeight, the API the diagnosis already verified),
 * re-asserted by the same patrol path that re-asserts list padding
 * in case WeChat re-sets it. Side benefit: the glass page-render
 * sample no longer contains WeChat's pre-blurred band either.
 *
 * (B) CAPSULE IN THE MINI-PROGRAM PANEL. Pulling the main UI down
 * into the "recent mini programs" panel hides the native bar (it is
 * faded / translated / clipped away with the main container), but
 * our dock is a sibling overlay with its own draw: it stayed behind,
 * and mid-transition geometry made it read as a big deformed pill
 * pressed to the panel's bottom. v2.2 makes the dock FOLLOW the
 * bar's real state: a gate evaluates the bar every frame (a
 * pre-draw hook on the dock itself) and on every patrol tick --
 * bar/ancestor visibility, alpha, translation, scale, and the bar's
 * global visible rect. Any deviation from the bar's normal state
 * hides the whole dock (GONE); the bar's return restores it and
 * re-samples the glass. The same gate guards the wrap path, so a
 * bar found mid-panel can never be (re)wrapped in a displaced state.
 * Every gate transition is logged with its reason, so the install
 * check can see exactly which signal fires on her device.
 * (v2.2.1 hardened this gate after its first version hid the dock
 * on mere app-backgrounding and self-locked -- see (0b).)
 *
 * v2 changes (styling pass; all v1.2 behaviour kept):
 *
 * (a) Light-mode dark rim around the pill -- ROOT CAUSE FOUND AND FIXED.
 * On-device light-mode measurement (v1.2 verification): a 1px grey edge
 * tracing the pill's own contour (screen y=2403 at the pill's top edge),
 * invisible in dark mode. It is the dock drawable's own rendering, not
 * the (already fixed) bar hairline. In DockDrawable.draw() the two
 * shadow passes set the paint colour to OPAQUE BLACK and drew the full
 * pill shape twice (to cast the shadows), and only the third pass laid
 * the surface colour on top. Anti-aliasing blends ~1px at the contour;
 * that fringe cannot fully cover the black underdraw, so a dark rim
 * leaks around the whole outline. Dark surface #2E2E2E over a black
 * fringe is invisible; light surface #F9F9F9 over it reads as a fine
 * black line. (Ruled out: the drawable has no stroke anywhere; the
 * clipBounds lives on the bar INSIDE the pill, not on the pill contour;
 * the light-strength shadows are alpha 0.08/0.04, far too soft to draw
 * a hard 1px line.) Fix, following the Dock's no-stroke + soft-shadow
 * design: the shadow passes now fill with the SURFACE colour itself --
 * a shadow's colour comes from setShadowLayer's argument, never from
 * the fill -- so the contour fringe blends surface-against-background
 * like any normal anti-aliased edge, in both themes.
 *
 * (b) Liquid glass, prism_ui style -- REAL sampled background blur,
 * honestly graded. The pill surface is no longer an opaque fill: the
 * module PixelCopy-samples the actual window pixels behind the pill,
 * blurs them (CPU separable box blur, 2 iterations over a half-scale
 * capture -- a Gaussian approximation of the real pixels), and draws
 * that under a translucent theme tint, a top specular highlight and a
 * translucent edge light, per the prism_ui liquid-glass parameters
 * (dark glass tint = surfaceContainerHighest family; glass lens =
 * translucent platter, tone ~90 light / ~4 dark). What this is NOT:
 * it is not live composited glass like Flutter's. Captures happen ONLY
 * at rest -- after wrap, after a tab switch, and after list scrolling
 * SETTLES (the 1s patrol compares list scroll offsets; a capture fires
 * only when content has been stable >= 650ms and >= 2.5s since the
 * last one). While a list is actively scrolling, the glass shows the
 * last settled sample. No per-frame sampling, ever. If PixelCopy
 * fails, the previous glass frame is kept; if none exists yet, the
 * pill falls back to the v1.2 opaque surface (with the same highlight
 * and edge light). During a capture the pill surface and lens hide
 * for ~2 frames (the native bar's icons stay up; at the chosen blur
 * radius their ghosts in the sample dissolve -- see BUILD-NOTES).
 * The RenderEffect GPU blur route was rejected on purpose: drawing a
 * RenderNode into a bitmap-backed (non-hardware-accelerated) canvas
 * makes the blur result device-dependent; the CPU route is slower
 * per capture but deterministic, and captures are rare by design.
 *
 * v2.1 (0.6) changes -- three on-device-verified v2 feel problems,
 * each root-caused by the v2 install verification (pixel sweeps, a
 * frame-diffed screen recording, full log statistics). Everything else
 * is v2 behaviour, untouched.
 *
 * (1) TAB-SWITCH FLICKER. On capture, v2 hid the whole pill surface
 * (surfaceHidden made GlassDockDrawable.draw() return outright --
 * face, shadow, highlight, edge light AND lens all vanished) for ~2
 * frames, and the capture was scheduled ~200ms AFTER the switch, when
 * the page had already settled -- so "capsule disappears, capsule
 * pops back" played as its own isolated visual event (recording:
 * second pulse 0.17-0.33s after the switch, pill gone for 1-2
 * frames), plus a brightness step when the new sample landed
 * (measured 229 -> 236). v2.1 removes the hide from the primary path
 * entirely: the sample is produced by SOFTWARE-RENDERING THE CURRENT
 * PAGE (FrostedContentView subtree) into an offscreen bitmap, clipped
 * to the pill rect. The dock is a SIBLING of the page, not part of
 * its subtree, so self-capture is impossible by construction and the
 * on-screen frame stream is never touched -- the pill cannot blink.
 * (Bonus: the native bar is not in the page subtree either, so the
 * v2 "icon ghost" caveat is gone too.) The old PixelCopy+hide path
 * survives only as a fallback for when the page render comes back
 * blank/failed (logged as such). The tab-switch capture delay drops
 * from 200ms to 30ms, and a landed sample now CROSSFADES in over
 * 140ms instead of swapping in one step, which spreads the (real)
 * brightness difference between old and new backdrop across ~8
 * frames instead of one.
 *
 * (2) SCROLL-SETTLE REFRESH LATE BY ~47-55s (design budget was
 * 2-4s). v2's scroll tracking lived inside the pre-draw patrol: the
 * patrol only runs when a frame is being drawn, and once the list
 * stops moving the window goes quiet -- no frames, no patrol ticks,
 * so the "stable for 650ms" check itself starved until some
 * unrelated draw woke it up. v2.1 moves scroll detection to real
 * events + a clock: every padded list gets a
 * ViewTreeObserver.OnScrollChangedListener (attaches alongside the
 * padding, never touches WeChat's own OnScrollListener slot), each
 * signature change opens/extends a per-list "scroll episode", and a
 * 250ms Handler ticker (alive only while an episode is open) fires
 * the settle capture ~650ms after the last change -- independent of
 * frame production. The patrol signature check remains as a
 * backstop feeding the same episode machinery. Full-process logging:
 * listener attach, episode start, settle (duration / change count /
 * final signature), min-interval deferrals, and the capture result
 * are all logged, so the mechanism is auditable end to end (v2 had
 * no intermediate scroll lines at all). Patrol capture min interval
 * 2500ms -> 1500ms; with settle 650ms + capture ~100ms the
 * stop-to-refresh total lands under ~1s in the normal case, ~2.2s
 * worst case when a capture just ran. The tab-switch fixed delay
 * also drops (200ms -> 30ms) and forced captures debounce at 60ms,
 * targeting setTo->install < 120ms.
 *
 * (3) RECTANGULAR FRAME AROUND THE CAPSULE. The two shadowLayer
 * shadows need ~71px to decay (measured), but the dock gave them an
 * 8dp (~24px) "shadow room" and the dock's drawing is clipped to
 * the dock's own bounds (parent clipChildren + the dock's software
 * layer bitmap), so the not-yet-decayed shadow wash was sliced
 * along the dock's four straight edges -- a tinted rectangle around
 * the pill (light-mode pixel proof: 241 inside vs 255 outside,
 * the step exactly on the dock boundary lines; heaviest at the
 * bottom, where the +8dp offset pushes the shadow). v2.1 grows the
 * room to 30dp (~89px > the measured 71px decay): the dock's bounds
 * now extend past the visible pill on every side (its layout
 * margins go slightly negative, which FrameLayout handles as plain
 * offsets), the shadow decays to ~zero BEFORE any boundary, and
 * the only remaining cut is the physical screen edge, where the
 * shadow's tail is already negligible. Pill position is unchanged:
 * pillBottomOffset still derives from the same target, the bigger
 * room is absorbed by the (now negative) dock bottom margin.
 *
 * v1.2 change (single-purpose): kill the 1px bright hairline the native
 * bar paints along its own top edge. On-device pixel evidence (v1.1):
 * with the bar wrapped, its top row (screen y = bar top, the full bar
 * width) is solid #383838 while the rows below already show the pill
 * surface -- in the stock layout that row is the bar's top border
 * against the page and goes unnoticed; inside the capsule it reads as a
 * stray line across the pill's upper face, on all four pages (they share
 * the one bar). The stroke is NOT the bar's background drawable (restyle
 * already nulls that and the line survives), and the decompiled bar class
 * has no onDraw override, so the exact painter inside the bar's subtree
 * is beside the point: v1.2 clips the bar's top physical pixel row via
 * View.setClipBounds, re-asserted by the same restyle()/patrol path that
 * already fights WeChat's background re-brushing. clipBounds is a
 * draw-only clip of the view's whole subtree: layout, touch targets,
 * icons, labels and badges are untouched, and the clipped row provably
 * contains nothing else (pixel scan: uniformly #383838, edge to edge).
 *
 * What it does:
 *  - wraps the native LauncherUIBottomTabView in a floating pill "dock"
 *    (Miuix glass-bar parameters since v2.4 item 0g: 54dp tall, 24dp
 *    side margins, Miuix bottom-inset rule, stadium shape, single
 *    Float shadow, dark surface #2E2E2E; FlClash parameters through
 *    v2.3-probe),
 *  - keeps the native bar fully in charge of icons / labels / badges /
 *    clicks / selection -- we only clear its opaque backgrounds and
 *    re-house it,
 *  - draws an animated indicator (item 0h) behind the selected tab,
 *    following setTo(int) and the pager's scroll stream,
 *  - keeps the CustomViewPager FULL HEIGHT and instead gives each page's
 *    own scrollable list 53dp of extra bottom padding (clipToPadding=
 *    false; 83dp through v2.2.3, 64dp in v2.2.4 item 0e, re-derived
 *    for the new geometry in v2.4 item 0g), so
 *    content scrolls behind the floating dock and the last item can
 *    still (nearly) clear it,
 *  - re-applies everything after WeChat rebuilds the bar, via a layered
 *    trigger set (see below).
 *
 * v0.1 lesson #1 (why the probe's MainTabUI.d() hook never fired):
 * the classes resolved through onPackageLoaded's default ClassLoader are
 * NOT the copies that execute -- WeChat's runtime classes come from the
 * Tinker patch class-loading path, so hooks landed on a dead copy.
 * v1 therefore resolves hook targets through the ClassLoader of a LIVE
 * object (the resumed LauncherUI activity / the found bar instance) and
 * dedupes hooks per Class-object identity. (Verified on device in v1:
 * sameClassAsDefaultLoader=false for the executing copy.)
 *
 * v0.1 lesson #2: no module-private-dir log sink. From inside the host
 * process that path is unreachable (Android 11+ package visibility makes
 * createPackageContext throw NameNotFoundException, and the host UID could
 * not write into the module app's private dir anyway). Sinks are the host
 * external files dir (primary) and the host files dir (fallback) -- both
 * host-UID writable.
 *
 * v1 lesson (why v1.1 changes the inset strategy): v1 inset the pager
 * itself (CustomViewPager bottomMargin = 246px). That lifts the WHOLE
 * viewport: the vacated 246px strip shows the window ancestor chain's own
 * background (WeChat's BW_20, #303030), and each FrostedContentView's
 * bottom blur band travels up with its page -- so the dock ended up
 * floating over bare window background instead of over content, with a
 * hard edge where the viewport was cut. v1.1 leaves the pager alone;
 * the clearance moves to the content side (per-page list padding), the
 * pages keep their full height, their bottom blur bands stay at the real
 * screen bottom -- behind the dock, where WeChat designed them to be.
 *
 * v1 log-hygiene lessons, fixed in v1.1:
 *  - WeChat calls setTo(int) twice per user tab switch (tab handler +
 *    ViewPager page-change callback, ~5-20ms apart). Identical setTo
 *    events within 300ms on the same bar are coalesced into one log line
 *    and one lens move.
 *  - WeChat re-brushes the bar's background roughly once a second, so
 *    the patrol corrects drift about once a second. Those corrections
 *    are real but are now counted silently and summarised at most once
 *    per 30s instead of one line per correction.
 *
 * Re-apply triggers, in order of preference:
 *  1. MainTabUI.d() hook (installed on the executing class copy)
 *  2. LauncherUIBottomTabView constructor hook (a new bar was just built)
 *  3. LauncherUI resume re-check (proven path from the probe)
 *  4. throttled pre-draw patrol on the decor view (final safety net:
 *     catches silent rebuilds, WeChat re-brushing the bar background,
 *     and pages whose list padding drifted)
 */
public class TgBarProbeModule extends XposedModule {

    private static final String TAG = "TgBarCapsule";
    private static final String TARGET_PKG = "com.tencent.mm";
    private static final String CLS_LAUNCHER_UI = "com.tencent.mm.ui.LauncherUI";
    private static final String CLS_MAIN_TAB_UI = "com.tencent.mm.ui.MainTabUI";
    private static final String CLS_BOTTOM_TAB = "com.tencent.mm.ui.LauncherUIBottomTabView";
    private static final String CLS_FROSTED = "com.tencent.mm.ui.FrostedContentView";
    private static final String LOG_FILE_NAME = "tgbar-capsule.log";
    private static final String LINE_PROBE_FILE = "tgbar-lineprobe.on";
    private static final int MAX_BUFFERED_LINES = 1000;
    private static final int MAX_DUMP_NODES = 6000;
    private static final long SETTO_COALESCE_MS = 300;
    private static final long PATROL_SUMMARY_MS = 30000;

    // ---- Dock geometry ----
    // Through v2.3-probe these were the FlClash NavigationDock
    // parameters (flclash-params.md). v2.4 (item 0g) switches to
    // the Miuix glass navigation bar (miuix-params.md 1.1):
    // height 54dp, side margins 24dp (the component's example
    // value), bottom margin by the Miuix inset rule (see
    // miuixBottomTargetPx).
    private static final float BAR_HEIGHT_DP = 54f;      // dock pill height
    // v2.4 (item 0g): the clearance keeps v2.2.4's chosen feel
    // under the new geometry, computed from MEASURED values:
    // the old pill's top sat at 252px (bottom offset 62px +
    // real height 190px) and the 190px clearance parked the
    // last row 62px (~21dp) behind it. The new pill's top
    // sits at 220px (bottom offset 59px by the Miuix 20dp
    // floor -- her phone's inset reads 0 -- + real height
    // 161px), so 220 - 62 = 158px ~ 53dp preserves the same
    // 62px tuck. If a future device lands in the bottom
    // rule's middle band, this constant stays 53 -- the tuck,
    // not the number, is the invariant only at the 20dp floor.
    private static final float CLEARANCE_DP = 53f;       // list bottom clearance
    private static final float BAR_PADDING_DP = 4f;      // bar inset from pill edge
    private static final float EDGE_MARGIN_DP = 24f;     // pill side margin
    // v2.1: the shadow room must fit the FULL decay of the two
    // shadowLayer shadows (~71px measured on device in v2, where the
    // 8dp/~24px room sliced the wash at the dock's bounds and drew a
    // tinted rectangle around the pill). 30dp (~89px at her density)
    // clears the measured decay with margin; the dock's layout margins
    // absorb the growth (they go negative), the pill does not move.
    private static final float ROOM_DP = 30f;            // transparent shadow room inside dock bounds
    private static final float MAX_PILL_WIDTH_DP_4 = 360f;  // max pill width, <5 items
    private static final float MAX_PILL_WIDTH_DP_N = 398f;  // max pill width, >=5 items
    // v2.4 (item 0h): the Miuix indicator -- 48dp tall (bar
    // 54dp - 2x the 3dp IndicatorPaddingVertical), overhanging
    // its cell by 5dp per side. Fill history: theme tint 6%/12%
    // (v2.4) -> 18%/24% (v2.4.2) -> opaque solid grey (v2.4.3,
    // see LENS_FILL_* below).
    private static final float LENS_HEIGHT_DP = 48f;     // Miuix indicator height
    private static final float LENS_OVERHANG_DP = 8f;    // per-side cell overhang (round 2: wider pill)
    // v2.4.2 (sys-glass "milky" pass, miuix-params.md ch.8):
    // the indicator fill is firmer than the Miuix table's base
    // values -- the official Calendar's sampled indicator is
    // #D8D9D9, a solid grey step below its #EBEBEB bar body,
    // where the table's 6% read as ~#F0F0F0 (nearly invisible).
    // Light went 6% -> 18% black; dark went 12% -> 24% white.
    // v2.4.3 (her 13:36 side-by-side call): even 18%/24% still
    // reads DIRTY -- a translucent wash over the live blur lets
    // whatever sits behind the capsule (avatar colours, the
    // green badge dot) bleed into the indicator, mottling it.
    // The official indicator is a clean, uniform, effectively
    // SOLID grey pill: its colour is its own and the backdrop
    // does not get in. The sys-style fill therefore becomes an
    // opaque solid -- light IS the sampled official #D8D9D9;
    // dark is the corresponding solid step above the dark
    // face. Only the sys style uses these -- the Telegram
    // frost keeps its opaque platter colours.
    private static final int LENS_FILL_LIGHT = 0xFFD8D9D9;  // official sampled solid grey
    private static final int LENS_FILL_DARK = 0xFF525252;   // solid step above the dark face
    // v2.4.2 end gap (her 13:15 note): the indicator must keep
    // a small constant clearance from the pill's inner edges
    // at the two end cells. Sampled from her Xiaomi Calendar
    // screenshot (11891_3_9xc5.jpg, 940px wide): pill spans
    // x[57,885], the icon grid x[74,865], the selected
    // indicator overhangs its cell by only ~2px (~1dp), so an
    // end-cell selection would rest ~14.7px (~19 device px,
    // ~7dp) inside the pill edge. Ours had the opposite sign:
    // grid inset BAR_PADDING_DP=4dp minus the 5dp overhang
    // pokes the indicator ~1dp PAST the pill edge at tabs 0/3.
    // spanFor/pushIndicatorSpan therefore clamp the span to
    // rest LENS_END_GAP_DP inside the pill edges; middle cells
    // (whose spans never reach the clamp) are untouched.
    private static final float LENS_END_GAP_DP = 3f;     // = vertical inset: concentric curves
    // Indicator springs (miuix-params.md 1.6, Folme zeta /
    // response; stiffness = (2pi/response)^2): front edge
    // 0.7/0.4s, back edge 0.75/0.5s, drag follow 1.0/0.15s.
    private static final float SPRING_FRONT_K = 247f;
    private static final float SPRING_FRONT_Z = 0.7f;
    private static final float SPRING_BACK_K = 158f;
    private static final float SPRING_BACK_Z = 0.75f;
    private static final float SPRING_DRAG_K = 1755f;
    private static final float SPRING_DRAG_Z = 1.0f;
    // Fallback/no-backdrop surface = Miuix surfaceContainer
    // (miuix-params.md 1.2/1.5): light #FFFFFF, dark #242424.
    private static final int SURFACE_DARK = 0xFF242424;
    private static final int LENS_DARK = 0xFF404040;
    private static final int SURFACE_LIGHT = 0xFFFFFFFF;
    private static final int LENS_LIGHT = 0xFFE6E6E6;   // approx of surfaceContainerHighest (light)

    // Specular top highlight (white, fading out by ~55% of pill
    // height). v2.4.2: in the sys style the sheen is drawn at
    // ~1/3 strength -- it pushed the read toward clear glass,
    // against the milky direction (miuix-params.md 8.2-5).
    private static final int GLASS_HIGHLIGHT_DARK = 0x2EFFFFFF;   // ~18%
    private static final int GLASS_HIGHLIGHT_LIGHT = 0x59FFFFFF;  // ~35%

    // Settings channel. The settings activity (module app side)
    // writes SharedPreferences group PREFS_GROUP; the module reads
    // the value from inside WeChat by querying TgBarSettingsProvider
    // (v2.2.1 -- the v2.2 libxposed remote-preferences channel never
    // delivered updates into the running process and is removed).
    // Package-visible (not private) so TgBarSettingsActivity and
    // TgBarSettingsProvider can use the same constants -- they are
    // compile-time constants, inlined at the use site, so neither
    // class ever loads this one.
    static final String PREFS_GROUP = "tgbar_settings";
    static final String KEY_BAR_STYLE = "bar_style";
    // v2.4.7: the Telegram frost style is REMOVED (her call
    // 2026-12-08 14:37 -- with the tuning sliders open, the
    // system glass can be dialled to the frost look, and the
    // new gradient option below covers the frost face's
    // signature gradient). The system glass is the ONLY
    // material now, and if its blur drawable cannot be
    // created the face falls back to a plain gradient fill
    // (see GlassDockDrawable). The bar_style key is retired:
    // the provider still serves the row for older readers,
    // but this module never queries it and any stored value
    // (sys_glass / tg_frost / legacy live_glass) is ignored.
    // STYLE_SYS_GLASS survives only because the settings-app
    // classes reference the constant as a stored default.
    static final String STYLE_SYS_GLASS = "sys_glass";
    // Miuix BlurDefaults radius (miuix-params.md 1.2/1.3): 20dp.
    private static final float SYS_BLUR_DP = 80f; // round10: whole-bar strong gaussian
    // v2.4.2 sys-glass tints -- the "milky" pass (miuix-params.md
    // ch.8). v2.4's light tint was plain white at 55%: white over
    // a white page is a zero-step surface (#F1F1F1..#FFFFFF
    // sampled -- the capsule all but vanished), while the
    // official Calendar bar sits at #EBEBEB on white, one clear
    // grey step down. The tint therefore carries its own grey
    // and more opacity: #DCDCDC at 58%. First cut (#D9D9D9 at
    // 60%) measured #E8E8E8 on the white chat page -- 3 levels
    // under the #EBEBEB target; this value is the one-step
    // correction from that measurement (58% x 220 over a ~255
    // backdrop composites to ~235). Dark mirrors it as a milky
    // grey: the base moves #242424 -> #333333 and alpha 60% ->
    // 65%, so the dark surface reads as a soft grey entity one
    // step above the dark page instead of a near-black veil.
    private static final int SYS_TINT_LIGHT = 0x94DCDCDC;   // #DCDCDC x 58%
    private static final int SYS_TINT_DARK = 0xA6333333;    // #333333 x 65%
    // Miuix puredThinGlass three blend layers (miuix-params.md
    // 1.2), drawn as a veil over the blurred backdrop inside an
    // isolated layer so the blend modes act on the glass face
    // only, never on the page around the pill. Layer 1 is
    // PlusDarker in the table; Android BlendMode has no
    // PlusDarker, DARKEN is the closest stock mode (both only
    // ever pull the backdrop down by the layer colour).
    // Light: #05000000 PlusDarker / #99FFFFFF SoftLight /
    //        #66FFFFFF HardLight.
    // Dark:  #1A000000 PlusDarker / #66565656 Luminosity /
    //        #993F3F3F Overlay.
    private static final int[] BLEND_LIGHT = {0x03000000, 0x4DFFFFFF, 0x33FFFFFF};
    private static final int[] BLEND_DARK = {0x0D000000, 0x33565656, 0x4D3F3F3F};

    // ---------------------------------------------------------------
    // v2.4.4: user tuning ("parameter-open" build, her call
    // 2026-12-08 13:59). Instead of another round of
    // sample-and-freeze, the values below live in the settings
    // page as sliders and reach this process through the same
    // provider channel as the bar style (extended to multiple
    // keys, see TgBarSettingsProvider). Defaults are EXACTLY
    // the v2.4.3 shipped values for everything except the
    // indicator fill, which starts translucent per her 13:52
    // direction (the v2.4.3 opaque solid read dirty against
    // the capsule; the translucent start is the official
    // colour at 85% -- readable, but the live material shows
    // through). Ranges are clamped on read so no slider state
    // can push the capsule off-screen or invisible.
    static final String KEY_TINT_LIGHT_COLOR = "tint_light_color";
    static final String KEY_TINT_LIGHT_ALPHA = "tint_light_alpha";
    static final String KEY_TINT_DARK_COLOR = "tint_d_color";
    static final String KEY_TINT_DARK_ALPHA = "tint_d_alpha";
    static final String KEY_BLUR_DP_X10 = "blur_dp_x10";
    static final String KEY_LENS_LIGHT_COLOR = "lens_light_color";
    static final String KEY_LENS_LIGHT_ALPHA = "lens_light_alpha";
    static final String KEY_LENS_DARK_COLOR = "lens_d_color";
    static final String KEY_LENS_DARK_ALPHA = "lens_d_alpha";
    static final String KEY_BAR_HEIGHT_DP_X10 = "bar_h_dp_x10";
    static final String KEY_EDGE_MARGIN_DP_X10 = "edge_m_dp_x10";
    static final String KEY_BOTTOM_DP_X10 = "bottom_dp_x10";
    static final String KEY_LENS_HEIGHT_DP_X10 = "lens_h_dp_x10";
    static final String KEY_EDGE_ALPHA_PCT = "edge_alpha_pct";
    static final String KEY_SHADOW_ALPHA_PCT = "shadow_alpha_pct";
    // v2.4.7: the gradient option that replaces the frost
    // face's built-in gradient -- a linear shade laid over
    // the sys-glass tint (the blur drawable itself only takes
    // a flat tint, so the gradient is an extra drawable
    // layer in GlassDockDrawable). The indicator is NOT
    // touched by it (it wears its own tuned fill).
    static final String KEY_GRADIENT_ON = "gradient_on";
    static final String KEY_GRADIENT_DIR = "gradient_dir";
    static final String KEY_GRADIENT_STRENGTH_PCT = "gradient_strength_pct";
    static final String[] TUNING_KEYS = {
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

    // Defaults = hand-tuned values, frozen for the v0.24.0
    // public release (2026-12-08): the parameter set the
    // author settled on in daily use. Keys never explicitly
    // written during tuning keep the values they were
    // effectively running at.
    static final int DEF_TINT_LIGHT_COLOR = 0xFFFFFF;
    static final int DEF_TINT_LIGHT_ALPHA = 235;            // ~92% (round12)
    static final int DEF_TINT_DARK_COLOR = 0x333333;
    static final int DEF_TINT_DARK_ALPHA = 0xE6;            // 90% (round12)
    static final int DEF_BLUR_DP_X10 = 800;                 // 80.0dp (round11)
    static final int DEF_LENS_LIGHT_COLOR = 0xDCDCDC;
    static final int DEF_LENS_LIGHT_ALPHA = 170;            // ~67%
    static final int DEF_LENS_DARK_COLOR = 0x525252;
    static final int DEF_LENS_DARK_ALPHA = 171;             // ~67%
    static final int DEF_BAR_HEIGHT_DP_X10 = 540;           // 54.0dp
    static final int DEF_EDGE_MARGIN_DP_X10 = 240;          // 24.0dp
    static final int DEF_BOTTOM_DP_X10 = 200;               // 20.0dp
    static final int DEF_LENS_HEIGHT_DP_X10 = 480;          // 48.0dp
    static final int DEF_EDGE_ALPHA_PCT = 100;
    static final int DEF_SHADOW_ALPHA_PCT = 100;
    // Gradient defaults (v0.24.0 revision): OFF by default;
    // direction 1 = top dark / bottom light and strength 1%
    // are retained for when the user enables it (range 0-40,
    // 0 = flat).
    static final int DEF_GRADIENT_ON = 0;
    static final int DEF_GRADIENT_DIR = 1;
    static final int DEF_GRADIENT_STRENGTH_PCT = 1;

    /** Immutable snapshot of every user-tunable value. */
    static final class Tuning {
        int tintLightColor, tintLightAlpha, tintDarkColor, tintDarkAlpha;
        float blurDp;
        int lensLightColor, lensLightAlpha, lensDarkColor, lensDarkAlpha;
        float barHeightDp, edgeMarginDp, bottomDp, lensHeightDp;
        int edgeAlphaPct, shadowAlphaPct;
        boolean gradientOn;
        int gradientDir, gradientStrengthPct;

        static Tuning defaults() {
            Tuning t = new Tuning();
            t.tintLightColor = DEF_TINT_LIGHT_COLOR;
            t.tintLightAlpha = DEF_TINT_LIGHT_ALPHA;
            t.tintDarkColor = DEF_TINT_DARK_COLOR;
            t.tintDarkAlpha = DEF_TINT_DARK_ALPHA;
            t.blurDp = DEF_BLUR_DP_X10 / 10f;
            t.lensLightColor = DEF_LENS_LIGHT_COLOR;
            t.lensLightAlpha = DEF_LENS_LIGHT_ALPHA;
            t.lensDarkColor = DEF_LENS_DARK_COLOR;
            t.lensDarkAlpha = DEF_LENS_DARK_ALPHA;
            t.barHeightDp = DEF_BAR_HEIGHT_DP_X10 / 10f;
            t.edgeMarginDp = DEF_EDGE_MARGIN_DP_X10 / 10f;
            t.bottomDp = DEF_BOTTOM_DP_X10 / 10f;
            t.lensHeightDp = DEF_LENS_HEIGHT_DP_X10 / 10f;
            t.edgeAlphaPct = DEF_EDGE_ALPHA_PCT;
            t.shadowAlphaPct = DEF_SHADOW_ALPHA_PCT;
            t.gradientOn = DEF_GRADIENT_ON != 0;
            t.gradientDir = DEF_GRADIENT_DIR;
            t.gradientStrengthPct = DEF_GRADIENT_STRENGTH_PCT;
            return t;
        }

        int argbTint(boolean dark) {
            // Round 12: alpha floor so stored tuning cannot
            // reopen text legibility through the capsule.
            int a = dark ? Math.max(0xE6, tintDarkAlpha)
                    : Math.max(235, tintLightAlpha);
            return (a << 24) | (dark ? tintDarkColor : tintLightColor);
        }

        int argbLens(boolean dark) {
            return dark ? (lensDarkAlpha << 24) | lensDarkColor
                    : (lensLightAlpha << 24) | lensLightColor;
        }

        boolean sameAs(Tuning o) {
            return o != null
                    && tintLightColor == o.tintLightColor
                    && tintLightAlpha == o.tintLightAlpha
                    && tintDarkColor == o.tintDarkColor
                    && tintDarkAlpha == o.tintDarkAlpha
                    && blurDp == o.blurDp
                    && lensLightColor == o.lensLightColor
                    && lensLightAlpha == o.lensLightAlpha
                    && lensDarkColor == o.lensDarkColor
                    && lensDarkAlpha == o.lensDarkAlpha
                    && barHeightDp == o.barHeightDp
                    && edgeMarginDp == o.edgeMarginDp
                    && bottomDp == o.bottomDp
                    && lensHeightDp == o.lensHeightDp
                    && edgeAlphaPct == o.edgeAlphaPct
                    && shadowAlphaPct == o.shadowAlphaPct
                    && gradientOn == o.gradientOn
                    && gradientDir == o.gradientDir
                    && gradientStrengthPct == o.gradientStrengthPct;
        }

        String describe() {
            return "tintL=#" + hex6(tintLightColor) + "@" + tintLightAlpha
                    + " tintD=#" + hex6(tintDarkColor) + "@" + tintDarkAlpha
                    + " blur=" + blurDp
                    + " lensL=#" + hex6(lensLightColor) + "@" + lensLightAlpha
                    + " lensD=#" + hex6(lensDarkColor) + "@" + lensDarkAlpha
                    + " barH=" + barHeightDp + " edgeM=" + edgeMarginDp
                    + " bottom=" + bottomDp + " lensH=" + lensHeightDp
                    + " edgeA=" + edgeAlphaPct + "% shadowA=" + shadowAlphaPct + "%"
                    + " grad=" + (gradientOn ? "on" : "off")
                    + "(dir=" + gradientDir + ",str=" + gradientStrengthPct + "%)";
        }

        private static String hex6(int rgb) {
            return String.format(Locale.US, "%06X", rgb & 0xFFFFFF);
        }
    }

    private static int clampInt(int v, int lo, int hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    private static float clampDpX10(int x10, int loX10, int hiX10) {
        return clampInt(x10, loX10, hiX10) / 10f;
    }
    // v2.4.3: the v2.4.2 outer tray is REMOVED (her call, from
    // her own eyes on the real Calendar app: the official bar
    // has NOTHING around it -- the pill itself is the whole
    // floating glass capsule; the ch.8 "#ECECEE tray" sampling
    // conclusion is void). The capsule is back to a single pill
    // layer; everything else from v2.4.2 (milky tints, lens
    // fills, end-gap clamping, toned-down edge stroke) stays.
    // v2.2.1 provider channel: live IPC query, a 1s poll ticker, and
    // a ContentObserver for instant wake on writes (provider calls
    // notifyChange when the settings page stores a new style).
    private static final Uri SETTINGS_URI =
            Uri.parse("content://com.tgbar.probe.settings/bar_style");
    // v2.4.4: the tuning keys ride a second URI on the same
    // provider; the observer is registered on the authority
    // root (descendants) so a write to either wakes the poll.
    private static final Uri TUNING_URI =
            Uri.parse("content://com.tgbar.probe.settings/tuning");
    private static final Uri SETTINGS_ROOT_URI =
            Uri.parse("content://com.tgbar.probe.settings");
    private static final long STYLE_POLL_MS = 1000;

    // Fallback face (was the v2.2 "Telegram frost" face through
    // v2.4.6): an opaque material gradient (top -> bottom),
    // theme-aware, around the Dock surface tones (dark block
    // #2E2E2E, light card #F9F9F9). Since v2.4.7 this is ONLY
    // the sys-glass fallback for when the compositor blur
    // drawable cannot be created. No backdrop content, by design.
    private static final int FROST_FACE_DARK_TOP = 0xFF343434;
    private static final int FROST_FACE_DARK_BOT = 0xFF282828;
    private static final int FROST_FACE_LIGHT_TOP = 0xFFFFFFFF;
    private static final int FROST_FACE_LIGHT_BOT = 0xFFF0F0F3;
    // v2.2.2 list-end fill (class doc item 0c): the colour painted
    // at each page list so the bottom-padding window continues
    // the surface the eye expects. Indexed by pager page order
    // (0 conversations, 1 contacts, 2 discover, 3 profile), values
    // pixel-sampled from the project's verification screenshots:
    // pages 0/1 are full-bleed row lists -> row surface; pages 2/3
    // are card pages -> the page background the cards float on.
    private static final int[] LIST_FILL_LIGHT =
            {0xFFFFFFFF, 0xFFFFFFFF, 0xFFEDEDED, 0xFFEDEDED};
    private static final int[] LIST_FILL_DARK =
            {0xFF191919, 0xFF191919, 0xFF111111, 0xFF111111};

    private final ExecutorService io = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "TgBarCapsule-IO");
        t.setDaemon(true);
        return t;
    });
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final List<String> bufferedLines = new ArrayList<>();
    private final List<File> logFiles = new ArrayList<>();
    private volatile File dumpDir;
    private volatile boolean sinksResolved;
    private WeakReference<Activity> homeActivityRef;

    // Class-object bookkeeping for the classloader-copy problem.
    private volatile Class<?> defaultLoaderMainTabClass;
    private volatile Class<?> defaultLoaderBottomTabClass;
    private final Set<Class<?>> hookedMainTabClasses =
            Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));
    private final Set<Class<?>> hookedBottomTabClasses =
            Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));
    private final WeakHashMap<Class<?>, Method> curIdxMethods = new WeakHashMap<>();

    // Live capsule state.
    private WeakReference<CapsuleDock> dockRef;
    private WeakReference<View> barRef;
    private WeakReference<View> pagerRef;
    private boolean pagerMarginNoted;
    // v2.4 (item 0h): the pager instance the indicator's
    // OnPageChangeListener proxy is attached to (one attempt
    // per instance), and the once-only failure latch.
    private View pagerListenerTarget;
    private boolean pagerListenerFailed;
    private int pillBottomOffsetPx = -1;   // pill bottom edge above contentView bottom edge
    // Freeform fix (v0.24.0 revision): parent (contentView) size
    // at the last geometry apply. Geometry is otherwise only
    // re-derived when a tuning value changes, so a window resize
    // (fullscreen <-> freeform, freeform drag-resize) left the
    // dock at its fullscreen-derived fixed width and bottom
    // margin. The patrol compares the live parent size against
    // this baseline and re-derives on a real change.
    private int lastGeomParentW = -1;
    private int lastGeomParentH = -1;
    private float lastGeomDensity = -1f;
    private WeakReference<View> patrolDecorRef;
    private long lastPatrolMs;
    private long lastDumpMs;
    private int dumpSeq;

    // Per-page list padding bookkeeping (v1.1 content-side inset).
    private final WeakHashMap<View, Integer> listOrigPadBottom = new WeakHashMap<>();
    private final WeakHashMap<View, Integer> listExpectedPadBottom = new WeakHashMap<>();
    private final Set<View> listDetailLogged =
            Collections.newSetFromMap(new WeakHashMap<>());
    private final Set<View> pageBandLogged =
            Collections.newSetFromMap(new WeakHashMap<>());
    private final Set<View> pageNoListLogged =
            Collections.newSetFromMap(new WeakHashMap<>());

    // v2.2.2 list-end fill bookkeeping: the background each list had
    // when we first layered our fill under it (adopted anew if the
    // host replaces the background under us), the fill drawable we
    // installed (a plain ColorDrawable, or a LayerDrawable with the
    // host's own drawable on top), the colour it currently shows,
    // and the lists we deliberately leave alone because the host
    // already paints an opaque colour over the whole list.
    // v2.2.3 adds: the fill ColorDrawable itself (so a theme flip
    // recolours OUR paint wherever it sits in the layer stack,
    // under or over the host), and a separate first-cover log set
    // (a list that was once skipped as "host coloured" must still
    // get its cover logged when the comparison later fails).
    private final WeakHashMap<View, Drawable> listOrigBackground = new WeakHashMap<>();
    private final WeakHashMap<View, Drawable> listFillDrawable = new WeakHashMap<>();
    private final WeakHashMap<View, ColorDrawable> listFillPaint = new WeakHashMap<>();
    private final WeakHashMap<View, Integer> listFillColor = new WeakHashMap<>();
    private final Set<View> listFillHostColored =
            Collections.newSetFromMap(new WeakHashMap<>());
    private final Set<View> listFillLogged =
            Collections.newSetFromMap(new WeakHashMap<>());
    private final Set<View> listFillCoverLogged =
            Collections.newSetFromMap(new WeakHashMap<>());

    // setTo coalescing (WeChat fires it twice per user switch).
    private int lastSetToIdentity;
    private int lastSetToIdx = -1;
    private long lastSetToMs;
    private int coalescedSetTo;

    // Patrol log throttling (corrections are frequent and expected).
    private int pendingPatrolFixes;
    private long lastPatrolSummaryMs;

    // v2.4.7: no style state remains -- the system glass is
    // the only material (see the KEY_BAR_STYLE note above).
    // pollStyleSetting survives as the settings-poll entry
    // point (ticker / observer / patrol) but polls the tuning
    // keys only.
    // v2.4.4 tuning state: the live snapshot (replaced wholesale
    // on every detected change), plus the dock+snapshot pair the
    // values were last applied to.
    private volatile Tuning tuning = Tuning.defaults();
    private boolean tuningPolledOnce;
    private boolean tuningReadFailed;
    private WeakReference<CapsuleDock> tunedDockRef;
    private Tuning tunedDockTuning;
    // Content-avoidance clearance currently in force (px). -1 =
    // not yet derived; applyPageInsets derives it from
    // CLEARANCE_DP until a geometry apply recomputes it from the
    // tuned pill position. appliedClearancePx is what the page
    // lists were last padded with (drift detection baseline).
    private int clearancePxCurrent = -1;
    private int appliedClearancePx = -1;
    // v2.4 clearance anchor: the last list item tucks this far
    // behind the pill's top edge (62px at her density in v2.4's
    // derivation: pill top 220px from the bottom, clearance
    // 158px). Kept as dp so geometry changes at any density
    // preserve the same relationship.
    private static final float CLEARANCE_TUCK_DP = 20.8f;
    // v2.2.1 provider channel plumbing: a 1s Handler ticker keeps
    // the poll independent of frame production (the patrol rides
    // pre-draw and starves on a quiet window), and a ContentObserver
    // wakes the poll the moment the settings page writes.
    private boolean styleTickerStarted;
    private ContentResolver styleObserverResolver;
    private final ContentObserver styleObserver = new ContentObserver(mainHandler) {
        @Override
        public void onChange(boolean selfChange) {
            pollStyleSetting("observer");
        }
    };
    private final Runnable stylePollTicker = new Runnable() {
        @Override
        public void run() {
            try {
                pollStyleSetting("ticker");
            } catch (Throwable t) {
                logErr("style poll ticker", t);
            }
            mainHandler.postDelayed(this, STYLE_POLL_MS);
        }
    };

    // Gate state (see class doc, items B and 0b): the dock follows
    // the native bar's real visibility/transform state. gateRect is
    // a scratch rect for the frame-rate check (main thread only).
    // v2.2.1: a displacement must hold for GATE_HIDE_FRAMES
    // consecutive evaluations before the dock hides (a single-frame
    // transient must never hide it), and the translation threshold
    // is 6px -- v2.2's 0.5px tripped on a 1.5px foreground blip.
    private static final float GATE_TRANSLATION_PX = 6f;
    private static final int GATE_HIDE_FRAMES = 3;
    private final Rect gateRect = new Rect();
    private boolean gateHidden;
    private int gateDisplacedStreak;
    private String gateDisplacedReason;
    private boolean wrapDeferLogged;

    // ------------------------------------------------------------------ log

    private static String now() {
        return new SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US).format(new Date());
    }

    private void log(String msg) {
        String line = now() + " " + msg;
        Log.println(Log.INFO, TAG, msg);
        synchronized (bufferedLines) {
            if (logFiles.isEmpty()) {
                if (bufferedLines.size() < MAX_BUFFERED_LINES) bufferedLines.add(line);
                return;
            }
        }
        writeLineAsync(line);
    }

    private void logErr(String where, Throwable t) {
        String trace = Log.getStackTraceString(t);
        Log.e(TAG, "ERROR in " + where + ": " + t, t);
        String line = now() + " ERROR in " + where + ": " + t + "\n" + trace;
        synchronized (bufferedLines) {
            if (logFiles.isEmpty()) {
                if (bufferedLines.size() < MAX_BUFFERED_LINES) bufferedLines.add(line);
                return;
            }
        }
        writeLineAsync(line);
    }

    private void writeLineAsync(String line) {
        io.execute(() -> {
            List<File> targets;
            synchronized (bufferedLines) {
                targets = new ArrayList<>(logFiles);
            }
            for (File f : targets) {
                try (BufferedWriter w = new BufferedWriter(new FileWriter(f, true))) {
                    w.write(line);
                    w.newLine();
                } catch (Throwable t) {
                    Log.e(TAG, "file log write failed for " + f, t);
                }
            }
        });
    }

    /**
     * Resolve file-log sinks once a host Context exists.
     * NO module-private-dir sink (see class doc, lesson #2). Both sinks
     * live in host-owned storage, writable by the host UID we run as.
     * A missing optional sink is one INFO/WARN line, never an ERROR.
     */
    private void resolveSinks(Context anyCtx) {
        if (sinksResolved) return;
        sinksResolved = true;
        // Primary: host external files dir / TgBarProbe (probe's sink B).
        try {
            File ext = anyCtx.getExternalFilesDir(null);
            if (ext != null) {
                File dir = new File(ext, "TgBarProbe");
                //noinspection ResultOfMethodCallIgnored
                dir.mkdirs();
                File f = new File(dir, LOG_FILE_NAME);
                synchronized (bufferedLines) { logFiles.add(f); }
                dumpDir = dir;
                Log.println(Log.INFO, TAG, "log sink primary (host external files): " + f);
            }
        } catch (Throwable t) {
            Log.println(Log.WARN, TAG, "external-files sink unavailable: " + t);
        }
        // Fallback: host internal files dir / TgBarProbe (same UID, always writable).
        try {
            File base = anyCtx.getFilesDir();
            if (base != null) {
                File dir = new File(base, "TgBarProbe");
                //noinspection ResultOfMethodCallIgnored
                dir.mkdirs();
                File f = new File(dir, LOG_FILE_NAME);
                synchronized (bufferedLines) { logFiles.add(f); }
                if (dumpDir == null) dumpDir = dir;
                Log.println(Log.INFO, TAG, "log sink fallback (host files): " + f);
            }
        } catch (Throwable t) {
            Log.println(Log.WARN, TAG, "internal-files sink unavailable: " + t);
        }
        if (logFiles.isEmpty()) {
            Log.println(Log.WARN, TAG, "no file log sink available; logcat only");
        }
        // Flush whatever was buffered before sinks existed.
        List<String> flush;
        synchronized (bufferedLines) {
            flush = new ArrayList<>(bufferedLines);
            bufferedLines.clear();
        }
        for (String line : flush) writeLineAsync(line);
        log("file log sinks resolved: " + logFiles);
    }

    // ------------------------------------------------------------- lifecycle

    @Override
    public void onModuleLoaded(XposedModuleInterface.ModuleLoadedParam param) {
        String proc = param.getProcessName();
        try {
            log("onModuleLoaded process=" + proc + " api=" + getApiVersion()
                    + " framework=" + getFrameworkName() + " " + getFrameworkVersion());
        } catch (Throwable t) {
            Log.println(Log.INFO, TAG, "onModuleLoaded process=" + proc);
        }
        if (!TARGET_PKG.equals(proc)) {
            log("not the main WeChat process, detach");
            detach();
            return;
        }
        try {
            Method m = Instrumentation.class.getMethod("callActivityOnResume", Activity.class);
            hook(m).intercept(chain -> {
                Object result = chain.proceed();
                try {
                    Object arg0 = chain.getArg(0);
                    if (arg0 instanceof Activity) {
                        Activity activity = (Activity) arg0;
                        if (CLS_LAUNCHER_UI.equals(activity.getClass().getName())) {
                            homeActivityRef = new WeakReference<>(activity);
                            log("HOOK HIT Instrumentation.callActivityOnResume -> LauncherUI resumed");
                            resolveSinks(activity);
                            // v2.2.1: resume is the anti-self-lock
                            // guarantee -- the gate starts every
                            // foreground return from a restored dock
                            // and re-evaluates from a clean state.
                            // Also start the settings poll ticker
                            // (1s, frame-independent) on first resume.
                            forceRestoreDock("LauncherUI resume");
                            startStylePolling();
                            // Resolve hook targets through the LIVE activity's
                            // ClassLoader -- the loader of the executing copy.
                            ensureRuntimeHooks(activity.getClass().getClassLoader(),
                                    "live-LauncherUI-loader");
                            installPatrol(activity);
                            mainHandler.postDelayed(
                                    () -> inspect("LauncherUI resume", activity), 300);
                        }
                    }
                } catch (Throwable t) {
                    logErr("callActivityOnResume callback", t);
                }
                return result;
            });
            log("hooked Instrumentation.callActivityOnResume");
        } catch (Throwable t) {
            logErr("install callActivityOnResume hook", t);
        }
    }

    @Override
    public void onPackageLoaded(XposedModuleInterface.PackageLoadedParam param) {
        if (!TARGET_PKG.equals(param.getPackageName()) || !param.isFirstPackage()) return;
        ClassLoader cl = param.getDefaultClassLoader();
        log("onPackageLoaded com.tencent.mm, defaultClassLoader=" + cl);
        // Keep the default-loader copies for comparison, and try hooking them
        // too (harmless; on non-Tinker builds these may be the real ones).
        try {
            defaultLoaderMainTabClass = Class.forName(CLS_MAIN_TAB_UI, false, cl);
        } catch (Throwable t) {
            logErr("resolve default-loader MainTabUI", t);
        }
        try {
            defaultLoaderBottomTabClass = Class.forName(CLS_BOTTOM_TAB, false, cl);
        } catch (Throwable t) {
            logErr("resolve default-loader LauncherUIBottomTabView", t);
        }
        ensureRuntimeHooks(cl, "default-loader");
    }

    // ------------------------------------------------- runtime hook install

    /**
     * Install MainTabUI.d() / BottomTabView hooks on the Class objects that
     * the given ClassLoader provides. Deduped per Class-object identity, so
     * calling this with several loaders is safe; the loader that backs the
     * executing code is the one whose hooks will fire.
     */
    private void ensureRuntimeHooks(ClassLoader cl, String origin) {
        if (cl == null) return;
        try {
            Class<?> mt = Class.forName(CLS_MAIN_TAB_UI, false, cl);
            synchronized (hookedMainTabClasses) {
                if (!hookedMainTabClasses.contains(mt)) {
                    Method d = mt.getDeclaredMethod("d");
                    d.setAccessible(true);
                    hook(d).intercept(chain -> {
                        Object result = chain.proceed();
                        try {
                            log("HOOK HIT MainTabUI.d() [" + origin + "] (bar (re)assembled)");
                            Activity activity = homeActivity();
                            if (activity != null) {
                                resolveSinks(activity);
                                // 60ms grace like the constructor hook: d()
                                // returns before the new bar is attached, and
                                // an immediate inspect only logs NOT FOUND.
                                mainHandler.postDelayed(
                                        () -> inspect("MainTabUI.d()", activity), 60);
                            } else {
                                log("MainTabUI.d(): no LauncherUI captured yet, "
                                        + "re-apply deferred to resume/patrol");
                            }
                        } catch (Throwable t) {
                            logErr("MainTabUI.d() callback", t);
                        }
                        return result;
                    });
                    hookedMainTabClasses.add(mt);
                    log("hooked MainTabUI.d() via " + origin
                            + " sameClassAsDefaultLoader=" + (mt == defaultLoaderMainTabClass));
                }
            }
        } catch (Throwable t) {
            logErr("ensureRuntimeHooks MainTabUI via " + origin, t);
        }
        try {
            Class<?> bt = Class.forName(CLS_BOTTOM_TAB, false, cl);
            ensureBottomTabHooks(bt, origin);
        } catch (Throwable t) {
            logErr("ensureRuntimeHooks BottomTabView via " + origin, t);
        }
    }

    private void ensureBottomTabHooks(Class<?> bt, String origin) {
        synchronized (hookedBottomTabClasses) {
            if (hookedBottomTabClasses.contains(bt)) return;
            try {
                Method gci = bt.getDeclaredMethod("getCurIdx");
                gci.setAccessible(true);
                synchronized (curIdxMethods) { curIdxMethods.put(bt, gci); }
            } catch (Throwable t) {
                logErr("lookup getCurIdx() [" + origin + "]", t);
            }
            try {
                for (Constructor<?> ctor : bt.getDeclaredConstructors()) {
                    ctor.setAccessible(true);
                    hook(ctor).intercept(chain -> {
                        Object result = chain.proceed();
                        try {
                            log("HOOK HIT LauncherUIBottomTabView constructor [" + origin + "]");
                            Activity activity = homeActivity();
                            if (activity != null) {
                                // The bar is addView'ed into the content view
                                // synchronously right after construction (in
                                // MainTabUI.d()); give it a frame to land.
                                mainHandler.postDelayed(
                                        () -> inspect("BottomTabView ctor", activity), 60);
                            }
                        } catch (Throwable t) {
                            logErr("BottomTabView constructor callback", t);
                        }
                        return result;
                    });
                }
                Method setTo = bt.getDeclaredMethod("setTo", int.class);
                setTo.setAccessible(true);
                hook(setTo).intercept(chain -> {
                    Object result = chain.proceed();
                    try {
                        Object thiz = chain.getThisObject();
                        int arg = (Integer) chain.getArg(0);
                        // WeChat calls setTo twice per user switch (tab
                        // handler + ViewPager callback). Coalesce identical
                        // repeats so one switch = one log line + one lens move.
                        int idh = System.identityHashCode(thiz);
                        long nowMs = SystemClock.uptimeMillis();
                        if (idh == lastSetToIdentity && arg == lastSetToIdx
                                && nowMs - lastSetToMs < SETTO_COALESCE_MS) {
                            coalescedSetTo++;
                            return result;
                        }
                        if (coalescedSetTo > 0) {
                            log("HOOK HIT LauncherUIBottomTabView.setTo(" + arg + ") [" + origin
                                    + "] (preceded by " + coalescedSetTo
                                    + " coalesced duplicate call(s))");
                            coalescedSetTo = 0;
                        } else {
                            log("HOOK HIT LauncherUIBottomTabView.setTo(" + arg
                                    + ") [" + origin + "]");
                        }
                        lastSetToIdentity = idh;
                        lastSetToIdx = arg;
                        lastSetToMs = nowMs;
                        if (thiz instanceof View) {
                            View bar = (View) thiz;
                            mainHandler.post(() -> onTabSwitched(bar, arg));
                        }
                    } catch (Throwable t) {
                        logErr("setTo callback", t);
                    }
                    return result;
                });
                hookedBottomTabClasses.add(bt);
                log("hooked LauncherUIBottomTabView constructors x"
                        + bt.getDeclaredConstructors().length + " + setTo(int) via " + origin
                        + " sameClassAsDefaultLoader=" + (bt == defaultLoaderBottomTabClass));
            } catch (Throwable t) {
                logErr("install BottomTabView hooks via " + origin, t);
            }
        }
    }

    private Activity homeActivity() {
        WeakReference<Activity> ref = homeActivityRef;
        return ref == null ? null : ref.get();
    }

    private int curIdxOf(View bar) {
        try {
            Method m;
            synchronized (curIdxMethods) {
                m = curIdxMethods.get(bar.getClass());
                if (m == null) {
                    m = bar.getClass().getMethod("getCurIdx");
                    m.setAccessible(true);
                    curIdxMethods.put(bar.getClass(), m);
                }
            }
            Object v = m.invoke(bar);
            return v instanceof Number ? ((Number) v).intValue() : -1;
        } catch (Throwable t) {
            logErr("getCurIdx reflect", t);
            return -1;
        }
    }

    // --------------------------------------------------------------- inspect

    /** Runs on the main thread. Locates the bar, logs structure, applies capsule. */
    private void inspect(String source, Activity activity) {
        try {
            View decor = activity.getWindow() != null ? activity.getWindow().getDecorView() : null;
            if (decor == null) {
                log("inspect[" + source + "]: decor view is null, skip");
                return;
            }
            View tab = findCurrentBar(decor);
            if (tab == null) {
                log("inspect[" + source + "]: LauncherUIBottomTabView NOT FOUND in view tree");
                return;
            }
            // Ground truth: hook the class of the bar that actually runs.
            ensureBottomTabHooks(tab.getClass(), "live-bar-class");
            ensureRuntimeHooks(tab.getClass().getClassLoader(), "live-bar-loader");
            log("inspect[" + source + "]: bottom tab view found: class=" + tab.getClass().getName()
                    + " id=" + idName(tab)
                    + " size=" + tab.getWidth() + "x" + tab.getHeight()
                    + " visibility=" + visName(tab.getVisibility())
                    + " curIdx=" + curIdxOf(tab));
            StringBuilder chainSb = new StringBuilder("parent chain: ");
            Object p = tab.getParent();
            int depth = 0;
            while (p instanceof View && depth < 8) {
                View pv = (View) p;
                chainSb.append(depth == 0 ? "" : " <- ").append(pv.getClass().getName())
                        .append("(id=").append(idName(pv)).append(")");
                p = pv.getParent();
                depth++;
            }
            log(chainSb.toString());
            if (tab instanceof ViewGroup) {
                ViewGroup tg = (ViewGroup) tab;
                for (int i = 0; i < tg.getChildCount(); i++) {
                    View child = tg.getChildAt(i);
                    log("bar child[" + i + "]: class=" + child.getClass().getName()
                            + " id=" + idName(child)
                            + " size=" + child.getWidth() + "x" + child.getHeight());
                    if (child instanceof ViewGroup) {
                        ViewGroup row = (ViewGroup) child;
                        for (int j = 0; j < row.getChildCount(); j++) {
                            View tabRoot = row.getChildAt(j);
                            log("  tab root[" + j + "]: class=" + tabRoot.getClass().getName()
                                    + " id=" + idName(tabRoot)
                                    + " tag=" + safeTag(tabRoot)
                                    + " size=" + tabRoot.getWidth() + "x" + tabRoot.getHeight()
                                    + " selected=" + tabRoot.isSelected());
                        }
                    }
                }
            }
            applyCapsule(source, activity, tab);
            if (source.contains("resume")) {
                maybeProbeLineEdges(decor);
            }
            long nowMs = SystemClock.uptimeMillis();
            if (source.contains("resume") && nowMs - lastDumpMs > 5000) {
                lastDumpMs = nowMs;
                dumpTree(decor, source);
            }
        } catch (Throwable t) {
            logErr("inspect[" + source + "]", t);
        }
    }

    /**
     * Find the current bottom bar. After a rebuild, the fresh bar is a direct
     * child of the content view while the dead one may still sit inside our
     * dock -- prefer a bar whose parent is NOT our dock.
     */
    private View findCurrentBar(View root) {
        List<View> bars = new ArrayList<>();
        collectByClassName(root, CLS_BOTTOM_TAB, bars);
        if (bars.isEmpty()) return null;
        for (View b : bars) {
            if (!(b.getParent() instanceof CapsuleDock)) return b;
        }
        return bars.get(0);
    }

    private static void collectByClassName(View root, String className, List<View> out) {
        if (root.getClass().getName().equals(className)) out.add(root);
        if (root instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) root;
            for (int i = 0; i < g.getChildCount(); i++) {
                collectByClassName(g.getChildAt(i), className, out);
            }
        }
    }

    // --------------------------------------------------------------- capsule

    private void onTabSwitched(View bar, int idx) {
        try {
            if (bar.getParent() instanceof CapsuleDock) {
                CapsuleDock dock = (CapsuleDock) bar.getParent();
                boolean changed = dock.lensIndex() != idx;
                dock.updateLens(idx);
                // Log only real moves; setTo also fires for re-selection and
                // for the programmatic half of a switch (already coalesced).
                if (changed) log("lens -> " + idx + " (setTo)");
            } else {
                Activity activity = homeActivity();
                if (activity != null) inspect("setTo on unwrapped bar", activity);
            }
        } catch (Throwable t) {
            logErr("onTabSwitched", t);
        }
    }

    /**
     * The Miuix bottomPaddingProvider rule (miuix-params.md
     * 1.1), in px: with a system bottom inset of at most 16dp
     * the bar floats 20dp above the screen bottom; at 28dp or
     * more it takes the inset itself; between the two it is
     * 12dp + inset. (Through v2.3-probe this was simply
     * max(21dp, inset).)
     */
    private static int miuixBottomTargetPx(float density, int navInsetPx) {
        float insetDp = navInsetPx / density;
        float targetDp = insetDp <= 16f ? 20f
                : insetDp >= 28f ? insetDp : 12f + insetDp;
        return Math.round(targetDp * density);
    }

    /** Main thread only. Idempotent: re-asserts state when already wrapped. */
    private void applyCapsule(String source, Activity activity, View bar) {
        try {
            ViewParent parent = bar.getParent();
            if (parent instanceof CapsuleDock) {
                CapsuleDock dock = (CapsuleDock) parent;
                dockRef = new WeakReference<>(dock);
                barRef = new WeakReference<>(bar);
                applyTuningToDock(source);
                boolean changed = dock.restyle(bar);
                int idx = curIdxOf(bar);
                if (idx >= 0 && idx != dock.lensIndex()) {
                    dock.updateLens(idx);
                    changed = true;
                }
                int padFixed = 0;
                if (dock.getParent() instanceof ViewGroup) {
                    padFixed = applyPageInsets(source, (ViewGroup) dock.getParent(), false);
                }
                log("capsule[" + source + "]: already wrapped, re-asserted"
                        + " (driftCorrected=" + changed + ", pagePaddingFixed=" + padFixed
                        + ") dock=" + dock.getWidth() + "x" + dock.getHeight()
                        + " lensIdx=" + dock.lensIndex());
                return;
            }
            if (!(parent instanceof ViewGroup)) {
                log("capsule[" + source + "]: bar parent is not a ViewGroup: " + parent + ", skip");
                return;
            }
            ViewGroup contentView = (ViewGroup) parent;
            // Gate (v2.2, hardened in v2.2.1): never wrap a bar that
            // is not in its normal state (e.g. found mid mini-program
            // panel) -- the patrol retries once the bar is back. The
            // bar is not inside a dock here, so the rect check runs.
            String displaced = barDisplacementReason(bar, false);
            if (displaced != null) {
                if (!wrapDeferLogged) {
                    wrapDeferLogged = true;
                    log("capsule[" + source + "]: wrap deferred -- " + displaced
                            + "; patrol retries when the bar is back to normal");
                }
                return;
            }
            wrapDeferLogged = false;
            // Drop a stale dock that still wraps a dead bar.
            for (int i = contentView.getChildCount() - 1; i >= 0; i--) {
                View ch = contentView.getChildAt(i);
                if (ch instanceof CapsuleDock) {
                    contentView.removeViewAt(i);
                    log("capsule[" + source + "]: removed stale dock at contentView index " + i);
                }
            }
            int index = contentView.indexOfChild(bar);
            contentView.removeView(bar);

            boolean dark = isNightMode(activity);
            CapsuleDock dock = new CapsuleDock(activity, dark);
            float density = activity.getResources().getDisplayMetrics().density;
            int roomPx = Math.round(ROOM_DP * density);
            // v2.4.4: wrap geometry comes from the live tuning
            // snapshot (defaults until the first provider read,
            // which lands within the poll cycle and re-applies).
            int edgePx = Math.round(tuning.edgeMarginDp * density);

            // Bottom margin: the pill's bottom edge should sit
            // the Miuix bottom target (item 0g: 20dp at small
            // insets, the inset itself when large, 12dp + inset
            // between) above the SCREEN bottom; translate that
            // into a margin inside contentView, whose own bottom
            // edge may already be inset from the screen bottom.
            int gapPx = 0;
            try {
                int[] loc = new int[2];
                contentView.getLocationOnScreen(loc);
                int decorH = activity.getWindow().getDecorView().getHeight();
                gapPx = Math.max(0, decorH - (loc[1] + contentView.getHeight()));
            } catch (Throwable t) {
                logErr("capsule gap measure", t);
            }
            int navInsetPx = navBarInsetPx(activity);
            // v2.4.4: the bottom slider replaces the Miuix inset
            // rule as the target source (on her phone the rule's
            // answer IS the 20dp default, so defaults behave
            // identically; navInsetPx is still measured + logged).
            int targetFromScreenBottomPx = Math.round(tuning.bottomDp * density);
            // v2.1: the shadow room (30dp) is now LARGER than the pill's
            // own bottom offset (20dp), so the dock's bottom margin goes
            // negative -- the dock extends a little past the parent's
            // bottom edge, into space that holds nothing but the
            // shadow's already-negligible tail (and, at gapPx=0, the
            // physical screen edge). FrameLayout treats negative
            // margins as plain offsets. Floored at -roomPx so a weird
            // gap measurement can never push the pill itself off.
            int dockBottomMarginPx = targetFromScreenBottomPx - gapPx - roomPx;
            if (dockBottomMarginPx < -roomPx) {
                log("capsule[" + source + "]: dock bottom margin "
                        + dockBottomMarginPx + "px below floor, clamped to "
                        + (-roomPx) + "px (gap measurement oddity?)");
                dockBottomMarginPx = -roomPx;
            }
            pillBottomOffsetPx = dockBottomMarginPx + roomPx;

            // v2.4 (item 0g): the dock's height is FIXED at pill
            // + 2x room, making BAR_HEIGHT_DP the pill's real
            // height for the first time. Through v2.3-probe the
            // dock was WRAP_CONTENT around the bar, whose own
            // ~166px box plus the bar padding drove the height
            // (368px on her phone), so the drawn pill was really
            // ~64dp tall whatever BAR_HEIGHT_DP said -- it only
            // ever fed the minimum height and the sys drawable's
            // corner radius.
            FrameLayout.LayoutParams dlp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    Math.round((tuning.barHeightDp + 2 * ROOM_DP) * density));
            dlp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
            // v2.1: side margins go negative for the same reason as the
            // bottom margin (room 30dp > edge margin 24dp): the dock
            // reaches a few dp past the parent's sides so the shadow
            // can finish decaying before any hard boundary. The pill
            // itself still lands exactly at the 24dp edge margin,
            // because the pill rect is the dock bounds inset by roomPx.
            dlp.leftMargin = edgePx - roomPx;
            dlp.rightMargin = edgePx - roomPx;
            dlp.bottomMargin = dockBottomMarginPx;
            // Cap pill width per params when the parent is wide enough to know.
            int tabCount = tabCountOf(bar);
            int maxPillPx = Math.round((tabCount >= 5 ? MAX_PILL_WIDTH_DP_N
                    : MAX_PILL_WIDTH_DP_4) * density);
            int parentW = contentView.getWidth();
            if (parentW > 0 && parentW - 2 * edgePx > maxPillPx) {
                dlp.width = maxPillPx + 2 * roomPx;
            }
            contentView.addView(dock, Math.max(0, index), dlp);

            int innerPx = Math.round((ROOM_DP + BAR_PADDING_DP) * density);
            FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            // v2.4: horizontally the bar still insets by
            // ROOM + BAR_PADDING (the pill's inner grid origin);
            // vertically it is CENTRED on the pill instead of
            // margined into it. The Miuix pill (54dp) is a hair
            // shorter than the bar's own box (~56dp), so the box
            // overflows the pill symmetrically by ~1dp top and
            // bottom -- invisible, because the bar paints no
            // background of its own and its glyphs sit centred
            // in its box, hence on the pill's centre. (Through
            // v2.3-probe the vertical margins were innerPx too,
            // which is what let the bar's box drive the dock's
            // height -- see the dlp note above.)
            blp.setMargins(innerPx, 0, innerPx, 0);
            blp.gravity = Gravity.CENTER_VERTICAL;
            dock.addBar(bar, blp);
            dock.setTabCount(tabCount);
            dock.restyle(bar);
            int idx = curIdxOf(bar);
            dock.updateLens(idx >= 0 ? idx : 0);

            dockRef = new WeakReference<>(dock);
            barRef = new WeakReference<>(bar);
            // v2.2 gate: the dock's own pre-draw hook applies the
            // gate every frame, so a pull-down gesture hides the dock
            // the frame the bar leaves its normal state.
            dock.gateHook = () -> {
                CapsuleDock d = dockRef == null ? null : dockRef.get();
                View b = barRef == null ? null : barRef.get();
                if (d != null && b != null) applyGate("dock-predraw", b, d);
            };
            // Route the dock's sys-glass lines into the log.
            dock.sysLogger = msg -> log(msg);
            applyTuningToDock(source);
            int pagesPadded = applyPageInsets(source, contentView, false);
            installPatrol(activity);
            log("capsule[" + source + "]: WRAPPED bar into dock. dark=" + dark
                    + " density=" + density
                    + " gapPx=" + gapPx + " navInsetPx=" + navInsetPx
                    + " dockBottomMarginPx=" + dockBottomMarginPx
                    + " pillBottomOffsetPx=" + pillBottomOffsetPx
                    + " tabCount=" + tabCount + " lensIdx=" + dock.lensIndex()
                    + " pagesPadded=" + pagesPadded);
            // If the parent had zero width at apply time, re-check the width
            // cap once layout settles.
            dock.post(() -> {
                try {
                    if (dock.getWidth() > maxPillPx + 2 * roomPx
                            && dock.getLayoutParams() instanceof FrameLayout.LayoutParams) {
                        FrameLayout.LayoutParams lp =
                                (FrameLayout.LayoutParams) dock.getLayoutParams();
                        if (lp.width != maxPillPx + 2 * roomPx) {
                            lp.width = maxPillPx + 2 * roomPx;
                            dock.setLayoutParams(lp);
                            log("capsule: dock width capped at " + lp.width + "px after layout");
                        }
                    }
                } catch (Throwable t) {
                    logErr("capsule width cap", t);
                }
            });
        } catch (Throwable t) {
            logErr("applyCapsule[" + source + "]", t);
        }
    }

    // -------------------------------------------- content-side inset (v1.1)

    /**
     * v1.1 inset strategy: the pager keeps its full height (v1's pager
     * bottomMargin is NOT touched -- it only ever existed inside a v1
     * process and dies with it). Instead, every FrostedContentView page in
     * the pager gets its main scrollable list padded at the bottom by the
     * dock clearance (a fixed 64dp since v2.2.4, item 0e -- it was
     * pill height + pill bottom offset, ~83dp, through v2.2.3), with
     * clipToPadding=false, so items scroll behind the dock and the
     * last item can still be scrolled (nearly) clear of it.
     *
     * Page structure on 8.0.80 (from the live view-tree dumps):
     *   page 0 (conversations): ... -> MainUIView -> ConversationListView
     *   page 1 (contacts):      ... -> WxRecyclerView (id=mg)
     *   page 2 (discover):      ... -> PullDownListView (id=list)
     *   page 3 (profile):       ... -> PullDownListView (id=list)
     * The main list is the largest AbsListView/RecyclerView descendant of
     * the page. (Each page's MMWeUIBounceView also hosts a NestedScrollView
     * sibling, but that one wraps only the 0-height pull-down header --
     * it is deliberately not a candidate.)
     *
     * Returns how many page lists were (re)padded by this call.
     * In quiet mode (patrol), per-list detail lines are suppressed except
     * the once-per-list first-application line.
     */
    private int applyPageInsets(String source, ViewGroup contentView, boolean quiet) {
        int fixed = 0;
        try {
            View pager = capturePager(source, contentView);
            if (pager == null) return 0;
            if (!(pager instanceof ViewGroup)) return 0;
            ViewGroup pg = (ViewGroup) pager;
            float density = pager.getResources().getDisplayMetrics().density;
            // v2.4.4: the clearance follows the tuned geometry
            // once a geometry apply has derived it; until then it
            // is the v2.4 fixed CLEARANCE_DP, as before.
            int clearancePx = clearancePxCurrent >= 0
                    ? clearancePxCurrent
                    : Math.round(CLEARANCE_DP * density);
            int pageIdx = -1;
            for (int i = 0; i < pg.getChildCount(); i++) {
                View page = pg.getChildAt(i);
                if (!CLS_FROSTED.equals(page.getClass().getName())) continue;
                pageIdx++;
                if (!(page instanceof ViewGroup)) continue;
                applyBottomBandPolicy(source, page, pageIdx);
                View list = findMainList((ViewGroup) page);
                if (list == null) {
                    if (pageNoListLogged.add(page)) {
                        log("pageInset[" + source + "]: page[" + pageIdx
                                + "] NO main list found under FrostedContentView"
                                + " -- this page gets no bottom clearance");
                    }
                    continue;
                }
                Integer origBox = listOrigPadBottom.get(list);
                int current = list.getPaddingBottom();
                if (origBox == null) {
                    listOrigPadBottom.put(list, current);
                    origBox = current;
                } else if (appliedClearancePx >= 0
                        && current != origBox + appliedClearancePx
                        && current != origBox) {
                    // WeChat changed the base padding itself (the
                    // current value is neither the bare base nor
                    // base + the clearance we last applied): adopt
                    // the new base instead of stacking on drift.
                    // v2.4.4: with a tunable clearance, "expected"
                    // is derived from the base every pass, so a
                    // clearance change re-pads cleanly while host
                    // drift is still recognised against
                    // appliedClearancePx.
                    listOrigPadBottom.put(list, current);
                    origBox = current;
                    if (!quiet) {
                        log("pageInset[" + source + "]: page[" + pageIdx
                                + "] base padding changed by host, adopted orig="
                                + current + "px");
                    }
                }
                int expected = origBox + clearancePx;
                listExpectedPadBottom.put(list, expected);
                if (current != expected) {
                    list.setPadding(list.getPaddingLeft(), list.getPaddingTop(),
                            list.getPaddingRight(), expected);
                    fixed++;
                }
                if (list instanceof ViewGroup && ((ViewGroup) list).getClipToPadding()) {
                    ((ViewGroup) list).setClipToPadding(false);
                    fixed++;
                }
                // v2.2.2: the padding just (re)asserted above opens a
                // row-less window at the list's end; fill it (item 0c).
                if (applyListEndFill(list, pageIdx)) fixed++;
                if (listDetailLogged.add(list)) {
                    log("pageInset: page[" + pageIdx + "] list="
                            + list.getClass().getName() + " id=" + idName(list)
                            + " paddingBottom " + origBox + " -> "
                            + listExpectedPadBottom.get(list) + "px (clearance="
                            + clearancePx + "px ~" + Math.round(clearancePx / density)
                            + "dp) clipToPadding=false");
                }
            }
            appliedClearancePx = clearancePx;
            return fixed;
        } catch (Throwable t) {
            logErr("applyPageInsets[" + source + "]", t);
            return fixed;
        }
    }

    // --------------------------------------- list-end fill (v2.2.2)

    /** Fill colour for a page's bottom window (class doc item 0c). */
    private static int listFillColorFor(int pageIdx, boolean dark) {
        int[] table = dark ? LIST_FILL_DARK : LIST_FILL_LIGHT;
        if (pageIdx >= 0 && pageIdx < table.length) return table[pageIdx];
        return dark ? 0xFF191919 : 0xFFFFFFFF;
    }

    private static String hexColor(int color) {
        return String.format(Locale.US, "#%08X", color);
    }

    /**
     * Recolour an installed fill in place (theme flip). v2.2.3:
     * recolours OUR paint drawable directly -- since the cover
     * branch (item 0d) puts the fill on TOP of the host while the
     * layer branch keeps it UNDER, the paint's position in the
     * stack is no longer fixed, so it is tracked by reference.
     */
    private void recolorFill(View list, int fill) {
        ColorDrawable paint = listFillPaint.get(list);
        if (paint != null) paint.setColor(fill);
    }

    /**
     * v2.2.2 (class doc item 0c), branch 3 corrected by v2.2.3
     * (item 0d): cover the row-less window the v1.1 bottom padding
     * opens at a list's end. A View's background is drawn across
     * its full bounds, padding included, so giving the list a
     * background in the colour its bottom should continue paints
     * the window shut without touching a single row.
     *
     * Host background semantics are preserved:
     *  - no host background: install a plain ColorDrawable fill;
     *  - host background exists and is not an opaque colour: layer
     *    our fill UNDER it (LayerDrawable), the host's own drawable
     *    keeps drawing on top exactly as before, ours only shows
     *    where the host's is transparent -- which includes the
     *    padding window whenever the host drawable does not itself
     *    cover it;
     *  - host background is an opaque ColorDrawable: COMPARE its
     *    colour with this page's target fill for the current
     *    theme. Equal -- the window already continues the right
     *    colour, the list is left completely alone. Different --
     *    the host colour is what shows in the window (the rows
     *    are item-drawn, the background only ever surfaces where
     *    no row covers it), so the fill is layered OVER it
     *    (LayerDrawable, fill on top). The host drawable object
     *    is wrapped, never mutated: recolouring it in place was
     *    rejected because a host ColorDrawable may be a shared
     *    instance whose colour other surfaces also read.
     * The comparison is re-run on every pass (there is no sticky
     * "host coloured" early-out any more): a theme flip changes
     * both the target and usually the host colour, and WeChat
     * painting its background back is re-covered within a patrol
     * tick. Every install is rebuilt from the list's CURRENT
     * background, so our layers never stack. Runs inside
     * applyPageInsets, so the patrol re-asserts it ~1/s and a
     * theme flip recolours it within a patrol tick.
     *
     * Returns true when this call changed the list's background.
     */
    private boolean applyListEndFill(View list, int pageIdx) {
        try {
            boolean dark = isNightMode(list.getContext());
            int fill = listFillColorFor(pageIdx, dark);
            Drawable installed = listFillDrawable.get(list);
            Drawable current = list.getBackground();
            if (installed != null && current == installed) {
                Integer shown = listFillColor.get(list);
                if (shown != null && shown == fill) return false;
                recolorFill(list, fill);
                listFillColor.put(list, fill);
                log("pageInset: page[" + pageIdx + "] list end fill recoloured -> "
                        + hexColor(fill) + " dark=" + dark + " (theme flip)");
                return true;
            }
            // First touch, the host replaced the background under
            // us, or a previously skipped host background must be
            // re-judged (theme flip): adopt what is there now as
            // the host background and decide from its actual state.
            Drawable host = current;
            listOrigBackground.put(list, host);
            if (host instanceof ColorDrawable
                    && Color.alpha(((ColorDrawable) host).getColor()) == 0xFF) {
                int hostColor = ((ColorDrawable) host).getColor();
                if (hostColor == fill) {
                    // The host already paints exactly the colour
                    // the window should continue: nothing to cover.
                    listFillHostColored.add(list);
                    listFillDrawable.remove(list);
                    listFillPaint.remove(list);
                    listFillColor.remove(list);
                    if (listFillLogged.add(list)) {
                        log("pageInset: page[" + pageIdx + "] list="
                                + list.getClass().getName() + " id=" + idName(list)
                                + " opaque host background " + hexColor(hostColor)
                                + " already matches the end fill"
                                + " -- end fill skipped, list left alone");
                    }
                    return false;
                }
                // v2.2.3 (item 0d): opaque host background in the
                // WRONG colour -- that colour is the band. Cover
                // it with the fill on top; the host object itself
                // is left byte-identical underneath.
                ColorDrawable paint = new ColorDrawable(fill);
                Drawable next = new LayerDrawable(new Drawable[]{host, paint});
                list.setBackground(next);
                listFillHostColored.remove(list);
                listFillDrawable.put(list, next);
                listFillPaint.put(list, paint);
                listFillColor.put(list, fill);
                if (listFillCoverLogged.add(list)) {
                    log("pageInset: page[" + pageIdx + "] list="
                            + list.getClass().getName() + " id=" + idName(list)
                            + " end fill " + hexColor(fill) + " dark=" + dark
                            + " layered OVER opaque host background "
                            + hexColor(hostColor)
                            + " (host colour was showing in the window)");
                }
                return true;
            }
            listFillHostColored.remove(list);
            ColorDrawable paint = new ColorDrawable(fill);
            Drawable next = host == null
                    ? paint
                    : new LayerDrawable(new Drawable[]{paint, host});
            list.setBackground(next);
            listFillDrawable.put(list, next);
            listFillPaint.put(list, paint);
            listFillColor.put(list, fill);
            if (listFillLogged.add(list)) {
                log("pageInset: page[" + pageIdx + "] list="
                        + list.getClass().getName() + " id=" + idName(list)
                        + " end fill " + hexColor(fill) + " dark=" + dark
                        + " layered under host background "
                        + describeBackground(host));
            }
            return true;
        } catch (Throwable t) {
            logErr("applyListEndFill page[" + pageIdx + "]", t);
            return false;
        }
    }

    /** Locate the CustomViewPager among contentView's children (log-only re margins). */
    private View capturePager(String source, ViewGroup contentView) {
        try {
            View pager = null;
            for (int i = 0; i < contentView.getChildCount(); i++) {
                View ch = contentView.getChildAt(i);
                if (ch.getClass().getName().contains("CustomViewPager")) {
                    pager = ch;
                    break;
                }
            }
            if (pager == null) {
                log("pageInset[" + source + "]: CustomViewPager not found in contentView");
                return null;
            }
            if (pagerRef == null || pagerRef.get() != pager) {
                pagerRef = new WeakReference<>(pager);
                if (!pagerMarginNoted) {
                    pagerMarginNoted = true;
                    Object lp = pager.getLayoutParams();
                    int bm = lp instanceof FrameLayout.LayoutParams
                            ? ((FrameLayout.LayoutParams) lp).bottomMargin : -1;
                    // v1.1 never sets this margin; on a fresh process it is
                    // WeChat's own (0 on 8.0.80). Logged once as evidence
                    // that the viewport is back to full height.
                    log("pageInset: pager captured (" + pager.getClass().getName()
                            + "), bottomMargin=" + bm + " (left untouched by v1.1)"
                            + " pagerHeight=" + pager.getHeight());
                }
            }
            attachPagerListener(pager);
            return pager;
        } catch (Throwable t) {
            logErr("capturePager[" + source + "]", t);
            return null;
        }
    }

    // ------------------------------------- pager listener (v2.4, item 0h)

    /**
     * Attach a ViewPager.OnPageChangeListener to the pager for
     * the indicator's drag following. The listener interface
     * lives in the pager's own classloader (androidx), so the
     * implementation is a reflective Proxy created against that
     * loader -- no compile-time androidx dependency. One attempt
     * per pager instance; a failure is logged once and the
     * indicator simply keeps following setTo, as it always has.
     * Callbacks arrive on the main thread (ViewPager dispatches
     * them synchronously from its scroll machinery).
     */
    private void attachPagerListener(View pager) {
        if (pager == null || pagerListenerTarget == pager) return;
        pagerListenerTarget = pager;
        try {
            ClassLoader cl = pager.getClass().getClassLoader();
            Class<?> listenerCls = Class.forName(
                    "androidx.viewpager.widget.ViewPager$OnPageChangeListener",
                    false, cl);
            Object proxy = Proxy.newProxyInstance(cl,
                    new Class<?>[]{listenerCls},
                    (proxyObj, method, args) -> {
                        try {
                            switch (method.getName()) {
                                case "onPageScrolled":
                                    onPagerScrolled(
                                            ((Number) args[0]).intValue()
                                                    + ((Number) args[1]).floatValue());
                                    break;
                                case "onPageSelected":
                                    onPagerSelected(((Number) args[0]).intValue());
                                    break;
                                case "onPageScrollStateChanged":
                                    onPagerScrollState(((Number) args[0]).intValue());
                                    break;
                                default:
                                    break;
                            }
                        } catch (Throwable t) {
                            logErr("pager listener dispatch", t);
                        }
                        return null;
                    });
            Method add = pager.getClass()
                    .getMethod("addOnPageChangeListener", listenerCls);
            add.invoke(pager, proxy);
            log("pager: OnPageChangeListener attached (indicator drag follow live)");
        } catch (Throwable t) {
            if (!pagerListenerFailed) {
                pagerListenerFailed = true;
                logErr("pager listener attach (indicator follows setTo only)", t);
            }
        }
    }

    private void onPagerScrolled(float fractionalPos) {
        CapsuleDock dock = dockRef == null ? null : dockRef.get();
        if (dock != null) dock.pagerScrolled(fractionalPos);
    }

    private void onPagerSelected(int idx) {
        CapsuleDock dock = dockRef == null ? null : dockRef.get();
        if (dock != null) dock.pagerSelected(idx);
    }

    /** ViewPager scroll states: 0 idle, 1 dragging, 2 settling. */
    private void onPagerScrollState(int state) {
        CapsuleDock dock = dockRef == null ? null : dockRef.get();
        if (dock != null) dock.pagerScrollState(state);
    }

    /** Largest AbsListView / RecyclerView descendant of a page; null if none. */
    private View findMainList(ViewGroup page) {
        List<View> candidates = new ArrayList<>();
        collectListCandidates(page, 0, candidates);
        View best = null;
        long bestArea = -1;
        for (View v : candidates) {
            long area = (long) v.getWidth() * (long) v.getHeight();
            if (area > bestArea) {
                bestArea = area;
                best = v;
            }
        }
        return best;
    }

    private void collectListCandidates(View v, int depth, List<View> out) {
        if (isListCandidate(v)) {
            out.add(v);
            return; // never descend into a list: its children are items
        }
        if (v instanceof ViewGroup && depth < 12) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                collectListCandidates(g.getChildAt(i), depth + 1, out);
            }
        }
    }

    private static boolean isListCandidate(View v) {
        if (v instanceof AbsListView) return true;
        Class<?> c = v.getClass();
        while (c != null) {
            if ("androidx.recyclerview.widget.RecyclerView".equals(c.getName())) return true;
            c = c.getSuperclass();
        }
        return false;
    }

    // Cached [get, set]BottomBlurAreaHeight pair (all pages share the
    // FrostedContentView class, so one resolution serves every page).
    private Method[] bandMethods;

    /**
     * v2.2 (class doc item A): the FrostedContentView bottom blur
     * band is the STOCK bar's backdrop -- its measured height (166px)
     * equals the stock bar's height exactly. With the bar re-housed
     * in the dock the band has no job left, and at a list's end (no
     * content left under it) its tinted base reads as a solid slab
     * under the capsule. Policy: hold every page's bottom blur area
     * height at 0, re-asserted on every applyPageInsets pass (the
     * patrol's included) in case WeChat re-sets it. The v1.1 version
     * of this method only READ the height as evidence; the value it
     * recorded (166) is part of the root-cause chain.
     */
    private void applyBottomBandPolicy(String source, View page, int pageIdx) {
        try {
            if (bandMethods == null) {
                Method get = null;
                Method set = null;
                try {
                    get = page.getClass().getMethod("getBottomBlurAreaHeight");
                } catch (Throwable ignored) {
                    // resolved by the scan below / reported once
                }
                try {
                    set = page.getClass().getMethod("setBottomBlurAreaHeight", int.class);
                } catch (Throwable ignored) {
                    // fall through to the name scan
                }
                if (set == null) {
                    for (Method m : page.getClass().getMethods()) {
                        if ("setBottomBlurAreaHeight".equals(m.getName())
                                && m.getParameterTypes().length == 1) {
                            set = m;
                            break;
                        }
                    }
                }
                bandMethods = new Method[]{get, set};
            }
            Method get = bandMethods[0];
            Method set = bandMethods[1];
            if (get == null || set == null) {
                if (pageBandLogged.add(page)) {
                    log("pageInset[" + source + "]: page[" + pageIdx
                            + "] bottom blur band API unavailable (get=" + get
                            + ", set=" + set + "); band left as-is");
                }
                return;
            }
            Object v = get.invoke(page);
            int h = v instanceof Number ? ((Number) v).intValue() : -1;
            if (h > 0) {
                set.invoke(page, 0);
                log("pageInset[" + source + "]: page[" + pageIdx
                        + "] FrostedContentView bottom blur band " + h + " -> 0"
                        + " (v2.2: the band is the stock bar's backdrop; with"
                        + " the bar in the dock it only paints the slab seen"
                        + " under the capsule at list end)");
            } else if (h == 0 && pageBandLogged.add(page)) {
                log("pageInset[" + source + "]: page[" + pageIdx
                        + "] bottom blur band already 0");
            }
        } catch (Throwable t) {
            if (pageBandLogged.add(page)) {
                log("pageInset[" + source + "]: page[" + pageIdx
                        + "] bottom blur band policy failed (" + t
                        + "); band left as-is");
            }
        }
    }

    // --------------------------------------------------------- line probe

    /**
     * Switchable diagnostic for the thin full-width line the user spotted
     * hugging the TOP edge of the capsule (all four pages, v1 build).
     * Leading hypothesis: it was the cut edge of the v1 viewport (pager /
     * FrostedContentView bottom at screen y=2410, right where the pill's
     * top edge sits) -- v1.1 removes that cut, so the line should be
     * gone. If it is still there, drop an empty file named
     * "tgbar-lineprobe.on" into the TgBarProbe log dir and re-enter
     * WeChat: on the next resume this lists every wide view whose top or
     * bottom screen edge lands within +/-4px of the pill's top edge,
     * with its background -- that names the line's drawer in one run.
     */
    private void maybeProbeLineEdges(View decor) {
        try {
            File dir = dumpDir;
            if (dir == null) return;
            if (!new File(dir, LINE_PROBE_FILE).exists()) return;
            CapsuleDock dock = dockRef == null ? null : dockRef.get();
            if (dock == null) return;
            float density = decor.getResources().getDisplayMetrics().density;
            int roomPx = Math.round(ROOM_DP * density);
            int[] loc = new int[2];
            dock.getLocationOnScreen(loc);
            int pillTopY = loc[1] + roomPx;
            int minWide = decor.getWidth() / 2;
            List<String> hits = new ArrayList<>();
            collectEdgeHits(decor, dock, pillTopY, minWide, hits, 0);
            log("lineProbe: pillTopScreenY=" + pillTopY + " windowH=" + decor.getHeight()
                    + " wide views with an edge within 4px of pill top: " + hits.size());
            for (String h : hits) log("lineProbe: " + h);
            if (hits.isEmpty()) {
                log("lineProbe: no view edge matches -- the line is likely drawn"
                        + " inside some view's onDraw (e.g. a band edge), not a view boundary");
            }
        } catch (Throwable t) {
            logErr("lineProbe", t);
        }
    }

    private void collectEdgeHits(View v, View excludeSubtree, int targetY, int minWide,
                                 List<String> out, int depth) {
        if (v == excludeSubtree || out.size() >= 24 || depth > 40) return;
        try {
            if (v.getWidth() >= minWide && v.getHeight() > 0) {
                int[] loc = new int[2];
                v.getLocationOnScreen(loc);
                int top = loc[1];
                int bottom = loc[1] + v.getHeight();
                if (Math.abs(top - targetY) <= 4 || Math.abs(bottom - targetY) <= 4) {
                    out.add("class=" + v.getClass().getName() + " id=" + idName(v)
                            + " bounds=[" + loc[0] + "," + top + "," + (loc[0] + v.getWidth())
                            + "," + bottom + "] bg=" + describeBackground(v.getBackground()));
                }
            }
        } catch (Throwable ignored) {
            // best-effort diagnostic; a single bad view must not kill the walk
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                collectEdgeHits(g.getChildAt(i), excludeSubtree, targetY, minWide, out, depth + 1);
            }
        }
    }

    private static String describeBackground(Drawable bg) {
        if (bg == null) return "null";
        if (bg instanceof ColorDrawable) {
            return "ColorDrawable #" + Integer.toHexString(((ColorDrawable) bg).getColor());
        }
        return bg.getClass().getName();
    }

    private int tabCountOf(View bar) {
        try {
            if (bar instanceof ViewGroup) {
                ViewGroup g = (ViewGroup) bar;
                for (int i = 0; i < g.getChildCount(); i++) {
                    View ch = g.getChildAt(i);
                    if (ch instanceof LinearLayout) {
                        int n = ((ViewGroup) ch).getChildCount();
                        if (n > 0) return n;
                    }
                }
            }
        } catch (Throwable t) {
            logErr("tabCountOf", t);
        }
        return 4;
    }

    private boolean isNightMode(Context ctx) {
        try {
            int mask = ctx.getResources().getConfiguration().uiMode
                    & Configuration.UI_MODE_NIGHT_MASK;
            return mask == Configuration.UI_MODE_NIGHT_YES;
        } catch (Throwable t) {
            return true; // her phone runs dark mode; default to the verified palette
        }
    }

    private int navBarInsetPx(Activity activity) {
        try {
            View decor = activity.getWindow() != null ? activity.getWindow().getDecorView() : null;
            if (decor == null) return 0;
            android.view.WindowInsets insets = decor.getRootWindowInsets();
            if (insets == null) return 0;
            if (Build.VERSION.SDK_INT >= 30) {
                return insets.getInsets(WindowInsets.Type.navigationBars()).bottom;
            }
            //noinspection deprecation
            return insets.getSystemWindowInsetBottom();
        } catch (Throwable t) {
            return 0;
        }
    }

    // ---------------------------------------------------------------- patrol

    /** Final safety net: throttled pre-draw check on the decor view. */
    private void installPatrol(Activity activity) {
        try {
            View decor = activity.getWindow() != null ? activity.getWindow().getDecorView() : null;
            if (decor == null) return;
            if (patrolDecorRef != null && patrolDecorRef.get() == decor) return;
            patrolDecorRef = new WeakReference<>(decor);
            decor.getViewTreeObserver().addOnPreDrawListener(() -> {
                try {
                    long nowMs = SystemClock.uptimeMillis();
                    if (nowMs - lastPatrolMs < 1000) return true;
                    lastPatrolMs = nowMs;
                    Activity a = homeActivity();
                    if (a != null) verifyCapsule(a);
                } catch (Throwable t) {
                    logErr("patrol pre-draw", t);
                }
                return true;
            });
            log("patrol installed (1s throttle)");
        } catch (Throwable t) {
            logErr("installPatrol", t);
        }
    }

    private void verifyCapsule(Activity activity) {
        View decor = activity.getWindow() != null ? activity.getWindow().getDecorView() : null;
        if (decor == null) return;
        View bar = findCurrentBar(decor);
        if (bar == null) return;
        // v2.2: the patrol doubles as the settings poll (~1s) -- a
        // style change made in the settings app lands here and is
        // applied to the dock in place.
        pollStyleSetting("patrol");
        ViewParent p = bar.getParent();
        if (p instanceof CapsuleDock) {
            CapsuleDock dock = (CapsuleDock) p;
            // v2.2 gate: while the native bar is not in its normal
            // state (mini-program panel etc.) the dock stays hidden
            // and nothing else is re-asserted.
            if (applyGate("patrol", bar, dock)) return;
            // Freeform fix (v0.24.0 revision): re-derive the
            // geometry when the window itself resizes. The width
            // cap and the decor/content gap are functions of the
            // CURRENT window; frozen at wrap time they break in
            // freeform (dock keeps its fullscreen fixed width,
            // the bar's cells slide out of the window, and the
            // pill floats above the freeform window's bottom
            // frame). A width change always counts (freeform
            // enter/exit, rotation); a height-only change counts
            // in multi-window mode, so a fullscreen keyboard
            // resize never triggers a re-derive.
            if (dock.getParent() instanceof ViewGroup) {
                ViewGroup geomParent = (ViewGroup) dock.getParent();
                int pw = geomParent.getWidth();
                int ph = geomParent.getHeight();
                if (pw > 0 && ph > 0) {
                    float curDensity = activity.getResources()
                            .getDisplayMetrics().density;
                    if (lastGeomParentW < 0) {
                        lastGeomParentW = pw;
                        lastGeomParentH = ph;
                        lastGeomDensity = curDensity;
                    } else if (Math.abs(pw - lastGeomParentW) > 2
                            || (activity.isInMultiWindowMode()
                                    && Math.abs(ph - lastGeomParentH) > 2)) {
                        log("patrol: window size changed " + lastGeomParentW
                                + "x" + lastGeomParentH + " -> " + pw + "x" + ph
                                + ", re-applying geometry");
                        applyTuningGeometry("patrol-resize", dock);
                    } else if (lastGeomDensity > 0
                            && Math.abs(curDensity - lastGeomDensity) > 0.001f) {
                        // v2.4.11: same-size window, new density
                        // baseline (a freeform configuration change
                        // need not resize the parent): the whole
                        // geometry group (height, margins, lens)
                        // re-derives from the window's own density,
                        // not the wrap-time one.
                        log("patrol: window density changed "
                                + lastGeomDensity + " -> " + curDensity
                                + ", re-applying geometry");
                        applyTuningGeometry("patrol-density", dock);
                    }
                }
            }
            int fixes = 0;
            if (dock.restyle(bar)) fixes++;
            int idx = curIdxOf(bar);
            if (idx >= 0 && idx != dock.lensIndex()) {
                dock.updateLens(idx);
                fixes++;
            }
            if (dock.getParent() instanceof ViewGroup) {
                fixes += applyPageInsets("patrol", (ViewGroup) dock.getParent(), true);
            }
            if (fixes > 0) {
                // Corrections are expected (WeChat re-brushes the bar
                // background ~1/s and may reset list padding): count them
                // silently, summarise at most once per 30s.
                pendingPatrolFixes += fixes;
                long nowMs = SystemClock.uptimeMillis();
                if (nowMs - lastPatrolSummaryMs >= PATROL_SUMMARY_MS) {
                    lastPatrolSummaryMs = nowMs;
                    log("patrol summary: " + pendingPatrolFixes
                            + " correction(s) in the last 30s window"
                            + " (bar background / top-line clip / lens / page padding re-asserts)");
                    pendingPatrolFixes = 0;
                }
            }
            // Theme flips (she checks both) restyle the dock in place.
            boolean night = isNightMode(activity);
            if (night != dock.darkMode()) {
                dock.setDarkMode(night);
                log("patrol: theme flip detected, dock restyled dark=" + night);
            }
        } else if (p instanceof ViewGroup) {
            // A displaced bar (mini-program panel) is not a rebuild
            // -- do not churn re-wrap attempts against it; the wrap
            // path's own gate defers, and the patrol retries here
            // once the bar is back to normal.
            if (barDisplacementReason(bar, false) != null) return;
            log("patrol: bar found UNWRAPPED (rebuilt without a hook hit?), scheduling re-wrap");
            mainHandler.post(() -> inspect("patrol re-wrap", activity));
        }
    }

    // ------------------------------------------- settings (v2.2.1)

    /** A Context for ContentResolver work: the resumed activity's,
     * or the dock's once one exists. Null before either. */
    private Context settingsContext() {
        Activity a = homeActivity();
        if (a != null) return a;
        CapsuleDock dock = dockRef == null ? null : dockRef.get();
        return dock == null ? null : dock.getContext();
    }

    /** Start the 1s settings poll ticker (idempotent). The patrol
     * also polls, but it rides pre-draw and starves when the window
     * is quiet; the ticker is frame-independent. */
    private void startStylePolling() {
        if (styleTickerStarted) return;
        styleTickerStarted = true;
        mainHandler.post(stylePollTicker);
        log("settings: provider poll ticker started (" + STYLE_POLL_MS
                + "ms + ContentObserver + patrol)");
    }

    /** Register the ContentObserver once per resolver: the provider
     * calls notifyChange on the style URI when the settings page
     * writes, so a tap usually lands here in well under a second;
     * the ticker is the guarantee behind it. */
    private void ensureStyleObserver(Context ctx) {
        try {
            ContentResolver cr = ctx.getContentResolver();
            if (cr == null || cr == styleObserverResolver) return;
            if (styleObserverResolver != null) {
                try {
                    styleObserverResolver.unregisterContentObserver(styleObserver);
                } catch (Throwable ignored) {
                    // previous resolver already gone; re-register below
                }
            }
            cr.registerContentObserver(SETTINGS_ROOT_URI, true, styleObserver);
            styleObserverResolver = cr;
            log("settings: ContentObserver registered on " + SETTINGS_ROOT_URI
                    + " (descendants: style + tuning)");
        } catch (Throwable t) {
            logErr("settings observer register", t);
        }
    }

    /**
     * Settings poll entry point (ticker / ContentObserver /
     * patrol). Through v2.4.6 this also queried the bar-style
     * row; v2.4.7 retires the style -- the system glass is the
     * only material -- so the poll is the tuning poll alone.
     * The method name stays because the ticker, the observer
     * and the patrol all call it.
     */
    private void pollStyleSetting(String source) {
        Context ctx = settingsContext();
        if (ctx == null) return;
        ensureStyleObserver(ctx);
        pollTuningSetting(ctx, source);
    }

    /**
     * v2.4.4: poll the tuning keys from the same provider (one
     * query returns one row per key). Values are parsed
     * defensively and clamped to their safe ranges; garbage or
     * missing keys fall back to the defaults, so a corrupt
     * settings file can never reach the dock unclamped. A change
     * is applied to the live dock immediately (hot update, no
     * WeChat restart).
     */
    private void pollTuningSetting(Context ctx, String source) {
        Cursor cursor = null;
        try {
            cursor = ctx.getContentResolver().query(
                    TUNING_URI, null, null, null, null);
            if (cursor == null) {
                if (!tuningReadFailed) {
                    tuningReadFailed = true;
                    log("tuning: provider query returned null; keeping defaults");
                }
                return;
            }
            java.util.Map<String, String> vals = new java.util.HashMap<>();
            int ki = cursor.getColumnIndex("key");
            int vi = cursor.getColumnIndex("value");
            if (ki < 0 || vi < 0) return;
            while (cursor.moveToNext()) {
                String k = cursor.getString(ki);
                if (k != null) vals.put(k, cursor.getString(vi));
            }
            tuningReadFailed = false;
            Tuning want = tuningFromValues(vals);
            if (!tuningPolledOnce) {
                tuningPolledOnce = true;
                tuning = want;
                log("tuning: initial read via provider [" + source + "]: "
                        + want.describe());
                applyTuningToDock(source);
                return;
            }
            if (!want.sameAs(tuning)) {
                Tuning old = tuning;
                tuning = want;
                log("tuning: CHANGED [" + source + "]\n  old: " + old.describe()
                        + "\n  new: " + want.describe());
                applyTuningToDock(source);
            }
        } catch (Throwable t) {
            if (!tuningReadFailed) {
                tuningReadFailed = true;
                logErr("tuning poll (provider query failed; keeping current)", t);
            }
        } finally {
            if (cursor != null) {
                try {
                    cursor.close();
                } catch (Throwable ignored) {
                    // a close failure changes nothing
                }
            }
        }
    }

    private static int tuningInt(java.util.Map<String, String> vals,
                                 String key, int def) {
        String s = vals.get(key);
        if (s == null) return def;
        try {
            return Integer.parseInt(s.trim());
        } catch (Throwable t) {
            return def;
        }
    }

    /** Build a clamped Tuning from raw provider strings. */
    private static Tuning tuningFromValues(java.util.Map<String, String> vals) {
        Tuning t = new Tuning();
        t.tintLightColor = tuningInt(vals, KEY_TINT_LIGHT_COLOR,
                DEF_TINT_LIGHT_COLOR) & 0xFFFFFF;
        t.tintLightAlpha = clampInt(tuningInt(vals, KEY_TINT_LIGHT_ALPHA,
                DEF_TINT_LIGHT_ALPHA), 0, 255);
        t.tintDarkColor = tuningInt(vals, KEY_TINT_DARK_COLOR,
                DEF_TINT_DARK_COLOR) & 0xFFFFFF;
        t.tintDarkAlpha = clampInt(tuningInt(vals, KEY_TINT_DARK_ALPHA,
                DEF_TINT_DARK_ALPHA), 0, 255);
        t.blurDp = clampDpX10(tuningInt(vals, KEY_BLUR_DP_X10,
                DEF_BLUR_DP_X10), 0, 800);
        t.lensLightColor = tuningInt(vals, KEY_LENS_LIGHT_COLOR,
                DEF_LENS_LIGHT_COLOR) & 0xFFFFFF;
        // The indicator may go faint but never fully invisible:
        // a vanished selection state is a broken state, not a look.
        t.lensLightAlpha = clampInt(tuningInt(vals, KEY_LENS_LIGHT_ALPHA,
                DEF_LENS_LIGHT_ALPHA), 26, 255);
        t.lensDarkColor = tuningInt(vals, KEY_LENS_DARK_COLOR,
                DEF_LENS_DARK_COLOR) & 0xFFFFFF;
        t.lensDarkAlpha = clampInt(tuningInt(vals, KEY_LENS_DARK_ALPHA,
                DEF_LENS_DARK_ALPHA), 26, 255);
        t.barHeightDp = clampDpX10(tuningInt(vals, KEY_BAR_HEIGHT_DP_X10,
                DEF_BAR_HEIGHT_DP_X10), 440, 720);
        t.edgeMarginDp = clampDpX10(tuningInt(vals, KEY_EDGE_MARGIN_DP_X10,
                DEF_EDGE_MARGIN_DP_X10), 80, 480);
        t.bottomDp = clampDpX10(tuningInt(vals, KEY_BOTTOM_DP_X10,
                DEF_BOTTOM_DP_X10), 80, 480);
        t.lensHeightDp = clampDpX10(tuningInt(vals, KEY_LENS_HEIGHT_DP_X10,
                DEF_LENS_HEIGHT_DP_X10), 300, 540);
        t.edgeAlphaPct = clampInt(tuningInt(vals, KEY_EDGE_ALPHA_PCT,
                DEF_EDGE_ALPHA_PCT), 0, 200);
        t.shadowAlphaPct = clampInt(tuningInt(vals, KEY_SHADOW_ALPHA_PCT,
                DEF_SHADOW_ALPHA_PCT), 0, 300);
        t.gradientOn = clampInt(tuningInt(vals, KEY_GRADIENT_ON,
                DEF_GRADIENT_ON), 0, 1) == 1;
        t.gradientDir = clampInt(tuningInt(vals, KEY_GRADIENT_DIR,
                DEF_GRADIENT_DIR), 0, 1);
        t.gradientStrengthPct = clampInt(tuningInt(vals,
                KEY_GRADIENT_STRENGTH_PCT, DEF_GRADIENT_STRENGTH_PCT), 0, 40);
        return t;
    }

    /** Push the current tuning into the live dock (idempotent per
     * dock + snapshot): material values go to the dock, geometry
     * re-layouts the dock and re-derives the page clearance. */
    private void applyTuningToDock(String source) {
        try {
            CapsuleDock dock = dockRef == null ? null : dockRef.get();
            if (dock == null) return;
            CapsuleDock tuned = tunedDockRef == null ? null : tunedDockRef.get();
            if (tuned == dock && tunedDockTuning == tuning) return;
            tunedDockRef = new WeakReference<>(dock);
            tunedDockTuning = tuning;
            dock.applyTuning(tuning);
            for (String line : dock.drainSysLogs()) log(line);
            applyTuningGeometry(source, dock);
            log("tuning: applied to dock [" + source + "]: " + tuning.describe());
        } catch (Throwable t) {
            logErr("applyTuningToDock[" + source + "]", t);
        }
    }

    /**
     * v2.4.4 geometry hot update: re-derive the dock's layout
     * params from the tuned height / side margin / bottom margin
     * (same derivation as the wrap path, minus the Miuix inset
     * rule -- the bottom slider IS the target now, and on her
     * phone the rule's answer is the 20dp default anyway), then
     * re-derive the content clearance from the pill's new
     * position and re-assert the page insets. Runs on the main
     * thread (all poll/apply paths are main-thread).
     */
    private void applyTuningGeometry(String source, CapsuleDock dock) {
        Context ctx = dock.getContext();
        if (!(ctx instanceof Activity)) {
            log("tuning: geometry hot update skipped -- dock context is "
                    + (ctx == null ? "null" : ctx.getClass().getName())
                    + ", not an Activity (material values still applied)");
            return;
        }
        Activity activity = (Activity) ctx;
        if (!(dock.getParent() instanceof ViewGroup)) return;
        ViewGroup parent = (ViewGroup) dock.getParent();
        float density = activity.getResources().getDisplayMetrics().density;
        int roomPx = Math.round(ROOM_DP * density);
        int edgePx = Math.round(tuning.edgeMarginDp * density);
        int gapPx = 0;
        try {
            int[] loc = new int[2];
            parent.getLocationOnScreen(loc);
            int decorH = activity.getWindow().getDecorView().getHeight();
            gapPx = Math.max(0, decorH - (loc[1] + parent.getHeight()));
        } catch (Throwable t) {
            logErr("tuning gap measure", t);
        }
        int targetPx = Math.round(tuning.bottomDp * density);
        int dockBottomMarginPx = targetPx - gapPx - roomPx;
        if (dockBottomMarginPx < -roomPx) dockBottomMarginPx = -roomPx;
        FrameLayout.LayoutParams lp =
                (FrameLayout.LayoutParams) dock.getLayoutParams();
        lp.height = Math.round((tuning.barHeightDp + 2 * ROOM_DP) * density);
        lp.leftMargin = edgePx - roomPx;
        lp.rightMargin = edgePx - roomPx;
        lp.bottomMargin = dockBottomMarginPx;
        int maxPillPx = Math.round((dock.tabCountValue() >= 5
                ? MAX_PILL_WIDTH_DP_N : MAX_PILL_WIDTH_DP_4) * density);
        int parentW = parent.getWidth();
        if (parentW > 0 && parentW - 2 * edgePx > maxPillPx) {
            lp.width = maxPillPx + 2 * roomPx;
        } else {
            lp.width = ViewGroup.LayoutParams.MATCH_PARENT;
        }
        dock.setLayoutParams(lp);
        // v2.4.11: the dock's internal dp conversions (pill
        // height, lens height, corner radius, blur radius) follow
        // the same fresh window density as the layout params
        // above -- never the construction-time one.
        dock.refreshDensity();
        pillBottomOffsetPx = dockBottomMarginPx + roomPx;
        int barHeightPx = Math.round(tuning.barHeightDp * density);
        int tuckPx = Math.round(CLEARANCE_TUCK_DP * density);
        int newClearance = pillBottomOffsetPx + barHeightPx - tuckPx;
        int maxClearance = pillBottomOffsetPx + barHeightPx;
        if (newClearance < 0) newClearance = 0;
        if (newClearance > maxClearance) newClearance = maxClearance;
        clearancePxCurrent = newClearance;
        lastGeomParentW = parentW;
        lastGeomParentH = parent.getHeight();
        lastGeomDensity = density;
        int pages = applyPageInsets(source, parent, false);
        log("tuning: geometry re-applied: dockH=" + lp.height
                + " bottomMargin=" + dockBottomMarginPx
                + " pillBottomOffsetPx=" + pillBottomOffsetPx
                + " clearance=" + newClearance + "px pagesPadded=" + pages);
    }

    // ------------------------------------------------- gate (v2.2.1)

    /**
     * Why the native bar is NOT in its normal state, or null when it
     * is. The mini-program pull-down (and any similar overlay state)
     * betrays itself through one of these: the bar or a WeChat
     * ancestor is hidden, faded (alpha), displaced (translation),
     * scaled, or clipped (global visible rect smaller than the bar).
     * All reads are cheap field/getter accesses -- this runs per
     * frame from the dock's own pre-draw hook while the gesture
     * animates.
     *
     * v2.2.1 hardening (the v2.2 self-lock, see class doc 0b):
     *  - the ancestor walk SKIPS the CapsuleDock itself: the dock is
     *    OUR view, its state is our own doing, and reading it made
     *    "hidden" a permanent verdict once the gate had hidden it.
     *    The walk effectively starts at the dock's parent.
     *  - there is NO window-visibility signal: it fires whenever
     *    WeChat leaves the foreground (settings page, app switch),
     *    which says nothing about the bar's state.
     *  - the global-visible-rect check is skipped while the dock is
     *    hidden (skipRectCheck): a GONE parent makes the child's
     *    rect empty by construction, so restore must be decided by
     *    the WeChat ancestors' own properties alone.
     */
    private String barDisplacementReason(View bar, boolean skipRectCheck) {
        if (bar == null) return "no bar";
        try {
            View v = bar;
            int hops = 0;
            while (v != null && hops < 16) {
                if (!(v instanceof CapsuleDock)) {
                    if (v.getVisibility() != View.VISIBLE) {
                        return (v == bar ? "bar" : "ancestor "
                                + v.getClass().getSimpleName())
                                + " visibility=" + visName(v.getVisibility());
                    }
                    if (v.getAlpha() < 0.99f) {
                        return (v == bar ? "bar" : "ancestor "
                                + v.getClass().getSimpleName())
                                + " alpha=" + v.getAlpha();
                    }
                    if (Math.abs(v.getTranslationX()) > GATE_TRANSLATION_PX
                            || Math.abs(v.getTranslationY()) > GATE_TRANSLATION_PX) {
                        return (v == bar ? "bar" : "ancestor "
                                + v.getClass().getSimpleName())
                                + " translation=(" + v.getTranslationX() + ","
                                + v.getTranslationY() + ")";
                    }
                    if (Math.abs(v.getScaleX() - 1f) > 0.001f
                            || Math.abs(v.getScaleY() - 1f) > 0.001f) {
                        return (v == bar ? "bar" : "ancestor "
                                + v.getClass().getSimpleName())
                                + " scale=(" + v.getScaleX() + "," + v.getScaleY() + ")";
                    }
                }
                ViewParent p = v.getParent();
                v = p instanceof View ? (View) p : null;
                hops++;
            }
            if (!skipRectCheck && bar.getWidth() > 0 && bar.getHeight() > 0) {
                if (!bar.getGlobalVisibleRect(gateRect)) {
                    return "bar has no global visible rect (fully clipped)";
                }
                if (gateRect.height() < bar.getHeight() * 0.9f
                        || gateRect.width() < bar.getWidth() * 0.9f) {
                    return "bar clipped: visible " + gateRect.width() + "x"
                            + gateRect.height() + " of " + bar.getWidth()
                            + "x" + bar.getHeight();
                }
            }
            return null;
        } catch (Throwable t) {
            // A gate that throws must fail OPEN (dock stays as it was),
            // never hide the bar over a measurement bug.
            return null;
        }
    }

    /**
     * Apply the gate: hide the whole dock while the native bar is not
     * in its normal state (mini-program panel, transitions), restore
     * it when the bar returns. Returns true when the dock is hidden
     * after this call. Main thread only.
     *
     * v2.2.1: hiding requires the displacement to hold for
     * GATE_HIDE_FRAMES consecutive evaluations (per-frame pre-draw
     * calls make that ~3 frames into a real gesture, while a
     * one-frame transient can never reach it); restoring is
     * immediate on the first clean evaluation. While the dock is
     * hidden the rect check is skipped (see barDisplacementReason),
     * so the restore verdict never depends on the hidden subtree.
     */
    private boolean applyGate(String source, View bar, CapsuleDock dock) {
        if (bar == null || dock == null) return gateHidden;
        String reason = barDisplacementReason(bar, gateHidden);
        if (reason != null) {
            gateDisplacedStreak++;
            gateDisplacedReason = reason;
            if (dock.getVisibility() != View.GONE
                    && gateDisplacedStreak >= GATE_HIDE_FRAMES) {
                dock.setVisibility(View.GONE);
                log("gate: dock HIDDEN -- " + reason
                        + " (displacement held " + gateDisplacedStreak
                        + " consecutive checks; following the native bar's"
                        + " real state) [" + source + "]");
            }
            gateHidden = dock.getVisibility() == View.GONE;
            return gateHidden;
        }
        gateDisplacedStreak = 0;
        gateDisplacedReason = null;
        if (dock.getVisibility() == View.GONE) {
            dock.setVisibility(View.VISIBLE);
            dock.restyle(bar);
            log("gate: dock RESTORED -- bar back to normal state [" + source + "]");
            gateHidden = false;
            return false;
        }
        gateHidden = false;
        return false;
    }

    /**
     * v2.2.1 anti-self-lock guarantee, called on every LauncherUI
     * resume BEFORE anything else re-evaluates the gate: if the dock
     * is hidden, restore it unconditionally and reset the gate's
     * bookkeeping, then let the normal gate path re-evaluate from
     * this clean state. Whatever hid the dock -- a panel state, a
     * signal this build has never seen -- a foreground return of
     * WeChat always starts with the capsule present.
     */
    private void forceRestoreDock(String source) {
        try {
            gateHidden = false;
            gateDisplacedStreak = 0;
            gateDisplacedReason = null;
            CapsuleDock dock = dockRef == null ? null : dockRef.get();
            if (dock != null && dock.getVisibility() == View.GONE) {
                dock.setVisibility(View.VISIBLE);
                View bar = barRef == null ? null : barRef.get();
                if (bar != null) dock.restyle(bar);
                log("gate: dock FORCE-RESTORED on " + source
                        + " (resume restores first; gate re-evaluates"
                        + " from a clean state)");
            }
        } catch (Throwable t) {
            logErr("forceRestoreDock[" + source + "]", t);
        }
    }

    // ------------------------------------------------------------ dock views

    /**
     * The floating dock: a FrameLayout whose bounds are the pill plus a
     * transparent "shadow room" on every side, sized (v2.1: 30dp) so
     * the two-layer shadow fully decays before the dock's bounds clip
     * it -- at v2's 8dp the un-decayed wash was sliced at the bounds
     * and read as a tinted rectangular frame around the pill.
     * Children: lens (index 0, behind) and the native bar (index 1).
     * Not clickable itself, so touches on the transparent room fall
     * through; the bar keeps all of its own touch handling.
     */
    private static class CapsuleDock extends FrameLayout {
        private final GlassDockDrawable dockBg;
        private final View lens;
        private final IndicatorDrawable indicator;
        // v2.4.11: NOT final -- refreshDensity() re-reads it from
        // the window's own resources when the configuration
        // changes (it was frozen at construction through v2.4.10).
        private float density;
        private boolean dark;
        private int lensIndex = -1;
        private int tabCount = 4;
        // Sys-glass state: the compositor blur drawable once
        // created, and a log buffer for sys-glass lines raised
        // before the module wired its logger (attach races).
        // (v2.4.7: the system glass is the only material, so
        // there is no style mode left to track.)
        private Drawable sysDrawable;
        private final List<String> pendingSysLogs = new ArrayList<>();
        java.util.function.Consumer<String> sysLogger;
        private String lastLensDiag;
        // v2.4.4: the live tuning snapshot (the module replaces
        // it wholesale via applyTuning). Starts at defaults --
        // which are the v2.4.3 values plus the translucent lens
        // start -- so a dock built before the first provider
        // read already wears the intended defaults.
        private Tuning tuning = Tuning.defaults();

        int tabCountValue() {
            return tabCount;
        }

        /**
         * v2.4.4 hot update of every material value: sys-glass
         * tint/blur/corner (reconfigured in place on the live
         * blur drawable), the indicator fill, the edge/shadow
         * scales, and the lens height (re-derived in onLayout).
         * Geometry (dock layout params + clearance) is the
         * module's side of the same change.
         */
        void applyTuning(Tuning t) {
            tuning = t;
            setMinimumHeight(Math.round((t.barHeightDp + 2 * ROOM_DP) * density));
            applyIndicatorColors();
            dockBg.setTuningScales(t.edgeAlphaPct / 100f,
                    t.shadowAlphaPct / 100f);
            dockBg.setGradient(t.gradientOn, t.gradientDir,
                    t.gradientStrengthPct, t.argbTint(dark));
            if (sysDrawable != null) configureSysDrawable(sysDrawable);
            requestLayout();
            invalidate();
        }

        /**
         * v2.4.11: re-read the density from this window's own
         * resources (the dock's context is the activity, so its
         * metrics follow the window's configuration). Through
         * v2.4.10 the value was frozen at construction: in a
         * window whose configuration density differs from the
         * one the dock was born under (freeform, display-size
         * changes), every dp-derived size inside the dock --
         * pill height, margins, lens height, corner and blur
         * radii -- kept the stale baseline while the module's
         * layout params and the native bar re-derived theirs
         * from the window. Returns true when the value changed.
         */
        boolean refreshDensity() {
            float d = getResources().getDisplayMetrics().density;
            if (Math.abs(d - density) < 0.001f) return false;
            density = d;
            dockBg.setDensity(d);
            setMinimumHeight(Math.round((tuning.barHeightDp + 2 * ROOM_DP) * density));
            if (sysDrawable != null) configureSysDrawable(sysDrawable);
            requestLayout();
            invalidate();
            return true;
        }

        // v2.4 (item 0h) indicator animation state, main thread
        // only. Positions are in CELL units against the bar's
        // tab grid: cell i spans [i, i+1], and the indicator's
        // resting span for tab i is [i - oh, i + 1 + oh] with
        // oh the 5dp overhang in cells. Two independent springs
        // (one per edge) integrate on a Choreographer ticker
        // that runs only while unsettled.
        private float indL, indR;                    // current span
        // v2.4.1 ROOT FIX: "initialised" is an explicit flag,
        // NOT indL < 0. Through v2.4 the sentinel was indL
        // starting at -1 with every guard reading indL < 0 as
        // "no span yet" -- but tab 0's resting left edge is
        // -oh (about -0.057 cells), legitimately negative, so
        // on tab 0 every guard misfired: pushIndicatorSpan
        // refused to paint the final span (the drawable froze
        // mid-flight, wide), and landIndicator snapped instead
        // of springing (departures from tab 0 lost their
        // animation). Tabs 1-3 never dip negative, which is
        // why only the WeChat tab was broken.
        private boolean indInit;
        private float indVelL, indVelR;              // cells / second
        private float indTargetL, indTargetR;        // spring targets
        private float indKL = SPRING_FRONT_K, indKR = SPRING_FRONT_K;
        private float indDL = springDamping(SPRING_FRONT_K, SPRING_FRONT_Z);
        private float indDR = springDamping(SPRING_FRONT_K, SPRING_FRONT_Z);
        private boolean indAnimating;
        private long indLastFrameNs;
        // v2.4.3 animation smoothness pass: per-flight frame
        // stats (raw frame interval + stepIndicator body cost),
        // summarised in one indLog line when the springs rest.
        // Cheap counters only -- no allocation, no per-frame log.
        private int statFrames, statDrops;
        private float statDtMaxMs;
        private long statStepNsTotal, statStepNsMax;
        private int pagerState;                      // last ViewPager scroll state
        private boolean pagerDriving;                // finger is dragging the pager
        private int pendingPagerIndex = -1;          // onPageSelected not yet landed
        // v2.4.1: indicator diagnostics + settle watchdog state.
        private float indLastLoggedPos = Float.NaN;
        private int indWatchdogStage;
        private final Runnable indWatchdog = new Runnable() {
            @Override
            public void run() {
                runIndWatchdog();
            }
        };

        /** Indicator trace line, via the dock's log sink. */
        private void indLog(String s) {
            sysLog("ind: " + s);
        }
        private final Choreographer.FrameCallback indTicker =
                new Choreographer.FrameCallback() {
                    @Override
                    public void doFrame(long frameTimeNanos) {
                        if (!indAnimating) return;
                        stepIndicator(frameTimeNanos);
                        if (indAnimating) {
                            Choreographer.getInstance().postFrameCallback(this);
                        }
                    }
                };

        private static float springDamping(float k, float zeta) {
            return 2f * zeta * (float) Math.sqrt(k);
        }

        // v2.2 gate: while attached, this dock's own pre-draw hook
        // lets the module hide the dock the very frame the native
        // bar leaves its normal state (mini-program pull-down),
        // instead of waiting for the 1s patrol. Set by the module
        // right after wrapping.
        Runnable gateHook;
        private boolean gateListenerRegistered;
        private final android.view.ViewTreeObserver.OnPreDrawListener gatePreDraw =
                new android.view.ViewTreeObserver.OnPreDrawListener() {
                    @Override
                    public boolean onPreDraw() {
                        Runnable h = gateHook;
                        if (h != null) h.run();
                        return true;
                    }
                };

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            if (!gateListenerRegistered) {
                getViewTreeObserver().addOnPreDrawListener(gatePreDraw);
                gateListenerRegistered = true;
            }
            // A ViewRootImpl exists only once attached; the
            // blur-drawable creation attempt belongs here.
            ensureSysBlur();
        }

        @Override
        protected void onDetachedFromWindow() {
            if (gateListenerRegistered) {
                try {
                    getViewTreeObserver().removeOnPreDrawListener(gatePreDraw);
                } catch (Throwable ignored) {
                    // observer already dead; nothing to unregister
                }
                gateListenerRegistered = false;
            }
            // Stop the indicator ticker with the window; the
            // springs re-derive from the settled index on the
            // next layout after a re-attach.
            indAnimating = false;
            Choreographer.getInstance().removeFrameCallback(indTicker);
            removeCallbacks(indWatchdog);
            super.onDetachedFromWindow();
        }

        CapsuleDock(Context ctx, boolean dark) {
            super(ctx);
            this.dark = dark;
            density = ctx.getResources().getDisplayMetrics().density;
            dockBg = new GlassDockDrawable(dark, density);
            setBackground(dockBg);
            // v2.4.7: the system glass is the only material, so
            // the dock is born on a HARDWARE layer --
            // BackgroundBlurDrawable only engages on a hardware
            // canvas (under the software layer kept for the
            // shadow in the frost era it silently degraded to
            // its flat fallback colour). This is exactly the
            // layer the old setStyleMode(STYLE_SYS) switched to.
            setLayerType(LAYER_TYPE_HARDWARE, null);
            setClipChildren(false);
            setClipToPadding(false);
            // v2.4: the lens is a full-grid overlay view painted
            // by the IndicatorDrawable (item 0h) -- its layout
            // never changes while the indicator moves; only the
            // drawable's span does.
            indicator = new IndicatorDrawable();
            applyIndicatorColors();
            lens = new View(ctx);
            lens.setBackground(indicator);
            lens.setClickable(false);
            // v2.4.3 smoothness: the lens gets its OWN hardware
            // layer. Framestats showed the spring step itself is
            // ~25-75us -- the per-frame cost was the invalidation
            // re-rendering the whole dock layer (shadowLayer blur
            // pass + gradients + blur drawable) every animation
            // frame, because the lens lived inside that layer.
            // On its own layer, an indicator frame re-renders
            // only one round rect; the dock layer stays cached
            // and is merely re-composited.
            lens.setLayerType(LAYER_TYPE_HARDWARE, null); // round8: restore (span all-positive now)
            addView(lens, new FrameLayout.LayoutParams(0, 0));
            setMinimumHeight(Math.round(tuning.barHeightDp * density)
                    + 2 * Math.round(ROOM_DP * density));
        }

        /**
         * Indicator fill as {top, bottom}: the user-tuned
         * translucent fill (v2.4.4; through v2.4.3 it was the
         * opaque LENS_FILL_*). The v2.4.7 gradient layer never
         * touches the indicator -- it wears this fill alone.
         */
        private void applyIndicatorColors() {
            int[] c = indicatorColors(dark);
            indicator.setColors(c[0], c[1]);
        }

        private int[] indicatorColors(boolean dark) {
            int fill = tuning.argbLens(dark);
            return new int[]{fill, fill};
        }

        boolean darkMode() {
            return dark;
        }

        /** Live theme flip (patrol-detected): restyle surface + lens. */
        void setDarkMode(boolean d) {
            if (dark == d) return;
            dark = d;
            dockBg.setDarkMode(d);
            applyIndicatorColors();
            dockBg.setGradient(tuning.gradientOn, tuning.gradientDir,
                    tuning.gradientStrengthPct, tuning.argbTint(d));
            if (sysDrawable != null) configureSysDrawable(sysDrawable);
            invalidate();
        }

        void sysLog(String s) {
            java.util.function.Consumer<String> c = sysLogger;
            if (c != null) {
                c.accept(s);
                return;
            }
            synchronized (pendingSysLogs) {
                pendingSysLogs.add(s);
            }
        }

        List<String> drainSysLogs() {
            synchronized (pendingSysLogs) {
                if (pendingSysLogs.isEmpty()) return Collections.emptyList();
                List<String> out = new ArrayList<>(pendingSysLogs);
                pendingSysLogs.clear();
                return out;
            }
        }

        /**
         * Sys-glass core (item 0f, graduated in v2.4): create a
         * BackgroundBlurDrawable for this dock's window. Two
         * routes to the ViewRootImpl (the public-ish getter, then
         * the AttachInfo field), then the factory method by
         * reflection. Every step's outcome is logged verbatim;
         * any failure simply leaves sysDrawable null and the
         * fallback gradient face keeps the pill dressed.
         */
        void ensureSysBlur() {
            if (sysDrawable != null) return;
            StringBuilder trail = new StringBuilder();
            Object vri = null;
            try {
                Method m = View.class.getMethod("getViewRootImpl");
                vri = m.invoke(this);
                trail.append("route1 View.getViewRootImpl -> ")
                        .append(vri == null ? "null" : "ok").append("; ");
            } catch (Throwable t) {
                trail.append("route1 threw ").append(rootCause(t)).append("; ");
            }
            if (vri == null) {
                try {
                    Field f = View.class.getDeclaredField("mAttachInfo");
                    f.setAccessible(true);
                    Object ai = f.get(this);
                    if (ai != null) {
                        Field f2 = ai.getClass().getDeclaredField("mViewRootImpl");
                        f2.setAccessible(true);
                        vri = f2.get(ai);
                    }
                    trail.append("route2 mAttachInfo.mViewRootImpl -> ")
                            .append(vri == null ? "null" : "ok").append("; ");
                } catch (Throwable t) {
                    trail.append("route2 threw ").append(rootCause(t)).append("; ");
                }
            }
            if (vri == null) {
                sysLog("sysglass: no ViewRootImpl yet [" + trail
                        + "] -- retry on attach; face = fallback gradient (no blur)");
                return;
            }
            try {
                WindowManager wm = (WindowManager) getContext()
                        .getSystemService(Context.WINDOW_SERVICE);
                sysLog("sysglass: WindowManager.isCrossWindowBlurEnabled="
                        + (wm != null && wm.isCrossWindowBlurEnabled())
                        + " (closest public blur-switch signal)");
            } catch (Throwable t) {
                sysLog("sysglass: isCrossWindowBlurEnabled read failed: "
                        + rootCause(t));
            }
            try {
                Method cm = vri.getClass().getMethod("createBackgroundBlurDrawable");
                Object d = cm.invoke(vri);
                if (d == null) {
                    sysLog("sysglass: createBackgroundBlurDrawable returned null ["
                            + trail + "] -- FALLBACK to gradient face (no blur)");
                    return;
                }
                sysDrawable = (Drawable) d;
                configureSysDrawable(sysDrawable);
                dockBg.setSysDrawable(sysDrawable);
                sysLog("sysglass: BackgroundBlurDrawable CREATED via "
                        + vri.getClass().getName() + ", drawable class="
                        + d.getClass().getName() + " [" + trail + "]");
            } catch (Throwable t) {
                sysLog("sysglass: createBackgroundBlurDrawable FAILED: "
                        + rootCause(t) + " [" + trail
                        + "] -- FALLBACK to gradient face (no blur)");
            }
        }

        /** (Re)apply radius / tint / corner to the sys drawable. */
        private void configureSysDrawable(Drawable d) {
            // v2.4.4: radius / tint / corner all come from the
            // tuning snapshot (defaults = the v2.4.3 SYS_BLUR_DP
            // / SYS_TINT_* / BAR_HEIGHT_DP values).
            // Round 10: floor at 40dp so a stored 20dp tuning
            // cannot defeat the strong whole-bar blur; the
            // user asked for background text dissolved into
            // colour blocks across the WHOLE capsule.
            float effBlurDp = Math.max(60f, tuning.blurDp);
            int radiusPx = Math.round(effBlurDp * density);
            String r1 = invokeSetter(d, "setBlurRadius",
                    new Class<?>[]{int.class}, radiusPx);
            int tint = tuning.argbTint(dark);
            String r2 = invokeSetter(d, "setColor",
                    new Class<?>[]{int.class}, tint);
            float cr = Math.round(tuning.barHeightDp * density) / 2f;
            String r3 = invokeSetter(d, "setCornerRadius",
                    new Class<?>[]{float.class}, cr);
            if (r3 != null) {
                r3 = invokeSetter(d, "setCornerRadius",
                        new Class<?>[]{float.class, float.class,
                                float.class, float.class},
                        cr, cr, cr, cr);
            }
            sysLog("sysglass: configured setBlurRadius(" + radiusPx + "px)="
                    + (r1 == null ? "ok" : "FAILED " + r1)
                    + " setColor(0x" + Integer.toHexString(tint) + ")="
                    + (r2 == null ? "ok" : "FAILED " + r2)
                    + " setCornerRadius(" + cr + ")="
                    + (r3 == null ? "ok" : "FAILED " + r3));
        }

        private static String invokeSetter(Object target, String name,
                Class<?>[] sig, Object... args) {
            try {
                Method m = target.getClass().getMethod(name, sig);
                m.invoke(target, args);
                return null;
            } catch (Throwable t) {
                return rootCause(t);
            }
        }

        void addBar(View bar, LayoutParams lp) {
            addView(bar, lp);
        }

        void setTabCount(int n) {
            if (n > 0) tabCount = n;
        }

        int lensIndex() {
            return lensIndex;
        }

        /**
         * The settled-index entry point (setTo hook, wrap,
         * patrol re-asserts). The first call snaps; later calls
         * LAND the indicator on the dual springs -- unless the
         * pager's finger-drag stream currently owns the motion,
         * in which case the stream and its settle land it.
         */
        void updateLens(int idx) {
            if (idx < 0) return;
            boolean first = lensIndex < 0 || !indInit;
            lensIndex = idx;
            indLog("updateLens idx=" + idx + " first=" + first
                    + " driving=" + pagerDriving + " state=" + pagerState);
            if (first) {
                snapIndicator(idx);
                return;
            }
            if (!pagerDriving) landIndicator(idx);
            armIndWatchdog();
            requestLayout();
        }

        // ---------------------------------- indicator engine (item 0h)

        /** Cell width in px, or -1 before the bar is laid out. */
        private float cellWidthPx() {
            View bar = barChild();
            if (bar == null || bar.getWidth() <= 0) return -1f;
            return bar.getWidth() / (float) Math.max(1, tabCount);
        }

        /** The 5dp overhang in cell units (fallback ~1/7 cell). */
        private float overhangCells() {
            float cw = cellWidthPx();
            if (cw <= 0f) return 0.15f;
            return LENS_OVERHANG_DP * density / cw;
        }

        /**
         * The end clamp, in cell units: how far inside the grid
         * the span's outer edges must stop so the drawn indicator
         * always rests LENS_END_GAP_DP inside the pill's edges
         * (the pill edge sits BAR_PADDING_DP outside the grid).
         * Positive while GAP > PADDING (7 > 4 today): the end
         * cells' outer overhang becomes an inset.
         */
        private float endInsetCells() {
            float cw = cellWidthPx();
            if (cw <= 0f) return 0f;
            return (LENS_END_GAP_DP - BAR_PADDING_DP) * density / cw;
        }

        /**
         * Span (cell units) for a tab position, Miuix overhang
         * included, clamped to the end-gap lines: resting spans
         * AND drag targets both come through here, so the end
         * cells land with the gap by construction.
         */
        private void spanFor(float pos, float[] out) {
            float oh = overhangCells();
            float inset = endInsetCells();
            int n = Math.max(1, tabCount);
            out[0] = Math.max(pos - oh, inset);
            out[1] = Math.min(pos + 1f + oh, n - inset);
        }

        /** Park the indicator exactly on tab idx, springs at rest. */
        private void snapIndicator(int idx) {
            float[] span = new float[2];
            spanFor(idx, span);
            indLog("snap idx=" + idx + " span=[" + span[0] + "," + span[1] + "]"
                    + " cw=" + cellWidthPx() + " density=" + density
                    + " oh=" + overhangCells() + " inset=" + endInsetCells());
            indInit = true;
            indL = indTargetL = span[0];
            indR = indTargetR = span[1];
            indVelL = indVelR = 0f;
            indAnimating = false;
            pushIndicatorSpan();
        }

        /**
         * Land on tab idx with the Miuix dual springs: the edge
         * in the direction of travel takes the front spring
         * (247 / 0.7), the trailing edge the back spring
         * (158 / 0.75). Retargeting mid-flight -- a reversal, a
         * rapid second tap -- just re-aims both springs from
         * their current position and velocity, so the indicator
         * can neither jump nor be left offset.
         */
        private void landIndicator(int idx) {
            float[] span = new float[2];
            spanFor(idx, span);
            if (!indInit) {
                snapIndicator(idx);
                return;
            }
            float curCenter = (indL + indR) / 2f;
            float tgtCenter = (span[0] + span[1]) / 2f;
            if (Math.abs(tgtCenter - curCenter) < 0.001f
                    && Math.abs(indTargetL - span[0]) < 0.001f) {
                return; // already resting (or flying) on this span
            }
            indLog("land idx=" + idx + " from [" + indL + "," + indR
                    + "] -> [" + span[0] + "," + span[1] + "] state=" + pagerState);
            boolean movingRight = tgtCenter >= curCenter;
            if (movingRight) {
                indKR = SPRING_FRONT_K;
                indDR = springDamping(SPRING_FRONT_K, SPRING_FRONT_Z);
                indKL = SPRING_BACK_K;
                indDL = springDamping(SPRING_BACK_K, SPRING_BACK_Z);
            } else {
                indKL = SPRING_FRONT_K;
                indDL = springDamping(SPRING_FRONT_K, SPRING_FRONT_Z);
                indKR = SPRING_BACK_K;
                indDR = springDamping(SPRING_BACK_K, SPRING_BACK_Z);
            }
            indTargetL = span[0];
            indTargetR = span[1];
            startIndicator();
        }

        /**
         * Pager scroll stream (module's reflective listener).
         * Only the finger-dragging state chases the fractional
         * position (drag spring, both edges); during the settle
         * animation the dual-spring landing from pagerSelected
         * owns the motion -- chasing the settle stream too
         * would glue the indicator to the page and hide the
         * stretch.
         */
        void pagerScrolled(float fractionalPos) {
            if (pagerState != 1 || lensIndex < 0) return;
            if (!indInit) snapIndicator(Math.round(fractionalPos));
            // v2.4.1 continuity guard: a genuine finger drag
            // moves the fractional position continuously from
            // the span's current centre; a stray event far from
            // it must not become the indicator's resting target.
            float centre = (indL + indR) / 2f - 0.5f;
            if (Math.abs(fractionalPos - centre) > 1.2f) {
                indLog("scrolled REJECTED pos=" + fractionalPos
                        + " centre=" + centre + " state=" + pagerState);
                return;
            }
            if (Float.isNaN(indLastLoggedPos)
                    || Math.abs(fractionalPos - indLastLoggedPos) > 0.02f) {
                indLastLoggedPos = fractionalPos;
                indLog("scrolled pos=" + fractionalPos + " state=" + pagerState);
            }
            float[] span = new float[2];
            spanFor(fractionalPos, span);
            indTargetL = span[0];
            indTargetR = span[1];
            indKL = indKR = SPRING_DRAG_K;
            indDL = indDR = springDamping(SPRING_DRAG_K, SPRING_DRAG_Z);
            startIndicator();
        }

        void pagerSelected(int idx) {
            if (idx < 0) return;
            pendingPagerIndex = idx;
            lensIndex = idx;
            indLog("selected idx=" + idx + " state=" + pagerState);
            if (pagerState != 1) landIndicator(idx);
            armIndWatchdog();
        }

        /** ViewPager scroll states: 0 idle, 1 dragging, 2 settling. */
        void pagerScrollState(int state) {
            int prev = pagerState;
            pagerState = state;
            pagerDriving = state == 1;
            indLog("state " + prev + " -> " + state
                    + " lensIdx=" + lensIndex + " pending=" + pendingPagerIndex);
            if (state == 1) return;
            // v2.4.1: land on ANY exit from dragging, not only
            // on IDLE. v2.4 landed only at state 0, so a switch
            // whose state machine parked in SETTLING (or whose
            // IDLE was never delivered to this listener) left
            // the drag stream's last fractional target as the
            // indicator's resting span -- the tab-0 freeze.
            int idx = pendingPagerIndex >= 0
                    ? pendingPagerIndex : lensIndex;
            if (state == 0) pendingPagerIndex = -1;
            if (idx >= 0) {
                lensIndex = idx;
                landIndicator(idx);
                armIndWatchdog();
            }
        }

        /** Arm the settle watchdog (see runIndWatchdog). */
        private void armIndWatchdog() {
            indWatchdogStage = 0;
            removeCallbacks(indWatchdog);
            postDelayed(indWatchdog, 700);
        }

        /**
         * v2.4.1 settle guarantee: ~700ms after a selection the
         * indicator must rest (within 0.02 cells) exactly on
         * the selected tab's span. If it does not -- a stray
         * fractional target won the last write -- land again;
         * ~500ms later, if it is STILL off, snap. While the
         * finger is dragging, the pager owns the span and the
         * check simply re-arms.
         */
        private void runIndWatchdog() {
            if (lensIndex < 0 || !indInit) return;
            if (pagerState == 1) {
                postDelayed(indWatchdog, 700);
                return;
            }
            float[] exp = new float[2];
            spanFor(lensIndex, exp);
            boolean off = Math.abs(indL - exp[0]) > 0.02f
                    || Math.abs(indR - exp[1]) > 0.02f;
            if (!off) return;
            indWatchdogStage++;
            if (indWatchdogStage >= 2) {
                indLog("watchdog SNAP idx=" + lensIndex
                        + " span was [" + indL + "," + indR + "]");
                snapIndicator(lensIndex);
                return;
            }
            indLog("watchdog re-land idx=" + lensIndex
                    + " span [" + indL + "," + indR + "] expected ["
                    + exp[0] + "," + exp[1] + "]");
            landIndicator(lensIndex);
            postDelayed(indWatchdog, 500);
        }

        private void startIndicator() {
            if (indAnimating) return;
            indAnimating = true;
            indLastFrameNs = 0L;
            statFrames = 0;
            statDrops = 0;
            statDtMaxMs = 0f;
            statStepNsTotal = 0L;
            statStepNsMax = 0L;
            Choreographer.getInstance().postFrameCallback(indTicker);
        }

        /**
         * One spring step for both edges (semi-implicit Euler,
         * frame dt clamped to [1ms, 50ms]). An edge snaps when
         * it is within 0.002 cells (~0.6px) of its target and
         * slower than 0.02 cells/s; the ticker stops when both
         * edges rest.
         */
        private void stepIndicator(long frameTimeNanos) {
            long stepStartNs = System.nanoTime();
            float dt;
            if (indLastFrameNs == 0L) {
                dt = 1f / 60f;
            } else {
                float rawDtMs = (frameTimeNanos - indLastFrameNs) / 1e6f;
                statFrames++;
                if (rawDtMs > statDtMaxMs) statDtMaxMs = rawDtMs;
                if (rawDtMs > 25f) statDrops++;
                dt = rawDtMs / 1000f;
                if (dt < 0.001f) dt = 0.001f;
                if (dt > 0.05f) dt = 0.05f;
            }
            indLastFrameNs = frameTimeNanos;
            // v2.4.3 smoothness: fixed-substep integration. The
            // raw frame dt (jittered by whatever the main thread
            // was doing) is split into substeps of at most 1/240s
            // and the SAME semi-implicit Euler runs per substep,
            // so the spring trajectory no longer aliases with the
            // frame cadence: a late frame advances the physics by
            // several small, stable steps instead of one coarse
            // one, and the drawn positions stay on the true curve.
            // Spring constants (k / zeta) are untouched -- the
            // feel is the same dual-spring, only better sampled.
            int sub = Math.max(1, Math.min(8, (int) Math.ceil(dt / (1f / 240f))));
            float sdt = dt / sub;
            boolean lRest = false, rRest = false;
            for (int i = 0; i < sub; i++) {
                lRest = stepEdge(true, sdt);
                rRest = stepEdge(false, sdt);
            }
            pushIndicatorSpan();
            long stepNs = System.nanoTime() - stepStartNs;
            statStepNsTotal += stepNs;
            if (stepNs > statStepNsMax) statStepNsMax = stepNs;
            if (lRest && rRest) {
                indAnimating = false;
                indLog("rest span=[" + indL + "," + indR + "] target=["
                        + indTargetL + "," + indTargetR + "] lensIdx=" + lensIndex);
                if (statFrames > 0) {
                    indLog("framestats frames=" + statFrames
                            + " dtMaxMs=" + Math.round(statDtMaxMs * 10f) / 10f
                            + " drops>25ms=" + statDrops
                            + " stepAvgUs=" + (statStepNsTotal / Math.max(1, statFrames) / 1000)
                            + " stepMaxUs=" + (statStepNsMax / 1000));
                }
            }
        }

        private boolean stepEdge(boolean left, float dt) {
            float x = left ? indL : indR;
            float v = left ? indVelL : indVelR;
            float target = left ? indTargetL : indTargetR;
            float k = left ? indKL : indKR;
            float c = left ? indDL : indDR;
            float accel = -k * (x - target) - c * v;
            v += accel * dt;
            x += v * dt;
            boolean rest = Math.abs(x - target) < 0.002f
                    && Math.abs(v) < 0.02f;
            if (rest) {
                x = target;
                v = 0f;
            }
            if (left) {
                indL = x;
                indVelL = v;
            } else {
                indR = x;
                indVelR = v;
            }
            return rest;
        }

        /**
         * Push the current span (cell units) into the drawable
         * (px). v2.4.2: the DRAWN edges are clamped to the same
         * end-gap lines spanFor uses, at every frame -- a spring
         * overshoot mid-flight compresses (squashes) against the
         * line instead of crossing it or being hard-cut: the
         * leading edge parks on the line while the trailing edge
         * is still travelling, then the span re-expands as the
         * spring settles. The springs' internal state is NOT
         * clamped, so rest detection and the watchdog keep
         * comparing true values.
         */
        private void pushIndicatorSpan() {
            float cw = cellWidthPx();
            if (cw <= 0f || !indInit) return;
            float inset = endInsetCells();
            int n = Math.max(1, tabCount);
            float l = Math.max(indL, inset);
            float r = Math.min(indR, n - inset);
            // Lens view now spans the PILL rect (see onLayout),
            // so grid-origin spans shift by BAR_PADDING: at the
            // end cells l = inset = (3-4)dp/cw, drawn at
            // 4dp + (-1dp) = 3dp inside the pill edge -- the
            // same 3dp as the vertical inset, concentric.
            float origin = BAR_PADDING_DP * density;
            float spanL = origin + l * cw;
            float spanR = origin + r * cw;
            // Round 4, pixel-level pinning: cell-unit geometry
            // kept missing the 3dp end inset on device (log
            // inset +0.0341 vs formula-negative), so when the
            // resting target is an end cell, pin the outer
            // edge straight to pillEdge -/+ 3dp in px, no cell
            // conversion. Mid-flight the pin only engages once
            // the drawn edge reaches the line (squash), exactly
            // like the clamp it replaces.
            float gapPx = LENS_END_GAP_DP * density;
            float pillW = Math.max(0f, getWidth() - 2f * ROOM_DP * density);
            // Round 5: device measurement shows the lens origin
            // sits on the GRID (BAR_PADDING inside the pill
            // edge), so pinning +3dp in lens coordinates landed
            // at 4+3=7dp on the pill. Pin in lens coordinates
            // at gap-padding = -1dp instead; the dock has
            // clipChildren=false and the lens layer is NONE
            // (see constructor), so the negative span draws.
            float pinL = LENS_END_GAP_DP * density; // round7: lens origin IS pill edge
            float pinR = lens.getWidth() - pinL;
            // Round 6: judge by target CELL, not inset -- with
            // inset negative the old threshold (n-inset) sat
            // past the last cell and the pin never engaged.
            boolean pinLeft = indTargetL < 0.5f;
            boolean pinRight = indTargetR > n - 0.5f;
            if (pinLeft) spanL = Math.max(spanL, pinL);
            if (pinRight) spanR = Math.min(spanR, pinR);
            if (!indAnimating && pinLeft) spanL = pinL;
            if (!indAnimating && pinRight) spanR = pinR;
            indicator.setSpan(spanL, spanR);
            indicator.setRadiusPx(Math.max(0f,
                    tuning.barHeightDp * density / 2f - gapPx));
            String diag = "lensDiag cw=" + cw + " density=" + density
                    + " inset=" + inset + " oh=" + overhangCells()
                    + " lensLeft=" + lens.getLeft() + " lensW=" + lens.getWidth()
                    + " spanPx=[" + spanL + "," + spanR + "]"
                    + " pinL=" + pinL + " pinR=" + pinR
                    + " pinLeft=" + pinLeft + " pinRight=" + pinRight
                    + " target=[" + indTargetL + "," + indTargetR + "] n=" + n;
            if (!diag.equals(lastLensDiag)) {
                lastLensDiag = diag;
                indLog(diag);
            }
        }

        View barChild() {
            for (int i = 0; i < getChildCount(); i++) {
                View ch = getChildAt(i);
                if (ch != lens) return ch;
            }
            return null;
        }

        /**
         * Clear the opaque backgrounds WeChat paints on the bar itself and
         * on its inner horizontal row, so the dock surface shows through.
         * Only those two views are touched -- tab roots, icons, labels and
         * badges keep whatever backgrounds they natively have.
         *
         * v1.2: also (re)assert the bar's clipBounds as (0, 1, w, h),
         * clipping exactly the top physical pixel row of the bar's whole
         * subtree -- the row the bar paints as a solid #383838 hairline
         * (see class doc). Draw-only: no layout or touch impact, and the
         * row holds nothing else (badges sit on the icons, far below it).
         * Sized from the bar's current layout; before first layout
         * (w/h == 0) it is skipped here and the patrol's next restyle
         * (post-layout, ~1s) sets it. Returns true if anything had to be
         * (re)done, feeding the patrol's correction counter.
         */
        boolean restyle(View bar) {
            boolean changed = false;
            if (bar.getBackground() != null) {
                bar.setBackground(null);
                changed = true;
            }
            if (bar instanceof ViewGroup) {
                ViewGroup g = (ViewGroup) bar;
                for (int i = 0; i < g.getChildCount(); i++) {
                    View ch = g.getChildAt(i);
                    if (ch instanceof LinearLayout && ch.getBackground() != null) {
                        ch.setBackground(null);
                        changed = true;
                    }
                }
            }
            int bw = bar.getWidth();
            int bh = bar.getHeight();
            if (bw > 0 && bh > 1) {
                Rect cb = bar.getClipBounds();
                if (cb == null || cb.left != 0 || cb.top != 1
                        || cb.right != bw || cb.bottom != bh) {
                    bar.setClipBounds(new Rect(0, 1, bw, bh));
                    changed = true;
                }
            }
            return changed;
        }

        @Override
        protected void onLayout(boolean changed, int l, int t, int r, int b) {
            super.onLayout(changed, l, t, r, b);
            View bar = barChild();
            // v2.4.11 (freeform fix): centre the bar's CONTENT on
            // the pill, not the bar's box. The bar rides with
            // CENTER_VERTICAL gravity, which centres its box --
            // and in fullscreen the box IS the content (166px on
            // her phone), so the glyphs landed on the pill's
            // centre by construction. In a HyperOS freeform
            // window the bar's box grows by the window's bottom
            // caption inset (72px -- the drag-handle strip): the
            // tab row stays glued to the TOP of the box and the
            // extra space hangs below it, so box-centring rides
            // the glyphs half the inset too high: icons poke
            // above the pill's top edge and the labels sink onto
            // the (pill-centred) lens. Shift the laid-out bar so
            // the row's centre lands on the dock's centre (== the
            // pill's centre). The fullscreen delta is 0 by
            // construction, so fullscreen layout is untouched;
            // the offset is recomputed from the laid-out position
            // on every pass, so it never accumulates.
            if (bar instanceof ViewGroup) {
                ViewGroup bg = (ViewGroup) bar;
                View row = null;
                for (int i = 0; i < bg.getChildCount(); i++) {
                    View ch = bg.getChildAt(i);
                    if (ch.getVisibility() == VISIBLE && ch.getHeight() > 0) {
                        row = ch;
                        break;
                    }
                }
                if (row != null) {
                    int contentCenter = bar.getTop() + row.getTop()
                            + row.getHeight() / 2;
                    int delta = getHeight() / 2 - contentCenter;
                    if (delta != 0
                            && Math.abs(delta) <= bar.getHeight() / 2) {
                        bar.offsetTopAndBottom(delta);
                    }
                }
            }
            if (bar == null || lensIndex < 0) {
                lens.setVisibility(GONE);
                return;
            }
            lens.setVisibility(VISIBLE);
            // v2.4: the lens view covers the bar's whole tab
            // grid (its drawable paints only the indicator span),
            // so indicator motion never re-layouts -- this method
            // only re-derives the span in px after a geometry
            // change, snapping when the springs are at rest.
            // v2.4.4: lens height is tuned; clamped to stay
            // inside the (also tuned) pill with a hair of inset.
            int lensH = Math.min(Math.round(tuning.lensHeightDp * density),
                    Math.round(tuning.barHeightDp * density) - 2);
            // Lens covers the pill rect exactly (not the tab
            // grid): span px are pill-relative, so the end
            // clamp's 3dp inset is drawn literally and never
            // clipped by the lens view's own bounds. (Round 3:
            // grid-relative spans put the end edge at negative
            // lens coordinates, where view clipping and origin
            // rounding ate the concentric inset -- measured
            // 7dp horizontal vs 3dp vertical on device.)
            int left = Math.round(ROOM_DP * density);
            int pillW = Math.max(0, getWidth() - 2 * left);
            int top = (getHeight() - lensH) / 2;
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) lens.getLayoutParams();
            if (lp.width != pillW || lp.height != lensH
                    || lp.leftMargin != left || lp.topMargin != top) {
                lp.width = pillW;
                lp.height = lensH;
                lp.leftMargin = left;
                lp.topMargin = top;
                lp.gravity = Gravity.TOP | Gravity.LEFT;
                lens.setLayoutParams(lp);
            }
            if (!indAnimating && !pagerDriving) {
                snapIndicator(lensIndex);
            } else {
                pushIndicatorSpan();
            }
        }
    }

    /**
     * v2.4 (item 0h): the Miuix indicator's paint. A round-rect
     * span inside the full-grid lens view: fill is a solid colour
     * when top == bottom (the glass styles' tint) or a vertical
     * two-stop gradient (the frost platter). Corner radius is
     * half the height -- a full pill, per the parameter table.
     * Pure draw: no layout, no touch.
     */
    private static class IndicatorDrawable extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float spanL, spanR;      // px, lens-view coordinates
        private float radiusPx = -1f;   // explicit concentric radius

        void setRadiusPx(float r) {
            if (Math.abs(r - radiusPx) < 0.5f) return;
            radiusPx = r;
            invalidateSelf();
        }
        private int colorTop, colorBottom;
        private Shader gradient;
        private int gradientHeight = -1;

        void setSpan(float l, float r) {
            if (Math.abs(l - spanL) < 0.5f && Math.abs(r - spanR) < 0.5f) return;
            spanL = l;
            spanR = r;
            invalidateSelf();
        }

        void setColors(int top, int bottom) {
            colorTop = top;
            colorBottom = bottom;
            gradient = null;
            invalidateSelf();
        }

        @Override
        public void draw(Canvas canvas) {
            Rect b = getBounds();
            float h = b.height();
            if (h <= 0f || spanR - spanL < 1f) return;
            float radius = radiusPx > 0f ? Math.min(radiusPx, h / 2f) : h / 2f;
            if (colorTop == colorBottom) {
                paint.setShader(null);
                paint.setColor(colorTop);
            } else {
                if (gradient == null || gradientHeight != b.height()) {
                    gradient = new LinearGradient(0, 0, 0, h,
                            colorTop, colorBottom, Shader.TileMode.CLAMP);
                    gradientHeight = b.height();
                }
                paint.setShader(gradient);
            }
            // Round 9 soft glow: two expanding translucent
            // shells under the fill (halo), then fill, then a
            // 1px top-edge highlight. Geometry untouched --
            // shells paint outside the span but inside the
            // 3dp gap, fading before the pill edge.
            int glowBase = colorTop;
            for (int i = 2; i >= 1; i--) {
                float grow = i * h * 0.045f;
                paint.setShader(null);
                paint.setColor((glowBase & 0x00FFFFFF)
                        | ((i == 2 ? 0x14 : 0x26) << 24));
                canvas.drawRoundRect(spanL - grow, -grow, spanR + grow,
                        h + grow, radius + grow, radius + grow, paint);
            }
            if (colorTop == colorBottom) {
                paint.setShader(null);
                paint.setColor(colorTop);
            } else {
                paint.setShader(gradient);
            }
            canvas.drawRoundRect(spanL, 0f, spanR, h, radius, radius, paint);
            paint.setShader(null);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(1f, h * 0.02f));
            paint.setColor(0x59FFFFFF);
            float hi = paint.getStrokeWidth() / 2f;
            canvas.drawRoundRect(spanL + hi, hi, spanR - hi, h - hi,
                    radius - hi, radius - hi, paint);
            paint.setStyle(Paint.Style.FILL);
        }

        @Override
        public void setAlpha(int alpha) {
            paint.setAlpha(alpha);
        }

        @Override
        public void setColorFilter(android.graphics.ColorFilter colorFilter) {
            paint.setColorFilter(colorFilter);
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    /**
     * Pill surface: the Dock's shadow plus (v2) the liquid
     * glass face. Through v2.3-probe the shadow was the FlClash
     * two-layer stack (0.08/24dp/(0,8dp) + 0.04/3dp/(0,1dp),
     * dark x3); v2.4 (item 0g) replaces it with the single
     * Miuix Float shadow -- black 5%, ~8dp blur, no offset.
     * The pill is drawn inside the bounds
     * inset by ROOM_DP; the shadow lands in that room. Corner radius is
     * half the pill height (stadium). Prism_ui uses a superellipse curve;
     * at this size a plain round rect is visually equivalent (noted as a
     * known v1 simplification, kept in v1.1).
     *
     * v2 rim fix: the shadow passes fill with the SURFACE colour, never
     * opaque black -- a shadow's colour comes from setShadowLayer's own
     * argument, and filling the silhouette black left an anti-aliasing
     * fringe of black around the contour that the final fill could not
     * cover (the light-mode "fine black line"; invisible on the dark
     * surface only because #2E2E2E ~ black). There is NO stroke anywhere
     * in this drawable, per the Dock design (layers separate by tone and
     * shadow, never by border); the only rim drawn is the translucent
     * WHITE edge light of the glass, which is a highlight, not an edge
     * separator.
     *
     * Glass face, in draw order: blurred real background sample (clipped
     * to the pill, saturation +15%) -> translucent theme tint -> top
     * specular highlight gradient -> translucent edge light. With no
     * sample yet (or after a failed capture) the face is the v1.2 opaque
     * surface under the same highlight and edge light.
     */
    private static class GlassDockDrawable extends Drawable {
        private final Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint highlightPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint edgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint gradPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint blendPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private boolean dark;
        // v2.4.7: always true now (the system glass is the
        // only material); kept as a field because draw() keys
        // the milky-pass strengths off it.
        private volatile boolean styleSys = true;
        private volatile Drawable sysDrawable;
        // v2.4.7 gradient layer state (pushed by the dock from
        // the tuning snapshot): on/off, direction (0 = top
        // light / bottom dark, 1 = reversed) and the strength
        // (0-40, percent of value at each end around the tint
        // base colour).
        private volatile boolean gradOn;
        private volatile int gradDir;
        private volatile int gradStrengthPct;
        private volatile int gradBaseArgb;
        // v2.4.11: mutable -- the dock pushes the window's current
        // density in via setDensity() when the configuration changes.
        private float density;
        private final RectF pillRect = new RectF();
        private boolean pathDirty = true;
        // v2.4.4 tuning scales (1.0 = the shipped strengths).
        private volatile float edgeScale = 1f;
        private volatile float shadowScale = 1f;

        GlassDockDrawable(boolean dark, float density) {
            this.dark = dark;
            this.density = density;
            edgePaint.setStyle(Paint.Style.STROKE);
        }

        /** v2.4.4: user-tuned edge-light / shadow strengths. */
        void setTuningScales(float edge, float shadow) {
            edgeScale = edge;
            shadowScale = shadow;
            invalidateSelf();
        }

        /** v2.4.11: follow the window's current density. */
        void setDensity(float d) {
            density = d;
            pathDirty = true;
            invalidateSelf();
        }

        private static int scaleAlpha(int color, float scale) {
            int a = Math.round((color >>> 24) * scale);
            if (a < 0) a = 0;
            if (a > 255) a = 255;
            return (color & 0x00FFFFFF) | (a << 24);
        }

        void setDarkMode(boolean d) {
            dark = d;
        }

        /**
         * v2.4.7: (re)configure the gradient layer. The base
         * is the CURRENT tint colour (alpha included), so the
         * gradient composes with the tint opacity exactly as
         * drawn; the layer itself is a plain LinearGradient
         * between the base lightened and darkened by the
         * strength (value axis), clipped to the pill by the
         * round-rect draw.
         */
        void setGradient(boolean on, int dir, int strengthPct, int baseArgb) {
            gradOn = on;
            gradDir = dir;
            gradStrengthPct = strengthPct;
            gradBaseArgb = baseArgb;
            invalidateSelf();
        }

        /** Shift an ARGB colour's HSV value toward white
         * (up=true) or black by fraction f of the remaining
         * headroom, keeping hue, saturation and alpha. */
        private static int shiftValue(int argb, float f, boolean up) {
            float[] hsv = new float[3];
            Color.colorToHSV(argb, hsv);
            hsv[2] = up ? hsv[2] + (1f - hsv[2]) * f : hsv[2] * (1f - f);
            return Color.HSVToColor(argb >>> 24, hsv);
        }

        /** The live BackgroundBlurDrawable, or null. */
        void setSysDrawable(Drawable d) {
            sysDrawable = d;
            invalidateSelf();
        }

        @Override
        protected void onBoundsChange(Rect bounds) {
            super.onBoundsChange(bounds);
            pathDirty = true;
        }

        private void rebuildPath(Rect bounds) {
            float room = ROOM_DP * density;
            pillRect.set(bounds.left + room, bounds.top + room,
                    bounds.right - room, bounds.bottom - room);
            pathDirty = false;
        }

        @Override
        public void draw(Canvas canvas) {
            if (pathDirty) rebuildPath(getBounds());
            if (pillRect.width() <= 0 || pillRect.height() <= 0) return;
            float radius = pillRect.height() / 2f;
            int base = dark ? SURFACE_DARK : SURFACE_LIGHT;
            // v2.4 (item 0g): the Miuix Float shadow -- ONE layer,
            // black at 5%, ~8dp blur, NO offset, both themes (the
            // FlClash-era two-layer shadow with its dark-theme x3
            // strength is gone). The silhouette still fills with
            // the SURFACE colour (the v2 rim fix: the shadow's
            // colour comes from setShadowLayer's argument, and a
            // black fill fringes). An 8dp blur's decay reaches
            // roughly 16-24dp past the pill, inside the 30dp room
            // with slack -- the v2.1 rectangle cannot return.
            // v2.4.2: the sys style in LIGHT mode gets a slightly
            // stronger shadow (black 5% -> 9%, 8dp -> 10dp) -- on
            // white pages the 5% Miuix shadow all but vanished,
            // and the milky body needs the extra separation. Dark
            // mode and the frost style keep the v2.4 values.
            boolean strongShadow = styleSys && !dark;
            shadowPaint.setStyle(Paint.Style.FILL);
            shadowPaint.setColor(base);
            shadowPaint.setShadowLayer((strongShadow ? 10f : 8f) * density, 0, 0,
                    Color.argb(Math.min(255, Math.round(
                            255f * (strongShadow ? 0.09f : 0.05f) * shadowScale)),
                            0, 0, 0));
            canvas.drawRoundRect(pillRect, radius, radius, shadowPaint);
            shadowPaint.clearShadowLayer();

            // Isolated layer for the glass face: the Miuix blend
            // veil below must composite against the blurred
            // backdrop (or fallback face) only. Without the
            // layer, SoftLight/HardLight would also blend with
            // whatever page pixels sit under the pill's corners.
            // Round 8: NO saveLayer here. Round 1 wrapped the
            // face in an offscreen layer for the blend veil;
            // the sys cross-window blur drawable inside an
            // offscreen layer loses its backdrop sampling and
            // the soft glass went flat (user report). Draw
            // straight to the window canvas like v0.24 did.
            if (styleSys && sysDrawable != null) {
                // Sys glass: the compositor blurs whatever sits
                // behind this region of the window, live -- no
                // bitmap, no refresh bookkeeping. The drawable was
                // configured (radius / tint colour / corner radius)
                // by the dock at creation; per frame it only needs
                // its bounds.
                Drawable pd = sysDrawable;
                pd.setBounds(Math.round(pillRect.left), Math.round(pillRect.top),
                        Math.round(pillRect.right), Math.round(pillRect.bottom));
                pd.draw(canvas);
            } else {
                // Fallback face (the v2.2-v2.4.6 "Telegram
                // frost" face, kept ONLY as this fallback since
                // v2.4.7): when the blur drawable could not be
                // created, a FIXED opaque material face -- a soft
                // vertical material gradient around the Dock
                // surface tone -- keeps the pill dressed. No
                // bitmap, no backdrop: the highlight and edge
                // light below still give it the frosted read.
                fillPaint.setShader(new LinearGradient(0, pillRect.top, 0,
                        pillRect.bottom,
                        dark ? FROST_FACE_DARK_TOP : FROST_FACE_LIGHT_TOP,
                        dark ? FROST_FACE_DARK_BOT : FROST_FACE_LIGHT_BOT,
                        Shader.TileMode.CLAMP));
                canvas.drawRoundRect(pillRect, radius, radius, fillPaint);
                fillPaint.setShader(null);
            }
            // Miuix puredThinGlass blend veil (miuix-params.md
            // 1.2): three layers, light and dark sets both
            // landed. BlendMode needs API 29+; below that the
            // veil is skipped and the flat tint stands alone
            // (the pre-existing look, no regression).
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                int[] layers = dark ? BLEND_DARK : BLEND_LIGHT;
                BlendMode[] modes = dark
                        ? new BlendMode[]{BlendMode.DARKEN,
                                BlendMode.LUMINOSITY, BlendMode.OVERLAY}
                        : new BlendMode[]{BlendMode.DARKEN,
                                BlendMode.SOFT_LIGHT, BlendMode.HARD_LIGHT};
                for (int i = 0; i < layers.length; i++) {
                    blendPaint.setColor(layers[i]);
                    blendPaint.setBlendMode(modes[i]);
                    canvas.drawRoundRect(pillRect, radius, radius, blendPaint);
                }
                blendPaint.setBlendMode(null);
            }
            // v2.4.7 gradient layer: a linear shade over the
            // tint (over the live blur when there is one, over
            // the fallback face when there is not). The blur
            // drawable only accepts a flat tint colour, so the
            // gradient has to be its own layer; it is clipped
            // to the pill by the round-rect draw and never
            // touches the indicator (a separate view above).
            if (gradOn && gradStrengthPct > 0) {
                float f = gradStrengthPct / 100f;
                int lightEnd = shiftValue(gradBaseArgb, f, true);
                int darkEnd = shiftValue(gradBaseArgb, f, false);
                gradPaint.setShader(new LinearGradient(0, pillRect.top, 0,
                        pillRect.bottom,
                        gradDir == 0 ? lightEnd : darkEnd,
                        gradDir == 0 ? darkEnd : lightEnd,
                        Shader.TileMode.CLAMP));
                canvas.drawRoundRect(pillRect, radius, radius, gradPaint);
                gradPaint.setShader(null);
            }
            // Specular highlight: white gradient fading out by ~55% of
            // the pill height (the glass "sheen" from the top edge).
            // v2.4.2: in the sys style the sheen is weakened to
            // ~1/3 alpha -- it read as clear glass, against the
            // milky direction (miuix-params.md 8.2-5).
            int sheen = dark ? GLASS_HIGHLIGHT_DARK : GLASS_HIGHLIGHT_LIGHT;
            if (styleSys) {
                sheen = (sheen & 0x00FFFFFF)
                        | ((int) ((sheen >>> 24) * 0.8f) << 24);
            }
            highlightPaint.setShader(new LinearGradient(0, pillRect.top, 0,
                    pillRect.top + pillRect.height() * 0.55f,
                    sheen,
                    0x00000000, Shader.TileMode.CLAMP));
            canvas.drawRoundRect(pillRect, radius, radius, highlightPaint);
            highlightPaint.setShader(null);
            // Edge stroke (v2.4, item 0g): the Miuix edge stroke
            // approximated in two passes. Pass 1 is the base band:
            // 0.8dp of white at 10%, both themes. Pass 2 is the
            // directional light: the table's main light (white
            // 50% light theme / 40% dark) laid as a vertical
            // gradient that is strongest at the top contour,
            // gone by ~55% of the height, and returns faintly
            // (white 8%) at the bottom -- the bidirectional read.
            // The true edge light is a shader with direction and
            // reflection terms; a stroke gradient is the closest
            // stock-canvas approximation (see BUILD-NOTES).
            float edgeW = Math.max(1f, 1.0f * density);
            edgePaint.setStrokeWidth(edgeW);
            float inset = edgeW / 2f;
            RectF edge = new RectF(pillRect.left + inset, pillRect.top + inset,
                    pillRect.right - inset, pillRect.bottom - inset);
            float edgeR = edge.height() / 2f;
            // v2.4.2 ring fix (her 13:27 note): the v2.4 edge
            // stroke's full-strength gradient read as a bright
            // closed outline AROUND the capsule -- the official
            // bar has no such rim. In the sys style both passes
            // are therefore toned down to a whisper (base 10% ->
            // 5%; directional top 50%/40% -> ~19%/15%; bottom
            // return 8% -> 4%). The frost style keeps the v2.4
            // strengths. v2.4.3 keeps these toned-down values
            // unchanged (the tray that once sat behind the pill
            // is gone, but the whisper-level stroke is also what
            // a bare glass pill wants).
            edgePaint.setShader(null);
            edgePaint.setColor(scaleAlpha(
                    styleSys ? 0x14FFFFFF : 0x1AFFFFFF, edgeScale));
            canvas.drawRoundRect(edge, edgeR, edgeR, edgePaint);
            int edgeTop = scaleAlpha(styleSys
                    ? (dark ? 0x66FFFFFF : 0x59FFFFFF)
                    : (dark ? 0x66FFFFFF : 0x80FFFFFF), edgeScale);
            int edgeBot = scaleAlpha(
                    styleSys ? 0x14FFFFFF : 0x14FFFFFF, edgeScale);
            edgePaint.setShader(new LinearGradient(0, edge.top, 0, edge.bottom,
                    new int[]{edgeTop, 0x00FFFFFF, edgeBot},
                    new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
            canvas.drawRoundRect(edge, edgeR, edgeR, edgePaint);
            edgePaint.setShader(null);
        }

        @Override
        public void setAlpha(int alpha) {
            fillPaint.setAlpha(alpha);
        }

        @Override
        public void setColorFilter(android.graphics.ColorFilter colorFilter) {
            fillPaint.setColorFilter(colorFilter);
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    // ------------------------------------------------------------------ dump

    private void dumpTree(View decor, String source) {
        StringBuilder sb = new StringBuilder();
        sb.append("# TgBarCapsule view tree dump source=").append(source)
                .append(" time=").append(now()).append('\n');
        int[] count = {0};
        dumpRecursive(decor, 0, sb, count);
        if (count[0] >= MAX_DUMP_NODES) {
            sb.append("# ... truncated at ").append(MAX_DUMP_NODES).append(" nodes\n");
        }
        sb.append("# total nodes: ").append(count[0]).append('\n');
        String content = sb.toString();
        File dir = dumpDir;
        if (dir == null) {
            log("dumpTree[" + source + "]: no dump dir resolved, tree logged to logcat instead");
            for (String line : content.split("\n")) Log.println(Log.INFO, TAG, line);
            return;
        }
        String name = "viewtree-" + new SimpleDateFormat("MMdd-HHmmss", Locale.US).format(new Date())
                + "-" + (++dumpSeq) + ".txt";
        File out = new File(dir, name);
        io.execute(() -> {
            try (BufferedWriter w = new BufferedWriter(new FileWriter(out))) {
                w.write(content);
                log("dumpTree[" + source + "]: wrote " + out.getAbsolutePath()
                        + " nodes=" + count[0]);
            } catch (Throwable t) {
                logErr("dumpTree write " + out, t);
            }
        });
    }

    private void dumpRecursive(View v, int depth, StringBuilder sb, int[] count) {
        if (count[0] >= MAX_DUMP_NODES || depth > 40) return;
        count[0]++;
        for (int i = 0; i < depth; i++) sb.append("  ");
        int[] loc = new int[2];
        try {
            v.getLocationOnScreen(loc);
        } catch (Throwable ignored) {
            // location is best-effort in the dump; structure is the point
        }
        sb.append(v.getClass().getName())
                .append(" id=").append(idName(v))
                .append(" bounds=[").append(loc[0]).append(',').append(loc[1]).append(',')
                .append(loc[0] + v.getWidth()).append(',').append(loc[1] + v.getHeight()).append(']')
                .append(" size=").append(v.getWidth()).append('x').append(v.getHeight())
                .append(" vis=").append(visName(v.getVisibility()));
        Object tag = v.getTag();
        if (tag != null) sb.append(" tag=").append(trunc(String.valueOf(tag), 40));
        if (v instanceof TextView) {
            CharSequence text = ((TextView) v).getText();
            if (text != null && text.length() > 0) {
                sb.append(" text=\"").append(trunc(text.toString(), 40)).append('"');
            }
        }
        sb.append('\n');
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                dumpRecursive(g.getChildAt(i), depth + 1, sb, count);
            }
        }
    }

    // --------------------------------------------------------------- helpers

    /** Unwrap reflection wrappers for one-line probe/error logs. */
    private static String rootCause(Throwable t) {
        Throwable c = t;
        while (c.getCause() != null && c.getCause() != c) c = c.getCause();
        return c.getClass().getName() + ": " + c.getMessage();
    }

    private static String idName(View v) {
        int id = v.getId();
        if (id == View.NO_ID) return "-";
        try {
            return v.getResources().getResourceEntryName(id);
        } catch (Throwable t) {
            return "0x" + Integer.toHexString(id);
        }
    }

    private static String visName(int vis) {
        switch (vis) {
            case View.VISIBLE: return "VISIBLE";
            case View.INVISIBLE: return "INVISIBLE";
            case View.GONE: return "GONE";
            default: return String.valueOf(vis);
        }
    }

    private static String safeTag(View v) {
        Object tag = v.getTag();
        return tag == null ? "null" : trunc(String.valueOf(tag), 40);
    }

    private static String trunc(String s, int max) {
        if (s == null) return "";
        String flat = s.replace('\n', ' ');
        return flat.length() <= max ? flat : flat.substring(0, max) + "...";
    }
}
