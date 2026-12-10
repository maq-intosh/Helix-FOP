package helix;

final class QuizService {
    private final FileStore store;
    private final StudyService study;
    private final Rows<Attempt> active = new Rows<>(new Attempt[100]);
    private static final long ATTEMPT_TTL = 7_200_000;

    private static final class Attempt {
        final int id, userId;
        final Quiz quiz;
        final int[] answeredIds;
        final int[] shown, choices;
        int delivered;
        final int[] seen = new int[3];
        final int[] right = new int[3];
        int answered, correct, earned, possible, pendingId;
        int difficulty;
        long touched = System.currentTimeMillis();

        Attempt(int id, int userId, Quiz quiz) {
            this.id = id;
            this.userId = userId;
            this.quiz = quiz;
            answeredIds = new int[quiz.length()];
            shown = new int[quiz.length()]; choices = new int[quiz.length()];
            java.util.Arrays.fill(choices,-1);
            difficulty = switch (quiz.mode()) {
                case EASY -> 1;
                case MEDIUM, DYNAMIC -> 2;
                case HARD -> 3;
            };
        }

        boolean used(int questionId) {
            for (int i = 0; i < answered; i++) {
                if (answeredIds[i] == questionId) return true;
            }
            return false;
        }
    }

    QuizService(FileStore store, StudyService study) {
        this.store = store;
        this.study = study;
    }

    private Data data() { return store.data; }

    String list(User user, int courseId) {
        study.course(user, courseId);
        StringBuilder response = new StringBuilder("[");
        for (int i = 0; i < data().quizzes.size(); i++) {
            Quiz quiz = data().quizzes.get(i);
            if (quiz.courseId() == courseId && study.activeTopic(quiz.topicId()) && visible(user, quiz)) Json.add(response, quizJson(quiz));
        }
        return response.append(']').toString();
    }

    String create(User user, int topicId, String title, String modeValue, int length) {
        Topic topic = study.topic(user, topicId);
        Course course = study.course(user, topic.courseId());
        if (user instanceof OrgStudent) throw new AccessDeniedException();
        boolean shared = user instanceof Teacher;
        if (shared && !user.canEdit(course)) throw new AccessDeniedException();
        title = StudyService.required(title, "Quiz title", 120);
        Mode mode;
        try { mode = switch (modeValue) {
            case "LOW" -> Mode.EASY;
            case "HIGH" -> Mode.HARD;
            default -> Mode.valueOf(modeValue);
        }; }
        catch (IllegalArgumentException error) { throw new InvalidInputException("Choose EASY, MEDIUM, HARD, or DYNAMIC."); }
        if (length < 1 || length > 25) throw new InvalidInputException("Quiz length must be 1 to 25.");
        int[] levels = new int[3];
        int[] selected = new int[75];
        int count = 0;
        for (int i = data().questions.size() - 1; i >= 0; i--) {
            PoolQuestion entry = data().questions.get(i);
            Question question = entry.question();
            if (!entry.current() || question.topicId != topicId || (entry.ownerId() != 0 && entry.ownerId() != user.id)) continue;
            if (mode != Mode.DYNAMIC && question.level != mode.ordinal() + 1) continue;
            if (levels[question.level - 1] == length) continue;
            levels[question.level - 1]++;
            selected[count++] = question.id;
        }
        boolean enough = mode == Mode.DYNAMIC
                ? levels[0] == length && levels[1] == length && levels[2] == length
                : count == length;
        if (!enough) throw new ApiException(409, "There are too few questions at the selected difficulty.");
        int[] ids = new int[count];
        System.arraycopy(selected, 0, ids, 0, count);
        data().quizzes.requireRoom(1);
        Quiz quiz = new Quiz(data().id(), user.id, course.id(), topicId, title, mode, length, shared, !shared, ids);
        data().quizzes.add(quiz);
        store.save();
        return quizJson(quiz);
    }

    String publish(User user, int quizId) {
        Quiz quiz = ownedShared(user, quizId);
        if (quiz.published()) return quizJson(quiz);
        Quiz published = new Quiz(quiz.id(), quiz.ownerId(), quiz.courseId(), quiz.topicId(),
                quiz.title(), quiz.mode(), quiz.length(), true, true, quiz.questionIds());
        for (int i = 0; i < data().quizzes.size(); i++) {
            if (data().quizzes.get(i).id() == quizId) {
                data().quizzes.set(i, published);
                break;
            }
        }
        store.save();
        return quizJson(published);
    }

