package com.kerneldb.algorithms;

import java.util.*;

/**
 * Teaching-scale index comparison over Student-ID keys.
 * TreeMap demonstrates an ordered tree index; HashMap demonstrates a hash index.
 * This lab is intentionally separate from persistent storage.
 */
public final class IndexComparisonSimulator {
    private IndexComparisonSimulator() {}
    public record Result(int records, int targetId, boolean found,
                         long linearNanos, long treeBuildNanos, long treeLookupNanos,
                         long hashBuildNanos, long hashLookupNanos,
                         int linearComparisons) {}

    public static Result compare(int recordCount, int targetId) {
        if (recordCount < 1 || recordCount > 1_000_000)
            throw new IllegalArgumentException("Record count must be between 1 and 1,000,000.");
        List<Integer> ids = new ArrayList<>(recordCount);
        for (int id = 1; id <= recordCount; id++) ids.add(id);

        long start = System.nanoTime();
        boolean linearFound = false; int comparisons = 0;
        for (int id : ids) { comparisons++; if (id == targetId) { linearFound = true; break; } }
        long linearTime = System.nanoTime() - start;

        start = System.nanoTime();
        TreeMap<Integer, Integer> treeIndex = new TreeMap<>();
        for (int id : ids) treeIndex.put(id, id);
        long treeBuild = System.nanoTime() - start;
        start = System.nanoTime();
        boolean treeFound = treeIndex.containsKey(targetId);
        long treeLookup = System.nanoTime() - start;

        start = System.nanoTime();
        HashMap<Integer, Integer> hashIndex = new HashMap<>();
        for (int id : ids) hashIndex.put(id, id);
        long hashBuild = System.nanoTime() - start;
        start = System.nanoTime();
        boolean hashFound = hashIndex.containsKey(targetId);
        long hashLookup = System.nanoTime() - start;

        if (linearFound != treeFound || treeFound != hashFound)
            throw new IllegalStateException("Index lookup results do not match.");
        return new Result(recordCount, targetId, linearFound, linearTime, treeBuild, treeLookup,
                hashBuild, hashLookup, comparisons);
    }
}
