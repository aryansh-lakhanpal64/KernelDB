package com.kerneldb.ui;

import javafx.geometry.Pos;
import javafx.scene.control.Label;
import javafx.scene.layout.Pane;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.shape.Circle;
import javafx.scene.shape.Line;
import javafx.scene.shape.Polygon;
import javafx.scene.shape.Rectangle;

/**
 * Interactive Resource Allocation & Wait-For Graph visualizer for the Deadlock Lab.
 * Supports manual step-by-step inspection of circular wait, JVM ThreadMXBean detection,
 * victim T1 interruption, and global lock-ordering prevention.
 */
public final class DeadlockGraphPane extends VBox {
    public enum Stage {
        IDLE,
        T1_LOCKS_A,
        T2_LOCKS_B,
        CIRCULAR_WAIT,
        DETECTED_CYCLE,
        VICTIM_INTERRUPTED,
        RECOVERED,
        PREVENTION_ORDERED
    }

    private final Pane canvas = new Pane();
    private final Label captionLabel = new Label();
    private final Label statusPill = UiTheme.badge("READY", "badge-muted");

    public DeadlockGraphPane() {
        super(8);
        canvas.setPrefHeight(225);
        canvas.setMinHeight(225);
        canvas.setStyle("-fx-background-color: #09101f; -fx-border-color: #1f304d; -fx-border-radius: 8; -fx-background-radius: 8;");
        captionLabel.setWrapText(true);
        captionLabel.setStyle("-fx-text-fill: #cbd5e1; -fx-font-size: 12px;");
        getChildren().addAll(UiTheme.toolbarRow(statusPill, captionLabel), canvas);
        setStage(Stage.IDLE, "Use 'Step Forward' to walk through deadlock formation manually, or run the live JVM detection/prevention buttons.");
    }

    public void setStage(Stage stage, String caption) {
        captionLabel.setText(caption);
        statusPill.getStyleClass().removeAll("badge-muted", "badge-indigo", "badge-emerald", "badge-amber", "badge-rose", "badge-cyan");
        switch (stage) {
            case IDLE -> { statusPill.setText("IDLE"); statusPill.getStyleClass().add("badge-muted"); }
            case T1_LOCKS_A, T2_LOCKS_B -> { statusPill.setText("ACQUIRING LOCKS"); statusPill.getStyleClass().add("badge-indigo"); }
            case CIRCULAR_WAIT -> { statusPill.setText("CIRCULAR WAIT"); statusPill.getStyleClass().add("badge-amber"); }
            case DETECTED_CYCLE -> { statusPill.setText("DEADLOCK DETECTED"); statusPill.getStyleClass().add("badge-rose"); }
            case VICTIM_INTERRUPTED -> { statusPill.setText("VICTIM T1 INTERRUPTED"); statusPill.getStyleClass().add("badge-amber"); }
            case RECOVERED -> { statusPill.setText("RECOVERED — T2 DONE"); statusPill.getStyleClass().add("badge-emerald"); }
            case PREVENTION_ORDERED -> { statusPill.setText("PREVENTED (A -> B)"); statusPill.getStyleClass().add("badge-cyan"); }
        }
        drawGraph(stage);
    }

