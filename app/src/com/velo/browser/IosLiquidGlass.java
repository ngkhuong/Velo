package com.velo.browser;

import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.RuntimeShader;
import android.graphics.Shader;
import android.os.Build;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;

/**
 * True iOS 26 Liquid Glass live backdrop refraction & optical shader for floating toolbars
 * and the compact reading island. Captures the live viewport strips directly underneath
 * the floating glass modules into reusable downsampled bitmaps (zero per-frame allocation)
 * and renders meniscus lens refraction, chromatic dispersion, frosted blur, and Fresnel
 * specular rim lighting.
 */
final class IosLiquidGlass {

    private static final String TAG = "IosLiquidGlass";
    private static final int TAG_SURFACE = 0x7f5e0260;
    private static final float SHARP_SCALE = 0.25f;
    private static final float SOFT_SCALE = 0.10f;
    private static final long MIN_CAPTURE_GAP_MS = 32L;
    private static final long SETTLE_CAPTURE_MS = 100L;

    private IosLiquidGlass() {
    }

    static final String IOS_SHADER =
            "uniform shader liveSharp;"
            + "uniform shader liveSoft;"
            + "uniform float2 uOffset;"
            + "uniform float4 uBox;"
            + "uniform float uCorner;"
            + "uniform float uDp;"
            + "uniform float4 uTint;"
            + "uniform float uRim;"
            + "uniform float uShade;"
            + "uniform float uBlur;"
            + "float sdf(float2 p) {"
            + "  float2 c = (uBox.xy + uBox.zw) * 0.5;"
            + "  float2 h = (uBox.zw - uBox.xy) * 0.5;"
            + "  float2 a = abs(p - c) - h + uCorner;"
            + "  return length(max(a, float2(0.0))) + min(max(a.x, a.y), 0.0) - uCorner;"
            + "}"
            + "half4 main(float2 p) {"
            + "  float d = sdf(p);"
            + "  float cover = clamp(0.5 - d, 0.0, 1.0);"
            + "  if (cover <= 0.0) return half4(0.0);"
            + "  float2 cPos = (uBox.xy + uBox.zw) * 0.5;"
            + "  float2 sz = uBox.zw - uBox.xy;"
            + "  float small = max(1.0, min(sz.x, sz.y));"
            + "  float edgeBand = min(13.0 * uDp, small * 0.45);"
            + "  float t = clamp(1.0 + d / edgeBand, 0.0, 1.0);"
            + "  float2 q = p - (p - cPos) * 0.045 + uOffset;"
            + "  float3 col;"
            + "  float shine = 0.0;"
            + "  float dim = 0.0;"
            + "  if (t > 0.0) {"
            + "    float2 n = float2(sdf(p + float2(1.0, 0.0)) - d, sdf(p + float2(0.0, 1.0)) - d);"
            + "    n /= max(length(n), 0.001);"
            + "    float dome = 1.0 - sqrt(max(1.0 - t * t, 0.0));"
            + "    float bend = min(22.0 * uDp, small * 0.52);"
            + "    float k = dome * bend;"
            + "    float2 rq = q - n * k;"
            + "    float3 refr = float3("
            + "      liveSharp.eval(q - n * k * 1.16).r,"
            + "      liveSharp.eval(rq).g,"
            + "      liveSharp.eval(q - n * k * 0.84).b);"
            + "    float3 softC = float3(liveSoft.eval(rq).rgb);"
            + "    float rimClarity = 1.0 - 0.72 * smoothstep(0.20, 0.95, t);"
            + "    col = mix(refr, softC, uBlur * rimClarity);"
            + "    float facing = dot(n, float2(-0.55, -0.83));"
            + "    float line = (d + 0.80 * uDp) / (0.60 * uDp);"
            + "    float sharpRim = exp(-line * line);"
            + "    float innerCaustic = t * t * t * (0.22 + 0.38 * facing * facing);"
            + "    shine = sharpRim * mix(0.32, 1.0, facing * facing) + innerCaustic * 0.45;"
            + "    dim = uShade * t * t * t * (0.55 - 0.45 * facing);"
            + "  } else {"
            + "    float rad = 3.2 * uDp;"
            + "    float3 s0 = float3(liveSoft.eval(q).rgb);"
            + "    float3 s1 = float3(liveSoft.eval(q + float2(rad, 0.0)).rgb);"
            + "    float3 s2 = float3(liveSoft.eval(q - float2(rad, 0.0)).rgb);"
            + "    float3 s3 = float3(liveSoft.eval(q + float2(0.0, rad)).rgb);"
            + "    float3 s4 = float3(liveSoft.eval(q - float2(0.0, rad)).rgb);"
            + "    float3 blurC = s0 * 0.36 + (s1 + s2 + s3 + s4) * 0.16;"
            + "    float3 sharpC = float3(liveSharp.eval(q).rgb);"
            + "    col = mix(sharpC, blurC, uBlur);"
            + "  }"
            + "  float luma = dot(col, float3(0.299, 0.587, 0.114));"
            + "  col = clamp(mix(float3(luma), col, 1.12), 0.0, 1.0);"
            + "  col = mix(col, uTint.rgb, uTint.a * (1.0 - 0.50 * t * t));"
            + "  float topSheen = smoothstep(0.45, -0.50, (p.y - cPos.y) / max(1.0, sz.y * 0.5)) * 0.07;"
            + "  col = col * (1.0 - dim) + float3(topSheen);"
            + "  col = mix(col, float3(1.0), clamp(shine * uRim, 0.0, 0.94));"
            + "  return half4(half3(clamp(col, 0.0, 1.0) * cover), half(cover));"
            + "}";

