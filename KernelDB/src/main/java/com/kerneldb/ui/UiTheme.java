package com.kerneldb.ui;

import javafx.application.Platform;
import javafx.beans.binding.Bindings;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.chart.BarChart;
import javafx.scene.chart.XYChart;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.Tooltip;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.shape.Circle;
import javafx.scene.shape.SVGPath;
import javafx.util.Callback;
import javafx.util.Duration;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.function.Function;

/**
 * Shared visual component factories, vector icons, rich event logs, and table renderers
 * for KernelDB's Obsidian & Electric Slate interactive desktop studio.
 */
public final class UiTheme {
    private static final DateTimeFormatter LOG_TIME_FMT = DateTimeFormatter.ofPattern("HH:mm:ss");

    // Clean 24x24 vector SVG icon paths (consistent crisp rendering on every OS)
    public static final String ICON_DATABASE  = "M12 3C7.03 3 3 4.79 3 7v10c0 2.21 4.03 4 9 4s9-1.79 9-4V7c0-2.21-4.03-4-9-4zm0 2c4.15 0 7 1.38 7 2s-2.85 2-7 2-7-1.38-7-2 2.85-2 7-2zm0 14c-4.15 0-7-1.38-7-2v-2.22C6.8 15.56 9.31 16 12 16s5.2-.44 7-1.22V17c0 .62-2.85 2-7 2zm0-5c-4.15 0-7-1.38-7-2V9.78C6.8 10.56 9.31 11 12 11s5.2-.44 7-1.22V12c0 .62-2.85 2-7 2z";
    public static final String ICON_PAGES     = "M4 4h7v7H4V4zm9 0h7v7h-7V4zM4 13h7v7H4v-7zm9 0h7v7h-7v-7z";
    public static final String ICON_JOIN      = "M9 6a6 6 0 1 0 0 12 6 6 0 0 0 0-12zm6 0a6 6 0 1 0 0 12 6 6 0 0 0 0-12z";
    public static final String ICON_SHIELD    = "M12 2L4 5v6.09c0 5.05 3.41 9.76 8 10.91 4.59-1.15 8-5.86 8-10.91V5l-8-3zm-1.1 14l-3.4-3.4 1.4-1.4 2 2 4.6-4.6 1.4 1.4-6 6z";
    public static final String ICON_THREADS   = "M4 6h16v2H4V6zm0 5h10v2H4v-2zm12 0h4v2h-4v-2zM4 16h16v2H4v-2z";
    public static final String ICON_ALGO      = "M9 3v2H5v4H3v2h2v2H3v2h2v4h4v2h2v-2h2v2h2v-2h4v-4h2v-2h-2v-2h2V9h-2V5h-4V3h-2v2h-2V3H9zm8 14H7V7h10v10zM9 9h6v6H9V9z";
    public static final String ICON_WAL       = "M3 17h4v4H3v-4zm7-6h4v10h-4V11zm7-8h4v18h-4V3z";
    public static final String ICON_REFRESH   = "M17.65 6.35A7.96 7.96 0 0 0 12 4a8 8 0 1 0 7.75 10h-2.1A6 6 0 1 1 12 6c1.66 0 3.14.69 4.22 1.78L13 11h7V4l-2.35 2.35z";
    public static final String ICON_RESET     = "M12 5V1L7 6l5 5V7c3.31 0 6 2.69 6 6a6 6 0 0 1-6 6 6 6 0 0 1-5.65-4H4.26A8 8 0 0 0 12 21a8 8 0 0 0 0-16z";
    public static final String ICON_SEARCH    = "M15.5 14h-.79l-.28-.27A6.47 6.47 0 0 0 16 9.5 6.5 6.5 0 1 0 9.5 16c1.61 0 3.09-.59 4.23-1.57l.27.28v.79l5 4.99L20.49 19l-4.99-5zm-6 0C7.01 14 5 11.99 5 9.5S7.01 5 9.5 5 14 7.01 14 9.5 11.99 14 9.5 14z";
    public static final String ICON_CLOSE     = "M19 6.41L17.59 5 12 10.59 6.41 5 5 6.41 10.59 12 5 17.59 6.41 19 12 13.41 17.59 19 19 17.59 13.41 12z";
    public static final String ICON_COPY      = "M16 1H4a2 2 0 0 0-2 2v14h2V3h12V1zm3 4H8a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h11a2 2 0 0 0 2-2V7a2 2 0 0 0-2-2zm0 16H8V7h11v14z";
    public static final String ICON_TRASH     = "M6 19a2 2 0 0 0 2 2h8a2 2 0 0 0 2-2V7H6v12zM19 4h-3.5l-1-1h-5l-1 1H5v2h14V4z";
    public static final String ICON_PLAY      = "M8 5v14l11-7z";
    public static final String ICON_PAUSE     = "M6 19h4V5H6v14zm8-14v14h4V5h-4z";
    public static final String ICON_BOLT      = "M11 21h-1l1-7H7.5c-.58 0-.57-.32-.38-.66l.19-.34L13 3h1l-1 7h3.5c.49 0 .56.33.47.51l-.07.15L11 21z";
    public static final String ICON_DOWNLOAD  = "M5 20h14v-2H5v2zm7-18l-5.5 5.5 1.41 1.41L11 5.83V16h2V5.83l3.09 3.09 1.41-1.41L12 2z";

