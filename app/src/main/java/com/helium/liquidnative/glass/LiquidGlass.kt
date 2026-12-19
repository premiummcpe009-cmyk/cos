package com.helium.liquidnative.glass

import android.app.WallpaperManager
import android.content.Context
import android.graphics.*
import android.graphics.drawable.Drawable
import android.os.Build
import android.view.View
import android.view.ViewTreeObserver
import androidx.annotation.RequiresApi
import java.lang.ref.WeakReference
import java.util.WeakHashMap
import kotlin.math.max
import kotlin.math.min

enum class GlassStyle { PANEL, CHIP, SEARCH, CIRCLE, SQUIRCLE }

data class GlassConfig(
    val rimThickness: Int = 16,
    val rimBrightness: Int = 100,
    val refraction: Int = 100,
    val blurDock: Int = 3,
    val blurLibrary: Int = 10,
    val darkness: Int = 38,
    val mode: Int = 0,
    val blurOnlyStrength: Int = 12
) {
    companion object {
        const val PREFS = "glass"
        fun load(c: Context): GlassConfig {
            val d = GlassConfig()
            return try {
                val sp = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                GlassConfig(
                    sp.getInt("t", d.rimThickness),
                    sp.getInt("b", d.rimBrightness),
                    sp.getInt("r", d.refraction),
                    sp.getInt("blur", d.blurDock),
                    sp.getInt("lib", d.blurLibrary),
                    sp.getInt("dark", d.darkness),
                    sp.getInt("mode", d.mode),
                    sp.getInt("bstr", d.blurOnlyStrength).coerceIn(0, 40)
                )
            } catch (t: Throwable) { d }
        }
    }
}

object LiquidGlass {

    const val AGSL = """
uniform shader content;
uniform float4 rect;
uniform float  radius;
uniform float  band;
uniform float  amount;
uniform float  thick;
uniform float  bright;
uniform float  fringe;
uniform float  tint;
uniform float  mag;
uniform float  sat;
uniform float  tone;
uniform float  pw;
uniform float  soft;

half4 main(float2 p) {
  float2 h = (rect.zw - rect.xy) * 0.5;
  float2 c = p - rect.xy - h;
  float2 q = abs(c) - h + radius;
  float2 m = max(q, float2(0.0));
  float d = pow(pow(m.x, pw) + pow(m.y, pw), 1.0 / pw) + min(max(q.x, q.y), 0.0) - radius;
  float2 n = (q.x > 0.0 && q.y > 0.0) ? normalize(q) * sign(c)
           : (q.x > q.y ? float2(sign(c.x), 0.0) : float2(0.0, sign(c.y)));
  float t = clamp(1.0 + d / band, 0.0, 1.0);
  float bend = 1.0 - sqrt(max(1.0 - t * t, 0.0));
  float2 s  = p - n * bend * amount - c * mag;
  float2 ca = n * bend * amount * fringe;
  half3 col = half3(content.eval(s - ca).r, content.eval(s).g, content.eval(s + ca).b);
  half l = dot(col, half3(0.213, 0.715, 0.072));
  col = mix(half3(l), col, sat);
  float facing = abs(dot(n, float2(-0.6, -0.8)));
  float rim  = (1.0 - smoothstep(0.0, max(thick, 0.001), -d)) * step(0.01, thick);
  float glow = 1.0 - smoothstep(0.0, band * 0.55, -d);
  col += half3((rim * (0.10 + 0.8 * facing * facing * facing) + glow * glow * facing * 0.14) * bright);
  col = mix(col * 0.96 + half3(0.035), half3(tone), tint);
  float a = mix(1.0, clamp(0.5 - d, 0.0, 1.0), soft);
  return half4(clamp(col, 0.0, 1.0) * a, a);
}
"""

    private var backdrop: Bitmap? = null
    private var triedSystemWallpaper = false
    private val blurCache = HashMap<Int, Bitmap>()
    internal val live = WeakHashMap<Drawable, WeakReference<View>>()

    fun setBackdrop(context: Context, source: Bitmap) {
        val dm = context.resources.displayMetrics
        val w = max(1, dm.widthPixels / 3)
        val h = max(1, dm.heightPixels / 3)
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val s = max(w / source.width.toFloat(), h / source.height.toFloat())
        val m = Matrix().apply {
            setScale(s, s)
            postTranslate((w - source.width * s) / 2f, (h - source.height * s) / 2f)
        }
        Canvas(out).drawBitmap(source, m, Paint(Paint.FILTER_BITMAP_FLAG))
        backdrop = out
        blurCache.clear()
        refresh()
    }

    fun useSystemWallpaper(context: Context): Boolean {
        triedSystemWallpaper = true
        return try {
            val d = WallpaperManager.getInstance(context).drawable ?: return false
            val bw = max(1, d.intrinsicWidth); val bh = max(1, d.intrinsicHeight)
            val bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
            d.setBounds(0, 0, bw, bh); d.draw(Canvas(bmp))
            setBackdrop(context, bmp)
            true
        } catch (t: Throwable) { false }
    }

