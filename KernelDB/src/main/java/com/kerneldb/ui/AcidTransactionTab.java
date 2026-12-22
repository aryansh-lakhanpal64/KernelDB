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
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Tab 4: ACID Transaction Lab — Visual 5-stage stepper pipeline, aligned 3-column staging workbench,
 * quick error-injection presets, one-click guided proofs, and color-coded execution trace.
 */
public final class AcidTransactionTab {
    public record StagedOp(int step, String action, String table, String summary, String lockKey) { }

    private final KernelDatabase db;
    private final Runnable onDataChanged;
    private final Consumer<String> onStatus;

    private final Label txStateBadge = UiTheme.dotBadge("NO ACTIVE TX", "badge-muted", "#64748b");
    private final Label[] stepCircles = new Label[5];
    private final Label[] stepNames = new Label[5];
    private final Region[] stepLines = new Region[4];

    private final Label kpiCommittedStu = new Label("0");
    private final Label kpiCommittedCrs = new Label("0");
    private final Label kpiCommittedEnr = new Label("0");
    private final Label kpiStagedOps = new Label("0");

    // Manual Student controls
    private final TextField stageStuId = new TextField();
    private final TextField stageStuName = new TextField("Riya Rawat");
    private final TextField stageStuEmail = new TextField("riya.tx@demo.kdb");

    // Manual Course controls
    private final TextField stageCrsId = new TextField();
    private final TextField stageCrsCode = new TextField("CS499");
    private final TextField stageCrsTitle = new TextField("Transaction Systems Lab");
    private final TextField stageCrsCredits = new TextField("4");

    // Manual Enrollment controls
    private final TextField stageEnrId = new TextField();
    private final TextField stageEnrSid = new TextField();
    private final TextField stageEnrCid = new TextField();
    private final TextField stageEnrSem = new TextField("2026-Semester-2");
    private final ComboBox<String> stageEnrGrade = new ComboBox<>();

    private final ObservableList<StagedOp> stagedOps = FXCollections.observableArrayList();
    private final TableView<StagedOp> stagedTable = new TableView<>(stagedOps);
    private final UiTheme.EventLogPane acidLog = new UiTheme.EventLogPane(165);

    private Button beginBtn;
    private Button validateBtn;
    private Button commitBtn;
    private Button rollbackBtn;
    private final List<Button> stageButtons = new ArrayList<>();

    private boolean txActive = false;
    private DatabaseState workingCopy = null;
    private final List<Consumer<DatabaseState>> stagedMutations = new ArrayList<>();
    private final List<String> stagedLockKeys = new ArrayList<>();
    private final ScrollPane rootScroll;

    public AcidTransactionTab(KernelDatabase db, Runnable onDataChanged, Consumer<String> onStatus) {
        this.db = db;
        this.onDataChanged = onDataChanged;
        this.onStatus = onStatus;
        this.rootScroll = buildView();
        syncButtonStates();
        updateLiveProofCounters();
        setPipelineStage(0, "NO ACTIVE TX", "badge-muted");
    }

    public ScrollPane view() {
        return rootScroll;
    }

