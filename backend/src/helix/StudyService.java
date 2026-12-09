package helix;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

final class StudyService {
    private static final String CHAT_BUSY = "The server is busy. Please try again.";
    private final Semaphore chatSlots = new Semaphore(2);
    private static final int CONTEXT_LIMIT = 12_000;
    private final FileStore store;
    private final StudyAi ai;

    StudyService(FileStore store, StudyAi ai) {
        this.store = store;
        this.ai = ai;
    }

    Data data() { return store.data; }

    Course course(User user, int courseId) {
        for (int i = 0; i < data().courses.size(); i++) {
            Course course = data().courses.get(i);
            if (course.archived() || course.id() != courseId) continue;
            if (!user.sees(course, data())) throw new AccessDeniedException();
            return course;
        }
        throw new MissingRecordException("Course");
    }

    Topic topic(User user, int topicId) {
        for (int i = 0; i < data().topics.size(); i++) {
            Topic topic = data().topics.get(i);
            if (topic.id() == topicId) {
                course(user, topic.courseId());
                return topic;
            }
        }
        throw new MissingRecordException("Topic");
    }

    String courses(User user) {
        StringBuilder reply = new StringBuilder("[");
        for (int i = 0; i < data().courses.size(); i++) {
            Course course = data().courses.get(i);
            if (!course.archived() && user.sees(course, data())) Json.add(reply, courseJson(user, course));
        }
        return reply.append(']').toString();
    }

    String createCourse(User user, String name) {
        if (!user.canCreateCourse()) throw new AccessDeniedException();
        name = required(name, "Course name", 120);
        int owned = 0;
        for (int i = 0; i < data().courses.size(); i++) {
            Course existing = data().courses.get(i);
            if (!existing.archived() && existing.ownerId() == user.id) owned++;
        }
        if (owned >= 6) throw new ApiException(409, "The maximum course limit is 6. Please delete a course first.");
        data().courses.requireRoom(1);
        Course course = new Course(data().id(), user.id, user.orgId, name);
        data().courses.add(course);
        store.save();
        return courseJson(user, course);
    }

    String deleteCourse(User user, int id) {
        Course course = course(user, id);
        if (!user.canCreateCourse() || !user.canEdit(course)) throw new AccessDeniedException();
        for (int i = 0; i < data().courses.size(); i++) {
            if (data().courses.get(i).id() == id) {
                data().courses.set(i, new Course(id, user.id, course.orgId(), course.name(), true));
                break;
            }
        }
        store.save();
        return "{\"ok\":true}";
    }

    String topics(User user, int courseId) {
        course(user, courseId);
        StringBuilder reply = new StringBuilder("[");
        for (int i = 0; i < data().topics.size(); i++) {
            Topic topic = data().topics.get(i);
            if (topic.courseId() == courseId) Json.add(reply, topicJson(topic));
        }
        return reply.append(']').toString();
    }

    String createTopic(User user, int courseId, String name) {
        if (!user.canEdit(course(user, courseId))) throw new AccessDeniedException();
        name = required(name, "Topic name", 120);
        data().topics.requireRoom(1);
        Topic topic = new Topic(data().id(), courseId, name);
        data().topics.add(topic);
        store.save();
        return topicJson(topic);
    }

    String documents(User user, int topicId) {
        topic(user, topicId);
        StringBuilder reply = new StringBuilder("[");
        for (int i = 0; i < data().documents.size(); i++) {
            Document doc = data().documents.get(i);
            if (doc.topicId() == topicId) Json.add(reply, documentJson(doc, null));
        }
        return reply.append(']').toString();
    }

    String documentText(User user, int documentId) {
        for (int i = 0; i < data().documents.size(); i++) {
            Document doc = data().documents.get(i);
            if (doc.id() != documentId) continue;
            topic(user, doc.topicId());
            return "{\"id\":" + doc.id() + ",\"status\":" + Json.quote(doc.status().name())
                    + ",\"text\":" + Json.quote(doc.text()) + "}";
        }
        throw new MissingRecordException("Document");
    }

