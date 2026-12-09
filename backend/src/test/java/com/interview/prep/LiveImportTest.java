package com.interview.prep;
import com.interview.prep.service.*;
import org.junit.jupiter.api.*;
import java.nio.file.*;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import static org.assertj.core.api.Assertions.*;
@org.springframework.boot.test.context.SpringBootTest(properties="spring.datasource.url=jdbc:sqlite:./target/live-test.db")
class LiveImportTest {
    @org.springframework.beans.factory.annotation.Autowired DeepSeekClient llm;
    /** 显式启用时，用 JVM 资料的少量正文检查真实模型解析。 */
    @Test @org.junit.jupiter.api.condition.EnabledIfSystemProperty(named="live",matches="true")
    void liveJvmSample() throws Exception {
        Path source=Files.list(Path.of("../resource")).filter(p->p.getFileName().toString().contains("JVM")).findFirst().orElseThrow();
        Path sample=Path.of("target/jvm-sample.pdf");
        try(var original=Loader.loadPDF(source.toFile());var output=new PDDocument()) {
            PDFTextStripper stripper=new PDFTextStripper();
            int start=0;
            for(int i=0;i<Math.min(30,original.getNumberOfPages());i++) {
                stripper.setStartPage(i+1);stripper.setEndPage(i+1);
                String text=stripper.getText(original);
                if(text.contains("什么是") && text.contains("JVM") && text.length()>100) { start=i;break; }
            }
            for(int i=start;i<Math.min(start+2,original.getNumberOfPages());i++) output.importPage(original.getPage(i));
            output.save(sample.toFile());
        }
        var parser=new PdfDocumentParser(llm);
        var parsed=parser.parse(sample,"JVM",999999,p->{}).questions();
        assertThat(parsed).isNotEmpty(); assertThat(parsed).allSatisfy(q->{assertThat(q.title()).isNotBlank();assertThat(q.standardAnswer()).isNotBlank();});
        Files.writeString(Path.of("target/JVM解析样例.json"),new com.fasterxml.jackson.databind.ObjectMapper().writerWithDefaultPrettyPrinter().writeValueAsString(parsed));
    }
}
