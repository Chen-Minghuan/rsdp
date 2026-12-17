package com.rsdp.dto.response;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Excel AI 辅助导入失败明细。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ExcelAiImportFailure {

    /**
     * Excel 行号（从 2 开始，第 1 行为表头）。
     */
    private Integer rowIndex;

    /**
     * 失败原因。
     */
    private String reason;

    /** 成功行的复核提示不参与失败重试。旧记录缺省为 false。 */
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_DEFAULT)
    private boolean reviewOnly;

    /** 保留原有导入问题的处理方式。 */
    public ExcelAiImportFailure(Integer rowIndex, String reason) {
        this(rowIndex, reason, false);
    }
}
