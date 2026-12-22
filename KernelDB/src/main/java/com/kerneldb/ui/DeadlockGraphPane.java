package com.kerneldb.ui;

import javafx.geometry.Pos;
import javafx.scene.control.Label;
import javafx.scene.effect.DropShadow;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.Pane;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.shape.Circle;
import javafx.scene.shape.Polygon;
import javafx.scene.shape.QuadCurve;
import javafx.scene.shape.Rectangle;

/**
 * Responsive bipartite Resource Allocation & Wait-For Graph bound to real KernelDB Student records.
 * Automatically centers and scales edge curves at any window width so labels never overlap or clip.
 */
public final class DeadlockGraphPane extends VBox {
    public record GraphState(
            String resALabel,
            String resBLabel,
            String resAShort,
            String resBShort,
            String ownerOfA,
            String ownerOfB,
            String t1WaitingFor,
            String t2WaitingFor,
            String t1SubLabel,
            String t2SubLabel,
            boolean deadlockCycle,
            boolean preventionMode,
            String badgeText,
            String badgeClass,
            String caption
    ) { }

    private final Pane canvas = new Pane();
    private final Label captionLabel = new Label();
    private final Label statusPill = UiTheme.badge("READY", "badge-muted");
    private GraphState lastState;

    public DeadlockGraphPane() {
        super(9);
        canvas.setPrefHeight(290);
        canvas.setMinHeight(290);
        canvas.setStyle("-fx-background-color: #070d18; -fx-border-color: #1f3150; -fx-border-width: 1; "
                + "-fx-border-radius: 10; -fx-background-radius: 10;");

        // Re-render responsively when pane width changes
        canvas.widthProperty().addListener((obs, oldW, newW) -> {
            if (lastState != null && newW.doubleValue() > 100) {
                redraw(lastState, newW.doubleValue());
            }
        });

        captionLabel.setWrapText(true);
        captionLabel.setMinHeight(Region.USE_PREF_SIZE);
        captionLabel.setStyle("-fx-text-fill: #dce6f5; -fx-font-size: 11.6px; -fx-font-weight: bold;");

        FlowPane legend = new FlowPane(8, 6,
                UiTheme.dotBadge("GREEN SOLID: Holds Row Lock (Record -> Worker)", "badge-emerald", "#10b981"),
                UiTheme.dotBadge("RED DASHED: Waiting For Lock (Worker -> Record)", "badge-rose", "#f43f5e"),
                UiTheme.dotBadge("CYAN DASHED: Ordered Wait (No Cycle)", "badge-cyan", "#22d3ee"),
                UiTheme.badge("CYCLE = DEADLOCK", "badge-amber")
        );
        legend.setAlignment(Pos.CENTER_LEFT);

        getChildren().addAll(
                UiTheme.toolbarRow(statusPill, captionLabel),
                legend,
                canvas
        );
    }

    public void render(GraphState st) {
        this.lastState = st;
        captionLabel.setText(st.caption());
        UiTheme.setBadge(statusPill, st.badgeText(), st.badgeClass());
        double w = canvas.getWidth() > 120 ? canvas.getWidth() : 880;
        redraw(st, w);
    }