    String upload(User user, int topicId, String filename, byte[] bytes) {
        Topic topic = topic(user, topicId);
        if (!user.canEdit(course(user, topic.courseId()))) throw new AccessDeniedException();
        filename = required(filename, "Filename", 200);
        if (filename.contains("/") || filename.contains("\\") || filename.chars().anyMatch(Character::isISOControl)) {
            throw new InvalidInputException("Provide only the filename.");
        }
        if (bytes.length == 0) throw new InvalidInputException("Upload a nonempty file.");
        String type = ContentExtractor.type(filename);
        String extracted = "";
        Extraction status;
        try {
            extracted = ContentExtractor.extract(type, bytes);
            status = extracted.isBlank() ? Extraction.NO_TEXT : Extraction.OK;
        } catch (ExtractionException error) {
            status = Extraction.FAILED;
        }
        data().documents.requireRoom(1);
        int id = data().nextId;
        Path target = store.root.resolve("uploads").resolve("doc-" + id + "." + type);
        try {
            Files.createDirectories(target.getParent());
            Files.write(target, bytes);
        } catch (IOException error) {
            throw new DataFileException(error);
        }
        Document doc = new Document(data().id(), topicId, user.id, filename, status, extracted);
        data().documents.add(doc);
        try {
            store.save();
        } catch (DataFileException error) {
            try { Files.deleteIfExists(target); }
            catch (IOException cleanup) { error.addSuppressed(cleanup); }
            throw error;
        }
        return documentJson(doc, autoGenerate(user, topic, doc));
    }

    String attachTranscript(User user, int documentId, byte[] bytes) {
        for (int i = 0; i < data().documents.size(); i++) {
            Document doc = data().documents.get(i);
            if (doc.id() != documentId) continue;
            Topic topic = topic(user, doc.topicId());
            if (doc.uploaderId() != user.id || !user.canEdit(course(user, topic.courseId()))) {
                throw new AccessDeniedException();
            }
            if (!ContentExtractor.type(doc.filename()).equals("mp4")) {
                throw new InvalidInputException("Transcripts can be attached to MP4 documents.");
            }
            String text = ContentExtractor.extract("txt", bytes);
            if (text.isBlank()) throw new InvalidInputException("Provide a nonempty transcript.");
            Document updated = new Document(doc.id(), doc.topicId(), doc.uploaderId(),
                    doc.filename(), Extraction.OK, text);
            data().documents.set(i, updated);
            store.save();
            return documentJson(updated, autoGenerate(user, topic, updated));
        }
        throw new MissingRecordException("Document");
    }

    private String autoGenerate(User user, Topic topic, Document doc) {
        if (doc.status() != Extraction.OK) return "NOT_RUN";
        if (ai == null) return "UNAVAILABLE";
        try {
            applyMaterial(topic, user.role() == Role.TEACHER_ORG ? 0 : user.id);
            return "READY";
        } catch (AIServiceException | CapacityExceededException error) {
            return "UNAVAILABLE";
        }
    }

    String cards(User user, int topicId) {
        topic(user, topicId);
        StringBuilder reply = new StringBuilder("[");
        for (int i = 0; i < data().cards.size(); i++) {
            Card card = data().cards.get(i);
            if (card.topicId() == topicId && (card.ownerId() == 0 || card.ownerId() == user.id)) {
                Json.add(reply, "{\"front\":" + Json.quote(card.front()) + ",\"back\":" + Json.quote(card.back()) + "}");
            }
        }
        return reply.append(']').toString();
    }

    String generatePrivate(User user, int topicId) {
        student(user);
        applyMaterial(topic(user, topicId), user.id);
        return cards(user, topicId);
    }

    private void applyMaterial(Topic topic, int owner) {
        String text = context(topic.courseId(), topic.id());
        if (text.isBlank()) throw new AIServiceException("Add readable course material first.");
        String input = text;
        StudyAi.Material batch = aiCall(provider -> provider.generate(topic.name(), input));
        validateBatch(batch);
        int replaced = 0;
        for (int i = 0; i < data().cards.size(); i++) {
            Card card = data().cards.get(i);
            if (card.topicId() == topic.id() && card.ownerId() == owner) replaced++;
        }
        data().cards.requireRoom(Math.max(0, batch.cards().length - replaced));
        data().questions.requireRoom(batch.questions().length);
        for (int i = data().cards.size() - 1; i >= 0; i--) {
            Card card = data().cards.get(i);
            if (card.topicId() == topic.id() && card.ownerId() == owner) data().cards.remove(i);
        }
        for (StudyAi.DraftCard card : batch.cards()) {
            data().cards.add(new Card(topic.id(), owner, card.front(), card.back()));
        }
        for (StudyAi.DraftQuestion draft : batch.questions()) {
            Question question = draft.type().equals("TF")
                    ? new TrueFalseQuestion(data().id(), topic.id(), draft.level(), draft.prompt(), draft.answerIndex())
                    : new MultipleChoiceQuestion(data().id(), topic.id(), draft.level(), draft.prompt(),
                            draft.options().clone(), draft.answerIndex());
            data().questions.add(new PoolQuestion(owner, question));
        }
        store.save();
    }

