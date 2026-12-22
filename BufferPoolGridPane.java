package com.kerneldb.ui;

import com.kerneldb.storage.PageBufferManager;
import javafx.geometry.Pos;
import javafx.scene.control.Label;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

import java.util.List;
import java.util.Map;
import java.util.function.IntConsumer;

/**
 * Interactive 32-slot visual buffer pool grid.
 * Displays each resident 4 KB page frame with its relation color, access frequency,
 * next-victim marker, and last hit/miss highlight. Clicking any occupied frame inspects that page.
 */
public final class BufferPoolGridPane extends VBox {
    private static final int COLS = 8;
    private static final int SLOTS = PageBufferManager.DEFAULT_CAPACITY;

    private final GridPane grid = new GridPane();
    private final Label summaryBanner = new Label("Buffer pool empty (0 / 32 frames occupied).");
    private final IntConsumer onPageClicked;

    public BufferPoolGridPane(IntConsumer onPageClicked) {
        super(8);
        this.onPageClicked = onPageClicked;
        grid.setHgap(7);
        grid.setVgap(7);
        for (int c = 0; c < COLS; c++) {
            ColumnConstraints cc = new ColumnConstraints();
            cc.setPercentWidth(100.0 / COLS);
            cc.setHgrow(Priority.ALWAYS);
            grid.getColumnConstraints().add(cc);
        }

        HBox legend = new HBox(8,
                UiTheme.badge("STUDENT", "badge-indigo"),
                UiTheme.badge("COURSE", "badge-emerald"),
                UiTheme.badge("ENROLLMENT", "badge-amber"),
                UiTheme.badge("Next Victim", "badge-rose"),
                UiTheme.spacer(),
                summaryBanner
        );
        legend.setAlignment(Pos.CENTER_LEFT);
        summaryBanner.setStyle("-fx-text-fill: #94a3b8; -fx-font-size: 11.5px; -fx-font-weight: bold;");

        getChildren().addAll(legend, grid);
        render(List.of(), Map.of(), PageBufferManager.Policy.LRU, null, null, null);
    }

    public void render(List<PageBufferManager.FrameInfo> frames,
                       Map<Integer, String> pageTableMap,
                       PageBufferManager.Policy activePolicy,
                       Integer lastAccessedPage,
                       Boolean lastWasHit,
                       Integer lastEvictedPage) {
        grid.getChildren().clear();

        String lastEvent = "";
        if (lastAccessedPage != null && lastWasHit != null) {
            lastEvent = lastWasHit
                    ? " | Last: Page " + lastAccessedPage + " HIT"
                    : " | Last: Page " + lastAccessedPage + " MISS"
                    + (lastEvictedPage != null ? " (Evicted Page " + lastEvictedPage + ")" : "");
        }
        summaryBanner.setText("Policy: " + activePolicy + " | Occupied: " + frames.size() + " / " + SLOTS + lastEvent);

        boolean full = frames.size() >= SLOTS;

        for (int slot = 0; slot < SLOTS; slot++) {
            VBox tile = new VBox(2);
            tile.getStyleClass().add("buffer-slot");
            tile.setMinHeight(58);
            tile.setMaxWidth(Double.MAX_VALUE);

            if (slot < frames.size()) {
                PageBufferManager.FrameInfo info = frames.get(slot);
                int pageId = info.pageId();
                String table = pageTableMap.getOrDefault(pageId, "PAGE");
                String shortTable = switch (table) {
                    case "STUDENT" -> "STU";
                    case "COURSE" -> "CRS";
                    case "ENROLLMENT" -> "ENR";
                    default -> "PG";
                };
                switch (table) {
                    case "STUDENT" -> tile.getStyleClass().add("buffer-slot-student");
                    case "COURSE" -> tile.getStyleClass().add("buffer-slot-course");
                    case "ENROLLMENT" -> tile.getStyleClass().add("buffer-slot-enrollment");
                    default -> { }
                }

                boolean isNextVictim = (slot == 0 && full);
                if (isNextVictim) {
                    tile.getStyleClass().add("buffer-slot-victim");
                }
                if (lastAccessedPage != null && lastAccessedPage == pageId && lastWasHit != null) {
                    tile.getStyleClass().add(lastWasHit ? "buffer-slot-recent-hit" : "buffer-slot-recent-miss");
                }

                Label top = new Label("P" + pageId + "  [" + shortTable + "]");
                top.setStyle("-fx-text-fill: #f8fafc; -fx-font-weight: bold; -fx-font-size: 11.5px;");

                String metaText = isNextVictim
                        ? "VICTIM • x" + info.accessCount()
                        : "#" + (slot + 1) + " • x" + info.accessCount();
                Label meta = new Label(metaText);
                meta.setStyle(isNextVictim
                        ? "-fx-text-fill: #fda4af; -fx-font-size: 10px; -fx-font-weight: bold;"
                        : "-fx-text-fill: #94a3b8; -fx-font-size: 10px;");

                tile.getChildren().addAll(top, meta);
                Tooltip.install(tile, new Tooltip(
                        "Frame Slot #" + (slot + 1) + " -> Page " + pageId + " (" + table + ")\n"
                                + "Loaded order: #" + info.loadedOrder()
                                + " | Last used: #" + info.lastUsedOrder()
                                + " | Hits/Accesses: " + info.accessCount()
                                + (isNextVictim ? "\nNEXT EVICTION VICTIM under " + activePolicy : "")
                                + "\nClick to inspect this 4 KB page below."));

                tile.setOnMouseClicked(e -> {
                    if (onPageClicked != null) onPageClicked.accept(pageId);
                });
            } else {
                Label emptyId = new Label("Slot " + (slot + 1));
                emptyId.setStyle("-fx-text-fill: #475569; -fx-font-size: 10.5px; -fx-font-weight: bold;");
                Label free = new Label("FREE");
                free.setStyle("-fx-text-fill: #334155; -fx-font-size: 9.5px;");
                tile.getChildren().addAll(emptyId, free);
            }

            grid.add(tile, slot % COLS, slot / COLS);
        }
    }
}
