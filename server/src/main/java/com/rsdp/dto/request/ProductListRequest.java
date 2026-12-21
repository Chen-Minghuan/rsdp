package com.rsdp.dto.request;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.math.BigDecimal;

/**
 * 产品列表查询请求。
 */
@Data
public class ProductListRequest {

    private Long page = 1L;

    @Min(value = 1, message = "每页数量不能小于 1")
    @Max(value = 500, message = "每页数量不能超过 500")
    private Long size = 10L;
    @jakarta.validation.constraints.Pattern(regexp="noImage|unrecognized|missing|pending|failed|running")
    private String aiStatus;
    @Size(max=64)
    private String entryBatch;
    private String categoryCode;
    private String positioningLabel;
    private String sceneCode;
    private String materialTag;
    private String status;
    private String productLevel;
    @Size(max = 300)
    private String keyword;

    /** 关键词同时用于名称匹配和语义召回。 */
    private boolean semantic;

    /** 参考图检索 ID，由图片上传接口生成。 */
    @Size(max = 36)
    private String imageSearchId;
    private String viewMode;
    private String factoryCode;

    /** SPU 业务编码模糊搜索（rspu_code）。 */
    private String rspuCode;

    /** 外部编码精确匹配（导入来源型号；office 等外部系统按此判定更新目标）。 */
    private String externalCode;
    private String rspuId;
    private String sourceChannel;

    /** 供应商编码模糊搜索（存在该工厂 RSKU 报价的产品）。 */
    private String supplierCode;

    /** 创建时间起（yyyy-MM-dd，含当日）。 */
    private String createdFrom;

    /** 创建时间止（yyyy-MM-dd，含当日）。 */
    private String createdTo;

    /** 六维标签筛选。维度内多个值用逗号分隔，E 使用 material 或 fabric 命名空间。 */
    private String dimA;
    private String dimB;
    private String dimC;
    private String dimD;
    private String dimE;
    private String productTypeCode;
    /** Within each dimension: all (default) or any. Values are comma-separated. */
    private String sixDimMatch;
    private String dimF;

    /**
     * 商城状态页签：onSale=出售中(status=active)、warehouse=仓库中(status!=active)、
     * soldOut=已售罄（当前无业务概念，恒为空）、recycled=回收站（已软删除记录）。
     */
    private String statusTab;

    /** 主图资产筛选：true=仅有主图，false=仅无主图，缺省不过滤（服务 AI 搭配数据补齐）。 */
    private Boolean hasPrimaryImage;

    /**
     * 价格下限（含）。口径按角色区分：平台员工按价格投影表最低出厂价
     * （与 minFactoryPrice 同源），其他角色按零售参考价 retail_price；
     * 价格为 null 的产品在任何价格区间筛选下都不返回。
     */
    private BigDecimal priceMin;

    /** 价格上限（含），口径同 {@link #priceMin}。 */
    private BigDecimal priceMax;

    /**
     * 排序：newest（默认，created_at DESC）/ price_asc / price_desc。
     * 价格排序口径同 {@link #priceMin}，价格为 null 的排在最后。
     */
    private String sort;

    /**
     * 待归类筛选（归类工作台入口）：true 时只返回需要人工归一的产品——
     * 未发放业务编码（rspu_code 为空）或存在 pending 疑似同款配对。
     */
    private Boolean pendingClassification;
}
