package com.interview.prep.domain;
import java.util.List;
import jakarta.validation.constraints.*;
public record ParsedQuestion(String chapter, String source,
    @NotBlank(message="题目不能为空") String title,
    @NotBlank(message="标准答案不能为空") String standardAnswer,
    List<String> subQuestions, List<String> imageCaptions, List<String> companyTags,
    @Min(value=1,message="频次至少为 1") Integer frequency) {
    /** 按专题和章节生成统一来源，忽略模型或客户端传入的来源。 */
    public ParsedQuestion withSource(String topic) {
        String name = chapter == null ? "" : chapter.strip();
        String label = name.isEmpty() ? topic : name.startsWith(topic) ? name : topic + " · " + name;
        return new ParsedQuestion(name, label, title, standardAnswer, subQuestions, imageCaptions, companyTags, frequency);
    }
}
