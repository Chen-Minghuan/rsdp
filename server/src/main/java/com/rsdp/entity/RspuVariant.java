package com.rsdp.entity;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.rsdp.config.typehandler.JsonbTypeHandler;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * RSPU 变体实体，表示同一款式下的尺寸 × 颜色 × 材质组合。
 */
@Data
@TableName("rspu_variant")
public class RspuVariant {
    private String variantKind;
    private String structureLabel;
    private String directionLabel;

    @TableField(typeHandler = JsonbTypeHandler.class)
    private String planEvidence;
    @TableField(typeHandler = JsonbTypeHandler.class)
    private String planPresetOverride;


    private java.math.BigDecimal retailPrice;

    @TableId
    private String variantId;

    private String rspuId;

    private String displayName;

    private String variantCode;

    private String sizeCode;

    /** 尺寸/规格原文（工厂方言，码归一化前的事实层） */
    private String sizeText;

    @TableField(typeHandler = JsonbTypeHandler.class)
    private String dimensions;

    private String colorCode;

    /** 颜色原文（工厂方言） */
    private String colorText;

    private String materialCode;

    /** 材质原文（工厂方言） */
    private String materialText;

    @TableField(typeHandler = JsonbTypeHandler.class)
    private String materialMix;

    private String referencePriceBand;

    private String productLevel;

    /** 数量/件数（Excel 导入时携带，可选） */
    private Integer quantity;

    private String status;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    @TableLogic(value = "null", delval = "now()")
    private LocalDateTime deletedAt;

    /**
     * 字段级人工修正权威标记（设计文档 v3.3 §34.1，Flyway V14）：
     * JSON Pointer → {@code {active, correctedBy, correctedAt, source}}；
     * Excel/AI/后台重试不得覆盖 active 字段。
     */
    @TableField(typeHandler = JsonbTypeHandler.class)
    private String manualOverrideFields;
}