    private void redraw(GraphState st, double w) {
        canvas.getChildren().clear();

        double h = 290;
        // Subtle engineering dot-grid background
        int step = 28;
        for (double gx = 20; gx < w - 12; gx += step) {
            for (double gy = 20; gy < h - 12; gy += step) {
                Circle dot = new Circle(gx, gy, 1.0, Color.web("#182742"));
                dot.setMouseTransparent(true);
                canvas.getChildren().add(dot);
            }
        }

        // Responsive column anchors centered symmetrically inside canvas
        double sidePad = Math.max(90, Math.min(180, w * 0.14));
        double resHalfW = 112;
        double workerR = 44;

        double t1x = sidePad;
        double t2x = sidePad;
        double ax = w - sidePad - 55;
        double bx = ax;

        if (ax - resHalfW - (t1x + workerR) < 180) {
            t1x = 75;
            t2x = 75;
            ax = Math.max(460, w - 140);
            bx = ax;
        }

        double t1y = 84;
        double t2y = 208;
        double ay = 84;
        double by = 208;

        double leftEdge = t1x + workerR + 4;
        double rightEdge = ax - resHalfW - 4;
        double midX = (leftEdge + rightEdge) / 2.0;

        // Column header labels
        addColumnLabel(t1x, 18, "CONCURRENT WORKERS");
        addColumnLabel(ax, 18, "DATABASE ROW LOCKS");

        // 1. HOLDS arrows (Record -> Worker, solid emerald)
        if ("T1".equals(st.ownerOfA())) {
            drawCurvedArrow(rightEdge, ay - 12, leftEdge, t1y - 12, midX, ay - 36,
                    Color.web("#10b981"), "HOLDS " + st.resAShort(), false, midX, ay - 36);
        } else if ("T2".equals(st.ownerOfA())) {
            drawCurvedArrow(rightEdge, ay + 12, leftEdge, t2y - 14, midX + 26, (ay + t2y) / 2.0 + 36,
                    Color.web("#10b981"), "T2 HOLDS " + st.resAShort(), false, midX + 55, (ay + t2y) / 2.0 + 26);
        }

        if ("T2".equals(st.ownerOfB())) {
            drawCurvedArrow(rightEdge, by + 12, leftEdge, t2y + 12, midX, by + 36,
                    Color.web("#10b981"), "HOLDS " + st.resBShort(), false, midX, by + 36);
        } else if ("T1".equals(st.ownerOfB())) {
            drawCurvedArrow(rightEdge, by - 12, leftEdge, t1y + 14, midX + 26, (by + t1y) / 2.0 - 36,
                    Color.web("#10b981"), "T1 HOLDS " + st.resBShort(), false, midX + 55, (by + t1y) / 2.0 - 26);
        }

        // 2. WAITS FOR arrows (Worker -> Record, dashed rose/cyan)
        Color waitColor = st.preventionMode() ? Color.web("#22d3ee") : Color.web("#f43f5e");
        if ("B".equals(st.t1WaitingFor())) {
            drawCurvedArrow(leftEdge, t1y + 14, rightEdge, by - 14, midX - 24, (t1y + by) / 2.0 - 34,
                    waitColor, "T1 WANTS " + st.resBShort(), true, midX - 58, (t1y + by) / 2.0 - 28);
        } else if ("A".equals(st.t1WaitingFor())) {
            drawCurvedArrow(leftEdge, t1y + 12, rightEdge, ay + 12, midX, t1y + 36,
                    waitColor, "T1 WANTS " + st.resAShort(), true, midX, t1y + 36);
        }

        if ("A".equals(st.t2WaitingFor())) {
            String lbl = st.preventionMode()
                    ? "T2 WAITS " + st.resAShort() + " (ORDERED)"
                    : "T2 WANTS " + st.resAShort();
            drawCurvedArrow(leftEdge, t2y - 14, rightEdge, ay + 14, midX - 24, (t2y + ay) / 2.0 + 34,
                    waitColor, lbl, true, midX - 58, (t2y + ay) / 2.0 + 28);
        } else if ("B".equals(st.t2WaitingFor())) {
            drawCurvedArrow(leftEdge, t2y - 12, rightEdge, by - 12, midX, t2y - 36,
                    waitColor, "T2 WANTS " + st.resBShort(), true, midX, t2y - 36);
        }

        // 3. Worker Nodes (Left)
        Color t1Border = st.deadlockCycle() ? Color.web("#f43f5e")
                : (st.t1WaitingFor() != null ? Color.web("#f59e0b")
                : ("T1".equals(st.ownerOfA()) || "T1".equals(st.ownerOfB()) ? Color.web("#10b981") : Color.web("#3b82f6")));
        Color t2Border = st.deadlockCycle() ? Color.web("#f43f5e")
                : (st.t2WaitingFor() != null ? Color.web("#f59e0b")
                : ("T2".equals(st.ownerOfA()) || "T2".equals(st.ownerOfB()) ? Color.web("#10b981") : Color.web("#3b82f6")));

        drawThreadNode(t1x, t1y, workerR, "T1", st.t1SubLabel(), t1Border, st.deadlockCycle());
        drawThreadNode(t2x, t2y, workerR, "T2", st.t2SubLabel(), t2Border, st.deadlockCycle());

        // 4. Record Lock Nodes (Right)
        String aStatus = st.ownerOfA() == null ? "LOCK: FREE" : "LOCKED BY " + st.ownerOfA();
        String bStatus = st.ownerOfB() == null ? "LOCK: FREE" : "LOCKED BY " + st.ownerOfB();
        Color aColor = st.deadlockCycle() ? Color.web("#f43f5e") : (st.ownerOfA() != null ? Color.web("#10b981") : Color.web("#4f6482"));
        Color bColor = st.deadlockCycle() ? Color.web("#f43f5e") : (st.ownerOfB() != null ? Color.web("#10b981") : Color.web("#4f6482"));
        drawResourceNode(ax, ay, resHalfW * 2, st.resALabel(), aStatus, aColor, st.deadlockCycle());
        drawResourceNode(bx, by, resHalfW * 2, st.resBLabel(), bStatus, bColor, st.deadlockCycle());

        // 5. Centered Cycle / Prevention Banner
        if (st.deadlockCycle() || st.preventionMode()) {
            boolean isCycle = st.deadlockCycle();
            Label banner = new Label(isCycle
                    ? "DEADLOCK CYCLE:  T1 -> " + st.resBShort() + " -> T2 -> " + st.resAShort() + " -> T1"
                    : "ORDERED LOCKING (" + st.resAShort() + " -> " + st.resBShort() + "):  NO CYCLE POSSIBLE");
            banner.setStyle(isCycle
                    ? "-fx-background-color: rgba(136,19,55,0.92); -fx-text-fill: #ffe4e6; -fx-border-color: #f43f5e; "
                    + "-fx-border-width: 1.5; -fx-border-radius: 999; -fx-background-radius: 999; -fx-padding: 5 14 5 14; "
                    + "-fx-font-weight: bold; -fx-font-size: 10.8px; -fx-effect: dropshadow(gaussian, rgba(244,63,94,0.45), 14, 0.2, 0, 0);"
                    : "-fx-background-color: rgba(22,78,99,0.92); -fx-text-fill: #cffafe; -fx-border-color: #22d3ee; "
                    + "-fx-border-width: 1.5; -fx-border-radius: 999; -fx-background-radius: 999; -fx-padding: 5 14 5 14; "
                    + "-fx-font-weight: bold; -fx-font-size: 10.8px; -fx-effect: dropshadow(gaussian, rgba(34,211,238,0.35), 12, 0.15, 0, 0);");
            StackPane centerHolder = new StackPane(banner);
            centerHolder.setPrefWidth(w);
            centerHolder.setLayoutX(0);
            centerHolder.setLayoutY(h / 2.0 - 15);
            centerHolder.setMouseTransparent(true);
            canvas.getChildren().add(centerHolder);
        }
    }