    private UiTheme() { }

    public static Node icon(String svgPath, double size, String colorHex) {
        SVGPath path = new SVGPath();
        path.setContent(svgPath);
        path.setFill(Color.web(colorHex));
        double scale = size / 24.0;
        path.setScaleX(scale);
        path.setScaleY(scale);
        StackPane wrap = new StackPane(path);
        wrap.setMinSize(size, size);
        wrap.setPrefSize(size, size);
        wrap.setMaxSize(size, size);
        return wrap;
    }

    public static VBox card(String title, String subtitle, Node... children) {
        return buildCard(null, title, subtitle, null, children);
    }

    public static VBox accentCard(String accentClass, String title, String subtitle, Node... children) {
        return buildCard(accentClass, title, subtitle, null, children);
    }

    public static VBox cardWithHeaderRight(String title, String subtitle, Node rightHeaderNode, Node... children) {
        return buildCard(null, title, subtitle, rightHeaderNode, children);
    }

    private static VBox buildCard(String accentClass, String title, String subtitle, Node rightHeaderNode, Node... children) {
        VBox box = new VBox(10);
        box.getStyleClass().add("kdb-card");
        if (accentClass != null && !accentClass.isBlank()) {
            box.getStyleClass().add(accentClass);
        }
        if ((title != null && !title.isBlank()) || rightHeaderNode != null) {
            VBox titles = new VBox(2);
            if (title != null && !title.isBlank()) {
                Label titleLbl = new Label(title);
                titleLbl.getStyleClass().add("kdb-section-title");
                titleLbl.setWrapText(true);
                titleLbl.setMinHeight(Region.USE_PREF_SIZE);
                titles.getChildren().add(titleLbl);
            }
            if (subtitle != null && !subtitle.isBlank()) {
                Label subLbl = new Label(subtitle);
                subLbl.getStyleClass().add("kdb-subtitle");
                subLbl.setWrapText(true);
                subLbl.setMinHeight(Region.USE_PREF_SIZE);
                titles.getChildren().add(subLbl);
            }
            HBox.setHgrow(titles, Priority.ALWAYS);
            if (rightHeaderNode != null) {
                HBox header = new HBox(10, titles, rightHeaderNode);
                header.setAlignment(Pos.CENTER_LEFT);
                box.getChildren().add(header);
            } else {
                box.getChildren().add(titles);
            }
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

    public static VBox accentSubCard(String accentClass, Node... children) {
        VBox box = subCard(children);
        if (accentClass != null && !accentClass.isBlank()) {
            box.getStyleClass().add(accentClass);
        }
        return box;
    }

    public static VBox kpiTile(String labelText, Label valueLabel, String accentHex) {
        return kpiTile(labelText, valueLabel, accentHex, null);
    }

    public static VBox kpiTile(String labelText, Label valueLabel, String accentHex, String hintText) {
        Label lbl = new Label(labelText.toUpperCase());
        lbl.getStyleClass().add("kdb-kpi-label");

        Region dot = new Region();
        dot.setMinSize(6, 6);
        dot.setPrefSize(6, 6);
        dot.setMaxSize(6, 6);
        dot.setStyle("-fx-background-color: " + accentHex + "; -fx-background-radius: 999;");

        HBox top = new HBox(6, dot, lbl);
        top.setAlignment(Pos.CENTER_LEFT);

        valueLabel.getStyleClass().add("kdb-kpi-value");
        valueLabel.setStyle("-fx-text-fill: " + accentHex + ";");

        VBox tile = new VBox(3, top, valueLabel);
        if (hintText != null && !hintText.isBlank()) {
            Label hint = new Label(hintText);
            hint.getStyleClass().add("kdb-kpi-hint");
            tile.getChildren().add(hint);
        }
        tile.getStyleClass().add("kdb-kpi-card");
        tile.setStyle("-fx-border-color: " + accentHex + "55 #213352 #213352 #213352; -fx-border-width: 2 1 1 1;");
        tile.setMinWidth(104);
        HBox.setHgrow(tile, Priority.ALWAYS);
        return tile;
    }

    public static Label badge(String text, String styleClass) {
        Label lbl = new Label(text);
        lbl.getStyleClass().addAll("kdb-badge", styleClass);
        return lbl;
    }

    public static void setBadge(Label lbl, String text, String styleClass) {
        lbl.getStyleClass().removeAll(
                "badge-indigo", "badge-emerald", "badge-amber",
                "badge-rose", "badge-cyan", "badge-violet", "badge-muted");
        lbl.setText(text);
        lbl.getStyleClass().add(styleClass);
    }

    public static Label dotBadge(String text, String styleClass, String dotHex) {
        Label lbl = badge(text, styleClass);
        Circle dot = new Circle(3.2, Color.web(dotHex));
        lbl.setGraphic(dot);
        lbl.setGraphicTextGap(5);
        return lbl;
    }

    public static Label fieldLabel(String text) {
        Label l = new Label(text);
        l.getStyleClass().add("kdb-field-label");
        return l;
    }

    public static Label eyebrow(String text) {
        Label l = new Label(text.toUpperCase());
        l.getStyleClass().add("kdb-eyebrow");
        return l;
    }

    public static Button button(String text, String styleClass, Runnable action) {
        Button btn = new Button(text);
        if (styleClass != null && !styleClass.isBlank()) {
            for (String cls : styleClass.split("\\s+")) {
                if (!cls.isBlank()) btn.getStyleClass().add(cls);
            }
        }
        if (action != null) {
            btn.setOnAction(e -> action.run());
        }
        return btn;
    }

    public static Button iconButton(String text, String svgPath, String iconColor, String styleClass, Runnable action) {
        Button btn = button(text, styleClass, action);
        btn.setGraphic(icon(svgPath, 13, iconColor));
        btn.setGraphicTextGap(6);
        return btn;
    }

    public static Tooltip tooltip(String text) {
        Tooltip tip = new Tooltip(text);
        tip.setShowDelay(Duration.millis(250));
        tip.setWrapText(true);
        tip.setMaxWidth(340);
        return tip;
    }

    public static Region spacer() {
        Region r = new Region();
        HBox.setHgrow(r, Priority.ALWAYS);
        return r;
    }

    public static Region vSpacer() {
        Region r = new Region();
        VBox.setVgrow(r, Priority.ALWAYS);
        return r;
    }

    public static HBox toolbarRow(Node... nodes) {
        HBox row = new HBox(8, nodes);
        row.setAlignment(Pos.CENTER_LEFT);
        return row;
    }

    public static FlowPane wrapRow(Node... nodes) {
        FlowPane fp = new FlowPane(8, 8, nodes);
        fp.setAlignment(Pos.CENTER_LEFT);
        return fp;
    }

    public static HBox clearableSearch(TextField field, String promptText) {
        field.setPromptText(promptText);
        Button clearBtn = button("", "btn-ghost btn-small", field::clear);
        clearBtn.setGraphic(icon(ICON_CLOSE, 11, "#7f94b2"));
        clearBtn.setTooltip(tooltip("Clear filter"));
        clearBtn.visibleProperty().bind(field.textProperty().isNotEmpty());
        clearBtn.managedProperty().bind(field.textProperty().isNotEmpty());

        Node searchGlyph = icon(ICON_SEARCH, 13, "#647b99");
        HBox.setHgrow(field, Priority.ALWAYS);
        HBox box = new HBox(4, searchGlyph, field, clearBtn);
        box.setAlignment(Pos.CENTER_LEFT);
        box.getStyleClass().add("kdb-search-box");
        field.focusedProperty().addListener((obs, o, focused) -> {
            if (focused) {
                if (!box.getStyleClass().contains("kdb-search-box-focused")) {
                    box.getStyleClass().add("kdb-search-box-focused");
                }
            } else {
                box.getStyleClass().remove("kdb-search-box-focused");
            }
        });
        return box;
    }

    public static TextArea monospaceLog(int prefRows) {
        TextArea area = new TextArea();
        area.setEditable(false);
        area.setWrapText(true);
        area.setPrefRowCount(prefRows);
        area.getStyleClass().add("kdb-mono");
        area.setStyle("-fx-font-size: 11.2px;");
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
        Label placeholder = new Label(emptyMessage);
        placeholder.setWrapText(true);
        placeholder.setPadding(new Insets(12));
        table.setPlaceholder(placeholder);
        if (prefHeight > 0) {
            table.setPrefHeight(prefHeight);
        }
    }

    /** Crisp pill-badge table cell renderer for categorical status/relation/action columns. */
    public static <T> Callback<TableColumn<T, String>, TableCell<T, String>> pillCellFactory(
            Function<String, String> badgeClassResolver) {
        return col -> new TableCell<>() {
            private final Label pill = new Label();
            {
                pill.getStyleClass().add("kdb-cell-pill");
                setAlignment(Pos.CENTER_LEFT);
            }

            @Override
            protected void updateItem(String item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null || item.isBlank()) {
                    setGraphic(null);
                    setText(null);
                } else {
                    pill.getStyleClass().removeAll(
                            "badge-indigo", "badge-emerald", "badge-amber",
                            "badge-rose", "badge-cyan", "badge-violet", "badge-muted");
                    pill.setText(item);
                    pill.getStyleClass().add(badgeClassResolver.apply(item));
                    setGraphic(pill);
                    setText(null);
                }
            }
        };
    }

    /** Renders a compact horizontal capacity meter inside a table column (e.g. used bytes / 4096 B). */
    public static <T> Callback<TableColumn<T, String>, TableCell<T, String>> byteMeterCellFactory(int maxBytes) {
        return col -> new TableCell<>() {
            private final ProgressBar bar = new ProgressBar(0);
            private final Label txt = new Label();
            private final VBox box = new VBox(2, txt, bar);
            {
                bar.setMaxWidth(Double.MAX_VALUE);
                bar.setPrefHeight(5);
                bar.setMinHeight(5);
                bar.setMaxHeight(5);
                txt.setStyle("-fx-font-family: 'Cascadia Mono', 'Consolas', monospace; -fx-font-size: 10px; -fx-text-fill: #cbd5e1;");
                box.setAlignment(Pos.CENTER_LEFT);
            }

            @Override
            protected void updateItem(String item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setGraphic(null);
                    setText(null);
                } else {
                    int used = 0;
                    try { used = Integer.parseInt(item.trim()); } catch (NumberFormatException ignored) { }
                    double frac = Math.min(1.0, Math.max(0.0, used / (double) maxBytes));
                    bar.setProgress(frac);
                    bar.getStyleClass().removeAll("progress-emerald", "progress-amber", "progress-rose", "progress-cyan");
                    bar.getStyleClass().add(frac > 0.85 ? "progress-amber" : "progress-cyan");
                    txt.setText(used + " / " + maxBytes + " B (" + (int) Math.round(frac * 100) + "%)");
                    setGraphic(box);
                    setText(null);
                }
            }
        };
    }

