package com.helium.liquidnative

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.*
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.helium.liquidnative.glass.GlassStyle
import com.helium.liquidnative.glass.liquidGlass

class DrawerOverlay(
    context: Context,
    private val iconManager: IconPackManager,
    private val onLaunch: (AppInfo) -> Unit,
    private val onOpenSettings: () -> Unit,
    private val onWebSearch: (String) -> Unit
) : FrameLayout(context) {

    private val density = resources.displayMetrics.density
    private fun dp(v: Int) = (v * density).toInt()

    private val backdropView: View
    private val sheetView: LinearLayout
    private val searchInput: EditText
    private val recyclerView: RecyclerView
    private val adapter: DrawerAdapter

    private var allApps: List<AppInfo> = emptyList()
    private var iconShapePercent = 60
    private var iconSizeDp = 58
    var isOpen = false
        private set

    // Pull-down-to-close tracking
    private var downY = 0f
    private var pulling = false
    private var lastDy = 0f
    private var downTime = 0L

    init {
        visibility = GONE
        alpha = 0f

        backdropView = View(context).apply {
            setBackgroundColor(Color.argb(175, 10, 12, 22))
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
            setOnClickListener { close() }
        }
        addView(backdropView)

        sheetView = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(38), dp(12), dp(20))
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        }

        // Top drag handle bar
        val handle = View(context).apply {
            background = GradientDrawable().apply {
                setColor(Color.argb(115, 255, 255, 255))
                cornerRadius = dp(4).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(dp(42), dp(4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = dp(4)
                bottomMargin = dp(14)
            }
        }
        val handleWrap = FrameLayout(context).apply {
            addView(handle)
            setOnClickListener { close() }
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(28))
        }
        sheetView.addView(handleWrap)

        // Liquid Glass Search Bar + Settings Button
        val searchBox = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), 0, dp(8), 0)
            liquidGlass(GlassStyle.SEARCH)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(48)).apply {
                bottomMargin = dp(12)
                leftMargin = dp(4)
                rightMargin = dp(4)
            }
        }

        searchInput = EditText(context).apply {
            hint = "Cari aplikasi atau web..."
            setHintTextColor(Color.argb(150, 255, 255, 255))
            setTextColor(Color.WHITE)
            textSize = 15f
            background = null
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                    val q = text.toString().trim()
                    if (q.isNotEmpty()) onWebSearch(q)
                    true
                } else false
            }
        }
        searchBox.addView(searchInput)

        val settingsBtn = TextView(context).apply {
            text = "⚙"
            textSize = 18f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                setColor(Color.argb(42, 255, 255, 255))
                cornerRadius = dp(18).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
            setOnClickListener { onOpenSettings() }
        }
        searchBox.addView(settingsBtn)
        sheetView.addView(searchBox)

        // Native 4-column RecyclerView
        adapter = DrawerAdapter()
        recyclerView = object : RecyclerView(context) {
            override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
                // Allow DrawerOverlay to intercept smooth pull-down when scrolled to very top
                return super.dispatchTouchEvent(ev)
            }
        }.apply {
            layoutManager = GridLayoutManager(context, 4)
            this.adapter = this@DrawerOverlay.adapter
            clipToPadding = false
            setPadding(0, dp(4), 0, dp(28))
            overScrollMode = OVER_SCROLL_NEVER
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        sheetView.addView(recyclerView)
        addView(sheetView)

        searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                filter(s?.toString() ?: "")
            }
            override fun afterTextChanged(s: Editable?) {}
        })
    }

    fun setSystemInsets(topPx: Int, bottomPx: Int) {
        sheetView.setPadding(dp(12), topPx + dp(6), dp(12), bottomPx + dp(12))
    }

    fun setData(apps: List<AppInfo>, shapePercent: Int, sizeDp: Int) {
        allApps = apps
        iconShapePercent = shapePercent
        iconSizeDp = sizeDp
        filter(searchInput.text?.toString() ?: "")
    }

    private fun filter(q: String) {
        val clean = q.trim().lowercase()
        val filtered = if (clean.isEmpty()) allApps
        else allApps.filter { it.label.lowercase().contains(clean) || it.packageName.lowercase().contains(clean) }
        adapter.submit(filtered)
    }

    fun open(focusSearch: Boolean = false) {
        if (isOpen) return
        isOpen = true
        visibility = VISIBLE
        recyclerView.scrollToPosition(0)
        sheetView.translationY = dp(52).toFloat()
        backdropView.alpha = 1f
        animate().alpha(1f).setDuration(200).start()
        sheetView.animate().translationY(0f).setDuration(260)
            .setInterpolator(DecelerateInterpolator(1.6f)).start()
        if (focusSearch) {
            postDelayed({
                searchInput.requestFocus()
                val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                imm?.showSoftInput(searchInput, InputMethodManager.SHOW_IMPLICIT)
            }, 180)
        }
    }

    fun close() {
        if (!isOpen) return
        isOpen = false
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(searchInput.windowToken, 0)
        searchInput.clearFocus()
        searchInput.setText("")
        animate().alpha(0f).setDuration(190).withEndAction {
            visibility = GONE
            sheetView.translationY = 0f
            backdropView.alpha = 1f
        }.start()
        sheetView.animate().translationY(height * 0.16f).setDuration(190).start()
    }

    // TRUE NATIVE PULL-DOWN TO CLOSE when RecyclerView is scrolled at the very top
    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (!isOpen) return false
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downY = ev.rawY
                downTime = System.currentTimeMillis()
                lastDy = 0f
                pulling = false
            }
            MotionEvent.ACTION_MOVE -> {
                val dy = ev.rawY - downY
                val atTop = !recyclerView.canScrollVertically(-1)
                if (dy > dp(10) && atTop) {
                    pulling = true
                    return true
                }
            }
        }
        return false
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isOpen) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                val dy = (event.rawY - downY).coerceAtLeast(0f)
                lastDy = dy
                sheetView.translationY = dy
                val prog = (dy / (height * 0.5f)).coerceIn(0f, 1f)
                backdropView.alpha = 1f - prog * 0.85f
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val dt = (System.currentTimeMillis() - downTime).coerceAtLeast(1L)
                val vy = lastDy / dt
                if (lastDy > dp(90) || vy > 0.65f) {
                    close()
                } else {
                    sheetView.animate().translationY(0f).setDuration(200)
                        .setInterpolator(DecelerateInterpolator()).start()
                    backdropView.animate().alpha(1f).setDuration(200).start()
                }
                pulling = false
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private inner class DrawerAdapter : RecyclerView.Adapter<DrawerAdapter.VH>() {
        private var items: List<AppInfo> = emptyList()

        fun submit(newItems: List<AppInfo>) {
            items = newItems
            notifyDataSetChanged()
        }

        inner class VH(val root: LinearLayout, val img: ImageView, val tv: TextView) : RecyclerView.ViewHolder(root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val col = LinearLayout(parent.context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(2), dp(8), dp(2), dp(10))
                layoutParams = RecyclerView.LayoutParams(
                    RecyclerView.LayoutParams.MATCH_PARENT,
                    RecyclerView.LayoutParams.WRAP_CONTENT
                )
            }
            val iconPx = dp(iconSizeDp)
            val img = ImageView(parent.context).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                layoutParams = LinearLayout.LayoutParams(iconPx, iconPx)
            }
            val tv = TextView(parent.context).apply {
                setTextColor(Color.WHITE)
                textSize = 11.5f
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setShadowLayer(6f, 0f, 1f, Color.argb(140, 0, 0, 0))
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(5)
                }
            }
            col.addView(img)
            col.addView(tv)
            return VH(col, img, tv)
        }

        override fun getItemCount() = items.size

        override fun onBindViewHolder(holder: VH, position: Int) {
            val app = items[position]
            val iconPx = dp(iconSizeDp)
            holder.img.setImageBitmap(iconManager.getIconBitmap(app, iconPx, iconShapePercent))
            holder.tv.text = app.label
            holder.root.setOnClickListener {
                close()
                onLaunch(app)
            }
        }
    }
}
