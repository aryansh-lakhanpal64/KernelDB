package com.kerneldb.ui;

import com.kerneldb.algorithms.PageReplacementSimulator;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.ToggleButton;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.util.Duration;

import java.util.List;

/**
 * Interactive step-by-step Page Replacement visualizer + classic full textbook frame matrix.
 * Supports clicking any reference chip to jump directly to that step, Auto-Play/Pause toggle,
 * speed selector, and Optimal-policy educational callout.
 */
public final class PageReplacementMatrixPane extends VBox {
    private final ComboBox<PageReplacementSimulator.Policy> policyBox = new ComboBox<>();
    private final ComboBox<String> speedBox = new ComboBox<>();
    private final Button playBtn;
    private final ToggleButton matrixToggle = new ToggleButton("Full Matrix");
    private final ProgressBar stepProgress = new ProgressBar(0);
    private final Label stepHeader = new Label("Step 0 / 0 — Press Next Step to begin");
    private final Label statusBadge = UiTheme.badge("READY", "badge-muted");
    private final Label optimalNote = new Label("Note: OPTIMAL is a theoretical benchmark only — it peeks ahead at future page requests and cannot run in a real OS buffer.");
    private final Label runningStats = new Label("Hits: 0  |  Faults: 0  |  Evictions: 0  |  Hit Rate: 0.0%");
    private final FlowPane refRibbon = new FlowPane(6, 6);
    private final HBox framesRow = new HBox(10);

    private final GridPane fullMatrixGrid = new GridPane();
    private final ScrollPane fullMatrixScroll = new ScrollPane(fullMatrixGrid);
    private final VBox fullMatrixBox;

    private List<PageReplacementSimulator.StepSnapshot> steps = List.of();
    private int capacity = 3;
    private int currentIndex = -1;
    private Timeline autoTimeline;

    public PageReplacementMatrixPane() {
        super(10);
        policyBox.getItems().addAll(PageReplacementSimulator.Policy.values());
        policyBox.setValue(PageReplacementSimulator.Policy.LRU);

        speedBox.getItems().addAll("Slow (1.1s)", "Normal (0.65s)", "Fast (0.3s)");
        speedBox.setValue("Normal (0.65s)");

        Button prevBtn = UiTheme.button("Prev", "btn-small", this::stepPrev);
        Button nextBtn = UiTheme.button("Next Step", "btn-primary btn-small", this::stepNext);
        playBtn = UiTheme.iconButton("Auto-Play", UiTheme.ICON_PLAY, "#ffffff", "btn-emerald btn-small", this::toggleAutoPlay);
        Button resetBtn = UiTheme.button("Reset", "btn-small", this::resetSteps);

        matrixToggle.setSelected(true);
        fullMatrixGrid.setHgap(4);
        fullMatrixGrid.setVgap(4);
        fullMatrixScroll.setFitToHeight(true);
        fullMatrixScroll.setStyle("-fx-background-color: transparent; -fx-border-color: transparent;");
        fullMatrixBox = new VBox(5, UiTheme.eyebrow("Complete Frame Trace Matrix (Click Any Column to Jump)"), fullMatrixScroll);
        fullMatrixBox.visibleProperty().bind(matrixToggle.selectedProperty());
        fullMatrixBox.managedProperty().bind(matrixToggle.selectedProperty());

        HBox controls = UiTheme.toolbarRow(
                UiTheme.fieldLabel("Policy:"), policyBox,
                prevBtn, nextBtn, playBtn, speedBox, resetBtn,
                matrixToggle,
                UiTheme.spacer(), statusBadge
        );

        optimalNote.getStyleClass().add("kdb-info-banner");
        optimalNote.setWrapText(true);
        optimalNote.setVisible(false);
        optimalNote.setManaged(false);

        stepProgress.setMaxWidth(Double.MAX_VALUE);
        stepProgress.setPrefHeight(6);
        stepProgress.setMinHeight(6);
        stepProgress.getStyleClass().add("progress-cyan");

        stepHeader.setStyle("-fx-text-fill: #f8fafc; -fx-font-weight: bold; -fx-font-size: 12px;");
        runningStats.setStyle("-fx-font-family: 'Cascadia Mono', 'Consolas', monospace; -fx-text-fill: #38bdf8; -fx-font-weight: bold; -fx-font-size: 11px;");
        framesRow.setAlignment(Pos.CENTER_LEFT);

        getChildren().addAll(controls, optimalNote, stepHeader, stepProgress, refRibbon, framesRow, runningStats, fullMatrixBox);
    }

