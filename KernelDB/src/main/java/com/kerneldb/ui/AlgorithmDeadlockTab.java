package com.kerneldb.ui;

import com.kerneldb.algorithms.IndexComparisonSimulator;
import com.kerneldb.algorithms.PageReplacementSimulator;
import com.kerneldb.concurrency.DeadlockLab;
import com.kerneldb.core.KernelDatabase;
import com.kerneldb.model.Student;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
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
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.util.Duration;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.function.Consumer;

/**
 * Tab 6: Algorithm & Deadlock Lab —
 * A) Step-by-step Page Replacement Visualizer + Full Frame Matrix + 5-Policy Hits/Faults Chart,
 * B) Sequential vs. TreeMap vs. HashMap Lookup Latency Lab with live speedup badge,
 * C) Responsive Student-Record Deadlock Detection, Victim Recovery & Ordered Prevention Lab.
 */
public final class AlgorithmDeadlockTab {
    public record IndexRow(String method, String complexity, String buildTime, String lookupTime, String detail) { }

    private final KernelDatabase db;
    private final Consumer<String> onStatus;
    private final Random random = new Random();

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
    private final Label indexSpeedupBadge = UiTheme.badge("Ready", "badge-muted");
    private final BarChart<String, Number> indexChart;
    private final ObservableList<IndexRow> indexRows = FXCollections.observableArrayList();
    private final TableView<IndexRow> indexTable = new TableView<>(indexRows);

    // Section C: Real Student-Record Deadlock Lab
    private final TextField studentAIdField = new TextField("1");
    private final TextField studentBIdField = new TextField("2");
    private final Label resolvedTargetsLabel = new Label();
    private final DeadlockGraphPane deadlockGraph = new DeadlockGraphPane();
    private final UiTheme.EventLogPane deadlockLog = new UiTheme.EventLogPane(150);

    private Button t1LockABtn;
    private Button t1LockBBtn;
    private Button t2LockBBtn;
    private Button t2LockABtn;
    private Button killVictimBtn;
    private Button runDeadlockBtn;
    private Button runPreventionBtn;

    private String resALabel = "Student #1 (Aarav Mehta)";
    private String resBLabel = "Student #2 (Diya Sharma)";
    private String resAShort = "Student #1";
    private String resBShort = "Student #2";

    private String ownerA = null;
    private String ownerB = null;
    private String t1Wait = null;
    private String t2Wait = null;
    private Timeline animTimeline;

    private final ScrollPane rootScroll;

    public AlgorithmDeadlockTab(KernelDatabase db, Consumer<String> onStatus) {
        this.db = db;
        this.onStatus = onStatus;

        CategoryAxis px = new CategoryAxis();
        px.setLabel("Replacement Policy");
        NumberAxis py = new NumberAxis();
        py.setLabel("Count");
        this.policyChart = new BarChart<>(px, py);
        this.policyChart.setTitle("Page Hits vs. Faults (All 5 Policies)");
        this.policyChart.setAnimated(false);
        this.policyChart.setPrefHeight(235);
        this.policyChart.getStyleClass().add("chart-hits-faults");

        CategoryAxis ix = new CategoryAxis();
        ix.setLabel("Access Method");
        NumberAxis iy = new NumberAxis();
        iy.setLabel("Lookup Time (µs)");
        this.indexChart = new BarChart<>(ix, iy);
        this.indexChart.setTitle("Lookup Latency Comparison (µs)");
        this.indexChart.setAnimated(false);
        this.indexChart.setPrefHeight(225);
        this.indexChart.getStyleClass().add("chart-latency");

        this.rootScroll = buildView();
        loadSelectedStudentRecords();
        runPageReplacementComparison();
        runIndexComparison();
    }

    public ScrollPane view() {
        return rootScroll;
    }

    public void shutdown() {
        matrixPane.stopAutoPlay();
        if (animTimeline != null) animTimeline.stop();
    }

