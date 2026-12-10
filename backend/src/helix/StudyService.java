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
            if (!topic.archived() && topic.id() == topicId) {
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
                data().courses.set(i, new Course(id, user.id, course.orgId(), course.name(), true, course.createdOn()));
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
            if (!topic.archived() && topic.courseId() == courseId) Json.add(reply, topicJson(topic));
        }
        return reply.append(']').toString();
    }

    String deleteTopic(User user,int id) {
        Topic t=topic(user,id);
        if(!user.canEdit(course(user,t.courseId()))) throw new AccessDeniedException();
        for(int i=0;i<data().topics.size();i++) if(data().topics.get(i).id()==id) {
            data().topics.set(i,new Topic(id,t.courseId(),t.name(),true,t.createdOn()));break;
        }
        store.save();return "{}";
    }

    boolean activeTopic(int id) {
        for(int i=0;i<data().topics.size();i++) if(data().topics.get(i).id()==id) return !data().topics.get(i).archived();
        return false;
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
            if (type.equals("pdf") || type.equals("mp4")) {
                extracted=aiCall(provider -> provider.readMedia(type.equals("pdf")?"application/pdf":"video/mp4",bytes));
            }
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
        retireQuestions(topic.id());
        try {
            store.save();
        } catch (DataFileException error) {
            try { Files.deleteIfExists(target); }
            catch (IOException cleanup) { error.addSuppressed(cleanup); }
            throw error;
        }
        return documentJson(doc, autoGenerate(user, topic, doc));
    }

    String deleteDocument(User user,int id) {
        for(int i=0;i<data().documents.size();i++){
            Document doc=data().documents.get(i);
            if(doc.id()!=id) continue;
            Topic topic=topic(user,doc.topicId());
            if(!user.canEdit(course(user,topic.courseId())))throw new AccessDeniedException();
            Path original=store.root.resolve("uploads").resolve("doc-"+id+"."+ContentExtractor.type(doc.filename()));
            Path staged=original.resolveSibling(original.getFileName()+".removing");
            try {
                boolean exists=Files.exists(original);
                if(exists)Files.move(original,staged);
                data().documents.remove(i);
                // Older pools have no document IDs. Keep issued quizzes but rebuild future pools from remaining notes.
                retireQuestions(topic.id());
                for(int j=data().cards.size()-1;j>=0;j--){
                    Card card=data().cards.get(j);
                    if(card.topicId()==topic.id() && card.setNumber()==0)data().cards.remove(j);
                }
                try {store.save();}
                catch(DataFileException error){if(exists)Files.move(staged,original);throw error;}
                if(exists)Files.delete(staged);
                return "{}";
            } catch(IOException error){throw new DataFileException(error);}
        }
        throw new MissingRecordException("Document");
    }

    String attachTranscript(User user, int documentId, byte[] bytes) {
        for (int i = 0; i < data().documents.size(); i++) {
            Document doc = data().documents.get(i);
            if (doc.id() != documentId) continue;
            Topic topic = topic(user, doc.topicId());
            if (doc.uploaderId() != user.id || !user.canEdit(course(user, topic.courseId()))) {
                throw new AccessDeniedException();
            }
            String type = ContentExtractor.type(doc.filename());
            if (!type.equals("mp4") && !type.equals("pdf")) {
                throw new InvalidInputException("Source text can be attached to PDF or MP4 documents.");
            }
            String text = ContentExtractor.extract("txt", bytes);
            if (text.isBlank()) throw new InvalidInputException("Provide a nonempty transcript.");
            Document updated = new Document(doc.id(), doc.topicId(), doc.uploaderId(),
                    doc.filename(), Extraction.OK, text);
            data().documents.set(i, updated);
            retireQuestions(topic.id());
            store.save();
            return documentJson(updated, autoGenerate(user, topic, updated));
        }
        throw new MissingRecordException("Document");
    }

    private void retireQuestions(int topicId) {
        for (int i = 0; i < data().questions.size(); i++) {
            PoolQuestion row = data().questions.get(i);
            if (row.current() && row.question().topicId == topicId)
                data().questions.set(i, new PoolQuestion(row.ownerId(), row.question(), false));
        }
    }

    private String autoGenerate(User user, Topic topic, Document doc) {
        if (doc.status() != Extraction.OK) return "NOT_RUN";
        if (ai == null) return "UNAVAILABLE";
        try {
            applyMaterial(topic, user.role() == Role.TEACHER_ORG ? 0 : user.id, doc.text());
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
                Json.add(reply, "{\"setNumber\":" + card.setNumber() + ",\"front\":" + Json.quote(card.front()) + ",\"back\":" + Json.quote(card.back()) + "}");
            }
        }
        return reply.append(']').toString();
    }

    String generateSet(User user, int topicId) {
        student(user);
        Topic topic = topic(user, topicId);
        String source = context(topic.courseId(), topicId);
        if (source.isBlank()) throw new InvalidInputException("Add readable notes to this topic first.");
        String[] fronts = new String[50];
        int used = 0;
        StringBuilder previous = new StringBuilder();
        int last = 0;
        for (int i = 0; i < data().cards.size(); i++) {
            Card card = data().cards.get(i);
            if (card.topicId()!=topicId || card.ownerId()!=user.id || card.setNumber()==0) continue;
            last = Math.max(last, card.setNumber());
            previous.append(card.front()).append('\n');
            fronts[used++] = card.front().strip();
        }
        if (last>=5) throw new ApiException(409,"This topic already has five flashcard sets.");
        Card[] fresh = new Card[10];
        int n = 0;
        for (int batch=0; batch<2 && n<fresh.length; batch++) {
            StudyAi.DraftCard[] generated = aiCall(provider -> provider.deck(topic.name(),source,previous.toString()));
            if (generated != null) for (StudyAi.DraftCard card : generated) {
                if (card == null || !validText(card.front(),2000) || !validText(card.back(),2000)) continue;
                boolean duplicate = false;
                for (int i=0;i<used;i++) if (fronts[i].equalsIgnoreCase(card.front().strip())) duplicate = true;
                if (duplicate) continue;
                previous.append(card.front()).append('\n');
                fronts[used++] = card.front().strip();
                fresh[n++] = new Card(topicId,user.id,card.front(),card.back(),last+1);
                if (n == fresh.length) break;
            }
        }
        if (n != 10) throw new AIServiceException("The AI returned too few distinct cards. Try again.");
        data().cards.requireRoom(10);
        for (Card card : fresh) data().cards.add(card);
        store.save();
        return cards(user,topicId);
    }

    String generatePrivate(User user, int topicId) {
        student(user);
        Topic selected = topic(user, topicId);
        applyMaterial(selected, user.id, context(selected.courseId(), topicId));
        return cards(user, topicId);
    }

    private void applyMaterial(Topic topic, int owner, String text) {
        if (text.isBlank()) throw new AIServiceException("Add readable course material first.");
        String input = text.substring(0, Math.min(text.length(), CONTEXT_LIMIT));
        StudyAi.DraftCard[] cards=aiCall(provider -> provider.uploadCards(topic.name(),input));
        if(cards==null || cards.length<8 || cards.length>15)throw new AIServiceException("AI returned too few usable flashcards.");
        for(StudyAi.DraftCard card:cards) if(card==null || !validText(card.front(),2000) || !validText(card.back(),2000))
            throw new AIServiceException("AI returned an invalid flashcard.");
        int replaced = 0;
        for (int i = 0; i < data().cards.size(); i++) {
            Card card = data().cards.get(i);
            if (card.setNumber() == 0 && card.topicId() == topic.id() && card.ownerId() == owner) replaced++;
        }
        data().cards.requireRoom(Math.max(0, cards.length - replaced));
        for (int i = data().cards.size() - 1; i >= 0; i--) {
            Card card = data().cards.get(i);
            if (card.setNumber() == 0 && card.topicId() == topic.id() && card.ownerId() == owner) data().cards.remove(i);
        }
        for (StudyAi.DraftCard card : cards) {
            data().cards.add(new Card(topic.id(), owner, card.front(), card.back()));
        }
        store.save();
    }

    private void addQuestion(int topicId,int owner,StudyAi.DraftQuestion draft){
            Question question = draft.type().equals("TF")
                    ? new TrueFalseQuestion(data().id(), topicId, draft.level(), draft.prompt(), draft.answerIndex())
                    : new MultipleChoiceQuestion(data().id(), topicId, draft.level(), draft.prompt(),
                            draft.options().clone(), draft.answerIndex());
            data().questions.add(new PoolQuestion(owner, question));
    }

    int[] generateQuiz(Topic topic,int owner,Mode mode,int length){
        StringBuilder source=new StringBuilder();
        for(int i=0;i<data().documents.size();i++){
            Document d=data().documents.get(i);
            if(d.topicId()!=topic.id() || d.status()!=Extraction.OK || d.text().isBlank())continue;
            source.append("\nSource: ").append(d.filename()).append('\n').append(d.text());
        }
        if(source.isEmpty())throw new InvalidInputException("Upload readable notes for this topic first.");
        String material=source.toString();
        int[] needed=new int[5];
        if(mode==Mode.DYNAMIC){
            for(int level=1;level<=5;level++){
                int turns=Math.max(0,length-Math.abs(level-3));
                needed[level-1]=(level==1||level==5)?turns:(turns+1)/2;
            }
        }else needed[mode==Mode.EASY?0:mode==Mode.MEDIUM?1:2]=length;
        int total=0;
        for(int n:needed)total+=n;
        data().questions.requireRoom(total);
        StudyAi.DraftQuestion[] accepted=new StudyAi.DraftQuestion[total];
        String[] keys=new String[data().questions.size()+total];
        int keyCount=0;
        StringBuilder avoid=new StringBuilder();
        for(int i=data().questions.size()-1;i>=0;i--){
            PoolQuestion row=data().questions.get(i);
            if(row.question().topicId==topic.id() && (row.ownerId()==owner || row.ownerId()==0)){
                keys[keyCount++]=questionKey(row.question().prompt);
                if(avoid.length()<12000)avoid.append(row.question().prompt).append('\n');
            }
        }
        int count=0;
        for(int tries=0;count<total && tries<(total+19)/20+3;tries++){
            int[] request=needed.clone();int budget=20;
            for(int i=0;i<request.length;i++){request[i]=Math.min(request[i],budget);budget-=request[i];}
            StudyAi.DraftQuestion[] batch=aiCall(provider->provider.quiz(topic.name(),material,mode.name(),request,avoid.toString()));
            for(StudyAi.DraftQuestion q:batch){
                if(q.level()<1 || q.level()>5 || needed[q.level()-1]==0)continue;
                String key=questionKey(q.prompt());
                boolean duplicate=false;
                for(int i=0;i<keyCount;i++)if(similarQuestion(key,keys[i])){duplicate=true;break;}
                if(duplicate)continue;
                keys[keyCount++]=key;accepted[count++]=q;needed[q.level()-1]--;avoid.append(q.prompt()).append('\n');
            }
        }
        if(count!=total)throw new ApiException(409,"The notes did not yield enough distinct questions. Choose a shorter quiz or add more examples to this topic.");
        int[] ids=new int[total];
        for(int i=0;i<total;i++){ids[i]=data().nextId;addQuestion(topic.id(),owner,accepted[i]);}
        return ids;
    }

    private static String questionKey(String text){
        return text.toLowerCase(java.util.Locale.ROOT).replaceAll("[?,.!:;]"," ").strip().replaceAll("\\s+"," ");
    }
    private static boolean similarQuestion(String a,String b){
        if(a.equals(b))return true;
        String[] words=a.split(" "),other=b.split(" ");
        if(Math.min(words.length,other.length)<7)return false;
        int common=0;
        boolean[] matched=new boolean[other.length];
        for(String word:words)for(int i=0;i<other.length;i++)if(!matched[i] && word.equals(other[i])){
            matched[i]=true;common++;break;
        }
        return 2.0*common/(words.length+other.length)>=0.88;
    }

    String weeklyPlans(User user) {
        student(user);
        StringBuilder list = new StringBuilder("[");
        for (int i=0;i<data().weeklyPlans.size();i++) {
            WeeklyPlan p=data().weeklyPlans.get(i);
            if (p.ownerId()==user.id) Json.add(list,"{\"id\":"+p.id()+",\"title\":"+Json.quote(p.title())+",\"minutes\":"+p.minutes()
                    +",\"sessions\":"+p.sessions()+",\"guidance\":"+Json.quote(p.guidance())+"}");
        }
        return list.append(']').toString();
    }

    String deleteWeeklyPlan(User user,int id) {
        student(user);
        for(int i=0;i<data().weeklyPlans.size();i++){
            WeeklyPlan plan=data().weeklyPlans.get(i);
            if(plan.id()==id && plan.ownerId()==user.id){
                data().weeklyPlans.remove(i);
                store.save();
                return "{}";
            }
        }
        throw new MissingRecordException("Study plan");
    }

    private static String durationLabel(int minutes) {
        if (minutes < 60) return minutes + (minutes == 1 ? " minute" : " minutes");
        String value = java.math.BigDecimal.valueOf(minutes)
                .divide(java.math.BigDecimal.valueOf(60), 2, java.math.RoundingMode.HALF_UP)
                .stripTrailingZeros().toPlainString();
        return value + (minutes == 60 ? " hour" : " hours");
    }

    String createWeeklyPlan(User user,String title,String hours) {
        student(user);
        title=required(title,"Plan title",120);
        int minutes;
        try { minutes = new java.math.BigDecimal(hours).multiply(java.math.BigDecimal.valueOf(60)).intValueExact(); }
        catch (ArithmeticException | NumberFormatException e) { throw new InvalidInputException("Enter weekly hours in whole minutes."); }
        if(minutes<1 || minutes>10080) throw new InvalidInputException("Choose up to 168 hours per week.");
        int saved=0;
        for(int i=0;i<data().weeklyPlans.size();i++) if(data().weeklyPlans.get(i).ownerId()==user.id) saved++;
        if(saved>=3) throw new ApiException(409,"You already have three study plans.");
        Course[] courses=new Course[data().courses.size()];
        int count=0;
        for(int i=0;i<data().courses.size();i++) {
            Course c=data().courses.get(i);
            if(!c.archived() && user.sees(c,data())) courses[count++]=c;
        }
        if(count==0 || minutes<count) throw new InvalidInputException("Allow at least one minute per current course.");
        int slots=Math.max(count,Math.min(7,minutes));
        int[] durations = new int[slots];
        StringBuilder context=new StringBuilder("Weekly budget: "+durationLabel(minutes)+". Sessions in order:\n");
        for(int i=0;i<slots;i++) {
            int pos=i%count;
            int total=minutes/count+(pos<minutes%count?1:0);
            int times=1+(slots-1-pos)/count;
            durations[i]=total/times+(i/count<total%times?1:0);
            context.append(i+1).append(". ").append(courses[pos].name()).append(", ").append(durationLabel(durations[i])).append("\n");
        }
        String advice=aiText(aiCall(provider -> provider.weekly(context.toString())));
        int[] days=new int[slots];
        for(int i=0;i<slots;i++) days[i]=i*7/slots;
        if(advice.startsWith("DAYS|")) {
            String[] parts=advice.split("\\R",2);
            String[] proposed=parts[0].substring(5).split(",");
            if(proposed.length==slots) {
                boolean valid=true;
                for(String day:proposed) if(!day.strip().matches("[1-7]")) valid=false;
                if(valid) for(int i=0;i<slots;i++) days[i]=Integer.parseInt(proposed[i].strip())-1;
            }
            advice=parts.length>1 ? parts[1].strip() : "";
        }
        StringBuilder sessions=new StringBuilder("[");
        for(int i=0;i<slots;i++) if(durations[i]>0)
            Json.add(sessions,"{\"day\":"+days[i]+",\"course\":"+Json.quote(courses[i%count].name())+",\"minutes\":"+durations[i]+"}");
        data().weeklyPlans.add(new WeeklyPlan(data().id(),user.id,title,minutes,sessions.append(']').toString(),advice));
        store.save();
        return weeklyPlans(user);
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
        StringBuilder source = new StringBuilder(context(courseId, topicId, prompt));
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
            if (topic.archived() || topic.courseId() != courseId) continue;
            append(value, "\nTopic: " + topic.name() + "\n");
            String sources = context(courseId, topic.id());
            append(value, sources.substring(0, Math.min(1600, sources.length())));
        }
        return value.toString();
    }

    private String context(int courseId, int topicId) {
        return context(courseId,topicId,"");
    }

    private String context(int courseId, int topicId,String prompt) {
        StringBuilder value = new StringBuilder();
        // Reserve space for a matching passage even when newer slides exhaust the general context.
        int best=0;
        String passage="";
        String[] words=prompt.toLowerCase(java.util.Locale.ROOT).split("[^\\p{L}\\p{N}]+");
        if(!prompt.isBlank()) for(int i=data().documents.size()-1;i>=0;i--){
            Document d=data().documents.get(i);
            if(d.status()!=Extraction.OK || !matches(d.topicId(),courseId,topicId))continue;
            for(int start=0;start<d.text().length();start+=900){
                String excerpt=d.text().substring(start,Math.min(start+1200,d.text().length()));
                String lower=excerpt.toLowerCase(java.util.Locale.ROOT);
                int score=0;
                for(String word:words)if(word.length()>=3 && lower.contains(word))score+=word.length();
                if(score>best){best=score;passage="Source: "+d.filename()+"\n"+excerpt+"\n";}
            }
        }
        append(value,passage);
        for (int i = data().documents.size()-1; i >= 0 && value.length() < CONTEXT_LIMIT; i--) {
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
            if (visible && activeTopic(quiz.topicId()) && quiz.courseId() == courseId && (topicId == 0 || quiz.topicId() == topicId)) {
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
            if (row.id() == resourceTopic) return !row.archived() && row.courseId() == courseId;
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

    private String courseJson(User user, Course course) {
        int topics = 0;
        for (int i = 0; i < data().topics.size(); i++)
            if (!data().topics.get(i).archived() && data().topics.get(i).courseId() == course.id()) topics++;
        return "{\"id\":" + course.id() + ",\"name\":" + Json.quote(course.name()) + ",\"canEdit\":" + user.canEdit(course) + ",\"topicCount\":" + topics + ",\"createdOn\":" + Json.quote(course.createdOn()) + "}";
    }

    private static String topicJson(Topic topic) {
        return "{\"id\":" + topic.id() + ",\"courseId\":" + topic.courseId() + ",\"name\":" + Json.quote(topic.name()) + ",\"createdOn\":" + Json.quote(topic.createdOn()) + "}";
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
