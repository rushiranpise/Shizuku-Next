package rikka.shizuku.server;

import static rikka.shizuku.server.ServerConstants.PERMISSION;

import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.util.AtomicFile;

import androidx.annotation.Nullable;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import kotlin.collections.ArraysKt;
import rikka.hidden.compat.PackageManagerApis;
import rikka.shizuku.server.util.Android17Compat;
import rikka.shizuku.server.util.UserHandleCompat;
import rikka.shizuku.server.ktx.HandlerKt;

public class ShizukuConfigManager extends ConfigManager {

    private static class Reader {
        static final Gson GSON = new GsonBuilder().create();
    }

    private static class Writer {
        static final Gson GSON = new GsonBuilder().setVersion(ShizukuConfig.LATEST_VERSION).create();
    }

    private static final long WRITE_DELAY = 10 * 1000;

    private static final File FILE = new File("/data/user_de/0/com.android.shell/shizuku.json");
    private static final AtomicFile ATOMIC_FILE = new AtomicFile(FILE);

    public static ShizukuConfig load() {
        FileInputStream stream;
        try {
            stream = ATOMIC_FILE.openRead();
        } catch (FileNotFoundException e) {
            LOGGER.i("no existing config file " + ATOMIC_FILE.getBaseFile() + "; starting empty");
            return new ShizukuConfig();
        }

        ShizukuConfig config = null;
        try {
            config = Reader.GSON.fromJson(new InputStreamReader(stream), ShizukuConfig.class);
        } catch (Throwable tr) {
            LOGGER.w(tr, "load config");
        } finally {
            try {
                stream.close();
            } catch (IOException e) {
                LOGGER.w("failed to close: " + e);
            }
        }
        if (config != null) return config;
        return new ShizukuConfig();
    }

    public static void write(ShizukuConfig config) {
        synchronized (ATOMIC_FILE) {
            FileOutputStream stream;
            try {
                stream = ATOMIC_FILE.startWrite();
            } catch (IOException e) {
                LOGGER.w("failed to write state: " + e);
                return;
            }

            try {
                String json = Writer.GSON.toJson(config);
                stream.write(json.getBytes());

                ATOMIC_FILE.finishWrite(stream);
                LOGGER.v("config saved");
            } catch (Throwable tr) {
                LOGGER.w(tr, "can't save %s, restoring backup.", ATOMIC_FILE.getBaseFile());
                ATOMIC_FILE.failWrite(stream);
            }
        }
    }

    /** Orders every snapshot-and-write pair, so an older snapshot cannot land after a newer one. */
    private final Object writeLock = new Object();

    private final Runnable mWriteRunner = new Runnable() {

        @Override
        public void run() {
            synchronized (writeLock) {
                write(snapshot());
            }
        }
    };

    private final ShizukuConfig config;

    public ShizukuConfigManager() {
        ServerLog.phase("config load begin");
        config = load();
        if (config.packages == null) config.packages = new ArrayList<>();
        config.packages.removeAll(Collections.singleton(null));
        for (ShizukuConfig.PackageEntry entry : config.packages) {
            Set<String> names = new LinkedHashSet<>();
            if (entry.packages != null) names.addAll(entry.packages);
            names.remove(null);
            entry.packages = new ArrayList<>(names);
        }
        ServerLog.phase("config load end");
    }

    private static ShizukuConfig.PackageEntry copy(ShizukuConfig.PackageEntry entry) {
        ShizukuConfig.PackageEntry result = new ShizukuConfig.PackageEntry(entry.uid, entry.flags);
        result.packages.addAll(entry.packages);
        return result;
    }

    // Neither disk I/O nor binder calls should hold the list lock. The worker serializes
    // writes, and a decision made during a write schedules another snapshot.
    private synchronized ShizukuConfig snapshot() {
        ShizukuConfig result = new ShizukuConfig();
        result.version = config.version;
        for (ShizukuConfig.PackageEntry entry : config.packages) result.packages.add(copy(entry));
        return result;
    }

    synchronized boolean hasSavedGrant() {
        for (ShizukuConfig.PackageEntry entry : config.packages) {
            if (entry.isAllowed()) return true;
        }
        return false;
    }

    synchronized List<ShizukuConfig.PackageEntry> entriesForUser(int userId) {
        List<ShizukuConfig.PackageEntry> result = new ArrayList<>();
        for (ShizukuConfig.PackageEntry entry : config.packages) {
            if (UserHandleCompat.getUserId(entry.uid) == userId) result.add(copy(entry));
        }
        return result;
    }

    /** Serialize platform permission writes with a manager decision for the same UID. */
    private final Object[] permissionLocks = new Object[32];

    synchronized Object permissionLock(int uid) {
        int index = uid & (permissionLocks.length - 1);
        if (permissionLocks[index] == null) permissionLocks[index] = new Object();
        return permissionLocks[index];
    }

    static boolean isClient(PackageInfo pi, int userId) {
        return pi != null && pi.applicationInfo != null && pi.packageName != null
                && pi.applicationInfo.uid >= 0 && UserHandleCompat.getUserId(pi.applicationInfo.uid) == userId
                && pi.requestedPermissions != null && ArraysKt.contains(pi.requestedPermissions, PERMISSION);
    }

    static boolean matches(PackageInfo pi, int uid, String name) {
        return isClient(pi, UserHandleCompat.getUserId(uid)) && pi.applicationInfo.uid == uid
                && name.equals(pi.packageName);
    }

