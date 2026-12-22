package com.kerneldb.algorithms;

import java.util.*;

/** Deterministic page-replacement simulator with step-by-step frame snapshots for interactive teaching. */
public final class PageReplacementSimulator {
    private PageReplacementSimulator() {}
    public enum Policy { LRU, FIFO, LFU, MRU, OPTIMAL }

    public record StepSnapshot(int stepNumber, int page, boolean hit, Integer evictedPage, List<Integer> framesAfter) { }

    public record Result(Policy policy, int capacity, List<Integer> referenceString, int hits,
                         int misses, int evictions, List<String> trace) {
        public double hitRatePercent() { return referenceString.isEmpty() ? 0 : hits * 100.0 / referenceString.size(); }
    }

    public static List<Result> compare(List<Integer> refs, int capacity) {
        if (capacity < 1) throw new IllegalArgumentException("Frame capacity must be at least 1.");
        List<Integer> safe = List.copyOf(refs);
        List<Result> out = new ArrayList<>();
        for (Policy p : Policy.values()) out.add(run(safe, capacity, p));
        return List.copyOf(out);
    }

    public static Result run(List<Integer> refs, int capacity, Policy policy) {
        if (capacity < 1) throw new IllegalArgumentException("Frame capacity must be at least 1.");
        List<StepSnapshot> steps = traceSteps(refs, capacity, policy);
        List<String> trace = new ArrayList<>(steps.size());
        int hits = 0, misses = 0, evictions = 0;
        for (StepSnapshot s : steps) {
            if (s.hit()) {
                hits++;
                trace.add("#" + s.stepNumber() + " page " + s.page() + ": HIT | " + s.framesAfter());
            } else {
                misses++;
                if (s.evictedPage() != null) {
                    evictions++;
                    trace.add("#" + s.stepNumber() + " page " + s.page() + ": FAULT, evicted " + s.evictedPage() + " | " + s.framesAfter());
                } else {
                    trace.add("#" + s.stepNumber() + " page " + s.page() + ": FAULT, free frame used | " + s.framesAfter());
                }
            }
        }
        return new Result(policy, capacity, List.copyOf(refs), hits, misses, evictions, List.copyOf(trace));
    }

    /** Produces structured frame-by-frame snapshots so the GUI can step manually through every page reference. */
    public static List<StepSnapshot> traceSteps(List<Integer> refs, int capacity, Policy policy) {
        if (capacity < 1) throw new IllegalArgumentException("Frame capacity must be at least 1.");
        LinkedHashSet<Integer> frames = new LinkedHashSet<>();
        Map<Integer, Integer> freq = new HashMap<>();
        Map<Integer, Long> loaded = new HashMap<>(), last = new HashMap<>();
        List<StepSnapshot> steps = new ArrayList<>(refs.size());
        long clock = 0;
        for (int i = 0; i < refs.size(); i++) {
            int page = refs.get(i);
            clock++;
            if (frames.contains(page)) {
                freq.merge(page, 1, Integer::sum);
                last.put(page, clock);
                steps.add(new StepSnapshot(i + 1, page, true, null, List.copyOf(frames)));
                continue;
            }
            Integer evicted = null;
            if (frames.size() == capacity) {
                final int currentIndex = i;
                int victim = switch (policy) {
                    case FIFO -> frames.stream().min(Comparator.comparingLong(loaded::get)).orElseThrow();
                    case LRU -> frames.stream().min(Comparator.comparingLong(last::get)).orElseThrow();
                    case MRU -> frames.stream().max(Comparator.comparingLong(last::get)).orElseThrow();
                    case LFU -> frames.stream().min(Comparator.<Integer>comparingInt(x -> freq.getOrDefault(x, 0)).thenComparingLong(loaded::get)).orElseThrow();
                    case OPTIMAL -> frames.stream().max(Comparator.comparingInt(x -> nextUse(refs, currentIndex, x))).orElseThrow();
                };
                frames.remove(victim);
                freq.remove(victim);
                loaded.remove(victim);
                last.remove(victim);
                evicted = victim;
            }
            frames.add(page);
            freq.put(page, 1);
            loaded.put(page, clock);
            last.put(page, clock);
            steps.add(new StepSnapshot(i + 1, page, false, evicted, List.copyOf(frames)));
        }
        return List.copyOf(steps);
    }

    private static int nextUse(List<Integer> refs, int current, int page) {
        for (int i = current + 1; i < refs.size(); i++) if (refs.get(i) == page) return i;
        return Integer.MAX_VALUE;
    }
}
