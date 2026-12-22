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
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

/** Tab 1: Relations & CRUD — Structured profile lookup, aligned CRUD cards, live filters, and color-coded event trace. */
public final class RelationsCrudTab {
    private final KernelDatabase db;
    private final Runnable onDataChanged;
    private final Consumer<String> onStatus;

    private final ObservableList<Student> studentItems = FXCollections.observableArrayList();
    private final ObservableList<Course> courseItems = FXCollections.observableArrayList();
    private final ObservableList<Enrollment> enrollmentItems = FXCollections.observableArrayList();

    private final TableView<Student> studentTable = new TableView<>(studentItems);
    private final TableView<Course> courseTable = new TableView<>(courseItems);
    private final TableView<Enrollment> enrollmentTable = new TableView<>(enrollmentItems);

    private final Label studentCountBadge = UiTheme.badge("0 / 0", "badge-indigo");
    private final Label courseCountBadge = UiTheme.badge("0 / 0", "badge-emerald");
    private final Label enrollCountBadge = UiTheme.badge("0 / 0", "badge-amber");

    private final TextField studentFilterField = new TextField();
    private final TextField courseFilterField = new TextField();
    private final TextField enrollmentFilterField = new TextField();

    private final TextField lookupIdField = new TextField("67");
    private final Label avatarLbl = new Label("?");
    private final Label profileNameLbl = new Label("Ready to Lookup Student");
    private final Label profileMetaLbl = new Label("Enter a Student ID above (or click any row below) and press Lookup to fetch Student, Enrollment, and Course 4 KB pages through the buffer pool.");
    private final FlowPane profileCoursesPane = new FlowPane(6, 5);
    private final FlowPane lookupPagePills = new FlowPane(6, 5);

    private final TextField studentNameField = new TextField();
    private final TextField studentEmailField = new TextField();
    private final TextField courseCodeField = new TextField();
    private final TextField courseTitleField = new TextField();
    private final TextField courseCreditsField = new TextField("4");
    private final TextField enrollStudentIdField = new TextField();
    private final TextField enrollCourseIdField = new TextField();
    private final TextField enrollSemesterField = new TextField("2026-Semester-1");
    private final ComboBox<String> enrollGradeBox = new ComboBox<>();

    private final UiTheme.EventLogPane eventLog = new UiTheme.EventLogPane(145);
    private final ScrollPane rootScroll;

    private List<Student> allStudents = List.of();
    private List<Course> allCourses = List.of();
    private List<Enrollment> allEnrollments = List.of();

    public RelationsCrudTab(KernelDatabase db, Runnable onDataChanged, Consumer<String> onStatus) {
        this.db = db;
        this.onDataChanged = onDataChanged;
        this.onStatus = onStatus;
        this.rootScroll = buildView();
        refresh();
    }

    public ScrollPane view() {
        return rootScroll;
    }

