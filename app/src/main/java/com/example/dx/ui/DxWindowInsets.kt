package com.example.dx.ui

import android.app.Activity
import android.os.Build
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController

internal object DxWindowInsets {
    @Suppress("DEPRECATION")
    fun apply(activity: Activity, root: View, dark: Boolean, background: Int) {
        try {
            val window = activity.window
            window.statusBarColor = background
            window.navigationBarColor = background
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                window.setDecorFitsSystemWindows(false)
                val mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                    WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                window.insetsController?.setSystemBarsAppearance(if (dark) 0 else mask, mask)
            } else {

                window.decorView.systemUiVisibility = if (dark) 0 else
                    (View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR)
                return
            }
            val left = root.paddingLeft
            val top = root.paddingTop
            val right = root.paddingRight
            val bottom = root.paddingBottom
            root.setOnApplyWindowInsetsListener { view, insets ->
                val safe = insets.getInsets(
                    WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime()
                )
                view.setPadding(left + safe.left, top + safe.top, right + safe.right, bottom + safe.bottom)
                WindowInsets.CONSUMED
            }
            root.requestApplyInsets()
        } catch (_: Throwable) {
        }
    }
}
