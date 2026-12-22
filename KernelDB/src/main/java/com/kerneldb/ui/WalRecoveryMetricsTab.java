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
import javafx.geometry.Pos;
import javafx.scene.chart.BarChart;
import javafx.scene.chart.CategoryAxis;
import javafx.scene.chart.LineChart;
import javafx.scene.chart.NumberAxis;
import javafx.scene.chart.XYChart;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.util.Duration;

import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryMXBean;
import java.lang.management.OperatingSystemMXBean;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

/**
 * Tab 7: WAL Recovery & Metrics —
 * 2-column WAL CRUD + Crash Recovery Studio, color-coded kernel.wal inspector with detail bar,
 * 3-pass page I/O benchmark, and live JMX CPU / Heap / GC / Threads telemetry.
 */
public final class WalRecoveryMetricsTab {
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm:ss");

    private final KernelDatabase db;
    private final Runnable onDataChanged;
    private final Consumer<String> onStatus;

    private final Label kpiWalSeq = new Label("#0");
    private final Label kpiWalSize = new Label("0 KB");
    private final Label kpiStudentsTbl = new Label("0 KB");
    private final Label kpiCpu = new Label("N/A");
    private final Label kpiHeap = new Label("0 MB");
    private final Label kpiGc = new Label("0");
    private final Label kpiThreads = new Label("0");

    private final Label diskStateBadge = UiTheme.dotBadge("DISK .tbl IN SYNC", "badge-emerald", "#10b981");
    private final Label monitorBadge = UiTheme.dotBadge("LIVE", "badge-emerald", "#10b981");

    // Live clickable students picker
    private final TextField studentSearchField = new TextField();
    private final Label studentCountBadge = UiTheme.badge("0", "badge-indigo");
    private final ObservableList<Student> liveStudents = FXCollections.observableArrayList();
    private final TableView<Student> liveStudentTable = new TableView<>(liveStudents);
    private List<Student> allStudentsCache = List.of();

    // Manual WAL CRUD inputs
    private final TextField walIdField = new TextField();
    private final TextField walNameField = new TextField();
    private final TextField walEmailField = new TextField();

    private final ObservableList<StorageManager.WalEntry> walEntries = FXCollections.observableArrayList();
    private final TableView<StorageManager.WalEntry> walTable = new TableView<>(walEntries);
    private final Label selectedWalDetail = new Label("Select any row in the WAL table above to inspect its full decoded payload.");
    private final UiTheme.EventLogPane recoveryLog = new UiTheme.EventLogPane(130);

    private final BarChart<String, Number> ioPassChart;
    private final LineChart<String, Number> jvmChart;
    private final XYChart.Series<String, Number> heapSeries = new XYChart.Series<>();
    private final XYChart.Series<String, Number> threadSeries = new XYChart.Series<>();

    private final OperatingSystemMXBean osBean = ManagementFactory.getOperatingSystemMXBean();
    private final MemoryMXBean memBean = ManagementFactory.getMemoryMXBean();

    private Timeline metricsTimeline;
    private boolean monitoringActive = true;
    private Button toggleMonitorBtn;
    private final ScrollPane rootScroll;

    public WalRecoveryMetricsTab(KernelDatabase db, Runnable onDataChanged, Consumer<String> onStatus) {
        this.db = db;
        this.onDataChanged = onDataChanged;
        this.onStatus = onStatus;

        CategoryAxis bx = new CategoryAxis();
        bx.setLabel("Scan Pass");
        NumberAxis by = new NumberAxis();
        by.setLabel("Page Requests");
        this.ioPassChart = new BarChart<>(bx, by);
        this.ioPassChart.setTitle("3-Pass 4 KB Page Buffer Benchmark (Cold -> Warm -> Hot)");
        this.ioPassChart.setAnimated(false);
        this.ioPassChart.setPrefHeight(235);
        this.ioPassChart.getStyleClass().add("chart-io-pass");

        CategoryAxis lx = new CategoryAxis();
        lx.setLabel("Sample Time");
        NumberAxis ly = new NumberAxis();
        ly.setLabel("Heap MB / Threads");
        this.jvmChart = new LineChart<>(lx, ly);
        this.jvmChart.setTitle("Live JVM Heap (MB) & Active Threads");
        this.jvmChart.setAnimated(false);
        this.jvmChart.setCreateSymbols(false);
        this.jvmChart.setPrefHeight(235);
        this.jvmChart.getStyleClass().add("chart-jvm");
        heapSeries.setName("JVM Heap Used (MB)");
        threadSeries.setName("Active Threads");
        this.jvmChart.getData().addAll(heapSeries, threadSeries);

        this.rootScroll = buildView();
        autoFillFreshRow();
        refresh();
        startMetricsMonitor();
    }

