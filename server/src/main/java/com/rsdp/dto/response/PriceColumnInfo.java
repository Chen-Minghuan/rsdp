package com.rsdp.dto.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.Data;

/**
 * Excel AI 导入中识别出的价格列信息。
 *
 * <p>对应多行表头合并后的价格列，如「价格-A级布」。</p>
 */
@Data
public class PriceColumnInfo {

    /**
     * 原始合并表头，如「价格-A级布」。
     */
    private String header;

    /**
     * 材质名称，从价格列中提取，如「A级布」。
     */
    private String materialName;

    /**
     * AI 建议的映射字段，如「__PRICE__:A级布」。
     */
    private String suggestedField;

    /**
     * 价格列角色：factory 出厂价、sales 销售价、review 待确认、none 不导入。
     */
    private String role;

    /** 映射模板从明确提交的逐列选择保存此标记。 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private Boolean roleConfirmed;

    /** 只在人工明确指定后才可作为报价列，默认仍是普通列。 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private Boolean manualOnly;
}
