package dev.slinky.client.stream.bridge;

import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.platform.win32.GDI32;
import com.sun.jna.platform.win32.Kernel32;
import com.sun.jna.platform.win32.User32;
import com.sun.jna.platform.win32.WinDef;
import com.sun.jna.platform.win32.WinGDI;
import com.sun.jna.platform.win32.WinUser;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.ptr.PointerByReference;
import com.sun.jna.win32.StdCallLibrary;
import java.util.concurrent.CountDownLatch;
import org.lwjgl.opengl.ARBFramebufferObject;
import org.lwjgl.opengl.GL11;

final class WindowsFrameOverlay implements Overlay {
    private static final long FRAME_INTERVAL = 12_000_000L;
    private static final int GL_BGRA = 0x80E1;
    private static final int GL_UNSIGNED_BYTE = 0x1401;
    private static final int GL_READ_BUFFER = 0x0C02;
    private static final int GL_PACK_ALIGNMENT = 0x0D05;
    private static final int GL_COLOR_ATTACHMENT0 = 0x8CE0;
    private static final int GL_BACK = 0x0405;
    private static final int GWL_EXSTYLE = -20;
    private static final int WS_EX_TRANSPARENT = 0x00000020;
    private static final int WS_EX_TOOLWINDOW = 0x00000080;
    private static final int WS_EX_TOPMOST = 0x00000008;
    private static final int WS_EX_NOACTIVATE = 0x08000000;
    private static final int WS_POPUP = 0x80000000;
    private static final int WDA_EXCLUDEFROMCAPTURE = 0x00000011;
    private static final int SW_SHOWNOACTIVATE = 4;
    private static final int SW_HIDE = 0;
    private static final int SWP_NOACTIVATE = 0x0010;
    private static final int SRCCOPY = 0x00CC0020;
    private static final int WM_NCHITTEST = 0x0084;
    private static final int WM_ERASEBKGND = 0x0014;
    private static final int WM_PAINT = 0x000F;
    private static final int HTTRANSPARENT = -1;
    private static final String WINDOW_CLASS = "SlinkyStreamProofOverlay";
    private static final WinDef.HWND HWND_TOPMOST = new WinDef.HWND(Pointer.createConstant(-1));
    private static volatile WindowsFrameOverlay active;

    private static final WinUser.WindowProc WINDOW_PROC = new WinUser.WindowProc() {
        @Override
        public WinDef.LRESULT callback(WinDef.HWND hwnd, int msg, WinDef.WPARAM wParam, WinDef.LPARAM lParam) {
            if (msg == WM_NCHITTEST) {
                return new WinDef.LRESULT(HTTRANSPARENT);
            }

            if (msg == WM_ERASEBKGND) {
                return new WinDef.LRESULT(1);
            }

            if (msg == WM_PAINT) {
                WindowsFrameOverlay overlay = active;
                if (overlay != null) {
                    overlay.paint();
                }

                User32Ext.INSTANCE.ValidateRect(hwnd, null);
                return new WinDef.LRESULT(0);
            }

            return User32.INSTANCE.DefWindowProc(hwnd, msg, wParam, lParam);
        }
    };

    private final WinDef.HWND gameWindow;
    private final WinDef.HWND window;
    private WinDef.HDC memoryDc;
    private WinDef.HBITMAP bitmap;
    private Pointer bits;
    private int bitmapWidth;
    private int bitmapHeight;
    private boolean visible;
    private long lastFrame;
    private int lastX = Integer.MIN_VALUE;
    private int lastY = Integer.MIN_VALUE;
    private int lastWidth = -1;
    private int lastHeight = -1;

    private WindowsFrameOverlay(WinDef.HWND gameWindow, WinDef.HWND window) {
        this.gameWindow = gameWindow;
        this.window = window;
    }

    static WindowsFrameOverlay create() {
        if (!System.getProperty("os.name", "").toLowerCase().contains("win")) {
            return null;
        }

        final WindowsFrameOverlay[] created = new WindowsFrameOverlay[1];
        final CountDownLatch latch = new CountDownLatch(1);
        Thread thread = new Thread(() -> {
            try {
                created[0] = createOnThisThread();
            } finally {
                latch.countDown();
            }

            if (created[0] == null) {
                return;
            }

            WinUser.MSG message = new WinUser.MSG();
            while (User32.INSTANCE.GetMessage(message, null, 0, 0) > 0) {
                User32.INSTANCE.TranslateMessage(message);
                User32.INSTANCE.DispatchMessage(message);
            }
        }, "Slinky-StreamProof-Overlay");
        thread.setDaemon(true);
        thread.start();

        try {
            latch.await();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return null;
        }

        return created[0];
    }

