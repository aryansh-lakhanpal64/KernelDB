package com.kerneldb.ui;

import com.kerneldb.concurrency.FairnessExperiment;
import com.kerneldb.core.KernelDatabase;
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
import javafx.scene.control.Label;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Spinner;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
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
import java.util.stream.Collectors;

/**
 * Tab 5: Concurrency & Starvation — Configurable multi-worker live DB transactions with embedded worker lanes,
 * plus side-by-side Fair vs. Non-Fair lock contention BarChart & per-worker wait breakdown.
 */
public final class ConcurrencyStarvationTab {
    public record WorkerWaitRow(String mode, int workerId, int ops, long maxWaitMs, long totalWaitMs) { }

    private final KernelDatabase db;
    private final Runnable onDataChanged;

    private final Label kpiCommits = new Label("0");
    private final Label kpiRollbacks = new Label("0");
    private final Label kpiLockAcq = new Label("0");
    private final Label kpiRetries = new Label("0");
    private final Label kpiMaxWait = new Label("0 ms");

    private final Spinner<Integer> workerSpinner = new Spinner<>(2, 8, 4);
    private final Spinner<Integer> opsSpinner = new Spinner<>(5, 40, 12);
    private final Spinner<Integer> fairOpsSpinner = new Spinner<>(20, 200, 60, 10);

    private final VBox workerLanesBox = new VBox(7);
    private final BarChart<String, Number> waitChart;
    private final ObservableList<WorkerWaitRow> waitRows = FXCollections.observableArrayList();
    private final TableView<WorkerWaitRow> waitTable = new TableView<>(waitRows);
    private final TextArea concurrencyLog = UiTheme.monospaceLog(7);

    private Button runWorkersBtn;
    private Button compareFairBtn;
    private final ScrollPane rootScroll;

    public ConcurrencyStarvationTab(KernelDatabase db, Runnable onDataChanged) {
        this.db = db;
        this.onDataChanged = onDataChanged;
        CategoryAxis xAxis = new CategoryAxis();
        xAxis.setLabel("Worker Thread");
        NumberAxis yAxis = new NumberAxis();
        yAxis.setLabel("Max Lock Wait (ms)");
        this.waitChart = new BarChart<>(xAxis, yAxis);
        this.waitChart.setTitle("Fair (FIFO) vs. Non-Fair (Barging) Max Lock Wait per Worker");
        this.waitChart.setAnimated(false);
        this.waitChart.setPrefHeight(250);
        this.rootScroll = buildView();
        refresh();
    }

    public ScrollPane view() {
        return rootScroll;
    }

