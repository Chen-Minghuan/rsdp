package com.rsdp.service.entry;

import com.rsdp.dto.request.*;
import com.rsdp.dto.response.PriceColumnInfo;
import com.rsdp.exception.BusinessException;
import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class EntryAmountsTest {
    @Test void numericPriceNeedsAnExplicitDecisionInBothFormats() throws Exception {
        for (Workbook book:List.of(new XSSFWorkbook(),new HSSFWorkbook())) try (book) {
            var source=book.createSheet().createRow(3);
            var cell=source.createCell(0);
            cell.setCellValue(321.85);
            var style=book.createCellStyle();
            style.setDataFormat(book.createDataFormat().getFormat("0"));
            cell.setCellStyle(style);
            source.createCell(1).setCellValue(1567);
            source.createCell(2).setCellValue("满十件100");
            source.createCell(3).setCellValue(12.345);
            source.createCell(4).setCellValue(7);
            var row=new HashMap<>(Map.of("出厂价","322","档位","￥1,567.00","含税","满十件100","批发","12.35",
                "自选","0007","__rowIndex__","4","__entrySection__","1"));
            EntryAmounts.read(source,Map.of(0,"出厂价",1,"档位",2,"含税",3,"批发",4,"自选"),row);
            assertEquals("321.85",row.get("出厂价"));
            assertEquals("322",EntryAmounts.displays(row).get("出厂价"));
            assertNotNull(ExcelPriceRules.entryPriceIssue(row,"出厂价"));
            assertNull(ExcelPriceRules.entryPriceIssue(row,"档位"));
            assertNotNull(ExcelPriceRules.entryPriceIssue(row,"含税"));
            var edit=new PreviewEdit();
            edit.setHeader("出厂价");
            edit.setRowIndex(4);
            edit.setValue("321.85");
            ExcelRowCleaning.applyPreviewEdits(List.of(row),List.of(edit));
            assertNull(ExcelPriceRules.entryPriceIssue(row,"出厂价"));
            edit.setHeader("批发");
            edit.setValue("12.345");
            ExcelRowCleaning.applyPreviewEdits(List.of(row),List.of(edit));
            assertNotNull(ExcelPriceRules.entryPriceIssue(row,"批发"));
            EntryAmounts.restoreFields(List.of(row),Map.of("自选","externalCode"));
            assertEquals("0007",row.get("自选"));
            assertFalse(EntryAmounts.differs(row,"自选"));
            assertNull(EntryAmounts.missing(row,List.of("出厂价","空列")));
            assertNotNull(EntryAmounts.missing(row,List.of("空列")));
            assertNull(EntryAmounts.missing(row,List.of()));
        }
    }

    @Test void materialEvidenceNeverSilentlyChoosesFactory() {
        var prices=new ArrayList<PriceColumnInfo>();
        var headers=Map.of(0,"SA\n布艺",1,"全头层牛皮",2,"另议",3,"销售价",4,"未税单价",5,"数量",6,"面价",7,"冬款");
        var sample=Map.of(0,"100",1,"200",2,"300",3,"400",4,"500",5,"600",6,"700");
        EntryColumns.addPriceOptions(headers,List.of(sample,sample,sample,Map.of(7,"120")),Map.of(),prices);
        assertEquals(3,prices.size());
        assertEquals(2,prices.stream().filter(p -> "review".equals(p.getRole())).count());
        var manual=prices.stream().filter(p->Boolean.TRUE.equals(p.getManualOnly())).findFirst().orElseThrow();
        assertEquals("冬款",manual.getHeader());
        var request=new ExcelAiMappingRequest();
        request.setPriceColumnSelections(List.of(new PriceColumnSelection("冬款","factory")));
        assertEquals(List.of(manual),ExcelPriceRules.resolveSelectedPriceColumns(prices,request,true));
        assertThrows(BusinessException.class,()->EntryColumns.checkPrices(request,List.of()));
        request.setMapping(Map.of("冬款","externalCode"));
        assertThrows(BusinessException.class,()->EntryColumns.checkPrices(request,List.of("冬款")));
    }

    @Test void oneModelIndependentOfSourceOrder() {
        for (var order:List.of(List.of("产品型号","SAP编码","编号"),List.of("编号","产品型号","SAP编码"))) {
            var mapping=new LinkedHashMap<String,String>();
            order.forEach(h -> mapping.put(h,"externalCode"));
            assertThrows(BusinessException.class,()->EntryColumns.requireUniqueModel(mapping));
            EntryColumns.suggestModel(mapping);
            assertEquals(Map.of("产品型号","externalCode"),mapping);
            assertEquals("PC-4201", ExcelRowFields.resolveRowExternalCode(Map.of("编号","1","产品型号","PC-4201"),mapping));
        }
    }
}