    private void drawGraph(Stage stage) {
        canvas.getChildren().clear();

        // Fixed clean coordinates inside 640x225 virtual space
        double t1x = 120, t1y = 65;
        double t2x = 520, t2y = 160;
        double ax = 520, ay = 65;
        double bx = 120, by = 160;

        boolean t1HoldsA = stage == Stage.T1_LOCKS_A || stage == Stage.T2_LOCKS_B
                || stage == Stage.CIRCULAR_WAIT || stage == Stage.DETECTED_CYCLE;
        boolean t2HoldsB = stage == Stage.T2_LOCKS_B || stage == Stage.CIRCULAR_WAIT
                || stage == Stage.DETECTED_CYCLE || stage == Stage.VICTIM_INTERRUPTED;
        boolean t1WaitsB = stage == Stage.CIRCULAR_WAIT || stage == Stage.DETECTED_CYCLE;
        boolean t2WaitsA = stage == Stage.CIRCULAR_WAIT || stage == Stage.DETECTED_CYCLE;
        boolean t2HoldsBoth = stage == Stage.VICTIM_INTERRUPTED;
        boolean cycleAlert = stage == Stage.DETECTED_CYCLE || stage == Stage.CIRCULAR_WAIT;

        if (stage == Stage.PREVENTION_ORDERED) {
            drawArrow(ax - 55, ay, t1x + 42, t1y, Color.web("#10b981"), "T1 acquires A -> B", false);
            drawArrow(bx + 55, by, t2x - 42, t2y, Color.web("#06b6d4"), "T2 waits on A first (NO CYCLE)", true);
            drawArrow(t1x, t1y + 34, bx, by - 26, Color.web("#10b981"), "ordered", false);
        } else {
            // Resource A -> T1 (HOLDS)
            if (t1HoldsA) {
                drawArrow(ax - 56, ay, t1x + 42, t1y, Color.web("#10b981"), "HOLDS A", false);
            }
            // Resource B -> T2 (HOLDS)
            if (t2HoldsB) {
                drawArrow(bx + 56, by, t2x - 42, t2y, Color.web("#10b981"), "HOLDS B", false);
            }
            // T1 -> Resource B (WAITS FOR)
            if (t1WaitsB) {
                drawArrow(t1x, t1y + 34, bx, by - 26, Color.web("#f43f5e"), "WAITS B", true);
            }
            // T2 -> Resource A (WAITS FOR)
            if (t2WaitsA) {
                drawArrow(t2x, t2y - 34, ax, ay + 26, Color.web("#f43f5e"), "WAITS A", true);
            }
            // Victim released A -> T2 acquires A
            if (t2HoldsBoth) {
                drawArrow(ax, ay + 26, t2x, t2y - 34, Color.web("#34d399"), "A GRANTED", false);
            }
        }

        // Draw Nodes
        String t1Sub = switch (stage) {
            case VICTIM_INTERRUPTED -> "INTERRUPTED";
            case RECOVERED -> "ABORTED";
            case DETECTED_CYCLE -> "BLOCKED";
            case PREVENTION_ORDERED -> "A -> B DONE";
            default -> "Thread T1";
        };
        String t2Sub = switch (stage) {
            case RECOVERED -> "COMMITTED";
            case VICTIM_INTERRUPTED -> "ACQUIRING A";
            case DETECTED_CYCLE -> "BLOCKED";
            case PREVENTION_ORDERED -> "A -> B DONE";
            default -> "Thread T2";
        };

        Color t1Border = (stage == Stage.VICTIM_INTERRUPTED || stage == Stage.DETECTED_CYCLE)
                ? Color.web("#f43f5e")
                : (stage == Stage.PREVENTION_ORDERED ? Color.web("#10b981") : Color.web("#3b82f6"));
        Color t2Border = (stage == Stage.RECOVERED || stage == Stage.VICTIM_INTERRUPTED || stage == Stage.PREVENTION_ORDERED)
                ? Color.web("#10b981")
                : (stage == Stage.DETECTED_CYCLE ? Color.web("#f43f5e") : Color.web("#3b82f6"));

        drawThreadNode(t1x, t1y, "T1", t1Sub, t1Border);
        drawThreadNode(t2x, t2y, "T2", t2Sub, t2Border);
        drawResourceNode(ax, ay, "Resource A", cycleAlert ? Color.web("#f59e0b") : Color.web("#64748b"));
        drawResourceNode(bx, by, "Resource B", cycleAlert ? Color.web("#f59e0b") : Color.web("#64748b"));

        if (stage == Stage.DETECTED_CYCLE) {
            Label alert = new Label("CYCLE DETECTED BY ThreadMXBean: T1 -> B -> T2 -> A -> T1");
            alert.setStyle("-fx-background-color: #881337; -fx-text-fill: #fecdd3; -fx-padding: 4 10 4 10; "
                    + "-fx-background-radius: 6; -fx-font-weight: bold; -fx-font-size: 11px;");
            alert.setLayoutX(175);
            alert.setLayoutY(100);
            canvas.getChildren().add(alert);
        } else if (stage == Stage.RECOVERED) {
            Label ok = new Label("DEADLOCK RESOLVED: T1 released A -> T2 completed -> 0 hung threads");
            ok.setStyle("-fx-background-color: #064e3b; -fx-text-fill: #a7f3d0; -fx-padding: 4 10 4 10; "
                    + "-fx-background-radius: 6; -fx-font-weight: bold; -fx-font-size: 11px;");
            ok.setLayoutX(145);
            ok.setLayoutY(100);
            canvas.getChildren().add(ok);
        }
    }