    String delete(User user, int quizId) {
        ownedShared(user, quizId);
        for (int i = active.size() - 1; i >= 0; i--)
            if (active.get(i).quiz.id() == quizId) active.remove(i);
        for (int i = data().results.size() - 1; i >= 0; i--)
            if (data().results.get(i).quizId() == quizId) data().results.remove(i);
        for (int i = 0; i < data().quizzes.size(); i++) {
            if (data().quizzes.get(i).id() == quizId) {
                data().quizzes.remove(i);
                break;
            }
        }
        store.save();
        return "{}";
    }

    String start(User user, int quizId) {
        StudyService.student(user);
        Quiz quiz = quiz(quizId);
        study.course(user, quiz.courseId());
        if (!visible(user, quiz)) throw new AccessDeniedException();
        clean();
        active.requireRoom(1);
        int id = data().id();
        store.save();
        active.add(new Attempt(id, user.id, quiz));
        return "{\"attemptId\":" + id + "}";
    }

    String step(User user,int attemptId,int index,int previous,int choice) {
        Attempt a=attempt(user,attemptId);
        if(a.answered!=0 || a.pendingId!=0 || index<0 || index>=a.shown.length || index>a.delivered)
            throw new InvalidInputException("Choose an available question.");
        if(previous>=0) {
            if(previous>=a.delivered) throw new InvalidInputException("Unknown question.");
            Question q=question(a.shown[previous]);
            if(choice<0 || choice>=q.options.length) throw new InvalidInputException("Choose one answer.");
            a.choices[previous]=choice;
        }
        if(index==a.delivered) {
            int level=a.difficulty;
            if(index>0) {
                if(a.choices[index-1]<0) throw new InvalidInputException("Answer this question before continuing.");
                Question prior=question(a.shown[index-1]);
                if(a.quiz.mode()==Mode.DYNAMIC) level=Math.min(3,Math.max(1,prior.level+(a.choices[index-1]==prior.answer?1:-1)));
            }
            for(int id:a.quiz.questionIds()){
                Question q=question(id);
                if(q.level!=level) continue;
                boolean used=false;
                for(int i=0;i<index;i++) if(a.shown[i]==id) used=true;
                if(!used){a.shown[index]=id;break;}
            }
            if(a.shown[index]==0) throw new ApiException(409,"No question is available at this difficulty.");
            a.delivered++;
        }
        return question(a.shown[index]).clientJson();
    }

    String resetLearner(User user) {
        StudyService.student(user);
        for(int i=active.size()-1;i>=0;i--) if(active.get(i).userId==user.id) active.remove(i);
        for(int i=data().results.size()-1;i>=0;i--) if(data().results.get(i).studentId()==user.id) data().results.remove(i);
        return "{}";
    }

    String abandon(User user,int id) {
        attempt(user,id);remove(id);return "{}";
    }

    String finish(User user,int attemptId,int index,int choice) {
        for(int i=0;i<data().results.size();i++)
            if(data().results.get(i).id()==attemptId) return result(user,attemptId);
        Attempt a=attempt(user,attemptId);
        if(a.delivered!=a.shown.length) throw new InvalidInputException("Answer every question first.");
        step(user,attemptId,index,index,choice);
        int correct=0;
        int[] seen=new int[3], right=new int[3];

        for(int i=0;i<a.delivered;i++) {
            if(a.choices[i]<0) throw new InvalidInputException("Answer every question first.");
            Question q=question(a.shown[i]);
            boolean ok=a.choices[i]==q.answer;
            seen[q.level-1]++;
            if(ok){right[q.level-1]++;correct++;}
        }
        Result r=new Result(a.id,user.id,a.quiz.id(),a.quiz.topicId(),correct,a.delivered,a.delivered,correct,
                a.quiz.mode()==Mode.DYNAMIC?readiness(seen,right):-1,review(a.shown,a.choices));
        data().results.add(r);store.save();remove(attemptId);
        return resultJson(r,"");
    }

