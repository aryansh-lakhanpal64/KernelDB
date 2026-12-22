package com.kerneldb.ui;

import com.kerneldb.algorithms.PageReplacementSimulator;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.util.Duration;

import java.util.List;

/**
 * Interactive manual step-by-step Page Replacement visualizer.
 * Lets the user step forward/backward or auto-play through every reference string page,
 * showing live frame slots, HIT/FAULT status, and evicted victims.
 */
public final class PageReplacementMatrixPane extends VBox {
    private final ComboBox<PageReplacementSimulator.Policy> policyBox = new ComboBox<>();
    private final Label stepHeader = new Label("Step 0 / 0 — Press Next Step to begin");
    private final Label statusBadge = UiTheme.badge("READY", "badge-muted");
    private final Label runningStats = new Label("Hits: 0 | Faults: 0 | Evictions: 0 | Hit Rate: 0.0%");
    private final FlowPane refRibbon = new FlowPane(6, 6);
    private final HBox framesRow = new HBox(10);

    private List<PageReplacementSimulator.StepSnapshot> steps = List.of();
    private int capacity = 3;
    private int currentIndex = -1;
    private Timeline autoTimeline;

    public PageReplacementMatrixPane() {
        super(10);
        policyBox.getItems().addAll(PageReplacementSimulator.Policy.values());
        policyBox.setValue(PageReplacementSimulator.Policy.LRU);

        Button prevBtn = UiTheme.button("Prev Step", "", this::stepPrev);
        Button nextBtn = UiTheme.button("Next Step", "btn-primary", this::stepNext);
        Button playBtn = UiTheme.button("Auto-Play", "btn-emerald", this::toggleAutoPlay);
        Button resetBtn = UiTheme.button("Reset", "", this::resetSteps);

        HBox controls = UiTheme.toolbarRow(
                new Label("Inspect Policy:"), policyBox,
                prevBtn, nextBtn, playBtn, resetBtn,
                UiTheme.spacer(), statusBadge
        );

        stepHeader.setStyle("-fx-text-fill: #f8fafc; -fx-font-weight: bold; -fx-font-size: 12.5px;");
        runningStats.setStyle("-fx-text-fill: #38bdf8; -fx-font-weight: bold; -fx-font-size: 11.5px;");
        framesRow.setAlignment(Pos.CENTER_LEFT);

        getChildren().addAll(controls, stepHeader, refRibbon, framesRow, runningStats);
    }

    public ComboBox<PageReplacementSimulator.Policy> policySelector() {
        return policyBox;
    }

