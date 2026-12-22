package com.kerneldb.ui;

import javafx.beans.property.SimpleStringProperty;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

import java.util.function.Function;

/** Shared visual component factories for KernelDB's dark interactive dashboard. */
public final class UiTheme {
    private UiTheme() { }

    public static VBox card(String title, String subtitle, Node... children) {
        VBox box = new VBox(9);
        box.getStyleClass().add("kdb-card");
        if (title != null && !title.isBlank()) {
            Label titleLbl = new Label(title);
            titleLbl.getStyleClass().add("kdb-section-title");
            box.getChildren().add(titleLbl);
        }
        if (subtitle != null && !subtitle.isBlank()) {
            Label subLbl = new Label(subtitle);
            subLbl.getStyleClass().add("kdb-subtitle");
            subLbl.setWrapText(true);
            box.getChildren().add(subLbl);
        }
        if (children != null && children.length > 0) {
            box.getChildren().addAll(children);
        }
        return box;
    }

    public static VBox subCard(Node... children) {
        VBox box = new VBox(7, children);
        box.getStyleClass().add("kdb-sub-card");
        return box;
    }

    public static VBox kpiTile(String labelText, Label valueLabel, String accentHex) {
        Label lbl = new Label(labelText.toUpperCase());
        lbl.getStyleClass().add("kdb-kpi-label");
        valueLabel.getStyleClass().add("kdb-kpi-value");
        valueLabel.setStyle("-fx-text-fill: " + accentHex + ";");
        VBox tile = new VBox(3, lbl, valueLabel);
        tile.getStyleClass().add("kdb-kpi-card");
        tile.setMinWidth(135);
        HBox.setHgrow(tile, Priority.ALWAYS);
        return tile;
    }

    public static Label badge(String text, String styleClass) {
        Label lbl = new Label(text);
        lbl.getStyleClass().addAll("kdb-badge", styleClass);
        return lbl;
    }

    public static Button button(String text, String styleClass, Runnable action) {
        Button btn = new Button(text);
        if (styleClass != null && !styleClass.isBlank()) {
            btn.getStyleClass().add(styleClass);
        }
        if (action != null) {
            btn.setOnAction(e -> action.run());
        }
        return btn;
    }

    public static Region spacer() {
        Region r = new Region();
        HBox.setHgrow(r, Priority.ALWAYS);
        return r;
    }

    public static HBox toolbarRow(Node... nodes) {
        HBox row = new HBox(8, nodes);
        row.setAlignment(Pos.CENTER_LEFT);
        return row;
    }

    public static TextArea monospaceLog(int prefRows) {
        TextArea area = new TextArea();
        area.setEditable(false);
        area.setWrapText(true);
        area.setPrefRowCount(prefRows);
        area.setStyle("-fx-font-family: 'Consolas', 'Courier New', monospace; -fx-font-size: 11.5px;");
        return area;
    }

    public static <T> TableColumn<T, String> col(String title, Function<T, String> extractor, double prefWidth) {
        TableColumn<T, String> column = new TableColumn<>(title);
        column.setCellValueFactory(cell -> {
            String v = extractor.apply(cell.getValue());
            return new SimpleStringProperty(v == null ? "" : v);
        });
        column.setPrefWidth(prefWidth);
        return column;
    }

    public static <T> void configureTable(TableView<T> table, String emptyMessage, double prefHeight) {
        table.getStyleClass().add("kerneldb-table");
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        table.setPlaceholder(new Label(emptyMessage));
        if (prefHeight > 0) {
            table.setPrefHeight(prefHeight);
        }
    }

    public static VBox tabRoot(Node... children) {
        VBox root = new VBox(12, children);
        root.setPadding(new Insets(14));
        root.setStyle("-fx-background-color: #0a101d;");
        return root;
    }
}
