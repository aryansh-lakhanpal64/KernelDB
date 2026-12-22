package com.kerneldb.ui;

import com.kerneldb.core.KernelDatabase;
import com.kerneldb.core.TransactionResult;
import com.kerneldb.model.Student;
import com.kerneldb.storage.PageBufferManager;
import com.kerneldb.storage.StorageManager;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.scene.chart.BarChart;
import javafx.scene.chart.CategoryAxis;
import javafx.scene.chart.LineChart;
import javafx.scene.chart.NumberAxis;
import javafx.scene.chart.XYChart;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.util.Duration;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * Tab 7: WAL Recovery & Metrics — Structured live WAL Inspector Table, interactive 2-step Crash & WAL Replay Proof,
 * WAL-backed CRUD actions, 3-Pass Page I/O Benchmark Chart, and Live JVM Metrics Chart.
 */
public final class WalRecoveryMetricsTab {
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm:ss");

    private final KernelDatabase db;
    private final Runnable onDataChanged;

    private final Label kpiWalSeq = new Label("0");
    private final Label kpiWalSize = new Label("0 KB");
    private final Label kpiStudentsTbl = new Label("0 KB");
    private final Label kpiHeap = new Label("0 MB");
    private final Label kpiThreads = new Label("0");

    private final ObservableList<StorageManager.WalEntry> walEntries = FXCollections.observableArrayList();
    private final TableView<StorageManager.WalEntry> walTable = new TableView<>(walEntries);
    private final TextArea recoveryLog = UiTheme.monospaceLog(6);

    private final BarChart<String, Number> ioPassChart;
    private final LineChart<String, Number> jvmChart;
    private final XYChart.Series<String, Number> heapSeries = new XYChart.Series<>();
    private final XYChart.Series<String, Number> threadSeries = new XYChart.Series<>();

    private Timeline metricsTimeline;
    private boolean monitoringActive = true;
    private int lastWalStudentId = -1;
    private Button toggleMonitorBtn;
    private final ScrollPane rootScroll;

    public WalRecoveryMetricsTab(KernelDatabase db, Runnable onDataChanged) {
        this.db = db;
        this.onDataChanged = onDataChanged;

        CategoryAxis bx = new CategoryAxis();
        bx.setLabel("Scan Pass");
        NumberAxis by = new NumberAxis();
        by.setLabel("Page Requests");
        this.ioPassChart = new BarChart<>(bx, by);
        this.ioPassChart.setTitle("3-Pass 4 KB Page Buffer Benchmark (Cold -> Warm -> Hot)");
        this.ioPassChart.setAnimated(false);
        this.ioPassChart.setPrefHeight(225);

        CategoryAxis lx = new CategoryAxis();
        lx.setLabel("Sample Time");
        NumberAxis ly = new NumberAxis();
        ly.setLabel("Heap MB / Threads");
        this.jvmChart = new LineChart<>(lx, ly);
        this.jvmChart.setTitle("Live JVM Heap Memory (MB) & Active Thread Count");
        this.jvmChart.setAnimated(false);
        this.jvmChart.setCreateSymbols(false);
        this.jvmChart.setPrefHeight(225);
        heapSeries.setName("JVM Heap Used (MB)");
        threadSeries.setName("Active Threads");
        this.jvmChart.getData().addAll(heapSeries, threadSeries);

        this.rootScroll = buildView();
        refresh();
        startMetricsMonitor();
    }

    public ScrollPane view() {
        return rootScroll;
    }

    public void shutdown() {
        if (metricsTimeline != null) {
            metricsTimeline.stop();
        }
    }

