package helix;

import java.util.StringJoiner;

final class Seeder {
    private static final String SEED_DATE = "2026-12-10";
    private Seeder() {}

    static void dateSeedRecords(FileStore store) {
        Data data=store.data;
        String[] names={"Digital Logic","Programming Fundamentals","My Digital Logic"};
        String[][] topics={{"K-Maps","Boolean Algebra"},{"Arrays"},{"K-Maps"}};
        boolean changed=false;
        for(int i=0;i<names.length;i++){
            User owner=findUser(data,i==2?"personal@example.com":"teacher@demo.edu");
            if(owner==null) continue;
            Course seed=findCourse(data,names[i],owner.id);
            if(seed==null) continue;
            for(int j=0;j<data.courses.size();j++) if(data.courses.get(j)==seed && !SEED_DATE.equals(seed.createdOn())){
                data.courses.set(j,new Course(seed.id(),owner.id,seed.orgId(),seed.name(),seed.archived(),SEED_DATE));
                changed=true;
            }
            for(String name:topics[i]){
                Topic t=findTopic(data,seed.id(),name);
                if(t==null || SEED_DATE.equals(t.createdOn()))continue;
                for(int j=0;j<data.topics.size();j++) if(data.topics.get(j)==t){
                    data.topics.set(j,new Topic(t.id(),t.courseId(),t.name(),t.archived(),SEED_DATE));
                    changed=true;
                }
            }
        }
        if(changed)store.save();
    }

    static void seed(FileStore store) {
        Data data = store.data;
        if (data.users.size() != 0) return;
        Organization org = new Organization(data.id(), "demo.edu", "Demo University");
        data.organizations.add(org);
        String passwordHash = AuthService.hash("HelixDemo42");
        Teacher teacher = new Teacher(data.id(), org.id(), "teacher@demo.edu", "Demo Teacher", passwordHash);
        OrgStudent student = new OrgStudent(data.id(), org.id(), "student@demo.edu", "Demo Student", passwordHash);
        PersonalStudent personal = new PersonalStudent(data.id(), "personal@example.com", "Demo Personal", passwordHash);
        data.users.add(teacher);
        data.users.add(student);
        data.users.add(personal);
        Course logic = new Course(data.id(), teacher.id, org.id(), "Digital Logic");
        Course programming = new Course(data.id(), teacher.id, org.id(), "Programming Fundamentals");
        Course practice = new Course(data.id(), personal.id, 0, "My Digital Logic");
        data.courses.add(logic);
        data.courses.add(programming);
        data.courses.add(practice);
        data.enrollments.add(new Enrollment(student.id, logic.id()));
        data.enrollments.add(new Enrollment(student.id, programming.id()));

        Topic maps = new Topic(data.id(), logic.id(), "K-Maps");
        Topic algebra = new Topic(data.id(), logic.id(), "Boolean Algebra");
        Topic arrays = new Topic(data.id(), programming.id(), "Arrays");
        Topic personalMaps = new Topic(data.id(), practice.id(), "K-Maps");
        data.topics.add(maps);
        data.topics.add(algebra);
        data.topics.add(arrays);
        data.topics.add(personalMaps);
        seedMaps(data, maps, teacher.id, 0);
        seedMaps(data, personalMaps, personal.id, personal.id);
        store.save();
    }

