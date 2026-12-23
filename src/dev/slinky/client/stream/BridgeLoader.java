package dev.slinky.client.stream;

import java.net.URL;
import java.net.URLClassLoader;

final class BridgeLoader extends URLClassLoader {
    private static final String JNA = "com.sun.jna.";
    private static final String BRIDGE = "dev.slinky.client.stream.bridge.";

    BridgeLoader(URL[] urls, ClassLoader parent) {
        super(urls, parent);
    }

    @Override
    protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
        if (name.startsWith(JNA) || name.startsWith(BRIDGE)) {
            synchronized (this.getClassLoadingLock(name)) {
                Class<?> type = this.findLoadedClass(name);
                if (type == null) {
                    type = this.findClass(name);
                }

                if (resolve) {
                    this.resolveClass(type);
                }
                return type;
            }
        }

        return super.loadClass(name, resolve);
    }
}