    private static WindowsFrameOverlay createOnThisThread() {
        WinDef.HWND game = findGameWindow();
        if (game == null) {
            return null;
        }

        WinDef.HINSTANCE instance = new WinDef.HINSTANCE();
        instance.setPointer(Kernel32.INSTANCE.GetModuleHandle(null).getPointer());

        WinUser.WNDCLASSEX windowClass = new WinUser.WNDCLASSEX();
        windowClass.cbSize = windowClass.size();
        windowClass.lpfnWndProc = WINDOW_PROC;
        windowClass.hInstance = instance;
        windowClass.lpszClassName = WINDOW_CLASS;
        User32.INSTANCE.RegisterClassEx(windowClass);

        int style = WS_EX_TRANSPARENT | WS_EX_NOACTIVATE | WS_EX_TOOLWINDOW | WS_EX_TOPMOST;
        WinDef.HWND window = User32.INSTANCE.CreateWindowEx(
            style, WINDOW_CLASS, "", WS_POPUP, 0, 0, 1, 1, game, null, instance, null
        );
        if (window == null || window.getPointer() == null) {
            return null;
        }

        if (!User32Ext.INSTANCE.SetWindowDisplayAffinity(window, WDA_EXCLUDEFROMCAPTURE)) {
            User32.INSTANCE.DestroyWindow(window);
            return null;
        }

        WindowsFrameOverlay overlay = new WindowsFrameOverlay(game, window);
        active = overlay;
        return overlay;
    }

    private static WinDef.HWND findGameWindow() {
        int processId = Kernel32.INSTANCE.GetCurrentProcessId();
        final WinDef.HWND[] best = new WinDef.HWND[1];
        final int[] bestArea = new int[1];
        User32.INSTANCE.EnumWindows(new WinUser.WNDENUMPROC() {
            @Override
            public boolean callback(WinDef.HWND hwnd, Pointer lParam) {
                if (!User32.INSTANCE.IsWindowVisible(hwnd)) {
                    return true;
                }

                if ((User32.INSTANCE.GetWindowLong(hwnd, GWL_EXSTYLE) & WS_EX_TOOLWINDOW) != 0) {
                    return true;
                }

                if (User32.INSTANCE.GetWindowTextLength(hwnd) == 0) {
                    return true;
                }

                IntByReference pid = new IntByReference();
                User32.INSTANCE.GetWindowThreadProcessId(hwnd, pid);
                if (pid.getValue() != processId) {
                    return true;
                }

                WinDef.RECT rect = new WinDef.RECT();
                if (!User32.INSTANCE.GetWindowRect(hwnd, rect)) {
                    return true;
                }

                int area = (rect.right - rect.left) * (rect.bottom - rect.top);
                if (area > bestArea[0]) {
                    bestArea[0] = area;
                    best[0] = hwnd;
                }
                return true;
            }
        }, null);
        return best[0];
    }

    @Override
    public boolean isUsable() {
        return User32.INSTANCE.IsWindow(this.window) && User32.INSTANCE.IsWindow(this.gameWindow);
    }

    @Override
    public void update(int targetFramebuffer, int width, int height, long now) {
        if (width <= 0 || height <= 0) {
            return;
        }

        WinDef.HWND foreground = User32.INSTANCE.GetForegroundWindow();
        if (foreground == null || foreground.getPointer() == null
            || Pointer.nativeValue(foreground.getPointer()) != Pointer.nativeValue(this.gameWindow.getPointer())) {
            this.hide();
            return;
        }

        WinDef.RECT client = new WinDef.RECT();
        if (!User32.INSTANCE.GetClientRect(this.gameWindow, client) || client.right <= client.left || client.bottom <= client.top) {
            this.hide();
            return;
        }

        WinDef.POINT origin = new WinDef.POINT();
        if (!User32Ext.INSTANCE.ClientToScreen(this.gameWindow, origin)) {
            this.hide();
            return;
        }

        int targetWidth = Math.max(1, client.right - client.left);
        int targetHeight = Math.max(1, client.bottom - client.top);
        boolean moved = origin.x != this.lastX || origin.y != this.lastY
            || targetWidth != this.lastWidth || targetHeight != this.lastHeight;
        if (this.visible && !moved && now - this.lastFrame < FRAME_INTERVAL) {
            return;
        }

        synchronized (this) {
            if (!this.ensureBitmap(width, height)) {
                return;
            }

            this.lastFrame = now;
            this.readFramebuffer(targetFramebuffer, width, height);
        }

        if (moved) {
            User32.INSTANCE.SetWindowPos(this.window, HWND_TOPMOST, origin.x, origin.y, targetWidth, targetHeight, SWP_NOACTIVATE);
            User32Ext.INSTANCE.SetWindowDisplayAffinity(this.window, WDA_EXCLUDEFROMCAPTURE);
            this.lastX = origin.x;
            this.lastY = origin.y;
            this.lastWidth = targetWidth;
            this.lastHeight = targetHeight;
        }

        if (!this.visible) {
            User32.INSTANCE.ShowWindow(this.window, SW_SHOWNOACTIVATE);
            User32Ext.INSTANCE.SetWindowDisplayAffinity(this.window, WDA_EXCLUDEFROMCAPTURE);
            this.visible = true;
        }

        User32.INSTANCE.InvalidateRect(this.window, null, false);
        User32.INSTANCE.UpdateWindow(this.window);
    }

