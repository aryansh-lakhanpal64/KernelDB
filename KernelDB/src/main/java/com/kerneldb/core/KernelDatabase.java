package com.kerneldb.core;

import com.kerneldb.model.Course;
import com.kerneldb.model.DatabaseState;
import com.kerneldb.model.Enrollment;
import com.kerneldb.model.JoinedEnrollment;
import com.kerneldb.model.Student;
import com.kerneldb.storage.StorageManager;
import com.kerneldb.storage.PageBufferManager;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.Consumer;

/**
 * Small file-backed relational engine. Transactions work on private snapshots,
 * validate constraints, then commit under a fair state lock. Resource locks
 * are acquired in sorted order and retained through commit (strict 2PL style).
 */
public final class KernelDatabase {
    private final StorageManager storage;
    private final ReentrantReadWriteLock stateLock = new ReentrantReadWriteLock(true);
    private final Map<String, ReentrantLock> resourceLocks = new ConcurrentHashMap<>();
    private final AtomicLong commits = new AtomicLong();
    private final AtomicLong rollbacks = new AtomicLong();
    private final AtomicLong lockAcquisitions = new AtomicLong();
    private final AtomicLong totalWaitNanos = new AtomicLong();
    private final AtomicLong maxWaitNanos = new AtomicLong();
    private final AtomicLong conflictRetries = new AtomicLong();

    private DatabaseState state;
    private long version;
    private long sequence;
    private volatile String lastRecoveryMessage = "Database initialized.";

    public KernelDatabase(Path dataDirectory) throws IOException {
        storage = new StorageManager(dataDirectory);
        StorageManager.LoadResult loaded = storage.load();
        state = loaded.state();
        sequence = loaded.sequence();
        lastRecoveryMessage = loaded.message();
    }

    /** A transaction either commits the complete candidate state or leaves the database unchanged. */
    public TransactionResult transact(String name, Collection<String> resourceKeys,
                                      Consumer<DatabaseState> mutation) throws Exception {
        return transact(name, resourceKeys, "TRANSACTION " + name, mutation);
    }

    /** Transaction variant that writes a human-readable operation record before the COMMIT record. */
    public TransactionResult transact(String name, Collection<String> resourceKeys, String walOperation,
                                      Consumer<DatabaseState> mutation) throws Exception {
        long started = System.nanoTime();
        List<ReentrantLock> held = new ArrayList<>();
        List<String> keys = resourceKeys == null ? List.of("database") : resourceKeys.stream()
                .filter(k -> k != null && !k.isBlank()).distinct().sorted().toList();
        if (keys.isEmpty()) keys = List.of("database");
        long lockWait = 0;
        long committedSequence = -1;
        try {
            // Sorting keys prevents circular-wait patterns; fair locks reduce barging.
            for (String key : keys) {
                ReentrantLock lock = resourceLocks.computeIfAbsent(key, ignored -> new ReentrantLock(true));
                long before = System.nanoTime();
                lock.lockInterruptibly();
                long waited = System.nanoTime() - before;
                lockWait += waited;
                totalWaitNanos.addAndGet(waited);
                maxWaitNanos.accumulateAndGet(waited, Math::max);
                lockAcquisitions.incrementAndGet();
                held.add(lock);
            }

            DatabaseState candidate;
            long baseVersion;
            stateLock.readLock().lock();
            try {
                candidate = state.copy();
                baseVersion = version;
            } finally {
                stateLock.readLock().unlock();
            }
            mutation.accept(candidate);
            candidate.validate();

            stateLock.writeLock().lock();
            try {
                // Another non-conflicting transaction may have committed while this one prepared.
                // Reapply the deterministic mutation to the newest snapshot so unrelated writes aren't lost.
                if (version != baseVersion) {
                    conflictRetries.incrementAndGet();
                    candidate = state.copy();
                    mutation.accept(candidate);
                    candidate.validate();
                }
                long nextSequence = sequence + 1;
                storage.commit(nextSequence, candidate, walOperation); // Operation + COMMIT WAL records are forced before table snapshots.
                state = candidate;
                sequence = nextSequence;
                committedSequence = nextSequence;
                version++;
                commits.incrementAndGet();
            } finally {
                stateLock.writeLock().unlock();
            }
            return new TransactionResult(name, committedSequence, (System.nanoTime() - started) / 1_000_000,
                    lockWait / 1_000_000);
        } catch (Exception | Error ex) {
            rollbacks.incrementAndGet();
            throw ex;
        } finally {
            for (int i = held.size() - 1; i >= 0; i--) held.get(i).unlock();
        }
    }

    public DatabaseState readSnapshot() {
        stateLock.readLock().lock();
        try { return state.copy(); }
        finally { stateLock.readLock().unlock(); }
    }

