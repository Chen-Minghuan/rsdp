package com.rsdp.service.entry;

import com.rsdp.dto.request.*;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.mock.web.MockMultipartFile;

import java.io.ByteArrayOutputStream;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

final class EntryReviewChecks {
    private EntryReviewChecks() {}

    static void repeatedModels(EntryExcelIT t) throws Exception {
        var buffer=new ByteArrayOutputStream();
        String prefix="REVIEW-"+System.nanoTime();
        try (var book=new XSSFWorkbook()) {
            var sheet=book.createSheet();
            var headers=sheet.createRow(0);
            int col=0;
            for (String h:List.of("型号","品名","尺寸(mm)","出厂价")) headers.createCell(col++).setCellValue(h);
            var names=List.of("柯克床","餐椅","单椅","普拉达床","餐椅");
            for (int i=0;i<names.size();i++) {
                var row=sheet.createRow(i+1);
                row.createCell(0).setCellValue(prefix+"-"+i%3);
                row.createCell(1).setCellValue(names.get(i));
                row.createCell(2).setCellValue((800+i*10)+"*800*900");
                row.createCell(3).setCellValue(900+i);
            }
            book.write(buffer);
        }
        var upload=t.service.upload(new MockMultipartFile("file","分组复核.xlsx","application/octet-stream",buffer.toByteArray()),0);
        var r=new ExcelAiMappingRequest();
        String id=upload.getBatchId();
        r.setBatchId(id);
        r.setExpectedRevision(upload.getPreviewRevision());
        r.setDefaultFactoryCode("T001");
        r.setDefaultProductLevel("A");
        r.setDefaultMaterialCode("MT");
        r.setMapping(Map.of("型号","externalCode","品名","productName","尺寸(mm)","dimensions"));
        r.setCategoryMode(CategoryMode.SINGLE);
        r.setCategoryHint("FS");
        r.setPriceColumnSelections(List.of(new PriceColumnSelection("出厂价","factory")));
        var initial=t.service.save(new EntryTaskRequest(0,r,Map.of()));
        assertEquals(5,initial.drafts().size());
        var other=initial.drafts().get(2).id();
        var first=t.service.preview(id,new EntryTaskRequest.Selection(initial.revision(),List.of(other)));
        var partial=t.service.confirm(id,new EntryTaskRequest.Confirm(first.token(),UUID.randomUUID()));
        var original=partial.drafts().get(2);
        assertEquals("done",original.state(),original.note());
        var specs=new HashMap<Integer,EntryTaskRequest.Specification>();
        var pending=new EntryTaskRequest.Specification(null,null,null,"variant",List.of(),false,null,null,null,
            null,null,false,true,null,false);
        for (int n:List.of(2,3)) {
            String issue="同一厂号分属多组，原表行 ["+n+", "+(n+3)+"]，请比对图片、尺寸和材质，核实厂号";
            for (int row:List.of(n,n+3)) {
                assertEquals(issue,partial.drafts().get(row-2).note());
                specs.put(row,pending);
            }
            partial=t.service.save(new EntryTaskRequest(partial.revision(),r,Map.copyOf(specs)));
            assertEquals(specs.size(),partial.drafts().stream().filter(d -> "ready".equals(d.state())).count());
        }
        var ids=partial.drafts().stream().filter(d -> "ready".equals(d.state())).map(ProductEntryLedger.Draft::id).toList();
        var summary=t.service.preview(id,new EntryTaskRequest.Selection(partial.revision(),ids));
        assertEquals(4,summary.details().size());
        var done=t.service.confirm(id,new EntryTaskRequest.Confirm(summary.token(),UUID.randomUUID()));
        assertEquals(original,done.drafts().get(2));
        assertTrue(done.drafts().stream().allMatch(d -> "done".equals(d.state())),done.drafts().toString());
        assertEquals(5,done.drafts().stream().map(ProductEntryLedger.Draft::target).distinct().count());
        assertEquals(4,t.service.reviews(id).size());
    }

