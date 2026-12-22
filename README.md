# KernelDB

[![Java 21](https://img.shields.io/badge/Java-21-ED8B00?logo=openjdk&logoColor=white)](https://adoptium.net/)
[![JavaFX 21](https://img.shields.io/badge/JavaFX-21.0.6-4A90E2)](https://openjfx.io/)
[![Maven](https://img.shields.io/badge/Maven-3.9%2B-C71A36?logo=apachemaven&logoColor=white)](https://maven.apache.org/)
[![No External DB](https://img.shields.io/badge/Storage-Custom%204KB%20Pages%20%2B%20WAL-10B981)](#architecture)

**KernelDB** is an interactive, file-backed OS & DBMS engine studio built with **Java 21** and **JavaFX 21**. It demonstrates normalized relational storage, fixed 4 KB paging with selectable replacement policies, strict-2PL-style locking, ACID transactions, multithreaded concurrency, deadlock detection/prevention, indexing benchmarks, and write-ahead log (WAL) recovery — all inside a polished dark desktop UI with zero external database server or API keys required.

---

## Key Features

- **Custom File-Backed Relational Engine** — Normalized `Student`, `Course`, and `Enrollment` relations with PK, UNIQUE, FK, and domain validation stored in local `.tbl`, `.snapshot`, `.wal`, and fixed 4096-byte `.pages` files.
- **Interactive 32-Frame Buffer Pool** — Visual 8×4 RAM frame grid supporting live policy switching (**LRU**, **FIFO**, **LFU**, **MRU**), eviction victim tags, hit/miss glow indicators, utilization meters, and side-effect-free **Decoded / Raw / Hex + ASCII Dump** page inspection.
- **Normalization & Multi-Relation JOIN Explorer** — Live 3NF anomaly proof cards, dynamic SVG Venn diagrams, relational algebra readouts, and `INNER`, `LEFT OUTER`, `RIGHT OUTER`, `FULL OUTER`, and `CROSS` joins with styled `NULL` badges.
- **ACID Transaction Workbench** — 5-stage visual pipeline stepper (`BEGIN` → `STAGE` → `VALIDATE` → `WAL FORCE` → `COMMIT / ROLLBACK`), isolated snapshot staging across all three tables, quick fault-injection presets, and one-click atomic rollback proofs.
- **Concurrency & Lock Fairness Lab** — Editable 2–4 worker `CountDownLatch` barrier studio, duplicate-email race demos, automated multi-table stress lanes, and a side-by-side `ReentrantLock` Fair (FIFO) vs. Non-Fair (Barging) wait-time chart.
- **Algorithms & Deadlock Lab** — Step-by-step page replacement visualizer with clickable reference ribbon, full frame matrix, and 5-policy comparison chart (**FIFO, LRU, LFU, MRU, Optimal**); in-memory `Sequential` vs. `TreeMap` vs. `HashMap` lookup benchmark; and a responsive bipartite Wait-For Graph bound to real Student row locks with live JVM `ThreadMXBean` deadlock detection, victim abort recovery, and ordered-lock prevention.
- **WAL Recovery & JVM Telemetry** — Manual WAL-backed CRUD workbench, simulated `.tbl` crash wipe + WAL replay recovery proof, pill-badged `kernel.wal` inspector, 3-pass cold/warm/hot page I/O benchmark, live JMX CPU / Heap / GC / Thread monitoring, and CSV snapshot export.
- **Refined Desktop UX** — Obsidian & Electric Slate dark theme, vector SVG icons, underline navigation tabs with `Ctrl+1–7` shortcuts, `F5` / `Ctrl+R` global refresh, color-coded copyable execution logs, interactive chart tooltips, and live header/footer telemetry bars.

---

## Application Tabs

| Shortcut | Tab | What You Can Do |
| --- | --- | --- |
| `Ctrl+1` | **Relations** | Lookup a Student profile + auto-fetch linked 4 KB pages through the buffer pool (`MISS` → `HIT`); full CRUD and live filtering across `Students`, `Courses`, and `Enrollments`. |
| `Ctrl+2` | **Pages & Buffer** | Switch buffer replacement policies live, step through pages or run a 36-page eviction burst, click any resident frame to inspect its **Decoded**, **Raw**, or **Hex + ASCII** 4 KB layout. |
| `Ctrl+3` | **3NF & JOIN** | Run live 3NF/FK/UNIQUE constraint proofs, compare all 5 join modes with live Venn diagrams and `NULL` highlighting, and seed unmatched rows for outer joins. |
| `Ctrl+4` | **ACID Lab** | Stage multi-table INSERT/UPDATE/DELETE operations in isolation, validate constraints, inject bad FKs (`SID=999999`) or credits (`99`), and prove atomic auto-rollback. |
| `Ctrl+5` | **Concurrency** | Launch 2–4 editable worker threads simultaneously via a barrier latch, run automated stress workers with progress lanes, and benchmark Fair vs. Non-Fair lock contention. |
| `Ctrl+6` | **Algo & Deadlock** | Step through 5 page replacement algorithms with a classic frame matrix, compare `O(n)` / `O(log n)` / `O(1)` lookups, and trigger/recover/prevent real deadlocks on Student rows. |
| `Ctrl+7` | **WAL & Metrics** | Execute WAL-logged CRUD, simulate a `.tbl` crash and replay `kernel.wal`, inspect decoded `OP`/`COMMIT`/`READ` records, run the 3-pass I/O benchmark, and monitor live JVM/CPU metrics. |

---

## Architecture

```text
JavaFX 21 Desktop Studio (7 interactive tabs + live telemetry)
                           │
                           ▼
     KernelDatabase (snapshot staging + constraint validation)
                           │
                           ▼
     Sorted Fair Resource Locks (strict-2PL style) + R/W State Lock
                           │
                           ▼
     Forced Write-Ahead Log (OP + COMMIT in data/kernel.wal)
                           │
         ┌─────────────────┼──────────────────┐
         ▼                 ▼                  ▼
  kernel.snapshot   *.tbl relation files   kernel.pages (4 KB images)
                                              │
                                              ▼
                                  32-Frame Buffer Pool (LRU/FIFO/LFU/MRU)
```

---

## Prerequisites

- **JDK 21** (e.g., [Eclipse Temurin 21](https://adoptium.net/))
- **Apache Maven 3.9+**
- Internet connection on first run to download JavaFX 21 and Maven build plugins

Verify your setup:

```bash
java -version
mvn -version
```

---

## Quick Start

### Run the GUI (Maven)

```bash
mvn clean javafx:run
```

On Windows, you can also double-click **`RUN_PROJECT.bat`**.

### Run the Core Regression Checks (Dependency-Free)

On Windows, run **`RUN_CORE_CHECKS.bat`**, or run manually on any OS:

```bash
mkdir -p build/core-checks
javac -encoding UTF-8 -d build/core-checks \
  src/main/java/com/kerneldb/model/*.java \
  src/main/java/com/kerneldb/core/*.java \
  src/main/java/com/kerneldb/storage/*.java \
  src/main/java/com/kerneldb/concurrency/*.java \
  src/main/java/com/kerneldb/algorithms/*.java \
  src/test/java/com/kerneldb/*.java

java -cp build/core-checks com.kerneldb.Phase3CoreRegressionTest
java -cp build/core-checks com.kerneldb.Phase3AlgorithmDeadlockTest
```

These tests run against temporary directories and never modify your live `data/` folder.

---

## Project Structure

```text
KernelDB/
├── pom.xml                                  # Maven configuration (Java 21 + JavaFX 21.0.6)
├── RUN_PROJECT.bat                          # Windows GUI launcher
├── RUN_CORE_CHECKS.bat                      # Windows headless regression test runner
├── data/
│   └── academic_records_500.csv             # Synthetic 500-record seed dataset
└── src/
    ├── main/
    │   ├── java/com/kerneldb/
    │   │   ├── MainApp.java                 # App shell, header, tab nav, status bar, shortcuts
    │   │   ├── model/                       # Student, Course, Enrollment, JoinedEnrollment, DatabaseState
    │   │   ├── core/                        # KernelDatabase, TransactionResult
    │   │   ├── storage/                     # StorageManager, PageBufferManager (4 KB pages)
    │   │   ├── concurrency/                 # FairnessExperiment, DeadlockLab
    │   │   ├── algorithms/                  # PageReplacementSimulator, IndexComparisonSimulator
    │   │   └── ui/                          # 7 tabs, UiTheme, BufferPoolGridPane, DeadlockGraphPane,
    │   │                                    # PageReplacementMatrixPane
    │   └── resources/com/kerneldb/
    │       └── kerneldb.css                 # Obsidian & Electric Slate JavaFX theme
    └── test/
        └── java/com/kerneldb/
            ├── Phase3CoreRegressionTest.java
            └── Phase3AlgorithmDeadlockTest.java
```

> On first launch, KernelDB automatically creates the runtime files inside `data/` (`kernel.wal`, `kernel.snapshot`, `kernel.pages`, `students.tbl`, `courses.tbl`, `enrollments.tbl`, and split CSVs). These generated files are excluded by `.gitignore`.

---

## Educational Scope & Honest Limitations

KernelDB is built as a teaching prototype, not a production DBMS:

- Joins and filtering are implemented directly in Java rather than through a full SQL parser.
- Normal relation tables read from the in-memory `DatabaseState`, while the **Pages & Buffer** lab operates on fixed 4 KB page images rebuilt on commit.
- WAL recovery stores base64-encoded committed state snapshots to demonstrate write-ahead ordering and replay after a simulated `.tbl` wipe; it is not full ARIES undo/redo crash recovery.
- `Optimal` page replacement is simulation-only (it requires future knowledge); the live buffer pool supports `LRU`, `FIFO`, `LFU`, and `MRU`.
- The indexing benchmark compares in-memory `List`, `TreeMap`, and `HashMap` lookups rather than persistent on-disk B+ Trees.
- System CPU utilization may display `N/A` on some JVMs/OS configurations while JMX sampling warms up.
- All records in `data/academic_records_500.csv` are synthetic demo entries (`@demo.kdb`).

---

## Resetting Demo Data

Worker runs and manual transactions persist to `data/kernel.wal`. To restore the clean 500-student / 20-course / 500-enrollment seed dataset, click **Reset CSV** in the top-right header bar (or delete the generated files in `data/` while keeping `data/academic_records_500.csv`).

## Keyboard Shortcuts

- `Ctrl+1` – `Ctrl+7` — Switch directly to tabs 1–7
- `F5` / `Ctrl+R` — Refresh all tabs and telemetry badges
- `Enter` — Trigger lookup in Relations, Page ID fetch in Pages, or Student ID load in Deadlock/WAL forms
