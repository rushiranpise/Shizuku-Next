package rikka.shizuku.server;

import static org.junit.Assert.*;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

public class StartupUsersTest {
    private final StartupUsers users = new StartupUsers();
    private final int owner = 10123;
    private final int other = 1710123;

    @Test public void failedScanReplaysEachSuppressedUidOncePerUser() {
        users.watch(owner, "hint");
        assertTrue(users.deferIfScanning(owner));
        assertEquals(Collections.singleton("hint"), users.takeWaiting(owner));
        assertTrue(users.deferIfScanning(owner));
        assertTrue(users.deferIfScanning(owner + 1));
        assertTrue(users.deferIfScanning(other));
        assertEquals(new java.util.HashSet<>(Arrays.asList(owner, owner + 1)),
                users.enableIndividualChecks(0));
        assertFalse(users.deferIfScanning(owner));
        assertTrue(users.enableIndividualChecks(0).isEmpty());
        assertEquals(Collections.singleton(other), users.enableIndividualChecks(17));
    }

    @Test public void successfulScanReturnsEachSuppressedUidOncePerUser() {
        assertTrue(users.deferIfScanning(owner));
        assertTrue(users.deferIfScanning(owner));
        assertTrue(users.deferIfScanning(owner + 1));
        assertTrue(users.deferIfScanning(other));
        assertEquals(new java.util.HashSet<>(Arrays.asList(owner, owner + 1)), users.complete(0));
        assertFalse(users.deferIfScanning(owner));
        assertTrue(users.complete(0).isEmpty());
        assertTrue(users.enableIndividualChecks(0).isEmpty());
        assertFalse(users.individualChecks(0));
        assertEquals(Collections.singleton(other), users.complete(17));
    }

    @Test public void callbackRacingCompletionIsEitherReplayedOrHandledLive() throws InterruptedException {
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger checks = new AtomicInteger();
        Thread observer = new Thread(() -> {
            try { start.await(); } catch (InterruptedException e) { throw new AssertionError(e); }
            if (!users.deferIfScanning(owner)) checks.incrementAndGet();
        });
        observer.start();
        start.countDown();
        if (users.complete(0).contains(owner)) checks.incrementAndGet();
        observer.join();
        assertEquals(1, checks.get());
    }

    @Test public void callbackRacingFallbackIsEitherReplayedOrHandledLive() throws InterruptedException {
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger checks = new AtomicInteger();
        Thread observer = new Thread(() -> {
            try { start.await(); } catch (InterruptedException e) { throw new AssertionError(e); }
            if (!users.deferIfScanning(owner)) checks.incrementAndGet();
        });
        observer.start();
        start.countDown();
        if (users.enableIndividualChecks(0).contains(owner)) checks.incrementAndGet();
        observer.join();
        assertEquals(1, checks.get());
    }

    @Test public void rishFallbackRequiresLivePackageAndUidWithoutPublishingAGrant() {
        assertFalse(users.canAttachCurrentPackage(other, "term", other, "term", false));
        users.enableIndividualChecks(17);
        assertTrue(users.canAttachCurrentPackage(other, "term", other, "term", false));
        assertFalse(users.canAttachCurrentPackage(other, "term", other, "term", true));
        assertFalse(users.canAttachCurrentPackage(other, "term", owner, "term", false));
        assertFalse(users.canAttachCurrentPackage(other, "term", other, "other", false));
        assertFalse(users.canAttachCurrentPackage(owner, "term", owner, "term", false));
        assertFalse(users.canAttach(other, "term"));
        assertFalse(users.ready(17));
        users.complete(17);
        assertFalse(users.canAttachCurrentPackage(other, "term", owner, "term", false));
    }

    @Test public void observingALateStartDoesNotAuthorizeIt() {
        users.watch(owner, "app");
        users.watch(owner, "shared");
        assertNull(users.takeWaiting(other));
        assertFalse(users.canAttach(owner, "app"));
        assertEquals(new java.util.HashSet<>(Arrays.asList("app", "shared")), users.takeWaiting(owner));
        assertNull(users.takeWaiting(owner));
        assertFalse(users.canAttach(owner, "app"));
        users.verified(owner, "app");
        assertFalse(users.canAttach(owner, "shared"));
        assertFalse(users.canAttach(other, "app"));
    }

    @Test public void normalObservationReplacesTemporaryWatchesPerUser() {
        users.watch(owner, "app");
        users.watch(other, "app");
        users.complete(0);
        assertNull(users.takeWaiting(owner));
        assertEquals(Collections.singleton("app"), users.takeWaiting(other));
        users.watch(other, "other");
        users.enableIndividualChecks(17);
        assertNull(users.takeWaiting(other));
        assertFalse(users.canAttach(other, "other"));
    }

    @Test public void simultaneousProcessAndUidEventsConsumeOneHint() throws InterruptedException {
        users.watch(owner, "app");
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger claims = new AtomicInteger();
        Runnable event = () -> {
            try { start.await(); } catch (InterruptedException e) { throw new AssertionError(e); }
            if (users.takeWaiting(owner) != null) claims.incrementAndGet();
        };
        Thread process = new Thread(event);
        Thread uid = new Thread(event);
        process.start();
        uid.start();
        start.countDown();
        process.join();
        uid.join();
        assertEquals(1, claims.get());
    }