    private ScrollPane buildView() {
        // 1. Live Committed vs Staged KPI Row
        HBox kpiRow = new HBox(10,
                UiTheme.kpiTile("Committed Students", kpiCommittedStu, "#60a5fa", "Live in Tab 1"),
                UiTheme.kpiTile("Committed Courses", kpiCommittedCrs, "#34d399", "Live in Tab 1"),
                UiTheme.kpiTile("Committed Enrolls", kpiCommittedEnr, "#fbbf24", "Live in Tab 1"),
                UiTheme.kpiTile("Staged (Isolated)", kpiStagedOps, "#a78bfa", "Not visible yet")
        );

        // 2. Visual 5-Stage Pipeline Stepper + Lifecycle Controls
        String[] titles = {"BEGIN", "STAGE OPS", "VALIDATE", "WAL FORCE", "COMMIT / ROLLBACK"};
        HBox stepper = new HBox(8);
        stepper.setAlignment(Pos.CENTER_LEFT);
        stepper.setStyle("-fx-background-color: #091120; -fx-border-color: #1c2c47; -fx-border-radius: 9; -fx-background-radius: 9; -fx-padding: 10 14 10 14;");
        for (int i = 0; i < 5; i++) {
            Label circle = new Label(String.valueOf(i + 1));
            circle.getStyleClass().add("kdb-step-circle");
            Label name = new Label(titles[i]);
            name.setStyle("-fx-font-size: 10.6px; -fx-font-weight: bold; -fx-text-fill: #849ab8;");
            HBox node = new HBox(7, circle, name);
            node.setAlignment(Pos.CENTER_LEFT);
            stepCircles[i] = circle;
            stepNames[i] = name;
            stepper.getChildren().add(node);
            if (i < 4) {
                Region line = new Region();
                line.getStyleClass().add("kdb-step-line");
                HBox.setHgrow(line, Priority.ALWAYS);
                line.setMinWidth(18);
                stepLines[i] = line;
                stepper.getChildren().add(line);
            }
        }

        beginBtn = UiTheme.iconButton("1. BEGIN Transaction", UiTheme.ICON_PLAY, "#ffffff", "btn-primary", this::beginManualTx);
        validateBtn = UiTheme.button("2. VALIDATE Constraints", "btn-cyan", this::validateManualTx);
        commitBtn = UiTheme.iconButton("3. COMMIT (Auto-Rollback)", UiTheme.ICON_SHIELD, "#ffffff", "btn-emerald", this::commitManualTx);
        rollbackBtn = UiTheme.button("Manual ROLLBACK", "btn-rose", this::rollbackManualTx);

        VBox headerCard = UiTheme.cardWithHeaderRight(
                "Interactive ACID Transaction Workbench",
                "Open a private snapshot with BEGIN, stage multi-table writes (including invalid FKs or duplicates), then COMMIT to observe atomic all-or-nothing durability.",
                txStateBadge,
                stepper,
                UiTheme.wrapRow(beginBtn, validateBtn, commitBtn, rollbackBtn)
        );

        // 3. Aligned 3-Column Manual Staging Cards
        stageStuId.setPrefWidth(72);
        stageStuId.setPromptText("ID");
        stageStuName.setPromptText("Student Name");
        stageStuEmail.setPromptText("Unique Email");
        Button sIns = regStageBtn(UiTheme.button("+ Insert", "btn-primary btn-small", this::stageInsertStudent));
        Button sUpd = regStageBtn(UiTheme.button("Update", "btn-amber btn-small", this::stageUpdateStudent));
        Button sDel = regStageBtn(UiTheme.button("Delete", "btn-rose btn-small", this::stageDeleteStudent));
        Button sDupPreset = regStageBtn(UiTheme.button("Dup Email", "btn-small", () -> stageStuEmail.setText("aarav@demo.kdb")));

        VBox stuStageCard = UiTheme.accentSubCard("kdb-sub-card-indigo",
                UiTheme.eyebrow("Stage Student Operation"),
                UiTheme.toolbarRow(UiTheme.fieldLabel("ID:"), stageStuId, UiTheme.spacer(), sDupPreset),
                UiTheme.fieldLabel("Full Name"), stageStuName,
                UiTheme.fieldLabel("Email (UNIQUE)"), stageStuEmail,
                UiTheme.vSpacer(),
                UiTheme.wrapRow(sIns, sUpd, sDel)
        );
        HBox.setHgrow(stuStageCard, Priority.ALWAYS);
        stuStageCard.setPrefWidth(300);

        stageCrsId.setPrefWidth(68);
        stageCrsId.setPromptText("ID");
        stageCrsCode.setPrefWidth(82);
        stageCrsCode.setPromptText("Code");
        stageCrsTitle.setPromptText("Course Title");
        stageCrsCredits.setPrefWidth(56);
        Button cIns = regStageBtn(UiTheme.button("+ Insert", "btn-emerald btn-small", this::stageInsertCourse));
        Button cUpd = regStageBtn(UiTheme.button("Update", "btn-amber btn-small", this::stageUpdateCourse));
        Button cDel = regStageBtn(UiTheme.button("Delete", "btn-rose btn-small", this::stageDeleteCourse));
        Button cBadCrPreset = regStageBtn(UiTheme.button("Credits=99", "btn-small", () -> stageCrsCredits.setText("99")));

        VBox crsStageCard = UiTheme.accentSubCard("kdb-sub-card-emerald",
                UiTheme.eyebrow("Stage Course Operation"),
                UiTheme.toolbarRow(UiTheme.fieldLabel("ID:"), stageCrsId, UiTheme.spacer(), cBadCrPreset),
                UiTheme.fieldLabel("Code & Credits"),
                UiTheme.toolbarRow(stageCrsCode, UiTheme.fieldLabel("Cr:"), stageCrsCredits),
                UiTheme.fieldLabel("Course Title"), stageCrsTitle,
                UiTheme.vSpacer(),
                UiTheme.wrapRow(cIns, cUpd, cDel)
        );
        HBox.setHgrow(stageCrsCode, Priority.ALWAYS);
        HBox.setHgrow(crsStageCard, Priority.ALWAYS);
        crsStageCard.setPrefWidth(300);

        stageEnrId.setPrefWidth(64);
        stageEnrId.setPromptText("EID");
        stageEnrSid.setPromptText("SID");
        stageEnrCid.setPromptText("CID");
        stageEnrSem.setPromptText("Semester");
        stageEnrGrade.getItems().addAll("A+", "A", "B+", "B", "C", "D", "F", "P", "I");
        stageEnrGrade.setValue("A+");
        Button eIns = regStageBtn(UiTheme.button("+ Insert", "btn-purple btn-small", this::stageInsertEnrollment));
        Button eUpd = regStageBtn(UiTheme.button("Grade", "btn-amber btn-small", this::stageUpdateEnrollment));
        Button eDel = regStageBtn(UiTheme.button("Delete", "btn-rose btn-small", this::stageDeleteEnrollment));
        Button eBadFkPreset = regStageBtn(UiTheme.button("Bad SID=999999", "btn-rose btn-small", () -> {
            stageEnrSid.setText("999999");
            stageEnrCid.setText("999999");
        }));

        VBox enrStageCard = UiTheme.accentSubCard("kdb-sub-card-violet",
                UiTheme.eyebrow("Stage Enrollment Operation"),
                UiTheme.toolbarRow(UiTheme.fieldLabel("EID:"), stageEnrId, UiTheme.spacer(), eBadFkPreset),
                UiTheme.fieldLabel("Student ID & Course ID"),
                UiTheme.toolbarRow(stageEnrSid, stageEnrCid),
                UiTheme.fieldLabel("Semester & Grade"),
                UiTheme.toolbarRow(stageEnrSem, stageEnrGrade),
                UiTheme.vSpacer(),
                UiTheme.wrapRow(eIns, eUpd, eDel)
        );
        HBox.setHgrow(stageEnrSid, Priority.ALWAYS);
        HBox.setHgrow(stageEnrCid, Priority.ALWAYS);
        HBox.setHgrow(stageEnrSem, Priority.ALWAYS);
        HBox.setHgrow(enrStageCard, Priority.ALWAYS);
        enrStageCard.setPrefWidth(300);

        VBox stageCard = UiTheme.card(
                "Manual Staging Workspace (Isolated Snapshot)",
                "Tip: Stage a valid Student + Course, click 'Bad SID=999999' -> '+ Insert' Enrollment -> 'COMMIT' to watch all 3 staged writes roll back together.",
                new HBox(10, stuStageCard, crsStageCard, enrStageCard)
        );

        // 4. One-Click Guided Scenarios
        VBox quickScenarios = UiTheme.card(
                "One-Click Guided ACID Demos",
                "Run complete end-to-end proofs instantly against the live database engine.",
                UiTheme.wrapRow(
                        UiTheme.button("Atomic 3-Table Commit", "btn-emerald btn-small", this::runGuidedAtomicCommit),
                        UiTheme.button("FK Violation (SID=999999) -> Auto-Rollback", "btn-rose btn-small", this::runGuidedFkRollback),
                        UiTheme.button("Invalid Credits (99) -> Consistency Block", "btn-amber btn-small", this::runGuidedDomainRollback),
                        UiTheme.button("Delete Enrolled Student #1 -> FK Block", "btn-purple btn-small", this::runGuidedDeleteFkBlock)
                )
        );

        // 5. Staged Operations Table with Pill Badges + Event Trace
        UiTheme.configureTable(stagedTable, "No uncommitted operations staged. Click '1. BEGIN Transaction' to start.", 175);
        TableColumn<StagedOp, String> actCol = UiTheme.col("Action", StagedOp::action, 88);
        actCol.setCellFactory(UiTheme.pillCellFactory(a -> switch (a) {
            case "INSERT" -> "badge-emerald";
            case "UPDATE" -> "badge-amber";
            case "DELETE" -> "badge-rose";
            default -> "badge-muted";
        }));
        TableColumn<StagedOp, String> relCol = UiTheme.col("Relation", StagedOp::table, 102);
        relCol.setCellFactory(UiTheme.pillCellFactory(t -> switch (t) {
            case "STUDENT" -> "badge-indigo";
            case "COURSE" -> "badge-emerald";
            case "ENROLLMENT" -> "badge-violet";
            default -> "badge-muted";
        }));
        stagedTable.getColumns().addAll(
                UiTheme.col("#", op -> String.valueOf(op.step()), 44),
                actCol,
                relCol,
                UiTheme.col("Staged Operation", StagedOp::summary, 360),
                UiTheme.col("2PL Lock Key", StagedOp::lockKey, 175)
        );

        VBox traceCard = UiTheme.card("Private Staged Queue (Uncommitted) & ACID Trace", null, stagedTable, acidLog);

        VBox content = UiTheme.tabRoot(kpiRow, headerCard, stageCard, quickScenarios, traceCard);
        ScrollPane scroll = new ScrollPane(content);
        scroll.setFitToWidth(true);
        return scroll;
    }

