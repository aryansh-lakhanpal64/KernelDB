package com.kerneldb.ui;

import com.kerneldb.storage.PageBufferManager;
import javafx.geometry.Pos;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

import java.util.List;
import java.util.Map;
import java.util.function.IntConsumer;

/**
 * Interactive 32-slot visual buffer pool grid (8 x 4).
 * Displays each resident 4 KB page frame with relation color strip, access frequency,
 * non-conflicting VICTIM pill, HIT/MISS highlight glow, selected-frame ring, and utilization bar.
 */
public final class BufferPoolGridPane extends VBox {
    private static final int COLS = 8;
    private static final int SLOTS = PageBufferManager.DEFAULT_CAPACITY;

    private final GridPane grid = new GridPane();
    private final ProgressBar utilizationBar = new ProgressBar(0);
    private final Label utilizationLabel = new Label("0 / 32 frames (0%)");
    private final Label policyBadge = UiTheme.badge("LRU", "badge-cyan");
    private final Label lastEventBadge = UiTheme.badge("IDLE", "badge-muted");
    private final IntConsumer onPageClicked;

    private Integer selectedPageId = null;

    public BufferPoolGridPane(IntConsumer onPageClicked) {
        super(10);
        this.onPageClicked = onPageClicked;
        grid.setHgap(8);
        grid.setVgap(8);
        for (int c = 0; c < COLS; c++) {
            ColumnConstraints cc = new ColumnConstraints();
            cc.setPercentWidth(100.0 / COLS);
            cc.setHgrow(Priority.ALWAYS);
            grid.getColumnConstraints().add(cc);
        }

        utilizationBar.setPrefWidth(150);
        utilizationBar.getStyleClass().add("progress-violet");
        utilizationLabel.setStyle("-fx-font-family: 'Cascadia Mono', 'Consolas', monospace; -fx-font-size: 11px; -fx-text-fill: #cbd5e1; -fx-font-weight: bold;");

        HBox statusStrip = UiTheme.toolbarRow(
                policyBadge,
                new Label("Pool Fill:"),
                utilizationBar,
                utilizationLabel,
                UiTheme.spacer(),
                lastEventBadge
        );

        FlowPane legend = new FlowPane(7, 6,
                UiTheme.dotBadge("STUDENT", "badge-indigo", "#3b82f6"),
                UiTheme.dotBadge("COURSE", "badge-emerald", "#10b981"),
                UiTheme.dotBadge("ENROLLMENT", "badge-amber", "#f59e0b"),
                UiTheme.badge("NEXT VICTIM", "badge-rose"),
                UiTheme.badge("LAST HIT", "badge-emerald"),
                UiTheme.badge("LAST MISS", "badge-amber")
        );
        legend.setAlignment(Pos.CENTER_LEFT);

        getChildren().addAll(statusStrip, legend, grid);
        render(List.of(), Map.of(), PageBufferManager.Policy.LRU, null, null, null);
    }

    public void setSelectedPage(Integer pageId) {
        this.selectedPageId = pageId;
    }

