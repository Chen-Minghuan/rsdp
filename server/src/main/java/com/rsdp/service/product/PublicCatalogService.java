package com.rsdp.service.product;

import com.rsdp.service.dictionary.DictService;
import com.rsdp.service.pricing.PricingService;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.common.PageResult;
import com.rsdp.dto.response.PublicCategoryResponse;
import com.rsdp.dto.response.ProductDetailResponse.ImageBinding;
import com.rsdp.dto.response.PublicProductDetailResponse;
import com.rsdp.dto.response.PublicProductItemResponse;
import com.rsdp.dto.response.PublicSceneResponse;
import com.rsdp.entity.CategoryDict;
import com.rsdp.entity.ImageAssets;
import com.rsdp.entity.RspuMaster;
import com.rsdp.entity.RspuVariant;
import com.rsdp.exception.ResourceNotFoundException;
import com.rsdp.mapper.ImageAssetsMapper;
import com.rsdp.mapper.RspuMapper;
import com.rsdp.mapper.RspuVariantMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 用户端官网公开目录服务（免登录）：商品列表 / 空间入口 / 类目树。
 *
 * <p>接口只返回目录展示价。新款由 CatalogMarkup 在服务内核价，成本及供应记录不进入公开响应。</p>
 */
@Service
@RequiredArgsConstructor
public class PublicCatalogService {

    /** 公开列表单页上限。 */
    private static final int MAX_PAGE_SIZE = 50;

    private static final String STATUS_ACTIVE = "active";
    private static final String DICT_TYPE_SCENE = "scene";
    private static final String DICT_TYPE_CATEGORY = "category";

    private final RspuMapper rspuMapper;
    private final RspuVariantMapper rspuVariantMapper;
    private final ImageAssetsMapper imageAssetsMapper;
    private final DictService dictService;
    private final ObjectMapper objectMapper;
    private final CatalogSearchService catalogSearchService;
    private final CatalogMarkup catalogMarkup;

    /**
     * 公开商品分页列表（仅在售 active 产品）。
     *
     * @param page      页码（从 1 开始）
     * @param size      每页条数（上限 50）
     * @param category  品类码筛选（category_code 精确）
     * @param seatCount 座位数筛选（匹配变体 dimensions 的 seat_count/seatCount 键）
     * @param color     颜色筛选（主色中文名模糊）
     * @param material  材质筛选（material_tags JSONB 包含）
     * @param priceMin  零售参考价下限
     * @param priceMax  零售参考价上限
     * @param sort      排序：newest（默认）/ price_asc / price_desc
     * @param keyword   商品名称模糊匹配（仅 product_name，不泄露内部字段）
     * @param style     风格/定位标签筛选（rspu_style 关联表 EXISTS）
     * @param scene     场景编码筛选（rspu_scene 关联表 EXISTS）
     * @return 分页商品列表
     */
    public PageResult<PublicProductItemResponse> listProducts(int page, int size, String category,
            String seatCount, String color, String material,
            BigDecimal priceMin, BigDecimal priceMax, String sort,
            String keyword, String style, String scene) {
        return searchProducts(page, size, category, seatCount, color, material, priceMin, priceMax,
            sort, keyword, style, scene, false, null);
    }