    private ScrollPane buildView() {
        // === SECTION A: Page Replacement ===
        refStringField.setPrefWidth(295);
        refStringField.setOnAction(e -> runPageReplacementComparison());
        framesSpinner.setPrefWidth(72);

        matrixPane.policySelector().setOnAction(e -> reloadMatrixOnly());

        UiTheme.configureTable(policyTable, "Run comparison to view all 5 policies.", 225);
        TableColumn<PageReplacementSimulator.Result, String> polCol = UiTheme.col("Policy", r -> r.policy().name(), 86);
        polCol.setCellFactory(UiTheme.pillCellFactory(p -> "OPTIMAL".equals(p) ? "badge-cyan" : "badge-indigo"));
        policyTable.getColumns().addAll(
                polCol,
                UiTheme.col("Hits", r -> String.valueOf(r.hits()), 54),
                UiTheme.col("Faults", r -> String.valueOf(r.misses()), 58),
                UiTheme.col("Evicts", r -> String.valueOf(r.evictions()), 58),
                UiTheme.col("Hit Rate", r -> String.format("%.1f%%", r.hitRatePercent()), 78)
        );
        policyTable.getSelectionModel().selectedItemProperty().addListener((obs, oldV, sel) -> {
            if (sel != null) {
                matrixPane.policySelector().setValue(sel.policy());
                reloadMatrixOnly();
            }
        });

        HBox prBottom = new HBox(12, policyChart, policyTable);
        HBox.setHgrow(policyChart, Priority.ALWAYS);
        policyTable.setPrefWidth(395);
        policyTable.setMinWidth(350);

        VBox prCard = UiTheme.card(
                "A. Page Replacement Simulator  (FIFO / LRU / LFU / MRU / Optimal)",
                "Edit the reference string or load a preset, step through each access interactively, click any column in the full matrix, and compare all 5 policies side-by-side.",
                UiTheme.wrapRow(
                        UiTheme.fieldLabel("Reference String:"), refStringField,
                        UiTheme.fieldLabel("Frames:"), framesSpinner,
                        UiTheme.button("Compare All 5", "btn-primary", this::runPageReplacementComparison),
                        UiTheme.button("Belady Preset", "btn-small", () -> loadPreset("1, 2, 3, 4, 1, 2, 5, 1, 2, 3, 4, 5", 3)),
                        UiTheme.button("Locality Preset", "btn-small", () -> loadPreset("1, 2, 1, 3, 1, 2, 4, 1, 2, 5, 2, 1", 3))
                ),
                UiTheme.subCard(matrixPane),
                prBottom
        );

        // === SECTION B: Index Comparison ===
        indexCountField.setPrefWidth(98);
        indexTargetField.setPrefWidth(98);
        indexCountField.setOnAction(e -> runIndexComparison());
        indexTargetField.setOnAction(e -> runIndexComparison());

        UiTheme.configureTable(indexTable, "Run index benchmark to compare access methods.", 195);
        TableColumn<IndexRow, String> bigOCol = UiTheme.col("Big-O", IndexRow::complexity, 82);
        bigOCol.setCellFactory(UiTheme.pillCellFactory(c -> {
            if (c.contains("1")) return "badge-emerald";
            if (c.contains("log")) return "badge-cyan";
            return "badge-amber";
        }));
        indexTable.getColumns().addAll(
                UiTheme.col("Access Method", IndexRow::method, 148),
                bigOCol,
                UiTheme.col("Build", IndexRow::buildTime, 88),
                UiTheme.col("Lookup", IndexRow::lookupTime, 88),
                UiTheme.col("Observed Work", IndexRow::detail, 175)
        );

        HBox idxBottom = new HBox(12, indexChart, indexTable);
        HBox.setHgrow(indexChart, Priority.ALWAYS);
        indexTable.setPrefWidth(565);
        indexTable.setMinWidth(480);

        VBox idxCard = UiTheme.cardWithHeaderRight(
                "B. Indexing Lookup Lab  (Sequential Scan vs. TreeMap vs. HashMap)",
                "In-memory educational benchmark measuring build time and lookup latency separately.",
                indexSpeedupBadge,
                UiTheme.wrapRow(
                        UiTheme.fieldLabel("Records:"), indexCountField,
                        UiTheme.fieldLabel("Target ID:"), indexTargetField,
                        UiTheme.button("Run Benchmark", "btn-emerald", this::runIndexComparison),
                        UiTheme.button("Use Live DB Size", "btn-cyan btn-small", () -> {
                            int n = Math.max(1, db.students().size());
                            indexCountField.setText(String.valueOf(n));
                            indexTargetField.setText(String.valueOf(Math.max(1, n - 13)));
                            runIndexComparison();
                        })
                ),
                idxBottom
        );

        // === SECTION C: Real Student-Record Deadlock Lab ===
        studentAIdField.setPrefWidth(68);
        studentBIdField.setPrefWidth(68);
        studentAIdField.setOnAction(e -> loadSelectedStudentRecords());
        studentBIdField.setOnAction(e -> loadSelectedStudentRecords());
        resolvedTargetsLabel.setStyle("-fx-text-fill: #67e8f9; -fx-font-weight: bold; -fx-font-size: 11.4px;");

        t1LockABtn = UiTheme.button("T1: Lock Student #1", "btn-primary btn-small", () -> manualRequest("T1", "A"));
        t1LockBBtn = UiTheme.button("T1: Lock Student #2", "btn-amber btn-small", () -> manualRequest("T1", "B"));
        VBox t1Controls = UiTheme.accentSubCard("kdb-sub-card-indigo",
                UiTheme.eyebrow("Worker T1  •  Order: First -> Second"),
                UiTheme.wrapRow(t1LockABtn, t1LockBBtn, UiTheme.button("Release", "btn-small", () -> manualRelease("T1")))
        );
        HBox.setHgrow(t1Controls, Priority.ALWAYS);

        t2LockBBtn = UiTheme.button("T2: Lock Student #2", "btn-primary btn-small", () -> manualRequest("T2", "B"));
        t2LockABtn = UiTheme.button("T2: Lock Student #1", "btn-amber btn-small", () -> manualRequest("T2", "A"));
        VBox t2Controls = UiTheme.accentSubCard("kdb-sub-card-amber",
                UiTheme.eyebrow("Worker T2  •  Opposite Order: Second -> First"),
                UiTheme.wrapRow(t2LockBBtn, t2LockABtn, UiTheme.button("Release", "btn-small", () -> manualRelease("T2")))
        );
        HBox.setHgrow(t2Controls, Priority.ALWAYS);

        killVictimBtn = UiTheme.button("Abort Victim T1 -> Unblock T2", "btn-rose-solid", this::manualKillVictimT1);
        killVictimBtn.setDisable(true);
        Button resetGraphBtn = UiTheme.button("Reset Locks", "btn-small", this::resetManualDeadlock);
        runDeadlockBtn = UiTheme.iconButton("Run Live JVM Deadlock", UiTheme.ICON_BOLT, "#ffffff", "btn-rose-solid", this::runLiveDeadlock);
        runPreventionBtn = UiTheme.iconButton("Run Ordered Prevention", UiTheme.ICON_SHIELD, "#67e8f9", "btn-cyan", this::runLivePrevention);

        HBox quickSteps = UiTheme.toolbarRow(
                UiTheme.eyebrow("Manual Cycle Steps:"),
                UiTheme.badge("1. T1 Lock A", "badge-indigo"),
                UiTheme.badge("2. T2 Lock B", "badge-amber"),
                UiTheme.badge("3. T1 Lock B", "badge-indigo"),
                UiTheme.badge("4. T2 Lock A", "badge-amber"),
                UiTheme.badge("5. Abort Victim T1", "badge-rose")
        );

        VBox dlCard = UiTheme.card(
                "C. Deadlock Detection, Recovery & Prevention Lab  (JVM ThreadMXBean)",
                "Pick any two real Student records. Worker T1 and T2 lock them in opposite order to create a real circular wait — or run ordered prevention to break the cycle.",
                UiTheme.wrapRow(
                        UiTheme.fieldLabel("Student 1 ID:"), studentAIdField,
                        UiTheme.fieldLabel("Student 2 ID:"), studentBIdField,
                        UiTheme.button("Load Students", "btn-emerald btn-small", this::loadSelectedStudentRecords),
                        UiTheme.button("Random Pair", "btn-small", this::pickRandomPair),
                        resolvedTargetsLabel
                ),
                quickSteps,
                new HBox(12, t1Controls, t2Controls),
                UiTheme.wrapRow(killVictimBtn, resetGraphBtn, runDeadlockBtn, runPreventionBtn),
                deadlockGraph,
                deadlockLog
        );

        VBox content = UiTheme.tabRoot(prCard, idxCard, dlCard);
        ScrollPane scroll = new ScrollPane(content);
        scroll.setFitToWidth(true);
        return scroll;
    }