    private void addColumnLabel(double cx, double y, String text) {
        Label lbl = new Label(text);
        lbl.setStyle("-fx-text-fill: #5f7596; -fx-font-size: 9.5px; -fx-font-weight: bold;");
        lbl.setAlignment(Pos.CENTER);
        StackPane wrap = new StackPane(lbl);
        wrap.setPrefWidth(180);
        wrap.setLayoutX(cx - 90);
        wrap.setLayoutY(y);
        canvas.getChildren().add(wrap);
    }

    private void drawThreadNode(double cx, double cy, double r, String title, String sub, Color border, boolean glow) {
        Circle circle = new Circle(r, Color.web("#111d36"));
        circle.setStroke(border);
        circle.setStrokeWidth(2.8);
        circle.setEffect(new DropShadow(glow ? 18 : 10, border.deriveColor(0, 1, 1, glow ? 0.58 : 0.28)));

        Label l1 = new Label("Worker " + title);
        l1.setStyle("-fx-text-fill: #f8fafc; -fx-font-weight: bold; -fx-font-size: 11.5px;");
        Label l2 = new Label(sub == null ? "" : sub);
        l2.setStyle("-fx-text-fill: #9eb0c9; -fx-font-family: 'Cascadia Mono', 'Consolas', monospace; -fx-font-size: 8.6px; -fx-font-weight: bold;");
        l2.setWrapText(true);
        l2.setMaxWidth(r * 1.75);
        l2.setAlignment(Pos.CENTER);
        VBox text = new VBox(2, l1, l2);
        text.setAlignment(Pos.CENTER);

        StackPane sp = new StackPane(circle, text);
        sp.setLayoutX(cx - r);
        sp.setLayoutY(cy - r);
        canvas.getChildren().add(sp);
    }

