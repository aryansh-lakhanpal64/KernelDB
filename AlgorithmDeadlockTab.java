package com.kerneldb.ui;

import com.kerneldb.algorithms.IndexComparisonSimulator;
import com.kerneldb.algorithms.PageReplacementSimulator;
import com.kerneldb.concurrency.DeadlockLab;
import com.kerneldb.core.KernelDatabase;
import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.scene.chart.BarChart;
import javafx.scene.chart.CategoryAxis;
import javafx.scene.chart.NumberAxis;
import javafx.scene.chart.XYChart;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Spinner;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

import java.util.ArrayList;
import java.util.List;

/**
 * Tab 6: Algorithm & Deadlock Lab — Interactive Step-by-Step Page Replacement Matrix + 5-Policy BarChart,
 * Visual Index Lookup Comparison (Sequential vs TreeMap vs HashMap), and Interactive Deadlock Wait-For Graph
 * with live JVM ThreadMXBean Detection/Recovery AND Ordered-Lock Prevention.
 */
public final class AlgorithmDeadlockTab {
    public record IndexRow(String method, String complexity, String buildTime, String lookupTime, String detail) { }

    private final KernelDatabase db;

    // Section A: Page Replacement
    private final TextField refStringField = new TextField("1, 2, 3, 4, 1, 2, 5, 1, 2, 3, 4, 5");
    private final Spinner<Integer> framesSpinner = new Spinner<>(2, 8, 3);
    private final PageReplacementMatrixPane matrixPane = new PageReplacementMatrixPane();
    private final BarChart<String, Number> policyChart;
    private final ObservableList<PageReplacementSimulator.Result> policyRows = FXCollections.observableArrayList();
    private final TableView<PageReplacementSimulator.Result> policyTable = new TableView<>(policyRows);

    // Section B: Index Comparison
    private final TextField indexCountField = new TextField("50000");
    private final TextField indexTargetField = new TextField("48750");
    private final BarChart<String, Number> indexChart;
    private final ObservableList<IndexRow> indexRows = FXCollections.observableArrayList();
    private final TableView<IndexRow> indexTable = new TableView<>(indexRows);

    // Section C: Deadlock Lab
    private final DeadlockGraphPane deadlockGraph = new DeadlockGraphPane();
    private final TextArea deadlockLog = UiTheme.monospaceLog(6);
    private Button runDeadlockBtn;
    private Button runPreventionBtn;
    private int manualDeadlockStep = 0;

    private final ScrollPane rootScroll;

    public AlgorithmDeadlockTab(KernelDatabase db) {
        this.db = db;

        CategoryAxis px = new CategoryAxis();
        px.setLabel("Replacement Policy");
        NumberAxis py = new NumberAxis();
        py.setLabel("Count");
        this.policyChart = new BarChart<>(px, py);
        this.policyChart.setTitle("Hits vs. Page Faults Across All 5 Policies");
        this.policyChart.setAnimated(false);
        this.policyChart.setPrefHeight(225);

        CategoryAxis ix = new CategoryAxis();
        ix.setLabel("Access Method");
        NumberAxis iy = new NumberAxis();
        iy.setLabel("Lookup Time (microseconds)");
        this.indexChart = new BarChart<>(ix, iy);
        this.indexChart.setTitle("Lookup Latency: Sequential Scan vs. Tree Index vs. Hash Index");
        this.indexChart.setAnimated(false);
        this.indexChart.setPrefHeight(215);

        this.rootScroll = buildView();
        runPageReplacementComparison();
        runIndexComparison();
    }

    public ScrollPane view() {
        return rootScroll;
    }

    public void shutdown() {
        matrixPane.stopAutoPlay();
    }