    /** Installs interactive hover tooltips on every bar of a BarChart (called after populating series). */
    public static void installBarTooltips(BarChart<String, Number> chart, String unitSuffix) {
        Platform.runLater(() -> {
            for (XYChart.Series<String, Number> series : chart.getData()) {
                for (XYChart.Data<String, Number> d : series.getData()) {
                    Node node = d.getNode();
                    if (node == null) continue;
                    String formattedVal = (d.getYValue() instanceof Double dv)
                            ? String.format("%.2f", dv)
                            : String.valueOf(d.getYValue());
                    String text = (series.getName() != null ? series.getName() + "\n" : "")
                            + d.getXValue() + ": " + formattedVal + (unitSuffix.isEmpty() ? "" : " " + unitSuffix);
                    Tooltip.install(node, tooltip(text));
                    node.setOnMouseEntered(e -> node.setStyle("-fx-opacity: 0.86;"));
                    node.setOnMouseExited(e -> node.setStyle(""));
                }
            }
        });
    }

    public static VBox tabRoot(Node... children) {
        VBox root = new VBox(12, children);
        root.setPadding(new Insets(14, 16, 18, 16));
        root.setStyle("-fx-background-color: #080e1a;");
        return root;
    }

    /**
     * Reusable color-coded event log viewer with timestamp, semantic tag badge,
     * entry counter, copy-all button, and clear button.
     */
    public static final class EventLogPane extends VBox {
        public record Entry(String time, String tag, String badgeClass, String message) {
            String formatPlain() {
                return "[" + time + "] [" + tag + "] " + message;
            }
        }

