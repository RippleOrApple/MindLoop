package com.interview.prep.controller;

import com.interview.prep.common.Result;
import com.interview.prep.service.NoteService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/notes/by-question/{qid}")
public class NoteController {
    private final NoteService notes;

    /** 注入笔记服务。 */
    public NoteController(NoteService notes) { this.notes = notes; }

    public record NoteInput(@NotNull(message="缺少笔记内容") String knowledgePoints) {}
    public record Snippet(@NotBlank(message="笔记内容不能为空") String snippet) {}

    /** 查询当前题的笔记及下次复习时间。 */
    @GetMapping
    public Result<?> get(@PathVariable long qid) { return Result.ok(notes.get(qid)); }

    /** 创建或更新 Markdown 笔记。 */
    @PutMapping
    public Result<?> save(@PathVariable long qid, @Valid @RequestBody NoteInput input) {
        return Result.ok(notes.save(qid, input.knowledgePoints()));
    }

    /** 追加一个漏答要点或对话片段。 */
    @PostMapping("/append")
    public Result<?> append(@PathVariable long qid, @Valid @RequestBody Snippet input) {
        return Result.ok(notes.append(qid, input.snippet()));
    }
}