    public void load(List<Integer> refs, int frameCapacity, PageReplacementSimulator.Policy policy) {
        stopAutoPlay();
        this.capacity = Math.max(1, frameCapacity);
        policyBox.setValue(policy);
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
        autoTimeline = new Timeline(new KeyFrame(Duration.millis(650), e -> {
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
    }

    private void renderCurrentStep() {
        refRibbon.getChildren().clear();
        framesRow.getChildren().clear();

        if (steps.isEmpty() || currentIndex < 0) {
            stepHeader.setText("No reference string loaded.");
            runningStats.setText("Hits: 0 | Faults: 0 | Evictions: 0 | Hit Rate: 0.0%");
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
        double rate = (currentIndex + 1) == 0 ? 0.0 : (100.0 * hitsSoFar / (currentIndex + 1));

        // Reference ribbon
        for (int i = 0; i < steps.size(); i++) {
            PageReplacementSimulator.StepSnapshot s = steps.get(i);
            Label chip = new Label(String.valueOf(s.page()));
            String style;
            if (i == currentIndex) {
                style = s.hit()
                        ? "-fx-background-color: #059669; -fx-text-fill: white; -fx-border-color: #6ee7b7; -fx-border-width: 2;"
                        : "-fx-background-color: #d97706; -fx-text-fill: white; -fx-border-color: #fde68a; -fx-border-width: 2;";
            } else if (i < currentIndex) {
                style = s.hit()
                        ? "-fx-background-color: #064e3b; -fx-text-fill: #a7f3d0; -fx-border-color: #10b981;"
                        : "-fx-background-color: #451a03; -fx-text-fill: #fde68a; -fx-border-color: #d97706;";
            } else {
                style = "-fx-background-color: #131f34; -fx-text-fill: #64748b; -fx-border-color: #24344f;";
            }
            chip.setStyle(style + " -fx-padding: 3 8 3 8; -fx-background-radius: 6; -fx-border-radius: 6; -fx-font-weight: bold;");
            refRibbon.getChildren().add(chip);
        }

        // Frame boxes
        for (int slot = 0; slot < capacity; slot++) {
            VBox frameBox = new VBox(3);
            frameBox.setAlignment(Pos.CENTER);
            frameBox.setPrefWidth(92);
            frameBox.setPrefHeight(58);
            if (slot < cur.framesAfter().size()) {
                int page = cur.framesAfter().get(slot);
                boolean isCurrentPage = (page == cur.page());
                String border = isCurrentPage
                        ? (cur.hit() ? "#10b981" : "#f59e0b")
                        : "#3b82f6";
                String bg = isCurrentPage
                        ? (cur.hit() ? "#064e3b" : "#451a03")
                        : "#132245";
                frameBox.setStyle("-fx-background-color: " + bg + "; -fx-border-color: " + border
                        + "; -fx-border-width: 2; -fx-border-radius: 8; -fx-background-radius: 8;");
                Label fLbl = new Label("Frame " + (slot + 1));
                fLbl.setStyle("-fx-text-fill: #94a3b8; -fx-font-size: 9.5px;");
                Label pLbl = new Label("Page " + page);
                pLbl.setStyle("-fx-text-fill: #ffffff; -fx-font-weight: bold; -fx-font-size: 13px;");
                frameBox.getChildren().addAll(fLbl, pLbl);
            } else {
                frameBox.setStyle("-fx-background-color: #0c1424; -fx-border-color: #1e2e4a; -fx-border-radius: 8; -fx-background-radius: 8;");
                Label fLbl = new Label("Frame " + (slot + 1));
                fLbl.setStyle("-fx-text-fill: #475569; -fx-font-size: 9.5px;");
                Label pLbl = new Label("EMPTY");
                pLbl.setStyle("-fx-text-fill: #334155; -fx-font-size: 11px;");
                frameBox.getChildren().addAll(fLbl, pLbl);
            }
            framesRow.getChildren().add(frameBox);
        }

        if (cur.evictedPage() != null) {
            Label evicted = UiTheme.badge("EVICTED: Page " + cur.evictedPage(), "badge-rose");
            framesRow.getChildren().add(evicted);
        }

        statusBadge.getStyleClass().removeAll("badge-muted", "badge-emerald", "badge-amber", "badge-rose");
        if (cur.hit()) {
            statusBadge.setText("PAGE HIT");
            statusBadge.getStyleClass().add("badge-emerald");
            stepHeader.setText("Step " + cur.stepNumber() + " / " + steps.size()
                    + " — Requested Page " + cur.page() + ": HIT (already in buffer)");
        } else if (cur.evictedPage() != null) {
            statusBadge.setText("FAULT + EVICT");
            statusBadge.getStyleClass().add("badge-rose");
            stepHeader.setText("Step " + cur.stepNumber() + " / " + steps.size()
                    + " — Requested Page " + cur.page() + ": FAULT (evicted Page " + cur.evictedPage() + ")");
        } else {
            statusBadge.setText("PAGE FAULT");
            statusBadge.getStyleClass().add("badge-amber");
            stepHeader.setText("Step " + cur.stepNumber() + " / " + steps.size()
                    + " — Requested Page " + cur.page() + ": FAULT (loaded into free frame)");
        }

        runningStats.setText(String.format("Hits: %d  |  Faults: %d  |  Evictions: %d  |  Hit Rate: %.1f%%",
                hitsSoFar, faultsSoFar, evictionsSoFar, rate));
    }
}
