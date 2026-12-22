package com.kerneldb.storage;

import com.kerneldb.model.Course;
import com.kerneldb.model.DatabaseState;
import com.kerneldb.model.Enrollment;
import com.kerneldb.model.Student;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/** Owns the custom KernelDB files, CSV dataset files, and durable write-ahead commit log. */
public final class StorageManager {
    public static final int DEFAULT_CSV_RECORD_COUNT = 500;

    private static final String[] FIRST_NAMES = {
            "Aarav", "Diya", "Kabir", "Anaya", "Ishaan", "Sara", "Vivaan", "Myra",
            "Rohan", "Priya", "Arjun", "Kavya", "Aditya", "Neha", "Vikram", "Pooja",
            "Siddharth", "Riya", "Karan", "Anjali", "Nikhil", "Shruti", "Pranav", "Meera",
            "Harsh", "Tanvi", "Yash", "Nisha", "Dev", "Sneha", "Aryan", "Kritika",
            "Varun", "Aditi", "Rahul", "Sakshi", "Manish", "Divya", "Gaurav", "Swati",
            "Akash", "Pallavi", "Tushar", "Simran", "Mayank", "Payal", "Deepak", "Bhavna",
            "ritvik", "Nandini"
    };

    private static final String[] LAST_NAMES = {
            "Mehta", "Sharma", "Singh", "Verma", "Gupta", "Khan", "Joshi", "Kapoor",
            "Patel", "Reddy", "Nair", "Iyer", "Chauhan", "Malhotra", "Bhatia", "Agarwal",
            "Bansal", "Saxena", "Tiwari", "Pandey", "Mishra", "Rathore", "Rawat", "Negi",
            "Bisht", "uniyal", "Nautiyal", "Arora", "Khanna", "Chopra"
    };

    private static final String[][] COURSE_CATALOG = {
            {"CS201", "Database Systems", "4"},
            {"CS202", "Operating Systems", "4"},
            {"CS203", "Computer Networks", "3"},
            {"CS204", "System Design", "3"},
            {"CS205", "Data Structures and Algorithms", "4"},
            {"CS206", "Computer Organization and Architecture", "4"},
            {"CS207", "Theory of Computation", "3"},
            {"CS208", "Compiler Design", "4"},
            {"CS209", "Software Engineering", "3"},
            {"CS210", "Artificial Intelligence", "4"},
            {"CS211", "Machine Learning Foundations", "4"},
            {"CS212", "Distributed Systems", "4"},
            {"CS213", "Cryptography and Network Security", "3"},
            {"CS214", "Cloud Computing Architecture", "3"},
            {"CS215", "Discrete Mathematics", "4"},
            {"CS216", "Object-Oriented Programming in Java", "4"},
            {"CS217", "Linux Kernel and File Systems", "4"},
            {"CS218", "Transaction Processing Internals", "3"},
            {"CS219", "Information Retrieval and Indexing", "3"},
            {"CS220", "Parallel and Concurrent Programming", "4"}
    };

    private static final String[] SEMESTERS = {
            "2026-Semester-1", "2026-Semester-2", "2025-Semester-1", "2025-Semester-2"
    };

    private static final String[] GRADES = {
            "A+", "A", "B+", "B", "A", "C", "B+", "A", "A+", "B"
    };

    private final Path root;
    private final Path walFile;
    private final Path snapshotFile;
    private final Path csvDatasetFile;
    private final PageBufferManager pageBuffer;
    private volatile String lastMaintenanceWarning = "";

    public StorageManager(Path root) throws IOException {
        this.root = root.toAbsolutePath().normalize();
        this.walFile = this.root.resolve("kernel.wal");
        this.snapshotFile = this.root.resolve("kernel.snapshot");
        this.csvDatasetFile = this.root.resolve("academic_records_500.csv");
        this.pageBuffer = new PageBufferManager(this.root.resolve("kernel.pages"));
        Files.createDirectories(this.root);
    }

