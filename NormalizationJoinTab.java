package com.kerneldb.ui;

import com.kerneldb.core.KernelDatabase;
import com.kerneldb.core.TransactionResult;
import com.kerneldb.model.Course;
import com.kerneldb.model.Enrollment;
import com.kerneldb.model.JoinedEnrollment;
import com.kerneldb.model.Student;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

import java.util.List;
import java.util.Locale;

/** Tab 3: Normalization & JOIN — Interactive 3NF anomaly proof lab + visual multi-type JOIN explorer with NULL highlighting. */
public final class NormalizationJoinTab {
    private final KernelDatabase db;
    private final Runnable onDataChanged;

    private final ComboBox<String> joinTypeBox = new ComboBox<>();
    private final ComboBox<String> gradeFilterBox = new ComboBox<>();
    private final TextField searchField = new TextField();

    private final Label algebraLabel = new Label();
    private final Label kpiTotalRows = new Label("0");
    private final Label kpiMatched = new Label("0");
    private final Label kpiNullRows = new Label("0");
    private final Label kpiElapsed = new Label("0 ms");

    private final ObservableList<JoinedEnrollment> joinItems = FXCollections.observableArrayList();
    private final TableView<JoinedEnrollment> joinTable = new TableView<>(joinItems);
    private final TextArea anomalyLog = UiTheme.monospaceLog(6);

    private List<JoinedEnrollment> lastJoined = List.of();
    private final ScrollPane rootScroll;

    public NormalizationJoinTab(KernelDatabase db, Runnable onDataChanged) {
        this.db = db;
        this.onDataChanged = onDataChanged;
        this.rootScroll = buildView();
        runJoin();
    }

    public ScrollPane view() {
        return rootScroll;
    }

    private ScrollPane buildView() {
        // 1. Interactive 3NF Anomaly Proof Lab
        VBox anomalyCard = UiTheme.card(
                "Interactive 3NF & Referential Integrity Lab (Live Tests Against Engine)",
                "Instead of reading static theory, click any button below to execute a real database test proving how 3NF eliminates Insert/Update/Delete anomalies and enforces FK/UNIQUE constraints.",
                UiTheme.toolbarRow(
                        UiTheme.button("1. Prove Insert Independence (Course w/o Student)", "btn-emerald", this::testInsertWithoutAnomaly),
                        UiTheme.button("2. Prove FK Rejection (Orphan Enrollment)", "btn-rose", this::testForeignKeyRejection),
                        UiTheme.button("3. Prove UNIQUE Rejection (Duplicate CS201)", "btn-amber", this::testUniqueRejection),
                        UiTheme.button("4. Add Unmatched Student & Course (For Outer Joins)", "btn-purple", this::seedUnmatchedPair)
                ),
                anomalyLog
        );

        // 2. Join Controls & Relational Algebra Bar
        joinTypeBox.getItems().addAll("INNER JOIN", "LEFT OUTER JOIN", "RIGHT OUTER JOIN", "FULL OUTER JOIN", "CROSS JOIN");
        joinTypeBox.setValue("INNER JOIN");
        joinTypeBox.setOnAction(e -> runJoin());

        gradeFilterBox.getItems().addAll("ALL", "A+", "A", "B+", "B", "C", "D", "F", "P", "I");
        gradeFilterBox.setValue("ALL");
        gradeFilterBox.setOnAction(e -> runJoin());

        searchField.setPromptText("Filter joined rows by student, course, or semester...");
        searchField.setPrefWidth(260);
        searchField.textProperty().addListener((obs, o, n) -> applySearchFilter());

        algebraLabel.setWrapText(true);
        algebraLabel.setStyle("-fx-text-fill: #38bdf8; -fx-font-family: 'Consolas', monospace; -fx-font-size: 12px;");

        HBox kpiRow = new HBox(10,
                UiTheme.kpiTile("Joined Rows", kpiTotalRows, "#60a5fa"),
                UiTheme.kpiTile("Matched Rows", kpiMatched, "#34d399"),
                UiTheme.kpiTile("Unmatched (NULL)", kpiNullRows, "#fbbf24"),
                UiTheme.kpiTile("Join Runtime", kpiElapsed, "#a78bfa")
        );

        // 3. Join Result Table with NULL Highlighting
        UiTheme.configureTable(joinTable, "No joined rows match the current filter.", 340);
        TableColumn<JoinedEnrollment, String> eidCol = UiTheme.col("Enroll ID", r -> r.enrollmentId() == null ? "NULL" : String.valueOf(r.enrollmentId()), 90);
        TableColumn<JoinedEnrollment, String> stuCol = UiTheme.col("Student Name", JoinedEnrollment::studentName, 210);
        TableColumn<JoinedEnrollment, String> crsCol = UiTheme.col("Course Title", JoinedEnrollment::courseTitle, 240);
        TableColumn<JoinedEnrollment, String> semCol = UiTheme.col("Semester", JoinedEnrollment::semester, 150);
        TableColumn<JoinedEnrollment, String> grdCol = UiTheme.col("Grade", JoinedEnrollment::grade, 85);

        installNullHighlighter(eidCol);
        installNullHighlighter(stuCol);
        installNullHighlighter(crsCol);
        installNullHighlighter(semCol);
        installNullHighlighter(grdCol);

        joinTable.getColumns().addAll(eidCol, stuCol, crsCol, semCol, grdCol);

        VBox joinCard = UiTheme.card(
                "Live Multi-Relation JOIN Explorer (Students ⋈ Enrollments ⋈ Courses)",
                "Switch join types to compare matched rows vs. NULL-padded unmatched rows live. Use button #4 above to create unmatched rows and test LEFT / RIGHT / FULL OUTER JOIN.",
                UiTheme.toolbarRow(
                        new Label("Join Type:"), joinTypeBox,
                        new Label("Grade Filter:"), gradeFilterBox,
                        searchField,
                        UiTheme.button("Run Join", "btn-primary", this::runJoin)
                ),
                algebraLabel,
                kpiRow,
                joinTable
        );

        VBox content = UiTheme.tabRoot(anomalyCard, joinCard);
        ScrollPane scroll = new ScrollPane(content);
        scroll.setFitToWidth(true);
        return scroll;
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

        algebraLabel.setText(switch (joinType) {
            case "INNER JOIN" -> "Relational Algebra: Students ⋈ (Enrollments ⋈ Courses)  [Only matching Student & Course enrollments]";
            case "LEFT OUTER JOIN" -> "Relational Algebra: Students ⟕ (Enrollments ⋈ Courses)  [Preserves ALL Students; NULLs if unmatched]";
            case "RIGHT OUTER JOIN" -> "Relational Algebra: (Students ⋈ Enrollments) ⟖ Courses  [Preserves ALL Courses; NULLs if unmatched]";
            case "FULL OUTER JOIN" -> "Relational Algebra: Students ⟗ Enrollments ⟗ Courses  [Preserves ALL Students & Courses; NULLs on either side]";
            default -> "Relational Algebra: Students × Courses  [Cartesian Product = |Students| × |Courses|]";
        });

        applySearchFilter();
    }