    public ComboBox<PageReplacementSimulator.Policy> policySelector() {
        return policyBox;
    }

    public void load(List<Integer> refs, int frameCapacity, PageReplacementSimulator.Policy policy) {
        stopAutoPlay();
        this.capacity = Math.max(1, frameCapacity);
        policyBox.setValue(policy);
        boolean isOpt = policy == PageReplacementSimulator.Policy.OPTIMAL;
        optimalNote.setVisible(isOpt);
        optimalNote.setManaged(isOpt);
        this.steps = PageReplacementSimulator.traceSteps(refs, this.capacity, policy);
        this.currentIndex = steps.isEmpty() ? -1 : 0;
        renderCurrentStep();
    }

    public void stepNext() {
        if (steps.isEmpty()) return;
        if (currentIndex < steps.size() - 1) {
            currentIndex++;
            renderCurrentStep();
        } else {
            stopAutoPlay();
        }
    }

    public void stepPrev() {
        stopAutoPlay();
        if (currentIndex > 0) {
            currentIndex--;
            renderCurrentStep();
        }
    }

    public void resetSteps() {
        stopAutoPlay();
        currentIndex = steps.isEmpty() ? -1 : 0;
        renderCurrentStep();
    }

    private double speedMillis() {
        String s = speedBox.getValue();
        if (s != null && s.startsWith("Slow")) return 1100;
        if (s != null && s.startsWith("Fast")) return 300;
        return 650;
    }

    private void toggleAutoPlay() {
        if (autoTimeline != null && autoTimeline.getStatus() == Timeline.Status.RUNNING) {
            stopAutoPlay();
            return;
        }
        if (steps.isEmpty()) return;
        if (currentIndex >= steps.size() - 1) {
            currentIndex = 0;
            renderCurrentStep();
        }
        playBtn.setText("Pause");
        playBtn.setGraphic(UiTheme.icon(UiTheme.ICON_PAUSE, 12, "#ffffff"));
        autoTimeline = new Timeline(new KeyFrame(Duration.millis(speedMillis()), e -> {
            if (currentIndex < steps.size() - 1) {
                currentIndex++;
                renderCurrentStep();
            } else {
                stopAutoPlay();
            }
        }));
        autoTimeline.setCycleCount(Timeline.INDEFINITE);
        autoTimeline.play();
    }

    public void stopAutoPlay() {
        if (autoTimeline != null) {
            autoTimeline.stop();
            autoTimeline = null;
        }
        playBtn.setText("Auto-Play");
        playBtn.setGraphic(UiTheme.icon(UiTheme.ICON_PLAY, 12, "#ffffff"));
    }

