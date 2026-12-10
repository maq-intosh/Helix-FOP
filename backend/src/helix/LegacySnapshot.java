package helix;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;

final class LegacySnapshot {
    static Data read(Path file) {
        Data state = new Data();
        try (BufferedReader reader = Files.newBufferedReader(file)) {
            if (!"HELIX|1".equals(reader.readLine())) throw new IOException("Unknown data format");
            String line;
            while ((line = reader.readLine()) != null) readRow(state, line.split("\\|", -1));
            return state;
        } catch (IOException | RuntimeException error) {
            throw new DataFileException(error);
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

    private static int num(String[] values, int index) { return Integer.parseInt(values[index]); }
    private static String dec(String value) {
        return new String(Base64.getDecoder().decode(value), StandardCharsets.UTF_8);
    }
    private static int[] readInts(String text) {
        if (text.isEmpty()) return new int[0];
        String[] items = text.split(",");
        int[] values = new int[items.length];
        for (int i = 0; i < items.length; i++) values[i] = Integer.parseInt(items[i]);
        return values;
    }
}
