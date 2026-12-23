package dev.slinky.client.stream.bridge;

interface Overlay {
    boolean isUsable();

    void update(int targetFramebuffer, int width, int height, long now);

    void hide();
}
