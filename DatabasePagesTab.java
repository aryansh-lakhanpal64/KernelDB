package com.kerneldb.ui;

import com.kerneldb.core.KernelDatabase;
import com.kerneldb.storage.PageBufferManager;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Pos;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Tab 2: Database Pages — Interactive 32-slot visual Buffer Pool Grid, manual page stepping, and 4 KB page inspector. */
public final class DatabasePagesTab {
    public record PageRow(int pageId, String table, int rowCount, int usedBytes, String status) { }

    private final KernelDatabase db;
    private final Runnable onDataChanged;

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
    private final Label actionStatusLabel = new Label("Click any page in the table or use 'Request Page ID' / 'Step Next Page' to watch the 32-slot buffer pool react live.");

    private final BufferPoolGridPane bufferGrid;
    private final ObservableList<PageRow> pageRows = FXCollections.observableArrayList();
    private final TableView<PageRow> pageTable = new TableView<>(pageRows);
    private final TextArea decodedInspector = UiTheme.monospaceLog(10);
    private final TextArea rawInspector = UiTheme.monospaceLog(6);

    private final Map<Integer, String> pageTableMap = new HashMap<>();
    private final List<PageRow> allPageRows = new ArrayList<>();
    private int stepCursor = 0;
    private final ScrollPane rootScroll;

    public DatabasePagesTab(KernelDatabase db, Runnable onDataChanged) {
        this.db = db;
        this.onDataChanged = onDataChanged;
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
                UiTheme.kpiTile("4 KB Pages", kpiPages, "#60a5fa"),
                UiTheme.kpiTile("kernel.pages", kpiFileSize, "#38bdf8"),
                UiTheme.kpiTile("Buffer Used", kpiBuffer, "#a78bfa"),
                UiTheme.kpiTile("Cache Hits", kpiHits, "#34d399"),
                UiTheme.kpiTile("Cache Misses", kpiMisses, "#fbbf24"),
                UiTheme.kpiTile("Hit Rate", kpiHitRate, "#2dd4bf"),
                UiTheme.kpiTile("Evictions", kpiEvictions, "#fb7185")
        );

        // 2. Manual Buffer Controls
        policyBox.getItems().addAll(PageBufferManager.Policy.values());
        policyBox.setValue(db.pageReplacementPolicy());
        policyBox.setOnAction(e -> {
            PageBufferManager.Policy p = policyBox.getValue();
            if (p != null && p != db.pageReplacementPolicy()) {
                db.setPageReplacementPolicy(p);
                stepCursor = 0;
                actionStatusLabel.setText("Switched live buffer pool policy to " + p + " (cache cleared for a fair run).");
                onDataChanged.run();
            }
        });

        requestPageField.setPrefWidth(78);
        requestPageField.setPromptText("Page #");
        actionStatusLabel.setWrapText(true);
        actionStatusLabel.setStyle("-fx-text-fill: #93c5fd; -fx-font-size: 11.5px; -fx-font-weight: bold;");

        VBox controlsCard = UiTheme.card(
                "Manual Buffer Pool Controls (4 KB Fixed Pages, 32-Frame Bounded Pool)",
                "Switch replacement policies live, request any physical page ID manually, or step page-by-page to watch evictions happen in real time.",
                UiTheme.toolbarRow(
                        new Label("Active Policy:"), policyBox,
                        new Label("Page ID:"), requestPageField,
                        UiTheme.button("Request Page", "btn-primary", this::requestTypedPage),
                        UiTheme.button("Step Next Page (+1)", "btn-emerald", this::stepNextPage),
                        UiTheme.button("Load 36 Pages (Evict Demo)", "btn-amber", this::runEvictionBurst),
                        UiTheme.button("Re-read Hot Pages (Hits)", "btn-cyan", this::reReadCachedPages),
                        UiTheme.button("Reset Buffer", "btn-rose", this::resetBuffer)
                ),
                actionStatusLabel
        );

        // 3. Interactive 32-Slot Visual Buffer Pool Grid
        VBox gridCard = UiTheme.card(
                "Live 32-Slot Buffer Pool Frame Map (Click Any Frame to Inspect)",
                "Frames are ordered by eviction priority (Slot #1 with red border is the NEXT VICTIM when full). Green border = last HIT, Amber border = last MISS.",
                bufferGrid
        );

        // 4. Physical Page Directory + Side-by-Side Decoded & Raw 4 KB Inspector
        tableFilterBox.getItems().addAll("ALL", "STUDENT", "COURSE", "ENROLLMENT");
        tableFilterBox.setValue("ALL");
        tableFilterBox.setOnAction(e -> applyTableFilter());

