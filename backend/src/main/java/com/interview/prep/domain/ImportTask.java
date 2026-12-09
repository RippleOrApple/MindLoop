package com.interview.prep.domain;
import java.util.List;
import com.baomidou.mybatisplus.annotation.*;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
@TableName(value="import_task",autoResultMap=true)
public class ImportTask {
    @TableId(type=IdType.AUTO)
    public Long id;
    public Long userId;
    public String fileName;
    public String fileType;
    public String topic;
    public String status;
    public Integer progress;
    public String previewJson;
    public String errorMessage;
    public String createdAt;
    public String updatedAt;
}