    public List<Student> students() {
        return readSnapshot().students().values().stream().sorted(Comparator.comparingInt(Student::id)).toList();
    }
    public List<Course> courses() {
        return readSnapshot().courses().values().stream().sorted(Comparator.comparingInt(Course::id)).toList();
    }
    public List<Enrollment> enrollments() {
        return readSnapshot().enrollments().values().stream().sorted(Comparator.comparingInt(Enrollment::id)).toList();
    }

    public List<JoinedEnrollment> joinedEnrollments(String requiredGrade) {
        return joinedEnrollments(requiredGrade, "INNER JOIN");
    }

    /** Runs an in-memory relational join over the current Student, Enrollment and Course relations. */
    public List<JoinedEnrollment> joinedEnrollments(String requiredGrade, String joinType) {
        DatabaseState snap = readSnapshot();
        String filter = requiredGrade == null ? "" : requiredGrade.trim().toUpperCase(Locale.ROOT);
        String mode = joinType == null ? "INNER JOIN" : joinType.trim().toUpperCase(Locale.ROOT);
        List<Enrollment> eligible = snap.enrollments().values().stream()
                .filter(e -> filter.isEmpty() || e.grade().equalsIgnoreCase(filter)).toList();
        List<JoinedEnrollment> rows = new ArrayList<>();
        java.util.Set<Integer> matchedStudents = new java.util.HashSet<>();
        java.util.Set<Integer> matchedCourses = new java.util.HashSet<>();
        switch (mode) {
            case "INNER JOIN" -> {
                for (Enrollment e : eligible) {
                    Student student = snap.students().get(e.studentId());
                    Course course = snap.courses().get(e.courseId());
                    if (student != null && course != null) {
                        rows.add(new JoinedEnrollment(e.id(), student.name(), course.title(), e.semester(), e.grade()));
                        matchedStudents.add(student.id()); matchedCourses.add(course.id());
                    }
                }
            }
            case "LEFT OUTER JOIN", "LEFT JOIN" -> {
                // Student is the preserved left-hand relation. The grade filter applies to matching
                // enrollments; students without a matching enrollment still appear with NULLs.
                for (Student student : snap.students().values()) {
                    List<Enrollment> matches = eligible.stream().filter(e -> e.studentId() == student.id()).toList();
                    if (matches.isEmpty()) {
                        rows.add(new JoinedEnrollment(null, student.name(), "NULL", "NULL", "NULL"));
                    } else {
                        for (Enrollment e : matches) {
                            Course course = snap.courses().get(e.courseId());
                            rows.add(new JoinedEnrollment(e.id(), student.name(), course == null ? "NULL" : course.title(), e.semester(), e.grade()));
                            if (course != null) matchedCourses.add(course.id());
                        }
                    }
                    matchedStudents.add(student.id());
                }
            }
            case "RIGHT OUTER JOIN", "RIGHT JOIN" -> {
                // Course is the preserved right-hand relation; unmatched course rows have NULL left-side columns.
                for (Course course : snap.courses().values()) {
                    List<Enrollment> courseEnrollments = eligible.stream().filter(e -> e.courseId() == course.id()).toList();
                    if (courseEnrollments.isEmpty()) rows.add(new JoinedEnrollment(null, "NULL", course.title(), "NULL", "NULL"));
                    else for (Enrollment e : courseEnrollments) {
                        Student student = snap.students().get(e.studentId());
                        rows.add(new JoinedEnrollment(e.id(), student == null ? "NULL" : student.name(), course.title(), e.semester(), e.grade()));
                        if (student != null) matchedStudents.add(student.id());
                    }
                }
            }
            case "FULL OUTER JOIN", "FULL JOIN", "FULL OUTER" -> {
                for (Enrollment e : eligible) {
                    Student student = snap.students().get(e.studentId());
                    Course course = snap.courses().get(e.courseId());
                    rows.add(new JoinedEnrollment(e.id(), student == null ? "NULL" : student.name(),
                            course == null ? "NULL" : course.title(), e.semester(), e.grade()));
                    if (student != null) matchedStudents.add(student.id());
                    if (course != null) matchedCourses.add(course.id());
                }
                for (Student student : snap.students().values()) if (!matchedStudents.contains(student.id()))
                    rows.add(new JoinedEnrollment(null, student.name(), "NULL", "NULL", "NULL"));
                for (Course course : snap.courses().values()) if (!matchedCourses.contains(course.id()))
                    rows.add(new JoinedEnrollment(null, "NULL", course.title(), "NULL", "NULL"));
            }
            case "CROSS JOIN", "CROSS" -> {
                // A cross join intentionally returns the Cartesian product of Students × Courses.
                for (Student student : snap.students().values()) for (Course course : snap.courses().values())
                    rows.add(new JoinedEnrollment(null, student.name(), course.title(), "N/A (cross product)", "N/A"));
            }
            default -> throw new IllegalArgumentException("Unsupported join type: " + joinType);
        }
        rows.sort(Comparator.comparing(JoinedEnrollment::studentName, Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER))
                .thenComparing(JoinedEnrollment::courseTitle, Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER))
                .thenComparing(JoinedEnrollment::enrollmentId, Comparator.nullsLast(Integer::compareTo)));
        return rows;
    }

    /**
     * Seeds or upgrades the database using the 500-record CSV dataset (data/academic_records_500.csv).
     * Automatically upgrades any old 8-student demo state so all 500 records are immediately available.
     */
    public void seedDemoData() throws Exception {
        DatabaseState current = readSnapshot();
        if (current.students().size() >= StorageManager.DEFAULT_CSV_RECORD_COUNT) return;
        reloadCsvDataset();
    }

    /** Reloads/resets the database from the 500-record CSV dataset (academic_records_500.csv) in one transaction. */
    public TransactionResult reloadCsvDataset() throws Exception {
        return transact("Load 500-record CSV dataset", List.of("seed:csv-500"), s -> {
            try {
                storage.populateFrom500RecordCsv(s);
            } catch (IOException ex) {
                throw new IllegalStateException("Failed to load 500-record CSV dataset: " + ex.getMessage(), ex);
            }
        });
    }

    /** Restore the last valid committed state by replaying the WAL, simulating restart recovery. */
    public String recoverFromWal() throws IOException {
        stateLock.writeLock().lock();
        try {
            StorageManager.LoadResult loaded = storage.load();
            state = loaded.state();
            sequence = Math.max(sequence, loaded.sequence());
            version++;
            lastRecoveryMessage = loaded.message();
            return lastRecoveryMessage;
        } finally { stateLock.writeLock().unlock(); }
    }

    public List<String> walTail(int count) throws IOException { return storage.recentWalLines(count); }

    /** Add an informational READ audit entry without changing database state or commit sequence. */
    public void recordWalRead(String description) throws IOException {
        storage.recordWalRead(currentSequence(), description);
    }
    public void setPageReplacementPolicy(com.kerneldb.storage.PageBufferManager.Policy policy) { storage.setPageReplacementPolicy(policy); }
    public com.kerneldb.storage.PageBufferManager.Policy pageReplacementPolicy() { return storage.pageReplacementPolicy(); }
    public byte[] requestPage(int pageIndex) throws IOException { return storage.requestPage(pageIndex); }
    public byte[] inspectPageOnDisk(int pageIndex) throws IOException { return storage.inspectPageOnDisk(pageIndex); }
    public List<Integer> cachedPageIndexes() { return storage.cachedPageIndexes(); }
    public List<PageBufferManager.FrameInfo> cachedFrameDetails() { return storage.cachedFrameDetails(); }
    public Integer lastAccessedPageId() { return storage.lastAccessedPageId(); }
    public Integer lastEvictedPageId() { return storage.lastEvictedPageId(); }
    public Boolean lastAccessWasHit() { return storage.lastAccessWasHit(); }
    public List<StorageManager.WalEntry> structuredWalEntries(int count) throws IOException { return storage.structuredWalEntries(count); }
    public String simulateDerivedTableCrashForDemo() throws IOException {
        stateLock.writeLock().lock();
        try {
            return storage.simulateDerivedTableCrash();
        } finally {
            stateLock.writeLock().unlock();
        }
    }
    public boolean isPageCached(int pageIndex) { return storage.isPageCached(pageIndex); }
    public long pageFileSizeBytes() throws IOException { return storage.pageFileSizeBytes(); }
    public PageBufferManager.Metrics pageMetrics() throws IOException { return storage.pageMetrics(); }
    public void resetPageMetrics() { storage.resetPageMetrics(); }
    public String dataDirectory() { return storage.root().toString(); }
    public String csvDatasetPath() { return storage.csvDatasetPath().toString(); }
    public String lastRecoveryMessage() { return lastRecoveryMessage; }
    public String storageWarning() { return storage.lastMaintenanceWarning(); }
    public long commitCount() { return commits.get(); }
    public long rollbackCount() { return rollbacks.get(); }
    public long lockAcquisitionCount() { return lockAcquisitions.get(); }
    public long conflictRetryCount() { return conflictRetries.get(); }
    public long totalLockWaitMillis() { return totalWaitNanos.get() / 1_000_000; }
    public long maxSingleLockWaitMillis() { return maxWaitNanos.get() / 1_000_000; }
    public long currentSequence() {
        stateLock.readLock().lock();
        try { return sequence; }
        finally { stateLock.readLock().unlock(); }
    }
}
