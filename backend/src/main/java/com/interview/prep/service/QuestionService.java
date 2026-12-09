package com.interview.prep.service;
import com.interview.prep.domain.*;
import com.interview.prep.mapper.QuestionMapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import org.springframework.stereotype.Service;
import java.util.*;
@Service
public class QuestionService {
    private final QuestionMapper mapper;
    private final boolean mysql;
    /** 注入题库数据访问组件。 */
    public QuestionService(QuestionMapper mapper, @org.springframework.beans.factory.annotation.Value("${mindloop.mysql:false}") boolean mysql) {
        this.mapper = mapper;
        this.mysql = mysql;
    }
    /** 按条件分页检索题目，返回总数和当前页。 */
    public Map<String,Object> list(String topic,String keyword,int page,int size) {
        if(page<1 || size<1 || size>100) throw new IllegalArgumentException("页码需大于零，每页最多 100 条");
        var q=new QueryWrapper<Question>().eq("user_id",1);
        if(topic!=null && !topic.isBlank()) q.eq("topic",topic);
        if(keyword!=null && !keyword.isBlank()) q.and(w->w.like("title",keyword).or().like("standard_answer",keyword));
        long total=mapper.selectCount(q);
        var items=mapper.selectList(q.orderByDesc("id").last("LIMIT "+size+" OFFSET "+((long)(page-1)*size)));
        return Map.of("items",items,"total",total,"page",page,"size",size);
    }
    /** 按随机或指定专题取题，排除本轮已见过的题目。 */
    public Map<String,Object> next(String mode, String topic, List<Long> excludeIds, boolean early) {
        if (!"RANDOM".equals(mode) && !"TOPIC".equals(mode) && !"RECALL".equals(mode)) {
            throw new IllegalArgumentException("请选择练习模式");
        }
        var query = new QueryWrapper<Question>().eq("user_id", 1);
        if ("TOPIC".equals(mode)) {
            if (topic == null || topic.isBlank()) throw new IllegalArgumentException("请选择专题");
            query.eq("topic", topic);
        }
        if (excludeIds != null && !excludeIds.isEmpty()) query.notIn("id", excludeIds);
        if ("RECALL".equals(mode)) {
            query.exists("SELECT 1 FROM study_note n WHERE n.user_id=1 AND n.question_id=question.id"
                + (early ? "" : " AND n.next_review_at<=CURRENT_TIMESTAMP"));
            query.orderByAsc("(SELECT DATE(next_review_at) FROM study_note WHERE question_id=question.id)",
                "(SELECT COALESCE(last_score,101) FROM study_note WHERE question_id=question.id)",
                "(SELECT next_review_at FROM study_note WHERE question_id=question.id)", "id");
        } else {
            query.orderByAsc(mysql ? "RAND()" : "RANDOM()");
        }
        var question = mapper.selectOne(query.last("LIMIT 1"));
        if (question == null) return null;
        return Map.of("id", question.id, "title", question.title, "topic", question.topic,
            "source", question.source, "companyTags", question.companyTags);
    }

    /** 查询单题，不存在时给出明确提示。 */
    public Question get(long id) {
        var q=mapper.selectById(id);
        if(q==null || q.userId!=1L) throw new IllegalArgumentException("题目不存在");
        return q;
    }
    /** 删除当前用户的题目，相关笔记、会话和消息由外键一并清理。 */
    public void delete(long id) {
        if (mapper.delete(new QueryWrapper<Question>().eq("id", id).eq("user_id", 1)) == 0)
            throw new IllegalArgumentException("题目不存在");
    }

    /** 按专题和标题检查现有题目，包括旧数据中的首尾空格。 */
    public boolean hasTitle(String topic, String title) {
        return mapper.exists(new QueryWrapper<Question>().eq("user_id", 1).eq("topic", topic)
            .apply("TRIM(title) = {0}", title.strip()));
    }

    /** 分批查询预览中已入库的标题，限制每条 SQL 的参数数量。 */
    public Set<String> existingTitles(String topic, List<String> titles) {
        Set<String> existing = new HashSet<>();
        for (int start = 0; start < titles.size(); start += 300) {
            var batch = titles.subList(start, Math.min(start + 300, titles.size()));
            mapper.selectObjs(new QueryWrapper<Question>().select("TRIM(title)").eq("user_id", 1)
                .eq("topic", topic).in("TRIM(title)", batch)).forEach(title -> existing.add(title.toString()));
        }
        return existing;
    }

    /** 保存用户校订后的题目和答案。 */
    @org.springframework.transaction.annotation.Transactional
    public Question update(long id,ParsedQuestion input) {
        var q=get(id); q.title=input.title(); q.standardAnswer=input.standardAnswer();
        q.subQuestions=cleanProbes(input.subQuestions()); q.updatedAt=java.time.LocalDateTime.now(java.time.ZoneOffset.UTC)
            .format(java.time.format.DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss"));
        mapper.updateById(q); return q;
    }
    /** 将预览题目转成可入库的实体。 */
    public void insert(String topic, ParsedQuestion p) {
        var q=new Question(); q.userId=1L; q.topic=topic; q.chapter=p.chapter()==null?"":p.chapter();
        q.source=p.source()==null || p.source().isBlank() ? (q.chapter.isBlank() ? topic : topic+" · "+q.chapter) : p.source(); q.title=p.title().strip(); q.standardAnswer=p.standardAnswer();
        q.subQuestions=cleanProbes(p.subQuestions()); q.imageCaptions=empty(p.imageCaptions()); q.companyTags=empty(p.companyTags());
        q.frequency=p.frequency()==null?1:p.frequency(); mapper.insert(q);
    }
    /** 入库和编辑统一清理追问中的空行与多余空白。 */
    private List<String> cleanProbes(List<String> list) {
        return empty(list).stream().filter(Objects::nonNull).map(String::strip).filter(text -> !text.isEmpty()).distinct().toList();
    }
    /** 统一未提供的列表字段。 */
    private List<String> empty(List<String> list) { return list==null?List.of():list; }
    /** 统计各专题题目及后续练习和复习数量。 */
    public List<Map<String,Object>> topics() {
        return mapper.selectMaps(new QueryWrapper<Question>().select("topic","COUNT(*) AS totalCount",
            "(SELECT COUNT(DISTINCT p.question_id) FROM practice_session p WHERE p.user_id=1 AND p.topic=question.topic) AS practicedCount",
            "(SELECT COUNT(*) FROM study_note n JOIN question q ON q.id=n.question_id WHERE n.user_id=1 AND q.topic=question.topic AND n.next_review_at<=CURRENT_TIMESTAMP) AS dueReviewCount")
            .eq("user_id",1).groupBy("topic").orderByAsc("topic"));
    }
}