    private ScrollPane buildView() {
        // 1. KPI Strip
        HBox kpiRow = new HBox(10,
                UiTheme.kpiTile("WAL Sequence", kpiWalSeq, "#34d399"),
                UiTheme.kpiTile("kernel.wal Size", kpiWalSize, "#60a5fa"),
                UiTheme.kpiTile("students.tbl Size", kpiStudentsTbl, "#fbbf24"),
                UiTheme.kpiTile("JVM Heap Used", kpiHeap, "#38bdf8"),
                UiTheme.kpiTile("Live Threads", kpiThreads, "#a78bfa")
        );

        // 2. Interactive Crash Recovery Proof + Manual WAL CRUD
        VBox walControlCard = UiTheme.card(
                "Interactive Write-Ahead Log (WAL) & Live Crash Recovery Proof",
                "Step 1 clears derived .tbl files on disk while keeping durable kernel.wal intact. Step 2 replays kernel.wal to prove every committed row is restored with zero data loss.",
                UiTheme.toolbarRow(
                        UiTheme.button("WAL INSERT Student", "btn-primary", this::walInsertStudent),
                        UiTheme.button("WAL READ Audit", "btn-cyan", this::walReadAudit),
                        UiTheme.button("WAL UPDATE Student", "btn-amber", this::walUpdateStudent),
                        UiTheme.button("WAL DELETE Student", "btn-rose", this::walDeleteStudent)
                ),
                UiTheme.toolbarRow(
                        UiTheme.button("1. Simulate .tbl Crash (Keep WAL)", "btn-rose", this::simulateCrash),
                        UiTheme.button("2. Replay WAL & Recover Database", "btn-emerald", this::replayWal),
                        UiTheme.button("Refresh WAL Inspector", "", this::refresh)
                ),
                recoveryLog
        );

        // 3. Structured Live WAL Inspector Table
        UiTheme.configureTable(walTable, "No WAL entries recorded yet.", 230);
        TableColumn<StorageManager.WalEntry, String> lineCol = UiTheme.col("Line", e -> String.valueOf(e.lineNumber()), 60);
        TableColumn<StorageManager.WalEntry, String> typeCol = UiTheme.col("Record Type", StorageManager.WalEntry::type, 105);
        TableColumn<StorageManager.WalEntry, String> seqCol = UiTheme.col("Seq #", e -> e.sequence() < 0 ? "-" : String.valueOf(e.sequence()), 70);
        TableColumn<StorageManager.WalEntry, String> detailCol = UiTheme.col("Decoded WAL Operation / Snapshot Info", StorageManager.WalEntry::detail, 460);

        typeCol.setCellFactory(tc -> new TableCell<>() {
            @Override
            protected void updateItem(String item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setText(null);
                    setStyle("");
                } else {
                    setText(item);
                    String style = switch (item) {
                        case "COMMIT" -> "-fx-text-fill: #34d399; -fx-font-weight: bold;";
                        case "OP" -> "-fx-text-fill: #60a5fa; -fx-font-weight: bold;";
                        case "READ" -> "-fx-text-fill: #22d3ee; -fx-font-weight: bold;";
                        default -> "-fx-text-fill: #fbbf24; -fx-font-weight: bold;";
                    };
                    setStyle(style);
                }
            }
        });
        walTable.getColumns().addAll(lineCol, typeCol, seqCol, detailCol);

        VBox walTableCard = UiTheme.card(
                "Structured kernel.wal Inspector (Latest 50 Records — OP Before COMMIT Rule)",
                null,
                walTable
        );

        // 4. 3-Pass Page I/O Benchmark & Live JVM Telemetry Charts
        toggleMonitorBtn = UiTheme.button("Pause Live Monitor", "", this::toggleMonitor);
        VBox chartsCard = UiTheme.card(
                "Live 3-Pass Page I/O Benchmark & JVM Runtime Telemetry",
                "Run the 3-Pass benchmark to visualize Cold Misses vs. Warm/Hot Cache Hits on your real 4 KB page file.",
                UiTheme.toolbarRow(
                        UiTheme.button("Run 3-Pass Page I/O Benchmark", "btn-primary", this::runThreePassBenchmark),
                        toggleMonitorBtn,
                        UiTheme.button("Export Metrics Snapshot CSV", "btn-emerald", this::exportMetricsCsv)
                ),
                new HBox(12, ioPassChart, jvmChart)
        );
        HBox.setHgrow(ioPassChart, Priority.ALWAYS);
        HBox.setHgrow(jvmChart, Priority.ALWAYS);

