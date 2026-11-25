package com.minicoze.server.evaluation.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * api_eval_dataset_item 评测集条目：一条测试输入 + 可选的预期输出。
 *
 * <p>执行时固定映射成单条 user 消息（接口文档 §3.4），不做字段映射 UI。
 */
@TableName("api_eval_dataset_item")
public class EvalDatasetItem {

    @TableId(type = IdType.ASSIGN_ID)
    private Long id;
    private Long datasetId;
    /** 测试输入，执行时作为 messages[0].content */
    private String input;
    /** 预期输出；空表示该条只判「有没有输出」 */
    private String expectedOutput;
    private String remark;
    private LocalDateTime createdAt;
    private LocalDateTime deletedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getDatasetId() { return datasetId; }
    public void setDatasetId(Long datasetId) { this.datasetId = datasetId; }
    public String getInput() { return input; }
    public void setInput(String input) { this.input = input; }
    public String getExpectedOutput() { return expectedOutput; }
    public void setExpectedOutput(String expectedOutput) { this.expectedOutput = expectedOutput; }
    public String getRemark() { return remark; }
    public void setRemark(String remark) { this.remark = remark; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getDeletedAt() { return deletedAt; }
    public void setDeletedAt(LocalDateTime deletedAt) { this.deletedAt = deletedAt; }
}