    static String restore(FileStore store) {
        Data data = store.data;
        StringJoiner created = new StringJoiner(", ");
        StringJoiner unarchived = new StringJoiner(", ");
        int skipped = 0;

        Organization org = findOrganization(data, "demo.edu");
        if (org == null) {
            org = new Organization(data.id(), "demo.edu", "Demo University");
            data.organizations.add(org);
            created.add("org");
        } else skipped++;

        String passwordHash = AuthService.hash("HelixDemo42");
        User teacher = findUser(data, "teacher@demo.edu");
        if (teacher == null) {
            teacher = new Teacher(data.id(), org.id(), "teacher@demo.edu", "Demo Teacher", passwordHash);
            data.users.add(teacher);
            created.add("user teacher@demo.edu");
        } else skipped++;
        User student = findUser(data, "student@demo.edu");
        if (student == null) {
            student = new OrgStudent(data.id(), org.id(), "student@demo.edu", "Demo Student", passwordHash);
            data.users.add(student);
            created.add("user student@demo.edu");
        } else skipped++;
        User personal = findUser(data, "personal@example.com");
        if (personal == null) {
            personal = new PersonalStudent(data.id(), "personal@example.com", "Demo Personal", passwordHash);
            data.users.add(personal);
            created.add("user personal@example.com");
        } else skipped++;

        Course logic = findCourse(data, "Digital Logic", teacher.id);
        if (logic == null) {
            logic = new Course(data.id(), teacher.id, org.id(), "Digital Logic");
            data.courses.add(logic);
            created.add("course Digital Logic");
        } else if (unarchiveCourse(data, logic)) {
            unarchived.add("Digital Logic");
        } else skipped++;
        Course programming = findCourse(data, "Programming Fundamentals", teacher.id);
        if (programming == null) {
            programming = new Course(data.id(), teacher.id, org.id(), "Programming Fundamentals");
            data.courses.add(programming);
            created.add("course Programming Fundamentals");
        } else if (unarchiveCourse(data, programming)) {
            unarchived.add("Programming Fundamentals");
        } else skipped++;
        Course practice = findCourse(data, "My Digital Logic", personal.id);
        if (practice == null) {
            practice = new Course(data.id(), personal.id, 0, "My Digital Logic");
            data.courses.add(practice);
            created.add("course My Digital Logic");
        } else if (unarchiveCourse(data, practice)) {
            unarchived.add("My Digital Logic");
        } else skipped++;

        Topic maps = findTopic(data, logic.id(), "K-Maps");
        boolean newMaps = maps == null;
        if (newMaps) {
            maps = new Topic(data.id(), logic.id(), "K-Maps");
            data.topics.add(maps);
            created.add("topic K-Maps (Digital Logic)");
        } else skipped++;
        Topic algebra = findTopic(data, logic.id(), "Boolean Algebra");
        if (algebra == null) {
            data.topics.add(new Topic(data.id(), logic.id(), "Boolean Algebra"));
            created.add("topic Boolean Algebra");
        } else skipped++;
        Topic arrays = findTopic(data, programming.id(), "Arrays");
        if (arrays == null) {
            data.topics.add(new Topic(data.id(), programming.id(), "Arrays"));
            created.add("topic Arrays");
        } else skipped++;
        Topic personalMaps = findTopic(data, practice.id(), "K-Maps");
        boolean newPersonalMaps = personalMaps == null;
        if (newPersonalMaps) {
            personalMaps = new Topic(data.id(), practice.id(), "K-Maps");
            data.topics.add(personalMaps);
            created.add("topic K-Maps (My Digital Logic)");
        } else skipped++;

        int mapsQuestions = questionsFor(data, maps.id());
        if (newMaps || mapsQuestions == 0) {
            seedMaps(data, maps, teacher.id, 0);
            created.add("K-Maps content (Digital Logic, +15 questions)");
        }
        int personalQuestions = questionsFor(data, personalMaps.id());
        if (newPersonalMaps || personalQuestions == 0) {
            seedMaps(data, personalMaps, personal.id, personal.id);
            created.add("K-Maps content (My Digital Logic, +15 questions)");
        }

        store.save();
        String summary = "created: " + (created.length()==0 ? "none" : created.toString());
        if (unarchived.length()>0) summary += "; unarchived: " + unarchived;
        return summary + "; skipped: " + skipped + " existing";
    }

    private static Organization findOrganization(Data data, String domain) {
        for (int i = 0; i < data.organizations.size(); i++) {
            Organization row = data.organizations.get(i);
            if (row.domain().equals(domain)) return row;
        }
        return null;
    }

    private static User findUser(Data data, String email) {
        for (int i = 0; i < data.users.size(); i++) {
            User row = data.users.get(i);
            if (row.email.equals(email)) return row;
        }
        return null;
    }

    private static Course findCourse(Data data, String name, int ownerId) {
        for (int i = 0; i < data.courses.size(); i++) {
            Course row = data.courses.get(i);
            if (row.name().equals(name) && row.ownerId() == ownerId) return row;
        }
        return null;
    }

