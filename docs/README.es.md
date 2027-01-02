# SIM Pilot

[![GitHub stars](https://img.shields.io/github/stars/OneUI-Mods/sim-pilot?style=flat-square&color=e0a500)](https://github.com/OneUI-Mods/sim-pilot/stargazers)
[![GitHub release downloads](https://img.shields.io/github/downloads/OneUI-Mods/sim-pilot/total?style=flat-square&color=007ec6)](https://github.com/OneUI-Mods/sim-pilot/releases)
[![GitHub release](https://img.shields.io/github/v/release/OneUI-Mods/sim-pilot?style=flat-square&color=2da44e)](https://github.com/OneUI-Mods/sim-pilot/releases/latest)
![One UI 7, 8, 9](https://img.shields.io/badge/One_UI-7%20%7C%208%20%7C%209-6750a4?style=flat-square)

[日本語](../README.md) | [English](../README.en.md) | [한국어](README.ko.md) | [简体中文](README.zh-CN.md) | [繁體中文](README.zh-TW.md) | [Русский](README.ru.md) | [Português (BR)](README.pt-BR.md) | [Bahasa Indonesia](README.id.md) | [Türkçe](README.tr.md) | **Español**

Administra por separado las tarjetas SIM predeterminadas para datos móviles, llamadas y mensajes en un dispositivo dual-SIM. Compara la señal y la calidad de conexión para cambiar automáticamente la SIM de datos.

## Inicio automático tras encender el dispositivo

En **Ajustes**, la opción **Iniciar automáticamente al encender el dispositivo** está activada de forma predeterminada. Si ya la desactivaste, permanecerá desactivada. Tras el arranque, SIM Pilot solo reanuda la supervisión y la restauración por Wi-Fi que hayas habilitado, sin modificar los interruptores de funciones, los permisos ni las restricciones en la pantalla de bloqueo. Aunque el inicio automático esté desactivado, puedes reanudar estas funciones abriendo la aplicación.

## Funciones principales

- Cambio manual y cambio automático cuando la calidad de conexión disminuye.
- Al conectarse a Wi-Fi, restaura la SIM preferida por separado para datos móviles, llamadas y mensajes.
- Visualización de señal, celda y calidad de conexión por cada SIM (incluido el respaldo de `SignalStrength` en Android 16 y One UI 7/8/9).
- Gestión de planes de datos compatible con planes mensuales, períodos personalizados, múltiples paquetes adicionales y saldo restante introducido manualmente.
- Supresión de cambios durante llamadas, junto con medidas de protección como comprobaciones consecutivas, tiempos de espera (cooldown), histéresis, supresión de efecto ping-pong, retroceso (backoff) por candidata y retención temporal tras cambios manuales.
- Verifica la calidad real de la conexión antes de un cambio temporal para evitar cambios innecesarios cuando solo bajan las barras de señal. Si el sistema tarda en reflejar la validación de red, SIM Pilot ejecuta directamente pruebas de conectividad acotadas y sin bloqueos para comprobar el acceso real.
- En las mediciones de velocidad, cuando hay datos suficientes, se prioriza el rendimiento en estado estable, excluyendo la latencia inicial de conexión.
- **Modo de ahorro de energía (control automático de 4G al estilo 5G Auto)**: utiliza únicamente `ALLOWED_NETWORK_TYPES_REASON_POWER` mediante Shizuku / Sui sin sobrescribir el tipo de red preferido del usuario (`REASON_USER`), restringiendo y restaurando 5G NR automáticamente en Wi-Fi, con la pantalla apagada (margen de 15 s), en desplazamientos rápidos (detección de cambios de celda con retención de 3 min) y con batería baja (≤20%, se desactiva al ≥25% o al cargar), con selección de SIM objetivo, protección durante llamadas y restauración automática garantizada.
- Optimizaciones de batería y consumo de datos: pausa de la supervisión con la pantalla apagada, reducción de activaciones innecesarias cuando el cambio automático está desactivado (modo solo restauración por Wi-Fi), reducción de la frecuencia de pruebas periódicas de velocidad, comprobaciones de la SIM alternativa y actualizaciones de radio en el modo de ahorro y durante desplazamientos rápidos, intervalo de 5 minutos con supresión de disparadores celulares en Wi-Fi estable y reanudación automática tras reiniciar el dispositivo o actualizar la aplicación.
- Visualización y exportación de registros de diagnóstico almacenados localmente en el dispositivo.
- Las tres pantallas —**Inicio**, **Radio** y **Ajustes**— están creadas con Jetpack Compose y Material 3. En **Ajustes**, **Material You** (activado por defecto) adapta los colores del tema a tu fondo de pantalla mediante Dynamic Color; al desactivarlo vuelve al tema azul estándar.
- Desde **Ajustes** → **Licencias** puedes abrir una lista única a pantalla completa con SIM Pilot y sus bibliotecas de código abierto. Permite buscar por nombre, licencia o ID y abrir cada entrada para leer el texto completo de la licencia o copiarlo al portapapeles.
- **Compatibilidad completa con 10 idiomas**: japonés, inglés, coreano, chino simplificado, chino tradicional, ruso, portugués (Brasil), indonesio, turco y español, con soporte para el selector de idioma por aplicación en Android 13 y posteriores (`locales_config.xml`).

## Requisitos y configuración inicial

Se necesita un dispositivo DSDV compatible con `arm64-v8a` con Android 12 (API 31) o superior, además de Shizuku o Shizuku Plus. Es compatible con Android 16 y One UI 7/8/9, y solo habilita las funciones para las que se detecta un método de cambio compatible en el dispositivo.

La versión estable `v1.12.2` tiene como target SDK la API 37. Para mantener reducido el tamaño del APK, la compilación de lanzamiento reduce el código con R8, elimina los recursos sin usar e incluye únicamente los 10 idiomas compatibles (`en`, `ja`, `ko`, `zh-CN`, `zh-TW`, `ru`, `pt-BR`, `id`, `tr`, `es`).

1. Instala el APK desde [OneUI Mods Manager](https://github.com/OneUI-Mods/OneUIModsManager) o [GitHub Releases](https://github.com/OneUI-Mods/sim-pilot/releases/latest).
2. Inicia Shizuku y autoriza el acceso a SIM Pilot.
3. Concede los permisos de teléfono y ubicación, y excluye la aplicación de la optimización de batería si es necesario.
4. Revisa en **Ajustes** los criterios de calidad, el comportamiento al conectarse a Wi-Fi y los planes de datos.
5. Activa **Cambiar SIM de datos automáticamente**.

## Consumo de datos y limitaciones

Las mediciones de calidad consumen datos de red. La conmutación automática por fallo y los disparadores celulares se detienen mientras estás conectado a Wi-Fi, y la supervisión junto con las mediciones de red se detienen con la pantalla apagada. El cambio o la comparación pueden interrumpir brevemente la conexión. Aunque el cambio se suprime durante las llamadas, no se garantiza el funcionamiento ininterrumpido de todas las aplicaciones de comunicación.

El conteo de datos restantes del sistema operativo puede presentar retrasos. Consulta a tu operador para facturación y saldo exacto, y utiliza el saldo manual si es necesario. Incluso con la restauración automática activada, el cambio espera hasta que Shizuku esté en ejecución.

## Privacidad y desactivación

Los registros de diagnóstico se guardan localmente en el dispositivo. No se registran números de teléfono, ICCID ni IMEI. Sin embargo, los registros incluyen nombres de operador, valores de señal, identificadores de celda, consumo de datos e historial de cambios, por lo que debes revisarlos antes de compartirlos. Las comprobaciones de conectividad usan los puntos de conexión de verificación de Android y las pruebas de velocidad usan Cloudflare Speed Test.

Para detener el cambio automático, desactiva el interruptor correspondiente. Si hace falta, restablece manualmente las SIM predeterminadas de datos, llamadas y mensajes.

## Desarrollo y licencia

Consulta la [guía para desarrolladores (en japonés)](development.md) para ver las instrucciones de compilación, la arquitectura y la verificación, y el [entorno de compilación](build-environment.md) para las versiones de las herramientas. Informa de problemas en [Issues](https://github.com/OneUI-Mods/sim-pilot/issues) indicando el modelo del dispositivo, las versiones del sistema operativo y de la aplicación de destino, y los pasos para reproducir el problema.

SIM Pilot es **All rights reserved** (todos los derechos reservados), tal como se indica en [LICENSE](../LICENSE). Que el repositorio sea público no otorga permiso de redistribución. Consulta [THIRD_PARTY_NOTICES.md](../THIRD_PARTY_NOTICES.md) para conocer los componentes de terceros.

[Catálogo de aplicaciones de OneUI Mods](https://github.com/OneUI-Mods)

## Apoya el desarrollo

Si este proyecto te resulta útil, puedes apoyar mi trabajo a través de [GitHub Sponsors](https://github.com/sponsors/ryuya0124).

[![Apoya el desarrollo](https://img.shields.io/badge/Sponsor-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white)](https://github.com/sponsors/ryuya0124)
