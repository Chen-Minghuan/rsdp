package com.rsdp.service.entry;

import com.rsdp.dto.request.EntryTaskRequest;
import com.rsdp.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class EntryModelVariantsTest {
    private static final Map<String,String> MAPPING = Map.of("产品编号","externalCode","品名","productName",
        "尺寸","dimensions","材质","materialTags");
    private static final ExcelPhysicalLayout.PhysicalLayout SERIAL = new ExcelPhysicalLayout.PhysicalLayout(
        List.of(38,41,44), Set.of(), 0, 4, List.of(), "木制产品", List.of("序号","品名","产品编号","尺寸","材质"),
        Map.of("序号",List.of(new ExcelPhysicalLayout.RowRange(38,46))),List.of());

    private List<Map<String,String>> desks() {
        var rows = new ArrayList<Map<String,String>>();
        for (int i=0; i<3; i++) {
            var row = new HashMap<>(Map.of("__rowIndex__", String.valueOf(39+3*i), "__entryRole__","single",
                "__entrySection__","0", "产品编号","B40010"+(i+1), "品名","书桌", "尺寸",(1800+i*200)+"×1030×750mm",
                "材质","红橡木", "__mergedProductGroup__","MERGED_NAME:38:品名"));
            if (i==0) row.put("序号","22");
            rows.add(row);
        }
        return rows;
    }

    @Test void requiresPhysicalSerialAndPreservesEachFactoryModel() {
        var rows = desks();
        var keys = EntryModelVariants.previewKeys(rows,MAPPING,SERIAL);
        assertEquals(1,new HashSet<>(keys).size());
        assertEquals("B4001",EntryModelVariants.prefix(rows.getLast()));
        assertEquals("B400103",ExcelRowFields.resolveRowExternalCode(rows.getLast(),MAPPING));
        assertEquals(3,new HashSet<>(EntryModelVariants.previewKeys(rows,MAPPING,null)).size());
        assertNull(EntryModelVariants.prefix(rows.getFirst()));
    }

    @Test void ambiguousOrConflictingEvidenceCannotMerge() {
        for (var field : Map.of("产品编号","B400201","品名","餐桌","__entrySection__","1","序号","23",
                "__entryRole__","module","尺寸","1800×1030×750mm").entrySet()) {
            var rows = desks();
            rows.get(1).put(field.getKey(),field.getValue());
            assertEquals(3,new HashSet<>(EntryModelVariants.previewKeys(rows,MAPPING,SERIAL)).size(),
                field.getKey());
        }
    }

    @Test void manualSplitAndExecutedSinglesStayOutsideTheRemainingGroup() {
        var rows = desks();
        var choice = new EntryTaskRequest.Specification(null,null,null,"variant",List.of(),false,"single",
            List.of(),Map.of(),null,null,false,false,null,false,"independent",false);
        var form = new EntryTaskRequest(0,null,Map.of(42,choice));
        var keys = EntryModelVariants.revisedKeys(rows,MAPPING,EntryModelVariants.previewKeys(rows,MAPPING,SERIAL),form,Set.of());
        assertEquals(keys.getFirst(),keys.getLast());
        assertNotEquals(keys.getFirst(),keys.get(1));
        assertNull(EntryModelVariants.prefix(rows.get(1)));
        assertEquals(keys,EntryModelVariants.revisedKeys(rows,MAPPING,EntryModelVariants.previewKeys(rows,MAPPING,SERIAL),null,Set.of(42)));
    }

    @Test void sameSizeCanVaryByMaterialButCannotWriteTwoModelsToOneVariant() {
        var rows = desks();
        rows.get(1).put("尺寸",rows.getFirst().get("尺寸"));
        rows.get(1).put("材质","红橡木+装饰砖");
        var keys = EntryModelVariants.previewKeys(rows,MAPPING,SERIAL);
        assertEquals(1,new HashSet<>(keys).size());
        assertEquals("红橡木+装饰砖",EntryModelVariants.finish(rows.get(1),null));
        var written = new HashSet<String>();
        EntryModelVariants.checkDistinct(rows.getFirst(),written,Set.of("V1"),39);
        assertThrows(BusinessException.class, () -> EntryModelVariants.checkDistinct(rows.get(1),written,Set.of("V1"),42));
    }

    @Test void equivalentMillimetresAndCentimetresRequireReviewBeforeWriting() {
        var rows = desks();
        rows.get(1).put("尺寸","180×103×75cm");
        EntryModelVariants.previewKeys(rows,MAPPING,SERIAL);
        assertDuplicate(rows);
    }

    @Test void editedExactDuplicateStillRequiresReviewInsteadOfSilentlySplittingTheGroup() {
        var rows = desks();
        var preview = EntryModelVariants.previewKeys(rows,MAPPING,SERIAL);
        rows.get(1).put("尺寸",rows.getFirst().get("尺寸"));
        assertEquals(preview,EntryModelVariants.revisedKeys(rows,MAPPING,preview,null,Set.of()));
        assertDuplicate(rows);
    }

    @Test void correctingAnUnrelatedModelDoesNotMergePreviouslySeparateProducts() {
        var rows = desks();
        rows.get(1).put("产品编号","B400201");
        var preview = EntryModelVariants.previewKeys(rows,MAPPING,SERIAL);
        rows.get(1).put("产品编号","B400102");
        var revised = EntryModelVariants.revisedKeys(rows,MAPPING,preview,null,Set.of());
        assertEquals(3,new HashSet<>(revised).size());
    }

    @Test void correctingModelToAdjacentModelRetainsSeparateKeysForConflictDetection() {
        var rows = desks();
        var preview = EntryModelVariants.previewKeys(rows,MAPPING,SERIAL);
        rows.get(1).put("产品编号","B400101");
        var revised = EntryModelVariants.revisedKeys(rows,MAPPING,preview,null,Set.of());
        assertEquals(3,new HashSet<>(revised).size());
        assertNull(EntryModelVariants.prefix(rows.getFirst()));
    }

    @Test void correctingModelToOneOutsideTheOriginalGroupCannotJoinThatProduct() {
        var rows = desks();
        var next = new HashMap<>(rows.getLast());
        next.put("__rowIndex__","48");
        next.put("产品编号","B400104");
        rows.add(next);
        var preview = EntryModelVariants.previewKeys(rows,MAPPING,SERIAL);
        rows.get(2).put("产品编号","B400104");
        var revised = EntryModelVariants.revisedKeys(rows,MAPPING,preview,null,Set.of());
        assertNotEquals(revised.get(2),revised.get(3));
    }

    private void assertDuplicate(List<Map<String,String>> rows) {
        var issues = new HashSet<String>();
        var review = new EntryModelVariants.Review();
        for (var row : rows)
            review.check(row,MAPPING,null,EntryDimensions.fromRow(row,MAPPING,null),
                ExcelRowRules.resolveDisplayRowIndex(row,-1),issues);
        assertEquals(1,issues.size());
        assertTrue(issues.iterator().next().contains("第 42 行与第 39 行"));
    }
}