    static Object newShader() {
        if (Build.VERSION.SDK_INT < 33) {
            return null;
        }
        try {
            return new RuntimeShader(IOS_SHADER);
        } catch (RuntimeException e) {
            VeloLog.w(TAG, "ios shader init failed", e);
            return null;
        }
    }

    /** Attaches a live viewport capture surface to the browser root stack. */
    static void attach(View root, View viewport, View topBar, View bottomBar) {
        if (root == null || viewport == null) {
            return;
        }
        LiveSurface s = new LiveSurface(root, viewport, topBar, bottomBar);
        root.setTag(TAG_SURFACE, s);
        s.requestCapture(true);
    }

    /** Registers the compact reading island so it refreshes whenever live glass updates. */
    static void setIsland(View root, View island) {
        LiveSurface s = fromView(root);
        if (s != null) {
            s.island = island;
            if (island != null) {
                s.requestCapture(true);
            }
        }
    }

    /** Updates the fallback canvas fill color (matches current theme bg before first capture). */
    static void setFallbackColor(View root, int color) {
        LiveSurface s = fromView(root);
        if (s != null) {
            s.fallbackBg = color | 0xFF000000;
        }
    }

    /** Schedules a throttled live viewport capture for floating Liquid Glass modules. */
    static void requestCapture(View anyInTree) {
        LiveSurface s = fromView(anyInTree);
        if (s != null) {
            s.requestCapture(false);
        }
    }

    /** Requests an immediate capture on the next frame (tab switch, page load, island show). */
    static void refreshSoon(View anyInTree) {
        LiveSurface s = fromView(anyInTree);
        if (s != null) {
            s.requestCapture(true);
        }
    }

    /** Releases bitmaps when the activity is destroyed. */
    static void detach(View root) {
        if (root == null) {
            return;
        }
        Object o = root.getTag(TAG_SURFACE);
        if (o instanceof LiveSurface) {
            ((LiveSurface) o).release();
        }
        root.setTag(TAG_SURFACE, null);
    }

    /** Walks up from any glass-hosted view to find the activity's live capture surface. */
    static LiveSurface fromView(View v) {
        View cur = v;
        while (cur != null) {
            Object tag = cur.getTag(TAG_SURFACE);
            if (tag instanceof LiveSurface) {
                return (LiveSurface) tag;
            }
            if (!(cur.getParent() instanceof View)) {
                return null;
            }
            cur = (View) cur.getParent();
        }
        return null;
    }

