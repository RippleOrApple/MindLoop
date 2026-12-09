package com.interview.prep.controller;

import com.interview.prep.common.Result;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/stats")
public class StatsController {
    private final JdbcTemplate db;

    /** 注入用于统计成绩的数据库。 */
    public StatsController(JdbcTemplate db) { this.db = db; }

    /** 返回指定时间的作答数、平均分和当前到期笔记数。 */
    @GetMapping("/overview")
    public Result<?> overview(@RequestParam(defaultValue="30") int days) {
        return Result.ok(db.queryForMap("""
            SELECT COUNT(*) AS totalCount, COALESCE(ROUND(AVG(score),1),0) AS avgScore,
              (SELECT COUNT(*) FROM study_note WHERE user_id=1 AND next_review_at<=CURRENT_TIMESTAMP) AS dueReviewCount
            FROM practice_session WHERE user_id=1 AND created_at>=?
            """, start(days).toString()));
    }

    /** 按天汇总作答量与平均分，补齐没有作答的日期。 */
    @GetMapping("/trend")
    public Result<?> trend(@RequestParam(defaultValue="30") int days, @RequestParam(required=false) String topic) {
        LocalDate first = start(days);
        var rows = db.queryForList("""
            SELECT DATE(created_at) AS day, ROUND(AVG(score),1) AS avgScore, COUNT(*) AS count
            FROM practice_session WHERE user_id=1 AND created_at>=?
            """ + (topic == null || topic.isBlank() ? "" : " AND topic=?") + " GROUP BY DATE(created_at)",
            topic == null || topic.isBlank() ? new Object[]{first.toString()} : new Object[]{first.toString(), topic});
        var trend = new ArrayList<Map<String,Object>>();
        for (int i = 0; i < days; i++) {
            String day = first.plusDays(i).toString();
            var row = rows.stream().filter(item -> day.equals(item.get("day").toString())).findFirst();
            trend.add(row.isPresent() ? Map.of("date", day, "avgScore", row.get().get("avgScore"), "count", row.get().get("count"))
                : Map.of("date", day, "avgScore", 0, "count", 0));
        }
        return Result.ok(trend);
    }

    /** 按专题统计平均分，并按每题最近一次达到 80 分计算掌握率。 */
    @GetMapping("/topics")
    public Result<?> topics() {
        return Result.ok(db.queryForList("""
            SELECT q.topic, ROUND(COALESCE(AVG(p.score),0),1) AS avgScore, COUNT(p.id) AS attemptCount,
              ROUND(100.0 * COUNT(DISTINCT CASE WHEN p.score>=80 AND p.id=(
                SELECT MAX(latest.id) FROM practice_session latest WHERE latest.question_id=q.id AND latest.user_id=1
              ) THEN q.id END) / COUNT(DISTINCT q.id),1) AS masteryRate
            FROM question q LEFT JOIN practice_session p ON p.question_id=q.id AND p.user_id=1
            WHERE q.user_id=1 GROUP BY q.topic ORDER BY q.topic
            """));
    }

    /** 分页筛选作答记录，支持专题、模式和分数区间。 */
    @GetMapping("/history")
    public Result<?> history(@RequestParam(required=false) String topic, @RequestParam(required=false) String mode,
        @RequestParam(defaultValue="0") int minScore, @RequestParam(defaultValue="100") int maxScore,
        @RequestParam(defaultValue="1") int page, @RequestParam(defaultValue="20") int size) {
        if (page<1 || size<1 || size>100 || minScore<0 || maxScore>100 || minScore>maxScore) {
            throw new IllegalArgumentException("请检查分页或分数范围");
        }
        if (mode != null && !mode.isBlank() && !List.of("RANDOM", "TOPIC", "RECALL").contains(mode)) {
            throw new IllegalArgumentException("练习模式不正确");
        }
        String where = " FROM practice_session p JOIN question q ON q.id=p.question_id"
            + " WHERE p.user_id=1 AND p.score BETWEEN ? AND ?";
        var args = new ArrayList<Object>(List.of(minScore,maxScore));
        if (topic != null && !topic.isBlank()) { where += " AND p.topic=?"; args.add(topic); }
        if (mode != null && !mode.isBlank()) { where += " AND p.mode=?"; args.add(mode); }
        Long total = db.queryForObject("SELECT COUNT(*)" + where, Long.class, args.toArray());
        args.add(size);
        args.add(((long) page - 1) * size);
        var rows = db.queryForList("""
            SELECT p.id,p.question_id AS questionId,q.title,p.topic,p.mode,p.score,p.created_at AS createdAt
            """ + where + " ORDER BY p.id DESC LIMIT ? OFFSET ?", args.toArray());
        return Result.ok(Map.of("items",rows,"total",total,"page",page,"size",size));
    }

    /** 统一近 7、30 或 90 天的统计窗口。 */
    private LocalDate start(int days) {
        if (!List.of(7,30,90).contains(days)) throw new IllegalArgumentException("请选择近 7、30 或 90 天");
        return LocalDate.now(ZoneOffset.UTC).minusDays(days-1L);
    }
}
