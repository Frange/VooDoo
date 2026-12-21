# Herramientas de prueba

- `e2e-hls.sh`: prueba de punta a punta en un emulador (descarga HLS con pausa y reanudación, y comprobación del MP4 final).
- `devtools-nav.js`: navega el WebView de la app vía DevTools (`adb forward tcp:9555 localabstract:webview_devtools_remote_<pid>`).
  Solo funciona con el APK **debug** (el release no habilita la depuración del WebView).