    private ScrollPane buildView() {
        // 1. Live Engine Lock Telemetry KPIs
        HBox kpiRow = new HBox(10,
                UiTheme.kpiTile("Total Commits", kpiCommits, "#34d399"),
                UiTheme.kpiTile("Rollbacks", kpiRollbacks, "#fb7185"),
                UiTheme.kpiTile("Lock Acquisitions", kpiLockAcq, "#60a5fa"),
                UiTheme.kpiTile("Conflict Retries", kpiRetries, "#fbbf24"),
                UiTheme.kpiTile("Max Lock Wait", kpiMaxWait, "#a78bfa")
        );

        // 2. Concurrent Multi-Worker DB Transaction Runner
        workerSpinner.setPrefWidth(72);
        opsSpinner.setPrefWidth(72);
        runWorkersBtn = UiTheme.button("Run Concurrent Linked Transactions", "btn-primary", this::runConcurrentDbWorkers);
        Button cleanupBtn = UiTheme.button("Clean Up Worker Demo Rows", "btn-rose", this::cleanupWorkerRows);

        workerLanesBox.getChildren().add(new Label("Press 'Run Concurrent Linked Transactions' to launch live worker threads with real-time progress bars."));

        VBox dbWorkersCard = UiTheme.card(
                "Live Concurrent Multi-Table DB Transactions (Strict 2PL Sorted Locks)",
                "Spawns parallel worker threads, each committing linked Student + Course + Enrollment rows atomically through KernelDatabase.transact().",
                UiTheme.toolbarRow(
                        new Label("Workers:"), workerSpinner,
                        new Label("Tx / Worker:"), opsSpinner,
                        runWorkersBtn, cleanupBtn
                ),
                workerLanesBox
        );

        // 3. Fair vs. Non-Fair Starvation Experiment + Visual BarChart
        fairOpsSpinner.setPrefWidth(82);
        compareFairBtn = UiTheme.button("Compare Fair vs. Non-Fair Side-by-Side", "btn-emerald", this::runFairComparison);
        Button fairOnlyBtn = UiTheme.button("Run Fair Lock Only", "btn-cyan", () -> runSingleFairness(true));
        Button nonFairOnlyBtn = UiTheme.button("Run Non-Fair Lock Only", "btn-amber", () -> runSingleFairness(false));

        UiTheme.configureTable(waitTable, "Run a fairness benchmark to inspect per-worker lock wait metrics.", 220);
        waitTable.getColumns().addAll(
                UiTheme.col("Lock Mode", WorkerWaitRow::mode, 110),
                UiTheme.col("Worker", r -> "W" + r.workerId(), 70),
                UiTheme.col("Ops", r -> String.valueOf(r.ops()), 65),
                UiTheme.col("Max Wait", r -> r.maxWaitMs() + " ms", 90),
                UiTheme.col("Total Wait", r -> r.totalWaitMs() + " ms", 95)
        );

        HBox chartAndTable = new HBox(12, waitChart, waitTable);
        HBox.setHgrow(waitChart, Priority.ALWAYS);
        waitTable.setPrefWidth(440);

        VBox fairnessCard = UiTheme.card(
                "Starvation & Lock Fairness Benchmark (ReentrantLock fair=true vs. fair=false)",
                "Measures real thread wait times under lock contention so you can visually compare FIFO fairness against non-fair thread barging.",
                UiTheme.toolbarRow(
                        new Label("Contended Ops / Worker:"), fairOpsSpinner,
                        compareFairBtn, fairOnlyBtn, nonFairOnlyBtn
                ),
                chartAndTable
        );

        VBox logCard = UiTheme.card("Live Concurrency & Lock Contention Log", null, concurrencyLog);

        VBox content = UiTheme.tabRoot(kpiRow, dbWorkersCard, fairnessCard, logCard);
        ScrollPane scroll = new ScrollPane(content);
        scroll.setFitToWidth(true);
        return scroll;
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
        for (int w = 1; w <= workers; w++) {
            ProgressBar bar = new ProgressBar(0);
            bar.setPrefWidth(320);
            HBox.setHgrow(bar, Priority.ALWAYS);
            Label wLbl = UiTheme.badge("Worker " + w, "badge-indigo");
            Label stLbl = new Label("0 / " + opsPerWorker + " committed");
            stLbl.setPrefWidth(155);
            stLbl.setStyle("-fx-text-fill: #cbd5e1; -fx-font-weight: bold;");
            HBox lane = new HBox(10, wLbl, bar, stLbl);
            lane.setAlignment(Pos.CENTER_LEFT);
            workerLanesBox.getChildren().add(lane);
            bars.add(bar);
            statusLabels.add(stLbl);
        }

        String runTag = String.valueOf(System.currentTimeMillis() % 100000);
        concurrencyLog.appendText("=== LAUNCHING " + workers + " CONCURRENT WORKERS x " + opsPerWorker + " LINKED 3-TABLE TX ===\n");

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
                                statusLabels.get(idx).setText(item + " / " + opsPerWorker + " committed");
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
                    concurrencyLog.appendText(String.format(
                            "DONE: %d/%d atomic 3-table commits succeeded (%d failed) in %d ms | Retries=%d | Max Lock Wait=%d ms\n",
                            ok.get(), workers * opsPerWorker, fail.get(), elapsedMs,
                            db.conflictRetryCount(), db.maxSingleLockWaitMillis()));
                    runWorkersBtn.setDisable(false);
                    onDataChanged.run();
                });
            } catch (Exception ex) {
                Platform.runLater(() -> {
                    concurrencyLog.appendText("WORKER ERROR: " + ex.getMessage() + "\n");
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
                    "DELETE all worker.gui.* demo records", state -> {
                        Set<Integer> sids = state.students().values().stream()
                                .filter(s -> s.email().startsWith("worker.gui."))
                                .map(Student::id).collect(Collectors.toSet());
                        Set<Integer> cids = state.courses().values().stream()
                                .filter(c -> c.code().startsWith("WG"))
                                .map(Course::id).collect(Collectors.toSet());
                        state.enrollments().values().removeIf(e -> sids.contains(e.studentId()) || cids.contains(e.courseId()));
                        state.students().keySet().removeAll(sids);
                        state.courses().keySet().removeAll(cids);
                        removed[0] = sids.size();
                    });
            concurrencyLog.appendText("CLEANUP: Removed " + removed[0] + " concurrent worker student/course/enrollment sets.\n");
            onDataChanged.run();
        } catch (Exception ex) {
            concurrencyLog.appendText("CLEANUP ERROR: " + ex.getMessage() + "\n");
        }
    }

    private void runFairComparison() {
        int workers = workerSpinner.getValue();
        int ops = fairOpsSpinner.getValue();
        compareFairBtn.setDisable(true);
        concurrencyLog.appendText("Running Fair vs. Non-Fair lock contention benchmark (" + workers + " workers x " + ops + " ops)...\n");

        Thread t = new Thread(() -> {
            try {
                FairnessExperiment.Result fairRes = FairnessExperiment.run(true, workers, ops);
                FairnessExperiment.Result nonFairRes = FairnessExperiment.run(false, workers, ops);
                Platform.runLater(() -> {
                    populateFairnessVisuals(fairRes, nonFairRes);
                    compareFairBtn.setDisable(false);
                });
            } catch (Exception ex) {
                Platform.runLater(() -> {
                    concurrencyLog.appendText("FAIRNESS ERROR: " + ex.getMessage() + "\n");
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
                    concurrencyLog.appendText("FAIRNESS ERROR: " + ex.getMessage() + "\n");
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
            concurrencyLog.appendText(String.format("FAIR (FIFO): elapsed=%d ms | max single wait=%d ms across %d workers\n",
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
            concurrencyLog.appendText(String.format("NON-FAIR (BARGING): elapsed=%d ms | max single wait=%d ms across %d workers\n",
                    nonFairRes.elapsedMillis(), nonFairRes.maxObservedWaitMillis(), nonFairRes.workers()));
        }
    }
}