    static void verify(EntryExcelIT t) throws Exception {
        var buffer=new ByteArrayOutputStream();
        String model="SC"+System.nanoTime();
        try (var book=new XSSFWorkbook()) {
            var sheet=book.createSheet();
            var headers=sheet.createRow(0);
            int col=0;
            for (String h:List.of("产品型号","品名","产品图片","尺寸(mm)","全头层牛皮","隐藏旧档"))
                headers.createCell(col++).setCellValue(h);
            var format=book.createCellStyle();
            format.setDataFormat(book.createDataFormat().getFormat("0"));
            for (int i=1;i<=3;i++) {
                var row=sheet.createRow(i);
                if (i==1) row.createCell(0).setCellValue(model);
                row.createCell(1).setCellValue("测试沙发");
                row.createCell(3).setCellValue("W"+(1700+i*100)+"*D900*H750");
                row.createCell(4).setCellValue(900.85+i);
                row.getCell(4).setCellStyle(format);
                row.createCell(5).setCellValue(888);
            }
            sheet.setColumnHidden(5,true);
            for (int c:List.of(0,2)) sheet.addMergedRegion(new CellRangeAddress(1,3,c,c));
            var bytes=new ByteArrayOutputStream();
            var img=new java.awt.image.BufferedImage(320,320,java.awt.image.BufferedImage.TYPE_INT_RGB);
            img.setRGB(1,1,0x667788);
            javax.imageio.ImageIO.write(img,"png",bytes);
            var a=book.getCreationHelper().createClientAnchor();
            a.setCol1(2); a.setCol2(3); a.setRow1(3); a.setRow2(3); a.setDy2(140000);
            sheet.createDrawingPatriarch().createPicture(a,book.addPicture(bytes.toByteArray(),XSSFWorkbook.PICTURE_TYPE_PNG));
            book.write(buffer);
        }
        var upload=t.service.upload(new MockMultipartFile("file","核对.xlsx","application/octet-stream",buffer.toByteArray()),0);
        assertTrue(upload.getPriceColumns().stream().noneMatch(c->c.getHeader().equals("隐藏旧档")));
        var r=new ExcelAiMappingRequest();
        r.setBatchId(upload.getBatchId());
        r.setExpectedRevision(upload.getPreviewRevision());
        r.setDefaultFactoryCode("T001");
        r.setDefaultProductLevel("A");
        r.setDefaultMaterialCode("MT");
        r.setMapping(Map.of("产品型号","externalCode","品名","productName","尺寸(mm)","dimensions"));
        r.setCategoryMode(CategoryMode.SINGLE);
        r.setCategoryHint("FS");
        var data=t.excel.getPreviewData(r.getBatchId(),r.getMapping());
        assertEquals(4,data.getGroups().getFirst().getImageRowIndex());
        var picture=data.getGroups().getFirst().getImages().getFirst();
        var hash=picture.getContentHash();
        assertEquals(hash,ExcelPreviewImages.contentHash(t.excel.loadPreviewImage(r.getBatchId(),picture.getImageKey()).bytes()));
        assertNull(t.excel.loadPreviewImage(r.getBatchId(),"1,3,2,0"));
        r.setPriceColumnSelections(List.of(new PriceColumnSelection("全头层牛皮","factory")));
        r.setSkipRows(List.of(3,4));
        var initial=t.service.save(new EntryTaskRequest(0,r,Map.of()));
        String reason=initial.drafts().getFirst().note();
        assertTrue(reason.contains("核实原值") && reason.contains("第 4 行"),reason);
        var edit=new PreviewEdit();
        edit.setHeader("全头层牛皮");
        edit.setRowIndex(2);
        edit.setValue("901.85");
        r.setPreviewEdits(List.of(edit));
        var partial=t.service.save(new EntryTaskRequest(initial.revision(),r,Map.of()));
        assertEquals("blocked",partial.drafts().getFirst().state());
        var decision=new EntryTaskRequest.Specification(null,null,"mm","variant",List.of(),false,"single",
            List.of(),Map.of(hash,new EntryTaskRequest.Picture("style",List.of(),true)));
        var task=t.service.save(new EntryTaskRequest(partial.revision(),r,Map.of(2,decision)));
        var draft=task.drafts().getFirst();
        assertEquals("ready",draft.state(),draft.note());
        var summary=t.service.preview(task.id(),new EntryTaskRequest.Selection(task.revision(),List.of(draft.id())));
        assertEquals(1,summary.details().size());
        var line=summary.details().getFirst();
        assertEquals("901.85",line.amounts().get("全头层牛皮"));
        assertEquals(List.of(4),line.imageSources());
        assertEquals(List.of("1800×900×750 mm"),line.dimensions());
        assertEquals(model,line.model());
        var done=t.service.confirm(task.id(),new EntryTaskRequest.Confirm(summary.token(),UUID.randomUUID())).drafts().getFirst();
        assertEquals("done",done.state(),done.note());
        String cipher=t.db.queryForObject("SELECT factory_price FROM rsku_supply WHERE rspu_id=?",String.class,done.target());
        assertEquals(0,new java.math.BigDecimal("901.85").compareTo(com.rsdp.util.AesEncryptionUtil.decrypt(cipher)));
        assertEquals(1,t.db.queryForObject("SELECT count(*) FROM image_assets WHERE rspu_id=? AND is_primary",Integer.class,done.target()));
        assertEquals(1,t.db.queryForObject("SELECT count(*) FROM rspu_variant WHERE rspu_id=?",Integer.class,done.target()));
        assertEquals("4",t.db.queryForObject("SELECT source_locator->>'row' FROM image_occurrence WHERE draft_id=?",String.class,draft.id()));
    }
}
