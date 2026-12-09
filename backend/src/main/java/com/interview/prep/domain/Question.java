package com.interview.prep.domain;
import java.util.List;
import com.baomidou.mybatisplus.annotation.*;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
@TableName(value="question",autoResultMap=true)
public class Question {
    @TableId(type=IdType.AUTO)
    public Long id;
    public Long userId;
    public String topic;
    public String chapter;
    public String source;
    public String title;
    public String standardAnswer;
    @TableField(typeHandler=JacksonTypeHandler.class)
    public List<String> subQuestions;
    @TableField(typeHandler=JacksonTypeHandler.class)
    public List<String> imageCaptions;
    @TableField(typeHandler=JacksonTypeHandler.class)
    public List<String> companyTags;
    public Integer frequency;
    public String createdAt;
    public String updatedAt;
}
