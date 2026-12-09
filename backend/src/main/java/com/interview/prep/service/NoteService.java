package com.interview.prep.service;

import com.interview.prep.domain.Question;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Map;

@Service
public class NoteService {
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss").withZone(ZoneOffset.UTC);
    private final JdbcTemplate db;
    private final QuestionService questions;

    /** 注入数据库与题库。 */
    public NoteService(JdbcTemplate db, QuestionService questions) {
        this.db = db;
        this.questions = questions;
    }

    /** 读取单题笔记，没有笔记时返回空值。 */
    public Map<String,Object> get(long qid) {
        var rows = db.queryForList("""
            SELECT id,question_id AS questionId,source,question_title AS questionTitle,
              knowledge_points AS knowledgePoints,ease_factor AS easeFactor,interval_days AS intervalDays,
              repetitions,last_score AS lastScore,next_review_at AS nextReviewAt
            FROM study_note WHERE user_id=1 AND question_id=?
            """, qid);
        if (rows.isEmpty()) return null;
        var note = rows.get(0);
        note.put("nextReviewAt", note.get("nextReviewAt").toString().replace(' ', 'T') + "Z");
        return note;
    }

    /** 保存笔记，首次创建时加入到期列表。 */
    @Transactional
    public Map<String,Object> save(long qid, String text) {
        Question question = questions.get(qid);
        if (get(qid) == null) create(question, text);
        else db.update("UPDATE study_note SET knowledge_points=?, updated_at=CURRENT_TIMESTAMP WHERE user_id=1 AND question_id=?", text, qid);
        return get(qid);
    }

    /** 将漏答要点作为 Markdown 条目追加。 */
    @Transactional
    public Map<String,Object> append(long qid, String snippet) {
        if (snippet.isBlank()) throw new IllegalArgumentException("笔记内容不能为空");
        var existing = get(qid);
        String text = existing == null ? "" : existing.get("knowledgePoints").toString().stripTrailing();
        return save(qid, (text.isEmpty() ? "" : text + "\n\n") + "- " + snippet.strip().replace("\n", "\n  "));
    }

    /** 已有笔记的题目每次成功评分后重新安排复习。 */
    public void schedule(Question question, int score, boolean recall) {
        var existing = get(question.id);
        if (existing == null && !recall) return;
        if (existing == null) {
            create(question, "");
            existing = get(question.id);
        }
        var result = SpacedRepetition.next(((Number) existing.get("easeFactor")).doubleValue(),
            ((Number) existing.get("intervalDays")).intValue(), ((Number) existing.get("repetitions")).intValue(),
            score, Instant.now());
        db.update("""
            UPDATE study_note SET ease_factor=?,interval_days=?,repetitions=?,last_score=?,next_review_at=?,
              updated_at=CURRENT_TIMESTAMP WHERE user_id=1 AND question_id=?
            """, result.ease(), result.interval(), result.repetitions(), score, TIME.format(result.next()), question.id);
    }

    /** 创建带有题目来源和标题快照的笔记。 */
    private void create(Question question, String text) {
        db.update("INSERT INTO study_note (user_id,question_id,source,question_title,knowledge_points) VALUES (1,?,?,?,?)",
            question.id, question.source, question.title, text);
    }
}
