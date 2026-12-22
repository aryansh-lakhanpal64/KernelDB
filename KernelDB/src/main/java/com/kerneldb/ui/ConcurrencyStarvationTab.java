package com.kerneldb.ui;

import com.kerneldb.concurrency.FairnessExperiment;
import com.kerneldb.core.KernelDatabase;
import com.kerneldb.core.TransactionResult;
import com.kerneldb.model.Course;
import com.kerneldb.model.Enrollment;
import com.kerneldb.model.Student;
import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Pos;
import javafx.scene.chart.BarChart;
import javafx.scene.chart.CategoryAxis;
import javafx.scene.chart.NumberAxis;
import javafx.scene.chart.XYChart;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Spinner;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * Tab 5: Concurrency & Starvation —
 * Color-coded Manual Multi-Worker Studio, Automated Stress Lanes, Fair vs. Non-Fair BarChart with tooltips,
 * and rich event trace.
 */
public final class ConcurrencyStarvationTab {
    public record WorkerWaitRow(String mode, int workerId, int ops, long maxWaitMs, long totalWaitMs) { }
    public record ManualRunRow(String worker, String threadName, String outcome, String walSeq,
                               String lockWait, String elapsed, String detail) { }

    private static final String[] WORKER_ACCENTS = {
            "kdb-sub-card-indigo", "kdb-sub-card-emerald", "kdb-sub-card-amber", "kdb-sub-card-violet"
    };
    private static final String[] WORKER_PROGRESS = {
            "progress-indigo", "progress-emerald", "progress-amber", "progress-violet"
    };
    private static final String[] WORKER_BADGES = {
            "badge-indigo", "badge-emerald", "badge-amber", "badge-violet"
    };

    private static final class ManualWorkerCard {
        final int workerId;
        final VBox root;
        final Label statusBadge;
        final TextField nameField = new TextField();
        final TextField emailField = new TextField();
        final TextField courseCodeField = new TextField();
        final TextField courseTitleField = new TextField();

        ManualWorkerCard(int workerId) {
            this.workerId = workerId;
            this.statusBadge = UiTheme.badge("READY", "badge-muted");
            nameField.setPromptText("Student Name");
            emailField.setPromptText("Unique Email");
            courseCodeField.setPromptText("Code");
            courseTitleField.setPromptText("Course Title");

            Label hdr = UiTheme.badge("WORKER " + workerId, WORKER_BADGES[(workerId - 1) % WORKER_BADGES.length]);
            HBox top = new HBox(8, hdr, UiTheme.spacer(), statusBadge);
            top.setAlignment(Pos.CENTER_LEFT);

            courseCodeField.setPrefWidth(82);
            HBox.setHgrow(courseTitleField, Priority.ALWAYS);

            this.root = UiTheme.accentSubCard(
                    WORKER_ACCENTS[(workerId - 1) % WORKER_ACCENTS.length],
                    top,
                    UiTheme.fieldLabel("Student Name"), nameField,
                    UiTheme.fieldLabel("Unique Email"), emailField,
                    UiTheme.fieldLabel("Course Code & Title (Linked mode)"),
                    new HBox(6, courseCodeField, courseTitleField)
            );
            HBox.setHgrow(this.root, Priority.ALWAYS);
        }

        void setStatus(String text, String styleClass) {
            UiTheme.setBadge(statusBadge, text, styleClass);
        }
    }

    private final KernelDatabase db;
    private final Runnable onDataChanged;
    private final Consumer<String> onStatus;

    private final Label kpiCommits = new Label("0");
    private final Label kpiRollbacks = new Label("0");
    private final Label kpiLockAcq = new Label("0");
    private final Label kpiRetries = new Label("0");
    private final Label kpiMaxWait = new Label("0 ms");

