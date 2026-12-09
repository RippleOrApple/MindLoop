package com.interview.prep.domain;
import java.util.List;
import jakarta.validation.constraints.*;
public record ParsedQuestion(String chapter, String source,
    @NotBlank(message="题目不能为空") String title,
    @NotBlank(message="标准答案不能为空") String standardAnswer,
    List<String> subQuestions, List<String> imageCaptions, List<String> companyTags,
    @Min(value=1,message="频次至少为 1") Integer frequency) {}