    private ScrollPane buildView() {
        // === SECTION A: Interactive Page Replacement Lab ===
        refStringField.setPrefWidth(310);
        framesSpinner.setPrefWidth(72);

        matrixPane.policySelector().setOnAction(e -> reloadMatrixOnly());

        UiTheme.configureTable(policyTable, "Run comparison to see all 5 policies.", 200);
        policyTable.getColumns().addAll(
                UiTheme.col("Policy", r -> r.policy().name(), 85),
                UiTheme.col("Hits", r -> String.valueOf(r.hits()), 60),
                UiTheme.col("Faults", r -> String.valueOf(r.misses()), 65),
                UiTheme.col("Evictions", r -> String.valueOf(r.evictions()), 75),
                UiTheme.col("Hit Rate", r -> String.format("%.1f%%", r.hitRatePercent()), 85)
        );
        policyTable.getSelectionModel().selectedItemProperty().addListener((obs, oldV, sel) -> {
            if (sel != null) {
                matrixPane.policySelector().setValue(sel.policy());
                reloadMatrixOnly();
            }
        });

        HBox prBottom = new HBox(12, policyChart, policyTable);
        HBox.setHgrow(policyChart, Priority.ALWAYS);
        policyTable.setPrefWidth(400);

        VBox prCard = UiTheme.card(
                "A. Interactive Page Replacement Simulator (Manual Step-by-Step + 5-Policy Comparison)",
                "Edit the reference string or pick a preset, then step manually frame-by-frame using Prev/Next/Auto-Play to show hits, faults, and victims live.",
                UiTheme.toolbarRow(
                        new Label("Reference String:"), refStringField,
                        new Label("Frames:"), framesSpinner,
                        UiTheme.button("Run & Compare All 5", "btn-primary", this::runPageReplacementComparison),
                        UiTheme.button("Belady Preset", "", () -> loadPreset("1, 2, 3, 4, 1, 2, 5, 1, 2, 3, 4, 5", 3)),
                        UiTheme.button("Locality Preset", "", () -> loadPreset("1, 2, 1, 3, 1, 2, 4, 1, 2, 5, 2, 1", 3))
                ),
                UiTheme.subCard(matrixPane),
                prBottom
        );

        // === SECTION B: Index Comparison Lab ===
        indexCountField.setPrefWidth(100);
        indexTargetField.setPrefWidth(100);

        UiTheme.configureTable(indexTable, "Run index benchmark to compare access methods.", 175);
        indexTable.getColumns().addAll(
                UiTheme.col("Access Method", IndexRow::method, 145),
                UiTheme.col("Big-O", IndexRow::complexity, 75),
                UiTheme.col("Build Time", IndexRow::buildTime, 95),
                UiTheme.col("Lookup Time", IndexRow::lookupTime, 95),
                UiTheme.col("Observed Work", IndexRow::detail, 175)
        );

        HBox idxBottom = new HBox(12, indexChart, indexTable);
        HBox.setHgrow(indexChart, Priority.ALWAYS);
        indexTable.setPrefWidth(560);

        VBox idxCard = UiTheme.card(
                "B. Indexing Lookup Lab (Sequential Scan vs. Ordered TreeMap vs. HashMap)",
                "Demonstrates why DBMS indexes dramatically cut lookup time compared to O(n) table scans.",
                UiTheme.toolbarRow(
                        new Label("Records:"), indexCountField,
                        new Label("Target ID:"), indexTargetField,
                        UiTheme.button("Run Index Benchmark", "btn-emerald", this::runIndexComparison),
                        UiTheme.button("Use Live DB Size", "btn-cyan", () -> {
                            int n = Math.max(1, db.students().size());
                            indexCountField.setText(String.valueOf(n));
                            indexTargetField.setText(String.valueOf(Math.max(1, n - 13)));
                            runIndexComparison();
                        })
                ),
                idxBottom
        );

        // === SECTION C: Interactive Deadlock Visualizer & Live JVM Runner ===
        Button stepDeadlockBtn = UiTheme.button("Manual Step Forward ->", "btn-amber", this::stepDeadlockManually);
        Button resetGraphBtn = UiTheme.button("Reset Graph", "", this::resetDeadlockGraph);
        runDeadlockBtn = UiTheme.button("Run Live JVM Deadlock Detection & Recovery", "btn-rose", this::runLiveDeadlock);
        runPreventionBtn = UiTheme.button("Run Live Prevention (Global Order A -> B)", "btn-cyan", this::runLivePrevention);

        VBox dlCard = UiTheme.card(
                "C. Interactive Deadlock Detection, Recovery & Prevention Lab (JVM ThreadMXBean)",
                "Walk your professor step-by-step through circular wait on the Resource Allocation Graph, then execute real JVM threads to prove live detection + victim recovery AND ordered-lock prevention.",
                UiTheme.toolbarRow(stepDeadlockBtn, resetGraphBtn, runDeadlockBtn, runPreventionBtn),
                deadlockGraph,
                deadlockLog
        );

        VBox content = UiTheme.tabRoot(prCard, idxCard, dlCard);
        ScrollPane scroll = new ScrollPane(content);
        scroll.setFitToWidth(true);
        return scroll;
    }

