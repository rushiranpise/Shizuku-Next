package rikka.shizuku.server;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Keep slow provider calls off both discovery loopers. A second pass at unlock
 * follows the first pass for that UID, even when the first delivery failed.
 */
final class StartupDeliveries {
    private final Executor executor;
    private final Map<Integer, CompletableFuture<Void>> tails = new HashMap<>();

    static StartupDeliveries create() {
        // Binder calls can wait for a cold provider even on a single-core device.
        // Bound parallelism independently of the size of the installed app list.
        int size = Math.max(2, Math.min(4, Runtime.getRuntime().availableProcessors()));
        ThreadPoolExecutor pool = new ThreadPoolExecutor(size, size, 10, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(), task -> new Thread(task, "ShizukuDelivery"));
        pool.allowCoreThreadTimeOut(true);
        return new StartupDeliveries(pool);
    }

    StartupDeliveries(Executor executor) {
        this.executor = executor;
    }

    synchronized CompletableFuture<Void> submit(int uid, Runnable delivery) {
        CompletableFuture<Void> previous = tails.get(uid);
        if (previous == null) previous = CompletableFuture.completedFuture(null);
        CompletableFuture<Void> next = previous.handleAsync((ignored, failure) -> {
            delivery.run();
            return null;
        }, executor);
        tails.put(uid, next);
        next.whenComplete((ignored, failure) -> {
            synchronized (this) {
                tails.remove(uid, next);
            }
        });
        return next;
    }
}