    /** 公开目录搜索，支持以名称和描述搜款或按参考图筛选。 */
    public PageResult<PublicProductItemResponse> searchProducts(int page, int size, String category,
            String seatCount, String color, String material,
            BigDecimal priceMin, BigDecimal priceMax, String sort,
            String keyword, String style, String scene, boolean semantic, String imageSearchId) {
        int safePage = Math.max(1, page);
        int safeSize = Math.max(1, Math.min(size, MAX_PAGE_SIZE));

        CatalogSearchService.Match match = StringUtils.hasText(imageSearchId)
            || (semantic && StringUtils.hasText(keyword))
            ? catalogSearchService.match(keyword, imageSearchId, true) : null;
        CatalogSearchQuery wrapper = new CatalogSearchQuery();
        wrapper.eq("status", STATUS_ACTIVE);
        if (StringUtils.hasText(category)) {
            wrapper.eq("category_code", category.trim());
        }
        if (match != null) {
            wrapper.applyMatch(match, false);
        } else if (StringUtils.hasText(keyword)) {
            wrapper.like("product_name", keyword.trim());
        }
        if (StringUtils.hasText(style)) {
            wrapper.exists(
                "SELECT 1 FROM rspu_style s WHERE s.rspu_id = rspu_master.rspu_id AND s.style_code = {0}",
                style.trim());
        }
        if (StringUtils.hasText(scene)) {
            wrapper.exists(
                "SELECT 1 FROM rspu_scene s WHERE s.rspu_id = rspu_master.rspu_id AND s.scene_code = {0}",
                scene.trim());
        }
        if (StringUtils.hasText(seatCount)) {
            // 座位数存于变体 dimensions JSONB（键名兼容 seat_count / seatCount 两种写法）
            wrapper.apply("EXISTS (SELECT 1 FROM rspu_variant v WHERE v.rspu_id = rspu_master.rspu_id"
                + " AND v.deleted_at IS NULL AND (v.status='active' OR v.status IS NULL)"
                + " AND COALESCE(v.dimensions->>'seat_count', v.dimensions->>'seatCount') = {0})",
                seatCount.trim());
        }
        if (StringUtils.hasText(color)) {
            wrapper.like("color_primary_name", color.trim());
        }
        if (StringUtils.hasText(material)) {
            wrapper.apply("material_tags @> {0}::jsonb", toJsonArray(material.trim()));
        }
        if (priceMin != null) {
            wrapper.apply(wrapper.displayPrice(catalogMarkup)+" >= {0}",priceMin);
        }
        if (priceMax != null) {
            wrapper.apply(wrapper.displayPrice(catalogMarkup)+" <= {0}",priceMax);
        }
        Page<RspuMaster> pageParam = new Page<>(safePage, safeSize);
        String mode = sort == null ? "" : sort;
        if (match != null) {
            pageParam.setTotal(rspuMapper.selectCount(wrapper));
            pageParam.setSearchCount(false);
            String secondary = switch (mode) {
                case "price_asc" -> wrapper.displayPrice(catalogMarkup)+" ASC NULLS LAST, created_at DESC";
                case "price_desc" -> wrapper.displayPrice(catalogMarkup)+" DESC NULLS LAST, created_at DESC";
                default -> "created_at DESC";
            };
            wrapper.orderByMatch(match, false, secondary, mode.equals("price_asc") || mode.equals("price_desc"));
        } else {
            switch (mode) {
                case "price_asc" -> wrapper.last("ORDER BY "+wrapper.displayPrice(catalogMarkup)+" ASC NULLS LAST, created_at DESC");
                case "price_desc" -> wrapper.last("ORDER BY "+wrapper.displayPrice(catalogMarkup)+" DESC NULLS LAST, created_at DESC");
                default -> wrapper.orderByDesc("created_at");
            }
        }

        Page<RspuMaster> pageResult = rspuMapper.selectPage(pageParam, wrapper);
        List<RspuMaster> records = pageResult.getRecords();
        if (records.isEmpty()) {
            return PageResult.of(pageResult.getTotal(), safePage, safeSize, List.of());
        }

        Map<String,BigDecimal> derived=records.stream().anyMatch(PricingService::derived)
            ?catalogMarkup.prices(records,false,null):Map.of();
        List<String> rspuIds = records.stream().map(RspuMaster::getRspuId).toList();
        Map<String, String> primaryImageMap = batchPrimaryImageUrls(rspuIds);
        Map<String, Long> variantCountMap = batchVariantCounts(rspuIds);

        List<PublicProductItemResponse> rows = records.stream().map(rspu -> {
            PublicProductItemResponse item = new PublicProductItemResponse();
            item.setRspuId(rspu.getRspuId());
            item.setRspuCode(rspu.getRspuCode());
            item.setProductName(rspu.getProductName());
            item.setCategoryCode(rspu.getCategoryCode());
            item.setCategoryPath(rspu.getCategoryPath());
            item.setPositioningLabel(rspu.getPositioningLabel());
            item.setColorPrimaryName(rspu.getColorPrimaryName());
            item.setMaterialTags(parseStringList(rspu.getMaterialTags()));
            item.setRetailPrice(PricingService.derived(rspu) ? derived.get(rspu.getRspuId()) : rspu.getRetailPrice());
            item.setPrimaryImageUrl(primaryImageMap.get(rspu.getRspuId()));
            item.setVariantCount(variantCountMap.getOrDefault(rspu.getRspuId(), 0L).intValue());
            item.setCreatedAt(rspu.getCreatedAt());
            return item;
        }).toList();
        return PageResult.of(pageResult.getTotal(), safePage, safeSize, rows);
    }

