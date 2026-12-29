package org.kushare.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Plugin opcional (apagado por defecto): estado del IQOS ILUMA vinculado con
 * este teléfono, que se manda a los PC como tarjeta de plugin.
 *
 * Usa el GATT de Android con `autoConnect`: el sistema se conecta solo cuando
 * el IQOS está cerca y encendido, sin escanear. Al conectar lee la batería
 * (y se suscribe a sus cambios), los usos y el firmware; los usos se vuelven a
 * leer cada [TELEMETRY_EVERY_MS] y al volver el holder al cargador. Solo
 * escribe en el IQOS cuando lo pide el usuario (ajustes y buscar). Protocolo: ver `kushare/plugins` (ingeniería inversa del
 * crate `iqos` e iQOS.js, comprobado con un ILUMA i PRIME).
 */
@SuppressLint("MissingPermission")
object IqosPlugin {
    private const val TAG = "IqosPlugin"
    private const val PREFS = "kushare"
    private const val KEY_ENABLED = "plugin_iqos"
    private const val ID = "iqos"
    private const val TELEMETRY_EVERY_MS = 30 * 60_000L
    private const val RECHECK_MS = 60_000L
    private const val SCP_TIMEOUT_MS = 3_000L
    /** Lecturas y suscripciones: Android avisa siempre, salvo que se cuelgue. */
    private const val GATT_TIMEOUT_MS = 8_000L

    private val BATTERY = UUID.fromString("f8a54120-b041-11e4-9be7-0002a5d5c51b")
    private val SCP = UUID.fromString("e16c6e20-b041-11e4-a4c3-0002a5d5c51b")
    private val MODEL = UUID.fromString("00002a24-0000-1000-8000-00805f9b34fb")
    private val CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    private val FIRMWARE_CHARGER = byteArrayOf(0x00, 0xC0.toByte(), 0x00, 0x00, 0x00, 0x00, 0x00)
    private val FIRMWARE_HOLDER = byteArrayOf(0x00, 0xC9.toByte(), 0x00, 0x00, 0x00, 0x00, 0x00)
    private val TELEMETRY = byteArrayOf(0x00, 0xC9.toByte(), 0x10, 0x02, 0x01, 0x01, 0x75, 0xD6.toByte())
    /** Canal del aviso «holder listo»: el único propio que se reenvía al PC. */
    const val CHANNEL = "iqos"
    private const val NOTIFICATION_ID = 7306
    private const val MIN_CHARGE_MS = 60_000L
    private const val READY_TIMEOUT_MS = 60 * 60_000L
    private const val HOLDER_BACK_MS = 3_000L
    /** Cuánto vibra «Buscar mi IQOS» si nadie lo para. */
    private const val FIND_MS = 30_000L

    data class Status(
        val enabled: Boolean = false,
        /** Nombre del IQOS vinculado, o null si no hay ninguno. */
        val device: String? = null,
        val connected: Boolean = false,
        val charger: Int? = null,
        val chargerMv: Int? = null,
        /** null = el holder no está en el cargador. */
        val holder: Int? = null,
        val uses: Int? = null,
        val days: Int? = null,
        val firmware: String? = null,
        val model: String = "",
        val readAt: Long? = null,
        /** Hora de reloj de la última lectura, para enseñarla. */
        val readClock: Long? = null,
        /** Releyendo todo (al conectar, cada media hora o con «Actualizar»). */
        val refreshing: Boolean = false,
        /** La última relectura terminó sin que el IQOS diera la batería. */
        val refreshFailed: Boolean = false,
        val error: String = "",
        /** «Buscar mi IQOS» vibrando. */
        val finding: Boolean = false,
        /** Ajustes (null = aún no leído o el modelo no lo tiene). */
        val settings: IqosProtocol.Settings = IqosProtocol.Settings(),
    ) {
        /**
         * Se sabe que el holder no está en el cargador: sin él no hay usos,
         * firmware del holder ni ajustes (esas consultas quedan sin respuesta).
         */
        val holderOut get() = charger != null && holder == null

        /**
         * El ILUMA i PRIME no da porcentajes intermedios del holder: 0
         * mientras carga y 100 al terminar (visto: 0 → 100 a los 5 min 42 s).
         */
        val holderCharging get() = holder == 0
    }

    val status = MutableStateFlow(Status())

