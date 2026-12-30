package com.rsdp.service.entry;

import com.rsdp.dto.request.ExcelAiMappingRequest;
import com.rsdp.dto.request.PriceColumnSelection;
import com.rsdp.dto.request.PreviewEdit;
import com.rsdp.dto.response.PriceColumnInfo;
import com.rsdp.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ExcelPriceRulesTest {

    @Test void formulaCacheRequiresSeparateConfirmationAndValidAmount() {
        for (String raw : List.of("2580", "0", "10.234")) {
            var row = new java.util.HashMap<>(Map.of("__rowIndex__", "8", "__entrySection__", "1",
                "__formula__单价", "B8*C8", "单价", raw));
            var edit = new PreviewEdit();
            edit.setRowIndex(8);
            edit.setHeader("单价");
            edit.setValue(raw);
            ExcelRowCleaning.applyPreviewEdits(List.of(row), List.of(edit));
            assertEquals("「单价」含公式报价，请单独核价", ExcelPriceRules.entryPriceIssue(row, "单价"));
            edit.setConfirmedPrice(true);
            ExcelRowCleaning.applyPreviewEdits(List.of(row), List.of(edit));
            if ("2580".equals(raw)) {
                assertNull(ExcelPriceRules.entryPriceIssue(row, "单价"));
                assertEquals("公式原值核实", row.get("__manual__单价"));
            } else assertNull(row.get("__manual__单价"));
        }
    }

    @Test
    void legacyPricesUseOnlyTheFirstLine() {
        assertEquals(new BigDecimal("4700"), ExcelPriceRules.parseLegacyPrice("4700\n特惠价"));
        assertEquals(new BigDecimal("3000"), ExcelPriceRules.parseLegacyPrice("3000\n元/平方"));
        assertEquals(new BigDecimal("8000"), ExcelPriceRules.parseLegacyPrice("8000\n左+右"));
        assertEquals(new BigDecimal("3000"), ExcelPriceRules.parseLegacyPrice("¥3,000"));
        assertEquals(new BigDecimal("2450.5"), ExcelPriceRules.parseLegacyPrice("2450.5"));
        assertNull(ExcelPriceRules.parseLegacyPrice("元/平方"));
        assertNull(ExcelPriceRules.parseLegacyPrice("特惠价"));
        assertNull(ExcelPriceRules.parseLegacyPrice("特惠价\n4700"));
    }

    @Test
    void recognizesOnlyMaterialHeadersSupportedByNumericCells() {
        var prices = List.of("100", "200", "320");
        assertEquals("常规面料", ExcelPriceRules.entryGradeHeader("常规面料单价（元）", prices));
        assertEquals("布艺/西皮", ExcelPriceRules.entryGradeHeader("布艺/西皮", prices));
        assertNull(ExcelPriceRules.entryGradeHeader("超常规面料另行报价", prices));
        assertNull(ExcelPriceRules.entryGradeHeader("布艺/西皮", List.of("红", "蓝", "白")));
    }

    @Test
    void draftRequiresASinglePositiveAmount() {
        assertEquals(new BigDecimal("3000.50"), ExcelPriceRules.parseEntryPrice(" ￥3,000.50 元 "));
        assertNull(ExcelPriceRules.parseEntryPrice(null));
        for (String raw : List.of("", "4700\n特惠价", "0", "-100", "1.234", "1,20", "200/300")) {
            assertNull(ExcelPriceRules.parseEntryPrice(raw), raw);
        }
    }

    @Test
    void formulasRequireVerificationOrManualEntry() {
        assertEquals("「单价」含公式报价，请单独核价",
            ExcelPriceRules.entryPriceIssue(Map.of("单价", "20", "__formula__单价", "B2"), "单价"));
        for (String marker : List.of("__checked__单价", "__manual__单价")) {
            assertNull(ExcelPriceRules.entryPriceIssue(
                Map.of("单价", "20", "__formula__单价", "B2", marker, "1"), "单价"));
        }
    }

    @Test
    void verifiedPricesStillNeedValidAmounts() {
        assertEquals("「单价」请填写单一正数金额，最多两位小数",
            ExcelPriceRules.entryPriceIssue(
                Map.of("单价", "0", "__formula__单价", "B2", "__checked__单价", "1"), "单价"));
        assertNull(ExcelPriceRules.entryPriceIssue(Map.of(), "单价"));
    }

    @Test
    void combinedGradeNeedsThreeSamplesAndAtLeastEightyPercentPrices() {
        assertNull(ExcelPriceRules.entryGradeHeader("布艺/西皮", List.of("1", "2")));
        assertEquals("布艺/西皮", ExcelPriceRules.entryGradeHeader("布艺/西皮", List.of("1", "2", "3", "4", "无")));
        assertNull(ExcelPriceRules.entryGradeHeader("布艺/西皮", List.of("1", "2", "3", "无", "无")));
    }

    @Test
    void filterSelectedPriceColumns_shouldDistinguishNullAndEmptySelection() {
        // P2-10：null（未提供）→ 默认全部；显式空数组 [] → 不选任何价格列
        PriceColumnInfo p1 = new PriceColumnInfo();
        p1.setHeader("价格-A级布");
        PriceColumnInfo p2 = new PriceColumnInfo();
        p2.setHeader("价格-AA级布");
        List<PriceColumnInfo> all = List.of(p1, p2);

        assertEquals(all, ExcelPriceRules.filterSelectedPriceColumns(all, null), "null 应兜底全选");
        assertEquals(List.of(), ExcelPriceRules.filterSelectedPriceColumns(all, List.of()), "显式空数组应返回空");
        assertEquals(List.of(p1), ExcelPriceRules.filterSelectedPriceColumns(all, List.of("价格-A级布")));
    }

    @Test
    void draftExcludesUndecidedPricesAndConfirmationRequiresAChoice() {
        PriceColumnInfo pending = new PriceColumnInfo();
        pending.setHeader("价格");
        pending.setRole("review");
        var request = new ExcelAiMappingRequest();
        assertEquals(List.of(), ExcelPriceRules.resolveSelectedPriceColumns(List.of(pending), request, true));
        assertThrows(BusinessException.class,
            () -> ExcelPriceRules.resolveSelectedPriceColumns(List.of(pending), request));
        request.setPriceColumnSelections(List.of(new PriceColumnSelection("价格", "factory")));
        assertEquals(List.of(pending), ExcelPriceRules.resolveSelectedPriceColumns(List.of(pending), request));
        assertEquals("factory", pending.getRole());
    }

    @Test
    void salesAndUntaxedColumnsCannotBecomeFactoryQuotes() {
        for (String header : List.of("未税出厂价", "零售价", "市场价")) {
            var price = new PriceColumnInfo();
            price.setHeader(header);
            price.setRole("sales");
            ExcelPriceRules.normalizeStoredPriceRole(price);
            assertEquals("none", price.getRole());
            var request = new ExcelAiMappingRequest();
            request.setPriceColumnSelections(List.of(new PriceColumnSelection(header, "factory")));
            assertEquals(List.of(), ExcelPriceRules.resolveSelectedPriceColumns(List.of(price), request));
        }
    }
}
