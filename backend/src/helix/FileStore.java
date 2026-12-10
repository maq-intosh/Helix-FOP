package helix;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.*;
import java.util.*;

final class FileStore {
    final Path root;
    Data data;
    private int revision;
    private boolean initializing;
    private static final String[] DELETE_ORDER = {
        "quiz_questions", "question_options", "course_plans", "weekly_plans", "quizzes",
        "questions", "cards", "documents", "topics", "enrollments", "courses", "users", "organizations", "storage_order"
    };

    FileStore(Path root) {
        this.root = root;
        try {
            Files.createDirectories(root);
            try (Connection db = open(); Statement sql = db.createStatement()) {
                db.setAutoCommit(false);
                int version = scalar(db, "PRAGMA user_version");
                if (version == 0) {
                    if (scalar(db, "SELECT count(*) FROM sqlite_master WHERE name NOT LIKE 'sqlite_%'") != 0)
                        throw new SQLException("Unrecognized nonempty database");
                    createSchema(sql);
                } else if (version != 1) {
                    throw new SQLException("Unsupported Helix database version " + version);
                }
                // Preserve source traversal order even for legacy records with unsorted IDs.
                sql.executeUpdate("CREATE TABLE IF NOT EXISTS storage_order (entity TEXT, id INTEGER, position INTEGER NOT NULL, PRIMARY KEY(entity,id), UNIQUE(entity,position))");
                sql.executeUpdate("CREATE TABLE IF NOT EXISTS storage_revision (singleton INTEGER PRIMARY KEY CHECK(singleton=1), revision INTEGER NOT NULL)");
                sql.executeUpdate("INSERT OR IGNORE INTO storage_revision VALUES(1,0)");
                revision = scalar(db, "SELECT revision FROM storage_revision WHERE singleton=1");
                if (version == 0) {
                    Path legacy = root.resolve("helix.txt");
                    if (Files.exists(legacy)) {
                        data = LegacySnapshot.read(legacy);
                        reportMissingUploads();
                    } else {
                        data = new Data();
                        initializing = true;
                        Seeder.seed(this);
                        Seeder.dateSeedRecords(this);
                        initializing = false;
                    }
                    persist(db);
                } else {
                    data = load(db);
                }
                db.commit();
            }
        } catch (Exception error) {
            throw new DataFileException(error);
        }
    }

    private static void createSchema(Statement sql) throws IOException, SQLException {
        try (InputStream file = FileStore.class.getResourceAsStream("/database/schema-v1.sql")) {
            if (file == null) throw new IOException("Missing database/schema-v1.sql on the classpath");
            String script = new String(file.readAllBytes(), StandardCharsets.UTF_8);
            for (String statement : script.split(";")) {
                String part = statement.strip();
                // The outer JDBC transaction also covers legacy import or initial seeding.
                if (!part.isEmpty() && !part.equals("BEGIN") && !part.equals("COMMIT"))
                    sql.executeUpdate(part);
            }
        }
    }

    private void reportMissingUploads() {
        for (int i = 0; i < data.documents.size(); i++) {
            Document doc = data.documents.get(i);
            if (doc.filename().equals("k-map-demo.txt") && doc.text().startsWith("A Karnaugh map groups adjacent cells")) continue;
            String ext = ContentExtractor.type(doc.filename());
            if (!Files.isRegularFile(root.resolve("uploads").resolve("doc-" + doc.id() + "." + ext)))
                System.err.println("Missing original upload for document " + doc.id() + ". Stored text was retained.");
        }
    }

    private Connection open() throws SQLException {
        Connection db = DriverManager.getConnection("jdbc:sqlite:" + root.resolve("helix.db").toAbsolutePath());
        try (Statement sql = db.createStatement()) {
            sql.execute("PRAGMA foreign_keys=ON");
            sql.execute("PRAGMA busy_timeout=5000");
        } catch (SQLException error) {
            db.close();
            throw error;
        }
        return db;
    }

    synchronized void save() {
        if (initializing) return;
        try (Connection db = open()) {
            db.setAutoCommit(false);
            try (PreparedStatement update = db.prepareStatement(
                    "UPDATE storage_revision SET revision=revision+1 WHERE singleton=1 AND revision=?")) {
                update.setInt(1, revision);
                if (update.executeUpdate() != 1) throw new SQLException("Concurrent change to this installation");
                persist(db);
                db.commit();
                revision++;
            }
        } catch (Exception failure) {
            try (Connection db = open()) {
                db.setAutoCommit(false);
                Data restored = load(db);
                for (int i = 0; i < data.results.size(); i++) restored.results.add(data.results.get(i));
                int current = scalar(db, "SELECT revision FROM storage_revision WHERE singleton=1");
                db.commit();
                data = restored;
                revision = current;
            } catch (Exception reload) {
                failure.addSuppressed(reload);
            }
            throw new DataFileException(failure);
        }
    }