    private lateinit var ctx: Context
    private val handler = Handler(Looper.getMainLooper())
    private var gatt: BluetoothGatt? = null
    private var firmwareCharger: String? = null

    private sealed interface Op {
        data class Read(val uuid: UUID) : Op
        data class Notify(val uuid: UUID) : Op
        data class Ask(val cmd: ByteArray) : Op
    }

    private val ops = ArrayDeque<Op>()
    private var refreshStarted = 0L
    /** Desde cuándo se ve cargar el holder. */
    private var chargingSince: Long? = null
    private var busy = false
    private val opTimeout = Runnable { done() }
    private val telemetry = Runnable { refresh() }
    private val findTimeout: Runnable = Runnable { find(false) }
    private val recheck = Runnable { connect() }
    private val holderBack = Runnable { refresh() }

    fun isEnabled(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, on: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, on).apply()
        if (on) start(context) else stop()
    }

    /** Lo llama [KushareService] al arrancar: no hace nada si está apagado. */
    fun start(context: Context) {
        ctx = context.applicationContext
        if (!isEnabled(ctx)) return
        handler.post {
            IqosHistory.load(ctx)
            status.value = status.value.copy(enabled = true)
            connect()
        }
    }

    fun stop() {
        handler.post {
            close()
            status.value = Status()
            publish()
        }
    }

    /** El enlace se acaba de abrir: volver a mandar las tarjetas. */
    fun republish() = handler.post { publish() }

    /** Un PC pulsó un botón de la tarjeta. */
    fun onAction(action: String) {
        when (action) {
            "refresh" -> handler.post { refresh() }
            "find" -> find(true)
            "find_stop" -> find(false)
        }
    }

    /** «Buscar mi IQOS»: hace vibrar el holder (se para solo a los 30 s). */
    fun find(on: Boolean): Boolean = handler.post {
        if (!status.value.connected) return@post
        handler.removeCallbacks(findTimeout)
        ops.add(Op.Ask(if (on) IqosProtocol.FIND_START else IqosProtocol.FIND_STOP))
        if (on) handler.postDelayed(findTimeout, FIND_MS)
        status.value = status.value.copy(finding = on)
        publish()
        next()
    }

    /** Cambia un ajuste (comandos de [IqosProtocol]) y lo vuelve a leer para confirmar. */
    fun change(setting: IqosProtocol.Setting, on: Boolean): Boolean = handler.post {
        if (!status.value.connected || status.value.holderOut) return@post
        setting.write(on).forEach { ops.add(Op.Ask(it)) }
        ops.add(Op.Ask(setting.read))
        next()
    }

    /** Cambia una opción de vibración (registro de 16 bits). */
    fun changeVibration(flag: Int, on: Boolean): Boolean = handler.post {
        val current = status.value.settings.vibration ?: return@post
        if (!status.value.connected) return@post
        val reg = if (on) current or flag else current and flag.inv()
        ops.add(Op.Ask(IqosProtocol.vibrationWrite(reg)))
        ops.add(Op.Ask(IqosProtocol.VIBRATION_READ))
        next()
    }

    private fun canUseBluetooth() =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            ctx.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    private fun bondedIqos(): BluetoothDevice? {
        val adapter = ctx.getSystemService(BluetoothManager::class.java)?.adapter ?: return null
        return runCatching {
            adapter.bondedDevices.firstOrNull { d ->
                val name = d.name?.uppercase() ?: ""
                name.contains("ILUMA") || name.contains("IQOS")
            }
        }.getOrNull()
    }

    private fun connect() {
        handler.removeCallbacks(recheck)
        if (!isEnabled(ctx) || gatt != null) return
        if (!canUseBluetooth()) {
            status.value = status.value.copy(error = ctx.getString(R.string.plugin_iqos_no_permission))
            publish()
            return
        }
        val device = bondedIqos()
        if (device == null) {
            // Se vuelve a mirar cada minuto (por si lo vinculan en Ajustes).
            status.value = status.value.copy(device = null, connected = false)
            publish()
            handler.postDelayed(recheck, RECHECK_MS)
            return
        }
        status.value = status.value.copy(device = device.name ?: "IQOS", error = "")
        publish()
        gatt = device.connectGatt(ctx, true, callback, BluetoothDevice.TRANSPORT_LE, 0, handler)
    }

    private fun close() {
        handler.removeCallbacks(recheck)
        handler.removeCallbacks(telemetry)
        handler.removeCallbacks(holderBack)
        handler.removeCallbacks(opTimeout)
        ops.clear()
        busy = false
        runCatching { gatt?.close() }
        gatt = null
    }

    private fun refresh() {
        val g = gatt
        if (g == null || !status.value.connected) {
            // Fuera de alcance: autoConnect ya está esperando. Si no hay
            // GATT (no estaba vinculado), volver a buscarlo.
            if (g == null) connect()
            return
        }
        enqueue(full = false)
    }

    private fun enqueue(full: Boolean) {
        if (status.value.refreshing) return
        refreshStarted = SystemClock.elapsedRealtime()
        status.value = status.value.copy(refreshing = true, refreshFailed = false)
        publish()
        if (full && status.value.model.isEmpty()) ops.add(Op.Read(MODEL))
        ops.add(Op.Read(BATTERY))
        if (full) {
            ops.add(Op.Notify(BATTERY))
            ops.add(Op.Notify(SCP))
        }
        ops.add(Op.Ask(TELEMETRY))
        if (status.value.firmware == null) {
            ops.add(Op.Ask(FIRMWARE_CHARGER))
            ops.add(Op.Ask(FIRMWARE_HOLDER))
        }
        // Ajustes: solo lecturas.
        IqosProtocol.Setting.entries.forEach { ops.add(Op.Ask(it.read)) }
        ops.add(Op.Ask(IqosProtocol.VIBRATION_READ))
        next()
    }

    private fun characteristic(uuid: UUID): BluetoothGattCharacteristic? =
        gatt?.services?.firstNotNullOfOrNull { it.getCharacteristic(uuid) }

    /** Solo `00 C0 …` lo contesta el cargador; lo demás es del holder. */
    private fun needsHolder(cmd: ByteArray) = cmd[1] != 0xC0.toByte()

    private fun next() {
        if (busy) return
        val g = gatt ?: return
        val op = ops.removeFirstOrNull() ?: run {
            val s = status.value
            if (s.refreshing) {
                status.value = s.copy(refreshing = false, refreshFailed = (s.readAt ?: 0L) < refreshStarted)
            }
            publish()
            return
        }
        if (op is Op.Ask && needsHolder(op.cmd) && status.value.holderOut) {
            next()
            return
        }
        busy = true
        handler.postDelayed(opTimeout, if (op is Op.Ask) SCP_TIMEOUT_MS else GATT_TIMEOUT_MS)
        val started =
            when (op) {
                is Op.Read -> characteristic(op.uuid)?.let { g.readCharacteristic(it) } ?: false
                is Op.Notify -> characteristic(op.uuid)?.let { c ->
                    g.setCharacteristicNotification(c, true)
                    val d = c.getDescriptor(CCCD) ?: return@let false
                    val value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        g.writeDescriptor(d, value) == BluetoothStatusCodes.SUCCESS
                    } else {
                        @Suppress("DEPRECATION")
                        d.value = value
                        @Suppress("DEPRECATION")
                        g.writeDescriptor(d)
                    }
                } ?: false
                is Op.Ask -> characteristic(SCP)?.let { c ->
                    // Con respuesta: el IQOS no contesta a las escrituras sin ella.
                    val type = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        g.writeCharacteristic(c, op.cmd, type) == BluetoothStatusCodes.SUCCESS
                    } else {
                        @Suppress("DEPRECATION")
                        c.value = op.cmd
                        c.writeType = type
                        @Suppress("DEPRECATION")
                        g.writeCharacteristic(c)
                    }
                } ?: false
            }
        if (!started) done()
    }

    /** Terminó la operación en curso (o falló): pasar a la siguiente. */
    private fun done() {
        handler.removeCallbacks(opTimeout)
        busy = false
        next()
    }

    private val callback =
        object : BluetoothGattCallback() {
            override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    this@IqosPlugin.status.value = this@IqosPlugin.status.value.copy(connected = true, error = "")
                    g.discoverServices()
                } else {
                    ops.clear()
                    busy = false
                    chargingSince = null
                    handler.removeCallbacks(telemetry)
                    handler.removeCallbacks(opTimeout)
                    handler.removeCallbacks(findTimeout)
                    this@IqosPlugin.status.value = this@IqosPlugin.status.value.copy(connected = false, finding = false, refreshing = false)
                    // autoConnect sigue esperando a que vuelva.
                }
                publish()
            }

            override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
                if (status != BluetoothGatt.GATT_SUCCESS) return
                // Con el MTU por defecto (23) las respuestas largas (la
                // telemetría, 40 bytes) llegan partidas: pedir uno mayor y
                // empezar al tenerlo (o enseguida si no lo da).
                if (!g.requestMtu(247)) startReads()
            }

            override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) = startReads()

            private fun startReads() {
                enqueue(full = true)
                handler.removeCallbacks(telemetry)
                handler.postDelayed(telemetry, TELEMETRY_EVERY_MS)
            }

            override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray, status: Int) {
                if (status == BluetoothGatt.GATT_SUCCESS) onValue(c.uuid, value)
                done()
            }

            @Deprecated("Android 12 y anteriores")
            override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
                @Suppress("DEPRECATION")
                onCharacteristicRead(g, c, c.value ?: ByteArray(0), status)
            }

            override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) = done()

            override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
                // La respuesta SCP llega como notificación; si la escritura
                // falló no llegará nada.
                if (status != BluetoothGatt.GATT_SUCCESS) done()
            }

            override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
                val wasOut = this@IqosPlugin.status.value.holderOut
                onValue(c.uuid, value)
                if (c.uuid == SCP && busy) done() else publish()
                // El holder acaba de volver: leer usos y ajustes, con un
                // margen para que el cargador hable con él.
                if (wasOut && this@IqosPlugin.status.value.holder != null) {
                    handler.removeCallbacks(holderBack)
                    handler.postDelayed(holderBack, HOLDER_BACK_MS)
                }
            }

            @Deprecated("Android 12 y anteriores")
            override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
                @Suppress("DEPRECATION")
                onCharacteristicChanged(g, c, c.value ?: ByteArray(0))
            }
        }

    private fun onValue(uuid: UUID, v: ByteArray) {
        val s = status.value
        status.value =
            when (uuid) {
                MODEL -> s.copy(model = String(v).trim { it <= ' ' })
                BATTERY -> IqosProtocol.battery(v)?.let { b ->
                    onHolder(b.holder)
                    s.copy(
                        charger = b.charger,
                        chargerMv = b.chargerMv,
                        holder = b.holder,
                        readAt = SystemClock.elapsedRealtime(),
                        readClock = System.currentTimeMillis(),
                        refreshFailed = false,
                    )
                } ?: s
                SCP -> {
                    IqosProtocol.firmware(v)?.let { fw ->
                        // Llegan en orden: primero el cargador, luego el holder.
                        if (v.size > 1 && v[1] == 0xC0.toByte()) firmwareCharger = fw
                        else if (firmwareCharger != null) {
                            return@let s.copy(firmware = "cargador $firmwareCharger · holder $fw")
                        }
                        null
                    } ?: IqosProtocol.telemetry(v)?.let { (uses, days) ->
                        if (uses != null) IqosHistory.onTotal(ctx, gatt?.device?.address, uses, System.currentTimeMillis())
                        s.copy(uses = uses ?: s.uses, days = days ?: s.days)
                    } ?: IqosProtocol.setting(v, s.settings)?.let { s.copy(settings = it) } ?: s
                }
                else -> s
            }
    }

    // --- Aviso «holder listo» ---------------------------------------------------

    /**
     * Al enchufar el cable, el holder marca 0 unos segundos y vuelve a 100:
     * solo cuenta como carga si duró al menos [MIN_CHARGE_MS].
     */
    private fun onHolder(holder: Int?) {
        val now = SystemClock.elapsedRealtime()
        val since = chargingSince
        when (holder) {
            0 -> if (since == null) chargingSince = now
            else -> {
                chargingSince = null
                if (holder == null) cancelReady()
                else if (holder == 100 && since != null && now - since >= MIN_CHARGE_MS) notifyReady()
            }
        }
    }

    /** Terminó de cargar el holder: avisar aquí y en los PC. */
    private fun notifyReady() {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, ctx.getString(R.string.channel_iqos), NotificationManager.IMPORTANCE_DEFAULT),
        )
        val open = ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)?.let {
            PendingIntent.getActivity(ctx, 6, it, PendingIntent.FLAG_IMMUTABLE)
        }
        val n =
            Notification.Builder(ctx, CHANNEL)
                .setSmallIcon(R.drawable.ic_tile)
                .setContentTitle(ctx.getString(R.string.plugin_iqos_ready_title))
                .setContentText(ctx.getString(R.string.plugin_iqos_ready_text))
                .setContentIntent(open)
                .setAutoCancel(true)
                .setTimeoutAfter(READY_TIMEOUT_MS)
                .build()
        // Sin permiso de notificaciones no sale nada: no es un error.
        runCatching { nm.notify(NOTIFICATION_ID, n) }
    }

    /** El holder salió del cargador: el aviso ya no hace falta. */
    private fun cancelReady() = ctx.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)

    // --- Tarjeta para los PC ----------------------------------------------------

    private fun publish() {
        if (!::ctx.isInitialized) return
        val json =
            if (!status.value.enabled) "[]"
            else JSONArray().put(
                JSONObject()
                    .put("id", ID)
                    .put("name", "IQOS")
                    .put("description", ctx.getString(R.string.plugin_iqos_detail))
                    .put("icon", "battery")
                    .put("enabled", true)
                    .put("running", true)
                    .put("cards", JSONArray().put(card())),
            ).toString()
        KushareLink.service?.publishPluginCards(json)
    }

    /** «actualizando…», «actualizado a las 22:05:12» o que no contestó. */
    fun freshness(context: Context, s: Status): String =
        when {
            s.refreshing || s.readClock == null -> context.getString(R.string.plugin_iqos_refreshing)
            s.refreshFailed -> context.getString(R.string.plugin_iqos_refresh_failed)
            else -> context.getString(
                R.string.plugin_iqos_refreshed,
                java.text.DateFormat.getTimeInstance(java.text.DateFormat.MEDIUM).format(java.util.Date(s.readClock)),
            )
        }

    private fun card(): JSONObject {
        val s = status.value
        val subtitle =
            when {
                s.error.isNotEmpty() -> s.error
                s.device == null -> ctx.getString(R.string.plugin_iqos_not_paired)
                s.connected -> "${ctx.getString(R.string.plugin_iqos_connected)} · ${freshness(ctx, s)}"
                s.readAt != null -> ctx.getString(
                    R.string.plugin_iqos_away_since,
                    ((SystemClock.elapsedRealtime() - s.readAt) / 60_000).toInt(),
                )
                else -> ctx.getString(R.string.plugin_iqos_away)
            }
        val widgets = JSONArray()
        fun value(label: String, text: String) = widgets.put(JSONObject().put("type", "value").put("label", label).put("text", text))
        fun gauge(label: String, percent: Int, text: String) =
            widgets.put(JSONObject().put("type", "gauge").put("label", label).put("percent", percent).put("text", text))
        s.charger?.let { c ->
            gauge(ctx.getString(R.string.plugin_iqos_charger), c, s.chargerMv?.let { "%.2f V".format(java.util.Locale("es"), it / 1000f) } ?: "")
            if (s.holderCharging) value(ctx.getString(R.string.plugin_iqos_holder), ctx.getString(R.string.plugin_iqos_holder_charging))
            else if (s.holder != null) gauge(ctx.getString(R.string.plugin_iqos_holder), s.holder, if (s.holder == 100) ctx.getString(R.string.plugin_iqos_holder_ready) else "")
            else value(ctx.getString(R.string.plugin_iqos_holder), ctx.getString(R.string.plugin_iqos_holder_out))
        }
        s.uses?.let { value(ctx.getString(R.string.plugin_iqos_uses), it.toString()) }
        if (s.uses != null) {
            val today = IqosSticks.today(IqosHistory.events.value, System.currentTimeMillis(), java.time.ZoneId.systemDefault())
            value(ctx.getString(R.string.iqos_today), today.toString())
        }
        s.firmware?.let { value(ctx.getString(R.string.plugin_iqos_firmware), it) }
        if (s.model.isNotEmpty()) value(ctx.getString(R.string.plugin_iqos_model), s.model)
        val st = s.settings
        fun status(label: Int, on: Boolean?) {
            if (on != null) widgets.put(JSONObject().put("type", "status").put("label", ctx.getString(label)).put("ok", on).put("text", ""))
        }
        status(R.string.plugin_iqos_brightness_high, st.brightnessHigh)
        status(R.string.plugin_iqos_flexpuff, st.flexPuff)
        status(R.string.plugin_iqos_eco, st.eco)
        status(R.string.plugin_iqos_autostart, st.autostart)
        status(R.string.plugin_iqos_pause, st.pause)
        fun button(id: String, label: Int) =
            widgets.put(JSONObject().put("type", "button").put("id", id).put("label", ctx.getString(label)))
        if (s.connected) {
            button("refresh", R.string.plugin_iqos_refresh)
            if (s.finding) button("find_stop", R.string.plugin_iqos_find_stop) else button("find", R.string.plugin_iqos_find)
        }
        return JSONObject()
            .put("id", ID)
            .put("title", s.device ?: "IQOS")
            .put("subtitle", subtitle)
            .put("icon", "battery")
            .put("available", s.connected)
            .put("widgets", widgets)
    }
}

