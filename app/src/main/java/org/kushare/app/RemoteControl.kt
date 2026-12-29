package org.kushare.app

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Path
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

private const val TAG = "RemoteControl"

/**
 * Control del teléfono desde el PC (toques, atrás/inicio/recientes, texto
 * y bloquear la pantalla). Android solo deja hacerlo a un servicio de
 * accesibilidad que el usuario activa a mano ([KushareAccessibilityService]).
 */
object RemoteControl {
    private const val CHANNEL = "remote_control"
    private const val NOTIFICATION_ID = 7310

    /** ¿Está activado el servicio de accesibilidad de kushare? */
    fun isEnabled(ctx: Context): Boolean {
        val enabled = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        val me = ComponentName(ctx, KushareAccessibilityService::class.java).flattenToString()
        return enabled.split(':').any { it.equals(me, ignoreCase = true) }
    }

    /** Abre los ajustes de accesibilidad para activarlo. */
    fun openSettings(ctx: Context) {
        ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private const val ACTIVE_ID = 7313

    /** Tras «Cortar», lo que mande ese PC se ignora hasta esta hora (elapsedRealtime). */
    private val blockedUntil = mutableMapOf<String, Long>()

    /** Tiempo sin órdenes tras el que se quita el aviso de «controlando». */
    private const val IDLE_MS = 15_000L

    /** Bloqueo tras «Cortar». */
    const val CUT_MS = 5 * 60_000L

    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private var shownFor: String? = null
    private val hide = Runnable { hideActive() }
    private var appCtx: Context? = null

    @Synchronized
    private fun blocked(deviceId: String): Boolean {
        val until = blockedUntil[deviceId] ?: return false
        if (SystemClock.elapsedRealtime() < until) return true
        blockedUntil.remove(deviceId)
        return false
    }

    /** «Cortar»: deja de obedecer a ese PC un rato y para la captura de pantalla. */
    @Synchronized
    fun cut(ctx: Context, deviceId: String) {
        blockedUntil[deviceId] = SystemClock.elapsedRealtime() + CUT_MS
        PhoneScreen.stop(ctx)
        main.removeCallbacks(hide)
        hideActive()
        android.widget.Toast.makeText(ctx.applicationContext, R.string.remote_cut_done, android.widget.Toast.LENGTH_LONG).show()
    }

    /** Aviso visible mientras el PC controla el teléfono (se quita solo sin actividad). */
    private fun showActive(ctx: Context, deviceId: String) {
        val app = ctx.applicationContext
        appCtx = app
        main.removeCallbacks(hide)
        main.postDelayed(hide, IDLE_MS)
        if (shownFor == deviceId) return
        if (app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        shownFor = deviceId
        val name = KushareLink.peers.value.firstOrNull { it.deviceId == deviceId }?.deviceName ?: deviceId
        val nm = app.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, app.getString(R.string.channel_remote_control), NotificationManager.IMPORTANCE_DEFAULT))
        val cut = PendingIntent.getService(
            app,
            deviceId.hashCode(),
            Intent(app, RemoteControlCutService::class.java).putExtra("device", deviceId),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        nm.notify(
            ACTIVE_ID,
            Notification
                .Builder(app, CHANNEL)
                .setSmallIcon(R.drawable.ic_tile)
                .setContentTitle(app.getString(R.string.remote_active_title, name))
                .setContentText(app.getString(R.string.remote_active_text))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .addAction(Notification.Action.Builder(null, app.getString(R.string.remote_cut), cut).build())
                .build(),
        )
    }

    private fun hideActive() {
        shownFor = null
        appCtx?.getSystemService(NotificationManager::class.java)?.cancel(ACTIVE_ID)
    }

    fun onKeyInput(ctx: Context, deviceId: String, key: String, text: String, modifiers: List<String>) {
        if (blocked(deviceId)) return
        val svc = KushareAccessibilityService.instance ?: return askToEnable(ctx)
        // Bloquear la pantalla no necesita aviso: es inofensivo.
        if (key != "lock-screen") main.post { showActive(ctx, deviceId) }
        when (key) {
            "lock-screen" -> svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN)
            "back" -> svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            "home-screen" -> svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
            "recents" -> svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS)
            "notifications" -> svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS)
            "backspace" -> svc.editText { old, start, end -> if (start != end) Edit(old.removeRange(start, end), start) else if (start > 0) Edit(old.removeRange(start - 1, start), start - 1) else null }
            "delete" -> svc.editText { old, start, end -> if (start != end) Edit(old.removeRange(start, end), start) else if (end < old.length) Edit(old.removeRange(end, end + 1), end) else null }
            "enter" -> svc.pressEnter()
            "" -> {}
            else -> Log.d(TAG, "tecla sin equivalente en el teléfono: $key $modifiers")
        }
        if (text.isNotEmpty()) svc.editText { old, start, end -> Edit(old.replaceRange(start, end, text), start + text.length) }
    }

    fun onTouchInput(ctx: Context, deviceId: String, action: String, x: Float, y: Float, dx: Float, dy: Float) {
        if (blocked(deviceId)) return
        val svc = KushareAccessibilityService.instance ?: return askToEnable(ctx)
        main.post { showActive(ctx, deviceId) }
        svc.touch(action, x, y, dx, dy)
    }

    private var askedAt = 0L

    /** El PC quiso controlar el teléfono sin el servicio activado: se avisa (como mucho cada 5 min). */
    private fun askToEnable(ctx: Context) {
        val now = SystemClock.elapsedRealtime()
        if (askedAt != 0L && now - askedAt < 5 * 60_000) return
        askedAt = now
        val app = ctx.applicationContext
        if (app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val nm = app.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, app.getString(R.string.channel_remote_control), NotificationManager.IMPORTANCE_DEFAULT))
        val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
        val pi = PendingIntent.getActivity(app, 2, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        nm.notify(
            NOTIFICATION_ID,
            Notification
                .Builder(app, CHANNEL)
                .setSmallIcon(R.drawable.ic_tile)
                .setContentTitle(app.getString(R.string.remote_enable_title))
                .setContentText(app.getString(R.string.remote_enable_text))
                .setStyle(Notification.BigTextStyle().bigText(app.getString(R.string.remote_enable_text)))
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build(),
        )
    }
}