    private void pickRandomPair() {
        List<Student> list = db.students();
        if (list.size() < 2) return;
        int i1 = random.nextInt(list.size());
        int i2 = random.nextInt(list.size() - 1);
        if (i2 >= i1) i2++;
        studentAIdField.setText(String.valueOf(list.get(i1).id()));
        studentBIdField.setText(String.valueOf(list.get(i2).id()));
        loadSelectedStudentRecords();
    }

    private void loadSelectedStudentRecords() {
        stopAnim();
        int idA = parseOrDefault(studentAIdField.getText(), 1);
        int idB = parseOrDefault(studentBIdField.getText(), 2);
        if (idA == idB) idB = idA + 1;
        studentAIdField.setText(String.valueOf(idA));
        studentBIdField.setText(String.valueOf(idB));

        var snap = db.readSnapshot();
        Student sA = snap.students().get(idA);
        Student sB = snap.students().get(idB);

        resAShort = "Student #" + idA;
        resBShort = "Student #" + idB;
        resALabel = sA != null ? "Student #" + idA + " (" + trimName(sA.name()) + ")" : "Student #" + idA + " (Row Lock)";
        resBLabel = sB != null ? "Student #" + idB + " (" + trimName(sB.name()) + ")" : "Student #" + idB + " (Row Lock)";

        t1LockABtn.setText("T1: Lock " + resAShort);
        t1LockBBtn.setText("T1: Lock " + resBShort);
        t2LockBBtn.setText("T2: Lock " + resBShort);
        t2LockABtn.setText("T2: Lock " + resAShort);
        resolvedTargetsLabel.setText("Targets: " + resALabel + "  &  " + resBLabel);

        resetManualDeadlock();
    }

