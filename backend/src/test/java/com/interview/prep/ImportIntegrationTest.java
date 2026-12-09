package com.interview.prep;
import com.interview.prep.service.*;
import com.interview.prep.domain.*;
import com.interview.prep.mapper.*;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.mock.web.MockMultipartFile;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.assertj.core.api.Assertions.*;
@SpringBootTest(properties={"spring.datasource.url=jdbc:sqlite:./target/test.db","mindloop.master-key-file=target/test-master.key"})
@org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc
class ImportIntegrationTest {
    @Autowired org.springframework.test.web.servlet.MockMvc http;
    @Autowired ImportService imports;
    @Autowired NoteService notes;
    @Autowired PracticeService practiceService;
    @Autowired ModelSettings modelSettings;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;
    @Autowired org.springframework.transaction.support.TransactionTemplate transaction;
    @Autowired com.fasterxml.jackson.databind.ObjectMapper json;
    @Autowired QuestionService questions;
    @Autowired QuestionMapper questionMapper;
    @Autowired ImportTaskMapper taskMapper;
    @MockitoBean DeepSeekClient llm;
    /** 每个测试清空业务数据，使用稳定的模型返回。 */
    @BeforeEach void setup() throws Exception {
        questionMapper.delete(new QueryWrapper<>());taskMapper.delete(new QueryWrapper<>());
        jdbc.update("DELETE FROM user_config");
        when(llm.parse(anyString(),anyString())).thenReturn(List.of(candidate()));
    }
    /** 构造包含中文、代码块和子问题的候选题。 */
    private ParsedQuestion candidate() { return new ParsedQuestion("内存管理","JVM · 内存管理","JVM 有哪些内存区域？","堆和栈\n```java\nint a = 1;\n```",List.of(" 哪些区域线程共享？ ", "", " "),List.of(),List.of("字节"),1); }
    /** 验证上传、预览、确认、题库查询、编辑及重复确认。 */
    @Test void importLifecycle() throws Exception {
        long id=imports.upload(new MockMultipartFile("file","JVM.md","text/markdown","# JVM\n## 1. 内存区域\n堆和栈".getBytes(StandardCharsets.UTF_8)),"JVM");
        await(id,"READY"); assertThat(imports.get(id).get("previewQuestions").toString()).contains("内存区域");
        assertThat(imports.confirm(id,List.of(candidate(),candidate())))
            .containsEntry("importedCount",1).containsEntry("duplicateTitles",List.of(candidate().title()));
        assertThatThrownBy(()->imports.confirm(id,List.of(candidate()))).isInstanceOf(IllegalArgumentException.class);
        var page=questions.list("JVM","内存",1,20); assertThat(page.get("total")).isEqualTo(1L);
        var q=questionMapper.selectList(null).get(0); assertThat(q.subQuestions).containsExactly("哪些区域线程共享？");
        questions.update(q.id,new ParsedQuestion(null,null,"更新问题","更新答案",List.of(" 新追问 ", " "),null,null,null));
        assertThat(questions.get(q.id).subQuestions).containsExactly("新追问");
        assertThat(questions.get(q.id).standardAnswer).isEqualTo("更新答案");
        assertThat(questions.topics()).hasSize(1);
        notes.save(q.id, "笔记");
        http.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete("/api/v1/questions/" + q.id))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.code").value(0));
        assertThat(questions.topics()).isEmpty();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM study_note WHERE question_id=?", Integer.class, q.id)).isZero();
    }
    /** 验证 PDF 失败页段随任务保存，其他页可预览且会跳过旧题。 */
    @Test void partialPdfImport() throws Exception {
        byte[] bytes;
        try (var pdf = new org.apache.pdfbox.pdmodel.PDDocument(); var out = new java.io.ByteArrayOutputStream()) {
            for (int page = 0; page < 7; page++) pdf.addPage(new org.apache.pdfbox.pdmodel.PDPage());
            pdf.save(out);
            bytes = out.toByteArray();
        }
        questions.insert("JVM", candidate());
        when(llm.parsePdf(anyString(), eq("JVM"), eq(1), eq(5), eq(""))).thenThrow(new IllegalArgumentException());
        when(llm.parsePdf(anyString(), eq("JVM"), eq(6), eq(7), eq(""))).thenReturn(List.of(candidate()));
        var file = new MockMultipartFile("file","模拟.pdf","application/pdf",bytes);
        long id = imports.upload(file,"JVM");
        await(id,"READY");
        assertThat(imports.get(id)).containsEntry("duplicateTitles", Set.of(candidate().title()));
        assertThat(imports.get(id).get("errorMessage").toString()).contains("1–5");
        assertThat(imports.confirm(id,List.of(candidate()))).containsEntry("importedCount", 0);
        assertThat(imports.get(id)).containsEntry("status", "READY");

        when(llm.parsePdf(anyString(), eq("JVM"), eq(6), eq(7), eq(""))).thenThrow(new IllegalArgumentException());
        long failed = imports.upload(file,"JVM");
        await(failed,"FAILED");
        assertThat(imports.get(failed).get("errorMessage").toString()).contains("1–5", "6–7");
    }

    /** 校对预览与确认入库统一清理章节并生成来源。 */
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({
        "' 内存管理 ',内存管理,JVM · 内存管理", "'   ','',JVM", ",'',JVM", "JVM · 调优,JVM · 调优,JVM · 调优"
    })
    void normalizesPreviewAndStoredSource(String chapter, String cleaned, String source) throws Exception {
        var input = new ParsedQuestion(chapter, "模型拼接的来源", "内存问题", "答案", List.of(), List.of(), List.of(), 1);
        when(llm.parse(anyString(), anyString())).thenReturn(List.of(input));
        var file = new MockMultipartFile("file", "内存.md", "text/plain", "# 内存问题".getBytes(StandardCharsets.UTF_8));
        long id = imports.upload(file, "JVM");
        await(id, "READY");
        var preview = json.valueToTree(imports.get(id).get("previewQuestions")).get(0);
        assertThat(preview.path("chapter").asText()).isEqualTo(cleaned);
        assertThat(preview.path("source").asText()).isEqualTo(source);
        imports.confirm(id, List.of(input));
        var saved = questionMapper.selectList(null).get(0);
        assertThat(saved.chapter).isEqualTo(cleaned);
        assertThat(saved.source).isEqualTo(source);
    }

    /** 验证模型异常可通过任务状态查询。 */
    @Test void modelFailure() throws Exception {
        when(llm.parse(anyString(),anyString())).thenThrow(new IllegalStateException("模型不可用"));
        long id=imports.upload(new MockMultipartFile("file","a.md","text/plain","# 内容".getBytes(StandardCharsets.UTF_8)),"JVM");
        await(id,"FAILED");assertThat(imports.get(id).get("errorMessage")).isNotNull();
        assertThatThrownBy(()->imports.confirm(id,List.of(candidate()))).isInstanceOf(IllegalArgumentException.class);
    }
    /** 验证不支持的文件和无效分页被拒绝。 */
    @Test void invalidInput() {
        assertThatThrownBy(()->imports.upload(new MockMultipartFile("file","a.exe","text/plain",new byte[]{1}),"JVM")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(()->questions.list(null,null,0,20)).isInstanceOf(IllegalArgumentException.class);
    }
    /** 验证 HTTP 响应格式与请求体中文校验。 */
    @Test void httpValidation() throws Exception {
        http.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/v1/questions"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.code").value(0));
        http.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/imports/1/confirm")
            .contentType("application/json").content("{\"questions\":[]}"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isBadRequest());
    }
    /** 验证抽题隐藏答案、评分入库、逐轮追问和解惑记录。 */
    @Test void practiceLifecycle() throws Exception {
        var practice = new PracticeService(questions, llm, jdbc, transaction, json, notes, false);
        questions.insert("JVM", new ParsedQuestion("", "JVM", "什么是 JVM？", "Java 虚拟机",
            List.of("字节码是什么？", "JIT 有什么作用？"), List.of(), List.of(), 1));
        var next = questions.next("TOPIC", "JVM", List.of(), false);
        assertThat(next).doesNotContainKey("standardAnswer");
        long questionId = ((Number) next.get("id")).longValue();
        assertThat(questions.next("RANDOM", null, List.of(questionId), false)).isNull();
        when(llm.grade(anyString(), eq("可以运行字节码"))).thenReturn(new DeepSeekClient.Grade(
            80, List.of("字节码"), List.of("运行时结构"), "回答准确", "即时编译在这里扮演什么角色?", List.of(1)));
        when(llm.streamChat(anyList(), eq(true))).thenReturn(reactor.core.publisher.Flux.just("[", "[0]", "]字节码怎么理解?"));
        when(llm.streamChat(anyList(), eq(false))).thenReturn(reactor.core.publisher.Flux.just("导师讲解。"));
        var grade = practice.evaluate(questionId, "TOPIC", "可以运行字节码");
        long session = ((Number) grade.get("sessionId")).longValue();
        assertThat(grade.get("nextProbeQuestion")).isEqualTo("即时编译在这里扮演什么角色?");
        assertThat(grade).containsEntry("remainingSubQuestions", 1L);
        var events = practice.chat(session, "INTERVIEWER", "编译产物").collectList().block();
        assertThat(events).extracting(org.springframework.http.codec.ServerSentEvent::event)
            .containsExactly("delta", "done");
        assertThat(events.get(0).data()).containsEntry("content", "字节码怎么理解?");
        assertThat(events.get(1).data()).containsEntry("remainingSubQuestions", 0L);
        verify(llm).streamChat(argThat(prompt -> prompt.get(0).get("content").contains("候选追问：\n[0] 字节码是什么？")
            && prompt.stream().anyMatch(row -> row.get("content").contains("可以运行字节码"))), eq(true));
        var tutor = practice.chat(session, "TUTOR", "请举例").collectList().block();
        verify(llm).streamChat(argThat(prompt -> prompt.stream().anyMatch(row -> row.get("content").equals("[面试官]字节码怎么理解?"))
            && prompt.stream().anyMatch(row -> row.get("content").equals("[学员]编译产物"))), eq(false));
        assertThat(tutor.get(1).data()).containsEntry("remainingSubQuestions", 0L);
        assertThat(tutor).extracting(org.springframework.http.codec.ServerSentEvent::event).containsExactly("delta", "done");
        assertThat((List<?>) practice.history(session).get("messages")).hasSize(5);
        when(llm.streamChat(anyList(), anyBoolean())).thenReturn(reactor.core.publisher.Flux.error(new IllegalStateException()));
        var failed = practice.chat(session, "INTERVIEWER", "重试前的答案").collectList().block();
        assertThat(failed).extracting(org.springframework.http.codec.ServerSentEvent::event).containsExactly("error");
        assertThat((List<?>) practice.history(session).get("messages")).hasSize(5);
    }
    /** 验证笔记改动、到期抽题、评分调度和历史统计相互衔接。 */
    @Test void recallAndStats() throws Exception {
        questions.insert("JVM", candidate());
        long id = questionMapper.selectList(null).get(0).id;
        assertThat(questions.next("RECALL", null, List.of(), false)).isNull();
        notes.save(id, "堆在线程之间共享");
        assertThat(notes.append(id, "虚拟机栈是线程私有的")).containsEntry("knowledgePoints", "堆在线程之间共享\n\n- 虚拟机栈是线程私有的");
        assertThat(questions.next("RECALL", null, List.of(), false)).containsEntry("id", id);
        when(llm.grade(anyString(), anyString())).thenReturn(new DeepSeekClient.Grade(92,List.of(),List.of(),"准确","", List.of()));
        practiceService.evaluate(id, "RECALL", "回答");
        assertThat(notes.get(id)).containsEntry("lastScore", 92).containsEntry("intervalDays", 1).containsEntry("repetitions", 1);
        assertThat(questions.next("RECALL", null, List.of(), false)).isNull();
        assertThat(questions.next("RECALL", null, List.of(), true)).containsEntry("id", id);
        var stats = new com.interview.prep.controller.StatsController(jdbc);
        assertThat(stats.overview(7).data().toString()).contains("totalCount=1","dueReviewCount=0");
        assertThat(((List<?>) stats.trend(7,"JVM").data())).hasSize(7);
        assertThat(stats.topics().data().toString()).contains("masteryRate=100");
        assertThat(stats.history("JVM","RECALL",90,100,1,20).data().toString()).contains("total=1");
        when(llm.grade(anyString(), anyString())).thenReturn(new DeepSeekClient.Grade(65,List.of(),List.of(),"待补充","", List.of()));
        practiceService.evaluate(id, "RANDOM", "回答");
        assertThat(notes.get(id)).containsEntry("lastScore", 65).containsEntry("repetitions", 0);
        assertThat(stats.topics().data().toString()).contains("masteryRate=0");
    }

    /** 验证密钥以密文保存，切换地址时不会沿用旧密钥。 */
    @Test void protectsModelSettings() throws Exception {
        String secret = "示例密钥-仅用于测试";
        var saved = modelSettings.update("https://example.invalid/v1","模型","friendly",secret,false);
        assertThat(saved.hasApiKey()).isTrue();
        String encrypted = jdbc.queryForObject("SELECT api_key_cipher FROM user_config WHERE user_id=1",String.class);
        assertThat(encrypted).startsWith("v1:").doesNotContain(secret);
        assertThat(json.writeValueAsString(saved)).doesNotContain(secret, encrypted);
        assertThat(modelSettings.update("https://elsewhere.invalid/v1","模型","deep","",false).hasApiKey()).isFalse();
        assertThatThrownBy(() -> modelSettings.update("http://example.invalid/v1","模型","strict","",false))
            .isInstanceOf(IllegalArgumentException.class);
    }
    /** 等待异步任务完成，超时则报告当前任务状态。 */
    private void await(long id,String expected) throws Exception {
        for(int i=0;i<100;i++) { if(expected.equals(imports.get(id).get("status"))) return;Thread.sleep(50); }
        fail("任务未达到预期状态："+imports.get(id));
    }
}