        private final ObservableList<Entry> entries = FXCollections.observableArrayList();
        private final ListView<Entry> listView = new ListView<>(entries);
        private final Label countBadge = badge("0 events", "badge-muted");
        private final int maxEntries = 250;

        public EventLogPane(double prefHeight) {
            super(7);
            listView.getStyleClass().add("kdb-event-log");
            listView.setPrefHeight(prefHeight);
            listView.setMinHeight(110);
            Label empty = new Label("No events recorded yet. Trigger an action above to see live execution output.");
            empty.setStyle("-fx-text-fill: #647b99; -fx-font-size: 11px;");
            listView.setPlaceholder(empty);

            listView.setCellFactory(lv -> new ListCell<>() {
                private final Label timeLbl = new Label();
                private final Label tagLbl = new Label();
                private final Label msgLbl = new Label();
                private final HBox row = new HBox(8, timeLbl, tagLbl, msgLbl);
                {
                    timeLbl.setStyle("-fx-font-family: 'Cascadia Mono', 'Consolas', monospace; -fx-font-size: 10.3px; -fx-text-fill: #647b99;");
                    timeLbl.setMinWidth(Region.USE_PREF_SIZE);
                    tagLbl.getStyleClass().add("kdb-cell-pill");
                    tagLbl.setMinWidth(Region.USE_PREF_SIZE);
                    msgLbl.setWrapText(true);
                    msgLbl.setStyle("-fx-font-family: 'Cascadia Mono', 'Consolas', monospace; -fx-font-size: 11px; -fx-text-fill: #dce6f5;");
                    HBox.setHgrow(msgLbl, Priority.ALWAYS);
                    row.setAlignment(Pos.TOP_LEFT);
                    msgLbl.maxWidthProperty().bind(Bindings.max(120, lv.widthProperty().subtract(175)));
                }

                @Override
                protected void updateItem(Entry item, boolean empty) {
                    super.updateItem(item, empty);
                    if (empty || item == null) {
                        setGraphic(null);
                        setText(null);
                    } else {
                        timeLbl.setText(item.time());
                        tagLbl.getStyleClass().removeAll(
                                "badge-indigo", "badge-emerald", "badge-amber",
                                "badge-rose", "badge-cyan", "badge-violet", "badge-muted");
                        tagLbl.setText(item.tag());
                        tagLbl.getStyleClass().add(item.badgeClass());
                        msgLbl.setText(item.message());
                        setGraphic(row);
                        setText(null);
                    }
                }
            });

            Button copyBtn = iconButton("Copy", ICON_COPY, "#94a3b8", "btn-ghost btn-small", this::copyAll);
            Button clearBtn = iconButton("Clear", ICON_TRASH, "#94a3b8", "btn-ghost btn-small", this::clear);

            HBox header = toolbarRow(eyebrow("Live Execution Trace"), countBadge, spacer(), copyBtn, clearBtn);
            getChildren().addAll(header, listView);
        }

