# Changelog

Todos los cambios notables de kushare-android. Formato basado en
[Keep a Changelog](https://keepachangelog.com/es-ES/1.1.0/); versionado
[SemVer](https://semver.org/lang/es/).

## [0.12.0] - 2026-12-29

### Añadido
- **Estilos**, los mismos que en el PC: Material 3 Expressive (el de siempre), *Linear* (sobrio, bordes finos), *Adwaita* (como GNOME, con la letra Adwaita Sans incluida en la app) y *Fluent* (como Windows 11, con Roboto). Fuera de Expressive no quedan los rasgos de Material: barras superiores normales en vez de la grande, iconos en baldosas en vez de formas orgánicas, botones de radio pequeño que no cambian de forma, sin indicadores ondulados ni rebotes, titulares a tamaño normal. Independientes de claro/oscuro/OLED.
- **Color de acento** elegible: el del estilo, el violeta de kushare o Material You (Android 12+). Sustituye al interruptor «Color dinámico» (quien lo tenía encendido pasa a Material You). Los demás colores se derivan del acento con contraste WCAG 4,5:1 (test `PaletteTest`).
- **Bienvenida** la primera vez: estilo, claro u oscuro y acento, aplicados al momento detrás; luego recuerda *☰ → Ajustes → Tema* y deja marcados ☰ y *Ajustes* hasta entrar. No vuelve a salir, tampoco tras actualizar. Los permisos se piden después, para que su diálogo no la tape.

### Cambiado
- **Iconos en lugar de «Bluetooth» / «Wi-Fi»** (Bluetooth, Wi-Fi o los dos en modo híbrido; con texto para lectores de pantalla), y en *Inicio* los PCs conectados salen como **etiquetas** en vez de una línea de texto.

## [0.11.0] - 2026-12-28

### Añadido
- **Compartir → Enviar al PC** con cualquier archivo (fotos, vídeos, documentos…, uno o varios) desde cualquier app. Antes kushare solo aparecía al compartir texto. Va por el enlace cifrado al PC emparejado (sin preguntar en el PC; se guarda en su carpeta de Descargas), por Wi-Fi si hay red común y si no por Bluetooth, con notificación de progreso. Si hay varios PCs conectados, se elige a cuál. Necesita la versión del PC 0.10.0 o posterior.
- **Explorar archivos desde el PC** (*Ajustes*, apagado por defecto): el PC emparejado puede ver, descargar y subir archivos del almacenamiento interno y crear carpetas, no borrar. Necesita Android 11+ y el permiso «Acceso a todos los archivos». Lo subido aparece en la galería.
- CI con GitHub Actions (crate, `.so`, bindings al día y APK).

### Corregido
- Segunda pantalla mucho más fluida por Wi-Fi (de unos 25 a unos 55 fps): las confirmaciones de fotogramas y los toques iban por Bluetooth.
- Segunda pantalla: si fallaba, volver a lanzarla desde el PC se quedaba en el error; ahora reintenta.
- Ver la pantalla del teléfono, el control remoto y la segunda pantalla usaban funciones de Android 11 sin alternativa: en Android 10 se cerraban.
- Lint sin errores (está en el CI).
- *Permisos*: la fila «Control desde el PC» avisa de que algunas apps de banco no abren con un servicio de accesibilidad activo, igual que la de «Mostrar sobre otras apps».

### Seguridad
- Mientras el PC controla el teléfono (toques, teclas, pantalla), sale un aviso «<PC> está controlando el teléfono» con **Cortar**: deja de obedecer a ese PC durante 5 minutos y para la captura de pantalla. Se quita solo a los 15 s sin órdenes. Bloquear la pantalla no lo muestra.

## [0.10.0] - 2026-12-15

### Añadido
- **Touchpad y teclado del PC** (menú lateral *Touchpad*, o el botón de la tarjeta del PC): un dedo mueve, tocar = clic, dos dedos desplazan (tocar con dos = clic derecho, con tres = central), tocar dos veces y mantener arrastra; botones izquierdo/derecho, campo de texto que escribe en el PC y fila de teclas especiales (Esc, Tab, flechas, Ctrl+C/V…). Velocidad ajustable. Funciona también por Bluetooth.
- **Bloquear**: el PC elegido desde la tarjeta del PC, y el teléfono desde el PC.
- **El PC ve y controla el teléfono**: al pedirlo el PC, Android pregunta si se graba la pantalla y se manda en H.264 por Wi-Fi; los clics del PC se convierten en toques. Para tocar, escribir, ir atrás/inicio/recientes y bloquear hay que activar el **servicio de accesibilidad de kushare** (*Ajustes → Permisos*).
- **Segunda pantalla del PC**: *Usar como segunda pantalla* en la tarjeta del PC abre la pantalla completa en horizontal con la imagen de un monitor nuevo del PC (o de uno reflejado); los toques son el ratón (mantener = clic derecho, dos dedos = desplazar). Solo por Wi-Fi. También se puede abrir desde el PC (con «Mostrar sobre otras apps», o tocando el aviso).

### Cambiado
- El anuncio mDNS del enlace dice que es un teléfono (TXT `k=android`), para que el PC lo distinga de otros PCs en su diagnóstico de red.

## [0.9.1] - 2026-12-11

### Añadido
- **IQOS**: historial de sticks por media hora, hora, día, semana, mes y año (*Plugins*), guardado solo en el teléfono; la tarjeta del PC enseña los de hoy. El IQOS solo da el total, así que se apunta cada subida al volver el holder; los que no tienen hora clara se cuentan aparte.
- **IQOS**: aviso «Holder listo» cuando termina de cargar, en el teléfono y en el PC (canal *IQOS*, que se puede silenciar en los ajustes de Android).

### Cambiado
- **IQOS**: estado con anillos de batería, usos y voltaje en grande, y la hora de la última lectura. *Actualizar* enseña que está leyendo y avisa si el IQOS no contesta.
- **IQOS**: «Días de uso» pasa a «Contador sin identificar»: no son días y aún no se sabe qué cuenta (ya no sale en el PC).

### Corregido
- **IQOS**: el holder ya no sale al «0 %» mientras carga: pone «cargando…» (el IQOS solo da 0 o 100).
- **IQOS**: con el holder fuera del cargador, *Actualizar* tardaba unos 20 s esperando respuestas que no llegan. Ahora se saltan, y al volver el holder se leen solos los usos y los ajustes.

## [0.9.0] - 2026-12-11

### Añadido
- **Plugins** (menú lateral → *Plugins*): funciones opcionales, apagadas por defecto, que también se ven en el PC (kushare 0.9.0).
- **Plugin IQOS ILUMA**: con el IQOS vinculado por Bluetooth con el teléfono, la app lee la batería del cargador y del holder, el voltaje, los usos registrados, los días de uso, el firmware y el modelo; se conecta sola cuando está cerca y encendido (sin escanear). Desde *Plugins* se cambian el brillo, FlexBattery (modo eco), el autoarranque y el modo pausa, y *Buscar mi IQOS* hace vibrar el holder. Con el IQOS conectado sale una tarjeta en *Inicio*. Probado con un ILUMA i PRIME; FlexPuff solo se muestra (ese modelo no acepta cambiarlo) y las vibraciones de uso no se tocan. Los comandos vienen de ingeniería inversa comunitaria (crate `iqos`).
- **Plugins del PC** en *Dispositivos → Del PC*, con sus botones.

## [0.8.6] - 2026-11-25

### Cambiado
- Sin cambios en la app: acompaña a kushare 0.8.6 (el PC cambia solo de antena al compartir internet si su canal no sirve).

## [0.8.5] - 2026-11-25

### Añadido
- **Compartir internet del PC**: si el PC manda su red Wi-Fi por el enlace, el teléfono pregunta si conectarse (Android añade la red con su propio diálogo, con MAC aleatoria). El escáner de QR reconoce los QR de Wi-Fi: muestra el nombre (no la clave), ofrece «Conectarse» y no los manda al PC. Necesita kushare 0.8.5 en el PC.
- **Internet del PC por el cable USB** (avanzado): si el PC lo pide, la app abre una VPN (la primera vez Android pide permiso) que manda el tráfico al PC por `adb reverse`. Requiere la depuración USB.

## [0.8.4] - 2026-11-19

### Añadido
- **Volumen del PC** en *Dispositivos*: una barra y un botón de silencio bajo «Salida de audio». Si el volumen cambia en el PC, la barra se mueve sola. Necesita kushare 0.8.4 en el PC.

## [0.8.3] - 2026-11-17

### Añadido
- Permisos: fila opcional «Uso de batería sin restricciones», para las marcas que cierran las apps en segundo plano.
- Aviso (temporal) sobre la verificación de desarrolladores de Google con
  [FreeDroidWarn](https://github.com/woheller69/FreeDroidWarn): una vez por versión, al entrar en Ajustes.
- Documentación del código con Dokka (`make docs`: Kotlin en `app/build/dokka/html` y el crate Rust con rustdoc).

### Cambiado
- Menos batería: la lista de reproductores no se reenvía cuando solo avanza la posición, el keepalive se omite si
  acaba de llegar tráfico y el icono grande de cada notificación no se vuelve a codificar si no cambió.
- El runtime de Rust usa 2 hilos en lugar de uno por núcleo (37→32 hilos en total).
- Biblioteca nativa con LTO: 4,8→3,5 MB (APK 8,4→7,8 MB).

Medido antes de estos cambios con `dumpsys batterystats`: 0,23 mAh en 3,5 h sin cable (el 0,08 % del consumo del
teléfono), con 15 s de CPU.

## [0.8.2] - 2026-11-16

### Corregido
- **Faltaba el permiso `VIBRATE`**: «Encontrar teléfono» y el escáner de QR no
  vibraban (el error se ignoraba).
- Android 10 y 11: la vibración y el estado de llamada usaban APIs de Android
  12/13 (`VibratorManager`, `VibrationAttributes`, `Call.Details.state`).

### Rendimiento
- Las formas animadas (`ShapeIcon`) creaban su animación infinita aunque
  estuvieran quietas, y «Conectado» giraba sin parar: con la app abierta en
  Inicio gastaba ≈64 % de un núcleo. Ahora solo se anima lo pasajero: ≈0,8 %.

### Otros
- `uses-feature` de telefonía opcional (se instala también en tablets sin SIM)
  y `OptIn` de CameraX.

## [0.8.1] - 2026-11-16

### Corregido
- Las llamadas salientes pasan a «en llamada» cuando la otra parte contesta
  (antes seguían como «llamando» hasta colgar): se detecta por el cronómetro de
  la notificación del marcador, porque Android no lo dice sin permisos de
  sistema.

## [0.8.0] - 2026-11-16

### Añadido
- **Micrófono para el PC**: servicio en primer plano de tipo micrófono que
  graba con el perfil de llamada (cancelación de eco y ruido) y manda bloques
  de 40 ms: PCM de 48 kHz por Wi-Fi o IMA-ADPCM de 16 kHz por Bluetooth (si se
  pierde la Wi-Fi, cambia solo). Como la webcam, se abre una pantalla para
  empezar (Android lo exige) con «Parar» y «Seguir en segundo plano». Permiso
  opcional nuevo en *Permisos*: Micrófono.
- Tonos DTMF pedidos desde el PC: `InCallService` de app acompañante (se usa si
  Android lo enlaza; en Android 16 sin configuración de pruebas no lo hace, y
  el PC usa entonces Bluetooth manos libres).

## [0.7.0] - 2026-11-13

### Añadido
- **Encontrar teléfono** (pedido desde el PC): suena por el canal de alarma a
  todo volumen aunque esté en silencio o vibración (y quita No molestar si
  kushare tiene ese acceso), vibra y parpadea la linterna; pantalla de kushare
  con un botón blanco grande «Presiona para silenciar». Se para sola a los
  5 min y deja el volumen y el modo como estaban. Permisos opcionales nuevos en
  *Permisos*: pantalla completa (con el teléfono bloqueado) y «Mostrar sobre
  otras apps» (para abrirla también si se está usando).
- Los reproductores mandan su carátula (~200 px), posición y duración al PC.
- **Webcam para el PC**: lista las cámaras (Camera2, todas las que da el
  sistema) y manda la elegida en JPEG por el enlace Wi-Fi, desde un servicio
  en primer plano de tipo cámara (se puede salir de la pantalla); sigue la
  orientación del teléfono (de lado = vídeo apaisado). Como mucho 2
  fotogramas sin confirmar; sin Wi-Fi se para sola.
- **Escáner de QR y códigos de barras** (CameraX + ZXing, sin servicios de
  Google), desde el menú lateral o pedido por el PC: elegir cámara, linterna,
  y lo leído se manda al PC y se puede abrir o copiar aquí.
- Permiso nuevo: cámara (se pide al usarla).
- Modo híbrido también con el **punto de acceso del propio teléfono**: si el PC
  se conecta a su hotspot, el teléfono anuncia esa IP y lo pesado (y la webcam)
  va por ahí.

## [0.6.0] - 2026-11-13

### Añadido
- Fotos de los contactos para el PC: el registro de llamadas y los contactos
  llevan la clave de la foto (`photo_key`) y el PC pide las miniaturas que le
  faltan (`ContactPhotosRequest`), que se leen con el permiso de contactos que
  ya existía.

## [0.5.1] - 2026-11-10

### Cambiado
- El menú lateral y la tarjeta de inicio muestran «Bluetooth + Wi-Fi» en
  cuanto el PC comprueba que se alcanzan por la red (no solo mientras se
  transfiere), y vuelven a «Bluetooth» al salir de la Wi-Fi.

## [0.5.0] - 2026-11-07

### Añadido
- **Conexión híbrida** (por defecto): el control sigue por Bluetooth y lo
  pesado (fotos, SMS, listas) va por Wi-Fi cuando el PC está en la misma
  red, en un enlace que se abre solo cuando hace falta y se cierra a los
  30 s sin uso. El teléfono comunica su IP de Wi-Fi al PC por Bluetooth.
  *Ajustes → Conexión → Conexión híbrida*; apagado = todo por Bluetooth.
- El menú lateral muestra «Conectado · Bluetooth + Wi-Fi» mientras se usa
  el enlace de datos.

## [0.4.1] - 2026-11-07

### Añadido
- **Menú lateral** al estilo de Enlace Móvil: este teléfono, los PC
  vinculados con su estado (*Conectado · Bluetooth*), *Agregar PC*, y
  *Portapapeles*, *Permisos de la aplicación*, *Ajustes*, *Buscar
  actualizaciones* y *Envíanos comentarios*.
- Pantalla **Portapapeles**: lo último copiado desde y hacia el PC (solo en
  memoria; tocar una entrada la copia aquí) y un aviso breve «Copiado desde
  el PC» al recibir (desactivable).
- Pantalla **Permisos de la aplicación** (acceso a notificaciones y
  funciones opcionales).

### Cambiado
- Los errores se muestran con mensajes comprensibles («El PC no respondió…»,
  «No hay conexión con el PC», «Falta un permiso…») en vez del texto técnico,
  que queda solo en el log.

## [0.4.0] - 2026-11-07

### Añadido
- Para el PC (cada función con su permiso opcional en *Ajustes →
  Funciones del teléfono*):
  - **SMS**: conversaciones, mensajes y mandar SMS; avisa al PC de los nuevos.
  - **Registro de llamadas y contactos**, y **llamar** desde el PC.
  - **Notificaciones activas**: la lista completa, con acciones y respuesta.
  - **Fondo de pantalla** (con «acceso a todos los archivos»; sin él, sus colores).
  - **Borrar fotos** desde el PC (Android pide confirmarlo con un aviso).
- **Portapapeles compartido**: lo que copia el PC llega al instante; lo del
  teléfono se manda al abrir kushare, con el botón *Enviar portapapeles* de
  su notificación, con el botón de ajustes rápidos *Portapapeles al PC* o
  con *Compartir → Copiar en el PC*. No se manda lo marcado como sensible.
- **Fotos por Bluetooth**: no se reenvían las miniaturas que el PC ya tiene;
  las descargas de fondo van en trozos pequeños y a baja prioridad.
- **Actualizaciones**: *Ajustes → Actualizaciones* busca en GitHub, descarga
  el APK y lo instala con el instalador del sistema (misma firma).
- **Inglés** (`values-en`) y selección de idioma por app (Android 13+).

## [0.3.1] - 2026-11-07

### Añadido
- Avisa al PC de las fotos nuevas al instante (`PhotosChanged`).
- Textos en `res/values/strings.xml`, listos para traducir.
- Archivo `LICENSE` (GPL-3.0-or-later).

## [0.3.0] - 2026-11-06

### Añadido
- Comparte con el PC la **batería**, el **modo de timbre**, los
  **reproductores** (sesiones multimedia de cualquier app), las **salidas de
  audio** y el **estado de las llamadas**.
- Obedece al PC: controlar reproductores (y *Pausar todo*), cambiar el
  timbre, contestar/rechazar/colgar y silenciar el micrófono.
- **Galería para el PC**: miniaturas por páginas y la foto original a
  petición (requiere el permiso de fotos).
- En *Dispositivos*, por cada PC: su batería, sus reproductores con controles
  y su salida de audio (elegible).
- *Ajustes → Funciones del teléfono*: permisos opcionales (llamadas, fotos,
  No molestar) y el selector de salida de audio del sistema.

### Cambiado
- **Esquema de colores** violeta (#9d06d8) con acento rosa, igual que en el
  escritorio; el color dinámico (Material You) pasa a estar desactivado por
  defecto.
- Icono de la app en el color nuevo.

## [0.2.0] - 2026-11-05

### Añadido
- **Enlace persistente con el PC** (mismo núcleo Rust `kushare-link` que el
  escritorio, vía UniFFI): emparejado con PIN por Wi-Fi o Bluetooth,
  reconexión automática, notificaciones del teléfono en el PC (con icono,
  acciones y respuesta) y del PC en el teléfono, descartar sincronizado, filtro
  por app y direcciones configurables desde ambos lados.
- Pantalla *Dispositivos*: emparejar, PIN, direcciones y filtros.
- **Botón de ajustes rápidos**: encender/apagar kushare, con el estado de la
  conexión como subtítulo; pausa automática sin Bluetooth ni Wi-Fi.
- Recepción de archivos por Bluetooth en segundo plano, guardados en
  *Descargas* con notificación.
- **Interfaz Material 3 Expressive** y *Ajustes* de tema: Sistema, Claro,
  Oscuro y Oscuro OLED (negro puro), con color dinámico.
- `Makefile` (`make install`) y README.

### Cambiado
- Búsqueda de dispositivos solo bajo demanda y reconexión por eventos (ACL,
  Bluetooth encendido, vuelve el Wi-Fi) para ahorrar batería.
- Toolchain: AGP 9.1.1, Kotlin 2.2.21, compileSdk 37, Material 3 1.5.0-rc01.
- `allowBackup=false` para no copiar la clave de identidad.

### Corregido
- El servicio se caía sin Bluetooth: faltaba `ACCESS_NETWORK_STATE`.
- Bucle infinito de notificaciones con KDE Connect (se ignoran otros puentes).

## [0.1.0] - 2026-09-22

### Añadido
- App inicial: envío y recepción de archivos con kushare de escritorio por
  Wi-Fi (mDNS) y Bluetooth RFCOMM.

[Sin publicar]: https://github.com/tysyak/kushare-android/compare/v0.3.0...HEAD
[0.3.0]: https://github.com/tysyak/kushare-android/compare/v0.2.0...v0.3.0
[0.2.0]: https://github.com/tysyak/kushare-android/releases/tag/v0.2.0
[0.1.0]: https://github.com/tysyak/kushare-android/commit/8d1f720