/** Botón «Cortar» del aviso de control remoto. */
class RemoteControlCutService : android.app.Service() {
    override fun onBind(intent: Intent?): android.os.IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        intent?.getStringExtra("device")?.let { RemoteControl.cut(this, it) }
        stopSelf()
        return START_NOT_STICKY
    }
}

/** Texto nuevo de un campo y dónde queda el cursor. */
data class Edit(val text: String, val cursor: Int)

/**
 * Servicio de accesibilidad: solo actúa cuando el PC lo pide (no lee ni
 * guarda nada de la pantalla; no escucha eventos).
 */
class KushareAccessibilityService : AccessibilityService() {
    companion object {
        @Volatile
        var instance: KushareAccessibilityService? = null
            private set
    }

    override fun onServiceConnected() {
        instance = this
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        if (instance === this) instance = null
        return super.onUnbind(intent)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    private fun screenSize(): Pair<Float, Float> {
        val b = screenBounds()
        return b.width().toFloat() to b.height().toFloat()
    }

    // Trazo en curso de down/move/up (un dedo arrastrando, como un ratón).
    private var stroke: GestureDescription.StrokeDescription? = null
    private var lastX = 0f
    private var lastY = 0f
    private var lastAt = 0L

    fun touch(action: String, nx: Float, ny: Float, ndx: Float, ndy: Float) {
        val (w, h) = screenSize()
        val x = (nx.coerceIn(0f, 1f) * (w - 1))
        val y = (ny.coerceIn(0f, 1f) * (h - 1))
        when (action) {
            "tap" -> gesture(line(x, y, x, y), 0, 40)
            "long-press" -> gesture(line(x, y, x, y), 0, 650)
            "scroll" -> {
                val tx = (x + ndx * w).coerceIn(0f, w - 1)
                val ty = (y + ndy * h).coerceIn(0f, h - 1)
                gesture(line(x, y, tx, ty), 0, 180)
            }
            "down" -> {
                val s = GestureDescription.StrokeDescription(line(x, y, x, y), 0, 1, true)
                stroke = s
                dispatch(s)
                lastX = x; lastY = y; lastAt = SystemClock.uptimeMillis()
            }
            "move", "up" -> {
                val prev = stroke ?: return
                val now = SystemClock.uptimeMillis()
                val duration = (now - lastAt).coerceIn(8, 100)
                val more = action == "move"
                val next = runCatching { prev.continueStroke(line(lastX, lastY, x, y), 0, duration, more) }.getOrNull()
                if (next == null) {
                    stroke = null
                    return
                }
                dispatch(next)
                stroke = if (more) next else null
                lastX = x; lastY = y; lastAt = now
            }
        }
    }

    private fun line(x1: Float, y1: Float, x2: Float, y2: Float) = Path().apply {
        moveTo(x1, y1)
        lineTo(x2, y2)
    }

    private fun gesture(path: Path, start: Long, duration: Long) {
        stroke = null
        dispatch(GestureDescription.StrokeDescription(path, start, duration))
    }

    private fun dispatch(s: GestureDescription.StrokeDescription) {
        runCatching { dispatchGesture(GestureDescription.Builder().addStroke(s).build(), null, null) }
            .onFailure { Log.w(TAG, "gesto rechazado", it) }
    }

    /** Campo de texto con el foco (o null). */
    private fun focusedInput(): AccessibilityNodeInfo? =
        rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.takeIf { it.isEditable }

    /** Cambia el texto del campo con el foco: `edit(texto, inicio, fin de la selección)`. */
    fun editText(edit: (String, Int, Int) -> Edit?) {
        val node = focusedInput() ?: return
        // Si el campo muestra su pista (está vacío), no se toma como texto.
        val old = if (node.isShowingHintText) "" else node.text?.toString().orEmpty()
        var start = node.textSelectionStart.takeIf { it >= 0 } ?: old.length
        var end = node.textSelectionEnd.takeIf { it >= 0 } ?: old.length
        if (start > end) start = end.also { end = start }
        start = start.coerceIn(0, old.length)
        end = end.coerceIn(0, old.length)
        val result = edit(old, start, end) ?: return
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, result.text) }
        node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        val sel = Bundle().apply {
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, result.cursor)
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, result.cursor)
        }
        node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, sel)
    }

    /** Intro: la acción del teclado del campo (enviar, buscar…) o un salto de línea. */
    fun pressEnter() {
        val node = focusedInput() ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            node.actionList.any { it.id == android.R.id.accessibilityActionImeEnter }
        ) {
            node.performAction(android.R.id.accessibilityActionImeEnter)
        } else {
            editText { old, start, end -> Edit(old.replaceRange(start, end, "\n"), start + 1) }
        }
    }
}