        public void log(String tag, String badgeClass, String message) {
            Runnable append = () -> {
                entries.add(new Entry(LocalTime.now().format(LOG_TIME_FMT), tag, badgeClass, message));
                if (entries.size() > maxEntries) {
                    entries.remove(0);
                }
                countBadge.setText(entries.size() + (entries.size() == 1 ? " event" : " events"));
                listView.scrollTo(entries.size() - 1);
            };
            if (Platform.isFxApplicationThread()) append.run();
            else Platform.runLater(append);
        }

        public void info(String message)    { log("INFO", "badge-indigo", message); }
        public void pass(String message)    { log("PASS", "badge-emerald", message); }
        public void commit(String message)  { log("COMMIT", "badge-emerald", message); }
        public void stage(String message)   { log("STAGE", "badge-amber", message); }
        public void warn(String message)    { log("WARN", "badge-amber", message); }
        public void error(String message)   { log("REJECT", "badge-rose", message); }
        public void read(String message)    { log("READ", "badge-cyan", message); }
        public void system(String message)  { log("SYS", "badge-violet", message); }

        public void clear() {
            entries.clear();
            countBadge.setText("0 events");
        }

        private void copyAll() {
            StringBuilder sb = new StringBuilder();
            for (Entry e : entries) {
                sb.append(e.formatPlain()).append('\n');
            }
            ClipboardContent content = new ClipboardContent();
            content.putString(sb.toString());
            Clipboard.getSystemClipboard().setContent(content);
        }
    }
}