    private final ComboBox<Integer> manualWorkerCountBox = new ComboBox<>();
    private final ComboBox<String> manualModeBox = new ComboBox<>();
    private final HBox manualCardsContainer = new HBox(10);
    private final List<ManualWorkerCard> manualCards = new ArrayList<>();
    private final ObservableList<ManualRunRow> manualRunRows = FXCollections.observableArrayList();
    private final TableView<ManualRunRow> manualRunTable = new TableView<>(manualRunRows);
    private Button fireManualBtn;

    private final Spinner<Integer> workerSpinner = new Spinner<>(2, 8, 4);
    private final Spinner<Integer> opsSpinner = new Spinner<>(5, 40, 12);
    private final Spinner<Integer> fairOpsSpinner = new Spinner<>(20, 200, 60, 10);

    private final VBox workerLanesBox = new VBox(8);
    private final BarChart<String, Number> waitChart;
    private final ObservableList<WorkerWaitRow> waitRows = FXCollections.observableArrayList();
    private final TableView<WorkerWaitRow> waitTable = new TableView<>(waitRows);
    private final UiTheme.EventLogPane concurrencyLog = new UiTheme.EventLogPane(155);

    private Button runWorkersBtn;
    private Button compareFairBtn;
    private final ScrollPane rootScroll;

    public ConcurrencyStarvationTab(KernelDatabase db, Runnable onDataChanged, Consumer<String> onStatus) {
        this.db = db;
        this.onDataChanged = onDataChanged;
        this.onStatus = onStatus;
        CategoryAxis xAxis = new CategoryAxis();
        xAxis.setLabel("Worker Thread");
        NumberAxis yAxis = new NumberAxis();
        yAxis.setLabel("Max Lock Wait (ms)");
        this.waitChart = new BarChart<>(xAxis, yAxis);
        this.waitChart.setTitle("Fair (FIFO) vs. Non-Fair (Barging) Max Lock Wait");
        this.waitChart.setAnimated(false);
        this.waitChart.setPrefHeight(255);
        this.waitChart.getStyleClass().add("chart-fairness");
        this.rootScroll = buildView();
        refresh();
    }

    public ScrollPane view() {
        return rootScroll;
    }

