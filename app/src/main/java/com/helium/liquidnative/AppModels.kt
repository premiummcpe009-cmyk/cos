package com.helium.liquidnative

import android.content.Context
import android.content.Intent
import android.graphics.*
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.util.LruCache
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.min

data class AppInfo(
    val label: String,
    val packageName: String,
    val activityName: String
)

data class HomeItem(
    val type: String, // "app" or "folder"
    val pkg: String = "",
    val folderId: String = "",
    var folderName: String = "Folder",
    val folderApps: MutableList<String> = mutableListOf()
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("type", type)
        if (type == "app") {
            put("pkg", pkg)
        } else {
            put("id", folderId)
            put("name", folderName)
            put("apps", JSONArray(folderApps))
        }
    }

    companion object {
        fun fromJson(o: JSONObject): HomeItem? {
            val t = o.optString("type")
            return if (t == "app") {
                val p = o.optString("pkg")
                if (p.isBlank()) null else HomeItem(type = "app", pkg = p)
            } else if (t == "folder") {
                val arr = o.optJSONArray("apps") ?: return null
                val list = mutableListOf<String>()
                for (i in 0 until arr.length()) {
                    val p = arr.optString(i)
                    if (p.isNotBlank()) list.add(p)
                }
                if (list.isEmpty()) null else HomeItem(
                    type = "folder",
                    folderId = o.optString("id", "f_${System.currentTimeMillis()}"),
                    folderName = o.optString("name", "Folder"),
                    folderApps = list
                )
            } else null
        }
    }
}

data class LauncherConfig(
    val gridCols: Int = 4,
    val gridRows: Int = 6,
    val dockCount: Int = 4,
    val iconShapePercent: Int = 60,
    val iconSizeDp: Int = 58,
    val showLabels: Boolean = true,
    val searchLabel: String = "Search",
    val dotsIdleMs: Long = 1500L,
    val preferredDockApps: List<String> = listOf("phone", "message", "browser", "camera"),
    val preferredPage1Apps: List<String> = listOf("whatsapp", "instagram", "telegram", "spotify", "gallery", "file", "clock", "settings")
) {
    companion object {
        fun load(ctx: Context): LauncherConfig {
            return try {
                val raw = ctx.assets.open("config.json").bufferedReader().use { it.readText() }
                val o = JSONObject(raw)
                fun listOfStrings(key: String, def: List<String>): List<String> {
                    val a = o.optJSONArray(key) ?: return def
                    return (0 until a.length()).mapNotNull { a.optString(it).takeIf { s -> s.isNotBlank() } }
                }
                LauncherConfig(
                    gridCols = o.optInt("gridCols", 4).coerceIn(3, 6),
                    gridRows = o.optInt("gridRows", 6).coerceIn(4, 8),
                    dockCount = o.optInt("dockCount", 4).coerceIn(2, 5),
                    iconShapePercent = o.optInt("iconShapePercent", 60).coerceIn(0, 100),
                    iconSizeDp = o.optInt("iconSizeDp", 58).coerceIn(40, 76),
                    showLabels = o.optBoolean("showLabels", true),
                    searchLabel = o.optString("searchLabel", "Search"),
                    dotsIdleMs = o.optLong("dotsIdleMs", 1500L).coerceIn(600L, 4000L),
                    preferredDockApps = listOfStrings("preferredDockApps", listOf("phone", "message", "browser", "camera")),
                    preferredPage1Apps = listOfStrings("preferredHomePage1Apps", listOf("whatsapp", "instagram", "telegram", "spotify", "gallery", "file", "clock", "settings"))
                )
            } catch (_: Throwable) {
                LauncherConfig()
            }
        }
    }
}

class IconPackManager(private val ctx: Context) {
    private val byPackage = HashMap<String, String>()
    private val byKeyword = LinkedHashMap<String, String>()
    private val cache = LruCache<String, Bitmap>(160)