    private static void validateBatch(StudyAi.Material batch) {
        if (batch == null || batch.cards() == null || batch.questions() == null
                || batch.cards().length < 8 || batch.cards().length > 15 || batch.questions().length > 100) {
            throw new AIServiceException("AI returned an incomplete study set.");
        }
        for (StudyAi.DraftCard card : batch.cards()) {
            if (card == null || !validText(card.front(), 2000) || !validText(card.back(), 2000)) {
                throw new AIServiceException("AI returned an invalid flashcard.");
            }
        }
        int[] count = new int[3];
        for (StudyAi.DraftQuestion question : batch.questions()) {
            if (question == null || question.level() < 1 || question.level() > 3
                    || !validText(question.prompt(), 2000) || question.answerIndex() < 0) {
                throw new AIServiceException("AI returned an invalid question.");
            }
            if ("TF".equals(question.type()) && question.answerIndex() <= 1) {
                count[question.level() - 1]++;
                continue;
            }
            if (!"MC".equals(question.type()) || question.options() == null || question.options().length != 4
                    || question.answerIndex() > 3) throw new AIServiceException("AI returned invalid answer choices.");
            for (String option : question.options()) {
                if (!validText(option, 1000) || option.contains("\n") || option.contains("\r")) {
                    throw new AIServiceException("AI returned invalid answer choices.");
                }
            }
            count[question.level() - 1]++;
        }
        for (int levelTotal : count) {
            if (levelTotal < 5) throw new AIServiceException("AI returned too few questions at one difficulty.");
        }
    }

    String plan(User user, int courseId, boolean generate) {
        student(user);
        Course course = course(user, courseId);
        int index = -1;
        for (int i = 0; i < data().plans.size(); i++) {
            Plan row = data().plans.get(i);
            if (row.ownerId() == user.id && row.courseId() == courseId) { index = i; break; }
        }
        if (!generate && index < 0) throw new MissingRecordException("Study plan");
        if (!generate) return planJson(data().plans.get(index));
        String context = planContext(courseId);
        if (context.isBlank()) throw new AIServiceException("Add topics or readable course material first.");
        String answer = aiCall(provider -> provider.plan(course.name(), context));
        Plan plan = new Plan(user.id, courseId, aiText(answer));
        if (index < 0) data().plans.add(plan);
        else data().plans.set(index, plan);
        store.save();
        return planJson(plan);
    }

    String chat(User user, int courseId, int topicId, String message) {
        student(user);
        course(user, courseId);
        if (topicId != 0 && topic(user, topicId).courseId() != courseId) throw new AccessDeniedException();
        String prompt = required(message, "Message", 2000);
        StringBuilder source = new StringBuilder(context(courseId, topicId));
        addChatStudyMaterial(source, user, courseId, topicId);
        if (source.toString().isBlank()) {
            return "{\"reply\":\"Choose a topic with study material or add a readable document first.\"}";
        }
        String response = timedChat(source.toString(), prompt);
        return "{\"reply\":" + Json.quote(aiText(response)) + "}";
    }

    private String timedChat(String context, String prompt) {
        if (!chatSlots.tryAcquire()) throw new ApiException(504, CHAT_BUSY);
        FutureTask<String> task = new FutureTask<>(() -> aiCall(provider -> provider.chat(context, prompt)));
        Thread worker = new Thread(() -> {
            try { task.run(); }
            finally { chatSlots.release(); }
        }, "helix-course-chat");
        worker.setDaemon(true);
        worker.start();
        try {
            return task.get(15, TimeUnit.SECONDS);
        } catch (TimeoutException timeout) {
            task.cancel(true);
            throw new ApiException(504, CHAT_BUSY);
        } catch (InterruptedException interrupted) {
            task.cancel(true);
            Thread.currentThread().interrupt();
            throw new ApiException(503, CHAT_BUSY);
        } catch (ExecutionException failure) {
            if (failure.getCause() instanceof ProviderTimeoutException) throw new ApiException(504, CHAT_BUSY);
            if (failure.getCause() instanceof RuntimeException error) throw error;
            throw new AIServiceException("Live AI is temporarily unavailable.");
        }
    }

    String feedback(Result result) {
        if (ai == null) return "";
        String summary = (result.readiness() >= 0 ? "Estimated topic preparedness: " + result.readiness() + "%"
                : "Quiz percent: " + result.percent() + ". Grade: " + result.grade())
                + ". Correct: " + result.correct() + " of " + result.answered() + ".";
        try {
            String response = aiCall(provider -> provider.feedback(summary));
            return validText(response, CONTEXT_LIMIT) ? response : "";
        } catch (AIServiceException error) {
            return "";
        }
    }

