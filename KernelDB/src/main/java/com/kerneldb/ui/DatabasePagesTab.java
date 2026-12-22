package com.kerneldb.ui;

import com.kerneldb.core.KernelDatabase;
import com.kerneldb.storage.PageBufferManager;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Pos;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** Tab 2: Database Pages — Interactive 32-slot Buffer Pool Visualizer, capacity meters, and Decoded / Raw / Hex 4 KB inspector. */
public final class DatabasePagesTab {
    public record PageRow(int pageId, String table, int rowCount, int usedBytes, String status) { }

    private final KernelDatabase db;
    private final Runnable onDataChanged;
    private final Consumer<String> onStatus;

    private final Label kpiPages = new Label("0");
    private final Label kpiFileSize = new Label("0 KB");
    private final Label kpiBuffer = new Label("0 / 32");
    private final Label kpiHits = new Label("0");
    private final Label kpiMisses = new Label("0");
    private final Label kpiHitRate = new Label("0.0%");
    private final Label kpiEvictions = new Label("0");

    private final ComboBox<PageBufferManager.Policy> policyBox = new ComboBox<>();
    private final TextField requestPageField = new TextField("0");
    private final ComboBox<String> tableFilterBox = new ComboBox<>();
    private final Label pageCountBadge = UiTheme.badge("0 pages", "badge-muted");
    private final Label actionStatusLabel = new Label("Click any page in the directory or press 'Request Page' / 'Step Next' to watch the 32-slot buffer pool react live.");

    private final BufferPoolGridPane bufferGrid;
    private final ObservableList<PageRow> pageRows = FXCollections.observableArrayList();
    private final TableView<PageRow> pageTable = new TableView<>(pageRows);

    private final Label inspectHeaderBadge = UiTheme.badge("No page selected", "badge-muted");
    private final ProgressBar pageFillBar = new ProgressBar(0);
    private final Label pageFillText = new Label("0 / 4096 bytes used");
    private final ToggleButton decodedToggle = new ToggleButton("Decoded Rows");
    private final ToggleButton rawToggle = new ToggleButton("Raw Stored");
    private final ToggleButton hexToggle = new ToggleButton("Hex + ASCII Dump");
    private final TextArea inspectorArea = UiTheme.monospaceLog(14);

    private final Map<Integer, String> pageTableMap = new HashMap<>();
    private final List<PageRow> allPageRows = new ArrayList<>();
    private int stepCursor = 0;
    private int lastInspectedPage = -1;
    private final ScrollPane rootScroll;

    public DatabasePagesTab(KernelDatabase db, Runnable onDataChanged, Consumer<String> onStatus) {
        this.db = db;
        this.onDataChanged = onDataChanged;
        this.onStatus = onStatus;
        this.bufferGrid = new BufferPoolGridPane(this::inspectPageSilently);
        this.rootScroll = buildView();
        refresh();
    }

    public ScrollPane view() {
        return rootScroll;
    }