    public record LoadResult(DatabaseState state, long sequence, boolean restoredFromWal, String message) { }
    public record WalEntry(int lineNumber, String type, long sequence, String detail) { }

    public synchronized LoadResult load() throws IOException {
        long latestSequence = 0;
        DatabaseState latest = null;
        boolean foundWalCommit = false;
        if (Files.exists(walFile)) {
            List<String> lines = Files.readAllLines(walFile, StandardCharsets.UTF_8);
            for (String line : lines) {
                String[] p = line.split("\\t", 3);
                if (p.length != 3 || !"COMMIT".equals(p[0])) continue;
                try {
                    long seq = Long.parseLong(p[1]);
                    if (seq < latestSequence) continue;
                    String stateText = new String(Base64.getDecoder().decode(p[2]), StandardCharsets.UTF_8);
                    DatabaseState decoded = DatabaseState.decode(stateText);
                    latest = decoded;
                    latestSequence = seq;
                    foundWalCommit = true;
                } catch (RuntimeException ignored) {
                    // A malformed or partially written final WAL line is ignored; earlier commits remain usable.
                }
            }
        }
        if (latest == null && Files.exists(snapshotFile)) {
            try {
                latest = DatabaseState.decode(Files.readString(snapshotFile, StandardCharsets.UTF_8));
            } catch (RuntimeException ex) {
                throw new IOException("KernelDB snapshot is corrupt and no valid WAL commit was found.", ex);
            }
        }
        if (latest == null) latest = new DatabaseState();
        latest.validate();
        persistTableFiles(latest);
        writeAtomic(snapshotFile, latest.encode());
        persistPages(latest);
        String message = foundWalCommit
                ? "Recovery replayed the latest valid committed state from kernel.wal (sequence " + latestSequence + ")."
                : "Loaded snapshot/new database; no committed WAL record needed replay.";
        return new LoadResult(latest, latestSequence, foundWalCommit, message);
    }

    /**
     * The operation description is appended before the durable COMMIT snapshot. Both WAL lines
     * are forced before relation snapshots/pages are refreshed, preserving the write-ahead rule.
     */
    public synchronized void commit(long sequence, DatabaseState state) throws IOException {
        commit(sequence, state, "TRANSACTION");
    }

    public synchronized void commit(long sequence, DatabaseState state, String operation) throws IOException {
        state.validate();
        String payload = Base64.getEncoder().encodeToString(state.encode().getBytes(StandardCharsets.UTF_8));
        String safeOperation = operation == null || operation.isBlank() ? "TRANSACTION" : operation;
        String operationEncoded = Base64.getEncoder().encodeToString(safeOperation.getBytes(StandardCharsets.UTF_8));
        String rows = "OP\t" + sequence + "\t" + operationEncoded + System.lineSeparator()
                + "COMMIT\t" + sequence + "\t" + payload + System.lineSeparator();
        byte[] row = rows.getBytes(StandardCharsets.UTF_8);
        try (FileChannel channel = FileChannel.open(walFile, StandardOpenOption.CREATE,
                StandardOpenOption.WRITE, StandardOpenOption.APPEND)) {
            ByteBuffer buffer = ByteBuffer.wrap(row);
            while (buffer.hasRemaining()) channel.write(buffer);
            channel.force(true);
        }
        // Once this forced WAL record exists, the transaction is durably committed.
        // Relation snapshots are derived copies; if refreshing them fails, startup WAL replay repairs them.
        try {
            writeAtomic(snapshotFile, state.encode());
            persistTableFiles(state);
            persistPages(state);
            lastMaintenanceWarning = "";
        } catch (IOException ex) {
            pageBuffer.clearCacheAndResetMetrics();
            lastMaintenanceWarning = "WAL commit is durable, but refreshing derived snapshots/pages failed: " + ex.getMessage();
        }
    }

