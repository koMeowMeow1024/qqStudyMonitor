CREATE TABLE IF NOT EXISTS assignment (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    group_id INTEGER NOT NULL,
    title TEXT NOT NULL,
    description TEXT NOT NULL DEFAULT '',
    due_at TEXT,
    created_by INTEGER NOT NULL,
    status TEXT NOT NULL DEFAULT 'published',
    reminded INTEGER NOT NULL DEFAULT 0,
    created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_assignment_group_due
    ON assignment(group_id, due_at);

CREATE TABLE IF NOT EXISTS assignment_draft (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    group_id INTEGER NOT NULL,
    teacher_id INTEGER NOT NULL,
    title TEXT NOT NULL,
    description TEXT NOT NULL DEFAULT '',
    due_at TEXT,
    created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_assignment_draft_group
    ON assignment_draft(group_id, id DESC);

CREATE TABLE IF NOT EXISTS assignment_member_status (
    assignment_id INTEGER NOT NULL,
    group_id INTEGER NOT NULL,
    user_id INTEGER NOT NULL,
    user_name TEXT NOT NULL DEFAULT '',
    status TEXT NOT NULL DEFAULT 'pending',
    reminder_sent INTEGER NOT NULL DEFAULT 0,
    updated_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (assignment_id, user_id)
);

CREATE INDEX IF NOT EXISTS idx_member_status_group
    ON assignment_member_status(group_id, assignment_id);

CREATE TABLE IF NOT EXISTS group_member (
    group_id INTEGER NOT NULL,
    user_id INTEGER NOT NULL,
    user_name TEXT NOT NULL DEFAULT '',
    updated_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (group_id, user_id)
);

CREATE TABLE IF NOT EXISTS course_material (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    group_id INTEGER NOT NULL,
    title TEXT NOT NULL,
    content TEXT NOT NULL,
    source_note TEXT NOT NULL DEFAULT '',
    created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_course_material_group
    ON course_material(group_id, id DESC);

CREATE TABLE IF NOT EXISTS teacher_submission_roster (
    group_id INTEGER PRIMARY KEY,
    assignment_hint TEXT NOT NULL DEFAULT '',
    submitted_names TEXT NOT NULL DEFAULT '',
    updated_by INTEGER NOT NULL,
    updated_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS private_message (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    user_id INTEGER NOT NULL,
    role TEXT NOT NULL,
    content TEXT NOT NULL,
    created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_private_message_user
    ON private_message(user_id, id);

CREATE TABLE IF NOT EXISTS private_lesson (
    user_id INTEGER PRIMARY KEY,
    topic TEXT NOT NULL DEFAULT '',
    current_step TEXT NOT NULL DEFAULT '',
    practice_question TEXT NOT NULL DEFAULT '',
    awaiting_answer INTEGER NOT NULL DEFAULT 0,
    mode TEXT NOT NULL DEFAULT 'tutor',
    segment INTEGER NOT NULL DEFAULT 0,
    depth INTEGER NOT NULL DEFAULT 2,
    segments TEXT NOT NULL DEFAULT '',
    notice_sent INTEGER NOT NULL DEFAULT 0,
    updated_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS syllabus (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    group_id INTEGER NOT NULL,
    week_no INTEGER NOT NULL,
    start_date TEXT NOT NULL DEFAULT '',
    end_date TEXT NOT NULL DEFAULT '',
    theme TEXT NOT NULL DEFAULT '',
    knowledge_points TEXT NOT NULL DEFAULT '',
    material_links TEXT NOT NULL DEFAULT '',
    day_note TEXT NOT NULL DEFAULT '',
    created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_syllabus_group
    ON syllabus(group_id, week_no);

CREATE TABLE IF NOT EXISTS syllabus_draft (
    group_id INTEGER PRIMARY KEY,
    teacher_id INTEGER NOT NULL,
    payload TEXT NOT NULL,
    created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS suggestion_dismissal (
    group_id INTEGER NOT NULL,
    suggestion_key TEXT NOT NULL,
    PRIMARY KEY (group_id, suggestion_key)
);

CREATE TABLE IF NOT EXISTS question_topic (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    group_id INTEGER NOT NULL,
    user_id INTEGER NOT NULL,
    unit_label TEXT NOT NULL DEFAULT '',
    knowledge_point TEXT NOT NULL DEFAULT '',
    stuck_label TEXT NOT NULL DEFAULT '',
    created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_question_topic_group
    ON question_topic(group_id, unit_label);

-- 讲评错题：只存老师给出的题号与共性错点，不存某个学生的作答。
-- class 级数据（user_id 恒为 0），私聊讲题时用来提示「这道题很多人错在同一处」。
CREATE TABLE IF NOT EXISTS wrong_question (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    group_id INTEGER NOT NULL,
    unit_label TEXT NOT NULL DEFAULT '',
    title TEXT NOT NULL DEFAULT '',
    detail TEXT NOT NULL DEFAULT '',
    knowledge_point TEXT NOT NULL DEFAULT '',
    source_note TEXT NOT NULL DEFAULT '',
    open INTEGER NOT NULL DEFAULT 1,
    created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_wrong_question_group
    ON wrong_question(group_id, open, id DESC);