    static final class LiveSurface {
        final View root;
        final View viewport;
        final View topBar;
        final View bottomBar;
        View island;
        int fallbackBg = 0xFFFFFFFF;

        private Bitmap sharpBmp;
        private Canvas sharpCanvas;
        private Bitmap softBmp;
        private Canvas softCanvas;
        BitmapShader sharpShader;
        BitmapShader softShader;
        private final Matrix sharpMatrix = new Matrix();
        private final Matrix softMatrix = new Matrix();
        private final Paint blitPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
        private final RectF srcRect = new RectF();
        private final RectF dstRect = new RectF();

        private int vpW;
        private int vpH;
        private boolean capturing;
        private boolean pending;
        private long lastCaptureMs;
        boolean hasFrame;

        private final Runnable captureTask = new Runnable() {
            @Override
            public void run() {
                pending = false;
                captureNow();
            }
        };

        private final Runnable settleTask = new Runnable() {
            @Override
            public void run() {
                captureNow();
            }
        };

        LiveSurface(View root, View viewport, View topBar, View bottomBar) {
            this.root = root;
            this.viewport = viewport;
            this.topBar = topBar;
            this.bottomBar = bottomBar;
        }

        void requestCapture(boolean immediate) {
            if (capturing || !root.isAttachedToWindow()) {
                return;
            }
            long now = SystemClock.uptimeMillis();
            if (!pending) {
                pending = true;
                long delay = immediate ? 0L : Math.max(0L, MIN_CAPTURE_GAP_MS - (now - lastCaptureMs));
                if (delay <= 0L) {
                    root.post(captureTask);
                } else {
                    root.postDelayed(captureTask, delay);
                }
            }
            root.removeCallbacks(settleTask);
            root.postDelayed(settleTask, SETTLE_CAPTURE_MS);
        }