    private ScrollPane buildView() {
        // 1. Live Student Profile + Physical 4 KB Page Fetch Card
        lookupIdField.setPrefWidth(92);
        lookupIdField.setPromptText("ID");
        lookupIdField.setOnAction(e -> runStudentLookup());

        Button lookupBtn = UiTheme.iconButton("Lookup & Fetch Pages", UiTheme.ICON_SEARCH, "#ffffff", "btn-primary", this::runStudentLookup);
        Button lookupAgainBtn = UiTheme.iconButton("Repeat Lookup (Hit Test)", UiTheme.ICON_BOLT, "#ffffff", "btn-emerald", this::runStudentLookup);

        avatarLbl.getStyleClass().add("kdb-avatar");
        avatarLbl.setAlignment(Pos.CENTER);

        profileNameLbl.setStyle("-fx-text-fill: #f8fafc; -fx-font-size: 13.5px; -fx-font-weight: bold;");
        profileMetaLbl.setStyle("-fx-text-fill: #94a3b8; -fx-font-size: 11.2px;");
        profileMetaLbl.setWrapText(true);

        VBox profileText = new VBox(3, profileNameLbl, profileMetaLbl, profileCoursesPane);
        HBox.setHgrow(profileText, Priority.ALWAYS);

        HBox profileBanner = new HBox(12, avatarLbl, profileText);
        profileBanner.setAlignment(Pos.TOP_LEFT);
        profileBanner.getStyleClass().add("kdb-profile-banner");

        VBox lookupCard = UiTheme.cardWithHeaderRight(
                "Live Student Profile Lookup & 4 KB Page Fetch",
                "Resolves linked Enrollments and Courses and requests their physical 4 KB pages through the active buffer pool. Click twice to observe MISS -> HIT.",
                UiTheme.toolbarRow(UiTheme.fieldLabel("Student ID"), lookupIdField, lookupBtn, lookupAgainBtn),
                profileBanner,
                lookupPagePills
        );

        // 2. Aligned 3-Column Manual CRUD Forms
        studentNameField.setPromptText("Full name (e.g. Aarav Mehta)");
        studentEmailField.setPromptText("Unique email (e.g. aarav@demo.kdb)");
        VBox studentForm = UiTheme.accentCard("kdb-card-accent-indigo",
                "Student CRUD",
                "PK: student_id  •  UNIQUE: email",
                UiTheme.fieldLabel("Full Name"), studentNameField,
                UiTheme.fieldLabel("Email Address"), studentEmailField,
                UiTheme.vSpacer(),
                UiTheme.wrapRow(
                        UiTheme.button("Insert", "btn-primary btn-small", this::insertStudent),
                        UiTheme.button("Update", "btn-amber btn-small", this::updateSelectedStudent),
                        UiTheme.button("Delete", "btn-rose btn-small", this::deleteSelectedStudent),
                        UiTheme.button("Clear", "btn-ghost btn-small", () -> {
                            studentNameField.clear();
                            studentEmailField.clear();
                            studentTable.getSelectionModel().clearSelection();
                        })
                )
        );
        HBox.setHgrow(studentForm, Priority.ALWAYS);
        studentForm.setPrefWidth(320);

        courseCodeField.setPromptText("Code (e.g. CS301)");
        courseTitleField.setPromptText("Course title");
        courseCreditsField.setPromptText("1–10");
        courseCreditsField.setPrefWidth(72);
        VBox courseForm = UiTheme.accentCard("kdb-card-accent-emerald",
                "Course CRUD",
                "UNIQUE: course_code  •  Credits in [1..10]",
                UiTheme.fieldLabel("Code & Credits"),
                UiTheme.toolbarRow(courseCodeField, UiTheme.fieldLabel("Cr:"), courseCreditsField),
                UiTheme.fieldLabel("Course Title"), courseTitleField,
                UiTheme.vSpacer(),
                UiTheme.wrapRow(
                        UiTheme.button("Insert", "btn-emerald btn-small", this::insertCourse),
                        UiTheme.button("Update", "btn-amber btn-small", this::updateSelectedCourse),
                        UiTheme.button("Delete", "btn-rose btn-small", this::deleteSelectedCourse),
                        UiTheme.button("Clear", "btn-ghost btn-small", () -> {
                            courseCodeField.clear();
                            courseTitleField.clear();
                            courseCreditsField.setText("4");
                            courseTable.getSelectionModel().clearSelection();
                        })
                )
        );
        HBox.setHgrow(courseCodeField, Priority.ALWAYS);
        HBox.setHgrow(courseForm, Priority.ALWAYS);
        courseForm.setPrefWidth(320);

        enrollStudentIdField.setPromptText("Student ID");
        enrollCourseIdField.setPromptText("Course ID");
        enrollSemesterField.setPromptText("Semester");
        enrollGradeBox.getItems().addAll("A+", "A", "B+", "B", "C", "D", "F", "P", "I");
        enrollGradeBox.setValue("A");
        VBox enrollForm = UiTheme.accentCard("kdb-card-accent-violet",
                "Enrollment CRUD",
                "FK-checked  •  UNIQUE(SID, CID, Semester)",
                UiTheme.fieldLabel("Student ID & Course ID"),
                UiTheme.toolbarRow(enrollStudentIdField, enrollCourseIdField),
                UiTheme.fieldLabel("Semester & Grade"),
                UiTheme.toolbarRow(enrollSemesterField, enrollGradeBox),
                UiTheme.vSpacer(),
                UiTheme.wrapRow(
                        UiTheme.button("Enroll", "btn-purple btn-small", this::insertEnrollment),
                        UiTheme.button("Update Grade", "btn-amber btn-small", this::updateSelectedEnrollment),
                        UiTheme.button("Delete", "btn-rose btn-small", this::deleteSelectedEnrollment)
                )
        );
        HBox.setHgrow(enrollStudentIdField, Priority.ALWAYS);
        HBox.setHgrow(enrollCourseIdField, Priority.ALWAYS);
        HBox.setHgrow(enrollSemesterField, Priority.ALWAYS);
        HBox.setHgrow(enrollForm, Priority.ALWAYS);
        enrollForm.setPrefWidth(320);

        HBox formsRow = new HBox(12, studentForm, courseForm, enrollForm);

        // 3. Live Filtered Relation Tables with Count Badges
        UiTheme.configureTable(studentTable, "No matching students.", 245);
        studentTable.getColumns().addAll(
                UiTheme.col("ID", s -> String.valueOf(s.id()), 54),
                UiTheme.col("Name", Student::name, 145),
                UiTheme.col("Email (UNIQUE)", Student::email, 190)
        );
        studentTable.getSelectionModel().selectedItemProperty().addListener((obs, oldV, sel) -> {
            if (sel != null) {
                studentNameField.setText(sel.name());
                studentEmailField.setText(sel.email());
                enrollStudentIdField.setText(String.valueOf(sel.id()));
                lookupIdField.setText(String.valueOf(sel.id()));
            }
        });

        UiTheme.configureTable(courseTable, "No matching courses.", 245);
        courseTable.getColumns().addAll(
                UiTheme.col("ID", c -> String.valueOf(c.id()), 46),
                UiTheme.col("Code", Course::code, 72),
                UiTheme.col("Title", Course::title, 165),
                UiTheme.col("Cr", c -> String.valueOf(c.credits()), 42)
        );
        courseTable.getSelectionModel().selectedItemProperty().addListener((obs, oldV, sel) -> {
            if (sel != null) {
                courseCodeField.setText(sel.code());
                courseTitleField.setText(sel.title());
                courseCreditsField.setText(String.valueOf(sel.credits()));
                enrollCourseIdField.setText(String.valueOf(sel.id()));
            }
        });

        UiTheme.configureTable(enrollmentTable, "No matching enrollments.", 245);
        TableColumn<Enrollment, String> gradeCol = UiTheme.col("Grade", Enrollment::grade, 62);
        gradeCol.setCellFactory(UiTheme.pillCellFactory(g -> switch (g) {
            case "A+", "A" -> "badge-emerald";
            case "B+", "B" -> "badge-cyan";
            case "C", "D" -> "badge-amber";
            case "F" -> "badge-rose";
            default -> "badge-muted";
        }));
        enrollmentTable.getColumns().addAll(
                UiTheme.col("EID", e -> String.valueOf(e.id()), 52),
                UiTheme.col("SID", e -> String.valueOf(e.studentId()), 50),
                UiTheme.col("CID", e -> String.valueOf(e.courseId()), 50),
                UiTheme.col("Semester", Enrollment::semester, 120),
                gradeCol
        );
        enrollmentTable.getSelectionModel().selectedItemProperty().addListener((obs, oldV, sel) -> {
            if (sel != null) {
                enrollStudentIdField.setText(String.valueOf(sel.studentId()));
                enrollCourseIdField.setText(String.valueOf(sel.courseId()));
                enrollSemesterField.setText(sel.semester());
                enrollGradeBox.setValue(sel.grade());
            }
        });

        studentFilterField.textProperty().addListener((obs, o, n) -> applyFilters());
        courseFilterField.textProperty().addListener((obs, o, n) -> applyFilters());
        enrollmentFilterField.textProperty().addListener((obs, o, n) -> applyFilters());

        VBox studentsPane = UiTheme.cardWithHeaderRight("Students", "PK: student_id", studentCountBadge,
                UiTheme.clearableSearch(studentFilterField, "Filter ID, name, email..."), studentTable);
        VBox coursesPane = UiTheme.cardWithHeaderRight("Courses", "PK: course_id", courseCountBadge,
                UiTheme.clearableSearch(courseFilterField, "Filter ID, code, title..."), courseTable);
        VBox enrollPane = UiTheme.cardWithHeaderRight("Enrollments", "FK: student_id, course_id", enrollCountBadge,
                UiTheme.clearableSearch(enrollmentFilterField, "Filter ID, semester, grade..."), enrollmentTable);
        HBox.setHgrow(studentsPane, Priority.ALWAYS);
        HBox.setHgrow(coursesPane, Priority.ALWAYS);
        HBox.setHgrow(enrollPane, Priority.ALWAYS);
        studentsPane.setPrefWidth(320);
        coursesPane.setPrefWidth(320);
        enrollPane.setPrefWidth(320);

        HBox tablesRow = new HBox(12, studentsPane, coursesPane, enrollPane);

        // 4. Color-Coded Execution Console
        VBox consoleCard = UiTheme.card(null, null, eventLog);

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
        List<Student> fStu = allStudents.stream()
                .filter(s -> sf.isEmpty()
                        || String.valueOf(s.id()).contains(sf)
                        || s.name().toLowerCase(Locale.ROOT).contains(sf)
                        || s.email().toLowerCase(Locale.ROOT).contains(sf))
                .toList();
        studentItems.setAll(fStu);
        studentCountBadge.setText(fStu.size() + " / " + allStudents.size());

        String cf = safeLower(courseFilterField.getText());
        List<Course> fCrs = allCourses.stream()
                .filter(c -> cf.isEmpty()
                        || String.valueOf(c.id()).contains(cf)
                        || c.code().toLowerCase(Locale.ROOT).contains(cf)
                        || c.title().toLowerCase(Locale.ROOT).contains(cf))
                .toList();
        courseItems.setAll(fCrs);
        courseCountBadge.setText(fCrs.size() + " / " + allCourses.size());

        String ef = safeLower(enrollmentFilterField.getText());
        List<Enrollment> fEnr = allEnrollments.stream()
                .filter(e -> ef.isEmpty()
                        || String.valueOf(e.id()).contains(ef)
                        || String.valueOf(e.studentId()).contains(ef)
                        || String.valueOf(e.courseId()).contains(ef)
                        || e.semester().toLowerCase(Locale.ROOT).contains(ef)
                        || e.grade().toLowerCase(Locale.ROOT).contains(ef))
                .toList();
        enrollmentItems.setAll(fEnr);
        enrollCountBadge.setText(fEnr.size() + " / " + allEnrollments.size());
    }

