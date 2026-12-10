PRAGMA foreign_keys = ON;
BEGIN;
CREATE TABLE app_state (
  singleton INTEGER PRIMARY KEY CHECK(singleton=1),
  next_id INTEGER NOT NULL CHECK(next_id>=1)
);
INSERT INTO app_state VALUES (1,1);

CREATE TABLE organizations (
  id INTEGER PRIMARY KEY, domain TEXT NOT NULL UNIQUE, name TEXT NOT NULL
);
CREATE TABLE users (
  id INTEGER PRIMARY KEY, role TEXT NOT NULL CHECK(role IN ('TEACHER_ORG','STUDENT_ORG','STUDENT_PERSONAL')),
  org_id INTEGER REFERENCES organizations, email TEXT NOT NULL UNIQUE,
  name TEXT NOT NULL, password_hash TEXT NOT NULL
);
CREATE TABLE courses (
  id INTEGER PRIMARY KEY, owner_id INTEGER NOT NULL REFERENCES users,
  org_id INTEGER REFERENCES organizations, name TEXT NOT NULL,
  archived INTEGER NOT NULL CHECK(archived IN (0,1)), created_on TEXT NOT NULL
);
CREATE TABLE enrollments (
  student_id INTEGER NOT NULL REFERENCES users, course_id INTEGER NOT NULL REFERENCES courses,
  PRIMARY KEY(student_id, course_id)
);
CREATE TABLE topics (
  id INTEGER PRIMARY KEY, course_id INTEGER NOT NULL REFERENCES courses, name TEXT NOT NULL,
  archived INTEGER NOT NULL CHECK(archived IN (0,1)), created_on TEXT NOT NULL
);
CREATE TABLE documents (
  id INTEGER PRIMARY KEY, topic_id INTEGER NOT NULL REFERENCES topics,
  uploader_id INTEGER NOT NULL REFERENCES users, filename TEXT NOT NULL,
  status TEXT NOT NULL CHECK(status IN ('OK','NO_TEXT','FAILED')), extracted_text TEXT NOT NULL
);
CREATE TABLE cards (
  position INTEGER PRIMARY KEY, topic_id INTEGER NOT NULL REFERENCES topics,
  owner_id INTEGER REFERENCES users, set_number INTEGER NOT NULL CHECK(set_number BETWEEN 0 AND 5),
  front TEXT NOT NULL, back TEXT NOT NULL
);
CREATE TABLE questions (
  id INTEGER PRIMARY KEY, topic_id INTEGER NOT NULL REFERENCES topics, owner_id INTEGER REFERENCES users,
  kind TEXT NOT NULL CHECK(kind IN ('MC','TF')), level INTEGER NOT NULL CHECK(level BETWEEN 1 AND 3),
  prompt TEXT NOT NULL, answer_index INTEGER NOT NULL, is_current INTEGER NOT NULL CHECK(is_current IN (0,1))
);
CREATE TABLE question_options (
  question_id INTEGER NOT NULL REFERENCES questions, position INTEGER NOT NULL,
  option_text TEXT NOT NULL, PRIMARY KEY(question_id, position)
);
CREATE TABLE quizzes (
  id INTEGER PRIMARY KEY, owner_id INTEGER NOT NULL REFERENCES users,
  course_id INTEGER NOT NULL REFERENCES courses, topic_id INTEGER NOT NULL REFERENCES topics,
  title TEXT NOT NULL, mode TEXT NOT NULL CHECK(mode IN ('EASY','MEDIUM','HARD','DYNAMIC')),
  length INTEGER NOT NULL, shared INTEGER NOT NULL CHECK(shared IN (0,1)),
  published INTEGER NOT NULL CHECK(published IN (0,1))
);
CREATE TABLE quiz_questions (
  quiz_id INTEGER NOT NULL REFERENCES quizzes ON DELETE CASCADE,
  position INTEGER NOT NULL, question_id INTEGER NOT NULL REFERENCES questions,
  PRIMARY KEY(quiz_id,position)
);
CREATE TABLE course_plans (
  owner_id INTEGER NOT NULL REFERENCES users, course_id INTEGER NOT NULL REFERENCES courses,
  plan_text TEXT NOT NULL, PRIMARY KEY(owner_id,course_id)
);
CREATE TABLE weekly_plans (
  id INTEGER PRIMARY KEY, owner_id INTEGER NOT NULL REFERENCES users, title TEXT NOT NULL,
  minutes INTEGER NOT NULL, sessions_json TEXT NOT NULL, guidance TEXT NOT NULL
);
-- Source traversal order for records whose INTEGER PRIMARY KEY aliases rowid.
CREATE TABLE storage_order (
  entity TEXT NOT NULL, id INTEGER NOT NULL, position INTEGER NOT NULL,
  PRIMARY KEY(entity,id), UNIQUE(entity,position)
);
CREATE TABLE storage_revision (
  singleton INTEGER PRIMARY KEY CHECK(singleton=1), revision INTEGER NOT NULL
);
INSERT INTO storage_revision VALUES(1,0);
PRAGMA user_version = 1;
COMMIT;