    private static int scalar(Connection db, String sql) throws SQLException {
        try (Statement query = db.createStatement(); ResultSet rows = query.executeQuery(sql)) {
            if (!rows.next()) throw new SQLException("Missing database state");
            return rows.getInt(1);
        }
    }

    private static Integer optional(int id) { return id == 0 ? null : id; }

    // Cache one prepared statement per table for this transaction.
    private static final class Writer implements AutoCloseable {
        final Connection db;
        final Map<String, PreparedStatement> statements = new HashMap<>();
        Writer(Connection db) { this.db = db; }
        void row(String table, Object... values) throws SQLException {
            PreparedStatement insert = statements.get(table);
            if (insert == null) {
                String placeholders = String.join(",", Collections.nCopies(values.length, "?"));
                insert = db.prepareStatement("INSERT INTO " + table + " VALUES(" + placeholders + ")");
                statements.put(table, insert);
            }
            for (int i = 0; i < values.length; i++) insert.setObject(i + 1, values[i]);
            insert.executeUpdate();
        }
        void ordered(String table, int position, Object... values) throws SQLException {
            row(table, values);
            row("storage_order", table, values[0], position);
        }
        public void close() throws SQLException {
            for (PreparedStatement statement : statements.values()) statement.close();
        }
    }

    private void persist(Connection db) throws SQLException {
        try (Statement sql = db.createStatement(); Writer out = new Writer(db);
             PreparedStatement next = db.prepareStatement("UPDATE app_state SET next_id=? WHERE singleton=1")) {
            for (String table : DELETE_ORDER) sql.executeUpdate("DELETE FROM " + table);
            next.setInt(1, data.nextId);
            if (next.executeUpdate() != 1) throw new SQLException("Missing allocator");
            for (int i = 0; i < data.organizations.size(); i++) {
                Organization org = data.organizations.get(i);
                out.ordered("organizations", i, org.id(), org.domain(), org.name());
            }
            for (int i = 0; i < data.users.size(); i++) {
                User user = data.users.get(i);
                out.ordered("users", i, user.id, user.role().name(), optional(user.orgId), user.email, user.name, user.passwordHash);
            }
            for (int i = 0; i < data.courses.size(); i++) {
                Course course = data.courses.get(i);
                out.ordered("courses", i, course.id(), course.ownerId(), optional(course.orgId()), course.name(), course.archived(), course.createdOn());
            }
            for (int i = 0; i < data.enrollments.size(); i++) {
                Enrollment enrollment = data.enrollments.get(i);
                out.row("enrollments", enrollment.studentId(), enrollment.courseId());
            }
            for (int i = 0; i < data.topics.size(); i++) {
                Topic topic = data.topics.get(i);
                out.ordered("topics", i, topic.id(), topic.courseId(), topic.name(), topic.archived(), topic.createdOn());
            }
            for (int i = 0; i < data.documents.size(); i++) {
                Document doc = data.documents.get(i);
                out.ordered("documents", i, doc.id(), doc.topicId(), doc.uploaderId(), doc.filename(), doc.status().name(), doc.text());
            }
            for (int i = 0; i < data.cards.size(); i++) {
                Card card = data.cards.get(i);
                out.row("cards", i, card.topicId(), optional(card.ownerId()), card.setNumber(), card.front(), card.back());
            }
            for (int i = 0; i < data.questions.size(); i++) {
                PoolQuestion entry = data.questions.get(i);
                Question q = entry.question();
                out.ordered("questions", i, q.id, q.topicId, optional(entry.ownerId()), q.type(), q.level, q.prompt, q.answer, entry.current());
                for (int j = 0; j < q.options.length; j++) out.row("question_options", q.id, j, q.options[j]);
            }
            for (int i = 0; i < data.quizzes.size(); i++) {
                Quiz quiz = data.quizzes.get(i);
                out.ordered("quizzes", i, quiz.id(), quiz.ownerId(), quiz.courseId(), quiz.topicId(), quiz.title(), quiz.mode().name(), quiz.length(), quiz.shared(), quiz.published());
                for (int j = 0; j < quiz.questionIds().length; j++) out.row("quiz_questions", quiz.id(), j, quiz.questionIds()[j]);
            }
            for (int i = 0; i < data.plans.size(); i++) {
                Plan plan = data.plans.get(i);
                out.row("course_plans", plan.ownerId(), plan.courseId(), plan.text());
            }
            for (int i = 0; i < data.weeklyPlans.size(); i++) {
                WeeklyPlan plan = data.weeklyPlans.get(i);
                out.ordered("weekly_plans", i, plan.id(), plan.ownerId(), plan.title(), plan.minutes(), plan.sessions(), plan.guidance());
            }
        }
    }

