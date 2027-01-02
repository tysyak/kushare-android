//! Puente UniFFI del enlace persistente (`kushare_link`) para Android: el
//! mismo protocolo, emparejado, persistencia y sincronización que usa el
//! escritorio. Kotlin aporta lo que es específico de Android:
//! descubrimiento mDNS (`NsdManager`, se informa con
//! [`LinkService::note_sighting`]), los sockets Bluetooth
//! ([`LinkService::accept_bt`] / [`LinkService::connect_bt`]), la captura
//! de notificaciones (`NotificationListenerService` →
//! [`LinkService::post_local_notification`]) y mostrarlas
//! ([`LinkCallback::on_notification_posted`]). Las reconexiones por TCP las
//! hace el propio Rust.

use kushare_link::{
    ConnectIntent, DialFuture, Dialer, Direction, LinkConfig, LinkEvent, LinkManager, LinkStream,
    LocalDevice, NotificationAction, NotificationData, PeerRecord, Transport,
};
use std::net::SocketAddr;
use std::path::PathBuf;
use std::sync::Arc;
use std::time::Duration;
use tokio::net::{TcpListener, TcpStream};

use crate::bt_bridge::{ByteStreamIo, CallbackStream};
use crate::features::{
    self, MobileAudioOutput, MobileBattery, MobileCallLogEntry, MobileCamera, MobileContact,
    MobileContactPhoto, MobilePhoto, MobilePlayer, MobileSms, MobileSmsThread, SharedCache,
};
use crate::{MobileError, RUNTIME};
use kushare_link::pb::{self, feature::Kind as F};

#[derive(Debug, Clone, uniffi::Record)]
pub struct MobileAction {
    pub id: String,
    pub label: String,
    pub is_reply: bool,
}

/// Notificación de ESTE teléfono, para reenviar.
#[derive(Debug, Clone, uniffi::Record)]
pub struct MobileNotification {
    pub key: String,
    pub app_id: String,
    pub app_name: String,
    pub title: String,
    pub text: String,
    pub timestamp_ms: i64,
    pub icon_png: Option<Vec<u8>>,
    pub actions: Vec<MobileAction>,
}