    private ScrollPane buildView() {
        // 1. Engine Lock Telemetry KPIs
        HBox kpiRow = new HBox(10,
                UiTheme.kpiTile("Total Commits", kpiCommits, "#34d399", "Session transactions"),
                UiTheme.kpiTile("Rollbacks", kpiRollbacks, "#fb7185", "Aborted / rejected"),
                UiTheme.kpiTile("Lock Acquires", kpiLockAcq, "#60a5fa", "Sorted strict 2PL"),
                UiTheme.kpiTile("Conflict Retries", kpiRetries, "#fbbf24", "Optimistic re-apply"),
                UiTheme.kpiTile("Max Lock Wait", kpiMaxWait, "#a78bfa", "Worst single lock")
        );

        // 2. Manual Multi-Worker Concurrent Insert Studio
        manualWorkerCountBox.getItems().addAll(2, 3, 4);
        manualWorkerCountBox.setValue(2);
        manualWorkerCountBox.setOnAction(e -> rebuildManualWorkerCards());

        manualModeBox.getItems().addAll("Student Table Only", "Linked Student + Course + Enrollment");
        manualModeBox.setValue("Student Table Only");

        fireManualBtn = UiTheme.iconButton("Fire All Workers Simultaneously", UiTheme.ICON_BOLT, "#ffffff", "btn-emerald", this::fireManualWorkers);
        Button fillFreshBtn = UiTheme.button("Fill Fresh Data", "btn-cyan btn-small", this::prefillManualWorkers);
        Button conflictBtn = UiTheme.button("Duplicate Email Conflict (W1 & W2)", "btn-amber btn-small", this::setupDuplicateEmailConflict);

        UiTheme.configureTable(manualRunTable, "Edit Worker cards above and press 'Fire All Workers Simultaneously' to launch threads via a CountDownLatch barrier.", 155);
        TableColumn<ManualRunRow, String> outcomeCol = UiTheme.col("Outcome", ManualRunRow::outcome, 112);
        outcomeCol.setCellFactory(UiTheme.pillCellFactory(o -> "COMMITTED".equals(o) ? "badge-emerald" : "badge-rose"));
        TableColumn<ManualRunRow, String> walCol = UiTheme.col("WAL Seq", ManualRunRow::walSeq, 76);
        walCol.setCellFactory(UiTheme.pillCellFactory(s -> "-".equals(s) ? "badge-muted" : "badge-cyan"));

        manualRunTable.getColumns().addAll(
                UiTheme.col("Worker", ManualRunRow::worker, 78),
                UiTheme.col("JVM Thread", ManualRunRow::threadName, 140),
                outcomeCol,
                walCol,
                UiTheme.col("Lock Wait", ManualRunRow::lockWait, 76),
                UiTheme.col("Elapsed", ManualRunRow::elapsed, 72),
                UiTheme.col("Committed / Error Detail", ManualRunRow::detail, 280)
        );

        rebuildManualWorkerCards();

        VBox manualStudioCard = UiTheme.card(
                "Manual Multi-Worker Concurrent Insert Studio  (CountDownLatch Barrier)",
                "Launch 2, 3, or 4 editable worker threads at the exact same millisecond. Try the duplicate-email preset to prove exactly one commits and the other rolls back cleanly.",
                UiTheme.wrapRow(
                        UiTheme.fieldLabel("Workers:"), manualWorkerCountBox,
                        UiTheme.fieldLabel("Mode:"), manualModeBox,
                        fireManualBtn, fillFreshBtn, conflictBtn
                ),
                manualCardsContainer,
                manualRunTable
        );

        // 3. Automated Stress Runner
        workerSpinner.setPrefWidth(70);
        opsSpinner.setPrefWidth(70);
        runWorkersBtn = UiTheme.iconButton("Run Automated Stress Workers", UiTheme.ICON_PLAY, "#ffffff", "btn-primary", this::runConcurrentDbWorkers);
        Button cleanupBtn = UiTheme.iconButton("Clean Up Demo Rows", UiTheme.ICON_TRASH, "#fda4af", "btn-rose", this::cleanupWorkerRows);

        Label laneHint = new Label("Press 'Run Automated Stress Workers' to launch parallel 3-table transactions with live progress lanes.");
        laneHint.setStyle("-fx-text-fill: #6f84a3; -fx-font-size: 11.2px;");
        workerLanesBox.getChildren().add(laneHint);
        workerLanesBox.setStyle("-fx-background-color: #091120; -fx-border-color: #1c2c47; -fx-border-radius: 8; -fx-background-radius: 8; -fx-padding: 10 12 10 12;");

        VBox dbWorkersCard = UiTheme.card(
                "Automated Multi-Table Stress Runner  (Strict 2PL Sorted Locks)",
                "Each worker thread executes atomic Student + Course + Enrollment transactions concurrently.",
                UiTheme.wrapRow(
                        UiTheme.fieldLabel("Workers:"), workerSpinner,
                        UiTheme.fieldLabel("Tx / Worker:"), opsSpinner,
                        runWorkersBtn, cleanupBtn
                ),
                workerLanesBox
        );

        // 4. Fair vs Non-Fair Lock Benchmark
        fairOpsSpinner.setPrefWidth(80);
        compareFairBtn = UiTheme.button("Compare Fair vs. Non-Fair", "btn-emerald", this::runFairComparison);
        Button fairOnlyBtn = UiTheme.button("Fair Only (FIFO)", "btn-cyan btn-small", () -> runSingleFairness(true));
        Button nonFairOnlyBtn = UiTheme.button("Non-Fair Only", "btn-amber btn-small", () -> runSingleFairness(false));

        UiTheme.configureTable(waitTable, "Run a fairness benchmark to compare lock wait times per worker.", 235);
        TableColumn<WorkerWaitRow, String> modeCol = UiTheme.col("Lock Mode", WorkerWaitRow::mode, 108);
        modeCol.setCellFactory(UiTheme.pillCellFactory(m -> m.startsWith("Fair") ? "badge-cyan" : "badge-amber"));
        waitTable.getColumns().addAll(
                modeCol,
                UiTheme.col("Worker", r -> "W" + r.workerId(), 62),
                UiTheme.col("Ops", r -> String.valueOf(r.ops()), 58),
                UiTheme.col("Max Wait", r -> r.maxWaitMs() + " ms", 86),
                UiTheme.col("Total Wait", r -> r.totalWaitMs() + " ms", 92)
        );
        waitTable.setPrefWidth(420);
        waitTable.setMinWidth(370);

        HBox chartAndTable = new HBox(12, waitChart, waitTable);
        HBox.setHgrow(waitChart, Priority.ALWAYS);

        VBox fairnessCard = UiTheme.card(
                "Starvation & Lock Fairness Benchmark  (ReentrantLock fair=true vs. false)",
                "Measures real thread wait times under lock contention to compare FIFO queuing against non-fair thread barging.",
                UiTheme.wrapRow(
                        UiTheme.fieldLabel("Contended Ops / Worker:"), fairOpsSpinner,
                        compareFairBtn, fairOnlyBtn, nonFairOnlyBtn
                ),
                chartAndTable
        );

        VBox logCard = UiTheme.card(null, null, concurrencyLog);

        VBox content = UiTheme.tabRoot(kpiRow, manualStudioCard, dbWorkersCard, fairnessCard, logCard);
        ScrollPane scroll = new ScrollPane(content);
        scroll.setFitToWidth(true);
        return scroll;
    }