    /**
     * Loads the 500-record CSV dataset from data/academic_records_500.csv (or ./academic_records_500.csv).
     * If the file does not exist yet, generates a clean 500-record dataset and writes it to disk first.
     */
    public synchronized void populateFrom500RecordCsv(DatabaseState target) throws IOException {
        Path rootCopy = Path.of("academic_records_500.csv").toAbsolutePath().normalize();
        Path sourceCsv = null;
        if (Files.exists(csvDatasetFile) && Files.size(csvDatasetFile) > 100) {
            sourceCsv = csvDatasetFile;
        } else if (Files.exists(rootCopy) && Files.size(rootCopy) > 100) {
            sourceCsv = rootCopy;
        }

        if (sourceCsv != null) {
            try {
                DatabaseState parsed = parseCsvDataset(sourceCsv);
                if (parsed.students().size() >= DEFAULT_CSV_RECORD_COUNT) {
                    target.students().clear();
                    target.courses().clear();
                    target.enrollments().clear();
                    target.students().putAll(parsed.students());
                    target.courses().putAll(parsed.courses());
                    target.enrollments().putAll(parsed.enrollments());
                    return;
                }
            } catch (Exception ignored) {
                // Fall back to deterministic 500-record generation if an old or edited CSV was incomplete.
            }
        }

        DatabaseState generated = buildDefault500Dataset();
        target.students().clear();
        target.courses().clear();
        target.enrollments().clear();
        target.students().putAll(generated.students());
        target.courses().putAll(generated.courses());
        target.enrollments().putAll(generated.enrollments());
        writeCsvFiles(generated);
    }

    /** Generates 500 students, 20 courses, and 500 course enrollments (500 complete student-course records). */
    public static DatabaseState buildDefault500Dataset() {
        DatabaseState state = new DatabaseState();

        // 1. Seed 20 B.Tech CSE courses
        for (int i = 0; i < COURSE_CATALOG.length; i++) {
            int courseId = i + 1;
            String code = COURSE_CATALOG[i][0];
            String title = COURSE_CATALOG[i][1];
            int credits = Integer.parseInt(COURSE_CATALOG[i][2]);
            state.courses().put(courseId, new Course(courseId, code, title, credits));
        }

        // 2. Seed 500 students and 500 course enrollments (preserving the original 8 demo students first)
        String[][] initialEight = {
                {"Aarav Mehta", "aarav@demo.kdb"},
                {"Diya Sharma", "diya@demo.kdb"},
                {"Kabir Singh", "kabir@demo.kdb"},
                {"Anaya Verma", "anaya@demo.kdb"},
                {"Ishaan Gupta", "ishaan@demo.kdb"},
                {"Sara Khan", "sara@demo.kdb"},
                {"Vivaan Joshi", "vivaan@demo.kdb"},
                {"Myra Kapoor", "myra@demo.kdb"}
        };

        for (int id = 1; id <= DEFAULT_CSV_RECORD_COUNT; id++) {
            String name;
            String email;
            if (id <= initialEight.length) {
                name = initialEight[id - 1][0];
                email = initialEight[id - 1][1];
            } else {
                String first = cap(FIRST_NAMES[(id - 1) % FIRST_NAMES.length]);
                String last = cap(LAST_NAMES[((id - 1) / FIRST_NAMES.length + (id - 1)) % LAST_NAMES.length]);
                name = first + " " + last;
                email = String.format(Locale.ROOT, "%s.%s.%03d@demo.kdb",
                        first.toLowerCase(Locale.ROOT), last.toLowerCase(Locale.ROOT), id);
            }
            state.students().put(id, new Student(id, name, email));

            int courseId = ((id - 1) % COURSE_CATALOG.length) + 1;
            String semester = SEMESTERS[((id - 1) / COURSE_CATALOG.length) % SEMESTERS.length];
            String grade = GRADES[(id - 1) % GRADES.length];
            state.enrollments().put(id, new Enrollment(id, id, courseId, semester, grade));
        }

        state.validate();
        return state;
    }

