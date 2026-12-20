package com.rsdp.util;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link SizeSpecParser} 单元测试。
 *
 * <p>核心契约：只有明确写出 ≥2 个规格的文字才返回非空列表；
 * 单尺寸、无尺寸、易混淆文本一律返回空列表（调用方维持单变体行为）。</p>
 */
class SizeSpecParserTest {

    @Test
    void entryPreservesOriginalTextAndUsesConfirmedUnitsForEachSize() {
        var specs = SizeSpecParser.parse("180.5*80*90/200*85*95");
        var first = SizeSpecParser.forEntry(specs.getFirst(),"cm");
        assertEquals("180.5*80*90",first.sizeText());
        assertEquals("mm",first.dimensions().getUnit());
        assertEquals(1805,first.dimensions().getW());
        assertEquals(800,first.dimensions().getD());
        var second = SizeSpecParser.forEntry(specs.getLast(),"cm");
        assertEquals("mm",second.dimensions().getUnit());
        assertEquals(950,second.dimensions().getH());
        var round = SizeSpecParser.forEntry(SizeSpecParser.parseFirst("Φ1.2×0.75m"),null);
        assertEquals(1200,round.dimensions().getD());
        assertEquals(750,round.dimensions().getH());
    }

    @Test
    void entryRefusesUnitConflictsAndFractionalMillimetres() {
        var spec = SizeSpecParser.parseFirst("180*80*90厘米");
        org.junit.jupiter.api.Assertions.assertThrows(com.rsdp.exception.BusinessException.class,
            () -> SizeSpecParser.forEntry(spec,"mm"));
        org.junit.jupiter.api.Assertions.assertThrows(com.rsdp.exception.BusinessException.class,
            () -> SizeSpecParser.forEntry(SizeSpecParser.parseFirst("1.0001*2*3"),"m"));
    }

    // ---------- 多组三维/二维尺寸 ----------

    @Test
    void parsesMultipleWhdGroupsSeparatedBySlash() {
        List<SizeSpecParser.SizeSpec> specs = SizeSpecParser.parse("2380*840*910/2600*840*910");
        assertEquals(2, specs.size());
        assertEquals(2380, specs.get(0).dimensions().getW());
        assertEquals(910, specs.get(0).dimensions().getH());
        assertEquals(2600, specs.get(1).dimensions().getW());
        assertNotNull(specs.get(0).sizeText());
    }

    @Test
    void parsesMultipleWhdGroupsWithUnitAndSemicolon() {
        List<SizeSpecParser.SizeSpec> specs = SizeSpecParser.parse("1.8×0.8×0.75m；2.0×0.9×0.75m");
        assertEquals(2, specs.size());
        assertEquals("m", specs.get(0).dimensions().getUnit());
    }

    @Test
    void parsesMultilineDimensions() {
        List<SizeSpecParser.SizeSpec> specs = SizeSpecParser.parse("尺寸：2380*840*910mm\n2600*840*910mm");
        assertEquals(2, specs.size());
    }

    // ---------- 单值枚举列表 ----------

    @Test
    void parsesSingleValueEnumWithMeter() {
        List<SizeSpecParser.SizeSpec> specs = SizeSpecParser.parse("1.8m/2.0m/2.2m");
        assertEquals(3, specs.size());
        assertEquals("1.8m", specs.get(0).sizeText());
        // 小数值不做单位换算，仅保留 sizeText
        assertNull(specs.get(0).dimensions());
    }

    @Test
    void parsesSingleValueEnumWithMm() {
        List<SizeSpecParser.SizeSpec> specs = SizeSpecParser.parse("1800/2000/2200mm");
        // 只有末段带单位，前段无单位不命中 → 保守不展开
        assertTrue(specs.isEmpty());
    }

    @Test
    void parsesSingleValueEnumEachWithMm() {
        List<SizeSpecParser.SizeSpec> specs = SizeSpecParser.parse("1800mm/2000mm/2200mm");
        assertEquals(3, specs.size());
        assertEquals(1800, specs.get(0).dimensions().getW());
        assertEquals("mm", specs.get(0).dimensions().getUnit());
    }