    private void runStudentLookup() {
        lookupPagePills.getChildren().clear();
        profileCoursesPane.getChildren().clear();
        try {
            int sid = Integer.parseInt(lookupIdField.getText().trim());
            DatabaseState snap = db.readSnapshot();
            Student student = snap.students().get(sid);
            if (student == null) {
                avatarLbl.setText("?");
                profileNameLbl.setText("Student #" + sid + " Not Found");
                profileMetaLbl.setText("No matching record in the current database state.");
                eventLog.warn("LOOKUP MISS: Student ID " + sid + " not found.");
                onStatus.accept("Lookup miss: Student ID " + sid + " not found.");
                return;
            }
            List<Enrollment> enrollments = snap.enrollments().values().stream()
                    .filter(e -> e.studentId() == sid).toList();
            List<Integer> pagesToLoad = new ArrayList<>();
            int studentPage = findRowPage('S', sid);
            if (studentPage >= 0) pagesToLoad.add(studentPage);

            for (Enrollment e : enrollments) {
                Course c = snap.courses().get(e.courseId());
                String chipText = c != null
                        ? c.code() + " • " + c.title() + " (" + c.credits() + " cr) — Grade " + e.grade() + " [" + e.semester() + "]"
                        : "Course #" + e.courseId() + " — Grade " + e.grade();
                profileCoursesPane.getChildren().add(UiTheme.badge(chipText, "badge-indigo"));
                int ep = findRowPage('E', e.id());
                int cp = findRowPage('C', e.courseId());
                if (ep >= 0 && !pagesToLoad.contains(ep)) pagesToLoad.add(ep);
                if (cp >= 0 && !pagesToLoad.contains(cp)) pagesToLoad.add(cp);
            }
            if (enrollments.isEmpty()) {
                profileCoursesPane.getChildren().add(UiTheme.badge("No enrollments yet", "badge-muted"));
            }

            int hits = 0, misses = 0;
            for (int pageId : pagesToLoad) {
                boolean wasCached = db.isPageCached(pageId);
                db.requestPage(pageId);
                if (wasCached) {
                    hits++;
                    lookupPagePills.getChildren().add(UiTheme.dotBadge("Page " + pageId + " • BUFFER HIT", "badge-emerald", "#10b981"));
                } else {
                    misses++;
                    lookupPagePills.getChildren().add(UiTheme.dotBadge("Page " + pageId + " • DISK MISS (CACHED)", "badge-amber", "#f59e0b"));
                }
            }
            db.recordWalRead("LOOKUP Student(id=" + sid + ", pages=" + pagesToLoad + ")");

            avatarLbl.setText(initials(student.name()));
            profileNameLbl.setText(student.name() + "   (#" + student.id() + ")");
            profileMetaLbl.setText(student.email() + "   •   " + enrollments.size()
                    + (enrollments.size() == 1 ? " enrollment" : " enrollments")
                    + "   •   Buffer: " + hits + " HIT / " + misses + " MISS (" + db.pageReplacementPolicy() + ")");

            eventLog.read("LOOKUP Student #" + sid + " (" + student.name() + ") -> Pages " + pagesToLoad + " [Hits=" + hits + ", Misses=" + misses + "]");
            onStatus.accept("Loaded Student #" + sid + " (" + student.name() + ") — " + hits + " cache HIT, " + misses + " disk MISS.");
            onDataChanged.run();
        } catch (NumberFormatException ex) {
            onStatus.accept("Enter a valid numeric Student ID.");
            eventLog.warn("Enter a valid numeric Student ID.");
        } catch (Exception ex) {
            onStatus.accept("Lookup error: " + ex.getMessage());
            eventLog.error("Lookup error: " + ex.getMessage());
        }
    }