    private static String cap(String s) {
        if (s == null || s.isEmpty()) return s;
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    private static DatabaseState parseCsvDataset(Path csvPath) throws IOException {
        DatabaseState state = new DatabaseState();
        List<String> lines = Files.readAllLines(csvPath, StandardCharsets.UTF_8);
        for (int i = 1; i < lines.size(); i++) {
            String line = lines.get(i).trim();
            if (line.isEmpty()) continue;
            List<String> cols = parseCsvLine(line);
            if (cols.size() < 11) continue;
            // Columns: record_id,student_id,student_name,student_email,course_id,course_code,course_title,credits,enrollment_id,semester,grade
            int studentId = Integer.parseInt(cols.get(1).trim());
            String studentName = cols.get(2).trim();
            String studentEmail = cols.get(3).trim();
            int courseId = Integer.parseInt(cols.get(4).trim());
            String courseCode = cols.get(5).trim();
            String courseTitle = cols.get(6).trim();
            int credits = Integer.parseInt(cols.get(7).trim());
            int enrollmentId = Integer.parseInt(cols.get(8).trim());
            String semester = cols.get(9).trim();
            String grade = cols.get(10).trim();

            state.students().putIfAbsent(studentId, new Student(studentId, studentName, studentEmail));
            state.courses().putIfAbsent(courseId, new Course(courseId, courseCode, courseTitle, credits));
            state.enrollments().put(enrollmentId, new Enrollment(enrollmentId, studentId, courseId, semester, grade));
        }
        state.validate();
        return state;
    }

    private static List<String> parseCsvLine(String line) {
        List<String> result = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean inQuotes = false;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (ch == '"') {
                if (inQuotes && i + 1 < line.length() && line.charAt(i + 1) == '"') {
                    cur.append('"');
                    i++;
                } else {
                    inQuotes = !inQuotes;
                }
            } else if (ch == ',' && !inQuotes) {
                result.add(cur.toString());
                cur.setLength(0);
            } else {
                cur.append(ch);
            }
        }
        result.add(cur.toString());
        return result;
    }

    public String lastMaintenanceWarning() { return lastMaintenanceWarning; }
    public synchronized byte[] requestPage(int pageIndex) throws IOException { return pageBuffer.readPage(pageIndex); }
    public synchronized byte[] inspectPageOnDisk(int pageIndex) throws IOException { return pageBuffer.inspectPageOnDisk(pageIndex); }
    public synchronized List<Integer> cachedPageIndexes() { return pageBuffer.cachedPageIndexes(); }
    public synchronized List<PageBufferManager.FrameInfo> cachedFrameDetails() { return pageBuffer.cachedFrameDetails(); }
    public synchronized Integer lastAccessedPageId() { return pageBuffer.lastAccessedPageId(); }
    public synchronized Integer lastEvictedPageId() { return pageBuffer.lastEvictedPageId(); }
    public synchronized Boolean lastAccessWasHit() { return pageBuffer.lastAccessWasHit(); }
    public synchronized boolean isPageCached(int pageIndex) { return pageBuffer.isPageCached(pageIndex); }
    public synchronized long pageFileSizeBytes() throws IOException { return pageBuffer.pageFileSizeBytes(); }
    public synchronized PageBufferManager.Metrics pageMetrics() throws IOException { return pageBuffer.metrics(); }
    public synchronized void setPageReplacementPolicy(PageBufferManager.Policy policy) { pageBuffer.setPolicy(policy); }
    public synchronized PageBufferManager.Policy pageReplacementPolicy() { return pageBuffer.policy(); }
    public synchronized void resetPageMetrics() { pageBuffer.clearCacheAndResetMetrics(); }
    public Path csvDatasetPath() { return csvDatasetFile; }

