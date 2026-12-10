package helix;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

public final class Main {
    private static final String OK = "{\"ok\":true}";
    private final Path frontend;
    private final AuthService auth;
    private final StudyService study;
    private final QuizService quizzes;

    Main(Path data, Path frontend, StudyAi ai) {
        this.frontend = frontend;
        FileStore store = new FileStore(data);
        Seeder.seed(store);
        Seeder.dateSeedRecords(store);
        auth = new AuthService(store);
        study = new StudyService(store, ai);
        quizzes = new QuizService(store, study);
    }

    public static void main(String[] args) throws IOException, ReflectiveOperationException {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : 8081;
        Path data = Path.of(args.length > 1 ? args[1] : "data");
        Path frontend = Path.of(args.length > 2 ? args[2] : "frontend");
        Main app = new Main(data, frontend, provider());
        HttpServer server = app.start(port);
        System.out.println("Helix running at http://127.0.0.1:" + server.getAddress().getPort());
    }

    HttpServer start(int port) throws IOException {
        String host = System.getenv("HELIX_HOST");
        if (host == null || host.isBlank()) host = "127.0.0.1";
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getByName(host.strip()), port), 0);
        server.createContext("/", this::handle);
        server.start();
        return server;
    }

    private static StudyAi provider() throws ReflectiveOperationException {
        String name = LlmStudyAi.config(System::getenv).apply("HELIX_AI_ADAPTER");
        if (name == null || name.isBlank()) return null;
        return Class.forName(name).asSubclass(StudyAi.class).getConstructor().newInstance();
    }

    private void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            try {
                String path = exchange.getRequestURI().getPath();
                if (path.startsWith("/api/")) {
                    json(exchange, 200, route(exchange, path));
                } else {
                    staticFile(exchange, path);
                }
            } catch (ApiException error) {
                if (error.status == 500) System.err.println("Data operation failed.");
                json(exchange, error.status, "{\"error\":" + Json.quote(error.getMessage()) + "}");
            } catch (RuntimeException error) {
                System.err.println("Unexpected request failure: " + error.getClass().getSimpleName());
                json(exchange, 500, "{\"error\":\"An unexpected error occurred.\"}");
            }
        }
    }

    private String route(HttpExchange exchange, String path) throws IOException {
        String method = exchange.getRequestMethod();
        String action = method + " " + path;
        Parameters params = new Parameters();
        params.addEncoded(exchange.getRequestURI().getRawQuery());
        boolean raw = action.equals("POST /api/upload") || action.equals("POST /api/documents/transcript");
        if (method.equals("POST") && !raw) {
            params.addEncoded(new String(body(exchange, 32_768), StandardCharsets.UTF_8));
        }

        switch (action) {
            case "POST /api/register":
                auth.register(params.get("name"), params.get("email"), params.get("password"));
                return OK;
            case "POST /api/login":
                return auth.login(params.get("email"), params.get("password"));
            default:
                break;
        }

        String token = params.get("token");
        User user = auth.require(token);
        return switch (action) {
            case "GET /api/me" -> AuthService.identity(user, null);
            case "POST /api/logout" -> { auth.logout(token); yield OK; }
            case "GET /api/courses" -> study.courses(user);
            case "POST /api/courses/delete" -> study.deleteCourse(user, params.id("courseId", false));
            case "POST /api/courses/create" -> study.createCourse(user, params.get("name"));
            case "GET /api/topics" -> study.topics(user, params.id("courseId", false));
            case "POST /api/topics/delete" -> study.deleteTopic(user,params.id("topicId",false));
            case "POST /api/topics/create" -> study.createTopic(user, params.id("courseId", false), params.get("name"));
            case "GET /api/documents" -> study.documents(user, params.id("topicId", false));
            case "GET /api/documents/text" -> study.documentText(user, params.id("documentId", false));
            case "POST /api/documents/delete" -> study.deleteDocument(user,params.id("documentId",false));
            case "POST /api/upload" -> study.upload(user, params.id("topicId", false), params.get("filename"),
                    body(exchange, ContentExtractor.MAX_UPLOAD));
            case "POST /api/documents/transcript" -> study.attachTranscript(user, params.id("documentId", false),
                    body(exchange, ContentExtractor.MAX_TEXT * 4));
            case "GET /api/flashcards" -> study.cards(user, params.id("topicId", false));
            case "POST /api/flashcards/set" -> study.generateSet(user, params.id("topicId", false));
            case "POST /api/flashcards/generate" -> study.generatePrivate(user, params.id("topicId", false));
            case "GET /api/quizzes" -> quizzes.list(user, params.id("courseId", false));
            case "POST /api/quizzes/create" -> quizzes.create(user, params.id("topicId", false), params.get("title"),
                    params.get("mode"), params.number("length"));
            case "POST /api/quizzes/delete" -> quizzes.delete(user, params.id("quizId", false));
            case "POST /api/quizzes/publish" -> quizzes.publish(user, params.id("quizId", false));
            case "POST /api/attempt/start" -> quizzes.start(user, params.id("quizId", false));
            case "POST /api/attempt/close" -> quizzes.abandon(user,params.id("attemptId",false));
            case "POST /api/attempt/step" -> quizzes.step(user,params.id("attemptId",false),params.number("index"),params.number("previous"),params.number("choice"));
            case "POST /api/attempt/finish" -> quizzes.finish(user,params.id("attemptId",false),params.number("index"),params.number("choice"));
            case "POST /api/attempt/next" -> quizzes.next(user, params.id("attemptId", false));
            case "POST /api/attempt/answer" -> quizzes.answer(user, params.id("attemptId", false),
                    params.id("questionId", false), params.number("answerIndex"));
            case "GET /api/attempt/result" -> quizzes.result(user, params.id("attemptId", false));
            case "GET /api/progress" -> quizzes.progress(user);
            case "GET /api/teacher/results" -> quizzes.teacherReport(user, params.id("quizId", false), false);
            case "GET /api/teacher/weakTopics" -> quizzes.teacherReport(user, params.id("quizId", false), true);
            case "GET /api/plans" -> study.weeklyPlans(user);
            case "POST /api/plans/delete" -> study.deleteWeeklyPlan(user,params.id("planId",false));
            case "POST /api/attempt/reset" -> quizzes.resetLearner(user);
            case "POST /api/plans/create" -> study.createWeeklyPlan(user,params.get("title"),params.get("hours"));
            case "GET /api/plan", "POST /api/plan/generate" -> study.plan(user, params.id("courseId", false),
                    method.equals("POST"));
            case "POST /api/chat" -> study.chat(user, params.id("courseId", false), params.id("topicId", true),
                    params.get("message"));
            default -> throw new MissingRecordException("Endpoint");
        };
    }

    private static byte[] body(HttpExchange exchange, int maximum) throws IOException {
        byte[] body = exchange.getRequestBody().readNBytes(maximum + 1);
        if (body.length > maximum) throw new ApiException(413, "Request exceeds the upload size limit.");
        return body;
    }

    private void staticFile(HttpExchange exchange, String path) throws IOException {
        if (!exchange.getRequestMethod().equals("GET")) throw new ApiException(405, "Use GET for frontend files.");
        String filename;
        String contentType;
        switch (path) {
            case "/", "/index.html" -> { filename = "index.html"; contentType = "text/html"; }
            case "/app.js" -> { filename = "app.js"; contentType = "text/javascript"; }
            case "/practice.html" -> { filename = "practice.html"; contentType = "text/html"; }
            case "/practice.js" -> { filename = "practice.js"; contentType = "text/javascript"; }
            case "/robot.svg" -> { filename = "robot.svg"; contentType = "image/svg+xml"; }
            case "/style.css" -> { filename = "style.css"; contentType = "text/css"; }
            default -> throw new MissingRecordException("Page");
        }
        Path file = frontend.resolve(filename);
        if (!Files.isRegularFile(file)) throw new MissingRecordException("Frontend file");
        send(exchange, 200, contentType, Files.readAllBytes(file));
    }

    private static void json(HttpExchange exchange, int status, String value) throws IOException {
        send(exchange, status, "application/json", value.getBytes(StandardCharsets.UTF_8));
    }

    private static void send(HttpExchange exchange, int status, String contentType, byte[] body) throws IOException {
        exchange.getResponseHeaders().set("Content-Type", contentType + "; charset=utf-8");
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.getResponseHeaders().set("Referrer-Policy", "no-referrer");
        exchange.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        exchange.sendResponseHeaders(status, body.length);
        exchange.getResponseBody().write(body);
    }

    private static final class Parameters {
        private final String[] names = new String[20];
        private final String[] values = new String[20];
        private int size;

        void addEncoded(String encoded) {
            if (encoded == null || encoded.isEmpty()) return;
            try {
                for (String pair : encoded.split("&", -1)) {
                    if (pair.isEmpty()) continue;
                    String[] parts = pair.split("=", 2);
                    String name = URLDecoder.decode(parts[0], StandardCharsets.UTF_8);
                    for (int i = 0; i < size; i++) {
                        if (names[i].equals(name)) throw new InvalidInputException("Duplicate request parameter.");
                    }
                    if (size == names.length) throw new InvalidInputException("Too many request parameters.");
                    names[size] = name;
                    values[size++] = parts.length == 2 ? URLDecoder.decode(parts[1], StandardCharsets.UTF_8) : "";
                }
            } catch (IllegalArgumentException error) {
                throw new InvalidInputException("Invalid URL encoding.");
            }
        }

        String get(String name) {
            for (int i = 0; i < size; i++) {
                if (names[i].equals(name)) return values[i];
            }
            return "";
        }

        int id(String name, boolean optional) {
            if (optional && get(name).isEmpty()) return 0;
            int id = number(name);
            if (id <= 0) throw new InvalidInputException(name + " must be a positive ID.");
            return id;
        }

        int number(String name) {
            try { return Integer.parseInt(get(name)); }
            catch (NumberFormatException error) {
                throw new InvalidInputException(name + " must be an integer.");
            }
        }
    }
}