    private Button regStageBtn(Button b) {
        stageButtons.add(b);
        return b;
    }

    public void refresh() {
        updateLiveProofCounters();
    }

    private void updateLiveProofCounters() {
        kpiCommittedStu.setText(String.valueOf(db.students().size()));
        kpiCommittedCrs.setText(String.valueOf(db.courses().size()));
        kpiCommittedEnr.setText(String.valueOf(db.enrollments().size()));
        kpiStagedOps.setText(String.valueOf(stagedOps.size()));
    }

    private void beginManualTx() {
        workingCopy = db.readSnapshot();
        stagedMutations.clear();
        stagedLockKeys.clear();
        stagedOps.clear();
        txActive = true;
        int nextSid = workingCopy.nextStudentId();
        int nextCid = workingCopy.nextCourseId();
        int nextEid = workingCopy.nextEnrollmentId();
        stageStuId.setText(String.valueOf(nextSid));
        stageStuEmail.setText("tx.student." + nextSid + "@demo.kdb");
        stageCrsId.setText(String.valueOf(nextCid));
        stageCrsCode.setText("TX" + nextCid);
        stageCrsCredits.setText("4");
        stageEnrId.setText(String.valueOf(nextEid));
        stageEnrSid.setText(String.valueOf(nextSid));
        stageEnrCid.setText(String.valueOf(nextCid));
        setPipelineStage(1, "ACTIVE — PRIVATE SNAPSHOT", "badge-indigo");
        acidLog.info("BEGIN TRANSACTION: private snapshot opened (next SID=" + nextSid + ", CID=" + nextCid + ", EID=" + nextEid + ").");
        onStatus.accept("ACID transaction started — staging isolated from committed tables.");
        syncButtonStates();
        updateLiveProofCounters();
    }

