package com.interview.prep;
import com.interview.prep.service.*;
import com.interview.prep.domain.ParsedQuestion;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.*;
import java.awt.image.BufferedImage;
import org.apache.pdfbox.pdmodel.*;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.pdmodel.font.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.assertj.core.api.Assertions.*;
class PdfDocumentParserTest {
    @TempDir Path temp;
    /** 验证 PDF 原图保留、二维码过滤和正文提取。 */
    @Test void extractsTextAndFiltersQr() throws Exception {
        Path file=temp.resolve("sample.pdf");
        var qr=new com.google.zxing.qrcode.QRCodeWriter().encode("https://example.com",com.google.zxing.BarcodeFormat.QR_CODE,160,160);
        var qrImage=com.google.zxing.client.j2se.MatrixToImageWriter.toBufferedImage(qr);
        try(var doc=new PDDocument()) {
            var page=new PDPage();doc.addPage(page);
            try(var content=new PDPageContentStream(doc,page)) {
                content.beginText();content.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA),12);content.newLineAtOffset(40,700);content.showText("1. What is JVM memory?");content.endText();
                content.drawImage(LosslessFactory.createFromImage(doc,new BufferedImage(120,120,BufferedImage.TYPE_INT_RGB)),40,400);
                content.drawImage(LosslessFactory.createFromImage(doc,qrImage),200,400);
            }
            doc.save(file.toFile());
        }
        var llm=mock(DeepSeekClient.class);
        when(llm.parsePdf(anyString(),eq("JVM"),eq(1),eq(1),eq(""))).thenAnswer(invocation->{
            String text=invocation.getArgument(0);
            assertThat(text).contains("What is JVM memory?");
            assertThat(text.split("原文图片",-1)).hasSize(2);
            return List.of(new ParsedQuestion("内存","JVM","问题","答案",List.of(),List.of(),List.of(),1));
        });
        assertThat(new PdfDocumentParser(llm).parse(file,"JVM",888888,p->{}).questions()).hasSize(1);
    }
    /** 鉴权或余额错误只请求一次，并指明未处理范围。 */
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(ints = {401, 402, 403, 404})
    void stopsOnConfigurationFailure(int status) throws Exception {
        Path file = temp.resolve("config.pdf");
        try (var doc = new PDDocument()) {
            for (int page = 0; page < 12; page++) doc.addPage(new PDPage());
            doc.save(file.toFile());
        }
        var llm = mock(DeepSeekClient.class);
        var failure = org.springframework.web.reactive.function.client.WebClientResponseException.create(
            status, "error", org.springframework.http.HttpHeaders.EMPTY, null, null);
        when(llm.parsePdf(anyString(), anyString(), anyInt(), anyInt(), anyString())).thenThrow(failure);
        assertThatThrownBy(() -> new PdfDocumentParser(llm).parse(file, "JVM", 888890, progress -> {}))
            .hasMessageContaining("HTTP " + status).hasMessageContaining("6–12（已停止，未解析）");
        verify(llm).parsePdf(anyString(), eq("JVM"), eq(1), eq(5), eq(""));
        verifyNoMoreInteractions(llm);
    }

    /** 验证 12 页资料的三段归属范围、重叠页和末段边界。 */
    @Test void assignsEachQuestionToOneWindow() throws Exception {
        Path file = temp.resolve("windows.pdf");
        try (var doc = new PDDocument()) {
            for (int page = 1; page <= 12; page++) doc.addPage(new PDPage());
            doc.save(file.toFile());
        }
        var llm = mock(DeepSeekClient.class);
        var parser = new PdfDocumentParser(llm);
        when(llm.parsePdf(anyString(), eq("JVM"), eq(6), eq(10), eq("运行时内存"))).thenThrow(new IllegalArgumentException());
        var sample = new ParsedQuestion("", "", "内存", "堆", List.of(), List.of(), List.of(), 1);
        var chapter = new ParsedQuestion(" 运行时内存 ", "", "内存分区", "堆和栈", List.of(), List.of(), List.of(), 1);
        when(llm.parsePdf(anyString(), eq("JVM"), eq(1), eq(5), eq(""))).thenReturn(List.of(chapter, sample));
        when(llm.parsePdf(anyString(), eq("JVM"), eq(11), eq(12), eq("运行时内存"))).thenReturn(List.of(sample));
        var result = parser.parse(file, "JVM", 888889, progress -> {});
        assertThat(result.failedPages()).containsExactly("6–10（资料或模型返回格式有误）");
        assertThat(result.questions()).hasSize(3);
        var order = inOrder(llm);
        order.verify(llm).parsePdf(argThat(text -> text.contains("第7页") && !text.contains("第8页")), eq("JVM"), eq(1), eq(5), eq(""));
        order.verify(llm).parsePdf(argThat(text -> text.startsWith("\n第6页") && text.contains("第12页")), eq("JVM"), eq(6), eq(10), eq("运行时内存"));
        order.verify(llm).parsePdf(argThat(text -> text.startsWith("\n第11页") && text.contains("第12页")), eq("JVM"), eq(11), eq(12), eq("运行时内存"));
        order.verifyNoMoreInteractions();
    }
}
