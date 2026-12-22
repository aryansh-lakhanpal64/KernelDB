package com.kerneldb.ui;

import com.kerneldb.core.KernelDatabase;
import com.kerneldb.core.TransactionResult;
import com.kerneldb.model.Course;
import com.kerneldb.model.Enrollment;
import com.kerneldb.model.JoinedEnrollment;
import com.kerneldb.model.Student;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Pane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.shape.Circle;
import javafx.scene.shape.Shape;

import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

/** Tab 3: Normalization & JOIN — Interactive 3NF test cards, live SVG Venn diagrams, and NULL-highlighted JOIN explorer. */
public final class NormalizationJoinTab {
    private final KernelDatabase db;
    private final Runnable onDataChanged;
    private final Consumer<String> onStatus;

    private final ComboBox<String> joinTypeBox = new ComboBox<>();
    private final ComboBox<String> gradeFilterBox = new ComboBox<>();
    private final TextField searchField = new TextField();

    private final Pane vennHolder = new Pane();
    private final Label algebraLabel = new Label();
    private final Label rowCountBadge = UiTheme.badge("0 rows", "badge-muted");

    private final Label kpiTotalRows = new Label("0");
    private final Label kpiMatched = new Label("0");
    private final Label kpiNullRows = new Label("0");
    private final Label kpiElapsed = new Label("0 ms");

    private final ObservableList<JoinedEnrollment> joinItems = FXCollections.observableArrayList();
    private final TableView<JoinedEnrollment> joinTable = new TableView<>(joinItems);
    private final UiTheme.EventLogPane anomalyLog = new UiTheme.EventLogPane(130);

    private List<JoinedEnrollment> lastJoined = List.of();
    private final ScrollPane rootScroll;

    public NormalizationJoinTab(KernelDatabase db, Runnable onDataChanged, Consumer<String> onStatus) {
        this.db = db;
        this.onDataChanged = onDataChanged;
        this.onStatus = onStatus;
        this.rootScroll = buildView();
        runJoin();
    }

    public ScrollPane view() {
        return rootScroll;
    }

