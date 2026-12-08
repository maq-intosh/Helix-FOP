package helix;

final class Seeder {
    private Seeder() {}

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

    private static void seedMaps(Data data, Topic topic, int ownerId, int poolOwner) {
        data.documents.add(new Document(data.id(), topic.id(), ownerId, "k-map-demo.txt", Extraction.OK,
                "A Karnaugh map groups adjacent cells to simplify a Boolean expression. Groups contain a power "
                + "of two cells. Map edges wrap. A group of two eliminates one variable, and a group of four "
                + "eliminates two. Gray-code ordering makes adjacent cells differ by one variable."));
        data.cards.add(new Card(topic.id(), poolOwner, "What sizes are allowed for a K-map group?", "Powers of two."));
        data.cards.add(new Card(topic.id(), poolOwner, "Can groups wrap across a K-map edge?", "Yes."));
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
        int[] ids = new int[statements.length];
        for (int i = 0; i < statements.length; i++) {
            int id = data.id();
            ids[i] = id;
            data.questions.add(new PoolQuestion(poolOwner,
                    new TrueFalseQuestion(id, topic.id(), i / 5 + 1, statements[i], truth[i] ? 0 : 1)));
        }
        data.quizzes.add(new Quiz(data.id(), ownerId, topic.courseId(), topic.id(), "K-Maps practice",
                Mode.DYNAMIC, 3, poolOwner == 0, true, ids));
    }
}