    private ScrollPane buildView() {
        // 1. KPI Strip
        HBox kpiRow = new HBox(10,
                UiTheme.kpiTile("4 KB Pages", kpiPages, "#60a5fa", "Fixed page images"),
                UiTheme.kpiTile("kernel.pages", kpiFileSize, "#38bdf8", "On-disk file size"),
                UiTheme.kpiTile("Buffer Used", kpiBuffer, "#a78bfa", "Bounded RAM pool"),
                UiTheme.kpiTile("Cache Hits", kpiHits, "#34d399", "Served from RAM"),
                UiTheme.kpiTile("Cache Misses", kpiMisses, "#fbbf24", "FileChannel reads"),
                UiTheme.kpiTile("Hit Rate", kpiHitRate, "#2dd4bf", "Hits / Requests"),
                UiTheme.kpiTile("Evictions", kpiEvictions, "#fb7185", "Victim replacements")
        );

        // 2. Manual Buffer Controls
        policyBox.getItems().addAll(PageBufferManager.Policy.values());
        policyBox.setValue(db.pageReplacementPolicy());
        policyBox.setOnAction(e -> {
            PageBufferManager.Policy p = policyBox.getValue();
            if (p != null && p != db.pageReplacementPolicy()) {
                db.setPageReplacementPolicy(p);
                stepCursor = 0;
                String msg = "Switched live buffer pool policy to " + p + " (cache cleared for a fair run).";
                actionStatusLabel.setText(msg);
                onStatus.accept(msg);
                onDataChanged.run();
            }
        });

        requestPageField.setPrefWidth(76);
        requestPageField.setPromptText("Page #");
        requestPageField.setOnAction(e -> requestTypedPage());

        actionStatusLabel.setWrapText(true);
        actionStatusLabel.getStyleClass().add("kdb-info-banner");

        VBox controlsCard = UiTheme.card(
                "Buffer Pool Controls  (4096 B Fixed Pages • 32-Frame Bounded Pool)",
                "Switch replacement policies live, request any physical page ID manually, or run bursts to watch victims get evicted.",
                UiTheme.wrapRow(
                        UiTheme.fieldLabel("Policy:"), policyBox,
                        UiTheme.fieldLabel("Page ID:"), requestPageField,
                        UiTheme.button("Request Page", "btn-primary", this::requestTypedPage),
                        UiTheme.button("Step Next (+1)", "btn-emerald", this::stepNextPage),
                        UiTheme.button("Load 36 Pages (Evict Demo)", "btn-amber", this::runEvictionBurst),
                        UiTheme.button("Re-read Hot Pages", "btn-cyan", this::reReadCachedPages),
                        UiTheme.iconButton("Reset Buffer", UiTheme.ICON_RESET, "#fda4af", "btn-rose", this::resetBuffer)
                ),
                actionStatusLabel
        );

        // 3. Interactive 32-Slot Visual Buffer Pool Grid
        VBox gridCard = UiTheme.card(
                "Live 32-Slot Buffer Pool Frame Map",
                "Ordered by eviction priority — Slot #1 (VICTIM badge) is evicted next when full. Click any occupied frame to inspect its bytes below.",
                bufferGrid
        );

        // 4. Physical Page Directory + Multi-Mode 4 KB Inspector
        tableFilterBox.getItems().addAll("ALL", "STUDENT", "COURSE", "ENROLLMENT");
        tableFilterBox.setValue("ALL");
        tableFilterBox.setOnAction(e -> applyTableFilter());

        UiTheme.configureTable(pageTable, "No pages on disk.", 340);
        TableColumn<PageRow, String> relCol = UiTheme.col("Relation", PageRow::table, 102);
        relCol.setCellFactory(UiTheme.pillCellFactory(t -> switch (t) {
            case "STUDENT" -> "badge-indigo";
            case "COURSE" -> "badge-emerald";
            case "ENROLLMENT" -> "badge-amber";
            default -> "badge-muted";
        }));
        TableColumn<PageRow, String> usedCol = UiTheme.col("Utilization (4096 B)", r -> String.valueOf(r.usedBytes()), 145);
        usedCol.setCellFactory(UiTheme.byteMeterCellFactory(PageBufferManager.PAGE_SIZE));
        TableColumn<PageRow, String> statusCol = UiTheme.col("Status", PageRow::status, 100);
        statusCol.setCellFactory(UiTheme.pillCellFactory(s -> "IN BUFFER".equals(s) ? "badge-emerald" : "badge-muted"));

        pageTable.getColumns().addAll(
                UiTheme.col("Pg #", r -> String.valueOf(r.pageId()), 54),
                relCol,
                UiTheme.col("Rows", r -> String.valueOf(r.rowCount()), 52),
                usedCol,
                statusCol
        );
        pageTable.getSelectionModel().selectedItemProperty().addListener((obs, oldV, sel) -> {
            if (sel != null) {
                requestPageField.setText(String.valueOf(sel.pageId()));
                bufferGrid.setSelectedPage(sel.pageId());
                inspectPageSilently(sel.pageId());
            }
        });

        VBox tableCard = UiTheme.cardWithHeaderRight(
                "Physical Page Directory", "kernel.pages (side-effect-free browse)", pageCountBadge,
                UiTheme.toolbarRow(
                        UiTheme.fieldLabel("Relation:"), tableFilterBox,
                        UiTheme.spacer(),
                        UiTheme.button("Load Selected via Buffer", "btn-primary btn-small", this::loadSelectedPageThroughBuffer)
                ),
                pageTable
        );
        tableCard.setPrefWidth(495);
        tableCard.setMinWidth(430);

        // Toggle modes: Decoded / Raw / Hex+ASCII
        ToggleGroup modeGroup = new ToggleGroup();
        decodedToggle.setToggleGroup(modeGroup);
        rawToggle.setToggleGroup(modeGroup);
        hexToggle.setToggleGroup(modeGroup);
        decodedToggle.setSelected(true);
        modeGroup.selectedToggleProperty().addListener((obs, o, n) -> {
            if (n == null) { o.setSelected(true); return; }
            if (lastInspectedPage >= 0) inspectPageSilently(lastInspectedPage);
        });

        pageFillBar.setMaxWidth(Double.MAX_VALUE);
        pageFillBar.setPrefHeight(8);
        pageFillBar.setMinHeight(8);
        pageFillBar.getStyleClass().add("progress-cyan");
        pageFillText.setStyle("-fx-font-family: 'Cascadia Mono', 'Consolas', monospace; -fx-font-size: 10.6px; -fx-text-fill: #94a3b8;");
        HBox.setHgrow(pageFillBar, Priority.ALWAYS);

        HBox fillRow = UiTheme.toolbarRow(UiTheme.fieldLabel("4 KB Layout:"), pageFillBar, pageFillText);
        HBox modeRow = UiTheme.toolbarRow(decodedToggle, rawToggle, hexToggle, UiTheme.spacer(), inspectHeaderBadge);

        inspectorArea.setPrefRowCount(16);
        VBox.setVgrow(inspectorArea, Priority.ALWAYS);

        VBox inspectorCard = UiTheme.card(
                "4 KB Page Inspector",
                "Inspects exact page contents without altering buffer hit/miss metrics. Try Hex + ASCII Dump to view raw on-disk zero padding.",
                fillRow,
                modeRow,
                inspectorArea
        );
        HBox.setHgrow(inspectorCard, Priority.ALWAYS);

        HBox bottomSplit = new HBox(12, tableCard, inspectorCard);

        VBox content = UiTheme.tabRoot(kpiRow, controlsCard, gridCard, bottomSplit);
        ScrollPane scroll = new ScrollPane(content);
        scroll.setFitToWidth(true);
        return scroll;
    }

