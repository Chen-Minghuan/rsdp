package com.rsdp.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.rsdp.entity.RspuVariant;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

@Mapper
public interface RspuVariantMapper extends BaseMapper<RspuVariant> {

    /** 读取有效整套及组成，调用方仍需按工厂范围过滤。 */
    @Select("""
        SELECT b.variant_id,b.factory_code,b.pricing_mode,i.variant_id AS module_variant_id,i.quantity
        FROM supply_bundle b JOIN rspu_variant v ON v.variant_id=b.variant_id
        LEFT JOIN supply_bundle_item i ON i.bundle_id=b.bundle_id
        WHERE v.rspu_id=#{rspuId} AND v.deleted_at IS NULL
        ORDER BY b.variant_id,b.factory_code,i.position
        """)
    List<com.rsdp.dto.response.ProductDetailResponse.BundlePart> bundleParts(String rspuId);

    /**
     * 恢复指定 RSPU 下被级联软删的变体（回收站还原用）。
     *
     * @param rspuId RSPU ID
     * @return 影响行数
     */
    @Update("UPDATE rspu_variant SET deleted_at = NULL, updated_at = now() "
        + "WHERE rspu_id = #{rspuId} AND deleted_at = "
        + "(SELECT deleted_at FROM rspu_master WHERE rspu_id = #{rspuId})")
    int restoreByRspuId(String rspuId);

    /**
     * 物理删除指定 RSPU 下的全部变体（回收站彻底删除用）。
     *
     * @param rspuId RSPU ID
     * @return 影响行数
     */
    @Delete("DELETE FROM rspu_variant WHERE rspu_id = #{rspuId}")
    int physicalDeleteByRspuId(String rspuId);
}