    /**
     * 空间入口列表：场景字典（启用）+ 每个空间一张代表图。
     *
     * <p>封面图手配优先（category_dict.image_id，V35），
     * 无手配时回退"该场景下最新在售产品的主图"。</p>
     *
     * @return 空间入口列表
     */
    public List<PublicSceneResponse> listScenes() {
        List<CategoryDict> scenes = dictService.listByType(DICT_TYPE_SCENE);
        return scenes.stream().map(scene -> {
            PublicSceneResponse item = new PublicSceneResponse();
            item.setSceneCode(scene.getDictCode());
            item.setSceneName(scene.getDictName());
            item.setSceneNameEn(scene.getDictNameEn());
            item.setImageUrl(StringUtils.hasText(scene.getImageId())
                ? imageUrl(scene.getImageId())
                : findSceneRepresentImage(scene.getDictCode()));
            return item;
        }).toList();
    }

    /**
     * 类目两级树：category_dict 按 parent_code 组装（当前种子为单层，roots 即全部类目）。
     *
     * @return 类目树根节点列表
     */
    public List<PublicCategoryResponse> listCategories() {
        List<CategoryDict> all = dictService.listByType(DICT_TYPE_CATEGORY);
        Map<String, List<CategoryDict>> childrenByParent = all.stream()
            .filter(d -> StringUtils.hasText(d.getParentCode()))
            .collect(Collectors.groupingBy(CategoryDict::getParentCode));
        return all.stream()
            .filter(d -> !StringUtils.hasText(d.getParentCode()))
            .map(d -> toCategoryNode(d, childrenByParent))
            .toList();
    }

    private PublicCategoryResponse toCategoryNode(CategoryDict dict,
            Map<String, List<CategoryDict>> childrenByParent) {
        PublicCategoryResponse node = new PublicCategoryResponse();
        node.setDictCode(dict.getDictCode());
        node.setDictName(dict.getDictName());
        node.setDictNameEn(dict.getDictNameEn());
        node.setSortOrder(dict.getSortOrder());
        List<PublicCategoryResponse> children = childrenByParent
            .getOrDefault(dict.getDictCode(), List.of())
            .stream()
            .map(child -> toCategoryNode(child, childrenByParent))
            .toList();
        node.setChildren(children);
        return node;
    }

    /**
     * 批量查询产品主图地址。
     *
     * @param rspuIds 产品 ID 列表
     * @return rspuId → 主图访问地址
     */
    private Map<String, String> batchPrimaryImageUrls(List<String> rspuIds) {
        QueryWrapper<ImageAssets> wrapper = primaryImages()
            .in("rspu_id", rspuIds)
            .orderByDesc("created_at");
        List<ImageAssets> images = imageAssetsMapper.selectList(wrapper);
        Map<String, String> result = new HashMap<>();
        for (ImageAssets image : images) {
            // 按创建时间倒序遍历，putIfAbsent 保留每个产品最新一张
            result.putIfAbsent(image.getRspuId(), imageUrl(image.getImageId()));
        }
        return result;
    }

    /**
     * 批量统计变体数量。
     *
     * @param rspuIds 产品 ID 列表
     * @return rspuId → 变体数
     */
    private Map<String, Long> batchVariantCounts(List<String> rspuIds) {
        List<Map<String, Object>> rows = rspuVariantMapper.selectMaps(new QueryWrapper<RspuVariant>()
            .select("rspu_id", "COUNT(*) AS cnt")
            .and(v -> v.eq("status", STATUS_ACTIVE).or().isNull("status"))
            .in("rspu_id", rspuIds)
            .groupBy("rspu_id"));
        Map<String, Long> result = new HashMap<>();
        for (Map<String, Object> row : rows) {
            result.put((String) row.get("rspu_id"), ((Number) row.get("cnt")).longValue());
        }
        return result;
    }

    /**
     * 查询空间代表图：该场景下最新在售产品的主图。
     *
     * @param sceneCode 场景字典码
     * @return 图片访问地址，无在售产品图时为 null
     */
    private String findSceneRepresentImage(String sceneCode) {
        List<ImageAssets> images = imageAssetsMapper.selectList(primaryImages()
            .apply("rspu_id IN (SELECT rspu_id FROM rspu_scene WHERE scene_code = {0})", sceneCode)
            .apply("rspu_id IN (SELECT rspu_id FROM rspu_master WHERE status = {0} AND deleted_at IS NULL)",
                STATUS_ACTIVE)
            .orderByDesc("created_at")
            .last("LIMIT 1"));
        return images.isEmpty() ? null : imageUrl(images.get(0).getImageId());
    }

