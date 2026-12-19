package com.rsdp.service;

import com.rsdp.dto.request.*;
import com.rsdp.security.SecurityUser;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import java.io.ByteArrayOutputStream;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfSystemProperty(named="entry.isolated", matches="true")
@SpringBootTest(properties={
    "spring.data.redis.enabled=false","spring.profiles.active=entry-test","spring.datasource.url=jdbc:postgresql://127.0.0.1:55489/entry_test",
    "spring.datasource.username=rsdp","spring.datasource.password=rsdp","spring.flyway.enabled=false",
    "rsdp.order.invite-secret=isolated-entry-test-only-never-for-production","rsdp.ai.model=disabled","rsdp.ai.embedding-model=disabled","rsdp.ai.embedding-base-url=http://127.0.0.1:1","rsdp.ai.base-url=http://127.0.0.1:1","spring.ai.dashscope.api-key=test",
    "storage.type=local","storage.local-path=target/isolated-entry",
    "mybatis-plus.type-handlers-package=com.rsdp.config.typehandler"})
class EntryExcelIT {
    @Autowired ProductEntryService service;
    @Autowired JdbcTemplate db;

    @Test
    void importOnlyConfirmedProducts() throws Exception {
        exercise(false);
    }

    @Test
    void fourHundredProducts() throws Exception {
        exercise(true);
    }

    private EntryTaskRequest.Specification module(String direction) {
        return new EntryTaskRequest.Specification("单扶手",direction,"mm","module",List.of(),false,"module",List.of(),Map.of());
    }

    private EntryTaskRequest.Specification bundle(String name,List<EntryTaskRequest.Component> parts) {
        return new EntryTaskRequest.Specification(name,null,"mm","bundle",List.of(),false,"bundle",parts,Map.of());
    }

    @Autowired ExcelAiImportService excel;
    @Autowired com.rsdp.mapper.ImageAssetsMapper bindings;
    @Autowired com.rsdp.mapper.RspuVariantMapper variants;

    @Test
    void moduleAndBundleIdentity() throws Exception {
        exercise(false,true);
    }

    private void exercise(boolean large) throws Exception {
        exercise(large,false);
    }

    @Autowired ProductQueryService products;
    @Autowired RspuMergeService merges;
    @Autowired DataRetentionCleanupService cleanup;
    @Autowired com.rsdp.service.storage.StorageService storage;

    private void purge(String rspu) {
        products.deleteProduct(rspu);
        products.permanentDeleteProduct(rspu);
        assertEquals(0, db.queryForObject("SELECT count(*) FROM rspu_master WHERE rspu_id=?", Integer.class, rspu));
    }

    private String path(String id) {
        return db.queryForObject("SELECT storage_path FROM excel_import_batch WHERE batch_id=?", String.class, id);
    }

