package rikka.shizuku.server;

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
    private final Map<Integer, Set<String>> early = new HashMap<>();

    public synchronized boolean schedule(int userId) {
        return scheduled.add(userId);
    }

    public synchronized void verified(int uid, String name) {
        early.computeIfAbsent(uid, ignored -> new HashSet<>()).add(name);
    }

    public synchronized void complete(int userId) {
        individual.remove(userId);
        ready.add(userId);
        early.keySet().removeIf(uid -> UserHandleCompat.getUserId(uid) == userId);
    }

    public synchronized void enableIndividualChecks(int userId) {
        individual.add(userId);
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

    public static boolean needsUnlockSweep(Boolean atListing, Boolean now) {
        return !Boolean.TRUE.equals(atListing) && Boolean.TRUE.equals(now);
    }
}