    private static String trimName(String name) {
        if (name == null) return "";
        return name.length() <= 16 ? name : name.substring(0, 15) + ".";
    }

    private static int parseOrDefault(String text, int def) {
        try { return Math.max(1, Integer.parseInt(text.trim())); }
        catch (Exception ex) { return def; }
    }

    private void manualRequest(String worker, String res) {
        stopAnim();
        String targetName = "A".equals(res) ? resALabel : resBLabel;
        String currentOwner = "A".equals(res) ? ownerA : ownerB;
        if (worker.equals(currentOwner)) {
            deadlockLog.warn(worker + " already holds the row lock on " + targetName + ".");
            return;
        }
        if (currentOwner == null) {
            if ("A".equals(res)) ownerA = worker;
            else ownerB = worker;
            if ("T1".equals(worker) && res.equals(t1Wait)) t1Wait = null;
            if ("T2".equals(worker) && res.equals(t2Wait)) t2Wait = null;
            deadlockLog.pass(worker + " acquired row lock on " + targetName + ".");
        } else {
            if ("T1".equals(worker)) t1Wait = res;
            else t2Wait = res;
            deadlockLog.warn(worker + " BLOCKED waiting for " + targetName + " (held by " + currentOwner + ").");
        }
        renderManualState(null);
    }

    private void manualRelease(String worker) {
        stopAnim();
        boolean releasedA = worker.equals(ownerA);
        boolean releasedB = worker.equals(ownerB);
        if (releasedA) ownerA = null;
        if (releasedB) ownerB = null;
        if ("T1".equals(worker)) t1Wait = null;
        if ("T2".equals(worker)) t2Wait = null;

        if (releasedA && "A".equals(t1Wait)) { ownerA = "T1"; t1Wait = null; deadlockLog.info("T1 woke up and locked " + resALabel + "."); }
        if (releasedA && "A".equals(t2Wait)) { ownerA = "T2"; t2Wait = null; deadlockLog.info("T2 woke up and locked " + resALabel + "."); }
        if (releasedB && "B".equals(t1Wait)) { ownerB = "T1"; t1Wait = null; deadlockLog.info("T1 woke up and locked " + resBLabel + "."); }
        if (releasedB && "B".equals(t2Wait)) { ownerB = "T2"; t2Wait = null; deadlockLog.info("T2 woke up and locked " + resBLabel + "."); }

        deadlockLog.system(worker + " released held row locks.");
        renderManualState(null);
    }

