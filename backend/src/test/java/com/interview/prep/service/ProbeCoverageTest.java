package com.interview.prep.service;

import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.assertj.core.api.Assertions.assertThat;

class ProbeCoverageTest {
    private final ProbeCoverage coverage = new ProbeCoverage(List.of("甲", "乙"), new HashSet<>());

    /** 分片返回的非标准编号标记只消费有效编号，不打断正文。 */
    @Test void acceptsLooseSeparators() {
        assertThat(coverage.body("[")).isEmpty();
        assertThat(coverage.body("[0，999999999999999999999，1,]")).isEmpty();
        assertThat(coverage.body("] 正文")).isEqualTo("正文");
        assertThat(coverage.remaining()).isZero();
    }

    /** 汉字占位表示本轮未声明任何编号。 */
    @Test void acceptsPlaceholder() {
        assertThat(coverage.body("[[无]]正文")).isEqualTo("正文");
        assertThat(coverage.remaining()).isEqualTo(2);
    }

    /** 换行和长度上限均导致未闭合前缀原样输出。 */
    @ParameterizedTest @ValueSource(booleans = {true, false})
    void releasesUnclosedPrefix(boolean newline) {
        String start = " [[0";
        String tail = newline ? "\n" : "字".repeat(65 - start.length());
        assertThat(coverage.body(start)).isEmpty();
        assertThat(coverage.body(tail)).isEqualTo(start + tail);
        assertThat(coverage.body("]] 后文")).isEqualTo("]] 后文");
        assertThat(coverage.remaining()).isEqualTo(2);
    }

    /** 短回复在结束时也不会丢失未闭合的两个方括号。 */
    @Test void flushesAtEndOfStream() {
        assertThat(coverage.body("[[")).isEmpty();
        assertThat(coverage.finish()).isEqualTo("[[");
        assertThat(coverage.finish()).isEmpty();
    }
}
