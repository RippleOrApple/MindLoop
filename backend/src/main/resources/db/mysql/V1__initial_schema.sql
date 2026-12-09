-- 1. 用户配置表（预留多用户，本地默认 user_id = 1）
CREATE TABLE user_config (
    id                BIGINT PRIMARY KEY AUTO_INCREMENT,
    user_id           INTEGER NOT NULL UNIQUE DEFAULT 1,
    llm_provider VARCHAR(255)    NOT NULL DEFAULT 'deepseek',
    llm_base_url VARCHAR(255)    NOT NULL DEFAULT 'https://api.deepseek.com/v1',
    llm_model VARCHAR(255)    NOT NULL DEFAULT 'deepseek-chat',
    api_key_cipher    TEXT,                                   -- AES-256-GCM 加密密文
    interviewer_style VARCHAR(255)    NOT NULL DEFAULT 'strict',      -- strict / friendly / deep
    updated_at        DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP
);

-- 2. 资料导入任务表（支持 MD / PDF 异步解析与人工预览校对）
CREATE TABLE import_task (
    id              BIGINT PRIMARY KEY AUTO_INCREMENT,
    user_id         INTEGER NOT NULL DEFAULT 1,
    file_name LONGTEXT    NOT NULL,
    file_type VARCHAR(255)    NOT NULL,                       -- 'MD' | 'PDF'
    topic VARCHAR(255)    NOT NULL,                       -- 如 'JVM' / 'MySQL' / 'Redis'
    status VARCHAR(255)    NOT NULL DEFAULT 'PENDING',     -- PENDING / PARSING / READY / IMPORTED / FAILED
    progress        INTEGER NOT NULL DEFAULT 0,             -- 0~100
    preview_json LONGTEXT,                                   -- 解析出的候选题目 JSON，供前端核对
    error_message LONGTEXT,
    created_at      DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at      DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP
);

-- 3. 题库主表（按主编号题入库，子问题存为追问弹药库）
CREATE TABLE question (
    id              BIGINT PRIMARY KEY AUTO_INCREMENT,
    user_id         INTEGER NOT NULL DEFAULT 1,
    topic VARCHAR(255)    NOT NULL,                       -- 专题，如 'JVM'
    chapter LONGTEXT    NOT NULL DEFAULT (''),            -- 章节，如 '二、内存管理'
    source LONGTEXT    NOT NULL,                       -- 左上角展示来源，如 'JVM篇 · 二、内存管理'
    title LONGTEXT    NOT NULL,                       -- 主问题，如 '能说一下 JVM 的内存区域吗？'
    standard_answer LONGTEXT    NOT NULL,                       -- Markdown（含代码块、原图链接、可选 Mermaid）
    sub_questions LONGTEXT    NOT NULL DEFAULT ('[]'),          -- JSON 数组：子问题列表，供 AI 面试官深挖
    image_captions LONGTEXT    NOT NULL DEFAULT ('[]'),          -- JSON 数组：图片关键语义摘要，辅助 AI 判分
    company_tags LONGTEXT    NOT NULL DEFAULT ('[]'),          -- JSON 数组：大厂面经标签，如 ['字节','美团']
    frequency       INTEGER NOT NULL DEFAULT 1,             -- 高频权重（面经出现次数）
    created_at      DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at      DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX idx_question_topic ON question(user_id, topic);

-- 4. 刷题会话与成绩记录表（每次作答一条记录，驱动历史曲线）
CREATE TABLE practice_session (
    id              BIGINT PRIMARY KEY AUTO_INCREMENT,
    user_id         INTEGER NOT NULL DEFAULT 1,
    question_id BIGINT  NOT NULL,
    topic VARCHAR(255)    NOT NULL,                       -- 冗余专题字段，加速统计聚合
    mode VARCHAR(255)    NOT NULL,                       -- 'RANDOM' | 'TOPIC' | 'RECALL'
    user_answer LONGTEXT    NOT NULL,                       -- 用户首次核心作答
    score           INTEGER NOT NULL,                       -- 百分制 0~100
    matched_points LONGTEXT    NOT NULL DEFAULT ('[]'),          -- JSON：答对要点
    missed_points LONGTEXT    NOT NULL DEFAULT ('[]'),          -- JSON：漏答要点（支持一键加笔记）
    ai_comment LONGTEXT    NOT NULL DEFAULT (''),            -- AI 综合点评
    created_at      DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY (question_id) REFERENCES question(id) ON DELETE CASCADE
);
CREATE INDEX idx_session_stats ON practice_session(user_id, created_at, topic);
CREATE INDEX idx_session_question ON practice_session(question_id);

-- 5. 追问对话明细表（支持面试官深挖 & 自由解惑双模式）
CREATE TABLE practice_message (
    id              BIGINT PRIMARY KEY AUTO_INCREMENT,
    session_id BIGINT  NOT NULL,
    role VARCHAR(255)    NOT NULL,                       -- 'USER' | 'ASSISTANT'
    chat_mode VARCHAR(255)    NOT NULL,                       -- 'INTERVIEWER' | 'TUTOR'
    content LONGTEXT    NOT NULL,                       -- Markdown 内容
    created_at      DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY (session_id) REFERENCES practice_session(id) ON DELETE CASCADE
);
CREATE INDEX idx_msg_session ON practice_message(session_id);

-- 6. 学习笔记与 SM-2 遗忘曲线调度表（一题一份持续迭代）
CREATE TABLE study_note (
    id               BIGINT PRIMARY KEY AUTO_INCREMENT,
    user_id          INTEGER NOT NULL DEFAULT 1,
    question_id BIGINT  NOT NULL UNIQUE,
    source LONGTEXT    NOT NULL,                      -- 来源冗余，满足 {来源, 问题, 知识点}
    question_title LONGTEXT    NOT NULL,                      -- 问题快照
    knowledge_points LONGTEXT    NOT NULL DEFAULT (''),           -- 知识点 Markdown
    -- SM-2 遗忘曲线状态字段
    ease_factor      DOUBLE  NOT NULL DEFAULT 2.5,          -- 难度系数 EF（下限 1.3）
    interval_days    INTEGER NOT NULL DEFAULT 1,            -- 下次复习间隔（天）
    repetitions      INTEGER NOT NULL DEFAULT 0,            -- 连续达标复习次数
    last_score       INTEGER,                               -- 最近一次评分
    next_review_at   DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_at       DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at       DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY (question_id) REFERENCES question(id) ON DELETE CASCADE
);
CREATE INDEX idx_note_review ON study_note(user_id, next_review_at);