    @Test
    void parsesSingleValueEnumWithChineseUnit() {
        List<SizeSpecParser.SizeSpec> specs = SizeSpecParser.parse("1.8米、2.0米");
        assertEquals(2, specs.size());
        assertEquals("1.8米", specs.get(0).sizeText());
    }

    // ---------- 档位枚举 ----------

    @Test
    void parsesGradeEnumWithSizeContext() {
        List<SizeSpecParser.SizeSpec> specs = SizeSpecParser.parse("尺寸：大/中/小");
        assertEquals(3, specs.size());
        assertEquals("大", specs.get(0).sizeText());
        assertNull(specs.get(0).dimensions());
    }

    @Test
    void parsesGradeEnumWithHaoSuffix() {
        List<SizeSpecParser.SizeSpec> specs = SizeSpecParser.parse("规格：大号/中号/小号");
        assertEquals(3, specs.size());
    }

    @Test
    void rejectsGradeEnumWithoutContext() {
        // 无"尺寸/规格/大小"上下文时不启用档位解析
        assertTrue(SizeSpecParser.parse("大/中/小").isEmpty());
    }

    // ---------- 负例：一律不展开 ----------

    @Test
    void rejectsSingleDimension() {
        assertTrue(SizeSpecParser.parse("2380*840*910mm").isEmpty());
    }

    @Test
    void rejectsMaterialWordsLikeXiaoPiNi() {
        assertTrue(SizeSpecParser.parse("小牛皮").isEmpty());
        assertTrue(SizeSpecParser.parse("材质：小牛皮/大荔枝纹").isEmpty());
    }

    @Test
    void rejectsBlankAndGarbage() {
        assertTrue(SizeSpecParser.parse((String) null).isEmpty());
        assertTrue(SizeSpecParser.parse("").isEmpty());
        assertTrue(SizeSpecParser.parse("详见附图").isEmpty());
        assertTrue(SizeSpecParser.parse().isEmpty());
    }

    @Test
    void rejectsUnitlessNumbers() {
        // 无单位数字串不拆，防误拆型号/货号
        assertTrue(SizeSpecParser.parse("2380/2600").isEmpty());
    }

    // ---------- 多文本合并与去重 ----------

    @Test
    void mergesMultipleTexts() {
        List<SizeSpecParser.SizeSpec> specs = SizeSpecParser.parse(null, "备注：1.8m/2.0m");
        assertEquals(2, specs.size());
    }

    @Test
    void dedupesRepeatedSpecs() {
        List<SizeSpecParser.SizeSpec> specs = SizeSpecParser.parse("1.8m/2.0m/1.8m");
        assertEquals(2, specs.size());
    }

    @Test
    void excludesAccessorySizeLikeFootstool() {
        // 实测案例：扶摇沙发规格文字含 3 组沙发尺寸 + 1 组脚踏尺寸，脚踏应排除
        List<SizeSpecParser.SizeSpec> specs = SizeSpecParser.parse(
            "2380*840*910/2600*840*910\n2800*840*910（分体）\n踏：960*600*400");
        assertEquals(3, specs.size());
        assertTrue(specs.stream().noneMatch(s -> s.sizeText().contains("960")));
    }

    @Test
    void parseFirstReturnsSingleWhdSpec() {
        // 单规格 W*D*H（含换行附加信息）：parse 按保守约束返回空，parseFirst 应提取首个规格
        SizeSpecParser.SizeSpec spec = SizeSpecParser.parseFirst("605*590*810\n坐高450");
        assertNotNull(spec);
        assertEquals("605*590*810", spec.sizeText());
        assertEquals(605, spec.dimensions().getW());
        assertEquals(590, spec.dimensions().getD());
        assertEquals(810, spec.dimensions().getH());
    }

    @Test
    void parseFirstReturnsNullForGarbageAndSkipsAccessory() {
        assertNull(SizeSpecParser.parseFirst("1张/箱", null));
        // 配件标注段跳过，取后续有效段
        SizeSpecParser.SizeSpec spec = SizeSpecParser.parseFirst("踏：960*600*400\n2380*840*910");
        assertNotNull(spec);
        assertEquals("2380*840*910", spec.sizeText());
    }

