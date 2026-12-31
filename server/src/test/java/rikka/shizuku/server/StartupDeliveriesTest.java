package rikka.shizuku.server;

import static org.junit.Assert.*;

import org.junit.Test;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

public class StartupDeliveriesTest {
    @Test public void slowEarlyDeliverySurvivesDeadlineWithoutBlockingAnotherUid() throws Exception {
        ArrayDeque<Runnable> tasks = new ArrayDeque<>();
        StartupDeliveries deliveries = new StartupDeliveries(tasks::add);
        List<Integer> order = new ArrayList<>();
        CompletableFuture<Void> early = deliveries.submit(10123, () -> order.add(1));
        try {
            early.get(0, TimeUnit.MILLISECONDS);
            fail("delivery has not run yet");
        } catch (TimeoutException expected) {
            assertFalse(early.isCancelled());
        }
        deliveries.submit(10123, () -> order.add(2));
        deliveries.submit(10124, () -> order.add(3));
        assertEquals(2, tasks.size());
        tasks.removeLast().run();
        tasks.remove().run();
        assertTrue(early.isDone());
        tasks.remove().run();
        assertEquals(Arrays.asList(3, 1, 2), order);
    }

    @Test public void unlockFollowsTheWholePriorPassEvenAfterFailure() {
        ArrayDeque<Runnable> tasks = new ArrayDeque<>();
        StartupDeliveries deliveries = new StartupDeliveries(tasks::add);
        List<Integer> order = new ArrayList<>();
        deliveries.submit(17, () -> {
            order.add(1);
            throw new IllegalStateException("provider failed");
        });
        deliveries.submit(17, () -> order.add(2));
        assertTrue(order.isEmpty());
        assertEquals(1, tasks.size());
        tasks.remove().run();
        deliveries.submit(17, () -> order.add(3));
        assertEquals(1, tasks.size());
        tasks.remove().run();
        tasks.remove().run();
        assertEquals(Arrays.asList(1, 2, 3), order);
        assertTrue(tasks.isEmpty());
    }

    @Test public void blockedProviderDoesNotHoldAnotherProfile() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch blocked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch profile = new CountDownLatch(1);
        CountDownLatch unlock = new CountDownLatch(1);
        try {
            StartupDeliveries deliveries = new StartupDeliveries(pool);
            deliveries.submit(10123, () -> {
                blocked.countDown();
                try {
                    release.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
            assertTrue(blocked.await(2, TimeUnit.SECONDS));
            deliveries.submit(10123, unlock::countDown);
            deliveries.submit(2110123, profile::countDown);
            assertTrue(profile.await(2, TimeUnit.SECONDS));
            assertEquals(1, unlock.getCount());
            release.countDown();
            assertTrue(unlock.await(2, TimeUnit.SECONDS));
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }
}
