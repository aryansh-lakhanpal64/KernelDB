package com.kerneldb.concurrency;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadInfo;
import java.lang.management.ThreadMXBean;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

/** Controlled, interruptible two-thread deadlock demonstration with JVM deadlock detection. */
public final class DeadlockLab {
    private DeadlockLab() {}
    public record Result(boolean deadlockDetected, int detectedThreads, boolean recovered,
                         String detectionMethod, String preventionExplanation, String recoveryAction) {}

    public static Result runControlledDeadlock() throws Exception {
        ReentrantLock resourceA = new ReentrantLock();
        ReentrantLock resourceB = new ReentrantLock();
        CountDownLatch firstLocksHeld = new CountDownLatch(2);
        Thread t1 = new Thread(() -> cycle(resourceA, resourceB, firstLocksHeld), "KernelDB-Deadlock-T1");
        Thread t2 = new Thread(() -> cycle(resourceB, resourceA, firstLocksHeld), "KernelDB-Deadlock-T2");
        t1.setDaemon(true); t2.setDaemon(true);
        t1.start(); t2.start();
        boolean bothHeld = firstLocksHeld.await(3, TimeUnit.SECONDS);
        ThreadMXBean bean = ManagementFactory.getThreadMXBean();
        long[] ids = new long[0];
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        while (bothHeld && System.nanoTime() < deadline) {
            ids = bean.findDeadlockedThreads();
            if (ids != null && ids.length >= 2) break;
            Thread.sleep(25);
        }
        boolean detected = ids != null && ids.length >= 2;
        int count = detected ? ids.length : 0;
        // Select T1 as the victim. Its interruptible wait exits and its finally block
        // releases Resource A, allowing T2 to acquire A and finish normally.
        t1.interrupt();
        t1.join(2000); t2.join(2000);
        if (t1.isAlive() || t2.isAlive()) { // bounded safety fallback for an unusual scheduler
            t1.interrupt(); t2.interrupt();
            t1.join(1000); t2.join(1000);
        }
        boolean recovered = !t1.isAlive() && !t2.isAlive();
        return new Result(detected, count, recovered,
                "JVM ThreadMXBean.findDeadlockedThreads() (ownable synchronizers)",
                "Acquire all resource locks in one global order (for example, ascending resource ID). This removes circular wait.",
                "T1 selected as victim and interrupted; its finally block released Resource A. T2 then acquired A and completed.");
    }
    private static void cycle(ReentrantLock first, ReentrantLock second, CountDownLatch held) {
        boolean firstOwned = false;
        try {
            first.lockInterruptibly(); firstOwned = true;
            held.countDown();
            // Wait until both workers own their first resource, creating a deterministic cycle.
            held.await();
            second.lockInterruptibly();
            try { /* unreachable in the intended deadlock schedule */ }
            finally { second.unlock(); }
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        } finally { if (firstOwned) first.unlock(); }
    }
}