    private void stageInsertStudent() {
        if (!txActive) return;
        String name = stageStuName.getText().trim();
        String email = stageStuEmail.getText().trim();
        int assignedId = workingCopy.nextStudentId();
        Student s = new Student(assignedId, name, email);
        workingCopy.students().put(assignedId, s);
        stagedMutations.add(st -> st.students().put(assignedId, s));
        String lockKey = "student-email:" + email;
        stagedLockKeys.add(lockKey);
        stagedOps.add(new StagedOp(stagedOps.size() + 1, "INSERT", "STUDENT",
                "Student(id=" + assignedId + ", name='" + name + "', email='" + email + "')", lockKey));
        stageStuId.setText(String.valueOf(assignedId));
        stageEnrSid.setText(String.valueOf(assignedId));
        markStaged("INSERT Student #" + assignedId + " (" + name + ")");
    }

    private void stageUpdateStudent() {
        if (!txActive) return;
        try {
            int id = Integer.parseInt(stageStuId.getText().trim());
            String name = stageStuName.getText().trim();
            String email = stageStuEmail.getText().trim();
            Student s = new Student(id, name, email);
            workingCopy.students().put(id, s);
            stagedMutations.add(st -> st.students().put(id, s));
            String lockKey = "student:" + id;
            stagedLockKeys.add(lockKey);
            stagedOps.add(new StagedOp(stagedOps.size() + 1, "UPDATE", "STUDENT",
                    "Student(id=" + id + ", name='" + name + "', email='" + email + "')", lockKey));
            markStaged("UPDATE Student #" + id);
        } catch (NumberFormatException ex) {
            acidLog.warn("Enter a numeric Student ID to update.");
        }
    }