    @Test public void onlyExactEarlyIdentityCanAttach() {
        users.schedule(0);
        users.schedule(17);
        assertFalse(users.canAttach(owner, "app"));
        users.verified(owner, "app");
        assertTrue(users.canAttach(owner, "app"));
        assertFalse(users.canAttach(owner, "other"));
        assertFalse(users.canAttach(owner + 1, "app"));
        assertFalse(users.canAttach(other, "app"));
        assertFalse(users.ready(0));
        users.complete(0);
        assertTrue(users.canAttach(owner + 1, "other"));
        assertFalse(users.canAttach(other, "app"));
    }

    @Test public void profileDoesNotNeedTheOwnerToFinish() {
        users.verified(other, "work");
        users.complete(0);
        assertTrue(users.canAttach(other, "work"));
        assertFalse(users.canAttach(other, "new"));
        users.complete(17);
        assertTrue(users.canAttach(other, "new"));
    }

    @Test public void failedListingStillRequiresIndividualVerification() {
        users.schedule(17);
        users.enableIndividualChecks(17);
        assertFalse(users.ready(17));
        assertFalse(users.canAttach(other, "app"));
        users.verified(other, "app");
        assertTrue(users.canAttach(other, "app"));
        assertFalse(users.canAttach(other, "attacker"));
        users.complete(17);
        assertFalse(users.individualChecks(17));
    }

    @Test public void fallbackPreservesVerifiedSharedUidPackagesUntilUnlockSweep() {
        users.verified(other, "first");
        users.watch(other, "pending");
        users.watch(owner, "pending");
        users.enableIndividualChecks(17);
        users.verified(other, "second");

        assertTrue(users.canAttach(other, "first"));
        assertTrue(users.canAttach(other, "second"));
        assertFalse(users.canAttach(other, "pending"));
        assertFalse(users.canAttach(owner, "first"));
        assertNull(users.takeWaiting(other));
        assertFalse(users.individualChecks(0));
        assertFalse(users.ready(17));

        users.complete(17);
        assertFalse(users.individualChecks(17));
        assertTrue(users.ready(17));
        assertFalse(users.ready(0));
        assertEquals(Collections.singleton("pending"), users.takeWaiting(owner));
    }

    @Test public void observerAndStartupShareOnePass() throws InterruptedException {
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger queued = new AtomicInteger();
        Thread[] observers = new Thread[8];
        for (int i = 0; i < observers.length; i++) {
            observers[i] = new Thread(() -> {
                try { start.await(); } catch (InterruptedException e) { throw new AssertionError(e); }
                if (users.schedule(17)) queued.incrementAndGet();
            });
            observers[i].start();
        }
        start.countDown();
        for (Thread thread : observers) thread.join();
        assertEquals(1, queued.get());
        assertTrue(users.schedule(0));
    }

    @Test public void unlockDuringReadNeedsFreshScan() {
        assertTrue(StartupUsers.needsUnlockSweep(false, true));
        assertTrue(StartupUsers.needsUnlockSweep(null, true));
        assertFalse(StartupUsers.needsUnlockSweep(true, true));
        assertFalse(StartupUsers.needsUnlockSweep(false, false));
        assertFalse(StartupUsers.needsUnlockSweep(false, null));
    }

    @Test public void unavailableAndPartialListsPreserveSavedGrant() {
        List<String> saved = Collections.singletonList("old");
        List<String> replacement = Collections.singletonList("new");
        assertFalse(UidPackages.reassigned(saved, null, replacement));
        assertFalse(UidPackages.reassigned(saved, new String[0], replacement));
        assertFalse(UidPackages.reassigned(saved, new String[]{"new"}, null));
        assertFalse(UidPackages.reassigned(saved, new String[]{"new"}, Collections.emptyList()));
        assertFalse(UidPackages.reassigned(saved, new String[]{"different"}, replacement));
        assertFalse(UidPackages.reassigned(saved, new String[]{"new", "old"}, replacement));
        assertFalse(UidPackages.reassigned(saved, new String[]{"new"}, Arrays.asList("old", "new")));
    }

    @Test public void preservedRecordCannotAuthorizeARecycledUid() {
        List<String> saved = Collections.singletonList("old");
        assertFalse(UidPackages.sameOwner(saved, Collections.emptyList()));
        assertFalse(UidPackages.sameOwner(saved, Collections.singletonList("replacement")));
        assertTrue(UidPackages.sameOwner(saved, Arrays.asList("shared", "old")));
    }

    @Test public void retainedDenialOnlyAffectsCurrentOwners() {
        ShizukuConfig.PackageEntry denied = new ShizukuConfig.PackageEntry(owner, ConfigManager.FLAG_DENIED);
        denied.packages.add("old");
        List<String> replacement = Collections.singletonList("new");
        assertFalse(UidPackages.reassigned(denied.packages, null, replacement));
        assertNull(UidPackages.ownedEntry(denied, replacement));
        assertNull(UidPackages.ownedEntry(denied, Collections.emptyList()));
        assertNull(UidPackages.ownedEntry(null, replacement));
        assertTrue(UidPackages.ownedEntry(denied, Arrays.asList("old", "shared")).isDenied());
    }

    @Test public void uninstalledUidReusedByNewPackage() {
        assertTrue(UidPackages.reassigned(Collections.singletonList("old"),
                new String[]{"new"}, Collections.singletonList("new")));
    }

    @Test public void sameAppInTwoUsersHasSeparateServices() {
        assertNotEquals(UserServiceKey.of(owner, "app", "tag", "Service"),
                UserServiceKey.of(other, "app", "tag", "Service"));
        assertNotEquals(UserServiceKey.of(owner, "app", null, "Service"),
                UserServiceKey.of(other, "app", null, "Service"));
        assertEquals(UserServiceKey.of(owner, "app", "tag", "Service"),
                UserServiceKey.of(owner, "app", "tag", "Other"));
    }
}