        private boolean ensureBitmaps(int w, int h) {
            if (w < 32 || h < 32) {
                return false;
            }
            int sw = Math.max(8, Math.round(w * SHARP_SCALE));
            int sh = Math.max(8, Math.round(h * SHARP_SCALE));
            int bw = Math.max(4, Math.round(w * SOFT_SCALE));
            int bh = Math.max(4, Math.round(h * SOFT_SCALE));
            if (sharpBmp == null || sharpBmp.isRecycled() || sharpBmp.getWidth() != sw || sharpBmp.getHeight() != sh) {
                try {
                    sharpBmp = Bitmap.createBitmap(sw, sh, Bitmap.Config.ARGB_8888);
                    sharpCanvas = new Canvas(sharpBmp);
                    softBmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
                    softCanvas = new Canvas(softBmp);
                    sharpShader = new BitmapShader(sharpBmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
                    softShader = new BitmapShader(softBmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
                    if (Build.VERSION.SDK_INT >= 33) {
                        sharpShader.setFilterMode(BitmapShader.FILTER_MODE_LINEAR);
                        softShader.setFilterMode(BitmapShader.FILTER_MODE_LINEAR);
                    }
                } catch (OutOfMemoryError | RuntimeException e) {
                    VeloLog.w(TAG, "live glass bitmap alloc failed", e);
                    return false;
                }
            }
            if (vpW != w || vpH != h) {
                vpW = w;
                vpH = h;
                sharpMatrix.setScale(w / (float) sw, h / (float) sh);
                sharpShader.setLocalMatrix(sharpMatrix);
                softMatrix.setScale(w / (float) bw, h / (float) bh);
                softShader.setLocalMatrix(softMatrix);
            }
            return true;
        }

        void captureNow() {
            if (capturing || !viewport.isShown() || !root.isAttachedToWindow()) {
                return;
            }
            int w = viewport.getWidth();
            int h = viewport.getHeight();
            if (!ensureBitmaps(w, h)) {
                return;
            }
            float dp = root.getResources().getDisplayMetrics().density;
            boolean needTop = (topBar != null && topBar.getVisibility() == View.VISIBLE && topBar.getHeight() > 0)
                    || (island != null && island.getParent() != null && island.getTop() < h / 2);
            boolean needBottom = (bottomBar != null && bottomBar.getVisibility() == View.VISIBLE && bottomBar.getHeight() > 0)
                    || (island != null && island.getParent() != null && island.getTop() >= h / 2);
            if (!needTop && !needBottom) {
                return;
            }
            capturing = true;
            lastCaptureMs = SystemClock.uptimeMillis();
            try {
                float sx = sharpBmp.getWidth() / (float) w;
                float sy = sharpBmp.getHeight() / (float) h;
                sharpCanvas.drawColor(fallbackBg);
                float topStrip = Math.min(h, 136f * dp);
                float botStrip = Math.min(h, 152f * dp);
                if (needTop) {
                    int save = sharpCanvas.save();
                    sharpCanvas.clipRect(0f, 0f, sharpBmp.getWidth(), topStrip * sy);
                    sharpCanvas.scale(sx, sy);
                    viewport.draw(sharpCanvas);
                    sharpCanvas.restoreToCount(save);
                }
                if (needBottom) {
                    int save = sharpCanvas.save();
                    float botTop = Math.max(0f, (h - botStrip) * sy);
                    sharpCanvas.clipRect(0f, botTop, sharpBmp.getWidth(), sharpBmp.getHeight());
                    sharpCanvas.scale(sx, sy);
                    viewport.draw(sharpCanvas);
                    sharpCanvas.restoreToCount(save);
                }
                // Downsample into softBmp for smooth Gaussian-like frosted glass blur
                srcRect.set(0f, 0f, sharpBmp.getWidth(), sharpBmp.getHeight());
                dstRect.set(0f, 0f, softBmp.getWidth(), softBmp.getHeight());
                softCanvas.drawBitmap(sharpBmp, null, dstRect, blitPaint);
                hasFrame = true;
            } catch (RuntimeException | OutOfMemoryError e) {
                VeloLog.w(TAG, "live glass capture failed", e);
            } finally {
                capturing = false;
            }
            invalidateTree(topBar);
            invalidateTree(bottomBar);
            if (island != null && island.getParent() != null) {
                island.invalidate();
            }
        }

        private static void invalidateTree(View v) {
            if (v == null || v.getVisibility() != View.VISIBLE) {
                return;
            }
            v.invalidate();
            if (v instanceof ViewGroup) {
                ViewGroup vg = (ViewGroup) v;
                for (int i = 0; i < vg.getChildCount(); i++) {
                    invalidateTree(vg.getChildAt(i));
                }
            }
        }

        void release() {
            root.removeCallbacks(captureTask);
            root.removeCallbacks(settleTask);
            hasFrame = false;
            sharpShader = null;
            softShader = null;
            sharpCanvas = null;
            softCanvas = null;
            sharpBmp = null;
            softBmp = null;
        }
    }

    /**
     * Renders true iOS 26 Liquid Glass directly onto {@code canvas} using live viewport refraction
     * (API 33+ AGSL RuntimeShader; API 24-32 frosted live-bitmap lens + Fresnel specular rim).
     */
    static void drawLive(Canvas canvas, View host, LiveSurface surface, Object iosShader,
                         RectF box, float corner, float dp, int tint, float blur, boolean darkGlass,
                         int alpha, Paint paint, Paint edge, Matrix workMatrix,
                         int[] hostLoc, int[] vpLoc) {
        boolean hasLive = surface != null && surface.hasFrame && surface.sharpShader != null && surface.softShader != null;
        float ox = 0f;
        float oy = 0f;
        if (hasLive && host != null) {
            host.getLocationInWindow(hostLoc);
            surface.viewport.getLocationInWindow(vpLoc);
            ox = hostLoc[0] - vpLoc[0];
            oy = hostLoc[1] - vpLoc[1];
        }
        // When darkGlass has a light low-alpha highlight tint (e.g. BarChip white-ink buttons),
        // use a smoked dark crystal tint so white icons stay legible even over bright web content.
        int effectiveTint = tint;
        if (darkGlass && Color.alpha(tint) < 0x48 && Color.red(tint) > 0xC0) {
            effectiveTint = 0x6A161A24;
        }
        if (hasLive && iosShader != null && Build.VERSION.SDK_INT >= 33 && canvas.isHardwareAccelerated()) {
            RuntimeShader s = (RuntimeShader) iosShader;
            s.setInputShader("liveSharp", surface.sharpShader);
            s.setInputShader("liveSoft", surface.softShader);
            s.setFloatUniform("uOffset", ox, oy);
            s.setFloatUniform("uBox", box.left, box.top, box.right, box.bottom);
            s.setFloatUniform("uCorner", corner);
            s.setFloatUniform("uDp", dp);
            s.setFloatUniform("uTint", Color.red(effectiveTint) / 255f, Color.green(effectiveTint) / 255f,
                    Color.blue(effectiveTint) / 255f, Color.alpha(effectiveTint) / 255f);
            s.setFloatUniform("uRim", darkGlass ? 0.82f : 1.0f);
            s.setFloatUniform("uShade", darkGlass ? 0.06f : 0.14f);
            s.setFloatUniform("uBlur", blur);
            paint.setShader(s);
            paint.setAlpha(alpha);
            canvas.drawRect(box, paint);
            paint.setShader(null);
            return;
        }
        // Android 7-12 (or pre-capture first frame): live frosted lens bitmap + translucent veil + Fresnel rim
        if (hasLive && surface.softShader != null) {
            float zoom = 1.06f;
            float cx = box.centerX();
            float cy = box.centerY();
            workMatrix.setScale(surface.vpW / (float) surface.softBmp.getWidth() * zoom,
                    surface.vpH / (float) surface.softBmp.getHeight() * zoom);
            workMatrix.postTranslate(cx - (cx + ox) * zoom, cy - (cy + oy) * zoom);
            surface.softShader.setLocalMatrix(workMatrix);
            paint.setShader(surface.softShader);
            paint.setAlpha(alpha);
            canvas.drawRoundRect(box, corner, corner, paint);
            paint.setShader(null);
            // Restore identity viewport mapping on softShader
            workMatrix.setScale(surface.vpW / (float) surface.softBmp.getWidth(),
                    surface.vpH / (float) surface.softBmp.getHeight());
            surface.softShader.setLocalMatrix(workMatrix);
        }
        // Translucent crystal frost fill
        paint.setShader(null);
        paint.setColor(effectiveTint);
        int a = Color.alpha(effectiveTint);
        if (!hasLive && a < 0xCC) {
            a = Math.min(0xDC, a + 0x48);
        }
        paint.setAlpha(a * alpha / 255);
        canvas.drawRoundRect(box, corner, corner, paint);

        // Top glass caustic sheen
        paint.setShader(new LinearGradient(box.left, box.top, box.left, box.centerY(),
                darkGlass ? 0x22FFFFFF : 0x50FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));
        paint.setAlpha(alpha);
        canvas.drawRoundRect(box, corner, corner, paint);
        paint.setShader(null);
        paint.setColor(0xFF000000);

        // Signature iOS 26 diagonal Fresnel white rim highlight
        int hi = darkGlass ? 0x99FFFFFF : 0xF5FFFFFF;
        int mid = darkGlass ? 0x1EFFFFFF : 0x38FFFFFF;
        float in = Math.max(0.75f, dp * 0.65f);
        edge.setStyle(Paint.Style.STROKE);
        edge.setStrokeWidth(Math.max(1f, dp * 1.15f));
        edge.setColor(0xFFFFFFFF);
        edge.setAlpha(alpha);
        edge.setShader(new LinearGradient(box.left, box.top, box.right, box.bottom,
                new int[]{hi, mid, mid, hi}, null, Shader.TileMode.CLAMP));
        canvas.drawRoundRect(box.left + in, box.top + in, box.right - in, box.bottom - in,
                Math.max(0f, corner - in), Math.max(0f, corner - in), edge);
        edge.setShader(null);
    }
}
