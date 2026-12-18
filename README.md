# VooDoo
Navegador Android (KMP + Compose Multiplatform) sin anuncios ni pop-ups, con detección y descarga de vídeos. Uso interno.

- `shared/`: modelos, interfaz `VooDooPlatform` y UI común (Descargando, Finalizado, Ajustes).
- `androidApp/`: WebView + bloqueador, detección de vídeo (MP4 / HLS multi-calidad), motor de descargas, biometría/PIN, reproductor, actualizador.

Compilar: `JAVA_HOME=<JDK17> ./gradlew :androidApp:assembleDebug`

## Actualizaciones (repo privado)
1. Crea un keystore y guarda secrets: VOODOO_KEYSTORE_B64, VOODOO_KEYSTORE_PASSWORD, VOODOO_KEY_ALIAS, VOODOO_KEY_PASSWORD.
2. `git tag v0.2.0 && git push --tags` → el workflow publica el APK firmado en Releases.
3. En la app: Ajustes → repo `usuario/repo` + token fine-grained (solo Contents: read).
La firma debe ser siempre la misma clave.