    private ScrollPane buildView() {
        // 1. Clean 2x2 Grid of 3NF Anomaly Proof Cards (no overflowing button bars!)
        GridPane testsGrid = new GridPane();
        testsGrid.setHgap(10);
        testsGrid.setVgap(10);
        for (int c = 0; c < 2; c++) {
            ColumnConstraints cc = new ColumnConstraints();
            cc.setPercentWidth(50);
            cc.setHgrow(Priority.ALWAYS);
            testsGrid.getColumnConstraints().add(cc);
        }
        testsGrid.add(proofCard("1. Insert Independence", "Insert a standalone Course with zero enrolled students (proves no insert anomaly).",
                "kdb-sub-card-emerald", "Run Insert Test", "btn-emerald btn-small", this::testInsertWithoutAnomaly), 0, 0);
        testsGrid.add(proofCard("2. Foreign-Key Rejection", "Attempt an orphan Enrollment referencing missing Student ID 99999.",
                "kdb-sub-card-rose", "Trigger FK Error", "btn-rose btn-small", this::testForeignKeyRejection), 1, 0);
        testsGrid.add(proofCard("3. UNIQUE Constraint", "Attempt inserting a duplicate Course code 'CS201' and watch rollback.",
                "kdb-sub-card-amber", "Trigger Duplicate", "btn-amber btn-small", this::testUniqueRejection), 0, 1);
        testsGrid.add(proofCard("4. Outer-Join Test Data", "Add an unmatched Student + Course and jump to FULL OUTER JOIN to see NULLs.",
                "kdb-sub-card-violet", "Add Unmatched Pair", "btn-purple btn-small", this::seedUnmatchedPair), 1, 1);

        VBox anomalyCard = UiTheme.card(
                "3NF & Referential Integrity Proof Lab",
                "Execute live constraint tests directly against KernelDatabase to verify 1NF/2NF/3NF decomposition eliminates anomalies.",
                testsGrid,
                anomalyLog
        );

        // 2. Join Controls, Venn Diagram & Relational Algebra Bar
        joinTypeBox.getItems().addAll("INNER JOIN", "LEFT OUTER JOIN", "RIGHT OUTER JOIN", "FULL OUTER JOIN", "CROSS JOIN");
        joinTypeBox.setValue("INNER JOIN");
        joinTypeBox.setOnAction(e -> runJoin());

        gradeFilterBox.getItems().addAll("ALL", "A+", "A", "B+", "B", "C", "D", "F", "P", "I");
        gradeFilterBox.setValue("ALL");
        gradeFilterBox.setOnAction(e -> runJoin());

        HBox searchBox = UiTheme.clearableSearch(searchField, "Filter student, course, semester, or grade...");
        searchBox.setPrefWidth(275);
        HBox.setHgrow(searchBox, Priority.ALWAYS);
        searchField.textProperty().addListener((obs, o, n) -> applySearchFilter());

        vennHolder.setMinSize(72, 42);
        vennHolder.setPrefSize(72, 42);
        vennHolder.setMaxSize(72, 42);

        algebraLabel.setWrapText(true);
        algebraLabel.setStyle("-fx-font-family: 'Cascadia Mono', 'Consolas', monospace; -fx-text-fill: #67e8f9; -fx-font-size: 11.4px;");
        HBox.setHgrow(algebraLabel, Priority.ALWAYS);

        HBox algebraBar = new HBox(14, vennHolder, algebraLabel);
        algebraBar.setAlignment(Pos.CENTER_LEFT);
        algebraBar.getStyleClass().add("kdb-algebra-bar");

        HBox kpiRow = new HBox(10,
                UiTheme.kpiTile("Joined Rows", kpiTotalRows, "#60a5fa", "Result cardinality"),
                UiTheme.kpiTile("Matched Rows", kpiMatched, "#34d399", "Valid enrollment links"),
                UiTheme.kpiTile("Unmatched (NULL)", kpiNullRows, "#fbbf24", "Outer-join padded rows"),
                UiTheme.kpiTile("Join Runtime", kpiElapsed, "#a78bfa", "In-memory execution")
        );

        // 3. Join Result Table with Styled NULL Pill Highlighter
        UiTheme.configureTable(joinTable, "No joined rows match the current filter.", 350);
        TableColumn<JoinedEnrollment, String> eidCol = UiTheme.col("Enroll ID", r -> r.enrollmentId() == null ? "NULL" : String.valueOf(r.enrollmentId()), 92);
        TableColumn<JoinedEnrollment, String> stuCol = UiTheme.col("Student Name", JoinedEnrollment::studentName, 215);
        TableColumn<JoinedEnrollment, String> crsCol = UiTheme.col("Course Title", JoinedEnrollment::courseTitle, 245);
        TableColumn<JoinedEnrollment, String> semCol = UiTheme.col("Semester", JoinedEnrollment::semester, 155);
        TableColumn<JoinedEnrollment, String> grdCol = UiTheme.col("Grade", JoinedEnrollment::grade, 86);

        installNullHighlighter(eidCol);
        installNullHighlighter(stuCol);
        installNullHighlighter(crsCol);
        installNullHighlighter(semCol);
        installNullHighlighter(grdCol);

        joinTable.getColumns().addAll(eidCol, stuCol, crsCol, semCol, grdCol);

        VBox joinCard = UiTheme.cardWithHeaderRight(
                "Multi-Relation JOIN Explorer  (Students ⋈ Enrollments ⋈ Courses)",
                "Switch join types to inspect matched tuples versus NULL-padded outer rows live.",
                rowCountBadge,
                UiTheme.toolbarRow(
                        UiTheme.fieldLabel("Join:"), joinTypeBox,
                        UiTheme.fieldLabel("Grade:"), gradeFilterBox,
                        searchBox,
                        UiTheme.button("Run Join", "btn-primary", this::runJoin)
                ),
                algebraBar,
                kpiRow,
                joinTable
        );

        VBox content = UiTheme.tabRoot(anomalyCard, joinCard);
        ScrollPane scroll = new ScrollPane(content);
        scroll.setFitToWidth(true);
        return scroll;
    }

    private VBox proofCard(String title, String desc, String accentClass, String btnText, String btnClass, Runnable action) {
        Label t = new Label(title);
        t.setStyle("-fx-text-fill: #f8fafc; -fx-font-weight: bold; -fx-font-size: 12px;");
        Label d = new Label(desc);
        d.setStyle("-fx-text-fill: #849ab8; -fx-font-size: 10.8px;");
        d.setWrapText(true);
        VBox text = new VBox(2, t, d);
        HBox.setHgrow(text, Priority.ALWAYS);
        HBox row = new HBox(10, text, UiTheme.button(btnText, btnClass, action));
        row.setAlignment(Pos.CENTER_LEFT);
        return UiTheme.accentSubCard(accentClass, row);
    }

