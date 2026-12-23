package dev.slinky.client.stream.bridge;

import com.sun.jna.Function;
import com.sun.jna.Library;
import com.sun.jna.Native;
import com.sun.jna.NativeLibrary;
import com.sun.jna.Pointer;
import java.awt.Canvas;
import java.awt.Color;
import java.awt.Frame;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Window;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.swing.SwingUtilities;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.ARBFramebufferObject;
import org.lwjgl.opengl.Display;
import org.lwjgl.opengl.GL11;

final class MacFrameOverlay implements Overlay {
    private static final long FRAME_INTERVAL = 12_000_000L;
    private static final long CONTENT_QUERY = 50_000_000L;
    private static final long CONTENT_SETTLE = 500_000_000L;
    private static final int GL_BGRA = 0x80E1;
    private static final int GL_UNSIGNED_BYTE = 0x1401;
    private static final int GL_READ_BUFFER = 0x0C02;
    private static final int GL_PACK_ALIGNMENT = 0x0D05;
    private static final int GL_PACK_ROW_LENGTH = 0x0D02;
    private static final int GL_PACK_SKIP_ROWS = 0x0D03;
    private static final int GL_PACK_SKIP_PIXELS = 0x0D04;
    private static final int GL_COLOR_ATTACHMENT0 = 0x8CE0;
    private static final int GL_BACK = 0x0405;
    private static final long WINDOW_BEHAVIOR = 321L;
    private static final long OVERLAY_LEVEL = 1000L;

    private static Function msgSend;
    private static Pointer selSetSharingType;
    private static Pointer selSetIgnoresMouseEvents;
    private static Pointer selSetHasShadow;
    private static Pointer selSetCollectionBehavior;
    private static Pointer selSetLevel;
    private static Pointer selOrderFrontRegardless;
    private static Pointer selSharingType;

    private final Window window;
    private final Object lock = new Object();
    private final AtomicBoolean repaintQueued = new AtomicBoolean();
    private int contentX;
    private int contentY;
    private int contentWidth;
    private int contentHeight;
    private boolean contentKnown;
    private long lastContentQuery;
    private long contentChangedAt;
    private Canvas canvas;
    private long nsWindow;
    private BufferedImage image;
    private int[] pixels;
    private ByteBuffer readBuffer;
    private IntBuffer readInts;
    private int imageWidth;
    private int imageHeight;
    private volatile boolean active;
    private volatile boolean requestedVisible;
    private volatile boolean visible;
    private volatile int frameX;
    private volatile int frameY;
    private volatile int frameWidth;
    private volatile int frameHeight;
    private int lastX = Integer.MIN_VALUE;
    private int lastY = Integer.MIN_VALUE;
    private int lastWidth = -1;
    private int lastHeight = -1;
    private long lastFrame;

    private MacFrameOverlay(Window window) {
        this.window = window;
    }

    static MacFrameOverlay create() {
        if (!Display.isCreated()) {
            return null;
        }

        initObjc();
        MacWindows.WindowInfo game = MacWindows.findGameWindow();
        if (game == null) {
            return null;
        }

        int width = Display.getWidth();
        int height = Display.getHeight();
        if (Math.abs(game.width - width) > 1 || game.height < height) {
            return null;
        }

        final MacFrameOverlay[] created = new MacFrameOverlay[1];
        Runnable task = () -> {
            created[0] = createOnEdt();
        };

        try {
            if (SwingUtilities.isEventDispatchThread()) {
                task.run();
            } else {
                SwingUtilities.invokeAndWait(task);
            }
        } catch (Exception ignored) {
            return null;
        }

        return created[0];
    }