    private static boolean unarchiveCourse(Data data, Course course) {
        if (!course.archived()) return false;
        for (int i = 0; i < data.courses.size(); i++) {
            Course row = data.courses.get(i);
            if (row.id() != course.id()) continue;
            data.courses.set(i, new Course(row.id(), row.ownerId(), row.orgId(), row.name(), false, row.createdOn()));
            return true;
        }
        return false;
    }

    private static Topic findTopic(Data data, int courseId, String name) {
        for (int i = 0; i < data.topics.size(); i++) {
            Topic row = data.topics.get(i);
            if (row.courseId() == courseId && row.name().equals(name)) return row;
        }
        return null;
    }

    private static int questionsFor(Data data, int topicId) {
        int count = 0;
        for (int i = 0; i < data.questions.size(); i++) {
            if (data.questions.get(i).question().topicId == topicId) count++;
        }
        return count;
    }

    private static boolean hasDocument(Data data, int topicId, String filename) {
        for (int i = 0; i < data.documents.size(); i++) {
            Document row = data.documents.get(i);
            if (row.topicId() == topicId && row.filename().equals(filename)) return true;
        }
        return false;
    }

    private static boolean hasCard(Data data, int topicId, int ownerId, String front) {
        for (int i = 0; i < data.cards.size(); i++) {
            Card row = data.cards.get(i);
            if (row.topicId() == topicId && row.ownerId() == ownerId && row.front().equals(front)) return true;
        }
        return false;
    }

    private static boolean hasQuiz(Data data, int topicId, String title) {
        for (int i = 0; i < data.quizzes.size(); i++) {
            Quiz row = data.quizzes.get(i);
            if (row.topicId() == topicId && row.title().equals(title)) return true;
        }
        return false;
    }

    private static void seedMaps(Data data, Topic topic, int ownerId, int poolOwner) {
        if (!hasDocument(data, topic.id(), "k-map-demo.txt")) {
            data.documents.add(new Document(data.id(), topic.id(), ownerId, "k-map-demo.txt", Extraction.OK,
                    "A Karnaugh map groups adjacent cells to simplify a Boolean expression. Groups contain a power "
                    + "of two cells. Map edges wrap. A group of two eliminates one variable, and a group of four "
                    + "eliminates two. Gray-code ordering makes adjacent cells differ by one variable."));
        }
        if (!hasCard(data, topic.id(), poolOwner, "What sizes are allowed for a K-map group?")) {
            data.cards.add(new Card(topic.id(), poolOwner, "What sizes are allowed for a K-map group?", "Powers of two."));
        }
        if (!hasCard(data, topic.id(), poolOwner, "Can groups wrap across a K-map edge?")) {
            data.cards.add(new Card(topic.id(), poolOwner, "Can groups wrap across a K-map edge?", "Yes."));
        }
        String[] statements = {
                "Karnaugh maps simplify Boolean expressions.", "A group may contain three cells.",
                "Adjacent cells differ by one variable.", "Every valid group must have at least two cells.",
                "A single marked cell can form a group.", "Opposite map edges can be adjacent.",
                "A group of four can be L-shaped.", "Gray-code ordering preserves adjacency.",
                "A marked cell may belong to two groups.", "A group must contain exactly one zero.",
                "A four-cell group removes two variables.", "A two-cell group always removes two variables.",
                "An eight-cell group removes three variables.", "Wrapping counts as adjacency rather than diagonal contact.",
                "A diagonal-only pair is a valid rectangular group."
        };
        boolean[] truth = { true, false, true, false, true, true, false, true, true, false, true, false, true, true, false };
        if (questionsFor(data, topic.id()) == 0) {
            int[] ids = new int[statements.length];
            for (int i = 0; i < statements.length; i++) {
                int id = data.id();
                ids[i] = id;
                data.questions.add(new PoolQuestion(poolOwner,
                        new TrueFalseQuestion(id, topic.id(), i / 5 + 1, statements[i], truth[i] ? 0 : 1)));
            }
            if (!hasQuiz(data, topic.id(), "K-Maps practice")) {
                data.quizzes.add(new Quiz(data.id(), ownerId, topic.courseId(), topic.id(), "K-Maps practice",
                        Mode.DYNAMIC, 3, poolOwner == 0, true, ids));
            }
        }
    }
}
