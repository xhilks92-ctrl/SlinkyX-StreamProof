package dev.slinky.client.stream;

import java.nio.ByteBuffer;
import org.lwjgl.opengl.ARBFramebufferObject;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GLContext;

final class CaptureFramebuffer {
    private static final int GL_READ_BUFFER = 0x0C02;
    private static final int GL_DRAW_BUFFER = 0x0C01;
    private static final int GL_BACK = 0x0405;
    private static final int GL_COLOR_ATTACHMENT0 = 0x8CE0;
    private static final int GL_RGBA8 = 0x8058;
    private static final int GL_CLAMP_TO_EDGE = 0x812F;

    private int width;
    private int height;
    private int framebuffer = -1;
    private int texture = -1;

    boolean ensure(int width, int height) {
        if (!supported()) {
            return false;
        }

        if (this.framebuffer != -1 && this.width == width && this.height == height) {
            return true;
        }

        this.destroy();
        int previousDraw = GL11.glGetInteger(ARBFramebufferObject.GL_DRAW_FRAMEBUFFER_BINDING);
        int previousRead = GL11.glGetInteger(ARBFramebufferObject.GL_READ_FRAMEBUFFER_BINDING);
        int previousTexture = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);

        try {
            this.texture = GL11.glGenTextures();
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, this.texture);
            GL11.glTexParameterf(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, (float)GL11.GL_NEAREST);
            GL11.glTexParameterf(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, (float)GL11.GL_NEAREST);
            GL11.glTexParameterf(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, (float)GL_CLAMP_TO_EDGE);
            GL11.glTexParameterf(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, (float)GL_CLAMP_TO_EDGE);
            GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL_RGBA8, width, height, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer)null);

            this.framebuffer = ARBFramebufferObject.glGenFramebuffers();
            ARBFramebufferObject.glBindFramebuffer(ARBFramebufferObject.GL_FRAMEBUFFER, this.framebuffer);
            ARBFramebufferObject.glFramebufferTexture2D(
                ARBFramebufferObject.GL_FRAMEBUFFER,
                GL_COLOR_ATTACHMENT0,
                GL11.GL_TEXTURE_2D,
                this.texture,
                0
            );

            if (ARBFramebufferObject.glCheckFramebufferStatus(ARBFramebufferObject.GL_FRAMEBUFFER) != ARBFramebufferObject.GL_FRAMEBUFFER_COMPLETE) {
                this.destroy();
                return false;
            }

            this.width = width;
            this.height = height;
            return true;
        } finally {
            ARBFramebufferObject.glBindFramebuffer(ARBFramebufferObject.GL_DRAW_FRAMEBUFFER, previousDraw);
            ARBFramebufferObject.glBindFramebuffer(ARBFramebufferObject.GL_READ_FRAMEBUFFER, previousRead);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, previousTexture);
        }
    }

    boolean copyFrom(int sourceFramebuffer) {
        return this.blit(sourceFramebuffer, this.framebuffer);
    }

    boolean copyTo(int destinationFramebuffer) {
        return this.blit(this.framebuffer, destinationFramebuffer);
    }

    private boolean blit(int sourceFramebuffer, int destinationFramebuffer) {
        if (!supported() || this.framebuffer == -1 || sourceFramebuffer == destinationFramebuffer) {
            return false;
        }

        int previousRead = GL11.glGetInteger(ARBFramebufferObject.GL_READ_FRAMEBUFFER_BINDING);
        int previousDraw = GL11.glGetInteger(ARBFramebufferObject.GL_DRAW_FRAMEBUFFER_BINDING);
        boolean scissor = GL11.glIsEnabled(GL11.GL_SCISSOR_TEST);
        if (scissor) {
            GL11.glDisable(GL11.GL_SCISSOR_TEST);
        }

        int sourceReadBuffer = -1;
        int destinationDrawBuffer = -1;
        boolean sourceBufferChanged = false;
        boolean destinationBufferChanged = false;

        try {
            ARBFramebufferObject.glBindFramebuffer(ARBFramebufferObject.GL_READ_FRAMEBUFFER, sourceFramebuffer);
            sourceReadBuffer = GL11.glGetInteger(GL_READ_BUFFER);
            int wantedReadBuffer = sourceFramebuffer == 0 ? GL_BACK : GL_COLOR_ATTACHMENT0;
            if (sourceReadBuffer != wantedReadBuffer) {
                GL11.glReadBuffer(wantedReadBuffer);
                sourceBufferChanged = true;
            }

            ARBFramebufferObject.glBindFramebuffer(ARBFramebufferObject.GL_DRAW_FRAMEBUFFER, destinationFramebuffer);
            destinationDrawBuffer = GL11.glGetInteger(GL_DRAW_BUFFER);
            int wantedDrawBuffer = destinationFramebuffer == 0 ? GL_BACK : GL_COLOR_ATTACHMENT0;
            if (destinationDrawBuffer != wantedDrawBuffer) {
                GL11.glDrawBuffer(wantedDrawBuffer);
                destinationBufferChanged = true;
            }

            ARBFramebufferObject.glBlitFramebuffer(
                0,
                0,
                this.width,
                this.height,
                0,
                0,
                this.width,
                this.height,
                GL11.GL_COLOR_BUFFER_BIT,
                GL11.GL_NEAREST
            );
            return true;
        } catch (Throwable ignored) {
            return false;
        } finally {
            if (sourceBufferChanged) {
                ARBFramebufferObject.glBindFramebuffer(ARBFramebufferObject.GL_READ_FRAMEBUFFER, sourceFramebuffer);
                GL11.glReadBuffer(sourceReadBuffer);
            }

            if (destinationBufferChanged) {
                ARBFramebufferObject.glBindFramebuffer(ARBFramebufferObject.GL_DRAW_FRAMEBUFFER, destinationFramebuffer);
                GL11.glDrawBuffer(destinationDrawBuffer);
            }

            ARBFramebufferObject.glBindFramebuffer(ARBFramebufferObject.GL_READ_FRAMEBUFFER, previousRead);
            ARBFramebufferObject.glBindFramebuffer(ARBFramebufferObject.GL_DRAW_FRAMEBUFFER, previousDraw);
            if (scissor) {
                GL11.glEnable(GL11.GL_SCISSOR_TEST);
            }
        }
    }

    private void destroy() {
        if (this.framebuffer != -1) {
            ARBFramebufferObject.glDeleteFramebuffers(this.framebuffer);
            this.framebuffer = -1;
        }

        if (this.texture != -1) {
            GL11.glDeleteTextures(this.texture);
            this.texture = -1;
        }

        this.width = 0;
        this.height = 0;
    }

    static boolean supported() {
        return GLContext.getCapabilities().GL_ARB_framebuffer_object;
    }
}