    @Test
    void workbookLifetime() throws Exception {
        login();
        try (var book = new XSSFWorkbook()) {
            var sheet = book.createSheet("商品");
            var header = sheet.createRow(0);
            header.createCell(0).setCellValue("型号");
            header.createCell(1).setCellValue("品名");
            var row = sheet.createRow(1);
            row.createCell(0).setCellValue("GC" + System.nanoTime());
            row.createCell(1).setCellValue("测试沙发");
            var buffer = new ByteArrayOutputStream();
            book.write(buffer);
            var file = new MockMultipartFile("file","gc.xlsx","application/octet-stream",buffer.toByteArray());
            String first = service.upload(file,0).getBatchId();
            String second = service.upload(file,0).getBatchId();
            String original = path(first);
            assertNotEquals(first, second);
            assertEquals(original, path(second));
            String expire = "UPDATE excel_import_batch SET updated_at=now()-interval '60 days' WHERE batch_id=?";
            db.update(expire,first);
            cleanup.cleanEntryPreviews(java.time.LocalDateTime.now());
            assertTrue(storage.exists(original));
            assertThrows(org.springframework.dao.EmptyResultDataAccessException.class, () -> path(first));
            db.update(expire,second);
            cleanup.cleanEntryPreviews(java.time.LocalDateTime.now());
            assertFalse(storage.exists(original));
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    void verifyPricesUnitsAndImageLifecycle() throws Exception {
        login();
        try (var book = new XSSFWorkbook()) {
            var sheet = book.createSheet("商品");
            var header = sheet.createRow(0);
            int c = 0;
            for (String h : new String[]{"型号","品名","尺寸","出厂价","销售价","产品图片"})
                header.createCell(c++).setCellValue(h);
            String prefix = "RV" + System.nanoTime();
            String[] amounts = {"满10件单价1800","1800-2200","-900","1,800","2300","2400","￥2,500.50元","1,80","0","90.123"};
            for (int n=0; n<amounts.length; n++) {
                var row = sheet.createRow(n+1);
                row.createCell(0).setCellValue(prefix+"-"+n);
                row.createCell(1).setCellValue("测试沙发");
                row.createCell(2).setCellValue(n==4 ? "180*80*90" : n==6 ? "1.8*0.8*0.9" : "1800*800*900");
                row.createCell(3).setCellValue(amounts[n]);
                if (n==6) {
                    var sale = row.createCell(4);
                    sale.setCellFormula("2500*2");
                    book.getCreationHelper().createFormulaEvaluator().evaluateFormulaCell(sale);
                }
                if (n==4 || n==5) {
                    var image = new java.awt.image.BufferedImage(320,320,java.awt.image.BufferedImage.TYPE_INT_RGB);
                    var bytes = new ByteArrayOutputStream();
                    javax.imageio.ImageIO.write(image,"png",bytes);
                    var anchor = book.getCreationHelper().createClientAnchor();
                    anchor.setCol1(5);
                    anchor.setCol2(6);
                    anchor.setRow1(n+1);
                    anchor.setRow2(n+1);
                    anchor.setDy2(140000);
                    sheet.createDrawingPatriarch().createPicture(anchor,book.addPicture(bytes.toByteArray(),XSSFWorkbook.PICTURE_TYPE_PNG));
                }
            }
            var buffer = new ByteArrayOutputStream();
            book.write(buffer);
            var file = new MockMultipartFile("file","review.xlsx","application/octet-stream",buffer.toByteArray());
            var upload = service.upload(file,0);
            var r = new ExcelAiMappingRequest();
            r.setBatchId(upload.getBatchId());
            r.setDefaultFactoryCode("T001");
            r.setDefaultMaterialCode("MT");
            r.setExpectedRevision(upload.getPreviewRevision());
            r.setMapping(Map.of("型号","externalCode","品名","productName","尺寸","dimensions"));
            r.setDefaultProductLevel("A");
            r.setCategoryMode(CategoryMode.SINGLE);
            r.setCategoryHint("FS");
            var cost = new PriceColumnSelection();
            cost.setHeader("出厂价");
            cost.setRole("factory");
            var retail = new PriceColumnSelection();
            retail.setHeader("销售价");
            retail.setRole("none");
            r.setPriceColumnSelections(List.of(cost,retail));
            var cm = new EntryTaskRequest.Specification(null,null,"cm","style",List.of(),true);
            var style = new EntryTaskRequest.Specification(null,null,"mm","style",List.of(),true);
            var metres = new EntryTaskRequest.Specification(null,null,"m","variant",List.of(),false);
            var task = service.save(new EntryTaskRequest(0,r,Map.of(6,cm,7,style,8,metres)));
            var unused = service.upload(file,0);
            assertEquals(path(task.id()),path(unused.getBatchId()));
            db.update("UPDATE excel_import_batch SET updated_at=now()-interval '60 days' WHERE batch_id IN (?,?)",
                task.id(),unused.getBatchId());
            cleanup.cleanEntryPreviews(java.time.LocalDateTime.now());
            assertTrue(storage.exists(path(task.id())));
            assertThrows(org.springframework.dao.EmptyResultDataAccessException.class, () -> path(unused.getBatchId()));
            assertEquals(amounts.length, task.drafts().size());
            for (int i : List.of(0,1,2,7,8,9)) {
                assertEquals("blocked",task.drafts().get(i).state());
                assertTrue(task.drafts().get(i).note().contains("单一正数"));
            }
            var ids = task.drafts().stream().filter(d -> "ready".equals(d.state())).map(ProductEntryLedger.Draft::id).toList();
            assertEquals(4, ids.size(), task.drafts().toString());
            var preview = service.preview(task.id(),new EntryTaskRequest.Selection(task.revision(),ids));
            var done = service.confirm(task.id(),new EntryTaskRequest.Confirm(preview.token(),UUID.randomUUID()));
            for (int i=3; i<=6; i++) assertEquals("done",done.drafts().get(i).state(),done.drafts().get(i).note());
            String target = done.drafts().get(3).target();
            String withCm = done.drafts().get(4).target();
            String source = done.drafts().get(5).target();
            String metric = done.drafts().get(6).target();
            String dims = "SELECT concat(dimensions->>'w','x',dimensions->>'d','x',dimensions->>'h',dimensions->>'unit') FROM rspu_variant WHERE rspu_id=?";
            assertEquals("180x80x90cm",db.queryForObject(dims,String.class,withCm));
            assertEquals("1800x800x900mm",db.queryForObject(dims,String.class,metric));
            assertAmount(target,"1800");
            assertAmount(metric,"2500.50");
            assertEquals(1,bindings.bindings(withCm).size());
            purge(withCm);
            assertEquals("done",service.get(task.id()).drafts().get(4).state());
            // 同图既是款式图也绑定了源规格，目标有属性相同的规格。
            db.update("""
                INSERT INTO product_image_binding(binding_id,image_id,rspu_id,variant_id,role)
                SELECT gen_random_uuid(),i.image_id,i.rspu_id,v.variant_id,'variant'
                FROM image_assets i JOIN rspu_variant v USING(rspu_id) WHERE i.rspu_id=?
                """,source);
            mergeAndRestore(source,target);
            mergeAndRestore(source,metric);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private void assertAmount(String rspu, String expected) {
        String cipher = db.queryForObject("SELECT factory_price FROM rsku_supply WHERE rspu_id=?",String.class,rspu);
        assertEquals(0,new java.math.BigDecimal(expected).compareTo(
            com.rsdp.util.AesEncryptionUtil.decrypt(cipher)));
    }

    private void mergeAndRestore(String source, String target) {
        var request = new RspuMergeRequest();
        request.setSourceRspuId(source);
        request.setTargetRspuId(target);
        request.setTakeSourceFields(List.of());
        request.setRskuConflictResolutions(Map.of(db.queryForObject(
            "SELECT rsku_id FROM rsku_supply WHERE rspu_id=?",String.class,source),"keepTarget"));
        var before = bindings.bindings(source);
        assertEquals(2,before.size());
        merges.merge(request);
        assertEquals(2,bindings.bindings(target).size());
        assertTrue(bindings.bindings(source).isEmpty());
        long audit = db.queryForObject("SELECT max(id) FROM audit_log WHERE record_id=? AND new_value->>'action'='merge'",
            Long.class,target);
        merges.rollbackMerge(audit);
        assertEquals(new HashSet<>(before),new HashSet<>(bindings.bindings(source)));
        assertTrue(bindings.bindings(target).isEmpty());
    }

    private void login() {
        db.update("INSERT INTO sys_user(user_id,username,password_hash) VALUES('entry','entry','disabled') ON CONFLICT DO NOTHING");
        db.update("INSERT INTO sys_user_role(user_id,role_id) VALUES('entry',1) ON CONFLICT DO NOTHING");
        db.update("INSERT INTO factory_master(factory_code,factory_name,factory_level) VALUES('T001','录入回归工厂','A') ON CONFLICT DO NOTHING");
        var auth = List.of(new SimpleGrantedAuthority("ROLE_ADMIN"),new SimpleGrantedAuthority("product:import"));
        var user = new SecurityUser("entry","entry","disabled",auth);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(user,null,auth));
    }

    private void exercise(boolean large,boolean modular) throws Exception {
        login();
        try (var book = new XSSFWorkbook()) {
            String prefix = "IT"+UUID.randomUUID().toString().substring(0,8);
            var sheet = book.createSheet("沙发");
            sheet.createRow(0).createCell(0).setCellValue("工厂：录入回归工厂");
            var header = sheet.createRow(1);
            String[] labels={"型号","品名","尺寸","出厂价","保修年限"};
            for (int i=0;i<labels.length;i++) header.createCell(i).setCellValue(labels[i]);
            for (int i=0;i<(large ? 400 : modular ? 4 : 3);i++) {
                var row=sheet.createRow(i+2);
                row.createCell(0).setCellValue(prefix+(large ? Integer.toString(i) : modular ? "L" : i==0?"A":"B"));
                row.createCell(1).setCellValue("测试沙发");
                row.createCell(2).setCellValue((modular ? 1800 : 1800+i*2)+"*800*900");
                if (!modular || i!=3) row.createCell(3).setCellValue(2000+i);
                row.createCell(4).setCellValue(large && i>=388 && i<391 ? 101 : 1);
            }
            if (!large && !modular) {
                var total=sheet.createRow(5);
                total.createCell(0).setCellValue(prefix+"TOTAL");
                total.createCell(1).setCellValue("组合沙发");
                var amount=total.createCell(3);
                amount.setCellFormula("SUM(D3:D5)");
                book.getCreationHelper().createFormulaEvaluator().evaluateFormulaCell(amount);
                var other=book.createSheet("第二页");
                var first=other.createRow(0);
                first.createCell(0).setCellValue("型号");
                first.createCell(1).setCellValue("品名");
                first.createCell(2).setCellValue("出厂价");
                var line=other.createRow(1);
                line.createCell(0).setCellValue(prefix+"C");
                line.createCell(1).setCellValue("测试沙发");
                line.createCell(2).setCellValue(2000);
                var next=other.createRow(2);
                next.createCell(0).setCellValue("型号");
                next.createCell(1).setCellValue("品名");
                next.createCell(2).setCellValue("销售价");
                var secondLine=other.createRow(3);
                secondLine.createCell(0).setCellValue(prefix+"D");
                secondLine.createCell(1).setCellValue("测试沙发");
                secondLine.createCell(2).setCellValue(4100);
                var image = new java.awt.image.BufferedImage(320,320,java.awt.image.BufferedImage.TYPE_INT_RGB);
                var bytes = new ByteArrayOutputStream();
                javax.imageio.ImageIO.write(image,"png",bytes);
                header.createCell(5).setCellValue("产品图片");
                var anchor = book.getCreationHelper().createClientAnchor();
                anchor.setCol1(5);
                anchor.setCol2(6);
                anchor.setRow1(3);
                anchor.setRow2(4);
                var drawing = sheet.createDrawingPatriarch();
                drawing.createPicture(anchor,book.addPicture(bytes.toByteArray(),XSSFWorkbook.PICTURE_TYPE_PNG));
                for (int col=6;col<=7;col++) {
                    header.createCell(col).setCellValue("图片"+col);
                    var extra=book.getCreationHelper().createClientAnchor();
                    extra.setCol1(col);
                    extra.setCol2(col+1);
                    extra.setRow1(3);
                    extra.setRow2(4);
                    image.setRGB(20,20,col*10000);
                    bytes.reset();
                    javax.imageio.ImageIO.write(image,"png",bytes);
                    drawing.createPicture(extra,book.addPicture(bytes.toByteArray(),XSSFWorkbook.PICTURE_TYPE_PNG));
                }
            }
            var buffer=new ByteArrayOutputStream();
            book.write(buffer);
            if (!large && !modular) {
                var unknown=service.upload(new MockMultipartFile("file","entry.xlsx","application/octet-stream",buffer.toByteArray()),1);
                assertNull(unknown.getSuggestedFactoryCode());
                var manual=new ExcelAiMappingRequest();
                manual.setExpectedRevision(unknown.getPreviewRevision());
                manual.setBatchId(unknown.getBatchId());
                manual.setMapping(Map.of("型号","externalCode","品名","productName"));
                manual.setCategoryMode(CategoryMode.SINGLE);
                manual.setCategoryHint("FS");
                assertThrows(com.rsdp.exception.BusinessException.class,() -> service.save(new EntryTaskRequest(0,manual,Map.of())));
                manual.setDefaultFactoryCode("T001");
                var manualTask=service.save(new EntryTaskRequest(0,manual,Map.of()));
                assertEquals("T001",service.get(manualTask.id()).form().settings().getDefaultFactoryCode());
                assertNull(manualTask.drafts().getFirst().target());
            }
            var upload=service.upload(new MockMultipartFile("file","entry.xlsx","application/octet-stream",buffer.toByteArray()),0);
            assertEquals("T001",upload.getSuggestedFactoryCode());
            var request=new ExcelAiMappingRequest();
            request.setBatchId(upload.getBatchId());
            request.setDefaultFactoryCode("T001");
            request.setDefaultMaterialCode("MT");
            request.setExpectedRevision(upload.getPreviewRevision());
            request.setMapping(Map.of("型号","externalCode","品名","productName","尺寸","dimensions","保修年限","warrantyYears"));
            request.setDefaultProductLevel("A");
            request.setCategoryMode(CategoryMode.SINGLE);
            request.setCategoryHint("FS");
            request.setSelectedPriceColumns(List.of("出厂价"));
            var revision = new ExcelAiCategoryRevisionRequest();
            revision.setCategoryMode(CategoryMode.SINGLE);
            revision.setCategoryHint("FS");
            revision.setMapping(request.getMapping());
            revision.setExpectedRevision(request.getExpectedRevision());
            request.setExpectedRevision(excel.applyCategoryRevision(upload.getBatchId(),revision).getPreviewRevision());
            if (modular) {
                var left = module("正视左");
                var right = module("正视右");
                var parts = List.of(new EntryTaskRequest.Component(3,2),new EntryTaskRequest.Component(4,1));
                var preset = bundle("L 形",parts);
                var whole = bundle("直排",List.of());
                var invalid = service.save(new EntryTaskRequest(0,request,Map.of(3,left,4,right,5,whole,
                    6,bundle("L 形",List.of(new EntryTaskRequest.Component(55,1))))));
                assertEquals(1,invalid.drafts().size());
                String id=invalid.id();
                var ids=List.of(invalid.drafts().getFirst().id());
                assertThrows(com.rsdp.exception.BusinessException.class,() -> service.preview(id,
                    new EntryTaskRequest.Selection(invalid.revision(),ids)));
                var corrected = service.save(new EntryTaskRequest(invalid.revision(),request,Map.of(3,left,4,right,5,whole,6,preset)));
                var summary = service.preview(id,new EntryTaskRequest.Selection(corrected.revision(),ids));
                var done = service.confirm(id,new EntryTaskRequest.Confirm(summary.token(),UUID.randomUUID()));
                var d = done.drafts().getFirst();
                assertEquals("done",d.state(),d.note());
                assertEquals(4,db.queryForObject("SELECT count(*) FROM rspu_variant WHERE rspu_id=? AND plan_evidence IS NOT NULL",
                    Integer.class,d.target()));
                assertEquals(3,db.queryForObject("SELECT count(*) FROM rsku_supply WHERE rspu_id=?",Integer.class,d.target()));
                assertEquals(3,variants.bundleParts(d.target()).size());
                assertEquals(List.of("components","whole"),db.queryForList("""
                    SELECT b.pricing_mode FROM supply_bundle b JOIN rspu_variant v USING(variant_id)
                    WHERE v.rspu_id=? ORDER BY 1
                    """,String.class,d.target()));
                assertEquals(List.of("正视左:2","正视右:1"),db.queryForList("""
                    SELECT v.direction_label||':'||i.quantity FROM supply_bundle_item i JOIN rspu_variant v USING(variant_id)
                    WHERE v.rspu_id=? ORDER BY i.position
                    """,String.class,d.target()));
                db.update("INSERT INTO factory_master(factory_code,factory_name,factory_level) VALUES('T002','其他工厂','A') ON CONFLICT DO NOTHING");
                assertThrows(org.springframework.dao.DataIntegrityViolationException.class,() -> db.update("""
                    UPDATE supply_bundle_item SET factory_code='T002'
                    WHERE variant_id IN (SELECT variant_id FROM rspu_variant WHERE rspu_id=?)
                    """,d.target()));
                purge(d.target());
                return;
            }
            var spec=new EntryTaskRequest.Specification("整体","正面","mm","variant",List.of(5),true);
            if (!large) {
                var photos=excel.getPreviewRowImages(upload.getBatchId(),4);
                assertEquals(3,photos.size());
                var photo=photos.getFirst();
                spec=new EntryTaskRequest.Specification("整体","正面","mm","variant",List.of(),false,"single",
                    List.of(),Map.of(photo.getContentHash(),new EntryTaskRequest.Picture("variant",List.of(4,5),true),
                        photos.get(1).getContentHash(),new EntryTaskRequest.Picture("dimension",List.of(4),false),
                        photos.get(2).getContentHash(),new EntryTaskRequest.Picture("scene",List.of(),false)));
            }
            request.setUpdateIfExists(true);
            assertThrows(com.rsdp.exception.BusinessException.class,() -> service.save(new EntryTaskRequest(0,request,Map.of())));
            request.setUpdateIfExists(false);
            var saved=service.save(new EntryTaskRequest(0,request,large ? Map.of() : Map.of(4,spec)));
            if (large) {
                assertEquals(400,saved.drafts().size());
                String taskId = saved.id();
                var ids = saved.drafts().stream().map(ProductEntryLedger.Draft::id).toList();
                String fingerprint = """
                    SELECT p.rspu_id,p.updated_at,s.rsku_id,s.factory_price,s.updated_at AS price_updated
                    FROM product_entry_draft d JOIN rspu_master p ON p.rspu_id=d.target_id
                    JOIN rsku_supply s ON s.rspu_id=p.rspu_id WHERE d.task_id=? AND d.source_rows[1]<391
                    ORDER BY p.rspu_id
                    """;
                List<Map<String,Object>> first = null;
                for (int[] round : List.of(new int[]{0,391,388},new int[]{388,398,398},new int[]{398,400,400})) {
                    var current=service.get(taskId);
                    if (round[0]==388) {
                        var edits = new ArrayList<PreviewEdit>();
                        for (int row=391;row<=393;row++) {
                            var edit = new PreviewEdit();
                            edit.setRowIndex(row);
                            edit.setHeader("保修年限");
                            edit.setValue("1");
                            edits.add(edit);
                        }
                        request.setPreviewEdits(edits);
                        current=service.save(new EntryTaskRequest(current.revision(),request,Map.of()));
                    }
                    var plan=service.preview(taskId,new EntryTaskRequest.Selection(current.revision(),ids.subList(round[0],round[1])));
                    var confirm=new EntryTaskRequest.Confirm(plan.token(),UUID.randomUUID());
                    var result=service.confirm(taskId,confirm);
                    assertEquals(round[2],result.drafts().stream().filter(d -> d.target()!=null).count(),
                        () -> result.drafts().stream().filter(d -> d.note()!=null).limit(3).toList().toString());
                    if (first==null) first=db.queryForList(fingerprint,taskId);
                    assertEquals(388,first.size());
                    assertEquals(first,db.queryForList(fingerprint,taskId));
                }
                return;
            }
            assertTrue(upload.isReusableWorkbook());
            var second = service.switchWorkbookSection(upload.getBatchId(),1,0);
            assertEquals("T001",second.getSuggestedFactoryCode());
            assertEquals(2,second.getSections().size());
            var segment=service.switchWorkbookSection(second.getBatchId(),1,1);
            assertEquals(path(upload.getBatchId()),path(segment.getBatchId()));
            assertEquals("T001",segment.getSuggestedFactoryCode());
            assertTrue(segment.getHeaders().contains("销售价"));
            assertFalse(segment.getHeaders().contains("出厂价"));
            assertEquals(4,segment.getSections().get(1).lastRow());
            var segmentRequest=new ExcelAiMappingRequest();
            segmentRequest.setBatchId(segment.getBatchId());
            segmentRequest.setDefaultFactoryCode("T001");
            segmentRequest.setExpectedRevision(segment.getPreviewRevision());
            segmentRequest.setMapping(Map.of("型号","externalCode","品名","productName"));
            segmentRequest.setCategoryMode(CategoryMode.SINGLE);
            segmentRequest.setCategoryHint("FS");
            var segmentTask=service.save(new EntryTaskRequest(0,segmentRequest,Map.of()));
            assertEquals(List.of(4),segmentTask.drafts().getFirst().rows());
            assertTrue(service.list().stream().anyMatch(r -> segmentTask.id().equals(r.get("id"))));
            db.update("INSERT INTO factory_master(factory_code,factory_name,factory_level) VALUES('T002','其他工厂','A') ON CONFLICT DO NOTHING");
            var otherRequest = new ExcelAiMappingRequest();
            otherRequest.setBatchId(second.getBatchId());
            otherRequest.setDefaultFactoryCode("T002");
            otherRequest.setExpectedRevision(second.getPreviewRevision());
            assertThrows(com.rsdp.exception.BusinessException.class,() ->
                service.save(new EntryTaskRequest(0,otherRequest,Map.of())));
            assertEquals(3,saved.drafts().size());
            assertEquals("blocked",saved.drafts().getLast().state(),saved.drafts().toString());
            assertTrue(saved.drafts().getLast().note().contains("公式"),saved.drafts().toString());
            String id=saved.id();
            var task=saved;
            var stale=service.preview(id,new EntryTaskRequest.Selection(saved.revision(),List.of(saved.drafts().getFirst().id())));
            task=service.save(new EntryTaskRequest(saved.revision(),request,Map.of(4,spec)));
            assertThrows(com.rsdp.exception.BusinessException.class,() -> service.confirm(id,
                new EntryTaskRequest.Confirm(stale.token(),UUID.randomUUID())));
            request.setDefaultFactoryCode("OTHER");
            assertThrows(com.rsdp.exception.BusinessException.class,() -> service.save(new EntryTaskRequest(2,request,Map.of())));
            request.setDefaultFactoryCode("T001");
            String sql="SELECT count(*) FROM excel_import_row WHERE batch_id=? AND status='success'";
            assertEquals(0,db.queryForObject(sql,Integer.class,id));
            for(int i=0;i<2;i++){
                var draft=task.drafts().get(i);
                var preview=service.preview(id,new EntryTaskRequest.Selection(task.revision(),List.of(draft.id())));
                var confirm=new EntryTaskRequest.Confirm(preview.token(),UUID.randomUUID());
                task=service.confirm(id,confirm);
                assertEquals("done",task.drafts().get(i).state(),task.drafts().get(i).note());
                assertEquals(task.revision(),service.confirm(id,confirm).revision());
                assertEquals(i==0?1:3,db.queryForObject(sql,Integer.class,id));
            }
            var sharedTarget=task.drafts().get(1).target();
            assertEquals(3,bindings.bindings(sharedTarget).size());
            assertEquals(2,db.queryForObject("SELECT count(*) FROM image_assets WHERE rspu_id=?",Integer.class,sharedTarget));
            assertEquals(1,db.queryForObject("SELECT count(*) FROM product_image_binding WHERE rspu_id=? AND role='dimension'",
                Integer.class,sharedTarget));
            assertEquals(2,db.queryForObject("""
                SELECT count(DISTINCT variant_id) FROM product_image_binding WHERE is_primary AND rspu_id IN
                (SELECT target_id FROM product_entry_draft WHERE task_id=?)
                """,Integer.class,id));
            assertEquals(3,db.queryForObject("""
                SELECT count(*) FROM rsku_supply WHERE factory_code='T001' AND rspu_id IN
                (SELECT target_id FROM product_entry_draft WHERE task_id=?)
                """,Integer.class,id));
            // 两个规格共享同一主图，额外的尺寸图只在源规格。归并后各保留一次。
            var merge = new VariantMergeRequest();
            var sourceId = db.queryForObject("""
                SELECT variant_id FROM product_image_binding WHERE rspu_id=? AND role='dimension'
                """,String.class,sharedTarget);
            var targetId = db.queryForObject("""
                SELECT variant_id FROM rspu_variant WHERE rspu_id=? AND variant_id<>?
                """,String.class,sharedTarget,sourceId);
            merge.setSourceVariantId(sourceId);
            merge.setTargetVariantId(targetId);
            merge.setRskuConflictResolutions(Map.of(db.queryForObject(
                "SELECT rsku_id FROM rsku_supply WHERE variant_id=?",String.class,sourceId),"keepTarget"));
            merges.mergeVariants(sharedTarget,merge);
            var remaining = bindings.bindings(sharedTarget);
            assertEquals(2,remaining.size());
            assertEquals(1,remaining.stream().filter(b -> b.primary()).count());
            assertTrue(remaining.stream().allMatch(b -> targetId.equals(b.variantId())));
        } finally {
            SecurityContextHolder.clearContext();
        }
    }
}