    /** Append a read-only audit line. READ lines are informational and never drive recovery. */
    public synchronized void recordWalRead(long sequence, String description) throws IOException {
        String safe = description == null || description.isBlank() ? "READ" : description;
        String encoded = Base64.getEncoder().encodeToString(safe.getBytes(StandardCharsets.UTF_8));
        byte[] row = ("READ\t" + sequence + "\t" + encoded + System.lineSeparator()).getBytes(StandardCharsets.UTF_8);
        try (FileChannel channel = FileChannel.open(walFile, StandardOpenOption.CREATE,
                StandardOpenOption.WRITE, StandardOpenOption.APPEND)) {
            ByteBuffer buffer = ByteBuffer.wrap(row);
            while (buffer.hasRemaining()) channel.write(buffer);
            channel.force(true);
        }
    }

    public synchronized List<String> recentWalLines(int limit) throws IOException {
        if (!Files.exists(walFile)) return List.of("kernel.wal has not been created yet.");
        List<String> all = Files.readAllLines(walFile, StandardCharsets.UTF_8);
        int start = Math.max(0, all.size() - Math.max(1, limit));
        return all.subList(start, all.size()).stream().map(line -> {
            String[] p = line.split("\\t", 3);
            if (p.length >= 2 && "COMMIT".equals(p[0]))
                return "COMMIT | sequence=" + p[1] + " | durable state snapshot present";
            if (p.length >= 3 && "OP".equals(p[0])) {
                try { return "WAL OP | sequence=" + p[1] + " | " + new String(Base64.getDecoder().decode(p[2]), StandardCharsets.UTF_8); }
                catch (IllegalArgumentException ex) { return "WAL OP | sequence=" + p[1] + " | unreadable operation description"; }
            }
            if (p.length >= 3 && "READ".equals(p[0])) {
                try { return "READ AUDIT | sequence=" + p[1] + " | " + new String(Base64.getDecoder().decode(p[2]), StandardCharsets.UTF_8); }
                catch (IllegalArgumentException ex) { return "READ AUDIT | sequence=" + p[1] + " | unreadable read description"; }
            }
            return "Ignored/incomplete WAL line";
        }).toList();
    }

    /** Parses recent kernel.wal lines into structured rows for the GUI WAL Inspector table. */
    public synchronized List<WalEntry> structuredWalEntries(int limit) throws IOException {
        if (!Files.exists(walFile)) return List.of();
        List<String> all = Files.readAllLines(walFile, StandardCharsets.UTF_8);
        int start = Math.max(0, all.size() - Math.max(1, limit));
        List<WalEntry> entries = new ArrayList<>();
        for (int i = start; i < all.size(); i++) {
            String line = all.get(i);
            String[] p = line.split("\\t", 3);
            long seq = -1;
            if (p.length >= 2) {
                try { seq = Long.parseLong(p[1]); } catch (NumberFormatException ignored) { }
            }
            if (p.length >= 2 && "COMMIT".equals(p[0])) {
                entries.add(new WalEntry(i + 1, "COMMIT", seq, "Durable Base64 state snapshot forced to kernel.wal"));
            } else if (p.length >= 3 && "OP".equals(p[0])) {
                String decoded;
                try { decoded = new String(Base64.getDecoder().decode(p[2]), StandardCharsets.UTF_8); }
                catch (IllegalArgumentException ex) { decoded = "Unreadable OP payload"; }
                entries.add(new WalEntry(i + 1, "OP", seq, decoded));
            } else if (p.length >= 3 && "READ".equals(p[0])) {
                String decoded;
                try { decoded = new String(Base64.getDecoder().decode(p[2]), StandardCharsets.UTF_8); }
                catch (IllegalArgumentException ex) { decoded = "Unreadable READ payload"; }
                entries.add(new WalEntry(i + 1, "READ", seq, decoded));
            } else {
                entries.add(new WalEntry(i + 1, "PARTIAL", seq, "Ignored/incomplete WAL line (crash-safe)"));
            }
        }
        return List.copyOf(entries);
    }