    private void drawResourceNode(double cx, double cy, double width, String title, String ownerText, Color border, boolean glow) {
        double height = 62;
        Rectangle rect = new Rectangle(width, height, Color.web("#111d36"));
        rect.setArcWidth(14);
        rect.setArcHeight(14);
        rect.setStroke(border);
        rect.setStrokeWidth(2.4);
        rect.setEffect(new DropShadow(glow ? 18 : 10, border.deriveColor(0, 1, 1, glow ? 0.52 : 0.22)));

        Label l1 = new Label(title);
        l1.setStyle("-fx-text-fill: #f8fafc; -fx-font-weight: bold; -fx-font-size: 11.4px;");
        Label l2 = new Label(ownerText);
        l2.setStyle("-fx-text-fill: " + toHex(border.brighter()) + "; -fx-font-family: 'Cascadia Mono', 'Consolas', monospace; -fx-font-size: 9.4px; -fx-font-weight: bold;");
        VBox box = new VBox(3, l1, l2);
        box.setAlignment(Pos.CENTER);

        StackPane sp = new StackPane(rect, box);
        sp.setLayoutX(cx - width / 2.0);
        sp.setLayoutY(cy - height / 2.0);
        canvas.getChildren().add(sp);
    }

    private void drawCurvedArrow(double x1, double y1, double x2, double y2,
                                 double ctrlX, double ctrlY,
                                 Color color, String labelText, boolean dashed,
                                 double lblX, double lblY) {
        QuadCurve curve = new QuadCurve(x1, y1, ctrlX, ctrlY, x2, y2);
        curve.setFill(Color.TRANSPARENT);
        curve.setStroke(color);
        curve.setStrokeWidth(2.4);
        if (dashed) {
            curve.getStrokeDashArray().addAll(7.0, 5.0);
        }

        // Tangent at t = 1 along quadratic Bezier points from ctrl -> end
        double angle = Math.atan2(y2 - ctrlY, x2 - ctrlX);
        double arrowLen = 11;
        double ax1 = x2 - arrowLen * Math.cos(angle - Math.PI / 6);
        double ay1 = y2 - arrowLen * Math.sin(angle - Math.PI / 6);
        double ax2 = x2 - arrowLen * Math.cos(angle + Math.PI / 6);
        double ay2 = y2 - arrowLen * Math.sin(angle + Math.PI / 6);
        Polygon head = new Polygon(x2, y2, ax1, ay1, ax2, ay2);
        head.setFill(color);

        Label lbl = new Label(labelText);
        String hex = toHex(color);
        lbl.setStyle("-fx-background-color: #070d18; -fx-text-fill: " + hex
                + "; -fx-font-family: 'Cascadia Mono', 'Consolas', monospace; -fx-font-size: 9.2px; -fx-font-weight: bold; "
                + "-fx-padding: 1.5 6 1.5 6; -fx-border-color: " + hex + "aa; -fx-border-radius: 5; -fx-background-radius: 5;");
        StackPane pillWrap = new StackPane(lbl);
        pillWrap.setPrefWidth(160);
        pillWrap.setLayoutX(lblX - 80);
        pillWrap.setLayoutY(lblY - 9);
        pillWrap.setMouseTransparent(true);

        canvas.getChildren().addAll(curve, head, pillWrap);
    }

    private static String toHex(Color c) {
        return String.format("#%02x%02x%02x",
                (int) Math.round(Math.min(1, Math.max(0, c.getRed())) * 255),
                (int) Math.round(Math.min(1, Math.max(0, c.getGreen())) * 255),
                (int) Math.round(Math.min(1, Math.max(0, c.getBlue())) * 255));
    }
}
