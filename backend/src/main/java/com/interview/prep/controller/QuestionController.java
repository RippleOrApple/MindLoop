package com.interview.prep.controller;
import com.interview.prep.service.QuestionService;
import com.interview.prep.domain.ParsedQuestion;
import com.interview.prep.common.Result;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;
@RestController
@RequestMapping("/api/v1/questions")
public class QuestionController {
    private final QuestionService service;
    /** 注入题库服务。 */
    public QuestionController(QuestionService service) { this.service=service; }
    /** 分页检索题库。 */
    @GetMapping public Result<?> list(@RequestParam(required=false) String topic,@RequestParam(required=false) String keyword,
        @RequestParam(defaultValue="1") int page,@RequestParam(defaultValue="20") int size) { return Result.ok(service.list(topic,keyword,page,size)); }
    /** 获取专题统计。 */
    @GetMapping("/topics") public Result<?> topics() { return Result.ok(service.topics()); }
    /** 返回下一道题的卡片信息，答案通过详情接口单独查看。 */
    @GetMapping("/next")
    public Result<?> next(@RequestParam(defaultValue="RANDOM") String mode,
        @RequestParam(required=false) String topic,
        @RequestParam(required=false) java.util.List<Long> excludeIds,
        @RequestParam(defaultValue="false") boolean early) {
        return Result.ok(service.next(mode, topic, excludeIds, early));
    }

    /** 查看题目详情。 */
    @GetMapping("/{id}") public Result<?> get(@PathVariable long id) { return Result.ok(service.get(id)); }
    /** 删除题目及其练习记录。 */
    @DeleteMapping("/{id}") public Result<?> delete(@PathVariable long id) {
        service.delete(id);
        return Result.ok(null);
    }
    /** 修改题目与标准答案。 */
    @PutMapping("/{id}") public Result<?> update(@PathVariable long id,@Valid @RequestBody ParsedQuestion input) { return Result.ok(service.update(id,input)); }
}
