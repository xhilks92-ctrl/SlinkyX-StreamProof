# SlinkyX Forge — StreamProof

Patched build for SlinkyX Forge 1.8.9. Der Client-UI-Framebuffer von SlinkyX wird vor der Bildschirmausgabe aus dem Spiel-Frame entfernt und in ein separates, capture-exkludiertes Overlay gespiegelt. Das Spiel-Fenster bleibt clean; die UI ist lokal weiterhin sichtbar.

## Install

`SlinkyX-StreamProof.jar` als `mods/SlinkyX.jar` in die Forge-1.8.9-Instanz legen. Kein zusätzlicher Native-Agent und keine separaten JNA-Dateien nötig.

Im Testclient `1.8.9` ist der Build bereits installiert. Der Download liegt unter `Downloads/SlinkyX-StreamProof.jar`.

## Was umgeleitet wird

- ClickGui (`GUI` / `RecoveredGuiScreen`)
- Mod Overlay / ArrayList
- Notifications
- alle weiteren Elemente, die SlinkyX über seinen UI-Framebuffer (`ForgeUiSurface`) zeichnet

Lokal sichtbar, in OBS/Discord/System-Screenshots nicht enthalten.

## Was nicht umgeleitet wird

Diese Elemente zeichnen direkt in die Welt bzw. als Forge-HUD und bleiben deshalb im Capture sichtbar:

- ESP, Tracers, NameTags, Chams, Block-ESP usw.
- das `made by ragehub`-Watermark
- Vanilla-HUD und Vanilla-Screens
- alte `GuiModuleList`-/`GuiModuleSettings`-Screens

Die StreamProof-Funktion ist immer aktiv. Es gibt keinen Schalter im GUI.

## Aufbau

- `src/dev/slinky/client/stream/StreamProof.java`: klont das Ziel-Frame, liest das UI-Frame, stellt das saubere Frame zurück.
- `src/dev/slinky/client/stream/CaptureFramebuffer.java`: temporärer FBO für das saubere Frame.
- `src/dev/slinky/client/stream/bridge/`: UI-Overlay und OS-Anbindung.
- `src/dev/slinky/client/stream/BridgeLoader.java`: lädt JNA 5.15 isoliert, weil Forge 1.8.9 sonst JNA 3.4.0 aus dem Parent-Classloader nimmt.
- `patch/PatchJar.java`: injiziert `StreamProof.beginUi/endUi` in `ForgeUiSurface.present` und `syncUiVisibility` in `RenderHooks.beforeDisplay`; kopiert neue Klassen und JNA in das Zieljar.

## Build

```bash
./build.sh "/pfad/zu/SlinkyX.jar" "/pfad/zu/SlinkyX-StreamProof.jar"
```

Voraussetzungen: JDK 8 zum Kompilieren, ein JDK 21 zum Ausführen des Patchers, LWJGL 2.9.4 und das Original-SlinkyX-Jar. Die JNA- und ASM-Jars liegen in `lib/`.

## Plattform

- macOS: transparentes Full-Frame-Overlay über AWT, `NSWindow.sharingType = 0`, Overlay-Fenster mit hohem Level.
- Windows: natives Topmost-Overlay mit `SetWindowDisplayAffinity(WDA_EXCLUDEFROMCAPTURE)`, `WM_NCHITTEST`-Click-Through und GDI-Darstellung.
- Linux: nicht implementiert; der Patch fällt dort auf normal gerenderte UI zurück.