    public void refresh() {
        try {
            PageBufferManager.Metrics m = db.pageMetrics();
            long fileBytes = db.pageFileSizeBytes();
            kpiPages.setText(String.valueOf(m.pagesOnDisk()));
            kpiFileSize.setText(String.format("%.1f KB", fileBytes / 1024.0));
            kpiBuffer.setText(m.pagesInBuffer() + " / " + m.capacity());
            kpiHits.setText(String.valueOf(m.hits()));
            kpiMisses.setText(String.valueOf(m.misses()));
            kpiHitRate.setText(String.format("%.1f%%", m.hitRatePercent()));
            kpiEvictions.setText(String.valueOf(m.evictions()));
            if (policyBox.getValue() != db.pageReplacementPolicy()) {
                policyBox.setValue(db.pageReplacementPolicy());
            }

            pageTableMap.clear();
            allPageRows.clear();
            for (int p = 0; p < m.pagesOnDisk(); p++) {
                byte[] raw = db.inspectPageOnDisk(p);
                int used = usedByteCount(raw);
                String text = new String(raw, 0, used, StandardCharsets.UTF_8);
                String[] lines = text.split("\\R");
                String table = extractTableName(lines.length > 0 ? lines[0] : "");
                int rows = Math.max(0, lines.length - 1);
                pageTableMap.put(p, table);
                allPageRows.add(new PageRow(p, table, rows, used, db.isPageCached(p) ? "IN BUFFER" : "ON DISK"));
            }
            applyTableFilter();

            bufferGrid.render(
                    db.cachedFrameDetails(),
                    pageTableMap,
                    db.pageReplacementPolicy(),
                    db.lastAccessedPageId(),
                    db.lastAccessWasHit(),
                    db.lastEvictedPageId()
            );

            if (lastInspectedPage < 0 && m.pagesOnDisk() > 0) {
                inspectPageSilently(0);
            }
        } catch (Exception ex) {
            actionStatusLabel.setText("Page refresh error: " + ex.getMessage());
        }
    }

    private void applyTableFilter() {
        String filter = tableFilterBox.getValue();
        List<PageRow> filtered = (filter == null || "ALL".equals(filter))
                ? allPageRows
                : allPageRows.stream().filter(r -> filter.equals(r.table())).toList();
        pageRows.setAll(filtered);
        pageCountBadge.setText(filtered.size() + " / " + allPageRows.size() + " pages");
    }