    private void stageDeleteStudent() {
        if (!txActive) return;
        try {
            int id = Integer.parseInt(stageStuId.getText().trim());
            workingCopy.students().remove(id);
            stagedMutations.add(st -> st.students().remove(id));
            String lockKey = "student:" + id;
            stagedLockKeys.add(lockKey);
            stagedOps.add(new StagedOp(stagedOps.size() + 1, "DELETE", "STUDENT",
                    "DELETE Student(id=" + id + ")", lockKey));
            markStaged("DELETE Student #" + id);
        } catch (NumberFormatException ex) {
            acidLog.warn("Enter a numeric Student ID to delete.");
        }
    }

    private void stageInsertCourse() {
        if (!txActive) return;
        String code = stageCrsCode.getText().trim();
        String title = stageCrsTitle.getText().trim();
        int credits;
        try { credits = Integer.parseInt(stageCrsCredits.getText().trim()); }
        catch (NumberFormatException ex) { acidLog.warn("Credits must be an integer."); return; }
        int assignedId = workingCopy.nextCourseId();
        Course c = new Course(assignedId, code, title, credits);
        workingCopy.courses().put(assignedId, c);
        stagedMutations.add(st -> st.courses().put(assignedId, c));
        String lockKey = "course-code:" + code;
        stagedLockKeys.add(lockKey);
        stagedOps.add(new StagedOp(stagedOps.size() + 1, "INSERT", "COURSE",
                "Course(id=" + assignedId + ", code='" + code + "', credits=" + credits + ")", lockKey));
        stageCrsId.setText(String.valueOf(assignedId));
        stageEnrCid.setText(String.valueOf(assignedId));
        markStaged("INSERT Course #" + assignedId + " (" + code + ", credits=" + credits + ")");
    }

    private void stageUpdateCourse() {
        if (!txActive) return;
        try {
            int id = Integer.parseInt(stageCrsId.getText().trim());
            String code = stageCrsCode.getText().trim();
            String title = stageCrsTitle.getText().trim();
            int credits = Integer.parseInt(stageCrsCredits.getText().trim());
            Course c = new Course(id, code, title, credits);
            workingCopy.courses().put(id, c);
            stagedMutations.add(st -> st.courses().put(id, c));
            String lockKey = "course:" + id;
            stagedLockKeys.add(lockKey);
            stagedOps.add(new StagedOp(stagedOps.size() + 1, "UPDATE", "COURSE",
                    "Course(id=" + id + ", code='" + code + "', credits=" + credits + ")", lockKey));
            markStaged("UPDATE Course #" + id);
        } catch (NumberFormatException ex) {
            acidLog.warn("Enter valid numeric Course ID and Credits.");
        }
    }

    private void stageDeleteCourse() {
        if (!txActive) return;
        try {
            int id = Integer.parseInt(stageCrsId.getText().trim());
            workingCopy.courses().remove(id);
            stagedMutations.add(st -> st.courses().remove(id));
            String lockKey = "course:" + id;
            stagedLockKeys.add(lockKey);
            stagedOps.add(new StagedOp(stagedOps.size() + 1, "DELETE", "COURSE",
                    "DELETE Course(id=" + id + ")", lockKey));
            markStaged("DELETE Course #" + id);
        } catch (NumberFormatException ex) {
            acidLog.warn("Enter a numeric Course ID to delete.");
        }
    }

