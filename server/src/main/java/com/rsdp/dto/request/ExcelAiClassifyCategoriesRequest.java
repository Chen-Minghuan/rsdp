package com.rsdp.dto.request;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.util.List;
import java.util.Map;

/**
 * Excel AI 导入：行级品类预分类请求（数据清洗页进入时调用）。
 *
 * <p>接口只计算建议，进入清洗页时可重复触发。新任务由管理端再按品名补全空缺。</p>
 */
@Data
public class ExcelAiClassifyCategoriesRequest {

    /**
     * SINGLE 用默认品类补空。MIXED 仅在旧批次中调用候选集约束的 AI 分类。
     */
    @NotNull
    private CategoryMode mode;

    /**
     * SINGLE 的默认品类（与导入请求的 categoryHint 同一字段）。
     */
    private String categoryHint;

    /**
     * MIXED 新录入任务可选优先品类，旧批次需至少两个候选品类。
     */
    private List<String> candidateCategoryCodes;

    /**
     * 当前工作表名（仅作为 AI 分类的上下文线索注入 prompt，不作直接品类来源）。
     */
    private String sheetName;

    /**
     * 用户确认后的字段映射（原始表头 → 系统字段）；缺省时回退批次预览时保存的映射。
     */
    private Map<String, String> mapping;

    /**
     * 用户确认的品类映射（品类原始值 → 字典码）；行内类别列确定性归一的最高优先级。
     */
    private Map<String, String> categoryMapping;
}
