package com.kerneldb;

import com.kerneldb.core.KernelDatabase;
import com.kerneldb.storage.PageBufferManager;
import com.kerneldb.ui.AcidTransactionTab;
import com.kerneldb.ui.AlgorithmDeadlockTab;
import com.kerneldb.ui.ConcurrencyStarvationTab;
import com.kerneldb.ui.DatabasePagesTab;
import com.kerneldb.ui.NormalizationJoinTab;
import com.kerneldb.ui.RelationsCrudTab;
import com.kerneldb.ui.UiTheme;
import com.kerneldb.ui.WalRecoveryMetricsTab;
import javafx.animation.FadeTransition;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Label;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.Tooltip;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCodeCombination;
import javafx.scene.input.KeyCombination;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.shape.Circle;
import javafx.stage.Screen;
import javafx.stage.Stage;
import javafx.util.Duration;

import java.nio.file.Path;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.function.Consumer;

/**
 * KernelDB — Interactive OS & DBMS Engine Studio (Java 21 + JavaFX 21).
 * 7 curriculum tabs covering Relations/CRUD, 4 KB Page Buffer, 3NF & JOINs,
 * ACID Transactions, Concurrency & Fairness, Algorithms & Deadlocks, and WAL Recovery & Metrics.
 */
public final class MainApp extends Application {
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm:ss");

    private KernelDatabase db;

    // Compact header telemetry metric values
    private final Label metricStudents = new Label("0");
    private final Label metricCourses = new Label("0");
    private final Label metricEnrollments = new Label("0");
    private final Label metricPages = new Label("0");
    private final Label metricWal = new Label("#0");

    // Footer status bar elements
    private final Circle statusDot = new Circle(4, Color.web("#10b981"));
    private final Label statusMessage = new Label("Engine ready — 4 KB page buffer initialized with strict 2PL fair locking.");
    private final Label footerPolicyBadge = UiTheme.badge("POLICY: LRU", "badge-cyan");
    private final Label footerRefreshed = new Label("Synced --:--:--");

    private RelationsCrudTab relationsTab;
    private DatabasePagesTab pagesTab;
    private NormalizationJoinTab joinTab;
    private AcidTransactionTab acidTab;
    private ConcurrencyStarvationTab concurrencyTab;
    private AlgorithmDeadlockTab algoDeadlockTab;
    private WalRecoveryMetricsTab walMetricsTab;

    @Override
    public void start(Stage stage) {
        try {
            Path dataDir = Path.of("data").toAbsolutePath().normalize();
            db = new KernelDatabase(dataDir);
            db.seedDemoData();
        } catch (Exception ex) {
            Alert alert = new Alert(Alert.AlertType.ERROR, "Failed to initialize KernelDB: " + ex.getMessage());
            alert.showAndWait();
            return;
        }

        Runnable refreshAll = this::refreshAllTabs;
        Consumer<String> notify = this::setStatus;

        relationsTab = new RelationsCrudTab(db, refreshAll, notify);
        pagesTab = new DatabasePagesTab(db, refreshAll, notify);
        joinTab = new NormalizationJoinTab(db, refreshAll, notify);
        acidTab = new AcidTransactionTab(db, refreshAll, notify);
        concurrencyTab = new ConcurrencyStarvationTab(db, refreshAll, notify);
        algoDeadlockTab = new AlgorithmDeadlockTab(db, notify);
        walMetricsTab = new WalRecoveryMetricsTab(db, refreshAll, notify);

        TabPane tabs = new TabPane(
                iconTab("Relations", "Relations & CRUD (Ctrl+1)", UiTheme.ICON_DATABASE, "#60a5fa", relationsTab.view()),
                iconTab("Pages & Buffer", "4 KB Database Pages & Buffer Pool (Ctrl+2)", UiTheme.ICON_PAGES, "#22d3ee", pagesTab.view()),
                iconTab("3NF & JOIN", "Normalization & Multi-Relation JOIN Explorer (Ctrl+3)", UiTheme.ICON_JOIN, "#34d399", joinTab.view()),
                iconTab("ACID Lab", "Interactive ACID Transaction Workbench (Ctrl+4)", UiTheme.ICON_SHIELD, "#fbbf24", acidTab.view()),
                iconTab("Concurrency", "Multi-Worker Concurrency & Lock Fairness (Ctrl+5)", UiTheme.ICON_THREADS, "#a78bfa", concurrencyTab.view()),
                iconTab("Algo & Deadlock", "Page Replacement, Indexing & Deadlock Lab (Ctrl+6)", UiTheme.ICON_ALGO, "#fb7185", algoDeadlockTab.view()),
                iconTab("WAL & Metrics", "WAL Recovery & Live JVM Telemetry (Ctrl+7)", UiTheme.ICON_WAL, "#38bdf8", walMetricsTab.view())
        );
        tabs.getStyleClass().add("kdb-main-tabs");
        tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);

