package org.kushare.app

import android.content.Context
import android.graphics.Point
import android.graphics.Rect
import android.os.Build
import android.view.WindowManager

/**
 * Tamaño físico de la pantalla en píxeles (con barras del sistema).
 * `maximumWindowMetrics` es de Android 11; en Android 10 se usa `getRealSize`.
 */
fun Context.screenBounds(): Rect {
    val wm = getSystemService(WindowManager::class.java)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) return wm.maximumWindowMetrics.bounds
    val p = Point()
    @Suppress("DEPRECATION")
    wm.defaultDisplay.getRealSize(p)
    return Rect(0, 0, p.x, p.y)
}
