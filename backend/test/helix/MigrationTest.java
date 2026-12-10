package helix;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.sql.*;
import java.util.*;

public final class MigrationTest {
    private static int checks;

    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("helix-migration-");
        String password = "Fixture-password-123";
        String hash = AuthService.hash(password);
        String schedule = "[{\"day\":4,\"course\":\"磁気\",\"minutes\":75}]";
        String notes = "磁気\nRésumé|notes";
        String snapshot = String.join("\n",
                "HELIX|1", "NEXT|80", "ORG|1|" + enc("test.edu") + "|" + enc("Fixture School"),
                user(2, "TEACHER_ORG", 1, "teacher@test.edu", hash),
                user(3, "STUDENT_ORG", 1, "a@test.edu", hash),
                user(4, "STUDENT_ORG", 1, "b@test.edu", hash),
                user(5, "STUDENT_PERSONAL", 0, "c@example.com", hash),
                "COURSE|19|2|1|" + enc("First") + "|false|2026-12-10",
                "COURSE|10|5|0|" + enc("Archived") + "|true",
                "ENROL|3|19", "ENROL|4|19", "TOPIC|20|19|" + enc("Magnetism"),
                "DOC|24|20|2|" + enc("notes.txt") + "|OK|" + enc(notes),
                "CARD|20|0|" + enc("First") + "|" + enc("Back"),
                "CARD|20|3|" + enc("Second") + "|" + enc("Private") + "|5",
                question(30, false), question(29, true), question(28, true),
                "QUIZ|40|2|19|20|" + enc("Published") + "|DYNAMIC|1|true|true|30,28,29",
                "QUIZ|42|2|19|20|" + enc("Draft") + "|EASY|1|true|false|28",
                "WEEK|3|" + enc("Same title") + "|75|" + enc(schedule) + "|" + enc("Advice"),
                "WEEK|3|" + enc("Same title") + "|75|" + enc(schedule) + "|" + enc("Advice") + "|72",
                "PLAN|3|19|" + enc("Study plan"), "RESULT|ignored") + "\n";
        Files.writeString(root.resolve("helix.txt"), snapshot);
        Path original = root.resolve("uploads/doc-24.txt");
        Files.createDirectories(original.getParent());
        Files.writeString(original, notes);
        for (int launch = 0; launch < 2; launch++) {
            FileStore store = new FileStore(root);
            Data d = store.data;
            check(d.nextId == 81 && d.organizations.size() == 1 && d.users.size() == 4, "legacy allocator and accounts");
            check(d.courses.size() == 2 && d.courses.get(0).id() == 19 && d.courses.get(1).archived(), "source order and archive");
            check(d.courses.get(1).createdOn().isEmpty() && d.courses.get(0).createdOn().equals("2026-12-10"), "legacy dates");
            check(d.documents.get(0).text().equals(notes) && Files.readString(original).equals(notes), "original and extracted Unicode text");
            check(d.cards.size() == 2 && d.cards.get(0).ownerId() == 0 && d.cards.get(1).setNumber() == 5, "ordered card sets");
            check(d.questions.get(0).question().id == 30 && !d.questions.get(0).current(), "retired question and traversal order");
            check(Arrays.equals(d.questions.get(0).question().options,new String[]{"A","B","C","D"}), "option order");
            check(Arrays.equals(d.quizzes.get(0).questionIds(),new int[]{30,28,29}) && d.quizzes.get(0).length()==1
                    && !d.quizzes.get(1).published(), "all ordered candidates and drafts");
            check(d.weeklyPlans.get(0).id()==80 && d.weeklyPlans.get(1).id()==72 && d.weeklyPlans.get(0).sessions().equals(schedule)
                    && d.weeklyPlans.get(0).minutes()==75 && d.plans.get(0).text().equals("Study plan"), "legacy plan IDs and schedules");
            check(d.users.get(3).orgId==0 && d.users.get(2).passwordHash.equals(hash), "hash and nullable organization");
            check(new AuthService(store).login("a@test.edu",password).contains("token"), "existing password works");
            check(d.results.size()==0, "legacy results ignored");
        }
        try (Connection db = open(root); Statement sql = db.createStatement()) {
            try (ResultSet rows = sql.executeQuery("PRAGMA foreign_key_check")) { check(!rows.next(), "all foreign keys valid"); }
            try (ResultSet rows = sql.executeQuery("PRAGMA integrity_check")) { check(rows.next() && rows.getString(1).equals("ok"), "database integrity"); }
            try (ResultSet rows = sql.executeQuery("SELECT count(*) FROM users WHERE org_id IS NULL")) { check(rows.next() && rows.getInt(1)==1, "SQL NULL"); }
        }

