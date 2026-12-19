package com.helium.liquidnative.glass

import android.app.AlertDialog
import android.content.Context
import android.view.Gravity
import android.widget.*

object GlassSettingsDialog {
    private class Row(val label: String, val key: String, val max: Int, val def: Int, val showValue: Boolean = false)

    fun show(context: Context, onChanged: (() -> Unit)? = null) {
        val sp = context.getSharedPreferences(GlassConfig.PREFS, Context.MODE_PRIVATE)
        val pad = (context.resources.displayMetrics.density * 20).toInt()
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
        }

        val mode = Switch(context).apply {
            text = "Mode Blur (tanpa Liquid Glass, lebih ringan)"
            isChecked = sp.getInt("mode", 0) == 1
            setPadding(0, pad / 2, 0, pad / 2)
            setOnCheckedChangeListener { _, on ->
                sp.edit().putInt("mode", if (on) 1 else 0).apply()
                LiquidGlass.refresh()
                onChanged?.invoke()
            }
        }
        box.addView(mode)

        val rows = listOf(
            Row("Kekuatan blur (mode Blur)", "bstr", 40, 12, true),
            Row("Tebal garis tepi", "t", 40, 16, true),
            Row("Terang garis tepi", "b", 200, 100, true),
            Row("Efek air / pembiasan (Liquid Glass)", "r", 200, 100, true),
            Row("Blur dock & widget (Liquid Glass)", "blur", 20, 3, true),
            Row("Blur App Drawer / search", "lib", 30, 10, true),
            Row("Kegelapan kaca (dark mode)", "dark", 80, 38, true)
        )
        for (r in rows) {
            val value = sp.getInt(r.key, r.def)
            val label = TextView(context).apply { text = if (r.showValue) "${r.label}: $value" else r.label }
            val bar = SeekBar(context).apply {
                max = r.max; progress = value; setPadding(pad, pad / 2, pad, pad / 2)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(s: SeekBar, v: Int, fromUser: Boolean) {
                        if (r.showValue) label.text = "${r.label}: $v"
                        if (fromUser) {
                            sp.edit().putInt(r.key, v).apply()
                            LiquidGlass.refresh()
                            onChanged?.invoke()
                        }
                    }
                    override fun onStartTrackingTouch(s: SeekBar) {}
                    override fun onStopTrackingTouch(s: SeekBar) {}
                })
            }
            box.addView(label); box.addView(bar)
        }

        val dlg = AlertDialog.Builder(context)
            .setTitle("Efek Liquid Glass / Blur")
            .setView(ScrollView(context).apply { addView(box) })
            .setPositiveButton("Selesai", null)
            .setNeutralButton("Reset") { _, _ ->
                sp.edit().clear().apply()
                LiquidGlass.refresh()
                onChanged?.invoke()
            }
            .create()
        dlg.show()
        dlg.window?.setDimAmount(0f)
        dlg.window?.setGravity(Gravity.TOP)
    }
}
