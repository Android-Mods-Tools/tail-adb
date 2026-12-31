# Tail ADB

[日本語](../README.md) · [English](../README.en.md) · [한국어](README.ko.md) · [简体中文](README.zh-CN.md) · [繁體中文](README.zh-TW.md) · [Русский](README.ru.md) · [Português (Brasil)](README.pt-BR.md) · [Bahasa Indonesia](README.id.md) · [Türkçe](README.tr.md) · Español

Tail ADB crea **un oyente ADB independiente accesible únicamente a través de Tailscale** en un dispositivo Android con root. Funciona por Wi-Fi o datos móviles con la **Depuración inalámbrica** de Android desactivada.

Tail ADB verifica la VPN de Tailscale del usuario de Android seleccionado y vincula su oyente a esa interfaz y a la dirección IPv4 Tailscale del dispositivo, manteniéndolo aislado de la red local (LAN).

## Requisitos

- **Android 11 (API 30) hasta Android 18+ (API 38+), solo ARM64 (`arm64-v8a`)**. Al iniciar, comprueba la compatibilidad del demonio ADB y la biblioteca de autenticación del dispositivo.
- KernelSU compatible con `su --ksu-no-new-privs` para evitar reescaladas de privilegios. Las pruebas en dispositivo utilizaron los códigos de versión `32664` y `32680`.
- Tailscale instalado en el dispositivo Android y en el PC, con conectividad dentro de la misma tailnet.
- Android Platform Tools (`adb`) en el PC.

No requiere Xposed, LSPosed ni ámbitos de Vector. Tail ADB no desbloquea el gestor de arranque, no rootea el dispositivo ni inicia sesión en Tailscale.

## Instalación y actualizaciones

