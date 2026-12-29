package org.kushare.app

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import java.util.concurrent.LinkedBlockingQueue
import kotlin.math.abs
import kotlin.math.hypot

private const val TAG = "SecondScreen"

/** Un trozo de vídeo recibido del PC. */
internal class VideoChunk(val seq: UInt, val data: ByteArray, val key: Boolean, val width: Int, val height: Int)

/**
 * El teléfono como segunda pantalla del PC: pide el vídeo («second») con su
 * tamaño, lo decodifica con MediaCodec sobre un SurfaceView y manda los
 * toques como ratón absoluto.
 */
object SecondScreen {
    const val MODE = "second"

    @Volatile internal var activity: SecondScreenActivity? = null

    /** Abre la pantalla completa (desde la app o porque lo pidió el PC). */
    fun open(ctx: Context, deviceId: String, output: String = "") {
        val intent = Intent(ctx, SecondScreenActivity::class.java)
            .putExtra("device", deviceId)
            .putExtra("output", output)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val app = ctx.applicationContext
        // Desde segundo plano Android solo deja abrirla con «Mostrar sobre otras
        // apps» (o si la app está delante); si no, una notificación para tocar.
        if (ctx is android.app.Activity || android.provider.Settings.canDrawOverlays(app)) {
            if (runCatching { ctx.startActivity(intent) }.isSuccess) return
        }
        if (app.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val nm = app.getSystemService(android.app.NotificationManager::class.java)
        nm.createNotificationChannel(
            android.app.NotificationChannel(
                "phone_screen",
                app.getString(R.string.channel_phone_screen),
                android.app.NotificationManager.IMPORTANCE_HIGH,
            ),
        )
        val pi = android.app.PendingIntent.getActivity(
            app, 4, intent,
            android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT,
        )
        nm.notify(
            7312,
            android.app.Notification
                .Builder(app, "phone_screen")
                .setSmallIcon(R.drawable.ic_tile)
                .setContentTitle(app.getString(R.string.second_screen_title))
                .setContentText(app.getString(R.string.second_screen_offer))
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build(),
        )
    }

    fun onFrame(deviceId: String, seq: UInt, data: ByteArray, key: Boolean, width: UInt, height: UInt) {
        val a = activity
        if (a == null || a.deviceId != deviceId) {
            // Llegan trozos sin pantalla abierta: que el PC pare.
            KushareLink.service?.stopScreenVideo(deviceId, MODE)
            return
        }
        a.offer(VideoChunk(seq, data, key, width.toInt(), height.toInt()))
    }

    fun onState(deviceId: String, active: Boolean, error: String, backend: String) {
        activity?.takeIf { it.deviceId == deviceId }?.onState(active, error, backend)
    }

    fun onStop(deviceId: String) {
        activity?.takeIf { it.deviceId == deviceId }?.let { a -> a.runOnUiThread { a.finish() } }
    }
}

class SecondScreenActivity : Activity(), SurfaceHolder.Callback {
    var deviceId: String = ""
        private set
    private lateinit var surfaceView: SurfaceView
    private lateinit var status: TextView
    private val queue = LinkedBlockingQueue<VideoChunk>(64)
    @Volatile private var decoderThread: Thread? = null
    @Volatile private var surfaceReady = false
    private var videoW = 0
    private var videoH = 0
    /** La última petición falló (se muestra el error): otra petición reintenta. */
    @Volatile private var failed = false

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        deviceId = intent.getStringExtra("device").orEmpty()
        if (deviceId.isEmpty() || KushareLink.service == null) return finish()
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        surfaceView = SurfaceView(this)
        root.addView(surfaceView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER))
        status = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 18f
            gravity = Gravity.CENTER
            text = getString(R.string.second_screen_waiting)
        }
        root.addView(status, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        setContentView(root)
        surfaceView.holder.addCallback(this)
        surfaceView.setOnTouchListener { _, e -> onTouch(e); true }
        hideSystemBars()
        SecondScreen.activity = this
    }

    private fun hideSystemBars() {
        window.decorView.post {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                window.insetsController?.let {
                    it.hide(WindowInsets.Type.systemBars())
                    it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                }
            } else {
                @Suppress("DEPRECATION")
                window.decorView.systemUiVisibility = (
                    android.view.View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                        android.view.View.SYSTEM_UI_FLAG_FULLSCREEN or
                        android.view.View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                        android.view.View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                        android.view.View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                        android.view.View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    )
            }
        }
    }

    /**
     * Otra petición con la ventana ya abierta (`singleTask`): tras un error
     * se vuelve a pedir el vídeo en lugar de quedarse con el mensaje; si ya
     * hay vídeo de ese PC, solo se trae al frente.
     */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val device = intent.getStringExtra("device").orEmpty()
        if (device.isEmpty() || (device == deviceId && !failed)) return
        setIntent(intent)
        failed = false
        if (device != deviceId) KushareLink.service?.stopScreenVideo(deviceId, SecondScreen.MODE)
        deviceId = device
        status.visibility = View.VISIBLE
        status.text = getString(R.string.second_screen_waiting)
        if (surfaceReady) requestVideo()
    }

    /** Pide el vídeo con el tamaño real de esta pantalla (en horizontal). */
    private fun requestVideo() {
        val b = screenBounds()
        val w = maxOf(b.width(), b.height())
        val h = minOf(b.width(), b.height())
        val output = intent.getStringExtra("output").orEmpty()
        KushareLink.service?.startScreenVideo(
            deviceId, SecondScreen.MODE, w.toUInt(), h.toUInt(),
            resources.displayMetrics.densityDpi.toUInt(), 1920u, 8_000_000u, 60u, output,
        )
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        surfaceReady = true
        startDecoder(holder)
        requestVideo()
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {}

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        surfaceReady = false
        stopDecoder()
    }

    internal fun offer(chunk: VideoChunk) {
        if (!queue.offer(chunk)) {
            // Cola llena: se vacía y se pide un fotograma clave.
            queue.clear()
            KushareLink.service?.sendScreenVideoAck(deviceId, SecondScreen.MODE, chunk.seq, true)
        }
    }

    fun onState(active: Boolean, error: String, backend: String) = runOnUiThread {
        when {
            error.isNotEmpty() -> {
                failed = true
                status.visibility = View.VISIBLE
                status.text = getString(R.string.second_screen_error, error)
            }
            !active -> finish()
            else -> Log.i(TAG, "segunda pantalla: $backend")
        }
    }

    private fun startDecoder(holder: SurfaceHolder) {
        val t = Thread({ decodeLoop(holder) }, "kushare-second")
        decoderThread = t
        t.start()
    }

    private fun stopDecoder() {
        decoderThread?.interrupt()
        runCatching { decoderThread?.join(500) }
        decoderThread = null
    }

    private fun decodeLoop(holder: SurfaceHolder) {
        var codec: MediaCodec? = null
        var w = 0
        var h = 0
        val info = MediaCodec.BufferInfo()
        val link = KushareLink.service
        try {
            while (!Thread.currentThread().isInterrupted && surfaceReady) {
                val chunk = queue.take()
                if (codec == null || chunk.width != w || chunk.height != h) {
                    if (!chunk.key) {
                        link?.sendScreenVideoAck(deviceId, SecondScreen.MODE, chunk.seq, true)
                        continue
                    }
                    runCatching { codec?.stop(); codec?.release() }
                    w = chunk.width
                    h = chunk.height
                    val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) format.setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
                    format.setInteger(MediaFormat.KEY_PRIORITY, 0)
                    codec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC).also {
                        it.configure(format, holder.surface, null, 0)
                        it.start()
                    }
                    runOnUiThread {
                        status.visibility = View.GONE
                        videoW = w
                        videoH = h
                        fitSurface()
                    }
                }
                val c = codec ?: continue
                val inIndex = c.dequeueInputBuffer(50_000)
                if (inIndex >= 0) {
                    val buf = c.getInputBuffer(inIndex)!!
                    buf.clear()
                    buf.put(chunk.data)
                    c.queueInputBuffer(inIndex, 0, chunk.data.size, SystemClock.elapsedRealtimeNanos() / 1000, 0)
                }
                // Se muestra todo lo que esté listo; siempre el último.
                while (true) {
                    val out = c.dequeueOutputBuffer(info, 0)
                    if (out < 0) break
                    c.releaseOutputBuffer(out, true)
                }
                link?.sendScreenVideoAck(deviceId, SecondScreen.MODE, chunk.seq, false)
            }
        } catch (_: InterruptedException) {
        } catch (e: Exception) {
            Log.w(TAG, "decodificador", e)
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
        }
    }

    /** El vídeo ocupa lo que cabe con su proporción (bandas negras si no coincide). */
    private fun fitSurface() {
        val parent = surfaceView.parent as View
        val pw = parent.width.toFloat()
        val ph = parent.height.toFloat()
        if (videoW == 0 || pw == 0f) return
        val scale = minOf(pw / videoW, ph / videoH)
        surfaceView.layoutParams = (surfaceView.layoutParams as FrameLayout.LayoutParams).apply {
            width = (videoW * scale).toInt()
            height = (videoH * scale).toInt()
        }
    }

    // --- Toques → ratón absoluto ---------------------------------------

    private var downAt = 0L
    private var downX = 0f
    private var downY = 0f
    private var pressed = false
    private var longPressed = false
    private var scrolling = false
    private var lastScrollY = 0f
    private var lastScrollX = 0f
    private val handler = Handler(Looper.getMainLooper())
    private val longPress = Runnable {
        // Mantener sin mover = clic derecho.
        longPressed = true
        send(downX, downY, press = 2u, release = 2u)
    }

    private fun send(x: Float, y: Float, press: UInt = 0u, release: UInt = 0u, sx: Float = 0f, sy: Float = 0f) {
        val nx = (x / surfaceView.width).coerceIn(0f, 1f)
        val ny = (y / surfaceView.height).coerceIn(0f, 1f)
        KushareLink.service?.sendPointerAbsolute(deviceId, nx, ny, press, release, sx, sy)
    }

    private fun onTouch(e: MotionEvent) {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downAt = SystemClock.uptimeMillis()
                downX = e.x
                downY = e.y
                pressed = false
                longPressed = false
                scrolling = false
                send(e.x, e.y)
                handler.postDelayed(longPress, 550)
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                // Dos dedos = desplazar (sin clic).
                handler.removeCallbacks(longPress)
                if (pressed) send(e.x, e.y, release = 1u)
                pressed = false
                scrolling = true
                lastScrollX = (e.getX(0) + e.getX(1)) / 2
                lastScrollY = (e.getY(0) + e.getY(1)) / 2
            }
            MotionEvent.ACTION_MOVE -> {
                if (scrolling && e.pointerCount >= 2) {
                    val cx = (e.getX(0) + e.getX(1)) / 2
                    val cy = (e.getY(0) + e.getY(1)) / 2
                    val step = 40f * resources.displayMetrics.density
                    val sy = (lastScrollY - cy) / step
                    val sx = (lastScrollX - cx) / step
                    if (abs(sy) >= 0.1f || abs(sx) >= 0.1f) {
                        send(cx, cy, sx = sx, sy = sy)
                        lastScrollX = cx
                        lastScrollY = cy
                    }
                    return
                }
                if (scrolling || longPressed) return
                val moved = hypot(e.x - downX, e.y - downY) > 12 * resources.displayMetrics.density
                if (moved && !pressed) {
                    // Arrastrar: se pulsa donde empezó y se mueve.
                    handler.removeCallbacks(longPress)
                    send(downX, downY, press = 1u)
                    pressed = true
                }
                send(e.x, e.y)
            }
            MotionEvent.ACTION_UP -> {
                handler.removeCallbacks(longPress)
                when {
                    scrolling || longPressed -> {}
                    pressed -> send(e.x, e.y, release = 1u)
                    else -> send(e.x, e.y, press = 1u, release = 1u)
                }
                pressed = false
            }
            MotionEvent.ACTION_CANCEL -> {
                handler.removeCallbacks(longPress)
                if (pressed) send(e.x, e.y, release = 1u)
                pressed = false
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    override fun onDestroy() {
        if (SecondScreen.activity === this) SecondScreen.activity = null
        KushareLink.service?.stopScreenVideo(deviceId, SecondScreen.MODE)
        stopDecoder()
        super.onDestroy()
    }
}