    private void stageInsertEnrollment() {
        if (!txActive) return;
        try {
            int sid = Integer.parseInt(stageEnrSid.getText().trim());
            int cid = Integer.parseInt(stageEnrCid.getText().trim());
            String sem = stageEnrSem.getText().trim();
            String grade = stageEnrGrade.getValue();
            int assignedId = workingCopy.nextEnrollmentId();
            Enrollment e = new Enrollment(assignedId, sid, cid, sem, grade);
            workingCopy.enrollments().put(assignedId, e);
            stagedMutations.add(st -> st.enrollments().put(assignedId, e));
            String lockKey = "enrollment:" + sid + ":" + cid;
            stagedLockKeys.add(lockKey);
            stagedOps.add(new StagedOp(stagedOps.size() + 1, "INSERT", "ENROLLMENT",
                    "Enrollment(id=" + assignedId + ", sid=" + sid + ", cid=" + cid + ", grade=" + grade + ")", lockKey));
            stageEnrId.setText(String.valueOf(assignedId));
            markStaged("INSERT Enrollment #" + assignedId + " (SID=" + sid + ", CID=" + cid + ")");
        } catch (NumberFormatException ex) {
            acidLog.warn("Student ID and Course ID must be integers.");
        }
    }

    private void stageUpdateEnrollment() {
        if (!txActive) return;
        try {
            int eid = Integer.parseInt(stageEnrId.getText().trim());
            int sid = Integer.parseInt(stageEnrSid.getText().trim());
            int cid = Integer.parseInt(stageEnrCid.getText().trim());
            String sem = stageEnrSem.getText().trim();
            String grade = stageEnrGrade.getValue();
            Enrollment e = new Enrollment(eid, sid, cid, sem, grade);
            workingCopy.enrollments().put(eid, e);
            stagedMutations.add(st -> st.enrollments().put(eid, e));
            String lockKey = "enrollment:" + eid;
            stagedLockKeys.add(lockKey);
            stagedOps.add(new StagedOp(stagedOps.size() + 1, "UPDATE", "ENROLLMENT",
                    "Enrollment(id=" + eid + ", sid=" + sid + ", cid=" + cid + ", grade=" + grade + ")", lockKey));
            markStaged("UPDATE Enrollment #" + eid + " -> Grade " + grade);
        } catch (NumberFormatException ex) {
            acidLog.warn("Enter numeric EID, SID, and CID.");
        }
    }

    private void stageDeleteEnrollment() {
        if (!txActive) return;
        try {
            int eid = Integer.parseInt(stageEnrId.getText().trim());
            workingCopy.enrollments().remove(eid);
            stagedMutations.add(st -> st.enrollments().remove(eid));
            String lockKey = "enrollment:" + eid;
            stagedLockKeys.add(lockKey);
            stagedOps.add(new StagedOp(stagedOps.size() + 1, "DELETE", "ENROLLMENT",
                    "DELETE Enrollment(id=" + eid + ")", lockKey));
            markStaged("DELETE Enrollment #" + eid);
        } catch (NumberFormatException ex) {
            acidLog.warn("Enter a numeric Enrollment ID to delete.");
        }
    }

    private void markStaged(String desc) {
        setPipelineStage(2, "STAGED (" + stagedOps.size() + " OPS)", "badge-amber");
        acidLog.stage(desc + " — isolated in private snapshot (committed DB untouched).");
        updateLiveProofCounters();
    }

    private void validateManualTx() {
        if (!txActive || workingCopy == null) return;
        try {
            workingCopy.validate();
            setPipelineStage(3, "VALIDATION PASSED", "badge-emerald");
            acidLog.pass("All PK, UNIQUE, FK, and domain checks passed for " + stagedOps.size() + " staged ops.");
        } catch (Exception ex) {
            setPipelineStage(3, "WILL AUTO-ROLLBACK", "badge-rose");
            acidLog.error("Validation failed: " + ex.getMessage() + " -> COMMIT will atomically roll back everything.");
        }
    }

