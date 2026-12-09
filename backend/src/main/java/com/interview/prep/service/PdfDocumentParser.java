package com.interview.prep.service;
import com.interview.prep.domain.ParsedQuestion;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.*;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.stereotype.Component;
import javax.imageio.ImageIO;
import java.nio.file.*;
import java.util.*;
import java.util.function.IntConsumer;
@Component
public class PdfDocumentParser implements DocumentParser {
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(PdfDocumentParser.class);
    private final DeepSeekClient llm;
    /** 注入 PDF 文本清洗客户端。 */
    public PdfDocumentParser(DeepSeekClient llm) { this.llm=llm; }
    /** 支持 PDF 文件。 */
    public boolean supports(String extension) { return extension.equals("pdf"); }
    private static final int MAIN_PAGES = 5;
    private static final int CONTEXT_PAGES = 2;

    /** 每批抽取五页内开始的题目，后两页只供补全跨页答案。 */
    public ParseResult parse(Path file,String topic,long taskId,IntConsumer progress) throws Exception {
        Path directory = Path.of("data/assets/images", Long.toString(taskId));
        Files.createDirectories(directory);
        List<ParsedQuestion> result = new ArrayList<>();
        List<String> failedPages = new ArrayList<>();
        Map<Integer,String> pages = new HashMap<>();
        try (PDDocument pdf = Loader.loadPDF(file.toFile())) {
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);
            String currentChapter = "";
            int consecutiveOutages = 0;
            int total = pdf.getNumberOfPages();
            for (int first = 1; first <= total; first += MAIN_PAGES) {
                int last = Math.min(first + MAIN_PAGES - 1, total);
                int contextEnd = Math.min(last + CONTEXT_PAGES, total);
                try {
                    StringBuilder chunk = new StringBuilder();
                    for (int page = first; page <= contextEnd; page++) {
                        if (!pages.containsKey(page)) {
                            pages.put(page, readPage(pdf, stripper, directory, taskId, page));
                        }
                        chunk.append(pages.get(page));
                    }
                    var batch = parseWindow(chunk.toString(), topic, first, last, currentChapter);
                    result.addAll(batch);
                    for (var question : batch) {
                        if (question.chapter() != null && !question.chapter().isBlank())
                            currentChapter = question.chapter().strip();
                    }
                    consecutiveOutages = 0;
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw interrupted;
                } catch (Exception failed) {
                    var failure = ModelFailure.from(failed);
                    String range = first + "–" + last + "（" + failure.reason() + "）";
                    failedPages.add(range);
                    log.warn("PDF 任务 {} 页段 {} 解析失败，异常类型 {}", taskId, range, failed.getClass().getSimpleName());
                    consecutiveOutages = failure.recovery() == ModelFailure.Recovery.RETRY_SERVICE ? consecutiveOutages + 1 : 0;
                    if (failure.stop() || consecutiveOutages >= 2) {
                        if (last < total) failedPages.add((last + 1) + "–" + total + "（已停止，未解析）");
                        if (result.isEmpty()) throw new IllegalArgumentException("解析失败页段：" + String.join("、", failedPages));
                        break;
                    }
                }
                for (int page = first; page <= last; page++) pages.remove(page);
                progress.accept(10 + 85 * last / total);
            }
        }
        return new ParseResult(result, failedPages);
    }

    /** 只重试当前切片一次，失败时指明页码及异常类别。 */
    private List<ParsedQuestion> parseWindow(String text, String topic, int first, int last, String currentChapter) throws Exception {
        for (int attempt = 1; ; attempt++) {
            try {
                return llm.parsePdf(text, topic, first, last, currentChapter);
            } catch (Exception e) {
                if (e instanceof InterruptedException interrupted) throw interrupted;
                if (attempt == 2 || !ModelFailure.from(e).retry()) throw e;
                Thread.sleep(2000);
            }
        }
    }

    /** 提取一页文本和图片，标记原文页码以便模型判断题目归属。 */
    private String readPage(PDDocument pdf, PDFTextStripper stripper, Path directory, long taskId, int page) throws Exception {
        stripper.setStartPage(page);
        stripper.setEndPage(page);
        StringBuilder text = new StringBuilder("\n第").append(page).append("页\n").append(stripper.getText(pdf));
        images(pdf.getPage(page - 1).getResources(), directory, taskId, page, new int[]{0}, new HashSet<>(), text);
        return text.toString();
    }

    /** 提取页面和嵌套表单内的大图，忽略小装饰图。 */
    private void images(PDResources resources,Path directory,long task,int page,int[] index,Set<Object> visited,StringBuilder text) throws Exception {
        if(resources==null || !visited.add(resources.getCOSObject())) return;
        for(var name:resources.getXObjectNames()) {
            var object=resources.getXObject(name);
            if(object instanceof PDImageXObject image && image.getWidth()>=80 && image.getHeight()>=80) {
                String filename="p"+page+"_"+(++index[0])+".png";
                var bitmap=image.getImage();
                if(isQrCode(bitmap)) continue;
                ImageIO.write(bitmap,"png",directory.resolve(filename).toFile());
                text.append("\n![原文图片](/static/images/").append(task).append('/').append(filename).append(")\n");
            } else if(object instanceof PDFormXObject form) images(form.getResources(),directory,task,page,index,visited,text);
        }
    }
    /** 识别二维码，避免将推广二维码当作知识图入库。 */
    private boolean isQrCode(java.awt.image.BufferedImage image) {
        var bitmap=new com.google.zxing.BinaryBitmap(new com.google.zxing.common.HybridBinarizer(new com.google.zxing.client.j2se.BufferedImageLuminanceSource(image)));
        try {
            new com.google.zxing.qrcode.QRCodeReader().decode(bitmap);
            return true;
        } catch(com.google.zxing.ReaderException e) { return false; }
    }
}