    private static String initials(String name) {
        if (name == null || name.isBlank()) return "?";
        String[] parts = name.trim().split("\\s+");
        if (parts.length == 1) return parts[0].substring(0, Math.min(2, parts[0].length())).toUpperCase(Locale.ROOT);
        return (parts[0].substring(0, 1) + parts[parts.length - 1].substring(0, 1)).toUpperCase(Locale.ROOT);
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
            String msg = "WAL #" + res.sequence() + " | Inserted Student ID=" + createdId[0] + " (" + name + ") in " + res.elapsedMillis() + " ms";
            eventLog.commit(msg);
            onStatus.accept("Committed: " + msg);
            studentNameField.clear();
            studentEmailField.clear();
            onDataChanged.run();
        } catch (Exception ex) {
            eventLog.error("Insert Student: " + ex.getMessage());
            onStatus.accept("Rejected Insert Student: " + ex.getMessage());
        }
    }

    private void updateSelectedStudent() {
        Student sel = studentTable.getSelectionModel().getSelectedItem();
        if (sel == null) { eventLog.warn("Select a Student row first to update."); return; }
        String name = studentNameField.getText().trim();
        String email = studentEmailField.getText().trim();
        try {
            TransactionResult res = db.transact("Update Student", List.of("student:" + sel.id()),
                    "UPDATE Student(id=" + sel.id() + ", name='" + name + "', email='" + email + "')",
                    state -> state.students().put(sel.id(), new Student(sel.id(), name, email)));
            eventLog.commit("WAL #" + res.sequence() + " | Updated Student ID=" + sel.id() + " in " + res.elapsedMillis() + " ms");
            onStatus.accept("Updated Student #" + sel.id() + " (WAL #" + res.sequence() + ").");
            onDataChanged.run();
        } catch (Exception ex) {
            eventLog.error("Update Student: " + ex.getMessage());
            onStatus.accept("Rejected Update Student: " + ex.getMessage());
        }
    }

    private void deleteSelectedStudent() {
        Student sel = studentTable.getSelectionModel().getSelectedItem();
        if (sel == null) { eventLog.warn("Select a Student row first to delete."); return; }
        try {
            TransactionResult res = db.transact("Delete Student", List.of("student:" + sel.id()),
                    "DELETE Student(id=" + sel.id() + ")", state -> state.students().remove(sel.id()));
            eventLog.commit("WAL #" + res.sequence() + " | Deleted Student ID=" + sel.id());
            onStatus.accept("Deleted Student #" + sel.id() + " (WAL #" + res.sequence() + ").");
            onDataChanged.run();
        } catch (Exception ex) {
            eventLog.error("BLOCKED Delete Student #" + sel.id() + " (Referential Integrity): " + ex.getMessage());
            onStatus.accept("Blocked Delete Student #" + sel.id() + ": " + ex.getMessage());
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
            eventLog.commit("WAL #" + res.sequence() + " | Inserted Course ID=" + createdId[0] + " (" + code + ") in " + res.elapsedMillis() + " ms");
            onStatus.accept("Inserted Course " + code + " (ID=" + createdId[0] + ").");
            courseCodeField.clear();
            courseTitleField.clear();
            onDataChanged.run();
        } catch (Exception ex) {
            eventLog.error("Insert Course: " + ex.getMessage());
            onStatus.accept("Rejected Insert Course: " + ex.getMessage());
        }
    }

    private void updateSelectedCourse() {
        Course sel = courseTable.getSelectionModel().getSelectedItem();
        if (sel == null) { eventLog.warn("Select a Course row first to update."); return; }
        try {
            String code = courseCodeField.getText().trim();
            String title = courseTitleField.getText().trim();
            int credits = Integer.parseInt(courseCreditsField.getText().trim());
            TransactionResult res = db.transact("Update Course", List.of("course:" + sel.id()),
                    "UPDATE Course(id=" + sel.id() + ", code='" + code + "', credits=" + credits + ")",
                    state -> state.courses().put(sel.id(), new Course(sel.id(), code, title, credits)));
            eventLog.commit("WAL #" + res.sequence() + " | Updated Course ID=" + sel.id());
            onStatus.accept("Updated Course #" + sel.id() + " (WAL #" + res.sequence() + ").");
            onDataChanged.run();
        } catch (Exception ex) {
            eventLog.error("Update Course: " + ex.getMessage());
            onStatus.accept("Rejected Update Course: " + ex.getMessage());
        }
    }

    private void deleteSelectedCourse() {
        Course sel = courseTable.getSelectionModel().getSelectedItem();
        if (sel == null) { eventLog.warn("Select a Course row first to delete."); return; }
        try {
            TransactionResult res = db.transact("Delete Course", List.of("course:" + sel.id()),
                    "DELETE Course(id=" + sel.id() + ")", state -> state.courses().remove(sel.id()));
            eventLog.commit("WAL #" + res.sequence() + " | Deleted Course ID=" + sel.id());
            onStatus.accept("Deleted Course #" + sel.id() + " (WAL #" + res.sequence() + ").");
            onDataChanged.run();
        } catch (Exception ex) {
            eventLog.error("BLOCKED Delete Course #" + sel.id() + " (Referential Integrity): " + ex.getMessage());
            onStatus.accept("Blocked Delete Course #" + sel.id() + ": " + ex.getMessage());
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
            eventLog.commit("WAL #" + res.sequence() + " | Enrolled EID=" + createdId[0] + " (S" + sid + " -> C" + cid + ", " + grade + ")");
            onStatus.accept("Enrolled Student #" + sid + " in Course #" + cid + " (Grade " + grade + ").");
            onDataChanged.run();
        } catch (Exception ex) {
            eventLog.error("Insert Enrollment: " + ex.getMessage());
            onStatus.accept("Rejected Enrollment: " + ex.getMessage());
        }
    }

    private void updateSelectedEnrollment() {
        Enrollment sel = enrollmentTable.getSelectionModel().getSelectedItem();
        if (sel == null) { eventLog.warn("Select an Enrollment row first to update its grade."); return; }
        String sem = enrollSemesterField.getText().trim();
        String grade = enrollGradeBox.getValue();
        try {
            TransactionResult res = db.transact("Update Enrollment", List.of("enrollment:" + sel.id()),
                    "UPDATE Enrollment(id=" + sel.id() + ", sem='" + sem + "', grade='" + grade + "')",
                    state -> state.enrollments().put(sel.id(), new Enrollment(sel.id(), sel.studentId(), sel.courseId(), sem, grade)));
            eventLog.commit("WAL #" + res.sequence() + " | Updated Enrollment ID=" + sel.id() + " -> Grade " + grade);
            onStatus.accept("Updated Enrollment #" + sel.id() + " to Grade " + grade + ".");
            onDataChanged.run();
        } catch (Exception ex) {
            eventLog.error("Update Enrollment: " + ex.getMessage());
            onStatus.accept("Rejected Update Enrollment: " + ex.getMessage());
        }
    }

    private void deleteSelectedEnrollment() {
        Enrollment sel = enrollmentTable.getSelectionModel().getSelectedItem();
        if (sel == null) { eventLog.warn("Select an Enrollment row first to delete."); return; }
        try {
            TransactionResult res = db.transact("Delete Enrollment", List.of("enrollment:" + sel.id()),
                    "DELETE Enrollment(id=" + sel.id() + ")", state -> state.enrollments().remove(sel.id()));
            eventLog.commit("WAL #" + res.sequence() + " | Deleted Enrollment ID=" + sel.id());
            onStatus.accept("Deleted Enrollment #" + sel.id() + ".");
            onDataChanged.run();
        } catch (Exception ex) {
            eventLog.error("Delete Enrollment: " + ex.getMessage());
            onStatus.accept("Error deleting Enrollment: " + ex.getMessage());
        }
    }

    private static String safeLower(String s) {
        return s == null ? "" : s.trim().toLowerCase(Locale.ROOT);
    }
}