    public void render(List<PageBufferManager.FrameInfo> frames,
                       Map<Integer, String> pageTableMap,
                       PageBufferManager.Policy activePolicy,
                       Integer lastAccessedPage,
                       Boolean lastWasHit,
                       Integer lastEvictedPage) {
        grid.getChildren().clear();

        double fillPct = frames.size() / (double) SLOTS;
        utilizationBar.setProgress(fillPct);
        utilizationLabel.setText(String.format("%d / %d frames (%d%%)", frames.size(), SLOTS, Math.round(fillPct * 100)));
        utilizationBar.getStyleClass().removeAll("progress-violet", "progress-amber", "progress-emerald");
        utilizationBar.getStyleClass().add(fillPct >= 1.0 ? "progress-amber" : (fillPct > 0.5 ? "progress-violet" : "progress-emerald"));

        UiTheme.setBadge(policyBadge, "POLICY: " + activePolicy, "badge-cyan");

        if (lastAccessedPage != null && lastWasHit != null) {
            if (lastWasHit) {
                UiTheme.setBadge(lastEventBadge, "LAST: P" + lastAccessedPage + " HIT", "badge-emerald");
            } else {
                String ev = lastEvictedPage != null ? " (EVICT P" + lastEvictedPage + ")" : "";
                UiTheme.setBadge(lastEventBadge, "LAST: P" + lastAccessedPage + " MISS" + ev, "badge-amber");
            }
        } else {
            UiTheme.setBadge(lastEventBadge, "NO REQUESTS YET", "badge-muted");
        }

        boolean full = frames.size() >= SLOTS;

        for (int slot = 0; slot < SLOTS; slot++) {
            VBox tile = new VBox(3);
            tile.getStyleClass().add("buffer-slot");
            tile.setMinHeight(64);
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
                String tagColor = switch (table) {
                    case "STUDENT" -> "#60a5fa";
                    case "COURSE" -> "#34d399";
                    case "ENROLLMENT" -> "#fbbf24";
                    default -> "#94a3b8";
                };

                tile.getStyleClass().add("buffer-slot-occupied");
                switch (table) {
                    case "STUDENT" -> tile.getStyleClass().add("buffer-slot-student");
                    case "COURSE" -> tile.getStyleClass().add("buffer-slot-course");
                    case "ENROLLMENT" -> tile.getStyleClass().add("buffer-slot-enrollment");
                    default -> { }
                }

                boolean isNextVictim = (slot == 0 && full);
                boolean isLastHit = lastAccessedPage != null && lastAccessedPage == pageId && Boolean.TRUE.equals(lastWasHit);
                boolean isLastMiss = lastAccessedPage != null && lastAccessedPage == pageId && Boolean.FALSE.equals(lastWasHit);
                boolean isSelected = selectedPageId != null && selectedPageId == pageId;

                if (isLastHit) tile.getStyleClass().add("buffer-slot-recent-hit");
                else if (isLastMiss) tile.getStyleClass().add("buffer-slot-recent-miss");
                else if (isNextVictim) tile.getStyleClass().add("buffer-slot-victim");
                else if (isSelected) tile.getStyleClass().add("buffer-slot-selected");

                Label pageLbl = new Label("P" + pageId);
                pageLbl.setStyle("-fx-text-fill: #f8fafc; -fx-font-family: 'Cascadia Mono', 'Consolas', monospace; -fx-font-weight: bold; -fx-font-size: 12.5px;");

                Label relTag = new Label(shortTable);
                relTag.setStyle("-fx-text-fill: " + tagColor + "; -fx-font-size: 9.2px; -fx-font-weight: bold; "
                        + "-fx-background-color: rgba(8, 14, 26, 0.55); -fx-background-radius: 4; -fx-padding: 1 4 1 4;");

                HBox topRow = new HBox(4, pageLbl, UiTheme.spacer(), relTag);
                topRow.setAlignment(Pos.CENTER_LEFT);

                // Non-conflicting status tag line (shows VICTIM even if also last accessed!)
                HBox bottomRow = new HBox(4);
                bottomRow.setAlignment(Pos.CENTER_LEFT);

                Label meta = new Label("#" + (slot + 1) + " • x" + info.accessCount());
                meta.setStyle("-fx-font-family: 'Cascadia Mono', 'Consolas', monospace; -fx-text-fill: #94a3b8; -fx-font-size: 9.6px;");
                bottomRow.getChildren().add(meta);
                bottomRow.getChildren().add(UiTheme.spacer());

                if (isNextVictim) {
                    Label vic = new Label("VICTIM");
                    vic.setStyle("-fx-background-color: rgba(244,63,94,0.28); -fx-text-fill: #fda4af; -fx-font-size: 8.2px; -fx-font-weight: bold; -fx-padding: 0.5 4 0.5 4; -fx-background-radius: 4;");
                    bottomRow.getChildren().add(vic);
                } else if (isLastHit) {
                    Label hit = new Label("HIT");
                    hit.setStyle("-fx-background-color: rgba(16,185,129,0.28); -fx-text-fill: #6ee7b7; -fx-font-size: 8.2px; -fx-font-weight: bold; -fx-padding: 0.5 4 0.5 4; -fx-background-radius: 4;");
                    bottomRow.getChildren().add(hit);
                } else if (isLastMiss) {
                    Label miss = new Label("MISS");
                    miss.setStyle("-fx-background-color: rgba(245,158,11,0.28); -fx-text-fill: #fcd34d; -fx-font-size: 8.2px; -fx-font-weight: bold; -fx-padding: 0.5 4 0.5 4; -fx-background-radius: 4;");
                    bottomRow.getChildren().add(miss);
                }

                tile.getChildren().addAll(topRow, UiTheme.vSpacer(), bottomRow);
                Tooltip.install(tile, UiTheme.tooltip(
                        "Frame Slot #" + (slot + 1) + "  ->  Page " + pageId + " (" + table + ")\n"
                                + "Loaded order: #" + info.loadedOrder()
                                + "  |  Last used: #" + info.lastUsedOrder() + "\n"
                                + "Total accesses: " + info.accessCount()
                                + (isNextVictim ? "\nNEXT EVICTION VICTIM under " + activePolicy : "")
                                + "\nClick to inspect this 4 KB page below."));

                tile.setOnMouseClicked(e -> {
                    selectedPageId = pageId;
                    if (onPageClicked != null) onPageClicked.accept(pageId);
                    render(frames, pageTableMap, activePolicy, lastAccessedPage, lastWasHit, lastEvictedPage);
                });
            } else {
                Label emptyId = new Label(String.format("SLOT %02d", slot + 1));
                emptyId.setStyle("-fx-font-family: 'Cascadia Mono', 'Consolas', monospace; -fx-text-fill: #4f6482; -fx-font-size: 9.8px; -fx-font-weight: bold;");
                Label free = new Label("FREE");
                free.setStyle("-fx-text-fill: #334a6b; -fx-font-size: 9px; -fx-font-weight: bold;");
                tile.setAlignment(Pos.CENTER);
                tile.getChildren().addAll(emptyId, free);
            }

            grid.add(tile, slot % COLS, slot / COLS);
        }
    }
}
