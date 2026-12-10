package helix;

import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class CoreDemo {
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    private String origin;
    private int checks;

    public static void main(String[] args) throws Exception {
        new CoreDemo().run();
    }

    private void run() throws Exception {
        Path data = Files.createTempDirectory("helix-core-demo-");
        check(QuizService.readiness(9,10) == 90, "Mixed-level readiness");
        check(QuizService.readiness(7,10) == 70, "Unassessed high band");
        String stale;
        int finished, reviewed;
        HttpServer first = new Main(data, Path.of("frontend"), new FixtureAi()).start(0);
        try {
            origin = "http://127.0.0.1:" + first.getAddress().getPort();
            call("GET", "courses", "", 401);
            call("POST", "register", "name=New&email=another@demo.edu&password=LongPassword123", 400);
            call("POST", "register", "name=New&email=new@example.com&password=LongPassword123", 200);
            call("POST", "register", "name=New&email=new@example.com&password=LongPassword123", 400);
            check(call("POST", "login", "email=nobody@example.com&password=wrong", 401)
                    .equals(call("POST", "login", "email=student@demo.edu&password=wrong", 401)), "Generic login failures");
            String teacher = login("teacher@demo.edu", "HelixDemo42");
            String student = login("student@demo.edu", "HelixDemo42");
            String personal = login("new@example.com", "LongPassword123");
            stale = student;
            check(call("GET", "me?token=" + teacher, "", 200).contains("TEACHER_ORG"), "Teacher role");
            int orgCourse = number(call("GET", "courses?token=" + student, "", 200), "id");
            int orgTopic = number(call("GET", "topics?courseId=" + orgCourse + "&token=" + student, "", 200), "id");
            call("GET", "topics?courseId=" + orgCourse + "&token=" + personal, "", 403);
            call("POST", "topics/create", "courseId=" + orgCourse + "&name=Blocked&token=" + student, 403);
            int ownCourse = number(call("POST", "courses/create", "name=My+Course&token=" + personal, 200), "id");
            int ownTopic = number(call("POST", "topics/create", "courseId=" + ownCourse + "&name=My+Topic&token=" + personal, 200), "id");
            int doc = number(call("POST", "upload?topicId=" + ownTopic + "&filename=lesson.txt&token=" + personal,
                    "Sample text needs to survive a restart.", 200), "id");
            call("GET", "documents/text?documentId=" + doc + "&token=" + teacher, "", 403);
            check(call("GET", "documents/text?documentId=" + doc + "&token=" + personal, "", 200)
                    .contains("survive a restart."), "Read the extracted document");
            check(call("GET", "flashcards?topicId=" + ownTopic + "&token=" + personal, "", 200)
                    .contains("Fixture front"), "AI-generated flashcards");
            check(call("POST", "plan/generate", "courseId=" + ownCourse + "&token=" + personal, 200)
                    .contains("Practice topic"), "Private study plan");
            check(call("POST", "chat", "courseId=" + ownCourse + "&topicId=" + ownTopic + "&message=help&token=" + personal, 200)
                    .contains("Sample text"), "Scoped chat receives document context");
            check(call("POST", "upload?topicId=" + ownTopic + "&filename=slides.pptx&token=" + personal,
                    office("ppt/slides/slide1.xml", "<p><t>Slide content</t></p>"), 200).contains("\"status\":\"OK\""),
                    "PPTX extraction");
            check(call("POST", "upload?topicId=" + ownTopic + "&filename=notes.docx&token=" + personal,
                    office("word/document.xml", "<p><t>Word content</t></p>"), 200).contains("\"status\":\"OK\""),
                    "DOCX extraction");
            check(call("POST", "upload?topicId=" + ownTopic + "&filename=bad.docx&token=" + personal,
                    "Corrupt", 200).contains("\"status\":\"FAILED\""), "Extraction failure state");
            String video = call("POST", "upload?topicId=" + ownTopic + "&filename=lesson.mp4&token=" + personal,
                    "Test video bytes", 200);
            check(video.contains("\"status\":\"NO_TEXT\""), "MP4 awaits transcript");
            int videoId = number(video, "id");
            call("POST", "documents/transcript?documentId=" + videoId + "&token=" + teacher, "Other user", 403);
            check(call("POST", "documents/transcript?documentId=" + videoId + "&token=" + personal,
                    "Video transcript supplied by uploader.", 200).contains("\"status\":\"OK\""), "Transcript updates the document");

            int draft = number(call("POST", "quizzes/create", "topicId=" + orgTopic
                    + "&title=Teacher+Draft&mode=EASY&length=2&token=" + teacher, 200), "id");
            check(!call("GET", "quizzes?courseId=" + orgCourse + "&token=" + student, "", 200)
                    .contains("Teacher Draft"), "Unpublished quiz hidden");
            call("POST", "quizzes/publish", "quizId=" + draft + "&token=" + student, 403);
            call("POST", "quizzes/publish", "quizId=" + draft + "&token=" + teacher, 200);
            check(call("GET", "quizzes?courseId=" + orgCourse + "&token=" + student, "", 200)
                    .contains("Teacher Draft"), "Published quiz visible");
            call("POST", "quizzes/create", "topicId=" + orgTopic
                    + "&title=Student+Private&mode=EASY&length=2&token=" + student, 403);
            int privateQuiz = number(call("POST","quizzes/create","topicId="+ownTopic
                    +"&title=Student+Private&mode=EASY&length=2&token="+personal,200),"id");
            check(!call("GET", "quizzes?courseId=" + orgCourse + "&token=" + teacher, "", 200)
                    .contains("Student Private"), "Private personal quiz hidden from teacher");
            call("GET", "teacher/results?quizId=" + privateQuiz + "&token=" + teacher, "", 403);

            int adaptive = number(call("POST", "quizzes/create", "topicId=" + ownTopic
                    + "&title=Adaptive&mode=DYNAMIC&length=7&token=" + personal, 200), "id");
            int[] expectedLevels = {3, 4, 5, 4, 3, 2, 1};
            int[] selections = {0, 0, 1, 1, 1, 1, 0};
            int run = number(call("POST", "attempt/start", "quizId=" + adaptive + "&token=" + personal, 200), "attemptId");
            String runForm = "&attemptId=" + run + "&token=" + personal;
            for (int i = 0; i < expectedLevels.length; i++) {
                String question = call("POST", "attempt/step", "index=" + i + "&previous=" + (i - 1)
                        + "&choice=" + (i == 0 ? -1 : selections[i - 1]) + runForm, 200);
                check(number(question, "level") == expectedLevels[i], "Adaptive difficulty at step " + i);
            }
            String score = call("POST", "attempt/finish", "index=6&choice=0" + runForm, 200);
            check(number(score, "readinessPercent") == 36, "Adaptive preparedness counts eight of 22 available points");
            int repeat = number(call("POST", "attempt/start", "quizId=" + adaptive + "&token=" + personal, 200), "attemptId");
            String opening = call("POST", "attempt/step", "index=0&previous=-1&choice=-1&attemptId=" + repeat + "&token=" + personal, 200);
            check(number(opening, "level") == 3, "New attempt starts independently");

            int sharedQuiz = number(call("GET", "quizzes?courseId=" + orgCourse + "&token=" + student, "", 200), "id");
            int attempt = number(call("POST", "attempt/start", "quizId=" + sharedQuiz + "&token=" + student, 200), "attemptId");
            String answerForm = "attemptId=" + attempt + "&token=" + student;
            for (int i = 0; i < 3; i++) {
                String question = call("POST", "attempt/next", answerForm, 200);
                check(!question.contains("\"answer") && question.contains("\"options\""), "Question withholds answer key");
                if (i == 0) {
                    check(number(question, "level") == 2, "Dynamic starts at medium");
                    call("POST", "attempt/answer", answerForm + "&questionId=999999&answerIndex=0", 409);
                }
                if (i == 1) check(number(question, "level") == 3, "Correct answer raises difficulty");
                call("POST", "attempt/answer", answerForm + "&questionId=" + number(question, "id") + "&answerIndex=0", 200);
            }
            finished = attempt;
            check(call("GET", "attempt/result?attemptId=" + finished + "&token=" + student, "", 200)
                    .contains("\"grade\""), "Persisted result");
            call("GET", "attempt/result?attemptId=" + finished + "&token=" + personal, "", 403);
            check(call("GET", "teacher/results?quizId=" + sharedQuiz + "&token=" + teacher, "", 200)
                    .contains("\"id\":" + finished), "Teacher sees shared quiz results");
            call("GET", "teacher/weakTopics?quizId=" + sharedQuiz + "&token=" + teacher, "", 200);
            int nextAttempt = number(call("POST","attempt/start","quizId="+sharedQuiz+"&token="+student,200),"attemptId");
            reviewed = nextAttempt;
            String nav = "&attemptId="+nextAttempt+"&token="+student;
            call("POST","attempt/step","index=0&previous=-1&choice=-1"+nav,200);
            call("POST","attempt/finish","index=0&choice=0"+nav,400);
            call("POST","attempt/step","index=1&previous=0&choice=1"+nav,200);
            call("POST","attempt/step","index=0&previous=1&choice=0"+nav,200);
            call("POST","attempt/step","index=1&previous=0&choice=0"+nav,200);
            call("POST","attempt/step","index=2&previous=1&choice=0"+nav,200);
            check(call("POST","attempt/finish","index=2&choice=0"+nav,200).contains("\"selected\":"),"Review includes chosen answers");
            String report=call("GET","teacher/results?quizId="+sharedQuiz+"&token="+teacher,"",200);
            check(report.contains("\"id\":"+finished+",") && !report.contains("\"id\":"+reviewed+","),"First completed attempt appears in class results");
            for (int i=1;i<=5;i++)
                check(call("POST","flashcards/set","topicId="+ownTopic+"&token="+personal,200).contains("\"setNumber\":"+i),"Stored deck "+i);
            call("POST","flashcards/set","topicId="+ownTopic+"&token="+personal,409);
            for(int i=0;i<3;i++)call("POST","plans/create","title=Week"+i+"&hours=3.5&token="+personal,200);
            call("POST","plans/create","title=Extra&hours=2&token="+personal,409);
            call("POST", "documents/delete", "documentId=" + doc + "&token=" + student, 403);
            call("POST", "documents/delete", "documentId=" + videoId + "&token=" + personal, 200);
            check(!call("GET", "documents?topicId=" + ownTopic + "&token=" + personal, "", 200)
                    .contains("lesson.mp4"), "Removed upload disappears from the topic");
            call("POST", "logout", "token=" + personal, 200);
            call("GET", "me?token=" + personal, "", 401);
            check(new String(Files.readAllBytes(data.resolve("helix.db")), java.nio.charset.StandardCharsets.ISO_8859_1)
                    .startsWith("SQLite format 3"), "SQLite database on disk");
        } finally {
            first.stop(0);
        }

        HttpServer second = new Main(data, Path.of("frontend"), null).start(0);
        try {
            origin = "http://127.0.0.1:" + second.getAddress().getPort();
            call("GET", "me?token=" + stale, "", 401);
            String personal = login("new@example.com", "LongPassword123");
            int courseId = number(call("GET", "courses?token=" + personal, "", 200), "id");
            int topicId = number(call("GET", "topics?courseId=" + courseId + "&token=" + personal, "", 200), "id");
            String documents = call("GET", "documents?topicId=" + topicId + "&token=" + personal, "", 200);
            check(documents.contains("slides.pptx") && !documents.contains("lesson.mp4"), "Remaining uploads and deletions survive restart");
            check(call("GET", "plan?courseId=" + courseId + "&token=" + personal, "", 200)
                    .contains("Practice topic"), "Cached plan persists without a provider");
            call("POST", "flashcards/generate", "topicId=" + topicId + "&token=" + personal, 503);
            check(call("GET","plans?token="+personal,"",200).contains("\"minutes\":210"),"Weekly budget survives restart");
            check(call("GET","flashcards?topicId="+topicId+"&token="+personal,"",200).contains("\"setNumber\":5"),"Deck numbers survive restart");
            String student = login("student@demo.edu", "HelixDemo42");
            call("GET","attempt/result?attemptId="+reviewed+"&token="+student,"",404);
            call("GET", "attempt/result?attemptId=" + finished + "&token=" + student, "", 404);
        } finally {
            second.stop(0);
        }
        System.out.println("CoreDemo passed " + checks + " checks.");
        System.out.println("Demo database: " + data.resolve("helix.db"));
    }

    private String login(String email, String password) throws Exception {
        String response = call("POST", "login", "email=" + email + "&password=" + password, 200);
        Matcher found = Pattern.compile("\"token\":\"([0-9a-f]{32})\"").matcher(response);
        check(found.find(), "Login returned a token");
        return found.group(1);
    }

    private String call(String method, String path, String body, int status) throws Exception {
        return call(method, path, body.getBytes(StandardCharsets.UTF_8), status);
    }

    private String call(String method, String path, byte[] body, int status) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(origin + "/api/" + path))
                .timeout(Duration.ofSeconds(5))
                .method(method, body.length == 0 ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofByteArray(body))
                .build();
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
        check(response.statusCode() == status, method + " " + path.split("\\?", 2)[0]
                + " expected " + status + " but got " + response.statusCode() + ": " + response.body());
        return response.body();
    }

    private void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
        checks++;
    }

    private int number(String json, String field) {
        Matcher match = Pattern.compile("\"" + field + "\":(\\d+)").matcher(json);
        check(match.find(), "Missing numeric response field: " + field);
        return Integer.parseInt(match.group(1));
    }

    private static byte[] office(String filename, String xml) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream archive = new ZipOutputStream(bytes)) {
            archive.putNextEntry(new ZipEntry(filename));
            archive.write(xml.getBytes(StandardCharsets.UTF_8));
        }
        return bytes.toByteArray();
    }

    private static final class FixtureAi implements StudyAi {
        public DraftQuestion[] quiz(String topic, String source, String mode, int[] counts, String previous) {
            if (!mode.equals("DYNAMIC")) return StudyAi.super.quiz(topic, source, mode, counts, previous);
            for (String fragment : new String[]{"survive a restart", "Slide content", "Word content", "Video transcript"})
                if (!source.contains(fragment)) throw new AssertionError("Missing topic material: " + fragment);
            DraftQuestion[] questions = new DraftQuestion[java.util.Arrays.stream(counts).sum()];
            int index = 0;
            for (int level = 1; level <= counts.length; level++)
                for (int i = 0; i < counts[level - 1]; i++)
                    questions[index++] = new DraftQuestion("TF", level, "Adaptive example " + level + "." + i, null, 0);
            return questions;
        }

        private int decks;
        public DraftCard[] deck(String topic,String source,String previous) {
            DraftCard[] cards = new DraftCard[10];
            if(decks>0 && !previous.contains("Set "+decks+" card 0")) throw new AssertionError("Missing previous topic prompts");
            decks++;
            for(int i=0;i<10;i++) cards[i]=new DraftCard("Set "+decks+" card "+i,"Answer "+i);
            return cards;
        }
        public Material generate(String topic, String text) {
            DraftCard[] cards = new DraftCard[8];
            DraftQuestion[] questions = new DraftQuestion[15];
            for (int i = 0; i < cards.length; i++) cards[i] = new DraftCard("Fixture front " + i, "Fixture back " + i);
            for (int i = 0; i < questions.length; i++) {
                questions[i] = new DraftQuestion("TF", i / 5 + 1, "Fixture question " + i, null, 0);
            }
            return new Material(cards, questions);
        }

        public String plan(String course, String context) { return "Practice topic in " + course; }
        public String chat(String context, String message) { return context; }
    }
}