    private Node buildJoinVenn(String joinType) {
        double r = 16;
        double lx = 24, rx = 46, cy = 21;
        Circle left = new Circle(lx, cy, r);
        Circle right = new Circle(rx, cy, r);
        Color fillActive = Color.web("#22d3ee", 0.58);
        Color fillCross = Color.web("#a78bfa", 0.58);
        Color fillOff = Color.web("#1e293b", 0.55);

        Pane p = new Pane();
        p.setPrefSize(70, 42);

        switch (joinType) {
            case "INNER JOIN" -> {
                Shape inter = Shape.intersect(left, right);
                inter.setFill(fillActive);
                p.getChildren().addAll(
                        ring(lx, cy, r, fillOff),
                        ring(rx, cy, r, fillOff),
                        inter,
                        strokeRing(lx, cy, r, "#60a5fa"),
                        strokeRing(rx, cy, r, "#34d399")
                );
            }
            case "LEFT OUTER JOIN" -> p.getChildren().addAll(
                    ring(rx, cy, r, fillOff),
                    ring(lx, cy, r, fillActive),
                    strokeRing(lx, cy, r, "#60a5fa"),
                    strokeRing(rx, cy, r, "#34d399")
            );
            case "RIGHT OUTER JOIN" -> p.getChildren().addAll(
                    ring(lx, cy, r, fillOff),
                    ring(rx, cy, r, fillActive),
                    strokeRing(lx, cy, r, "#60a5fa"),
                    strokeRing(rx, cy, r, "#34d399")
            );
            case "FULL OUTER JOIN" -> p.getChildren().addAll(
                    ring(lx, cy, r, fillActive),
                    ring(rx, cy, r, fillActive),
                    strokeRing(lx, cy, r, "#60a5fa"),
                    strokeRing(rx, cy, r, "#34d399")
            );
            default -> {
                // CROSS JOIN — two separate filled circles side-by-side representing Cartesian product
                p.getChildren().addAll(
                        ring(18, cy, 13, fillCross),
                        ring(52, cy, 13, fillCross),
                        strokeRing(18, cy, 13, "#c4b5fd"),
                        strokeRing(52, cy, 13, "#c4b5fd")
                );
                Label times = new Label("×");
                times.setStyle("-fx-text-fill: #e2e8f0; -fx-font-weight: bold; -fx-font-size: 13px;");
                times.setLayoutX(31);
                times.setLayoutY(11);
                p.getChildren().add(times);
            }
        }
        return p;
    }

    private static Circle ring(double cx, double cy, double r, Color fill) {
        Circle c = new Circle(cx, cy, r, fill);
        return c;
    }

    private static Circle strokeRing(double cx, double cy, double r, String hex) {
        Circle c = new Circle(cx, cy, r, Color.TRANSPARENT);
        c.setStroke(Color.web(hex));
        c.setStrokeWidth(1.6);
        return c;
    }

    public void refresh() {
        runJoin();
    }

    private void runJoin() {
        String joinType = joinTypeBox.getValue();
        String grade = "ALL".equals(gradeFilterBox.getValue()) ? "" : gradeFilterBox.getValue();
        long start = System.nanoTime();
        lastJoined = db.joinedEnrollments(grade, joinType);
        long elapsedMs = Math.max(0, (System.nanoTime() - start) / 1_000_000);

        long unmatched = lastJoined.stream().filter(r -> r.enrollmentId() == null).count();
        long matched = lastJoined.size() - unmatched;

        kpiTotalRows.setText(String.valueOf(lastJoined.size()));
        kpiMatched.setText(String.valueOf(matched));
        kpiNullRows.setText(String.valueOf(unmatched));
        kpiElapsed.setText(elapsedMs + " ms");

        vennHolder.getChildren().setAll(buildJoinVenn(joinType));
        algebraLabel.setText(switch (joinType) {
            case "INNER JOIN" -> "Students ⋈ (Enrollments ⋈ Courses)\nReturns only matching Student–Course enrollment records.";
            case "LEFT OUTER JOIN" -> "Students ⟕ (Enrollments ⋈ Courses)\nPreserves ALL Students; unmatched columns are padded with NULL.";
            case "RIGHT OUTER JOIN" -> "(Students ⋈ Enrollments) ⟖ Courses\nPreserves ALL Courses; unmatched columns are padded with NULL.";
            case "FULL OUTER JOIN" -> "Students ⟗ Enrollments ⟗ Courses\nPreserves ALL Students and Courses; NULLs appear on either unmatched side.";
            default -> "Students × Courses  (Cartesian Product)\nIgnores grade filter and pairs every Student with every Course.";
        });

        applySearchFilter();
    }

