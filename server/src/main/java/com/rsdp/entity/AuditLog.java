package com.rsdp.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.rsdp.config.typehandler.JsonbTypeHandler;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * 审计日志实体。
 */
@Data
@TableName(value = "audit_log", autoResultMap = true)
public class AuditLog {

    @TableId(type = IdType.AUTO)
    private Long id;

    /**
     * 操作表名，如 rspu_master / rsku_supply / factory_master。
     */
    private String tableName;

    /**
     * 被操作记录 ID。
     */
    private String recordId;

    /**
     * 操作类型：CREATE / UPDATE / DELETE / REVIEW。
     */
    private String action;

    /**
     * 变更前快照（JSON 对象，敏感价格字段已加密）。
     */
    @TableField(typeHandler = JsonbTypeHandler.class)
    private Map<String, Object> oldValue;

    /**
     * 变更后快照（JSON 对象，敏感价格字段已加密）。
     */
    @TableField(typeHandler = JsonbTypeHandler.class)
    private Map<String, Object> newValue;

    /**
     * 操作人。
     */
    private String operator;

    /**
     * 操作人 IP。
     */
    private String ipAddress;

    /**
     * 创建时间。
     */
    @TableField(typeHandler = com.rsdp.config.typehandler.PgLocalDateTimeTypeHandler.class)
    private LocalDateTime createdAt;
}