    /**
     * Safe recovery-demo helper: clears derived students.tbl / courses.tbl / enrollments.tbl while keeping
     * kernel.wal completely intact so the user can visually prove WAL replay repairs derived table files.
     */
    public synchronized String simulateDerivedTableCrash() throws IOException {
        writeAtomic(root.resolve("students.tbl"), "student_id\tname_base64\temail_base64\n");
        writeAtomic(root.resolve("courses.tbl"), "course_id\tcode_base64\ttitle_base64\tcredits\n");
        writeAtomic(root.resolve("enrollments.tbl"), "enrollment_id\tstudent_id\tcourse_id\tsemester_base64\tgrade_base64\n");
        return "Simulated crash: cleared derived .tbl files while preserving durable kernel.wal (" +
                (Files.exists(walFile) ? Files.size(walFile) : 0) + " bytes). Click 'Replay WAL & Recover' to restore.";
    }

    public Path root() { return root; }

    private void persistTableFiles(DatabaseState state) throws IOException {
        StringBuilder students = new StringBuilder("student_id\tname_base64\temail_base64\n");
        for (Student s : state.students().values()) {
            students.append(s.id()).append('\t').append(b64(s.name())).append('\t').append(b64(s.email())).append('\n');
        }
        StringBuilder courses = new StringBuilder("course_id\tcode_base64\ttitle_base64\tcredits\n");
        for (Course c : state.courses().values()) {
            courses.append(c.id()).append('\t').append(b64(c.code())).append('\t')
                    .append(b64(c.title())).append('\t').append(c.credits()).append('\n');
        }
        StringBuilder enrollments = new StringBuilder("enrollment_id\tstudent_id\tcourse_id\tsemester_base64\tgrade_base64\n");
        for (Enrollment e : state.enrollments().values()) {
            enrollments.append(e.id()).append('\t').append(e.studentId()).append('\t').append(e.courseId()).append('\t')
                    .append(b64(e.semester())).append('\t').append(b64(e.grade())).append('\n');
        }
        writeAtomic(root.resolve("students.tbl"), students.toString());
        writeAtomic(root.resolve("courses.tbl"), courses.toString());
        writeAtomic(root.resolve("enrollments.tbl"), enrollments.toString());
        writeCsvFiles(state);
    }

    /** Writes human-readable CSV files (academic_records_500.csv, students.csv, courses.csv, enrollments.csv). */
    private void writeCsvFiles(DatabaseState state) throws IOException {
        StringBuilder studentsCsv = new StringBuilder("student_id,name,email\n");
        List<Student> sortedStudents = state.students().values().stream()
                .sorted(Comparator.comparingInt(Student::id)).toList();
        for (Student s : sortedStudents) {
            studentsCsv.append(s.id()).append(',')
                    .append(csvEscape(s.name())).append(',')
                    .append(csvEscape(s.email())).append('\n');
        }

        StringBuilder coursesCsv = new StringBuilder("course_id,course_code,title,credits\n");
        List<Course> sortedCourses = state.courses().values().stream()
                .sorted(Comparator.comparingInt(Course::id)).toList();
        for (Course c : sortedCourses) {
            coursesCsv.append(c.id()).append(',')
                    .append(csvEscape(c.code())).append(',')
                    .append(csvEscape(c.title())).append(',')
                    .append(c.credits()).append('\n');
        }

        StringBuilder enrollmentsCsv = new StringBuilder("enrollment_id,student_id,course_id,semester,grade\n");
        StringBuilder combinedCsv = new StringBuilder(
                "record_id,student_id,student_name,student_email,course_id,course_code,course_title,credits,enrollment_id,semester,grade\n");
        List<Enrollment> sortedEnrollments = state.enrollments().values().stream()
                .sorted(Comparator.comparingInt(Enrollment::id)).toList();
        int recordNo = 1;
        for (Enrollment e : sortedEnrollments) {
            enrollmentsCsv.append(e.id()).append(',')
                    .append(e.studentId()).append(',')
                    .append(e.courseId()).append(',')
                    .append(csvEscape(e.semester())).append(',')
                    .append(csvEscape(e.grade())).append('\n');

            Student s = state.students().get(e.studentId());
            Course c = state.courses().get(e.courseId());
            if (s != null && c != null) {
                combinedCsv.append(recordNo++).append(',')
                        .append(s.id()).append(',')
                        .append(csvEscape(s.name())).append(',')
                        .append(csvEscape(s.email())).append(',')
                        .append(c.id()).append(',')
                        .append(csvEscape(c.code())).append(',')
                        .append(csvEscape(c.title())).append(',')
                        .append(c.credits()).append(',')
                        .append(e.id()).append(',')
                        .append(csvEscape(e.semester())).append(',')
                        .append(csvEscape(e.grade())).append('\n');
            }
        }

        writeAtomic(root.resolve("students.csv"), studentsCsv.toString());
        writeAtomic(root.resolve("courses.csv"), coursesCsv.toString());
        writeAtomic(root.resolve("enrollments.csv"), enrollmentsCsv.toString());
        writeAtomic(csvDatasetFile, combinedCsv.toString());
    }