    /**
     * 公开商品详情（仅在售 active 产品，下架/不存在一律 404）。
     *
     * <p>目录与规格只返回可展示的售价。</p>
     *
     * @param rspuId RSPU ID
     * @return 商品详情（含全部图片与变体）
     */
    public PublicProductDetailResponse getProductDetail(String rspuId) {
        RspuMaster rspu = rspuMapper.selectById(rspuId);
        if (rspu == null || !STATUS_ACTIVE.equals(rspu.getStatus())) {
            throw new ResourceNotFoundException("商品不存在或已下架");
        }

        PublicProductDetailResponse detail = new PublicProductDetailResponse();
        detail.setRspuId(rspu.getRspuId());
        detail.setRspuCode(rspu.getRspuCode());
        detail.setProductName(rspu.getProductName());
        detail.setCategoryCode(rspu.getCategoryCode());
        detail.setCategoryPath(rspu.getCategoryPath());
        detail.setPositioningLabel(rspu.getPositioningLabel());
        detail.setColorPrimaryName(rspu.getColorPrimaryName());
        detail.setColorSecondary(rspu.getColorSecondary());
        detail.setMaterialTags(parseStringList(rspu.getMaterialTags()));
        detail.setFabricTags(parseStringList(rspu.getFabricTags()));
        detail.setDescription(rspu.getDescription());
        detail.setRetailPrice(PricingService.derived(rspu)
            ?catalogMarkup.prices(List.of(rspu),false,null).get(rspuId):rspu.getRetailPrice());
        detail.setReferencePriceBand(rspu.getReferencePriceBand());
        detail.setProductLevel(rspu.getProductLevel());
        detail.setWarrantyYears(rspu.getWarrantyYears());
        var sixDim = com.rsdp.util.SixDimTags.read(rspu.getSixDimTags());
        detail.setSixDimTags(sixDim);
        Map<String, List<String>> displayTags = new java.util.LinkedHashMap<>(sixDim);
        if (sixDim.containsKey("E")) {
            Map<String, String> materialNames = new java.util.HashMap<>();
            for (String dict : List.of("material", "fabric")) {
                dictService.listAllByType(dict).forEach(item ->
                    materialNames.put(dict + ":" + item.getDictCode(), item.getDictName()));
            }
            displayTags.put("E", sixDim.get("E").stream().map(v -> materialNames.getOrDefault(v, v)).toList());
        }
        // A code can retain its original spelling after the display name has changed.
        sixDim.forEach((dim, values) -> {
            if ("E".equals(dim) || values.isEmpty()) return;
            Map<String, String> names = new java.util.HashMap<>();
            dictService.listByType("six_dim_" + dim).forEach(item ->
                names.put(item.getDictCode(), item.getDictName()));
            displayTags.put(dim, values.stream().map(value -> names.getOrDefault(value, value)).toList());
        });
        detail.setSixDimTagLabels(displayTags);
        detail.setKeySpecs(parseObjectMap(rspu.getKeySpecs()));
        detail.setCreatedAt(rspu.getCreatedAt());
        detail.setVariants(listVariantItems(rspu));
        var active = detail.getVariants().stream().map(PublicProductDetailResponse.VariantItem::getVariantId)
            .collect(Collectors.toSet());
        detail.setImages(listImageItems(rspuId, active));
        return detail;
    }

    // 有绑定时以绑定为准。Excel 可将规格图提升为封面而不填写资源的旧 variant_id 列。
    private QueryWrapper<ImageAssets> primaryImages() {
        return new QueryWrapper<ImageAssets>().eq("is_primary", true).apply("""
            (EXISTS (
                SELECT 1 FROM product_image_binding b
                LEFT JOIN rspu_variant v ON v.rspu_id=b.rspu_id AND v.variant_id=b.variant_id
                WHERE b.image_id=image_assets.image_id AND b.rspu_id=image_assets.rspu_id
                  AND (b.variant_id IS NULL OR (v.variant_id IS NOT NULL AND v.deleted_at IS NULL
                       AND (v.status='active' OR v.status IS NULL))))
             OR (NOT EXISTS (SELECT 1 FROM product_image_binding b
                              WHERE b.image_id=image_assets.image_id AND b.rspu_id=image_assets.rspu_id)
                 AND (image_assets.variant_id IS NULL OR EXISTS (
                     SELECT 1 FROM rspu_variant v
                     WHERE v.variant_id=image_assets.variant_id AND v.rspu_id=image_assets.rspu_id
                       AND v.deleted_at IS NULL AND (v.status='active' OR v.status IS NULL)))))
            """);
    }