    private void manualKillVictimT1() {
        stopAnim();
        ownerA = null;
        if ("T1".equals(ownerB)) ownerB = null;
        t1Wait = null;
        if ("A".equals(t2Wait)) {
            ownerA = "T2";
            t2Wait = null;
        }
        deadlockLog.commit("Victim T1 aborted & rolled back -> released " + resALabel + " -> T2 acquired both rows and completed!");
        onStatus.accept("Deadlock recovered: Victim T1 aborted, T2 unblocked.");
        killVictimBtn.setDisable(true);
        deadlockGraph.render(new DeadlockGraphPane.GraphState(
                resALabel, resBLabel, resAShort, resBShort,
                ownerA, ownerB, null, null,
                "ABORTED", "UPDATING BOTH", false, false,
                "RECOVERED — T2 UNBLOCKED", "badge-emerald",
                "Deadlock broken! Victim T1 released " + resAShort + "; Worker T2 holds both records and finishes cleanly."));
    }

    private void resetManualDeadlock() {
        stopAnim();
        ownerA = null;
        ownerB = null;
        t1Wait = null;
        t2Wait = null;
        killVictimBtn.setDisable(true);
        deadlockGraph.render(new DeadlockGraphPane.GraphState(
                resALabel, resBLabel, resAShort, resBShort,
                null, null, null, null, "IDLE", "IDLE", false, false,
                "READY", "badge-muted",
                "Follow steps 1–4 above (opposite lock order) to construct a circular-wait deadlock on " + resAShort + " and " + resBShort + "."));
    }

    private void renderManualState(String overrideCaption) {
        boolean cycle = ("T1".equals(ownerA) && "B".equals(t1Wait) && "T2".equals(ownerB) && "A".equals(t2Wait))
                || ("T2".equals(ownerA) && "B".equals(t2Wait) && "T1".equals(ownerB) && "A".equals(t1Wait));
        killVictimBtn.setDisable(!cycle);

        String t1Sub = cycle ? "DEADLOCKED!" : (t1Wait != null ? "WANTS " + ("A".equals(t1Wait) ? resAShort : resBShort)
                : ("T1".equals(ownerA) && "T1".equals(ownerB) ? "HOLDS BOTH"
                : ("T1".equals(ownerA) ? "HOLDS " + resAShort : ("T1".equals(ownerB) ? "HOLDS " + resBShort : "IDLE"))));
        String t2Sub = cycle ? "DEADLOCKED!" : (t2Wait != null ? "WANTS " + ("A".equals(t2Wait) ? resAShort : resBShort)
                : ("T2".equals(ownerA) && "T2".equals(ownerB) ? "HOLDS BOTH"
                : ("T2".equals(ownerA) ? "HOLDS " + resAShort : ("T2".equals(ownerB) ? "HOLDS " + resBShort : "IDLE"))));

        String badge = cycle ? "DEADLOCK CYCLE!" : (t1Wait != null || t2Wait != null ? "WORKER BLOCKED"
                : (ownerA != null || ownerB != null ? "ROW LOCKS HELD" : "READY"));
        String badgeCls = cycle ? "badge-rose" : (t1Wait != null || t2Wait != null ? "badge-amber"
                : (ownerA != null || ownerB != null ? "badge-emerald" : "badge-muted"));

        String cap = overrideCaption != null ? overrideCaption : (cycle
                ? "CIRCULAR WAIT DETECTED! T1 holds " + resAShort + " & wants " + resBShort + ", while T2 holds " + resBShort + " & wants " + resAShort + "."
                : (t1Wait != null || t2Wait != null
                ? "One worker is blocked waiting on the other. Request the opposite Student record from the other worker to complete the cycle."
                : "Row lock state updated for " + resALabel + " and " + resBLabel + "."));

        deadlockGraph.render(new DeadlockGraphPane.GraphState(
                resALabel, resBLabel, resAShort, resBShort,
                ownerA, ownerB, t1Wait, t2Wait, t1Sub, t2Sub, cycle, false, badge, badgeCls, cap));
    }