    internal fun backdropOrNull(context: Context): Bitmap? {
        if (backdrop == null && !triedSystemWallpaper) useSystemWallpaper(context)
        return backdrop
    }

    internal fun blurred(radius: Int): Bitmap? {
        val src = backdrop ?: return null
        if (radius <= 0) return src
        blurCache[radius]?.let { return it }
        val w = src.width; val h = src.height
        val a = IntArray(w * h); val b = IntArray(w * h)
        src.getPixels(a, 0, w, 0, 0, w, h)
        repeat(2) {
            pass(a, b, w, h, radius)
            pass(b, a, h, w, radius)
        }
        val out = Bitmap.createBitmap(a, w, h, Bitmap.Config.ARGB_8888)
        if (blurCache.size > 8) blurCache.clear()
        blurCache[radius] = out
        return out
    }

    private fun pass(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int) {
        val k = r * 2 + 1
        for (y in 0 until h) {
            var sr = 0; var sg = 0; var sb = 0
            for (x in -r..r) {
                val p = src[y * w + x.coerceIn(0, w - 1)]
                sr += (p shr 16) and 255; sg += (p shr 8) and 255; sb += p and 255
            }
            for (x in 0 until w) {
                dst[x * h + y] = (0xFF shl 24) or ((sr / k) shl 16) or ((sg / k) shl 8) or (sb / k)
                val add = src[y * w + min(w - 1, x + r + 1)]
                val rem = src[y * w + max(0, x - r)]
                sr += ((add shr 16) and 255) - ((rem shr 16) and 255)
                sg += ((add shr 8) and 255) - ((rem shr 8) and 255)
                sb += (add and 255) - (rem and 255)
            }
        }
    }

    fun refresh() {
        for ((d, ref) in live) { ref.get()?.let { d.invalidateSelf(); it.invalidate() } }
    }