    @Test
    void ignoresComponentsEvenWhenLabelAndSizeAreOnSeparateLines() {
        for (String label : List.of("座板内空\n460*460*50", "座板内空500/460*430", "内空530*450",
                "包装尺寸：630*545*600MM", "【铁架】Φ22*1.5钢架", "22*1.5钢架")) {
            assertNull(SizeSpecParser.parseFirst(label));
            String row = "530*540*760\n" + label;
            assertTrue(SizeSpecParser.parse(row).isEmpty());
            assertEquals("530*540*760", SizeSpecParser.parseFirst(row).sizeText());
        }
    }

    @Test
    void separatesLabelledProductAndPackagingWithoutSplittingComponentWidths() {
        for (String source : List.of("产品尺寸：1800×800×750mm / 包装尺寸：1900×900×850mm",
                "外箱1900×900×850mm/成品尺寸：1800×800×750mm",
                "1800×800×750mm/座板内空500/460*430/脚踏：400*300*250",
                "1800×800×750mm / Carton Size: 190×90×85cm")) {
            assertTrue(SizeSpecParser.parse(source).isEmpty(), source);
            assertEquals("1800×800×750mm", SizeSpecParser.parseFirst(source).sizeText());
            var sizes = OcrPostProcessor.parseDimensions(source);
            assertEquals(1, sizes.size(), source);
            assertEquals(1800, sizes.getFirst().getW());
            assertEquals(750, sizes.getFirst().getH());
            assertEquals("mm", sizes.getFirst().getUnit());
        }
        assertNull(SizeSpecParser.parseFirst("包装尺寸：1900/2000*800*750/座板内空500/460*430"));
        assertEquals(2, SizeSpecParser.parse("1600*800*730/1800*800*730/包装尺寸1900*900*850").size());
    }

    @Test
    void roundDiameterIsBothFootprintAxes() {
        var spec = SizeSpecParser.parseFirst("Φ400*440mm");
        assertEquals("Φ400*440mm", spec.sizeText());
        assertEquals(400, spec.dimensions().getW());
        assertEquals(400, spec.dimensions().getD());
        assertEquals(440, spec.dimensions().getH());
    }

    @Test
    void handlesSharedWidthsWithoutSplittingSeatLabelsOrGuessingHeight() {
        var specs = SizeSpecParser.parse("2200/1800/1640*820*780（3）");
        assertEquals(List.of(2200, 1800, 1640), specs.stream().map(v -> v.dimensions().getW()).toList());
        assertEquals("1800*800*780", SizeSpecParser.parseFirst("1800/2300/*800*780").sizeText());
        assertEquals("1600*800*730", SizeSpecParser.parse("1600/2000*800*730 (2/3)").getFirst().sizeText());
        assertTrue(SizeSpecParser.hasSharedWidths("1800/2300/*800*780"));
        assertEquals(List.of("1600*800*730", "2000*800*730"),
            SizeSpecParser.parse("规格：W1600 / w2000*800*730").stream().map(v -> v.sizeText()).toList());
        assertTrue(SizeSpecParser.parse("870*810/750*810/420H").isEmpty());
        assertNull(SizeSpecParser.parseFirst("870*810/750*810/420H"));
    }

    @Test
    void ocrUsesSameProductRulesAndKeepsHeightRangesOutOfScalarHeight() {
        assertTrue(OcrPostProcessor.parseDimensions("包装尺寸：650*340*660MM\nΦ22*1.5钢架").isEmpty());
        var dims = OcrPostProcessor.parseDimensions("600*675*895-965mm\n内空 510*460");
        assertEquals(1, dims.size());
        assertEquals(675, dims.getFirst().getD());
        assertNull(dims.getFirst().getH());
        assertEquals("mm", OcrPostProcessor.parseDimensions("Φ410*450").getFirst().getUnit());
    }
}
