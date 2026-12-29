package org.kushare.app

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import uniffi.kushare_mobile.FileProgress
import java.io.File

/**
 * «Compartir → Enviar al PC»: fotos, vídeos, documentos… desde cualquier app.
 * Van por el enlace (cifrado, solo al PC emparejado; el PC no pregunta y los
 * deja en Descargas), por Wi-Fi si hay red común y si no por Bluetooth.
 *
 * Los archivos se copian primero a la caché de la app: el permiso para leer
 * lo que comparte otra app dura lo que esta Activity.
 */
class ShareFilesActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uris = sharedUris(intent)
        if (uris.isEmpty()) {
            // Solo texto: eso va al portapapeles del PC.
            if (!intent.getCharSequenceExtra(Intent.EXTRA_TEXT).isNullOrBlank()) {
                startActivity(Intent(intent).setClass(this, ShareToPcActivity::class.java))
            }
            finish()
            return
        }
        val starting = KushareLink.service == null || KushareLink.peers.value.none { it.connected }
        if (KushareLink.service == null) KushareService.start(this)
        waitForPc(uris, System.currentTimeMillis(), starting)
    }

    /**
     * Si el enlace aún se está conectando (la app no estaba abierta), espera a que
     * se conecten todos los PCs emparejados (≤ 4 s) para no ofrecer solo el primero
     * que llegue; sin ninguno, se rinde a los 8 s.
     */
    private fun waitForPc(uris: List<Uri>, since: Long, starting: Boolean) {
        val desktops = KushareLink.peers.value.filter { it.deviceKind == "desktop" }
        val pcs = desktops.filter { it.connected }
        val waited = System.currentTimeMillis() - since
        if (pcs.isNotEmpty() && (!starting || pcs.size == desktops.size || waited > 4_000)) {
            choose(uris, pcs)
            return
        }
        if (waited > 8_000) {
            Toast.makeText(this, R.string.share_files_no_pc, Toast.LENGTH_LONG).show()
            finish()
            return
        }
        window.decorView.postDelayed({ if (!isFinishing) waitForPc(uris, since, starting) }, 250)
    }

    private fun choose(uris: List<Uri>, pcs: List<uniffi.kushare_mobile.MobilePeer>) {
        val what = resources.getQuantityString(R.plurals.share_files_count, uris.size, uris.size)
        var chosen = 0
        val dialog = AlertDialog.Builder(this).setTitle(getString(R.string.share_files_title, what))
        if (pcs.size == 1) {
            dialog.setMessage(getString(R.string.share_files_to, pcs[0].deviceName))
        } else {
            dialog.setSingleChoiceItems(pcs.map { it.deviceName }.toTypedArray(), 0) { _, i -> chosen = i }
        }
        dialog
            .setPositiveButton(R.string.share_files_send) { _, _ -> prepare(uris, pcs[chosen].deviceId, pcs[chosen].deviceName) }
            .setNegativeButton(android.R.string.cancel) { _, _ -> finish() }
            .setOnCancelListener { finish() }
            .show()
    }

    /** Copia a la caché (con su nombre) y deja el envío en segundo plano. */
    private fun prepare(uris: List<Uri>, pcId: String, pcName: String) {
        val wait = AlertDialog.Builder(this)
            .setMessage(R.string.share_files_preparing)
            .setCancelable(false)
            .show()
        val dir = File(cacheDir, "share/${System.currentTimeMillis()}").apply { mkdirs() }
        Thread {
            val files = mutableListOf<String>()
            val names = mutableListOf<String>()
            var failed = 0
            for ((i, uri) in uris.withIndex()) {
                val name = displayName(uri) ?: "archivo-${i + 1}"
                val out = File(dir, "$i")
                val ok = runCatching {
                    contentResolver.openInputStream(uri)!!.use { input -> out.outputStream().use { input.copyTo(it) } }
                }.isSuccess
                if (ok) {
                    files += out.path
                    names += name
                } else {
                    failed++
                }
            }
            runOnUiThread {
                wait.dismiss()
                if (failed > 0) Toast.makeText(this, getString(R.string.share_files_unreadable, failed), Toast.LENGTH_LONG).show()
                if (files.isNotEmpty()) ShareSender.send(applicationContext, pcId, pcName, files, names, dir)
                else dir.deleteRecursively()
                finish()
            }
        }.start()
    }

    private fun displayName(uri: Uri): String? =
        runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')

    @Suppress("DEPRECATION")
    private fun sharedUris(intent: Intent?): List<Uri> {
        intent ?: return emptyList()
        return when (intent.action) {
            Intent.ACTION_SEND ->
                listOfNotNull(
                    if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                    else intent.getParcelableExtra(Intent.EXTRA_STREAM),
                )
            Intent.ACTION_SEND_MULTIPLE ->
                (
                    if (Build.VERSION.SDK_INT >= 33) intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
                    else intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
                ).orEmpty()
            else -> emptyList()
        }
    }
}

/** Envío en segundo plano con notificación de progreso. */
object ShareSender {
    private const val CHANNEL = "share_to_pc"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var nextId = 7400

    fun send(ctx: Context, pcId: String, pcName: String, paths: List<String>, names: List<String>, dir: File) {
        val app = ctx.applicationContext
        val id = nextId++
        val canNotify = app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        val nm = app.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, app.getString(R.string.channel_share_to_pc), NotificationManager.IMPORTANCE_LOW))
        fun notify(title: String, text: String?, percent: Int?, done: Boolean) {
            if (!canNotify) return
            val b = Notification.Builder(app, CHANNEL)
                .setSmallIcon(R.drawable.ic_tile)
                .setContentTitle(title)
                .setOngoing(!done)
                .setOnlyAlertOnce(true)
            if (text != null) b.setContentText(text)
            if (percent != null) b.setProgress(100, percent, false)
            nm.notify(id, b.build())
        }
        notify(app.getString(R.string.share_files_sending, pcName), null, 0, false)
        scope.launch {
            val svc = KushareLink.service
            var lastPercent = -1
            val progress = object : FileProgress {
                override fun onProgress(index: UInt, count: UInt, sent: ULong, total: ULong) {
                    // Avance global aproximado: archivos completos + parte del actual.
                    val part = if (total > 0u) sent.toDouble() / total.toDouble() else 1.0
                    val percent = (((index.toInt() - 1) + part) / count.toInt() * 100).toInt()
                    if (percent == lastPercent) return
                    lastPercent = percent
                    notify(app.getString(R.string.share_files_sending, pcName), "${index}/${count} · ${names.getOrElse(index.toInt() - 1) { "" }}", percent, false)
                }
            }
            val result = runCatching {
                svc ?: error(app.getString(R.string.share_files_no_pc))
                svc.sendFiles(pcId, paths, names, progress)
            }
            dir.deleteRecursively()
            result
                .onSuccess {
                    notify(
                        app.getString(R.string.share_files_sent, pcName),
                        app.resources.getQuantityString(R.plurals.share_files_count, it.size, it.size),
                        null,
                        true,
                    )
                }.onFailure {
                    notify(app.getString(R.string.share_files_failed, pcName), app.friendlyError(it), null, true)
                }
        }
    }
}
