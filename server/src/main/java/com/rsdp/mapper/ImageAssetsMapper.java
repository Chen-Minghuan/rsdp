package com.rsdp.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.rsdp.entity.ImageAssets;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

@Mapper
public interface ImageAssetsMapper extends BaseMapper<ImageAssets> {

    /**
     * 批量插入图片资产。
     *
     * @param assets 图片资产列表
     * @return 插入条数
     */
    int insertBatch(@Param("list") List<ImageAssets> assets);

    /** 按迁移清单转移绑定，款式图的变体为空。整体改挂已由外键级联的行无需重写。 */
    @Update("""
        <script>
        UPDATE product_image_binding SET rspu_id=#{target}, variant_id=#{newVariant,jdbcType=VARCHAR}
        WHERE rspu_id=#{source} AND variant_id IS NOT DISTINCT FROM #{oldVariant,jdbcType=VARCHAR}
        AND image_id IN
        <foreach item="id" collection="ids" open="(" close=")" separator=",">#{id}</foreach>
        </script>
        """)
    int moveBindings(@Param("source") String source, @Param("target") String target,
                     @Param("oldVariant") String oldVariant, @Param("newVariant") String newVariant,
                     @Param("ids") List<String> ids);

    /** 款内合并时，同一资源同一用途仅保留一条，优先保留主图标记。 */
    @Delete("""
        DELETE FROM product_image_binding b USING product_image_binding other
        WHERE b.rspu_id=#{rspu} AND other.rspu_id=b.rspu_id
          AND b.image_id=other.image_id AND b.role=other.role
          AND ((b.variant_id=#{source} AND other.variant_id=#{target} AND (NOT b.is_primary OR other.is_primary))
            OR (b.variant_id=#{target} AND other.variant_id=#{source} AND NOT b.is_primary AND other.is_primary))
        """)
    int collapseSharedBindings(@Param("rspu") String rspu, @Param("source") String source, @Param("target") String target);

    /** 款内变体归并同时移动共用图，资源自身可能没有 variant_id。 */
    @Update("UPDATE product_image_binding SET variant_id=#{target} WHERE rspu_id=#{rspu} AND variant_id=#{source}")
    int mergeBindings(@Param("rspu") String rspu, @Param("source") String source, @Param("target") String target);

    /** 已确认绑定仅在同款、未删除图片范围内生效。 */
    @Select("""
        SELECT b.image_id,b.variant_id,b.role,b.is_primary
        FROM product_image_binding b JOIN image_assets i ON i.image_id=b.image_id AND i.rspu_id=b.rspu_id
        WHERE b.rspu_id=#{id} AND i.deleted_at IS NULL ORDER BY b.is_primary DESC,b.image_id
        """)
    List<com.rsdp.dto.response.ProductDetailResponse.ImageBinding> bindings(@Param("id") String id);

    /**
     * 查询指定 RSPU 的全部图片资产（含已软删除，彻底删除时收集存储文件用）。
     *
     * @param rspuId RSPU ID
     * @return 图片资产列表
     */
    @Select("SELECT * FROM image_assets WHERE rspu_id = #{rspuId}")
    List<ImageAssets> selectAnyByRspuId(String rspuId);

    /**
     * 恢复指定 RSPU 下被级联软删的图片资产（回收站还原用）。
     *
     * @param rspuId RSPU ID
     * @return 影响行数
     */
    @Update("UPDATE image_assets SET deleted_at = NULL WHERE rspu_id = #{rspuId} AND deleted_at IS NOT NULL")
    int restoreByRspuId(String rspuId);

    /**
     * 物理删除指定 RSPU 下的全部图片资产记录（回收站彻底删除用）。
     *
     * @param rspuId RSPU ID
     * @return 影响行数
     */
    @Delete("DELETE FROM image_assets WHERE rspu_id = #{rspuId}")
    int physicalDeleteByRspuId(String rspuId);

    /**
     * 按内容哈希查询未软删的图片资产（录入查重：同一张图是否已入库）。
     *
     * @param contentHash SHA-256 哈希
     * @return 匹配的第一条记录，无则 null
     */
    @Select("SELECT * FROM image_assets WHERE content_hash = #{contentHash} AND deleted_at IS NULL LIMIT 1")
    ImageAssets selectByContentHash(String contentHash);

    /**
     * 查询软删超过阈值的图片资产（历史孤儿文件清理用，只删存储文件、行保留）。
     *
     * <p>手写 SQL 不走 @TableLogic 过滤，可查到已软删行。</p>
     *
     * @param threshold 软删时间阈值（deleted_at 早于此时间）
     * @param limit     每批上限
     * @return 软删超期的图片资产列表
     */
    @Select("SELECT * FROM image_assets WHERE deleted_at IS NOT NULL AND deleted_at < #{threshold}"
        + " ORDER BY deleted_at LIMIT #{limit}")
    List<ImageAssets> selectSoftDeletedBefore(@Param("threshold") java.time.LocalDateTime threshold,
                                              @Param("limit") int limit);
}
