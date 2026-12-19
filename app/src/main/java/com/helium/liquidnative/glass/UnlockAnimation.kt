package com.helium.liquidnative.glass

import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import kotlin.math.hypot
import kotlin.math.min

object UnlockAnimation {
    fun play(anyViewInWindow: View, targets: List<View>) {
        val root = anyViewInWindow.rootView
        val w = root.width; val h = root.height
        if (w == 0) return
        val interp = PathInterpolator(0.1f, 0.8f, 0.2f, 1.0f)
        val maxDist = hypot(w / 2f, h / 2f)
        val loc = IntArray(2)
        val animated = ArrayList<View>()
        val clipState = LinkedHashMap<ViewGroup, BooleanArray>()

        for (v in targets) {
            if (v.parent == null) continue
            v.animate().cancel()
            v.translationX = 0f; v.translationY = 0f; v.scaleX = 1f; v.scaleY = 1f
            v.getLocationOnScreen(loc)
            val dx = loc[0] + v.width / 2f - w / 2f
            val dy = loc[1] + v.height / 2f - h / 2f
            var p = v.parent
            while (p is ViewGroup) {
                if (!clipState.containsKey(p)) {
                    clipState[p] = booleanArrayOf(p.clipChildren, p.clipToPadding)
                    p.clipChildren = false; p.clipToPadding = false
                }
                p = p.parent
            }
            v.pivotX = v.width / 2f; v.pivotY = v.height / 2f
            v.scaleX = 4f; v.scaleY = 4f
            v.translationX = 3f * dx; v.translationY = 3f * dy
            v.alpha = 0f
            v.animate().scaleX(1f).scaleY(1f).translationX(0f).translationY(0f).alpha(1f)
                .setStartDelay((min(1.0, hypot(dx.toDouble(), dy.toDouble()) / maxDist) * 120.0).toLong())
                .setDuration(650).setInterpolator(interp)
            animated.add(v)
        }
        root.postDelayed({
            animated.forEach { it.animate().setStartDelay(0) }
            clipState.forEach { (g, s) -> g.clipChildren = s[0]; g.clipToPadding = s[1] }
        }, 900)
    }
}
