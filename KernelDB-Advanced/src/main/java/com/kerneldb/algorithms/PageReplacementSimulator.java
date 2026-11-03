package com.kerneldb.algorithms;

import java.util.*;

/** Deterministic page-replacement simulator. It is an isolated comparison lab; live storage remains LRU. */
public final class PageReplacementSimulator {
    private PageReplacementSimulator() {}
    public enum Policy { LRU, FIFO, LFU, MRU, OPTIMAL }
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
        LinkedHashSet<Integer> frames = new LinkedHashSet<>();
        Map<Integer,Integer> freq = new HashMap<>();
        Map<Integer,Long> loaded = new HashMap<>(), last = new HashMap<>();
        List<String> trace = new ArrayList<>(); int hits=0, misses=0, evictions=0; long clock=0;
        for (int i=0;i<refs.size();i++) {
            int page=refs.get(i); clock++;
            if (frames.contains(page)) { hits++; freq.merge(page,1,Integer::sum); last.put(page,clock); trace.add("#"+(i+1)+" page "+page+": HIT | "+frames); continue; }
            misses++;
            if (frames.size()==capacity) {
                final int currentIndex = i;
                int victim = switch(policy) {
                    case FIFO -> frames.stream().min(Comparator.comparingLong(loaded::get)).orElseThrow();
                    case LRU -> frames.stream().min(Comparator.comparingLong(last::get)).orElseThrow();
                    case MRU -> frames.stream().max(Comparator.comparingLong(last::get)).orElseThrow();
                    case LFU -> frames.stream().min(Comparator.<Integer>comparingInt(x->freq.getOrDefault(x,0)).thenComparingLong(loaded::get)).orElseThrow();
                    case OPTIMAL -> frames.stream().max(Comparator.comparingInt(x -> nextUse(refs, currentIndex, x))).orElseThrow();
                };
                frames.remove(victim); freq.remove(victim); loaded.remove(victim); last.remove(victim); evictions++;
                trace.add("#"+(i+1)+" page "+page+": FAULT, evicted "+victim);
            } else trace.add("#"+(i+1)+" page "+page+": FAULT, free frame used");
            frames.add(page); freq.put(page,1); loaded.put(page,clock); last.put(page,clock);
        }
        return new Result(policy,capacity,List.copyOf(refs),hits,misses,evictions,List.copyOf(trace));
    }
    private static int nextUse(List<Integer> refs,int current,int page) {
        for(int i=current+1;i<refs.size();i++) if(refs.get(i)==page) return i;
        return Integer.MAX_VALUE;
    }
}
