package com.helium.liquidnative

import android.app.AlertDialog
import android.app.WallpaperManager
import android.content.Intent
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.text.TextUtils
import android.view.*
import android.view.animation.DecelerateInterpolator
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import com.helium.liquidnative.glass.GlassSettingsDialog
import com.helium.liquidnative.glass.GlassStyle
import com.helium.liquidnative.glass.LiquidGlass
import com.helium.liquidnative.glass.UnlockAnimation
import com.helium.liquidnative.glass.liquidGlass
import kotlin.math.abs

class MainActivity : AppCompatActivity() {

    private lateinit var rootFrame: FrameLayout
    private lateinit var wallpaperView: ImageView
    private lateinit var pager: ViewPager2
    private lateinit var pagerAdapter: HomePagerAdapter
    private lateinit var searchOrDotsSlot: FrameLayout
    private lateinit var searchPill: LinearLayout
    private lateinit var dotsBar: LinearLayout
    private lateinit var dockContainer: LinearLayout
    private lateinit var dockIconsRow: LinearLayout
    private lateinit var drawerOverlay: DrawerOverlay
    private lateinit var dragGhost: ImageView

    private lateinit var config: LauncherConfig
    private lateinit var iconManager: IconPackManager
    private lateinit var allApps: List<AppInfo>
    private lateinit var appByPkg: Map<String, AppInfo>
    private lateinit var layout: LauncherLayout

    private val handler = Handler(Looper.getMainLooper())
    private var dotsHideRunnable: Runnable? = null
    private var clockTickRunnable: Runnable? = null
    private var clockViewRef: GlassClockView? = null
    private var statusBarTopPx = 0
    private var navBarBottomPx = 0

    // Native Drag & Drop State
    private var draggingItem: HomeItem? = null
    private var dragFromDock = false
    private var dragFromPage = -1
    private var dragFromSlot = -1
    private var dragEdgeSwitchAt = 0L

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun dpF(v: Float) = v * resources.displayMetrics.density

    private val prefs by lazy { getSharedPreferences("liquidnative_prefs", MODE_PRIVATE) }
    private var iconShapePercent: Int
        get() = prefs.getInt("icon_shape", config.iconShapePercent)
        set(v) { prefs.edit().putInt("icon_shape", v).apply() }
    private var showLabels: Boolean
        get() = prefs.getBoolean("show_labels", config.showLabels)
        set(v) { prefs.edit().putBoolean("show_labels", v).apply() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }

        config = LauncherConfig.load(this)
        iconManager = IconPackManager(this)
        allApps = AppRepository.loadInstalledApps(this)
        appByPkg = allApps.associateBy { it.packageName }
        layout = LauncherLayout.loadOrCreate(this, config, allApps)

