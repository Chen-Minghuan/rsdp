package com.rsdp.dto.excel;

import com.alibaba.excel.annotation.ExcelProperty;
import lombok.Data;

import java.math.BigDecimal;

/**
 * 产品（RSPU）Excel 批量导入行（模板表头为中文）。
 *
 * <p>一行对应一个 RSPU 及其可选默认变体。多风格、多场景、多材质通过逗号分隔表达。</p>
 */
@Data
public class ProductImportRow {

    @ExcelProperty("RSPU ID")
    private String rspuId;

    /**
     * 供应商源商品编码（型号；供应商命名空间内的编码，设计文档 v3.3 §8）。
     * 导入查重经 SupplierIdentityResolutionService 解析身份；不是平台主展示编码
     * （主展示为 rspu_code），也不别名 productCode。
     */
    @ExcelProperty("外部编码")
    private String externalCode;

    @ExcelProperty("品类码")
    private String categoryCode;

    @ExcelProperty("定位标签")
    private String positioningLabel;

    @ExcelProperty("商品名称")
    private String productName;

    @ExcelProperty("主色")
    private String colorPrimaryName;

    @ExcelProperty("材质标签")
    private String materialTags;

    @ExcelProperty("场景标签")
    private String sceneTags;

    @ExcelProperty("产品等级")
    private String productLevel;

    @ExcelProperty("保修年限")
    private Integer warrantyYears;

    @ExcelProperty("参考价格带")
    private String referencePriceBand;

    @ExcelProperty("六维标签")
    private String sixDimTags;

    /** 仅在本次导入校验时产生，不能从工作簿或外部请求传入。 */
    @com.alibaba.excel.annotation.ExcelIgnore
    @com.fasterxml.jackson.annotation.JsonIgnore
    private String sixDimWarning;

    @ExcelProperty("关键规格")
    private String keySpecs;

    @ExcelProperty("主图URL")
    private String primaryImageUrl;

    @ExcelProperty("详情图URLs")
    private String detailImageUrls;

    @ExcelProperty("变体显示名称")
    private String variantDisplayName;

    @ExcelProperty("尺寸码")
    private String sizeCode;

    /** 尺寸/规格原文（工厂方言，码未识别时保留） */
    @ExcelProperty("尺寸原文")
    private String sizeText;

    @ExcelProperty("颜色码")
    private String colorCode;

    /** 颜色原文（工厂方言，码未识别时保留） */
    @ExcelProperty("颜色原文")
    private String colorText;

    @ExcelProperty("材质码")
    private String materialCode;

    /** 材质原文（工厂方言，码未识别时保留） */
    @ExcelProperty("材质原文")
    private String materialText;

    @ExcelProperty("变体参考价格带")
    private String variantReferencePriceBand;

    @ExcelProperty("变体产品等级")
    private String variantProductLevel;

    /** 交期天数：本列暂不入库——传统 Excel 导入链路解析后丢弃（保留列以保持模板兼容），仅 Excel AI 导入链路消费（写 RSKU 交期） */
    @ExcelProperty("交期天数")
    private Integer leadTimeDays;

    @ExcelProperty("描述/配置说明")
    /** 长文本描述原文（对应模板表头「描述/配置说明」） */
    private String description;

    /** 尺寸文字原文（dimensions 标准字段值，可能含多规格写法，供 SizeSpecParser 展开变体） */
    private String dimensionsText;

    /** 零售参考价（销售价/含税价/零售价/市场价列或 sales 角色价格列） */
    @ExcelProperty("零售参考价")
    private java.math.BigDecimal retailPrice;

    /** 数量/件数（当 Excel 备注列等为纯数字时） */
    @ExcelProperty("数量")
    private Integer quantity;

    @ExcelProperty("二级品类")
    private String productTypeCode;
}