    private void rebuildManualWorkerCards() {
        int count = manualWorkerCountBox.getValue() == null ? 2 : manualWorkerCountBox.getValue();
        manualCards.clear();
        manualCardsContainer.getChildren().clear();
        for (int i = 1; i <= count; i++) {
            ManualWorkerCard card = new ManualWorkerCard(i);
            manualCards.add(card);
            manualCardsContainer.getChildren().add(card.root);
        }
        prefillManualWorkers();
    }

    private void prefillManualWorkers() {
        long tag = System.currentTimeMillis() % 10000;
        String[] sampleNames = {"Aarav Rawat", "Neha Joshi", "Kabir Bisht", "Priya Negi"};
        String[] sampleTitles = {"OS Concurrency Lab", "DBMS Locking Lab", "Distributed Locks", "Transaction Core"};
        for (int i = 0; i < manualCards.size(); i++) {
            ManualWorkerCard c = manualCards.get(i);
            int w = i + 1;
            c.nameField.setText(sampleNames[i % sampleNames.length] + " W" + w);
            c.emailField.setText("manual.w" + w + "." + tag + "@demo.kdb");
            c.courseCodeField.setText("MW" + w + "-" + (tag % 100));
            c.courseTitleField.setText(sampleTitles[i % sampleTitles.length]);
            c.setStatus("READY", "badge-muted");
        }
    }

    private void setupDuplicateEmailConflict() {
        if (manualCards.size() < 2) return;
        long tag = System.currentTimeMillis() % 10000;
        String sharedEmail = "conflict." + tag + "@demo.kdb";
        manualCards.get(0).emailField.setText(sharedEmail);
        manualCards.get(1).emailField.setText(sharedEmail);
        manualCards.get(0).setStatus("CONFLICT SET", "badge-amber");
        manualCards.get(1).setStatus("CONFLICT SET", "badge-amber");
        concurrencyLog.warn("Prepared UNIQUE conflict: Worker 1 and Worker 2 both target '" + sharedEmail
                + "'. Press 'Fire All Workers Simultaneously' — 1 commits, 1 rolls back.");
    }