    private void renderCurrentStep() {
        refRibbon.getChildren().clear();
        framesRow.getChildren().clear();
        fullMatrixGrid.getChildren().clear();

        if (steps.isEmpty() || currentIndex < 0) {
            stepHeader.setText("No reference string loaded.");
            stepProgress.setProgress(0);
            runningStats.setText("Hits: 0  |  Faults: 0  |  Evictions: 0  |  Hit Rate: 0.0%");
            return;
        }

        PageReplacementSimulator.StepSnapshot cur = steps.get(currentIndex);
        int hitsSoFar = 0, faultsSoFar = 0, evictionsSoFar = 0;
        for (int i = 0; i <= currentIndex; i++) {
            PageReplacementSimulator.StepSnapshot s = steps.get(i);
            if (s.hit()) hitsSoFar++;
            else {
                faultsSoFar++;
                if (s.evictedPage() != null) evictionsSoFar++;
            }
        }
        double rate = (100.0 * hitsSoFar / (currentIndex + 1));
        stepProgress.setProgress((currentIndex + 1.0) / steps.size());

        // Clickable reference chips with H/F sub-label (colorblind friendly!)
        for (int i = 0; i < steps.size(); i++) {
            final int jumpIdx = i;
            PageReplacementSimulator.StepSnapshot s = steps.get(i);
            Label num = new Label(String.valueOf(s.page()));
            num.setStyle("-fx-font-family: 'Cascadia Mono', 'Consolas', monospace; -fx-font-weight: bold; -fx-font-size: 12px;");
            Label mark = new Label(i <= currentIndex ? (s.hit() ? "H" : (s.evictedPage() != null ? "E" : "F")) : "•");
            mark.setStyle("-fx-font-size: 8.5px; -fx-font-weight: bold;");

            String bg, border, txtColor;
            if (i == currentIndex) {
                bg = s.hit() ? "#059669" : (s.evictedPage() != null ? "#e11d48" : "#d97706");
                border = s.hit() ? "#6ee7b7" : (s.evictedPage() != null ? "#fda4af" : "#fde68a");
                txtColor = "#ffffff";
            } else if (i < currentIndex) {
                bg = s.hit() ? "rgba(16,185,129,0.16)" : (s.evictedPage() != null ? "rgba(244,63,94,0.16)" : "rgba(245,158,11,0.16)");
                border = s.hit() ? "rgba(16,185,129,0.45)" : (s.evictedPage() != null ? "rgba(244,63,94,0.45)" : "rgba(245,158,11,0.45)");
                txtColor = s.hit() ? "#6ee7b7" : (s.evictedPage() != null ? "#fda4af" : "#fcd34d");
            } else {
                bg = "#0f1a30";
                border = "#21324e";
                txtColor = "#6f84a3";
            }
            num.setStyle(num.getStyle() + " -fx-text-fill: " + txtColor + ";");
            mark.setStyle(mark.getStyle() + " -fx-text-fill: " + txtColor + ";");

            VBox chip = new VBox(1, num, mark);
            chip.setAlignment(Pos.CENTER);
            chip.setMinWidth(36);
            chip.setStyle("-fx-background-color: " + bg + "; -fx-border-color: " + border
                    + "; -fx-border-width: " + (i == currentIndex ? "2" : "1")
                    + "; -fx-padding: 4 7 4 7; -fx-background-radius: 6; -fx-border-radius: 6; -fx-cursor: hand;");
            chip.setOnMouseClicked(e -> {
                stopAutoPlay();
                currentIndex = jumpIdx;
                renderCurrentStep();
            });
            refRibbon.getChildren().add(chip);
        }

        // Frame boxes for current step
        for (int slot = 0; slot < capacity; slot++) {
            VBox frameBox = new VBox(3);
            frameBox.setAlignment(Pos.CENTER);
            frameBox.setPrefWidth(104);
            frameBox.setPrefHeight(64);
            if (slot < cur.framesAfter().size()) {
                int page = cur.framesAfter().get(slot);
                boolean isCurrentPage = (page == cur.page());
                String border = isCurrentPage
                        ? (cur.hit() ? "#10b981" : (cur.evictedPage() != null ? "#f43f5e" : "#f59e0b"))
                        : "#3b82f6";
                String bg = isCurrentPage
                        ? (cur.hit() ? "rgba(16,185,129,0.22)" : (cur.evictedPage() != null ? "rgba(244,63,94,0.20)" : "rgba(245,158,11,0.20)"))
                        : "#11203d";
                frameBox.setStyle("-fx-background-color: " + bg + "; -fx-border-color: " + border
                        + "; -fx-border-width: " + (isCurrentPage ? "2.2" : "1.4")
                        + "; -fx-border-radius: 8; -fx-background-radius: 8;");
                Label fLbl = new Label("FRAME " + (slot + 1));
                fLbl.setStyle("-fx-text-fill: #8fa3c0; -fx-font-size: 9px; -fx-font-weight: bold;");
                Label pLbl = new Label("Page " + page);
                pLbl.setStyle("-fx-font-family: 'Cascadia Mono', 'Consolas', monospace; -fx-text-fill: #ffffff; -fx-font-weight: bold; -fx-font-size: 13px;");
                frameBox.getChildren().addAll(fLbl, pLbl);
            } else {
                frameBox.setStyle("-fx-background-color: #0b1324; -fx-border-color: #1f2f4a; -fx-border-style: dashed; -fx-border-radius: 8; -fx-background-radius: 8;");
                Label fLbl = new Label("FRAME " + (slot + 1));
                fLbl.setStyle("-fx-text-fill: #4f6482; -fx-font-size: 9px; -fx-font-weight: bold;");
                Label pLbl = new Label("EMPTY");
                pLbl.setStyle("-fx-text-fill: #334a6b; -fx-font-size: 10.5px; -fx-font-weight: bold;");
                frameBox.getChildren().addAll(fLbl, pLbl);
            }
            framesRow.getChildren().add(frameBox);
        }

        if (cur.evictedPage() != null) {
            framesRow.getChildren().add(UiTheme.badge("EVICTED <- Page " + cur.evictedPage(), "badge-rose"));
        }

        if (cur.hit()) {
            UiTheme.setBadge(statusBadge, "PAGE HIT", "badge-emerald");
            stepHeader.setText("Step " + cur.stepNumber() + " / " + steps.size()
                    + "  —  Requested Page " + cur.page() + ": HIT (already resident in frame)");
        } else if (cur.evictedPage() != null) {
            UiTheme.setBadge(statusBadge, "FAULT + EVICT", "badge-rose");
            stepHeader.setText("Step " + cur.stepNumber() + " / " + steps.size()
                    + "  —  Requested Page " + cur.page() + ": FAULT (evicted Page " + cur.evictedPage() + ")");
        } else {
            UiTheme.setBadge(statusBadge, "PAGE FAULT", "badge-amber");
            stepHeader.setText("Step " + cur.stepNumber() + " / " + steps.size()
                    + "  —  Requested Page " + cur.page() + ": FAULT (loaded into free frame)");
        }

        runningStats.setText(String.format("Hits: %d   |   Faults: %d   |   Evictions: %d   |   Running Hit Rate: %.1f%%",
                hitsSoFar, faultsSoFar, evictionsSoFar, rate));

        // Build complete textbook frame matrix below
        buildFullMatrix();
    }

