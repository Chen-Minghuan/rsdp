package com.rsdp.service.entry;

import com.rsdp.dto.request.*;
import com.rsdp.exception.BusinessException;
import com.rsdp.security.Permissions;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.io.ByteArrayOutputStream;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** 从真实工作簿验证建档、补号及回收状态定位。仅用于隔离库。 */
final class EntryP1Checks {
    private EntryP1Checks() {}

    static void verify(EntryExcelIT t) throws Exception {
        String model="FC"+System.nanoTime();
        var buffer=new ByteArrayOutputStream();
        try (var book=new XSSFWorkbook()) {
            var sheet=book.createSheet();
            var header=sheet.createRow(0);
            int col=0;
            for (String h:List.of("型号","品名","标配颜色","尺寸(mm)")) header.createCell(col++).setCellValue(h);
            for (int n:List.of(1,3)) {
                var row=sheet.createRow(n);
                if (n==1) row.createCell(0).setCellValue(model);
                row.createCell(1).setCellValue("文件柜");
                row.createCell(2).setCellValue("K-056");
                row.createCell(3).setCellValue("W900*D390*H1850");
            }
            sheet.createRow(2).createCell(1).setCellValue("飞翔系列（整装）");
            book.write(buffer);
        }
        var upload=t.service.upload(new MockMultipartFile("file","文件柜.xlsx","application/octet-stream",buffer.toByteArray()),0);
        var r=new ExcelAiMappingRequest();
        String id=upload.getBatchId();
        r.setBatchId(id);
        r.setExpectedRevision(upload.getPreviewRevision());
        r.setDefaultFactoryCode("T001");
        r.setDefaultProductLevel("A");
        r.setCategoryMode(CategoryMode.SINGLE);
        r.setCategoryHint("FC");
        r.setMapping(Map.of("型号","externalCode","品名","productName","尺寸(mm)","dimensions"));
        var data=t.excel.getPreviewData(id,r.getMapping());
        assertTrue(data.getRows().stream().anyMatch(row->row.getRowIndex()==3 && row.isSystemExcluded() && "note".equals(row.getRowHint())));
        var initial=t.service.save(new EntryTaskRequest(0,r,Map.of()));
        assertEquals(2,initial.drafts().size());
        assertTrue(initial.drafts().stream().anyMatch(d->d.rows().contains(4) && d.note().contains("未提供厂家型号")));
        var spec=new EntryTaskRequest.Specification(null,null,"mm","variant",List.of(),false,"single",List.of(),
            Map.of(),null,null,false,false,null,false,null,true);
        var task=t.service.save(new EntryTaskRequest(initial.revision(),r,Map.of(4,spec)));
        var selection=task.drafts().stream().filter(d->d.rows().contains(4)).findFirst().orElseThrow();
        assertEquals("ready",selection.state(),selection.note());
        var summary=t.service.preview(id,new EntryTaskRequest.Selection(task.revision(),List.of(selection.id())));
        assertEquals(1,summary.details().getFirst().variants());
        assertTrue(summary.details().getFirst().amounts().isEmpty());
        var done=t.service.confirm(id,new EntryTaskRequest.Confirm(summary.token(),UUID.randomUUID()));
        var created=done.drafts().stream().filter(d->d.rows().contains(4)).findFirst().orElseThrow();
        assertEquals("done",created.state(),created.note());
        var review=t.service.reviews(id).getFirst();
        assertNull(review.get("original"));
        assertEquals(0,t.db.queryForObject("SELECT count(*) FROM supplier_product_ref WHERE rspu_id=?",Integer.class,created.target()));
        t.service.correct(id,new ProductEntryService.Correction(created.id(),null,model));
        assertTrue(t.service.reviews(id).isEmpty());
        assertThrows(BusinessException.class,()->t.service.correct(id,new ProductEntryService.Correction(created.id(),null,model+"B")));
        assertEquals(review.get("code"),t.db.queryForObject("SELECT rspu_code FROM rspu_master WHERE rspu_id=?",String.class,created.target()));
        var duplicate=t.service.save(new EntryTaskRequest(t.service.get(id).revision(),r,Map.of(4,spec)));
        var hidden=duplicate.conflicts().getFirst();
        assertEquals("unavailable",hidden.state());
        assertNull(hidden.target());
        assertNull(hidden.name());
        assertFalse(hidden.restore());
        var auth=SecurityContextHolder.getContext().getAuthentication();
        var roles=new ArrayList<org.springframework.security.core.GrantedAuthority>(auth.getAuthorities());
        roles.add(new SimpleGrantedAuthority(Permissions.PRODUCT_READ));
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(auth.getPrincipal(),null,roles));
        var hit=t.service.get(id).conflicts().getFirst();
        assertEquals("active",hit.state());
        assertEquals("model",hit.kind());
        assertEquals(2,hit.row());
        assertEquals(created.target(),hit.target());
        t.db.update("UPDATE rspu_master SET deleted_at=now() WHERE rspu_id=?",created.target());
        var recycled=t.service.get(id).conflicts().getFirst();
        assertEquals("recycled",recycled.state());
        assertFalse(recycled.restore());
        roles.add(new SimpleGrantedAuthority(Permissions.PRODUCT_DELETE));
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(auth.getPrincipal(),null,roles));
        assertTrue(t.service.get(id).conflicts().getFirst().restore());
    }
}
