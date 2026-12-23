package dev.slinky.client.stream.bridge;

public final class Bridge {
    private static Overlay overlay;

    private Bridge() {
    }

    public static boolean create() {
        if (overlay != null && overlay.isUsable()) {
            return true;
        }

        try {
            overlay = OverlayFactory.create();
        } catch (Throwable throwable) {
            System.out.println("[Slinky StreamProof] " + throwable);
            overlay = null;
        }
        return overlay != null && overlay.isUsable();
    }

    public static boolean isUsable() {
        return overlay != null && overlay.isUsable();
    }

    public static void update(int targetFramebuffer, int width, int height, long now) {
        if (overlay == null) {
            return;
        }

        try {
            overlay.update(targetFramebuffer, width, height, now);
        } catch (Throwable throwable) {
            System.out.println("[Slinky StreamProof] " + throwable);
            overlay.hide();
        }
    }

    public static void hide() {
        if (overlay != null) {
            try {
                overlay.hide();
            } catch (Throwable ignored) {
            }
        }
    }
}
