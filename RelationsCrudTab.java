package com.kerneldb.ui;

import com.kerneldb.core.KernelDatabase;
import com.kerneldb.core.TransactionResult;
import com.kerneldb.model.Course;
import com.kerneldb.model.DatabaseState;
import com.kerneldb.model.Enrollment;
import com.kerneldb.model.Student;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.TableView;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

import java.nio.charset.StandardCharsets;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Tab 1: Relations & CRUD — Full manual CRUD, live table filters, Student ID auto-buffer lookup, and activity console. */
public final class RelationsCrudTab {
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm:ss");

    private final KernelDatabase db;
    private final Runnable onDataChanged;

    private final ObservableList<Student> studentItems = FXCollections.observableArrayList();
    private final ObservableList<Course> courseItems = FXCollections.observableArrayList();
    private final ObservableList<Enrollment> enrollmentItems = FXCollections.observableArrayList();

    private final TableView<Student> studentTable = new TableView<>(studentItems);
    private final TableView<Course> courseTable = new TableView<>(courseItems);
    private final TableView<Enrollment> enrollmentTable = new TableView<>(enrollmentItems);

    private final TextField studentFilterField = new TextField();
    private final TextField courseFilterField = new TextField();
    private final TextField enrollmentFilterField = new TextField();

    private final TextField lookupIdField = new TextField("67");
    private final Label lookupSummaryLabel = new Label("Enter a Student ID and click Lookup to resolve linked records and load their 4 KB pages through the buffer pool.");
    private final FlowPane lookupPagePills = new FlowPane(6, 6);

    private final TextField studentNameField = new TextField();
    private final TextField studentEmailField = new TextField();
    private final TextField courseCodeField = new TextField();
    private final TextField courseTitleField = new TextField();
    private final TextField courseCreditsField = new TextField("4");
    private final TextField enrollStudentIdField = new TextField();
    private final TextField enrollCourseIdField = new TextField();
    private final TextField enrollSemesterField = new TextField("2026-Semester-1");
    private final ComboBox<String> enrollGradeBox = new ComboBox<>();

    private final TextArea activityLog = UiTheme.monospaceLog(5);
    private final ScrollPane rootScroll;

    private List<Student> allStudents = List.of();
    private List<Course> allCourses = List.of();
    private List<Enrollment> allEnrollments = List.of();

    public RelationsCrudTab(KernelDatabase db, Runnable onDataChanged) {
        this.db = db;
        this.onDataChanged = onDataChanged;
        this.rootScroll = buildView();
        refresh();
    }

    public ScrollPane view() {
        return rootScroll;
    }

