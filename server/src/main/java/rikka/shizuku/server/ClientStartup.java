package rikka.shizuku.server;

import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.util.Log;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import rikka.shizuku.server.ktx.HandlerKt;
import rikka.shizuku.server.util.Android17Compat;
import rikka.shizuku.server.util.InstalledPackagesCompat;
import rikka.shizuku.server.util.UsersCompat;
import rikka.shizuku.server.util.UserHandleCompat;

/** Only the worker touches a package snapshot. Binder threads consult the small readiness gate. */
final class ClientStartup {
    private static final String TAG = "ShizukuStartup";
    private static final int MAX_RETRIES = 3;
    private final ShizukuService service;
    private final ShizukuConfigManager config;
    private final Handler worker = HandlerKt.getWorkerHandler();
    private volatile boolean started;
    private Handler profiles;
    final StartupUsers users = new StartupUsers();

    // A slow profile must not delay the system user's unlock sweep. Profiles share
    // one queue. The package manager's context fallback needs a prepared Looper.
    private synchronized Handler queue(int user) {
        if (user == 0) return worker;
        if (profiles == null) {
            HandlerThread thread = new HandlerThread("ShizukuProfiles");
            thread.start();
            profiles = new Handler(thread.getLooper());
        }
        return profiles;
    }

    ClientStartup(ShizukuService service) {
        this.service = service;
        config = service.getConfigManager();
    }

    void start() {
        // The manager APK and the starter's provider live in the system user. No getUsers()
        // or package enumeration for another profile can delay that first hand-off.
        users.schedule(0);
        BinderSender.register(service);
        StartupTrace.mark("queued user=0");
        enqueue(0);
        started = true;
        worker.post(() -> {
            for (int user : UsersCompat.getUserIdsNoThrow()) schedule(user);
        });
    }

    void schedule(int user) {
        // Observer callbacks run on binder threads. Queue thread creation as well.
        if (started && users.schedule(user)) {
            StartupTrace.mark("queued user=" + user);
            worker.post(() -> enqueue(user));
        }
    }

    private void enqueue(int user) {
        queue(user).post(() -> {
            ServerLog.phase("handing the binder to the manager user=" + user);
            ShizukuService.sendBinderToManager(service, user);
            ServerLog.phase("handed the binder to the manager user=" + user);
            scan(user, true, 0);
        });
    }

    private Set<String> sendKnown(int user) {
        Set<String> delivered = new HashSet<>();
        int probes = 0;
        int lookups = 0;
        // Only a short list of saved grants is worth probing. A large config still has
        // a single bulk query, just like a new installation with no saved grants.
        outer: for (ShizukuConfig.PackageEntry entry : config.entriesForUser(user)) {
            if (!entry.isAllowed() || entry.isDenied()) continue;
            for (String name : entry.packages) {
                if (probes == StartupUsers.MAX_EARLY_PACKAGES) break outer;
                probes++;
                if (!ShizukuService.isAppRunning(name, user, true)) continue;
                lookups++;
                PackageInfo pi = Android17Compat.getPackageInfo(name, PackageManager.GET_PERMISSIONS, user);
                if (!ShizukuConfigManager.matches(pi, entry.uid, name)) continue;
                config.reconcile(entry.uid, name);
                users.verified(entry.uid, name);
                if (ShizukuService.sendBinderToUserApp(service, name, user)) delivered.add(name);
            }
        }
        StartupTrace.mark("early user=" + user + " probes=" + probes + " lookups=" + lookups
                + " sent=" + delivered.size());
        return delivered;
    }

    private void scan(int user, boolean initial, int failures) {
        Boolean unlocked = null;
        boolean success = false;
        try {
            StartupTrace.mark("scan begin user=" + user);
            Set<String> delivered = initial ? sendKnown(user) : new HashSet<>();
            unlocked = UsersCompat.isUserUnlocked(user);
            ServerLog.phase("listing packages of user " + user + " unlocked=" + unlocked);
            List<PackageInfo> packages = InstalledPackagesCompat.getInstalledPackagesNoThrow(
                    PackageManager.GET_PERMISSIONS, user);
            ServerLog.phase("listed " + packages.size() + " packages of user " + user);
            if (packages.stream().anyMatch(pi -> pi != null && pi.applicationInfo != null
                    && pi.packageName != null && pi.applicationInfo.uid >= 0
                    && UserHandleCompat.getUserId(pi.applicationInfo.uid) == user)) {
                distribute(user, packages, delivered, Boolean.TRUE.equals(unlocked));
                success = true;
            }
        } catch (Throwable tr) {
            Log.w(TAG, "scan failed for user " + user, tr);
        }
        if (!success && failures == MAX_RETRIES) users.enableIndividualChecks(user);
        if (!success && failures < MAX_RETRIES) {
            queue(user).postDelayed(() -> scan(user, false, failures + 1), 1000L << failures);
        } else if (!Boolean.TRUE.equals(unlocked)) {
            watchUnlock(user, unlocked, SystemClock.uptimeMillis());
        }
    }

    private void distribute(int user, List<PackageInfo> packages, Set<String> delivered, boolean unlocked) {
        StartupTrace.mark("processing user=" + user);
        List<PackageInfo> clients = new ArrayList<>();
        Map<Integer, List<String>> installed = new HashMap<>();
        for (PackageInfo pi : packages) {
            if (pi == null || pi.applicationInfo == null || pi.packageName == null) continue;
            int uid = pi.applicationInfo.uid;
            if (uid < 0 || UserHandleCompat.getUserId(uid) != user) continue;
            if (unlocked) installed.computeIfAbsent(uid, ignored -> new ArrayList<>()).add(pi.packageName);
            if (!ShizukuConfigManager.isClient(pi, user)) continue;
            if (delivered.contains(pi.packageName) && service.getClientManager().findClients(uid).stream()
                    .anyMatch(client -> pi.packageName.equals(client.packageName))) continue;
            clients.add(pi);
        }
        if (unlocked) config.pruneReassigned(user, installed);
        for (PackageInfo pi : clients) config.reconcile(pi.applicationInfo.uid, pi.packageName);
        StartupTrace.mark("processed user=" + user + " clients=" + clients.size());
        users.complete(user);
        // From publication onwards observers handle new processes. A process seen earlier
        // is caught by the live state check here, even if it started during enumeration.
        clients.parallelStream()
                .filter(pi -> ShizukuService.isAppRunning(pi.packageName, user, false))
                .forEach(pi -> ShizukuService.sendBinderToUserApp(service, pi.packageName, user));
        ServerLog.phase("handed the binder to the clients user=" + user);
    }

    private void watchUnlock(int user, Boolean atListing, long since) {
        // Check immediately as the user may have unlocked *during* a slow package read.
        Boolean now = UsersCompat.isUserUnlocked(user);
        long age = SystemClock.uptimeMillis() - since;
        if (StartupUsers.needsUnlockSweep(atListing, now)) {
            ServerLog.phase("unlocked, refreshing user=" + user);
            queue(user).postAtFrontOfQueue(() -> scan(user, false, 0));
        } else if (age < 30 * 60_000L) {
            long interval = age < 60_000L && now != null ? 1000L : 15_000L;
            queue(user).postDelayed(() -> watchUnlock(user, atListing, since), interval);
        }
    }
}