        UiTheme.configureTable(pageTable, "No pages on disk.", 260);
        pageTable.getColumns().addAll(
                UiTheme.col("Page #", r -> String.valueOf(r.pageId()), 65),
                UiTheme.col("Relation", PageRow::table, 105),
                UiTheme.col("Rows", r -> String.valueOf(r.rowCount()), 60),
                UiTheme.col("Used / 4096 B", r -> r.usedBytes() + " B", 105),
                UiTheme.col("Buffer Status", PageRow::status, 110)
        );
        pageTable.getSelectionModel().selectedItemProperty().addListener((obs, oldV, sel) -> {
            if (sel != null) {
                requestPageField.setText(String.valueOf(sel.pageId()));
                inspectPageSilently(sel.pageId());
            }
        });

        VBox tableCard = UiTheme.card(
                "Physical Page Directory (kernel.pages)",
                null,
                UiTheme.toolbarRow(
                        new Label("Filter Table:"), tableFilterBox,
                        UiTheme.spacer(),
                        UiTheme.button("Load Selected Through Buffer", "btn-primary", this::loadSelectedPageThroughBuffer)
                ),
                pageTable
        );
        tableCard.setPrefWidth(470);

        VBox inspectorCard = UiTheme.card(
                "4 KB Page Inspector (Side-Effect-Free Disk Preview)",
                "Inspects decoded relation tuples and raw 4096-byte page header without altering buffer hit/miss metrics.",
                new Label("Decoded Records:"),
                decodedInspector,
                new Label("Raw Stored Page Header & Padding:"),
                rawInspector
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
        } catch (Exception ex) {
            actionStatusLabel.setText("Page refresh error: " + ex.getMessage());
        }
    }

    private void applyTableFilter() {
        String filter = tableFilterBox.getValue();
        if (filter == null || "ALL".equals(filter)) {
            pageRows.setAll(allPageRows);
        } else {
            pageRows.setAll(allPageRows.stream().filter(r -> filter.equals(r.table())).toList());
        }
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
            actionStatusLabel.setText(wasCached
                    ? "Page " + pageId + " (" + pageTableMap.getOrDefault(pageId, "PAGE") + ") -> BUFFER HIT! Served from RAM without disk I/O."
                    : "Page " + pageId + " (" + pageTableMap.getOrDefault(pageId, "PAGE") + ") -> DISK MISS! Loaded 4096 B via FileChannel"
                    + (evicted != null ? " (Evicted Page " + evicted + " under " + db.pageReplacementPolicy() + ")." : " into free frame."));
            inspectPageSilently(pageId);
            onDataChanged.run();
        } catch (Exception ex) {
            actionStatusLabel.setText("Request failed: " + ex.getMessage());
        }
    }

    private void runEvictionBurst() {
        try {
            int total = db.pageMetrics().pagesOnDisk();
            int count = Math.min(36, total);
            long beforeEv = db.pageMetrics().evictions();
            for (int p = 0; p < count; p++) {
                db.requestPage(p);
            }
            long deltaEv = db.pageMetrics().evictions() - beforeEv;
            stepCursor = count % Math.max(1, total);
            actionStatusLabel.setText("Loaded " + count + " sequential pages through the 32-frame "
                    + db.pageReplacementPolicy() + " buffer -> " + deltaEv + " evictions triggered.");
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
            for (int i = 0; i < limit; i++) {
                db.requestPage(cached.get(cached.size() - 1 - i));
            }
            actionStatusLabel.setText("Re-read " + limit + " resident pages -> " + limit + " consecutive BUFFER HITS (0 disk reads)!");
            onDataChanged.run();
        } catch (Exception ex) {
            actionStatusLabel.setText("Hot re-read error: " + ex.getMessage());
        }
    }

    private void resetBuffer() {
        db.resetPageMetrics();
        stepCursor = 0;
        actionStatusLabel.setText("Buffer pool cleared and hit/miss/eviction counters reset to 0.");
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
            byte[] raw = db.inspectPageOnDisk(pageId);
            int used = usedByteCount(raw);
            String payload = new String(raw, 0, used, StandardCharsets.UTF_8);
            String[] lines = payload.split("\\R");
            StringBuilder decoded = new StringBuilder();
            decoded.append("Page #").append(pageId)
                    .append(" | Used: ").append(used).append(" / 4096 bytes | Zero-Padding: ")
                    .append(4096 - used).append(" bytes | Cached: ")
                    .append(db.isPageCached(pageId) ? "YES" : "NO").append("\n");
            if (lines.length > 0) decoded.append("Header: ").append(lines[0]).append("\n\n");
            for (int i = 1; i < lines.length; i++) {
                decoded.append(decodeRowLine(lines[i])).append("\n");
            }
            decodedInspector.setText(decoded.toString());
            rawInspector.setText(payload + "\n\n[... " + (4096 - used) + " zero-padded bytes to exact 4096-byte page boundary ...]");
        } catch (Exception ex) {
            decodedInspector.setText("Inspect failed: " + ex.getMessage());
        }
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
