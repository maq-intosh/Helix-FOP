package helix;

enum Role { TEACHER_ORG, STUDENT_ORG, STUDENT_PERSONAL }
enum Mode { EASY, MEDIUM, HARD, DYNAMIC }
enum Extraction { OK, NO_TEXT, FAILED }

abstract class User {
    final int id, orgId;
    final String email, name, passwordHash;

    User(int id, int orgId, String email, String name, String passwordHash) {
        this.id = id;
        this.orgId = orgId;
        this.email = email;
        this.name = name;
        this.passwordHash = passwordHash;
    }

    abstract Role role();
    abstract boolean sees(Course course, Data data);
    boolean canCreateCourse() { return false; }
    boolean canEdit(Course course) { return course.ownerId() == id && course.orgId() == orgId; }
    String dashboard() { return role() == Role.TEACHER_ORG ? "teacher" : "student"; }
}

final class Teacher extends User {
    Teacher(int id, int orgId, String email, String name, String hash) { super(id, orgId, email, name, hash); }
    Role role() { return Role.TEACHER_ORG; }
    boolean canCreateCourse() { return true; }
    boolean sees(Course course, Data data) { return canEdit(course); }
}

abstract class Student extends User {
    Student(int id, int orgId, String email, String name, String hash) { super(id, orgId, email, name, hash); }
}

final class OrgStudent extends Student {
    OrgStudent(int id, int orgId, String email, String name, String hash) { super(id, orgId, email, name, hash); }
    Role role() { return Role.STUDENT_ORG; }
    boolean canEdit(Course course) { return false; }
    boolean sees(Course course, Data data) {
        if (course.orgId() != orgId) return false;
        for (int i = 0; i < data.enrollments.size(); i++) {
            Enrollment row = data.enrollments.get(i);
            if (row.studentId() == id && row.courseId() == course.id()) return true;
        }
        return false;
    }
}

final class PersonalStudent extends Student {
    PersonalStudent(int id, String email, String name, String hash) { super(id, 0, email, name, hash); }
    Role role() { return Role.STUDENT_PERSONAL; }
    boolean canCreateCourse() { return true; }
    boolean sees(Course course, Data data) { return canEdit(course); }
}

record Organization(int id, String domain, String name) {}
record Enrollment(int studentId, int courseId) {}
record Course(int id, int ownerId, int orgId, String name, boolean archived, String createdOn) {
    Course(int id, int ownerId, int orgId, String name) { this(id, ownerId, orgId, name, false, java.time.LocalDate.now().toString()); }
}
record Topic(int id, int courseId, String name, boolean archived, String createdOn) {
    Topic(int id,int courseId,String name){this(id,courseId,name,false,java.time.LocalDate.now().toString());}
}
record Document(int id, int topicId, int uploaderId, String filename, Extraction status, String text) {}
record Card(int topicId, int ownerId, String front, String back, int setNumber) {
    Card(int topicId,int ownerId,String front,String back) { this(topicId,ownerId,front,back,0); }
}
record WeeklyPlan(int id, int ownerId, String title, int minutes, String sessions, String guidance) {}
record Plan(int ownerId, int courseId, String text) {}

abstract class Question {
    final int id, topicId, level;
    final String prompt;
    final String[] options;
    final int answer;

    Question(int id, int topicId, int level, String prompt, String[] options, int answer) {
        this.id = id;
        this.topicId = topicId;
        this.level = level;
        this.prompt = prompt;
        this.options = options;
        this.answer = answer;
    }

    abstract String type();

    String clientJson() {
        StringBuilder choices = new StringBuilder("[");
        for (String option : options) Json.add(choices, Json.quote(option));
        return "{\"id\":" + id + ",\"topicId\":" + topicId + ",\"level\":" + level
                + ",\"type\":" + Json.quote(type()) + ",\"prompt\":" + Json.quote(prompt)
                + ",\"options\":" + choices.append(']') + "}";
    }
}

final class MultipleChoiceQuestion extends Question {
    MultipleChoiceQuestion(int id, int topic, int level, String text, String[] options, int answer) {
        super(id, topic, level, text, options, answer);
    }
    String type() { return "MC"; }
}

final class TrueFalseQuestion extends Question {
    TrueFalseQuestion(int id, int topic, int level, String text, int answer) {
        super(id, topic, level, text, new String[]{"True", "False"}, answer);
    }
    String type() { return "TF"; }
}

record PoolQuestion(int ownerId, Question question, boolean current) {
    PoolQuestion(int ownerId, Question question) { this(ownerId, question, true); }
}
record Quiz(int id, int ownerId, int courseId, int topicId, String title, Mode mode,
            int length, boolean shared, boolean published, int[] questionIds) {}
record Result(int id, int studentId, int quizId, int topicId, int earned, int possible,
              int answered, int correct, int readiness, String review) {
    Result(int id,int studentId,int quizId,int topicId,int earned,int possible,int answered,int correct,int readiness) {
        this(id,studentId,quizId,topicId,earned,possible,answered,correct,readiness,"[]");
    }
    int percent() { return Math.round(100f * earned / possible); }
    String grade() {
        int value = percent();
        if (value >= 90) return "A";
        if (value >= 80) return "B";
        if (value >= 70) return "C";
        if (value >= 60) return "D";
        return "F";
    }
}

final class Rows<T> {
    private final T[] rows;
    private int count;

    Rows(T[] rows) { this.rows = rows; }
    int size() { return count; }
    T get(int index) { return rows[index]; }
    void set(int index, T value) { rows[index] = value; }
    void requireRoom(int additional) {
        if (additional > rows.length - count) throw new CapacityExceededException();
    }
    void add(T value) {
        requireRoom(1);
        rows[count++] = value;
    }
    void remove(int index) {
        for (int i = index; i + 1 < count; i++) rows[i] = rows[i + 1];
        rows[--count] = null;
    }
}

final class Data {
    final Rows<Organization> organizations = new Rows<>(new Organization[40]);
    final Rows<User> users = new Rows<>(new User[500]);
    final Rows<Course> courses = new Rows<>(new Course[300]);
    final Rows<Enrollment> enrollments = new Rows<>(new Enrollment[2000]);
    final Rows<Topic> topics = new Rows<>(new Topic[1000]);
    final Rows<Document> documents = new Rows<>(new Document[1000]);
    final Rows<Card> cards = new Rows<>(new Card[5000]);
    final Rows<PoolQuestion> questions = new Rows<>(new PoolQuestion[5000]);
    final Rows<Quiz> quizzes = new Rows<>(new Quiz[200]);
    final Rows<Result> results = new Rows<>(new Result[2000]);
    final Rows<WeeklyPlan> weeklyPlans = new Rows<>(new WeeklyPlan[1500]);
    final Rows<Plan> plans = new Rows<>(new Plan[3000]);
    int nextId = 1;

    int id() { return nextId++; }
}

final class Json {
    private Json() {}

    static String quote(String text) {
        StringBuilder escaped = new StringBuilder("\"");
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            switch (ch) {
                case '\\' -> escaped.append("\\\\");
                case '"' -> escaped.append("\\\"");
                case '\n' -> escaped.append("\\n");
                case '\r' -> escaped.append("\\r");
                case '\t' -> escaped.append("\\t");
                default -> {
                    if (ch < 32) escaped.append(String.format("\\u%04x", (int) ch));
                    else escaped.append(ch);
                }
            }
        }
        return escaped.append('"').toString();
    }

    static void add(StringBuilder array, String value) {
        if (array.length() > 1) array.append(',');
        array.append(value);
    }
}