    private String planContext(int courseId) {
        StringBuilder value = new StringBuilder();
        for (int i = 0; i < data().topics.size() && value.length() < CONTEXT_LIMIT; i++) {
            Topic topic = data().topics.get(i);
            if (topic.courseId() != courseId) continue;
            append(value, "\nTopic: " + topic.name() + "\n");
            String sources = context(courseId, topic.id());
            append(value, sources.substring(0, Math.min(1600, sources.length())));
        }
        return value.toString();
    }

    private String context(int courseId, int topicId) {
        StringBuilder value = new StringBuilder();
        for (int i = 0; i < data().documents.size() && value.length() < CONTEXT_LIMIT; i++) {
            Document doc = data().documents.get(i);
            if (doc.status() == Extraction.OK && matches(doc.topicId(), courseId, topicId)) {
                append(value, "\nSource: " + doc.filename() + "\n");
                append(value, doc.text());
            }
        }
        return value.toString().strip();
    }

    private void addChatStudyMaterial(StringBuilder value, User user, int courseId, int topicId) {
        for (int i = 0; i < data().cards.size() && value.length() < CONTEXT_LIMIT; i++) {
            Card card = data().cards.get(i);
            if ((card.ownerId() == 0 || card.ownerId() == user.id) && matches(card.topicId(), courseId, topicId)) {
                append(value, "\nFlashcard: " + card.front());
            }
        }
        for (int i = 0; i < data().quizzes.size() && value.length() < CONTEXT_LIMIT; i++) {
            Quiz quiz = data().quizzes.get(i);
            boolean visible = quiz.shared() ? quiz.published() : quiz.ownerId() == user.id;
            if (visible && quiz.courseId() == courseId && (topicId == 0 || quiz.topicId() == topicId)) {
                append(value, "\nQuiz topic: " + topic(user, quiz.topicId()).name());
            }
        }
        for (int i = 0; topicId == 0 && i < data().plans.size() && value.length() < CONTEXT_LIMIT; i++) {
            Plan plan = data().plans.get(i);
            if (plan.ownerId() == user.id && plan.courseId() == courseId) append(value, "\nPlan: " + plan.text());
        }
    }

    private boolean matches(int resourceTopic, int courseId, int topicId) {
        if (topicId != 0) return resourceTopic == topicId;
        for (int i = 0; i < data().topics.size(); i++) {
            Topic row = data().topics.get(i);
            if (row.id() == resourceTopic) return row.courseId() == courseId;
        }
        return false;
    }

    private static void append(StringBuilder target, String text) {
        target.append(text, 0, Math.min(text.length(), CONTEXT_LIMIT - target.length()));
    }

    private <T> T aiCall(java.util.function.Function<StudyAi, T> call) {
        if (ai == null) throw new AIServiceException("Live AI is not configured.");
        try {
            return call.apply(ai);
        } catch (AIServiceException error) {
            throw error;
        } catch (RuntimeException error) {
            throw new AIServiceException("Live AI is temporarily unavailable.");
        }
    }

    private static String aiText(String value) {
        if (!validText(value, CONTEXT_LIMIT)) throw new AIServiceException("AI returned an invalid response.");
        return value;
    }

    static void student(User user) {
        if (!(user instanceof Student)) throw new AccessDeniedException();
    }

    static String required(String input, String field, int limit) {
        String value = input.strip();
        if (!validText(value, limit)) throw new InvalidInputException(field + " is required (max " + limit + " characters).");
        return value;
    }

    private static boolean validText(String input, int limit) {
        return input != null && !input.isBlank() && input.length() <= limit;
    }

    private static String courseJson(User user, Course course) {
        return "{\"id\":" + course.id() + ",\"name\":" + Json.quote(course.name()) + ",\"canEdit\":" + user.canEdit(course) + "}";
    }

    private static String topicJson(Topic topic) {
        return "{\"id\":" + topic.id() + ",\"courseId\":" + topic.courseId() + ",\"name\":" + Json.quote(topic.name()) + "}";
    }

    private static String documentJson(Document doc, String generation) {
        String state = generation == null ? "" : ",\"generation\":" + Json.quote(generation);
        return "{\"id\":" + doc.id() + ",\"topicId\":" + doc.topicId() + ",\"filename\":" + Json.quote(doc.filename())
                + ",\"status\":" + Json.quote(doc.status().name()) + state + "}";
    }

    private static String planJson(Plan plan) {
        return "{\"courseId\":" + plan.courseId() + ",\"text\":" + Json.quote(plan.text()) + "}";
    }
}