    // 新绑定按资源聚合，防止多规格共享图在画廊重复。旧图仍读取单规格列。
    private List<PublicProductDetailResponse.ImageItem> listImageItems(String rspuId, java.util.Set<String> active) {
        List<ImageAssets> images = imageAssetsMapper.selectList(new QueryWrapper<ImageAssets>()
            .eq("rspu_id", rspuId)
            .orderByDesc("is_primary")
            .orderByAsc("display_order", "created_at", "image_id"));
        if (images.isEmpty()) return List.of();
        var bindings = imageAssetsMapper.bindings(rspuId).stream().collect(Collectors.groupingBy(ImageBinding::imageId));
        var result = new ArrayList<PublicProductDetailResponse.ImageItem>();
        for (var image : images) {
            var links = bindings.getOrDefault(image.getImageId(), List.of());
            boolean whole = links.isEmpty() ? image.getVariantId() == null
                : links.stream().anyMatch(b -> b.variantId() == null);
            var targets = links.isEmpty() ? java.util.stream.Stream.ofNullable(image.getVariantId())
                : links.stream().map(ImageBinding::variantId).filter(java.util.Objects::nonNull);
            var ids = targets.filter(active::contains).distinct().sorted().toList();
            if (!whole && ids.isEmpty()) continue;
            var item = new PublicProductDetailResponse.ImageItem();
            item.setImageId(image.getImageId());
            item.setUrl(imageUrl(image.getImageId()));
            item.setPrimary(image.getPrimary());
            item.setVariantId(!whole && ids.size() == 1 ? ids.getFirst() : null);
            item.setVariantIds(whole ? List.of() : ids);
            item.setPrimaryVariantIds(links.stream().filter(ImageBinding::primary).map(ImageBinding::variantId)
                .filter(java.util.Objects::nonNull).filter(active::contains).distinct().sorted().toList());
            result.add(item);
        }
        return result;
    }

    /**
     * 查询产品变体的展示资料及对外销售价。
     *
     * @param rspu 款式主档
     * @return 变体项列表
     */
    private List<PublicProductDetailResponse.VariantItem> listVariantItems(RspuMaster rspu) {
        List<RspuVariant> variants = rspuVariantMapper.selectList(new QueryWrapper<RspuVariant>()
            .eq("rspu_id", rspu.getRspuId())
            .and(v -> v.eq("status", STATUS_ACTIVE).or().isNull("status"))
            .orderByAsc("created_at"));
        Map<String,BigDecimal> derived=PricingService.derived(rspu)?catalogMarkup.prices(List.of(rspu),true,null):Map.of();
        return variants.stream().map(variant -> {
            PublicProductDetailResponse.VariantItem item = new PublicProductDetailResponse.VariantItem();
            item.setVariantId(variant.getVariantId());
            item.setDisplayName(variant.getDisplayName());
            item.setVariantCode(variant.getVariantCode());
            item.setSizeCode(variant.getSizeCode());
            item.setSizeText(variant.getSizeText());
            item.setDimensions(parseObjectMap(variant.getDimensions()));
            item.setColorCode(variant.getColorCode());
            item.setColorText(variant.getColorText());
            item.setMaterialCode(variant.getMaterialCode());
            item.setMaterialText(variant.getMaterialText());
            item.setRetailPrice(derived.getOrDefault(variant.getVariantId(),PricingService.catalogSalePrice(rspu, variant)));
            return item;
        }).toList();
    }

    private Map<String, Object> parseObjectMap(String json) {
        if (!StringUtils.hasText(json)) {
            return Map.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<Map<String, Object>>() {});
        } catch (Exception e) {
            return Map.of();
        }
    }

    private String imageUrl(String imageId) {
        return StringUtils.hasText(imageId) ? "/api/v1/images/" + imageId : null;
    }

    private String toJsonArray(String value) {
        try {
            return objectMapper.writeValueAsString(List.of(value));
        } catch (Exception e) {
            return "[]";
        }
    }

    private List<String> parseStringList(String json) {
        if (!StringUtils.hasText(json)) {
            return new ArrayList<>();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<List<String>>() {});
        } catch (Exception e) {
            return new ArrayList<>();
        }
    }
}
