package org.kushare.app

import android.Manifest
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.WindowManager
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.MutableStateFlow

private const val TAG = "PhoneScreen"

/** Lo que pidió el PC al querer ver la pantalla. */
data class PhoneScreenRequest(val deviceId: String, val maxSize: Int, val bitrate: Int, val fps: Int)

/**
 * La pantalla del teléfono en el PC, como scrcpy: MediaProjection →
 * codificador H.264 → `ScreenVideo` por el enlace de datos Wi-Fi. El PC la
 * controla con [RemoteControl].
 */
object PhoneScreen {
    const val MODE = "phone"
    internal const val CHANNEL = "phone_screen"
    internal const val NOTIFICATION_ID = 7311

    /** Se está mandando la pantalla. */
    val active = MutableStateFlow(false)

    @Volatile var pending: PhoneScreenRequest? = null

    /** Trozos mandados y aún no confirmados por el PC. */
    val inFlight = AtomicInteger(0)

    /** El PC pidió un fotograma clave. */
    @Volatile var wantKeyframe = false

    fun requestStart(ctx: Context, req: PhoneScreenRequest) {
        val app = ctx.applicationContext
        pending = req
        // El permiso de captura lo da el usuario en un diálogo del sistema:
        // hace falta una Activity (se abre sola con «Mostrar sobre otras apps»).
        val intent = Intent(app, PhoneScreenActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Settings.canDrawOverlays(app)) {
            runCatching { app.startActivity(intent) }.onSuccess { return }
        }
        if (app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val nm = app.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, app.getString(R.string.channel_phone_screen), NotificationManager.IMPORTANCE_HIGH))
        val pi = PendingIntent.getActivity(app, 3, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        nm.notify(
            NOTIFICATION_ID,
            Notification
                .Builder(app, CHANNEL)
                .setSmallIcon(R.drawable.ic_tile)
                .setContentTitle(app.getString(R.string.phone_screen_request_title))
                .setContentText(app.getString(R.string.phone_screen_request_text))
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build(),
        )
    }

    fun stop(ctx: Context) {
        pending = null
        ctx.applicationContext.stopService(Intent(ctx.applicationContext, PhoneScreenService::class.java))
    }

    fun onAck(wantKey: Boolean) {
        if (inFlight.decrementAndGet() < 0) inFlight.set(0)
        if (wantKey) wantKeyframe = true
    }
}

/** Pide el permiso de captura y arranca [PhoneScreenService]. */
class PhoneScreenActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (PhoneScreen.pending == null) return finish()
        val mpm = getSystemService(MediaProjectionManager::class.java)
        @Suppress("DEPRECATION")
        startActivityForResult(mpm.createScreenCaptureIntent(), 1)
    }

    @Deprecated("API de Activity sencilla, sin AndroidX")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        val req = PhoneScreen.pending
        if (resultCode == RESULT_OK && data != null && req != null) {
            val intent = Intent(this, PhoneScreenService::class.java)
                .putExtra("result", resultCode)
                .putExtra("data", data)
            startForegroundService(intent)
        } else if (req != null) {
            PhoneScreen.pending = null
            KushareLink.service?.reportScreenVideoState(req.deviceId, PhoneScreen.MODE, false, getString(R.string.phone_screen_denied), 0u, 0u, "")
        }
        finish()
    }
}

/** Servicio en primer plano (tipo mediaProjection) que codifica y manda la pantalla. */
class PhoneScreenService : Service() {
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var codec: MediaCodec? = null
    private var thread: HandlerThread? = null
    private var req: PhoneScreenRequest? = null
    @Volatile private var running = false
    private var landscape = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val request = PhoneScreen.pending
        if (intent == null || request == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        req = request
        startForeground(PhoneScreen.NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        val resultCode = intent.getIntExtra("result", 0)
        @Suppress("DEPRECATION")
        val data: Intent = intent.getParcelableExtra("data") ?: return START_NOT_STICKY.also { stopSelf() }
        val mpm = getSystemService(MediaProjectionManager::class.java)
        val proj = mpm.getMediaProjection(resultCode, data) ?: return START_NOT_STICKY.also { stopSelf() }
        projection = proj
        proj.registerCallback(
            object : MediaProjection.Callback() {
                override fun onStop() {
                    stopSelf()
                }
            },
            Handler(mainLooper),
        )
        running = true
        PhoneScreen.active.value = true
        startPipeline()
        return START_NOT_STICKY
    }

    private fun notification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(PhoneScreen.CHANNEL, getString(R.string.channel_phone_screen), NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(
            this, 4,
            Intent(this, PhoneScreenStopService::class.java),
            PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification
            .Builder(this, PhoneScreen.CHANNEL)
            .setSmallIcon(R.drawable.ic_tile)
            .setContentTitle(getString(R.string.phone_screen_active))
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, getString(R.string.common_stop), stop).build())
            .build()
    }

