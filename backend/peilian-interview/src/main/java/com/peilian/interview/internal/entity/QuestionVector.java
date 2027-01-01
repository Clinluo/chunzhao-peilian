package com.peilian.interview.internal.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * 题目向量实体（V3__interview.sql question_vectors；docs/03）。
 * question_id 为业务主键（与 questions 一一对应，IdType.INPUT）；vector 为 float32 小端字节数组。
 * 向量不随题目删除（题库无删除，只有下线；下线由检索层过滤，向量行保留供重新上线复用）。
 */
@TableName("question_vectors")
public class QuestionVector {

    @TableId(value = "question_id", type = IdType.INPUT)
    private Long questionId;

    private String model;

    private Integer dim;

    private byte[] vector;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime updatedAt;

    public Long getQuestionId() {
        return questionId;
    }

    public void setQuestionId(Long questionId) {
        this.questionId = questionId;
    }

    public String getModel() {
        return model;
    }

    public void setModel(String model) {
        this.model = model;
    }

    public Integer getDim() {
        return dim;
    }

    public void setDim(Integer dim) {
        this.dim = dim;
    }

    public byte[] getVector() {
        return vector;
    }

    public void setVector(byte[] vector) {
        this.vector = vector;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(LocalDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }
}
