# KernelDB — Phase III Enhanced OS–DBMS Lab

**Technology:** Java 21, JavaFX 21.0.6, Maven, custom local database/page files. No MySQL, JDBC server, or API key is required for the core project.

KernelDB is an educational file-backed relational engine used to demonstrate database CRUD, transactions and constraints alongside OS concepts such as threading, locking, file I/O, cache behavior, and JVM/system monitoring. It is a teaching prototype, not a production DBMS.

## Start on Windows / VS Code

1. Extract the ZIP into a simple folder, for example `C:\GEU\KernelDB-Advanced`.
2. Open the extracted project folder in VS Code.
3. Confirm that JDK 21 and Maven are available in the VS Code terminal:
   ```powershell
   java -version
   mvn -version
   ```
4. Optional: run `RUN_CORE_CHECKS.bat` to run the dependency-free database/storage regression checks against a temporary data directory. The test does not change the project's live `data` folder.
5. Run `RUN_PROJECT.bat`, or run in the project directory:
   ```powershell
   mvn -U clean javafx:run
   ```
6. Maven needs internet access the first time to download JavaFX and Maven build dependencies.

## UI layout

The original six tabs and workflows are preserved, with a new seventh **Algorithm & Deadlock Lab** tab. The system/JVM benchmark is placed inside the existing **WAL Recovery & Metrics** tab; no new top-level tab was added.

1. **Relations & CRUD** — inspect Student, Course and Enrollment tables; add, update and delete records; operation windows show the records that actually changed. In the Student section, search by Student ID to display the student's name/email and every linked Enrollment/Course detail (enrollment ID, course ID/title/code/credits, semester and grade). Search automatically requests the student's physical page and the related Enrollment/Course pages through the shared page buffer; repeat the search to observe cache hits.
2. **Database Pages** — inspect actual `kernel.pages` pages and decoded records; select a page to load it through the shared page buffer; use **Load ALL Pages through the page buffer** to request each page and report measured hits, misses, FileChannel reads and evictions. The clean 500-record dataset creates 129 pages of 4096 bytes each (528,384 bytes total). The buffer holds at most 32 pages at once, so 129 pages cannot all remain resident simultaneously.
3. **Normalization & JOIN** — select INNER, LEFT OUTER, RIGHT OUTER, FULL OUTER or CROSS JOIN. Outer joins display `NULL` for unmatched columns; CROSS JOIN returns Student × Course and intentionally ignores the grade filter.
4. **ACID Transaction Lab** — The first three buttons now open a paced live-action inspector. **Run valid multi-table COMMIT** visibly enters Student, Course and Enrollment rows in a private staging area, validates them, then commits all three together; actual committed rows appear in the result tables. **Run AUTO-COMMIT / ROLLBACK test** visibly enters and auto-commits one valid student, then stages a second student plus an invalid foreign-key enrollment, shows the real error, and verifies that the second transaction was discarded. **Trigger UNIQUE constraint failure** reads a real existing email, displays the duplicate student insert attempt, shows the actual UNIQUE error, and verifies that no duplicate row was committed. The sequence pauses between actions so the user can follow each step. **Clear debug log** clears the ACID transaction log, not the database.
5. **Concurrency & Starvation** — **Run 4 database workers (60 linked transactions)** launches four real Java threads with 15 atomic transactions each. Each successful transaction adds one Student, one unique Course, and one Enrollment linking them (60 rows per relation, 180 relational rows if all succeed). The result log verifies each table's actual persisted rows. There is no automatic cleanup. **Remove worker-demo rows (manual)** explicitly removes tagged worker students, their enrollments, and tagged worker courses. **Run 4 random page-request workers** issues 100 requests through the actual shared page buffer and reports each worker's success/failure activity as well as aggregate cache metrics. **Test invalid page request (expected failure)** deliberately sends the first out-of-range page ID to the real page API and displays the actual bounds exception, unchanged student count and unchanged normal-request counter; it is a controlled negative test, not a fabricated failed random request. **Compare fair vs non-fair lock** reports observed completed operations and wait times.
6. **Algorithm & Deadlock Lab** — compare FIFO, LRU, LFU, MRU and Optimal page replacement using the same editable page-reference string and frame count. View hits, misses, evictions, hit rate, a miss-comparison chart and a per-access trace. The actual 32-page `kernel.pages` buffer supports selectable LRU, FIFO, LFU and MRU policies; changing the live policy clears the buffer and resets metrics for a fair run. Optimal remains comparison-only because it needs future knowledge. The tab also compares sequential search, TreeMap-based ordered lookup and HashMap-based hash lookup on sample Student IDs (an educational in-memory benchmark, not a claim of persistent B+ Tree indexing). A controlled two-thread circular-wait experiment uses JVM ThreadMXBean detection, selects T1 as a victim, interrupts it, releases its held lock and lets T2 complete. The lab explains global lock ordering as deadlock prevention.
7. **WAL Recovery & Metrics** — read actual WAL records, simulate reloading/replaying the latest valid committed state, run the existing 3-pass page-I/O benchmark, reset the LRU/counters, and inspect live system CPU, KernelDB process CPU, JVM heap, non-heap memory, OS memory, thread counts, and garbage-collection metrics. This tab includes live CPU/heap charts, a 10-second measured benchmark, and CSV export.