    init {
        try {
            val raw = ctx.assets.open("icons/icon_map.json").bufferedReader().use { it.readText() }
            val o = JSONObject(raw)
            o.optJSONObject("byPackage")?.let { bp ->
                bp.keys().forEach { k -> byPackage[k.lowercase()] = bp.optString(k) }
            }
            o.optJSONObject("byKeyword")?.let { bk ->
                bk.keys().forEach { k -> byKeyword[k.lowercase()] = bk.optString(k) }
            }
        } catch (_: Throwable) { }
    }

    fun getIconBitmap(app: AppInfo, sizePx: Int, shapePercent: Int): Bitmap {
        val key = "${app.packageName}_${sizePx}_$shapePercent"
        cache.get(key)?.let { return it }

        val rawBmp = loadFromPack(app) ?: loadSystemIcon(app.packageName, sizePx)
        val rounded = roundBitmap(rawBmp, sizePx, shapePercent)
        cache.put(key, rounded)
        return rounded
    }

    fun clearCache() {
        cache.evictAll()
    }

    private fun loadFromPack(app: AppInfo): Bitmap? {
        val pkg = app.packageName.lowercase()
        val label = app.label.lowercase()
        val fileName = byPackage[pkg] ?: run {
            var hit: String? = null
            for ((kw, fn) in byKeyword) {
                if (label.contains(kw) || pkg.contains(kw)) {
                    hit = fn
                    break
                }
            }
            hit
        } ?: return null

        return try {
            ctx.assets.open("icons/$fileName").use { BitmapFactory.decodeStream(it) }
        } catch (_: Throwable) {
            null
        }
    }

    private fun loadSystemIcon(pkg: String, sizePx: Int): Bitmap {
        return try {
            val d = ctx.packageManager.getApplicationIcon(pkg)
            drawableToBitmap(d, sizePx)
        } catch (_: Throwable) {
            Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888).apply {
                Canvas(this).drawColor(Color.parseColor("#33FFFFFF"))
            }
        }
    }

    private fun drawableToBitmap(d: Drawable, size: Int): Bitmap {
        if (d is BitmapDrawable && d.bitmap != null) {
            return Bitmap.createScaledBitmap(d.bitmap, size, size, true)
        }
        val b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        d.setBounds(0, 0, c.width, c.height)
        d.draw(c)
        return b
    }

    private fun roundBitmap(src: Bitmap, size: Int, shapePercent: Int): Bitmap {
        val scaled = if (src.width == size && src.height == size) src
        else Bitmap.createScaledBitmap(src, size, size, true)

        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val rect = RectF(0f, 0f, size.toFloat(), size.toFloat())
        // 60% shape -> 0.30 * size (since 0.50 * size is full circle)
        val r = min(size / 2f, size * (shapePercent / 100f) * 0.5f)
        canvas.drawRoundRect(rect, r, r, paint)
        paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
        canvas.drawBitmap(scaled, 0f, 0f, paint)
        return out
    }
}

object AppRepository {
    fun loadInstalledApps(ctx: Context): List<AppInfo> {
        val pm = ctx.packageManager
        val intent = Intent(Intent.ACTION_MAIN, null).addCategory(Intent.CATEGORY_LAUNCHER)
        val list = pm.queryIntentActivities(intent, 0)
        val selfPkg = ctx.packageName
        val seen = HashSet<String>()
        val result = ArrayList<AppInfo>()

        for (ri in list) {
            val pkg = ri.activityInfo.packageName ?: continue
            if (pkg == selfPkg || !seen.add(pkg)) continue
            val label = try { ri.loadLabel(pm).toString() } catch (_: Throwable) { pkg }
            result.add(AppInfo(label, pkg, ri.activityInfo.name ?: ""))
        }
        result.sortBy { it.label.lowercase() }
        return result
    }
}

