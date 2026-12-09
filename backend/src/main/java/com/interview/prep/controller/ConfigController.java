package com.interview.prep.controller;

import com.interview.prep.common.Result;
import com.interview.prep.service.ModelSettings;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/config")
public class ConfigController {
    private final ModelSettings settings;

    /** 注入模型设置服务。 */
    public ConfigController(ModelSettings settings) { this.settings = settings; }

    public record Input(@NotBlank(message="请输入接口地址") String llmBaseUrl,
        @NotBlank(message="请输入模型名称") String llmModel, @NotBlank(message="请选择风格") String interviewerStyle,
        String apiKey, boolean clearApiKey) {}

    /** 返回设置与密钥是否已配置。 */
    @GetMapping public Result<?> get() throws Exception { return Result.ok(settings.view()); }

    /** 保存设置，返回更新后的公开字段。 */
    @PutMapping public Result<?> put(@Valid @RequestBody Input input) throws Exception {
        return Result.ok(settings.update(input.llmBaseUrl(),input.llmModel(),input.interviewerStyle(),input.apiKey(),input.clearApiKey()));
    }
}
