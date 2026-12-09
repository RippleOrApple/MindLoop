package com.interview.prep.service;

import java.text.Normalizer;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/** 管理本轮候选编号，并从流式回复中剥离覆盖标记。 */
final class ProbeCoverage {
    private static final Pattern NUMBER = Pattern.compile("\\d+");
    private static final int PREFIX_LIMIT = 64;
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
        String raw = prefix.toString();
        String value = raw.stripLeading();
        int end = raw.indexOf("]]");
        int newline = raw.indexOf('\n');
        if (value.startsWith("[[") && end >= 0 && end + 2 <= PREFIX_LIMIT && (newline < 0 || end < newline)) {
            var numbers = NUMBER.matcher(raw.substring(raw.indexOf("[[") + 2, end));
            while (numbers.find()) {
                try { mark(Integer.parseInt(numbers.group())); }
                catch (NumberFormatException ignored) { /* 超出整数范围的编号不对应任何候选。 */ }
            }
            finish();
            return raw.substring(end + 2).stripLeading();
        }
        if (raw.length() <= PREFIX_LIMIT && newline < 0 && (value.isEmpty() || value.equals("[") || value.startsWith("[["))) return "";
        return finish();
    }

    /** 未读到完整标记时，把缓存原样交还给正文。 */
    String finish() {
        String text = prefix.toString();
        readingPrefix = false;
        prefix.setLength(0);
        return text;
    }

    /** 计算本轮结束后仍未覆盖的题数。 */
    long remaining() {
        return candidates.stream().filter(p -> !covered.contains(p)).count();
    }
}