    /** A snapshot alone cannot authorize a permission change. Recheck the live owner first. */
    void reconcile(int uid, String name) {
        int userId = UserHandleCompat.getUserId(uid);
        synchronized (permissionLock(uid)) {
            ShizukuConfig.PackageEntry entry = savedEntry(uid);
            boolean recorded = entry != null && entry.packages.contains(name);
            if (recorded && entry.isDenied()) return;
            boolean granted = Android17Compat.checkPermission(PERMISSION, uid) == PackageManager.PERMISSION_GRANTED;
            if (granted && recorded && entry.isAllowed()) return;
            if (!granted && (!recorded || !entry.isAllowed())) return;
            PackageInfo current = Android17Compat.getPackageInfo(name, PackageManager.GET_PERMISSIONS, userId);
            if (!matches(current, uid, name)) return;
            if (granted) {
                // A stale decision must never be extended to a different owner of this UID.
                if (entry != null && !recorded && entry.isDenied()) return;
                update(uid, Collections.singletonList(name), MASK_PERMISSION, FLAG_ALLOWED);
            } else if (!Android17Compat.grantRuntimePermission(name, PERMISSION, userId)) {
                LOGGER.w("could not restore %s for %s", PERMISSION, name);
            }
        }
    }

    /**
     * A short or filtered list is not evidence of an uninstall. Only retire a decision
     * on positive evidence of reassignment. Unconfirmed records stay dormant since
     * attachment also checks the actual package name.
     */
    void pruneReassigned(int userId, Map<Integer, List<String>> installed) {
        for (ShizukuConfig.PackageEntry entry : entriesForUser(userId)) {
            List<String> names = installed.get(entry.uid);
            if (names == null || !Collections.disjoint(names, entry.packages)) continue;
            synchronized (permissionLock(entry.uid)) {
                String[] current;
                try {
                    current = PackageManagerApis.getPackagesForUid(entry.uid);
                } catch (Throwable tr) {
                    LOGGER.w(tr, "getPackagesForUid for uid %d", entry.uid);
                    continue;
                }
                ShizukuConfig.PackageEntry latest = savedEntry(entry.uid);
                if (latest != null && UidPackages.reassigned(latest.packages, current, names)) {
                    remove(entry.uid);
                }
            }
        }
    }

    private void scheduleWriteLocked() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            if (HandlerKt.getWorkerHandler().hasCallbacks(mWriteRunner)) {
                return;
            }
        } else {
            HandlerKt.getWorkerHandler().removeCallbacks(mWriteRunner);
        }
        HandlerKt.getWorkerHandler().postDelayed(mWriteRunner, WRITE_DELAY);
    }

    /**
     * Writes every change made so far now instead of waiting for the delayed write.
     *
     * A denial exists only in this file: unlike a grant or a revoke, nothing in the platform
     * holds it, so losing the last ten seconds of writes loses the decision itself. Dropping
     * the scheduled write and taking [writeLock] also waits out a write already running, so
     * an older snapshot can never land after this one.
     */
    public void flush() {
        HandlerKt.getWorkerHandler().removeCallbacks(mWriteRunner);
        synchronized (writeLock) {
            write(snapshot());
        }
    }

    private ShizukuConfig.PackageEntry findLocked(int uid) {
        for (ShizukuConfig.PackageEntry entry : config.packages) {
            if (uid == entry.uid) {
                return entry;
            }
        }
        return null;
    }

    /** Unverified snapshot for callers that check the package themselves. */
    @Nullable
    ShizukuConfig.PackageEntry savedEntry(int uid) {
        synchronized (this) {
            ShizukuConfig.PackageEntry entry = findLocked(uid);
            return entry == null ? null : copy(entry);
        }
    }

    // Service.requestPermission and shouldShowRequestPermissionRationale only pass a UID.
    // A saved denial is just as dependent on current ownership as a saved grant.
    @Override
    @Nullable
    public ShizukuConfig.PackageEntry find(int uid) {
        return findOwned(uid, PackageManagerApis.getPackagesForUidNoThrow(uid));
    }

    @Nullable
    ShizukuConfig.PackageEntry findOwned(int uid, List<String> current) {
        return UidPackages.ownedEntry(savedEntry(uid), current);
    }

    private void updateLocked(int uid, List<String> packages, int mask, int values) {
        ShizukuConfig.PackageEntry entry = findLocked(uid);
        boolean changed = false;
        if (entry == null) {
            entry = new ShizukuConfig.PackageEntry(uid, mask & values);
            config.packages.add(entry);
            changed = true;
        } else {
            int newValue = (entry.flags & ~mask) | (mask & values);
            if (newValue != entry.flags) {
                entry.flags = newValue;
                changed = true;
            }
        }
        if (packages != null) {
            for (String packageName : packages) {
                if (entry.packages.contains(packageName)) {
                    continue;
                }
                entry.packages.add(packageName);
                changed = true;
            }
        }
        if (changed) {
            scheduleWriteLocked();
        }
    }

    public void update(int uid, List<String> packages, int mask, int values) {
        synchronized (this) {
            updateLocked(uid, packages, mask, values);
        }
    }

    private void removeLocked(int uid) {
        ShizukuConfig.PackageEntry entry = findLocked(uid);
        if (entry == null) {
            return;
        }
        config.packages.remove(entry);
        scheduleWriteLocked();
    }

    public void remove(int uid) {
        synchronized (this) {
            removeLocked(uid);
        }
    }
}