    private static MacFrameOverlay createOnEdt() {
        Window window = new Window((Frame)null);
        window.setFocusableWindowState(false);
        window.setAutoRequestFocus(false);
        window.setAlwaysOnTop(true);
        window.setBackground(Color.BLACK);
        window.setSize(1, 1);

        MacFrameOverlay overlay = new MacFrameOverlay(window);
        overlay.canvas = overlay.new Surface();
        window.add(overlay.canvas);
        window.addNotify();

        try {
            overlay.nsWindow = nsWindowHandle(window);
        } catch (Exception ignored) {
            window.dispose();
            return null;
        }

        if (overlay.nsWindow == 0L) {
            window.dispose();
            return null;
        }

        return overlay;
    }

    private static void initObjc() {
        if (msgSend != null) {
            return;
        }

        ObjC objc = ObjC.INSTANCE;
        msgSend = NativeLibrary.getInstance("objc").getFunction("objc_msgSend");
        selSetSharingType = objc.sel_registerName("setSharingType:");
        selSetIgnoresMouseEvents = objc.sel_registerName("setIgnoresMouseEvents:");
        selSetHasShadow = objc.sel_registerName("setHasShadow:");
        selSetCollectionBehavior = objc.sel_registerName("setCollectionBehavior:");
        selSetLevel = objc.sel_registerName("setLevel:");
        selOrderFrontRegardless = objc.sel_registerName("orderFrontRegardless");
        selSharingType = objc.sel_registerName("sharingType");
    }

    @Override
    public boolean isUsable() {
        return this.nsWindow != 0L && this.window.isDisplayable();
    }

    @Override
    public void update(int targetFramebuffer, int width, int height, long now) {
        if (width <= 0 || height <= 0) {
            return;
        }

        boolean wasActive = this.active;
        this.active = Display.isActive();
        if (!this.active) {
            this.hide();
            return;
        }

        this.updateContent(now, !wasActive);
        if (!this.contentKnown || now - this.contentChangedAt < CONTENT_SETTLE) {
            this.hide();
            return;
        }

        this.requestedVisible = true;
        int targetX = this.contentX;
        int targetY = this.contentY;
        int targetWidth = Math.max(1, this.contentWidth);
        int targetHeight = Math.max(1, this.contentHeight);
        boolean moved = targetX != this.frameX || targetY != this.frameY
            || targetWidth != this.frameWidth || targetHeight != this.frameHeight;
        if (this.visible && !moved && now - this.lastFrame < FRAME_INTERVAL) {
            return;
        }

        this.ensureImage(width, height);
        this.readFramebuffer(targetFramebuffer, width, height);
        this.frameX = targetX;
        this.frameY = targetY;
        this.frameWidth = targetWidth;
        this.frameHeight = targetHeight;
        this.lastFrame = now;
        this.scheduleRepaint();
    }

    private void readFramebuffer(int source, int width, int height) {
        synchronized (this.lock) {
            int previousRead = GL11.glGetInteger(ARBFramebufferObject.GL_READ_FRAMEBUFFER_BINDING);
            int sourceReadBuffer = -1;
            boolean changedBuffer = false;
            int previousAlignment = GL11.glGetInteger(GL_PACK_ALIGNMENT);
            int previousRowLength = GL11.glGetInteger(GL_PACK_ROW_LENGTH);
            int previousSkipRows = GL11.glGetInteger(GL_PACK_SKIP_ROWS);
            int previousSkipPixels = GL11.glGetInteger(GL_PACK_SKIP_PIXELS);

            try {
                ARBFramebufferObject.glBindFramebuffer(ARBFramebufferObject.GL_READ_FRAMEBUFFER, source);
                sourceReadBuffer = GL11.glGetInteger(GL_READ_BUFFER);
                int wantedBuffer = source == 0 ? GL_BACK : GL_COLOR_ATTACHMENT0;
                if (sourceReadBuffer != wantedBuffer) {
                    GL11.glReadBuffer(wantedBuffer);
                    changedBuffer = true;
                }

                GL11.glPixelStorei(GL_PACK_ALIGNMENT, 4);
                GL11.glPixelStorei(GL_PACK_ROW_LENGTH, 0);
                GL11.glPixelStorei(GL_PACK_SKIP_ROWS, 0);
                GL11.glPixelStorei(GL_PACK_SKIP_PIXELS, 0);
                this.readBuffer.clear();
                GL11.glReadPixels(0, 0, width, height, GL_BGRA, GL_UNSIGNED_BYTE, this.readBuffer);
                for (int row = 0; row < height; row++) {
                    this.readInts.position((height - 1 - row) * width);
                    this.readInts.get(this.pixels, row * width, width);
                }
            } finally {
                if (changedBuffer) {
                    GL11.glReadBuffer(sourceReadBuffer);
                }

                ARBFramebufferObject.glBindFramebuffer(ARBFramebufferObject.GL_READ_FRAMEBUFFER, previousRead);
                GL11.glPixelStorei(GL_PACK_ALIGNMENT, previousAlignment);
                GL11.glPixelStorei(GL_PACK_ROW_LENGTH, previousRowLength);
                GL11.glPixelStorei(GL_PACK_SKIP_ROWS, previousSkipRows);
                GL11.glPixelStorei(GL_PACK_SKIP_PIXELS, previousSkipPixels);
            }
        }
    }

