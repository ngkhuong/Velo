package com.velo.browser;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/**
 * Per-site choices made on the menu's site card (1.1.2): "Bản máy tính" and "Tự dịch" are remembered for
 * the site's registrable domain (m.example.vn and www.example.vn share one choice). Incognito never
 * writes here: the in-memory copy changes for the session only.
 */
public final class VeloSiteRules {

    private static final String PREFS = "velo_site_rules";
    private static final String KEY_DESKTOP = "desktop_sites_v112";
    private static final String KEY_TRANSLATE = "translate_sites_v131";
    /** Keeps the stored sets small; the oldest-by-name entries are not special, so just refuse past it. */
    static final int MAX_SITES = 500;

    private static Set<String> desktop;
    private static Set<String> translate;

    private VeloSiteRules() {
    }

    /** The key a choice is stored under: registrable domain of the URL's host, "" for non-web URLs. */
    public static String siteKey(String url) {
        if (url == null || !(url.startsWith("http://") || url.startsWith("https://"))) {
            return "";
        }
        String host = ShieldsMatcher.extractHost(url);
        if (host == null || host.isEmpty()) {
            return "";
        }
        String base = ShieldsMatcher.registrableDomain(host);
        return base == null ? "" : base;
    }

    public static boolean isDesktopSite(Context ctx, String url) {
        String k = siteKey(url);
        return !k.isEmpty() && load(ctx).contains(k);
    }

    public static boolean isAutoTranslateSite(Context ctx, String url) {
        String k = siteKey(url);
        loadAll(ctx);
        return !k.isEmpty() && translate.contains(k);
    }

    public static void setDesktopSite(Context ctx, String url, boolean on, boolean incognito) {
        loadAll(ctx);
        if (update(desktop, siteKey(url), on) && !incognito) {
            save(ctx, KEY_DESKTOP, desktop);
        }
    }

    public static void setAutoTranslateSite(Context ctx, String url, boolean on, boolean incognito) {
        loadAll(ctx);
        if (update(translate, siteKey(url), on) && !incognito) {
            save(ctx, KEY_TRANSLATE, translate);
        }
    }

    /** Adds/removes {@code key}; returns whether the set changed. */
    static boolean update(Set<String> set, String key, boolean on) {
        if (set == null || key == null || key.isEmpty()) {
            return false;
        }
        if (on) {
            return set.size() < MAX_SITES && set.add(key);
        }
        return set.remove(key);
    }

    /** Test hook: forget the cached sets so the next call reads the preferences again. */
    static synchronized void resetForTest(Set<String> desktopSites, Set<String> translateSites) {
        desktop = desktopSites;
        translate = translateSites;
    }

    private static Set<String> load(Context ctx) {
        loadAll(ctx);
        return desktop;
    }

    private static synchronized void loadAll(Context ctx) {
        if (desktop != null && translate != null) {
            return;
        }
        if (ctx == null) {
            if (desktop == null) desktop = new HashSet<String>();
            if (translate == null) translate = new HashSet<String>();
            return;
        }
        SharedPreferences p = prefs(ctx);
        if (p.contains("translate_sites_v112")) {
            p.edit().remove("translate_sites_v112").apply();
        }
        if (desktop == null) {
            desktop = new HashSet<String>(p.getStringSet(KEY_DESKTOP, Collections.<String>emptySet()));
        }
        if (translate == null) {
            translate = new HashSet<String>(p.getStringSet(KEY_TRANSLATE, Collections.<String>emptySet()));
        }
    }

    /** Clears all remembered per-site rules (desktop, auto-translate, text zoom, dark override). */
    public static synchronized void clearAll(Context ctx) {
        desktop = new HashSet<String>();
        translate = new HashSet<String>();
        zoom = new java.util.HashMap<String, Integer>();
        dark = new java.util.HashMap<String, Integer>();
        zoomAllPages = Boolean.FALSE;
        globalZoom = Integer.valueOf(100);
        if (ctx != null) {
            prefs(ctx).edit().clear().apply();
        }
    }

    private static void save(Context ctx, String key, Set<String> set) {
        if (ctx == null) {
            return;
        }
        prefs(ctx).edit().putStringSet(key, new HashSet<String>(set)).apply();
    }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    // ------------------------------------------------------------------ 1.1.6: text size + dark per site

    private static final String KEY_ZOOM = "text_zoom_sites_v116";
    private static final String KEY_ZOOM_ALL = "text_zoom_all_pages";
    private static final String KEY_ZOOM_GLOBAL = "text_zoom_global_value";
    private static final String KEY_DARK = "dark_sites_v116";
    static final int ZOOM_MIN = 70;
    static final int ZOOM_MAX = 200;
    static final int ZOOM_STEP = 10;
    private static java.util.Map<String, Integer> zoom;
    private static java.util.Map<String, Integer> dark;
    private static Boolean zoomAllPages;
    private static Integer globalZoom;

    /** Whether font size adjustments apply to all pages instead of per site. */
    public static boolean isTextZoomAllPages(Context ctx) {
        loadExtra(ctx);
        return Boolean.TRUE.equals(zoomAllPages);
    }

    /** Global text size (%) used when "Mọi trang" is enabled; 100 = page default. */
    public static int globalTextZoom(Context ctx) {
        loadExtra(ctx);
        return globalZoom == null ? 100 : clampZoom(globalZoom);
    }

    /** Enables or disables applying text size to all pages. When enabling, captures {@code currentZoom}. */
    public static void setTextZoomAllPages(Context ctx, boolean all, int currentZoom, boolean incognito) {
        loadExtra(ctx);
        zoomAllPages = Boolean.valueOf(all);
        if (all) {
            globalZoom = Integer.valueOf(clampZoom(currentZoom));
        }
        if (!incognito && ctx != null) {
            SharedPreferences.Editor ed = prefs(ctx).edit().putBoolean(KEY_ZOOM_ALL, all);
            if (all) {
                ed.putInt(KEY_ZOOM_GLOBAL, globalZoom);
            }
            ed.apply();
        }
    }