    String next(User user, int attemptId) {
        Attempt attempt = attempt(user, attemptId);
        if (attempt.delivered>0) throw new ApiException(409,"Use the question navigator for this attempt.");
        if (attempt.pendingId != 0) return question(attempt.pendingId).clientJson();
        for (int id : attempt.quiz.questionIds()) {
            if (attempt.used(id)) continue;
            Question candidate = question(id);
            if (candidate.level == attempt.difficulty) {
                attempt.pendingId = id;
                return candidate.clientJson();
            }
        }
        throw new ApiException(409, "No unused question is available.");
    }

    String answer(User user, int attemptId, int questionId, int index) {
        Attempt attempt = attempt(user, attemptId);
        if (attempt.pendingId == 0 || attempt.pendingId != questionId) {
            throw new ApiException(409, "Request the next question before answering.");
        }
        Question question = question(questionId);
        if (index < 0 || index >= question.options.length) throw new InvalidInputException("Choose a valid answer.");
        boolean correct = question.answer == index;
        int points = correct ? 1 : 0;
        boolean finished = attempt.answered + 1 == attempt.quiz.length();
        attempt.choices[attempt.answered]=index;
        attempt.answeredIds[attempt.answered]=questionId;
        String resultPart = "";
        if (finished) {
            Result result = new Result(attemptId, user.id, attempt.quiz.id(), attempt.quiz.topicId(),
                    attempt.earned + points, attempt.possible + 1, attempt.answered + 1,
                    attempt.correct + points, finalReadiness(attempt, question.level, correct), review(attempt.answeredIds,attempt.choices));
            data().results.add(result);
            store.save();
            remove(attemptId);
            resultPart = ",\"result\":" + resultJson(result, study.feedback(result));
        } else {
            attempt.earned += points;
            attempt.possible++;
            attempt.seen[question.level - 1]++;
            attempt.right[question.level - 1] += points;
            attempt.answeredIds[attempt.answered++] = questionId;
            if (correct) attempt.correct++;
            if (attempt.quiz.mode() == Mode.DYNAMIC) {
                attempt.difficulty = Math.max(1, Math.min(3, attempt.difficulty + (correct ? 1 : -1)));
            }
            attempt.pendingId = 0;
        }
        return "{\"correct\":" + correct + ",\"finished\":" + finished + resultPart + "}";
    }

    private String review(int[] ids,int[] choices){
        StringBuilder rows=new StringBuilder("[");
        for(int i=0;i<ids.length;i++){
            Question q=question(ids[i]);
            Json.add(rows,"{\"prompt\":"+Json.quote(q.prompt)+",\"selected\":"+Json.quote(q.options[choices[i]])
                    +",\"answer\":"+Json.quote(q.options[q.answer])+",\"correct\":"+(choices[i]==q.answer)+"}");
        }
        return rows.append(']').toString();
    }

    String result(User user, int attemptId) {
        StudyService.student(user);
        for (int i = 0; i < data().results.size(); i++) {
            Result result = data().results.get(i);
            if (result.id() != attemptId) continue;
            if (result.studentId() != user.id) throw new AccessDeniedException();
            return resultJson(result, "");
        }
        throw new MissingRecordException("Finished attempt");
    }

    String progress(User user) {
        StudyService.student(user);
        StringBuilder response = new StringBuilder("[");
        for (int i = 0; i < data().results.size(); i++) {
            Result result = data().results.get(i);
            if (result.studentId() == user.id) Json.add(response, resultJson(result, ""));
        }
        return response.append(']').toString();
    }

    String teacherReport(User user, int quizId, boolean weak) {
        Quiz quiz = ownedShared(user, quizId);
        StringBuilder response = new StringBuilder("[");
        long answered = 0, correct = 0;
        for (int i = 0; i < data().results.size(); i++) {
            Result result = data().results.get(i);
            if (result.quizId() != quiz.id()) continue;
            boolean first = true;
            for (int j = 0; j < i; j++) {
                Result earlier = data().results.get(j);
                if (earlier.quizId() == quizId && earlier.studentId() == result.studentId()) { first = false; break; }
            }
            if (!first) continue;
            if (!weak) {
                String name = "";
                for (int j = 0; j < data().users.size(); j++) {
                    User student = data().users.get(j);
                    if (student.id == result.studentId()) { name = student.name; break; }
                }
                String row = resultJson(result, "");
                Json.add(response, row.substring(0, row.length()-1) + ",\"studentName\":" + Json.quote(name) + "}");
            }
            answered += result.answered();
            correct += result.correct();
        }
        if (weak && answered > 0) {
            Json.add(response, "{\"topicId\":" + quiz.topicId() + ",\"answered\":" + answered + ",\"correct\":" + correct
                    + ",\"percentCorrect\":" + Math.round(correct * 100.0 / answered) + "}");
        }
        return response.append(']').toString();
    }