class LauncherLayout(
    val dock: MutableList<HomeItem?>,
    val pages: MutableList<MutableList<HomeItem?>>
) {
    fun save(ctx: Context) {
        val root = JSONObject()
        val dArr = JSONArray()
        dock.forEach { dArr.put(it?.toJson() ?: JSONObject.NULL) }
        val pArr = JSONArray()
        pages.forEach { pg ->
            val a = JSONArray()
            pg.forEach { a.put(it?.toJson() ?: JSONObject.NULL) }
            pArr.put(a)
        }
        root.put("dock", dArr)
        root.put("pages", pArr)
        ctx.getSharedPreferences("liquidnative_prefs", Context.MODE_PRIVATE)
            .edit().putString("layout_v1", root.toString()).apply()
    }

    companion object {
        fun loadOrCreate(ctx: Context, cfg: LauncherConfig, apps: List<AppInfo>): LauncherLayout {
            val byPkg = apps.associateBy { it.packageName }
            val raw = ctx.getSharedPreferences("liquidnative_prefs", Context.MODE_PRIVATE)
                .getString("layout_v1", null)
            if (!raw.isNullOrBlank()) {
                try {
                    val o = JSONObject(raw)
                    val dArr = o.optJSONArray("dock")
                    val pArr = o.optJSONArray("pages")
                    if (dArr != null && pArr != null && pArr.length() > 0) {
                        val filter: (HomeItem?) -> HomeItem? = { item ->
                            when {
                                item == null -> null
                                item.type == "app" -> if (byPkg.containsKey(item.pkg)) item else null
                                item.type == "folder" -> {
                                    val valid = item.folderApps.filter { byPkg.containsKey(it) }.toMutableList()
                                    when {
                                        valid.isEmpty() -> null
                                        valid.size == 1 -> HomeItem(type = "app", pkg = valid[0])
                                        else -> HomeItem("folder", folderId = item.folderId, folderName = item.folderName, folderApps = valid)
                                    }
                                }
                                else -> null
                            }
                        }
                        val dock = MutableList(cfg.dockCount) { idx ->
                            val jo = dArr.optJSONObject(idx)
                            filter(jo?.let { HomeItem.fromJson(it) })
                        }
                        val cap = cfg.gridCols * cfg.gridRows
                        val pages = MutableList(pArr.length()) { pIdx ->
                            val arr = pArr.getJSONArray(pIdx)
                            MutableList(cap) { sIdx ->
                                val jo = arr.optJSONObject(sIdx)
                                filter(jo?.let { HomeItem.fromJson(it) })
                            }
                        }
                        return LauncherLayout(dock, pages)
                    }
                } catch (_: Throwable) { }
            }
            return createDefault(cfg, apps).also { it.save(ctx) }
        }

        fun createDefault(cfg: LauncherConfig, apps: List<AppInfo>): LauncherLayout {
            val used = HashSet<String>()
            fun pick(tokens: List<String>, count: Int): List<AppInfo> {
                val out = ArrayList<AppInfo>()
                for (tok in tokens) {
                    if (out.size >= count) break
                    val t = tok.lowercase()
                    val hit = apps.firstOrNull {
                        !used.contains(it.packageName) &&
                            (it.packageName.lowercase().contains(t) || it.label.lowercase().contains(t))
                    }
                    if (hit != null) {
                        used.add(hit.packageName)
                        out.add(hit)
                    }
                }
                for (a in apps) {
                    if (out.size >= count) break
                    if (used.add(a.packageName)) out.add(a)
                }
                return out
            }

            val dockApps = pick(cfg.preferredDockApps, cfg.dockCount)
            val dock = MutableList<HomeItem?>(cfg.dockCount) { i ->
                dockApps.getOrNull(i)?.let { HomeItem(type = "app", pkg = it.packageName) }
            }

            val cap = cfg.gridCols * cfg.gridRows
            val p1Apps = pick(cfg.preferredPage1Apps, 8)
            val page0 = MutableList<HomeItem?>(cap) { null }
            val startIdx = (cap - 8).coerceAtLeast(12)
            p1Apps.forEachIndexed { idx, a ->
                if (startIdx + idx < cap) page0[startIdx + idx] = HomeItem(type = "app", pkg = a.packageName)
            }

            val pages = mutableListOf(page0)
            val rest = apps.filter { !used.contains(it.packageName) }
            var i = 0
            while (i < rest.size) {
                val pg = MutableList<HomeItem?>(cap) { null }
                for (s in 0 until cap) {
                    if (i + s < rest.size) pg[s] = HomeItem(type = "app", pkg = rest[i + s].packageName)
                }
                pages.add(pg)
                i += cap
            }
            return LauncherLayout(dock, pages)
        }
    }
}