    private void loadPreset(String refs, int frames) {
        refStringField.setText(refs);
        framesSpinner.getValueFactory().setValue(frames);
        runPageReplacementComparison();
    }

    private List<Integer> parseRefs() {
        String raw = refStringField.getText();
        List<Integer> out = new ArrayList<>();
        if (raw == null || raw.isBlank()) return List.of(1, 2, 3, 4, 1, 2, 5, 1, 2, 3, 4, 5);
        for (String token : raw.split("[,\\s]+")) {
            if (token.isBlank()) continue;
            try { out.add(Integer.parseInt(token.trim())); }
            catch (NumberFormatException ignored) { }
        }
        return out.isEmpty() ? List.of(1, 2, 3, 4, 1, 2, 5, 1, 2, 3, 4, 5) : out;
    }

    private void reloadMatrixOnly() {
        PageReplacementSimulator.Policy p = matrixPane.policySelector().getValue();
        if (p == null) p = PageReplacementSimulator.Policy.LRU;
        matrixPane.load(parseRefs(), framesSpinner.getValue(), p);
    }

    private void runPageReplacementComparison() {
        List<Integer> refs = parseRefs();
        int cap = framesSpinner.getValue();
        List<PageReplacementSimulator.Result> results = PageReplacementSimulator.compare(refs, cap);
        policyRows.setAll(results);

        policyChart.getData().clear();
        XYChart.Series<String, Number> hitsSeries = new XYChart.Series<>();
        hitsSeries.setName("Page Hits");
        XYChart.Series<String, Number> faultsSeries = new XYChart.Series<>();
        faultsSeries.setName("Page Faults");
        for (PageReplacementSimulator.Result r : results) {
            hitsSeries.getData().add(new XYChart.Data<>(r.policy().name(), r.hits()));
            faultsSeries.getData().add(new XYChart.Data<>(r.policy().name(), r.misses()));
        }
        policyChart.getData().addAll(hitsSeries, faultsSeries);
        reloadMatrixOnly();
    }

    private void runIndexComparison() {
        try {
            int count = Integer.parseInt(indexCountField.getText().trim());
            int target = Integer.parseInt(indexTargetField.getText().trim());
            IndexComparisonSimulator.Result res = IndexComparisonSimulator.compare(count, target);

            indexRows.setAll(
                    new IndexRow("Sequential Scan", "O(n)", "0.00 ms",
                            String.format("%.2f us", res.linearNanos() / 1000.0),
                            res.linearComparisons() + " comparisons (found=" + res.found() + ")"),
                    new IndexRow("Ordered TreeMap", "O(log n)", String.format("%.2f ms", res.treeBuildNanos() / 1_000_000.0),
                            String.format("%.2f us", res.treeLookupNanos() / 1000.0),
                            "Red-Black balanced tree (found=" + res.found() + ")"),
                    new IndexRow("Hash Index (HashMap)", "O(1) avg", String.format("%.2f ms", res.hashBuildNanos() / 1_000_000.0),
                            String.format("%.2f us", res.hashLookupNanos() / 1000.0),
                            "Direct hash bucket lookup (found=" + res.found() + ")")
            );

            indexChart.getData().clear();
            XYChart.Series<String, Number> series = new XYChart.Series<>();
            series.setName("Lookup Latency (us)");
            series.getData().add(new XYChart.Data<>("Sequential Scan", res.linearNanos() / 1000.0));
            series.getData().add(new XYChart.Data<>("TreeMap O(log n)", res.treeLookupNanos() / 1000.0));
            series.getData().add(new XYChart.Data<>("HashMap O(1)", res.hashLookupNanos() / 1000.0));
            indexChart.getData().add(series);
        } catch (Exception ex) {
            deadlockLog.appendText("INDEX INPUT ERROR: " + ex.getMessage() + "\n");
        }
    }