    private void applySearchFilter() {
        String q = searchField.getText() == null ? "" : searchField.getText().trim().toLowerCase(Locale.ROOT);
        if (q.isEmpty()) {
            joinItems.setAll(lastJoined);
        } else {
            joinItems.setAll(lastJoined.stream().filter(r ->
                    (r.studentName() != null && r.studentName().toLowerCase(Locale.ROOT).contains(q))
                            || (r.courseTitle() != null && r.courseTitle().toLowerCase(Locale.ROOT).contains(q))
                            || (r.semester() != null && r.semester().toLowerCase(Locale.ROOT).contains(q))
                            || (r.grade() != null && r.grade().toLowerCase(Locale.ROOT).contains(q))
            ).toList());
        }
    }

    private void testInsertWithoutAnomaly() {
        String code = "NF" + (100 + (int) (System.currentTimeMillis() % 899));
        try {
            TransactionResult res = db.transact("3NF Insert Independence Demo", List.of("course-code:" + code),
                    "INSERT standalone Course(" + code + ") without student", state -> {
                        int cid = state.nextCourseId();
                        state.courses().put(cid, new Course(cid, code, "3NF Standalone Elective " + code, 3));
                    });
            anomalyLog.appendText("PASS [Insert Independence] Committed standalone Course '" + code + "' (WAL #" + res.sequence()
                    + ") with 0 enrolled students. Try RIGHT OUTER JOIN below to see it with NULL student columns!\n");
            onDataChanged.run();
        } catch (Exception ex) {
            anomalyLog.appendText("ERROR: " + ex.getMessage() + "\n");
        }
    }

    private void testForeignKeyRejection() {
        try {
            db.transact("3NF FK Test", List.of("fk-test"), state -> {
                int eid = state.nextEnrollmentId();
                state.enrollments().put(eid, new Enrollment(eid, 99999, 1, "2026-Semester-1", "A"));
            });
            anomalyLog.appendText("UNEXPECTED: Orphan enrollment was allowed!\n");
        } catch (Exception ex) {
            anomalyLog.appendText("PASS [FK Constraint Enforced] Attempted Enrollment(studentId=99999, courseId=1) -> REJECTED & ROLLED BACK: "
                    + ex.getMessage() + "\n");
            onDataChanged.run();
        }
    }

    private void testUniqueRejection() {
        try {
            db.transact("3NF Unique Test", List.of("course-code:CS201"), state -> {
                int cid = state.nextCourseId();
                state.courses().put(cid, new Course(cid, "CS201", "Duplicate Course Attempt", 4));
            });
            anomalyLog.appendText("UNEXPECTED: Duplicate CS201 was allowed!\n");
        } catch (Exception ex) {
            anomalyLog.appendText("PASS [UNIQUE Constraint Enforced] Attempted duplicate Course code 'CS201' -> REJECTED & ROLLED BACK: "
                    + ex.getMessage() + "\n");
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
            anomalyLog.appendText("PASS [Outer Join Setup] Added Unmatched Student #" + tag + " and Course OUT" + tag
                    + " (WAL #" + res.sequence() + "). Switching to FULL OUTER JOIN below so you see the highlighted NULL rows!\n");
            joinTypeBox.setValue("FULL OUTER JOIN");
            onDataChanged.run();
        } catch (Exception ex) {
            anomalyLog.appendText("ERROR: " + ex.getMessage() + "\n");
        }
    }

    private static void installNullHighlighter(TableColumn<JoinedEnrollment, String> col) {
        col.setCellFactory(tc -> new TableCell<>() {
            @Override
            protected void updateItem(String item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setText(null);
                    setStyle("");
                } else {
                    setText(item);
                    if ("NULL".equals(item)) {
                        setStyle("-fx-text-fill: #fbbf24; -fx-font-weight: bold; -fx-background-color: rgba(245, 158, 11, 0.16);");
                    } else {
                        setStyle("");
                    }
                }
            }
        });
    }
}
