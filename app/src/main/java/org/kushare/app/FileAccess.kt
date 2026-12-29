package org.kushare.app

import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import android.util.Log

/**
 * «Explorar archivos desde el PC»: el PC puede listar, descargar, subir y crear carpetas en el
 * almacenamiento interno (lo atiende `kushare_link::fs::FsServer` en Rust). Apagado por defecto;
 * necesita además el permiso «Acceso a todos los archivos» (Android 11+), que también usa el fondo
 * de pantalla: por eso el permiso solo no basta.
 */
object FileAccess {
    private const val TAG = "kushare-files"
    private const val PREFS = "kushare"
    private const val KEY = "file_access"

    val supported: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R

    fun isOn(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, false)

    fun granted(): Boolean = supported && Environment.isExternalStorageManager()

    fun set(context: Context, on: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY, on).apply()
        if (on && supported && !granted()) requestPermission(context)
        apply(context)
    }

    fun requestPermission(context: Context) {
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${context.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    /** Pasa el estado al enlace (al abrirlo, al cambiar el ajuste y al volver a la app). */
    fun apply(context: Context) {
        val svc = KushareLink.service ?: return
        val root = if (isOn(context) && granted()) Environment.getExternalStorageDirectory().path else ""
        runCatching { svc.setFileAccess(root) }.onFailure { Log.w(TAG, "no se pudo compartir $root", it) }
    }

    /** El PC subió un archivo: que lo vean la galería y las demás apps. */
    fun onReceived(context: Context, path: String) {
        MediaScannerConnection.scanFile(context, arrayOf(path), null, null)
    }
}