        buildUi()
        loadBackdrop()
        startClockTicker()
    }

    private fun buildUi() {
        rootFrame = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#08080D"))
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        // Layer 1: Native Wallpaper ImageView
        wallpaperView = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        rootFrame.addView(wallpaperView)

        // Layer 2: Main vertical column (ViewPager2 + Shared Search/Dots slot + Liquid Glass Dock)
        val homeColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        pagerAdapter = HomePagerAdapter()
        pager = ViewPager2(this).apply {
            adapter = pagerAdapter
            offscreenPageLimit = 2
            overScrollMode = View.OVER_SCROLL_ALWAYS
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
            registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
                override fun onPageScrollStateChanged(state: Int) {
                    if (state == ViewPager2.SCROLL_STATE_DRAGGING || state == ViewPager2.SCROLL_STATE_SETTLING) {
                        showDotsTemporarily()
                    }
                }
                override fun onPageSelected(position: Int) {
                    updateDots(position)
                    showDotsTemporarily()
                }
            })
        }
        homeColumn.addView(pager)

        // Shared Single Slot: Search Pill <-> Page Indicator Dots
        searchOrDotsSlot = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(44)).apply {
                bottomMargin = dp(4)
            }
        }

        searchPill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(18), 0, dp(18), 0)
            liquidGlass(GlassStyle.SEARCH)
            layoutParams = FrameLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(32), Gravity.CENTER)
            setOnClickListener { drawerOverlay.open(focusSearch = true) }
        }
        searchPill.addView(TextView(this).apply {
            text = "⌕  ${config.searchLabel}"
            textSize = 13f
            setTextColor(Color.argb(242, 255, 255, 255))
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        })
        searchOrDotsSlot.addView(searchPill)

        dotsBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            alpha = 0f
            scaleX = 0.85f
            scaleY = 0.85f
            layoutParams = FrameLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(28), Gravity.CENTER)
        }
        searchOrDotsSlot.addView(dotsBar)
        homeColumn.addView(searchOrDotsSlot)

        // Liquid Glass 4-Icon Dock
        dockContainer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(12), dp(10), dp(12))
            liquidGlass(GlassStyle.PANEL)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                leftMargin = dp(14)
                rightMargin = dp(14)
                bottomMargin = dp(12)
            }
        }
        dockIconsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        dockContainer.addView(dockIconsRow)
        homeColumn.addView(dockContainer)
        rootFrame.addView(homeColumn)

        // Layer 3: Floating Drag Ghost
        dragGhost = ImageView(this).apply {
            visibility = View.GONE
            elevation = dpF(16f)
            layoutParams = FrameLayout.LayoutParams(dp(64), dp(64))
        }
        rootFrame.addView(dragGhost)

        // Layer 4: Pure Native RecyclerView App Drawer
        drawerOverlay = DrawerOverlay(
            context = this,
            iconManager = iconManager,
            onLaunch = { app -> launchApp(app.packageName) },
            onOpenSettings = { showLauncherSettingsDialog() },
            onWebSearch = { q ->
                try {
                    val uri = Uri.parse("https://www.google.com/search?q=" + Uri.encode(q))
                    startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (_: Throwable) {}
            }
        )
        rootFrame.addView(drawerOverlay)

        setContentView(rootFrame)

        // Apply Edge-to-Edge Window Insets cleanly
        ViewCompat.setOnApplyWindowInsetsListener(rootFrame) { _, insets ->
            val sys = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            statusBarTopPx = sys.top
            navBarBottomPx = sys.bottom
            homeColumn.setPadding(0, statusBarTopPx, 0, navBarBottomPx)
            drawerOverlay.setSystemInsets(statusBarTopPx, navBarBottomPx)
            insets
        }

        // Pull-up gesture on homescreen opens native App Drawer smoothly
        setupHomeVerticalGesture()

        rebuildDock()
        rebuildDots()
        drawerOverlay.setData(allApps, iconShapePercent, config.iconSizeDp)

        // Smooth unlock bloom animation on first frame
        rootFrame.postDelayed({
            val targets = ArrayList<View>()
            for (i in 0 until dockIconsRow.childCount) targets.add(dockIconsRow.getChildAt(i))
            UnlockAnimation.play(rootFrame, targets)
        }, 120)
    }

    private fun setupHomeVerticalGesture() {
        val detector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
                if (drawerOverlay.isOpen || draggingItem != null || e1 == null) return false
                val dy = e2.y - e1.y
                val dx = e2.x - e1.x
                if (dy < -dp(70) && abs(dy) > abs(dx) * 1.4f && velocityY < -350) {
                    drawerOverlay.open(false)
                    return true
                }
                return false
            }

            override fun onLongPress(e: MotionEvent) {
                if (!drawerOverlay.isOpen && draggingItem == null) {
                    vibrate(24)
                    showLauncherSettingsDialog()
                }
            }
        })
        // Attach gentle listener to search slot / dock empty space? We also wire swipe-up on each page grid
        dockContainer.setOnTouchListener { _, ev ->
            if (draggingItem == null) detector.onTouchEvent(ev)
            false
        }
    }

    private fun showDotsTemporarily() {
        searchPill.animate().alpha(0f).scaleX(0.84f).scaleY(0.84f).setDuration(180).start()
        searchPill.isClickable = false
        dotsBar.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(180).start()

        dotsHideRunnable?.let { handler.removeCallbacks(it) }
        dotsHideRunnable = Runnable {
            dotsBar.animate().alpha(0f).scaleX(0.84f).scaleY(0.84f).setDuration(220).start()
            searchPill.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(220).start()
            searchPill.isClickable = true
        }.also { handler.postDelayed(it, config.dotsIdleMs) }
    }

    private fun rebuildDots() {
        dotsBar.removeAllViews()
        for (i in 0 until layout.pages.size) {
            val dot = View(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(6), dp(6)).apply {
                    leftMargin = dp(3); rightMargin = dp(3)
                }
                background = GradientDrawable().apply {
                    cornerRadius = dp(6).toFloat()
                    setColor(Color.argb(110, 255, 255, 255))
                }
            }
            dotsBar.addView(dot)
        }
        updateDots(pager.currentItem)
    }

    private fun updateDots(selected: Int) {
        for (i in 0 until dotsBar.childCount) {
            val v = dotsBar.getChildAt(i)
            val active = i == selected
            v.layoutParams = (v.layoutParams as LinearLayout.LayoutParams).apply {
                width = if (active) dp(16) else dp(6)
            }
            (v.background as? GradientDrawable)?.setColor(
                if (active) Color.WHITE else Color.argb(110, 255, 255, 255)
            )
            v.requestLayout()
        }
    }

    private fun loadBackdrop() {
        val useSys = prefs.getBoolean("use_system_wallpaper", false)
        if (useSys) {
            try {
                val d = WallpaperManager.getInstance(this).drawable
                if (d != null) {
                    wallpaperView.setImageDrawable(d)
                    LiquidGlass.useSystemWallpaper(this)
                    return
                }
            } catch (_: Throwable) {}
        }
        try {
            assets.open("wallpaper.jpg").use { s ->
                val bmp = BitmapFactory.decodeStream(s)
                if (bmp != null) {
                    wallpaperView.setImageBitmap(bmp)
                    LiquidGlass.setBackdrop(this, bmp)
                }
            }
        } catch (_: Throwable) {}
    }

    private fun startClockTicker() {
        clockTickRunnable = object : Runnable {
            override fun run() {
                clockViewRef?.refreshTime()
                handler.postDelayed(this, 15_000)
            }
        }.also { handler.post(it) }
    }

    private fun rebuildDock() {
        dockIconsRow.removeAllViews()
        for (slot in 0 until config.dockCount) {
            val item = layout.dock.getOrNull(slot)
            val v = createSlotView(item, isDock = true, pageIdx = -1, slotIdx = slot)
            v.layoutParams = LinearLayout.LayoutParams(0, dp(config.iconSizeDp + 6), 1f)
            dockIconsRow.addView(v)
        }
    }

    private fun refreshAll() {
        rebuildDock()
        pagerAdapter.notifyDataSetChanged()
        rebuildDots()
        drawerOverlay.setData(allApps, iconShapePercent, config.iconSizeDp)
        LiquidGlass.refresh()
    }

    private fun createSlotView(item: HomeItem?, isDock: Boolean, pageIdx: Int, slotIdx: Int): View {
        val cell = FrameLayout(this).apply {
            tag = Triple(isDock, pageIdx, slotIdx)
        }

        if (item == null) {
            return cell
        }

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        val iconPx = dp(config.iconSizeDp)
        if (item.type == "folder") {
            val folderBox = FrameLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(iconPx, iconPx)
                liquidGlass(GlassStyle.SQUIRCLE, iconPx * (iconShapePercent / 100f) * 0.5f)
            }
            val grid = GridLayout(this).apply {
                columnCount = 2; rowCount = 2
                setPadding(dp(6), dp(6), dp(6), dp(6))
                layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
            }
            item.folderApps.take(4).forEach { pkg ->
                val a = appByPkg[pkg]
                val mini = ImageView(this).apply {
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    if (a != null) setImageBitmap(iconManager.getIconBitmap(a, dp(22), iconShapePercent))
                    layoutParams = GridLayout.LayoutParams().apply {
                        width = 0; height = 0
                        columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                        rowSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                        setMargins(dp(1), dp(1), dp(1), dp(1))
                    }
                }
                grid.addView(mini)
            }
            folderBox.addView(grid)
            col.addView(folderBox)

            if (!isDock && showLabels) {
                col.addView(makeLabel(item.folderName))
            }
        } else {
            val app = appByPkg[item.pkg] ?: return cell
            val img = ImageView(this).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                setImageBitmap(iconManager.getIconBitmap(app, iconPx, iconShapePercent))
                layoutParams = LinearLayout.LayoutParams(iconPx, iconPx)
            }
            col.addView(img)
            if (!isDock && showLabels) {
                col.addView(makeLabel(app.label))
            }
        }

        // Native Tap + Long-Press Drag & Drop
        col.setOnClickListener {
            if (draggingItem != null) return@setOnClickListener
            if (item.type == "folder") {
                openFolderDialog(item, isDock, pageIdx, slotIdx)
            } else {
                vibrate(12)
                launchApp(item.pkg)
            }
        }
        col.setOnLongClickListener {
            vibrate(24)
            beginNativeDrag(item, isDock, pageIdx, slotIdx, col)
            true
        }

        cell.addView(col)
        return cell
    }

    private fun makeLabel(text: String) = TextView(this).apply {
        this.text = text
        setTextColor(Color.WHITE)
        textSize = 11.5f
        gravity = Gravity.CENTER
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        setShadowLayer(6f, 0f, 1.5f, Color.argb(145, 0, 0, 0))
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(4)
        }
    }

    // ===== NATIVE DRAG & DROP + FOLDER MERGE =====
    private fun beginNativeDrag(item: HomeItem, fromDock: Boolean, fromPage: Int, fromSlot: Int, sourceView: View) {
        draggingItem = item
        dragFromDock = fromDock
        dragFromPage = fromPage
        dragFromSlot = fromSlot
        sourceView.alpha = 0.25f

        val iconPx = dp(config.iconSizeDp)
        if (item.type == "app") {
            appByPkg[item.pkg]?.let { dragGhost.setImageBitmap(iconManager.getIconBitmap(it, iconPx, iconShapePercent)) }
        } else {
            val first = item.folderApps.firstOrNull()?.let { appByPkg[it] }
            if (first != null) dragGhost.setImageBitmap(iconManager.getIconBitmap(first, iconPx, iconShapePercent))
        }

        val loc = IntArray(2)
        sourceView.getLocationOnScreen(loc)
        dragGhost.x = loc[0].toFloat() + (sourceView.width - dragGhost.width) / 2f
        dragGhost.y = loc[1].toFloat() + (sourceView.height - dragGhost.height) / 2f
        dragGhost.scaleX = 1.18f
        dragGhost.scaleY = 1.18f
        dragGhost.visibility = View.VISIBLE
        pager.isUserInputEnabled = false
        showDotsTemporarily()
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (draggingItem != null) {
            when (ev.actionMasked) {
                MotionEvent.ACTION_MOVE -> {
                    dragGhost.x = ev.rawX - dragGhost.width / 2f
                    dragGhost.y = ev.rawY - dragGhost.height / 2f

                    // Edge page switching while dragging
                    val now = System.currentTimeMillis()
                    if (now - dragEdgeSwitchAt > 650) {
                        if (ev.rawX < dp(32) && pager.currentItem > 0) {
                            pager.setCurrentItem(pager.currentItem - 1, true)
                            dragEdgeSwitchAt = now
                        } else if (ev.rawX > rootFrame.width - dp(32) && pager.currentItem < layout.pages.size - 1) {
                            pager.setCurrentItem(pager.currentItem + 1, true)
                            dragEdgeSwitchAt = now
                        }
                    }
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    finishNativeDrag(ev.rawX, ev.rawY)
                    return true
                }
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    private fun finishNativeDrag(rawX: Float, rawY: Float) {
        val item = draggingItem ?: return
        draggingItem = null
        dragGhost.visibility = View.GONE
        pager.isUserInputEnabled = true

        val target = findDropSlot(rawX, rawY)
        if (target != null) {
            val (tDock, tPage, tSlot) = target
            val srcList = if (dragFromDock) layout.dock else layout.pages.getOrNull(dragFromPage)
            val dstList = if (tDock) layout.dock else layout.pages.getOrNull(tPage)

            if (srcList != null && dstList != null && !(srcList === dstList && dragFromSlot == tSlot)) {
                val dstItem = dstList.getOrNull(tSlot)
                when {
                    dstItem == null -> {
                        dstList[tSlot] = item
                        srcList[dragFromSlot] = null
                    }
                    item.type == "app" && dstItem.type == "folder" -> {
                        if (!dstItem.folderApps.contains(item.pkg)) dstItem.folderApps.add(item.pkg)
                        srcList[dragFromSlot] = null
                    }
                    item.type == "app" && dstItem.type == "app" && !tDock -> {
                        dstList[tSlot] = HomeItem(
                            type = "folder",
                            folderId = "f_${System.currentTimeMillis()}",
                            folderName = "Folder",
                            folderApps = mutableListOf(dstItem.pkg, item.pkg)
                        )
                        srcList[dragFromSlot] = null
                    }
                    else -> {
                        dstList[tSlot] = item
                        srcList[dragFromSlot] = dstItem
                    }
                }
                layout.save(this)
            }
        }
        refreshAll()
    }

    private fun findDropSlot(rawX: Float, rawY: Float): Triple<Boolean, Int, Int>? {
        val loc = IntArray(2)
        // Check dock first
        for (i in 0 until dockIconsRow.childCount) {
            val v = dockIconsRow.getChildAt(i)
            v.getLocationOnScreen(loc)
            if (rawX >= loc[0] && rawX <= loc[0] + v.width && rawY >= loc[1] && rawY <= loc[1] + v.height) {
                return Triple(true, -1, i)
            }
        }
        // Check current ViewPager2 page
        val rv = pager.getChildAt(0) as? RecyclerView ?: return null
        val vh = rv.findViewHolderForAdapterPosition(pager.currentItem) ?: return null
        val grid = vh.itemView.findViewById<GridLayout>(R.id.page_grid_placeholder) ?: return null
        for (i in 0 until grid.childCount) {
            val v = grid.getChildAt(i)
            val tag = v.tag as? Triple<*, *, *> ?: continue
            v.getLocationOnScreen(loc)
            if (rawX >= loc[0] && rawX <= loc[0] + v.width && rawY >= loc[1] && rawY <= loc[1] + v.height) {
                return Triple(tag.first as Boolean, tag.second as Int, tag.third as Int)
            }
        }
        return null
    }

    private fun openFolderDialog(folder: HomeItem, isDock: Boolean, pageIdx: Int, slotIdx: Int) {
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(12))
        }
        val nameEdit = EditText(this).apply {
            setText(folder.folderName)
            setTextColor(Color.WHITE)
            textSize = 18f
            background = null
        }
        wrap.addView(nameEdit)

        val grid = GridLayout(this).apply {
            columnCount = 3
            setPadding(0, dp(12), 0, dp(8))
        }
        lateinit var dlg: AlertDialog
        folder.folderApps.forEachIndexed { idx, pkg ->
            val a = appByPkg[pkg] ?: return@forEachIndexed
            val cell = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(8), dp(10), dp(8), dp(10))
                setOnClickListener {
                    dlg.dismiss()
                    launchApp(pkg)
                }
                setOnLongClickListener {
                    // Remove app from folder back to homescreen
                    folder.folderApps.removeAt(idx)
                    val targetPage = if (pageIdx >= 0) pageIdx else 0
                    val pg = layout.pages[targetPage]
                    var emptyIdx = -1
                    val startSlot = if (targetPage == 0) 12 else 0
                    for (s in startSlot until pg.size) {
                        if (pg[s] == null) { emptyIdx = s; break }
                    }
                    if (emptyIdx >= 0) pg[emptyIdx] = HomeItem("app", pkg = pkg)
                    if (folder.folderApps.size <= 1) {
                        val owner = if (isDock) layout.dock else layout.pages[pageIdx]
                        owner[slotIdx] = folder.folderApps.firstOrNull()?.let { HomeItem("app", pkg = it) }
                    }
                    layout.save(this@MainActivity)
                    dlg.dismiss()
                    refreshAll()
                    true
                }
            }
            val img = ImageView(this).apply {
                setImageBitmap(iconManager.getIconBitmap(a, dp(52), iconShapePercent))
                layoutParams = LinearLayout.LayoutParams(dp(52), dp(52))
            }
            cell.addView(img)
            cell.addView(makeLabel(a.label))
            grid.addView(cell)
        }
        wrap.addView(grid)
        wrap.addView(TextView(this).apply {
            text = "Tekan tahan ikon untuk keluarkan dari folder"
            textSize = 11f
            setTextColor(Color.argb(170, 255, 255, 255))
            gravity = Gravity.CENTER
        })

        dlg = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setView(wrap)
            .setPositiveButton("Tutup") { _, _ ->
                folder.folderName = nameEdit.text.toString().trim().ifEmpty { "Folder" }
                layout.save(this)
                refreshAll()
            }
            .create()
        dlg.show()
        dlg.window?.setBackgroundDrawable(GradientDrawable().apply {
            setColor(Color.argb(215, 22, 24, 34))
            cornerRadius = dp(26).toFloat()
        })
    }

    private fun showLauncherSettingsDialog() {
        val options = arrayOf(
            "Slider Efek Liquid Glass (AGSL)",
            "Label Ikon: ${if (showLabels) "Aktif" else "Mati"}",
            "Shape Ikon: $iconShapePercent%",
            "Ganti Sumber Wallpaper (${if (prefs.getBoolean("use_system_wallpaper", false)) "Wallpaper HP" else "Aset Bawaan"})",
            "Pengaturan Android",
            "Reset Susunan & Folder"
        )
        AlertDialog.Builder(this)
            .setTitle("LiquidOS Native")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> GlassSettingsDialog.show(this) { LiquidGlass.refresh() }
                    1 -> { showLabels = !showLabels; refreshAll() }
                    2 -> {
                        val presets = listOf(60, 75, 100, 40, 20)
                        val next = presets[(presets.indexOf(iconShapePercent) + 1) % presets.size]
                        iconShapePercent = next
                        iconManager.clearCache()
                        refreshAll()
                    }
                    3 -> {
                        val next = !prefs.getBoolean("use_system_wallpaper", false)
                        prefs.edit().putBoolean("use_system_wallpaper", next).apply()
                        loadBackdrop()
                    }
                    4 -> startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    5 -> {
                        layout = LauncherLayout.createDefault(config, allApps)
                        layout.save(this)
                        pager.setCurrentItem(0, true)
                        refreshAll()
                    }
                }
            }
            .show()
    }

    private fun launchApp(pkg: String) {
        try {
            val intent = packageManager.getLaunchIntentForPackage(pkg)
            if (intent != null) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(intent)
            }
        } catch (_: Throwable) {}
    }

    private fun vibrate(ms: Long) {
        try {
            @Suppress("DEPRECATION")
            val v = getSystemService(VIBRATOR_SERVICE) as? Vibrator ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                v.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                v.vibrate(ms)
            }
        } catch (_: Throwable) {}
    }

    override fun onResume() {
        super.onResume()
        clockViewRef?.refreshTime()
        LiquidGlass.refresh()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            drawerOverlay.isOpen -> drawerOverlay.close()
            pager.currentItem != 0 -> pager.setCurrentItem(0, true)
        }
    }

    override fun onDestroy() {
        clockTickRunnable?.let { handler.removeCallbacks(it) }
        dotsHideRunnable?.let { handler.removeCallbacks(it) }
        super.onDestroy()
    }

    // ===== VIEWPAGER2 ADAPTER (4x6 NATIVE GRID) =====
    private inner class HomePagerAdapter : RecyclerView.Adapter<HomePagerAdapter.PageVH>() {

        inner class PageVH(val root: FrameLayout, val grid: GridLayout) : RecyclerView.ViewHolder(root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PageVH {
            val root = FrameLayout(parent.context).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            }
            val grid = GridLayout(parent.context).apply {
                id = R.id.page_grid_placeholder
                columnCount = config.gridCols
                rowCount = config.gridRows
                setPadding(dp(10), dp(6), dp(10), dp(4))
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            }
            // Pull-up anywhere on page opens native App Drawer
            val gd = GestureDetector(parent.context, object : GestureDetector.SimpleOnGestureListener() {
                override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
                    if (e1 == null || draggingItem != null || drawerOverlay.isOpen) return false
                    val dy = e2.y - e1.y
                    val dx = e2.x - e1.x
                    if (dy < -dp(64) && abs(dy) > abs(dx) * 1.3f && vy < -300) {
                        drawerOverlay.open(false)
                        return true
                    }
                    return false
                }
                override fun onLongPress(e: MotionEvent) {
                    if (draggingItem == null && !drawerOverlay.isOpen) {
                        vibrate(22)
                        showLauncherSettingsDialog()
                    }
                }
            })
            root.setOnTouchListener { _, ev ->
                if (draggingItem == null) gd.onTouchEvent(ev)
                false
            }
            root.addView(grid)
            return PageVH(root, grid)
        }

        override fun getItemCount() = layout.pages.size

        override fun onBindViewHolder(holder: PageVH, position: Int) {
            val grid = holder.grid
            grid.removeAllViews()
            val pgItems = layout.pages[position]
            val cols = config.gridCols
            val rows = config.gridRows

            val startRow = if (position == 0) {
                val clock = GlassClockView(holder.root.context)
                clockViewRef = clock
                grid.addView(clock, GridLayout.LayoutParams(
                    GridLayout.spec(0, 3, 3f),
                    GridLayout.spec(0, cols, cols.toFloat())
                ).apply { width = 0; height = 0 })
                3
            } else 0

            for (r in startRow until rows) {
                for (c in 0 until cols) {
                    val slot = r * cols + c
                    val item = pgItems.getOrNull(slot)
                    val cell = createSlotView(item, isDock = false, pageIdx = position, slotIdx = slot)
                    grid.addView(cell, GridLayout.LayoutParams(
                        GridLayout.spec(r, 1, 1f),
                        GridLayout.spec(c, 1, 1f)
                    ).apply { width = 0; height = 0 })
                }
            }
        }
    }
}