    private void fireManualWorkers() {
        int count = manualCards.size();
        boolean linkedMode = "Linked Student + Course + Enrollment".equals(manualModeBox.getValue());
        record WorkerInput(int id, String name, String email, String code, String title) { }
        List<WorkerInput> inputs = new ArrayList<>();
        for (ManualWorkerCard c : manualCards) {
            inputs.add(new WorkerInput(c.workerId, c.nameField.getText().trim(), c.emailField.getText().trim(),
                    c.courseCodeField.getText().trim(), c.courseTitleField.getText().trim()));
            c.setStatus("RUNNING", "badge-indigo");
        }
        fireManualBtn.setDisable(true);
        manualRunRows.clear();
        concurrencyLog.info("Firing " + count + " workers simultaneously (" + manualModeBox.getValue() + ")...");

        Thread launcher = new Thread(() -> {
            ExecutorService pool = Executors.newFixedThreadPool(count);
            CountDownLatch ready = new CountDownLatch(count);
            CountDownLatch go = new CountDownLatch(1);
            List<Future<ManualRunRow>> futures = new ArrayList<>();
            try {
                for (int i = 0; i < count; i++) {
                    final int idx = i;
                    final WorkerInput in = inputs.get(i);
                    futures.add(pool.submit(() -> {
                        String tName = "Manual-Worker-" + in.id();
                        Thread.currentThread().setName(tName);
                        ready.countDown();
                        go.await(5, TimeUnit.SECONDS);
                        try {
                            final int[] sidHolder = {-1};
                            final int[] cidHolder = {-1};
                            List<String> lockKeys = linkedMode
                                    ? List.of("student-email:" + in.email(), "course-code:" + in.code())
                                    : List.of("student-email:" + in.email());
                            TransactionResult res = db.transact("Manual Concurrent Worker " + in.id(),
                                    lockKeys,
                                    "MANUAL WORKER-" + in.id() + " INSERT " + in.name(), state -> {
                                        int sid = state.nextStudentId();
                                        sidHolder[0] = sid;
                                        state.students().put(sid, new Student(sid, in.name(), in.email()));
                                        if (linkedMode) {
                                            int cid = state.nextCourseId();
                                            int eid = state.nextEnrollmentId();
                                            cidHolder[0] = cid;
                                            state.courses().put(cid, new Course(cid, in.code(), in.title(), 4));
                                            state.enrollments().put(eid, new Enrollment(eid, sid, cid, "2026-MANUAL", "A"));
                                        }
                                    });
                            String detail = linkedMode
                                    ? "Student #" + sidHolder[0] + " + Course #" + cidHolder[0] + " (" + in.code() + ") + Enrollment"
                                    : "Student #" + sidHolder[0] + " (" + in.name() + ", " + in.email() + ")";
                            Platform.runLater(() -> manualCards.get(idx).setStatus("COMMITTED #" + res.sequence(), "badge-emerald"));
                            return new ManualRunRow("Worker " + in.id(), tName, "COMMITTED",
                                    "#" + res.sequence(), res.lockWaitMillis() + " ms", res.elapsedMillis() + " ms", detail);
                        } catch (Exception ex) {
                            Platform.runLater(() -> manualCards.get(idx).setStatus("ROLLED BACK", "badge-rose"));
                            return new ManualRunRow("Worker " + in.id(), tName, "ROLLED BACK",
                                    "-", "-", "-", ex.getMessage());
                        }
                    }));
                }
                ready.await(5, TimeUnit.SECONDS);
                go.countDown();
                List<ManualRunRow> results = new ArrayList<>();
                for (Future<ManualRunRow> f : futures) results.add(f.get());
                long committed = results.stream().filter(r -> "COMMITTED".equals(r.outcome())).count();
                Platform.runLater(() -> {
                    manualRunRows.setAll(results);
                    for (ManualRunRow r : results) {
                        if ("COMMITTED".equals(r.outcome())) {
                            concurrencyLog.commit(r.worker() + ": " + r.detail() + " (WAL=" + r.walSeq() + ", wait=" + r.lockWait() + ")");
                        } else {
                            concurrencyLog.error(r.worker() + " ROLLED BACK: " + r.detail());
                        }
                    }
                    onStatus.accept("Manual worker barrier finished: " + committed + " / " + count + " committed.");
                    fireManualBtn.setDisable(false);
                    onDataChanged.run();
                });
            } catch (Exception ex) {
                Platform.runLater(() -> {
                    concurrencyLog.error("Manual worker error: " + ex.getMessage());
                    fireManualBtn.setDisable(false);
                });
            } finally {
                pool.shutdownNow();
            }
        }, "KernelDB-Manual-Barrier");
        launcher.setDaemon(true);
        launcher.start();
    }