    private void requestTypedPage() {
        try {
            int pageId = Integer.parseInt(requestPageField.getText().trim());
            requestSinglePage(pageId);
        } catch (NumberFormatException ex) {
            actionStatusLabel.setText("Enter a valid numeric Page ID.");
        }
    }

    private void stepNextPage() {
        try {
            int total = db.pageMetrics().pagesOnDisk();
            if (total == 0) return;
            int target = stepCursor % total;
            stepCursor = (target + 1) % total;
            requestPageField.setText(String.valueOf(target));
            requestSinglePage(target);
        } catch (Exception ex) {
            actionStatusLabel.setText("Step error: " + ex.getMessage());
        }
    }

    private void requestSinglePage(int pageId) {
        try {
            boolean wasCached = db.isPageCached(pageId);
            db.requestPage(pageId);
            Integer evicted = db.lastEvictedPageId();
            String rel = pageTableMap.getOrDefault(pageId, "PAGE");
            String msg = wasCached
                    ? "Page " + pageId + " (" + rel + ") -> BUFFER HIT! Served directly from RAM (0 disk reads)."
                    : "Page " + pageId + " (" + rel + ") -> DISK MISS! Loaded 4096 B via FileChannel"
                    + (evicted != null ? " (Evicted Page " + evicted + " under " + db.pageReplacementPolicy() + ")." : " into free frame.");
            actionStatusLabel.setText(msg);
            onStatus.accept(msg);
            bufferGrid.setSelectedPage(pageId);
            inspectPageSilently(pageId);
            onDataChanged.run();
        } catch (Exception ex) {
            actionStatusLabel.setText("Request failed: " + ex.getMessage());
            onStatus.accept("Page request error: " + ex.getMessage());
        }
    }

    private void runEvictionBurst() {
        try {
            int total = db.pageMetrics().pagesOnDisk();
            int count = Math.min(36, total);
            long beforeEv = db.pageMetrics().evictions();
            for (int p = 0; p < count; p++) db.requestPage(p);
            long deltaEv = db.pageMetrics().evictions() - beforeEv;
            stepCursor = count % Math.max(1, total);
            String msg = "Scanned " + count + " sequential pages through the 32-frame " + db.pageReplacementPolicy()
                    + " pool -> " + deltaEv + " evictions triggered.";
            actionStatusLabel.setText(msg);
            onStatus.accept(msg);
            onDataChanged.run();
        } catch (Exception ex) {
            actionStatusLabel.setText("Eviction burst error: " + ex.getMessage());
        }
    }

    private void reReadCachedPages() {
        try {
            List<Integer> cached = db.cachedPageIndexes();
            if (cached.isEmpty()) {
                actionStatusLabel.setText("Buffer is empty. Load at least one page first to demonstrate cache hits.");
                return;
            }
            int limit = Math.min(8, cached.size());
            for (int i = 0; i < limit; i++) db.requestPage(cached.get(cached.size() - 1 - i));
            String msg = "Re-read " + limit + " resident pages -> " + limit + " consecutive BUFFER HITS (0 disk reads)!";
            actionStatusLabel.setText(msg);
            onStatus.accept(msg);
            onDataChanged.run();
        } catch (Exception ex) {
            actionStatusLabel.setText("Hot re-read error: " + ex.getMessage());
        }
    }

    private void resetBuffer() {
        db.resetPageMetrics();
        stepCursor = 0;
        actionStatusLabel.setText("Buffer pool cleared and hit/miss/eviction counters reset to 0.");
        onStatus.accept("Buffer pool reset to empty state.");
        onDataChanged.run();
    }

    private void loadSelectedPageThroughBuffer() {
        PageRow sel = pageTable.getSelectionModel().getSelectedItem();
        if (sel == null) {
            actionStatusLabel.setText("Select a page row in the directory first.");
            return;
        }
        requestSinglePage(sel.pageId());
    }

