package com.rsdp.service.entry;

import com.rsdp.util.ExcelHeaderNormalizer;
import com.rsdp.util.ExcelImageExtractor;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ExcelHeaderMappingTest {

    @Test
    void publishedTemplateHasOneHeaderAndAnImageForEveryExample() throws Exception {
        Path web = Path.of("../web");
        org.junit.jupiter.api.Assumptions.assumeTrue(Files.isDirectory(web), "仅后端的构建镜像不含管理端静态资源");
        Path template = web.resolve("public/templates/产品导入标准模板.xlsx");
        byte[] bytes = Files.readAllBytes(template);
        var empty = ExcelWorkbookReader.parseExcelRaw(bytes, 0);
        var sections = ExcelSheetLayout.entrySections(ExcelWorkbookReader.parseExcelRaw(bytes, 1));
        assertEquals(1, sections.size(), "说明区不可被识别为另一组表头");
        var rows = ExcelSheetLayout.valuesOf(sections.getFirst());
        var layout = ExcelSheetLayout.detectHeaderLayout(rows);
        assertEquals(3, layout.dataStartIndex());
        assertEquals(3, empty.size());
        var headers = layout.mergedHeaders(rows);
        assertEquals(empty.getLast().values(), headers);

        var clean = new LinkedHashMap<Integer, String>();
        headers.forEach((col, label) -> clean.put(col, ExcelHeaderNormalizer.clean(label)));
        var mapping = ExcelHeaderMapping.postProcessMapping(Map.of(), clean, headers);
        var data = rows.subList(layout.dataStartIndex(), rows.size());
        ExcelHeaderMapping.refineProductColumnMappings(mapping.mapping(), clean, headers, data);
        assertEquals("categoryCode", mapping.mapping().get(headers.get(3)));
        assertEquals("productLevel", mapping.mapping().get(headers.get(4)));
        assertEquals("factory", mapping.priceColumns().getFirst().getRole());
        assertEquals(headers.size(), mapping.mapping().size() + mapping.priceColumns().size() + 1);

        var pictures = ExcelImageExtractor.extract(new MockMultipartFile("file", template.getFileName().toString(),
            "application/octet-stream", bytes));
        assertFalse(data.isEmpty());
        assertEquals(data.size(), pictures.size());
        for (int i = 0; i < data.size(); i++) {
            var images = pictures.get("1," + (i + layout.dataStartIndex()));
            assertNotNull(images);
            assertEquals(1, images.size());
            assertEquals(0, images.getFirst().colIndex());
        }
    }

    @Test
    void standardTemplateCountsAndWarrantyKeepTheirUnits() {
        var raw = Map.of(0, "数量（件）", 1, "保修年限（年）", 2, "数量（箱）", 3, "保修年限（月）");
        var clean = Map.of(0, "数量", 1, "保修年限", 2, "数量", 3, "保修年限");
        var result = ExcelHeaderMapping.postProcessMapping(Map.of(), clean, raw);
        assertEquals(Map.of("数量（件）", "quantity", "保修年限（年）", "warrantyYears"), result.mapping());
        assertTrue(result.priceColumns().isEmpty());
    }

    @Test
    void fuzzyMatchStandardField_shouldMapPriceHeadersToPriceColumnNotReferencePriceBand() {
        // 价格类表头走价格列通道，不再误映射为参考价格带
        assertEquals("__PRICE__:出厂价", ExcelHeaderMapping.fuzzyMatchStandardField("出厂价"));
        assertEquals("__PRICE__:销售价", ExcelHeaderMapping.fuzzyMatchStandardField("销售价"));
        assertEquals("__PRICE__:价格", ExcelHeaderMapping.fuzzyMatchStandardField("价格"));
        // 价格带类表头仍映射参考价格带
        assertEquals("referencePriceBand", ExcelHeaderMapping.fuzzyMatchStandardField("价格带"));
    }

    @Test
    void isEmbeddedImageHeader_shouldCoverStandardTemplateImageColumns() {
        // 标准模板图片列「主图URL/详情图URLs」必须被识别为图片列（图片列主图候选判定、
        // 清洗页商品卡片取图都依赖它；此前缺失导致锚定图片全部非候选、预览全量"无图"）
        assertTrue(ExcelHeaderMapping.isEmbeddedImageHeader("主图URL"));
        assertTrue(ExcelHeaderMapping.isEmbeddedImageHeader("详情图URLs"));
        assertTrue(ExcelHeaderMapping.isEmbeddedImageHeader("产品图样"));
        assertFalse(ExcelHeaderMapping.isEmbeddedImageHeader("型号"));
    }

    @Test
    void postProcessMapping_shouldKeepUrlMappingForHybridImageColumns() {
        // 混合图片列「主图URL」：URL 字段映射必须保留（内嵌提取与 URL 下载并行）；
        // 纯内嵌图片列「产品图样」的误映射仍被丢弃（既有行为不变）
        Map<String, String> aiMapping = Map.of(
            "主图URL", "primaryImageUrl",
            "产品图样", "primaryImageUrl",
            "型号", "externalCode");
        Map<Integer, String> headers = Map.of(0, "型号", 1, "主图URL", 2, "产品图样");
        var mapping = ExcelHeaderMapping.postProcessMapping(aiMapping, headers, headers).mapping();

        assertEquals("primaryImageUrl", mapping.get("主图URL"), "混合图片列应保留 URL 映射");
        assertNull(mapping.get("产品图样"), "纯内嵌图片列的误映射仍应丢弃");
        assertEquals("externalCode", mapping.get("型号"));
    }

    @Test
    void fuzzyMatchStandardField_shouldMapImageUrlHeadersToImageUrlFields() {
        // 含「图」+「url/链接」特征：单元格是链接文字，映射图片 URL 字段（修复"主图URL被丢弃"误伤）
        assertEquals("primaryImageUrl", ExcelHeaderMapping.fuzzyMatchStandardField("主图URL"));
        assertEquals("primaryImageUrl", ExcelHeaderMapping.fuzzyMatchStandardField("图片链接"));
        assertEquals("detailImageUrls", ExcelHeaderMapping.fuzzyMatchStandardField("详情图URLs"));
        // 表头清洗剥离英文后缀后的形态（clean("主图URL")→"主图"）同样命中：
        // 混合列由 postProcessMapping 的 URL 承载豁免保留映射，纯内嵌列仍被丢弃
        assertEquals("primaryImageUrl", ExcelHeaderMapping.fuzzyMatchStandardField("主图"));
        assertEquals("detailImageUrls", ExcelHeaderMapping.fuzzyMatchStandardField("详情图"));
        assertEquals("detailImageUrls", ExcelHeaderMapping.fuzzyMatchStandardField("附图"));
        // 纯图片列（内嵌图片）仍不映射，走内嵌提取
        assertNull(ExcelHeaderMapping.fuzzyMatchStandardField("产品图样"));
        assertNull(ExcelHeaderMapping.fuzzyMatchStandardField("PICTURE"));
    }

    @Test
    void fuzzyMatchStandardField_shouldPreferNarrowCodeAndVariantMatches() {
        // P1-3：码类窄匹配优先于颜色/尺寸宽匹配；「规格/模块」优先映射 variantDisplayName
        assertEquals("sizeCode", ExcelHeaderMapping.fuzzyMatchStandardField("尺寸码"));
        assertEquals("sizeCode", ExcelHeaderMapping.fuzzyMatchStandardField("SIZE CODE"));
        assertEquals("colorCode", ExcelHeaderMapping.fuzzyMatchStandardField("颜色码"));
        assertEquals("colorCode", ExcelHeaderMapping.fuzzyMatchStandardField("COLOR CODE"));
        assertEquals("variantDisplayName", ExcelHeaderMapping.fuzzyMatchStandardField("规格/模块"));
        // 「规格」单独出现仍映射 dimensions（既有行为不变）
        assertEquals("dimensions", ExcelHeaderMapping.fuzzyMatchStandardField("规格"));
        assertEquals("dimensions", ExcelHeaderMapping.fuzzyMatchStandardField("产品尺寸"));
        assertEquals("colorPrimaryName", ExcelHeaderMapping.fuzzyMatchStandardField("颜色"));
    }

    @Test
    void stripsPackagingAndDrawingDimensionsFromExistingTemplates() {
        Map<String, String> fields = ExcelHeaderMapping.sanitizeMapping(Map.of(
                "包装尺寸\n长*宽*高(MM)", "dimensions,description",
                "产品尺寸图", "dimensions", "总体积m³", "dimensions",
                "Carton Size", "dimensions", "尺寸(W*D*H)", "dimensions"));
        assertEquals(Map.of("包装尺寸\n长*宽*高(MM)", "description", "尺寸(W*D*H)", "dimensions"), fields);
    }

    @Test
    void inferLevelOnlyFromKnownGradesAndKeepCombinedProductIdentity() {
        var headers = Map.of(0, "系列名", 1, "产品型号", 2, "等级");
        var mapping = new LinkedHashMap<>(Map.of("系列名", "categoryCode", "产品型号", "externalCode"));
        ExcelHeaderMapping.refineProductColumnMappings(mapping, headers, headers,
            List.of(Map.of(0, "现代", 1, "CH101", 2, "A")));
        assertEquals(Map.of("产品型号", "externalCode,productName", "等级", "productLevel"), mapping);
        mapping.clear();
        ExcelHeaderMapping.refineProductColumnMappings(mapping, headers, headers, List.of(Map.of(2, "一级")));
        assertTrue(mapping.isEmpty());
    }
}