    public void refresh() {
        kpiCommits.setText(String.valueOf(db.commitCount()));
        kpiRollbacks.setText(String.valueOf(db.rollbackCount()));
        kpiLockAcq.setText(String.valueOf(db.lockAcquisitionCount()));
        kpiRetries.setText(String.valueOf(db.conflictRetryCount()));
        kpiMaxWait.setText(db.maxSingleLockWaitMillis() + " ms");
    }

    private void runConcurrentDbWorkers() {
        int workers = workerSpinner.getValue();
        int opsPerWorker = opsSpinner.getValue();
        runWorkersBtn.setDisable(true);
        workerLanesBox.getChildren().clear();

        List<ProgressBar> bars = new ArrayList<>();
        List<Label> statusLabels = new ArrayList<>();
        List<Label> pctLabels = new ArrayList<>();
        for (int w = 1; w <= workers; w++) {
            ProgressBar bar = new ProgressBar(0);
            bar.getStyleClass().add(WORKER_PROGRESS[(w - 1) % WORKER_PROGRESS.length]);
            bar.setMaxWidth(Double.MAX_VALUE);
            HBox.setHgrow(bar, Priority.ALWAYS);

            Label wLbl = UiTheme.badge("WORKER " + w, WORKER_BADGES[(w - 1) % WORKER_BADGES.length]);
            wLbl.setMinWidth(78);
            Label pct = new Label("0%");
            pct.setMinWidth(42);
            pct.setAlignment(Pos.CENTER_RIGHT);
            pct.setStyle("-fx-font-family: 'Cascadia Mono', 'Consolas', monospace; -fx-text-fill: #94a3b8; -fx-font-size: 10.8px; -fx-font-weight: bold;");
            Label stLbl = new Label("0 / " + opsPerWorker);
            stLbl.setMinWidth(78);
            stLbl.setStyle("-fx-font-family: 'Cascadia Mono', 'Consolas', monospace; -fx-text-fill: #dce6f5; -fx-font-weight: bold; -fx-font-size: 11px;");

            HBox lane = new HBox(10, wLbl, bar, pct, stLbl);
            lane.setAlignment(Pos.CENTER_LEFT);
            workerLanesBox.getChildren().add(lane);
            bars.add(bar);
            pctLabels.add(pct);
            statusLabels.add(stLbl);
        }

        String runTag = String.valueOf(System.currentTimeMillis() % 100000);
        concurrencyLog.info("Launching " + workers + " automated workers × " + opsPerWorker + " linked 3-table transactions...");

        Thread runner = new Thread(() -> {
            ExecutorService pool = Executors.newFixedThreadPool(workers);
            CountDownLatch ready = new CountDownLatch(workers);
            CountDownLatch go = new CountDownLatch(1);
            AtomicInteger ok = new AtomicInteger();
            AtomicInteger fail = new AtomicInteger();
            long started = System.nanoTime();
            List<Future<?>> futures = new ArrayList<>();
            try {
                for (int w = 1; w <= workers; w++) {
                    final int wid = w;
                    final int idx = w - 1;
                    futures.add(pool.submit(() -> {
                        ready.countDown();
                        go.await(5, TimeUnit.SECONDS);
                        for (int i = 1; i <= opsPerWorker; i++) {
                            final int item = i;
                            String email = "worker.gui." + runTag + ".w" + wid + "." + item + "@demo.kdb";
                            String code = "WG" + runTag + "-" + wid + "-" + item;
                            try {
                                db.transact("Concurrent Worker " + wid,
                                        List.of("student-email:" + email, "course-code:" + code),
                                        "WORKER-" + wid + " INSERT linked Student+Course+Enrollment", state -> {
                                            int sid = state.nextStudentId();
                                            int cid = state.nextCourseId();
                                            int eid = state.nextEnrollmentId();
                                            state.students().put(sid, new Student(sid, "Worker " + wid + " #" + item, email));
                                            state.courses().put(cid, new Course(cid, code, "Worker " + wid + " Course #" + item, 3));
                                            state.enrollments().put(eid, new Enrollment(eid, sid, cid, "2026-CONCUR", "A"));
                                        });
                                ok.incrementAndGet();
                            } catch (Exception ex) {
                                fail.incrementAndGet();
                            }
                            final double progress = (double) item / opsPerWorker;
                            Platform.runLater(() -> {
                                bars.get(idx).setProgress(progress);
                                pctLabels.get(idx).setText(Math.round(progress * 100) + "%");
                                statusLabels.get(idx).setText(item + " / " + opsPerWorker);
                            });
                        }
                        return null;
                    }));
                }
                ready.await(5, TimeUnit.SECONDS);
                go.countDown();
                for (Future<?> f : futures) f.get();
                long elapsedMs = (System.nanoTime() - started) / 1_000_000;
                Platform.runLater(() -> {
                    String summary = String.format("%d/%d linked 3-table commits succeeded (%d failed) in %d ms | Retries=%d | Max Wait=%d ms",
                            ok.get(), workers * opsPerWorker, fail.get(), elapsedMs,
                            db.conflictRetryCount(), db.maxSingleLockWaitMillis());
                    concurrencyLog.pass("STRESS RUN DONE: " + summary);
                    onStatus.accept("Stress test finished: " + ok.get() + " committed in " + elapsedMs + " ms.");
                    runWorkersBtn.setDisable(false);
                    onDataChanged.run();
                });
            } catch (Exception ex) {
                Platform.runLater(() -> {
                    concurrencyLog.error("Worker error: " + ex.getMessage());
                    runWorkersBtn.setDisable(false);
                });
            } finally {
                pool.shutdownNow();
            }
        }, "KernelDB-GUI-Workers");
        runner.setDaemon(true);
        runner.start();
    }

