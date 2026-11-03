package com.kerneldb;

import com.kerneldb.concurrency.FairnessExperiment;
import com.kerneldb.concurrency.DeadlockLab;
import com.kerneldb.algorithms.PageReplacementSimulator;
import com.kerneldb.algorithms.IndexComparisonSimulator;
import com.kerneldb.core.KernelDatabase;
import com.kerneldb.core.TransactionResult;
import com.kerneldb.model.Course;
import com.kerneldb.model.DatabaseState;
import com.kerneldb.model.Enrollment;
import com.kerneldb.model.JoinedEnrollment;
import com.kerneldb.model.Student;
import com.kerneldb.storage.PageBufferManager;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.beans.property.ReadOnlyIntegerWrapper;
import javafx.beans.property.ReadOnlyLongWrapper;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Insets;
import javafx.scene.chart.LineChart;
import javafx.scene.chart.BarChart;
import javafx.scene.chart.CategoryAxis;
import javafx.scene.chart.NumberAxis;
import javafx.scene.chart.XYChart;
import javafx.geometry.Pos;
import javafx.geometry.Rectangle2D;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.Separator;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Modality;
import javafx.stage.Screen;
import javafx.stage.Stage;
import javafx.util.Duration;

import java.io.IOException;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryUsage;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicIntegerArray;
import java.util.concurrent.CopyOnWriteArrayList;

/** JavaFX front end for the KernelDB OS/DBMS transaction and concurrency lab. */
public class MainApp extends Application {
    private KernelDatabase db;
    private Stage primaryStage;
    private OperationDemo activeOperationDemo;
    // Serialize lab runs so the page file is not rebuilt while another lab is timing its requests.
    private final ExecutorService labExecutor = Executors.newSingleThreadExecutor();

    private final TableView<Student> studentTable = new TableView<>();
    private final TableView<Course> courseTable = new TableView<>();
    private final TableView<Enrollment> enrollmentTable = new TableView<>();
    private final TableView<JoinedEnrollment> joinTable = new TableView<>();
    private final TableView<InspectedPage> pageExplorerTable = new TableView<>();
    private final ObservableList<Student> studentRows = FXCollections.observableArrayList();
    private final ObservableList<Course> courseRows = FXCollections.observableArrayList();
    private final ObservableList<Enrollment> enrollmentRows = FXCollections.observableArrayList();
    private final ObservableList<JoinedEnrollment> joinRows = FXCollections.observableArrayList();
    private final ObservableList<InspectedPage> pageExplorerRows = FXCollections.observableArrayList();
    private List<InspectedPage> allInspectedPages = List.of();

    private final TextField studentName = new TextField();
    private final TextField studentEmail = new TextField();
    // Student-ID lookup reports the physical kernel.pages page and its current buffer residency.
    private final TextField studentLookupId = new TextField();
    private final Label studentLookupResult = body("Enter a Student ID. Search automatically loads the student page and related enrollment/course pages into the page buffer.");
    private Button loadStudentLookupPageButton;
    private int lastStudentLookupPageId = -1;
    private int lastSearchedStudentId = -1;
    // Index the physical S/C/E row-to-page mapping once per committed DB sequence.
    // Repeated searches reuse this index instead of rescanning kernel.pages for every row.
    private long rowPageIndexSequence = Long.MIN_VALUE;
    private java.util.Map<String, Integer> rowPageIndex = java.util.Map.of();
    private final TextField courseCode = new TextField();
    private final TextField courseTitle = new TextField();
    private final TextField courseCredits = new TextField("3");
    private final TextField enrollmentStudentId = new TextField();
    private final TextField enrollmentCourseId = new TextField();
    private final TextField enrollmentSemester = new TextField("2026-Semester-1");
    private final ComboBox<String> enrollmentGrade = new ComboBox<>();
    private final ComboBox<String> queryGrade = new ComboBox<>();
    private final ComboBox<String> queryJoinType = new ComboBox<>();
    private final Label joinResultSummary = body("Choose a join type and click Run SELECT + JOIN to display the result.");
    private final ComboBox<String> pageTableFilter = new ComboBox<>();
    private final TextField newGradeField = new TextField("A");

    // WAL-tab CRUD inputs: these mutate the same Student relation as the main CRUD tab.
    private final TextField walCrudStudentId = new TextField();
    private final TextField walCrudStudentName = new TextField();
    private final TextField walCrudStudentEmail = new TextField();

    private final TextArea transactionLog = logArea(11);
    private final TextArea concurrencyLog = logArea(15);
    private final TextArea recoveryLog = logArea(14);
    private final TextArea activityLog = logArea(8);

    // Selected-page details and page-buffer controls for the Database Pages tab
    private final TextArea selectedPageRecordsArea = logArea(9);
    private final TextArea selectedPageRawArea = logArea(9);
    private final Label selectedPageIdValue = detailValue("—");
    private final Label selectedPageTableValue = detailValue("—");
    private final Label selectedPageSizeValue = detailValue("—");
    private final Label selectedPageOffsetValue = detailValue("—");
    private final Label selectedPageRecordCountValue = detailValue("—");
    private final Label selectedPageLruStatusValue = detailValue("—");
    private final Label selectedPageHeaderValue = detailValue("Select a page row above to inspect its header and records.");
    private final Label lruBufferContentsLabel = body("page buffer is currently empty (0 / 32 pages cached).");
    private final Label pageLoadOutcomeLabel = body("Select a page in the table and click \"Load Selected Page into the page buffer\" to test a real cache request.");
    private Button loadSelectedPageButton;
    private Button loadAllPagesButton;
    private Button removeWorkerRowsButton;

    // Overview metric labels on the Database Pages tab
    private final Label pagesExplorerTotalMetric = metricValue("0");
    private final Label pagesExplorerPageSizeMetric = metricValue("4,096 B (4.0 KB)");
    private final Label pagesExplorerFileSizeMetric = metricValue("0 B (0.0 KB)");
    private final Label pagesExplorerBufferUsageMetric = metricValue("0 / 32 pages");
    private final Label pagesExplorerHitsMetric = metricValue("0");
    private final Label pagesExplorerMissesMetric = metricValue("0");

    // Compact page-read and cache metrics area on the Database Pages tab
    private final Label pagesMetricRequests = metricValue("0");
    private final Label pagesMetricHits = metricValue("0");
    private final Label pagesMetricMisses = metricValue("0");
    private final Label pagesMetricFileReads = metricValue("0");
    private final Label pagesMetricHitRate = metricValue("0.0%");
    private final Label pagesMetricEvictions = metricValue("0");
    private final Label pagesMetricBufferCap = metricValue("0 / 32 pages");