    @FunctionalInterface
    private interface RowReader { void read(ResultSet r) throws SQLException; }

    private static void read(Connection db, String sql, RowReader reader) throws SQLException {
        try (Statement statement = db.createStatement(); ResultSet rows = statement.executeQuery(sql)) {
            while (rows.next()) reader.read(rows);
        }
    }

    private static void ordered(Connection db, String table, RowReader reader) throws SQLException {
        // Databases initialized from the standalone v1 schema fall back to allocator order.
        read(db, "SELECT t.* FROM " + table + " t LEFT JOIN storage_order s ON s.entity='" + table
                + "' AND s.id=t.id ORDER BY s.position,t.id", reader);
    }

    private static Data load(Connection db) throws SQLException {
        Data d = new Data();
        d.nextId = scalar(db, "SELECT next_id FROM app_state WHERE singleton=1");
        ordered(db, "organizations", r -> d.organizations.add(new Organization(r.getInt("id"), r.getString("domain"), r.getString("name"))));
        ordered(db, "users", r -> {
            int id = r.getInt("id"), org = r.getInt("org_id");
            String email = r.getString("email"), name = r.getString("name"), hash = r.getString("password_hash");
            d.users.add(switch (Role.valueOf(r.getString("role"))) {
                case TEACHER_ORG -> new Teacher(id, org, email, name, hash);
                case STUDENT_ORG -> new OrgStudent(id, org, email, name, hash);
                case STUDENT_PERSONAL -> new PersonalStudent(id, email, name, hash);
            });
        });
        ordered(db, "courses", r -> d.courses.add(new Course(r.getInt("id"), r.getInt("owner_id"), r.getInt("org_id"),
                r.getString("name"), r.getBoolean("archived"), r.getString("created_on"))));
        read(db, "SELECT * FROM enrollments ORDER BY rowid", r -> d.enrollments.add(new Enrollment(r.getInt("student_id"), r.getInt("course_id"))));
        ordered(db, "topics", r -> d.topics.add(new Topic(r.getInt("id"), r.getInt("course_id"), r.getString("name"),
                r.getBoolean("archived"), r.getString("created_on"))));
        ordered(db, "documents", r -> d.documents.add(new Document(r.getInt("id"), r.getInt("topic_id"), r.getInt("uploader_id"),
                r.getString("filename"), Extraction.valueOf(r.getString("status")), r.getString("extracted_text"))));
        read(db, "SELECT * FROM cards ORDER BY position", r -> d.cards.add(new Card(r.getInt("topic_id"), r.getInt("owner_id"),
                r.getString("front"), r.getString("back"), r.getInt("set_number"))));
        Map<Integer,List<String>> options = new HashMap<>();
        read(db, "SELECT * FROM question_options ORDER BY question_id,position", r ->
                options.computeIfAbsent(r.getInt("question_id"), key -> new ArrayList<>()).add(r.getString("option_text")));
        ordered(db, "questions", r -> {
            int id = r.getInt("id"), topic = r.getInt("topic_id"), level = r.getInt("level"), answer = r.getInt("answer_index");
            String prompt = r.getString("prompt");
            Question question = r.getString("kind").equals("TF")
                    ? new TrueFalseQuestion(id, topic, level, prompt, answer)
                    : new MultipleChoiceQuestion(id, topic, level, prompt, options.get(id).toArray(String[]::new), answer);
            d.questions.add(new PoolQuestion(r.getInt("owner_id"), question, r.getBoolean("is_current")));
        });
        Map<Integer,List<Integer>> members = new HashMap<>();
        read(db, "SELECT * FROM quiz_questions ORDER BY quiz_id,position", r ->
                members.computeIfAbsent(r.getInt("quiz_id"), key -> new ArrayList<>()).add(r.getInt("question_id")));
        ordered(db, "quizzes", r -> {
            int id = r.getInt("id");
            int[] pool = members.getOrDefault(id, List.of()).stream().mapToInt(Integer::intValue).toArray();
            d.quizzes.add(new Quiz(id, r.getInt("owner_id"), r.getInt("course_id"), r.getInt("topic_id"), r.getString("title"),
                    Mode.valueOf(r.getString("mode")), r.getInt("length"), r.getBoolean("shared"), r.getBoolean("published"), pool));
        });
        read(db, "SELECT * FROM course_plans ORDER BY rowid", r -> d.plans.add(new Plan(r.getInt("owner_id"), r.getInt("course_id"), r.getString("plan_text"))));
        ordered(db, "weekly_plans", r -> d.weeklyPlans.add(new WeeklyPlan(r.getInt("id"), r.getInt("owner_id"), r.getString("title"),
                r.getInt("minutes"), r.getString("sessions_json"), r.getString("guidance"))));
        return d;
    }
}