## Operation-result windows

When the main screen is visible, action buttons open a separate modeless **Live Operation Inspector**. It shows before/after counts, the action-specific log, execution progress, worker lanes for worker experiments, and side-by-side Student/Course/Enrollment tables showing the changed committed records. Failed/rolled-back attempts are marked as rejected and should not appear as committed rows. Deleted-row counts and examples are included in the inspector summary.

The main tab's own logs remain available. Worker events are real per-attempt results; timings, hit rates, CPU readings and heap values are measured at runtime, not pre-filled benchmark scores.

## Database files

The application's `data` directory is relative to the project directory from which it is launched:

- `kernel.wal` — append-only OP records describing writes, READ audit entries, and COMMIT records containing recoverable encoded state.
- `kernel.snapshot` — latest saved database snapshot.
- `students.tbl`, `courses.tbl`, `enrollments.tbl` — normalized relation files.
- `kernel.pages` — fixed 4096-byte page images; the live selectable-policy buffer holds up to 32 pages. LRU/FIFO/LFU/MRU can be selected for the actual buffer pool; Optimal is comparison-only because it requires future page knowledge.
- `academic_records_500.csv` — source dataset for resetting/reloading the clean 500-record dataset.

**Demo tip:** use a clean project copy if you need exactly 500 students at the start. Worker rows intentionally persist, so repeated worker runs increase the Student, Course, and Enrollment counts. The **Reload 500-Record CSV Dataset** button explicitly resets the relations to the dataset. Back up the `data` directory before a live demonstration.

## Architecture and honest scope

```text
JavaFX (six existing tabs plus the Phase III lab tab)
          ↓
KernelDatabase transaction + constraint validation
          ↓
fair resource locks + state read/write lock
          ↓
WAL OP + forced COMMIT records, followed by table/snapshot persistence
          ↓
Student / Course / Enrollment relations

Database Pages tab → kernel.pages → 32-page selectable FIFO/LRU/LFU/MRU buffer → FileChannel reads
WAL Recovery & Metrics tab → live JMX CPU/JVM/OS samples + measured benchmark CSV
```

- The join feature is an implemented relational join operation, not a general-purpose SQL parser.
- WAL records contain encoded state snapshots for a teaching-scale recovery flow. The recovery button reopens/replays saved committed state; it does not forcibly crash the application process.
- The page lab operates on fixed-size 4 KB page images and explicit LRU requests. Commits rebuild the page-image file; normal relation browsing still reads the in-memory relational state. This is not a fully page-addressed production storage engine.
- CPU percentage availability depends on the OS/JVM management implementation; an initial sample can show `N/A` while the measurement warms up. Report the measured result and test environment rather than claiming a universal speedup.
- The fairness lab measures a finite run and cannot mathematically prove starvation is impossible under all schedules. The deadlock lab is a controlled OS-concurrency experiment; the database's normal transaction manager prevents circular wait by acquiring resource locks in sorted order. The indexing comparison is an in-memory teaching benchmark and is not a persistent disk index.
- Use `RUN_CORE_CHECKS.bat` for core regression tests and `RUN_PROJECT.bat` for the JavaFX GUI. The core regression suite does not replace testing the JavaFX application and buttons on the presentation laptop.


## WAL-backed CRUD demonstration

Inside the existing **WAL Recovery & Metrics** tab, use the Student CRUD panel to create, read, update, and delete records. INSERT / UPDATE / DELETE write a readable `OP` record followed by a forced `COMMIT` state snapshot in `data/kernel.wal` before derived relation/page files are refreshed. READ writes a separate informational `READ` audit entry and does not increment the database commit sequence. Use **Read recent WAL entries** to inspect records, then **Simulate restart: replay WAL** to reload the latest valid committed snapshot. Deleting a student also deletes that student's dependent enrollments so foreign-key validation remains satisfied.