        VBox content = UiTheme.tabRoot(kpiRow, walControlCard, walTableCard, chartsCard);
        ScrollPane scroll = new ScrollPane(content);
        scroll.setFitToWidth(true);
        return scroll;
    }

    public void refresh() {
        try {
            kpiWalSeq.setText("#" + db.currentSequence());
            Path root = Path.of(db.dataDirectory());
            Path walPath = root.resolve("kernel.wal");
            Path tblPath = root.resolve("students.tbl");
            kpiWalSize.setText(Files.exists(walPath) ? String.format("%.1f KB", Files.size(walPath) / 1024.0) : "0 KB");
            kpiStudentsTbl.setText(Files.exists(tblPath) ? String.format("%.1f KB", Files.size(tblPath) / 1024.0) : "0 KB");

            List<StorageManager.WalEntry> entries = db.structuredWalEntries(50);
            walEntries.setAll(entries);
            if (!entries.isEmpty()) {
                walTable.scrollTo(entries.size() - 1);
            }
        } catch (Exception ex) {
            recoveryLog.appendText("WAL REFRESH ERROR: " + ex.getMessage() + "\n");
        }
    }

    private void walInsertStudent() {
        long tag = System.currentTimeMillis() % 10000;
        String email = "wal.demo." + tag + "@demo.kdb";
        try {
            TransactionResult res = db.transact("WAL Demo Insert", List.of("student-email:" + email),
                    "INSERT Student(name='WAL Demo " + tag + "', email='" + email + "')", state -> {
                        lastWalStudentId = state.nextStudentId();
                        state.students().put(lastWalStudentId, new Student(lastWalStudentId, "WAL Demo " + tag, email));
                    });
            recoveryLog.appendText("WAL INSERT -> Seq #" + res.sequence() + " committed Student ID=" + lastWalStudentId + " (OP + COMMIT forced to kernel.wal).\n");
            onDataChanged.run();
        } catch (Exception ex) {
            recoveryLog.appendText("WAL INSERT ERROR: " + ex.getMessage() + "\n");
        }
    }

    private void walReadAudit() {
        int id = lastWalStudentId > 0 ? lastWalStudentId : 1;
        try {
            db.recordWalRead("READ Student(id=" + id + ") verified from live snapshot");
            recoveryLog.appendText("WAL READ AUDIT -> Appended informational READ entry for Student ID=" + id + " (does not advance commit sequence).\n");
            refresh();
        } catch (Exception ex) {
            recoveryLog.appendText("WAL READ ERROR: " + ex.getMessage() + "\n");
        }
    }

    private void walUpdateStudent() {
        if (lastWalStudentId < 0) {
            recoveryLog.appendText("Click 'WAL INSERT Student' first to create a target demo row for UPDATE.\n");
            return;
        }
        try {
            TransactionResult res = db.transact("WAL Demo Update", List.of("student:" + lastWalStudentId),
                    "UPDATE Student(id=" + lastWalStudentId + ", name='WAL Demo UPDATED')", state -> {
                        Student old = state.students().get(lastWalStudentId);
                        if (old == null) throw new IllegalStateException("Demo student #" + lastWalStudentId + " no longer exists.");
                        state.students().put(lastWalStudentId, new Student(old.id(), "WAL Demo UPDATED", old.email()));
                    });
            recoveryLog.appendText("WAL UPDATE -> Seq #" + res.sequence() + " updated Student ID=" + lastWalStudentId + ".\n");
            onDataChanged.run();
        } catch (Exception ex) {
            recoveryLog.appendText("WAL UPDATE ERROR: " + ex.getMessage() + "\n");
        }
    }

    private void walDeleteStudent() {
        if (lastWalStudentId < 0) {
            recoveryLog.appendText("Click 'WAL INSERT Student' first to create a target demo row for DELETE.\n");
            return;
        }
        int target = lastWalStudentId;
        try {
            TransactionResult res = db.transact("WAL Demo Delete", List.of("student:" + target),
                    "DELETE Student(id=" + target + ")", state -> state.students().remove(target));
            recoveryLog.appendText("WAL DELETE -> Seq #" + res.sequence() + " deleted Student ID=" + target + ".\n");
            lastWalStudentId = -1;
            onDataChanged.run();
        } catch (Exception ex) {
            recoveryLog.appendText("WAL DELETE ERROR: " + ex.getMessage() + "\n");
        }
    }

    private void simulateCrash() {
        try {
            String msg = db.simulateDerivedTableCrashForDemo();
            recoveryLog.appendText("=== CRASH SIMULATED === " + msg + "\n");
            refresh();
        } catch (Exception ex) {
            recoveryLog.appendText("CRASH SIM ERROR: " + ex.getMessage() + "\n");
        }
    }

    private void replayWal() {
        try {
            String msg = db.recoverFromWal();
            recoveryLog.appendText("=== WAL REPLAY COMPLETE === " + msg
                    + " | Restored: " + db.students().size() + " students, "
                    + db.courses().size() + " courses, "
                    + db.enrollments().size() + " enrollments.\n");
            onDataChanged.run();
        } catch (Exception ex) {
            recoveryLog.appendText("WAL REPLAY ERROR: " + ex.getMessage() + "\n");
        }
    }

    private void runThreePassBenchmark() {
        try {
            db.resetPageMetrics();
            int totalPages = db.pageMetrics().pagesOnDisk();
            int hotCount = Math.min(24, totalPages);

            // Pass 1: Cold load of 24 pages
            for (int p = 0; p < hotCount; p++) db.requestPage(p);
            PageBufferManager.Metrics p1 = db.pageMetrics();
            long pass1Hits = p1.hits(), pass1Misses = p1.misses();

            // Pass 2: Warm re-read of the same 24 pages (all fit in 32-frame buffer!)
            for (int p = 0; p < hotCount; p++) db.requestPage(p);
            PageBufferManager.Metrics p2 = db.pageMetrics();
            long pass2Hits = p2.hits() - pass1Hits, pass2Misses = p2.misses() - pass1Misses;

            // Pass 3: Hot repeated read
            for (int p = 0; p < hotCount; p++) db.requestPage(p);
            PageBufferManager.Metrics p3 = db.pageMetrics();
            long pass3Hits = p3.hits() - p2.hits(), pass3Misses = p3.misses() - p2.misses();

            ioPassChart.getData().clear();
            XYChart.Series<String, Number> hitsS = new XYChart.Series<>();
            hitsS.setName("Buffer Hits");
            hitsS.getData().addAll(
                    new XYChart.Data<>("Pass 1 (Cold)", pass1Hits),
                    new XYChart.Data<>("Pass 2 (Warm)", pass2Hits),
                    new XYChart.Data<>("Pass 3 (Hot)", pass3Hits)
            );
            XYChart.Series<String, Number> missS = new XYChart.Series<>();
            missS.setName("Disk Misses");
            missS.getData().addAll(
                    new XYChart.Data<>("Pass 1 (Cold)", pass1Misses),
                    new XYChart.Data<>("Pass 2 (Warm)", pass2Misses),
                    new XYChart.Data<>("Pass 3 (Hot)", pass3Misses)
            );
            ioPassChart.getData().addAll(hitsS, missS);

            recoveryLog.appendText(String.format(
                    "3-PASS PAGE I/O (%d pages, policy=%s): Pass1=[%d hit, %d miss] -> Pass2=[%d hit, %d miss] -> Pass3=[%d hit, %d miss]\n",
                    hotCount, db.pageReplacementPolicy(), pass1Hits, pass1Misses, pass2Hits, pass2Misses, pass3Hits, pass3Misses));
            onDataChanged.run();
        } catch (Exception ex) {
            recoveryLog.appendText("BENCHMARK ERROR: " + ex.getMessage() + "\n");
        }
    }

    private void exportMetricsCsv() {
        try {
            PageBufferManager.Metrics pm = db.pageMetrics();
            Runtime rt = Runtime.getRuntime();
            long heapMb = (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024);
            Path out = Path.of(db.dataDirectory()).resolve("kerneldb_metrics_snapshot.csv");
            String csv = "timestamp,students,courses,enrollments,wal_sequence,commits,rollbacks,pages_on_disk,buffer_hits,buffer_misses,hit_rate_pct,evictions,heap_mb,active_threads\n"
                    + LocalTime.now().format(TIME_FMT) + ","
                    + db.students().size() + "," + db.courses().size() + "," + db.enrollments().size() + ","
                    + db.currentSequence() + "," + db.commitCount() + "," + db.rollbackCount() + ","
                    + pm.pagesOnDisk() + "," + pm.hits() + "," + pm.misses() + ","
                    + String.format("%.2f", pm.hitRatePercent()) + "," + pm.evictions() + ","
                    + heapMb + "," + Thread.activeCount() + "\n";
            Files.writeString(out, csv, StandardCharsets.UTF_8);
            recoveryLog.appendText("EXPORTED METRICS CSV -> " + out.toAbsolutePath() + "\n");
        } catch (Exception ex) {
            recoveryLog.appendText("EXPORT ERROR: " + ex.getMessage() + "\n");
        }
    }

    private void startMetricsMonitor() {
        sampleJvm();
        metricsTimeline = new Timeline(new KeyFrame(Duration.seconds(1.5), e -> {
            if (monitoringActive) sampleJvm();
        }));
        metricsTimeline.setCycleCount(Timeline.INDEFINITE);
        metricsTimeline.play();
    }

    private void toggleMonitor() {
        monitoringActive = !monitoringActive;
        toggleMonitorBtn.setText(monitoringActive ? "Pause Live Monitor" : "Resume Live Monitor");
    }

    private void sampleJvm() {
        Runtime rt = Runtime.getRuntime();
        long heapMb = Math.max(1, (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024));
        int threads = Thread.activeCount();
        String now = LocalTime.now().format(TIME_FMT);

        kpiHeap.setText(heapMb + " MB");
        kpiThreads.setText(String.valueOf(threads));

        heapSeries.getData().add(new XYChart.Data<>(now, heapMb));
        threadSeries.getData().add(new XYChart.Data<>(now, threads));
        if (heapSeries.getData().size() > 24) {
            heapSeries.getData().remove(0);
            threadSeries.getData().remove(0);
        }
    }
}