        // Subtle fade-in when switching tabs
        tabs.getSelectionModel().selectedItemProperty().addListener((obs, oldTab, newTab) -> {
            if (newTab != null && newTab.getContent() != null) {
                Node content = newTab.getContent();
                content.setOpacity(0.75);
                FadeTransition ft = new FadeTransition(Duration.millis(170), content);
                ft.setFromValue(0.75);
                ft.setToValue(1.0);
                ft.play();
            }
        });

        BorderPane root = new BorderPane();
        root.setTop(buildHeaderBar());
        root.setCenter(tabs);
        root.setBottom(buildStatusBar());

        var bounds = Screen.getPrimary().getVisualBounds();
        double initW = Math.max(1120, Math.min(1380, bounds.getWidth() - 28));
        double initH = Math.max(720, Math.min(860, bounds.getHeight() - 28));

        Scene scene = new Scene(root, initW, initH);
        var cssUrl = getClass().getResource("/com/kerneldb/kerneldb.css");
        if (cssUrl != null) {
            scene.getStylesheets().add(cssUrl.toExternalForm());
        }

        // Keyboard shortcuts: F5 / Ctrl+R to refresh, Ctrl+1..7 to jump between tabs
        scene.getAccelerators().put(new KeyCodeCombination(KeyCode.F5), this::refreshAllTabs);
        scene.getAccelerators().put(new KeyCodeCombination(KeyCode.R, KeyCombination.CONTROL_DOWN), this::refreshAllTabs);
        KeyCode[] digits = {KeyCode.DIGIT1, KeyCode.DIGIT2, KeyCode.DIGIT3, KeyCode.DIGIT4, KeyCode.DIGIT5, KeyCode.DIGIT6, KeyCode.DIGIT7};
        for (int i = 0; i < digits.length; i++) {
            final int idx = i;
            scene.getAccelerators().put(new KeyCodeCombination(digits[i], KeyCombination.CONTROL_DOWN),
                    () -> tabs.getSelectionModel().select(idx));
        }

        stage.setTitle("KernelDB — Interactive OS & DBMS Engine Studio");
        stage.setScene(scene);
        stage.setMinWidth(Math.min(1120, bounds.getWidth() - 16));
        stage.setMinHeight(Math.min(700, bounds.getHeight() - 16));
        stage.setX(bounds.getMinX() + Math.max(0, (bounds.getWidth() - initW) / 2.0));
        stage.setY(bounds.getMinY() + Math.max(0, (bounds.getHeight() - initH) / 2.0));
        stage.show();

        // Ensure every tab ScrollPane opens cleanly at the very top
        Platform.runLater(() -> {
            for (Tab t : tabs.getTabs()) {
                if (t.getContent() instanceof javafx.scene.control.ScrollPane sp) {
                    sp.setVvalue(0);
                }
            }
        });

