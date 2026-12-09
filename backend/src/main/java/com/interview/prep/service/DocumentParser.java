package com.interview.prep.service;
import com.interview.prep.domain.ParsedQuestion;
import java.nio.file.Path;
import java.util.List;
import java.util.function.IntConsumer;
public interface DocumentParser {
    record ParseResult(List<ParsedQuestion> questions, List<String> failedPages) {}

    /** 判断是否能解析指定扩展名。 */
    boolean supports(String extension);
    /** 解析资料并报告进度，返回待人工校对的题目。 */
    ParseResult parse(Path file,String topic,long taskId,IntConsumer progress) throws Exception;
}