    private void commitManualTx() {
        if (!txActive) return;
        if (stagedMutations.isEmpty()) {
            acidLog.warn("Stage at least one operation first, or click Manual ROLLBACK.");
            return;
        }
        int beforeStu = db.students().size();
        int beforeCrs = db.courses().size();
        int beforeEnr = db.enrollments().size();
        List<Consumer<DatabaseState>> toRun = List.copyOf(stagedMutations);
        List<String> keys = List.copyOf(stagedLockKeys);
        String walOp = "MANUAL ACID TX (" + toRun.size() + " staged ops)";
        try {
            TransactionResult res = db.transact("Manual ACID Transaction", keys, walOp, state -> {
                for (Consumer<DatabaseState> mut : toRun) mut.accept(state);
            });
            setPipelineStage(5, "COMMITTED (WAL #" + res.sequence() + ")", "badge-emerald");
            acidLog.commit("WAL #" + res.sequence() + " forced in " + res.elapsedMillis()
                    + " ms | Students " + beforeStu + "->" + db.students().size()
                    + ", Courses " + beforeCrs + "->" + db.courses().size()
                    + ", Enrollments " + beforeEnr + "->" + db.enrollments().size() + ".");
            onStatus.accept("ACID transaction committed atomically (WAL #" + res.sequence() + ").");
            finishManualTx();
            onDataChanged.run();
        } catch (Exception ex) {
            setPipelineStage(5, "AUTO-ROLLED BACK", "badge-rose");
            acidLog.error("ATOMIC AUTO-ROLLBACK: " + ex.getMessage()
                    + " | All " + toRun.size() + " ops discarded. Counts unchanged.");
            onStatus.accept("Rollback verified: all " + toRun.size() + " staged ops discarded.");
            finishManualTx();
            onDataChanged.run();
        }
    }

    private void rollbackManualTx() {
        if (!txActive) return;
        int discarded = stagedOps.size();
        setPipelineStage(5, "ROLLED BACK BY USER", "badge-rose");
        acidLog.warn("MANUAL ROLLBACK: Discarded " + discarded + " uncommitted ops. Database untouched.");
        onStatus.accept("Manual rollback discarded " + discarded + " uncommitted ops.");
        finishManualTx();
    }

    private void finishManualTx() {
        txActive = false;
        workingCopy = null;
        stagedMutations.clear();
        stagedLockKeys.clear();
        stagedOps.clear();
        syncButtonStates();
        updateLiveProofCounters();
    }

    private void runGuidedAtomicCommit() {
        long tag = System.currentTimeMillis() % 10000;
        String email = "acid.commit." + tag + "@demo.kdb";
        String code = "AC" + tag;
        try {
            TransactionResult res = db.transact("Guided Atomic 3-Table Commit",
                    List.of("student-email:" + email, "course-code:" + code),
                    "GUIDED ACID COMMIT: Student + Course + Enrollment (" + code + ")", state -> {
                        int sid = state.nextStudentId();
                        int cid = state.nextCourseId();
                        int eid = state.nextEnrollmentId();
                        state.students().put(sid, new Student(sid, "ACID Student " + tag, email));
                        state.courses().put(cid, new Course(cid, code, "ACID Demo Course " + tag, 4));
                        state.enrollments().put(eid, new Enrollment(eid, sid, cid, "2026-ACID", "A+"));
                    });
            setPipelineStage(5, "COMMITTED (WAL #" + res.sequence() + ")", "badge-emerald");
            acidLog.commit("Guided 3-table commit: Student + Course (" + code + ") + Enrollment in WAL #"
                    + res.sequence() + " (" + res.elapsedMillis() + " ms).");
            onStatus.accept("Guided atomic 3-table commit succeeded (WAL #" + res.sequence() + ").");
            onDataChanged.run();
        } catch (Exception ex) {
            acidLog.error("Guided commit error: " + ex.getMessage());
        }
    }

