package com.rsdp.service.entry;

import com.rsdp.service.ai.AiCallLedger;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.rsdp.controller.PdfEntryController;
import com.rsdp.dto.ProductBoundingBox;
import com.rsdp.dto.request.PdfEntry.*;
import com.rsdp.dto.request.EntryTaskRequest;
import com.rsdp.dto.request.ExcelAiMappingRequest;
import com.rsdp.dto.request.CategoryMode;
import com.rsdp.dto.request.SingleEntry;
import com.rsdp.exception.BusinessException;
import com.rsdp.security.SecurityUser;
import com.rsdp.util.ContentHashes;
import org.apache.pdfbox.pdmodel.*;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.*;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;
import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@EnabledIfSystemProperty(named="entry.isolated",matches="true")
@SpringBootTest(properties={
    "spring.data.redis.enabled=false","spring.profiles.active=entry-test","spring.datasource.url=jdbc:postgresql://127.0.0.1:55489/entry_test",
    "spring.datasource.username=rsdp","spring.datasource.password=rsdp","spring.flyway.enabled=false",
    "rsdp.order.invite-secret=isolated-entry-test-only-never-for-production","rsdp.ai.model=wiremock-only","rsdp.ai.embedding-model=disabled",
    "rsdp.ai.auto-adopt-scopes=wiremock-only/SF","spring.ai.dashscope.api-key=test","rsdp.ai.api-key=local-wiremock",
    "storage.type=local","storage.local-path=target/isolated-pdf","mybatis-plus.type-handlers-package=com.rsdp.config.typehandler"})
class PdfEntryIT {
    static final WireMockServer models=new WireMockServer(0);
    @DynamicPropertySource
    static void setup(DynamicPropertyRegistry props) {
        models.start();
        props.add("rsdp.ai.base-url",models::baseUrl);
        props.add("rsdp.ai.embedding-base-url",()->models.baseUrl()+"/embed");
        props.add("rsdp.ai.book-text.base-url",models::baseUrl);
        props.add("rsdp.ai.book-text.provider",()->"deepseek");
        props.add("rsdp.ai.book-text.model",()->"deepseek-flash");
        props.add("rsdp.ai.book-text.api-key",()->"wire-only");
        props.add("rsdp.ai.book-text.enabled",()->true);
        props.add("rsdp.ai.book-text.estimate-cny",()->"0.01");
        props.add("rsdp.ai.mock.enabled",()->false);
    }
    @AfterAll static void stop() { models.stop(); }
    @Autowired PdfEntryController api;
    @Autowired JdbcTemplate db;
    @Autowired ObjectMapper json;
    @Autowired SingleEntryMedia media;
    @Autowired AiCallLedger calls;
    @Autowired SingleEntryService singles;

    @BeforeEach void login() {
        db.update("INSERT INTO sys_user(user_id,username,password_hash) VALUES('book','book','disabled') ON CONFLICT DO NOTHING");
        db.update("INSERT INTO sys_user_role(user_id,role_id) VALUES('book',1) ON CONFLICT DO NOTHING");
        auth("book","ROLE_ADMIN");
    }
    @AfterEach void logout() { SecurityContextHolder.clearContext(); }