    private void drawThreadNode(double cx, double cy, String title, String sub, Color border) {
        Circle circle = new Circle(34, Color.web("#132038"));
        circle.setStroke(border);
        circle.setStrokeWidth(2.6);

        Label l1 = new Label(title);
        l1.setStyle("-fx-text-fill: #f8fafc; -fx-font-weight: bold; -fx-font-size: 13px;");
        Label l2 = new Label(sub);
        l2.setStyle("-fx-text-fill: #94a3b8; -fx-font-size: 9px; -fx-font-weight: bold;");
        VBox text = new VBox(1, l1, l2);
        text.setAlignment(Pos.CENTER);

        StackPane sp = new StackPane(circle, text);
        sp.setLayoutX(cx - 34);
        sp.setLayoutY(cy - 34);
        canvas.getChildren().add(sp);
    }

    private void drawResourceNode(double cx, double cy, String title, Color border) {
        Rectangle rect = new Rectangle(112, 46, Color.web("#17243a"));
        rect.setArcWidth(12);
        rect.setArcHeight(12);
        rect.setStroke(border);
        rect.setStrokeWidth(2.2);

        Label lbl = new Label(title);
        lbl.setStyle("-fx-text-fill: #f8fafc; -fx-font-weight: bold; -fx-font-size: 11.5px;");
        StackPane sp = new StackPane(rect, lbl);
        sp.setLayoutX(cx - 56);
        sp.setLayoutY(cy - 23);
        canvas.getChildren().add(sp);
    }

    private void drawArrow(double x1, double y1, double x2, double y2, Color color, String labelText, boolean dashed) {
        Line line = new Line(x1, y1, x2, y2);
        line.setStroke(color);
        line.setStrokeWidth(2.4);
        if (dashed) {
            line.getStrokeDashArray().addAll(7.0, 5.0);
        }

        double angle = Math.atan2(y2 - y1, x2 - x1);
        double arrowLen = 10;
        double ax1 = x2 - arrowLen * Math.cos(angle - Math.PI / 6);
        double ay1 = y2 - arrowLen * Math.sin(angle - Math.PI / 6);
        double ax2 = x2 - arrowLen * Math.cos(angle + Math.PI / 6);
        double ay2 = y2 - arrowLen * Math.sin(angle + Math.PI / 6);
        Polygon head = new Polygon(x2, y2, ax1, ay1, ax2, ay2);
        head.setFill(color);

        Label lbl = new Label(labelText);
        lbl.setStyle("-fx-background-color: #0a101d; -fx-text-fill: " + toHex(color)
                + "; -fx-font-size: 10px; -fx-font-weight: bold; -fx-padding: 1 5 1 5;");
        lbl.setLayoutX((x1 + x2) / 2 - 36);
        lbl.setLayoutY((y1 + y2) / 2 - 10);

        canvas.getChildren().addAll(line, head, lbl);
    }

    private static String toHex(Color c) {
        return String.format("#%02x%02x%02x",
                (int) (c.getRed() * 255),
                (int) (c.getGreen() * 255),
                (int) (c.getBlue() * 255));
    }
}