        FileStore store = new FileStore(root);
        StudyService study = new StudyService(store,null);
        QuizService quizzes = new QuizService(store,study);
        User teacher=store.data.users.get(0), a=store.data.users.get(1), b=store.data.users.get(2);
        int first = complete(quizzes,a), second=complete(quizzes,b), retake=complete(quizzes,a);
        int pendingA=start(quizzes,a), pendingB=start(quizzes,b);
        String report=quizzes.teacherReport(teacher,40,false);
        check(hasId(report,first) && hasId(report,second) && !hasId(report,retake), "first completion per learner");
        check(quizzes.result(a,retake).contains("grade"), "retake available for review");
        check(quizzes.teacherReport(teacher,40,false).equals(report), "reading teacher dashboard preserves grades");
        try (Connection db=open(root); Statement sql=db.createStatement()) {
            sql.execute("CREATE TRIGGER reject_plan BEFORE INSERT ON weekly_plans BEGIN SELECT RAISE(ABORT,'fixture'); END");
            store.data.weeklyPlans.add(new WeeklyPlan(store.data.id(),3,"Rollback",60,"[]",""));
            try { store.save(); throw new AssertionError("expected failed save"); } catch (DataFileException expected) {}
            check(store.data.weeklyPlans.size()==2 && new FileStore(root).data.weeklyPlans.size()==2, "multi-row rollback in memory and on disk");
            check(quizzes.teacherReport(teacher,40,false).equals(report), "failed save preserves both learners' scores");
            int docId=store.data.nextId;
            try { study.upload(teacher,20,"failed.txt",new byte[]{65}); throw new AssertionError("expected failed upload"); }
            catch (DataFileException expected) {}
            check(!Files.exists(root.resolve("uploads/doc-"+docId+".txt")) && store.data.documents.size()==1, "only failed upload cleaned");
            check(Files.readString(original).equals(notes), "previous upload retained");
            sql.execute("DROP TRIGGER reject_plan");
        }
        quizzes.resetLearner(a);
        String after=quizzes.teacherReport(teacher,40,false);
        check(!hasId(after,first) && hasId(after,second), "learner A reset leaves learner B grade");
        try { quizzes.result(a,retake); throw new AssertionError("A's review survived"); } catch (MissingRecordException expected) {}
        try { quizzes.next(a,pendingA); throw new AssertionError("A's pending attempt survived"); } catch (MissingRecordException expected) {}
        check(quizzes.next(b,pendingB).contains("prompt"), "learner B pending attempt survives");
        study.upload(teacher, 20, "new-notes.txt", "New lecture notes".getBytes(StandardCharsets.UTF_8));
        FileStore restart=new FileStore(root);
        check(restart.data.documents.size() == 2 && restart.data.documents.get(1).text().equals("New lecture notes"),
                "new upload and extracted text survive restart");
        for (int i = 0; i < restart.data.questions.size(); i++) {
            check(!restart.data.questions.get(i).current(), "new upload retires the original pool");
        }
        QuizService fresh=new QuizService(restart,new StudyService(restart,null));
        check(!hasId(fresh.teacherReport(teacher,40,false),second), "restart clears report");
        try { fresh.next(b,pendingB); throw new AssertionError("B's attempt survived restart"); } catch (MissingRecordException expected) {}
        check(complete(fresh,b)>pendingB, "published quiz still works with retired questions after restart");
        Path damaged=Files.createTempDirectory("helix-failed-import-");
        Files.writeString(damaged.resolve("helix.txt"),snapshot+"ENROL|999|19\n");
        try { new FileStore(damaged); throw new AssertionError("bad foreign key imported"); } catch (DataFileException expected) {}
        try (Connection db=open(damaged); Statement sql=db.createStatement(); ResultSet rows=sql.executeQuery("PRAGMA user_version")) {
            check(rows.next() && rows.getInt(1)==0, "failed first import rolls back schema marker");
        }
        Files.writeString(damaged.resolve("helix.txt"),snapshot);
        check(new FileStore(damaged).data.nextId==81, "corrected import can retry");
        try (Connection db=open(damaged); Statement sql=db.createStatement()) { sql.execute("PRAGMA user_version=99"); }
        try { new FileStore(damaged); throw new AssertionError("unknown version accepted"); } catch (DataFileException expected) {}
        System.out.println("MigrationTest passed " + checks + " checks, including two-learner resets and rollback.");
    }
    private static String user(int id,String role,int org,String email,String hash) {
        return "USER|"+id+"|"+role+"|"+org+"|"+enc(email)+"|"+enc(email)+"|"+hash;
    }
    private static String question(int id,boolean current) {
        return "Q|0|"+id+"|20|2|0|MC|"+enc("Prompt "+id)+"|"+enc("A\nB\nC\nD")+"|"+current;
    }
    private static String enc(String s) { return Base64.getEncoder().encodeToString(s.getBytes(StandardCharsets.UTF_8)); }
    private static Connection open(Path dir) throws SQLException { return DriverManager.getConnection("jdbc:sqlite:"+dir.resolve("helix.db")); }
    private static int start(QuizService quizzes,User user) { return number(quizzes.start(user,40),"attemptId"); }
    private static int complete(QuizService quizzes,User user) {
        int id=start(quizzes,user);
        int question=number(quizzes.next(user,id),"id");
        quizzes.answer(user,id,question,0);
        return id;
    }
    private static int number(String json,String key) { return Integer.parseInt(ProviderJson.parse(json).field(key).scalar); }
    private static boolean hasId(String report,int id) { return report.contains("\"id\":"+id+","); }
    private static void check(boolean value,String name) { if(!value) throw new AssertionError(name); checks++; }
}
