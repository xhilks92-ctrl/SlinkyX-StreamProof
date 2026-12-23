package dev.slinky.client.stream.bridge;

import com.sun.jna.Library;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.platform.mac.CoreFoundation.CFArrayRef;
import com.sun.jna.platform.mac.CoreFoundation.CFDictionaryRef;
import com.sun.jna.platform.mac.CoreFoundation.CFNumberRef;
import com.sun.jna.platform.mac.CoreFoundation.CFStringRef;

final class MacWindows {
   private static final int ON_SCREEN_ONLY = 1;
   private static final int EXCLUDE_DESKTOP = 16;

   private MacWindows() {
   }

   static WindowInfo findGameWindow() {
      CFStringRef ownerKey = CFStringRef.createCFString("kCGWindowOwnerPID");
      CFStringRef boundsKey = CFStringRef.createCFString("kCGWindowBounds");
      CFStringRef layerKey = CFStringRef.createCFString("kCGWindowLayer");
      CFStringRef xKey = CFStringRef.createCFString("X");
      CFStringRef yKey = CFStringRef.createCFString("Y");
      CFStringRef widthKey = CFStringRef.createCFString("Width");
      CFStringRef heightKey = CFStringRef.createCFString("Height");
      CFArrayRef windows = null;

      try {
         windows = CoreGraphics.INSTANCE.CGWindowListCopyWindowInfo(ON_SCREEN_ONLY | EXCLUDE_DESKTOP, 0);
         if (windows == null) {
            return null;
         }

         int processId = LibC.INSTANCE.getpid();
         WindowInfo best = null;
         long bestArea = 0;

         for (int i = 0; i < windows.getCount(); i++) {
            Pointer pointer = windows.getValueAtIndex(i);
            if (pointer == null) {
               continue;
            }

            CFDictionaryRef window = new CFDictionaryRef(pointer);
            if (readInt(window, ownerKey) != processId || readInt(window, layerKey) != 0) {
               continue;
            }

            Pointer boundsPointer = window.getValue(boundsKey);
            if (boundsPointer == null) {
               continue;
            }

            CFDictionaryRef bounds = new CFDictionaryRef(boundsPointer);
            int x = (int)Math.round(readDouble(bounds, xKey));
            int y = (int)Math.round(readDouble(bounds, yKey));
            int width = (int)Math.round(readDouble(bounds, widthKey));
            int height = (int)Math.round(readDouble(bounds, heightKey));
            long area = (long)width * height;
            if (width > 0 && height > 0 && area > bestArea) {
               bestArea = area;
               best = new WindowInfo(x, y, width, height);
            }
         }

         return best;
      } finally {
         if (windows != null) {
            windows.release();
         }

         ownerKey.release();
         boundsKey.release();
         layerKey.release();
         xKey.release();
         yKey.release();
         widthKey.release();
         heightKey.release();
      }
   }

   private static int readInt(CFDictionaryRef dictionary, CFStringRef key) {
      Pointer value = dictionary.getValue(key);
      return value == null ? 0 : new CFNumberRef(value).intValue();
   }

   private static double readDouble(CFDictionaryRef dictionary, CFStringRef key) {
      Pointer value = dictionary.getValue(key);
      return value == null ? 0.0 : new CFNumberRef(value).doubleValue();
   }

   static final class WindowInfo {
      final int x;
      final int y;
      final int width;
      final int height;

      WindowInfo(int x, int y, int width, int height) {
         this.x = x;
         this.y = y;
         this.width = width;
         this.height = height;
      }
   }

   private interface CoreGraphics extends Library {
      CoreGraphics INSTANCE = Native.load("CoreGraphics", CoreGraphics.class);

      CFArrayRef CGWindowListCopyWindowInfo(int options, int relativeToWindow);
   }

   private interface LibC extends Library {
      LibC INSTANCE = Native.load("c", LibC.class);

      int getpid();
   }
}