        refreshHeaderMetrics();
        footerRefreshed.setText("Synced " + LocalTime.now().format(TIME_FMT));
        setStatus("Ready — Loaded " + db.students().size() + " students, " + db.courses().size() + " courses, " + db.enrollments().size() + " enrollments. Shortcuts: Ctrl+1–7 tabs, F5 / Ctrl+R refresh.");
    }

    private HBox buildHeaderBar() {
        // Brand emblem
        StackPane logo = new StackPane(UiTheme.icon(UiTheme.ICON_DATABASE, 21, "#ffffff"));
        logo.getStyleClass().add("kdb-logo-box");

        Label title = new Label("KernelDB");
        title.getStyleClass().add("kdb-brand-title");
        Label version = new Label("v3.0");
        version.getStyleClass().add("kdb-version-pill");
        HBox titleRow = new HBox(7, title, version);
        titleRow.setAlignment(Pos.CENTER_LEFT);

        Label subtitle = new Label("OS & DBMS Studio  •  4 KB Pages, Strict 2PL, WAL & Deadlock Lab");
        subtitle.getStyleClass().add("kdb-brand-subtitle");
        VBox brandText = new VBox(1, titleRow, subtitle);
        brandText.setAlignment(Pos.CENTER_LEFT);

        HBox metricsGroup = new HBox(5,
                headerMetric("STUDENTS", metricStudents, "#60a5fa"),
                headerMetric("COURSES", metricCourses, "#34d399"),
                headerMetric("ENROLLS", metricEnrollments, "#fbbf24"),
                headerMetric("PAGES", metricPages, "#22d3ee"),
                headerMetric("WAL", metricWal, "#a78bfa")
        );
        metricsGroup.setAlignment(Pos.CENTER_LEFT);

        Button reloadCsvBtn = UiTheme.iconButton("Reset CSV", UiTheme.ICON_RESET, "#fcd34d", "btn-amber btn-small", this::reload500Csv);
        reloadCsvBtn.setTooltip(UiTheme.tooltip("Reload the clean 500-record dataset (academic_records_500.csv) in one atomic transaction."));
        Button refreshBtn = UiTheme.iconButton("Refresh", UiTheme.ICON_REFRESH, "#ffffff", "btn-primary btn-small", this::refreshAllTabs);
        refreshBtn.setTooltip(UiTheme.tooltip("Refresh all tabs and telemetry badges (F5 or Ctrl+R)."));

        HBox actions = new HBox(6, reloadCsvBtn, refreshBtn);
        actions.setAlignment(Pos.CENTER_LEFT);

        HBox bar = new HBox(10, logo, brandText, UiTheme.spacer(), metricsGroup, actions);
        bar.setAlignment(Pos.CENTER_LEFT);
        bar.getStyleClass().add("kdb-header-bar");
        return bar;
    }

    private HBox headerMetric(String label, Label valueLabel, String dotHex) {
        Circle dot = new Circle(3, Color.web(dotHex));
        Label lbl = new Label(label);
        lbl.getStyleClass().add("kdb-header-metric-label");
        valueLabel.getStyleClass().add("kdb-header-metric-value");
        VBox stack = new VBox(0, lbl, valueLabel);
        stack.setAlignment(Pos.CENTER_LEFT);
        HBox chip = new HBox(6, dot, stack);
        chip.setAlignment(Pos.CENTER_LEFT);
        chip.getStyleClass().add("kdb-header-metric");
        return chip;
    }

    private HBox buildStatusBar() {
        statusMessage.getStyleClass().add("kdb-status-text");
        Label engineMeta = new Label("Strict 2PL • Fair Locks • 4096 B Pages");
        engineMeta.getStyleClass().add("kdb-status-meta");
        Label storageMeta = new Label("data/ (local)");
        storageMeta.getStyleClass().add("kdb-status-meta");
        footerRefreshed.getStyleClass().add("kdb-status-meta");

        HBox bar = new HBox(10,
                statusDot,
                statusMessage,
                UiTheme.spacer(),
                footerPolicyBadge,
                separatorDot(),
                engineMeta,
                separatorDot(),
                storageMeta,
                separatorDot(),
                footerRefreshed
        );
        bar.setAlignment(Pos.CENTER_LEFT);
        bar.getStyleClass().add("kdb-status-bar");
        return bar;
    }

    private static Label separatorDot() {
        Label l = new Label("•");
        l.setStyle("-fx-text-fill: #334a6e; -fx-font-size: 10px;");
        return l;
    }

    private void setStatus(String message) {
        Runnable apply = () -> {
            statusMessage.setText(message);
            String lower = message == null ? "" : message.toLowerCase();
            if (lower.contains("error") || lower.contains("failed") || lower.contains("rejected") || lower.contains("blocked")) {
                statusDot.setFill(Color.web("#f43f5e"));
            } else if (lower.contains("rollback") || lower.contains("miss") || lower.contains("crash") || lower.contains("warn")) {
                statusDot.setFill(Color.web("#f59e0b"));
            } else {
                statusDot.setFill(Color.web("#10b981"));
            }
        };
        if (Platform.isFxApplicationThread()) apply.run();
        else Platform.runLater(apply);
    }

    private void reload500Csv() {
        Alert confirm = new Alert(Alert.AlertType.CONFIRMATION,
                "Reset Students, Courses, and Enrollments back to the clean 500-record dataset?\n(This commits as a new WAL transaction.)",
                ButtonType.OK, ButtonType.CANCEL);
        confirm.setTitle("Reset to 500-Record CSV");
        confirm.setHeaderText("Reload Clean Academic Dataset");
        confirm.getDialogPane().getStylesheets().add(getClass().getResource("/com/kerneldb/kerneldb.css").toExternalForm());
        if (confirm.showAndWait().orElse(ButtonType.CANCEL) != ButtonType.OK) {
            return;
        }
        try {
            db.reloadCsvDataset();
            refreshAllTabs();
            setStatus("Reloaded clean 500-record CSV dataset (WAL #" + db.currentSequence() + ").");
        } catch (Exception ex) {
            setStatus("Failed to reload CSV dataset: " + ex.getMessage());
            Alert alert = new Alert(Alert.AlertType.ERROR, "Failed to reload 500-row CSV: " + ex.getMessage());
            alert.showAndWait();
        }
    }

    private void refreshAllTabs() {
        refreshHeaderMetrics();
        if (relationsTab != null) relationsTab.refresh();
        if (pagesTab != null) pagesTab.refresh();
        if (joinTab != null) joinTab.refresh();
        if (acidTab != null) acidTab.refresh();
        if (concurrencyTab != null) concurrencyTab.refresh();
        if (walMetricsTab != null) walMetricsTab.refresh();
        footerRefreshed.setText("Synced " + LocalTime.now().format(TIME_FMT));
    }

    private void refreshHeaderMetrics() {
        try {
            PageBufferManager.Metrics m = db.pageMetrics();
            metricStudents.setText(String.valueOf(db.students().size()));
            metricCourses.setText(String.valueOf(db.courses().size()));
            metricEnrollments.setText(String.valueOf(db.enrollments().size()));
            metricPages.setText(String.valueOf(m.pagesOnDisk()));
            metricWal.setText("#" + db.currentSequence());
            footerPolicyBadge.setText("POLICY: " + db.pageReplacementPolicy());
        } catch (Exception ignored) { }
    }

    private static Tab iconTab(String title, String tooltipText, String svgPath, String iconColor, Node content) {
        Tab tab = new Tab(title, content);
        tab.setClosable(false);
        tab.setGraphic(UiTheme.icon(svgPath, 13.5, iconColor));
        tab.setTooltip(new Tooltip(tooltipText));
        return tab;
    }

    @Override
    public void stop() {
        if (algoDeadlockTab != null) algoDeadlockTab.shutdown();
        if (walMetricsTab != null) walMetricsTab.shutdown();
    }

    public static void main(String[] args) {
        launch(args);
    }
}