    private void applySearchFilter() {
        String q = searchField.getText() == null ? "" : searchField.getText().trim().toLowerCase(Locale.ROOT);
        List<JoinedEnrollment> filtered = q.isEmpty() ? lastJoined : lastJoined.stream().filter(r ->
                (r.studentName() != null && r.studentName().toLowerCase(Locale.ROOT).contains(q))
                        || (r.courseTitle() != null && r.courseTitle().toLowerCase(Locale.ROOT).contains(q))
                        || (r.semester() != null && r.semester().toLowerCase(Locale.ROOT).contains(q))
                        || (r.grade() != null && r.grade().toLowerCase(Locale.ROOT).contains(q))
        ).toList();
        joinItems.setAll(filtered);
        rowCountBadge.setText("Showing " + filtered.size() + " / " + lastJoined.size() + " rows");
    }

    private void testInsertWithoutAnomaly() {
        String code = "NF" + (100 + (int) (System.currentTimeMillis() % 899));
        try {
            TransactionResult res = db.transact("3NF Insert Independence Demo", List.of("course-code:" + code),
                    "INSERT standalone Course(" + code + ") without student", state -> {
                        int cid = state.nextCourseId();
                        state.courses().put(cid, new Course(cid, code, "3NF Standalone Elective " + code, 3));
                    });
            anomalyLog.pass("Insert Independence: Committed standalone Course '" + code + "' (WAL #" + res.sequence()
                    + ") with 0 enrolled students. Switch to RIGHT OUTER JOIN to see NULL student columns!");
            onStatus.accept("3NF test passed: inserted standalone course " + code + ".");
            onDataChanged.run();
        } catch (Exception ex) {
            anomalyLog.error(ex.getMessage());
        }
    }

    private void testForeignKeyRejection() {
        try {
            db.transact("3NF FK Test", List.of("fk-test"), state -> {
                int eid = state.nextEnrollmentId();
                state.enrollments().put(eid, new Enrollment(eid, 99999, 1, "2026-Semester-1", "A"));
            });
            anomalyLog.error("UNEXPECTED: Orphan enrollment was allowed!");
        } catch (Exception ex) {
            anomalyLog.pass("FK Constraint Enforced: Orphan Enrollment(studentId=99999, courseId=1) REJECTED -> " + ex.getMessage());
            onStatus.accept("FK test passed: orphan enrollment rejected and rolled back.");
            onDataChanged.run();
        }
    }

    private void testUniqueRejection() {
        try {
            db.transact("3NF Unique Test", List.of("course-code:CS201"), state -> {
                int cid = state.nextCourseId();
                state.courses().put(cid, new Course(cid, "CS201", "Duplicate Course Attempt", 4));
            });
            anomalyLog.error("UNEXPECTED: Duplicate CS201 was allowed!");
        } catch (Exception ex) {
            anomalyLog.pass("UNIQUE Constraint Enforced: Duplicate Course 'CS201' REJECTED -> " + ex.getMessage());
            onStatus.accept("UNIQUE test passed: duplicate CS201 rejected.");
            onDataChanged.run();
        }
    }

    private void seedUnmatchedPair() {
        long tag = System.currentTimeMillis() % 10000;
        try {
            TransactionResult res = db.transact("Add Unmatched Outer-Join Pair", List.of("outer-demo:" + tag),
                    "INSERT unmatched Student + Course for Outer Join demo", state -> {
                        int sid = state.nextStudentId();
                        state.students().put(sid, new Student(sid, "Unmatched Student #" + tag, "unmatched." + tag + "@demo.kdb"));
                        int cid = state.nextCourseId();
                        state.courses().put(cid, new Course(cid, "OUT" + tag, "Unmatched Course #" + tag, 3));
                    });
            anomalyLog.pass("Outer Join Setup: Added Unmatched Student #" + tag + " and Course OUT" + tag
                    + " (WAL #" + res.sequence() + "). Switched to FULL OUTER JOIN.");
            onStatus.accept("Added unmatched Student & Course — showing FULL OUTER JOIN with NULL highlights.");
            joinTypeBox.setValue("FULL OUTER JOIN");
            onDataChanged.run();
        } catch (Exception ex) {
            anomalyLog.error(ex.getMessage());
        }
    }

    private static void installNullHighlighter(TableColumn<JoinedEnrollment, String> col) {
        col.setCellFactory(tc -> new TableCell<>() {
            private final Label nullPill = new Label("NULL");
            {
                nullPill.getStyleClass().addAll("kdb-cell-pill", "badge-amber");
            }

            @Override
            protected void updateItem(String item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setText(null);
                    setGraphic(null);
                } else if ("NULL".equals(item)) {
                    setText(null);
                    setGraphic(nullPill);
                } else {
                    setGraphic(null);
                    setText(item);
                }
            }
        });
    }
}
