package com.kerneldb.storage;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/** Fixed 4 KB page file plus a bounded buffer pool supporting LRU, FIFO, LFU, and MRU policies. */
public final class PageBufferManager {
    public static final int PAGE_SIZE = 4096;
    public static final int DEFAULT_CAPACITY = 32;
    private final Path pageFile;
    private final int capacity;
    private final LinkedHashMap<Integer, byte[]> cache = new LinkedHashMap<>(64, 0.75f, false);
    public enum Policy { LRU, FIFO, LFU, MRU }
    private Policy policy = Policy.LRU;
    private final Map<Integer, Long> loadedAt = new HashMap<>();
    private final Map<Integer, Long> lastUsedAt = new HashMap<>();
    private final Map<Integer, Long> accessFrequency = new HashMap<>();
    private long logicalClock = 0;
    private Integer lastAccessedPageId = null;
    private Integer lastEvictedPageId = null;
    private Boolean lastAccessWasHit = null;
    private final AtomicLong requests = new AtomicLong();
    private final AtomicLong hits = new AtomicLong();
    private final AtomicLong misses = new AtomicLong();
    private final AtomicLong filePageReads = new AtomicLong();
    private final AtomicLong evictions = new AtomicLong();

    public record FrameInfo(int pageId, long loadedOrder, long lastUsedOrder, long accessCount) { }

    public PageBufferManager(Path pageFile) {
        this(pageFile, DEFAULT_CAPACITY);
    }

    public PageBufferManager(Path pageFile, int capacity) {
        if (capacity < 1) throw new IllegalArgumentException("Buffer capacity must be at least one page.");
        this.pageFile = pageFile;
        this.capacity = capacity;
    }