    private final Label studentsMetric = metricValue("0");
    private final Label coursesMetric = metricValue("0");
    private final Label enrollmentsMetric = metricValue("0");
    private final Label commitsMetric = metricValue("0");
    private final Label rollbacksMetric = metricValue("0");
    private final Label sequenceMetric = metricValue("0");
    private final Label lockCountMetric = metricValue("0");
    private final Label maxWaitMetric = metricValue("0");
    private final Label pageCountMetric = metricValue("0");
    private final Label cacheHitsMetric = metricValue("0");
    private final Label cacheMissesMetric = metricValue("0");
    private final Label fileReadsMetric = metricValue("0");
    private final Label evictionsMetric = metricValue("0");
    private final Label hitRateMetric = metricValue("0%");
    private final Label statusLabel = new Label("Starting KernelDB...");
    private Button acidCommitButton;
    private Button acidRollbackButton;
    private Button acidUniqueButton;
    private Timeline acidDemoTimeline;
    private Button concurrentButton;
    private Button fairnessButton;
    private Button pageRequestsButton;
    private Button invalidPageRequestButton;
    private Button pageBenchmarkButton;
    private Button systemBenchmarkButton;
    private Button captureMetricsButton;
    private Button exportMetricsButton;
    private Timeline systemMetricsTimeline;
    private final ExecutorService systemBenchmarkExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "kerneldb-system-benchmark"); thread.setDaemon(true); return thread;
    });
    private final List<SystemMetricSample> systemBenchmarkSamples = new CopyOnWriteArrayList<>();
    private final List<SystemMetricSample> systemMetricHistory = new ArrayList<>();
    private final Label systemCpuMetric = metricValue("Sampling…");
    private final Label processCpuMetric = metricValue("Sampling…");
    private final Label jvmHeapUsedMetric = metricValue("Sampling…");
    private final Label jvmHeapCommittedMetric = metricValue("Sampling…");
    private final Label jvmHeapMaxMetric = metricValue("Sampling…");
    private final Label jvmNonHeapMetric = metricValue("Sampling…");
    private final Label osMemoryUsedMetric = metricValue("Sampling…");
    private final Label liveThreadsMetric = metricValue("Sampling…");
    private final Label gcMetric = metricValue("Sampling…");
    private final TextArea systemBenchmarkLog = logArea(8);
    private XYChart.Series<Number, Number> systemCpuSeries;
    private XYChart.Series<Number, Number> processCpuSeries;
    private XYChart.Series<Number, Number> heapUsedSeries;
    private XYChart.Series<Number, Number> heapCommittedSeries;

    /** Immutable snapshot of a single 4 KB page inspected directly from kernel.pages. */
    private record InspectedPage(
            int pageId,
            String tableName,
            int recordCount,
            long byteOffset,
            int pageSize,
            boolean cached,
            String lruStatus,
            String lruPosition,
            String headerLine,
            List<String> decodedRecords,
            String rawPayloadPreview,
            int payloadBytes,
            int zeroPaddingBytes
    ) { }

    @Override
    public void start(Stage stage) throws Exception {
        primaryStage = stage;
        db = new KernelDatabase(Path.of("data"));
        db.seedDemoData();
        configureTables();
        configureInputs();

        BorderPane root = new BorderPane();
        root.setTop(buildHeader());
        root.setCenter(buildTabs());
        root.setBottom(buildStatusBar());
        root.setStyle("-fx-background-color: #0b1120; -fx-font-family: 'Segoe UI';");

        Scene scene = new Scene(root, 1440, 940);
        var sharedCss = getClass().getResource("/com/kerneldb/kerneldb.css");
        if (sharedCss != null) scene.getStylesheets().add(sharedCss.toExternalForm());
        stage.setTitle("KernelDB | OS–DBMS Transaction & Concurrency Lab");
        stage.setMinWidth(1120);
        stage.setMinHeight(780);
        stage.setScene(scene);
        stage.show();
        refreshAll();
        startSystemMetricsSampler();
        append(activityLog, "Application launched. " + db.lastRecoveryMessage());
        append(activityLog, "Data directory: " + db.dataDirectory());
        append(activityLog, "500-record CSV file: " + db.csvDatasetPath());
        append(transactionLog, "Ready. Use the buttons to run commit, rollback, consistency, and recovery experiments.");
        append(recoveryLog, "Persistent files are written under: " + db.dataDirectory());
        append(recoveryLog, "Files: academic_records_500.csv, students.csv, courses.csv, enrollments.csv, kernel.pages, kernel.wal, kernel.snapshot");
    }

    private Node buildHeader() {
        Label eyebrow = new Label("JAVA 21  •  JAVAFX  •  MAVEN  •  CUSTOM FILE-BACKED STORAGE + 500-RECORD CSV");
        eyebrow.setStyle("-fx-text-fill: #8ab4f8; -fx-font-size: 11px; -fx-font-weight: bold; -fx-letter-spacing: 1.1px;");
        Label title = new Label("KernelDB");
        title.setStyle("-fx-text-fill: #f1f5f9; -fx-font-size: 29px; -fx-font-weight: bold;");
        Label subtitle = new Label("OS–DBMS integrated storage engine  |  Transactions • Pages • Normalization • Concurrency • Recovery • Live System/JVM Metrics");
        subtitle.setStyle("-fx-text-fill: #aab7cf; -fx-font-size: 13px;");
        VBox left = new VBox(5, eyebrow, title, subtitle);

        HBox metrics = new HBox(9,
                metricCard("STUDENTS", studentsMetric), metricCard("COURSES", coursesMetric),
                metricCard("ENROLLMENTS", enrollmentsMetric), metricCard("COMMITS", commitsMetric),
                metricCard("ROLLBACKS", rollbacksMetric));
        metrics.setAlignment(Pos.CENTER_RIGHT);
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox top = new HBox(22, left, spacer, metrics);
        top.setAlignment(Pos.CENTER_LEFT);
        top.setPadding(new Insets(18, 22, 18, 22));
        top.setStyle("-fx-background-color: #111a2e; -fx-border-color: #26344d; -fx-border-width: 0 0 1 0;");
        return top;
    }

    private Node buildStatusBar() {
        statusLabel.setStyle("-fx-text-fill: #b8c7df; -fx-font-size: 11px;");
        HBox bar = new HBox(statusLabel);
        bar.setPadding(new Insets(8, 16, 8, 16));
        bar.setStyle("-fx-background-color: #111a2e; -fx-border-color: #26344d; -fx-border-width: 1 0 0 0;");
        return bar;
    }

    private TabPane buildTabs() {
        TabPane tabs = new TabPane();
        tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        tabs.getTabs().add(tab("Relations & CRUD", buildDataTab()));
        tabs.getTabs().add(tab("Database Pages", buildPagesTab()));
        tabs.getTabs().add(tab("Normalization & JOIN", buildNormalizationTab()));
        tabs.getTabs().add(tab("ACID Transaction Lab", buildTransactionTab()));
        tabs.getTabs().add(tab("Concurrency & Starvation", buildConcurrencyTab()));
        tabs.getTabs().add(tab("Algorithm & Deadlock Lab", buildAlgorithmDeadlockTab()));
        tabs.getTabs().add(tab("WAL Recovery & Metrics", buildRecoveryTab()));
        tabs.setStyle("-fx-background-color: #0b1120; -fx-tab-min-height: 38px;");
        return tabs;
    }

    private Tab tab(String title, Node content) {
        Tab tab = new Tab(title, content);
        tab.setClosable(false);
        return tab;
    }

    private Node buildDataTab() {
        Node intro = heading("Normalized academic database (500-record CSV dataset)",
                "Backed by data/academic_records_500.csv (500 students, 20 courses, 500 course enrollments), persistent table/CSV files, and 4 KB pages.");
        Button seedButton = button("Load / Reset 500-record CSV dataset", "#2459a9");
        seedButton.setOnAction(e -> runUiAction("Load 500-record CSV dataset", () -> {
            TransactionResult tr = db.reloadCsvDataset();
            logActivity("COMMIT " + tr.sequence() + ": loaded 500 records from academic_records_500.csv (" + tr.elapsedMillis() + " ms).");
            refreshAll();
        }));
        Button refresh = button("Refresh views", "#334155");
        refresh.setOnAction(e -> runUiAction("Refresh relation views", this::refreshAll));
        HBox topActions = new HBox(10, seedButton, refresh);

        studentName.setPromptText("Full name");
        studentEmail.setPromptText("Unique email");
        Button addStudent = button("Insert student", "#176a57");
        addStudent.setOnAction(e -> runUiAction("Insert student", () -> {
            String name = required(studentName.getText(), "Student name");
            String email = required(studentEmail.getText(), "Student email");
            TransactionResult tr = db.transact("Insert Student", List.of("student-email:" + email.toLowerCase(Locale.ROOT)), s -> {
                int id = s.nextStudentId();
                s.students().put(id, new Student(id, name, email.trim()));
            });
            append(activityLog, "COMMIT " + tr.sequence() + ": student inserted; " + tr.elapsedMillis() + " ms.");
            studentName.clear(); studentEmail.clear(); refreshAll();
        }));
        HBox studentForm = new HBox(8, studentName, studentEmail, addStudent);
        HBox.setHgrow(studentName, Priority.ALWAYS); HBox.setHgrow(studentEmail, Priority.ALWAYS);

        courseCode.setPromptText("Course code (e.g. CS310)");
        courseTitle.setPromptText("Course title");
        courseCredits.setPrefWidth(85);
        Button addCourse = button("Insert course", "#176a57");
        addCourse.setOnAction(e -> runUiAction("Insert course", () -> {
            String code = required(courseCode.getText(), "Course code");
            String title = required(courseTitle.getText(), "Course title");
            int credits = Integer.parseInt(courseCredits.getText().trim());
            TransactionResult tr = db.transact("Insert Course", List.of("course-code:" + code.toUpperCase(Locale.ROOT)), s -> {
                int id = s.nextCourseId(); s.courses().put(id, new Course(id, code.trim().toUpperCase(Locale.ROOT), title, credits));
            });
            append(activityLog, "COMMIT " + tr.sequence() + ": course inserted.");
            courseCode.clear(); courseTitle.clear(); refreshAll();
        }));
        HBox courseForm = new HBox(8, courseCode, courseTitle, courseCredits, addCourse);
        HBox.setHgrow(courseCode, Priority.SOMETIMES); HBox.setHgrow(courseTitle, Priority.ALWAYS);

        enrollmentStudentId.setPromptText("Student ID"); enrollmentStudentId.setPrefWidth(100);
        enrollmentCourseId.setPromptText("Course ID"); enrollmentCourseId.setPrefWidth(100);
        enrollmentSemester.setPromptText("Semester"); enrollmentSemester.setPrefWidth(170);
        enrollmentGrade.setItems(FXCollections.observableArrayList("A+", "A", "B+", "B", "C", "D", "F", "P", "I"));
        enrollmentGrade.setValue("A"); enrollmentGrade.setPrefWidth(90);
        Button addEnrollment = button("Register enrollment", "#176a57");
        addEnrollment.setOnAction(e -> runUiAction("Register enrollment", () -> {
            int sId = Integer.parseInt(enrollmentStudentId.getText().trim());
            int cId = Integer.parseInt(enrollmentCourseId.getText().trim());
            String semester = required(enrollmentSemester.getText(), "Semester");
            String grade = enrollmentGrade.getValue();
            TransactionResult tr = db.transact("Register Enrollment", List.of("course:" + cId, "student:" + sId), s -> {
                int id = s.nextEnrollmentId(); s.enrollments().put(id, new Enrollment(id, sId, cId, semester, grade));
            });
            append(activityLog, "COMMIT " + tr.sequence() + ": enrollment inserted after FK/unique validation.");
            refreshAll();
        }));
        HBox enrollmentForm = new HBox(8, enrollmentStudentId, enrollmentCourseId, enrollmentSemester, enrollmentGrade, addEnrollment);

        Button deleteStudent = button("Delete selected student + enrollments", "#9d3d44");
        deleteStudent.setOnAction(e -> runUiAction("Delete student", () -> {
            Student selected = studentTable.getSelectionModel().getSelectedItem();
            if (selected == null) throw new IllegalArgumentException("Select a student row first.");
            db.transact("Delete Student with cascade", List.of("student:" + selected.id()), s -> {
                s.students().remove(selected.id());
                s.enrollments().values().removeIf(en -> en.studentId() == selected.id());
            });
            append(activityLog, "Student " + selected.id() + " and dependent enrollment rows deleted atomically.");
            refreshAll();
        }));
        Button updateGrade = button("Update selected enrollment grade", "#8b6428");
        updateGrade.setOnAction(e -> runUiAction("Update enrollment grade", () -> {
            Enrollment selected = enrollmentTable.getSelectionModel().getSelectedItem();
            if (selected == null) throw new IllegalArgumentException("Select an enrollment row first.");
            String grade = required(newGradeField.getText(), "New grade").toUpperCase(Locale.ROOT);
            db.transact("Update Grade", List.of("enrollment:" + selected.id()), s -> {
                Enrollment old = s.enrollments().get(selected.id());
                if (old == null) throw new IllegalArgumentException("Enrollment no longer exists.");
                s.enrollments().put(old.id(), new Enrollment(old.id(), old.studentId(), old.courseId(), old.semester(), grade));
            });
            append(activityLog, "Grade changed in one validated transaction."); refreshAll();
        }));
        HBox maintenance = new HBox(8, deleteStudent, newGradeField, updateGrade);
        newGradeField.setPromptText("New grade"); newGradeField.setPrefWidth(90);

        configureStudentTable(); configureCourseTable(); configureEnrollmentTable();
        VBox studentsPanel = panel("STUDENT", studentForm, buildStudentLookupPanel(), studentTable);
        VBox coursesPanel = panel("COURSE", courseForm, courseTable);
        VBox enrollmentPanel = panel("ENROLLMENT", enrollmentForm, enrollmentTable, maintenance);
        VBox content = new VBox(14, intro, topActions, studentsPanel, coursesPanel, enrollmentPanel);
        content.setPadding(new Insets(18));
        return scrollable(content);
    }


    /** Student lookup shows the full relational profile and automatically fetches all related pages through the LRU. */
    private VBox buildStudentLookupPanel() {
        studentLookupId.setPromptText("Enter Student ID (e.g. 67)");
        studentLookupId.setPrefWidth(210);
        Button search = button("Search + Auto-Load into the page buffer", "#2459a9");
        search.setOnAction(e -> runUiAction("Search student and auto-load related LRU pages", () -> searchStudentById()));
        studentLookupId.setOnAction(e -> search.fire());

        loadStudentLookupPageButton = button("Access Again (test LRU hit)", "#176a57");
        loadStudentLookupPageButton.setDisable(true);
        loadStudentLookupPageButton.setOnAction(e -> runUiAction("Repeat student lookup through the page buffer", () -> {
            if (lastStudentLookupPageId < 0) throw new IllegalStateException("Search for an existing student first.");
            int currentInput = Integer.parseInt(required(studentLookupId.getText(), "Student ID").trim());
            if (lastSearchedStudentId != currentInput) {
                throw new IllegalStateException("Search the currently entered Student ID first.");
            }
            searchStudentById();
        }));

        HBox controls = new HBox(8, studentLookupId, search, loadStudentLookupPageButton);
        controls.setAlignment(Pos.CENTER_LEFT);
        Label note = body("Every successful search automatically loads the student's physical page plus all associated enrollment and course pages through the shared 32-page LRU manager. The first access normally shows CACHE MISS / FileChannel read; searching the same student again normally shows CACHE HIT when those pages remain in the buffer. The profile below includes enrollment IDs, course IDs/titles/codes/credits, semester, and grade.");
        note.setWrapText(true);
        studentLookupResult.setWrapText(true);
        studentLookupResult.setMinHeight(160);
        return panel("SEARCH STUDENT BY ID — FULL PROFILE + AUTOMATIC LRU CACHE", controls, studentLookupResult, note);
    }

    private void searchStudentById() throws Exception {
        String input = required(studentLookupId.getText(), "Student ID").trim();
        final int studentId;
        try {
            studentId = Integer.parseInt(input);
            if (studentId <= 0) throw new NumberFormatException("non-positive");
        } catch (NumberFormatException ex) {
            lastStudentLookupPageId = -1;
            lastSearchedStudentId = -1;
            loadStudentLookupPageButton.setDisable(true);
            setStudentLookupResult("INVALID STUDENT ID — enter a positive whole number, such as 67.", false);
            return;
        }

        lastSearchedStudentId = studentId;
        DatabaseState snapshot = db.readSnapshot();
        Student student = snapshot.students().get(studentId);
        if (student == null) {
            lastStudentLookupPageId = -1;
            loadStudentLookupPageButton.setDisable(true);
            setStudentLookupResult("STUDENT NOT FOUND — Student ID " + studentId + " does not exist in the current Student table.", false);
            append(activityLog, now() + " | Student ID search: " + studentId + " -> NOT FOUND.");
            return;
        }

        int studentPageId = findRowPageOnDisk('S', studentId);
        if (studentPageId < 0) {
            lastStudentLookupPageId = -1;
            loadStudentLookupPageButton.setDisable(true);
            setStudentLookupResult("STUDENT EXISTS — ID: " + student.id() + " | Name: " + student.name()
                    + " | Email: " + student.email()
                    + "\nPAGE LOOKUP WARNING — the student exists in the live table, but its row was not found in data/kernel.pages.", false);
            return;
        }

        lastStudentLookupPageId = studentPageId;
        loadStudentLookupPageButton.setDisable(false);
        List<Enrollment> studentEnrollments = snapshot.enrollments().values().stream()
                .filter(en -> en.studentId() == studentId)
                .sorted(java.util.Comparator.comparingInt(Enrollment::id)).toList();
        java.util.LinkedHashSet<Integer> relatedPageIds = new java.util.LinkedHashSet<>();
        java.util.LinkedHashMap<Integer, String> pageDescriptions = new java.util.LinkedHashMap<>();
        relatedPageIds.add(studentPageId);
        pageDescriptions.put(studentPageId, "STUDENT row " + studentId);
        for (Enrollment enrollment : studentEnrollments) {
            int enrollmentPage = findRowPageOnDisk('E', enrollment.id());
            if (enrollmentPage >= 0) {
                relatedPageIds.add(enrollmentPage);
                pageDescriptions.putIfAbsent(enrollmentPage, "ENROLLMENT row(s), including " + enrollment.id());
            }
            int coursePage = findRowPageOnDisk('C', enrollment.courseId());
            if (coursePage >= 0) {
                relatedPageIds.add(coursePage);
                pageDescriptions.putIfAbsent(coursePage, "COURSE row " + enrollment.courseId());
            }
        }

        // This is the important cache behavior: each search requests the actual pages through the page-buffer API.
        // Repeating the same search should hit the cache until one of those pages is evicted or the file changes.
        int requestHits = 0;
        int requestMisses = 0;
        long lruAccessStarted = System.nanoTime();
        List<String> cacheDetails = new ArrayList<>();
        for (int relatedPageId : relatedPageIds) {
            boolean wasCached = db.isPageCached(relatedPageId);
            db.requestPage(relatedPageId);
            if (wasCached) requestHits++; else requestMisses++;
            boolean remainsCached = db.isPageCached(relatedPageId);
            String access = wasCached ? "CACHE HIT (served from LRU; moved to MRU)" : "CACHE MISS (loaded from kernel.pages)";
            cacheDetails.add("  • Page " + relatedPageId + " — " + pageDescriptions.get(relatedPageId)
                    + " — " + access + (remainsCached ? " — currently cached" : " — evicted by buffer capacity"));
        }
        double lruAccessMillis = (System.nanoTime() - lruAccessStarted) / 1_000_000.0;

        StringBuilder result = new StringBuilder();
        result.append("STUDENT FOUND — ID: ").append(student.id())
                .append("\nName: ").append(student.name())
                .append("\nEmail: ").append(student.email())
                .append("\n\nENROLLMENTS / COURSES — ").append(studentEnrollments.size()).append(" enrollment(s)");
        if (studentEnrollments.isEmpty()) {
            result.append("\nNo enrollment records are currently linked to this student.");
        } else {
            for (int i = 0; i < studentEnrollments.size(); i++) {
                Enrollment enrollment = studentEnrollments.get(i);
                Course course = snapshot.courses().get(enrollment.courseId());
                result.append("\n\nEnrollment ID: ").append(enrollment.id())
                        .append(" | Student ID: ").append(enrollment.studentId())
                        .append(" | Course ID: ").append(enrollment.courseId())
                        .append("\nSemester: ").append(enrollment.semester())
                        .append(" | Grade: ").append(enrollment.grade());
                if (course == null) {
                    result.append("\nCourse record: NOT FOUND (foreign-key consistency warning)");
                } else {
                    result.append("\nCourse title: ").append(course.title())
                            .append(" | Course code: ").append(course.code())
                            .append(" | Credits: ").append(course.credits());
                }
            }
        }
        result.append("\n\nPHYSICAL PAGE LOCATION — Student page ID: ").append(studentPageId)
                .append(" | Byte offset: ").append((long) studentPageId * PageBufferManager.PAGE_SIZE).append(" bytes")
                .append("\n\nAUTOMATIC LRU ACCESS — Requested ").append(relatedPageIds.size()).append(" distinct student/enrollment/course page(s).")
                .append("\nThis search: ").append(requestHits).append(" cache hit(s), ").append(requestMisses).append(" cache miss(es).")
                .append("\nLRU page-access time: ").append(String.format(Locale.ROOT, "%.3f ms", lruAccessMillis))
                .append(" (measured for buffer page requests only; normal OS scheduling can affect timings).");
        for (String detail : cacheDetails) result.append("\n").append(detail);
        result.append("\n\nRepeat this search (or click ‘Access Again’) to demonstrate faster cache hits while these pages remain in the 32-page page buffer.");
        boolean studentPageCached = db.isPageCached(studentPageId);
        setStudentLookupResult(result.toString(), studentPageCached);
        append(activityLog, now() + " | Student ID search: " + studentId + " found; auto-requested pages=" + relatedPageIds
                + " | this lookup hits=" + requestHits + ", misses=" + requestMisses + ".");
        refreshAll();
    }

    /** Finds the actual zero-based physical page holding an encoded S/C/E row without touching LRU metrics. */
    private int findRowPageOnDisk(char rowType, int rowId) throws IOException {
        long currentSequence = db.currentSequence();
        if (rowPageIndexSequence != currentSequence) {
            java.util.Map<String, Integer> rebuilt = new java.util.LinkedHashMap<>();
            int pages = db.pageMetrics().pagesOnDisk();
            for (int pageId = 0; pageId < pages; pageId++) {
                String page = new String(db.inspectPageOnDisk(pageId), StandardCharsets.UTF_8);
                for (String line : page.split("\\R")) {
                    if (line.length() < 3 || line.charAt(1) != '\t') continue;
                    int secondTab = line.indexOf('\t', 2);
                    if (secondTab < 0) continue;
                    String type = line.substring(0, 1);
                    if (!type.equals("S") && !type.equals("C") && !type.equals("E")) continue;
                    String id = line.substring(2, secondTab);
                    rebuilt.putIfAbsent(type + ":" + id, pageId);
                }
            }
            rowPageIndex = java.util.Map.copyOf(rebuilt);
            rowPageIndexSequence = currentSequence;
        }
        return rowPageIndex.getOrDefault(rowType + ":" + rowId, -1);
    }

    private void setStudentLookupResult(String message, boolean cached) {
        studentLookupResult.setText(message);
        String textColor = (message.startsWith("STUDENT EXISTS") || message.startsWith("STUDENT FOUND"))
                ? (cached ? "#4ade80" : "#fbbf24") : "#f87171";
        studentLookupResult.setStyle("-fx-font-size: 12px; -fx-font-weight: bold; -fx-text-fill: " + textColor + ";");
    }

    /**
     * Builds the "Database Pages" tab for inspecting data/kernel.pages, the 500-record CSV dataset,
     * and the 32-page page buffer. Table population and row selection use db.inspectPageOnDisk(pageId)
     * so simply viewing pages never inflates page-request, hit, miss, or FileChannel read metrics.
     */
    private Node buildPagesTab() {
        Node intro = heading("Database Page Explorer (500-Record CSV → 4 KB Pages)",
                "Inspect the fixed-size page images stored in kernel.pages. View page IDs, table ownership, stored records, file offsets, and LRU-buffer residency.");

        Label architectureNote = body(
                "How the 500-record CSV maps to pages: data/academic_records_500.csv (plus students.csv, courses.csv, enrollments.csv) "
                + "holds 500 Students, 20 Courses, and 500 Course Enrollments. StorageManager.persistPages() packs up to 8 rows into each "
                + "fixed 4,096-byte (4 KB) page in data/kernel.pages (63 STUDENT pages + 3 COURSE pages + 63 ENROLLMENT pages = 129 pages total). "
                + "Regular relation screens browse the in-memory DatabaseState, while this tab inspects kernel.pages directly without altering cache metrics.");
        VBox noteBox = new VBox(4, subheading("How the 500-Record CSV & Page Storage Connect to KernelDB"), architectureNote);
        noteBox.setPadding(new Insets(12, 14, 12, 14));
        noteBox.setStyle(cardStyle());

        // Section A: Live overview metric cards
        HBox overviewCards = new HBox(10,
                metricCard("TOTAL PAGES ON DISK", pagesExplorerTotalMetric),
                metricCard("PAGE SIZE", pagesExplorerPageSizeMetric),
                metricCard("TOTAL PAGE-FILE SIZE", pagesExplorerFileSizeMetric),
                metricCard("LRU BUFFER USAGE", pagesExplorerBufferUsageMetric),
                metricCard("CURRENT CACHE HITS", pagesExplorerHitsMetric),
                metricCard("CURRENT CACHE MISSES", pagesExplorerMissesMetric));
        overviewCards.setAlignment(Pos.CENTER_LEFT);

        // Section D: Page controls + LRU-buffer contents
        Button refreshPagesButton = button("Refresh Pages", "#2459a9");
        refreshPagesButton.setOnAction(e -> runUiAction("Refresh pages", () -> {
            refreshAll();
            pageLoadOutcomeLabel.setText(now() + " | Refreshed kernel.pages metadata and page buffer state (metrics unchanged).");
            pageLoadOutcomeLabel.setStyle("-fx-font-size: 12px; -fx-text-fill: #b8c7df;");
        }));

        loadSelectedPageButton = button("Load Selected Page into the page buffer", "#176a57");
        loadSelectedPageButton.setDisable(true);
        loadSelectedPageButton.setOnAction(e -> runUiAction("Load selected page into the page buffer", () -> {
            InspectedPage selected = pageExplorerTable.getSelectionModel().getSelectedItem();
            if (selected == null) {
                throw new IllegalArgumentException("Select a page row in the table first.");
            }
            int pageId = selected.pageId();
            boolean wasCachedBeforeRequest = db.isPageCached(pageId);
            db.requestPage(pageId);
            String outcome = wasCachedBeforeRequest ? "CACHE HIT" : "CACHE MISS";
            String detail = wasCachedBeforeRequest
                    ? outcome + " — Page " + pageId + " (" + selected.tableName() + ") was already in the page buffer and is now Most Recently Used (MRU)."
                    : outcome + " — Page " + pageId + " (" + selected.tableName() + ", offset " + selected.byteOffset() + " B) was absent and loaded via FileChannel into the page buffer.";
            pageLoadOutcomeLabel.setText(now() + " | " + detail);
            pageLoadOutcomeLabel.setStyle(wasCachedBeforeRequest
                    ? "-fx-font-size: 12px; -fx-font-weight: bold; -fx-text-fill: #4ade80;"
                    : "-fx-font-size: 12px; -fx-font-weight: bold; -fx-text-fill: #fbbf24;");
            append(recoveryLog, now() + " | Page Explorer requestPage(" + pageId + ") -> " + detail);
            logActivity("Page Explorer requestPage(" + pageId + ") -> " + outcome);
            refreshAll();
        }));

        loadAllPagesButton = button("Load ALL Pages through the page buffer", "#176a57");
        loadAllPagesButton.setOnAction(e -> runUiAction("Load all pages through the page buffer", () -> {
            PageBufferManager.Metrics before = db.pageMetrics();
            int pages = before.pagesOnDisk();
            if (pages == 0) throw new IllegalStateException("No pages exist in data/kernel.pages. Reload the CSV dataset first.");
            for (int pageId = 0; pageId < pages; pageId++) db.requestPage(pageId);
            PageBufferManager.Metrics after = db.pageMetrics();
            String detail = "Scanned " + pages + " / " + pages + " pages through the actual page-buffer API. Requests added=" + pages
                    + ", hits=" + (after.hits()-before.hits()) + ", misses=" + (after.misses()-before.misses())
                    + ", file-page reads=" + (after.filePageReads()-before.filePageReads()) + ", evictions=" + (after.evictions()-before.evictions())
                    + ". Buffer capacity=" + after.capacity() + "; resident pages=" + after.pagesInBuffer() + "/" + after.capacity()
                    + ". It cannot hold all " + pages + " pages simultaneously; the most-recently-used " + after.capacity() + " remain cached.";
            pageLoadOutcomeLabel.setText(now() + " | " + detail);
            pageLoadOutcomeLabel.setStyle("-fx-font-size: 12px; -fx-font-weight: bold; -fx-text-fill: #8ab4f8;");
            append(recoveryLog, now() + " | LOAD ALL PAGES: " + detail);
            logActivity("Loaded all " + pages + " pages through the page buffer; final residency " + after.pagesInBuffer() + "/" + after.capacity() + ".");
            refreshAll();
        }));

        Button reloadCsvButton = button("Reload 500-Record CSV Dataset", "#8b6428");
        reloadCsvButton.setOnAction(e -> runUiAction("Reload 500-record CSV dataset", () -> {
            TransactionResult tr = db.reloadCsvDataset();
            refreshAll();
            pageLoadOutcomeLabel.setText(now() + " | Loaded 500 student-course-enrollment records from academic_records_500.csv into 129 pages (seq=" + tr.sequence() + ").");
            pageLoadOutcomeLabel.setStyle("-fx-font-size: 12px; -fx-font-weight: bold; -fx-text-fill: #8ab4f8;");
        }));

        pageTableFilter.setItems(FXCollections.observableArrayList(
                "All Pages", "STUDENT Pages", "COURSE Pages", "ENROLLMENT Pages", "Cached in LRU Only"));
        pageTableFilter.setValue("All Pages");
        pageTableFilter.setOnAction(e -> applyPageTableFilter(null));

        Label filterLabel = body("Filter table:");
        HBox controlButtons = new HBox(8, refreshPagesButton, loadSelectedPageButton, loadAllPagesButton, reloadCsvButton, filterLabel, pageTableFilter);
        controlButtons.setAlignment(Pos.CENTER_LEFT);
        controlButtons.setMinHeight(42);

        VBox lruBox = new VBox(6,
                sectionHeader("PAGE-BUFFER CONTENTS (LEAST RECENTLY USED → MOST RECENTLY USED)"),
                lruBufferContentsLabel);
        lruBox.setPadding(new Insets(10, 12, 10, 12));
        lruBox.setStyle("-fx-background-color: #0d1627; -fx-border-color: #26344d; -fx-border-radius: 7; -fx-background-radius: 7;");

        VBox controlsPanel = panel("PAGE & LRU BUFFER CONTROLS", controlButtons, pageLoadOutcomeLabel, lruBox);

        // Section B: Actual database-page table
        configurePageExplorerTable();
        Label tableHint = body("Click any page row below (0 to 128) to inspect its 8 records. Use 'Filter table' above to jump directly to STUDENT, COURSE, or ENROLLMENT pages.");
        VBox tablePanel = panel("PAGES IN DATA/KERNEL.PAGES (GENERATED FROM 500-RECORD CSV)", tableHint, pageExplorerTable);

        // Section C: Selected-page details
        GridPane detailGrid = new GridPane();
        detailGrid.setHgap(14);
        detailGrid.setVgap(8);
        ColumnConstraints dc1 = new ColumnConstraints(); dc1.setPercentWidth(33.33);
        ColumnConstraints dc2 = new ColumnConstraints(); dc2.setPercentWidth(33.33);
        ColumnConstraints dc3 = new ColumnConstraints(); dc3.setPercentWidth(33.34);
        detailGrid.getColumnConstraints().addAll(dc1, dc2, dc3);
        detailGrid.add(detailCell("SELECTED PAGE ID", selectedPageIdValue), 0, 0);
        detailGrid.add(detailCell("TABLE NAME", selectedPageTableValue), 1, 0);
        detailGrid.add(detailCell("PAGE SIZE", selectedPageSizeValue), 2, 0);
        detailGrid.add(detailCell("BYTE OFFSET (pageId × 4096)", selectedPageOffsetValue), 0, 1);
        detailGrid.add(detailCell("ROW RECORD COUNT", selectedPageRecordCountValue), 1, 1);
        detailGrid.add(detailCell("LRU BUFFER RESIDENCY", selectedPageLruStatusValue), 2, 1);

        VBox headerBox = new VBox(4,
                sectionHeader("PAGE HEADER (TAB-SEPARATED ON DISK)"),
                selectedPageHeaderValue);
        headerBox.setPadding(new Insets(9, 12, 9, 12));
        headerBox.setStyle("-fx-background-color: #0d1627; -fx-border-color: #26344d; -fx-border-radius: 7; -fx-background-radius: 7;");

        VBox decodedBox = new VBox(6,
                sectionHeader("DECODED HUMAN-READABLE RECORDS ON THIS PAGE (UTF-8)"),
                selectedPageRecordsArea);
        VBox rawBox = new VBox(6,
                sectionHeader("CSV ROWS & ON-DISK PAYLOAD PREVIEW FOR THIS PAGE"),
                selectedPageRawArea);
        HBox.setHgrow(decodedBox, Priority.ALWAYS);
        HBox.setHgrow(rawBox, Priority.ALWAYS);
        decodedBox.setPrefWidth(640);
        rawBox.setPrefWidth(520);
        HBox recordsSplit = new HBox(12, decodedBox, rawBox);

        VBox detailsPanel = panel("SELECTED PAGE DETAILS", detailGrid, headerBox, recordsSplit);

        // Section E: Page-read and cache metrics
        GridPane pageMetricsGrid = new GridPane();
        pageMetricsGrid.setHgap(10);
        pageMetricsGrid.setVgap(10);
        pageMetricsGrid.getColumnConstraints().addAll(
                new ColumnConstraints(185), new ColumnConstraints(170), new ColumnConstraints(170),
                new ColumnConstraints(205), new ColumnConstraints(170), new ColumnConstraints(170),
                new ColumnConstraints(210));
        pageMetricsGrid.add(metricCard("PAGE REQUESTS", pagesMetricRequests), 0, 0);
        pageMetricsGrid.add(metricCard("CACHE HITS", pagesMetricHits), 1, 0);
        pageMetricsGrid.add(metricCard("CACHE MISSES", pagesMetricMisses), 2, 0);
        pageMetricsGrid.add(metricCard("FILECHANNEL PAGE READS", pagesMetricFileReads), 3, 0);
        pageMetricsGrid.add(metricCard("CACHE HIT RATE", pagesMetricHitRate), 4, 0);
        pageMetricsGrid.add(metricCard("PAGE EVICTIONS", pagesMetricEvictions), 5, 0);
        pageMetricsGrid.add(metricCard("BUFFER / CAPACITY", pagesMetricBufferCap), 6, 0);

        Label metricsExplanation = body(
                "A cache hit means the requested page was already in the in-memory page buffer. "
                + "A cache miss requires loading the page through the page-buffer API. "
                + "FileChannel page-read counts are application-level file-page reads, not measurements of physical disk-device operations.");
        Label metricsCaveat = body(
                "Performance note: With 500 records (129 pages on disk) and a 32-page page buffer capacity, sequential scans across all 129 pages "
                + "demonstrate real LRU evictions when more than 32 distinct pages are loaded. Caching performance depends on workload locality and buffer capacity.");
        VBox metricsPanel = panel("PAGE-READ & BUFFER CACHE METRICS", pageMetricsGrid, metricsExplanation, metricsCaveat);

        VBox content = new VBox(14, intro, overviewCards, noteBox, controlsPanel, tablePanel, detailsPanel, metricsPanel);
        content.setPadding(new Insets(18));
        return scrollable(content);
    }

    private Node buildNormalizationTab() {
        Node intro = heading("Normalization & relational algebra", "The schema is decomposed to reduce duplication and protect relationships with keys and constraints.");
        GridPane schemaCards = new GridPane(); schemaCards.setHgap(12); schemaCards.setVgap(12);
        schemaCards.getColumnConstraints().addAll(new ColumnConstraints(350), new ColumnConstraints(350), new ColumnConstraints(450));
        schemaCards.add(schemaCard("STUDENT", "student_id  PRIMARY KEY\nname\nemail  UNIQUE", "Functional dependency: student_id → name, email"), 0, 0);
        schemaCards.add(schemaCard("COURSE", "course_id  PRIMARY KEY\ncourse_code  UNIQUE\ntitle, credits", "Functional dependency: course_id → course_code, title, credits"), 1, 0);
        schemaCards.add(schemaCard("ENROLLMENT", "enrollment_id  PRIMARY KEY\nstudent_id  FOREIGN KEY\ncourse_id  FOREIGN KEY\nsemester, grade\nUNIQUE(student_id, course_id, semester)", "Relationship attributes belong to the association, not duplicated student/course rows."), 2, 0);

        VBox theory = new VBox(7,
                subheading("Why this design is normalized"),
                body("1NF: every stored field is a single value; courses are not kept in repeating columns such as course_1, course_2, course_3."),
                body("2NF: Enrollment facts depend on the complete student-course-semester relationship; student names and course titles are stored in their own relations."),
                body("3NF: non-key student attributes depend on Student's key; course details depend on Course's key, avoiding transitive duplication in Enrollment."),
                body("Integrity rules: primary keys identify rows, unique email/course-code rules prevent duplicates, and foreign keys stop orphan enrollments."));
        theory.setPadding(new Insets(15)); theory.setStyle(cardStyle());

        queryGrade.setItems(FXCollections.observableArrayList("All grades", "A+", "A", "B+", "B", "C", "D", "F", "P", "I"));
        queryGrade.setValue("All grades");
        queryJoinType.setItems(FXCollections.observableArrayList("INNER JOIN", "LEFT OUTER JOIN", "RIGHT OUTER JOIN", "FULL OUTER JOIN", "CROSS JOIN"));
        queryJoinType.setValue("INNER JOIN"); queryJoinType.setPrefWidth(190);
        Button runJoin = button("Run SELECT + JOIN", "#2459a9");
        runJoin.setOnAction(e -> runUiAction("Run relational JOIN", () -> {
            String g = "All grades".equals(queryGrade.getValue()) ? "" : queryGrade.getValue();
            String joinType = queryJoinType.getValue() == null ? "INNER JOIN" : queryJoinType.getValue();
            joinRows.setAll(db.joinedEnrollments(g, joinType));
            joinResultSummary.setText(joinType + " returned " + joinRows.size() + " rows. "
                    + ("CROSS JOIN".equals(joinType) ? "This is the Cartesian product of students × courses; grade filter does not apply." : "Grade filter: " + (g.isBlank() ? "All grades" : g) + ".")
                    + " Unmatched outer-join columns display NULL.");
            append(activityLog, "Relational query ran: " + joinType + " across Student, Enrollment, Course"
                    + (g.isBlank() ? "" : " with grade filter='" + g + "'") + "; " + joinRows.size() + " rows.");
        }));
        HBox queryControls = new HBox(10, new Label("Join type:"), queryJoinType, new Label("Grade filter:"), queryGrade, runJoin);
        queryControls.setAlignment(Pos.CENTER_LEFT);
        configureJoinTable();
        VBox queryPanel = panel("QUERY RESULT: SELECTED JOIN TYPE", queryControls, joinResultSummary, joinTable);
        VBox content = new VBox(14, intro, schemaCards, theory, queryPanel);
        content.setPadding(new Insets(18));
        runJoin.fire();
        return scrollable(content);
    }

    private Node buildTransactionTab() {
        Node intro = heading("ACID transaction lab", "Run controlled experiments that commit valid state or discard invalid state before persistence.");
        GridPane acidGrid = new GridPane(); acidGrid.setHgap(12); acidGrid.setVgap(12);
        acidGrid.add(acidCard("ATOMICITY", "Multiple changes are staged together. If any constraint fails, none of that candidate state is committed."), 0, 0);
        acidGrid.add(acidCard("CONSISTENCY", "Primary keys, unique emails/course codes, foreign keys, credits, grades, and enrollment uniqueness are validated before commit."), 1, 0);
        acidGrid.add(acidCard("ISOLATION", "Resource locks plus a fair read/write state lock protect concurrent state changes and readers."), 0, 1);
        acidGrid.add(acidCard("DURABILITY", "The WAL commit record is forced to disk before the table snapshots are replaced."), 1, 1);
        ColumnConstraints c1 = new ColumnConstraints(); c1.setPercentWidth(50);
        ColumnConstraints c2 = new ColumnConstraints(); c2.setPercentWidth(50);
        acidGrid.getColumnConstraints().addAll(c1, c2);

        acidCommitButton = button("Run valid multi-table COMMIT", "#176a57");
        acidCommitButton.setOnAction(e -> startAcidCommitLiveDemo());
        acidRollbackButton = button("Run AUTO-COMMIT / ROLLBACK test", "#9d3d44");
        acidRollbackButton.setOnAction(e -> startAcidRollbackLiveDemo());
        acidUniqueButton = button("Trigger UNIQUE constraint failure", "#8b6428");
        acidUniqueButton.setOnAction(e -> startAcidUniqueLiveDemo());
        Button clearLog = button("Clear debug log", "#334155"); clearLog.setOnAction(e -> runUiAction("Clear transaction lab log", () -> { transactionLog.clear(); append(activityLog, "ACID transaction debug log cleared from the GUI. Database rows, page file and WAL were not intentionally changed."); }));
        HBox actions = new HBox(10, acidCommitButton, acidRollbackButton, acidUniqueButton, clearLog);

        VBox twoPhase = new VBox(6, subheading("Locking protocol used by KernelDB"),
                body("1. A transaction declares resource keys (for example student:4 or course:2)."),
                body("2. All requested locks are acquired in sorted key order, preventing circular-wait deadlocks for these declared locks."),
                body("3. Locks are retained through validation and commit, then released in reverse order (strict 2PL style)."),
                body("4. A fair lock queue reduces barging. Fairness helps with starvation risk but does not promise that every thread always completes within a fixed time."));
        twoPhase.setPadding(new Insets(14)); twoPhase.setStyle(cardStyle());
        VBox content = new VBox(14, intro, acidGrid, actions, twoPhase, sectionHeader("TRANSACTION EVENT LOG"), transactionLog);
        content.setPadding(new Insets(18));
        return scrollable(content);
    }

    private Node buildConcurrencyTab() {
        Node intro = heading("Concurrency, locking & starvation", "Use real Java background threads. The lab reports measured outcomes rather than pre-filled sample numbers.");
        concurrentButton = button("Run 4 workers (60 linked Student/Course/Enrollment writes)", "#2459a9");
        concurrentButton.setOnAction(e -> runConcurrentDatabaseTest());
        fairnessButton = button("Compare fair vs non-fair lock", "#8b6428");
        fairnessButton.setOnAction(e -> runFairnessTest());
        pageRequestsButton = button("Run 4 random page-request workers", "#176a57");
        pageRequestsButton.setOnAction(e -> runConcurrentPageRequestTest());
        invalidPageRequestButton = button("Test invalid page request (expected failure)", "#9d3d44");
        invalidPageRequestButton.setOnAction(e -> runInvalidPageRequestTest());
        removeWorkerRowsButton = button("Remove worker-demo rows (manual)", "#9d3d44");
        removeWorkerRowsButton.setOnAction(e -> runUiAction("Remove worker-demo rows", () -> {
            final int[] removed = {0, 0, 0};
            db.transact("Remove worker demo rows", List.of("maintenance:worker-demo-cleanup"),
                    "DELETE worker-demo Students, dependent Enrollments, and worker-demo Courses", state -> {
                java.util.Set<Integer> workerStudentIds = new java.util.HashSet<>();
                state.students().values().stream().filter(st -> st.email().startsWith("worker.demo."))
                        .forEach(st -> workerStudentIds.add(st.id()));
                java.util.Set<Integer> workerCourseIds = new java.util.HashSet<>();
                state.courses().values().stream().filter(course -> course.code().startsWith("WDEMO-"))
                        .forEach(course -> workerCourseIds.add(course.id()));
                removed[1] = (int) state.enrollments().values().stream()
                        .filter(en -> workerStudentIds.contains(en.studentId()) || workerCourseIds.contains(en.courseId())).count();
                state.enrollments().values().removeIf(en -> workerStudentIds.contains(en.studentId()) || workerCourseIds.contains(en.courseId()));
                removed[0] = workerStudentIds.size();
                state.students().keySet().removeIf(workerStudentIds::contains);
                removed[2] = workerCourseIds.size();
                state.courses().keySet().removeIf(workerCourseIds::contains);
            });
            refreshAll();
            append(concurrencyLog, now() + " | MANUAL CLEANUP: removed " + removed[0] + " worker-demo Students, "
                    + removed[2] + " worker-demo Courses, and " + removed[1] + " dependent Enrollments. No worker rows are removed automatically.");
        }));
        FlowPane actions = new FlowPane(8, 8, concurrentButton, pageRequestsButton, fairnessButton, invalidPageRequestButton, removeWorkerRowsButton);
        VBox concepts = new VBox(7,
                subheading("What the buttons prove"),
                body("Database workers: four independent Java threads run 60 atomic three-table transactions. Each successful transaction inserts one Student, one uniquely coded Course, and one Enrollment linking them—60 rows in each relation (up to 180 inserted relational rows). Tagged records remain persisted; manual cleanup removes the tagged students, courses, and their enrollments together."),
                body("Page-request workers: four Java threads choose page indexes from the real 4 KB kernel.pages file and request them through the shared 32-page page buffer. Repeated requests can be cache hits; a miss reads that page through FileChannel."),
                body("Fairness experiment: the same number of workers repeatedly compete for one critical-section lock. The app measures each worker's completed operations and observed wait times for fair and non-fair ReentrantLock configurations."),
                body("Starvation: a thread is starved when it waits indefinitely or is repeatedly denied a needed resource while others progress. A short lab measures fairness symptoms; it cannot prove that starvation is impossible in all schedules."),
                body("Deadlock control: KernelDB acquires declared resource locks in sorted order and releases them after commit, removing circular-wait among those locks."));
        concepts.setPadding(new Insets(14)); concepts.setStyle(cardStyle());
        VBox content = new VBox(14, intro, actions, concepts, sectionHeader("LIVE EXPERIMENT OUTPUT"), concurrencyLog);
        content.setPadding(new Insets(18));
        return scrollable(content);
    }


    /** New Phase-III comparison and deadlock lab. The live storage engine continues using its proven page buffer. */
    private Node buildAlgorithmDeadlockTab() {
        Node intro = heading("Algorithm comparison & deadlock laboratory",
                "Compare five page-replacement strategies on an identical workload, then safely demonstrate JVM deadlock detection and recovery.");
        ComboBox<String> livePolicy = new ComboBox<>(FXCollections.observableArrayList("LRU", "FIFO", "LFU", "MRU"));
        livePolicy.setValue(db.pageReplacementPolicy().name());
        Label livePolicyStatus = body("Live buffer policy: " + livePolicy.getValue() + " (32-page production buffer)");
        Button applyLivePolicy = button("Apply to actual buffer manager", "#176a57");
        applyLivePolicy.setOnAction(ev -> {
            try {
                db.setPageReplacementPolicy(PageBufferManager.Policy.valueOf(livePolicy.getValue()));
                livePolicyStatus.setText("Live buffer policy: " + livePolicy.getValue() + " | Buffer cleared; metrics reset for a fair new run.");
                refreshAll();
                logActivity("Actual page buffer policy changed to " + livePolicy.getValue());
            } catch (Exception ex) { livePolicyStatus.setText("Could not change policy: " + ex.getMessage()); }
        });
        HBox livePolicyRow = new HBox(10, new VBox(5, body("LIVE BUFFER POLICY"), livePolicy), applyLivePolicy);
        livePolicyRow.setAlignment(Pos.BOTTOM_LEFT);
        TextField references = new TextField("1, 2, 3, 4, 1, 2, 5, 1, 2, 3, 4, 5");
        references.setPrefWidth(520);
        TextField frames = new TextField("3");
        frames.setPrefWidth(70);
        TextArea algorithmOutput = logArea(17);
        CategoryAxis policyAxis = new CategoryAxis();
        NumberAxis faultAxis = new NumberAxis();
        policyAxis.setLabel("Replacement policy");
        faultAxis.setLabel("Page misses");
        BarChart<String, Number> faultChart = new BarChart<>(policyAxis, faultAxis);
        faultChart.setTitle("Page misses by replacement policy");
        faultChart.setLegendVisible(false);
        faultChart.setAnimated(false);
        faultChart.setPrefHeight(260);
        Button compare = button("Run all 5 algorithms", "#2563a8");
        compare.setOnAction(e -> {
            try {
                List<Integer> refs = new ArrayList<>();
                for (String token : references.getText().trim().split("[,\\s]+")) {
                    if (!token.isBlank()) refs.add(Integer.parseInt(token));
                }
                if (refs.isEmpty()) throw new IllegalArgumentException("Enter at least one page number.");
                int capacity = Integer.parseInt(frames.getText().trim());
                List<PageReplacementSimulator.Result> results = PageReplacementSimulator.compare(refs, capacity);
                StringBuilder out = new StringBuilder("SAME WORKLOAD FOR EVERY POLICY\n")
                        .append("Reference string: ").append(refs).append("\nFrame capacity: ").append(capacity)
                        .append("\n\n");
                out.append(String.format(Locale.ROOT, "%-10s %8s %8s %10s %10s%n", "POLICY", "HITS", "MISSES", "EVICTIONS", "HIT RATE"));
                out.append("------------------------------------------------------------\n");
                for (var r : results) out.append(String.format(Locale.ROOT, "%-10s %8d %8d %10d %9.2f%%%n",
                        r.policy(), r.hits(), r.misses(), r.evictions(), r.hitRatePercent()));
                out.append("\nDETAILED ACCESS TRACE (").append(results.size()).append(" policies)\n");
                for (var r : results) {
                    out.append("\n").append(r.policy()).append(":\n");
                    for (String line : r.trace()) out.append("  ").append(line).append("\n");
                }
                out.append("\nNOTE: OPTIMAL uses future knowledge and is a theoretical lower-bound benchmark. ")
                        .append("The live database buffer can also use LRU, FIFO, LFU or MRU; Optimal remains comparison-only because it needs future knowledge.");
                algorithmOutput.setText(out.toString());
                XYChart.Series<String, Number> missSeries = new XYChart.Series<>();
                for (var r : results) missSeries.getData().add(new XYChart.Data<>(r.policy().name(), r.misses()));
                faultChart.getData().setAll(missSeries);
                logActivity("Compared FIFO, LRU, LFU, MRU and Optimal on " + refs.size() + " page references.");
            } catch (Exception ex) {
                algorithmOutput.setText("Input error: " + ex.getMessage()
                        + "\nUse comma-separated non-negative page IDs and a positive frame count.");
            }
        });
        HBox inputs = new HBox(10, new VBox(5, body("PAGE REFERENCE STRING"), references),
                new VBox(5, body("FRAMES"), frames), compare);
        inputs.setAlignment(Pos.BOTTOM_LEFT);
        VBox algoCard = panel("PAGE REPLACEMENT ALGORITHM BENCHMARK", livePolicyRow, livePolicyStatus, inputs,
                body("The live 32-page database buffer supports LRU, FIFO, LFU and MRU. Optimal is kept as a comparison-only benchmark because it needs future page requests. Changing the live policy clears the buffer and resets its counters."),
                body("FIFO: oldest loaded page • LRU: least recently accessed • LFU: lowest access frequency (oldest breaks ties) • MRU: most recently accessed • Optimal: farthest next use."),
                faultChart, algorithmOutput);

        TextField indexRecords = new TextField("500");
        TextField indexTarget = new TextField("487");
        TextArea indexOutput = logArea(7);
        Button runIndexCompare = button("Compare search methods", "#2563a8");
        runIndexCompare.setOnAction(ev -> {
            try {
                var r = IndexComparisonSimulator.compare(Integer.parseInt(indexRecords.getText().trim()),
                        Integer.parseInt(indexTarget.getText().trim()));
                indexOutput.setText("STUDENT-ID LOOKUP COMPARISON (same data and target)\\n"
                        + "Records: " + r.records() + " | Target ID: " + r.targetId()
                        + " | Found by all methods: " + r.found() + "\\n\\n"
                        + String.format(Locale.ROOT, "%-24s %12s %12s%n", "METHOD", "BUILD (ms)", "LOOKUP (ms)")
                        + String.format(Locale.ROOT, "%-24s %12s %12s%n", "Sequential scan", "N/A",
                                String.format(Locale.ROOT, "%.4f", r.linearNanos()/1_000_000.0))
                        + String.format(Locale.ROOT, "%-24s %12.4f %12.4f%n", "TreeMap index",
                                r.treeBuildNanos()/1_000_000.0, r.treeLookupNanos()/1_000_000.0)
                        + String.format(Locale.ROOT, "%-24s %12.4f %12.4f%n", "HashMap index",
                                r.hashBuildNanos()/1_000_000.0, r.hashLookupNanos()/1_000_000.0)
                        + "\\nSequential comparisons: " + r.linearComparisons()
                        + "\\nTreeMap keeps keys ordered (tree-based lookup). HashMap uses hashing for average constant-time lookup."
                        + "\\nThis is an in-memory teaching benchmark, not a claim that these Java maps are the database's persistent B+ Tree or disk index.");
                logActivity("Compared sequential, tree and hash lookup on " + r.records() + " sample IDs.");
            } catch (Exception ex) {
                indexOutput.setText("Input error: " + ex.getMessage()
                        + "\\nUse a record count from 1 to 1,000,000 and a target ID.");
            }
        });
        HBox indexInputs = new HBox(10, new VBox(5, body("RECORD COUNT"), indexRecords),
                new VBox(5, body("TARGET STUDENT ID"), indexTarget), runIndexCompare);
        indexInputs.setAlignment(Pos.BOTTOM_LEFT);
        VBox indexCard = panel("INDEXING & SEARCH COMPARISON", indexInputs,
                body("Compare a sequential scan with an ordered TreeMap index and a HashMap index using the same Student-ID dataset. Build time and lookup time are reported separately."),
                indexOutput);

        TextArea deadlockOutput = logArea(10);
        Button detect = button("Run controlled deadlock + detect + recover", "#a34d55");
        detect.setOnAction(e -> {
            detect.setDisable(true);
            deadlockOutput.setText("Starting two controlled worker threads...\n"
                    + "T1 holds Resource A and requests B. T2 holds Resource B and requests A.\n"
                    + "The JVM will inspect the actual lock cycle, then interrupt both workers safely.");
            try {
                DeadlockLab.Result r = DeadlockLab.runControlledDeadlock();
                deadlockOutput.setText("CONTROLLED DEADLOCK EXPERIMENT\n"
                        + "Deadlock detected: " + (r.deadlockDetected() ? "YES" : "NO") + "\n"
                        + "Threads involved: " + r.detectedThreads() + "\n"
                        + "Recovery successful: " + (r.recovered() ? "YES" : "NO") + "\n"
                        + "Recovery action: " + r.recoveryAction() + "\n"
                        + "Detection: " + r.detectionMethod() + "\n\n"
                        + "PREVENTION STRATEGY\n" + r.preventionExplanation() + "\n\n"
                        + "WHAT HAPPENED\n"
                        + "1. Worker T1 acquired Resource A; worker T2 acquired Resource B.\n"
                        + "2. Each worker requested the resource held by the other (circular wait).\n"
                        + "3. ThreadMXBean inspected JVM ownable synchronizers and detected the cycle.\n"
                        + "4. T1 is selected as the victim and interrupted while waiting. Its finally block releases Resource A.\n"
                        + "5. T2 acquires A and completes. The lab uses bounded joins as a safety fallback.\n\n"
                        + "This is a controlled OS-concurrency demonstration; it does not claim to be the production transaction lock manager.");
                logActivity("Deadlock lab: detected=" + r.deadlockDetected() + ", recovered=" + r.recovered());
            } catch (Exception ex) {
                deadlockOutput.setText("Deadlock experiment error: " + ex.getMessage());
            } finally { detect.setDisable(false); }
        });
        VBox deadlockCard = panel("DEADLOCK DETECTION, PREVENTION & RECOVERY", detect,
                body("The demonstration deliberately creates a two-thread circular wait using ReentrantLock. It uses the JVM's ThreadMXBean detector and then safely breaks the cycle."),
                deadlockOutput);
        VBox concepts = panel("VIVA NOTES — WHAT TO EXPLAIN",
                body("Deadlock requires four conditions: mutual exclusion, hold and wait, no preemption, and circular wait."),
                body("Detection: inspect the JVM's ownable synchronizers for a cycle. Prevention: enforce a global lock ordering so circular wait cannot form."),
                body("Recovery: abort/interrupt a selected waiting transaction and release its locks. In a production DBMS, recovery policy must also preserve transaction consistency."));
        VBox content = new VBox(16, intro, algoCard, indexCard, deadlockCard, concepts);
        content.setPadding(new Insets(18));
        return scrollable(content);
    }

    private Node buildRecoveryTab() {
        Node intro = heading("Write-ahead logging, recovery & measurements", "Inspect durable commit records and re-load the last committed state from the WAL.");
        Button recover = button("Simulate restart: replay WAL", "#2459a9");
        recover.setOnAction(e -> runUiAction("WAL recovery", () -> {
            String message = db.recoverFromWal();
            refreshAll();
            append(recoveryLog, now() + " | " + message);
            append(recoveryLog, "Recovery is a reload/replay simulation; the app process is not forcibly crashed.");
        }));
        Button showWal = button("Read recent WAL entries", "#334155");
        showWal.setOnAction(e -> runUiAction("Read WAL", () -> {
            append(recoveryLog, "--- Recent WAL records (operation + COMMIT + read-audit entries) ---");
            for (String line : db.walTail(16)) append(recoveryLog, line);
        }));
        Button refreshMetrics = button("Refresh metrics", "#176a57");
        refreshMetrics.setOnAction(e -> runUiAction("Refresh WAL and performance metrics", this::refreshAll));
        HBox actions = new HBox(10, recover, showWal, refreshMetrics);

        GridPane metricGrid = new GridPane(); metricGrid.setHgap(10); metricGrid.setVgap(10);
        metricGrid.getColumnConstraints().addAll(new ColumnConstraints(260), new ColumnConstraints(260), new ColumnConstraints(260));
        metricGrid.add(metricCard("CURRENT WAL SEQUENCE", sequenceMetric), 0, 0);
        metricGrid.add(metricCard("LOCK ACQUISITIONS", lockCountMetric), 1, 0);
        metricGrid.add(metricCard("MAX OBSERVED LOCK WAIT (ms)", maxWaitMetric), 2, 0);
        metricGrid.add(metricCard("4 KB PAGES ON DISK", pageCountMetric), 0, 1);
        metricGrid.add(metricCard("CACHE HITS", cacheHitsMetric), 1, 1);
        metricGrid.add(metricCard("CACHE MISSES", cacheMissesMetric), 2, 1);
        metricGrid.add(metricCard("FILE PAGE READS", fileReadsMetric), 0, 2);
        metricGrid.add(metricCard("PAGE EVICTIONS", evictionsMetric), 1, 2);
        metricGrid.add(metricCard("CACHE HIT RATE", hitRateMetric), 2, 2);

        Button benchmarkPages = button("Run 3-pass page I/O benchmark", "#2459a9");
        benchmarkPages.setOnAction(e -> runPageBufferBenchmark());
        pageBenchmarkButton = benchmarkPages;
        Button resetPageMetrics = button("Clear page buffer + reset metrics", "#334155");
        resetPageMetrics.setOnAction(e -> runUiAction("Reset page buffer", () -> {
            db.resetPageMetrics(); refreshAll();
            append(recoveryLog, "page cache and page-I/O counters reset; persisted page file unchanged.");
        }));
        HBox pageActions = new HBox(10, benchmarkPages, resetPageMetrics);

        VBox files = new VBox(7, subheading("Files managed by the custom storage layer"),
                body("academic_records_500.csv — 500 complete student course-enrollment records in standard CSV format (plus students.csv, courses.csv, enrollments.csv)."),
                body("kernel.wal — append-only OP records (INSERT / UPDATE / DELETE), READ audit records, and COMMIT records containing recoverable serialized state. OP + COMMIT records are forced before relation snapshots/pages are refreshed."),
                body("kernel.snapshot — latest serialized database snapshot."),
                body("students.tbl, courses.tbl, enrollments.tbl — separate persistent normalized relation files."),
                body("kernel.pages — fixed 4096-byte page images. The page lab uses a 32-page access-order page buffer and counts application-level FileChannel page reads, cache hits, misses, and evictions."),
                body("The recovery button reloads the latest valid committed WAL state and rewrites table snapshots. This is a teaching-scale redo-recovery design; it is not a forced process-crash test."));
        files.setPadding(new Insets(14)); files.setStyle(cardStyle());

        VBox content = new VBox(14, intro, actions, metricGrid, pageActions,
                buildWalCrudPanel(), buildSystemBenchmarkPanel(), files,
                sectionHeader("RECOVERY & OPERATION LOG OUTPUT"), recoveryLog);
        content.setPadding(new Insets(18));
        return scrollable(content);
    }

    /** Demonstrates durable Student CRUD actions and their human-readable WAL records in this existing tab. */
    private VBox buildWalCrudPanel() {
        walCrudStudentId.setPromptText("Student ID (for Read / Update / Delete)");
        walCrudStudentId.setPrefWidth(230);
        walCrudStudentName.setPromptText("Student full name");
        walCrudStudentName.setPrefWidth(220);
        walCrudStudentEmail.setPromptText("Unique email address");
        walCrudStudentEmail.setPrefWidth(260);

        Button insert = button("C — Insert via WAL", "#176a57");
        insert.setOnAction(e -> runUiAction("WAL CRUD INSERT Student", () -> {
            String name = required(walCrudStudentName.getText(), "Student name").trim();
            String email = required(walCrudStudentEmail.getText(), "Student email").trim();
            String detail = "INSERT Student(name='" + walSafe(name) + "', email='" + walSafe(email) + "')";
            TransactionResult tr = db.transact("WAL CRUD INSERT Student",
                    List.of("wal:student-auto-id", "student-email:" + email.toLowerCase(Locale.ROOT)), detail,
                    state -> { int id = state.nextStudentId(); state.students().put(id, new Student(id, name, email)); });
            append(recoveryLog, now() + " | SUCCESS: " + detail + " | WAL sequence=" + tr.sequence()
                    + " | operation record + COMMIT forced before table/page snapshots.");
            walCrudStudentId.setText(Integer.toString(db.readSnapshot().nextStudentId() - 1));
            walCrudStudentName.clear(); walCrudStudentEmail.clear(); refreshAll();
        }));

        Button read = button("R — Read + log", "#334155");
        read.setOnAction(e -> runUiAction("WAL CRUD READ Student", () -> {
            int id = parseWalStudentId();
            Student student = db.readSnapshot().students().get(id);
            if (student == null) throw new IllegalArgumentException("Student ID " + id + " was not found.");
            String detail = "READ Student(id=" + id + ") => name='" + walSafe(student.name())
                    + "', email='" + walSafe(student.email()) + "'";
            db.recordWalRead(detail);
            append(recoveryLog, now() + " | " + detail + " | READ audit forced to kernel.wal; database state/commit sequence unchanged.");
            walCrudStudentName.setText(student.name()); walCrudStudentEmail.setText(student.email());
        }));

        Button update = button("U — Update via WAL", "#8b6428");
        update.setOnAction(e -> runUiAction("WAL CRUD UPDATE Student", () -> {
            int id = parseWalStudentId();
            String name = required(walCrudStudentName.getText(), "Updated student name").trim();
            String email = required(walCrudStudentEmail.getText(), "Updated student email").trim();
            String detail = "UPDATE Student(id=" + id + ", name='" + walSafe(name) + "', email='" + walSafe(email) + "')";
            TransactionResult tr = db.transact("WAL CRUD UPDATE Student",
                    List.of("student:" + id, "student-email:" + email.toLowerCase(Locale.ROOT)), detail,
                    state -> {
                        if (!state.students().containsKey(id)) throw new IllegalArgumentException("Student ID " + id + " was not found.");
                        state.students().put(id, new Student(id, name, email));
                    });
            append(recoveryLog, now() + " | SUCCESS: " + detail + " | WAL sequence=" + tr.sequence()
                    + " | committed state can be restored using Replay WAL.");
            refreshAll();
        }));

        Button delete = button("D — Delete via WAL", "#9d3d44");
        delete.setOnAction(e -> runUiAction("WAL CRUD DELETE Student", () -> {
            int id = parseWalStudentId();
            final int[] enrollmentCount = {0};
            String detail = "DELETE Student(id=" + id + ") with dependent enrollments (cascade)";
            TransactionResult tr = db.transact("WAL CRUD DELETE Student",
                    List.of("student:" + id, "wal:student-delete:" + id), detail,
                    state -> {
                        if (!state.students().containsKey(id)) throw new IllegalArgumentException("Student ID " + id + " was not found.");
                        enrollmentCount[0] = (int) state.enrollments().values().stream().filter(en -> en.studentId() == id).count();
                        state.students().remove(id);
                        state.enrollments().values().removeIf(en -> en.studentId() == id);
                    });
            append(recoveryLog, now() + " | SUCCESS: " + detail + " | removed " + enrollmentCount[0]
                    + " enrollment(s) | WAL sequence=" + tr.sequence() + ".");
            walCrudStudentName.clear(); walCrudStudentEmail.clear(); refreshAll();
        }));

        HBox identity = new HBox(8, walCrudStudentId);
        HBox fields = new HBox(8, walCrudStudentName, walCrudStudentEmail);
        HBox buttons = new HBox(8, insert, read, update, delete);
        Label explanation = body("Test C-R-U-D on the live Student relation. Insert, Update, and Delete append a readable OP record followed by a durable COMMIT snapshot in kernel.wal before derived table/page files are refreshed. Read appends a READ audit line but does not change the database or commit sequence. Use Read recent WAL entries, then Simulate restart: replay WAL to verify committed changes survive recovery. Delete also removes dependent enrollments to preserve foreign-key integrity.");
        explanation.setWrapText(true);
        VBox panel = panel("WAL-BACKED CRUD — CREATE / READ / UPDATE / DELETE", identity, fields, buttons, explanation);
        panel.setPadding(new Insets(14));
        return panel;
    }

    private int parseWalStudentId() {
        String value = required(walCrudStudentId.getText(), "Student ID");
        try {
            int id = Integer.parseInt(value.trim());
            if (id <= 0) throw new NumberFormatException("non-positive");
            return id;
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("Student ID must be a positive whole number.");
        }
    }

    private static String walSafe(String value) {
        return value == null ? "" : value.replace('\n', ' ').replace('\r', ' ').replace('\t', ' ').replace("'", "''");
    }

    /** Live system/JVM metrics stay inside the original WAL Recovery & Metrics tab. */
    private VBox buildSystemBenchmarkPanel() {
        GridPane grid = new GridPane();
        grid.setHgap(10); grid.setVgap(10);
        for (int i = 0; i < 4; i++) grid.getColumnConstraints().add(new ColumnConstraints(235));
        grid.add(metricCard("SYSTEM CPU UTILIZATION", systemCpuMetric), 0, 0);
        grid.add(metricCard("KERNELDB PROCESS CPU", processCpuMetric), 1, 0);
        grid.add(metricCard("JVM HEAP USED", jvmHeapUsedMetric), 2, 0);
        grid.add(metricCard("JVM HEAP MAX", jvmHeapMaxMetric), 3, 0);
        grid.add(metricCard("JVM HEAP COMMITTED", jvmHeapCommittedMetric), 0, 1);
        grid.add(metricCard("JVM NON-HEAP USED", jvmNonHeapMetric), 1, 1);
        grid.add(metricCard("OS MEMORY USED / TOTAL", osMemoryUsedMetric), 2, 1);
        grid.add(metricCard("LIVE JVM THREADS", liveThreadsMetric), 3, 1);
        grid.add(metricCard("GC COLLECTIONS / TIME", gcMetric), 0, 2, 2, 1);

        NumberAxis cpuX = new NumberAxis(); cpuX.setLabel("Recent live samples (about 1 second apart)");
        NumberAxis cpuY = new NumberAxis(0, 100, 20); cpuY.setLabel("CPU utilization (%)");
        LineChart<Number, Number> cpuChart = new LineChart<>(cpuX, cpuY);
        cpuChart.setTitle("Live CPU utilization"); cpuChart.setAnimated(false); cpuChart.setCreateSymbols(false);
        cpuChart.setLegendVisible(true); cpuChart.setPrefHeight(235); cpuChart.setMinHeight(210);
        systemCpuSeries = new XYChart.Series<>(); systemCpuSeries.setName("System CPU");
        processCpuSeries = new XYChart.Series<>(); processCpuSeries.setName("KernelDB process CPU");
        cpuChart.getData().addAll(systemCpuSeries, processCpuSeries);

        NumberAxis memoryX = new NumberAxis(); memoryX.setLabel("Recent samples");
        NumberAxis memoryY = new NumberAxis(); memoryY.setLabel("Heap memory (MB)");
        LineChart<Number, Number> heapChart = new LineChart<>(memoryX, memoryY);
        heapChart.setTitle("JVM heap memory"); heapChart.setAnimated(false); heapChart.setCreateSymbols(false);
        heapChart.setLegendVisible(true); heapChart.setPrefHeight(235); heapChart.setMinHeight(210);
        heapUsedSeries = new XYChart.Series<>(); heapUsedSeries.setName("Used heap");
        heapCommittedSeries = new XYChart.Series<>(); heapCommittedSeries.setName("Committed heap");
        heapChart.getData().addAll(heapUsedSeries, heapCommittedSeries);
        HBox charts = new HBox(10, cpuChart, heapChart);
        HBox.setHgrow(cpuChart, Priority.ALWAYS); HBox.setHgrow(heapChart, Priority.ALWAYS);
        cpuChart.setMinWidth(460); heapChart.setMinWidth(460);

        captureMetricsButton = button("Capture current sample", "#334155");
        captureMetricsButton.setOnAction(e -> runUiAction("Capture current system metrics", () -> {
            SystemMetricSample sample = sampleSystemMetrics();
            systemBenchmarkSamples.add(sample);
            append(systemBenchmarkLog, "CAPTURED | " + sample.summary());
            append(systemBenchmarkLog, "CSV row | " + sample.toCsvRow());
            append(recoveryLog, now() + " | SYSTEM METRICS SNAPSHOT: " + sample.summary());
        }));
        systemBenchmarkButton = button("Run 10-second system/JVM benchmark", "#2459a9");
        systemBenchmarkButton.setOnAction(e -> runSystemBenchmark());
        exportMetricsButton = button("Export benchmark CSV", "#176a57");
        exportMetricsButton.setOnAction(e -> exportSystemBenchmarkCsv());
        HBox buttons = new HBox(10, captureMetricsButton, systemBenchmarkButton, exportMetricsButton);
        Label note = body("Live samples refresh every second. CPU comes from the JVM OS-management bean and can briefly show N/A while sampling warms up. Heap values are JVM memory; OS memory is system-wide. The 10-second benchmark records real samples at 500 ms intervals and reports measured averages/peaks. Values are not hard-coded.");
        VBox panel = new VBox(10, subheading("SYSTEM & JVM BENCHMARK — LIVE METRICS (WITHIN THIS TAB)"), note, grid, charts, buttons,
                sectionHeader("BENCHMARK RUNS / CSV SAMPLE LOG"), systemBenchmarkLog);
        panel.setPadding(new Insets(14)); panel.setStyle(cardStyle());
        systemBenchmarkLog.setPrefRowCount(8);
        append(systemBenchmarkLog, "Ready. Live metrics refresh each second. Capture a sample, run the timed benchmark, or export readings to CSV.");
        return panel;
    }

    private void startSystemMetricsSampler() {
        refreshSystemMetrics();
        systemMetricsTimeline = new Timeline(new KeyFrame(Duration.seconds(1), event -> refreshSystemMetrics()));
        systemMetricsTimeline.setCycleCount(Timeline.INDEFINITE);
        systemMetricsTimeline.play();
    }

    private void refreshSystemMetrics() {
        if (db == null || systemCpuSeries == null) return;
        try {
            SystemMetricSample sample = sampleSystemMetrics();
            systemCpuMetric.setText(Double.isFinite(sample.systemCpuPercent()) ? String.format(Locale.ROOT, "%.1f%%", sample.systemCpuPercent()) : "N/A (sampling)");
            processCpuMetric.setText(Double.isFinite(sample.processCpuPercent()) ? String.format(Locale.ROOT, "%.1f%%", sample.processCpuPercent()) : "N/A (unsupported)");
            jvmHeapUsedMetric.setText(formatBytes(sample.heapUsed()));
            jvmHeapCommittedMetric.setText(formatBytes(sample.heapCommitted()));
            jvmHeapMaxMetric.setText(sample.heapMax() < 0 ? "Not specified" : formatBytes(sample.heapMax()));
            jvmNonHeapMetric.setText(formatBytes(sample.nonHeapUsed()));
            osMemoryUsedMetric.setText(sample.osMemoryTotal() < 0 ? "N/A" : formatBytes(sample.osMemoryUsed()) + " / " + formatBytes(sample.osMemoryTotal()));
            liveThreadsMetric.setText(sample.liveThreads() + " live / peak " + sample.peakThreads());
            gcMetric.setText(sample.gcCount() + " / " + sample.gcTimeMillis() + " ms");
            systemMetricHistory.add(sample);
            while (systemMetricHistory.size() > 30) systemMetricHistory.remove(0);
            refreshChartSeries();
        } catch (Exception ex) {
            systemCpuMetric.setText("Unavailable"); processCpuMetric.setText("Unavailable");
            // Keep the actual sampling error visible without flooding the log on each timer tick.
            if (systemBenchmarkLog.getText().isBlank() || !systemBenchmarkLog.getText().contains("Metric sampling error: " + ex.getClass().getSimpleName()))
                append(systemBenchmarkLog, "Metric sampling error: " + ex.getClass().getSimpleName() + " — " + ex.getMessage());
        }
    }

    private void refreshChartSeries() {
        if (systemCpuSeries == null) return;
        systemCpuSeries.getData().clear(); processCpuSeries.getData().clear();
        heapUsedSeries.getData().clear(); heapCommittedSeries.getData().clear();
        for (int i = 0; i < systemMetricHistory.size(); i++) {
            SystemMetricSample sample = systemMetricHistory.get(i);
            if (Double.isFinite(sample.systemCpuPercent())) systemCpuSeries.getData().add(new XYChart.Data<>(i + 1, sample.systemCpuPercent()));
            if (Double.isFinite(sample.processCpuPercent())) processCpuSeries.getData().add(new XYChart.Data<>(i + 1, sample.processCpuPercent()));
            heapUsedSeries.getData().add(new XYChart.Data<>(i + 1, sample.heapUsed() / (1024.0 * 1024.0)));
            if (sample.heapCommitted() > 0) heapCommittedSeries.getData().add(new XYChart.Data<>(i + 1, sample.heapCommitted() / (1024.0 * 1024.0)));
        }
    }

    private SystemMetricSample sampleSystemMetrics() {
        java.lang.management.OperatingSystemMXBean standardOs = ManagementFactory.getOperatingSystemMXBean();
        double systemCpu = Double.NaN;
        double processCpu = Double.NaN;
        long osTotal = -1, osFree = -1, processCpuTime = -1;
        if (standardOs instanceof com.sun.management.OperatingSystemMXBean osBean) {
            double systemLoad = osBean.getCpuLoad();
            double processLoad = osBean.getProcessCpuLoad();
            if (systemLoad >= 0) systemCpu = systemLoad * 100.0;
            if (processLoad >= 0) processCpu = processLoad * 100.0;
            osTotal = osBean.getTotalMemorySize(); osFree = osBean.getFreeMemorySize(); processCpuTime = osBean.getProcessCpuTime();
        }
        MemoryUsage heap = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage();
        MemoryUsage nonHeap = ManagementFactory.getMemoryMXBean().getNonHeapMemoryUsage();
        long gcCount = 0, gcMillis = 0;
        for (GarbageCollectorMXBean gc : ManagementFactory.getGarbageCollectorMXBeans()) {
            if (gc.getCollectionCount() >= 0) gcCount += gc.getCollectionCount();
            if (gc.getCollectionTime() >= 0) gcMillis += gc.getCollectionTime();
        }
        long usedOs = osTotal >= 0 && osFree >= 0 ? Math.max(0, osTotal - osFree) : -1;
        return new SystemMetricSample(LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS")),
                systemCpu, processCpu, heap.getUsed(), heap.getCommitted(), heap.getMax(), nonHeap.getUsed(), usedOs, osTotal,
                ManagementFactory.getThreadMXBean().getThreadCount(), ManagementFactory.getThreadMXBean().getPeakThreadCount(),
                gcCount, gcMillis, processCpuTime, ManagementFactory.getRuntimeMXBean().getUptime());
    }

    private void runSystemBenchmark() {
        if (systemBenchmarkButton != null) systemBenchmarkButton.setDisable(true);
        if (captureMetricsButton != null) captureMetricsButton.setDisable(true);
        append(systemBenchmarkLog, "Starting 10-second system/JVM sample run (21 readings, 500 ms apart)…");
        systemBenchmarkExecutor.submit(() -> {
            List<SystemMetricSample> samples = new ArrayList<>();
            long started = System.nanoTime();
            for (int i = 0; i <= 20; i++) {
                samples.add(sampleSystemMetrics());
                if (i < 20) {
                    try { Thread.sleep(500); }
                    catch (InterruptedException ex) { Thread.currentThread().interrupt(); break; }
                }
            }
            long elapsedMs = Math.max(1, (System.nanoTime() - started) / 1_000_000);
            systemBenchmarkSamples.addAll(samples);
            double avgSystemCpu = averageFinite(samples.stream().mapToDouble(SystemMetricSample::systemCpuPercent).toArray());
            double avgProcessCpu = averageFinite(samples.stream().mapToDouble(SystemMetricSample::processCpuPercent).toArray());
            long peakHeap = samples.stream().mapToLong(SystemMetricSample::heapUsed).max().orElse(0);
            long startHeap = samples.isEmpty() ? 0 : samples.get(0).heapUsed();
            long endHeap = samples.isEmpty() ? 0 : samples.get(samples.size() - 1).heapUsed();
            long peakNonHeap = samples.stream().mapToLong(SystemMetricSample::nonHeapUsed).max().orElse(0);
            long startNonHeap = samples.isEmpty() ? 0 : samples.get(0).nonHeapUsed();
            long endNonHeap = samples.isEmpty() ? 0 : samples.get(samples.size() - 1).nonHeapUsed();
            long peakOsMemory = samples.stream().mapToLong(SystemMetricSample::osMemoryUsed).filter(v -> v >= 0).max().orElse(-1);
            long startOsMemory = samples.isEmpty() ? -1 : samples.get(0).osMemoryUsed();
            long endOsMemory = samples.isEmpty() ? -1 : samples.get(samples.size() - 1).osMemoryUsed();
            long maxThreads = samples.stream().mapToLong(SystemMetricSample::liveThreads).max().orElse(0);
            long gcDelta = samples.size() < 2 ? 0 : Math.max(0, samples.get(samples.size() - 1).gcCount() - samples.get(0).gcCount());
            String summary = "10-SECOND SYSTEM/JVM BENCHMARK RESULTS\n"
                    + "Samples captured: " + samples.size() + "; measured duration: " + elapsedMs + " ms\n"
                    + "Average system CPU: " + formatPercent(avgSystemCpu) + "; average KernelDB process CPU: " + formatPercent(avgProcessCpu) + "\n"
                    + "JVM heap used start/end/peak: " + formatBytes(startHeap) + " / " + formatBytes(endHeap) + " / " + formatBytes(peakHeap) + "\n"
                    + "JVM non-heap used start/end/peak: " + formatBytes(startNonHeap) + " / " + formatBytes(endNonHeap) + " / " + formatBytes(peakNonHeap) + "\n"
                    + "OS memory used start/end/peak: " + formatBytes(startOsMemory) + " / " + formatBytes(endOsMemory) + " / " + formatBytes(peakOsMemory) + "\n"
                    + "Highest observed live thread count: " + maxThreads + "; GC collections during run: " + gcDelta + "\n"
                    + "Interpretation: these are measurements of this JVM and host during this run, not a fixed benchmark score. Repeat runs with comparable workloads to compare results.";
            Platform.runLater(() -> {
                append(systemBenchmarkLog, summary);
                append(recoveryLog, now() + " | " + summary.replace("\n", " | "));
                if (systemBenchmarkButton != null) systemBenchmarkButton.setDisable(false);
                if (captureMetricsButton != null) captureMetricsButton.setDisable(false);
                refreshSystemMetrics();
            });
        });
    }

    private void exportSystemBenchmarkCsv() {
        List<SystemMetricSample> rows = new ArrayList<>(systemBenchmarkSamples);
        if (rows.isEmpty()) rows = new ArrayList<>(systemMetricHistory);
        if (rows.isEmpty()) {
            append(systemBenchmarkLog, "Nothing to export yet. Capture a sample or wait for live metrics to collect readings.");
            return;
        }
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Export KernelDB system/JVM benchmark CSV");
        chooser.setInitialFileName("kerneldb-system-benchmark.csv");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("CSV files", "*.csv"));
        java.io.File file = chooser.showSaveDialog(primaryStage);
        if (file == null) return;
        try {
            StringBuilder csv = new StringBuilder("timestamp,system_cpu_percent,process_cpu_percent,jvm_heap_used_bytes,jvm_heap_committed_bytes,jvm_heap_max_bytes,jvm_non_heap_used_bytes,os_memory_used_bytes,os_memory_total_bytes,live_threads,peak_threads,gc_count,gc_time_ms,process_cpu_time_ns,jvm_uptime_ms\n");
            for (SystemMetricSample sample : rows) csv.append(sample.toCsvRow()).append('\n');
            Files.writeString(file.toPath(), csv.toString(), StandardCharsets.UTF_8);
            append(systemBenchmarkLog, "Exported " + rows.size() + " measured samples to " + file.getAbsolutePath());
        } catch (IOException ex) {
            append(systemBenchmarkLog, "CSV export failed: " + ex.getMessage());
        }
    }

    private static double averageFinite(double[] values) {
        double sum = 0; int count = 0;
        for (double value : values) if (Double.isFinite(value)) { sum += value; count++; }
        return count == 0 ? Double.NaN : sum / count;
    }

    private static String formatPercent(double value) {
        return Double.isFinite(value) ? String.format(Locale.ROOT, "%.1f%%", value) : "N/A";
    }

    private static String formatBytes(long bytes) {
        if (bytes < 0) return "N/A";
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024L * 1024L) return String.format(Locale.ROOT, "%.1f KB", bytes / 1024.0);
        if (bytes < 1024L * 1024L * 1024L) return String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0));
        return String.format(Locale.ROOT, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0));
    }

    private record SystemMetricSample(String timestamp, double systemCpuPercent, double processCpuPercent,
                                      long heapUsed, long heapCommitted, long heapMax, long nonHeapUsed,
                                      long osMemoryUsed, long osMemoryTotal, int liveThreads, int peakThreads,
                                      long gcCount, long gcTimeMillis, long processCpuTimeNanos, long jvmUptimeMillis) {
        String toCsvRow() {
            return timestamp + "," + csv(systemCpuPercent) + "," + csv(processCpuPercent) + "," + heapUsed + "," + heapCommitted + "," + heapMax + ","
                    + nonHeapUsed + "," + osMemoryUsed + "," + osMemoryTotal + "," + liveThreads + "," + peakThreads + "," + gcCount + "," + gcTimeMillis + "," + processCpuTimeNanos + "," + jvmUptimeMillis;
        }
        String summary() {
            return "system CPU=" + formatPercent(systemCpuPercent) + ", process CPU=" + formatPercent(processCpuPercent)
                    + ", heap used=" + formatBytes(heapUsed) + ", heap committed=" + formatBytes(heapCommitted)
                    + ", OS RAM used=" + formatBytes(osMemoryUsed) + ", live threads=" + liveThreads + ", GC=" + gcCount + "/" + gcTimeMillis + " ms";
        }
        private static String csv(double value) { return Double.isFinite(value) ? String.format(Locale.ROOT, "%.3f", value) : ""; }
    }

    @FunctionalInterface
    private interface AcidDemoStep {
        void run(OperationDemo demo) throws Exception;
    }

    /** Runs the three ACID demonstrations as a paced, visible sequence in the live operation window. */
    private void startAcidAnimation(String label, List<AcidDemoStep> steps) {
        if (acidDemoTimeline != null) acidDemoTimeline.stop();
        OperationDemo demo = openOperationDemo(label);
        if (demo == null) return;
        setAcidButtonsDisabled(true);
        demo.markRunning("Live demonstration started. Each step appears separately; database changes are made only at the correct transaction boundary.");
        demo.liveAction("LIVE DEMO READY — watch the records being entered, validated, and either committed or discarded.");

        Timeline sequence = new Timeline();
        acidDemoTimeline = sequence;
        for (int i = 0; i < steps.size(); i++) {
            final int stepNumber = i;
            sequence.getKeyFrames().add(new KeyFrame(Duration.seconds(1.25 * (i + 1)), event -> {
                try {
                    demo.setStepProgress((double) stepNumber / Math.max(1, steps.size()),
                            "Executing step " + (stepNumber + 1) + " of " + steps.size() + "…");
                    steps.get(stepNumber).run(demo);
                } catch (Exception failure) {
                    append(transactionLog, "LIVE ACID DEMO FAILED: " + label + " | " + failure.getMessage());
                    demo.fail(failure.getMessage() == null ? failure.toString() : failure.getMessage());
                    refreshAll();
                    sequence.stop();
                    setAcidButtonsDisabled(false);
                }
            }));
        }
        sequence.setOnFinished(event -> setAcidButtonsDisabled(false));
        sequence.play();
    }

    private void setAcidButtonsDisabled(boolean disabled) {
        if (acidCommitButton != null) acidCommitButton.setDisable(disabled);
        if (acidRollbackButton != null) acidRollbackButton.setDisable(disabled);
        if (acidUniqueButton != null) acidUniqueButton.setDisable(disabled);
    }

    private void startAcidCommitLiveDemo() {
        long suffix = System.currentTimeMillis() % 1_000_000_000L;
        String name = "ACID Demo Student " + suffix;
        String email = "acid.demo." + suffix + "@kernel.local";
        String code = "AC" + suffix;
        String title = "ACID Demo Course " + suffix;
        DatabaseState preview = db.readSnapshot();
        int previewStudentId = preview.nextStudentId();
        int previewCourseId = preview.nextCourseId();
        int previewEnrollmentId = preview.nextEnrollmentId();
        int[] ids = new int[3];
        TransactionResult[] committed = new TransactionResult[1];

        List<AcidDemoStep> steps = List.of(
                demo -> {
                    demo.liveAction("STEP 1 — BEGIN TRANSACTION");
                    demo.liveAction("A private candidate state is opened. Nothing has been written to the database yet.");
                    append(transactionLog, "LIVE COMMIT: transaction started; candidate state is private.");
                },
                demo -> {
                    demo.liveAction("STEP 2 — ENTER STUDENT RECORD");
                    demo.liveAction("Student form: ID " + previewStudentId + " (next available) | Name: " + name + " | Email: " + email);
                    demo.liveAction("STAGED ONLY → INSERT INTO Students (id, name, email) VALUES (" + previewStudentId + ", '" + name + "', '" + email + "');");
                    append(transactionLog, "STAGED Student | " + previewStudentId + " | " + name + " | " + email + " | not committed yet.");
                },
                demo -> {
                    demo.liveAction("STEP 3 — ENTER COURSE RECORD");
                    demo.liveAction("Course form: ID " + previewCourseId + " | Code: " + code + " | Title: " + title + " | Credits: 3");
                    demo.liveAction("STAGED ONLY → INSERT INTO Courses (id, code, title, credits) VALUES (" + previewCourseId + ", '" + code + "', '" + title + "', 3);");
                    append(transactionLog, "STAGED Course | " + previewCourseId + " | " + code + " | " + title + " | 3 credits.");
                },
                demo -> {
                    demo.liveAction("STEP 4 — ENTER ENROLLMENT RECORD");
                    demo.liveAction("Enrollment form: ID " + previewEnrollmentId + " | Student ID: " + previewStudentId + " | Course ID: " + previewCourseId + " | Semester: 2026-ACID-Lab | Grade: A");
                    demo.liveAction("STAGED ONLY → INSERT INTO Enrollments (id, student_id, course_id, semester, grade) VALUES (" + previewEnrollmentId + ", " + previewStudentId + ", " + previewCourseId + ", '2026-ACID-Lab', 'A');");
                    append(transactionLog, "STAGED Enrollment | " + previewEnrollmentId + " | student=" + previewStudentId + " | course=" + previewCourseId + " | grade=A.");
                },
                demo -> {
                    demo.liveAction("STEP 5 — VALIDATE THE COMPLETE CANDIDATE");
                    DatabaseState candidate = db.readSnapshot();
                    candidate.students().put(previewStudentId, new Student(previewStudentId, name, email));
                    candidate.courses().put(previewCourseId, new Course(previewCourseId, code, title, 3));
                    candidate.enrollments().put(previewEnrollmentId, new Enrollment(previewEnrollmentId, previewStudentId, previewCourseId, "2026-ACID-Lab", "A"));
                    candidate.validate();
                    demo.liveAction("✓ Primary keys valid  |  ✓ Unique email/course code  |  ✓ Student/Course foreign keys  |  ✓ Credits and grade valid.");
                    demo.liveAction("All three candidate rows are valid, but they are STILL staged. They are not visible as committed rows until COMMIT.");
                },
                demo -> {
                    demo.liveAction("STEP 6 — COMMIT ALL THREE RECORDS TOGETHER");
                    committed[0] = db.transact("ACID multi-table commit",
                            List.of("student-email:" + email, "course-code:" + code),
                            "ACID DEMO INSERT Student + Course + Enrollment",
                            state -> {
                                int studentId = state.nextStudentId();
                                state.students().put(studentId, new Student(studentId, name, email));
                                int courseId = state.nextCourseId();
                                state.courses().put(courseId, new Course(courseId, code, title, 3));
                                int enrollmentId = state.nextEnrollmentId();
                                state.enrollments().put(enrollmentId, new Enrollment(enrollmentId, studentId, courseId, "2026-ACID-Lab", "A"));
                                ids[0] = studentId; ids[1] = courseId; ids[2] = enrollmentId;
                            });
                    demo.liveAction("COMMIT SUCCESS — Student ID " + ids[0] + ", Course ID " + ids[1] + ", Enrollment ID " + ids[2] + " are now persisted together.");
                    demo.liveAction("WAL commit completed before the table snapshots were replaced. The three related rows now appear in the committed-record tables below.");
                    append(transactionLog, "COMMIT successful | seq=" + committed[0].sequence() + " | inserted Student " + ids[0] + " + Course " + ids[1] + " + Enrollment " + ids[2] + " atomically.");
                    append(transactionLog, "Atomicity verified: all three records committed as one transaction.");
                    refreshAll();
                    demo.complete("COMMIT SUCCESSFUL | seq=" + committed[0].sequence() + " | Student " + ids[0] + " + Course " + ids[1] + " + Enrollment " + ids[2] + " saved together. Actual committed rows are shown in the tables.");
                }
        );
        startAcidAnimation("ACID commit demo", steps);
    }

    private void startAcidRollbackLiveDemo() {
        long suffix = System.currentTimeMillis() % 1_000_000_000L;
        String committedName = "AutoCommit Demo Student " + suffix;
        String committedEmail = "autocommit.demo." + suffix + "@kernel.local";
        String rollbackName = "Must Not Persist " + suffix;
        String rollbackEmail = "rollback.demo." + suffix + "@kernel.local";
        int before = db.readSnapshot().students().size();
        int[] committedId = new int[1];
        TransactionResult[] autoCommit = new TransactionResult[1];
        String[] rejectionReason = new String[1];
        boolean[] rejected = new boolean[1];

        List<AcidDemoStep> steps = List.of(
                demo -> {
                    demo.liveAction("STEP 1 — AUTO-COMMIT: BEGIN VALID STUDENT INSERT");
                    demo.liveAction("Opening a separate transaction for a valid student. The existing database remains unchanged until this transaction commits.");
                },
                demo -> {
                    demo.liveAction("STEP 2 — ENTER VALID STUDENT");
                    demo.liveAction("Student form: Name: " + committedName + " | Email: " + committedEmail);
                    demo.liveAction("INSERT INTO Students (name, email) VALUES ('" + committedName + "', '" + committedEmail + "');");
                    demo.liveAction("The valid student is ready for its own auto-commit transaction.");
                },
                demo -> {
                    autoCommit[0] = db.transact("Auto-commit valid student", List.of("student-email:" + committedEmail),
                            "AUTO-COMMIT INSERT Student " + committedEmail, state -> {
                                committedId[0] = state.nextStudentId();
                                state.students().put(committedId[0], new Student(committedId[0], committedName, committedEmail));
                            });
                    demo.liveAction("AUTO-COMMIT SUCCESS — Student ID " + committedId[0] + " is now saved and visible in the committed database.");
                    append(transactionLog, "AUTO-COMMIT VERIFIED | seq=" + autoCommit[0].sequence() + " | " + committedName + " (ID " + committedId[0] + ") persisted.");
                    refreshAll();
                    demo.refreshCommittedChanges();
                },
                demo -> {
                    demo.liveAction("STEP 3 — BEGIN A SECOND TRANSACTION FOR THE ROLLBACK TEST");
                    demo.liveAction("This second transaction is separate. The previously committed student must remain safe even if this new transaction fails.");
                },
                demo -> {
                    demo.liveAction("STEP 4 — STAGE TWO CHANGES IN THE SECOND TRANSACTION");
                    demo.liveAction("STAGED Student → " + rollbackName + " | " + rollbackEmail);
                    demo.liveAction("STAGED Enrollment → Student ID 999999 | Course ID 999999 | Semester Rollback-Lab | Grade A");
                    demo.liveAction("The enrollment references a student/course ID that do not exist. Both rows are still only in the private candidate state.");
                },
                demo -> {
                    demo.liveAction("STEP 5 — VALIDATE THE SECOND TRANSACTION");
                    try {
                        db.transact("Atomicity rollback test", List.of("student-email:" + rollbackEmail, "enrollment:999999"),
                                "ROLLBACK TEST INSERT Student + invalid Enrollment (expected rejection)", state -> {
                                    int id = state.nextStudentId();
                                    state.students().put(id, new Student(id, rollbackName, rollbackEmail));
                                    int enrollmentId = state.nextEnrollmentId();
                                    state.enrollments().put(enrollmentId, new Enrollment(enrollmentId, 999999, 999999, "Rollback-Lab", "A"));
                                });
                    } catch (Exception expected) {
                        rejected[0] = true;
                        rejectionReason[0] = expected.getMessage();
                    }
                    if (!rejected[0]) throw new IllegalStateException("The invalid foreign-key transaction was unexpectedly accepted.");
                    if (rejectionReason[0] == null || !rejectionReason[0].contains("Foreign-key violation")) {
                        throw new IllegalStateException("The rollback test failed for an unexpected reason: " + rejectionReason[0]);
                    }
                    demo.expectedFailure("EXPECTED ERROR — " + rejectionReason[0]);
                    append(transactionLog, "EXPECTED ROLLBACK ERROR | " + rejectionReason[0]);
                },
                demo -> {
                    demo.liveAction("STEP 6 — VERIFY WHAT REMAINED IN THE DATABASE");
                    DatabaseState afterState = db.readSnapshot();
                    boolean committedPresent = afterState.students().values().stream().anyMatch(st -> st.email().equalsIgnoreCase(committedEmail));
                    boolean rollbackPresent = afterState.students().values().stream().anyMatch(st -> st.email().equalsIgnoreCase(rollbackEmail));
                    int after = afterState.students().size();
                    if (!committedPresent || rollbackPresent || after != before + 1) {
                        throw new IllegalStateException("Rollback verification failed. committedPresent=" + committedPresent + ", rolledBackStudentPresent=" + rollbackPresent + ", counts=" + before + " → " + after);
                    }
                    demo.liveAction("✓ Previously auto-committed student remains in the database.");
                    demo.liveAction("✓ Staged rollback student is absent. Invalid enrollment is absent. No partial change from transaction 2 was saved.");
                    demo.liveAction("Student count: " + before + " → " + after + " (+1 from the valid auto-commit only).");
                    append(transactionLog, "ROLLBACK VERIFIED | staged student and invalid enrollment discarded; committed student remains. Student count " + before + " → " + after + ".");
                    refreshAll();
                    demo.complete("AUTO-COMMIT + ROLLBACK VERIFIED. The first student is saved. The second transaction failed with a foreign-key error and all its staged changes were discarded.");
                }
        );
        startAcidAnimation("Rollback test", steps);
    }

    private void startAcidUniqueLiveDemo() {
        List<Student> existing = db.students();
        if (existing.isEmpty()) {
            statusLabel.setText("Add at least one student before running the UNIQUE constraint test.");
            append(transactionLog, "UNIQUE test not run: no existing student email was available.");
            return;
        }
        Student existingStudent = existing.get(0);
        String duplicateEmail = existingStudent.email();
        String duplicateName = "Duplicate Email Test";
        long suffix = System.currentTimeMillis() % 1_000_000_000L;
        int previewId = db.readSnapshot().nextStudentId();
        int before = db.readSnapshot().students().size();
        String[] rejectionReason = new String[1];
        boolean[] rejected = new boolean[1];

        List<AcidDemoStep> steps = List.of(
                demo -> {
                    demo.liveAction("STEP 1 — READ AN EMAIL THAT ALREADY EXISTS");
                    demo.liveAction("SELECT id, name, email FROM Students WHERE id = " + existingStudent.id() + ";");
                    demo.liveAction("Existing row: ID " + existingStudent.id() + " | " + existingStudent.name() + " | " + duplicateEmail);
                },
                demo -> {
                    demo.liveAction("STEP 2 — ENTER A SECOND STUDENT WITH THE SAME EMAIL");
                    demo.liveAction("Attempted form: ID " + previewId + " (next available) | Name: " + duplicateName + " " + suffix + " | Email: " + duplicateEmail);
                    demo.liveAction("STAGED ATTEMPT → INSERT INTO Students (id, name, email) VALUES (" + previewId + ", '" + duplicateName + "', '" + duplicateEmail + "');");
                    demo.liveAction("The email value is deliberately duplicated. The candidate has not been committed.");
                },
                demo -> {
                    demo.liveAction("STEP 3 — RUN THE REAL DATABASE CONSTRAINT CHECK");
                    try {
                        db.transact("Unique email constraint test", List.of("student-email:" + duplicateEmail.toLowerCase(Locale.ROOT)),
                                "UNIQUE TEST INSERT Student duplicate email " + duplicateEmail, state -> {
                                    int id = state.nextStudentId();
                                    state.students().put(id, new Student(id, duplicateName + " " + suffix, duplicateEmail));
                                });
                    } catch (Exception expected) {
                        rejected[0] = true;
                        rejectionReason[0] = expected.getMessage();
                    }
                    if (!rejected[0]) throw new IllegalStateException("The duplicate email was unexpectedly accepted.");
                    if (rejectionReason[0] == null || !rejectionReason[0].contains("Unique constraint failed: student email")) {
                        throw new IllegalStateException("The duplicate insert was rejected for an unexpected reason: " + rejectionReason[0]);
                    }
                    demo.expectedFailure("EXPECTED CONSTRAINT ERROR — " + rejectionReason[0]);
                    append(transactionLog, "CONSISTENCY validator rejected duplicate email: " + rejectionReason[0]);
                },
                demo -> {
                    demo.liveAction("STEP 4 — VERIFY NO DUPLICATE ROW WAS SAVED");
                    DatabaseState afterState = db.readSnapshot();
                    boolean duplicateCandidateExists = afterState.students().values().stream()
                            .anyMatch(st -> st.name().startsWith(duplicateName + " " + suffix) && st.email().equalsIgnoreCase(duplicateEmail));
                    int after = afterState.students().size();
                    if (duplicateCandidateExists || after != before) {
                        throw new IllegalStateException("UNIQUE constraint verification failed. Candidate exists=" + duplicateCandidateExists + ", counts=" + before + " → " + after);
                    }
                    demo.liveAction("✓ Original student remains unchanged. Duplicate candidate does not exist.");
                    demo.liveAction("Student count unchanged: " + before + " → " + after + ". No invalid commit was written.");
                    append(transactionLog, "UNIQUE constraint failure verified | student count remains " + after + "; no duplicate row committed.");
                    refreshAll();
                    demo.complete("EXPECTED UNIQUE CONSTRAINT FAILURE VERIFIED. The duplicate email was rejected; the original student remains and the student count is unchanged.");
                }
        );
        startAcidAnimation("Unique constraint test", steps);
    }

    private void runAcidCommitDemo() throws Exception {
        long suffix = System.currentTimeMillis() % 1_000_000;
        String name = "ACID Demo Student " + suffix;
        String email = "acid.demo." + suffix + "@kernel.local";
        String code = "AC" + suffix;
        String title = "ACID Demo Course " + suffix;
        TransactionResult tr = db.transact("ACID multi-table commit", List.of("student-email:" + email, "course-code:" + code), s -> {
            int studentId = s.nextStudentId();
            s.students().put(studentId, new Student(studentId, name, email));
            int courseId = s.nextCourseId();
            s.courses().put(courseId, new Course(courseId, code, title, 3));
            int enrollmentId = s.nextEnrollmentId();
            s.enrollments().put(enrollmentId, new Enrollment(enrollmentId, studentId, courseId, "2026-ACID-Lab", "A"));
        });
        append(transactionLog, "COMMIT successful | seq=" + tr.sequence() + " | inserted 1 Student + 1 Course + 1 Enrollment atomically | " + tr.elapsedMillis() + " ms.");
        append(transactionLog, "The next WAL snapshot contains all three changes. Refresh counts or inspect the JOIN tab.");
        refreshAll();
    }

    private void runRollbackDemo() throws Exception {
        long suffix = System.currentTimeMillis() % 1_000_000_000L;
        int before = db.readSnapshot().students().size();
        String committedName = "AutoCommit Demo Student " + suffix;
        String committedEmail = "autocommit.demo." + suffix + "@kernel.local";
        TransactionResult autoCommit = db.transact("Auto-commit valid student", List.of("student-email:" + committedEmail), state -> {
            int id = state.nextStudentId();
            state.students().put(id, new Student(id, committedName, committedEmail));
        });

        String rollbackEmail = "rollback.demo." + suffix + "@kernel.local";
        boolean rollbackRejected = false;
        String rejectionReason = "";
        try {
            db.transact("Atomicity rollback test", List.of("student-email:" + rollbackEmail, "enrollment:999999"), state -> {
                int id = state.nextStudentId();
                state.students().put(id, new Student(id, "Must Not Persist " + suffix, rollbackEmail));
                int enrollmentId = state.nextEnrollmentId();
                // Deliberate FK violation forces validation to fail after the student was staged.
                state.enrollments().put(enrollmentId, new Enrollment(enrollmentId, 999999, 999999, "Rollback-Lab", "A"));
            });
        } catch (Exception expected) {
            rollbackRejected = true;
            rejectionReason = expected.getMessage();
        }

        DatabaseState afterState = db.readSnapshot();
        boolean committedStudentExists = afterState.students().values().stream().anyMatch(st -> st.email().equalsIgnoreCase(committedEmail));
        boolean rolledBackStudentExists = afterState.students().values().stream().anyMatch(st -> st.email().equalsIgnoreCase(rollbackEmail));
        int after = afterState.students().size();
        if (!rollbackRejected || !committedStudentExists || rolledBackStudentExists) {
            throw new IllegalStateException("Auto-commit/rollback verification failed. committedPresent=" + committedStudentExists
                    + ", rollbackRejected=" + rollbackRejected + ", rolledBackStudentPresent=" + rolledBackStudentExists + ". " + rejectionReason);
        }
        append(transactionLog, "AUTO-COMMIT VERIFIED | seq=" + autoCommit.sequence() + " | " + committedName + " (" + committedEmail + ") was persisted.");
        append(transactionLog, "ROLLBACK VERIFIED | rejection: " + rejectionReason);
        append(transactionLog, "The staged student 'Must Not Persist " + suffix + "' and invalid enrollment were both discarded.");
        append(transactionLog, "Student count: " + before + " → " + after + " (+1 expected committed student); rolled-back student exists=false.");
        refreshAll();
    }

    private void runUniqueFailureDemo() throws Exception {
        List<Student> existing = db.students();
        if (existing.isEmpty()) throw new IllegalStateException("Add a student first.");
        String duplicateEmail = existing.get(0).email();
        int before = db.readSnapshot().students().size();
        try {
            db.transact("Unique email constraint test", List.of("student-email:" + duplicateEmail.toLowerCase(Locale.ROOT)), s -> {
                int id = s.nextStudentId();
                s.students().put(id, new Student(id, "Duplicate Email Test", duplicateEmail));
            });
            append(transactionLog, "UNEXPECTED: duplicate email was accepted.");
        } catch (Exception expected) {
            append(transactionLog, "CONSISTENCY check rejected duplicate email: " + expected.getMessage());
            append(transactionLog, "Student count remains " + before + "; no invalid state was committed.");
        }
        refreshAll();
    }

    private void runConcurrentDatabaseTest() {
        if (concurrentButton != null) concurrentButton.setDisable(true);
        if (removeWorkerRowsButton != null) removeWorkerRowsButton.setDisable(true);
        OperationDemo demo = openOperationDemo("Run 4 database workers (60 linked 3-table transactions)");
        long runId = System.currentTimeMillis();
        String runPrefix = "worker.demo." + runId + ".";
        String coursePrefix = "WDEMO-" + runId + "-";
        if (demo != null) demo.markRunning("Four Java worker threads are running 15 atomic transactions each. Every successful transaction inserts a Student, a unique Course, and an Enrollment linking them. All committed rows remain in the database.");
        append(concurrencyLog, now() + " | Starting four Java worker threads; student tag=" + runPrefix + ", course-code tag=" + coursePrefix + ". Each transaction inserts Student + Course + Enrollment and committed rows are retained.");
        labExecutor.submit(() -> {
            long started = System.nanoTime();
            int workers = 4, perWorker = 15;
            CountDownLatch ready = new CountDownLatch(workers);
            CountDownLatch startGate = new CountDownLatch(1);
            ExecutorService pool = Executors.newFixedThreadPool(workers);
            AtomicInteger completed = new AtomicInteger();
            AtomicInteger failed = new AtomicInteger();
            java.util.concurrent.atomic.AtomicIntegerArray perWorkerSuccess = new java.util.concurrent.atomic.AtomicIntegerArray(workers);
            java.util.concurrent.atomic.AtomicIntegerArray perWorkerFailed = new java.util.concurrent.atomic.AtomicIntegerArray(workers);
            java.util.ArrayList<Future<?>> futures = new java.util.ArrayList<>();
            try {
                for (int w = 1; w <= workers; w++) {
                    final int workerId = w;
                    futures.add(pool.submit(() -> {
                        ready.countDown();
                        startGate.await();
                        for (int i = 1; i <= perWorker; i++) {
                            String email = runPrefix + "w" + workerId + "." + String.format(Locale.ROOT, "%03d", i) + "@bench.kernel";
                            String recordName = "Worker Demo " + runId + " W" + workerId + " #" + i;
                            String courseCode = coursePrefix + "W" + workerId + "-" + String.format(Locale.ROOT, "%02d", i);
                            String courseTitleText = recordName + " Course";
                            String semester = "2026-WORKER-DEMO";
                            final int[] committedIds = {-1, -1, -1};
                            String detail;
                            try {
                                String walOperation = "INSERT Student(name='" + recordName + "', email='" + email
                                        + "'); INSERT Course(code='" + courseCode + "', title='" + courseTitleText
                                        + "', credits=3); INSERT Enrollment(student/course linked, semester='" + semester + "', grade='A')";
                                TransactionResult tr = db.transact("worker-" + workerId + " insert Student+Course+Enrollment",
                                        List.of("student-email:" + email, "course-code:" + courseCode,
                                                "worker-link:" + runId + ":" + workerId + ":" + i),
                                        walOperation, state -> {
                                            int id = state.nextStudentId();
                                            int courseId = state.nextCourseId();
                                            int enrollmentId = state.nextEnrollmentId();
                                            state.students().put(id, new Student(id, recordName, email));
                                            state.courses().put(courseId, new Course(courseId, courseCode, courseTitleText, 3));
                                            state.enrollments().put(enrollmentId,
                                                    new Enrollment(enrollmentId, id, courseId, semester, "A"));
                                            committedIds[0] = id;
                                            committedIds[1] = courseId;
                                            committedIds[2] = enrollmentId;
                                        });
                                completed.incrementAndGet();
                                perWorkerSuccess.incrementAndGet(workerId - 1);
                                detail = "COMMIT Student ID=" + committedIds[0] + " | Course ID=" + committedIds[1]
                                        + " | Enrollment ID=" + committedIds[2] + " | WAL seq=" + tr.sequence();
                            } catch (Exception ex) {
                                failed.incrementAndGet();
                                perWorkerFailed.incrementAndGet(workerId - 1);
                                detail = "FAILED: " + ex.getClass().getSimpleName() + " — " + ex.getMessage();
                            }
                            if (demo != null) demo.workerProgress(workerId, i, perWorker, detail);
                        }
                        return null;
                    }));
                }
                if (!ready.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("Workers did not become ready.");
                started = System.nanoTime();
                startGate.countDown();
                for (Future<?> future : futures) future.get();
            } catch (Exception ex) {
                failed.incrementAndGet();
                if (demo != null) demo.appendEvent("Worker harness error: " + ex.getMessage());
            } finally {
                pool.shutdownNow();
            }
            long elapsed = Math.max(1, (System.nanoTime() - started) / 1_000_000);
            DatabaseState finalState = db.readSnapshot();
            java.util.List<Student> runStudents = finalState.students().values().stream()
                    .filter(st -> st.email().startsWith(runPrefix)).toList();
            java.util.Set<Integer> runStudentIds = runStudents.stream().map(Student::id).collect(java.util.stream.Collectors.toSet());
            int actualStudentRows = runStudents.size();
            int actualCourseRows = (int) finalState.courses().values().stream().filter(course -> course.code().startsWith(coursePrefix)).count();
            int actualEnrollmentRows = (int) finalState.enrollments().values().stream().filter(en -> runStudentIds.contains(en.studentId())).count();
            int actualTotalRows = actualStudentRows + actualCourseRows + actualEnrollmentRows;
            int finalCompleted = completed.get();
            int finalFailed = failed.get();
            double throughput = finalCompleted * 1000.0 / elapsed;
            StringBuilder result = new StringBuilder();
            result.append("FOUR-WORKER PERSISTENT THREE-TABLE INSERT TEST\n")
                    .append("Workers: 4; attempted atomic transactions: ").append(workers * perWorker).append(" (4 × 15)\n")
                    .append("Each successful transaction inserts 1 Student + 1 Course + 1 Enrollment (foreign-key linked).\n")
                    .append("Successful commit calls: ").append(finalCompleted).append("; failed transactions: ").append(finalFailed).append("\n")
                    .append("Verified persisted rows for this run: Students=").append(actualStudentRows)
                    .append(" | Courses=").append(actualCourseRows).append(" | Enrollments=").append(actualEnrollmentRows)
                    .append(" | TOTAL RELATIONAL ROWS=").append(actualTotalRows).append("\n")
                    .append("Current relation totals: Students=").append(finalState.students().size())
                    .append(" | Courses=").append(finalState.courses().size())
                    .append(" | Enrollments=").append(finalState.enrollments().size()).append("\n")
                    .append("Starting totals: Students=").append(demo == null ? "see metrics" : demo.beforeState.students)
                    .append(" | Courses=").append(demo == null ? "see metrics" : demo.beforeState.courses)
                    .append(" | Enrollments=").append(demo == null ? "see metrics" : demo.beforeState.enrollments).append("\n")
                    .append("Elapsed: ").append(elapsed).append(" ms; committed linked transactions/second: ").append(String.format(Locale.ROOT, "%.2f", throughput)).append("\n")
                    .append("Per-worker outcomes: ");
            for (int i = 0; i < workers; i++) {
                result.append("W").append(i + 1).append(" ").append(perWorkerSuccess.get(i)).append(" committed / ").append(perWorkerFailed.get(i)).append(" failed");
                if (i < workers - 1) result.append("; ");
            }
            result.append("\nAll committed Student, Course and Enrollment rows remain persisted. No automatic cleanup ran; the manual cleanup button removes all three related row types together.");
            String output = result.toString();
            Platform.runLater(() -> {
                append(concurrencyLog, now() + " | " + output.replace("\n", "\n" + now() + " | "));
                append(concurrencyLog, "Verification: Student=" + actualStudentRows + ", Course=" + actualCourseRows
                        + ", Enrollment=" + actualEnrollmentRows + ", total rows=" + actualTotalRows
                        + " / " + finalCompleted + " successful three-table commits for tag " + runPrefix + ".");
                if (concurrentButton != null) concurrentButton.setDisable(false);
                if (removeWorkerRowsButton != null) removeWorkerRowsButton.setDisable(false);
                refreshAll();
                if (demo != null) demo.complete(output + "\n\nVerified row counts: Student=" + actualStudentRows
                        + ", Course=" + actualCourseRows + ", Enrollment=" + actualEnrollmentRows
                        + "; each successful transaction should contribute one row to each relation. Counts match commits="
                        + (actualStudentRows == finalCompleted && actualCourseRows == finalCompleted && actualEnrollmentRows == finalCompleted));
            });
        });
    }

    private void runFairnessTest() {
        if (fairnessButton != null) fairnessButton.setDisable(true);
        OperationDemo demo = openOperationDemo("Compare fair vs non-fair lock");
        if (demo != null) demo.markRunning("The same critical-section workload is being run with both ReentrantLock configurations.");
        append(concurrencyLog, now() + " | Comparing fair and non-fair lock acquisition...");
        System.out.println("[KernelDB] Starting fair vs non-fair lock comparison.");
        labExecutor.submit(() -> {
            String output;
            try {
                FairnessExperiment.Result unfair = FairnessExperiment.run(false, 4, 25);
                FairnessExperiment.Result fair = FairnessExperiment.run(true, 4, 25);
                StringBuilder b = new StringBuilder();
                appendExperiment(b, unfair);
                appendExperiment(b, fair);
                b.append("Interpretation: fair ReentrantLock discourages barging and generally improves queue fairness. This short experiment reports actual waits; it is not proof that starvation is impossible under every OS schedule.\n");
                output = b.toString();
            } catch (Exception ex) {
                output = "Fairness experiment failed: " + ex.getMessage() + "\n";
            }
            String finalOutput = output;
            Platform.runLater(() -> {
                append(concurrencyLog, finalOutput);
                if (fairnessButton != null) fairnessButton.setDisable(false);
                if (demo != null) {
                    demo.markWorkerLanesAsMeasured("The FAIR and NON-FAIR worker measurements are shown in the result log.");
                    demo.complete(finalOutput);
                }
                System.out.println("[KernelDB] Fair/non-fair experiment finished. See the measured worker wait times above.");
            });
        });
    }

    private static void appendExperiment(StringBuilder b, FairnessExperiment.Result result) {
        b.append("\nLOCK MODE: ").append(result.fairLock() ? "FAIR" : "NON-FAIR")
                .append(" | workers=").append(result.workers())
                .append(" | operations/worker=").append(result.operationsPerWorker())
                .append(" | elapsed=").append(result.elapsedMillis()).append(" ms")
                .append(" | max observed single wait=").append(result.maxObservedWaitMillis()).append(" ms\n");
        for (FairnessExperiment.WorkerResult w : result.workerResults()) {
            b.append("  Worker ").append(w.workerId()).append(": completed ").append(w.completedOperations())
                    .append(" | max wait ").append(w.maxWaitMillis()).append(" ms | cumulative wait ")
                    .append(w.totalWaitMillis()).append(" ms\n");
        }
    }

    private void runConcurrentPageRequestTest() {
        if (pageRequestsButton != null) pageRequestsButton.setDisable(true);
        OperationDemo demo = openOperationDemo("Run 4 random page-request workers");
        if (demo != null) demo.markRunning("Four threads will issue 100 real page requests through the shared page buffer. Each request is counted as a success or a failure and final cache counters are reported.");
        append(concurrencyLog, now() + " | Starting four workers against the persisted 4 KB page file...");
        labExecutor.submit(() -> {
            String output;
            try {
                int pages = db.pageMetrics().pagesOnDisk();
                if (pages < 1) throw new IllegalStateException("The database page file has no pages yet.");
                db.resetPageMetrics();
                int workers = 4, requestsPerWorker = 25;
                ExecutorService pool = Executors.newFixedThreadPool(workers);
                CountDownLatch ready = new CountDownLatch(workers);
                CountDownLatch startGate = new CountDownLatch(1);
                java.util.ArrayList<Future<?>> futures = new java.util.ArrayList<>();
                AtomicInteger successes = new AtomicInteger();
                AtomicInteger failures = new AtomicInteger();
                java.util.concurrent.atomic.AtomicIntegerArray workerSuccesses = new java.util.concurrent.atomic.AtomicIntegerArray(workers);
                java.util.concurrent.atomic.AtomicIntegerArray workerFailures = new java.util.concurrent.atomic.AtomicIntegerArray(workers);
                long started = 0;
                try {
                    for (int w = 1; w <= workers; w++) {
                        final int workerId = w;
                        futures.add(pool.submit(() -> {
                            ready.countDown(); startGate.await();
                            for (int i = 0; i < requestsPerWorker; i++) {
                                int pageIndex = ThreadLocalRandom.current().nextInt(pages);
                                try {
                                    db.requestPage(pageIndex);
                                    successes.incrementAndGet(); workerSuccesses.incrementAndGet(workerId - 1);
                                    if (demo != null) demo.workerProgress(workerId, i + 1, requestsPerWorker, "SUCCESS requestPage(" + pageIndex + ")");
                                } catch (Exception ex) {
                                    failures.incrementAndGet(); workerFailures.incrementAndGet(workerId - 1);
                                    if (demo != null) demo.workerProgress(workerId, i + 1, requestsPerWorker, "FAILED requestPage(" + pageIndex + "): " + ex.getClass().getSimpleName() + " — " + ex.getMessage());
                                }
                            }
                            return null;
                        }));
                    }
                    if (!ready.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("Workers did not become ready.");
                    started = System.nanoTime();
                    startGate.countDown();
                    for (Future<?> future : futures) future.get();
                    long elapsed = Math.max(1, (System.nanoTime() - started) / 1_000_000);
                    PageBufferManager.Metrics m = db.pageMetrics();
                    StringBuilder b = new StringBuilder("RANDOM PAGE-REQUEST WORKER TEST\n")
                            .append("Requests attempted: ").append(workers * requestsPerWorker).append(" (4 workers × 25)\n")
                            .append("Successful page requests: ").append(successes.get()).append("; failed page requests: ").append(failures.get()).append("\n")
                            .append("Pages on disk: ").append(m.pagesOnDisk()).append("; buffer capacity: ").append(m.capacity()).append("; resident: ").append(m.pagesInBuffer()).append("\n")
                            .append("Cache hits: ").append(m.hits()).append("; misses: ").append(m.misses()).append("; FileChannel page reads: ").append(m.filePageReads())
                            .append("; evictions: ").append(m.evictions()).append("; hit rate: ").append(String.format(Locale.ROOT, "%.1f", m.hitRatePercent())).append("%\n")
                            .append("Elapsed: ").append(elapsed).append(" ms; request throughput: ").append(String.format(Locale.ROOT, "%.2f", successes.get() * 1000.0 / elapsed)).append(" requests/s\n");
                    for (int i = 0; i < workers; i++) b.append("Worker ").append(i + 1).append(": ").append(workerSuccesses.get(i)).append(" successful / ").append(workerFailures.get(i)).append(" failed\n");
                    b.append("These are application-level FileChannel page reads, not a count of physical disk-device operations.");
                    output = b.toString();
                } finally { pool.shutdownNow(); }
            } catch (Exception ex) {
                output = "Page-request worker experiment failed: " + ex.getClass().getSimpleName() + " — " + ex.getMessage()
                        + "\nThe error is shown here instead of being silently ignored.";
            }
            String finalOutput = output;
            Platform.runLater(() -> {
                append(concurrencyLog, now() + " | " + finalOutput.replace("\n", "\n" + now() + " | "));
                if (pageRequestsButton != null) pageRequestsButton.setDisable(false);
                refreshAll();
                if (demo != null) demo.complete(finalOutput);
            });
        });
    }

    private void runInvalidPageRequestTest() {
        if (invalidPageRequestButton != null) invalidPageRequestButton.setDisable(true);
        OperationDemo demo = openOperationDemo("Test invalid page request (expected failure)");
        if (demo != null) demo.markRunning("This controlled test asks the real page-buffer API for pageId == pageCount, which is outside the valid range. It should reject the request without changing rows or cache counters.");
        append(concurrencyLog, now() + " | Starting controlled invalid-page request. This is an expected-failure test, not part of the 100-request success workload.");
        labExecutor.submit(() -> {
            int pageCount = 0;
            int studentsBefore = db.students().size();
            int studentsAfter = studentsBefore;
            long requestsBefore = -1;
            long requestsAfter = -1;
            boolean rejected = false;
            String exceptionDetails = "";
            try {
                PageBufferManager.Metrics before = db.pageMetrics();
                pageCount = before.pagesOnDisk();
                requestsBefore = before.requests();
                try {
                    db.requestPage(pageCount); // Valid page IDs are 0 .. pageCount - 1.
                    exceptionDetails = "ERROR: requestPage accepted the invalid one-past-end page ID.";
                } catch (IndexOutOfBoundsException expected) {
                    rejected = true;
                    exceptionDetails = expected.getClass().getSimpleName() + " — " + expected.getMessage();
                } catch (Exception unexpected) {
                    exceptionDetails = "UNEXPECTED exception (not the expected bounds rejection): "
                            + unexpected.getClass().getSimpleName() + " — " + unexpected.getMessage();
                }
            } catch (Exception setupFailure) {
                exceptionDetails = "Could not prepare the invalid-page test: "
                        + setupFailure.getClass().getSimpleName() + " — " + setupFailure.getMessage();
            }
            try { requestsAfter = db.pageMetrics().requests(); }
            catch (Exception ex) { exceptionDetails += "\nCould not read final request counter: " + ex.getMessage(); }
            studentsAfter = db.students().size();
            String report = "CONTROLLED INVALID-PAGE REQUEST TEST\n"
                    + "Valid page ID range: 0 .. " + (pageCount - 1) + "; deliberately requested page ID=" + pageCount + "\n"
                    + "Expected bounds rejection observed: " + rejected + "\n"
                    + "Actual outcome: " + exceptionDetails + "\n"
                    + "Page request counter: " + requestsBefore + " → " + requestsAfter + " (invalid index should be rejected before a normal request is counted)\n"
                    + "Student count before/after: " + studentsBefore + " → " + studentsAfter + " (database rows unchanged).\n"
                    + "Purpose: compare this real rejected request with successful requestPage(pageId) entries in the four-worker page-request log.";
            String finalReport = report;
            boolean finalRejected = rejected;
            final int finalStudentsBefore = studentsBefore;
            final int finalStudentsAfter = studentsAfter;
            final long finalRequestsBefore = requestsBefore;
            final long finalRequestsAfter = requestsAfter;
            Platform.runLater(() -> {
                append(concurrencyLog, now() + " | " + finalReport.replace("\n", "\n" + now() + " | "));
                if (invalidPageRequestButton != null) invalidPageRequestButton.setDisable(false);
                refreshAll();
                if (demo != null) {
                    if (finalRejected && finalStudentsBefore == finalStudentsAfter && finalRequestsBefore == finalRequestsAfter) demo.complete(finalReport);
                    else demo.fail(finalReport);
                }
            });
        });
    }

    private void runPageBufferBenchmark() {
        if (pageBenchmarkButton != null) pageBenchmarkButton.setDisable(true);
        OperationDemo demo = openOperationDemo("Run 3-pass page I/O benchmark");
        if (demo != null) demo.markRunning("Three sequential passes are requesting every on-disk page through the shared page buffer cache. The measured counters will appear below.");
        append(recoveryLog, now() + " | Starting 3-pass sequential page benchmark...");
        System.out.println("[KernelDB] Starting 3-pass sequential page I/O benchmark.");
        labExecutor.submit(() -> {
            String output;
            try {
                int pages = db.pageMetrics().pagesOnDisk();
                if (pages < 1) throw new IllegalStateException("The database page file has no pages yet.");
                db.resetPageMetrics();
                long started = System.nanoTime();
                for (int pass = 1; pass <= 3; pass++) {
                    for (int p = 0; p < pages; p++) db.requestPage(p);
                    if (demo != null) demo.setOverallProgress(pass / 3.0, "Sequential scan pass " + pass + " of 3 finished.");
                }
                long elapsed = (System.nanoTime() - started) / 1_000_000;
                PageBufferManager.Metrics m = db.pageMetrics();
                output = "3 sequential passes over " + pages + " pages = " + (pages * 3L) + " page requests in " + elapsed + " ms.\n"
                        + "Requests=" + m.requests() + ", hits=" + m.hits() + ", misses=" + m.misses()
                        + ", FileChannel reads=" + m.filePageReads() + ", LRU evictions=" + m.evictions()
                        + ", hit rate=" + String.format(Locale.ROOT, "%.1f", m.hitRatePercent()) + "%\n"
                        + (pages <= m.capacity() ? "Expected: after the first pass warms the cache, later passes should mostly hit." : "The working set is larger than the 32-page buffer; sequential passes can evict earlier pages before reuse.") + "\n";
            } catch (Exception ex) {
                output = "Page I/O benchmark failed: " + ex.getMessage() + "\n";
            }
            String finalOutput = output;
            Platform.runLater(() -> {
                append(recoveryLog, finalOutput);
                if (pageBenchmarkButton != null) pageBenchmarkButton.setDisable(false);
                refreshAll();
                System.out.println("[KernelDB] Page I/O benchmark finished. " + finalOutput.replace('\n', ' '));
                if (demo != null) demo.complete(finalOutput);
            });
        });
    }

    private void configureTables() {
        studentTable.setItems(studentRows); courseTable.setItems(courseRows);
        enrollmentTable.setItems(enrollmentRows); joinTable.setItems(joinRows);
        pageExplorerTable.setItems(pageExplorerRows);
        for (TableView<?> t : List.of(studentTable, courseTable, enrollmentTable, joinTable, pageExplorerTable)) {
            t.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
            t.setPrefHeight(260);
            t.setFixedCellSize(30);
            t.getStyleClass().add("kerneldb-table");
            t.setStyle("-fx-background-color: #101a2c; -fx-control-inner-background: #101a2c; -fx-text-background-color: #e2e8f0;");
        }
        studentTable.setPrefHeight(320);
        enrollmentTable.setPrefHeight(300);
        joinTable.setPrefHeight(320);
        pageExplorerTable.setPrefHeight(340);
        pageExplorerTable.setPlaceholder(body("No pages match the selected filter (or data/kernel.pages is empty)."));
    }

    private void configureStudentTable() {
        TableColumn<Student, Number> id = new TableColumn<>("ID"); id.setCellValueFactory(d -> new ReadOnlyIntegerWrapper(d.getValue().id()));
        TableColumn<Student, String> name = new TableColumn<>("Name"); name.setCellValueFactory(d -> new ReadOnlyStringWrapper(d.getValue().name()));
        TableColumn<Student, String> email = new TableColumn<>("Email"); email.setCellValueFactory(d -> new ReadOnlyStringWrapper(d.getValue().email()));
        studentTable.getColumns().setAll(id, name, email);
    }

    private void configureCourseTable() {
        TableColumn<Course, Number> id = new TableColumn<>("ID"); id.setCellValueFactory(d -> new ReadOnlyIntegerWrapper(d.getValue().id()));
        TableColumn<Course, String> code = new TableColumn<>("Code"); code.setCellValueFactory(d -> new ReadOnlyStringWrapper(d.getValue().code()));
        TableColumn<Course, String> title = new TableColumn<>("Title"); title.setCellValueFactory(d -> new ReadOnlyStringWrapper(d.getValue().title()));
        TableColumn<Course, Number> credits = new TableColumn<>("Credits"); credits.setCellValueFactory(d -> new ReadOnlyIntegerWrapper(d.getValue().credits()));
        courseTable.getColumns().setAll(id, code, title, credits);
    }

    private void configureEnrollmentTable() {
        TableColumn<Enrollment, Number> id = new TableColumn<>("ID"); id.setCellValueFactory(d -> new ReadOnlyIntegerWrapper(d.getValue().id()));
        TableColumn<Enrollment, Number> student = new TableColumn<>("Student ID"); student.setCellValueFactory(d -> new ReadOnlyIntegerWrapper(d.getValue().studentId()));
        TableColumn<Enrollment, Number> course = new TableColumn<>("Course ID"); course.setCellValueFactory(d -> new ReadOnlyIntegerWrapper(d.getValue().courseId()));
        TableColumn<Enrollment, String> semester = new TableColumn<>("Semester"); semester.setCellValueFactory(d -> new ReadOnlyStringWrapper(d.getValue().semester()));
        TableColumn<Enrollment, String> grade = new TableColumn<>("Grade"); grade.setCellValueFactory(d -> new ReadOnlyStringWrapper(d.getValue().grade()));
        enrollmentTable.getColumns().setAll(id, student, course, semester, grade);
    }

    private void configureJoinTable() {
        TableColumn<JoinedEnrollment, Number> id = new TableColumn<>("Enrollment ID"); id.setCellValueFactory(d -> new ReadOnlyObjectWrapper<Number>(d.getValue().enrollmentId()));
        TableColumn<JoinedEnrollment, String> student = new TableColumn<>("Student"); student.setCellValueFactory(d -> new ReadOnlyStringWrapper(d.getValue().studentName()));
        TableColumn<JoinedEnrollment, String> course = new TableColumn<>("Course"); course.setCellValueFactory(d -> new ReadOnlyStringWrapper(d.getValue().courseTitle()));
        TableColumn<JoinedEnrollment, String> semester = new TableColumn<>("Semester"); semester.setCellValueFactory(d -> new ReadOnlyStringWrapper(d.getValue().semester()));
        TableColumn<JoinedEnrollment, String> grade = new TableColumn<>("Grade"); grade.setCellValueFactory(d -> new ReadOnlyStringWrapper(d.getValue().grade()));
        joinTable.getColumns().setAll(id, student, course, semester, grade);
    }

    private void configurePageExplorerTable() {
        TableColumn<InspectedPage, Number> pageIdCol = new TableColumn<>("Page ID");
        pageIdCol.setCellValueFactory(d -> new ReadOnlyIntegerWrapper(d.getValue().pageId()));

        TableColumn<InspectedPage, String> tableCol = new TableColumn<>("Table");
        tableCol.setCellValueFactory(d -> new ReadOnlyStringWrapper(d.getValue().tableName()));

        TableColumn<InspectedPage, Number> recordsCol = new TableColumn<>("Record Count");
        recordsCol.setCellValueFactory(d -> new ReadOnlyIntegerWrapper(d.getValue().recordCount()));

        TableColumn<InspectedPage, Number> offsetCol = new TableColumn<>("Byte Offset");
        offsetCol.setCellValueFactory(d -> new ReadOnlyLongWrapper(d.getValue().byteOffset()));

        TableColumn<InspectedPage, Number> sizeCol = new TableColumn<>("Page Size");
        sizeCol.setCellValueFactory(d -> new ReadOnlyIntegerWrapper(d.getValue().pageSize()));

        TableColumn<InspectedPage, String> lruStatusCol = new TableColumn<>("Buffer Status");
        lruStatusCol.setCellValueFactory(d -> new ReadOnlyStringWrapper(d.getValue().lruStatus()));

        TableColumn<InspectedPage, String> lruPosCol = new TableColumn<>("Buffer Position");
        lruPosCol.setCellValueFactory(d -> new ReadOnlyStringWrapper(d.getValue().lruPosition()));

        pageExplorerTable.getColumns().setAll(
                pageIdCol, tableCol, recordsCol, offsetCol, sizeCol, lruStatusCol, lruPosCol);

        pageExplorerTable.getSelectionModel().selectedItemProperty().addListener((obs, oldSelection, selected) -> {
            if (loadSelectedPageButton != null) {
                loadSelectedPageButton.setDisable(selected == null);
            }
            updateSelectedPageDetails(selected);
        });
    }

    private void configureInputs() {
        for (TextField field : List.of(studentName, studentEmail, courseCode, courseTitle,
                courseCredits, enrollmentStudentId, enrollmentCourseId, enrollmentSemester, newGradeField,
                walCrudStudentId, walCrudStudentName, walCrudStudentEmail, studentLookupId)) {
            field.setStyle("-fx-background-color: #101a2c; -fx-text-fill: #e2e8f0; -fx-prompt-text-fill: #7d8ca6; -fx-border-color: #2b3a53; -fx-border-radius: 5; -fx-background-radius: 5; -fx-padding: 8;");
        }
        for (ComboBox<?> combo : List.of(enrollmentGrade, queryGrade, pageTableFilter)) {
            combo.setStyle("-fx-background-color: #101a2c; -fx-text-fill: #e2e8f0;");
        }
    }

    private void refreshAll() {
        if (db == null) return;
        studentRows.setAll(db.students()); courseRows.setAll(db.courses()); enrollmentRows.setAll(db.enrollments());
        String currentGradeFilter = queryGrade.getValue() == null || "All grades".equals(queryGrade.getValue()) ? "" : queryGrade.getValue();
        joinRows.setAll(db.joinedEnrollments(currentGradeFilter));
        studentsMetric.setText(Integer.toString(studentRows.size()));
        coursesMetric.setText(Integer.toString(courseRows.size()));
        enrollmentsMetric.setText(Integer.toString(enrollmentRows.size()));
        commitsMetric.setText(Long.toString(db.commitCount()));
        rollbacksMetric.setText(Long.toString(db.rollbackCount()));
        sequenceMetric.setText(Long.toString(db.currentSequence()));
        lockCountMetric.setText(Long.toString(db.lockAcquisitionCount()));
        maxWaitMetric.setText(Long.toString(db.maxSingleLockWaitMillis()));
        String pageSummary = "Page metrics unavailable";
        try {
            PageBufferManager.Metrics pm = db.pageMetrics();
            pageCountMetric.setText(Integer.toString(pm.pagesOnDisk()));
            cacheHitsMetric.setText(Long.toString(pm.hits()));
            cacheMissesMetric.setText(Long.toString(pm.misses()));
            fileReadsMetric.setText(Long.toString(pm.filePageReads()));
            evictionsMetric.setText(Long.toString(pm.evictions()));
            hitRateMetric.setText(String.format(Locale.ROOT, "%.1f%%", pm.hitRatePercent()));
            pageSummary = "Pages " + pm.pagesOnDisk() + " | cache hits " + pm.hits() + " | misses " + pm.misses();
            refreshPageExplorer(pm);
        } catch (Exception ex) {
            pageCountMetric.setText("ERR");
            pageSummary = "Page metrics error: " + ex.getMessage();
            handlePageExplorerError(ex);
        }
        String storageWarning = db.storageWarning();
        statusLabel.setText("Ready  •  WAL seq " + db.currentSequence() + "  •  Locks " + db.lockAcquisitionCount()
                + "  •  Max lock wait " + db.maxSingleLockWaitMillis() + " ms  •  " + pageSummary
                + "  •  CSV: " + db.csvDatasetPath() + (storageWarning.isBlank() ? "" : "  •  WARNING: " + storageWarning));
    }

    /**
     * Populates the Database Pages Explorer table, overview cards, page buffer order,
     * and selected-page details using db.inspectPageOnDisk(pageId) so metrics are never corrupted.
     */
    private void refreshPageExplorer(PageBufferManager.Metrics pm) throws Exception {
        long fileBytes = db.pageFileSizeBytes();
        int pageSize = PageBufferManager.PAGE_SIZE;
        List<Integer> lruOrder = db.cachedPageIndexes();

        // Update Section A overview cards
        pagesExplorerTotalMetric.setText(String.format(Locale.ROOT, "%,d", pm.pagesOnDisk()));
        pagesExplorerPageSizeMetric.setText(String.format(Locale.ROOT, "%,d B (%.1f KB)", pageSize, pageSize / 1024.0));
        pagesExplorerFileSizeMetric.setText(String.format(Locale.ROOT, "%,d B (%.1f KB)", fileBytes, fileBytes / 1024.0));
        pagesExplorerBufferUsageMetric.setText(pm.pagesInBuffer() + " / " + pm.capacity() + " pages");
        pagesExplorerHitsMetric.setText(String.format(Locale.ROOT, "%,d", pm.hits()));
        pagesExplorerMissesMetric.setText(String.format(Locale.ROOT, "%,d", pm.misses()));

        // Update Section E compact metrics cards
        pagesMetricRequests.setText(String.format(Locale.ROOT, "%,d", pm.requests()));
        pagesMetricHits.setText(String.format(Locale.ROOT, "%,d", pm.hits()));
        pagesMetricMisses.setText(String.format(Locale.ROOT, "%,d", pm.misses()));
        pagesMetricFileReads.setText(String.format(Locale.ROOT, "%,d", pm.filePageReads()));
        pagesMetricHitRate.setText(String.format(Locale.ROOT, "%.1f%%", pm.hitRatePercent()));
        pagesMetricEvictions.setText(String.format(Locale.ROOT, "%,d", pm.evictions()));
        pagesMetricBufferCap.setText(pm.pagesInBuffer() + " / " + pm.capacity() + " pages");

        // Inspect all pages on disk without touching page cache or request counters
        InspectedPage previousSelection = pageExplorerTable.getSelectionModel().getSelectedItem();
        Integer selectedPageId = previousSelection != null ? previousSelection.pageId() : null;

        List<InspectedPage> inspectedPages = new ArrayList<>(pm.pagesOnDisk());
        for (int pageId = 0; pageId < pm.pagesOnDisk(); pageId++) {
            byte[] rawPage = db.inspectPageOnDisk(pageId);
            inspectedPages.add(decodeInspectedPage(pageId, rawPage, lruOrder));
        }
        allInspectedPages = List.copyOf(inspectedPages);
        applyPageTableFilter(selectedPageId);

        // Update LRU-buffer contents display (ordered from LRU to MRU)
        if (lruOrder.isEmpty()) {
            lruBufferContentsLabel.setText("page buffer is currently empty (0 / " + pm.capacity()
                    + " pages cached). Select any page below and click \"Load Selected Page into the page buffer\" or run a page benchmark.");
        } else {
            StringBuilder lruText = new StringBuilder("LRU (Least Recently Used)  →  ");
            for (int i = 0; i < lruOrder.size(); i++) {
                int cachedPageId = lruOrder.get(i);
                String tableTag = (cachedPageId >= 0 && cachedPageId < inspectedPages.size())
                        ? inspectedPages.get(cachedPageId).tableName()
                        : "PAGE";
                lruText.append("[#").append(i + 1).append(": Page ").append(cachedPageId)
                        .append(" (").append(tableTag).append(")]");
                if (i < lruOrder.size() - 1) {
                    lruText.append("  →  ");
                }
            }
            lruText.append("  ←  MRU (Most Recently Used)");
            lruBufferContentsLabel.setText(lruText.toString());
        }
    }

    private void applyPageTableFilter(Integer preferredPageId) {
        String filter = pageTableFilter.getValue() == null ? "All Pages" : pageTableFilter.getValue();
        List<InspectedPage> filtered = allInspectedPages.stream().filter(p -> switch (filter) {
            case "STUDENT Pages" -> "STUDENT".equalsIgnoreCase(p.tableName());
            case "COURSE Pages" -> "COURSE".equalsIgnoreCase(p.tableName());
            case "ENROLLMENT Pages" -> "ENROLLMENT".equalsIgnoreCase(p.tableName());
            case "Cached in LRU Only" -> p.cached();
            default -> true;
        }).toList();

        pageExplorerRows.setAll(filtered);

        if (filtered.isEmpty()) {
            pageExplorerTable.getSelectionModel().clearSelection();
            updateSelectedPageDetails(null);
            return;
        }

        int selectIndex = 0;
        if (preferredPageId != null) {
            for (int i = 0; i < filtered.size(); i++) {
                if (filtered.get(i).pageId() == preferredPageId) {
                    selectIndex = i;
                    break;
                }
            }
        }
        pageExplorerTable.getSelectionModel().select(selectIndex);
        updateSelectedPageDetails(pageExplorerTable.getSelectionModel().getSelectedItem());
    }

    private void handlePageExplorerError(Exception ex) {
        pagesExplorerTotalMetric.setText("ERR");
        pagesExplorerFileSizeMetric.setText("Unavailable");
        allInspectedPages = List.of();
        pageExplorerRows.clear();
        lruBufferContentsLabel.setText("Unable to read kernel.pages: " + ex.getMessage());
        updateSelectedPageDetails(null);
        selectedPageHeaderValue.setText("Page file error: " + ex.getMessage());
        selectedPageRecordsArea.setText("Could not inspect data/kernel.pages: " + ex.getMessage());
        selectedPageRawArea.setText("");
    }

    /**
     * Parses a 4096-byte page image from kernel.pages into header metadata, UTF-8 decoded records,
     * and corresponding CSV rows. Safely strips zero-byte padding without throwing.
     */
    private static InspectedPage decodeInspectedPage(int pageId, byte[] rawBytes, List<Integer> lruOrder) {
        int pageSize = rawBytes == null ? 0 : rawBytes.length;
        long byteOffset = (long) pageId * PageBufferManager.PAGE_SIZE;

        int lruIndex = lruOrder.indexOf(pageId);
        boolean cached = lruIndex >= 0;
        String lruStatus = cached ? "CACHED" : "NOT CACHED";
        String lruPosition;
        if (!cached) {
            lruPosition = "—";
        } else if (lruOrder.size() == 1) {
            lruPosition = "1 / 1 (LRU/MRU)";
        } else if (lruIndex == 0) {
            lruPosition = "1 / " + lruOrder.size() + " (LRU)";
        } else if (lruIndex == lruOrder.size() - 1) {
            lruPosition = (lruIndex + 1) + " / " + lruOrder.size() + " (MRU)";
        } else {
            lruPosition = (lruIndex + 1) + " / " + lruOrder.size();
        }

        if (rawBytes == null || pageSize == 0) {
            return new InspectedPage(pageId, "EMPTY", 0, byteOffset, pageSize, cached, lruStatus, lruPosition,
                    "(empty page)", List.of("Page is empty (0 bytes)."), "(empty)", 0, 0);
        }

        // Locate the first zero-padding byte so trailing NUL bytes are never rendered as garbage characters.
        int payloadLen = pageSize;
        for (int i = 0; i < pageSize; i++) {
            if (rawBytes[i] == 0) {
                payloadLen = i;
                break;
            }
        }
        int zeroPaddingBytes = Math.max(0, pageSize - payloadLen);
        String payloadText = new String(rawBytes, 0, payloadLen, StandardCharsets.UTF_8);
        String[] lines = payloadText.isEmpty() ? new String[0] : payloadText.split("\\R");

        if (lines.length == 0 || lines[0].isBlank()) {
            return new InspectedPage(pageId, "UNFORMATTED", 0, byteOffset, pageSize, cached, lruStatus, lruPosition,
                    "(no header line present)",
                    List.of("No valid page header or records found on this page."),
                    "(0 payload bytes; " + zeroPaddingBytes + " zero-padding bytes)",
                    payloadLen, zeroPaddingBytes);
        }

        String headerLine = lines[0];
        String tableName = parseTableFromHeader(headerLine);
        List<String> decodedRecords = new ArrayList<>();
        StringBuilder csvEquivalent = new StringBuilder();
        csvEquivalent.append("--- CSV EQUIVALENT FOR PAGE ").append(pageId).append(" (").append(tableName).append(") ---\n");
        csvEquivalent.append(switch (tableName) {
            case "STUDENT" -> "student_id,name,email\n";
            case "COURSE" -> "course_id,course_code,title,credits\n";
            case "ENROLLMENT" -> "enrollment_id,student_id,course_id,semester,grade\n";
            default -> "raw_fields\n";
        });
        int validRecords = 0;

        for (int i = 1; i < lines.length; i++) {
            String line = lines[i];
            if (line == null || line.isBlank()) continue;
            try {
                String decoded = decodeRowRecord(line);
                String csvRow = decodeRowAsCsv(line);
                validRecords++;
                decodedRecords.add(String.format(Locale.ROOT, "[Record %d]  %s", validRecords, decoded));
                csvEquivalent.append(csvRow).append('\n');
            } catch (Exception ex) {
                decodedRecords.add(String.format(Locale.ROOT, "[Malformed line %d]  %s  (Raw: %s)", i, ex.getMessage(), line));
            }
        }

        String rawPreview = csvEquivalent
                + "\n--- ON-DISK PAGE IMAGE (data/kernel.pages, Offset " + byteOffset + " B) ---\n"
                + payloadText.stripTrailing()
                + "\n\n--- [End of UTF-8 payload: " + payloadLen + " bytes used | "
                + zeroPaddingBytes + " trailing zero-padding bytes (0x00) to fill " + pageSize + "-byte page] ---";

        return new InspectedPage(
                pageId,
                tableName,
                validRecords,
                byteOffset,
                pageSize,
                cached,
                lruStatus,
                lruPosition,
                headerLine,
                List.copyOf(decodedRecords),
                rawPreview,
                payloadLen,
                zeroPaddingBytes
        );
    }

    private static String parseTableFromHeader(String headerLine) {
        String[] tokens = headerLine.split("\\t");
        if (tokens.length == 0 || !"KERNELDB_PAGE_V1".equals(tokens[0].trim())) {
            return "MALFORMED";
        }
        for (String token : tokens) {
            if (token.startsWith("TABLE=")) {
                String name = token.substring("TABLE=".length()).trim();
                return name.isEmpty() ? "UNKNOWN" : name;
            }
        }
        return "UNKNOWN";
    }

    private static String decodeRowRecord(String line) {
        String[] p = line.split("\\t", -1);
        return switch (p[0]) {
            case "S" -> {
                if (p.length != 4) throw new IllegalArgumentException("Expected 4 fields for Student record, found " + p.length);
                int id = Integer.parseInt(p[1].trim());
                String name = decodeBase64Utf8(p[2], "student name");
                String email = decodeBase64Utf8(p[3], "student email");
                yield "Student ID: " + id + " | Name: " + name + " | Email: " + email;
            }
            case "C" -> {
                if (p.length != 5) throw new IllegalArgumentException("Expected 5 fields for Course record, found " + p.length);
                int id = Integer.parseInt(p[1].trim());
                String code = decodeBase64Utf8(p[2], "course code");
                String title = decodeBase64Utf8(p[3], "course title");
                int credits = Integer.parseInt(p[4].trim());
                yield "Course ID: " + id + " | Code: " + code + " | Title: " + title + " | Credits: " + credits;
            }
            case "E" -> {
                if (p.length != 6) throw new IllegalArgumentException("Expected 6 fields for Enrollment record, found " + p.length);
                int id = Integer.parseInt(p[1].trim());
                int studentId = Integer.parseInt(p[2].trim());
                int courseId = Integer.parseInt(p[3].trim());
                String semester = decodeBase64Utf8(p[4], "semester");
                String grade = decodeBase64Utf8(p[5], "grade");
                yield "Enrollment ID: " + id + " | Student ID: " + studentId + " | Course ID: " + courseId
                        + " | Semester: " + semester + " | Grade: " + grade;
            }
            default -> throw new IllegalArgumentException("Unrecognized record tag '" + p[0] + "'");
        };
    }

    private static String decodeRowAsCsv(String line) {
        String[] p = line.split("\\t", -1);
        return switch (p[0]) {
            case "S" -> Integer.parseInt(p[1].trim()) + ","
                    + decodeBase64Utf8(p[2], "student name") + ","
                    + decodeBase64Utf8(p[3], "student email");
            case "C" -> Integer.parseInt(p[1].trim()) + ","
                    + decodeBase64Utf8(p[2], "course code") + ","
                    + decodeBase64Utf8(p[3], "course title") + ","
                    + Integer.parseInt(p[4].trim());
            case "E" -> Integer.parseInt(p[1].trim()) + ","
                    + Integer.parseInt(p[2].trim()) + ","
                    + Integer.parseInt(p[3].trim()) + ","
                    + decodeBase64Utf8(p[4], "semester") + ","
                    + decodeBase64Utf8(p[5], "grade");
            default -> line;
        };
    }

    private static String decodeBase64Utf8(String encoded, String fieldLabel) {
        try {
            byte[] decoded = Base64.getDecoder().decode(encoded.trim());
            return new String(decoded, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("Invalid Base64 in " + fieldLabel + ": " + ex.getMessage());
        }
    }

    private void updateSelectedPageDetails(InspectedPage page) {
        if (page == null) {
            selectedPageIdValue.setText("—");
            selectedPageTableValue.setText("—");
            selectedPageSizeValue.setText("—");
            selectedPageOffsetValue.setText("—");
            selectedPageRecordCountValue.setText("—");
            selectedPageLruStatusValue.setText("—");
            selectedPageHeaderValue.setText("No page selected (or kernel.pages is empty).");
            selectedPageRecordsArea.setText("Select a page in the table above to inspect its decoded records.");
            selectedPageRawArea.setText("");
            return;
        }

        selectedPageIdValue.setText("Page " + page.pageId());
        selectedPageTableValue.setText(page.tableName());
        selectedPageSizeValue.setText(String.format(Locale.ROOT, "%,d bytes (%.1f KB)  •  %d B payload + %,d B padding",
                page.pageSize(), page.pageSize() / 1024.0, page.payloadBytes(), page.zeroPaddingBytes()));
        long endByte = Math.max(page.byteOffset(), page.byteOffset() + page.pageSize() - 1);
        selectedPageOffsetValue.setText(String.format(Locale.ROOT, "%,d bytes (bytes %,d – %,d)",
                page.byteOffset(), page.byteOffset(), endByte));
        selectedPageRecordCountValue.setText(page.recordCount() + (page.recordCount() == 1 ? " row record" : " row records") + " (max 8 per page)");
        selectedPageLruStatusValue.setText(page.cached()
                ? "Present in page buffer  •  Position " + page.lruPosition()
                : "Not in page buffer (on disk only)");
        selectedPageLruStatusValue.setStyle(page.cached()
                ? "-fx-text-fill: #4ade80; -fx-font-size: 13px; -fx-font-weight: bold;"
                : "-fx-text-fill: #f8fafc; -fx-font-size: 13px; -fx-font-weight: bold;");

        selectedPageHeaderValue.setText(page.headerLine().replace("\t", "    "));

        if (page.decodedRecords().isEmpty()) {
            selectedPageRecordsArea.setText("No row records are stored on this page.\n"
                    + "The relation (" + page.tableName() + ") currently has 0 records on Page " + page.pageId()
                    + "; only the page header and zero-byte padding are present.");
        } else {
            selectedPageRecordsArea.setText(String.join("\n", page.decodedRecords()));
        }
        selectedPageRawArea.setText(page.rawPayloadPreview());
    }

    /**
     * Executes the existing operation handler while showing a modeless, live GUI demonstration.
     * The main tab logs and stdout/stderr console output remain enabled. At startup (before the
     * primary stage is visible) actions run normally without opening a demonstration window.
     */
    private void runUiAction(String label, CheckedRunnable action) {
        OperationDemo demo = openOperationDemo(label);
        Runnable execute = () -> {
            try {
                action.run();
                String summary = summarizeOperation(label, demo == null ? null : demo.beforeState);
                System.out.println("[KernelDB] " + label + " completed. " + summary.replace('\n', ' '));
                if (demo != null) demo.complete(summary);
            } catch (Exception ex) {
                logActivity(label + " failed: " + ex.getMessage());
                append(transactionLog, "FAILED / ROLLED BACK: " + label + " | " + ex.getMessage());
                if (label != null && label.startsWith("WAL CRUD ")) {
                    append(recoveryLog, now() + " | WAL CRUD REJECTED: " + label + " | " + ex.getMessage()
                            + " | no COMMIT record was written; committed database state is unchanged.");
                }
                statusLabel.setText("Operation rejected: " + ex.getMessage());
                refreshAll();
                System.err.println("[KernelDB] " + label + " failed: " + ex.getMessage());
                if (demo != null) demo.fail(ex.getMessage());
            }
        };
        if (demo == null) execute.run();
        else {
            demo.markRunning("Operation is executing through the existing KernelDB handler.");
            // Give JavaFX one pulse to render the visible operation window before running the action.
            Platform.runLater(execute);
        }
    }

    private OperationDemo openOperationDemo(String label) {
        if (primaryStage == null || !primaryStage.isShowing() || db == null) return null;
        if (activeOperationDemo != null && activeOperationDemo.isShowing()) activeOperationDemo.close();
        OperationDemo demo = new OperationDemo(label, captureSnapshot());
        activeOperationDemo = demo;
        demo.show();
        return demo;
    }

    private StateSnapshot captureSnapshot() {
        try {
            DatabaseState state = db.readSnapshot();
            PageBufferManager.Metrics metrics = db.pageMetrics();
            return new StateSnapshot(state.students().size(), state.courses().size(), state.enrollments().size(),
                    db.currentSequence(), metrics.pagesOnDisk(), metrics.pagesInBuffer(), metrics.capacity(),
                    metrics.requests(), metrics.hits(), metrics.misses(), metrics.filePageReads(), metrics.evictions());
        } catch (Exception ex) {
            return new StateSnapshot(-1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1);
        }
    }

    private String summarizeOperation(String label, StateSnapshot before) {
        StateSnapshot after = captureSnapshot();
        String lower = label.toLowerCase(Locale.ROOT);
        if (lower.contains("join")) return "JOIN completed: " + joinRows.size() + " result rows returned. The joined Student–Enrollment–Course rows are displayed in the main Normalization & JOIN tab.";
        if (lower.contains("load selected page")) return pageLoadOutcomeLabel.getText();
        if (lower.contains("rollback")) return "Auto-commit + rollback test (actual transaction log):\n" + lastLines(transactionLog.getText(), 6)
                + "\nExpected behaviour: the valid auto-committed student remains, while the student staged with an invalid enrollment is absent.";
        if (lower.contains("unique")) return "Unique-constraint test (actual transaction log):\n" + lastLines(transactionLog.getText(), 4)
                + "\nExpected behaviour: the duplicate value is rejected; no duplicate record is committed.";
        if (lower.contains("commit demo")) return "Multi-table COMMIT test (actual transaction log):\n" + lastLines(transactionLog.getText(), 4);
        if (lower.contains("insert student") || lower.contains("insert course") || lower.contains("register enrollment")
                || lower.contains("delete student") || lower.contains("update enrollment grade")) {
            String actionLog = lastNonBlankLine(activityLog.getText());
            return "ACTION RESULT\n" + actionLog + "\n\n" + countChanges(before, after);
        }
        if (lower.contains("clear transaction lab log")) return "Transaction lab log was cleared in the GUI. Database rows, page file and WAL were not intentionally changed by this action.";
        if (lower.contains("refresh relation views")) return "Relation views were refreshed from the current database state. No insert, update, delete or transaction was requested.\n\n" + countChanges(before, after);
        if (lower.contains("recover")) return "WAL reload/recovery action finished. This is a recovery simulation, not a forced process crash.\nLatest recovery log: " + lastNonBlankLine(recoveryLog.getText());
        if (lower.contains("read wal")) return "The latest WAL lines were read and appended to the Recovery & Metrics log.\nLatest entry: " + lastNonBlankLine(recoveryLog.getText());
        if (lower.contains("reset page buffer")) return "page buffer and page-I/O counters were reset. The persisted page file is unchanged.\nCurrent buffer: " + after.bufferPages + "/" + after.bufferCapacity + " pages; requests=" + after.requests + ", hits=" + after.hits + ", misses=" + after.misses + ", file reads=" + after.fileReads + ".";
        if (lower.contains("load / reset") || lower.contains("reload 500")) return "Dataset reload committed from the project's CSV source.\nCurrent rows: " + after.students + " students, " + after.courses + " courses, " + after.enrollments + " enrollments; WAL sequence " + after.sequence + ".";
        if (lower.contains("page") || lower.contains("metrics") || lower.contains("refresh")) return "Actual storage metrics after this action: " + after.pages + " pages on disk; page buffer " + after.bufferPages + "/" + after.bufferCapacity + "; requests=" + after.requests + ", hits=" + after.hits + ", misses=" + after.misses + ", FileChannel page reads=" + after.fileReads + ", evictions=" + after.evictions + ".";
        if (before != null && before.students >= 0 && after.students >= 0) return countChanges(before, after);
        return "Operation completed. See the operation-specific result above and the timestamped event trace below.";
    }

    private String countChanges(StateSnapshot before, StateSnapshot after) {
        if (before == null || after == null || before.students < 0 || after.students < 0) {
            return "Current database counts are unavailable.";
        }
        return "Committed state before → after\nStudents: " + before.students + " → " + after.students
                + "\nCourses: " + before.courses + " → " + after.courses
                + "\nEnrollments: " + before.enrollments + " → " + after.enrollments
                + "\nWAL sequence: " + before.sequence + " → " + after.sequence;
    }

    private static String lastNonBlankLine(String text) {
        return lastLines(text, 1);
    }

    private static String lastLines(String text, int count) {
        if (text == null || text.isBlank()) return "no log entry available";
        List<String> lines = java.util.Arrays.stream(text.split("\\R")).filter(line -> !line.isBlank()).toList();
        return lines.stream().skip(Math.max(0, lines.size() - count)).collect(java.util.stream.Collectors.joining("\n"));
    }

    private record StateSnapshot(int students, int courses, int enrollments, long sequence,
                                 int pages, int bufferPages, int bufferCapacity, long requests,
                                 long hits, long misses, long fileReads, long evictions) {
        String display() {
            if (students < 0) return "Live database metrics could not be read.";
            return String.format(Locale.ROOT,
                    "Students: %,d     Courses: %,d     Enrollments: %,d%nWAL sequence: %,d%nPages on disk: %,d     page buffer: %,d / %,d%nPage requests: %,d     Hits: %,d     Misses: %,d%nFileChannel page reads: %,d     LRU evictions: %,d",
                    students, courses, enrollments, sequence, pages, bufferPages, bufferCapacity,
                    requests, hits, misses, fileReads, evictions);
        }
    }

    /** Reusable modeless operation viewer: real before/after state, action-specific result, progress, and log. */
    private final class OperationDemo {
        private final String operation;
        private final StateSnapshot beforeState;
        private final Stage stage = new Stage();
        private final Label status = new Label("PREPARING");
        private final Label beforeLabel = body("");
        private final Label afterLabel = body("Waiting for the operation result…");
        private final Label outcome = body("");
        private final TextArea timeline = logArea(7);
        private final TextArea liveActionTrace = logArea(8);
        private final TextArea operationResult = logArea(9);
        private final TableView<Student> changedStudentsTable = new TableView<>();
        private final TableView<Course> changedCoursesTable = new TableView<>();
        private final TableView<Enrollment> changedEnrollmentsTable = new TableView<>();
        private final Label changedRecordsSummary = body("Operation changes will appear here after completion.");
        private final DatabaseState fullBeforeState = db.readSnapshot();
        private final ProgressBar overallProgress = new ProgressBar(0);
        private final List<ProgressBar> workerProgressBars = new ArrayList<>();
        private final List<Label> workerLabels = new ArrayList<>();
        private final VBox workerPanel = new VBox(7);
        private boolean running = true;

        OperationDemo(String operation, StateSnapshot beforeState) {
            this.operation = operation;
            this.beforeState = beforeState;
            stage.setTitle("KernelDB Live Operation — " + operation);
            stage.initOwner(primaryStage);
            stage.initModality(Modality.NONE);

            Label eyebrow = new Label("LIVE OPERATION INSPECTOR  •  REAL KERNELDB STATE");
            eyebrow.setStyle("-fx-text-fill:#63d5c1;-fx-font-size:10px;-fx-font-weight:bold;-fx-letter-spacing:1px;");
            Label title = new Label(operation);
            title.setStyle("-fx-text-fill:#f1f5f9;-fx-font-size:22px;-fx-font-weight:bold;");
            Label subtitle = new Label(operationExplanation(operation));
            subtitle.setWrapText(true);
            subtitle.setStyle("-fx-text-fill:#b8c7df;-fx-font-size:12px;");
            status.setStyle("-fx-background-color:#163b39;-fx-text-fill:#8ef0d1;-fx-padding:6 10 6 10;-fx-background-radius:10;-fx-font-weight:bold;");
            HBox heading = new HBox(12, status);
            heading.setAlignment(Pos.CENTER_LEFT);
            VBox header = new VBox(7, eyebrow, title, subtitle, heading);
            header.setPadding(new Insets(18));
            header.setStyle("-fx-background-color:#111a2e;-fx-border-color:#26344d;-fx-border-width:0 0 1 0;");

            HBox flow = new HBox(8);
            flow.setAlignment(Pos.CENTER);
            List<String> steps = operationSteps(operation);
            for (int i = 0; i < steps.size(); i++) {
                VBox step = new VBox(7, sectionHeader(String.format(Locale.ROOT, "STEP %02d", i + 1)), body(steps.get(i)));
                step.setPadding(new Insets(9));
                step.setMinHeight(86);
                step.setMaxWidth(175);
                step.setPrefWidth(168);
                step.setStyle("-fx-background-color:#17253b;-fx-border-color:#2b405d;-fx-border-radius:8;-fx-background-radius:8;");
                flow.getChildren().add(step);
                if (i < steps.size() - 1) {
                    Label arrow = new Label("→");
                    arrow.setStyle("-fx-text-fill:#63d5c1;-fx-font-size:21px;-fx-font-weight:bold;");
                    flow.getChildren().add(arrow);
                }
            }
            VBox flowPanel = panel("WHAT HAPPENS INSIDE THE APPLICATION", flow);

            GridPane snapshots = new GridPane();
            snapshots.setHgap(10); snapshots.setVgap(8);
            ColumnConstraints left = new ColumnConstraints(); left.setPercentWidth(50);
            ColumnConstraints right = new ColumnConstraints(); right.setPercentWidth(50);
            snapshots.getColumnConstraints().addAll(left, right);
            VBox beforeBox = panel("BEFORE THE OPERATION", beforeLabel);
            VBox afterBox = panel("AFTER THE OPERATION", afterLabel);
            snapshots.add(beforeBox, 0, 0); snapshots.add(afterBox, 1, 0);
            beforeLabel.setText(beforeState.display());
            beforeLabel.setStyle("-fx-text-fill:#d8e6f8;-fx-font-family:'Consolas';-fx-font-size:11px;");
            afterLabel.setStyle("-fx-text-fill:#d8e6f8;-fx-font-family:'Consolas';-fx-font-size:11px;");

            operationResult.setPrefRowCount(9);
            operationResult.setText(initialOperationDetails(operation));
            VBox resultPanel = panel("WHAT THIS BUTTON ACTUALLY DID — OPERATION-SPECIFIC RESULT", operationResult);
            VBox liveActionPanel = panel("LIVE DATA ENTRY / VALIDATION / COMMIT TRACE", liveActionTrace);

            overallProgress.setMaxWidth(Double.MAX_VALUE);
            overallProgress.setPrefHeight(10);
            overallProgress.setStyle("-fx-accent:#2dd4bf;");
            VBox progressPanel = panel("OPERATION PROGRESS", overallProgress, outcome);
            outcome.setText("Waiting for the operation to complete.");

            workerPanel.setPadding(new Insets(10));
            workerPanel.setStyle("-fx-background-color:#0d1627;-fx-border-color:#26344d;-fx-border-radius:8;-fx-background-radius:8;");
            if (isWorkerOperation(operation)) {
                for (int i = 1; i <= 4; i++) {
                    Label label = body("Worker " + i + " — waiting to start");
                    ProgressBar bar = new ProgressBar(0);
                    bar.setMaxWidth(Double.MAX_VALUE);
                    bar.setPrefHeight(12);
                    bar.setStyle("-fx-accent:" + workerColor(i) + ";");
                    workerLabels.add(label); workerProgressBars.add(bar);
                    workerPanel.getChildren().addAll(label, bar);
                }
            } else {
                workerPanel.getChildren().add(body("This operation uses the existing synchronous handler. See the flow and live state changes above."));
            }
            VBox workerBox = panel("LIVE EXECUTION LANES", workerPanel);

            configureChangedRecordTables();
            HBox recordTables = new HBox(10,
                    panel("STUDENTS", changedStudentsTable),
                    panel("COURSES", changedCoursesTable),
                    panel("ENROLLMENTS", changedEnrollmentsTable));
            recordTables.setPrefHeight(235);
            for (Node node : recordTables.getChildren()) HBox.setHgrow(node, Priority.ALWAYS);
            VBox recordPanel = panel("ACTUAL COMMITTED ROWS CHANGED BY THIS BUTTON", changedRecordsSummary, recordTables);

            timeline.setPrefRowCount(7);
            append(timeline, now() + " | Operation window opened.");
            append(timeline, "Before: " + beforeState.students + " students, " + beforeState.courses + " courses, " + beforeState.enrollments + " enrollments.");
            VBox logPanel = panel("LIVE EVENT TRACE (MAIN-TAB LOGS AND TERMINAL OUTPUT ARE ALSO PRESERVED)", timeline);

            VBox content = new VBox(12, flowPanel, snapshots, progressPanel, workerBox, liveActionPanel, recordPanel, resultPanel, logPanel);
            content.setPadding(new Insets(14));
            ScrollPane scroller = new ScrollPane(content);
            scroller.setFitToWidth(true);
            scroller.setStyle("-fx-background:#0b1120;-fx-background-color:#0b1120;");
            BorderPane root = new BorderPane(scroller);
            root.setTop(header);
            root.setStyle("-fx-background-color:#0b1120;-fx-font-family:'Segoe UI';");
            Scene scene = new Scene(root, 1160, 900);
            var css = getClass().getResource("/com/kerneldb/kerneldb.css");
            if (css != null) scene.getStylesheets().add(css.toExternalForm());
            stage.setScene(scene);
            stage.setMinWidth(980); stage.setMinHeight(720);
        }

        private void configureChangedRecordTables() {
            changedStudentsTable.getColumns().setAll(
                    resultColumn("ID", st -> st.id()), resultColumn("Name", Student::name), resultColumn("Email", Student::email));
            changedCoursesTable.getColumns().setAll(
                    resultColumn("ID", c -> c.id()), resultColumn("Code", Course::code), resultColumn("Title", Course::title));
            changedEnrollmentsTable.getColumns().setAll(
                    resultColumn("ID", en -> en.id()), resultColumn("Student", en -> en.studentId()), resultColumn("Course", en -> en.courseId()),
                    resultColumn("Semester", Enrollment::semester), resultColumn("Grade", Enrollment::grade));
            for (TableView<?> table : List.of(changedStudentsTable, changedCoursesTable, changedEnrollmentsTable)) {
                table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
                table.setPrefHeight(190); table.setMinHeight(170); table.setFixedCellSize(25);
                table.getStyleClass().add("kerneldb-table");
                table.setStyle("-fx-background-color:#101a2c;-fx-control-inner-background:#101a2c;-fx-text-background-color:#e2e8f0;");
            }
            changedStudentsTable.setPlaceholder(body("No student rows changed."));
            changedCoursesTable.setPlaceholder(body("No course rows changed."));
            changedEnrollmentsTable.setPlaceholder(body("No enrollment rows changed."));
        }

        private <T, V> TableColumn<T, V> resultColumn(String title, java.util.function.Function<T, V> getter) {
            TableColumn<T, V> column = new TableColumn<>(title);
            column.setCellValueFactory(cell -> new ReadOnlyObjectWrapper<>(getter.apply(cell.getValue())));
            return column;
        }

        private void refreshChangedRecordTables() {
            DatabaseState after = db.readSnapshot();
            List<Student> changedStudents = after.students().values().stream()
                    .filter(row -> !java.util.Objects.equals(fullBeforeState.students().get(row.id()), row))
                    .sorted(java.util.Comparator.comparingInt(Student::id)).toList();
            List<Course> changedCourses = after.courses().values().stream()
                    .filter(row -> !java.util.Objects.equals(fullBeforeState.courses().get(row.id()), row))
                    .sorted(java.util.Comparator.comparingInt(Course::id)).toList();
            List<Enrollment> changedEnrollments = after.enrollments().values().stream()
                    .filter(row -> !java.util.Objects.equals(fullBeforeState.enrollments().get(row.id()), row))
                    .sorted(java.util.Comparator.comparingInt(Enrollment::id)).toList();
            List<Student> deletedStudents = fullBeforeState.students().values().stream()
                    .filter(row -> !after.students().containsKey(row.id()))
                    .sorted(java.util.Comparator.comparingInt(Student::id)).toList();
            List<Course> deletedCourses = fullBeforeState.courses().values().stream()
                    .filter(row -> !after.courses().containsKey(row.id()))
                    .sorted(java.util.Comparator.comparingInt(Course::id)).toList();
            List<Enrollment> deletedEnrollments = fullBeforeState.enrollments().values().stream()
                    .filter(row -> !after.enrollments().containsKey(row.id()))
                    .sorted(java.util.Comparator.comparingInt(Enrollment::id)).toList();
            changedStudentsTable.setItems(FXCollections.observableArrayList(changedStudents));
            changedCoursesTable.setItems(FXCollections.observableArrayList(changedCourses));
            changedEnrollmentsTable.setItems(FXCollections.observableArrayList(changedEnrollments));
            int changed = changedStudents.size() + changedCourses.size() + changedEnrollments.size();
            int removed = deletedStudents.size() + deletedCourses.size() + deletedEnrollments.size();
            if (changed == 0 && removed == 0) {
                String lower = operation.toLowerCase(Locale.ROOT);
                changedRecordsSummary.setText((lower.contains("rollback") || lower.contains("unique") || lower.contains("constraint"))
                        ? "Verified: no new/updated committed rows remain from this operation (expected for rollback/constraint rejection)."
                        : "No inserted/updated/deleted records detected for this action. Review the operation result and log below.");
                return;
            }
            StringBuilder summary = new StringBuilder("Actual committed inserted/updated rows: Students=")
                    .append(changedStudents.size()).append(", Courses=").append(changedCourses.size())
                    .append(", Enrollments=").append(changedEnrollments.size()).append("; deleted rows=").append(removed)
                    .append(". Tables show actual database records, not sample placeholders.");
            int shown = 0;
            for (Student row : deletedStudents.stream().limit(5).toList()) {
                summary.append("\nDELETED STUDENT | ID ").append(row.id()).append(" | ").append(row.name()).append(" | ").append(row.email()); shown++;
            }
            for (Course row : deletedCourses.stream().limit(5).toList()) {
                summary.append("\nDELETED COURSE | ID ").append(row.id()).append(" | ").append(row.code()).append(" | ").append(row.title()); shown++;
            }
            for (Enrollment row : deletedEnrollments.stream().limit(5).toList()) {
                summary.append("\nDELETED ENROLLMENT | ID ").append(row.id()).append(" | student=").append(row.studentId())
                        .append(" | course=").append(row.courseId()).append(" | grade=").append(row.grade()); shown++;
            }
            if (removed > shown) summary.append("\n… plus ").append(removed - shown).append(" additional deleted row(s); the counts above are exact.");
            changedRecordsSummary.setText(summary.toString());
        }

        void show() {
            stage.show();
            Rectangle2D bounds = Screen.getPrimary().getVisualBounds();
            double desiredX = primaryStage.getX() + Math.max(40, primaryStage.getWidth() - 760);
            double desiredY = primaryStage.getY() + 55;
            stage.setX(Math.max(bounds.getMinX(), Math.min(desiredX, bounds.getMaxX() - stage.getWidth())));
            stage.setY(Math.max(bounds.getMinY(), Math.min(desiredY, bounds.getMaxY() - stage.getHeight())));
        }
        boolean isShowing() { return stage.isShowing(); }
        void close() { stage.close(); }

        void markRunning(String message) {
            if (!Platform.isFxApplicationThread()) { Platform.runLater(() -> markRunning(message)); return; }
            status.setText("RUNNING");
            status.setStyle("-fx-background-color:#18365b;-fx-text-fill:#a8ccff;-fx-padding:6 10 6 10;-fx-background-radius:10;-fx-font-weight:bold;");
            overallProgress.setProgress(-1);
            outcome.setText(message);
            operationResult.setText(initialOperationDetails(operation) + "\n\nCURRENT STATUS\n" + message
                    + "\n\nLive worker lanes and the event trace below update from the actual operation.");
            appendEvent(message);
        }

        void appendEvent(String message) {
            if (!Platform.isFxApplicationThread()) { Platform.runLater(() -> appendEvent(message)); return; }
            append(timeline, now() + " | " + message);
        }

        void liveAction(String message) {
            if (!Platform.isFxApplicationThread()) { Platform.runLater(() -> liveAction(message)); return; }
            append(liveActionTrace, now() + " | " + message);
            append(timeline, now() + " | " + message);
        }

        void refreshCommittedChanges() {
            if (!Platform.isFxApplicationThread()) { Platform.runLater(this::refreshCommittedChanges); return; }
            afterLabel.setText(captureSnapshot().display());
            refreshChangedRecordTables();
        }

        void expectedFailure(String message) {
            if (!Platform.isFxApplicationThread()) { Platform.runLater(() -> expectedFailure(message)); return; }
            outcome.setText(message);
            outcome.setStyle("-fx-text-fill:#fca5a5;-fx-font-weight:bold;");
            append(liveActionTrace, now() + " | " + message);
            append(timeline, now() + " | " + message);
        }

        void setStepProgress(double progress, String message) {
            if (!Platform.isFxApplicationThread()) { Platform.runLater(() -> setStepProgress(progress, message)); return; }
            overallProgress.setProgress(progress);
            outcome.setStyle("-fx-text-fill:#b8c7df;");
            outcome.setText(message);
        }

        void workerProgress(int workerId, int completed, int total, String detail) {
            if (!Platform.isFxApplicationThread()) { Platform.runLater(() -> workerProgress(workerId, completed, total, detail)); return; }
            if (workerId >= 1 && workerId <= workerProgressBars.size()) {
                workerProgressBars.get(workerId - 1).setProgress(total <= 0 ? 0 : (double) completed / total);
                workerLabels.get(workerId - 1).setText("Worker " + workerId + " — " + completed + "/" + total + " • " + detail);
            }
            append(timeline, now() + " | Worker " + workerId + ": " + completed + "/" + total + " • " + detail);
        }

        void workerEvent(int workerId, int completed, int total, String detail) {
            appendEvent("Worker " + workerId + " at " + completed + "/" + total + ": " + detail);
        }

        void markWorkerLanesAsMeasured(String detail) {
            if (!Platform.isFxApplicationThread()) { Platform.runLater(() -> markWorkerLanesAsMeasured(detail)); return; }
            for (int i = 0; i < workerProgressBars.size(); i++) {
                workerProgressBars.get(i).setProgress(1);
                workerLabels.get(i).setText("Worker " + (i + 1) + " — experiment completed; see measured result log");
            }
            appendEvent(detail);
        }

        void setOverallProgress(double value, String message) {
            if (!Platform.isFxApplicationThread()) { Platform.runLater(() -> setOverallProgress(value, message)); return; }
            overallProgress.setProgress(value);
            outcome.setText(message);
            appendEvent(message);
        }

        void complete(String message) {
            if (!Platform.isFxApplicationThread()) { Platform.runLater(() -> complete(message)); return; }
            running = false;
            status.setText("COMPLETED");
            status.setStyle("-fx-background-color:#163b39;-fx-text-fill:#8ef0d1;-fx-padding:6 10 6 10;-fx-background-radius:10;-fx-font-weight:bold;");
            overallProgress.setProgress(1);
            StateSnapshot after = captureSnapshot();
            afterLabel.setText(after.display());
            String actualResult = message == null || message.isBlank() ? "Operation completed successfully." : message;
            outcome.setStyle("-fx-text-fill:#86efac;-fx-font-weight:bold;");
            outcome.setText(actualResult);
            operationResult.setText(formatOperationResult(operation, actualResult, beforeState, after));
            refreshChangedRecordTables();
            appendEvent("COMPLETED — " + actualResult.replace('\n', ' '));
            if (after.students >= 0 && beforeState.students >= 0) {
                appendEvent("Verified live counts: Students " + beforeState.students + " → " + after.students
                        + "; Courses " + beforeState.courses + " → " + after.courses
                        + "; Enrollments " + beforeState.enrollments + " → " + after.enrollments + ".");
            }
        }

        void fail(String message) {
            if (!Platform.isFxApplicationThread()) { Platform.runLater(() -> fail(message)); return; }
            running = false;
            status.setText("FAILED / REJECTED");
            status.setStyle("-fx-background-color:#4a2029;-fx-text-fill:#fecaca;-fx-padding:6 10 6 10;-fx-background-radius:10;-fx-font-weight:bold;");
            overallProgress.setProgress(1);
            afterLabel.setText(captureSnapshot().display());
            String failureDetail = "OPERATION FAILED / REJECTED\n\n" + operation + "\n\n" + message
                    + "\n\nFor rollback and constraint tests, rejection may be the expected outcome. See the before/after counts and event trace to verify whether the database state changed.";
            outcome.setStyle("-fx-text-fill:#fca5a5;-fx-font-weight:bold;");
            outcome.setText("The operation did not complete: " + message + "\nA failure can be the expected result for rollback or constraint tests.");
            operationResult.setText(failureDetail);
            refreshChangedRecordTables();
            appendEvent("FAILED / REJECTED — " + message);
        }
    }

    private String initialOperationDetails(String label) {
        String s = label.toLowerCase(Locale.ROOT);
        if (s.contains("run 4 database workers")) {
            return "READY\n\nFour Java worker threads each run 15 separate student-insert transactions (60 total attempts). "
                    + "Successfully committed records remain persisted and are shown in the changed-record tables below. No automatic cleanup occurs.\n\n"
                    + "This panel will show actual commit/failure counts, per-worker outcomes, measured throughput, and row verification.";
        }
        if (s.contains("random page-request workers")) {
            return "READY\n\nFour Java worker threads will each request 25 randomly selected page IDs from the real kernel.pages file through the shared 32-page page buffer. "
                    + "This panel will show the actual request count, hits, misses, file-page reads, hit rate and elapsed time.";
        }
        if (s.contains("fair vs non-fair")) {
            return "READY\n\nThe same critical-section workload will run with a non-fair lock and a fair lock. "
                    + "The result will compare actual completed operations and observed wait times for each worker.";
        }
        if (s.contains("benchmark")) {
            return "READY\n\nThe benchmark will request every page in kernel.pages for three sequential passes through the shared page buffer. "
                    + "The result will show page requests, hits, misses, FileChannel reads, evictions and elapsed time.";
        }
        if (s.contains("rollback")) {
            return "READY\n\nThis paced demonstration first enters and commits a valid student, then begins a second transaction, stages another student plus an invalid foreign-key enrollment, displays the real validation error, and verifies that only the second transaction is rolled back.";
        }
        if (s.contains("invalid page request")) {
            return "READY\n\nThis test deliberately requests pageId == pageCount, one past the valid page range. The real page API should reject it, leave database rows unchanged, and avoid counting it as a successful page request.";
        }
        if (s.contains("unique")) {
            return "READY\n\nThe GUI reads a real existing student's email, displays a second student form using that same email, attempts the insert, displays the real UNIQUE constraint error, and verifies that no duplicate row was committed.";
        }
        if (s.contains("load selected page")) {
            return "READY\n\nThe selected page will be requested through the real page-buffer API. A cached page should produce a hit; a missing page should be read from the page file and loaded into the buffer.";
        }
        if (s.contains("join")) {
            return "READY\n\nThe selected grade filter will be applied to the real Student–Enrollment–Course join. The number of returned rows and the query output will be reported.";
        }
        if (s.contains("wal") || s.contains("recover")) {
            return "READY\n\nThe selected WAL/recovery action will run against the existing log and persisted database state. The result will describe the actual log entries or recovery response.";
        }
        return "READY\n\nThis panel will display the result produced by the existing KernelDB operation handler. It replaces the unrelated sample-record table so the output focuses on the selected button.";
    }

    private String formatOperationResult(String label, String actualResult, StateSnapshot before, StateSnapshot after) {
        StringBuilder text = new StringBuilder();
        text.append("OPERATION: ").append(label).append("\n\n");
        text.append(actualResult == null || actualResult.isBlank() ? "Operation completed successfully." : actualResult.strip());
        if (before != null && after != null && before.students >= 0 && after.students >= 0) {
            text.append("\n\nDATABASE STATE CHECK\n");
            text.append("Students: ").append(before.students).append(" → ").append(after.students).append("\n");
            text.append("Courses: ").append(before.courses).append(" → ").append(after.courses).append("\n");
            text.append("Enrollments: ").append(before.enrollments).append(" → ").append(after.enrollments).append("\n");
            text.append("Pages on disk: ").append(before.pages).append(" → ").append(after.pages).append("\n");
            text.append("WAL sequence: ").append(before.sequence).append(" → ").append(after.sequence);
        }
        return text.toString();
    }

    private String operationExplanation(String label) {
        String s = label.toLowerCase(Locale.ROOT);
        if (s.contains("worker") || s.contains("fair vs non-fair")) return "Observe real worker activity, shared-resource access, and measured results. The main concurrency log and terminal are still updated.";
        if (s.contains("join")) return "The current grade filter is applied to a real Student–Enrollment–Course join. Returned rows appear in the main query result table.";
        if (s.contains("rollback")) return "The first transaction commits a valid student. A second transaction stages another student and a deliberately invalid enrollment; validation must reject the second transaction without undoing the already committed student.";
        if (s.contains("invalid page request")) return "This is a deliberate negative test for the real page API. A rejected invalid page ID is compared with successful requests from the four-worker page-request test.";
        if (s.contains("unique")) return "A duplicate value is submitted to the real constraint validator. The expected result is a rejection, not a successful commit.";
        if (s.contains("commit demo")) return "One transaction inserts a student, a course and an enrollment together, validates relationships, and commits through the existing engine.";
        if (s.contains("refresh")) return "This action refreshes visible tables and metric cards from current live state; it does not run a transaction, reset the cache, or replay the WAL.";
        if (s.contains("read wal")) return "The button reads the latest WAL lines and shows the actual log records in the main Recovery & Metrics tab.";
        if (s.contains("page") || s.contains("buffer") || s.contains("benchmark")) return "Use the actual 4 KB page file and shared page buffer. Hits/misses are measured by the existing page-request API; inspection alone does not change counters.";
        if (s.contains("wal") || s.contains("recover")) return "Inspect the real WAL or reload the last valid committed state. The recovery button simulates a restart; it does not crash the process.";
        if (s.contains("normalization") || s.contains("relation")) return "The existing relation/query handler runs unchanged. The window compares live state and shows real current records.";
        return "The original KernelDB action handler is executing. This window displays the real before/after state, sample records and page/cache metrics.";
    }

    private List<String> operationSteps(String label) {
        String s = label.toLowerCase(Locale.ROOT);
        if (s.contains("worker") || s.contains("fair vs non-fair")) return List.of("Button starts the experiment", "Java workers compete for shared resources", "Locks / LRU coordinate access", "Measured worker and cache results");
        if (s.contains("join")) return List.of("Grade filter is read", "Student ⋈ Enrollment ⋈ Course", "Matching rows are produced", "JOIN table and row count refresh");
        if (s.contains("rollback")) return List.of("Enter valid student", "Auto-commit first student", "Begin second transaction", "Stage invalid related rows", "Show FK error", "Discard second candidate");
        if (s.contains("invalid page request")) return List.of("Read current page count", "Request one-past-end page ID", "Page API rejects invalid index", "Verify request count and DB state unchanged");
        if (s.contains("unique")) return List.of("Read existing student", "Enter duplicate email", "Attempt INSERT", "Show UNIQUE error", "Verify no duplicate saved");
        if (s.contains("commit demo")) return List.of("Begin transaction", "Enter Student", "Enter Course", "Enter Enrollment", "Validate all rows", "COMMIT all together");
        if (s.contains("load selected page")) return List.of("Select a real page ID", "Check the shared page buffer", "Hit: reuse RAM / Miss: read file", "Move page to MRU and update metrics");
        if (s.contains("benchmark")) return List.of("Count pages in kernel.pages", "Reset cache counters", "Scan pages in 3 passes", "Show reads, hits, misses, time, evictions");
        if (s.contains("reset page buffer")) return List.of("Keep persisted page file", "Clear in-memory LRU entries", "Reset page I/O counters", "Refresh all metric cards");
        if (s.contains("refresh pages")) return List.of("Inspect current page-file metadata", "Read current LRU and counters", "Do not request or warm pages", "Refresh explorer without changing metrics");
        if (s.contains("refresh")) return List.of("Read current in-memory counts", "Read current page/cache metrics", "Do not commit or replay data", "Refresh visible tables and metric cards");
        if (s.contains("read wal")) return List.of("Open the current WAL file", "Read the latest log entries", "Display actual commit records", "Keep database state unchanged");
        if (s.contains("wal") || s.contains("recover")) return List.of("Open WAL/snapshot data", "Select latest valid committed state", "Reload state and persist tables", "Refresh database and recovery metrics");
        if (s.contains("insert") || s.contains("register") || s.contains("delete") || s.contains("update")) return List.of("Read form / selected row", "Run existing DB transaction", "Validate constraints and locks", "Persist committed state and refresh view");
        if (s.contains("dataset")) return List.of("Read CSV source file", "Parse and validate rows", "Commit the loaded state", "Refresh tables, page file and metrics");
        if (s.contains("clear")) return List.of("Receive clear request", "Clear selected log area", "Keep database state unchanged", "Show updated application status");
        return List.of("Receive GUI action", "Call existing KernelDB handler", "Read live state and metrics", "Display result and refreshed records");
    }

    private boolean isWorkerOperation(String operation) {
        String s = operation.toLowerCase(Locale.ROOT);
        return s.contains("worker") || s.contains("fair vs non-fair");
    }

    private String workerColor(int worker) {
        return switch (worker) { case 1 -> "#60a5fa"; case 2 -> "#34d399"; case 3 -> "#fbbf24"; default -> "#c084fc"; };
    }

    private void logActivity(String message) {
        append(activityLog, now() + " | " + message);
    }

    private static String required(String value, String field) {
        if (value == null || value.trim().isEmpty()) throw new IllegalArgumentException(field + " cannot be empty.");
        return value.trim();
    }

    private static void append(TextArea area, String message) {
        if (area == null) return;
        area.appendText((area.getText().isEmpty() ? "" : "\n") + message);
        area.positionCaret(area.getLength());
    }

    private static String now() { return LocalDateTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss")); }

    private static TextArea logArea(int rows) {
        TextArea area = new TextArea();
        area.setEditable(false); area.setWrapText(true); area.setPrefRowCount(rows);
        area.setStyle("-fx-control-inner-background: #08101f; -fx-text-fill: #d5e0f0; -fx-font-family: 'Consolas'; -fx-font-size: 11px; -fx-border-color: #27354d;");
        VBox.setVgrow(area, Priority.ALWAYS);
        return area;
    }

    private static VBox heading(String title, String subtitle) {
        Label t = new Label(title); t.setStyle("-fx-font-size: 20px; -fx-font-weight: bold; -fx-text-fill: #f1f5f9;");
        Label s = new Label(subtitle); s.setWrapText(true); s.setStyle("-fx-font-size: 12px; -fx-text-fill: #aab7cf;");
        return new LabelGroup(t, s).node();
    }

    private static Label subheading(String text) {
        Label l = new Label(text); l.setStyle("-fx-font-size: 13px; -fx-font-weight: bold; -fx-text-fill: #e2e8f0;"); return l;
    }
    private static Label body(String text) {
        Label l = new Label(text); l.setWrapText(true); l.setStyle("-fx-font-size: 12px; -fx-text-fill: #b8c7df;"); return l;
    }
    private static Label sectionHeader(String text) {
        Label l = new Label(text); l.setStyle("-fx-font-size: 11px; -fx-font-weight: bold; -fx-text-fill: #8ab4f8; -fx-padding: 3 0 1 0;"); return l;
    }
    private static Label metricValue(String text) {
        Label l = new Label(text); l.setStyle("-fx-text-fill: #f8fafc; -fx-font-size: 20px; -fx-font-weight: bold;"); return l;
    }
    private static Label detailValue(String text) {
        Label l = new Label(text);
        l.setWrapText(true);
        l.setStyle("-fx-text-fill: #f8fafc; -fx-font-size: 13px; -fx-font-weight: bold; -fx-font-family: 'Consolas';");
        return l;
    }
    private static VBox detailCell(String title, Label value) {
        Label l = new Label(title);
        l.setStyle("-fx-text-fill: #94a3b8; -fx-font-size: 9px; -fx-font-weight: bold;");
        VBox box = new VBox(4, l, value);
        box.setPadding(new Insets(8, 10, 8, 10));
        box.setStyle("-fx-background-color: #18243a; -fx-border-color: #2a3a54; -fx-border-radius: 7; -fx-background-radius: 7;");
        return box;
    }
    private static VBox metricCard(String title, Label value) {
        Label l = new Label(title); l.setStyle("-fx-text-fill: #94a3b8; -fx-font-size: 9px; -fx-font-weight: bold;");
        VBox card = new VBox(5, l, value); card.setPadding(new Insets(9, 11, 9, 11));
        card.setStyle("-fx-background-color: #18243a; -fx-border-color: #2a3a54; -fx-border-radius: 8; -fx-background-radius: 8;");
        card.setMinWidth(88); return card;
    }
    private static VBox schemaCard(String title, String schema, String fd) {
        Label t = subheading(title); Label relation = new Label(schema); relation.setStyle("-fx-text-fill: #e2e8f0; -fx-font-family: 'Consolas'; -fx-font-size: 12px;");
        Label explanation = body(fd);
        VBox b = new VBox(9, t, relation, new Separator(), explanation); b.setPadding(new Insets(13)); b.setMinHeight(165); b.setStyle(cardStyle()); return b;
    }
    private static VBox acidCard(String title, String description) {
        return new VBox(7, subheading(title), body(description));
    }
    private static VBox panel(String title, Node... nodes) {
        VBox box = new VBox(9); box.getChildren().add(sectionHeader(title)); box.getChildren().addAll(nodes); box.setPadding(new Insets(13)); box.setStyle(cardStyle()); return box;
    }
    private static String cardStyle() {
        return "-fx-background-color: #111b2e; -fx-border-color: #293851; -fx-border-radius: 9; -fx-background-radius: 9;";
    }
    private static VBox labelGroup(String title, String subtitle) {
        return new VBox(5, heading(title, subtitle));
    }
    private static Button button(String text, String color) {
        Button b = new Button(text);
        b.setStyle("-fx-background-color: " + color + "; -fx-text-fill: white; -fx-font-weight: bold; -fx-font-size: 11px; -fx-padding: 9 13 9 13; -fx-background-radius: 6;");
        b.setOnMouseEntered(e -> b.setOpacity(0.88)); b.setOnMouseExited(e -> b.setOpacity(1.0));
        return b;
    }
    private static Node scrollable(Node content) {
        javafx.scene.control.ScrollPane scroll = new javafx.scene.control.ScrollPane(content);
        scroll.setFitToWidth(true); scroll.setStyle("-fx-background: #0b1120; -fx-background-color: #0b1120;");
        return scroll;
    }

    private record LabelGroup(Label title, Label subtitle) {
        VBox node() {
            VBox b = new VBox(5, title, subtitle); b.setPadding(new Insets(0, 0, 2, 0)); return b;
        }
    }
    @FunctionalInterface private interface CheckedRunnable { void run() throws Exception; }

    @Override
    public void stop() {
        if (systemMetricsTimeline != null) systemMetricsTimeline.stop();
        labExecutor.shutdownNow();
        systemBenchmarkExecutor.shutdownNow();
        if (activeOperationDemo != null) activeOperationDemo.close();
    }

    public static void main(String[] args) { launch(args); }
}
