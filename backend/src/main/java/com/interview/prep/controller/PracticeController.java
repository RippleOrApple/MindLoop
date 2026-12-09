package com.interview.prep.controller;

import com.interview.prep.common.Result;
import com.interview.prep.service.PracticeService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Flux;

import java.util.Map;

@RestController
@RequestMapping("/api/v1/practice")
public class PracticeController {
    private final PracticeService service;

    /** 注入练习服务。 */
    public PracticeController(PracticeService service) {
        this.service = service;
    }

    public record EvaluateRequest(@Positive(message="请选择题目") long questionId,
        @NotBlank(message="请选择练习模式") String mode,
        @NotBlank(message="请填写答案") String userAnswer) {}

    public record ChatRequest(@NotBlank(message="请选择对话模式") String chatMode,
        @NotBlank(message="请填写消息") String message) {}

    /** 提交首次作答并返回评分。 */
    @PostMapping("/evaluate")
    public Result<?> evaluate(@Valid @RequestBody EvaluateRequest input) throws Exception {
        return Result.ok(service.evaluate(input.questionId(), input.mode(), input.userAnswer()));
    }

    /** 返回一次练习及其对话。 */
    @GetMapping("/sessions/{id}")
    public Result<?> history(@PathVariable long id) throws Exception {
        return Result.ok(service.history(id));
    }

    /** 流式返回面试官或导师的回复。 */
    @PostMapping(value="/sessions/{id}/chat", produces=MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<Map<String,Object>>> chat(@PathVariable long id, @Valid @RequestBody ChatRequest input) {
        return service.chat(id, input.chatMode(), input.message());
    }
}