    private ScrollPane buildView() {
        // 1. Live Student Profile + Auto-Buffer Lookup Card
        lookupIdField.setPrefWidth(100);
        lookupIdField.setPromptText("Student ID");
        Button lookupBtn = UiTheme.button("Lookup & Load Pages", "btn-primary", this::runStudentLookup);
        Button lookupAgainBtn = UiTheme.button("Repeat Lookup (Test Cache Hit)", "btn-emerald", this::runStudentLookup);
        lookupSummaryLabel.setWrapText(true);
        lookupSummaryLabel.setStyle("-fx-text-fill: #cbd5e1; -fx-font-size: 12px;");

        VBox lookupCard = UiTheme.card(
                "Live Student Profile Lookup & Physical 4 KB Page Fetch",
                "Resolves Student + Enrollments + Courses from the database and requests their physical 4 KB pages through the active buffer pool. Click twice to observe MISS -> HIT live.",
                UiTheme.toolbarRow(new Label("Student ID:"), lookupIdField, lookupBtn, lookupAgainBtn),
                lookupSummaryLabel,
                lookupPagePills
        );

        // 2. Manual CRUD Forms (3 side-by-side cards)
        studentNameField.setPromptText("Full name (e.g. Aarav Mehta)");
        studentEmailField.setPromptText("Unique email (e.g. aarav@geu.edu)");
        VBox studentForm = UiTheme.card(
                "Student CRUD",
                "Insert a new student or select a row below to update/delete.",
                studentNameField,
                studentEmailField,
                UiTheme.toolbarRow(
                        UiTheme.button("Insert", "btn-primary", this::insertStudent),
                        UiTheme.button("Update Selected", "btn-amber", this::updateSelectedStudent),
                        UiTheme.button("Delete Selected", "btn-rose", this::deleteSelectedStudent)
                )
        );
        HBox.setHgrow(studentForm, Priority.ALWAYS);

        courseCodeField.setPromptText("Course code (e.g. CS301)");
        courseTitleField.setPromptText("Course title");
        courseCreditsField.setPromptText("Credits (1-10)");
        VBox courseForm = UiTheme.card(
                "Course CRUD",
                "Enforces unique course code and credit range [1..10].",
                courseCodeField,
                courseTitleField,
                UiTheme.toolbarRow(new Label("Credits:"), courseCreditsField),
                UiTheme.toolbarRow(
                        UiTheme.button("Insert", "btn-emerald", this::insertCourse),
                        UiTheme.button("Update Selected", "btn-amber", this::updateSelectedCourse),
                        UiTheme.button("Delete Selected", "btn-rose", this::deleteSelectedCourse)
                )
        );
        HBox.setHgrow(courseForm, Priority.ALWAYS);

        enrollStudentIdField.setPromptText("Student ID");
        enrollCourseIdField.setPromptText("Course ID");
        enrollSemesterField.setPromptText("Semester");
        enrollGradeBox.getItems().addAll("A+", "A", "B+", "B", "C", "D", "F", "P", "I");
        enrollGradeBox.setValue("A");
        VBox enrollForm = UiTheme.card(
                "Enrollment CRUD (FK Checked)",
                "Verifies Student & Course foreign keys and unique (Student, Course, Semester).",
                UiTheme.toolbarRow(enrollStudentIdField, enrollCourseIdField),
                UiTheme.toolbarRow(enrollSemesterField, new Label("Grade:"), enrollGradeBox),
                UiTheme.toolbarRow(
                        UiTheme.button("Enroll", "btn-purple", this::insertEnrollment),
                        UiTheme.button("Update Grade", "btn-amber", this::updateSelectedEnrollment),
                        UiTheme.button("Delete Selected", "btn-rose", this::deleteSelectedEnrollment)
                )
        );
        HBox.setHgrow(enrollForm, Priority.ALWAYS);

        HBox formsRow = new HBox(12, studentForm, courseForm, enrollForm);

        // 3. Live Filtered Relation Tables
        UiTheme.configureTable(studentTable, "No matching students.", 230);
        studentTable.getColumns().addAll(
                UiTheme.col("ID", s -> String.valueOf(s.id()), 55),
                UiTheme.col("Name", Student::name, 160),
                UiTheme.col("Email (UNIQUE)", Student::email, 210)
        );
        studentTable.getSelectionModel().selectedItemProperty().addListener((obs, oldV, sel) -> {
            if (sel != null) {
                studentNameField.setText(sel.name());
                studentEmailField.setText(sel.email());
                enrollStudentIdField.setText(String.valueOf(sel.id()));
                lookupIdField.setText(String.valueOf(sel.id()));
            }
        });
        studentFilterField.setPromptText("Filter students by ID, name, or email...");
        studentFilterField.textProperty().addListener((obs, o, n) -> applyFilters());

        UiTheme.configureTable(courseTable, "No matching courses.", 230);
        courseTable.getColumns().addAll(
                UiTheme.col("ID", c -> String.valueOf(c.id()), 50),
                UiTheme.col("Code", Course::code, 75),
                UiTheme.col("Title", Course::title, 180),
                UiTheme.col("Cr", c -> String.valueOf(c.credits()), 45)
        );
        courseTable.getSelectionModel().selectedItemProperty().addListener((obs, oldV, sel) -> {
            if (sel != null) {
                courseCodeField.setText(sel.code());
                courseTitleField.setText(sel.title());
                courseCreditsField.setText(String.valueOf(sel.credits()));
                enrollCourseIdField.setText(String.valueOf(sel.id()));
            }
        });
        courseFilterField.setPromptText("Filter courses by ID, code, or title...");
        courseFilterField.textProperty().addListener((obs, o, n) -> applyFilters());

        UiTheme.configureTable(enrollmentTable, "No matching enrollments.", 230);
        enrollmentTable.getColumns().addAll(
                UiTheme.col("EID", e -> String.valueOf(e.id()), 55),
                UiTheme.col("SID", e -> String.valueOf(e.studentId()), 55),
                UiTheme.col("CID", e -> String.valueOf(e.courseId()), 55),
                UiTheme.col("Semester", Enrollment::semester, 125),
                UiTheme.col("Grade", Enrollment::grade, 60)
        );
        enrollmentTable.getSelectionModel().selectedItemProperty().addListener((obs, oldV, sel) -> {
            if (sel != null) {
                enrollStudentIdField.setText(String.valueOf(sel.studentId()));
                enrollCourseIdField.setText(String.valueOf(sel.courseId()));
                enrollSemesterField.setText(sel.semester());
                enrollGradeBox.setValue(sel.grade());
            }
        });
        enrollmentFilterField.setPromptText("Filter enrollments by ID, semester, or grade...");
        enrollmentFilterField.textProperty().addListener((obs, o, n) -> applyFilters());

        VBox studentsPane = UiTheme.card("Students Relation (PK: student_id)", null, studentFilterField, studentTable);
        VBox coursesPane = UiTheme.card("Courses Relation (PK: course_id)", null, courseFilterField, courseTable);
        VBox enrollPane = UiTheme.card("Enrollments Relation (FK: student_id, course_id)", null, enrollmentFilterField, enrollmentTable);
        HBox.setHgrow(studentsPane, Priority.ALWAYS);
        HBox.setHgrow(coursesPane, Priority.ALWAYS);
        HBox.setHgrow(enrollPane, Priority.ALWAYS);

        HBox tablesRow = new HBox(12, studentsPane, coursesPane, enrollPane);

        // 4. Live Activity Console
        VBox consoleCard = UiTheme.card(
                "Live CRUD & Transaction Activity Log",
                null,
                activityLog
        );

        VBox content = UiTheme.tabRoot(lookupCard, formsRow, tablesRow, consoleCard);
        ScrollPane scroll = new ScrollPane(content);
        scroll.setFitToWidth(true);
        return scroll;
    }