    /** Replaces the page file. Each element is exactly one fixed-size page. */
    public synchronized void writePages(List<byte[]> pages) throws IOException {
        Path temp = pageFile.resolveSibling(pageFile.getFileName() + ".tmp");
        try (FileChannel channel = FileChannel.open(temp, StandardOpenOption.CREATE,
                StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)) {
            for (byte[] page : pages) {
                if (page.length != PAGE_SIZE) throw new IOException("Every stored page must be exactly 4096 bytes.");
                ByteBuffer buffer = ByteBuffer.wrap(page);
                while (buffer.hasRemaining()) channel.write(buffer);
            }
            channel.force(true);
        }
        try {
            Files.move(temp, pageFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException ex) {
            Files.move(temp, pageFile, StandardCopyOption.REPLACE_EXISTING);
        }
        cache.clear();
        loadedAt.clear();
        lastUsedAt.clear();
        accessFrequency.clear();
        lastAccessedPageId = null;
        lastEvictedPageId = null;
        lastAccessWasHit = null;
    }

    /** Read one page through the selected buffer-pool replacement policy. A miss performs a FileChannel page read. */
    public synchronized byte[] readPage(int pageIndex) throws IOException {
        int pages = pageCount();
        if (pageIndex < 0 || pageIndex >= pages) {
            throw new IndexOutOfBoundsException("Page " + pageIndex + " is outside the page file (pages=" + pages + ").");
        }
        requests.incrementAndGet();
        lastAccessedPageId = pageIndex;
        byte[] found = cache.get(pageIndex);
        if (found != null) {
            hits.incrementAndGet();
            lastAccessWasHit = Boolean.TRUE;
            lastEvictedPageId = null;
            lastUsedAt.put(pageIndex, ++logicalClock);
            accessFrequency.merge(pageIndex, 1L, Long::sum);
            return found.clone();
        }
        misses.incrementAndGet();
        lastAccessWasHit = Boolean.FALSE;
        lastEvictedPageId = null;
        byte[] loaded = readPageBytesFromFile(pageIndex);
        filePageReads.incrementAndGet();
        if (cache.size() >= capacity) {
            Integer victim = selectVictim();
            cache.remove(victim);
            loadedAt.remove(victim);
            lastUsedAt.remove(victim);
            accessFrequency.remove(victim);
            lastEvictedPageId = victim;
            evictions.incrementAndGet();
        }
        cache.put(pageIndex, loaded);
        long now = ++logicalClock;
        loadedAt.put(pageIndex, now);
        lastUsedAt.put(pageIndex, now);
        accessFrequency.put(pageIndex, 1L);
        return loaded.clone();
    }

    /**
     * Side-effect-free page inspection for the Database Pages Explorer GUI.
     * Reads the 4 KB page directly from kernel.pages without mutating the buffer cache
     * or incrementing request, hit, miss, FileChannel read, or eviction counters.
     */
    public synchronized byte[] inspectPageOnDisk(int pageIndex) throws IOException {
        int pages = pageCount();
        if (pageIndex < 0 || pageIndex >= pages) {
            throw new IndexOutOfBoundsException("Page " + pageIndex + " is outside the page file (pages=" + pages + ").");
        }
        return readPageBytesFromFile(pageIndex);
    }

    private byte[] readPageBytesFromFile(int pageIndex) throws IOException {
        byte[] loaded = new byte[PAGE_SIZE];
        try (FileChannel channel = FileChannel.open(pageFile, StandardOpenOption.READ)) {
            ByteBuffer buffer = ByteBuffer.wrap(loaded);
            long position = (long) pageIndex * PAGE_SIZE;
            while (buffer.hasRemaining()) {
                int count = channel.read(buffer, position + buffer.position());
                if (count < 0) break;
                if (count == 0) break;
            }
        }
        return loaded;
    }

    /** Returns cached page IDs ordered from least recently accessed to most recently accessed. */
    public synchronized List<Integer> cachedPageIndexes() {
        List<Integer> ordered = new ArrayList<>(cache.keySet());
        ordered.sort(Comparator.comparingLong(id -> lastUsedAt.getOrDefault(id, 0L)));
        return List.copyOf(ordered);
    }

    /** Returns detailed frame metadata ordered according to the active eviction priority (next victim first). */
    public synchronized List<FrameInfo> cachedFrameDetails() {
        List<Integer> ordered = new ArrayList<>(cache.keySet());
        Comparator<Integer> byLoaded = Comparator.comparingLong(id -> loadedAt.getOrDefault(id, 0L));
        Comparator<Integer> byRecent = Comparator.comparingLong(id -> lastUsedAt.getOrDefault(id, 0L));
        Comparator<Integer> cmp = switch (policy) {
            case FIFO -> byLoaded;
            case LRU -> byRecent;
            case MRU -> byRecent.reversed();
            case LFU -> Comparator.<Integer>comparingLong(id -> accessFrequency.getOrDefault(id, 0L)).thenComparing(byLoaded);
        };
        ordered.sort(cmp);
        List<FrameInfo> result = new ArrayList<>(ordered.size());
        for (Integer id : ordered) {
            result.add(new FrameInfo(
                    id,
                    loadedAt.getOrDefault(id, 0L),
                    lastUsedAt.getOrDefault(id, 0L),
                    accessFrequency.getOrDefault(id, 0L)));
        }
        return List.copyOf(result);
    }

    public synchronized Integer lastAccessedPageId() { return lastAccessedPageId; }
    public synchronized Integer lastEvictedPageId() { return lastEvictedPageId; }
    public synchronized Boolean lastAccessWasHit() { return lastAccessWasHit; }

    /** Checks whether a page currently resides in the buffer without altering metrics. */
    public synchronized boolean isPageCached(int pageIndex) {
        return cache.containsKey(pageIndex);
    }

    /** Returns the current size of kernel.pages in bytes without altering cache or metrics. */
    public synchronized long pageFileSizeBytes() throws IOException {
        if (!Files.exists(pageFile)) return 0L;
        return Files.size(pageFile);
    }

    /** Selects a real buffer-pool replacement policy and starts with an empty cache for a fair run. */
    public synchronized void setPolicy(Policy nextPolicy) {
        if (nextPolicy == null) throw new IllegalArgumentException("Replacement policy is required.");
        policy = nextPolicy;
        clearCacheAndResetMetrics();
    }

    public synchronized Policy policy() { return policy; }

    private int selectVictim() {
        Comparator<Integer> byLoaded = Comparator.comparingLong(id -> loadedAt.getOrDefault(id, 0L));
        Comparator<Integer> byRecent = Comparator.comparingLong(id -> lastUsedAt.getOrDefault(id, 0L));
        return switch (policy) {
            case FIFO -> cache.keySet().stream().min(byLoaded).orElseThrow();
            case LRU -> cache.keySet().stream().min(byRecent).orElseThrow();
            case MRU -> cache.keySet().stream().max(byRecent).orElseThrow();
            case LFU -> cache.keySet().stream().min(
                    Comparator.<Integer>comparingLong(id -> accessFrequency.getOrDefault(id, 0L))
                            .thenComparing(byLoaded)).orElseThrow();
        };
    }

    public synchronized int pageCount() throws IOException {
        if (!Files.exists(pageFile)) return 0;
        long size = Files.size(pageFile);
        if (size % PAGE_SIZE != 0) throw new IOException("Page file size is not aligned to 4096-byte page boundaries.");
        return (int) (size / PAGE_SIZE);
    }

    public synchronized void clearCacheAndResetMetrics() {
        cache.clear();
        loadedAt.clear();
        lastUsedAt.clear();
        accessFrequency.clear();
        logicalClock = 0;
        lastAccessedPageId = null;
        lastEvictedPageId = null;
        lastAccessWasHit = null;
        requests.set(0);
        hits.set(0);
        misses.set(0);
        filePageReads.set(0);
        evictions.set(0);
    }

    public synchronized Metrics metrics() throws IOException {
        return new Metrics(pageCount(), cache.size(), capacity, requests.get(), hits.get(), misses.get(),
                filePageReads.get(), evictions.get());
    }

    public record Metrics(int pagesOnDisk, int pagesInBuffer, int capacity, long requests,
                          long hits, long misses, long filePageReads, long evictions) {
        public double hitRatePercent() {
            return requests == 0 ? 0.0 : (100.0 * hits / requests);
        }
    }

    /** Small helper to read the ASCII header of a cached page for the UI/log. */
    public String pageHeader(int pageIndex) throws IOException {
        byte[] data = readPage(pageIndex);
        String text = new String(data, StandardCharsets.UTF_8);
        int zero = text.indexOf('\0');
        if (zero >= 0) text = text.substring(0, zero);
        int end = text.indexOf('\n');
        return end >= 0 ? text.substring(0, end) : text;
    }
}
