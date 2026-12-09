package com.interview.prep.service;
import com.interview.prep.domain.*;
import com.interview.prep.mapper.ImportTaskMapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import org.springframework.stereotype.Service;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import java.nio.file.*;
import java.util.*;
@Service
public class ImportService {
    private final ImportTaskMapper mapper; private final QuestionService questions;
    private final List<DocumentParser> parsers; private final ThreadPoolTaskExecutor executor; private final ObjectMapper json;
    /** 注入导入所需的数据访问、解析器和任务线程。 */
    public ImportService(ImportTaskMapper mapper,QuestionService questions,List<DocumentParser> parsers,ThreadPoolTaskExecutor executor,ObjectMapper json) {
        this.mapper=mapper;this.questions=questions;this.parsers=parsers;this.executor=executor;this.json=json;
    }
    /** 将上次关闭时中断的任务标记失败，便于用户重新上传。 */
    @PostConstruct public void recover() {
        mapper.update(null,new UpdateWrapper<ImportTask>().setSql("updated_at=CURRENT_TIMESTAMP").in("status",List.of("PENDING","PARSING")).set("status","FAILED").set("error_message","服务重启导致解析中断，请重新上传"));
    }
    /** 保存上传资料，创建任务后异步解析。 */
    public long upload(MultipartFile file,String topic) throws Exception {
        if(topic==null || topic.isBlank() || file.isEmpty()) throw new IllegalArgumentException("请选择资料并填写专题");
        String name=Objects.requireNonNullElse(file.getOriginalFilename(),"").replace('\\','/'); name=name.substring(name.lastIndexOf('/')+1);
        String ext=name.substring(name.lastIndexOf('.')+1).toLowerCase(Locale.ROOT);
        var parser=parsers.stream().filter(p->p.supports(ext)).findFirst().orElseThrow(()->new IllegalArgumentException("仅支持 MD 和 PDF 文件"));
        var task=new ImportTask(); task.userId=1L;task.fileName=name;task.fileType=ext.toUpperCase(Locale.ROOT);task.topic=topic.trim();task.status="PENDING";task.progress=0;
        mapper.insert(task);
        try {
            Path dir=Path.of("data/uploads"); Files.createDirectories(dir); Path saved=dir.resolve(task.id+"."+ext); file.transferTo(saved);
            executor.execute(()->parse(task,saved,parser));
        } catch(Exception e) { fail(task.id,"资料保存失败或导入队列已满，请稍后重试"); throw new IllegalArgumentException("创建导入任务失败，请稍后重试"); }
        return task.id;
    }
    /** 执行解析并把预览写入任务，失败信息不包含模型密钥。 */
    private void parse(ImportTask task,Path path,DocumentParser parser) {
        try {
            mapper.update(null,new UpdateWrapper<ImportTask>().setSql("updated_at=CURRENT_TIMESTAMP").eq("id",task.id).set("status","PARSING"));
            var parsed=parser.parse(path,task.topic,task.id,p->mapper.update(null,new UpdateWrapper<ImportTask>().setSql("updated_at=CURRENT_TIMESTAMP").eq("id",task.id).set("progress",p)));
            var candidates = parsed.questions();
            String warning = parsed.failedPages().isEmpty() ? null : "解析失败页段：" + String.join("、", parsed.failedPages());
            if (candidates.isEmpty()) throw new IllegalArgumentException(warning == null ? "未提取到题目" : warning);
            mapper.update(null,new UpdateWrapper<ImportTask>().setSql("updated_at=CURRENT_TIMESTAMP").eq("id",task.id).set("status","READY").set("progress",100).set("error_message", warning).set("preview_json",json.writeValueAsString(candidates)));
        } catch(IllegalArgumentException e) { fail(task.id,e.getMessage()); }
        catch(Exception e) { fail(task.id,"解析失败，请检查资料文本、模型配置或网络后重新上传"); }
    }
    /** 记录导入失败，供前端查询。 */
    private void fail(long id,String message) { mapper.update(null,new UpdateWrapper<ImportTask>().setSql("updated_at=CURRENT_TIMESTAMP").eq("id",id).set("status","FAILED").set("error_message",message)); }
    /** 查询导入进度与人工校对预览。 */
    public Map<String,Object> get(long id) throws Exception {
        var task=require(id); Map<String,Object> result=new LinkedHashMap<>();
        result.put("taskId",id);result.put("fileName",task.fileName);result.put("topic",task.topic);result.put("status",task.status);result.put("progress",task.progress);result.put("errorMessage",task.errorMessage);
        List<ParsedQuestion> saved = task.previewJson == null ? List.of()
            : json.readerForListOf(ParsedQuestion.class).readValue(task.previewJson);
        var preview = saved.stream().map(p -> p.withSource(task.topic)).toList();
        result.put("previewQuestions", json.valueToTree(preview));
        if ("READY".equals(task.status)) {
            List<String> titles = new ArrayList<>();
            preview.forEach(row -> titles.add(row.title().strip()));
            result.put("duplicateTitles", questions.existingTitles(task.topic, titles));
        }
        return result;
    }
    /** 在同一事务内确认任务并批量入库，重复确认会被拒绝。 */
    @Transactional(isolation=org.springframework.transaction.annotation.Isolation.SERIALIZABLE)
    public Map<String,Object> confirm(long id,List<ParsedQuestion> inputs) {
        if(inputs.isEmpty()) throw new IllegalArgumentException("至少保留一道题目");
        int changed=mapper.update(null,new UpdateWrapper<ImportTask>().setSql("updated_at=CURRENT_TIMESTAMP").eq("id",id).eq("user_id",1).eq("status","READY").set("status","IMPORTED"));
        if(changed!=1) throw new IllegalArgumentException("仅可确认已完成解析且尚未入库的任务");
        String topic = require(id).topic;
        List<String> duplicates = new ArrayList<>();
        for (var input : inputs) {
            if (questions.hasTitle(topic, input.title())) duplicates.add(input.title());
            else questions.insert(topic, input);
        }
        int count = inputs.size() - duplicates.size();
        if (count == 0) {
            mapper.update(null, new UpdateWrapper<ImportTask>().eq("id", id).set("status", "READY"));
        }
        return Map.of("importedCount", count, "duplicateTitles", duplicates);
    }
    /** 获取当前用户的任务。 */
    private ImportTask require(long id) { var task=mapper.selectById(id);if(task==null || task.userId!=1L) throw new IllegalArgumentException("导入任务不存在");return task; }
}