    private void inspectPageSilently(int pageId) {
        try {
            lastInspectedPage = pageId;
            byte[] raw = db.inspectPageOnDisk(pageId);
            int used = usedByteCount(raw);
            int pad = PageBufferManager.PAGE_SIZE - used;
            double frac = used / (double) PageBufferManager.PAGE_SIZE;
            pageFillBar.setProgress(frac);
            pageFillText.setText(String.format("%d / 4096 B used  (%.1f%%)  •  %d B zero-pad", used, frac * 100, pad));

            boolean cached = db.isPageCached(pageId);
            UiTheme.setBadge(inspectHeaderBadge,
                    "Page #" + pageId + " • " + (cached ? "CACHED" : "DISK"),
                    cached ? "badge-emerald" : "badge-muted");

            String payload = new String(raw, 0, used, StandardCharsets.UTF_8);
            if (hexToggle.isSelected()) {
                inspectorArea.setText(formatHexDump(raw, Math.min(raw.length, used + 96), used));
            } else if (rawToggle.isSelected()) {
                inspectorArea.setText(payload + "\n\n[... " + pad + " zero-padded bytes to exact 4096-byte page boundary ...]");
            } else {
                String[] lines = payload.split("\\R");
                StringBuilder decoded = new StringBuilder();
                if (lines.length > 0) decoded.append("PAGE HEADER  : ").append(lines[0]).append("\n")
                        .append("RECORD COUNT : ").append(Math.max(0, lines.length - 1)).append("\n")
                        .append("--------------------------------------------------------------------------\n");
                for (int i = 1; i < lines.length; i++) {
                    decoded.append(decodeRowLine(lines[i])).append("\n");
                }
                inspectorArea.setText(decoded.toString());
            }
            inspectorArea.setScrollTop(0);
        } catch (Exception ex) {
            inspectorArea.setText("Inspect failed: " + ex.getMessage());
        }
    }

    private static String formatHexDump(byte[] data, int maxBytesToShow, int usedBytes) {
        StringBuilder sb = new StringBuilder();
        sb.append(String.format("Offset    00 01 02 03 04 05 06 07  08 09 0A 0B 0C 0D 0E 0F  | ASCII\n"));
        sb.append("------------------------------------------------------------------------------\n");
        int limit = Math.min(data.length, Math.max(64, maxBytesToShow));
        // Round up to multiple of 16
        limit = ((limit + 15) / 16) * 16;
        limit = Math.min(limit, data.length);
        for (int off = 0; off < limit; off += 16) {
            sb.append(String.format("%08X  ", off));
            StringBuilder ascii = new StringBuilder();
            for (int i = 0; i < 16; i++) {
                if (off + i < data.length) {
                    int b = data[off + i] & 0xFF;
                    sb.append(String.format("%02X ", b));
                    ascii.append(b >= 32 && b < 127 ? (char) b : '.');
                } else {
                    sb.append("   ");
                }
                if (i == 7) sb.append(' ');
            }
            sb.append(" | ").append(ascii).append('\n');
        }
        if (limit < data.length) {
            sb.append(String.format("\n... (%d remaining zero-padded bytes omitted; total used=%d / 4096 B) ...",
                    data.length - limit, usedBytes));
        }
        return sb.toString();
    }

    private static int usedByteCount(byte[] raw) {
        int i = 0;
        while (i < raw.length && raw[i] != 0) i++;
        return i;
    }

    private static String extractTableName(String header) {
        int idx = header.indexOf("TABLE=");
        if (idx < 0) return "PAGE";
        int start = idx + 6;
        int end = header.indexOf('\t', start);
        return end < 0 ? header.substring(start).trim() : header.substring(start, end).trim();
    }

    private static String decodeRowLine(String line) {
        String[] p = line.split("\t", -1);
        try {
            if (p.length == 4 && "S".equals(p[0])) {
                return String.format("STUDENT  | id=%-4s | name=%-22s | email=%s", p[1], unb64(p[2]), unb64(p[3]));
            }
            if (p.length == 5 && "C".equals(p[0])) {
                return String.format("COURSE   | id=%-4s | code=%-8s | title=%-30s | credits=%s", p[1], unb64(p[2]), unb64(p[3]), p[4]);
            }
            if (p.length == 6 && "E".equals(p[0])) {
                return String.format("ENROLL   | id=%-4s | sid=%-4s | cid=%-3s | sem=%-16s | grade=%s", p[1], p[2], p[3], unb64(p[4]), unb64(p[5]));
            }
        } catch (Exception ignored) { }
        return line;
    }

    private static String unb64(String v) {
        return new String(Base64.getDecoder().decode(v), StandardCharsets.UTF_8);
    }
}
