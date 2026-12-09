package com.interview.prep.service;
import com.interview.prep.domain.ParsedQuestion;
import com.vladsch.flexmark.parser.Parser;
import com.vladsch.flexmark.ast.Heading;
import org.springframework.stereotype.Component;
import java.nio.file.*;
import java.util.*;
import java.util.function.IntConsumer;
@Component
public class MarkdownDocumentParser implements DocumentParser {
    private final DeepSeekClient llm;
    /** 注入用于抽取子问题的模型客户端。 */
    public MarkdownDocumentParser(DeepSeekClient llm) { this.llm=llm; }
    /** 支持 Markdown 文件。 */
    public boolean supports(String extension) { return extension.equals("md"); }
    /** 使用标题定位资料结构，再由模型整理主问题和子问题。 */
    public ParseResult parse(Path file,String topic,long taskId,IntConsumer progress) throws Exception {
        String text=Files.readString(file); var document=Parser.builder().build().parse(text);
        List<Integer> boundaries=new ArrayList<>(); boundaries.add(0);
        for(var node=document.getFirstChild();node!=null;node=node.getNext())
            if(node instanceof Heading h && h.getLevel()<=2 && h.getStartOffset()>0) boundaries.add(h.getStartOffset());
        boundaries.add(text.length()); List<ParsedQuestion> result=new ArrayList<>(); StringBuilder chunk=new StringBuilder();
        for(int i=1;i<boundaries.size();i++) {
            String section=text.substring(boundaries.get(i-1),boundaries.get(i));
            if(chunk.length()+section.length()>10000 && !chunk.isEmpty()) { result.addAll(llm.parse(chunk.toString(),topic)); chunk.setLength(0); }
            for(int offset=0;offset<section.length();offset+=10000) {
                String part=section.substring(offset,Math.min(offset+10000,section.length()));
                if(part.length()==10000) result.addAll(llm.parse(part,topic)); else chunk.append(part);
            }
            progress.accept(10+70*i/(boundaries.size()-1));
        }
        if(!chunk.isEmpty()) result.addAll(llm.parse(chunk.toString(),topic)); return new ParseResult(result, List.of());
    }
}