    private void runGuidedFkRollback() {
        long tag = System.currentTimeMillis() % 10000;
        String email = "acid.rollback." + tag + "@demo.kdb";
        try {
            db.transact("Guided FK Rollback", List.of("student-email:" + email), state -> {
                int sid = state.nextStudentId();
                state.students().put(sid, new Student(sid, "Must Not Persist " + tag, email));
                int eid = state.nextEnrollmentId();
                state.enrollments().put(eid, new Enrollment(eid, 999999, 999999, "2026-BAD", "A"));
            });
        } catch (Exception ex) {
            boolean leaked = db.students().stream().anyMatch(s -> s.email().equals(email));
            setPipelineStage(5, "AUTO-ROLLBACK VERIFIED", "badge-rose");
            acidLog.pass("Guided FK rollback: valid Student + bad Enrollment(SID=999999) rejected -> "
                    + ex.getMessage() + " | Leaked=" + leaked + ".");
            onStatus.accept("Atomicity verified: rollback leaked " + leaked + " rows.");
            onDataChanged.run();
        }
    }

    private void runGuidedDomainRollback() {
        long tag = System.currentTimeMillis() % 10000;
        try {
            db.transact("Guided Domain Check", List.of("course-code:BAD" + tag), state -> {
                int cid = state.nextCourseId();
                state.courses().put(cid, new Course(cid, "BAD" + tag, "Invalid 99-Credit Course", 99));
            });
        } catch (Exception ex) {
            setPipelineStage(5, "CONSISTENCY ENFORCED", "badge-amber");
            acidLog.pass("Guided domain check: Course with credits=99 rejected -> " + ex.getMessage());
            onStatus.accept("Consistency verified: invalid credit domain rejected.");
            onDataChanged.run();
        }
    }

    private void runGuidedDeleteFkBlock() {
        try {
            db.transact("Guided Delete Enrolled Student", List.of("student:1"), state -> state.students().remove(1));
        } catch (Exception ex) {
            setPipelineStage(5, "FK INTEGRITY HELD", "badge-rose");
            acidLog.pass("Guided delete block: DELETE Student #1 (has enrollments) rejected -> " + ex.getMessage());
            onStatus.accept("Referential integrity held: enrolled Student #1 protected.");
            onDataChanged.run();
        }
    }

    private void setPipelineStage(int activeStage, String badgeText, String badgeStyle) {
        for (int i = 0; i < 5; i++) {
            String bg, border, fg;
            if (activeStage == 0) {
                bg = "#111b2e"; border = "#293c5c"; fg = "#647b99";
            } else if (i + 1 < activeStage) {
                bg = "rgba(16,185,129,0.22)"; border = "#10b981"; fg = "#6ee7b7";
            } else if (i + 1 == activeStage) {
                bg = switch (badgeStyle) {
                    case "badge-emerald" -> "rgba(16,185,129,0.28)";
                    case "badge-amber" -> "rgba(245,158,11,0.28)";
                    case "badge-rose" -> "rgba(244,63,94,0.28)";
                    default -> "rgba(59,130,246,0.28)";
                };
                border = switch (badgeStyle) {
                    case "badge-emerald" -> "#34d399";
                    case "badge-amber" -> "#fbbf24";
                    case "badge-rose" -> "#fb7185";
                    default -> "#60a5fa";
                };
                fg = "#ffffff";
            } else {
                bg = "#0d1628"; border = "#22324d"; fg = "#5f7596";
            }
            stepCircles[i].setStyle("-fx-background-color: " + bg + "; -fx-border-color: " + border + "; -fx-text-fill: " + fg + ";");
            stepNames[i].setStyle("-fx-font-size: 10.6px; -fx-font-weight: bold; -fx-text-fill: " + (i + 1 <= activeStage ? "#e2e8f0" : "#647b99") + ";");
        }
        for (int i = 0; i < 4; i++) {
            stepLines[i].getStyleClass().removeAll("kdb-step-line-done", "kdb-step-line-active");
            if (activeStage > i + 1) stepLines[i].getStyleClass().add("kdb-step-line-done");
            else if (activeStage == i + 1) stepLines[i].getStyleClass().add("kdb-step-line-active");
        }
        UiTheme.setBadge(txStateBadge, badgeText, badgeStyle);
    }

    private void syncButtonStates() {
        beginBtn.setDisable(txActive);
        validateBtn.setDisable(!txActive);
        commitBtn.setDisable(!txActive);
        rollbackBtn.setDisable(!txActive);
        for (Button b : stageButtons) b.setDisable(!txActive);
    }
}