    private void readFramebuffer(int source, int width, int height) {
        int previousRead = GL11.glGetInteger(ARBFramebufferObject.GL_READ_FRAMEBUFFER_BINDING);
        int previousReadBuffer = -1;
        boolean changedBuffer = false;
        int previousAlignment = GL11.glGetInteger(GL_PACK_ALIGNMENT);
        try {
            ARBFramebufferObject.glBindFramebuffer(ARBFramebufferObject.GL_READ_FRAMEBUFFER, source);
            previousReadBuffer = GL11.glGetInteger(GL_READ_BUFFER);
            int wantedBuffer = source == 0 ? GL_BACK : GL_COLOR_ATTACHMENT0;
            if (previousReadBuffer != wantedBuffer) {
                GL11.glReadBuffer(wantedBuffer);
                changedBuffer = true;
            }

            GL11.glPixelStorei(GL_PACK_ALIGNMENT, 4);
            OpenGL.INSTANCE.glReadPixels(0, 0, width, height, GL_BGRA, GL_UNSIGNED_BYTE, this.bits);
        } finally {
            if (changedBuffer) {
                GL11.glReadBuffer(previousReadBuffer);
            }

            ARBFramebufferObject.glBindFramebuffer(ARBFramebufferObject.GL_READ_FRAMEBUFFER, previousRead);
            GL11.glPixelStorei(GL_PACK_ALIGNMENT, previousAlignment);
        }
    }

    private void paint() {
        synchronized (this) {
            if (this.memoryDc == null || this.bitmap == null) {
                return;
            }

            WinDef.HDC dc = User32.INSTANCE.GetDC(this.window);
            if (dc == null) {
                return;
            }

            int width = this.lastWidth > 0 ? this.lastWidth : this.bitmapWidth;
            int height = this.lastHeight > 0 ? this.lastHeight : this.bitmapHeight;
            Gdi32Ext.INSTANCE.StretchBlt(dc, 0, 0, width, height, this.memoryDc, 0, 0, this.bitmapWidth, this.bitmapHeight, SRCCOPY);
            User32.INSTANCE.ReleaseDC(this.window, dc);
        }
    }

    @Override
    public void hide() {
        if (this.visible) {
            User32.INSTANCE.ShowWindow(this.window, SW_HIDE);
            this.visible = false;
        }
    }

    private boolean ensureBitmap(int width, int height) {
        if (this.bitmap != null && this.bitmapWidth == width && this.bitmapHeight == height) {
            return true;
        }

        if (this.memoryDc == null) {
            this.memoryDc = GDI32.INSTANCE.CreateCompatibleDC(null);
            if (this.memoryDc == null) {
                return false;
            }
        }

        WinGDI.BITMAPINFO info = new WinGDI.BITMAPINFO(1);
        info.bmiHeader.biSize = info.bmiHeader.size();
        info.bmiHeader.biWidth = width;
        info.bmiHeader.biHeight = height;
        info.bmiHeader.biPlanes = 1;
        info.bmiHeader.biBitCount = 32;
        info.bmiHeader.biCompression = WinGDI.BI_RGB;

        PointerByReference bitsPointer = new PointerByReference();
        WinDef.HBITMAP newBitmap = GDI32.INSTANCE.CreateDIBSection(
            this.memoryDc, info, WinGDI.DIB_RGB_COLORS, bitsPointer, null, 0
        );
        if (newBitmap == null || newBitmap.getPointer() == null) {
            return false;
        }

        WinDef.HBITMAP oldBitmap = this.bitmap;
        this.bitmap = newBitmap;
        GDI32.INSTANCE.SelectObject(this.memoryDc, this.bitmap);
        if (oldBitmap != null) {
            GDI32.INSTANCE.DeleteObject(oldBitmap);
        }

        this.bits = bitsPointer.getValue();
        this.bitmapWidth = width;
        this.bitmapHeight = height;
        return this.bits != null;
    }

    private interface User32Ext extends StdCallLibrary {
        User32Ext INSTANCE = Native.load("user32", User32Ext.class);

        boolean SetWindowDisplayAffinity(WinDef.HWND hwnd, int affinity);

        boolean ClientToScreen(WinDef.HWND hwnd, WinDef.POINT point);

        boolean ValidateRect(WinDef.HWND hwnd, WinDef.RECT rect);
    }

    private interface Gdi32Ext extends StdCallLibrary {
        Gdi32Ext INSTANCE = Native.load("gdi32", Gdi32Ext.class);

        boolean StretchBlt(WinDef.HDC destination, int x, int y, int width, int height, WinDef.HDC source, int sourceX, int sourceY, int sourceWidth, int sourceHeight, int operation);
    }

    private interface OpenGL extends StdCallLibrary {
        OpenGL INSTANCE = Native.load("opengl32", OpenGL.class);

        void glReadPixels(int x, int y, int width, int height, int format, int type, Pointer pixels);
    }
}