    private void cleanupWorkerRows() {
        try {
            final int[] removed = {0};
            db.transact("Cleanup Worker Demo Rows", List.of("cleanup:worker-gui"),
                    "DELETE all worker.gui.* and manual.w* demo records", state -> {
                        Set<Integer> sids = state.students().values().stream()
                                .filter(s -> s.email().startsWith("worker.gui.") || s.email().startsWith("manual.w") || s.email().startsWith("conflict."))
                                .map(Student::id).collect(Collectors.toSet());
                        Set<Integer> cids = state.courses().values().stream()
                                .filter(c -> c.code().startsWith("WG") || c.code().startsWith("MW"))
                                .map(Course::id).collect(Collectors.toSet());
                        state.enrollments().values().removeIf(e -> sids.contains(e.studentId()) || cids.contains(e.courseId()));
                        state.students().keySet().removeAll(sids);
                        state.courses().keySet().removeAll(cids);
                        removed[0] = sids.size();
                    });
            concurrencyLog.system("CLEANUP: Removed " + removed[0] + " concurrent worker demo student records and linked rows.");
            onStatus.accept("Cleaned up " + removed[0] + " demo worker records.");
            onDataChanged.run();
        } catch (Exception ex) {
            concurrencyLog.error("Cleanup error: " + ex.getMessage());
        }
    }

