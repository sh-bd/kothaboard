package io.github.sh_bd.kothaboard.core

import android.graphics.Color
import android.graphics.Rect
import android.os.Build
import android.view.View
import android.view.Window
import android.view.WindowInsets
import android.view.WindowInsetsController

// From targetSdk 35 on, Android draws windows under its bars, the camera cutout and the keyboard.
fun View.padForSystemBars(extra: Int = 0, keyboard: Boolean = false) {
    setOnApplyWindowInsetsListener { view, insets ->
        val edge = insets.edges(keyboard)
        val before = Rect(view.paddingLeft, view.paddingTop, view.paddingRight, view.paddingBottom)
        val after = Rect(extra + edge.left, extra + edge.top, extra + edge.right, extra + edge.bottom)
        if (before != after) {
            view.setPadding(after.left, after.top, after.right, after.bottom)
            // Insets can arrive once the window's height is settled; only a later layout makes it grow.
            view.post { view.requestLayout() }
        }
        insets
    }
    addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        // A view added to a window that is already laid out is not sent its insets otherwise.
        override fun onViewAttachedToWindow(view: View) = view.requestApplyInsets()
        override fun onViewDetachedFromWindow(view: View) = Unit
    })
}

private fun WindowInsets.edges(keyboard: Boolean): Rect {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        val bars = WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
        val edge = getInsets(if (keyboard) bars or WindowInsets.Type.ime() else bars)
        return Rect(edge.left, edge.top, edge.right, edge.bottom)
    }
    @Suppress("DEPRECATION")
    return Rect(systemWindowInsetLeft, systemWindowInsetTop, systemWindowInsetRight, systemWindowInsetBottom)
}

// Gives the navigation bar the window's colour and keeps its buttons readable on it.
fun Window.paintNavigationBar(color: Int) {
    val light = Color.luminance(color) > 0.5f
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        val flag = WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        insetsController?.setSystemBarsAppearance(if (light) flag else 0, flag)
    } else {
        @Suppress("DEPRECATION")
        decorView.systemUiVisibility = decorView.systemUiVisibility.let {
            val flag = View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
            if (light) it or flag else it and flag.inv()
        }
    }
    @Suppress("DEPRECATION")
    navigationBarColor = color
}
