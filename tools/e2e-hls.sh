#!/bin/bash
# Prueba de punta a punta de una descarga HLS en un emulador (AVD "voodoo", sin audio ni ventana).
# Descarga un vídeo de pruebas público de Apple, PAUSA y REANUDA a mitad, y comprueba el MP4 resultante.
# Uso:  WIPE=1 tools/e2e-hls.sh     (WIPE=1 = emulador limpio; tarda más en arrancar)
# Requisitos: Android SDK (adb + emulator), node, el APK debug compilado. Coordenadas pensadas para 1080x2400.
set -u
ADB=~/Library/Android/sdk/platform-tools/adb
NODE=${NODE:-node}
HERE="$(cd "$(dirname "$0")" && pwd)"; ROOT="$HERE/.."
OUT=${OUT:-/tmp/voodoo-e2e}; mkdir -p "$OUT"
APK="$ROOT/androidApp/build/outputs/apk/debug/androidApp-debug.apk"
D=/sdcard/Android/data/app.voodoo/files/Voodoo
VIDEO=${VIDEO:-https://devstreaming-cdn.apple.com/videos/streaming/examples/bipbop_16x9/bipbop_16x9_variant.m3u8}
WIPE_FLAG=""; [ "${WIPE:-0}" = "1" ] && WIPE_FLAG="-wipe-data"

$ADB emu kill >/dev/null 2>&1; sleep 8
(ANDROID_SDK_ROOT=~/Library/Android/sdk nohup ~/Library/Android/sdk/emulator/emulator -avd voodoo -no-window -no-audio -no-snapshot -no-boot-anim -gpu swiftshader_indirect $WIPE_FLAG > "$OUT/emu.log" 2>&1 &)
sleep 30; for i in $(seq 1 80); do [ "$($ADB shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = "1" ] && break; sleep 5; done
for i in $(seq 1 40); do l=$($ADB shell cat /proc/loadavg | cut -d' ' -f1); [ "${l%.*}" -lt 4 ] && break; sleep 15; done
$ADB install -r "$APK" | tail -1
$ADB shell locksettings set-pin 1234 >/dev/null; $ADB shell svc power stayon true
$ADB shell pm grant app.voodoo android.permission.POST_NOTIFICATIONS
$ADB shell input keyevent 224; sleep 1; $ADB shell input swipe 540 2000 540 600 200; sleep 1; $ADB shell input text 1234; $ADB shell input keyevent 66; sleep 6
$ADB shell am start -n app.voodoo/app.voodoo.android.MainActivity >/dev/null; sleep 15
for i in 1 2 3; do $ADB shell input text 1234; $ADB shell input keyevent 66; sleep 6; $ADB shell dumpsys window | grep -q "mCurrentFocus=.*app.voodoo/app.voodoo.android.MainActivity" && break; done
PID=$($ADB shell pidof app.voodoo | tr -d '\r'); $ADB forward tcp:9555 localabstract:webview_devtools_remote_$PID >/dev/null
$ADB shell input tap 480 137; sleep 3; $ADB shell input text "example.com"; $ADB shell input keyevent 66; sleep 12
$NODE "$HERE/devtools-nav.js" "$VIDEO" >/dev/null; sleep 20
$ADB shell input tap 963 2072; sleep 4          # botón flotante de descarga
$ADB shell input tap 941 2360; sleep 3          # la calidad más pequeña de la lista
sleep 20; $ADB shell input tap 400 2265; sleep 2  # pestaña Descargando
echo "-- pausa"; $ADB shell input tap 808 691; sleep 8
echo "-- reanuda"; $ADB shell input tap 808 691
for i in $(seq 1 40); do sleep 8; n=$($ADB shell "ls $D/*.hls 2>/dev/null | wc -l" | tr -d '\r '); p=$($ADB shell "ls -la $D | grep part" | awk '{print $5}'); echo "t=$((i*8)) trozos=$n parte=$p"; [ $i -gt 3 ] && [ "$n" = "0" ] && break; done
$ADB shell "ls -la $D" | awk '{print $5, $NF}'
echo "-- errores de la app:"; $ADB logcat -d | grep -E " E VooDoo" -A2 | head -6
$ADB shell "cd $D && for f in *.mp4; do cp \"\$f\" /sdcard/Movies/out.mp4; done"; $ADB pull /sdcard/Movies/out.mp4 "$OUT/out.mp4" | tail -1
afinfo "$OUT/out.mp4" 2>/dev/null | grep -E "estimated duration|audio packets" || echo "(afinfo solo existe en macOS)"
echo FIN