    public void refresh() {
        allStudents = db.students();
        allCourses = db.courses();
        allEnrollments = db.enrollments();
        applyFilters();
    }

    private void applyFilters() {
        String sf = safeLower(studentFilterField.getText());
        studentItems.setAll(allStudents.stream()
                .filter(s -> sf.isEmpty()
                        || String.valueOf(s.id()).contains(sf)
                        || s.name().toLowerCase(Locale.ROOT).contains(sf)
                        || s.email().toLowerCase(Locale.ROOT).contains(sf))
                .toList());

        String cf = safeLower(courseFilterField.getText());
        courseItems.setAll(allCourses.stream()
                .filter(c -> cf.isEmpty()
                        || String.valueOf(c.id()).contains(cf)
                        || c.code().toLowerCase(Locale.ROOT).contains(cf)
                        || c.title().toLowerCase(Locale.ROOT).contains(cf))
                .toList());

        String ef = safeLower(enrollmentFilterField.getText());
        enrollmentItems.setAll(allEnrollments.stream()
                .filter(e -> ef.isEmpty()
                        || String.valueOf(e.id()).contains(ef)
                        || String.valueOf(e.studentId()).contains(ef)
                        || String.valueOf(e.courseId()).contains(ef)
                        || e.semester().toLowerCase(Locale.ROOT).contains(ef)
                        || e.grade().toLowerCase(Locale.ROOT).contains(ef))
                .toList());
    }

    private void runStudentLookup() {
        lookupPagePills.getChildren().clear();
        try {
            int sid = Integer.parseInt(lookupIdField.getText().trim());
            DatabaseState snap = db.readSnapshot();
            Student student = snap.students().get(sid);
            if (student == null) {
                lookupSummaryLabel.setText("Student ID " + sid + " was not found in the database.");
                log("LOOKUP MISS: Student ID " + sid + " not found.");
                return;
            }
            List<Enrollment> enrollments = snap.enrollments().values().stream()
                    .filter(e -> e.studentId() == sid).toList();
            List<Integer> pagesToLoad = new ArrayList<>();
            int studentPage = findRowPage('S', sid);
            if (studentPage >= 0) pagesToLoad.add(studentPage);

            StringBuilder coursesDesc = new StringBuilder();
            for (Enrollment e : enrollments) {
                Course c = snap.courses().get(e.courseId());
                if (coursesDesc.length() > 0) coursesDesc.append(", ");
                coursesDesc.append(c != null ? c.code() + " (" + c.title() + ", Grade " + e.grade() + ")" : "Course#" + e.courseId());
                int ep = findRowPage('E', e.id());
                int cp = findRowPage('C', e.courseId());
                if (ep >= 0 && !pagesToLoad.contains(ep)) pagesToLoad.add(ep);
                if (cp >= 0 && !pagesToLoad.contains(cp)) pagesToLoad.add(cp);
            }

            int hits = 0, misses = 0;
            for (int pageId : pagesToLoad) {
                boolean wasCached = db.isPageCached(pageId);
                db.requestPage(pageId);
                if (wasCached) {
                    hits++;
                    lookupPagePills.getChildren().add(UiTheme.badge("Page " + pageId + " -> BUFFER HIT", "badge-emerald"));
                } else {
                    misses++;
                    lookupPagePills.getChildren().add(UiTheme.badge("Page " + pageId + " -> DISK MISS (CACHED)", "badge-amber"));
                }
            }
            db.recordWalRead("LOOKUP Student(id=" + sid + ", pages=" + pagesToLoad + ")");
            lookupSummaryLabel.setText(String.format(
                    "Found Student #%d: %s <%s> | Enrollments (%d): %s | Buffer: %d HIT, %d MISS (Policy: %s)",
                    student.id(), student.name(), student.email(), enrollments.size(),
                    coursesDesc.isEmpty() ? "None" : coursesDesc.toString(),
                    hits, misses, db.pageReplacementPolicy()));
            log("LOOKUP Student #" + sid + " (" + student.name() + ") -> Pages " + pagesToLoad + " [Hits=" + hits + ", Misses=" + misses + "]");
            onDataChanged.run();
        } catch (NumberFormatException ex) {
            lookupSummaryLabel.setText("Enter a valid numeric Student ID.");
        } catch (Exception ex) {
            lookupSummaryLabel.setText("Lookup error: " + ex.getMessage());
            log("ERROR: " + ex.getMessage());
        }
    }