    private void stepDeadlockManually() {
        manualDeadlockStep = (manualDeadlockStep % 6) + 1;
        switch (manualDeadlockStep) {
            case 1 -> deadlockGraph.setStage(DeadlockGraphPane.Stage.T1_LOCKS_A,
                    "Step 1/6: Thread T1 acquires ReentrantLock on Resource A.");
            case 2 -> deadlockGraph.setStage(DeadlockGraphPane.Stage.T2_LOCKS_B,
                    "Step 2/6: Thread T2 acquires ReentrantLock on Resource B.");
            case 3 -> deadlockGraph.setStage(DeadlockGraphPane.Stage.CIRCULAR_WAIT,
                    "Step 3/6: T1 requests Resource B (held by T2) while T2 requests Resource A (held by T1) -> Circular Wait!");
            case 4 -> deadlockGraph.setStage(DeadlockGraphPane.Stage.DETECTED_CYCLE,
                    "Step 4/6: JVM ThreadMXBean.findDeadlockedThreads() detects the 2-thread cycle (T1 <-> T2).");
            case 5 -> deadlockGraph.setStage(DeadlockGraphPane.Stage.VICTIM_INTERRUPTED,
                    "Step 5/6: Recovery selects T1 as victim, interrupts T1 -> T1's finally block releases Resource A -> T2 acquires A.");
            case 6 -> deadlockGraph.setStage(DeadlockGraphPane.Stage.RECOVERED,
                    "Step 6/6: T2 completes and releases both locks. Zero hung threads remain!");
        }
    }

    private void resetDeadlockGraph() {
        manualDeadlockStep = 0;
        deadlockGraph.setStage(DeadlockGraphPane.Stage.IDLE,
                "Graph reset. Click 'Manual Step Forward ->' or run the live JVM Deadlock/Prevention demos.");
    }

    private void runLiveDeadlock() {
        runDeadlockBtn.setDisable(true);
        deadlockGraph.setStage(DeadlockGraphPane.Stage.CIRCULAR_WAIT,
                "Running live JVM threads KernelDB-Deadlock-T1 & T2...");
        Thread t = new Thread(() -> {
            try {
                DeadlockLab.Result res = DeadlockLab.runControlledDeadlock();
                Platform.runLater(() -> {
                    deadlockGraph.setStage(DeadlockGraphPane.Stage.DETECTED_CYCLE,
                            "LIVE JVM RESULT: Detected=" + res.deadlockDetected()
                                    + " (" + res.detectedThreads() + " threads) | Recovered=" + res.recovered());
                    deadlockLog.appendText("=== LIVE JVM DEADLOCK DETECTION & RECOVERY ===\n"
                            + "  Detected: " + res.deadlockDetected() + " (Threads in cycle: " + res.detectedThreads() + ")\n"
                            + "  Method: " + res.detectionMethod() + "\n"
                            + "  Recovery: " + res.recoveryAction() + "\n"
                            + "  Recovered cleanly: " + res.recovered() + "\n");
                    runDeadlockBtn.setDisable(false);
                });
            } catch (Exception ex) {
                Platform.runLater(() -> {
                    deadlockLog.appendText("DEADLOCK LAB ERROR: " + ex.getMessage() + "\n");
                    runDeadlockBtn.setDisable(false);
                });
            }
        }, "KernelDB-Live-Deadlock");
        t.setDaemon(true);
        t.start();
    }

    private void runLivePrevention() {
        runPreventionBtn.setDisable(true);
        Thread t = new Thread(() -> {
            try {
                DeadlockLab.PreventionResult res = DeadlockLab.runOrderedLockPreventionDemo();
                Platform.runLater(() -> {
                    deadlockGraph.setStage(DeadlockGraphPane.Stage.PREVENTION_ORDERED,
                            "LIVE PREVENTION PASS: Both threads acquired A -> B in global order | Deadlocks=" + res.deadlockDetected()
                                    + " | Completed=" + res.completedThreads() + "/2 in " + res.elapsedMillis() + " ms");
                    deadlockLog.appendText("=== LIVE DEADLOCK PREVENTION (GLOBAL LOCK ORDER) ===\n"
                            + "  Order: " + res.lockOrder() + "\n"
                            + "  Deadlock Detected: " + res.deadlockDetected() + " | Completed Threads: " + res.completedThreads() + "/2\n"
                            + "  Elapsed: " + res.elapsedMillis() + " ms | " + res.explanation() + "\n");
                    runPreventionBtn.setDisable(false);
                });
            } catch (Exception ex) {
                Platform.runLater(() -> {
                    deadlockLog.appendText("PREVENTION ERROR: " + ex.getMessage() + "\n");
                    runPreventionBtn.setDisable(false);
                });
            }
        }, "KernelDB-Live-Prevention");
        t.setDaemon(true);
        t.start();
    }
}