    public ScrollPane view() {
        return rootScroll;
    }

    public void shutdown() {
        if (metricsTimeline != null) metricsTimeline.stop();
    }

    private ScrollPane buildView() {
        // 1. Real-Time Engine & JVM Telemetry KPI Strip
        HBox kpiRow = new HBox(10,
                UiTheme.kpiTile("WAL Seq", kpiWalSeq, "#34d399", "Commit sequence"),
                UiTheme.kpiTile("kernel.wal", kpiWalSize, "#60a5fa", "Append-only log"),
                UiTheme.kpiTile("students.tbl", kpiStudentsTbl, "#fbbf24", "Derived table file"),
                UiTheme.kpiTile("CPU Load", kpiCpu, "#fb7185", "System JMX load"),
                UiTheme.kpiTile("JVM Heap", kpiHeap, "#38bdf8", "Used memory"),
                UiTheme.kpiTile("GC Runs", kpiGc, "#2dd4bf", "Total collections"),
                UiTheme.kpiTile("Live Threads", kpiThreads, "#a78bfa", "JVM active threads")
        );

        // 2. Clean 2-Column Split: Students Picker (Left) + WAL CRUD & Crash Recovery (Right)
        studentSearchField.textProperty().addListener((obs, o, n) -> applyStudentFilter());
        UiTheme.configureTable(liveStudentTable, "No students found.", 245);
        liveStudentTable.getColumns().addAll(
                UiTheme.col("ID", s -> String.valueOf(s.id()), 52),
                UiTheme.col("Student Name", Student::name, 145),
                UiTheme.col("Email", Student::email, 185)
        );
        liveStudentTable.getSelectionModel().selectedItemProperty().addListener((obs, oldV, sel) -> {
            if (sel != null) {
                walIdField.setText(String.valueOf(sel.id()));
                walNameField.setText(sel.name());
                walEmailField.setText(sel.email());
            }
        });

        VBox pickerCard = UiTheme.cardWithHeaderRight(
                "Live Students Picker", "Click any row to load into WAL form", studentCountBadge,
                UiTheme.clearableSearch(studentSearchField, "Search ID, name, or email..."),
                liveStudentTable
        );
        pickerCard.setPrefWidth(465);
        pickerCard.setMinWidth(390);

        walIdField.setPrefWidth(76);
        walIdField.setPromptText("ID");
        walIdField.setOnAction(e -> loadStudentById());
        walNameField.setPromptText("Student Name");
        walEmailField.setPromptText("Student Email");

        VBox crashBox = UiTheme.accentSubCard("kdb-sub-card-rose",
                UiTheme.toolbarRow(UiTheme.eyebrow("Durability Proof"), UiTheme.spacer(), diskStateBadge),
                UiTheme.wrapRow(
                        UiTheme.button("1. Simulate .tbl Crash (Keep WAL)", "btn-rose-solid btn-small", this::simulateCrash),
                        UiTheme.iconButton("2. Replay WAL & Recover", UiTheme.ICON_RESET, "#ffffff", "btn-emerald btn-small", this::replayWal)
                )
        );

        VBox crudBox = UiTheme.accentSubCard("kdb-sub-card-indigo",
                UiTheme.toolbarRow(
                        UiTheme.eyebrow("Manual WAL-Backed Student CRUD"),
                        UiTheme.spacer(),
                        UiTheme.button("Load ID", "btn-small", this::loadStudentById),
                        UiTheme.button("Fresh Row", "btn-purple btn-small", this::autoFillFreshRow)
                ),
                UiTheme.toolbarRow(UiTheme.fieldLabel("ID:"), walIdField, UiTheme.fieldLabel("Name:"), walNameField),
                UiTheme.toolbarRow(UiTheme.fieldLabel("Email:"), walEmailField),
                UiTheme.wrapRow(
                        UiTheme.button("WAL INSERT", "btn-primary btn-small", this::walInsertStudent),
                        UiTheme.button("WAL READ Audit", "btn-cyan btn-small", this::walReadAudit),
                        UiTheme.button("WAL UPDATE", "btn-amber btn-small", this::walUpdateStudent),
                        UiTheme.button("WAL DELETE", "btn-rose btn-small", this::walDeleteStudent),
                        UiTheme.button("Refresh", "btn-small", this::refresh)
                )
        );
        HBox.setHgrow(walNameField, Priority.ALWAYS);
        HBox.setHgrow(walEmailField, Priority.ALWAYS);

        VBox walControlCard = UiTheme.card(
                "WAL CRUD & Crash Recovery Workbench",
                "INSERT / UPDATE / DELETE append OP + forced COMMIT records before refreshing .tbl files. Wipe .tbl and replay WAL to prove zero data loss.",
                crashBox,
                crudBox
        );
        HBox.setHgrow(walControlCard, Priority.ALWAYS);

        HBox topSplit = new HBox(12, pickerCard, walControlCard);

        // 3. Structured Color-Coded WAL Inspector Table + Detail Preview
        UiTheme.configureTable(walTable, "No WAL entries recorded yet.", 225);
        TableColumn<StorageManager.WalEntry, String> typeCol = UiTheme.col("Type", StorageManager.WalEntry::type, 96);
        typeCol.setCellFactory(UiTheme.pillCellFactory(t -> switch (t) {
            case "COMMIT" -> "badge-emerald";
            case "OP" -> "badge-indigo";
            case "READ" -> "badge-cyan";
            default -> "badge-amber";
        }));
        walTable.getColumns().addAll(
                UiTheme.col("Line", e -> String.valueOf(e.lineNumber()), 58),
                typeCol,
                UiTheme.col("Seq #", e -> e.sequence() < 0 ? "-" : "#" + e.sequence(), 68),
                UiTheme.col("Decoded WAL Operation / Snapshot Info", StorageManager.WalEntry::detail, 500)
        );
        walTable.getSelectionModel().selectedItemProperty().addListener((obs, o, sel) -> {
            if (sel != null) {
                selectedWalDetail.setText("Line " + sel.lineNumber() + "  [" + sel.type()
                        + (sel.sequence() >= 0 ? " #" + sel.sequence() : "") + "]  " + sel.detail());
            }
        });

        selectedWalDetail.setWrapText(true);
        selectedWalDetail.setStyle("-fx-font-family: 'Cascadia Mono', 'Consolas', monospace; -fx-font-size: 10.8px; -fx-text-fill: #a5f3fc; "
                + "-fx-background-color: #070d18; -fx-border-color: #1c2c47; -fx-border-radius: 6; -fx-background-radius: 6; -fx-padding: 7 10 7 10;");

        VBox walTableCard = UiTheme.card(
                "Structured kernel.wal Inspector  (Latest 50 Records — OP Before COMMIT)",
                null,
                walTable,
                selectedWalDetail,
                recoveryLog
        );

        // 4. 3-Pass Page I/O Benchmark & Live JVM Telemetry Charts
        toggleMonitorBtn = UiTheme.iconButton("Pause Monitor", UiTheme.ICON_PAUSE, "#dce6f5", "btn-small", this::toggleMonitor);
        HBox chartsRow = new HBox(12, ioPassChart, jvmChart);
        HBox.setHgrow(ioPassChart, Priority.ALWAYS);
        HBox.setHgrow(jvmChart, Priority.ALWAYS);

        VBox chartsCard = UiTheme.cardWithHeaderRight(
                "3-Pass Page I/O Benchmark & Live JVM Telemetry",
                "Run the 3-pass sequential benchmark to compare cold disk misses against warm/hot buffer hits.",
                monitorBadge,
                UiTheme.wrapRow(
                        UiTheme.iconButton("Run 3-Pass Benchmark", UiTheme.ICON_BOLT, "#ffffff", "btn-primary", this::runThreePassBenchmark),
                        toggleMonitorBtn,
                        UiTheme.iconButton("Export Metrics CSV", UiTheme.ICON_DOWNLOAD, "#ffffff", "btn-emerald btn-small", this::exportMetricsCsv)
                ),
                chartsRow
        );

        VBox content = UiTheme.tabRoot(kpiRow, topSplit, walTableCard, chartsCard);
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
            long walBytes = Files.exists(walPath) ? Files.size(walPath) : 0L;
            long tblBytes = Files.exists(tblPath) ? Files.size(tblPath) : 0L;
            kpiWalSize.setText(String.format("%.1f KB", walBytes / 1024.0));
            kpiStudentsTbl.setText(String.format("%.1f KB", tblBytes / 1024.0));

            if (tblBytes < 120 && !db.students().isEmpty()) {
                UiTheme.setBadge(diskStateBadge, "CRASHED: .tbl WIPED (WAL SAFE)", "badge-rose");
            } else {
                UiTheme.setBadge(diskStateBadge, "DISK .tbl IN SYNC", "badge-emerald");
            }

            allStudentsCache = db.students();
            applyStudentFilter();

            List<StorageManager.WalEntry> entries = db.structuredWalEntries(50);
            walEntries.setAll(entries);
            if (!entries.isEmpty()) {
                walTable.scrollTo(entries.size() - 1);
            }
        } catch (Exception ex) {
            recoveryLog.error("WAL refresh error: " + ex.getMessage());
        }
    }

    private void applyStudentFilter() {
        String q = studentSearchField.getText() == null ? "" : studentSearchField.getText().trim().toLowerCase(Locale.ROOT);
        List<Student> filtered = q.isEmpty() ? allStudentsCache : allStudentsCache.stream()
                .filter(s -> String.valueOf(s.id()).contains(q)
                        || s.name().toLowerCase(Locale.ROOT).contains(q)
                        || s.email().toLowerCase(Locale.ROOT).contains(q))
                .toList();
        liveStudents.setAll(filtered);
        studentCountBadge.setText(filtered.size() + " / " + allStudentsCache.size());
    }

    private void autoFillFreshRow() {
        int nextId = db.readSnapshot().nextStudentId();
        long tag = System.currentTimeMillis() % 10000;
        walIdField.setText(String.valueOf(nextId));
        walNameField.setText("WAL Student " + tag);
        walEmailField.setText("wal.student." + tag + "@demo.kdb");
    }

    private void loadStudentById() {
        try {
            int id = Integer.parseInt(walIdField.getText().trim());
            Student s = db.readSnapshot().students().get(id);
            if (s == null) {
                recoveryLog.warn("Student ID=" + id + " not found.");
                return;
            }
            walNameField.setText(s.name());
            walEmailField.setText(s.email());
            recoveryLog.info("Loaded Student #" + s.id() + " (" + s.name() + ") into WAL form.");
        } catch (NumberFormatException ex) {
            recoveryLog.warn("Enter a valid numeric Student ID to load.");
        }
    }

    private void walInsertStudent() {
        String name = walNameField.getText().trim();
        String email = walEmailField.getText().trim();
        try {
            final int[] createdId = {-1};
            TransactionResult res = db.transact("Manual WAL Insert", List.of("student-email:" + email),
                    "INSERT Student(name='" + name + "', email='" + email + "')", state -> {
                        createdId[0] = state.nextStudentId();
                        state.students().put(createdId[0], new Student(createdId[0], name, email));
                    });
            walIdField.setText(String.valueOf(createdId[0]));
            recoveryLog.commit("WAL INSERT Seq #" + res.sequence() + " -> Student #" + createdId[0] + " ('" + name + "').");
            onStatus.accept("WAL INSERT committed (Seq #" + res.sequence() + ").");
            onDataChanged.run();
        } catch (Exception ex) {
            recoveryLog.error("WAL INSERT rejected: " + ex.getMessage());
        }
    }

    private void walReadAudit() {
        try {
            int id = Integer.parseInt(walIdField.getText().trim());
            Student s = db.readSnapshot().students().get(id);
            String desc = s != null
                    ? "READ Student(id=" + id + ", name='" + s.name() + "', email='" + s.email() + "')"
                    : "READ Student(id=" + id + ") -> NOT FOUND";
            db.recordWalRead(desc);
            if (s != null) {
                walNameField.setText(s.name());
                walEmailField.setText(s.email());
            }
            recoveryLog.read("Appended READ audit entry: " + desc);
            onStatus.accept("WAL READ audit recorded for Student #" + id + ".");
            refresh();
        } catch (Exception ex) {
            recoveryLog.error("WAL READ error: " + ex.getMessage());
        }
    }

    private void walUpdateStudent() {
        try {
            int id = Integer.parseInt(walIdField.getText().trim());
            String name = walNameField.getText().trim();
            String email = walEmailField.getText().trim();
            TransactionResult res = db.transact("Manual WAL Update", List.of("student:" + id),
                    "UPDATE Student(id=" + id + ", name='" + name + "', email='" + email + "')", state -> {
                        if (!state.students().containsKey(id)) {
                            throw new IllegalArgumentException("Student ID=" + id + " does not exist.");
                        }
                        state.students().put(id, new Student(id, name, email));
                    });
            recoveryLog.commit("WAL UPDATE Seq #" + res.sequence() + " -> Student #" + id + " updated to '" + name + "'.");
            onStatus.accept("WAL UPDATE committed (Seq #" + res.sequence() + ").");
            onDataChanged.run();
        } catch (Exception ex) {
            recoveryLog.error("WAL UPDATE rejected: " + ex.getMessage());
        }
    }

    private void walDeleteStudent() {
        try {
            int id = Integer.parseInt(walIdField.getText().trim());
            TransactionResult res = db.transact("Manual WAL Delete", List.of("student:" + id),
                    "DELETE Student(id=" + id + ")", state -> {
                        if (state.students().remove(id) == null) {
                            throw new IllegalArgumentException("Student ID=" + id + " does not exist.");
                        }
                    });
            recoveryLog.commit("WAL DELETE Seq #" + res.sequence() + " -> Student #" + id + " deleted.");
            onStatus.accept("WAL DELETE committed (Seq #" + res.sequence() + ").");
            onDataChanged.run();
        } catch (Exception ex) {
            recoveryLog.error("WAL DELETE rejected: " + ex.getMessage());
        }
    }

    private void simulateCrash() {
        try {
            String msg = db.simulateDerivedTableCrashForDemo();
            recoveryLog.warn("CRASH SIMULATED: " + msg);
            onStatus.accept("Simulated .tbl crash — kernel.wal remains intact! Click 'Replay WAL & Recover'.");
            refresh();
        } catch (Exception ex) {
            recoveryLog.error("Crash simulation error: " + ex.getMessage());
        }
    }

    private void replayWal() {
        try {
            String msg = db.recoverFromWal();
            recoveryLog.pass("WAL REPLAY COMPLETE: " + msg + " | Restored " + db.students().size()
                    + " students, " + db.courses().size() + " courses, " + db.enrollments().size() + " enrollments.");
            onStatus.accept("Recovery complete — restored all " + db.students().size() + " students from kernel.wal.");
            onDataChanged.run();
        } catch (Exception ex) {
            recoveryLog.error("WAL replay error: " + ex.getMessage());
        }
    }

    private void runThreePassBenchmark() {
        try {
            db.resetPageMetrics();
            int totalPages = db.pageMetrics().pagesOnDisk();
            int hotCount = Math.min(24, totalPages);

            for (int p = 0; p < hotCount; p++) db.requestPage(p);
            PageBufferManager.Metrics p1 = db.pageMetrics();
            long pass1Hits = p1.hits(), pass1Misses = p1.misses();

            for (int p = 0; p < hotCount; p++) db.requestPage(p);
            PageBufferManager.Metrics p2 = db.pageMetrics();
            long pass2Hits = p2.hits() - pass1Hits, pass2Misses = p2.misses() - pass1Misses;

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
            UiTheme.installBarTooltips(ioPassChart, "pages");

            recoveryLog.pass(String.format("3-Pass Page I/O (%d pages, %s): P1=[%dH/%dM] -> P2=[%dH/%dM] -> P3=[%dH/%dM]",
                    hotCount, db.pageReplacementPolicy(), pass1Hits, pass1Misses, pass2Hits, pass2Misses, pass3Hits, pass3Misses));
            onStatus.accept("3-pass benchmark complete: Pass 3 hit " + pass3Hits + " / " + hotCount + " pages.");
            onDataChanged.run();
        } catch (Exception ex) {
            recoveryLog.error("Benchmark error: " + ex.getMessage());
        }
    }

    private void exportMetricsCsv() {
        try {
            PageBufferManager.Metrics pm = db.pageMetrics();
            long heapMb = memBean.getHeapMemoryUsage().getUsed() / (1024 * 1024);
            Path out = Path.of(db.dataDirectory()).resolve("kerneldb_metrics_snapshot.csv");
            String csv = "timestamp,students,courses,enrollments,wal_sequence,commits,rollbacks,pages_on_disk,buffer_hits,buffer_misses,hit_rate_pct,evictions,heap_mb,cpu_pct,active_threads\n"
                    + LocalTime.now().format(TIME_FMT) + ","
                    + db.students().size() + "," + db.courses().size() + "," + db.enrollments().size() + ","
                    + db.currentSequence() + "," + db.commitCount() + "," + db.rollbackCount() + ","
                    + pm.pagesOnDisk() + "," + pm.hits() + "," + pm.misses() + ","
                    + String.format(Locale.ROOT, "%.2f", pm.hitRatePercent()) + "," + pm.evictions() + ","
                    + heapMb + "," + formatCpuRaw() + "," + Thread.activeCount() + "\n";
            Files.writeString(out, csv, StandardCharsets.UTF_8);
            recoveryLog.system("Exported metrics CSV -> " + out.getFileName());
            onStatus.accept("Exported metrics snapshot to data/" + out.getFileName());
        } catch (Exception ex) {
            recoveryLog.error("Export error: " + ex.getMessage());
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
        toggleMonitorBtn.setText(monitoringActive ? "Pause Monitor" : "Resume Monitor");
        toggleMonitorBtn.setGraphic(UiTheme.icon(monitoringActive ? UiTheme.ICON_PAUSE : UiTheme.ICON_PLAY, 12, "#dce6f5"));
        UiTheme.setBadge(monitorBadge, monitoringActive ? "LIVE" : "PAUSED", monitoringActive ? "badge-emerald" : "badge-amber");
    }

    private String formatCpuRaw() {
        if (osBean instanceof com.sun.management.OperatingSystemMXBean sunOs) {
            double load = sunOs.getCpuLoad();
            if (load >= 0) return String.format(Locale.ROOT, "%.1f", load * 100.0);
        }
        return "N/A";
    }

    private void sampleJvm() {
        long heapMb = Math.max(1, memBean.getHeapMemoryUsage().getUsed() / (1024 * 1024));
        long gcCount = 0;
        for (GarbageCollectorMXBean gc : ManagementFactory.getGarbageCollectorMXBeans()) {
            if (gc.getCollectionCount() > 0) gcCount += gc.getCollectionCount();
        }
        int threads = Thread.activeCount();
        String now = LocalTime.now().format(TIME_FMT);
        String cpuStr = formatCpuRaw();

        kpiCpu.setText("N/A".equals(cpuStr) ? "N/A" : cpuStr + "%");
        kpiHeap.setText(heapMb + " MB");
        kpiGc.setText(String.valueOf(gcCount));
        kpiThreads.setText(String.valueOf(threads));

        heapSeries.getData().add(new XYChart.Data<>(now, heapMb));
        threadSeries.getData().add(new XYChart.Data<>(now, threads));
        if (heapSeries.getData().size() > 24) {
            heapSeries.getData().remove(0);
            threadSeries.getData().remove(0);
        }
    }
}