    private int findRowPage(char rowType, int rowId) throws Exception {
        String prefix = rowType + "\t" + rowId + "\t";
        int totalPages = db.pageMetrics().pagesOnDisk();
        for (int p = 0; p < totalPages; p++) {
            String payload = new String(db.inspectPageOnDisk(p), StandardCharsets.UTF_8);
            for (String line : payload.split("\\R")) {
                if (line.startsWith(prefix)) return p;
            }
        }
        return -1;
    }

    private void insertStudent() {
        String name = studentNameField.getText().trim();
        String email = studentEmailField.getText().trim();
        try {
            final int[] createdId = {-1};
            TransactionResult res = db.transact("Insert Student", List.of("student-email:" + email),
                    "INSERT Student(name='" + name + "', email='" + email + "')", state -> {
                        createdId[0] = state.nextStudentId();
                        state.students().put(createdId[0], new Student(createdId[0], name, email));
                    });
            log("COMMIT #" + res.sequence() + " | Inserted Student ID=" + createdId[0] + " (" + name + ") in " + res.elapsedMillis() + " ms");
            studentNameField.clear();
            studentEmailField.clear();
            onDataChanged.run();
        } catch (Exception ex) {
            log("REJECTED Insert Student: " + ex.getMessage());
        }
    }

    private void updateSelectedStudent() {
        Student sel = studentTable.getSelectionModel().getSelectedItem();
        if (sel == null) { log("Select a Student row first to update."); return; }
        String name = studentNameField.getText().trim();
        String email = studentEmailField.getText().trim();
        try {
            TransactionResult res = db.transact("Update Student", List.of("student:" + sel.id()),
                    "UPDATE Student(id=" + sel.id() + ", name='" + name + "', email='" + email + "')", state -> {
                        state.students().put(sel.id(), new Student(sel.id(), name, email));
                    });
            log("COMMIT #" + res.sequence() + " | Updated Student ID=" + sel.id() + " in " + res.elapsedMillis() + " ms");
            onDataChanged.run();
        } catch (Exception ex) {
            log("REJECTED Update Student: " + ex.getMessage());
        }
    }

    private void deleteSelectedStudent() {
        Student sel = studentTable.getSelectionModel().getSelectedItem();
        if (sel == null) { log("Select a Student row first to delete."); return; }
        try {
            TransactionResult res = db.transact("Delete Student", List.of("student:" + sel.id()),
                    "DELETE Student(id=" + sel.id() + ")", state -> state.students().remove(sel.id()));
            log("COMMIT #" + res.sequence() + " | Deleted Student ID=" + sel.id());
            onDataChanged.run();
        } catch (Exception ex) {
            log("BLOCKED Delete Student #" + sel.id() + " (Referential Integrity): " + ex.getMessage());
        }
    }

    private void insertCourse() {
        String code = courseCodeField.getText().trim();
        String title = courseTitleField.getText().trim();
        try {
            int credits = Integer.parseInt(courseCreditsField.getText().trim());
            final int[] createdId = {-1};
            TransactionResult res = db.transact("Insert Course", List.of("course-code:" + code),
                    "INSERT Course(code='" + code + "', title='" + title + "', credits=" + credits + ")", state -> {
                        createdId[0] = state.nextCourseId();
                        state.courses().put(createdId[0], new Course(createdId[0], code, title, credits));
                    });
            log("COMMIT #" + res.sequence() + " | Inserted Course ID=" + createdId[0] + " (" + code + ") in " + res.elapsedMillis() + " ms");
            courseCodeField.clear();
            courseTitleField.clear();
            onDataChanged.run();
        } catch (Exception ex) {
            log("REJECTED Insert Course: " + ex.getMessage());
        }
    }