    /** Stores the global text size (%) applied when "Mọi trang" is enabled. */
    public static void setGlobalTextZoom(Context ctx, int z, boolean incognito) {
        loadExtra(ctx);
        int clamped = clampZoom(z);
        globalZoom = Integer.valueOf(clamped);
        if (!incognito && ctx != null) {
            prefs(ctx).edit().putInt(KEY_ZOOM_GLOBAL, clamped).apply();
        }
    }

    /** Text size (%) for the site (or the global value when "Mọi trang" is on), 100 = page default. */
    public static int textZoom(Context ctx, String url) {
        loadExtra(ctx);
        if (Boolean.TRUE.equals(zoomAllPages)) {
            return globalZoom == null ? 100 : clampZoom(globalZoom);
        }
        Integer z = zoom.get(siteKey(url));
        return z == null ? 100 : clampZoom(z);
    }

    static int clampZoom(int z) {
        return Math.max(ZOOM_MIN, Math.min(ZOOM_MAX, z));
    }

    /** One step bigger (+1) or smaller (-1) from {@code cur}, on the 10 % grid. */
    static int stepZoom(int cur, int dir) {
        int base = Math.round(cur / (float) ZOOM_STEP) * ZOOM_STEP;
        return clampZoom(base + (dir > 0 ? ZOOM_STEP : -ZOOM_STEP));
    }

    public static void setTextZoom(Context ctx, String url, int z, boolean incognito) {
        loadExtra(ctx);
        String k = siteKey(url);
        if (k.isEmpty()) {
            return;
        }
        if (z == 100) {
            zoom.remove(k);
        } else if (zoom.size() < MAX_SITES || zoom.containsKey(k)) {
            zoom.put(k, clampZoom(z));
        }
        if (!incognito) {
            saveMap(ctx, KEY_ZOOM, zoom);
        }
    }

    /** Dark choice made for this site only: TRUE / FALSE, or null to follow "Làm tối trang web". */
    public static Boolean darkOverride(Context ctx, String url) {
        loadExtra(ctx);
        Integer v = dark.get(siteKey(url));
        return v == null ? null : Boolean.valueOf(v != 0);
    }

    /** The site's dark state: its own choice, else the global setting. */
    static boolean effectiveDark(Boolean override, boolean global) {
        return override != null ? override.booleanValue() : global;
    }

    /** Stores {@code on} for the site; equal to the global setting = no override kept. */
    public static void setDark(Context ctx, String url, boolean on, boolean global, boolean incognito) {
        loadExtra(ctx);
        String k = siteKey(url);
        if (k.isEmpty()) {
            return;
        }
        if (on == global) {
            dark.remove(k);
        } else if (dark.size() < MAX_SITES || dark.containsKey(k)) {
            dark.put(k, on ? 1 : 0);
        }
        if (!incognito) {
            saveMap(ctx, KEY_DARK, dark);
        }
    }

    /** "site=value" entries → map (broken entries skipped). */
    static java.util.Map<String, Integer> parseMap(Set<String> entries) {
        java.util.Map<String, Integer> out = new java.util.HashMap<String, Integer>();
        if (entries == null) {
            return out;
        }
        for (String e : entries) {
            int eq = e == null ? -1 : e.lastIndexOf('=');
            if (eq <= 0) {
                continue;
            }
            try {
                out.put(e.substring(0, eq), Integer.parseInt(e.substring(eq + 1)));
            } catch (NumberFormatException ex) {
                VeloLog.w("VeloSiteRules", "bad site entry", ex);
            }
        }
        return out;
    }

    static Set<String> toEntries(java.util.Map<String, Integer> m) {
        Set<String> out = new HashSet<String>();
        for (java.util.Map.Entry<String, Integer> e : m.entrySet()) {
            out.add(e.getKey() + "=" + e.getValue());
        }
        return out;
    }

    static synchronized void resetExtraForTest() {
        zoom = new java.util.HashMap<String, Integer>();
        dark = new java.util.HashMap<String, Integer>();
        zoomAllPages = Boolean.FALSE;
        globalZoom = Integer.valueOf(100);
    }

    private static synchronized void loadExtra(Context ctx) {
        if (zoom != null && dark != null && zoomAllPages != null && globalZoom != null) {
            return;
        }
        if (ctx == null) {
            if (zoom == null) zoom = new java.util.HashMap<String, Integer>();
            if (dark == null) dark = new java.util.HashMap<String, Integer>();
            if (zoomAllPages == null) zoomAllPages = Boolean.FALSE;
            if (globalZoom == null) globalZoom = Integer.valueOf(100);
            return;
        }
        SharedPreferences p = prefs(ctx);
        if (zoom == null) {
            zoom = parseMap(p.getStringSet(KEY_ZOOM, Collections.<String>emptySet()));
        }
        if (dark == null) {
            dark = parseMap(p.getStringSet(KEY_DARK, Collections.<String>emptySet()));
        }
        if (zoomAllPages == null) {
            zoomAllPages = Boolean.valueOf(p.getBoolean(KEY_ZOOM_ALL, false));
        }
        if (globalZoom == null) {
            globalZoom = Integer.valueOf(clampZoom(p.getInt(KEY_ZOOM_GLOBAL, 100)));
        }
    }

    private static void saveMap(Context ctx, String key, java.util.Map<String, Integer> m) {
        if (ctx != null) {
            prefs(ctx).edit().putStringSet(key, toEntries(m)).apply();
        }
    }
}
