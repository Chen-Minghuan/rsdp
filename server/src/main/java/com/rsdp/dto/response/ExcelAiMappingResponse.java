package com.rsdp.dto.response;

import lombok.Data;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Excel AI 辅助导入的字段映射预览响应。
 */
@Data
public class ExcelAiMappingResponse {

    /**
     * 导入批次号。
     */
    private String batchId;
    private boolean entryTask;
    private boolean reusableWorkbook;
    private int sectionIndex;
    private List<Section> sections;
    /** 工作表区段的真实表头和末行，均为 Excel 物理行号。 */
    public record Section(int headerRow, int lastRow, int sourceRows) {}
    private String suggestedFactoryCode;

    /**
     * 原始表头列表（按列顺序）。
     */
    private List<String> headers = new ArrayList<>();

    /**
     * AI 建议的字段映射：原始表头 → 系统字段。
     */
    private Map<String, String> suggestedMapping = new HashMap<>();

    /**
     * 前 N 行样例数据，key 为原始表头。
     */
    private List<Map<String, String>> previewRows = new ArrayList<>();

    /**
     * AI 对本次映射的说明。
     */
    private String notes;

    /**
     * 识别出的价格列列表（如「价格-A级布」）。
     */
    private List<PriceColumnInfo> priceColumns = new ArrayList<>();

    /**
     * 品类原始值 → 字典码的映射建议（中文品名归一，供用户在确认页编辑）。
     */
    private List<CategoryMappingItem> categoryMappings = new ArrayList<>();

    /**
     * 未被 AI 映射到系统字段的列清单（表头 + 样例值），供用户决定是否忽略或手动映射。
     */
    private List<UnmappedColumnInfo> unmappedColumns = new ArrayList<>();

    /**
     * 本次预览解析的工作表索引（回显，多 Sheet 文件用）。
     */
    private int sheetIndex;

    /**
     * 工作簿全部工作表列表（多 Sheet 文件供用户切换预览）。
     */
    private List<ExcelSheetInfo> sheets = new ArrayList<>();

    /**
     * 可映射标准字段清单（Controller 层组装下发，前端硬编码清单作为兜底；
     * 字段真实出处为 ExcelAiImportService 的 AI 映射提示词，见 ExcelAiStandardFields 同步义务说明）。
     */
    private List<StandardFieldOption> standardFields = new ArrayList<>();

    /**
     * 预览生成的首版 Immutable Snapshot Revision 号（P0-B2，v3.3 §46：正常为 1；
     * 后续 mode/categoryHint/candidates/rowCategorySelections 修改经编辑命令推进）。
     */
    private Long previewRevision;

    /**
     * 是否命中已保存的映射模板（标准模板直导，V26）：true 时映射/价格列角色来自模板，
     * 未调用 AI 识别。
     */
    private Boolean templateHit;

    /**
     * 命中的映射模板名称（templateHit=true 时返回，供前端展示"已套用模板"标识）。
     */
    private String templateName;

    /**
     * 内嵌图片列提示（2026-11-05）：含锚定图片的列 + 图片数量，
     * 映射确认页据此提示「该列图片自动提取，无需映射」。
     */
    private List<ImageColumnHint> imageColumnHints = new ArrayList<>();
}