    private Attempt attempt(User user, int id) {
        StudyService.student(user);
        clean();
        for (int i = 0; i < active.size(); i++) {
            Attempt attempt = active.get(i);
            if (attempt.id != id) continue;
            if (attempt.userId != user.id) throw new AccessDeniedException();
            study.topic(user, attempt.quiz.topicId());
            attempt.touched = System.currentTimeMillis();
            return attempt;
        }
        throw new MissingRecordException("Active attempt");
    }

    private void clean() {
        long elapsedBefore = System.currentTimeMillis() - ATTEMPT_TTL;
        for (int i = active.size() - 1; i >= 0; i--) {
            if (active.get(i).touched < elapsedBefore) active.remove(i);
        }
    }

    private void remove(int id) {
        for (int i = 0; i < active.size(); i++) {
            if (active.get(i).id == id) { active.remove(i); return; }
        }
    }

    private Quiz ownedShared(User user, int id) {
        if (!(user instanceof Teacher)) throw new AccessDeniedException();
        Quiz quiz = quiz(id);
        study.course(user, quiz.courseId());
        if (!quiz.shared() || quiz.ownerId() != user.id) throw new AccessDeniedException();
        return quiz;
    }

    private Quiz quiz(int id) {
        for (int i = 0; i < data().quizzes.size(); i++) {
            Quiz quiz = data().quizzes.get(i);
            if (quiz.id() == id && study.activeTopic(quiz.topicId())) return quiz;
        }
        throw new MissingRecordException("Quiz");
    }

    private Question question(int id) {
        for (int i = 0; i < data().questions.size(); i++) {
            Question candidate = data().questions.get(i).question();
            if (candidate.id == id) return candidate;
        }
        throw new MissingRecordException("Question");
    }

    private static boolean visible(User user, Quiz quiz) {
        if (!quiz.shared()) return quiz.ownerId() == user.id;
        return user instanceof Teacher ? quiz.ownerId() == user.id : quiz.published();
    }

    private static String quizJson(Quiz quiz) {
        return "{\"id\":" + quiz.id() + ",\"topicId\":" + quiz.topicId() + ",\"title\":" + Json.quote(quiz.title())
                + ",\"mode\":" + Json.quote(quiz.mode().name()) + ",\"length\":" + quiz.length()
                + ",\"scope\":\"" + (quiz.shared() ? "ORG_SHARED" : "PRIVATE") + "\",\"published\":" + quiz.published() + "}";
    }

    private static int finalReadiness(Attempt attempt, int level, boolean correct) {
        if (attempt.quiz.mode() != Mode.DYNAMIC) return -1;
        int[] seen = attempt.seen.clone();
        int[] right = attempt.right.clone();
        seen[level - 1]++;
        if (correct) right[level - 1]++;
        return readiness(seen, right);
    }

    // An untested lower band inherits evidence from the next assessed band.
    // An untested higher band contributes zero.
    static int readiness(int[] seen, int[] right) {
        int[] weights = {30, 40, 30};
        double estimate = 0, rate = 0;
        for (int i = 2; i >= 0; i--) {
            if (seen[i] > 0) rate = (double) right[i] / seen[i];
            estimate += weights[i] * rate;
        }
        return (int) Math.round(estimate);
    }

    private static String resultJson(Result result, String feedback) {
        boolean weak = result.correct() * 2 < result.answered();
        return "{\"id\":" + result.id() + ",\"studentId\":" + result.studentId() + ",\"quizId\":" + result.quizId()
                + ",\"topicId\":" + result.topicId() + ",\"earned\":" + result.earned()
                + ",\"possible\":" + result.possible() + ",\"answered\":" + result.answered()
                + ",\"correct\":" + result.correct() + ",\"percent\":" + result.percent()
                + ",\"readinessPercent\":" + (result.readiness() < 0 ? "null" : result.readiness())
                + ",\"grade\":" + (result.readiness() < 0 ? Json.quote(result.grade()) : "null") + ",\"weakTopic\":" + weak + ",\"feedback\":"
                + Json.quote(feedback) + ",\"review\":" + result.review() + "}";
    }
}