    /** Tamaño del vídeo: el de la pantalla, con el lado largo ≤ maxSize y múltiplo de 16. */
    private fun videoSize(maxSize: Int): Triple<Int, Int, Int> {
        val wm = getSystemService(WindowManager::class.java)
        val b = wm.maximumWindowMetrics.bounds
        var w = b.width()
        var h = b.height()
        val long = maxOf(w, h)
        if (long > maxSize) {
            w = w * maxSize / long
            h = h * maxSize / long
        }
        w = (w / 16) * 16
        h = (h / 16) * 16
        return Triple(w, h, resources.displayMetrics.densityDpi)
    }

    private fun startPipeline() {
        val r = req ?: return
        val (w, h, dpi) = videoSize(r.maxSize.takeIf { it > 0 } ?: 1280)
        landscape = w > h
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, r.bitrate.takeIf { it > 0 } ?: 4_000_000)
            setInteger(MediaFormat.KEY_FRAME_RATE, r.fps.takeIf { it > 0 } ?: 30)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 10)
            // Con la pantalla quieta, repetir el último cuadro (si no, el PC no ve nada al empezar).
            setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 100_000)
            setInteger(MediaFormat.KEY_PRIORITY, 0)
            setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline)
            setInteger(MediaFormat.KEY_LEVEL, MediaCodecInfo.CodecProfileLevel.AVCLevel41)
        }
        val enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        enc.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        val surface = enc.createInputSurface()
        enc.start()
        codec = enc
        display = projection?.createVirtualDisplay("kushare", w, h, dpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, surface, null, null)
        KushareLink.service?.reportScreenVideoState(r.deviceId, PhoneScreen.MODE, true, "", w.toUInt(), h.toUInt(), "")
        PhoneScreen.inFlight.set(0)
        PhoneScreen.wantKeyframe = false
        val t = HandlerThread("kushare-screen").also { it.start() }
        thread = t
        Handler(t.looper).post { drain(enc, r.deviceId, w, h) }
    }

    private fun stopPipeline() {
        val enc = codec
        codec = null
        runCatching { display?.release() }
        display = null
        runCatching { enc?.signalEndOfInputStream() }
        thread?.quitSafely()
        runCatching { thread?.join(500) }
        thread = null
        runCatching { enc?.stop() }
        runCatching { enc?.release() }
    }

    private fun drain(enc: MediaCodec, deviceId: String, w: Int, h: Int) {
        val info = MediaCodec.BufferInfo()
        var config = ByteArray(0)
        var seq = 0u
        var needKey = true
        var lastSyncRequest = 0L
        while (running && codec === enc) {
            val index = runCatching { enc.dequeueOutputBuffer(info, 100_000) }.getOrElse { return }
            if (index < 0) continue
            val buf = enc.getOutputBuffer(index)
            val bytes = ByteArray(info.size)
            buf?.position(info.offset)
            buf?.get(bytes, 0, info.size)
            enc.releaseOutputBuffer(index, false)
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
            if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) {
                config = bytes
                continue
            }
            val key = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
            // Control de flujo: con el PC atrasado se descartan cuadros hasta el
            // siguiente clave (descartar uno intermedio rompería la imagen).
            if (PhoneScreen.inFlight.get() >= 4 || PhoneScreen.wantKeyframe) {
                needKey = true
                PhoneScreen.wantKeyframe = false
            }
            if (needKey && !key) {
                val now = SystemClock.elapsedRealtime()
                if (now - lastSyncRequest > 500 && PhoneScreen.inFlight.get() < 2) {
                    lastSyncRequest = now
                    runCatching { enc.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) }) }
                }
                continue
            }
            needKey = false
            val data = if (key) config + bytes else bytes
            val link = KushareLink.service ?: return
            seq++
            if (!link.sendScreenVideo(deviceId, PhoneScreen.MODE, seq, data, key, w.toUInt(), h.toUInt())) {
                link.reportScreenVideoState(deviceId, PhoneScreen.MODE, false, getString(R.string.phone_screen_needs_wifi), 0u, 0u, "")
                Handler(mainLooper).post { stopSelf() }
                return
            }
            PhoneScreen.inFlight.incrementAndGet()
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (!running) return
        val b = getSystemService(WindowManager::class.java).maximumWindowMetrics.bounds
        // Al girar el teléfono se rehace el vídeo con el tamaño nuevo.
        if ((b.width() > b.height()) != landscape) {
            stopPipeline()
            startPipeline()
        }
    }

    override fun onDestroy() {
        running = false
        stopPipeline()
        runCatching { projection?.stop() }
        projection = null
        PhoneScreen.active.value = false
        PhoneScreen.pending = null
        req?.let { KushareLink.service?.reportScreenVideoState(it.deviceId, PhoneScreen.MODE, false, "", 0u, 0u, "") }
        Log.i(TAG, "pantalla del teléfono: fin")
        super.onDestroy()
    }
}

/** Botón «Detener» de la notificación. */
class PhoneScreenStopService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        PhoneScreen.stop(this)
        stopSelf()
        return START_NOT_STICKY
    }
}
