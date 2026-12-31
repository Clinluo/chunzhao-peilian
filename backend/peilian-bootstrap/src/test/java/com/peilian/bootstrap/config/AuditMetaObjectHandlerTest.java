package com.peilian.bootstrap.config;

import org.apache.ibatis.reflection.MetaObject;
import org.apache.ibatis.reflection.SystemMetaObject;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AuditMetaObjectHandlerTest {

    private final AuditMetaObjectHandler handler = new AuditMetaObjectHandler();

    /** 模拟带 createdAt / updatedAt 的实体（真实实体在 W1-04 起由 MyBatis-Plus 填充）。 */
    static class FullEntity {
        private LocalDateTime createdAt;
        private LocalDateTime updatedAt;

        public LocalDateTime getCreatedAt() { return createdAt; }
        public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
        public LocalDateTime getUpdatedAt() { return updatedAt; }
        public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
    }

    /** 模拟只有 createdAt 的表（如 llm_call_logs、audit_logs）。 */
    static class CreatedOnlyEntity {
        private LocalDateTime createdAt;

        public LocalDateTime getCreatedAt() { return createdAt; }
        public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    }

    @Test
    void insertFillsBothTimestamps() {
        LocalDateTime before = LocalDateTime.now(JacksonConfig.BUSINESS_ZONE).minusSeconds(2);
        FullEntity e = new FullEntity();
        handler.insertFill(SystemMetaObject.forObject(e));
        LocalDateTime after = LocalDateTime.now(JacksonConfig.BUSINESS_ZONE).plusSeconds(2);

        assertNotNull(e.getCreatedAt());
        assertNotNull(e.getUpdatedAt());
        assertEquals(e.getCreatedAt(), e.getUpdatedAt());
        assertTrue(e.getCreatedAt().isAfter(before) && e.getCreatedAt().isBefore(after),
                "应填充 Asia/Shanghai 当前时间");
    }

    @Test
    void insertKeepsExplicitCreatedAt() {
        FullEntity e = new FullEntity();
        LocalDateTime explicit = LocalDateTime.of(2020, 1, 1, 8, 0);
        e.setCreatedAt(explicit);
        handler.insertFill(SystemMetaObject.forObject(e));

        assertEquals(explicit, e.getCreatedAt(), "已有值不应被覆盖");
        assertNotNull(e.getUpdatedAt());
    }

    @Test
    void updateRefreshesUpdatedAtOnly() {
        FullEntity e = new FullEntity();
        LocalDateTime created = LocalDateTime.of(2020, 1, 1, 8, 0);
        LocalDateTime oldUpdated = LocalDateTime.of(2020, 1, 1, 9, 0);
        e.setCreatedAt(created);
        e.setUpdatedAt(oldUpdated);

        handler.updateFill(SystemMetaObject.forObject(e));

        assertEquals(created, e.getCreatedAt());
        assertTrue(e.getUpdatedAt().isAfter(oldUpdated), "updatedAt 应被刷新");
    }

    @Test
    void insertSkipsMissingUpdatedAtField() {
        CreatedOnlyEntity e = new CreatedOnlyEntity();
        handler.insertFill(SystemMetaObject.forObject(e));
        LocalDateTime created = e.getCreatedAt();
        assertNotNull(created);
        // updateFill 对没有 updatedAt 的实体不应报错，也不应改动 createdAt
        handler.updateFill(SystemMetaObject.forObject(e));
        assertEquals(created, e.getCreatedAt());
    }
}
