package com.rsdp.mapper;

import com.rsdp.dto.response.SchemeRefInfo;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * 产品彻底删除（回收站物理清除）的级联清理 Mapper。
 *
 * <p>集中存放无实体/弱实体表的物理删除 SQL。外键依赖顺序由调用方
 * （ProductQueryService.permanentDeleteProduct）保证。</p>
 */
@Mapper
public interface ProductPurgeMapper {

    /**
     * 统计引用指定 RSPU 的方案明细数（含软删——外键约束不看 deleted_at）。
     * 大于 0 时禁止彻底删除（方案是业务凭证，不可级联抹掉）。
     *
     * @param rspuId RSPU ID
     * @return 引用数
     */
    @Select("SELECT COUNT(*) FROM scheme_item WHERE rspu_id = #{rspuId}")
    long countSchemeItemRefs(String rspuId);

    /**
     * 查询引用指定 RSPU 的方案清单（含软删方案与软删明细——外键不看 deleted_at，
     * 自定义 SQL 需显式不带 deleted_at 过滤），用于彻底删除拦截提示。
     *
     * @param rspuId RSPU ID
     * @return 引用该产品的方案列表（去重，按方案名排序）
     */
    @Select("SELECT DISTINCT s.scheme_id AS schemeId, s.scheme_name AS schemeName,"
        + " (s.deleted_at IS NULL) AS inUse"
        + " FROM scheme_item si JOIN scheme s ON s.scheme_id = si.scheme_id"
        + " WHERE si.rspu_id = #{rspuId} ORDER BY s.scheme_name")
    List<SchemeRefInfo> listSchemeRefsByRspu(String rspuId);

    /**
     * 导入行记录的生成结果引用置空（保留导入历史，断开外键）。
     *
     * @param rspuId RSPU ID
     * @return 影响行数
     */
    @Update("UPDATE excel_import_row SET generated_rspu_id = NULL WHERE generated_rspu_id = #{rspuId}")
    int nullifyImportRowRspuRefs(String rspuId);

    /**
     * 导入行记录的生成变体引用置空（该 RSPU 下全部变体）。
     *
     * @param rspuId RSPU ID
     * @return 影响行数
     */
    @Update("UPDATE excel_import_row SET generated_variant_id = NULL WHERE generated_variant_id IN (SELECT variant_id FROM rspu_variant WHERE rspu_id = #{rspuId})")
    int nullifyImportRowVariantRefs(String rspuId);

    /**
     * 物理删除供应商源商品身份记录（fk_supplier_product_ref_rspu 为 ON DELETE RESTRICT，
     * 不先清理则主表物理删除必被外键拦截）。
     *
     * @param rspuId RSPU ID
     * @return 影响行数
     */
    @Delete("DELETE FROM supplier_product_ref WHERE rspu_id = #{rspuId}")
    int deleteSupplierProductRefs(String rspuId);

    /**
     * 物理删除 AI 识别记录（同时解除对 image_assets.image_id 的引用）。
     *
     * @param rspuId RSPU ID
     * @return 影响行数
     */
    @Delete("DELETE FROM ai_recognition WHERE rspu_id = #{rspuId}")
    int deleteAiRecognitions(String rspuId);

    /**
     * 物理删除产品集明细引用。
     *
     * @param rspuId RSPU ID
     * @return 影响行数
     */
    @Delete("DELETE FROM product_collection_item WHERE rspu_id = #{rspuId}")
    int deleteCollectionItems(String rspuId);

    /**
     * 物理删除 AI 推荐候选（同时解除对 rsku_supply.rsku_id 的引用）。
     *
     * @param rspuId RSPU ID
     * @return 影响行数
     */
    @Delete("DELETE FROM scheme_candidate WHERE rspu_id = #{rspuId}")
    int deleteSchemeCandidates(String rspuId);

    /**
     * 物理删除疑似同款配对记录（双向：疑似方与命中方都解除引用）。
     *
     * @param rspuId RSPU ID
     * @return 影响行数
     */
    @Delete("DELETE FROM rspu_duplicate_suspect WHERE rspu_id = #{rspuId} OR matched_rspu_id = #{rspuId}")
    int deleteDuplicateSuspects(String rspuId);

    /** 彻底删除款式前解除该款图片的业务绑定。 */
    @Delete("DELETE FROM product_image_binding WHERE rspu_id = #{rspuId}")
    int deleteImageBindings(String rspuId);

    /** 清除待删除资源的来源定位，保留草稿和执行结果。 */
    @Delete("DELETE FROM image_occurrence WHERE image_id IN (SELECT image_id FROM image_assets WHERE rspu_id = #{rspuId})")
    int deleteImageOccurrences(String rspuId);

    /** 先清除本款整套及级联明细，再删除报价和变体。 */
    @Delete("DELETE FROM supply_bundle WHERE variant_id IN (SELECT variant_id FROM rspu_variant WHERE rspu_id = #{rspuId})")
    int deleteSupplyBundles(String rspuId);

    /**
     * 物理删除该 RSPU 全部 RSKU 的价格历史。
     *
     * @param rspuId RSPU ID
     * @return 影响行数
     */
    @Delete("DELETE FROM price_history WHERE rsku_id IN (SELECT rsku_id FROM rsku_supply WHERE rspu_id = #{rspuId})")
    int deletePriceHistory(String rspuId);

    /**
     * 物理删除变体编码计数器。
     *
     * @param rspuId RSPU ID
     * @return 影响行数
     */
    @Delete("DELETE FROM variant_code_counter WHERE rspu_id = #{rspuId}")
    int deleteVariantCodeCounter(String rspuId);

    /**
     * 物理删除 RSKU 发号计数器行（4.4：按业务编码段清理，彻底删除后不再残留孤儿计数器）。
     *
     * @param rspuCode RSPU 业务编码（rsku_code_counter 以 rspu_code 为键段，非 rspu_id）
     * @return 影响行数
     */
    @Delete("DELETE FROM rsku_code_counter WHERE rspu_code = #{rspuCode}")
    int deleteRskuCodeCounter(String rspuCode);

    /**
     * 物理删除 RSPU 价格投影行（V44，引用 rspu_master，须先于主表删除）。
     *
     * @param rspuId RSPU ID
     * @return 影响行数
     */
    @Delete("DELETE FROM rspu_price_summary WHERE rspu_id = #{rspuId}")
    int deletePriceSummary(String rspuId);
}
