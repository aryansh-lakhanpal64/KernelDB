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
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Tab 4: ACID Transaction Lab — Interactive Manual Transaction Sandbox (BEGIN -> STAGE -> VALIDATE -> COMMIT / ROLLBACK)
 * plus guided visual pipeline demos for Atomicity, Consistency, Isolation, and Durability.
 */
public final class AcidTransactionTab {
    public record StagedOp(int step, String table, String summary, String lockKey) { }

    private final KernelDatabase db;
    private final Runnable onDataChanged;

    private final Label txStateBadge = UiTheme.badge("NO ACTIVE TRANSACTION", "badge-muted");
    private final Label stage1Pill = UiTheme.badge("1. BEGIN", "badge-muted");
    private final Label stage2Pill = UiTheme.badge("2. STAGE OPS", "badge-muted");
    private final Label stage3Pill = UiTheme.badge("3. VALIDATE", "badge-muted");
    private final Label stage4Pill = UiTheme.badge("4. WAL FORCE", "badge-muted");
    private final Label stage5Pill = UiTheme.badge("5. COMMIT / ROLLBACK", "badge-muted");

    private final TextField stageStuName = new TextField("Riya Rawat");
    private final TextField stageStuEmail = new TextField("riya.tx@demo.kdb");
    private final TextField stageCrsCode = new TextField("CS499");
    private final TextField stageCrsTitle = new TextField("Transaction Systems Lab");
    private final TextField stageCrsCredits = new TextField("4");
    private final TextField stageEnrSid = new TextField();
    private final TextField stageEnrCid = new TextField();
    private final TextField stageEnrSem = new TextField("2026-Semester-2");
    private final ComboBox<String> stageEnrGrade = new ComboBox<>();

    private final ObservableList<StagedOp> stagedOps = FXCollections.observableArrayList();
    private final TableView<StagedOp> stagedTable = new TableView<>(stagedOps);
    private final TextArea acidLog = UiTheme.monospaceLog(8);

    private Button beginBtn;
    private Button validateBtn;
    private Button commitBtn;
    private Button rollbackBtn;
    private Button stageStuBtn;
    private Button stageCrsBtn;
    private Button stageEnrBtn;

    private boolean txActive = false;
    private DatabaseState workingCopy = null;
    private final List<Consumer<DatabaseState>> stagedMutations = new ArrayList<>();
    private final List<String> stagedLockKeys = new ArrayList<>();
    private final ScrollPane rootScroll;

    public AcidTransactionTab(KernelDatabase db, Runnable onDataChanged) {
        this.db = db;
        this.onDataChanged = onDataChanged;
        this.rootScroll = buildView();
        syncButtonStates();
    }

    public ScrollPane view() {
        return rootScroll;
    }

