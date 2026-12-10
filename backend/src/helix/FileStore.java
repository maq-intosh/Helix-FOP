package helix;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Base64;

final class FileStore {
    final Path root;
    private final Path file;
    Data data;

    FileStore(Path root) {
        this.root = root;
        file = root.resolve("helix.txt");
        data = load();
    }

    private Data load() {
        Data state = new Data();
        if (!Files.exists(file)) return state;
        try (BufferedReader reader = Files.newBufferedReader(file)) {
            if (!"HELIX|1".equals(reader.readLine())) throw new IOException("Unknown data format");
            String line;
            while ((line = reader.readLine()) != null) readRow(state, line.split("\\|", -1));
            return state;
        } catch (IOException | RuntimeException error) {
            throw new DataFileException(error);
        }
    }

    void save() {
        try {
            Files.createDirectories(root);
            Path pending = Files.createTempFile(root, "helix-", ".tmp");
            try {
                try (BufferedWriter out = Files.newBufferedWriter(pending)) {
                    writeState(out, data);
                }
                Files.move(pending, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } finally {
                Files.deleteIfExists(pending);
            }
        } catch (IOException | RuntimeException error) {
            data = load();
            throw new DataFileException(error);
        }
    }

    private static void writeState(BufferedWriter out, Data data) throws IOException {
        row(out, "HELIX", 1);
        row(out, "NEXT", data.nextId);
        for (int i = 0; i < data.organizations.size(); i++) {
            Organization x = data.organizations.get(i);
            row(out, "ORG", x.id(), enc(x.domain()), enc(x.name()));
        }
        for (int i = 0; i < data.users.size(); i++) {
            User x = data.users.get(i);
            row(out, "USER", x.id, x.role(), x.orgId, enc(x.email), enc(x.name), x.passwordHash);
        }
        for (int i = 0; i < data.courses.size(); i++) {
            Course x = data.courses.get(i);
            row(out, "COURSE", x.id(), x.ownerId(), x.orgId(), enc(x.name()), x.archived(), x.createdOn());
        }
        for (int i = 0; i < data.enrollments.size(); i++) {
            Enrollment x = data.enrollments.get(i);
            row(out, "ENROL", x.studentId(), x.courseId());
        }
        for (int i = 0; i < data.topics.size(); i++) {
            Topic x = data.topics.get(i);
            row(out, "TOPIC", x.id(), x.courseId(), enc(x.name()), x.archived(), x.createdOn());
        }
        for (int i = 0; i < data.documents.size(); i++) {
            Document x = data.documents.get(i);
            row(out, "DOC", x.id(), x.topicId(), x.uploaderId(), enc(x.filename()), x.status(), enc(x.text()));
        }
        for (int i = 0; i < data.cards.size(); i++) {
            Card x = data.cards.get(i);
            row(out, "CARD", x.topicId(), x.ownerId(), enc(x.front()), enc(x.back()), x.setNumber());
        }
        for (int i = 0; i < data.questions.size(); i++) {
            PoolQuestion entry = data.questions.get(i);
            Question x = entry.question();
            row(out, "Q", entry.ownerId(), x.id, x.topicId, x.level, x.answer, x.type(),
                    enc(x.prompt), enc(String.join("\n", x.options)), entry.current());
        }
        for (int i = 0; i < data.quizzes.size(); i++) {
            Quiz x = data.quizzes.get(i);
            row(out, "QUIZ", x.id(), x.ownerId(), x.courseId(), x.topicId(), enc(x.title()),
                    x.mode(), x.length(), x.shared(), x.published(), ints(x.questionIds()));
        }
        for (int i = 0; i < data.weeklyPlans.size(); i++) {
            WeeklyPlan x = data.weeklyPlans.get(i);
            row(out,"WEEK",x.ownerId(),enc(x.title()),x.minutes(),enc(x.sessions()),enc(x.guidance()),x.id());
        }
        for (int i = 0; i < data.plans.size(); i++) {
            Plan x = data.plans.get(i);
            row(out, "PLAN", x.ownerId(), x.courseId(), enc(x.text()));
        }
    }

    private static void readRow(Data data, String[] c) throws IOException {
        switch (c[0]) {
            case "NEXT" -> data.nextId = num(c, 1);
            case "ORG" -> data.organizations.add(new Organization(num(c, 1), dec(c[2]), dec(c[3])));
            case "USER" -> {
                int id = num(c, 1), org = num(c, 3);
                String email = dec(c[4]), name = dec(c[5]);
                User user = switch (Role.valueOf(c[2])) {
                    case TEACHER_ORG -> new Teacher(id, org, email, name, c[6]);
                    case STUDENT_ORG -> new OrgStudent(id, org, email, name, c[6]);
                    case STUDENT_PERSONAL -> new PersonalStudent(id, email, name, c[6]);
                };
                data.users.add(user);
            }
            case "COURSE" -> data.courses.add(new Course(num(c, 1), num(c, 2), num(c, 3), dec(c[4]), c.length > 5 && Boolean.parseBoolean(c[5]), c.length > 6 ? c[6] : ""));
            case "ENROL" -> data.enrollments.add(new Enrollment(num(c, 1), num(c, 2)));
            case "TOPIC" -> data.topics.add(new Topic(num(c, 1), num(c, 2), dec(c[3]), c.length>4 && Boolean.parseBoolean(c[4]),c.length>5?c[5]:""));
            case "DOC" -> data.documents.add(new Document(num(c, 1), num(c, 2), num(c, 3),
                    dec(c[4]), Extraction.valueOf(c[5]), dec(c[6])));
            case "CARD" -> data.cards.add(new Card(num(c, 1), num(c, 2), dec(c[3]), dec(c[4]), c.length>5 ? num(c,5) : 0));
            case "Q" -> {
                int id = num(c, 2), topic = num(c, 3), level = num(c, 4), answer = num(c, 5);
                Question question = switch (c[6]) {
                    case "MC" -> new MultipleChoiceQuestion(id, topic, level, dec(c[7]), dec(c[8]).split("\n", -1), answer);
                    case "TF" -> new TrueFalseQuestion(id, topic, level, dec(c[7]), answer);
                    default -> throw new IOException("Unknown question type");
                };
                data.questions.add(new PoolQuestion(num(c, 1), question, c.length < 10 || Boolean.parseBoolean(c[9])));
            }
            case "QUIZ" -> data.quizzes.add(new Quiz(num(c, 1), num(c, 2), num(c, 3), num(c, 4),
                    dec(c[5]), Mode.valueOf(c[6]), num(c, 7), Boolean.parseBoolean(c[8]),
                    Boolean.parseBoolean(c[9]), readInts(c[10])));
            case "RESULT" -> { /* Legacy scores expire when the server restarts. */ }
            case "WEEK" -> data.weeklyPlans.add(new WeeklyPlan(c.length>6?num(c,6):data.id(),num(c,1),dec(c[2]),num(c,3),dec(c[4]),dec(c[5])));
            case "PLAN" -> data.plans.add(new Plan(num(c, 1), num(c, 2), dec(c[3])));
            default -> throw new IOException("Unknown data row");
        }
    }

    private static void row(BufferedWriter out, Object... values) throws IOException {
        for (int i = 0; i < values.length; i++) {
            if (i > 0) out.write('|');
            out.write(values[i].toString());
        }
        out.newLine();
    }

    private static int num(String[] values, int index) { return Integer.parseInt(values[index]); }
    private static String enc(String value) {
        return Base64.getEncoder().encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }
    private static String dec(String value) {
        return new String(Base64.getDecoder().decode(value), StandardCharsets.UTF_8);
    }
    private static String ints(int[] values) {
        StringBuilder text = new StringBuilder();
        for (int value : values) {
            if (text.length() > 0) text.append(',');
            text.append(value);
        }
        return text.toString();
    }
    private static int[] readInts(String text) {
        if (text.isEmpty()) return new int[0];
        String[] items = text.split(",");
        int[] values = new int[items.length];
        for (int i = 0; i < items.length; i++) values[i] = Integer.parseInt(items[i]);
        return values;
    }
}
