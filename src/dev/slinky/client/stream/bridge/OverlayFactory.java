package dev.slinky.client.stream.bridge;

import java.util.Locale;

final class OverlayFactory {
    private OverlayFactory() {
    }

    static Overlay create() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (os.contains("mac")) {
            return MacFrameOverlay.create();
        }

        if (os.contains("win")) {
            return WindowsFrameOverlay.create();
        }

        return null;
    }
}