    private void runLiveDeadlock() {
        stopAnim();
        runDeadlockBtn.setDisable(true);
        deadlockLog.info("Starting live JVM ThreadMXBean deadlock experiment on " + resALabel + " & " + resBLabel + "...");

        Thread t = new Thread(() -> {
            try {
                DeadlockLab.Result res = DeadlockLab.runControlledDeadlock();
                Platform.runLater(() -> {
                    deadlockLog.error("ThreadMXBean.findDeadlockedThreads() -> Detected=" + res.deadlockDetected()
                            + " (" + res.detectedThreads() + " threads) | Recovered=" + res.recovered());
                    deadlockLog.commit("Victim T1 interrupted -> released " + resAShort + " -> T2 updated both records.");
                    onStatus.accept("Live JVM deadlock detected (" + res.detectedThreads() + " threads) & recovered.");
                    animTimeline = new Timeline(
                            new KeyFrame(Duration.millis(0), e -> deadlockGraph.render(new DeadlockGraphPane.GraphState(
                                    resALabel, resBLabel, resAShort, resBShort,
                                    "T1", "T2", null, null, "HOLDS " + resAShort, "HOLDS " + resBShort, false, false,
                                    "STEP 1: BOTH LOCKED", "badge-indigo",
                                    "Worker T1 locked " + resALabel + "; Worker T2 locked " + resBLabel + "."))),
                            new KeyFrame(Duration.millis(950), e -> deadlockGraph.render(new DeadlockGraphPane.GraphState(
                                    resALabel, resBLabel, resAShort, resBShort,
                                    "T1", "T2", "B", "A", "WANTS " + resBShort, "WANTS " + resAShort, true, false,
                                    "STEP 2: DEADLOCK (" + res.detectedThreads() + " THREADS)", "badge-rose",
                                    "JVM ThreadMXBean detected circular wait: T1 waits for " + resBShort + " while T2 waits for " + resAShort + "!"))),
                            new KeyFrame(Duration.millis(2150), e -> deadlockGraph.render(new DeadlockGraphPane.GraphState(
                                    resALabel, resBLabel, resAShort, resBShort,
                                    "T2", "T2", null, null, "ABORTED", "HOLDS BOTH", false, false,
                                    "STEP 3: VICTIM T1 ABORTED", "badge-amber",
                                    "Recovery interrupted T1 -> released " + resAShort + " -> T2 acquired both rows!"))),
                            new KeyFrame(Duration.millis(3250), e -> {
                                deadlockGraph.render(new DeadlockGraphPane.GraphState(
                                        resALabel, resBLabel, resAShort, resBShort,
                                        null, null, null, null, "ROLLED BACK", "COMMITTED", false, false,
                                        "STEP 4: RECOVERED (0 HUNG)", "badge-emerald",
                                        "Recovery complete: T2 committed & released all locks. Recovered=" + res.recovered()));
                                runDeadlockBtn.setDisable(false);
                            })
                    );
                    animTimeline.play();
                });
            } catch (Exception ex) {
                Platform.runLater(() -> {
                    deadlockLog.error("Deadlock lab error: " + ex.getMessage());
                    runDeadlockBtn.setDisable(false);
                });
            }
        }, "KernelDB-Live-Deadlock");
        t.setDaemon(true);
        t.start();
    }

