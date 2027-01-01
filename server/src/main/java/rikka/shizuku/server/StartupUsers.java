package rikka.shizuku.server;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import rikka.shizuku.server.util.UserHandleCompat;

/** The manager may already have the binder while a different user is still in the queue. */
public final class StartupUsers {
    public static final int MAX_EARLY_PACKAGES = 12;
    private final Set<Integer> scheduled = new HashSet<>();
    private final Set<Integer> ready = new HashSet<>();
    private final Set<Integer> individual = new HashSet<>();
    private final Map<Integer, Set<Integer>> deferred = new HashMap<>();
    private final Map<Integer, Set<String>> early = new HashMap<>();
    private final Map<Integer, Set<String>> waiting = new HashMap<>();

    public synchronized boolean schedule(int userId) {
        return scheduled.add(userId);
    }

    public synchronized void verified(int uid, String name) {
        if (ready.contains(UserHandleCompat.getUserId(uid))) return;
        early.computeIfAbsent(uid, ignored -> new HashSet<>()).add(name);
    }

    // A saved name is only a hint. It cannot authorize an attachment. Only the
    // bounded first pass supplies hints, and at most one event may consume each.
    synchronized void watch(int uid, String name) {
        waiting.computeIfAbsent(uid, ignored -> new HashSet<>()).add(name);
    }

    synchronized Set<String> takeWaiting(int uid) {
        return waiting.remove(uid);
    }

    // BinderSender already deduplicates process and UID events. Record the obligation
    // to recheck before suppressing either event, even if an early probe has a hint.
    synchronized boolean deferIfScanning(int uid) {
        int user = UserHandleCompat.getUserId(uid);
        if (ready.contains(user) || individual.contains(user)) return false;
        deferred.computeIfAbsent(user, ignored -> new HashSet<>()).add(uid);
        return true;
    }

    // The listing may predate a deferred start, and BinderSender will not report that
    // process again. The caller must recheck every returned UID against live state.
    synchronized Set<Integer> complete(int userId) {
        individual.remove(userId);
        ready.add(userId);
        early.keySet().removeIf(uid -> UserHandleCompat.getUserId(uid) == userId);
        waiting.keySet().removeIf(uid -> UserHandleCompat.getUserId(uid) == userId);
        return takeDeferred(userId);
    }

    private Set<Integer> takeDeferred(int userId) {
        Set<Integer> pending = deferred.remove(userId);
        return pending == null ? Collections.emptySet() : pending;
    }

    synchronized Set<Integer> enableIndividualChecks(int userId) {
        if (ready.contains(userId)) return Collections.emptySet();
        individual.add(userId);
        waiting.keySet().removeIf(uid -> UserHandleCompat.getUserId(uid) == userId);
        return takeDeferred(userId);
    }

    public synchronized boolean individualChecks(int userId) {
        return individual.contains(userId);
    }

    public synchronized boolean ready(int userId) {
        return ready.contains(userId);
    }

    public synchronized boolean canAttach(int uid, String name) {
        Set<String> names = early.get(uid);
        return ready(UserHandleCompat.getUserId(uid)) || (names != null && names.contains(name));
    }

    // Only for attachApplication, after the caller's package list has been checked.
    // A terminal using rish may have no API_V23 receiver for the observer to verify.
    synchronized boolean canAttachCurrentPackage(int uid, String name, int packageUid,
                                                  String packageName, boolean declaresApi) {
        return uid == packageUid && name.equals(packageName)
                && (canAttach(uid, name) || (!declaresApi && individual.contains(UserHandleCompat.getUserId(uid))));
    }

    public static boolean needsUnlockSweep(Boolean atListing, Boolean now) {
        return !Boolean.TRUE.equals(atListing) && Boolean.TRUE.equals(now);
    }
}
