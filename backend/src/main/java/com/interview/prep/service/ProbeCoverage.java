package com.interview.prep.service;

import java.text.Normalizer;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/** 管理本轮候选编号，并从流式回复中剥离覆盖标记。 */
final class ProbeCoverage {
    private final List<String> candidates;
    final Set<String> covered;
    private final StringBuilder prefix = new StringBuilder();
    private boolean readingPrefix = true;

    /** 从当前题目中排除会话已覆盖的追问。 */
    ProbeCoverage(List<String> probes, Set<String> covered) {
        this.covered = covered;
        this.candidates = probes.stream().filter(p -> !covered.contains(p)).toList();
    }

    /** 给模型提供本轮有效的候选编号。 */
    String numbered() {
        return IntStream.range(0, candidates.size()).mapToObj(i -> "[" + i + "] " + candidates.get(i))
            .collect(Collectors.joining("\n"));
    }

    /** 将模型声明的编号转换为题目原文，越界编号不计入。 */
    void mark(Integer id) {
        if (id != null && id >= 0 && id < candidates.size()) covered.add(candidates.get(id));
    }

    /** 兼容无编号的旧消息，忽略全半角、大小写、标点和空格。 */
    void infer(String reply) {
        String text = normalize(reply);
        for (String probe : candidates) {
            String key = normalize(probe);
            if (!key.isEmpty() && text.contains(key)) covered.add(probe);
        }
    }

    /** 统一旧追问文本的标点与字符宽度。 */
    private static String normalize(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT)
            .replaceAll("[\\p{P}\\p{Z}\\s]+", "");
    }

    /** 跨 token 读取一次 [[编号列表]]，其余正文直接转发。 */
    String body(String token) {
        if (!readingPrefix) return token;
        prefix.append(token);
        String value = prefix.toString().stripLeading();
        if (value.isEmpty() || value.equals("[")) return "";
        if (value.startsWith("[[")) {
            int end = value.indexOf("]]", 2);
            if (end < 0 && value.length() < 4096) return "";
            if (end < 0) throw new IllegalStateException("追问编号格式无效");
            String numbers = value.substring(2, end).strip();
            if (!numbers.isEmpty()) {
                for (String number : numbers.split(",")) mark(Integer.valueOf(number.strip()));
            }
            value = value.substring(end + 2).stripLeading();
        } else {
            value = prefix.toString();
        }
        readingPrefix = false;
        prefix.setLength(0);
        return value;
    }

    /** 计算本轮结束后仍未覆盖的题数。 */
    long remaining() {
        return candidates.stream().filter(p -> !covered.contains(p)).count();
    }
}
