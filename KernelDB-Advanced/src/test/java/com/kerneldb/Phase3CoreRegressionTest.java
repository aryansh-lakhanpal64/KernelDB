package com.kerneldb;

import com.kerneldb.core.KernelDatabase;
import com.kerneldb.model.Course;
import com.kerneldb.model.Enrollment;
import com.kerneldb.model.Student;
import com.kerneldb.storage.PageBufferManager;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Dependency-free core regression checks; the JavaFX GUI is not part of this headless test. */
public final class Phase3CoreRegressionTest {
    private Phase3CoreRegressionTest() { }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static int findRowPage(KernelDatabase db, char rowType, int rowId) throws Exception {
        String prefix = rowType + "\t" + rowId + "\t";
        int pages = db.pageMetrics().pagesOnDisk();
        for (int pageId = 0; pageId < pages; pageId++) {
            String payload = new String(db.inspectPageOnDisk(pageId), java.nio.charset.StandardCharsets.UTF_8);
            for (String line : payload.split("\\R")) if (line.startsWith(prefix)) return pageId;
        }
        return -1;
    }

    public static void main(String[] args) throws Exception {
        Path csv = Path.of("data", "academic_records_500.csv").toAbsolutePath().normalize();
        if (!Files.isRegularFile(csv)) throw new IllegalStateException("Dataset not found: " + csv);
        Path root = Files.createTempDirectory("kerneldb-phase3-check-");
        try {
            Files.copy(csv, root.resolve("academic_records_500.csv"));
            KernelDatabase db = new KernelDatabase(root);
            db.seedDemoData();
            check(db.students().size() == 500, "CSV seed should contain 500 students");
            check(db.courses().size() == 20, "CSV seed should contain 20 courses");
            check(db.enrollments().size() == 500, "CSV seed should contain 500 enrollments");
            check(db.pageMetrics().pagesOnDisk() == 129, "clean 500-record seed should create 129 pages");
            System.out.println("PASS: clean seed = 500 students, 20 courses, 500 enrollments, 129 pages");

            // Mirror the GUI behavior: find Student 67 and load its Student, Enrollment and Course pages
            // through the shared LRU buffer automatically; repeat access should then be cache hits.
            var lookupSnapshot = db.readSnapshot();
            Student lookupStudent = lookupSnapshot.students().get(67);
            check(lookupStudent != null, "Student 67 should exist in the seeded dataset");
            List<Integer> lookupPages = new ArrayList<>();
            int studentPage = findRowPage(db, 'S', 67);
            check(studentPage >= 0, "physical page for Student 67 should exist");
            lookupPages.add(studentPage);
            var studentEnrollments = lookupSnapshot.enrollments().values().stream().filter(en -> en.studentId() == 67).toList();
            check(!studentEnrollments.isEmpty(), "Student 67 should have at least one enrollment in seed data");
            for (Enrollment enrollment : studentEnrollments) {
                int enrollmentPage = findRowPage(db, 'E', enrollment.id());
                int coursePage = findRowPage(db, 'C', enrollment.courseId());
                check(enrollmentPage >= 0 && coursePage >= 0, "related Enrollment and Course physical pages should exist");
                if (!lookupPages.contains(enrollmentPage)) lookupPages.add(enrollmentPage);
                if (!lookupPages.contains(coursePage)) lookupPages.add(coursePage);
                Course relatedCourse = lookupSnapshot.courses().get(enrollment.courseId());
                check(relatedCourse != null, "Student enrollment should resolve a Course title/code/credits record");
            }
            long lookupHitsBefore = db.pageMetrics().hits();
            long lookupMissesBefore = db.pageMetrics().misses();
            for (int pageId : lookupPages) db.requestPage(pageId);
            check(lookupPages.stream().allMatch(db::isPageCached), "first Student 67 lookup should cache its related pages");
            check(db.pageMetrics().misses() - lookupMissesBefore == lookupPages.size(), "first lookup should load each unique related page on a cache miss");
            for (int pageId : lookupPages) db.requestPage(pageId);
            check(db.pageMetrics().hits() - lookupHitsBefore == lookupPages.size(), "second Student 67 lookup should serve each related page from LRU");
            System.out.println("PASS: Student 67 profile relationship lookup; first access auto-caches Student/Enrollment/Course pages and second access records LRU hits");

            Map<String, Integer> expectedJoinCounts = Map.of(
                    "INNER JOIN", 500,
                    "LEFT OUTER JOIN", 500,
                    "RIGHT OUTER JOIN", 500,
                    "FULL OUTER JOIN", 500,
                    "CROSS JOIN", 10_000);
            for (var entry : expectedJoinCounts.entrySet()) {
                int actual = db.joinedEnrollments("", entry.getKey()).size();
                check(actual == entry.getValue(), entry.getKey() + " expected " + entry.getValue() + " rows, got " + actual);
            }
            db.transact("test unmatched outer-join rows", List.of("phase3:outer-join-test"), state -> {
                int sid = state.nextStudentId();
                state.students().put(sid, new Student(sid, "Outer Join Unmatched Student", "outer.test.student@example.invalid"));
                int cid = state.nextCourseId();
                state.courses().put(cid, new Course(cid, "OUTERTEST", "Outer Join Unmatched Course", 3));
            });
            check(db.joinedEnrollments("", "LEFT OUTER JOIN").size() == 501, "LEFT JOIN must preserve an unmatched student");
            check(db.joinedEnrollments("", "RIGHT OUTER JOIN").size() == 501, "RIGHT JOIN must preserve an unmatched course");
            check(db.joinedEnrollments("", "FULL OUTER JOIN").size() == 502, "FULL JOIN must preserve both unmatched records");
            check(db.joinedEnrollments("", "CROSS JOIN").size() == 501 * 21, "CROSS JOIN must be the student × course product");
            check(db.joinedEnrollments("", "LEFT OUTER JOIN").stream().anyMatch(row ->
                    row.studentName().equals("Outer Join Unmatched Student") && row.enrollmentId() == null && row.courseTitle().equals("NULL")),
                    "LEFT JOIN must display NULLs for the unmatched student's enrollment/course");
            System.out.println("PASS: INNER/LEFT/RIGHT/FULL/CROSS joins, including unmatched outer-join rows");

            String committedEmail = "phase3.test.committed@example.invalid";
            db.transact("commit test record", List.of("student-email:" + committedEmail), state -> {
                int id = state.nextStudentId();
                state.students().put(id, new Student(id, "Phase3 Commit Test", committedEmail));
            });
            check(db.students().stream().anyMatch(row -> row.email().equals(committedEmail)), "valid committed row must be visible");

            String rollbackEmail = "phase3.test.rollback@example.invalid";
            boolean rejected = false;
            try {
                db.transact("rollback test", List.of("student-email:" + rollbackEmail), state -> {
                    int id = state.nextStudentId();
                    state.students().put(id, new Student(id, "Must Roll Back", rollbackEmail));
                    int eid = state.nextEnrollmentId();
                    state.enrollments().put(eid, new Enrollment(eid, 999999, 999999, "test", "A"));
                });
            } catch (Exception expected) {
                rejected = true;
            }
            check(rejected, "invalid FK transaction should be rejected");
            check(db.students().stream().noneMatch(row -> row.email().equals(rollbackEmail)), "rollback row must not be committed");
            System.out.println("PASS: valid commit is visible; invalid FK transaction rolls back its staged student");

            String walCrudEmail = "phase3.wal.crud@example.invalid";
            final int[] walCrudId = {-1};
            db.transact("WAL CRUD INSERT test", List.of("student-email:" + walCrudEmail),
                    "INSERT Student(name='WAL CRUD Test', email='" + walCrudEmail + "')", state -> {
                        walCrudId[0] = state.nextStudentId();
                        state.students().put(walCrudId[0], new Student(walCrudId[0], "WAL CRUD Test", walCrudEmail));
                    });
            db.recordWalRead("READ Student(id=" + walCrudId[0] + ")");
            db.transact("WAL CRUD UPDATE test", List.of("student:" + walCrudId[0]),
                    "UPDATE Student(id=" + walCrudId[0] + ", name='WAL CRUD Updated')", state -> {
                        Student old = state.students().get(walCrudId[0]);
                        state.students().put(walCrudId[0], new Student(old.id(), "WAL CRUD Updated", old.email()));
                    });
            db.transact("WAL CRUD DELETE test", List.of("student:" + walCrudId[0]),
                    "DELETE Student(id=" + walCrudId[0] + ")", state -> state.students().remove(walCrudId[0]));
            List<String> walCrudTail = db.walTail(20);
            check(walCrudTail.stream().anyMatch(line -> line.contains("INSERT Student(name='WAL CRUD Test'")), "WAL should expose INSERT operation detail");
            check(walCrudTail.stream().anyMatch(line -> line.contains("READ AUDIT") && line.contains("READ Student(id=")), "WAL should expose READ audit");
            check(walCrudTail.stream().anyMatch(line -> line.contains("UPDATE Student(id=")), "WAL should expose UPDATE operation detail");
            check(walCrudTail.stream().anyMatch(line -> line.contains("DELETE Student(id=")), "WAL should expose DELETE operation detail");
            check(db.students().stream().noneMatch(row -> row.email().equals(walCrudEmail)), "WAL CRUD delete should remove its row");
            System.out.println("PASS: WAL-backed INSERT/READ/UPDATE/DELETE entries are readable; deleted row remains absent");

            int workerCount = 4, insertsPerWorker = 15;
            ExecutorService pool = Executors.newFixedThreadPool(workerCount);
            CountDownLatch ready = new CountDownLatch(workerCount);
            CountDownLatch go = new CountDownLatch(1);
            AtomicInteger successes = new AtomicInteger();
            AtomicInteger failures = new AtomicInteger();
            List<Future<?>> futures = new ArrayList<>();
            try {
                for (int worker = 1; worker <= workerCount; worker++) {
                    final int workerId = worker;
                    futures.add(pool.submit(() -> {
                        ready.countDown();
                        go.await();
                        for (int i = 1; i <= insertsPerWorker; i++) {
                            final int item = i;
                            String email = "worker.demo.test.w" + workerId + "." + item + "@example.invalid";
                            String name = "Worker " + workerId + " #" + item;
                            String courseCode = "WDEMO-TEST-W" + workerId + "-" + item;
                            String courseTitle = name + " Course";
                            try {
                                db.transact("worker linked three-table insert",
                                        List.of("student-email:" + email, "course-code:" + courseCode,
                                                "worker-link:test:" + workerId + ":" + item),
                                        "INSERT Student + Course + Enrollment for worker test", state -> {
                                            int id = state.nextStudentId();
                                            int cid = state.nextCourseId();
                                            int eid = state.nextEnrollmentId();
                                            state.students().put(id, new Student(id, name, email));
                                            state.courses().put(cid, new Course(cid, courseCode, courseTitle, 3));
                                            state.enrollments().put(eid, new Enrollment(eid, id, cid, "2026-WORKER-TEST", "A"));
                                        });
                                successes.incrementAndGet();
                            } catch (Exception ex) {
                                failures.incrementAndGet();
                            }
                        }
                        return null;
                    }));
                }
                check(ready.await(5, TimeUnit.SECONDS), "four workers should reach the start gate");
                go.countDown();
                for (Future<?> future : futures) future.get();
            } finally {
                pool.shutdownNow();
            }
            long taggedRows = db.students().stream().filter(row -> row.email().startsWith("worker.demo.test.")).count();
            long taggedCourses = db.courses().stream().filter(course -> course.code().startsWith("WDEMO-TEST-")).count();
            var taggedStudentIds = db.students().stream().filter(row -> row.email().startsWith("worker.demo.test."))
                    .map(Student::id).collect(java.util.stream.Collectors.toSet());
            long taggedEnrollments = db.enrollments().stream().filter(row -> taggedStudentIds.contains(row.studentId())).count();
            check(successes.get() == 60 && failures.get() == 0, "expected 60 commits and 0 failures; got " + successes + "/" + failures);
            check(taggedRows == 60, "all successful worker student records must remain visible");
            check(taggedCourses == 60, "each worker student should receive a separate linked course");
            check(taggedEnrollments == 60, "each worker student should receive a linked enrollment");
            check(db.enrollments().stream().filter(row -> taggedStudentIds.contains(row.studentId()))
                    .allMatch(row -> db.courses().stream().anyMatch(course -> course.id() == row.courseId())),
                    "all worker enrollments should reference existing course records");
            System.out.println("PASS: four workers committed 60/60 linked transactions; 60 students + 60 courses + 60 enrollments persisted");

            PageBufferManager.Metrics beforePages = db.pageMetrics();
            for (int page = 0; page < beforePages.pagesOnDisk(); page++) db.requestPage(page);
            PageBufferManager.Metrics afterPages = db.pageMetrics();
            check(afterPages.capacity() == 32, "LRU capacity should be 32 pages");
            check(afterPages.pagesInBuffer() == 32, "after a full scan, at most 32 pages should remain cached");
            check(afterPages.requests() - beforePages.requests() == beforePages.pagesOnDisk(), "every on-disk page should be requested once");
            check(afterPages.evictions() - beforePages.evictions() >= beforePages.pagesOnDisk() - 32, "full scan should evict pages beyond capacity");
            System.out.println("PASS: scanned all " + beforePages.pagesOnDisk() + " actual pages through the 32-page LRU; measured evictions="
                    + (afterPages.evictions() - beforePages.evictions()));

            KernelDatabase reopened = new KernelDatabase(root);
            check(reopened.students().size() == 562, "all committed test rows should survive reopen");
            check(reopened.students().stream().noneMatch(row -> row.email().equals(rollbackEmail)), "rolled-back row must remain absent after reopen");
            check(reopened.students().stream().filter(row -> row.email().startsWith("worker.demo.test.")).count() == 60,
                    "all 60 worker student rows should survive reopen");
            check(reopened.courses().stream().filter(course -> course.code().startsWith("WDEMO-TEST-")).count() == 60,
                    "all 60 worker course rows should survive reopen");
            var reopenedWorkerIds = reopened.students().stream().filter(row -> row.email().startsWith("worker.demo.test."))
                    .map(Student::id).collect(java.util.stream.Collectors.toSet());
            check(reopened.enrollments().stream().filter(row -> reopenedWorkerIds.contains(row.studentId())).count() == 60,
                    "all 60 linked worker enrollment rows should survive reopen");
            check(reopened.courses().size() == 81, "expected 20 seed + 1 outer-test + 60 worker courses after reopen");
            check(reopened.enrollments().size() == 560, "expected 500 seed + 60 worker enrollments after reopen");
            System.out.println("PASS: WAL/snapshot persistence after reopen; all linked worker records survived and rollback row stayed absent");
            System.out.println("ALL CORE REGRESSION CHECKS PASSED");
        } finally {
            try (var walk = Files.walk(root)) {
                walk.sorted(Comparator.reverseOrder()).forEach(path -> {
                    try { Files.deleteIfExists(path); } catch (Exception ex) { throw new RuntimeException(ex); }
                });
            }
        }
    }
}
