package com.rsdp.controller;

import com.rsdp.common.PageResult;
import com.rsdp.common.Result;
import com.rsdp.dto.response.PublicCategoryResponse;
import com.rsdp.dto.response.PublicProductDetailResponse;
import com.rsdp.dto.response.PublicProductItemResponse;
import com.rsdp.dto.response.PublicSceneResponse;
import com.rsdp.service.product.PublicCatalogService;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.util.List;

/**
 * 用户端官网公开目录接口（免登录，/api/v1/public/** 由 SecurityConfig 放行）。
 *
 * <p>红线：响应绝不包含 RSKU 工厂报价字段。</p>
 */
@RestController
@RequestMapping("/api/v1/public")
@RequiredArgsConstructor
@Validated
public class PublicCatalogController {

    private final PublicCatalogService publicCatalogService;

    /**
     * 公开商品分页列表（仅在售产品）。
     *
     * @param page      页码（默认 1）
     * @param size      每页条数（默认 12，上限 50）
     * @param category  品类码筛选
     * @param seatCount 座位数筛选
     * @param color     颜色筛选（主色中文名模糊）
     * @param material  材质标签筛选
     * @param priceMin  零售参考价下限
     * @param priceMax  零售参考价上限
     * @param sort      排序：newest（默认）/ price_asc / price_desc
     * @param keyword   商品名称模糊匹配
     * @param style     风格/定位标签筛选（rspu_style 关联）
     * @param scene     场景编码筛选（rspu_scene 关联）
     * @param semantic  启用描述向量召回
     * @param imageSearchId 参考图的临时搜索 ID
     * @return 分页商品列表
     */
    @GetMapping("/products")
    public Result<PageResult<PublicProductItemResponse>> products(
        @RequestParam(defaultValue = "1") int page,
        @RequestParam(defaultValue = "12") int size,
        @RequestParam(required = false) String category,
        @RequestParam(required = false) String seatCount,
        @RequestParam(required = false) String color,
        @RequestParam(required = false) String material,
        @RequestParam(required = false) BigDecimal priceMin,
        @RequestParam(required = false) BigDecimal priceMax,
        @RequestParam(required = false) String sort,
        @RequestParam(required = false) @Size(max = 300) String keyword,
        @RequestParam(required = false) String style,
        @RequestParam(required = false) String scene,
        @RequestParam(defaultValue = "false") boolean semantic,
        @RequestParam(required = false) @Size(max = 36) String imageSearchId) {
        if (semantic || imageSearchId != null) {
            return Result.ok(publicCatalogService.searchProducts(
                page, size, category, seatCount, color, material, priceMin, priceMax, sort,
                keyword, style, scene, semantic, imageSearchId));
        }
        return Result.ok(publicCatalogService.listProducts(
            page, size, category, seatCount, color, material, priceMin, priceMax, sort,
            keyword, style, scene));
    }

    /**
     * 公开商品详情（仅在售产品；下架/不存在返回 404）。
     *
     * <p>含全部产品图与变体展示信息（组合选择用），不含任何工厂报价字段。</p>
     *
     * @param rspuId RSPU ID
     * @return 商品详情
     */
    @GetMapping("/products/{rspuId}")
    public Result<PublicProductDetailResponse> productDetail(@PathVariable String rspuId) {
        return Result.ok(publicCatalogService.getProductDetail(rspuId));
    }

    /**
     * 空间入口列表（场景字典 + 每个空间一张代表图）。
     *
     * @return 空间入口列表
     */
    @GetMapping("/scenes")
    public Result<List<PublicSceneResponse>> scenes() {
        return Result.ok(publicCatalogService.listScenes());
    }

    /**
     * 类目两级树（category_dict 按 parent_code 组装）。
     *
     * @return 类目树根节点列表
     */
    @GetMapping("/categories")
    public Result<List<PublicCategoryResponse>> categories() {
        return Result.ok(publicCatalogService.listCategories());
    }
}
