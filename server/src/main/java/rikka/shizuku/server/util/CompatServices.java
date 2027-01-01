package rikka.shizuku.server.util;

import android.util.Log;

import rikka.hidden.compat.util.SystemServiceBinder;

/**
 * Reuse the same service handles as hidden-compat. Only the library field
 * names need reflection (kept in the manager's R8 rules). The library owns
 * binder death and retries a missing service on the next get().
 */
final class CompatServices {
    static final CompatServices PACKAGES = new CompatServices("packageManager");
    static final CompatServices USERS = new CompatServices("userManager");
    static final CompatServices PERMISSIONS = new CompatServices("permissionManager");

    private final String name;
    private final SystemServiceBinder<?> handle;

    private CompatServices(String name) {
        this.name = name;
        SystemServiceBinder<?> service = null;
        try {
            var field = Class.forName("rikka.hidden.compat.Services").getDeclaredField(name);
            field.setAccessible(true);
            service = (SystemServiceBinder<?>) field.get(null);
        } catch (Throwable tr) {
            Log.w("ShizukuServices", "missing service handle " + name, tr);
        }
        handle = service;
    }

    Object get() {
        try {
            return handle == null ? null : handle.get();
        } catch (Throwable tr) {
            Log.w("ShizukuServices", "could not get " + name, tr);
            return null;
        }
    }
}