- Descarga e instala el APK firmado con clave de lanzamiento dedicada desde [GitHub Releases](https://github.com/Android-Mods-Tools/tail-adb/releases).
- En Android 15 o superior también puedes instalar y actualizar Tail ADB mediante [Android Mods Manager](https://github.com/Android-Mods-Tools/AndroidModsManager).

Si ya tienes conexión ADB desde tu PC, también puedes instalar o actualizar con:

```sh
adb install -r TailAdb-<version>-release.apk
```

En el primer inicio, Tail ADB solicita acceso root automáticamente. Si lo deniegas, toca el error para ver los pasos en **Detalles**, concede permiso root en tu gestor de root, vuelve a la app y pulsa **Iniciar ADB**.

## Primera conexión

1. Conecta el dispositivo Android y el PC a Tailscale.
2. Por defecto Tail ADB usa el usuario de Android actual. Si Tailscale se ejecuta en otro usuario (como el perfil de trabajo), selecciónalo en **Ajustes → Usuario de VPN Tailscale**.
3. En **Conexión**, toca **Iniciar ADB**. El puerto predeterminado es `5555` y puede cambiarse entre `1024` y `65535` mientras el oyente está detenido.
4. Pulsa **Copiar comando** y ejecútalo en el PC. Usa la dirección y el puerto que muestre tu app en lugar del ejemplo:

```sh
adb connect 100.64.0.10:5555
```

Las conexiones desde hosts no autorizados se cierran al instante. Si no hay otro host conectado, la app muestra la IP Tailscale del PC y **esperando aprobación de shell**. Verifica la IP, activa **Permitir shell ADB** y repite el comando tras reiniciarse el oyente. Para registrar otro PC, desconecta primero los hosts activos.

El oyente sigue activo sin notificación persistente al cerrar la interfaz. Pulsa **Detener** para apagarlo.

### Ahorra batería cuando no uses ADB (recomendado)

Si dejas el PC conectado por ADB a través de la red, puede seguir enviando datos para mantener la conexión aunque no ejecutes ningún comando. Esto ocurre sobre todo en Windows y puede impedir que el dispositivo Android entre en reposo, lo que aumenta el consumo de batería.

Instala [ADB Idle Guard](https://github.com/Android-Mods-Tools/adb-idle-guard) en tu PC con macOS, Debian, Ubuntu o Windows. Se desconecta automáticamente solo cuando no usas ADB y vuelve a conectarse al ejecutar el siguiente comando `adb`. Así ahorras batería sin cambiar los comandos que usas habitualmente.

En el teléfono, toca **Conexión → Copiar enlace** en Tail ADB para copiar el enlace de GitHub y enviarlo al PC.

## Permisos por host y autenticación

Conceder root a Tail ADB no otorga acceso shell a hosts no autorizados. Toda sesión ADB comienza como el usuario `shell` de Android (UID 2000), incluso en PCs con elevación a root aprobada:

```text
uid=2000(shell) ... context=u:r:shell:s0
```

Las operaciones de red dentro del shell ADB se ejecutan en un espacio de nombres de red separado, aislado del tráfico normal de aplicaciones.

Gestiona los permisos de cada IP Tailscale en **Ajustes → Hosts autorizados** (hasta 32 hosts). Cambiar permisos en ejecución reinicia el oyente y desconecta todos los hosts. **Un nuevo shell solo puede usar `su` si todos los hosts conectados tienen permiso de root.** Si se desconecta un host que solo tenía permiso de shell, abre un nuevo shell para aplicar los permisos actualizados.

| Acción | Resultado |
| --- | --- |
| Activar **Permitir elevación a root** y confirmar el diálogo | Concede acceso shell y permiso para solicitar root. |
| Desactivar **Permitir elevación a root** | Mantiene activo el acceso shell. |
| Desactivar **Permitir shell ADB** | Revoca también el acceso root. |

De forma predeterminada, la autorización comprueba la IP Tailscale de origen. Para exigir además una clave ADB ya registrada en Android, detén el oyente y activa **Ajustes → Exigir también una clave ADB aprobada por Android**.

Para emparejar con código o código QR, ve a **Diagnóstico → Abrir opciones de desarrollador** y selecciona **Depuración inalámbrica**. Android gestiona de forma independiente la conexión nativa y sus permisos.

## Depuración inalámbrica de Android

Para ahorrar batería, Tail ADB desactiva una vez la depuración inalámbrica de Android cuando inicia o reanuda su oyente. **Esto desconecta las sesiones ADB Wi-Fi integradas de Android.** Para usar ambas a la vez, desactiva el apagado automático en **Ajustes** antes de iniciar. Cambiar esta opción reinicia un oyente activo; tras actualizar desde una versión anterior, detén e inicia una vez el oyente.

En **Conexión → Depuración inalámbrica** puedes comprobar o cambiar el estado. Si la activas manualmente, permanece encendida durante esa misma sesión de escucha, pero volverá a desactivarse al reiniciar Tail ADB o al recuperarse tras una caída de Tailscale. Detener Tail ADB nunca la reactiva automáticamente.

Desde un PC conectado a Tail ADB con **elevación a root permitida**, ejecuta con Python 3.10+ y `tailadb_watch.py` (sustituye por el destino que muestra la app):

```sh
python3 tailadb_watch.py --device 100.64.0.10:5555 --wireless-adb-status
python3 tailadb_watch.py --device 100.64.0.10:5555 --enable-wireless-adb
python3 tailadb_watch.py --device 100.64.0.10:5555 --disable-wireless-adb
```

Si usas el servidor dedicado de recuperación, añade `--server-port <puerto>`. Cada solicitud se ejecuta sobre la conexión ADB autenticada e informa el valor actual de `adb_wifi_enabled` y el puerto TLS de Android si está disponible.

## Comprobación de compatibilidad y diagnóstico

Al iniciar, Tail ADB comprueba el demonio ADB Mainline o de fábrica (`adbd`) junto con su biblioteca de autenticación (`libadbd_auth.so`). **Diagnóstico → Ejecutar diagnóstico** muestra ambos hashes SHA-256, el acceso root, la conexión Tailscale seleccionada, el estado del oyente y posibles errores sin reiniciar el oyente.

### Condiciones para el inicio normal

Si ambos hashes SHA-256 y el nivel de API coinciden con un perfil fijo, este tiene prioridad. Entre los ejemplos verificados están el [arrows We2 Plus M08](compatibility/arrows-m08.md) en Android 16 (`W1VH36H.80-34-2-2-1-12-4`) y Mainline ADB `373041180` y `373041560` en el SM-S948Q con Android 17.

Si el par no está registrado o el nivel de API queda fuera de su perfil, se ejecutan dos comprobaciones desde API 30 en adelante (incluida API 38+):

1. **Auditoría dinámica ELF64 de ABI de autenticación** — Verifica que ambos sean binarios ELF64 válidos para el dispositivo, que `adbd` dependa de `libadbd_auth.so` y `libc.so`, importe las 6 funciones obligatorias y que todas las importaciones `adbd_auth_*` estén entre las 16 interceptadas por `libtailadb_policy.so`.
2. **Comprobación aislada de versión** — Solo tras superar la auditoría dinámica, ejecuta `adbd --version` como UID/GID 2000 con creación de sockets bloqueada. Obtener la versión en 1,5 s permite el inicio normal (`ABI_AUDITED`) con un perfil como `API 38 / Mainline ABI audited`.

**La auditoría ELF y la comprobación de versión por sí solas no garantizan los tipos de argumentos ni la conexión en un dispositivo físico.** El soporte hasta Android 18 Beta 1 se basa en análisis de imágenes ARM64 oficiales; el aislamiento y la autenticación se comprueban por separado al iniciar el oyente.

### Notificaciones del framework en versiones nuevas de ADB

En versiones como Android 17.2, Canary y Android 18 Beta 1, `libadbd_auth.so` exporta `adbd_auth_send_message`. `libtailadb_policy.so` intercepta referencias global y weak, comprueba el proceso invocador, el contexto de autenticación y la coherencia entre puntero y longitud de datos, y descarta la notificación unidireccional al framework para mantener el contexto propio de Tail ADB fuera de la `libadbd_auth.so` real. [Compatibilidad y pruebas en dispositivo (japonés)](compatibility/android17.md)

### Iniciar ignorando la advertencia

Si falla por compatibilidad o el diagnóstico advierte sobre un par no verificado, puedes probar **Conexión → Iniciar ignorando advertencia**. **La autenticación podría fallar o el demonio podría cerrarse inesperadamente.** Solo continúa si eliges **Iniciar de todos modos** y no está disponible si algún archivo no se puede leer (`READ_FAILED`).

Se mantienen el enlace exclusivo a Tailscale, el aislamiento shell en UID 2000 y las restricciones de hosts. La aprobación solo dura esta sesión (incluidos reinicios al cambiar permisos de hosts) y nunca pasa al inicio automático tras reiniciar el teléfono.

## Inicio automático y recuperación de conexión

**Ajustes → Iniciar automáticamente** viene activado por defecto y respeta si lo desactivas. Cuando cambia el contador de arranques de Android, Tail ADB intenta iniciar una vez con los ajustes guardados. Si lo detuviste manualmente en el mismo arranque no vuelve a iniciarse solo; si no hay root, muestra error y se detiene sin insistir en segundo plano.

- **Conexión → Comprobar conexión Tailscale del usuario seleccionado** distingue entre conexión en otro usuario, sin conexión y fallo de comprobación sin modificar ajustes.
- Los hosts autorizados pueden usar hasta 8 sesiones ADB simultáneas; las adicionales esperan un espacio libre. Las conexiones desde la propia IP Tailscale del teléfono se rechazan.
- En estado estable (conectado o desconectado), la app amplía gradualmente el intervalo de comprobaciones periódicas de VPN y estado (`dumpsys`) hasta 5 minutos para ahorrar batería. Los cambios de red adelantan la comprobación y el oyente sigue activo mientras continúe válida la misma conexión Tailscale.
- Si deja de verificarse la VPN del usuario seleccionado, el oyente se cierra y reintenta con intervalos crecientes hasta volver a verificarla. Los comandos activos durante la desconexión pueden interrumpirse.

### Recuperación opcional en el PC

Si TCP conecta pero ADB deja de responder, ejecuta `tailadb_watch.py` en el PC (requiere Python 3.10+ y Android Platform Tools reciente):

1. Guarda `tailadb_watch.py` desde los archivos del lanzamiento o desde `tools/tailadb_watch.py`.
2. Desconecta el dispositivo del servidor ADB habitual.
3. Elige **Conexión → Copiar comando de recuperación para PC** y ejecútalo en el directorio del script:

```sh
python3 tailadb_watch.py --device 100.64.0.10:5555
```

El script inicia un servidor ADB local dedicado, muestra el prefijo `adb -P <port> -s <device>` y reinicia solo ese servidor dedicado si reconectar no resuelve el problema. Nunca detiene el servidor ADB normal; pulsa Ctrl+C para salir.

El puerto TCP de estado es el siguiente al puerto ADB (`65534` si ADB usa `65535`) y solo los hosts con shell aprobado pueden leerlo por Tailscale. Si no puede abrirse, ADB sigue funcionando pero la recuperación en PC queda desactivada.

## Idiomas compatibles y apariencia

Tail ADB es compatible con los 10 idiomas. Puedes seguir el idioma del sistema o elegir un idioma solo para Tail ADB usando **tanto el selector de idioma integrado en la app** (**Ajustes → Idioma de la app**) como **los ajustes de idioma por aplicación de Android 13+** (`android:localeConfig`):

- 日本語 (`ja`)
- English (`en`)
- 한국어 (`ko`)
- 简体中文 (`zh-CN`)
- 繁體中文 (`zh-TW`)
- Русский (`ru`)
- Português (Brasil) (`pt-BR`)
- Bahasa Indonesia (`id`)
- Türkçe (`tr`)
- Español (`es`)

Activa **Ajustes → Material You** para adaptar la interfaz Material 3 al fondo de pantalla (Dynamic Color). Si está desactivado o el dispositivo no es compatible, usa el tema azul estándar.

## Licencias y desarrollo

Tail ADB se publica bajo la [MIT License](../LICENSE) y no es una aplicación oficial de Tailscale.

**Ajustes → Licencias** muestra la app y sus bibliotecas de código abierto con búsqueda por nombre, licencia o ID y copia del texto de la licencia y avisos. La información de dependencias también está en [THIRD_PARTY_NOTICES.md](../THIRD_PARTY_NOTICES.md).

Para reducir el tamaño del APK, las compilaciones de lanzamiento aplican optimización y reducción de recursos R8, incluyen bibliotecas nativas solo para `arm64-v8a` y conservan únicamente los 10 idiomas compatibles (`en`, `ja`, `ko`, `zh-rCN`, `zh-rTW`, `ru`, `pt-rBR`, `in`, `tr`, `es`).

[Guía para desarrolladores (japonés)](development.md) · [Entorno de compilación](build-environment.md) · [Estilo de código (japonés)](source-style.md)

## Apoya el desarrollo

Si este proyecto te resulta útil, puedes apoyar mi trabajo a través de [GitHub Sponsors](https://github.com/sponsors/ryuya0124).

[![Apoya el desarrollo](https://img.shields.io/badge/Sponsor-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white)](https://github.com/sponsors/ryuya0124)