    private void buildFullMatrix() {
        Label corner = new Label("REF");
        corner.getStyleClass().add("kdb-matrix-cell");
        corner.setStyle("-fx-text-fill: #7f94b2;");
        corner.setMinWidth(52);
        fullMatrixGrid.add(corner, 0, 0);

        for (int r = 0; r < capacity; r++) {
            Label rowLbl = new Label("F" + (r + 1));
            rowLbl.getStyleClass().add("kdb-matrix-cell");
            rowLbl.setStyle("-fx-text-fill: #7f94b2;");
            rowLbl.setMinWidth(52);
            fullMatrixGrid.add(rowLbl, 0, r + 1);
        }
        Label resLbl = new Label("STAT");
        resLbl.getStyleClass().add("kdb-matrix-cell");
        resLbl.setStyle("-fx-text-fill: #7f94b2;");
        resLbl.setMinWidth(52);
        fullMatrixGrid.add(resLbl, 0, capacity + 1);

        for (int c = 0; c < steps.size(); c++) {
            final int jumpIdx = c;
            PageReplacementSimulator.StepSnapshot s = steps.get(c);
            boolean isActive = (c == currentIndex);

            Label refCell = new Label(String.valueOf(s.page()));
            refCell.getStyleClass().add("kdb-matrix-cell");
            if (isActive) refCell.getStyleClass().add("kdb-matrix-cell-active");
            refCell.setStyle("-fx-text-fill: #f8fafc; -fx-cursor: hand;");
            refCell.setMinWidth(34);
            refCell.setOnMouseClicked(e -> { stopAutoPlay(); currentIndex = jumpIdx; renderCurrentStep(); });
            fullMatrixGrid.add(refCell, c + 1, 0);

            for (int r = 0; r < capacity; r++) {
                String txt = r < s.framesAfter().size() ? String.valueOf(s.framesAfter().get(r)) : "-";
                Label cell = new Label(txt);
                cell.getStyleClass().add("kdb-matrix-cell");
                if (isActive) cell.getStyleClass().add("kdb-matrix-cell-active");
                else cell.setStyle("-fx-text-fill: " + (txt.equals("-") ? "#3d506b" : "#cbd5e1") + ";");
                cell.setMinWidth(34);
                cell.setOnMouseClicked(e -> { stopAutoPlay(); currentIndex = jumpIdx; renderCurrentStep(); });
                fullMatrixGrid.add(cell, c + 1, r + 1);
            }

            Label stat = new Label(s.hit() ? "H" : (s.evictedPage() != null ? "E" : "F"));
            stat.getStyleClass().add("kdb-matrix-cell");
            stat.getStyleClass().add(s.hit() ? "kdb-matrix-cell-hit" : (s.evictedPage() != null ? "kdb-matrix-cell-evict" : "kdb-matrix-cell-fault"));
            stat.setMinWidth(34);
            stat.setOnMouseClicked(e -> { stopAutoPlay(); currentIndex = jumpIdx; renderCurrentStep(); });
            fullMatrixGrid.add(stat, c + 1, capacity + 1);
        }
    }
}