/// Notificación de un peer, lista para mostrarse.
#[derive(Debug, Clone, uniffi::Record)]
pub struct MobileRemoteNotification {
    pub device_id: String,
    pub device_name: String,
    pub key: String,
    pub app_id: String,
    pub app_name: String,
    pub title: String,
    pub text: String,
    pub timestamp_ms: i64,
    pub icon_path: Option<String>,
    pub actions: Vec<MobileAction>,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct MobileApp {
    pub app_id: String,
    pub name: String,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct MobilePeer {
    pub device_id: String,
    pub device_name: String,
    pub device_kind: String,
    pub connected: bool,
    pub transport: Option<String>,
    /// Enlace de datos por Wi-Fi abierto ahora (modo híbrido), si hay.
    pub bulk_transport: Option<String>,
    /// El PC comprobó que nos alcanza por Wi-Fi (modo híbrido listo).
    pub wifi_ready: bool,
    pub bt_address: Option<String>,
    /// ¿Se reenvían las notificaciones del teléfono a este peer?
    pub outgoing_enabled: bool,
    /// ¿Se muestran en el teléfono las notificaciones del peer?
    pub incoming_enabled: bool,
    pub outgoing_blocked: Vec<String>,
    pub incoming_blocked: Vec<String>,
    pub peer_apps: Vec<MobileApp>,
}

/// Eventos del enlace hacia Kotlin. Se llaman desde hilos del runtime de
/// Rust (no el hilo principal de Android).
/// Progreso de [`LinkService::send_files`].
#[uniffi::export(callback_interface)]
pub trait FileProgress: Send + Sync {
    /// Archivo `index` (desde 1) de `count`: `sent` de `total` bytes.
    fn on_progress(&self, index: u32, count: u32, sent: u64, total: u64);
}

#[uniffi::export(callback_interface)]
pub trait LinkCallback: Send + Sync {
    /// El PC subió un archivo con el explorador (para avisar a la galería).
    fn on_file_received(&self, path: String);
    fn on_pairing_requested(
        &self,
        device_id: String,
        device_name: String,
        pin: String,
        initiated_locally: bool,
    );
    fn on_pairing_finished(&self, device_id: String, device_name: String, accepted: bool);
    /// Cambió algo de la lista de peers (conexión, configuración, …).
    fn on_peers_changed(&self);
    fn on_notification_posted(&self, notification: MobileRemoteNotification);
    fn on_notification_removed(&self, device_id: String, key: String);
    /// El peer descartó el espejo de una notificación del teléfono:
    /// cancelar la original.
    fn on_dismiss_local(&self, device_id: String, key: String);
    fn on_action_requested(&self, device_id: String, key: String, action_id: String);
    fn on_reply_requested(&self, device_id: String, key: String, action_id: String, text: String);

    // --- Funciones extra (ver `features.rs`) ---
    fn on_peer_battery(&self, device_id: String, battery: MobileBattery);
    fn on_peer_players(&self, device_id: String, players: Vec<MobilePlayer>);
    fn on_peer_audio_outputs(
        &self,
        device_id: String,
        selectable: bool,
        outputs: Vec<MobileAudioOutput>,
    );
    /// El peer pide controlar un reproductor del teléfono (`player_id`
    /// vacío = todos). `action`: play-pause|play|pause|next|previous|stop.
    fn on_media_command(&self, device_id: String, player_id: String, action: String);
    fn on_set_audio_output(&self, device_id: String, output_id: String);
    /// `mode`: normal|vibrate|silent.
    fn on_set_ringer(&self, device_id: String, mode: String);
    /// `action`: answer|reject|hangup|mute|unmute.
    fn on_call_command(&self, device_id: String, action: String);
    /// Responder con [`LinkService::send_photo_list`]. `have_thumbnails`:
    /// ids cuya miniatura ya tiene el PC (mandarlas sin miniatura).
    fn on_photo_list_request(
        &self,
        device_id: String,
        request_id: u64,
        offset: u32,
        limit: u32,
        have_thumbnails: Vec<String>,
    );
    /// Responder con [`LinkService::send_photo_data`] (uno o varios trozos
    /// de como mucho `chunk_size` bytes). `background`: precarga, mandarla
    /// con `background = true` para no frenar el resto del enlace.
    fn on_photo_request(
        &self,
        device_id: String,
        request_id: u64,
        photo_id: String,
        chunk_size: u32,
        background: bool,
    );
    /// El PC copió texto: ponerlo en el portapapeles del teléfono.
    fn on_clipboard(&self, device_id: String, text: String);
    /// Responder con [`LinkService::send_sms_threads`].
    fn on_sms_threads_request(&self, device_id: String, request_id: u64, offset: u32, limit: u32);
    /// Responder con [`LinkService::send_sms_messages`].
    fn on_sms_messages_request(
        &self,
        device_id: String,
        request_id: u64,
        thread_id: String,
        limit: u32,
        before_ms: i64,
    );
    /// Mandar un SMS; responder con [`LinkService::send_command_result`].
    fn on_send_sms(&self, device_id: String, request_id: u64, address: String, body: String);
    /// Responder con [`LinkService::send_call_log`].
    fn on_call_log_request(&self, device_id: String, request_id: u64, limit: u32);
    /// Responder con [`LinkService::send_contacts`].
    fn on_contacts_request(&self, device_id: String, request_id: u64);
    /// Miniaturas de las fotos de contacto con estas claves; responder con
    /// [`LinkService::send_contact_photos`].
    fn on_contact_photos_request(&self, device_id: String, request_id: u64, keys: Vec<String>);
    /// Llamar; responder con [`LinkService::send_command_result`].
    fn on_dial(&self, device_id: String, request_id: u64, number: String);
    /// Responder con [`LinkService::send_active_notifications`].
    fn on_active_notifications_request(
        &self,
        device_id: String,
        request_id: u64,
        have_icons: Vec<String>,
    );
    /// Responder con [`LinkService::send_wallpaper`].
    fn on_wallpaper_request(&self, device_id: String, request_id: u64, max_size: u32);
    /// Borrar la foto; responder con [`LinkService::send_command_result`].
    fn on_photo_delete(&self, device_id: String, request_id: u64, photo_id: String);
    /// Sonar para que encuentren el teléfono (`ring = false`: parar).
    fn on_find_phone(&self, device_id: String, ring: bool);
    /// Lista de cámaras; responder con [`LinkService::send_cameras`].
    fn on_cameras_request(&self, device_id: String, request_id: u64);
    /// Usar la cámara como webcam del PC: mandar fotogramas con
    /// [`LinkService::send_webcam_frame`] hasta `on_webcam_stop`.
    fn on_webcam_start(
        &self,
        device_id: String,
        camera_id: String,
        width: u32,
        height: u32,
        fps: u32,
        quality: u32,
    );
    fn on_webcam_stop(&self, device_id: String);
    /// El PC ya mostró el fotograma `seq` (control de flujo).
    fn on_webcam_ack(&self, device_id: String, seq: u32);
    /// Abrir el escáner de QR.
    fn on_qr_scan(&self, device_id: String);
    /// Mandar el micrófono al PC con [`LinkService::send_mic_audio`] hasta
    /// `on_mic_stop`. `adpcm`: comprimido (solo hay Bluetooth).
    fn on_mic_start(&self, device_id: String, rate: u32, adpcm: bool);
    fn on_mic_stop(&self, device_id: String);
    /// Tonos DTMF en la llamada en curso; responder con
    /// [`LinkService::send_command_result`].
    fn on_dtmf(&self, device_id: String, request_id: u64, digits: String);
    /// El PC comparte su internet con una red Wi-Fi propia: ofrecer
    /// conectarse a ella.
    fn on_wifi_network(&self, device_id: String, ssid: String, password: String);
    /// El PC comparte su internet por el cable USB: abrir la VPN y
    /// conectarse a `127.0.0.1:port` (ya hay `adb reverse`), mandando antes
    /// `token`. Responder con [`LinkService::report_usb_tether`].
    fn on_usb_tether(&self, device_id: String, port: u32, token: Vec<u8>);
    /// El PC dejó de compartir internet por USB: cerrar la VPN.
    fn on_usb_tether_stop(&self, device_id: String);
    /// Tarjetas de los plugins del PC (JSON de `kushare_plugin::PluginInfo`,
    /// lista). Los botones se pulsan con [`LinkService::send_plugin_action`].
    fn on_plugin_cards(&self, device_id: String, json: String);
    /// El PC pulsó el botón `action` de la tarjeta `card` de un plugin de
    /// este teléfono.
    fn on_plugin_action(&self, device_id: String, plugin: String, card: String, action: String);

    // --- Control remoto y pantallas (0.10) ---
    /// El PC pulsa una tecla o escribe en el teléfono. `key`: «lock-screen»
    /// (bloquear), «back», «home-screen», «recents», «enter», «backspace»…
    fn on_key_input(&self, device_id: String, key: String, text: String, modifiers: Vec<String>);
    /// El PC toca la pantalla del teléfono (coordenadas 0..1). `action`:
    /// down|move|up|tap|long-press|scroll (`dx`/`dy` en fracción de pantalla).
    fn on_touch_input(&self, device_id: String, action: String, x: f32, y: f32, dx: f32, dy: f32);
    /// Empieza un vídeo de pantalla. `mode` «phone»: el PC quiere ver esta
    /// pantalla (mandarla con [`LinkService::send_screen_video`]).
    #[allow(clippy::too_many_arguments)]
    fn on_screen_video_start(
        &self,
        device_id: String,
        mode: String,
        width: u32,
        height: u32,
        dpi: u32,
        max_size: u32,
        bitrate: u32,
        fps: u32,
        output: String,
    );
    fn on_screen_video_stop(&self, device_id: String, mode: String);
    /// Un trozo H.264 (Annex-B) del vídeo del PC («second»). Confirmarlo con
    /// [`LinkService::send_screen_video_ack`] al mostrarlo.
    #[allow(clippy::too_many_arguments)]
    fn on_screen_video(
        &self,
        device_id: String,
        mode: String,
        seq: u32,
        data: Vec<u8>,
        keyframe: bool,
        width: u32,
        height: u32,
    );
    /// El PC ya mostró el trozo `seq` del vídeo del teléfono.
    fn on_screen_video_ack(&self, device_id: String, mode: String, seq: u32, want_keyframe: bool);
    #[allow(clippy::too_many_arguments)]
    fn on_screen_video_state(
        &self,
        device_id: String,
        mode: String,
        active: bool,
        error: String,
        width: u32,
        height: u32,
        backend: String,
    );
}

const TCP_DIAL_TIMEOUT: Duration = Duration::from_secs(4);

/// Reconexión por TCP desde Rust (Bluetooth lo maneja Kotlin, que es quien
/// puede abrir un `BluetoothSocket`).
struct TcpDialer;

impl Dialer for TcpDialer {
    fn dial(&self, peer: PeerRecord) -> DialFuture {
        Box::pin(async move {
            let addr: SocketAddr = peer
                .last_tcp_addr
                .as_deref()
                .and_then(|a| a.parse().ok())
                .ok_or_else(|| {
                    anyhow::anyhow!("{} no tiene dirección Wi-Fi conocida", peer.device_name)
                })?;
            let stream = tokio::time::timeout(TCP_DIAL_TIMEOUT, TcpStream::connect(addr))
                .await
                .map_err(|_| anyhow::anyhow!("tiempo agotado conectando a {addr}"))??;
            Ok((
                Box::new(stream) as Box<dyn LinkStream>,
                Transport::Tcp(addr),
            ))
        })
    }
}

fn dir(outgoing: bool) -> Direction {
    if outgoing {
        Direction::Outgoing
    } else {
        Direction::Incoming
    }
}

fn actions_from(actions: Vec<NotificationAction>) -> Vec<MobileAction> {
    actions
        .into_iter()
        .map(|a| MobileAction {
            id: a.id,
            label: a.label,
            is_reply: a.is_reply,
        })
        .collect()
}

#[derive(uniffi::Object)]
pub struct LinkService {
    manager: LinkManager,
    /// Último estado local publicado (se reenvía a cada peer que conecta).
    cache: SharedCache,
    /// Tareas de fondo (eventos, reconexión, listener TCP), para poder
    /// detenerlas en [`LinkService::shutdown`].
    tasks: std::sync::Mutex<Vec<tokio::task::AbortHandle>>,
    /// PCs que comprobaron que nos alcanzan por Wi-Fi (`LanStatus`).
    wifi_ready: WifiReady,
    /// Predictor IMA-ADPCM del micrófono (solo Bluetooth).
    mic_adpcm: std::sync::Mutex<kushare_core::audio::AdpcmState>,
    /// Archivos enviados esperando su `FileDone`.
    files: Arc<kushare_link::files::FileSender>,
    /// Explorador de archivos del teléfono (apagado hasta `set_file_access`).
    fs: Arc<kushare_link::fs::FsServer>,
}

type WifiReady = Arc<std::sync::Mutex<std::collections::HashSet<String>>>;

#[uniffi::export]
impl LinkService {
    /// Abre (o crea) la identidad y los peers en `config_dir`, guarda los
    /// iconos recibidos en `cache_dir`, y empieza a entregar eventos por
    /// `callback` y a reconectar por TCP con los peers emparejados.
    #[uniffi::constructor]
    pub fn new(
        config_dir: String,
        cache_dir: String,
        device_name: String,
        callback: Box<dyn LinkCallback>,
    ) -> Result<Arc<Self>, MobileError> {
        Self::new_with_kind(config_dir, cache_dir, device_name, "android".into(), callback)
    }

    /// Como [`LinkService::new`], pero diciendo qué es este dispositivo
    /// (`kind`: "android", "ios"…). El PC decide por él qué ofrece: a un
    /// "android" le pide SMS, fotos, llamadas…; a un "ios", no (iOS no deja
    /// leerlos), y tampoco le manda acciones ni respuestas a notificaciones.
    #[uniffi::constructor]
    pub fn new_with_kind(
        config_dir: String,
        cache_dir: String,
        device_name: String,
        kind: String,
        callback: Box<dyn LinkCallback>,
    ) -> Result<Arc<Self>, MobileError> {
        let _guard = RUNTIME.enter();
        let capabilities = if kind == "android" {
            vec![
                "notifications".into(),
                "notification-dismiss".into(),
                "notification-actions".into(),
                "notification-reply".into(),
            ]
        } else {
            vec!["notifications".into(), "notification-dismiss".into()]
        };
        let (manager, mut events) = LinkManager::open(
            &PathBuf::from(config_dir),
            &PathBuf::from(cache_dir),
            LocalDevice {
                name: device_name,
                kind,
                bt_address: None, // ni Android ni iOS dejan leer la MAC propia
                capabilities,
            },
            LinkConfig::mobile(),
        )?;

        let names = manager.clone();
        let cache = SharedCache::default();
        let events_cache = cache.clone();
        let wifi_ready = WifiReady::default();
        let events_ready = wifi_ready.clone();
        let files = Arc::new(kushare_link::files::FileSender::new());
        let events_files = files.clone();
        let fs = Arc::new(kushare_link::fs::FsServer::new(files.clone()));
        let events_fs = fs.clone();
        let events_task = RUNTIME.spawn(async move {
            while let Some(event) = events.recv().await {
                if let LinkEvent::Feature {
                    device_id,
                    feature: pb::Feature { kind: Some(kind) },
                } = &event
                {
                    // Confirmaciones de archivos enviados desde aquí.
                    if let F::FileDone(done) = kind {
                        events_files.on_done(done);
                        continue;
                    }
                    // Explorador de archivos (en orden: los trozos de una
                    // subida no pueden adelantarse).
                    if let Some(received) = events_fs.on_feature(&names, device_id, kind).await {
                        if let Some(r) = received {
                            callback.on_file_received(r.path.to_string_lossy().into_owned());
                        }
                        continue;
                    }
                }
                dispatch(&*callback, &names, &events_cache, &events_ready, event);
            }
        });
        let reconnect = manager.clone();
        let reconnect_task = RUNTIME.spawn(async move { reconnect.run_reconnect(TcpDialer).await });
        Ok(Arc::new(Self {
            manager,
            cache,
            wifi_ready,
            mic_adpcm: Default::default(),
            files,
            fs,
            tasks: std::sync::Mutex::new(vec![
                events_task.abort_handle(),
                reconnect_task.abort_handle(),
            ]),
        }))
    }

    pub fn device_id(&self) -> String {
        self.manager.device_id().to_string()
    }

    /// Escucha conexiones del enlace en `port` (si está ocupado, en uno
    /// libre). Devuelve el puerto real, para anunciarlo por mDNS; también
    /// se manda en el `Hello` para que el PC pueda reconectar sin escanear.
    pub async fn start_tcp_listener(&self, port: u16) -> Result<u16, MobileError> {
        let manager = self.manager.clone();
        let port = RUNTIME
            .spawn(async move {
                let listener = match TcpListener::bind(("0.0.0.0", port)).await {
                    Ok(listener) => listener,
                    Err(_) if port != 0 => TcpListener::bind(("0.0.0.0", 0)).await?,
                    Err(err) => return Err(err.into()),
                };
                let port = listener.local_addr()?.port();
                manager.set_tcp_port(port);
                let task = tokio::spawn(async move {
                    loop {
                        let Ok((stream, addr)) = listener.accept().await else {
                            continue;
                        };
                        let manager = manager.clone();
                        tokio::spawn(async move {
                            let _ = manager.accept(stream, Transport::Tcp(addr)).await;
                        });
                    }
                });
                anyhow::Ok((port, task.abort_handle()))
            })
            .await
            .map_err(|e| anyhow::anyhow!("tarea interrumpida: {e}"))??;
        let (port, task) = port;
        self.tasks.lock().expect("mutex envenenado").push(task);
        Ok(port)
    }

    /// El peer `device_id` se anuncia por mDNS en `host:port`.
    pub fn note_sighting(&self, device_id: String, host: String, port: u16) {
        if let Ok(ip) = host.parse() {
            self.manager
                .note_sighting(&device_id, SocketAddr::new(ip, port));
        }
    }

    /// Empareja con un peer visible en `host:port`. Vuelve cuando termina
    /// (tras confirmar el PIN en ambos lados) o falla.
    pub async fn pair_tcp(&self, host: String, port: u16) -> Result<String, MobileError> {
        let manager = self.manager.clone();
        let id = RUNTIME
            .spawn(async move {
                let ip: std::net::IpAddr = host.parse()?;
                let addr = SocketAddr::new(ip, port);
                let stream = tokio::time::timeout(TCP_DIAL_TIMEOUT, TcpStream::connect(addr))
                    .await
                    .map_err(|_| anyhow::anyhow!("tiempo agotado conectando a {addr}"))??;
                manager
                    .connect(stream, Transport::Tcp(addr), ConnectIntent::Pair)
                    .await
            })
            .await
            .map_err(|e| anyhow::anyhow!("tarea interrumpida: {e}"))??;
        Ok(id)
    }

    /// Atiende una conexión RFCOMM entrante ya aceptada por Kotlin.
    pub async fn accept_bt(
        &self,
        io: Box<dyn ByteStreamIo>,
        address: String,
    ) -> Result<String, MobileError> {
        let manager = self.manager.clone();
        let id = RUNTIME
            .spawn(async move {
                let stream = CallbackStream::new(io);
                manager.accept(stream, Transport::Bluetooth(address)).await
            })
            .await
            .map_err(|e| anyhow::anyhow!("tarea interrumpida: {e}"))??;
        Ok(id)
    }

    /// Reconecta con un peer emparejado por un `BluetoothSocket` que Kotlin
    /// ya conectó.
    pub async fn connect_bt(
        &self,
        io: Box<dyn ByteStreamIo>,
        address: String,
    ) -> Result<String, MobileError> {
        let manager = self.manager.clone();
        let id = RUNTIME
            .spawn(async move {
                let stream = CallbackStream::new(io);
                manager
                    .connect(
                        stream,
                        Transport::Bluetooth(address),
                        ConnectIntent::Reconnect,
                    )
                    .await
            })
            .await
            .map_err(|e| anyhow::anyhow!("tarea interrumpida: {e}"))??;
        Ok(id)
    }

    /// Empareja (con PIN) por un `BluetoothSocket` que Kotlin ya conectó al
    /// servicio RFCOMM del enlace. Para redes que aíslan a los clientes
    /// entre sí, donde el Wi-Fi no sirve.
    pub async fn pair_bt(
        &self,
        io: Box<dyn ByteStreamIo>,
        address: String,
    ) -> Result<String, MobileError> {
        let manager = self.manager.clone();
        let id = RUNTIME
            .spawn(async move {
                let stream = CallbackStream::new(io);
                manager
                    .connect(stream, Transport::Bluetooth(address), ConnectIntent::Pair)
                    .await
            })
            .await
            .map_err(|e| anyhow::anyhow!("tarea interrumpida: {e}"))??;
        Ok(id)
    }

    /// Apaga el enlace: cierra todas las conexiones y detiene la escucha, la
    /// reconexión y los eventos. Los peers emparejados se conservan. Tras
    /// esto el objeto no sirve; crear otro `LinkService` para volver a
    /// encender.
    pub fn shutdown(&self) {
        for task in self.tasks.lock().expect("mutex envenenado").drain(..) {
            task.abort();
        }
        self.manager.disconnect_all();
    }

    /// Reintentar ya la reconexión por Wi-Fi (p. ej. al volver la red), sin
    /// esperar al backoff.
    pub fn wake_reconnect(&self) {
        self.manager.wake_reconnect();
    }

    pub fn respond_pairing(&self, device_id: String, accept: bool) -> bool {
        self.manager.respond_pairing(&device_id, accept)
    }

    pub fn unpair(&self, device_id: String) -> Result<(), MobileError> {
        let _guard = RUNTIME.enter();
        Ok(self.manager.unpair(&device_id)?)
    }

    /// `outgoing`: true = teléfono → peer; false = peer → teléfono.
    pub fn set_direction(
        &self,
        device_id: String,
        outgoing: bool,
        enabled: bool,
    ) -> Result<(), MobileError> {
        Ok(self
            .manager
            .set_direction(&device_id, dir(outgoing), enabled)?)
    }

    pub fn set_app_blocked(
        &self,
        device_id: String,
        outgoing: bool,
        app_id: String,
        blocked: bool,
    ) -> Result<(), MobileError> {
        Ok(self
            .manager
            .set_app_blocked(&device_id, dir(outgoing), &app_id, blocked)?)
    }

    pub fn post_local_notification(&self, notification: MobileNotification) {
        self.manager
            .post_local_notification(notification_data(notification));
    }

    pub fn remove_local_notification(&self, key: String) {
        self.manager.remove_local_notification(&key);
    }

    pub fn dismiss_remote_notification(&self, device_id: String, key: String) {
        self.manager.dismiss_remote_notification(&device_id, &key);
    }

    pub fn invoke_remote_action(&self, device_id: String, key: String, action_id: String) {
        self.manager
            .invoke_remote_action(&device_id, &key, &action_id);
    }

    pub fn reply_remote(&self, device_id: String, key: String, action_id: String, text: String) {
        self.manager
            .reply_remote(&device_id, &key, &action_id, &text);
    }

    pub fn is_connected(&self, device_id: String) -> bool {
        self.manager.is_connected(&device_id)
    }

    pub fn peers(&self) -> Vec<MobilePeer> {
        self.manager
            .peers()
            .into_iter()
            .map(|p| MobilePeer {
                wifi_ready: p.bulk_transport.is_some()
                    || self
                        .wifi_ready
                        .lock()
                        .expect("mutex envenenado")
                        .contains(&p.device_id),
                bt_address: p.bt_address,
                device_id: p.device_id,
                device_name: p.device_name,
                device_kind: p.device_kind,
                connected: p.connected,
                transport: p.transport,
                bulk_transport: p.bulk_transport,
                outgoing_enabled: p.outgoing_enabled,
                incoming_enabled: p.incoming_enabled,
                outgoing_blocked: p.outgoing_blocked,
                incoming_blocked: p.incoming_blocked,
                peer_apps: p
                    .peer_apps
                    .into_iter()
                    .map(|(app_id, name)| MobileApp { app_id, name })
                    .collect(),
            })
            .collect()
    }

    // --- Funciones extra: estado local del teléfono --------------------

    pub fn publish_battery(&self, battery: MobileBattery) {
        let b = pb::BatteryStatus {
            present: battery.present,
            percent: battery.percent.min(100),
            charging: battery.charging,
        };
        features::publish(&self.manager, &self.cache, F::Battery(b));
    }

    pub fn publish_players(&self, players: Vec<MobilePlayer>) {
        let players = pb::MediaPlayers {
            players: players.into_iter().map(features::player_to_pb).collect(),
        };
        features::publish(&self.manager, &self.cache, F::MediaPlayers(players));
    }

    pub async fn send_cameras(
        &self,
        device_id: String,
        request_id: u64,
        cameras: Vec<MobileCamera>,
        error: String,
    ) -> Result<(), MobileError> {
        let cameras = cameras
            .into_iter()
            .map(|c| pb::CameraInfo {
                id: c.id,
                facing: c.facing,
                megapixels: c.megapixels,
                focal_mm: c.focal_mm,
                logical: c.logical,
                infrared: c.infrared,
                monochrome: c.monochrome,
            })
            .collect();
        self.reply(
            &device_id,
            F::Cameras(pb::Cameras {
                request_id,
                cameras,
                error,
            }),
        )
        .await
    }

    /// Un fotograma de la webcam. Solo por el enlace de datos Wi-Fi: si no
    /// lo hay, no se manda (por Bluetooth no cabe) y devuelve `false`.
    pub fn send_webcam_frame(
        &self,
        device_id: String,
        seq: u32,
        jpeg: Vec<u8>,
        rotation: u32,
        mirror: bool,
    ) -> bool {
        if !self.manager.has_bulk(&device_id) {
            return false;
        }
        self.manager.send_feature(
            &device_id,
            pb::Feature {
                kind: Some(F::WebcamFrame(pb::WebcamFrame {
                    seq,
                    jpeg,
                    rotation,
                    mirror,
                })),
            },
        );
        true
    }

    /// Estado de la webcam para el PC que la pidió.
    pub fn report_webcam_state(
        &self,
        device_id: String,
        active: bool,
        camera_id: String,
        error: String,
    ) {
        self.manager.send_feature(
            &device_id,
            pb::Feature {
                kind: Some(F::WebcamState(pb::WebcamState {
                    active,
                    camera_id,
                    error,
                })),
            },
        );
    }

    /// Un bloque de micrófono (PCM de 16 bits LE, mono). Con `adpcm` se
    /// comprime aquí (IMA-ADPCM) para que quepa por Bluetooth. Devuelve si
    /// hay enlace de datos Wi-Fi (sin él, conviene pasar a ADPCM).
    pub fn send_mic_audio(&self, device_id: String, seq: u32, pcm: Vec<u8>, adpcm: bool) -> bool {
        let bulk = self.manager.has_bulk(&device_id);
        let data = if adpcm {
            let samples: Vec<i16> = pcm
                .as_chunks::<2>()
                .0
                .iter()
                .map(|&b| i16::from_le_bytes(b))
                .collect();
            let mut state = self.mic_adpcm.lock().expect("mutex envenenado");
            kushare_core::audio::adpcm_encode(&mut state, &samples)
        } else {
            pcm
        };
        self.manager.send_feature(
            &device_id,
            pb::Feature {
                kind: Some(F::MicAudio(pb::MicAudio { seq, data })),
            },
        );
        bulk
    }

    /// Estado del micrófono para el PC que lo pidió.
    pub fn report_mic_state(
        &self,
        device_id: String,
        active: bool,
        error: String,
        adpcm: bool,
        rate: u32,
    ) {
        if !active {
            *self.mic_adpcm.lock().expect("mutex envenenado") = Default::default();
        }
        let codec = if adpcm {
            pb::MicCodec::MicImaAdpcm
        } else {
            pb::MicCodec::MicPcm16
        };
        self.manager.send_feature(
            &device_id,
            pb::Feature {
                kind: Some(F::MicState(pb::MicState {
                    active,
                    error,
                    codec: codec as i32,
                    rate,
                })),
            },
        );
    }

    /// ¿Hay enlace de datos Wi-Fi con `device_id`?
    pub fn has_bulk(&self, device_id: String) -> bool {
        self.manager.has_bulk(&device_id)
    }

    /// Código leído con el escáner: a todos los PC conectados.
    pub fn send_qr_result(&self, text: String, format: String, date_ms: i64) {
        self.manager.broadcast_feature(pb::Feature {
            kind: Some(F::QrResult(pb::QrResult {
                text,
                format,
                date_ms,
            })),
        });
    }

    /// Estado de la VPN de internet por USB (`error` vacío si va bien).
    pub fn report_usb_tether(&self, active: bool, error: String) {
        self.manager.broadcast_feature(pb::Feature {
            kind: Some(F::UsbTetherState(pb::UsbTetherState { active, error })),
        });
    }

    /// Avisa a los PC de si el teléfono está sonando para encontrarlo.
    pub fn report_find_phone(&self, ring: bool) {
        self.manager.broadcast_feature(pb::Feature {
            kind: Some(F::FindPhone(pb::FindPhone { ring })),
        });
    }

    pub fn publish_audio_outputs(&self, selectable: bool, outputs: Vec<MobileAudioOutput>) {
        let outputs = pb::AudioOutputs {
            selectable,
            outputs: outputs
                .into_iter()
                .map(|o| pb::AudioOutput {
                    id: o.id,
                    name: o.name,
                    active: o.active,
                    ..Default::default()
                })
                .collect(),
        };
        features::publish(&self.manager, &self.cache, F::AudioOutputs(outputs));
    }

    /// `mode`: normal|vibrate|silent.
    pub fn publish_ringer(&self, mode: String) {
        let ringer = pb::RingerMode {
            mode: features::ringer_from(&mode).into(),
        };
        features::publish(&self.manager, &self.cache, F::RingerMode(ringer));
    }

    /// `phase`: idle|ringing|active|dialing.
    pub fn publish_call_state(&self, phase: String, number: String, name: String, muted: bool) {
        let call = pb::CallState {
            phase: features::call_phase_from(&phase).into(),
            number,
            name,
            muted,
        };
        features::publish(&self.manager, &self.cache, F::CallState(call));
    }

    /// Explorar los archivos del teléfono desde el PC: `root` es la carpeta
    /// que se comparte (el almacenamiento interno); vacío = no compartir.
    pub fn set_file_access(&self, root: String) -> Result<(), MobileError> {
        let root = (!root.is_empty()).then(|| PathBuf::from(root));
        self.fs.set_root(root.as_deref())?;
        Ok(())
    }

    /// Manda archivos al PC por el enlace (cifrado y autenticado: el PC no
    /// pregunta y los deja en su carpeta de Descargas). `paths` son copias
    /// locales legibles; `names`, el nombre con que guardarlos (vacío = el
    /// del archivo). Si hay Wi-Fi común, antes se pide al PC que abra el
    /// enlace de datos (por Bluetooth una foto tarda ~1 min). Devuelve los
    /// nombres con que se guardaron.
    pub async fn send_files(
        &self,
        device_id: String,
        paths: Vec<String>,
        names: Vec<String>,
        progress: Box<dyn FileProgress>,
    ) -> Result<Vec<String>, MobileError> {
        let manager = self.manager.clone();
        let cache = self.cache.clone();
        let files = self.files.clone();
        RUNTIME
            .spawn(async move {
                if !manager.is_connected(&device_id) {
                    anyhow::bail!("el PC no está conectado");
                }
                if !manager.has_bulk(&device_id) {
                    // Volver a anunciar la dirección Wi-Fi hace que el PC
                    // pruebe y abra el enlace de datos.
                    let lan = cache.lock().expect("mutex envenenado").lan.clone();
                    if let Some(lan) = lan.filter(|l| !l.addrs.is_empty()) {
                        manager.send_feature(
                            &device_id,
                            pb::Feature {
                                kind: Some(F::LanAddress(lan)),
                            },
                        );
                        for _ in 0..30 {
                            if manager.has_bulk(&device_id) {
                                break;
                            }
                            tokio::time::sleep(std::time::Duration::from_millis(100)).await;
                        }
                    }
                }
                let count = paths.len() as u32;
                let mut saved = Vec::new();
                for (i, path) in paths.iter().enumerate() {
                    let name = names.get(i).filter(|n| !n.is_empty()).map(String::as_str);
                    let index = i as u32 + 1;
                    let opts = kushare_link::files::SendOptions {
                        name,
                        index,
                        count,
                        ..Default::default()
                    };
                    let as_saved = files
                        .send_path(
                            &manager,
                            &device_id,
                            std::path::Path::new(path),
                            &opts,
                            |sent, total| progress.on_progress(index, count, sent, total),
                        )
                        .await?;
                    saved.push(as_saved);
                }
                anyhow::Ok(saved)
            })
            .await
            .map_err(|e| anyhow::anyhow!(e))?
            .map_err(Into::into)
    }

    /// Modo híbrido: IPs de la Wi-Fi y puerto TCP del enlace, para que el PC
    /// abra ahí un enlace de datos cuando necesite algo pesado. Lista vacía
    /// = no usar Wi-Fi (modo "Solo Bluetooth" o sin Wi-Fi).
    pub fn publish_lan_address(&self, addrs: Vec<String>, port: u16) {
        let lan = pb::LanAddress {
            addrs,
            port: u32::from(port),
        };
        features::publish(&self.manager, &self.cache, F::LanAddress(lan));
    }

    /// La galería cambió (foto o captura nueva): avisar a los peers para que
    /// la GUI que la esté mostrando pida las más recientes.
    pub fn notify_photos_changed(&self) {
        self.manager.broadcast_feature(pb::Feature {
            kind: Some(F::PhotosChanged(pb::PhotosChanged {})),
        });
    }

    /// Respuesta a [`LinkCallback::on_photo_list_request`].
    pub async fn send_photo_list(
        &self,
        device_id: String,
        request_id: u64,
        total: u32,
        photos: Vec<MobilePhoto>,
    ) -> Result<(), MobileError> {
        let list = pb::PhotoList {
            request_id,
            total,
            photos: photos
                .into_iter()
                .map(|p| pb::PhotoInfo {
                    id: p.id,
                    name: p.name,
                    date_ms: p.date_ms,
                    width: p.width,
                    height: p.height,
                    size: p.size,
                    thumbnail: p.thumbnail,
                })
                .collect(),
        };
        let manager = self.manager.clone();
        RUNTIME
            .spawn(async move {
                manager
                    .send_feature_wait(
                        &device_id,
                        pb::Feature {
                            kind: Some(F::PhotoList(list)),
                        },
                    )
                    .await
            })
            .await
            .map_err(|e| anyhow::anyhow!(e))??;
        Ok(())
    }

    /// Un trozo de la foto pedida en [`LinkCallback::on_photo_request`].
    /// Espera a que haya sitio en la cola del enlace (no se pierde ningún
    /// trozo). `error` no vacío = no se pudo leer (y cierra la respuesta).
    #[allow(clippy::too_many_arguments)]
    pub async fn send_photo_data(
        &self,
        device_id: String,
        request_id: u64,
        photo_id: String,
        name: String,
        offset: u64,
        data: Vec<u8>,
        last: bool,
        error: String,
        background: bool,
    ) -> Result<(), MobileError> {
        let chunk = pb::PhotoData {
            request_id,
            id: photo_id,
            name,
            offset,
            data,
            last: last || !error.is_empty(),
            error,
        };
        let manager = self.manager.clone();
        RUNTIME
            .spawn(async move {
                let feature = pb::Feature {
                    kind: Some(F::PhotoData(chunk)),
                };
                if background {
                    manager.send_feature_idle(&device_id, feature).await
                } else {
                    manager.send_feature_wait(&device_id, feature).await
                }
            })
            .await
            .map_err(|e| anyhow::anyhow!(e))??;
        Ok(())
    }

    // --- Portapapeles, SMS, llamadas, contactos, notificaciones, fondo ---

    /// Texto copiado en el teléfono: mandarlo a los peers.
    pub fn publish_clipboard(&self, text: String) {
        let now = std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .map(|d| d.as_millis() as i64)
            .unwrap_or_default();
        self.manager.broadcast_feature(pb::Feature {
            kind: Some(F::Clipboard(pb::ClipboardContent {
                text,
                timestamp_ms: now,
            })),
        });
    }

    pub async fn send_sms_threads(
        &self,
        device_id: String,
        request_id: u64,
        total: u32,
        threads: Vec<MobileSmsThread>,
        error: String,
    ) -> Result<(), MobileError> {
        let threads = threads
            .into_iter()
            .map(|t| pb::SmsThread {
                thread_id: t.thread_id,
                address: t.address,
                name: t.name,
                snippet: t.snippet,
                date_ms: t.date_ms,
                unread: t.unread,
                count: t.count,
                outgoing: t.outgoing,
            })
            .collect();
        self.reply(
            &device_id,
            F::SmsThreads(pb::SmsThreads {
                request_id,
                threads,
                error,
                total,
            }),
        )
        .await
    }

    pub async fn send_sms_messages(
        &self,
        device_id: String,
        request_id: u64,
        thread_id: String,
        messages: Vec<MobileSms>,
        error: String,
    ) -> Result<(), MobileError> {
        let messages = messages
            .into_iter()
            .map(|m| pb::SmsMessage {
                id: m.id,
                address: m.address,
                body: m.body,
                date_ms: m.date_ms,
                outgoing: m.outgoing,
                read: m.read,
                failed: m.failed,
            })
            .collect();
        self.reply(
            &device_id,
            F::SmsMessages(pb::SmsMessages {
                request_id,
                thread_id,
                messages,
                error,
            }),
        )
        .await
    }

    /// Llegó o se mandó un SMS.
    pub fn notify_sms_changed(&self, thread_id: String) {
        self.manager.broadcast_feature(pb::Feature {
            kind: Some(F::SmsChanged(pb::SmsChanged { thread_id })),
        });
    }

    pub async fn send_call_log(
        &self,
        device_id: String,
        request_id: u64,
        entries: Vec<MobileCallLogEntry>,
        error: String,
    ) -> Result<(), MobileError> {
        let entries = entries
            .into_iter()
            .map(|e| pb::CallLogEntry {
                r#type: features::call_type_from(&e.kind).into(),
                number: e.number,
                name: e.name,
                date_ms: e.date_ms,
                duration_s: e.duration_s,
                photo_key: e.photo_key,
            })
            .collect();
        self.reply(
            &device_id,
            F::CallLog(pb::CallLog {
                request_id,
                entries,
                error,
            }),
        )
        .await
    }

    pub async fn send_contacts(
        &self,
        device_id: String,
        request_id: u64,
        contacts: Vec<MobileContact>,
        error: String,
    ) -> Result<(), MobileError> {
        let contacts = contacts
            .into_iter()
            .map(|c| pb::Contact {
                name: c.name,
                numbers: c.numbers,
                starred: c.starred,
                photo_key: c.photo_key,
            })
            .collect();
        self.reply(
            &device_id,
            F::Contacts(pb::Contacts {
                request_id,
                contacts,
                error,
            }),
        )
        .await
    }

    pub async fn send_contact_photos(
        &self,
        device_id: String,
        request_id: u64,
        photos: Vec<MobileContactPhoto>,
        error: String,
    ) -> Result<(), MobileError> {
        let photos = photos
            .into_iter()
            .filter(|p| !p.image.is_empty() && p.image.len() <= features::CONTACT_PHOTO_MAX)
            .map(|p| pb::ContactPhoto {
                key: p.key,
                image: p.image,
            })
            .collect();
        self.reply(
            &device_id,
            F::ContactPhotos(pb::ContactPhotos {
                request_id,
                photos,
                error,
            }),
        )
        .await
    }

    /// Las notificaciones activas del teléfono (sin el PNG de los iconos
    /// cuyo hash está en `have_icons`).
    pub async fn send_active_notifications(
        &self,
        device_id: String,
        request_id: u64,
        notifications: Vec<MobileNotification>,
        have_icons: Vec<String>,
        error: String,
    ) -> Result<(), MobileError> {
        let have: std::collections::HashSet<String> = have_icons.into_iter().collect();
        let notifications = notifications
            .into_iter()
            .map(|n| kushare_link::notification_to_pb(&notification_data(n), &have))
            .collect();
        self.reply(
            &device_id,
            F::ActiveNotifications(pb::ActiveNotifications {
                request_id,
                notifications,
                error,
            }),
        )
        .await
    }

    pub async fn send_wallpaper(
        &self,
        device_id: String,
        request_id: u64,
        jpeg: Vec<u8>,
        colors: Vec<u32>,
        error: String,
    ) -> Result<(), MobileError> {
        self.reply(
            &device_id,
            F::Wallpaper(pb::Wallpaper {
                request_id,
                jpeg,
                colors,
                error,
            }),
        )
        .await
    }

    /// Resultado de `on_send_sms`, `on_dial` u `on_photo_delete`.
    /// `status`: "done" | "confirm".
    /// Tarjetas de los plugins de este teléfono (JSON de
    /// `kushare_plugin::PluginInfo`, lista; vacía si no hay ninguno): se
    /// mandan a los PC si cambiaron y a cada uno al conectar.
    pub fn publish_plugin_cards(&self, json: String) {
        features::publish(
            &self.manager,
            &self.cache,
            F::PluginCards(pb::PluginCards { json }),
        );
    }

    /// Pulsa el botón `action` de la tarjeta `card` del plugin `plugin` del PC.
    pub fn send_plugin_action(
        &self,
        device_id: String,
        plugin: String,
        card: String,
        action: String,
    ) {
        self.manager.send_feature(
            &device_id,
            pb::Feature {
                kind: Some(F::PluginAction(pb::PluginAction {
                    plugin,
                    card,
                    action,
                })),
            },
        );
    }

    pub fn send_command_result(
        &self,
        device_id: String,
        request_id: u64,
        ok: bool,
        error: String,
        status: String,
    ) {
        self.manager.send_feature(
            &device_id,
            pb::Feature {
                kind: Some(F::CommandResult(pb::CommandResult {
                    request_id,
                    ok,
                    error,
                    status,
                })),
            },
        );
    }

    // --- Funciones extra: control del peer (el PC) ------------------------

    /// Touchpad: ratón relativo (píxeles), botones que se pulsan/sueltan
    /// (1 izq., 2 der., 4 central) y rueda en «clics» (positivo = bajar /
    /// derecha).
    #[allow(clippy::too_many_arguments)]
    pub fn send_pointer(
        &self,
        device_id: String,
        dx: f32,
        dy: f32,
        press: u32,
        release: u32,
        scroll_x: f32,
        scroll_y: f32,
    ) {
        self.send_kind(
            &device_id,
            F::PointerInput(pb::PointerInput {
                dx,
                dy,
                press,
                release,
                scroll_x,
                scroll_y,
                ..Default::default()
            }),
        );
    }

    /// Segunda pantalla: ratón en una posición 0..1 del vídeo.
    #[allow(clippy::too_many_arguments)]
    pub fn send_pointer_absolute(
        &self,
        device_id: String,
        x: f32,
        y: f32,
        press: u32,
        release: u32,
        scroll_x: f32,
        scroll_y: f32,
    ) {
        self.send_kind(
            &device_id,
            F::PointerInput(pb::PointerInput {
                absolute: true,
                x,
                y,
                press,
                release,
                scroll_x,
                scroll_y,
                ..Default::default()
            }),
        );
    }

    /// Texto y/o tecla especial hacia el PC («lock-screen» bloquea su sesión).
    pub fn send_key(&self, device_id: String, key: String, text: String, modifiers: Vec<String>) {
        self.send_kind(
            &device_id,
            F::KeyInput(pb::KeyInput {
                text,
                key,
                modifiers,
            }),
        );
    }

    /// Pide un vídeo de pantalla («second»: ser segunda pantalla del PC, con
    /// el tamaño y densidad de esta; `output` no vacío = reflejar esa).
    #[allow(clippy::too_many_arguments)]
    pub fn start_screen_video(
        &self,
        device_id: String,
        mode: String,
        width: u32,
        height: u32,
        dpi: u32,
        max_size: u32,
        bitrate: u32,
        fps: u32,
        output: String,
    ) {
        self.send_kind(
            &device_id,
            F::ScreenVideoStart(pb::ScreenVideoStart {
                mode,
                width,
                height,
                dpi,
                max_size,
                bitrate,
                fps,
                output,
            }),
        );
    }

    pub fn stop_screen_video(&self, device_id: String, mode: String) {
        self.send_kind(&device_id, F::ScreenVideoStop(pb::ScreenVideoStop { mode }));
    }

    /// Un trozo del vídeo de esta pantalla («phone»). Solo por Wi-Fi: sin
    /// enlace de datos no se manda y devuelve `false`.
    #[allow(clippy::too_many_arguments)]
    pub fn send_screen_video(
        &self,
        device_id: String,
        mode: String,
        seq: u32,
        data: Vec<u8>,
        keyframe: bool,
        width: u32,
        height: u32,
    ) -> bool {
        if !self.manager.has_bulk(&device_id) {
            return false;
        }
        self.send_kind(
            &device_id,
            F::ScreenVideo(pb::ScreenVideo {
                mode,
                seq,
                data,
                keyframe,
                width,
                height,
            }),
        );
        true
    }

    pub fn send_screen_video_ack(
        &self,
        device_id: String,
        mode: String,
        seq: u32,
        want_keyframe: bool,
    ) {
        self.send_kind(
            &device_id,
            F::ScreenVideoAck(pb::ScreenVideoAck {
                mode,
                seq,
                want_keyframe,
            }),
        );
    }

    #[allow(clippy::too_many_arguments)]
    pub fn report_screen_video_state(
        &self,
        device_id: String,
        mode: String,
        active: bool,
        error: String,
        width: u32,
        height: u32,
        backend: String,
    ) {
        self.send_kind(
            &device_id,
            F::ScreenVideoState(pb::ScreenVideoState {
                mode,
                active,
                error,
                width,
                height,
                backend,
            }),
        );
    }

    /// `player_id` vacío = todos. `action`: play-pause|play|pause|next|previous|stop.
    pub fn send_media_command(&self, device_id: String, player_id: String, action: String) {
        let cmd = pb::MediaCommand {
            player_id,
            action: features::media_action_from(&action).into(),
        };
        self.manager.send_feature(
            &device_id,
            pb::Feature {
                kind: Some(F::MediaCommand(cmd)),
            },
        );
    }

    pub fn send_set_audio_output(&self, device_id: String, output_id: String) {
        let set = pb::SetAudioOutput { id: output_id };
        self.manager.send_feature(
            &device_id,
            pb::Feature {
                kind: Some(F::SetAudioOutput(set)),
            },
        );
    }

    /// Volumen (en %) y silencio de una salida del peer (`output_id` vacío =
    /// la activa).
    pub fn send_set_audio_volume(
        &self,
        device_id: String,
        output_id: String,
        volume: u32,
        muted: bool,
    ) {
        let set = pb::SetAudioVolume {
            id: output_id,
            volume,
            muted,
        };
        self.manager.send_feature(
            &device_id,
            pb::Feature {
                kind: Some(F::SetAudioVolume(set)),
            },
        );
    }

    pub fn local_apps(&self) -> Vec<MobileApp> {
        self.local_apps_inner()
    }
}

impl LinkService {
    fn send_kind(&self, device_id: &str, kind: F) {
        self.manager
            .send_feature(device_id, pb::Feature { kind: Some(kind) });
    }

    fn local_apps_inner(&self) -> Vec<MobileApp> {
        self.manager
            .local_apps()
            .into_iter()
            .map(|(app_id, name)| MobileApp { app_id, name })
            .collect()
    }
}

fn notification_data(notification: MobileNotification) -> NotificationData {
    NotificationData {
        key: notification.key,
        app_id: notification.app_id,
        app_name: notification.app_name,
        title: notification.title,
        text: notification.text,
        timestamp_ms: notification.timestamp_ms,
        icon_png: notification.icon_png,
        actions: notification
            .actions
            .into_iter()
            .map(|a| NotificationAction {
                id: a.id,
                label: a.label,
                is_reply: a.is_reply,
            })
            .collect(),
    }
}

fn dispatch(
    callback: &dyn LinkCallback,
    manager: &LinkManager,
    cache: &SharedCache,
    wifi_ready: &WifiReady,
    event: LinkEvent,
) {
    match event {
        LinkEvent::Feature {
            device_id,
            feature: pb::Feature {
                kind: Some(F::LanStatus(status)),
            },
        } => {
            let mut ready = wifi_ready.lock().expect("mutex envenenado");
            let changed = if status.ready {
                ready.insert(device_id)
            } else {
                ready.remove(&device_id)
            };
            drop(ready);
            if changed {
                callback.on_peers_changed();
            }
        }
        LinkEvent::PeerConnected { device_id, .. } => {
            features::send_cached(manager, cache, &device_id);
            callback.on_peers_changed();
        }
        LinkEvent::Feature { device_id, feature } => {
            features::dispatch(callback, device_id, feature)
        }
        LinkEvent::PairingRequested {
            device_id,
            device_name,
            pin,
            initiated_locally,
        } => callback.on_pairing_requested(device_id, device_name, pin, initiated_locally),
        LinkEvent::PairingFinished {
            device_id,
            device_name,
            accepted,
        } => {
            callback.on_pairing_finished(device_id, device_name, accepted);
            callback.on_peers_changed();
        }
        LinkEvent::PeerDisconnected { device_id } | LinkEvent::PeerUnpaired { device_id } => {
            wifi_ready
                .lock()
                .expect("mutex envenenado")
                .remove(&device_id);
            callback.on_peers_changed();
        }
        LinkEvent::ConfigChanged { .. } => callback.on_peers_changed(),
        LinkEvent::NotificationPosted {
            device_id,
            notification: n,
        } => {
            let device_name = manager
                .peers()
                .into_iter()
                .find(|p| p.device_id == device_id)
                .map(|p| p.device_name)
                .unwrap_or_else(|| device_id.clone());
            callback.on_notification_posted(MobileRemoteNotification {
                device_id,
                device_name,
                key: n.key,
                app_id: n.app_id,
                app_name: n.app_name,
                title: n.title,
                text: n.text,
                timestamp_ms: n.timestamp_ms,
                icon_path: n.icon_path.map(|p| p.to_string_lossy().to_string()),
                actions: actions_from(n.actions),
            });
        }
        LinkEvent::NotificationRemoved { device_id, key } => {
            callback.on_notification_removed(device_id, key)
        }
        LinkEvent::DismissLocal { device_id, key } => callback.on_dismiss_local(device_id, key),
        LinkEvent::ActionRequested {
            device_id,
            key,
            action_id,
        } => callback.on_action_requested(device_id, key, action_id),
        LinkEvent::ReplyRequested {
            device_id,
            key,
            action_id,
            text,
        } => callback.on_reply_requested(device_id, key, action_id, text),
    }
}

impl LinkService {
    /// Manda una respuesta (grande) esperando sitio en la cola del enlace.
    async fn reply(&self, device_id: &str, kind: F) -> Result<(), MobileError> {
        let manager = self.manager.clone();
        let device_id = device_id.to_string();
        RUNTIME
            .spawn(async move {
                manager
                    .send_feature_wait(&device_id, pb::Feature { kind: Some(kind) })
                    .await
            })
            .await
            .map_err(|e| anyhow::anyhow!(e))??;
        Ok(())
    }
}