    private void updateSelectedCourse() {
        Course sel = courseTable.getSelectionModel().getSelectedItem();
        if (sel == null) { log("Select a Course row first to update."); return; }
        try {
            String code = courseCodeField.getText().trim();
            String title = courseTitleField.getText().trim();
            int credits = Integer.parseInt(courseCreditsField.getText().trim());
            TransactionResult res = db.transact("Update Course", List.of("course:" + sel.id()),
                    "UPDATE Course(id=" + sel.id() + ", code='" + code + "', credits=" + credits + ")", state -> {
                        state.courses().put(sel.id(), new Course(sel.id(), code, title, credits));
                    });
            log("COMMIT #" + res.sequence() + " | Updated Course ID=" + sel.id());
            onDataChanged.run();
        } catch (Exception ex) {
            log("REJECTED Update Course: " + ex.getMessage());
        }
    }

    private void deleteSelectedCourse() {
        Course sel = courseTable.getSelectionModel().getSelectedItem();
        if (sel == null) { log("Select a Course row first to delete."); return; }
        try {
            TransactionResult res = db.transact("Delete Course", List.of("course:" + sel.id()),
                    "DELETE Course(id=" + sel.id() + ")", state -> state.courses().remove(sel.id()));
            log("COMMIT #" + res.sequence() + " | Deleted Course ID=" + sel.id());
            onDataChanged.run();
        } catch (Exception ex) {
            log("BLOCKED Delete Course #" + sel.id() + " (Referential Integrity): " + ex.getMessage());
        }
    }

    private void insertEnrollment() {
        try {
            int sid = Integer.parseInt(enrollStudentIdField.getText().trim());
            int cid = Integer.parseInt(enrollCourseIdField.getText().trim());
            String sem = enrollSemesterField.getText().trim();
            String grade = enrollGradeBox.getValue();
            final int[] createdId = {-1};
            TransactionResult res = db.transact("Insert Enrollment",
                    List.of("student:" + sid, "course:" + cid),
                    "INSERT Enrollment(studentId=" + sid + ", courseId=" + cid + ", sem='" + sem + "', grade='" + grade + "')",
                    state -> {
                        createdId[0] = state.nextEnrollmentId();
                        state.enrollments().put(createdId[0], new Enrollment(createdId[0], sid, cid, sem, grade));
                    });
            log("COMMIT #" + res.sequence() + " | Enrolled EID=" + createdId[0] + " (S" + sid + " -> C" + cid + ", " + grade + ")");
            onDataChanged.run();
        } catch (Exception ex) {
            log("REJECTED Enrollment: " + ex.getMessage());
        }
    }

    private void updateSelectedEnrollment() {
        Enrollment sel = enrollmentTable.getSelectionModel().getSelectedItem();
        if (sel == null) { log("Select an Enrollment row first to update its grade."); return; }
        String sem = enrollSemesterField.getText().trim();
        String grade = enrollGradeBox.getValue();
        try {
            TransactionResult res = db.transact("Update Enrollment", List.of("enrollment:" + sel.id()),
                    "UPDATE Enrollment(id=" + sel.id() + ", sem='" + sem + "', grade='" + grade + "')", state -> {
                        state.enrollments().put(sel.id(), new Enrollment(sel.id(), sel.studentId(), sel.courseId(), sem, grade));
                    });
            log("COMMIT #" + res.sequence() + " | Updated Enrollment ID=" + sel.id() + " -> Grade " + grade);
            onDataChanged.run();
        } catch (Exception ex) {
            log("REJECTED Update Enrollment: " + ex.getMessage());
        }
    }

    private void deleteSelectedEnrollment() {
        Enrollment sel = enrollmentTable.getSelectionModel().getSelectedItem();
        if (sel == null) { log("Select an Enrollment row first to delete."); return; }
        try {
            TransactionResult res = db.transact("Delete Enrollment", List.of("enrollment:" + sel.id()),
                    "DELETE Enrollment(id=" + sel.id() + ")", state -> state.enrollments().remove(sel.id()));
            log("COMMIT #" + res.sequence() + " | Deleted Enrollment ID=" + sel.id());
            onDataChanged.run();
        } catch (Exception ex) {
            log("ERROR Delete Enrollment: " + ex.getMessage());
        }
    }

    private void log(String message) {
        String line = "[" + LocalTime.now().format(TIME_FMT) + "] " + message + "\n";
        activityLog.appendText(line);
    }

    private static String safeLower(String s) {
        return s == null ? "" : s.trim().toLowerCase(Locale.ROOT);
    }
}