    private void runFairComparison() {
        int workers = workerSpinner.getValue();
        int ops = fairOpsSpinner.getValue();
        compareFairBtn.setDisable(true);
        concurrencyLog.info("Running Fair vs. Non-Fair benchmark (" + workers + " workers × " + ops + " ops)...");

        Thread t = new Thread(() -> {
            try {
                FairnessExperiment.Result fairRes = FairnessExperiment.run(true, workers, ops);
                FairnessExperiment.Result nonFairRes = FairnessExperiment.run(false, workers, ops);
                Platform.runLater(() -> {
                    populateFairnessVisuals(fairRes, nonFairRes);
                    onStatus.accept("Fairness benchmark complete (" + workers + " workers × " + ops + " ops).");
                    compareFairBtn.setDisable(false);
                });
            } catch (Exception ex) {
                Platform.runLater(() -> {
                    concurrencyLog.error("Fairness error: " + ex.getMessage());
                    compareFairBtn.setDisable(false);
                });
            }
        }, "KernelDB-Fairness-Compare");
        t.setDaemon(true);
        t.start();
    }

    private void runSingleFairness(boolean fair) {
        int workers = workerSpinner.getValue();
        int ops = fairOpsSpinner.getValue();
        compareFairBtn.setDisable(true);
        Thread t = new Thread(() -> {
            try {
                FairnessExperiment.Result res = FairnessExperiment.run(fair, workers, ops);
                Platform.runLater(() -> {
                    if (fair) populateFairnessVisuals(res, null);
                    else populateFairnessVisuals(null, res);
                    compareFairBtn.setDisable(false);
                });
            } catch (Exception ex) {
                Platform.runLater(() -> {
                    concurrencyLog.error("Fairness error: " + ex.getMessage());
                    compareFairBtn.setDisable(false);
                });
            }
        }, "KernelDB-Fairness-Single");
        t.setDaemon(true);
        t.start();
    }

    private void populateFairnessVisuals(FairnessExperiment.Result fairRes, FairnessExperiment.Result nonFairRes) {
        waitChart.getData().clear();
        waitRows.clear();

        if (fairRes != null) {
            XYChart.Series<String, Number> fairSeries = new XYChart.Series<>();
            fairSeries.setName("Fair Lock (FIFO)");
            for (FairnessExperiment.WorkerResult wr : fairRes.workerResults()) {
                fairSeries.getData().add(new XYChart.Data<>("W" + wr.workerId(), wr.maxWaitMillis()));
                waitRows.add(new WorkerWaitRow("Fair (FIFO)", wr.workerId(), wr.completedOperations(), wr.maxWaitMillis(), wr.totalWaitMillis()));
            }
            waitChart.getData().add(fairSeries);
            concurrencyLog.read(String.format("FAIR (FIFO): elapsed=%d ms | max single wait=%d ms across %d workers",
                    fairRes.elapsedMillis(), fairRes.maxObservedWaitMillis(), fairRes.workers()));
        }

        if (nonFairRes != null) {
            XYChart.Series<String, Number> nonFairSeries = new XYChart.Series<>();
            nonFairSeries.setName("Non-Fair (Barging)");
            for (FairnessExperiment.WorkerResult wr : nonFairRes.workerResults()) {
                nonFairSeries.getData().add(new XYChart.Data<>("W" + wr.workerId(), wr.maxWaitMillis()));
                waitRows.add(new WorkerWaitRow("Non-Fair", wr.workerId(), wr.completedOperations(), wr.maxWaitMillis(), wr.totalWaitMillis()));
            }
            waitChart.getData().add(nonFairSeries);
            concurrencyLog.warn(String.format("NON-FAIR (BARGING): elapsed=%d ms | max single wait=%d ms across %d workers",
                    nonFairRes.elapsedMillis(), nonFairRes.maxObservedWaitMillis(), nonFairRes.workers()));
        }
        UiTheme.installBarTooltips(waitChart, "ms");
    }
}