/**
 * Comandos y respuestas del IQOS (separado para poder probarlo). Los de los
 * ajustes vienen del crate `iqos` 1.1.1 (ingeniería inversa comunitaria).
 */
object IqosProtocol {
    private fun b(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    val FIND_START = b(0x00, 0xC0, 0x45, 0x22, 0x01, 0x1E, 0x00, 0x00, 0xC3)
    val FIND_STOP = b(0x00, 0xC0, 0x45, 0x22, 0x00, 0x1E, 0x00, 0x00, 0xD5)

    /** Ajustes de sí/no: cómo leerlos y cómo escribirlos. */
    /**
     * [writable] = probado en un ILUMA i PRIME (v135.6.0): el IQOS confirma
     * el cambio al releerlo. El comando de FlexPuff lo ignora (ni contesta).
     */
    enum class Setting(
        val read: ByteArray,
        private val on: List<ByteArray>,
        private val off: List<ByteArray>,
        val writable: Boolean = true,
    ) {
        BRIGHTNESS_HIGH(
            b(0x00, 0xC0, 0x02, 0x23, 0xC3),
            listOf(b(0x00, 0xC0, 0x46, 0x23, 0x64, 0x00, 0x00, 0x00, 0x4F), b(0x00, 0xC0, 0x02, 0x23, 0xC3), b(0x00, 0xC9, 0x44, 0x24, 0x64, 0x00, 0x00, 0x00, 0x34)),
            listOf(b(0x00, 0xC0, 0x46, 0x23, 0x1E, 0x00, 0x00, 0x00, 0xE1), b(0x00, 0xC0, 0x02, 0x23, 0xC3), b(0x00, 0xC9, 0x44, 0x24, 0x1E, 0x00, 0x00, 0x00, 0x9A)),
        ),
        FLEXPUFF(
            b(0x00, 0xD2, 0x05, 0x22, 0x03, 0x00, 0x00, 0x00, 0x17),
            listOf(b(0x00, 0xD2, 0x45, 0x22, 0x03, 0x01, 0x00, 0x00, 0x0A)),
            listOf(b(0x00, 0xD2, 0x45, 0x22, 0x03, 0x00, 0x00, 0x00, 0x0A)),
            writable = false,
        ),
        ECO(
            b(0x00, 0xC9, 0x00, 0x25, 0xFB),
            listOf(b(0x00, 0xC9, 0x44, 0x25, 0x01, 0x00, 0x00, 0x00, 0x4D)),
            listOf(b(0x00, 0xC9, 0x44, 0x25, 0x00, 0x00, 0x00, 0x00, 0x5B)),
        ),
        AUTOSTART(
            b(0x00, 0xC9, 0x07, 0x24, 0x01, 0x00, 0x00, 0x00, 0x22),
            listOf(b(0x00, 0xC9, 0x47, 0x24, 0x01, 0x01, 0x00, 0x00, 0x3F)),
            listOf(b(0x00, 0xC9, 0x47, 0x24, 0x01, 0x00, 0x00, 0x00, 0x54)),
        ),
        PAUSE(
            b(0x00, 0xC9, 0x07, 0x24, 0x02, 0x00, 0x00, 0x00, 0x18),
            listOf(b(0x00, 0xC9, 0x47, 0x24, 0x02, 0x01, 0x00, 0x00, 0x05)),
            listOf(b(0x00, 0xC9, 0x47, 0x24, 0x02, 0x00, 0x00, 0x00, 0x6E)),
        ),
        ;

        fun write(value: Boolean) = if (value) on else off
    }

    data class Settings(
        val brightnessHigh: Boolean? = null,
        val flexPuff: Boolean? = null,
        val eco: Boolean? = null,
        val autostart: Boolean? = null,
        val pause: Boolean? = null,
        /** Registro de vibraciones ([VIB_HEATING_START]…). */
        val vibration: Int? = null,
    )

    const val VIB_HEATING_START = 0x0100
    const val VIB_STARTING_TO_USE = 0x1000
    const val VIB_PUFF_END = 0x0001
    const val VIB_MANUALLY_TERMINATED = 0x0010

    val VIBRATION_READ = b(0x00, 0xC9, 0x00, 0x23, 0xE9)

    fun vibrationWrite(reg: Int): ByteArray {
        var ck = 0x77
        if (reg and VIB_PUFF_END != 0) ck = ck xor 0x07
        if (reg and VIB_MANUALLY_TERMINATED != 0) ck = ck xor 0x70
        if (reg and VIB_HEATING_START != 0) ck = ck xor 0x15
        if (reg and VIB_STARTING_TO_USE != 0) ck = ck xor 0x57
        return b(0x00, 0xC9, 0x44, 0x23, 0x10, 0x00, (reg shr 8) and 0xFF, reg and 0xFF, ck)
    }

    private fun ByteArray.starts(vararg h: Int) = size >= h.size && h.indices.all { u8(it) == h[it] }

    /** Respuesta de lectura de un ajuste → ajustes actualizados (null si no es una). */
    fun setting(r: ByteArray, s: Settings): Settings? =
        when {
            r.size >= 5 && r.starts(0x00, 0xC0, 0x86, 0x23) -> when (r.u8(4)) {
                0x64 -> s.copy(brightnessHigh = true)
                0x1E -> s.copy(brightnessHigh = false)
                else -> null
            }
            r.size >= 6 && r.starts(0x00, 0x90, 0x85, 0x22, 0x03) -> s.copy(flexPuff = r.u8(5) == 1)
            r.size >= 5 && r.starts(0x00, 0x08, 0x84, 0x25) -> s.copy(eco = r.u8(4) == 1)
            r.size >= 6 && r.starts(0x00, 0x08, 0x87, 0x24, 0x01) -> s.copy(autostart = r.u8(5) == 1)
            r.size >= 6 && r.starts(0x00, 0x08, 0x87, 0x24, 0x02) -> s.copy(pause = r.u8(5) == 1)
            // Solo el formato del crate (0x10). El ILUMA i PRIME contesta
            // `00 08 84 23 03 00 00 00`: otro formato, sin comando de
            // escritura conocido; no se ofrece para no escribir a ciegas.
            r.size >= 8 && r.starts(0x00, 0x08, 0x84, 0x23, 0x10) -> s.copy(vibration = (r.u8(6) shl 8) or r.u8(7))
            r.size >= 5 && r.starts(0x00, 0x08, 0x84, 0x23) -> s
            else -> null
        }

    data class Battery(val charger: Int, val chargerMv: Int?, val holder: Int?)

    private fun ByteArray.u8(i: Int) = this[i].toInt() and 0xFF
    private fun ByteArray.u16(i: Int) = u8(i) or (u8(i + 1) shl 8)

    /** `[?, ?, % cargador, ?, mV (u16 LE), % holder]` (el último solo si está dentro). */
    fun battery(b: ByteArray): Battery? {
        if (b.size < 3) return null
        val mv = if (b.size >= 6) b.u16(4).takeIf { it in 2500..4500 } else null
        return Battery(b.u8(2).coerceAtMost(100), mv, if (b.size >= 7) b.u8(6).coerceAtMost(100) else null)
    }

    /** `00 C0|08 88 00 … [6].[7].[8]`. */
    fun firmware(r: ByteArray): String? =
        if (r.size >= 10 && r.u8(2) == 0x88 && r.u8(3) == 0x00) "v${r.u8(6)}.${r.u8(7)}.${r.u8(8)}" else null

    /** Telemetría: (usos, días). */
    fun telemetry(r: ByteArray): Pair<Int?, Int?>? {
        if (r.size < 6 || r.u8(2) != 0x90 || r.u8(4) != 0x01 || r.u8(5) != 0x01) return null
        val blocks = (r.u8(3) - 2).coerceAtLeast(0) / 8
        var uses: Int? = null
        var days: Int? = null
        for (i in 0 until blocks) {
            val at = 6 + i * 8
            if (at + 8 > r.size) break
            when (r.u8(at + 7)) {
                0x8E -> uses = r.u16(at + 4)
                0x17 -> days = r.u16(at + 4)
            }
        }
        return uses to days
    }
}