    internal fun isNight(context: Context) =
        (context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
}

internal data class GlassParams(
    val radius: Float, val band: Float, val amount: Float, val thick: Float, val bright: Float,
    val fringe: Float, val tint: Float, val mag: Float, val sat: Float, val tone: Float,
    val pw: Float, val blurRadius: Int, val rimWidth: Float, val rimAlpha: Float
) {
    companion object {
        fun of(
            style: GlassStyle,
            w: Float,
            h: Float,
            d: Float,
            night: Boolean,
            c: GlassConfig,
            customRadiusPx: Float = -1f
        ): GlassParams {
            val chip = style == GlassStyle.CHIP
            val search = style == GlassStyle.SEARCH
            val folder = style == GlassStyle.CIRCLE || style == GlassStyle.SQUIRCLE
            val small = chip || search
            val mn = min(w, h)
            val wide = w > 2.2f * h
            val pill = h < 72f * d && wide

            val radius = if (customRadiusPx >= 0f) {
                min(customRadiusPx, mn / 2f)
            } else {
                when {
                    chip -> 0.27f * mn
                    search -> h / 2f
                    style == GlassStyle.CIRCLE -> mn / 2f
                    folder -> 0.28f * mn
                    pill -> h / 2f
                    wide -> 0.42f * h
                    else -> min(36f * d, mn / 2f)
                }
            }
            val band = if (chip) min(18f * d, 0.22f * mn) else min(22f * d, 0.3f * mn)
            val rim = d * (c.rimThickness / 10f)
            val tint = when {
                chip -> 0.12f
                search -> if (night) 0.2f else 0.12f
                else -> if (night) c.darkness / 100f else 0.06f
            }
            return GlassParams(
                radius = radius,
                band = band,
                amount = band * (if (small) 1.0f else 1.6f) * (c.refraction / 100f),
                thick = if (folder) 0f else if (small) 0.75f * rim else rim,
                bright = c.rimBrightness / 100f,
                fringe = if (small) 0f else 0.07f,
                tint = tint,
                mag = if (small) 0f else 0.04f,
                sat = if (chip) 1.4f else 1.25f,
                tone = if (chip) 1f else if (night) 0.07f else 1f,
                pw = if (chip) 2.8f else 2.0f,
                blurRadius = if (small) c.blurLibrary else c.blurDock,
                rimWidth = rim,
                rimAlpha = c.rimBrightness / 100f
            )
        }
    }
}

@RequiresApi(33)
private class AgslRenderer {
    val shader = RuntimeShader(LiquidGlass.AGSL)
    fun configure(content: BitmapShader, r: RectF, p: GlassParams) {
        content.filterMode = BitmapShader.FILTER_MODE_LINEAR
        shader.setInputShader("content", content)
        shader.setFloatUniform("rect", r.left, r.top, r.right, r.bottom)
        shader.setFloatUniform("radius", p.radius)
        shader.setFloatUniform("band", p.band)
        shader.setFloatUniform("amount", p.amount)
        shader.setFloatUniform("thick", p.thick)
        shader.setFloatUniform("bright", p.bright)
        shader.setFloatUniform("fringe", p.fringe)
        shader.setFloatUniform("tint", p.tint)
        shader.setFloatUniform("mag", p.mag)
        shader.setFloatUniform("sat", p.sat)
        shader.setFloatUniform("tone", p.tone)
        shader.setFloatUniform("pw", p.pw)
        shader.setFloatUniform("soft", 1f)
    }
}

class GlassDrawable(
    host: View,
    var style: GlassStyle = GlassStyle.PANEL,
    var customRadiusPx: Float = -1f
) : Drawable() {

    private val hostRef = WeakReference(host)
    private var agsl: Any? = null
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private var lastX = Int.MIN_VALUE; private var lastY = Int.MIN_VALUE

    init { follow(host) }

    private fun follow(view: View) {
        val vto = view.viewTreeObserver
        val me = WeakReference(this)
        vto.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                val v = hostRef.get(); val d = me.get()
                if (v == null || d == null) {
                    if (vto.isAlive) vto.removeOnPreDrawListener(this)
                    return true
                }
                if (v.isShown) {
                    val loc = IntArray(2); v.getLocationOnScreen(loc)
                    if (loc[0] != d.lastX || loc[1] != d.lastY) {
                        d.lastX = loc[0]; d.lastY = loc[1]
                        d.invalidateSelf(); v.invalidate()
                    }
                }
                return true
            }
        })
    }

    override fun draw(canvas: Canvas) {
        val view = hostRef.get() ?: return
        val b = bounds
        if (b.isEmpty) return
        val root = view.rootView
        val rw = root.width; val rh = root.height
        if (rw < 8 || rh < 8) return
        val ctx = view.context
        if (LiquidGlass.backdropOrNull(ctx) == null) return
        LiquidGlass.live[this] = WeakReference(view)

        val cfg = GlassConfig.load(ctx)
        val d = ctx.resources.displayMetrics.density
        val night = LiquidGlass.isNight(ctx)
        val rect = RectF(b)
        val p = GlassParams.of(style, rect.width(), rect.height(), d, night, cfg, customRadiusPx)
        val blurOnly = cfg.mode == 1
        val bmp = LiquidGlass.blurred(if (blurOnly) cfg.blurOnlyStrength else p.blurRadius) ?: return

        val loc = IntArray(2); view.getLocationOnScreen(loc)
        val s = max(rw / bmp.width.toFloat(), rh / bmp.height.toFloat())
        val m = Matrix().apply {
            setScale(s, s)
            postTranslate((rw - bmp.width * s) / 2f - loc[0], (rh - bmp.height * s) / 2f - loc[1])
        }
        val content = BitmapShader(bmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(m) }
        paint.reset(); paint.isAntiAlias = true; paint.isFilterBitmap = true

        if (!blurOnly && Build.VERSION.SDK_INT >= 33 && canvas.isHardwareAccelerated) {
            try {
                val r = (agsl as? AgslRenderer) ?: AgslRenderer().also { agsl = it }
                r.configure(content, rect, p)
                paint.shader = r.shader
                canvas.drawRect(rect, paint)
                if (style == GlassStyle.CIRCLE || style == GlassStyle.SQUIRCLE) {
                    drawRim(canvas, rect, p.radius, p.rimWidth * 0.75f, p.rimAlpha)
                }
                return
            } catch (t: Throwable) { }
        }

        paint.shader = content
        if (blurOnly) paint.colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(1.2f) })
        canvas.drawRoundRect(rect, p.radius, p.radius, paint)
        val tintAlpha = if (blurOnly) min(1f, p.tint * 2f - p.tint * p.tint) else p.tint
        val ov = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = (((255f * tintAlpha).toInt()) shl 24) or (if (p.tone > 0.5f) 0xFFFFFF else 0x121212)
        }
        canvas.drawRoundRect(rect, p.radius, p.radius, ov)
        if (style != GlassStyle.CIRCLE && style != GlassStyle.SQUIRCLE && p.rimWidth > 0f) {
            drawRim(canvas, rect, p.radius, p.rimWidth * 0.65f, p.rimAlpha)
        }
    }

    private fun drawRim(canvas: Canvas, r: RectF, radius: Float, width: Float, bright: Float) {
        if (width <= 0f) return
        fun white(a: Int) = (min(255, (a * bright).toInt()) shl 24) or 0xFFFFFF
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = width
            shader = LinearGradient(
                r.left, r.top, r.right, r.bottom,
                intArrayOf(white(176), white(28), white(28), white(136)),
                floatArrayOf(0f, 0.35f, 0.65f, 1f), Shader.TileMode.CLAMP
            )
        }
        val rr = RectF(r).apply { inset(width / 2f, width / 2f) }
        canvas.drawRoundRect(rr, radius, radius, stroke)
    }

    override fun getOpacity() = PixelFormat.TRANSLUCENT
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(cf: ColorFilter?) {}
}

fun View.liquidGlass(style: GlassStyle = GlassStyle.PANEL, customRadiusPx: Float = -1f) {
    background = GlassDrawable(this, style, customRadiusPx)
}
