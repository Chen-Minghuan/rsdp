package com.rsdp.dto.response;

import lombok.Data;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Excel AI 导入「导入前全量预览」中的单行数据。
 *
 * <p>以原始表头为视角展示，避免复合映射列（如「型号品名」同时映射到
 * externalCode 与 productName）编辑时产生歧义。</p>
 */
@Data
public class PreviewDataRow {

    /** 价格数值和显示金额不同时保留显示文本，原始数值在 rawValues。 */
    private Map<String,String> priceDisplays;

    /**
     * Excel 物理行号（1-based），与导入失败明细中的 rowIndex 口径一致。
     */
    private int rowIndex;
    private String entryGroup;
    private String entryRole;
    private String rowHint;
    private Integer previousRow;
    private String suggestedName;
    private String suggestedFinish;
    private String suggestedStructure;
    private List<String> colorOptions;
    /** 工厂原表色板编号，组合色号保留原文。 */
    private String swatchCode;
    private Map<String,String> inherited;
    private Map<String,String> formulaStatus;

    /** 源文件中型号单元格有值，标记一个物理产品块的起点。 */
    private boolean modelStart;

    /** 分页重复标题、表头或说明行，不参与商品分组。 */
    private boolean systemExcluded;

    /**
     * 原始表头 → 单元格值（按列顺序）。
     */
    private Map<String, String> rawValues = new LinkedHashMap<>();

    /**
     * 原始表头 → 系统字段（用于 UI 展示映射关系；未映射列为 null）。
     */
    private Map<String, String> mappedFieldByHeader = new LinkedHashMap<>();

    /**
     * 该行在 Excel 中的内嵌图片信息（轻量元数据，不含 Base64），
     * 用于数据清洗页按行懒加载缩略图，避免大文件预览超时。
     */
    private List<PreviewRowImage> images = new ArrayList<>();

    /** 合并的商品图片列无法确定归属时，给出原因和原表行范围。 */
    private String imageReviewHint;

    /**
     * 用户在数据清洗页编辑后覆盖到该行的图片 asset ID 列表。
     * 导入时优先于 {@link #images} 对应的 Excel 内嵌图片。
     */
    private List<String> overrideImageAssetIds = new ArrayList<>();

    /**
     * 预览行图片信息。
     */
    @Data
    public static class PreviewRowImage {
        /**
         * 图片唯一键，格式 sheetIndex,physicalRowIndex,colIndex,imageIndex。
         */
        private String imageKey;
        private String contentHash;

        /**
         * 图片所在原始表头列。
         */
        private String columnHeader;

        /**
         * Base64 缩略图，可直接用于 img src；getPreviewData 返回时为 null，按行加载接口再填充。
         */
        private String thumbnailBase64;

        /**
         * 是否为主图候选（通常为产品图样列）。
         */
        private boolean primaryCandidate;

        /** 木色、色板等细节图，默认绑定当前规格。 */
        private boolean swatch;

        /** 合并单元格共用原图时的来源行号（Excel 从 1 开始），图片键始终属于当前行。 */
        private Integer sharedFromRow;

        /**
         * 原始图片大小（字节），用于 UI 提示。
         */
        private long byteSize;
    }
}