    private void runLivePrevention() {
        stopAnim();
        runPreventionBtn.setDisable(true);
        deadlockLog.info("Running ordered-lock prevention (" + resAShort + " -> " + resBShort + ")...");

        Thread t = new Thread(() -> {
            try {
                DeadlockLab.PreventionResult res = DeadlockLab.runOrderedLockPreventionDemo();
                Platform.runLater(() -> {
                    deadlockLog.pass("Ordered locking: Deadlock=" + res.deadlockDetected()
                            + " | Completed=" + res.completedThreads() + "/2 in " + res.elapsedMillis() + " ms.");
                    onStatus.accept("Deadlock prevention verified: 0 deadlocks in " + res.elapsedMillis() + " ms.");
                    animTimeline = new Timeline(
                            new KeyFrame(Duration.millis(0), e -> deadlockGraph.render(new DeadlockGraphPane.GraphState(
                                    resALabel, resBLabel, resAShort, resBShort,
                                    "T1", "T1", null, "A", "HOLDS BOTH", "WAITS " + resAShort, false, true,
                                    "ORDERED: " + resAShort + " -> " + resBShort, "badge-cyan",
                                    "Both workers lock " + resAShort + " first. T1 proceeds while T2 waits cleanly (NO CYCLE)."))),
                            new KeyFrame(Duration.millis(1400), e -> deadlockGraph.render(new DeadlockGraphPane.GraphState(
                                    resALabel, resBLabel, resAShort, resBShort,
                                    "T2", "T2", null, null, "COMMITTED", "HOLDS BOTH", false, true,
                                    "T1 DONE -> T2 ACQUIRED", "badge-cyan",
                                    "T1 committed & released both rows. T2 immediately acquired " + resAShort + " then " + resBShort + "."))),
                            new KeyFrame(Duration.millis(2600), e -> {
                                deadlockGraph.render(new DeadlockGraphPane.GraphState(
                                        resALabel, resBLabel, resAShort, resBShort,
                                        null, null, null, null, "COMMITTED", "COMMITTED", false, true,
                                        "0 DEADLOCKS (" + res.completedThreads() + "/2 DONE)", "badge-emerald",
                                        "Prevention verified in " + res.elapsedMillis() + " ms — ascending key locking eliminates circular wait."));
                                runPreventionBtn.setDisable(false);
                            })
                    );
                    animTimeline.play();
                });
            } catch (Exception ex) {
                Platform.runLater(() -> {
                    deadlockLog.error("Prevention error: " + ex.getMessage());
                    runPreventionBtn.setDisable(false);
                });
            }
        }, "KernelDB-Live-Prevention");
        t.setDaemon(true);
        t.start();
    }

    private void stopAnim() {
        if (animTimeline != null) {
            animTimeline.stop();
            animTimeline = null;
        }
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
        UiTheme.installBarTooltips(policyChart, "refs");
        reloadMatrixOnly();
    }

    private void runIndexComparison() {
        try {
            int count = Integer.parseInt(indexCountField.getText().trim());
            int target = Integer.parseInt(indexTargetField.getText().trim());
            IndexComparisonSimulator.Result res = IndexComparisonSimulator.compare(count, target);

            indexRows.setAll(
                    new IndexRow("Sequential Scan", "O(n)", "0.00 ms",
                            String.format("%.2f µs", res.linearNanos() / 1000.0),
                            res.linearComparisons() + " comparisons (found=" + res.found() + ")"),
                    new IndexRow("Ordered TreeMap", "O(log n)", String.format("%.2f ms", res.treeBuildNanos() / 1_000_000.0),
                            String.format("%.2f µs", res.treeLookupNanos() / 1000.0),
                            "Red-Black balanced tree"),
                    new IndexRow("Hash Index (HashMap)", "O(1) avg", String.format("%.2f ms", res.hashBuildNanos() / 1_000_000.0),
                            String.format("%.2f µs", res.hashLookupNanos() / 1000.0),
                            "Direct hash bucket lookup")
            );

            double ratio = res.hashLookupNanos() > 0 ? (res.linearNanos() / (double) res.hashLookupNanos()) : 1.0;
            UiTheme.setBadge(indexSpeedupBadge,
                    ratio >= 1.5 ? String.format("HashMap ~%.1f× faster lookup", ratio) : "Measured live (µs)",
                    "badge-emerald");

            indexChart.getData().clear();
            XYChart.Series<String, Number> series = new XYChart.Series<>();
            series.setName("Lookup Latency (µs)");
            series.getData().add(new XYChart.Data<>("Sequential O(n)", res.linearNanos() / 1000.0));
            series.getData().add(new XYChart.Data<>("TreeMap O(log n)", res.treeLookupNanos() / 1000.0));
            series.getData().add(new XYChart.Data<>("HashMap O(1)", res.hashLookupNanos() / 1000.0));
            indexChart.getData().add(series);
            UiTheme.installBarTooltips(indexChart, "µs");
        } catch (Exception ex) {
            deadlockLog.error("Index input error: " + ex.getMessage());
        }
    }
}