    void auth(String id,String role) {
        var roles=List.of(role,"product:import","product:create","product:read","product:update","rsku:read")
            .stream().map(SimpleGrantedAuthority::new).toList();
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
            new SecurityUser(id,id,"disabled",roles),null,roles));
    }

    @Autowired ProductEntryService entries;
    @Autowired TransactionTemplate transactions;

    @Test void bookUploadRejectsOneByteOver200MiBBeforeCreatingDraft() {
        var file=mock(MultipartFile.class);
        when(file.getSize()).thenReturn(200L*1024*1024+1);
        var before=api.list().getData();
        var error=assertThrows(BusinessException.class,()->api.upload(file));
        assertTrue(error.getMessage().contains("200MB"));
        assertEquals(before,api.list().getData());
    }

    private byte[] jointWorkbook() throws Exception {
        db.update("INSERT INTO factory_master(factory_code,factory_name,factory_level) VALUES('T001','录入回归工厂','A') ON CONFLICT DO NOTHING");
        var out=new ByteArrayOutputStream();
        try(var book=new org.apache.poi.xssf.usermodel.XSSFWorkbook()) {
            var sheet=book.createSheet("沙发");
            sheet.createRow(0).createCell(0).setCellValue("工厂：录入回归工厂");
            var header=sheet.createRow(1);
            var row=sheet.createRow(2);
            var labels=List.of("型号","品名","尺寸","出厂价");
            for(int i=0;i<labels.size();i++) header.createCell(i).setCellValue(labels.get(i));
            row.createCell(0).setCellValue("IT"+UUID.randomUUID().toString().substring(0,8));
            row.createCell(1).setCellValue("测试沙发");
            row.createCell(2).setCellValue("2400*800*900");
            row.createCell(3).setCellValue(2000);
            book.write(out);
        }
        return out.toByteArray();
    }

    private ExcelAiMappingRequest sheetRequest(byte[] file) {
        var upload=entries.upload(new MockMultipartFile("file","joint.xlsx","application/octet-stream",file),0);
        var r=new ExcelAiMappingRequest();
        r.setBatchId(upload.getBatchId());
        r.setDefaultFactoryCode("T001");
        r.setDefaultMaterialCode("MT");
        r.setExpectedRevision(upload.getPreviewRevision());
        r.setMapping(Map.of("型号","externalCode","品名","productName","尺寸","dimensions"));
        r.setDefaultProductLevel("A");
        r.setCategoryMode(CategoryMode.SINGLE);
        r.setCategoryHint("FS");
        r.setSelectedPriceColumns(List.of("出厂价"));
        return r;
    }

    @Test void pictureMatchSharesImagesAcrossSeparateProductsWithoutConsumingTheirModelOrQuote() throws Exception {
        var file=new ByteArrayOutputStream();
        String sheetHash;
        try (var workbook=new org.apache.poi.xssf.usermodel.XSSFWorkbook(new ByteArrayInputStream(jointWorkbook()))) {
            var source=workbook.getSheetAt(0);
            source.getRow(1).createCell(4).setCellValue("产品图片");
            EntryMergedPhotoChecks.addPicture(source,2,4,480);
            sheetHash=ContentHashes.sha256Hex(workbook.getAllPictures().getFirst().getData());
            var row=workbook.getSheetAt(0).createRow(3);
            row.createCell(0).setCellValue("IT"+UUID.randomUUID().toString().substring(0,8));
            row.createCell(1).setCellValue("测试沙发");
            row.createCell(2).setCellValue("2100*800*900");
            row.createCell(3).setCellValue(1800);
            workbook.write(file);
        }
        var sheet=sheetRequest(file.toByteArray());
        String id=start().task();
        var image=api.parse(id,1,1,0,false).getData().images().getFirst();
        var small=ImageIO.read(new ByteArrayInputStream(api.thumbnail(id,image.id()).getBody()));
        assertEquals(256,small.getHeight());
        assertEquals(153,small.getWidth());
        auth("stranger","ROLE_ADMIN");
        assertThrows(BusinessException.class,()->api.thumbnail(id,image.id()));
        auth("book","ROLE_ADMIN");
        var pic=api.crop(id,2,new Crop(1,image.id(),new ProductBoundingBox(.1,0,.82,1),1)).getData();
        var pdf=api.save(id,new Save(2,List.of(item(1,pic.id())),null)).getData();
        var candidate=pdf.drafts().getFirst().id();
        var gallery=Map.of(pic.id(),new EntryTaskRequest.Picture("style",List.of(),false));
        var matches=new HashMap<Integer,EntryTaskRequest.Match>();
        var book=new EntryTaskRequest.Book(id,pdf.revision(),matches);
        matches.put(3,new EntryTaskRequest.Match(candidate,3,true,gallery,false,null,null,true));
        matches.put(4,new EntryTaskRequest.Match(candidate,4,true,gallery));
        assertThrows(BusinessException.class,()->entries.save(new EntryTaskRequest(0,sheet,Map.of(),null,false,false,book)));
        matches.put(4,new EntryTaskRequest.Match(candidate,4,true,gallery,false,null,null,true));
        var saved=entries.save(new EntryTaskRequest(0,sheet,Map.of(),null,false,false,book));
        assertEquals(2,saved.drafts().size());
        var targets=new HashSet<String>();
        for (int i=0;i<2;i++) {
            var ids=List.of(saved.drafts().get(i).id());
            var plan=entries.preview(saved.id(),new EntryTaskRequest.Selection(saved.revision(),ids));
            saved=entries.confirm(saved.id(),new EntryTaskRequest.Confirm(plan.token(),UUID.randomUUID()));
            var done=saved.drafts().get(i);
            assertEquals("done",done.state(),done.note());
            assertTrue(targets.add(done.target()));
            assertEquals(i==0,api.get(id).getData().drafts().getFirst().joined());
            assertEquals(1,db.queryForObject("SELECT count(*) FROM image_assets WHERE rspu_id=? AND content_hash=?",
                Integer.class,done.target(),pic.hash()));
            // 有 Excel 商品图时沿用原封面，另一款缺图时才由画册图补位。
            assertEquals(i==0?sheetHash:pic.hash(),db.queryForObject(
                "SELECT content_hash FROM image_assets WHERE rspu_id=? AND is_primary",String.class,done.target()));
            assertEquals(1,db.queryForObject("SELECT count(*) FROM rsku_supply WHERE rspu_id=?",Integer.class,done.target()));
            assertEquals("true",db.queryForObject("SELECT plan_evidence->0->'book'->>'photosOnly' FROM rspu_variant WHERE rspu_id=?",String.class,done.target()));
        }
    }

    @Test void emptyTextAndRetryReturnOnlyValidatedNoMatch() throws Exception {
        models.resetAll();
        var sheet=sheetRequest(jointWorkbook());
        String id=start().task();
        api.parse(id,1,1,0,false);
        var pdf=api.save(id,new Save(2,List.of(item(1,null)),null)).getData();
        var task=entries.save(new EntryTaskRequest(0,sheet,Map.of(),null,false,false,new EntryTaskRequest.Book(id,pdf.revision(),Map.of())));
        var input=new com.rsdp.dto.request.BookTextRequest(task.revision(),pdf.revision(),3,List.of(pdf.drafts().getFirst().id()));
        models.stubFor(post(urlEqualTo("/chat/completions")).willReturn(okJson("""
            {"choices":[{"finish_reason":"stop","message":{"content":"  "}}]}
            """)));
        assertEquals("fallback",entries.compareBook(task.id(),input).status());
        models.resetAll();
        models.stubFor(post(urlEqualTo("/chat/completions")).inScenario("limit")
            .whenScenarioStateIs("Started").willSetStateTo("available").willReturn(aResponse().withStatus(429)));
        models.stubFor(post(urlEqualTo("/chat/completions")).inScenario("limit").whenScenarioStateIs("available")
            .willReturn(okJson(json.writeValueAsString(Map.of("choices",List.of(Map.of("finish_reason","stop","message",
                Map.of("content",json.writeValueAsString(Map.of("reason","无证据","matches",List.of()))))))))));
        assertEquals("none",entries.compareBook(task.id(),input).status());
        assertTrue(entries.compareBook(task.id(),input).cached());
        models.verify(2,postRequestedFor(anyUrl()).withRequestBody(containing("json_object")));
        assertEquals(1,db.queryForObject("SELECT count(*) FROM ai_call_log WHERE batch_id=? AND source='book_text' AND attempt=1",Integer.class,task.id()));
        models.resetAll();
    }

    @Test void bookAdviceUsesOnlyAuthorizedSavedDraftAndNeverLinks() throws Exception {
        models.resetAll();
        var out=new ByteArrayOutputStream();
        try (var workbook=new org.apache.poi.xssf.usermodel.XSSFWorkbook(new ByteArrayInputStream(jointWorkbook()))) {
            var source=workbook.getSheetAt(0);
            source.getRow(2).getCell(1).setCellValue("沙发 138-0000-1234");
            source.getRow(1).createCell(4).setCellValue("规格");
            source.getRow(2).createCell(4).setCellValue("内部特供");
            workbook.write(out);
        }
        var sheet=sheetRequest(out.toByteArray());
        String id=start().task();
        api.parse(id,1,1,0,false);
        var mixed=new Candidate(1,"沙发 2999/套",true,List.of(1),item(1,null).form(),null);
        var pdf=api.save(id,new Save(2,List.of(mixed,item(2,null)),null)).getData();
        var t=entries.save(new EntryTaskRequest(0,sheet,Map.of(),null,false,false,new EntryTaskRequest.Book(id,pdf.revision(),Map.of())));
        var candidate=pdf.drafts().getFirst().id();
        var request=new com.rsdp.dto.request.BookTextRequest(t.revision(),pdf.revision(),3,List.of(candidate));
        var invalid=new com.rsdp.dto.request.BookTextRequest(t.revision(),pdf.revision(),3,List.of(UUID.randomUUID()));
        assertThrows(BusinessException.class,()->entries.compareBook(t.id(),invalid));
        auth("stranger","ROLE_ADMIN");
        assertThrows(BusinessException.class,()->entries.compareBook(t.id(),request));
        auth("book","ROLE_ADMIN");
        db.update("UPDATE product_entry_task SET factory_code=NULL WHERE task_id=?",id);
        assertThrows(BusinessException.class,()->entries.compareBook(t.id(),request));
        db.update("UPDATE product_entry_task SET factory_code='T001' WHERE task_id=?",id);
        var before=org.springframework.test.util.ReflectionTestUtils.getField(calls,"batchBudget");
        try {
            org.springframework.test.util.ReflectionTestUtils.setField(calls,"batchBudget",java.math.BigDecimal.ZERO);
            assertEquals("fallback",entries.compareBook(t.id(),request).status());
            models.verify(0,postRequestedFor(anyUrl()));
        } finally {
            org.springframework.test.util.ReflectionTestUtils.setField(calls,"batchBudget",before);
        }
        for (String alias:List.of("C2","C1")) {
            var answer=Map.of("reason","尺寸待核","matches",List.of(Map.of("id",alias,"reason","名称相近",
                "confidence",.6,"conflicts",List.of("规格"))));
            models.stubFor(post(urlEqualTo("/chat/completions")).willReturn(okJson(json.writeValueAsString(Map.of(
                "choices",List.of(Map.of("finish_reason","stop","message",Map.of("content",json.writeValueAsString(answer)))))))));
            var result=entries.compareBook(t.id(),request);
            if ("C2".equals(alias)) assertEquals("fallback",result.status());
            else assertEquals(candidate,result.matches().getFirst().candidate());
        }
        assertTrue(entries.compareBook(t.id(),request).cached());
        models.verify(2,postRequestedFor(anyUrl()).withRequestBody(containing("2400*800*900"))
            .withRequestBody(containing("100×80×90cm")).withRequestBody(notContaining("138-0000-1234"))
            .withRequestBody(notContaining("内部特供")).withRequestBody(notContaining("2999/套"))
            .withRequestBody(notContaining(mixed.form().productName()))
            .withRequestBody(notContaining("\\\"2000\\\"")).withRequestBody(notContaining(candidate.toString()))
            .withRequestBody(notContaining("工厂")).withRequestBody(notContaining("出厂价")));
        assertEquals(2,db.queryForObject("SELECT count(*) FROM ai_call_log WHERE batch_id=? AND source='book_text' AND status='success'",Integer.class,t.id()));
        assertTrue(entries.get(t.id()).form().book().rows().isEmpty());
        models.resetAll();
    }

    @Test void splitOnlyFirstAndSceneEvidenceRemainSeparateAcrossBatches() throws Exception {
        byte[] file=jointWorkbook();
        var first=sheetRequest(file);
        var repeat=sheetRequest(file);
        String id=start().task();
        var image=api.parse(id,1,1,0,false).getData().images().getFirst();
        var round=api.crop(id,2,new Crop(1,image.id(),new ProductBoundingBox(0,0,1,.42),1)).getData();
        var square=api.crop(id,2,new Crop(1,image.id(),new ProductBoundingBox(0,.58,1,.42),1)).getData();
        var pdf=api.save(id,new Save(2,List.of(item(1,round.id()),item(2,square.id()),item(3,null)),null)).getData();
        var a=pdf.drafts().getFirst().id();
        var b=pdf.drafts().get(1).id();
        var unused=pdf.drafts().getLast().id();
        var scene=new EntryTaskRequest.Picture("scene",List.of(3),false);
        var decisions=new HashMap<Integer,EntryTaskRequest.Match>();
        decisions.put(3,new EntryTaskRequest.Match(a,3,true,Map.of(round.id(),scene),false,1,1360));
        decisions.put(-2,new EntryTaskRequest.Match(b,3,true,Map.of()));
        var link=new EntryTaskRequest.Book(id,pdf.revision(),decisions);
        var t=entries.save(new EntryTaskRequest(0,first,Map.of(),null,false,false,link));
        assertEquals(List.of(true,true,false),api.get(id).getData().drafts().stream().map(Draft::joined).toList());
        assertEquals("blocked",t.drafts().getLast().state());
        assertTrue(t.drafts().getLast().note().contains("报价"));
        var other=new EntryTaskRequest.Book(id,pdf.revision(),Map.of(3,new EntryTaskRequest.Match(unused,3,true,Map.of())));
        var second=entries.save(new EntryTaskRequest(0,repeat,Map.of(),null,false,false,other));
        var otherSelection=new EntryTaskRequest.Selection(second.revision(),List.of(second.drafts().getFirst().id()));
        var previous=entries.preview(second.id(),otherSelection);
        var plan=entries.preview(t.id(),new EntryTaskRequest.Selection(t.revision(),List.of(t.drafts().getFirst().id())));
        var partial=entries.confirm(t.id(),new EntryTaskRequest.Confirm(plan.token(),UUID.randomUUID()));
        var split=partial.drafts().getFirst();
        assertEquals("done",split.state(),split.note());
        assertTrue(entries.analysis(t.id()).isEmpty());
        assertNull(partial.drafts().getLast().target());
        assertEquals(square.hash(),db.queryForObject("SELECT content_hash FROM image_assets WHERE rspu_id=?",String.class,split.target()));
        assertEquals(0,db.queryForObject("SELECT count(*) FROM rsku_supply WHERE rspu_id=?",Integer.class,split.target()));
        assertThrows(BusinessException.class,()->entries.preview(second.id(),otherSelection));
        var raced=entries.confirm(second.id(),new EntryTaskRequest.Confirm(previous.token(),UUID.randomUUID()));
        assertEquals("failed",raced.drafts().getFirst().state());
        assertTrue(raced.drafts().getFirst().note().contains("其他批次"));
        var again=entries.save(new EntryTaskRequest(raced.revision(),repeat,Map.of(),null,false,false,other));
        assertEquals("blocked",again.drafts().getFirst().state());
        entries.delete(again.id(),again.revision());
        assertNotNull(api.preview(id,new Selection(pdf.revision(),List.of(unused))).getData().token());
        var main=partial.drafts().getLast().id();
        var noPrice=new EntryTaskRequest.Specification(null,null,null,"variant",List.of(),false,"single",
            List.of(),Map.of(),null,null,false,false,null,true);
        var reopened=entries.save(new EntryTaskRequest(partial.revision(),first,Map.of(),null,false,false,link));
        assertEquals("blocked",reopened.drafts().getLast().state());
        var saved=entries.save(new EntryTaskRequest(reopened.revision(),first,Map.of(3,noPrice),null,false,false,link));
        var next=entries.preview(t.id(),new EntryTaskRequest.Selection(saved.revision(),List.of(main)));
        var result=entries.confirm(t.id(),new EntryTaskRequest.Confirm(next.token(),UUID.randomUUID())).drafts().getLast();
        assertEquals("done",result.state(),result.note());
        assertNotEquals(split.target(),result.target());
        assertEquals(1360,entries.get(t.id()).form().book().rows().get(3).depthMm());
        assertEquals(1,db.queryForObject("""
            SELECT count(*) FROM rspu_variant WHERE rspu_id=? AND plan_evidence->0->'book'->>'manualDepthMm'='1360'
            AND plan_evidence->0->'book'->>'depthPage'='1'
            """,Integer.class,result.target()));
        assertEquals(round.hash(),db.queryForObject("SELECT content_hash FROM image_assets WHERE rspu_id=? AND NOT is_primary",
            String.class,result.target()));
        assertEquals("scene",db.queryForObject("SELECT role FROM product_image_binding WHERE rspu_id=?",String.class,result.target()));
        assertEquals(0,db.queryForObject("SELECT count(*) FROM rsku_supply WHERE rspu_id=?",Integer.class,result.target()));
    }

    @Test void changingBooksWithTheSameLocalGroupKeepsBothSplits() throws Exception {
        var request=sheetRequest(jointWorkbook());
        var first=start().task();
        api.parse(first,1,1,0,false);
        var a=api.save(first,new Save(2,List.of(item(1,null)),null)).getData();
        var one=new EntryTaskRequest.Match(a.drafts().getFirst().id(),3,true,Map.of());
        var link=new EntryTaskRequest.Book(first,a.revision(),Map.of(-1,one));
        var saved=entries.save(new EntryTaskRequest(0,request,Map.of(),null,false,false,link));
        var plan=entries.preview(saved.id(),new EntryTaskRequest.Selection(saved.revision(),List.of(saved.drafts().getFirst().id())));
        var partial=entries.confirm(saved.id(),new EntryTaskRequest.Confirm(plan.token(),UUID.randomUUID()));
        var original=partial.drafts().getFirst().target();
        assertNotNull(original);
        var detached=entries.save(new EntryTaskRequest(partial.revision(),request,Map.of()));
        var second=start().task();
        api.parse(second,1,1,0,false);
        var b=api.save(second,new Save(2,List.of(item(1,null)),null)).getData();
        var two=new EntryTaskRequest.Match(b.drafts().getFirst().id(),3,true,Map.of());
        var collision=new EntryTaskRequest.Book(second,b.revision(),Map.of(-1,two));
        assertThrows(BusinessException.class,()->entries.save(new EntryTaskRequest(detached.revision(),request,Map.of(),null,false,false,collision)));
        var changed=new EntryTaskRequest.Book(second,b.revision(),Map.of(-2,two));
        entries.save(new EntryTaskRequest(detached.revision(),request,Map.of(),null,false,false,changed));
        var resumed=entries.get(saved.id());
        assertEquals(two.candidate(),resumed.form().book().rows().get(-2).candidate());
        assertEquals("blocked",resumed.drafts().getLast().state());
        var next=entries.preview(saved.id(),new EntryTaskRequest.Selection(resumed.revision(),List.of(resumed.drafts().getFirst().id())));
        var done=entries.confirm(saved.id(),new EntryTaskRequest.Confirm(next.token(),UUID.randomUUID()));
        assertEquals(original,done.drafts().get(1).target());
        assertNotNull(done.drafts().getFirst().target());
        assertNotEquals(original,done.drafts().getFirst().target());
        assertEquals(done.drafts().getFirst().target(),api.get(second).getData().drafts().getFirst().target());
    }

    @Test void jointSaveWaitsForBookBeforeUpdatingReservedCandidates() throws Exception {
        var request=sheetRequest(jointWorkbook());
        var id=start().task();
        api.parse(id,1,1,0,false);
        var items=List.of(item(1,null));
        var pdf=api.save(id,new Save(2,items,null)).getData();
        var candidate=pdf.drafts().getFirst().id();
        var link=new EntryTaskRequest.Book(id,pdf.revision(),Map.of(3,new EntryTaskRequest.Match(candidate,3,true,Map.of())));
        var saved=entries.save(new EntryTaskRequest(0,request,Map.of(),null,false,false,link));
        try (var pool=Executors.newVirtualThreadPerTaskExecutor()) {
            var waiting=transactions.execute(tx->{
                db.queryForObject("SELECT task_id FROM product_entry_task WHERE task_id=? FOR UPDATE",String.class,id);
                var future=pool.submit(()->{
                    auth("book","ROLE_ADMIN");
                    try {
                        return assertThrows(BusinessException.class,()->entries.save(
                            new EntryTaskRequest(saved.revision(),request,Map.of(),null,false,false,link)));
                    } finally { logout(); }
                });
                long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(10);
                while (!Boolean.TRUE.equals(db.queryForObject("""
                        SELECT EXISTS(SELECT FROM pg_stat_activity WHERE pg_backend_pid()=ANY(pg_blocking_pids(pid)))
                        """,Boolean.class))) {
                    if (future.isDone() || System.nanoTime()>deadline) fail("联合保存未等待画册锁");
                    java.util.concurrent.locks.LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(20));
                }
                // 联合保存等待任务锁时不能持有候选行锁，否则独立保存会反向等待。
                assertEquals(saved.id(),db.queryForObject(
                    "SELECT joined_by FROM product_entry_draft WHERE draft_id=? FOR UPDATE NOWAIT",String.class,candidate));
                api.save(id,new Save(pdf.revision(),items,null));
                return future;
            });
            assertTrue(waiting.get(10,TimeUnit.SECONDS).getMessage().contains("草稿已更新"));
            assertEquals(saved.id(),db.queryForObject("SELECT joined_by FROM product_entry_draft WHERE draft_id=?",String.class,candidate));
        }
    }

    @Test void jointSplitUsesExcelMediaSettingsOnceAndSkipsMissingCover() throws Exception {
        models.resetAll();
        String vector=String.join(",",Collections.nCopies(1024,"0.03125"));
        models.stubFor(post(urlEqualTo("/embed")).willReturn(okJson(
            "{\"output\":{\"embeddings\":[{\"embedding\":["+vector+"]}]}}")));
        var labels=Map.of("categoryCode","SF","productType","STRAIGHT_SOFA","confidence","high",
            "sixDimTags",Map.of("A","一字型"),"sixDimCertainty",Map.of("A","clear"));
        var message=Map.of("role","assistant","content",json.writeValueAsString(labels));
        var response=json.writeValueAsString(Map.of("choices",List.of(Map.of("message",message))));
        models.stubFor(post(urlEqualTo("/chat/completions")).willReturn(okJson(response)));
        var sheet=sheetRequest(jointWorkbook());
        var id=start().task();
        var image=api.parse(id,1,1,0,false).getData().images().getFirst();
        var cover=api.crop(id,2,new Crop(1,image.id(),new ProductBoundingBox(0,0,1,.75),1)).getData();
        var pdf=api.save(id,new Save(2,List.of(item(1,cover.id()),item(2,null)),null)).getData();
        var link=new EntryTaskRequest.Book(id,pdf.revision(),Map.of(
            -1,new EntryTaskRequest.Match(pdf.drafts().getFirst().id(),3,true,Map.of(),true),
            -2,new EntryTaskRequest.Match(pdf.drafts().getLast().id(),3,true,Map.of(),true)));
        var saved=entries.save(new EntryTaskRequest(0,sheet,Map.of(),null,true,true,link,"smart"));
        var splits=saved.drafts().stream().filter(d->d.rows().getFirst()<0).map(ProductEntryLedger.Draft::id).toList();
        var selection=entries.preview(saved.id(),new EntryTaskRequest.Selection(saved.revision(),splits));
        var command=new EntryTaskRequest.Confirm(selection.token(),UUID.randomUUID());
        assertTrue(entries.analysis(saved.id()).isEmpty());
        var result=entries.confirm(saved.id(),command);
        entries.confirm(saved.id(),command);
        var withImage=result.drafts().stream().filter(d->d.rows().contains(-1)).findFirst().orElseThrow();
        var withoutImage=result.drafts().stream().filter(d->d.rows().contains(-2)).findFirst().orElseThrow();
        assertEquals("拆款仅建档，未复制原行报价",withImage.note());
        assertEquals("无可用封面，未发起图片任务，拆款仅建档，未复制原行报价",withoutImage.note());
        assertEquals(1,db.queryForObject("""
            SELECT count(*) FROM rspu_factory_mapping
            WHERE rspu_id=? AND factory_code='T001' AND status='active' AND NOT is_primary
            """,Integer.class,withImage.target()));
        org.awaitility.Awaitility.await().pollInSameThread().atMost(15,TimeUnit.SECONDS).untilAsserted(()->{
            var jobs=entries.analysis(saved.id());
            assertEquals(1,jobs.size());
            var job=jobs.getFirst();
            assertEquals(withImage.id(),job.get("draft"));
            assertEquals("smart",job.get("mode"));
            assertEquals(true,job.get("vectorReady"));
            assertEquals(true,job.get("visionReady"));
            assertTrue(((List<?>)job.get("automaticDimensions")).contains("A"),job.toString());
        });
        models.verify(1,postRequestedFor(urlEqualTo("/embed")));
    }

    @Test void jointReviewReserveSplitAndReplay() throws Exception {
        var r=sheetRequest(jointWorkbook());
        var before=counts();
        String id=start().task();
        var image=api.parse(id,1,1,0,false).getData().images().getFirst();
        var pic=api.crop(id,2,new Crop(1,image.id(),new ProductBoundingBox(0,0,1,.5),1)).getData();
        var candidates=List.of(item(1,pic.id()),item(2,null),item(3,null));
        var pdf=api.save(id,new Save(2,candidates,null)).getData();
        UUID a=pdf.drafts().getFirst().id(), b=pdf.drafts().get(1).id();
        var selected=new Selection(3,List.of(a));
        var token=api.preview(id,selected).getData().token();
        var rows=new HashMap<Integer,EntryTaskRequest.Match>();
        rows.put(3,new EntryTaskRequest.Match(a,3,false,Map.of()));
        var link=new EntryTaskRequest.Book(id,3,rows);
        db.update("INSERT INTO factory_master(factory_code,factory_name,factory_level) VALUES('T002','其他工厂','A') ON CONFLICT DO NOTHING");
        db.update("INSERT INTO entry_file_factory VALUES(?,'T002')",pdf.book().hash());
        assertThrows(BusinessException.class,()->entries.save(new EntryTaskRequest(0,r,Map.of(),null,false,false,link)));
        db.update("DELETE FROM entry_file_factory WHERE file_hash=?",pdf.book().hash());
        var blocked=entries.save(new EntryTaskRequest(0,r,Map.of(),null,false,false,link));
        String batch=blocked.id();
        var main=blocked.drafts().getFirst();
        assertEquals("blocked",main.state());
        assertThrows(BusinessException.class,()->api.preview(id,selected));
        assertThrows(BusinessException.class,()->api.discard(id,3));
        assertThrows(BusinessException.class,()->api.confirm(id,new SingleEntry.Confirm(token,UUID.randomUUID())));
        assertEquals(3,api.get(id).getData().revision());
        rows.put(-1,new EntryTaskRequest.Match(a,3,true,Map.of()));
        assertThrows(BusinessException.class,()->entries.save(new EntryTaskRequest(1,r,Map.of(),null,false,false,link)));
        rows.remove(-1);
        rows.put(-2,new EntryTaskRequest.Match(b,3,true,Map.of(),true));
        var cover=new EntryTaskRequest.Picture("style",List.of(),true);
        rows.put(3,new EntryTaskRequest.Match(a,3,true,Map.of(UUID.randomUUID(),cover)));
        var forged=entries.save(new EntryTaskRequest(1,r,Map.of(),null,false,false,link));
        assertThrows(BusinessException.class,()->entries.preview(batch,new EntryTaskRequest.Selection(forged.revision(),List.of(main.id()))));
        rows.put(3,new EntryTaskRequest.Match(a,3,true,Map.of(pic.id(),cover)));
        var saved=entries.save(new EntryTaskRequest(2,r,Map.of(),null,false,false,link));
        var stale=entries.preview(batch,new EntryTaskRequest.Selection(saved.revision(),List.of(main.id())));
        api.save(id,new Save(3,candidates,null));
        assertThrows(BusinessException.class,()->entries.preview(batch,new EntryTaskRequest.Selection(saved.revision(),List.of(main.id()))));
        assertThrows(BusinessException.class,()->api.confirm(id,new SingleEntry.Confirm(token,UUID.randomUUID())));
        assertThrows(BusinessException.class,()->entries.confirm(batch,new EntryTaskRequest.Confirm(stale.token(),UUID.randomUUID())));
        var current=entries.save(new EntryTaskRequest(3,r,Map.of(),null,false,false,new EntryTaskRequest.Book(id,4,rows)));
        assertThrows(BusinessException.class,()->entries.confirm(batch,new EntryTaskRequest.Confirm(stale.token(),UUID.randomUUID())));
        assertEquals(before,counts());
        var plan=entries.preview(batch,new EntryTaskRequest.Selection(current.revision(),List.of(main.id())));
        var command=new EntryTaskRequest.Confirm(plan.token(),UUID.randomUUID());
        var result=entries.confirm(batch,command);
        var done=result.drafts().getLast();
        assertEquals("done",done.state(),done.note());
        assertEquals(done.target(),api.get(id).getData().drafts().getFirst().target());
        assertEquals(1,db.queryForObject("SELECT count(*) FROM rspu_variant WHERE rspu_id=? AND plan_evidence::text LIKE '%pdfHash%'",Integer.class,done.target()));
        assertEquals(1,db.queryForObject("SELECT count(*) FROM image_assets WHERE rspu_id=? AND is_primary",Integer.class,done.target()));
        var after=counts();
        assertEquals(before.get(2)+1,after.get(2));
        entries.confirm(batch,command);
        assertEquals(after,counts());
        var split=entries.preview(batch,new EntryTaskRequest.Selection(result.revision(),List.of(result.drafts().getFirst().id())));
        var last=entries.confirm(batch,new EntryTaskRequest.Confirm(split.token(),UUID.randomUUID())).drafts().getFirst();
        assertEquals("done",last.state(),last.note());
        assertNotEquals(done.target(),last.target());
        assertEquals(after.get(2),counts().get(2));
        assertNull(api.get(id).getData().drafts().getLast().target());
    }

    Task start() throws Exception {
        var out=new ByteArrayOutputStream();
        try(var doc=new PDDocument()) {
            var img=new BufferedImage(300,180,BufferedImage.TYPE_INT_RGB);
            int tint=new Random().nextInt(240);
            for(int x=0;x<300;x++) for(int y=0;y<180;y++) img.setRGB(x,y,x<150?0xff0000+tint:0x00ff00+tint);
            var source=LosslessFactory.createFromImage(doc,img);
            for(int i=0;i<2;i++) {
                var page=new PDPage(new PDRectangle(300,180));
                page.setRotation(90);
                doc.addPage(page);
                try(var stream=new PDPageContentStream(doc,page)) { stream.drawImage(source,0,0); }
            }
            doc.save(out);
        }
        return api.upload(new MockMultipartFile("file","demo.pdf","application/pdf",out.toByteArray())).getData();
    }
    List<Integer> counts() {
        return List.of("rspu_master","rspu_variant","rsku_supply","image_assets","image_occurrence","product_image_binding")
            .stream().map(t->db.queryForObject("SELECT count(*) FROM "+t,Integer.class)).toList();
    }
    Candidate item(int i,UUID pic) {
        var variant=new SingleEntry.Variant("new-a","规格"+i,"MT",null,null,i+"00×80×90","cm","PDF P1","single",
            "直排","左","座高420",List.of(),null,List.of(),"active",List.of());
        var f=new SingleEntry("商品"+UUID.randomUUID(),"SF","MC","A",null,null,Map.of(),List.of(),List.of(),
            List.of(),null,List.of(variant),pic==null?List.of():List.of(new SingleEntry.Picture(pic.toString(),"style",List.of(),true)),List.of(),false);
        return new Candidate(i,"A"+i,true,List.of(1),f,null);
    }

    @Test void noWritesBeforeConfirmAndResumeOnlyPending() throws Exception {
        models.resetRequests();
        var before=counts();
        var id=start().task();
        var page=api.parse(id,1,1,0,false).getData();
        assertNull(page.failure());
        var image=page.images().getFirst();
        assertEquals(180,image.width());
        assertEquals(300,image.height());
        assertEquals(image.id(),api.parse(id,2,2,0,false).getData().images().getFirst().id());
        var first=api.crop(id,3,new Crop(1,image.id(),new ProductBoundingBox(0,0,1,.5),1)).getData();
        assertEquals(first.id(),api.crop(id,3,new Crop(1,image.id(),new ProductBoundingBox(0,0,1,.5),2)).getData().id());
        var whole=api.crop(id,3,new Crop(1,image.id(),new ProductBoundingBox(0,0,1,1),1)).getData();
        assertEquals(image.hash(),whole.hash());
        models.verify(0,postRequestedFor(anyUrl()));
        var second=api.crop(id,3,new Crop(1,image.id(),new ProductBoundingBox(0,.5,1,.5),1)).getData();
        var top=ImageIO.read(new ByteArrayInputStream(media.data(first.id()).bytes()));
        assertEquals(150,top.getHeight());
        assertEquals(0xff0000,top.getRGB(10,10)&0xffff00);
        assertEquals(0x00ff00,ImageIO.read(new ByteArrayInputStream(media.data(second.id()).bytes())).getRGB(10,10)&0xffff00);
        assertThrows(BusinessException.class,()->api.crop(id,3,new Crop(1,image.id(),new ProductBoundingBox(0,.6,1,.5),2)));
        var saved=api.save(id,new Save(3,List.of(item(1,first.id()),item(2,second.id())),json.createObjectNode().put("page",1))).getData();
        assertEquals(1,api.get(id).getData().book().workspace().path("page").asInt());
        var a=saved.drafts().getFirst().id();
        var b=saved.drafts().getLast().id();
        var token=api.preview(id,new Selection(4,List.of(a))).getData().token();
        assertEquals(before,counts());
        var key=new SingleEntry.Confirm(token,UUID.randomUUID());
        var result=api.confirm(id,key).getData();
        assertEquals("done",result.drafts().getFirst().state());
        assertEquals("ready",result.drafts().getLast().state());
        var savedVariant=singles.original(result.drafts().getFirst().target(),null).form().variants().getFirst();
        assertEquals("cm",savedVariant.unit());
        assertEquals("100×80×90",savedVariant.size());
        assertEquals("座高420",savedVariant.parameters());
        assertEquals(result.drafts(),api.confirm(id,key).getData().drafts());
        assertThrows(BusinessException.class,()->api.preview(id,new Selection(5,List.of(a,b))));
        var pending=api.preview(id,new Selection(5,List.of(b))).getData();
        api.confirm(id,new SingleEntry.Confirm(pending.token(),UUID.randomUUID()));
        assertEquals(before.get(0)+2,counts().get(0));
        assertEquals(before.get(2),counts().get(2));
        assertEquals(2,db.queryForObject("SELECT count(*) FROM image_occurrence WHERE source_locator->>'pdfTask'=? AND source_locator->'pixels' IS NOT NULL",Integer.class,id));
        assertEquals(0,models.findAll(postRequestedFor(urlEqualTo("/embed"))).size());
    }

    @Test void sourceRightsRotationExpiryAndStaleRevision() throws Exception {
        var id=start().task();
        var page=api.parse(id,1,1,270,false).getData();
        assertEquals(300,page.images().getFirst().width());
        assertTrue(api.list().getData().stream().anyMatch(r->id.equals(r.get("task"))));
        assertThrows(BusinessException.class,()->api.parse(id,1,1,0,false));
        auth("other","ROLE_ADMIN");
        assertThrows(BusinessException.class,()->api.image(id,page.preview().id()));
        auth("book","ROLE_FACTORY_ADMIN");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->api.get(id));
        auth("book","ROLE_ADMIN");
        assertTrue(api.image(id,page.preview().id()).getBody().length>0);
        db.update("UPDATE product_entry_task SET updated_at=now()-interval '31 days' WHERE task_id=?",id);
        assertThrows(BusinessException.class,()->api.get(id));
    }

    @Test void cropSuggestionsSharePdfBudgetAndDoNotFillUnknownValues() throws Exception {
        String id=start().task();
        var page=api.parse(id,1,1,0,false).getData().preview();
        var image=api.crop(id,2,new Crop(1,page.id(),new ProductBoundingBox(.3,.2,.6,.5),1)).getData();
        var before=org.springframework.test.util.ReflectionTestUtils.getField(calls,"batchBudget");
        var price=org.springframework.test.util.ReflectionTestUtils.getField(calls,"chat");
        models.resetAll();
        try {
            org.springframework.test.util.ReflectionTestUtils.setField(calls,"chat",new java.math.BigDecimal("0.01"));
            org.springframework.test.util.ReflectionTestUtils.setField(calls,"batchBudget",java.math.BigDecimal.ZERO);
            assertThrows(BusinessException.class,()->media.suggest(image.id(),"FS","ARMCHAIR"));
            models.verify(0,postRequestedFor(urlEqualTo("/chat/completions")));
            assertEquals(1,db.queryForObject("""
                SELECT count(*) FROM ai_call_log WHERE batch_id=? AND task_id=? AND source='pdf_entry' AND status='blocked'
                """,Integer.class,id,image.id().toString()));
            var labels=Map.of("colorPrimaryName","unknown","sixDimTags",Map.of("A",List.of("FS-一字型")));
            models.stubFor(post(urlEqualTo("/chat/completions")).willReturn(okJson(json.writeValueAsString(Map.of(
                "choices",List.of(Map.of("message",Map.of("role","assistant","content",json.writeValueAsString(labels)))))))));
            org.springframework.test.util.ReflectionTestUtils.setField(calls,"batchBudget",new java.math.BigDecimal("0.01"));
            var suggestion=media.suggest(image.id(),"FS","ARMCHAIR");
            assertFalse(suggestion.hasNonNull("colorPrimaryName"));
            assertFalse(suggestion.path("sixDimSuggestions").has("A"));
            assertEquals("unknown",suggestion.path("sixDimCertainty").path("A").asText());
            assertEquals(json.writeValueAsString(suggestion),json.writeValueAsString(media.suggest(image.id(),"FS","ARMCHAIR")));
            assertEquals(1,db.queryForObject("SELECT count(*) FROM ai_call_log WHERE batch_id=? AND status='success'",Integer.class,id));
            // 同一批次中另一个裁图即便没有命中缓存也不能突破累计额度。
            var other=api.crop(id,2,new Crop(1,page.id(),new ProductBoundingBox(.1,.1,.5,.6),1)).getData();
            assertThrows(BusinessException.class,()->media.suggest(other.id(),"FS","ARMCHAIR"));
            assertEquals(2,db.queryForObject("SELECT count(*) FROM ai_call_log WHERE batch_id=? AND status='blocked'",Integer.class,id));
            models.verify(1,postRequestedFor(urlEqualTo("/chat/completions")));
        } finally {
            org.springframework.test.util.ReflectionTestUtils.setField(calls,"chat",price);
            org.springframework.test.util.ReflectionTestUtils.setField(calls,"batchBudget",before);
            models.resetAll();
        }
    }

    @Test void detectionUsesWireMockAndDropsInvalidBoxes() throws Exception {
        var id=start().task();
        var image=api.parse(id,1,1,0,false).getData().preview();
        var result=Map.of("subjects",List.of(Map.of("bbox",Map.of("x",0,"y",0,"w",.4,"h",.8),"label","椅"),
            Map.of("bbox",Map.of("x",.5,"y",0,"w",.5,"h",.5)),Map.of("bbox",Map.of("x",.6,"y",0,"w",.9,"h",.2))));
        models.resetAll();
        models.stubFor(post(urlEqualTo("/chat/completions")).willReturn(okJson(json.writeValueAsString(Map.of(
            "choices",List.of(Map.of("message",Map.of("role","assistant","content",json.writeValueAsString(result)))))))));
        assertEquals(2,api.detect(id,image.id()).getData().subjects().size());
        assertEquals(2,api.detect(id,image.id()).getData().subjects().size());
        models.verify(1,postRequestedFor(urlEqualTo("/chat/completions")));
        api.discard(id,2);
        assertThrows(BusinessException.class,()->api.get(id));
        assertEquals(0,db.queryForObject("SELECT count(*) FROM entry_pdf_asset WHERE task_id=?",Integer.class,id));
    }

    @Test void rollbackOneGroupRetryWithoutReplayingSuccess() throws Exception {
        var task=start();
        String id=task.task();
        var page=api.parse(id,1,1,0,false).getData();
        var image=api.crop(id,2,new Crop(1,page.preview().id(),new ProductBoundingBox(.3,.2,.5,.5),1)).getData();
        var saved=api.save(id,new Save(2,List.of(item(1,image.id()),item(2,image.id())),null)).getData();
        var first=saved.drafts().getFirst().id();
        var last=saved.drafts().getLast().id();
        var plan=api.preview(id,new Selection(3,List.of(first,last))).getData();
        var result=api.confirm(id,new SingleEntry.Confirm(plan.token(),UUID.randomUUID())).getData();
        assertEquals("done",result.drafts().getFirst().state());
        assertEquals("failed",result.drafts().getLast().state());
        var repaired=api.save(id,new Save(result.revision(),List.of(item(2,null)),null)).getData();
        var retry=api.preview(id,new Selection(repaired.revision(),List.of(last))).getData();
        var completed=api.confirm(id,new SingleEntry.Confirm(retry.token(),UUID.randomUUID())).getData();
        assertEquals(1,completed.drafts().getFirst().attempts());
        assertEquals(2,completed.drafts().getLast().attempts());
        assertEquals("done",completed.drafts().getLast().state());
    }

    @Test void failedPageAndCrossSourceAreIsolated() throws Exception {
        var id=start().task();
        var page=api.parse(id,1,1,0,false).getData();
        var other=start().task();
        api.parse(other,1,1,0,false);
        assertThrows(BusinessException.class,()->api.crop(other,2,new Crop(1,page.preview().id(),new ProductBoundingBox(0,0,1,1),1)));
        var crop=api.crop(id,2,new Crop(1,page.preview().id(),new ProductBoundingBox(0,0,1,1),1)).getData();
        assertThrows(BusinessException.class,()->api.save(other,new Save(2,List.of(item(1,crop.id())),null)));
        var original=db.queryForObject("SELECT payload FROM entry_pdf_asset WHERE task_id=? AND kind='pdf'",byte[].class,id);
        db.update("UPDATE entry_pdf_asset SET payload=? WHERE task_id=? AND kind='pdf'",new byte[]{1,2},id);
        assertNotNull(api.parse(id,2,2,0,false).getData().failure());
        db.update("UPDATE entry_pdf_asset SET payload=? WHERE task_id=? AND kind='pdf'",original,id);
        assertNull(api.parse(id,2,3,0,true).getData().failure());
        assertEquals(page.preview().id(),api.get(id).getData().book().pages().getFirst().preview().id());
    }

    @Autowired ExcelAiImportService excel;

    @Test void pairedOriginalsStayReadOnly() throws Exception {
        if (System.getProperty("entry.pair.xls")==null) return;
        Path xls=Path.of(System.getProperty("entry.pair.xls")), pdf=Path.of(System.getProperty("entry.pair.pdf"));
        var before=counts();
        String bookHash=ContentHashes.sha256Hex(Files.readAllBytes(pdf));
        String sheetHash=ContentHashes.sha256Hex(Files.readAllBytes(xls));
        var upload=entries.upload(new MockMultipartFile("file","pair.xls","application/vnd.ms-excel",Files.readAllBytes(xls)),0);
        var h=upload.getHeaders();
        var mapping=Map.of(h.get(1),"productName",h.get(2),"dimensions",h.get(4),"materialTags");
        var data=excel.getPreviewData(upload.getBatchId(),mapping);
        var lines=new HashMap<Integer,Map<String,String>>();
        data.getRows().forEach(row->lines.put(row.getRowIndex(),row.getRawValues()));
        var sample=List.of(18,36,38,44,45,53,57,58,63,64,73,74,77,78,79,80,81,82,83,87);
        assertTrue(lines.keySet().containsAll(sample));
        var t=api.upload(new MockMultipartFile("file","pair.pdf","application/pdf",Files.readAllBytes(pdf))).getData();
        var pages=new HashMap<Integer,Page>();
        long rev=t.revision();
        for (int n:List.of(5,7,9,10,13,14,18,19,54,56,67,68,69,71,73,78,79,81,83,84)) {
            var p=api.parse(t.task(),n,rev++,0,false).getData();
            assertNull(p.failure(),"P"+n);
            pages.put(n,p);
        }
        var dining=entries.switchWorkbookSection(upload.getBatchId(),1,0);
        var diningRows=excel.getPreviewData(dining.getBatchId(),Map.of(dining.getHeaders().get(1),"productName",
            dining.getHeaders().get(2),"dimensions")).getRows();
        var stool=diningRows.stream().filter(row->row.getRowIndex()==13).findFirst().orElseThrow();
        assertTrue(stool.getRawValues().get(dining.getHeaders().get(1)).contains("圆+方"));
        var stools=pages.get(18).hints();
        assertEquals(List.of("300*430","320*320*430"),stools.stream().map(Hint::size).toList());
        assertEquals(stools.getLast().name(),pages.get(19).hints().getFirst().name());
        var labels=pages.get(67).hints();
        assertEquals(3,labels.size());
        for(int i=0;i<3;i++) {
            assertEquals(lines.get(77+i).get(h.get(1)).strip(),labels.get(i).name());
            assertNull(labels.get(i).image());
        }
        var stoolPage=pages.get(18).preview().id();
        var round=api.crop(t.task(),rev,new Crop(18,stoolPage,new ProductBoundingBox(.68,.14,.27,.53),1)).getData();
        var square=api.crop(t.task(),rev,new Crop(18,stoolPage,new ProductBoundingBox(.835,.75,.135,.19),1)).getData();
        assertNotEquals(round.hash(),square.hash());
        assertEquals(round.id(),api.crop(t.task(),rev,new Crop(18,stoolPage,new ProductBoundingBox(.68,.14,.27,.53),1)).getData().id());
        var hint=pages.get(9).hints().getFirst();
        assertEquals(lines.get(44).get(h.get(1)).strip(),hint.name());
        assertTrue(lines.get(44).get(h.get(2)).contains("2400"));
        assertTrue(hint.size().contains("2380"));
        assertEquals(lines.get(18).get(h.get(2)).strip(),pages.get(54).hints().getFirst().size());
        assertEquals(pages.get(78).hints().getFirst().size(),pages.get(79).hints().getFirst().size());
        assertNotEquals(lines.get(77).get(h.get(1)),lines.get(78).get(h.get(1)));
        assertNotEquals(lines.get(78).get(h.get(1)),lines.get(79).get(h.get(1)));
        assertEquals(before,counts());
        assertEquals(bookHash,ContentHashes.sha256Hex(Files.readAllBytes(pdf)));
        assertEquals(sheetHash,ContentHashes.sha256Hex(Files.readAllBytes(xls)));
        System.out.printf("JOINT_SAMPLE rows=%d pages=%d%n",sample.size()+1,pages.size());
        api.discard(t.task(),rev);
    }

    @Test void readOnlySample() throws Exception {
        String file=System.getProperty("entry.pdf");
        if (file==null) return;
        Path path=Path.of(file);
        byte[] bytes=Files.readAllBytes(path);
        var before=counts();
        var task=api.upload(new MockMultipartFile("file",path.getFileName().toString(),"application/pdf",bytes)).getData();
        int images=0,hints=0,pages=task.book().count();
        for (int i=1;i<=pages;i++) {
            var p=api.parse(task.task(),i,i,0,false).getData();
            assertNull(p.failure(),"P"+i);
            images+=p.images().size();
            hints+=p.hints().size();
        }
        System.out.printf("PDF_SAMPLE pages=%d images=%d hints=%d%n",pages,images,hints);
        assertEquals(before,counts());
        assertEquals(ContentHashes.sha256Hex(bytes),ContentHashes.sha256Hex(Files.readAllBytes(path)));
        api.discard(task.task(),pages+1);
    }
}