    private ScrollPane buildView() {
        // 1. Visual Transaction Pipeline Strip
        HBox pipeline = new HBox(8,
                stage1Pill, new Label("->"), stage2Pill, new Label("->"),
                stage3Pill, new Label("->"), stage4Pill, new Label("->"), stage5Pill,
                UiTheme.spacer(), txStateBadge
        );
        pipeline.setAlignment(Pos.CENTER_LEFT);

        beginBtn = UiTheme.button("1. BEGIN Transaction", "btn-primary", this::beginManualTx);
        validateBtn = UiTheme.button("3. VALIDATE Constraints", "btn-cyan", this::validateManualTx);
        commitBtn = UiTheme.button("4. COMMIT (Force WAL)", "btn-emerald", this::commitManualTx);
        rollbackBtn = UiTheme.button("ROLLBACK (Discard)", "btn-rose", this::rollbackManualTx);

        VBox headerCard = UiTheme.card(
                "Manual Interactive ACID Transaction Workbench",
                "Demonstrate ACID live in front of your professor: BEGIN an isolated private snapshot, manually stage multiple writes (valid or intentionally invalid), VALIDATE constraints, then COMMIT atomically to WAL or ROLLBACK cleanly.",
                pipeline,
                UiTheme.toolbarRow(beginBtn, validateBtn, commitBtn, rollbackBtn)
        );

        // 2. Manual Staging Controls
        stageStuName.setPromptText("Student Name");
        stageStuEmail.setPromptText("Student Email");
        stageStuBtn = UiTheme.button("+ Stage Student", "btn-primary", this::stageStudent);

        stageCrsCode.setPromptText("Code");
        stageCrsTitle.setPromptText("Course Title");
        stageCrsCredits.setPrefWidth(65);
        stageCrsBtn = UiTheme.button("+ Stage Course", "btn-emerald", this::stageCourse);

        stageEnrSid.setPrefWidth(80);
        stageEnrSid.setPromptText("SID");
        stageEnrCid.setPrefWidth(80);
        stageEnrCid.setPromptText("CID");
        stageEnrSem.setPrefWidth(135);
        stageEnrGrade.getItems().addAll("A+", "A", "B+", "B", "C", "D", "F", "P", "I");
        stageEnrGrade.setValue("A+");
        stageEnrBtn = UiTheme.button("+ Stage Enrollment", "btn-purple", this::stageEnrollment);

        VBox stageCard = UiTheme.card(
                "Step 2: Stage Uncommitted Writes (Isolated Private Workspace)",
                "Rows staged here are NOT visible in Tab 1 until COMMIT succeeds. Try staging Student + Enrollment with bad SID=99999 to prove atomic rollback!",
                UiTheme.toolbarRow(new Label("Student:"), stageStuName, stageStuEmail, stageStuBtn),
                UiTheme.toolbarRow(new Label("Course: "), stageCrsCode, stageCrsTitle, new Label("Cr:"), stageCrsCredits, stageCrsBtn),
                UiTheme.toolbarRow(new Label("Enroll: "), new Label("SID:"), stageEnrSid, new Label("CID:"), stageEnrCid, stageEnrSem, stageEnrGrade, stageEnrBtn)
        );

        // 3. Staged Operations Preview Table + Guided Scenarios
        UiTheme.configureTable(stagedTable, "No uncommitted operations staged. Click '1. BEGIN Transaction' to start.", 185);
        stagedTable.getColumns().addAll(
                UiTheme.col("#", op -> String.valueOf(op.step()), 45),
                UiTheme.col("Relation", StagedOp::table, 105),
                UiTheme.col("Staged Operation", StagedOp::summary, 360),
                UiTheme.col("2PL Lock Key", StagedOp::lockKey, 180)
        );

        VBox quickScenarios = UiTheme.card(
                "One-Click Guided ACID Scenarios (Pre-fills & Executes Live)",
                "Use these for rapid professor demos alongside the manual workbench above.",
                UiTheme.toolbarRow(
                        UiTheme.button("Atomic 3-Table Commit", "btn-emerald", this::runGuidedAtomicCommit),
                        UiTheme.button("FK Violation -> Atomic Rollback", "btn-rose", this::runGuidedFkRollback),
                        UiTheme.button("Bad Credit Domain -> Consistency Block", "btn-amber", this::runGuidedDomainRollback)
                )
        );

        VBox logCard = UiTheme.card("Live ACID Execution & Validation Trace", null, stagedTable, acidLog);

        VBox content = UiTheme.tabRoot(headerCard, stageCard, quickScenarios, logCard);
        ScrollPane scroll = new ScrollPane(content);
        scroll.setFitToWidth(true);
        return scroll;
    }

    public void refresh() {
        // Keep manual workspace intact across refreshes; nothing destructive here.
    }

    private void beginManualTx() {
        workingCopy = db.readSnapshot();
        stagedMutations.clear();
        stagedLockKeys.clear();
        stagedOps.clear();
        txActive = true;
        int nextSid = workingCopy.nextStudentId();
        int nextCid = workingCopy.nextCourseId();
        stageStuEmail.setText("tx.student." + nextSid + "@demo.kdb");
        stageCrsCode.setText("TX" + nextCid);
        stageEnrSid.setText(String.valueOf(nextSid));
        stageEnrCid.setText(String.valueOf(nextCid));
        setPipelineStage(1, "ACTIVE — PRIVATE SNAPSHOT", "badge-indigo");
        acidLog.appendText("=== BEGIN TRANSACTION === Cloned isolated DatabaseState snapshot (next SID=" + nextSid + ", next CID=" + nextCid + ").\n");
        syncButtonStates();
    }

