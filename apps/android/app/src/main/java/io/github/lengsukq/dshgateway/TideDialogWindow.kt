package io.github.lengsukq.dshgateway

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.View
import android.view.Window
import android.view.WindowManager
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat

internal fun Context.tideSheetSurface(): GradientDrawable {
    // A device can disable compositor blur even on Android 12+.
    val canBlur = Build.VERSION.SDK_INT >= 31 && getSystemService(WindowManager::class.java).isCrossWindowBlurEnabled
    fun fill(id: Int) = if (canBlur) tideColor(id) else tideColor(id) or Color.BLACK
    return GradientDrawable(GradientDrawable.Orientation.TL_BR,
        intArrayOf(fill(R.color.sheet_top), fill(R.color.sheet_bottom))).apply {
        cornerRadius = tideDp(Tide.SHEET_RADIUS).toFloat()
        setStroke(tideDp(1), tideColor(R.color.glass_stroke))
    }
}

internal fun Window.tideDialogWindow(root: View) {
    setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
    setLayout(-1, -1)
    setDimAmount(0f)
    if (Build.VERSION.SDK_INT >= 31) setBackgroundBlurRadius(context.tideDp(24))
    WindowCompat.setDecorFitsSystemWindows(this, false)
    val night = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    WindowCompat.getInsetsController(this, root).apply {
        isAppearanceLightStatusBars = !night
        isAppearanceLightNavigationBars = !night
    }
    ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
        val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
        view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
        insets
    }
}
