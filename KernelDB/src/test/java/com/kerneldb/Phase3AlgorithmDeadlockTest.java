package com.kerneldb;

import com.kerneldb.algorithms.PageReplacementSimulator;
import com.kerneldb.algorithms.IndexComparisonSimulator;
import com.kerneldb.concurrency.DeadlockLab;
import com.kerneldb.storage.PageBufferManager;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** Dependency-free checks for the Phase-III algorithm and deadlock labs. */
public final class Phase3AlgorithmDeadlockTest {
    public static void main(String[] args) throws Exception {
        var results = PageReplacementSimulator.compare(List.of(1,2,3,4,1,2,5,1,2,3,4,5), 3);
        if (results.size() != 5) throw new AssertionError("Five replacement policies expected");
        if (results.stream().anyMatch(r -> r.hits()+r.misses()!=12)) throw new AssertionError("Each reference must be counted");
        if (results.stream().anyMatch(r -> r.evictions()>r.misses())) throw new AssertionError("Evictions cannot exceed misses");
        var optimal = results.stream().filter(r -> r.policy()==PageReplacementSimulator.Policy.OPTIMAL).findFirst().orElseThrow();
        if (results.stream().anyMatch(r -> optimal.misses()>r.misses())) throw new AssertionError("Optimal should not exceed another policy's faults");

        var steps = PageReplacementSimulator.traceSteps(List.of(1,2,3,4,1,2,5,1,2,3,4,5), 3, PageReplacementSimulator.Policy.LRU);
        if (steps.size() != 12) throw new AssertionError("Step-by-step trace should contain 12 snapshots");

        // Verify that FIFO/LRU/LFU/MRU affect the actual bounded file-backed buffer.
        Path temp = Files.createTempDirectory("kerneldb-buffer-test");
        PageBufferManager buffer = new PageBufferManager(temp.resolve("pages.bin"), 2);
        byte[] page = new byte[PageBufferManager.PAGE_SIZE];
        buffer.writePages(List.of(page, page, page));
        buffer.setPolicy(PageBufferManager.Policy.FIFO);
        buffer.readPage(0); buffer.readPage(1); buffer.readPage(0); buffer.readPage(2);
        if (!buffer.cachedPageIndexes().contains(1) || buffer.cachedPageIndexes().contains(0))
            throw new AssertionError("FIFO should evict the page loaded earliest");
        buffer.setPolicy(PageBufferManager.Policy.LRU);
        buffer.readPage(0); buffer.readPage(1); buffer.readPage(0); buffer.readPage(2);
        if (!buffer.cachedPageIndexes().contains(0) || buffer.cachedPageIndexes().contains(1))
            throw new AssertionError("LRU should evict the least recently used page");
        if (buffer.cachedFrameDetails().size() != 2 || buffer.lastEvictedPageId() == null || buffer.lastEvictedPageId() != 1)
            throw new AssertionError("Buffer frame metadata should track resident frames and evicted victim");
        buffer.setPolicy(PageBufferManager.Policy.MRU);
        buffer.readPage(0); buffer.readPage(1); buffer.readPage(0); buffer.readPage(2);
        if (!buffer.cachedPageIndexes().contains(1) || buffer.cachedPageIndexes().contains(0))
            throw new AssertionError("MRU should evict the most recently used page");
        buffer.setPolicy(PageBufferManager.Policy.LFU);
        buffer.readPage(0); buffer.readPage(1); buffer.readPage(0); buffer.readPage(2);
        if (!buffer.cachedPageIndexes().contains(0) || buffer.cachedPageIndexes().contains(1))
            throw new AssertionError("LFU should evict the least frequently used page");

        var indexResult = IndexComparisonSimulator.compare(500, 487);
        if (!indexResult.found() || indexResult.linearComparisons() != 487)
            throw new AssertionError("Sequential/tree/hash lookup results should agree");

        var deadlock = DeadlockLab.runControlledDeadlock();
        if (!deadlock.deadlockDetected() || deadlock.detectedThreads()<2 || !deadlock.recovered())
            throw new AssertionError("Controlled deadlock should be detected and recovered: " + deadlock);

        var prevention = DeadlockLab.runOrderedLockPreventionDemo();
        if (prevention.deadlockDetected() || prevention.completedThreads() != 2)
            throw new AssertionError("Ordered-lock prevention should finish with zero deadlocks: " + prevention);

        System.out.println("PASS: five page replacement policies + step-by-step snapshots; hit/miss/eviction accounting");
        System.out.println("PASS: FIFO/LRU/LFU/MRU selection and frame metadata in actual file-backed buffer manager");
        System.out.println("PASS: sequential, tree and hash index lookup return matching results");
        System.out.println("PASS: JVM deadlock detection, victim recovery, and ordered-lock prevention");
    }
}
