package com.interview.prep.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.interview.prep.domain.Question;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class PracticeService {
    private final QuestionService questions;
    private final DeepSeekClient llm;
    private final JdbcTemplate db;
    private final TransactionTemplate transaction;
    private final ObjectMapper json;
    private final NoteService notes;
    private final String lastIdSql;
    private final Set<Long> activeChats = ConcurrentHashMap.newKeySet();

    /** 注入题库、模型和会话存储。 */
    public PracticeService(QuestionService questions, DeepSeekClient llm, JdbcTemplate db,
                           TransactionTemplate transaction, ObjectMapper json, NoteService notes,
                           @org.springframework.beans.factory.annotation.Value("${mindloop.mysql:false}") boolean mysql) {
        this.questions = questions;
        this.llm = llm;
        this.db = db;
        this.transaction = transaction;
        this.json = json;
        this.notes = notes;
        this.lastIdSql = mysql ? "SELECT LAST_INSERT_ID()" : "SELECT last_insert_rowid()";
    }

    /** 评分成功后保存作答和首次追问。 */
    public Map<String,Object> evaluate(long questionId, String mode, String answer) throws Exception {
        if (!"RANDOM".equals(mode) && !"TOPIC".equals(mode) && !"RECALL".equals(mode)) {
            throw new IllegalArgumentException("请选择练习模式");
        }
        Question question = questions.get(questionId);
        var coverage = new ProbeCoverage(probes(question), new java.util.LinkedHashSet<>());
        var grade = llm.grade(context(question) + "\n候选追问：\n" + coverage.numbered()
            + "\n根据首次回答选择至多一个未覆盖的候选作为 next_probe_question，可以自然改写。"
            + "covered_probe_ids 返回已答到和本次选中提问的候选编号数组，均已覆盖时不再提问。", answer);
        String first = java.util.Objects.toString(grade.nextProbeQuestion(), "").strip();
        if (grade.coveredProbeIds() != null) grade.coveredProbeIds().forEach(coverage::mark);
        else coverage.infer(first);
        String covered = json.writeValueAsString(coverage.covered);
        String matched = json.writeValueAsString(grade.matchedPoints());
        String missed = json.writeValueAsString(grade.missedPoints());
        Long id = transaction.execute(status -> {
            db.update("""
                INSERT INTO practice_session (user_id,question_id,topic,mode,user_answer,score,matched_points,missed_points,ai_comment,covered_probes)
                VALUES (1,?,?,?,?,?,?,?,?,?)
                """, questionId, question.topic, mode, answer, grade.score(), matched, missed, grade.comment(), covered);
            Long saved = db.queryForObject(lastIdSql, Long.class);
            notes.schedule(question, grade.score(), "RECALL".equals(mode));
            if (!first.isBlank()) saveMessage(saved, "ASSISTANT", "INTERVIEWER", first);
            return saved;
        });
        return Map.of("sessionId", id, "score", grade.score(), "matchedPoints", grade.matchedPoints(),
            "missedPoints", grade.missedPoints(), "comment", grade.comment(), "nextProbeQuestion", first,
            "remainingSubQuestions", coverage.remaining());
    }

    /** 读取当前用户的会话和按顺序保存的追问消息。 */
    public Map<String,Object> history(long id) throws Exception {
        var session = session(id);
        session.put("matchedPoints", json.readTree((String) session.get("matchedPoints")));
        session.put("missedPoints", json.readTree((String) session.get("missedPoints")));
        return Map.of("session", session, "messages", messages(id));
    }

    /** 按指定模式流式回复，收到完整回答后保存本轮对话。 */
    public Flux<ServerSentEvent<Map<String,Object>>> chat(long id, String mode, String message) {
        if (!"INTERVIEWER".equals(mode) && !"TUTOR".equals(mode)) {
            throw new IllegalArgumentException("请选择面试官追问或自由解惑");
        }
        var session = session(id);
        var question = questions.get(((Number) session.get("questionId")).longValue());
        return Flux.defer(() -> {
            if (!activeChats.add(id)) {
                return Flux.just(event("error", Map.of("message", "上一条回复正在生成")));
            }
            return Flux.defer(() -> reply(id, mode, message, session, question))
                .subscribeOn(Schedulers.boundedElastic())
                .onErrorResume(error -> Flux.just(event("error", Map.of("message", "回复生成失败，请重试"))))
                .doFinally(signal -> activeChats.remove(id));
        });
    }

    /** 根据已问问题及完整作答上下文，引导模型选择尚未覆盖的追问。 */
    private Flux<ServerSentEvent<Map<String,Object>>> reply(long id, String mode, String message,
                                                            Map<String,Object> session, Question question) {
        var history = messages(id);
        var probes = probes(question);
        boolean interviewer = "INTERVIEWER".equals(mode);
        String stored = db.queryForObject("SELECT covered_probes FROM practice_session WHERE id=?", String.class, id);
        Set<String> covered = new java.util.LinkedHashSet<>();
        if (stored != null) {
            try { json.readTree(stored).forEach(item -> covered.add(item.asText())); }
            catch (java.io.IOException e) { throw new IllegalStateException("无法读取追问进度", e); }
        } else {
            var legacy = new ProbeCoverage(probes, covered);
            history.stream().filter(row -> "INTERVIEWER".equals(row.get("chatMode")) && "ASSISTANT".equals(row.get("role")))
                .forEach(row -> legacy.infer(row.get("content").toString()));
        }
        var coverage = new ProbeCoverage(probes, covered);
        String instruction = interviewer
            ? "你是面试官。先简要点评本轮回答，再结合首次回答和全部对话判断哪些知识点已经覆盖。"
                + "从以下候选中最多选一道尚未覆盖、未问过的问题，自然过渡，可改写问句。"
                + "若无合适候选，只点评并结束本题。回复以 [[0,2]] 形式标注本轮已答到或已提问的编号，"
                + "没有则以 [[]] 开头，标记后直接给出正文。候选追问：\n" + coverage.numbered()
            : "你是技术导师。用中文直接回答用户的疑问，可以举小例子。";
        var prompt = new ArrayList<Map<String,String>>();
        prompt.add(Map.of("role", "system", "content", instruction + "\n" + context(question)));
        prompt.add(Map.of("role", "user", "content", "首次作答：" + session.get("userAnswer")));
        for (var row : history) {
            boolean user = "USER".equals(row.get("role"));
            String speaker = user ? "[学员]" : "TUTOR".equals(row.get("chatMode")) ? "[导师]" : "[面试官]";
            prompt.add(Map.of("role", user ? "user" : "assistant", "content", speaker + row.get("content")));
        }
        prompt.add(Map.of("role", "user", "content", message));
        StringBuilder answer = new StringBuilder();
        return llm.streamChat(prompt, interviewer)
            .map(token -> interviewer ? coverage.body(token) : token)
            .concatWith(Mono.fromSupplier(coverage::finish)).filter(token -> !token.isEmpty()).map(token -> {
            answer.append(token);
            return event("delta", Map.of("content", token));
        }).concatWith(Mono.fromCallable(() -> {
            if (answer.toString().isBlank()) {
                throw new IllegalStateException("模型回复为空");
            }
            Long messageId = transaction.execute(status -> {
                if (interviewer) {
                    coverage.infer(answer.toString());
                    db.update("UPDATE practice_session SET covered_probes=? WHERE id=?",
                        json.valueToTree(coverage.covered).toString(), id);
                }
                saveMessage(id, "USER", mode, message);
                return saveMessage(id, "ASSISTANT", mode, answer.toString());
            });
            return event("done", Map.of("messageId", messageId, "remainingSubQuestions", coverage.remaining()));
        }).subscribeOn(Schedulers.boundedElastic()));
    }

    /** 读取当前用户的会话，拒绝不存在的记录。 */
    private Map<String,Object> session(long id) {
        var rows = db.queryForList("""
            SELECT id,question_id AS questionId,topic,mode,user_answer AS userAnswer,score,
                matched_points AS matchedPoints,missed_points AS missedPoints,ai_comment AS comment,
                created_at AS createdAt FROM practice_session WHERE user_id=1 AND id=?
            """, id);
        if (rows.isEmpty()) throw new IllegalArgumentException("练习记录不存在");
        return rows.get(0);
    }

    /** 读取按发送顺序排列的对话消息。 */
    private List<Map<String,Object>> messages(long id) {
        return db.queryForList("""
            SELECT id,role,chat_mode AS chatMode,content,created_at AS createdAt
            FROM practice_message WHERE session_id=? ORDER BY id
            """, id);
    }

    /** 写入一条消息并返回编号。 */
    private Long saveMessage(long id, String role, String mode, String content) {
        db.update("INSERT INTO practice_message (session_id,role,chat_mode,content) VALUES (?,?,?,?)", id, role, mode, content);
        return db.queryForObject(lastIdSql, Long.class);
    }

    /** 清理空白或重复的追问。 */
    private List<String> probes(Question question) {
        return question.subQuestions.stream().filter(text -> text != null && !text.isBlank()).distinct().toList();
    }

    /** 提供题干和评分时可参考的知识。 */
    private String context(Question question) {
        return "\n题目：" + question.title + "\n标准答案：" + question.standardAnswer
            + "\n图片要点：" + String.join("、", question.imageCaptions);
    }

    /** 构造前端可按名称消费的 SSE 事件。 */
    private ServerSentEvent<Map<String,Object>> event(String name, Map<String,Object> data) {
        return ServerSentEvent.builder(data).event(name).build();
    }
}
