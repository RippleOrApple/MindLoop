package com.interview.prep.controller;
import com.interview.prep.common.Result;
import com.interview.prep.domain.ParsedQuestion;
import com.interview.prep.service.ImportService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import java.util.*;
@RestController
@RequestMapping("/api/v1/imports")
public class ImportController {
    private final ImportService service;
    /** 注入资料导入服务。 */
    public ImportController(ImportService service) { this.service=service; }
    public record ConfirmRequest(@NotEmpty(message="至少保留一道题目") List<@Valid ParsedQuestion> questions) {}
    /** 上传资料并返回异步任务编号。 */
    @PostMapping("/upload") public Result<?> upload(@RequestParam MultipartFile file,@RequestParam String topic) throws Exception { return Result.ok(Map.of("taskId",service.upload(file,topic))); }
    /** 查看任务进度和预览。 */
    @GetMapping("/{id}") public Result<?> get(@PathVariable long id) throws Exception { return Result.ok(service.get(id)); }
    /** 将人工校对后的题目确认入库。 */
    @PostMapping("/{id}/confirm") public Result<?> confirm(@PathVariable long id,@Valid @RequestBody ConfirmRequest request) { return Result.ok(Map.of("importedCount",service.confirm(id,request.questions()))); }
}