    private void updateContent(long now, boolean force) {
        if (!force && now - this.lastContentQuery < CONTENT_QUERY) {
            return;
        }

        this.lastContentQuery = now;
        MacWindows.WindowInfo game;
        try {
            game = MacWindows.findGameWindow();
        } catch (Throwable ignored) {
            game = null;
        }

        if (game == null) {
            this.contentKnown = false;
            this.contentChangedAt = now;
            return;
        }

        int width = Display.getWidth();
        int height = Display.getHeight();
        int x = game.x;
        int y = game.y + (game.height - height);
        if (!this.contentKnown || Math.abs(x - this.contentX) > 1 || Math.abs(y - this.contentY) > 1
            || width != this.contentWidth || height != this.contentHeight) {
            this.contentX = x;
            this.contentY = y;
            this.contentWidth = width;
            this.contentHeight = height;
            this.contentKnown = true;
            this.contentChangedAt = now;
        }
    }

    private void ensureImage(int width, int height) {
        synchronized (this.lock) {
            if (this.image != null && this.imageWidth == width && this.imageHeight == height) {
                return;
            }

            this.image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
            this.pixels = ((DataBufferInt)this.image.getRaster().getDataBuffer()).getData();
            this.readBuffer = BufferUtils.createByteBuffer(width * height * 4).order(ByteOrder.LITTLE_ENDIAN);
            this.readInts = this.readBuffer.asIntBuffer();
            this.imageWidth = width;
            this.imageHeight = height;
        }
    }

    private void scheduleRepaint() {
        if (this.repaintQueued.compareAndSet(false, true)) {
            SwingUtilities.invokeLater(this::onEdtUpdate);
        }
    }

    private void onEdtUpdate() {
        this.repaintQueued.set(false);
        if (!this.requestedVisible || !this.active || !this.window.isDisplayable()) {
            this.setVisible(false);
            return;
        }

        int width = this.frameWidth;
        int height = this.frameHeight;
        if (width <= 0 || height <= 0) {
            this.setVisible(false);
            return;
        }

        try {
            if (this.frameX != this.lastX || this.frameY != this.lastY || width != this.lastWidth || height != this.lastHeight) {
                this.window.setBounds(this.frameX, this.frameY, width, height);
                this.lastX = this.frameX;
                this.lastY = this.frameY;
                this.lastWidth = width;
                this.lastHeight = height;
                this.applyNativeProperties();
                orderFrontRegardless(this.nsWindow);
            }

            if (!this.window.isVisible()) {
                this.applyNativeProperties();
                this.window.setVisible(true);
                this.applyNativeProperties();
                orderFrontRegardless(this.nsWindow);
                this.visible = true;
            }

            this.canvas.repaint();
        } catch (Throwable ignored) {
            this.setVisible(false);
        }
    }

