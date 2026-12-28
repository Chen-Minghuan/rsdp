package com.rsdp.service.entry;

import com.rsdp.dto.request.EntryTaskRequest.Specification;
import com.rsdp.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

class EntryP1Test {
    private static final Map<String,String> COLUMNS=Map.of("型号","externalCode","品名","productName","尺寸","dimensions");

    private static Specification choice(String action,String structure) {
        return new Specification(structure,null,null,"variant",List.of(),false,"single",List.of(),Map.of(),
            null,null,false,false,null,false,action,"independent".equals(action));
    }

    private static Map<String,String> row(int n,String field,String value) {
        return new HashMap<>(Map.of("__entrySection__","1","__entryRole__","single","__rowIndex__",""+n,field,value));
    }

    @Test void preserveLabelledSourcesAndQualifiers() {
        String source="型号：SA793\n图布：KA17202-11";
        var row=Map.of("__entrySection__","1","型号",source,"材料","胡桃木\n防水布","备注","含脚踏","说明","可拆洗");
        assertEquals("SA793",ExcelRowFields.resolveRowExternalCode(row,COLUMNS));
        assertEquals("SA793",EntryAttributes.name(row,null,""));
        assertEquals("班台 （不含副柜）",EntryAttributes.name(row,"班台\n（不含副柜）",""));
        String full=EntryAttributes.description(row,Map.of("型号","externalCode","材料","materialTags","说明","description","备注","description"));
        for (String text:List.of(source,"胡桃木\n防水布","备注 · 含脚踏","说明 · 可拆洗")) assertTrue(full.contains(text));
    }

    @Test void labelledCompoundFieldsTakePriorityOverSeparators() {
        var map=Map.of("型号品名","externalCode,productName");
        var data=row(4,"型号品名","型号： SA793/2\n品名： 四人沙发\n图布：KA17202-11");
        assertEquals("SA793/2",ExcelRowFields.resolveRowExternalCode(data,map));
        assertEquals("四人沙发",ExcelRowFields.resolveRowProductName(data,map));
        data.put("型号品名","型号：\n品名： 文件柜");
        assertNull(ExcelRowFields.resolveRowExternalCode(data,map));
        assertEquals("文件柜",ExcelRowFields.resolveRowProductName(data,map));
    }

    @Test void titleExclusionIsReversibleAndProductEvidenceWins() {
        var title=row(3,"品名","飞翔系列（整装）");
        var unit=row(4,"尺寸","W*D*H (mm)");
        var real=row(5,"型号","C023");
        var image=row(6,"品名","星河系列");
        image.put("__hasPicture__","true");
        var priced=row(7,"品名","星湖系列");
        priced.put("__hasQuote__","true");
        EntryRowChoices.classify(List.of(title,unit,real,image,priced),COLUMNS,Map.of(3,choice("restore","独立柜")));
        assertEquals("note",title.get("__rowHint__"));
        assertEquals("single",title.get("__entryRole__"));
        assertFalse(ExcelRowRules.isNoteOrEmptyRow(title,COLUMNS));
        assertEquals("heading",unit.get("__entryRole__"));
        for (var r:List.of(real,image,priced)) assertFalse(r.containsKey("__rowHint__"));
    }

    @Test void joiningRequiresAdjacentRowsAndAnExplicitChoice() {
        var first=row(5,"型号","C022");
        var part=row(6,"尺寸","750×500×500");
        part.put("未命名列D","脚凳");
        var other=row(7,"型号","C023");
        other.put("尺寸",part.get("尺寸"));
        var rows=List.of(first,part,other);
        EntryRowChoices.link(rows,COLUMNS,Map.of(),Set.of());
        assertEquals("accessory",part.get("__rowHint__"));
        var issues=new HashSet<String>();
        EntryRowChoices.check(part,null,null,issues,6);
        assertFalse(issues.isEmpty());
        issues.clear();
        EntryRowChoices.check(part,choice("independent",null),null,issues,6);
        assertTrue(issues.isEmpty());
        var keys=ExcelRowRules.computeLogicalGroupKeys(rows,COLUMNS);
        assertNotEquals(keys.get(0),keys.get(1));
        var join=Map.of(6,choice("join",null));
        assertThrows(BusinessException.class,()->EntryRowChoices.link(rows,COLUMNS,join,Set.of(5)));
        EntryRowChoices.link(rows,COLUMNS,join,Set.of());
        keys=ExcelRowRules.computeLogicalGroupKeys(rows,COLUMNS);
        assertEquals(keys.get(0),keys.get(1));
        assertNotEquals(keys.get(1),keys.get(2));
    }

    @Test void mixedSizeNeedsEvidenceButNeitherNameNorPictureIsASpecification() {
        var r=row(7,"品名","红色休闲椅");
        r.put("__hasPicture__","true");
        assertThrows(BusinessException.class,()->EntryVariantPlan.evaluate(r,COLUMNS,null,List.of()));
        r.put("尺寸","拆装1张2箱\n90*90*88");
        assertThrows(BusinessException.class,()->EntryVariantPlan.evaluate(r,COLUMNS,null,List.of()));
        var plan=EntryVariantPlan.evaluate(r,COLUMNS,choice(null,"红色单椅"),List.of());
        assertEquals("packing",plan.facts().getFirst().kind());
        assertNull(plan.products().getFirst().dimensions());
        r.put("尺寸","拆装1张2箱 90*90*88");
        assertThrows(BusinessException.class,()->EntryVariantPlan.evaluate(r,COLUMNS,null,List.of()));
        r.remove("尺寸");
        r.put("出厂价","123.45");
        assertEquals(1,EntryVariantPlan.evaluate(r,COLUMNS,null,List.of("出厂价")).products().size());
        r.put("尺寸","90*88*待核");
        assertThrows(BusinessException.class,()->EntryVariantPlan.evaluate(r,COLUMNS,null,List.of("出厂价")));
        r.put("尺寸","W90*D待核*H88");
        assertThrows(BusinessException.class,()->EntryVariantPlan.evaluate(r,COLUMNS,null,List.of("出厂价")));
    }

    @Test void openLimitAndImageTruncationHaveDistinctDiagnostics() throws Exception {
        var buffer=new ByteArrayOutputStream();
        long limit=org.apache.poi.openxml4j.util.ZipSecureFile.getMaxFileCount();
        try (var zip=new ZipOutputStream(buffer)) {
            for (int i=0;i<=limit;i++) {
                zip.putNextEntry(new ZipEntry("xl/media/"+i));
                zip.closeEntry();
            }
        }
        String diagnostic=EntryWorkbookCheck.openFailure(buffer.toByteArray(),7,new Exception()).getMessage();
        assertTrue(diagnostic.contains("超过上限 "+limit));
        assertEquals(limit,org.apache.poi.openxml4j.util.ZipSecureFile.getMaxFileCount());
        var images=new ExcelWorkbookFiles.EmbeddedImagesResult(Map.of(),true,"超过图片总量",null);
        var problem=assertThrows(BusinessException.class,()->EntryWorkbookCheck.imageRows(images,7,"上传"));
        assertTrue(problem.getMessage().contains("第 8 张表"));
        assertTrue(problem.getMessage().contains("超过图片总量"));
    }
}
