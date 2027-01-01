package rikka.shizuku.server;

import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.util.Log;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

import rikka.shizuku.server.ktx.HandlerKt;
import rikka.shizuku.server.util.Android17Compat;
import rikka.shizuku.server.util.InstalledPackagesCompat;
import rikka.shizuku.server.util.UsersCompat;
import rikka.shizuku.server.util.UserHandleCompat;

/** Only the worker touches a package snapshot. Binder threads consult the small readiness gate. */
final class ClientStartup {
    private static final String TAG = "ShizukuStartup";
    private static final int MAX_RETRIES = 3;
    private static final int EARLY_DELIVERY_BUDGET_MS = 250;
    private final ShizukuService service;
    private final ShizukuConfigManager config;
    private final Handler worker = HandlerKt.getWorkerHandler();
    private volatile boolean started;
    private Handler profiles;
    final StartupUsers users = new StartupUsers();
    private final StartupDeliveries deliveries = StartupDeliveries.create();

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
            boolean accepted = ShizukuService.sendBinderToManager(service, user);
            ServerLog.phase("manager delivery user=" + user + " accepted=" + accepted);
            scan(user, true, 0);
        });
    }

    void observeDuringScan(int uid, int user) {
        Set<String> names = users.takeWaiting(uid);
        if (names == null) return;
        deliveries.submit(uid, () -> {
            for (String name : names) {
                try {
                    if (attached(uid, name)) continue;
                    if (!ShizukuService.isAppRunning(name, user, true)) continue;
                    if (sendVerified(user, uid, name)) StartupTrace.mark("late start user=" + user);
                } catch (Throwable tr) {
                    Log.w(TAG, "early delivery failed for uid " + uid, tr);
                }
            }
        });
    }

    private boolean sendVerified(int user, int uid, String name) {
        ShizukuConfig.PackageEntry current = config.savedEntry(uid);
        if (current == null || !current.isAllowed() || current.isDenied()
                || !current.packages.contains(name)) return false;
        PackageInfo pi = Android17Compat.getPackageInfo(name, PackageManager.GET_PERMISSIONS, user);
        if (!ShizukuConfigManager.matches(pi, uid, name)) return false;
        config.reconcile(uid, name);
        users.verified(uid, name);
        return ShizukuService.sendBinderToUserApp(service, name, user);
    }

    private void sendKnown(int user) {
        AtomicInteger sent = new AtomicInteger();
        List<CompletableFuture<Void>> pending = new ArrayList<>();
        int probes = 0;
        // Only a short list of saved grants is worth probing. A large config still has
        // a single bulk query, just like a new installation with no saved grants.
        outer: for (ShizukuConfig.PackageEntry entry : config.entriesForUser(user)) {
            if (!entry.isAllowed() || entry.isDenied()) continue;
            for (String name : entry.packages) {
                if (probes == StartupUsers.MAX_EARLY_PACKAGES) break outer;
                probes++;
                if (!ShizukuService.isAppRunning(name, user, true)) {
                    users.watch(entry.uid, name);
                    continue;
                }
                long probed = SystemClock.uptimeMillis();
                pending.add(deliveries.submit(entry.uid, () -> {
                    // A saturated queue can outlive the process we just saw.
                    if (SystemClock.uptimeMillis() - probed >= EARLY_DELIVERY_BUDGET_MS
                            && !ShizukuService.isAppRunning(name, user, true)) return;
                    if (sendVerified(user, entry.uid, name)) sent.incrementAndGet();
                }));
            }
        }
        // Give responsive providers first use of the package service. Finish as
        // soon as they reply. A cold provider must not hold up the whole scan for
        // Android's provider timeout. Timed-out work stays in its UID queue.
        if (!pending.isEmpty()) {
            try {
                CompletableFuture.allOf(pending.toArray(new CompletableFuture<?>[0]))
                        .get(EARLY_DELIVERY_BUDGET_MS, TimeUnit.MILLISECONDS);
            } catch (TimeoutException ignored) {
                StartupTrace.mark("early deliveries pending user=" + user);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            } catch (ExecutionException failed) {
                Log.w(TAG, "early delivery failed for user " + user, failed.getCause());
            }
        }
        StartupTrace.mark("early user=" + user + " probes=" + probes + " queued=" + pending.size()
                + " sent=" + sent.get());
    }

    private void scan(int user, boolean initial, int failures) {
        Boolean unlocked = null;
        boolean success = false;
        Set<Integer> deferred = Collections.emptySet();
        try {
            StartupTrace.mark("scan begin user=" + user);
            if (initial) sendKnown(user);
            unlocked = UsersCompat.isUserUnlocked(user);
            ServerLog.phase("listing packages of user " + user + " unlocked=" + unlocked);
            List<PackageInfo> packages = InstalledPackagesCompat.getInstalledPackagesNoThrow(
                    PackageManager.GET_PERMISSIONS, user);
            ServerLog.phase("listed " + packages.size() + " packages of user " + user);
            if (packages.stream().anyMatch(pi -> pi != null && pi.applicationInfo != null
                    && pi.packageName != null && pi.applicationInfo.uid >= 0
                    && UserHandleCompat.getUserId(pi.applicationInfo.uid) == user)) {
                deferred = distribute(user, packages, Boolean.TRUE.equals(unlocked));
                success = true;
            }
        } catch (Throwable tr) {
            Log.w(TAG, "scan failed for user " + user, tr);
        }
        if (!success && failures == MAX_RETRIES) deferred = users.enableIndividualChecks(user);
        // These follow any delivery from the listing in the same UID queue. Replay skips
        // clients which attached in the meantime and processes which are gone.
        for (int uid : deferred) {
            deliveries.submit(uid, () -> {
                try {
                    BinderSender.replay(uid);
                } catch (Throwable tr) {
                    Log.w(TAG, "observer replay failed for uid " + uid, tr);
                }
            });
        }
        if (!success && failures < MAX_RETRIES) {
            queue(user).postDelayed(() -> scan(user, false, failures + 1), 1000L << failures);
        } else if (!Boolean.TRUE.equals(unlocked)) {
            watchUnlock(user, unlocked, SystemClock.uptimeMillis());
        }
    }

    private boolean attached(int uid, String name) {
        return service.getClientManager().findClients(uid).stream()
                .anyMatch(client -> name.equals(client.packageName));
    }

    /** Returns the UIDs whose start was deferred during discovery and still needs a recheck. */
    private Set<Integer> distribute(int user, List<PackageInfo> packages, boolean unlocked) {
        StartupTrace.mark("processing user=" + user);
        Map<String, Integer> clients = new HashMap<>();
        boolean firstList = !users.ready(user);
        Map<Integer, List<String>> installed = new HashMap<>();
        for (PackageInfo pi : packages) {
            if (pi == null || pi.applicationInfo == null || pi.packageName == null) continue;
            int uid = pi.applicationInfo.uid;
            if (uid < 0 || UserHandleCompat.getUserId(uid) != user) continue;
            if (unlocked) installed.computeIfAbsent(uid, ignored -> new ArrayList<>()).add(pi.packageName);
            if (!ShizukuConfigManager.isClient(pi, user)) continue;
            if (firstList && users.canAttach(uid, pi.packageName) && attached(uid, pi.packageName)) continue;
            clients.put(pi.packageName, uid);
        }
        if (unlocked) config.pruneReassigned(user, installed);
        clients.forEach((name, uid) -> config.reconcile(uid, name));
        StartupTrace.mark("processed user=" + user + " clients=" + clients.size());
        Set<Integer> deferred = users.complete(user);
        // A provider can block for the full system timeout. Let discovery move on
        // to other users and unlock checks as soon as the verified list is ready.
        // Keep only identities while waiting, never the full PackageInfo snapshot.
        ServerLog.phase("client list ready user=" + user + " count=" + clients.size());
        if (clients.isEmpty()) {
            ServerLog.phase("handed the binder to the clients user=" + user);
            return deferred;
        }
        AtomicInteger remaining = new AtomicInteger(clients.size());
        clients.forEach((name, uid) -> deliveries.submit(uid, () -> {
            try {
                // Observers handle new processes from publication onwards. Check
                // live state here to catch clients which started during the read.
                if (firstList && attached(uid, name)) return;
                if (ShizukuService.isAppRunning(name, user, false)) {
                    ShizukuService.sendBinderToUserApp(service, name, user);
                }
            } catch (Throwable tr) {
                Log.w(TAG, "client delivery failed for uid " + uid, tr);
            } finally {
                if (remaining.decrementAndGet() == 0) {
                    ServerLog.phase("handed the binder to the clients user=" + user);
                }
            }
        }));
        return deferred;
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