    private void setVisible(boolean show) {
        if (this.window.isDisplayable() && this.window.isVisible() != show) {
            this.window.setVisible(show);
        }

        this.visible = show;
    }

    private void applyNativeProperties() {
        this.window.setFocusableWindowState(false);
        this.window.setAutoRequestFocus(false);
        setSharingType(this.nsWindow, 0);
        setIgnoresMouseEvents(this.nsWindow, true);
        setHasShadow(this.nsWindow, false);
        setCollectionBehavior(this.nsWindow, WINDOW_BEHAVIOR);
        setLevel(this.nsWindow, OVERLAY_LEVEL);
    }

    @Override
    public void hide() {
        this.requestedVisible = false;
        if (!this.visible) {
            return;
        }

        if (SwingUtilities.isEventDispatchThread()) {
            this.setVisible(false);
        } else {
            SwingUtilities.invokeLater(() -> {
                if (!MacFrameOverlay.this.requestedVisible) {
                    MacFrameOverlay.this.setVisible(false);
                }
            });
        }
    }

    private boolean paint(Graphics graphics) {
        synchronized (this.lock) {
            if (this.image == null) {
                return false;
            }

            Graphics2D graphics2D = (Graphics2D)graphics;
            Object hint = graphics2D.getRenderingHint(RenderingHints.KEY_INTERPOLATION);
            graphics2D.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            graphics2D.drawImage(this.image, 0, 0, this.canvas.getWidth(), this.canvas.getHeight(), null);
            if (hint != null) {
                graphics2D.setRenderingHint(RenderingHints.KEY_INTERPOLATION, hint);
            }
        }

        return true;
    }

    private static long nsWindowHandle(Window window) throws Exception {
        Object peer = window.getPeer();
        if (peer == null) {
            window.addNotify();
            peer = window.getPeer();
        }

        if (peer == null) {
            return 0L;
        }

        Object platformWindow = peer.getClass().getMethod("getPlatformWindow").invoke(peer);
        Field pointer = Class.forName("sun.lwawt.macosx.CFRetainedResource").getDeclaredField("ptr");
        pointer.setAccessible(true);
        return pointer.getLong(platformWindow);
    }

    private static void setLevel(long nsWindow, long level) {
        msgSend.invoke(Void.class, new Object[]{Pointer.createConstant(nsWindow), selSetLevel, Long.valueOf(level)});
    }

    private static void orderFrontRegardless(long nsWindow) {
        msgSend.invoke(Void.class, new Object[]{Pointer.createConstant(nsWindow), selOrderFrontRegardless});
    }

    private static void setSharingType(long nsWindow, int sharingType) {
        msgSend.invoke(Void.class, new Object[]{Pointer.createConstant(nsWindow), selSetSharingType, Long.valueOf(sharingType)});
    }

    private static void setIgnoresMouseEvents(long nsWindow, boolean ignore) {
        msgSend.invoke(Void.class, new Object[]{Pointer.createConstant(nsWindow), selSetIgnoresMouseEvents, Byte.valueOf((byte)(ignore ? 1 : 0))});
    }

    private static void setHasShadow(long nsWindow, boolean shadow) {
        msgSend.invoke(Void.class, new Object[]{Pointer.createConstant(nsWindow), selSetHasShadow, Byte.valueOf((byte)(shadow ? 1 : 0))});
    }

    private static void setCollectionBehavior(long nsWindow, long behavior) {
        msgSend.invoke(Void.class, new Object[]{Pointer.createConstant(nsWindow), selSetCollectionBehavior, Long.valueOf(behavior)});
    }

    private final class Surface extends Canvas {
        @Override
        public void paint(Graphics graphics) {
            if (!MacFrameOverlay.this.paint(graphics)) {
                graphics.setColor(Color.BLACK);
                graphics.fillRect(0, 0, this.getWidth(), this.getHeight());
            }
        }
    }

    private interface ObjC extends Library {
        ObjC INSTANCE = Native.load("objc", ObjC.class);

        Pointer sel_registerName(String name);
    }
}