    private void stageStudent() {
        if (!txActive) return;
        String name = stageStuName.getText().trim();
        String email = stageStuEmail.getText().trim();
        int assignedId = workingCopy.nextStudentId();
        Student s = new Student(assignedId, name, email);
        workingCopy.students().put(assignedId, s);
        stagedMutations.add(st -> st.students().put(assignedId, s));
        String lockKey = "student-email:" + email;
        stagedLockKeys.add(lockKey);
        stagedOps.add(new StagedOp(stagedOps.size() + 1, "STUDENT",
                "INSERT Student(id=" + assignedId + ", name='" + name + "', email='" + email + "')", lockKey));
        stageEnrSid.setText(String.valueOf(assignedId));
        setPipelineStage(2, "STAGED (" + stagedOps.size() + " OPS)", "badge-amber");
        acidLog.appendText("  [STAGE] Student #" + assignedId + " (" + name + ") added to private workspace (NOT committed yet).\n");
    }

    private void stageCourse() {
        if (!txActive) return;
        String code = stageCrsCode.getText().trim();
        String title = stageCrsTitle.getText().trim();
        int credits;
        try { credits = Integer.parseInt(stageCrsCredits.getText().trim()); }
        catch (NumberFormatException ex) { acidLog.appendText("  [INPUT ERROR] Credits must be an integer.\n"); return; }
        int assignedId = workingCopy.nextCourseId();
        Course c = new Course(assignedId, code, title, credits);
        workingCopy.courses().put(assignedId, c);
        stagedMutations.add(st -> st.courses().put(assignedId, c));
        String lockKey = "course-code:" + code;
        stagedLockKeys.add(lockKey);
        stagedOps.add(new StagedOp(stagedOps.size() + 1, "COURSE",
                "INSERT Course(id=" + assignedId + ", code='" + code + "', credits=" + credits + ")", lockKey));
        stageEnrCid.setText(String.valueOf(assignedId));
        setPipelineStage(2, "STAGED (" + stagedOps.size() + " OPS)", "badge-amber");
        acidLog.appendText("  [STAGE] Course #" + assignedId + " (" + code + ", credits=" + credits + ") added to private workspace.\n");
    }