    private static String csvEscape(String value) {
        if (value == null) return "";
        if (value.contains(",") || value.contains("\"") || value.contains("\n")) {
            return "\"" + value.replace("\"", "\"\"") + "\"";
        }
        return value;
    }

    private void persistPages(DatabaseState state) throws IOException {
        List<byte[]> pages = new ArrayList<>();
        List<String> studentRows = new ArrayList<>();
        for (Student s : state.students().values()) {
            studentRows.add("S\t" + s.id() + "\t" + b64(s.name()) + "\t" + b64(s.email()));
        }
        List<String> courseRows = new ArrayList<>();
        for (Course c : state.courses().values()) {
            courseRows.add("C\t" + c.id() + "\t" + b64(c.code()) + "\t" + b64(c.title()) + "\t" + c.credits());
        }
        List<String> enrollmentRows = new ArrayList<>();
        for (Enrollment e : state.enrollments().values()) {
            enrollmentRows.add("E\t" + e.id() + "\t" + e.studentId() + "\t" + e.courseId()
                    + "\t" + b64(e.semester()) + "\t" + b64(e.grade()));
        }
        appendPages(pages, "STUDENT", studentRows);
        appendPages(pages, "COURSE", courseRows);
        appendPages(pages, "ENROLLMENT", enrollmentRows);
        pageBuffer.writePages(pages);
    }

    /** Packs up to eight row records into each fixed 4 KB page for this teaching prototype. */
    private static void appendPages(List<byte[]> output, String table, List<String> rows) throws IOException {
        int total = Math.max(1, (rows.size() + 7) / 8);
        for (int pageNo = 0; pageNo < total; pageNo++) {
            StringBuilder text = new StringBuilder("KERNELDB_PAGE_V1\tTABLE=").append(table)
                    .append("\tPAGE=").append(output.size()).append("\n");
            int from = pageNo * 8;
            int to = Math.min(rows.size(), from + 8);
            for (int i = from; i < to; i++) text.append(rows.get(i)).append('\n');
            byte[] payload = text.toString().getBytes(StandardCharsets.UTF_8);
            if (payload.length > PageBufferManager.PAGE_SIZE) {
                throw new IOException("A page group exceeded 4096 bytes; shorten unusually long row fields.");
            }
            byte[] page = new byte[PageBufferManager.PAGE_SIZE];
            System.arraycopy(payload, 0, page, 0, payload.length);
            output.add(page);
        }
    }

    private static void writeAtomic(Path target, String content) throws IOException {
        Path temp = target.resolveSibling(target.getFileName() + ".tmp");
        Files.writeString(temp, content, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE);
        try {
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException ex) {
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static String b64(String text) {
        return Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }
}
