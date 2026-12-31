package com.peilian.bootstrap.config;

import com.baomidou.mybatisplus.core.handlers.MetaObjectHandler;
import org.apache.ibatis.reflection.MetaObject;

import java.time.LocalDateTime;

/**
 * 通用时间字段自动填充：插入时补 createdAt / updatedAt（已有值不覆盖），更新时刷新 updatedAt。
 * <p>实体字段需标注 {@code @TableField(value = "created_at", fill = FieldFill.INSERT)} 等才会触发。
 * 时间取 Asia/Shanghai 本地时间，与 MySQL DATETIME 存储口径一致（见 docs/03 第 1 节）。
 * 对没有这两个字段的表（如 llm_call_logs 只有 created_at、audit_logs 只有 created_at）自动跳过缺失字段。
 */
public class AuditMetaObjectHandler implements MetaObjectHandler {

    private static final String CREATED_AT = "createdAt";
    private static final String UPDATED_AT = "updatedAt";

    @Override
    public void insertFill(MetaObject metaObject) {
        LocalDateTime now = LocalDateTime.now(JacksonConfig.BUSINESS_ZONE);
        if (metaObject.hasSetter(CREATED_AT) && getFieldValByName(CREATED_AT, metaObject) == null) {
            setFieldValByName(CREATED_AT, now, metaObject);
        }
        if (metaObject.hasSetter(UPDATED_AT) && getFieldValByName(UPDATED_AT, metaObject) == null) {
            setFieldValByName(UPDATED_AT, now, metaObject);
        }
    }

    @Override
    public void updateFill(MetaObject metaObject) {
        if (metaObject.hasSetter(UPDATED_AT)) {
            setFieldValByName(UPDATED_AT, LocalDateTime.now(JacksonConfig.BUSINESS_ZONE), metaObject);
        }
    }
}