    private void stageEnrollment() {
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
            stagedOps.add(new StagedOp(stagedOps.size() + 1, "ENROLLMENT",
                    "INSERT Enrollment(id=" + assignedId + ", sid=" + sid + ", cid=" + cid + ", grade=" + grade + ")", lockKey));
            setPipelineStage(2, "STAGED (" + stagedOps.size() + " OPS)", "badge-amber");
            acidLog.appendText("  [STAGE] Enrollment #" + assignedId + " (SID=" + sid + ", CID=" + cid + ") added to private workspace.\n");
        } catch (NumberFormatException ex) {
            acidLog.appendText("  [INPUT ERROR] Student ID and Course ID must be integers.\n");
        }
    }

    private void validateManualTx() {
        if (!txActive || workingCopy == null) return;
        try {
            workingCopy.validate();
            setPipelineStage(3, "VALIDATION PASSED", "badge-emerald");
            acidLog.appendText("  [VALIDATE PASS] All PK, UNIQUE, FK, and domain rules satisfied across " + stagedOps.size() + " staged ops. Ready to COMMIT.\n");
        } catch (Exception ex) {
            setPipelineStage(3, "VALIDATION FAILED", "badge-rose");
            acidLog.appendText("  [VALIDATE FAIL] Constraint violation detected: " + ex.getMessage() + " -> Attempting COMMIT will force atomic ROLLBACK.\n");
        }
    }

    private void commitManualTx() {
        if (!txActive) return;
        if (stagedMutations.isEmpty()) {
            acidLog.appendText("  [INFO] No operations staged yet. Stage at least one operation or click ROLLBACK.\n");
            return;
        }
        List<Consumer<DatabaseState>> toRun = List.copyOf(stagedMutations);
        List<String> keys = List.copyOf(stagedLockKeys);
        String walOp = "MANUAL ACID TX (" + toRun.size() + " staged ops)";
        try {
            TransactionResult res = db.transact("Manual ACID Transaction", keys, walOp, state -> {
                for (Consumer<DatabaseState> mut : toRun) mut.accept(state);
            });
            setPipelineStage(5, "COMMITTED (WAL #" + res.sequence() + ")", "badge-emerald");
            acidLog.appendText("=== COMMIT SUCCESS === WAL Seq #" + res.sequence() + " forced to disk in "
                    + res.elapsedMillis() + " ms (lock wait " + res.lockWaitMillis() + " ms). All " + toRun.size() + " ops now visible!\n");
            finishManualTx();
            onDataChanged.run();
        } catch (Exception ex) {
            setPipelineStage(5, "ROLLED BACK (ATOMIC)", "badge-rose");
            acidLog.appendText("=== ATOMIC ROLLBACK === Commit rejected: " + ex.getMessage()
                    + " | Zero staged rows were persisted to kernel.wal or tables!\n");
            finishManualTx();
            onDataChanged.run();
        }
    }

    private void rollbackManualTx() {
        if (!txActive) return;
        int discarded = stagedOps.size();
        setPipelineStage(5, "ROLLED BACK BY USER", "badge-rose");
        acidLog.appendText("=== USER ROLLBACK === Discarded private workspace (" + discarded + " uncommitted ops). Database state untouched.\n");
        finishManualTx();
    }

    private void finishManualTx() {
        txActive = false;
        workingCopy = null;
        stagedMutations.clear();
        stagedLockKeys.clear();
        stagedOps.clear();
        syncButtonStates();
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
            acidLog.appendText("[GUIDED COMMIT] Atomically inserted Student + Course (" + code + ") + Enrollment in WAL #"
                    + res.sequence() + " (" + res.elapsedMillis() + " ms).\n");
            onDataChanged.run();
        } catch (Exception ex) {
            acidLog.appendText("[GUIDED COMMIT ERROR] " + ex.getMessage() + "\n");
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
            setPipelineStage(5, "ATOMIC ROLLBACK VERIFIED", "badge-rose");
            acidLog.appendText("[GUIDED ROLLBACK PASS] Staged valid Student + invalid Enrollment(SID=999999) -> "
                    + ex.getMessage() + " | Verified student leaked into DB: " + leaked + ".\n");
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
            acidLog.appendText("[GUIDED CONSISTENCY PASS] Attempted Course with credits=99 -> " + ex.getMessage() + "\n");
            onDataChanged.run();
        }
    }

    private void setPipelineStage(int activeStage, String badgeText, String badgeStyle) {
        Label[] pills = {stage1Pill, stage2Pill, stage3Pill, stage4Pill, stage5Pill};
        for (int i = 0; i < pills.length; i++) {
            pills[i].getStyleClass().removeAll("badge-muted", "badge-indigo", "badge-emerald", "badge-amber", "badge-rose", "badge-cyan");
            if (i + 1 < activeStage) pills[i].getStyleClass().add("badge-emerald");
            else if (i + 1 == activeStage) pills[i].getStyleClass().add(badgeStyle);
            else pills[i].getStyleClass().add("badge-muted");
        }
        txStateBadge.getStyleClass().removeAll("badge-muted", "badge-indigo", "badge-emerald", "badge-amber", "badge-rose", "badge-cyan");
        txStateBadge.setText(badgeText);
        txStateBadge.getStyleClass().add(badgeStyle);
    }

    private void syncButtonStates() {
        beginBtn.setDisable(txActive);
        validateBtn.setDisable(!txActive);
        commitBtn.setDisable(!txActive);
        rollbackBtn.setDisable(!txActive);
        stageStuBtn.setDisable(!txActive);
        stageCrsBtn.setDisable(!txActive);
        stageEnrBtn.setDisable(!txActive);
    }
}
