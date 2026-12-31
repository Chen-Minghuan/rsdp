package com.rsdp.service.entry;

import com.rsdp.service.ai.AiCallLedger;
import com.rsdp.service.ai.AiCallScope;
import com.rsdp.service.ai.VisionService;
import com.rsdp.service.product.CatalogPriceChecks;
import com.rsdp.service.product.ProductQueryService;
import com.rsdp.service.product.RspuMergeService;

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
import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfSystemProperty(named="entry.isolated", matches="true")
@SpringBootTest(properties={
    "rsdp.ai.category.extended.enabled=true",
    "rsdp.ai.auto-adopt-scopes=approved-model/DT,approved-model/FC","spring.data.redis.enabled=false","spring.profiles.active=entry-test","spring.datasource.url=jdbc:postgresql://127.0.0.1:55489/entry_test",
    "spring.datasource.username=rsdp","spring.datasource.password=rsdp","spring.flyway.enabled=false",
    "rsdp.order.invite-secret=isolated-entry-test-only-never-for-production","rsdp.ai.model=approved-model","rsdp.ai.embedding-model=disabled","rsdp.ai.embedding-base-url=http://127.0.0.1:1","rsdp.ai.base-url=http://127.0.0.1:1","spring.ai.dashscope.api-key=test",
    "storage.type=local","storage.local-path=target/isolated-entry",
    "mybatis-plus.type-handlers-package=com.rsdp.config.typehandler"})
class EntryExcelIT extends CatalogPriceChecks {
    private static final com.github.tomakehurst.wiremock.WireMockServer models =
        new com.github.tomakehurst.wiremock.WireMockServer(0);

    @org.springframework.test.context.DynamicPropertySource
    static void modelEndpoints(org.springframework.test.context.DynamicPropertyRegistry registry) {
        models.start();
        registry.add("rsdp.ai.base-url",models::baseUrl);
        registry.add("rsdp.ai.embedding-base-url",()->models.baseUrl()+"/embed");
        registry.add("rsdp.ai.mock.enabled",()->false);
        registry.add("rsdp.ai.api-key",()->"local-wiremock");
    }

    @org.junit.jupiter.api.AfterAll
    static void closeModels() { models.stop(); }

    @Autowired com.rsdp.mapper.ImageAssetsMapper imageAssets;
    @Autowired ProductEntryService service;
    @Autowired ProductAiService productAi;
    @Autowired VisionService vision;
    @Autowired AiCallLedger callsLedger;

    @Test void smartCabinetUsesRankedAlternativesAndKeepsEvidenceOnOldBatchCompletion() throws Exception {
        login();
        try {
            models.resetAll();
            var json=new com.fasterxml.jackson.databind.ObjectMapper();
            var labels=Map.of("categoryCode","FC","productType","DRESSER","confidence","mid",
                "sceneTags",List.of("卧室"),"fabricTags",List.of("棉麻"),"colorPrimaryName","原木色",
                "sixDimTags",Map.of("A","斗柜","B","抽屉为主","C",List.of("挖孔拉手","抽屉侧装滑轨"),
                    "D",List.of(),"E","实木","F","其他"),
                "sixDimCertainty",Map.of("A","clear","B","clear","C","clear","D","unknown","E","inferred","F","unknown"),
                "sixDimAlternatives",Map.of("C",List.of("无拉手"),"D",List.of("落地式","箱式落地")));
            var response=json.writeValueAsString(Map.of("choices",List.of(Map.of("message",
                Map.of("role","assistant","content",json.writeValueAsString(labels))))));
            models.stubFor(post(urlEqualTo("/chat/completions")).willReturn(okJson(response)));
            var mapping=uploadPicture("FC","旋转斗柜",63636);
            var id=mapping.getBatchId();
            var saved=service.save(new EntryTaskRequest(0,mapping,Map.of(),null,true,false,null,"smart"));
            var draft=saved.drafts().getFirst().id();
            var preview=service.preview(id,new EntryTaskRequest.Selection(saved.revision(),List.of(draft)));
            service.confirm(id,new EntryTaskRequest.Confirm(preview.token(),UUID.randomUUID()));
            var row=awaitMedia(id);
            assertEquals(true,row.get("saved"),row.toString());
            assertEquals(ProductAiReview.AXES,row.get("automaticDimensions"));
            var task=(String)row.get("suggestionTaskId");
            var target=(String)row.get("rspuId");
            var read=json.valueToTree(productAi.preview(List.of(target)).getFirst());
            assertEquals(json.valueToTree(List.of("FC-挖孔拉手","FC-抽屉侧装滑轨")),read.at("/tags/C"));
            assertEquals("FC-落地式",read.at("/tags/D/0").asText());
            assertEquals("FC-无拉手",read.at("/alternatives/C/0").asText());
            assertEquals("FC-箱式落地",read.at("/alternatives/D/0").asText());
            assertEquals("FC-其他",read.at("/tags/F/0").asText());
            assertFalse(read.has("autoPatch"));
            assertEquals("automatic",read.at("/fieldSaves/scene/mode").asText());
            assertEquals("BEDROOM",read.at("/fieldSaves/scene/value/0").asText());
            assertEquals("LI",read.at("/fieldSaves/fabric/value/0").asText());
            assertEquals("原木色",read.at("/fieldSaves/color/value").asText());
            assertEquals(false,row.get("canComplete"));
            verifySceneCompletion(id,draft,task,target);

            // 模拟旧版已写部分的智能批次。主图结果只有备选维度名称，具体候选仍在识别记录里。
            db.update("""
                UPDATE async_task SET result_data=(result_data-'alternatives') || '{"sixDimCertainty":{"F":"unknown"}}'::jsonb,
                  completed_at=now()-interval '1 day' WHERE task_id=?
                """,task);
            db.update("UPDATE rspu_master SET six_dim_tags=six_dim_tags-'C'-'D'-'F' WHERE rspu_id=?",target);
            products.updateSixDimTag(target,"B",List.of("FC-平板门"));
            assertEquals("FC-无拉手",json.valueToTree(productAi.preview(List.of(target)).getFirst()).at("/alternatives/C/0").asText());
            var command=List.of(new ProductEntryService.Adoption(draft,task,true));
            assertEquals(1,service.adoptAnalysis(id,command).processed());
            assertEquals(0,service.adoptAnalysis(id,command).processed());
            assertEquals(true,service.analysis(id).getFirst().get("saved"));
            assertEquals("FC-平板门",db.queryForObject("SELECT six_dim_tags#>>'{B,0}' FROM rspu_master WHERE rspu_id=?",String.class,target));
            models.verify(2,postRequestedFor(urlEqualTo("/chat/completions")));
        } finally { SecurityContextHolder.clearContext(); }
    }

    private void verifySceneCompletion(String id,UUID draft,String task,String target) {
        var command=List.of(new ProductEntryService.Adoption(draft,task,true));
        db.update("""
            UPDATE rspu_master SET scene_tags='[]',fabric_tags='[]',color_primary_name='白色',
              manual_override_fields=coalesce(manual_override_fields,'{}') || '{"/fabricTags":{"active":true}}'::jsonb
            WHERE rspu_id=?
            """,target);
        db.update("""
            UPDATE async_task SET result_data=(result_data-'fieldSaves') ||
                '{"scene":["OLD_CODE","BEDROOM","BEDROOM"],"sixDimWarning":"历史提示"}'::jsonb
            WHERE task_id=?
            """,task);
        // 仍有关联行时不可覆盖。删除关联后六维已满也能仅补场景。
        assertEquals(0,service.adoptAnalysis(id,command).processed());
        assertEquals(1,db.update("DELETE FROM rspu_scene WHERE rspu_id=?",target));
        var row=service.analysis(id).getFirst();
        assertEquals(true,row.get("saved"));
        assertEquals(true,row.get("canComplete"));
        assertEquals(1,service.adoptAnalysis(id,command).processed());
        assertEquals(0,service.adoptAnalysis(id,command).processed());
        assertEquals("BEDROOM",db.queryForObject("SELECT scene_code FROM rspu_scene WHERE rspu_id=?",String.class,target));
        assertEquals(true,db.queryForObject("""
            SELECT scene_tags='["BEDROOM"]' AND color_primary_name='白色' AND fabric_tags='[]'
              AND result_data#>>'{fieldSaves,scene,mode}'='automatic' AND result_data->>'sixDimWarning'='历史提示'
            FROM rspu_master CROSS JOIN async_task WHERE rspu_id=? AND task_id=?
            """,Boolean.class,target,task));
    }

    @Test
    void meterCountsEachHttpAttemptAndBlocksBeforeDispatch() {
        login();
        models.resetAll();
        var key="METER-"+UUID.randomUUID();
        var before=org.springframework.test.util.ReflectionTestUtils.getField(callsLedger,"budget");
        var unit=org.springframework.test.util.ReflectionTestUtils.getField(callsLedger,"chat");
        try (var origin=AiCallScope.source(key,null,null,"test",null)) {
            org.springframework.test.util.ReflectionTestUtils.setField(callsLedger,"chat",new java.math.BigDecimal("0.02"));
            org.springframework.test.util.ReflectionTestUtils.setField(callsLedger,"budget",callsLedger.spent().add(new java.math.BigDecimal("0.04")));
            models.stubFor(post(urlEqualTo("/chat/completions")).inScenario(key)
                .whenScenarioStateIs("Started").willReturn(aResponse().withStatus(429).withBody("secret-body"))
                .willSetStateTo("retry"));
            models.stubFor(post(urlEqualTo("/chat/completions")).inScenario(key).whenScenarioStateIs("retry")
                .willReturn(okJson("""
                    {"choices":[{"message":{"content":"ok"}}],"usage":{"prompt_tokens":15,"completion_tokens":4,"total_tokens":19,"cost_cny":0.021}}
                    """)));
            assertEquals("ok",vision.chatText("local","secret-input"));
            assertThrows(com.rsdp.exception.BusinessException.class,()->vision.chatText("local","second"));
            models.verify(2,postRequestedFor(urlEqualTo("/chat/completions")));
            var rows=db.queryForList("SELECT * FROM ai_call_log WHERE task_id=? ORDER BY call_id",key);
            assertEquals(List.of("failed","success","blocked"),rows.stream().map(it->it.get("status")).toList());
            assertEquals(1,rows.get(1).get("attempt"));
            assertEquals(15L,rows.get(1).get("input_tokens"));
            assertEquals(19L,rows.get(1).get("total_tokens"));
            assertEquals("0.02100000",rows.get(1).get("actual_cny").toString());
            assertFalse(rows.toString().contains("secret"));
            assertFalse(rows.toString().contains("local-wiremock"));
        } finally {
            org.springframework.test.util.ReflectionTestUtils.setField(callsLedger,"chat",unit);
            org.springframework.test.util.ReflectionTestUtils.setField(callsLedger,"budget",before);
            SecurityContextHolder.clearContext();
        }
    }
    @Autowired JdbcTemplate db;

    @Test
    void oneBatchBudgetSlotCannotBeSpentTwice() throws Exception {
        models.resetAll();
        var batch="CAP-"+UUID.randomUUID();
        var limit=org.springframework.test.util.ReflectionTestUtils.getField(callsLedger,"batchBudget");
        var unit=org.springframework.test.util.ReflectionTestUtils.getField(callsLedger,"chat");
        var price=new java.math.BigDecimal("0.01");
        try (var pool=java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            org.springframework.test.util.ReflectionTestUtils.setField(callsLedger,"chat",price);
            org.springframework.test.util.ReflectionTestUtils.setField(callsLedger,"batchBudget",price);
            models.stubFor(post(urlEqualTo("/chat/completions")).willReturn(okJson("""
                {"choices":[{"message":{"content":"ok"}}]}
                """).withFixedDelay(150)));
            var start=new java.util.concurrent.CyclicBarrier(2);
            java.util.concurrent.Callable<Boolean> call=()->{
                try (var origin=AiCallScope.source(batch,null,batch,"pdf_entry",null)) {
                    start.await(5,java.util.concurrent.TimeUnit.SECONDS);
                    return "ok".equals(vision.chatText("local","sample"));
                } catch (com.rsdp.exception.BusinessException blocked) {
                    return false;
                }
            };
            var one=pool.submit(call);
            var two=pool.submit(call);
            assertNotEquals(one.get(),two.get());
            models.verify(1,postRequestedFor(urlEqualTo("/chat/completions")));
            assertEquals(1,db.queryForObject("SELECT count(*) FROM ai_call_log WHERE batch_id=? AND status='blocked'",Integer.class,batch));
        } finally {
            org.springframework.test.util.ReflectionTestUtils.setField(callsLedger,"batchBudget",limit);
            org.springframework.test.util.ReflectionTestUtils.setField(callsLedger,"chat",unit);
        }
    }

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
    @Autowired com.rsdp.mapper.RspuMapper productMapper;
    @Autowired EntryComposition composition;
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
    void deleteOnlyOwnedInactiveRecordAndKeepCommittedProducts() throws Exception {
        login();
        try (var book = new XSSFWorkbook()) {
            String prefix="DEL"+System.nanoTime();
            var sheet=book.createSheet("沙发");
            var head=sheet.createRow(0);
            int index=0;
            for (String name:List.of("型号","名称","尺寸","出厂价")) head.createCell(index++).setCellValue(name);
            for (int i=1;i<=2;i++) {
                var row=sheet.createRow(i);
                row.createCell(0).setCellValue(prefix+"-"+i);
                row.createCell(1).setCellValue("测试沙发"+i);
                row.createCell(2).setCellValue("1800*800*900mm");
                row.createCell(3).setCellValue(300+i);
            }
            var out=new ByteArrayOutputStream();
            book.write(out);
            var file=new MockMultipartFile("file","删除测试.xlsx","application/octet-stream",out.toByteArray());
            var upload=service.upload(file,0);
            String id=upload.getBatchId();
            var r=new ExcelAiMappingRequest();
            r.setBatchId(id);
            r.setDefaultFactoryCode("T001");
            r.setDefaultMaterialCode("MT");
            r.setExpectedRevision(upload.getPreviewRevision());
            r.setMapping(Map.of("型号","externalCode","名称","productName","尺寸","dimensions"));
            r.setDefaultProductLevel("A");
            r.setCategoryMode(CategoryMode.SINGLE);
            r.setCategoryHint("FS");
            r.setSelectedPriceColumns(List.of("出厂价"));
            var task=service.save(new EntryTaskRequest(0,r,Map.of()));
            assertEquals(2,task.drafts().size());
            var selected=List.of(task.drafts().getFirst().id());
            var summary=service.preview(id,new EntryTaskRequest.Selection(task.revision(),selected));
            var denied=com.rsdp.exception.BusinessException.class;
            var auth=List.of(new SimpleGrantedAuthority("ROLE_ADMIN"),new SimpleGrantedAuthority("product:import"));
            var other=new SecurityUser("other","other","disabled",auth);
            SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(other,null,auth));
            assertThrows(denied,()->service.delete(id,task.revision()));
            login();
            assertThrows(denied,()->service.delete(id,0));
            db.update("UPDATE product_entry_confirmation SET status='running' WHERE token=?",summary.token());
            assertEquals(true,service.list().stream().filter(x->id.equals(x.get("id"))).findFirst().orElseThrow().get("active"));
            assertThrows(denied,()->service.delete(id,task.revision()));
            db.update("UPDATE product_entry_confirmation SET status='preview' WHERE token=?",summary.token());
            var partial=service.confirm(id,new EntryTaskRequest.Confirm(summary.token(),UUID.randomUUID()));
            var target=partial.drafts().getFirst().target();
            assertNotNull(target,partial.drafts().getFirst().note());
            assertThrows(denied,()->service.delete(id,task.revision()));
            var pending=service.preview(id,new EntryTaskRequest.Selection(partial.revision(),List.of(partial.drafts().getLast().id())));
            service.delete(id,partial.revision());
            assertTrue(service.list().stream().noneMatch(row->id.equals(row.get("id"))));
            assertThrows(denied,()->service.get(id));
            assertThrows(denied,()->excel.getAccessibleBatch(id));
            assertThrows(denied,()->service.save(new EntryTaskRequest(partial.revision(),r,Map.of())));
            assertThrows(denied,()->service.confirm(id,new EntryTaskRequest.Confirm(pending.token(),UUID.randomUUID())));
            assertEquals(1,db.queryForObject("SELECT count(*) FROM rsku_supply WHERE rspu_id=?",Integer.class,target));
            assertEquals(1,db.queryForObject("SELECT count(*) FROM product_entry_outcome WHERE target_id=?",Integer.class,target));
            assertNotEquals(id,service.upload(file,0).getBatchId());
        } finally {
            SecurityContextHolder.clearContext();
        }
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
    void missingModelLifecycleAndDuplicateVisibility() throws Exception {
        login();
        try {
            EntryP1Checks.verify(this);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    void reviewRepeatedModelsAfterImportingUnrelatedProducts() throws Exception {
        login();
        try {
            EntryReviewChecks.repeatedModels(this);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    void sharedCoverAndRoundedPriceRequireIndependentConfirmation() throws Exception {
        login();
        try {
            EntryReviewChecks.verify(this);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    void mergedPhotoKeepsEachModelAndItsImageDecisionIndependent() throws Exception {
        login();
        try {
            EntryMergedPhotoChecks.verify(this);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    void mergedSerialAndNameKeepModelVariantsAndQuotes() throws Exception {
        login();
        try {
            EntryModelVariantChecks.verify(this);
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
            assertEquals("1800x800x900mm",db.queryForObject(dims,String.class,withCm));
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

    void assertAmount(String rspu, String expected) {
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
        // 等待这次合并对应的审计记录可见，不能在提交后立即拆箱可能为空的 max(id)。
        long audit = org.awaitility.Awaitility.await().atMost(java.time.Duration.ofSeconds(5)).until(
            () -> db.queryForObject("""
                SELECT max(id) FROM audit_log WHERE record_id=? AND new_value->>'action'='merge'
                  AND new_value->>'sourceRspuId'=?
                """,Long.class,target,source),java.util.Objects::nonNull);
        merges.rollbackMerge(audit);
        assertEquals(new HashSet<>(before),new HashSet<>(bindings.bindings(source)));
        assertTrue(bindings.bindings(target).isEmpty());
    }

    @Test
    void supplementIsExplicitVersionedAndDoesNotReplaceTheCover() throws Exception {
        imageEntry(false,false);
    }

    @Test
    void confirmedCoverGeneratesReviewAndRetriesOnlyMissingVector() throws Exception {
        imageEntry(true,false);
    }

    private Map<String,Object> awaitMedia(String batch) throws Exception {
        for(int i=0;i<200;i++) {
            var jobs=service.analysis(batch);
            if (!jobs.isEmpty() && !Boolean.TRUE.equals(jobs.getFirst().get("autoPending"))
                    && !List.of("pending","processing").contains(jobs.getFirst().get("status")))
                return jobs.getFirst();
            Thread.sleep(100);
        }
        return fail("图片任务未结束 "+service.analysis(batch));
    }

    @Test
    void adoptionKeepsExistingStyleAndFillsMissingTags() throws Exception {
        imageEntry(true,true);
    }

    @Test void smartAdoptionChecksConfidenceOwnerAndManualFields() throws Exception {
        imageEntry(true,false,true);
    }

    private void imageEntry(boolean process,boolean existingStyle) throws Exception {
        imageEntry(process,existingStyle,false);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans={false,true})
    void catalogFirstRecognitionRestoresDraftAdoptionMode(boolean smart) throws Exception {
        imageEntry(true,false,smart,true);
    }

    private void imageEntry(boolean process,boolean existingStyle,boolean smart) throws Exception {
        imageEntry(process,existingStyle,smart,false);
    }

    private ExcelAiMappingRequest uploadPicture(String category,String name,int pixel) throws Exception {
        try(var book=new XSSFWorkbook()) {
            var sheet=book.createSheet("单品");
            var head=sheet.createRow(0);
            int col=0;
            for(String h:List.of("型号","名称","尺寸","出厂价","图片")) head.createCell(col++).setCellValue(h);
            var row=sheet.createRow(1);
            row.createCell(0).setCellValue("PIC-"+System.nanoTime());
            row.createCell(1).setCellValue(name);
            row.createCell(2).setCellValue("800*700*900mm");
            row.createCell(3).setCellValue(120);
            var sample=new java.awt.image.BufferedImage(320,320,java.awt.image.BufferedImage.TYPE_INT_RGB);
            // 每组业务场景独立触发模拟的首次向量失败，避免复用上一场景成功写入的同图向量。
            sample.setRGB(0, 0, pixel);
            var bytes=new ByteArrayOutputStream();
            javax.imageio.ImageIO.write(sample,"png",bytes);
            var anchor=book.getCreationHelper().createClientAnchor();
            anchor.setCol1(4);
            anchor.setCol2(5);
            anchor.setRow1(1);
            anchor.setRow2(1);
            anchor.setDy2(140000);
            sheet.createDrawingPatriarch().createPicture(anchor,book.addPicture(bytes.toByteArray(),XSSFWorkbook.PICTURE_TYPE_PNG));
            var out=new ByteArrayOutputStream();
            book.write(out);
            var upload=service.upload(new MockMultipartFile("file","单品.xlsx","application/octet-stream",out.toByteArray()),0);
            String id=upload.getBatchId();
            var r=new ExcelAiMappingRequest();
            r.setBatchId(id);
            r.setDefaultFactoryCode("T001");
            r.setExpectedRevision(upload.getPreviewRevision());
            r.setMapping(Map.of("型号","externalCode","名称","productName","尺寸","dimensions"));
            r.setDefaultProductLevel("A");
            r.setCategoryMode(CategoryMode.SINGLE);
            r.setCategoryHint(category);
            r.setSelectedPriceColumns(List.of("出厂价"));
            return r;
        }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings={"smart","manual"})
    void confirmedImageUsesSelectedModeWithoutWaitingForVectorRetry(String mode) throws Exception {
        login();
        try {
            models.resetAll();
            models.stubFor(post(urlEqualTo("/embed")).willReturn(aResponse().withStatus(400)));
            var json=new com.fasterxml.jackson.databind.ObjectMapper();
            var labels=Map.of("categoryCode","DT","productType","ROUND_DINING_TABLE","confidence","high",
                "sixDimTags",Map.of("A","DT-圆桌","B","DT-厚台面","C","DT-圆角边","D","DT-粗柱腿","F",List.of()),
                "materialTags",List.of("实木"),
                "sixDimCertainty",Map.of("A","clear","B","inferred","C","clear","D","unknown"),
                "sixDimAlternatives",Map.of("C",List.of("DT-直角边","DT-直边"),"F",List.of("DT-固定式")));
            String response=json.writeValueAsString(Map.of("choices",List.of(Map.of("message",
                Map.of("role","assistant","content",json.writeValueAsString(labels))))));
            models.stubFor(post(urlEqualTo("/chat/completions")).willReturn(okJson(response)));
            var mapping=uploadPicture("DT","圆餐桌",mode.hashCode());
            var id=mapping.getBatchId();
            var saved=service.save(new EntryTaskRequest(0,mapping,Map.of(),null,true,true,null,mode));
            var preview=service.preview(id,new EntryTaskRequest.Selection(saved.revision(),List.of(saved.drafts().getFirst().id())));
            service.confirm(id,new EntryTaskRequest.Confirm(preview.token(),UUID.randomUUID()));
            var row=awaitMedia(id);
            assertEquals("partial_success",row.get("status"),row.toString());
            assertEquals(true,row.get("visionReady"));
            assertEquals("ROUND_DINING_TABLE",row.get("typeCode"));
            var automatic="smart".equals(mode);
            assertEquals(automatic?ProductAiReview.AXES:List.of(),row.get("automaticDimensions"),row.toString());
            assertEquals(automatic?0:6,((List<?>)row.get("pendingDimensions")).size());
            assertEquals(automatic,row.get("saved"));
            assertEquals(!automatic,((List<?>)row.get("missingFields")).containsAll(List.of("B","C")));
            assertFalse(((List<?>)row.get("missingFields")).contains("D"));
            if (automatic) {
                String target=(String)row.get("rspuId");
                assertEquals(List.of("C"),json.convertValue(row.get("ambiguousDimensions"),List.class));
                assertEquals("DT-直边",json.valueToTree(row.get("alternatives")).at("/C/0").asText());
                assertEquals("DT-圆角边",json.valueToTree(row.get("tags")).at("/C/0").asText());
                assertEquals("material:WO",json.valueToTree(row.get("tags")).at("/E/0").asText());
                assertEquals("DT-固定式",json.valueToTree(row.get("tags")).at("/F/0").asText());
                models.verify(1,postRequestedFor(urlEqualTo("/chat/completions")).withRequestBody(containing("每维至少选择一个")));
                db.update("UPDATE rspu_master SET six_dim_tags=jsonb_build_object('A',jsonb_build_array('DT-方桌')) WHERE rspu_id=?",target);
                assertEquals(List.of(),service.analysis(id).getFirst().get("automaticDimensions"));
                products.updateSixDimTag(target,"A",List.of());
                var cleared=service.analysis(id).getFirst();
                assertEquals(List.of(),cleared.get("automaticDimensions"));
                assertEquals(List.of("B","C","D","E","F"),cleared.get("pendingDimensions"));
                assertFalse(((List<?>)cleared.get("missingFields")).contains("A"));
                assertTrue(((List<?>)cleared.get("missingFields")).contains("B"));
                assertFalse(Boolean.TRUE.equals(cleared.get("canAdopt")));
                var draft=saved.drafts().getFirst().id();
                assertEquals(0,service.adoptAnalysis(id,List.of(new ProductEntryService.Adoption(draft,"stale",true))).processed());
                var complete=List.of(new ProductEntryService.Adoption(draft,(String)row.get("suggestionTaskId"),true));
                assertEquals(1,service.adoptAnalysis(id,complete).processed());
                assertEquals(0,service.adoptAnalysis(id,complete).processed());
                var completed=service.analysis(id).getFirst();
                assertEquals(List.of("B","C","D","E","F"),completed.get("automaticDimensions"));
                assertEquals(false,completed.get("saved"));
                db.update("UPDATE rspu_master SET six_dim_tags='{}'::jsonb WHERE rspu_id=?",target);
                var clearType=new ProductUpdateRequest();
                clearType.setProductTypeCode("");
                products.updateProduct(target,clearType);
                var untyped=service.analysis(id).getFirst();
                assertEquals("二级类型已人工清空，请核对剩余维度",untyped.get("reviewReason"));
                assertTrue(Collections.disjoint((List<?>)untyped.get("missingFields"),List.of("type","B","C")));
            }
            models.verify(2,postRequestedFor(urlEqualTo("/chat/completions")));
        } finally { SecurityContextHolder.clearContext(); }
    }

    private void imageEntry(boolean process,boolean existingStyle,boolean smart,boolean deferred) throws Exception {
        login();
        try {
            int pixel=(existingStyle ? 0xff0000 : 0) | (smart ? 0xff00 : 0) | (deferred ? 0xff : 0x77);
            var r=uploadPicture("FS","扶手椅",pixel);
            String id=r.getBatchId();
            String hash=excel.getPreviewRowImages(id,2).getFirst().getContentHash();
            var spec=new EntryTaskRequest.Specification(null,null,"mm","variant",List.of(),false,"single",List.of(),
                Map.of(hash,new EntryTaskRequest.Picture("scene",List.of(),false)));
            if (process) {
                models.resetAll();
                models.stubFor(post(urlEqualTo("/embed")).willReturn(aResponse().withStatus(400)));
                String labels=new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(Map.of(
                    "categoryCode","FS","style","中古风","sixDimTags",Map.of("A",List.of("FS-一字型"))));
                models.stubFor(post(urlEqualTo("/chat/completions")).willReturn(okJson(
                    new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(Map.of(
                        "choices",List.of(Map.of("message",Map.of("role","assistant","content",labels))))))));
            }
            String mode=smart?"smart":(existingStyle || deferred)?"suggest":"manual";
            var saved=service.save(new EntryTaskRequest(0,r,process?Map.of():Map.of(2,spec),null,!deferred,!deferred,null,mode));
            var draft=saved.drafts().getFirst().id();
            var summary=service.preview(id,new EntryTaskRequest.Selection(saved.revision(),List.of(draft)));
            var confirm=new EntryTaskRequest.Confirm(summary.token(),UUID.randomUUID());
            assertTrue(service.analysis(id).isEmpty());
            if (process) assertTrue(models.getAllServeEvents().isEmpty());
            var result=service.confirm(id,confirm);
            assertEquals("done",result.drafts().getFirst().state(),result.drafts().getFirst().note());
            String target=result.drafts().getFirst().target();
            if (process) {
                service.confirm(id,confirm);
                if (deferred) {
                    assertTrue(service.analysis(id).isEmpty());
                    var rowPreview=productAi.preview(List.of(target)).getFirst();
                    assertNull(rowPreview.get("taskId"));
                    var item=new ProductAiService.Selection(target,null,(String)rowPreview.get("imageId"),(Long)rowPreview.get("revision"));
                    var submitted=productAi.execute(new ProductAiService.Command(ProductAiService.Action.missing,List.of(item),false));
                    assertEquals(1,submitted.processed(),submitted.toString());
                    var first=awaitMedia(id);
                    assertEquals(draft,first.get("draft"));
                    assertEquals(smart?"smart":"manual",first.get("mode"));
                    assertEquals(smart?"entry":null,db.queryForObject("SELECT input_data->>'reviewOwner' FROM async_task WHERE task_id=?",
                        String.class,first.get("taskId")));
                    assertEquals(true,first.get("visionReady"));
                    assertEquals(draft.toString(),db.queryForObject("SELECT input_data->>'entryDraft' FROM async_task WHERE task_id=?",
                        String.class,first.get("taskId")));
                    return;
                }
                var job=awaitMedia(id);
                assertEquals("partial_success",job.get("status"),job.toString());
                assertEquals(true,job.get("visionReady"));
                var image=job.get("imageId").toString();
                assertEquals(image,imageAssets.selectCoverCandidates(List.of(target)).getFirst().getImageId());
                assertEquals(true,imageAssets.selectById(image).getPrimary());
                assertEquals(1,db.queryForObject("SELECT count(*) FROM product_image_binding WHERE image_id=? AND role='variant'",Integer.class,image));
                assertEquals(1,db.queryForObject("SELECT count(*) FROM ai_recognition WHERE rspu_id=?",Integer.class,target));
                assertEquals(0,db.queryForObject("SELECT count(*) FROM rspu_master WHERE rspu_id=? AND coalesce(six_dim_tags,'{}'::jsonb)<>'{}'::jsonb",Integer.class,target));
                int calls=models.findAll(postRequestedFor(urlEqualTo("/chat/completions"))).size();
                assertTrue(calls>0);
                String vector=String.join(",",Collections.nCopies(1024,"0.03125"));
                models.stubFor(post(urlEqualTo("/embed")).willReturn(okJson(
                    "{\"output\":{\"embeddings\":[{\"embedding\":["+vector+"]}]}}")));
                int embeddingCalls=models.findAll(postRequestedFor(urlEqualTo("/embed"))).size();
                if (existingStyle) {
                    // 另一路在重试前已补齐相同版本的向量。
                    db.update("""
                        INSERT INTO product_image_embedding(image_id,profile_id,source_revision,input_hash,embedding)
                        SELECT image_id,?,content_revision,repeat('a',64),?::vector FROM image_assets WHERE image_id=?
                        """,com.rsdp.service.vector.ProductVectorProfile.CURRENT,"["+vector+"]",image);
                }
                service.retryAnalysis(id,draft,job.get("taskId").toString());
                var done=awaitMedia(id);
                assertEquals("done",done.get("status"),done.toString());
                models.verify(embeddingCalls+(existingStyle?0:1),postRequestedFor(urlEqualTo("/embed")));
                assertEquals(smart?"smart":"manual",done.get("mode"));
                assertEquals(true,done.get("vectorReady"));
                assertEquals(true,done.get("visionReady"));
                assertEquals(1,db.queryForObject("SELECT count(*) FROM product_image_embedding WHERE image_id=?",Integer.class,image));
                assertEquals(job.get("taskId"),done.get("suggestionTaskId"));
                assertEquals(0,db.queryForObject("SELECT count(*) FROM async_task WHERE task_id=? AND jsonb_exists_any(result_data,array['sixDimSuggestions','visionReady'])",Integer.class,done.get("taskId")));
                assertEquals("FS-一字型",db.queryForObject("SELECT result_data#>>'{sixDimSuggestions,A,0}' FROM async_task WHERE task_id=?",String.class,done.get("suggestionTaskId")));
                models.verify(calls,postRequestedFor(urlEqualTo("/chat/completions")));
                assertThrows(com.rsdp.exception.BusinessException.class,()->service.retryAnalysis(id,draft,job.get("taskId").toString()));
                assertEquals("unknown",db.queryForObject("SELECT result_data#>>'{sixDimCertainty,A}' FROM async_task WHERE task_id=?",String.class,done.get("suggestionTaskId")));
                assertFalse(((List<?>)done.get("missingFields")).contains("A"));
                var fill=new ProductEntryService.MissingMedia(List.of(draft),true,true);
                assertEquals(0,service.fillMissing(id,fill).processed());
                assertEquals(0,service.fillMissing(id,new ProductEntryService.MissingMedia(List.of(java.util.UUID.randomUUID()),true,true)).processed());
                assertThrows(com.rsdp.exception.BusinessException.class,()->service.fillMissing(id,
                    new ProductEntryService.MissingMedia(List.of(draft,draft),true,true)));
                assertEquals(0,service.adoptAnalysis(id,List.of(new ProductEntryService.Adoption(draft,
                    done.get("taskId").toString()))).processed());
                // 仅补视觉时，即使新任务没有写入向量字段，也显示同版现有向量。
                db.update("UPDATE async_task SET result_data=result_data-'vectorReady' WHERE task_id=?",done.get("taskId"));
                assertEquals(true,service.analysis(id).getFirst().get("vectorReady"));
                db.update("DELETE FROM product_image_embedding WHERE image_id=?",image);
                assertEquals(false,service.analysis(id).getFirst().get("vectorReady"));
                assertEquals(1,service.fillMissing(id,fill).processed());
                var filled=awaitMedia(id);
                assertEquals(smart?"smart":"manual",filled.get("mode"));
                assertEquals(true,filled.get("visionReady"));
                assertEquals(true,filled.get("vectorReady"));
                models.verify(calls,postRequestedFor(urlEqualTo("/chat/completions")));
                assertEquals(job.get("taskId"),filled.get("suggestionTaskId"));
                assertEquals(false,filled.get("historical"));
                db.update("UPDATE rspu_master SET category_code='DT',positioning_label='待识别' WHERE rspu_id=?",target);
                // 给原始视觉任务注入可验证的桌类建议，智能采纳分支模拟刚完成的新视觉任务。
                if (smart) db.update("""
                    UPDATE async_task SET created_at=clock_timestamp(),status='done',
                      input_data=input_data || '{"vectorize":false}'::jsonb WHERE task_id=?
                    """,job.get("taskId"));
                db.update("""
                    UPDATE async_task SET result_data=result_data || '{"categoryCode":"DT","suggestedType":"ROUND_DINING_TABLE",
                        "suggestedStyle":"IL","fieldSuggestions":{"A":["DT-圆桌"],"style":["IL"],"type":["ROUND_DINING_TABLE"]},
                        "sixDimCertainty":{"A":"clear","B":"clear","C":"clear","D":"clear","E":"clear","F":"clear"},
                        "sixDimSuggestions":{"A":["DT-圆桌"],"B":["DT-厚台面"],"C":["DT-圆角边"],"D":["DT-粗柱腿"],
                            "E":["material:ST"],"F":["DT-固定式"]}}'::jsonb WHERE task_id=?
                    """,filled.get("suggestionTaskId"));
                var choice=List.of(new ProductEntryService.Adoption(draft,filled.get("suggestionTaskId").toString()));
                assertEquals(0,service.adoptAnalysis(id,List.of(new ProductEntryService.Adoption(draft,"old"))).processed());
                assertEquals(true,service.analysis(id).getFirst().get("canAdopt"),service.analysis(id).toString());
                db.update("UPDATE async_task SET result_data=jsonb_set(result_data,'{sixDimCertainty,D}',to_jsonb('unknown'::text)) WHERE task_id=?",filled.get("suggestionTaskId"));
                assertEquals(0,service.adoptAnalysis(id,choice).processed());
                db.update("UPDATE async_task SET result_data=jsonb_set(result_data,'{sixDimCertainty,D}',to_jsonb('inferred'::text)) WHERE task_id=?",filled.get("suggestionTaskId"));
                var recommended=service.analysis(id).getFirst();
                assertEquals(true,recommended.get("canAdopt"));
                assertEquals(List.of("D"),recommended.get("inferredDimensions"));
                db.update("UPDATE async_task SET result_data=result_data || jsonb_build_object('sixDimWarning','结构冲突') WHERE task_id=?",filled.get("suggestionTaskId"));
                assertEquals(0,service.adoptAnalysis(id,choice).processed());
                db.update("UPDATE async_task SET result_data=result_data-'sixDimWarning' WHERE task_id=?",filled.get("suggestionTaskId"));
                db.update("UPDATE image_assets SET content_revision=content_revision+1 WHERE image_id=?",image);
                assertEquals(0,service.adoptAnalysis(id,choice).processed());
                assertEquals(false,service.analysis(id).getFirst().get("vectorReady"));
                db.update("UPDATE image_assets SET content_revision=content_revision-1 WHERE image_id=?",image);
                db.update("""
                    UPDATE rspu_master SET manual_override_fields=coalesce(manual_override_fields,'{}'::jsonb)
                      || '{"/sixDimTags":{"active":true}}'::jsonb WHERE rspu_id=?
                    """,target);
                assertEquals(0,service.adoptAnalysis(id,choice).processed());
                assertEquals("已人工修订",service.analysis(id).getFirst().get("reviewReason"));
                db.update("UPDATE rspu_master SET manual_override_fields=manual_override_fields-'/sixDimTags' WHERE rspu_id=?",target);
                if (existingStyle) {
                    db.update("""
                        UPDATE rspu_master SET positioning_label='MC',manual_override_fields=manual_override_fields
                          || '{"/positioningLabel":{"active":true}}'::jsonb WHERE rspu_id=?
                        """,target);
                }
                assertEquals(!existingStyle,service.analysis(id).getFirst().get("fillStyle"));
                var other=java.util.UUID.randomUUID();
                var preview=productAi.preview(List.of(target)).getFirst();
                assertEquals(true,preview.get("canAdopt"));
                assertEquals(List.of(),preview.get("automaticDimensions"));
                var list=new com.rsdp.dto.request.ProductListRequest();
                list.setEntryBatch(id);
                list.setViewMode("full");
                for (String state:List.of("pending","missing","unrecognized","running","failed")) {
                    list.setAiStatus(state);
                    assertEquals(List.of("pending","missing").contains(state)?1L:0L,products.listProducts(list).getTotal(),state);
                }
                db.update("UPDATE image_assets SET is_primary=false WHERE image_id=?",image);
                list.setAiStatus("unrecognized");
                assertEquals(0L,products.listProducts(list).getTotal());
                list.setAiStatus("noImage");
                assertEquals(1L,products.listProducts(list).getTotal());
                db.update("UPDATE image_assets SET is_primary=true WHERE image_id=?",image);
                var selection=new ProductAiService.Selection(target,(String)preview.get("suggestionTaskId"),image,(Long)preview.get("revision"));
                var filter=new AiReportQuery("T001",id,null,null,null,java.time.LocalDate.now().minusDays(1),
                    java.time.LocalDate.now().plusDays(1),"pending",1,50);
                var report=productAi.report(filter);
                assertEquals(1L,report.summary().get("total"));
                assertEquals(List.of(target),report.products().getRows());
                assertFalse(report.usage().isEmpty());
                assertEquals(0L,report.summary().get("adopted"));
                assertTrue(productAi.feedback(new ProductAiService.Feedback(selection,Map.of("A",ProductAiService.Verdict.incorrect))));
                var rejected=productAi.preview(List.of(target)).getFirst();
                assertFalse(Boolean.TRUE.equals(rejected.get("canAdopt")));
                assertFalse(((List<?>)rejected.get("missingFields")).contains("A"));
                assertEquals(job.get("taskId"),rejected.get("visionTaskId"));
                assertEquals(0,productAi.execute(new ProductAiService.Command(ProductAiService.Action.adopt,List.of(selection),false)).processed());
                assertTrue(productAi.feedback(new ProductAiService.Feedback(selection,Map.of("A",ProductAiService.Verdict.correct))));
                assertEquals(1L,productAi.report(filter).quality().getFirst().get("correct"));
                assertEquals(1L,productAi.report(filter).quality().getFirst().get("reviewed"));
                assertTrue(productAi.feedback(new ProductAiService.Feedback(selection,Map.of("type",ProductAiService.Verdict.incorrect))));
                var disputed=(List<?>)productAi.preview(List.of(target)).getFirst().get("missingFields");
                assertFalse(disputed.contains("type"));
                assertFalse(disputed.contains("A"));
                assertTrue(productAi.feedback(new ProductAiService.Feedback(selection,Map.of("type",ProductAiService.Verdict.correct))));
                String reused="reuse-"+UUID.randomUUID();
                db.update("INSERT INTO product_entry_task(task_id,owner_id,source_kind,settings_cipher) VALUES (?,'entry','excel','sample')",reused);
                db.update("""
                    INSERT INTO product_entry_draft(draft_id,task_id,source_rows,payload_cipher,state,target_id,note)
                    VALUES (?,?,'{1}','sample','done',?,'已复用本厂单品')
                    """,UUID.randomUUID(),reused,target);
                var otherBatch=productAi.report(new AiReportQuery(null,reused,null,null,null,null,null,null,1,10));
                assertEquals(List.of(target),otherBatch.products().getRows());
                assertTrue(otherBatch.quality().isEmpty());
                assertEquals(1L,productAi.report(filter).quality().getFirst().get("reviewed"));
                assertEquals(0L,productAi.report(new AiReportQuery(null,"unowned","DT",null,null,null,null,null,1,10)).summary().get("total"));
                var latest=new ProductAiService.Selection(target,(String)preview.get("taskId"),image,selection.revision());
                assertEquals(0,productAi.execute(new ProductAiService.Command(ProductAiService.Action.missing,List.of(latest),false)).processed());
                var stale=new ProductAiService.Selection(target,selection.taskId(),image,selection.revision()+1);
                assertEquals(0,productAi.execute(new ProductAiService.Command(ProductAiService.Action.adopt,List.of(stale),false)).processed());
                if (smart) {
                    verifySmartReview(selection,filter);
                } else if (existingStyle) {
                    // 新一轮视觉任务失败且未携带草稿，旧建议仍可手动采纳，不能重复收费。
                    String failed=UUID.randomUUID().toString();
                    db.update("""
                        INSERT INTO async_task(task_id,task_type,status,input_data,created_at)
                        SELECT ?,'entry_media','failed',(input_data-'entryDraft') || '{"recognize":true,"vectorize":false}'::jsonb,
                          clock_timestamp() FROM async_task WHERE task_id=?
                        """,failed,selection.taskId());
                    var history=service.analysis(id).getFirst();
                    assertEquals(failed,history.get("taskId"));
                    assertEquals(draft,history.get("draft"));
                    assertEquals(selection.taskId(),history.get("suggestionTaskId"));
                    assertEquals(true,history.get("historical"));
                    assertEquals(false,history.get("retryable"));
                    list.setAiStatus("unrecognized");
                    assertEquals(0L,products.listProducts(list).getTotal());
                    var last=new ProductAiService.Selection(target,failed,image,selection.revision());
                    for (var action:List.of(ProductAiService.Action.retry,ProductAiService.Action.missing,ProductAiService.Action.adopt))
                        assertEquals(0,productAi.execute(new ProductAiService.Command(action,List.of(last),false)).processed());
                    db.update("DELETE FROM product_image_embedding WHERE image_id=?",image);
                    assertEquals(1,productAi.execute(new ProductAiService.Command(ProductAiService.Action.vector,List.of(last),false)).processed());
                    var afterVector=awaitMedia(id);
                    assertEquals("done",afterVector.get("status"));
                    assertEquals(true,afterVector.get("historical"));
                    assertEquals(true,afterVector.get("failed"));
                    assertEquals(false,afterVector.get("retryable"));
                    assertEquals(selection.taskId(),afterVector.get("suggestionTaskId"));
                    assertEquals(1L,productAi.report(filter).summary().get("failed"));
                    list.setAiStatus("failed");
                    assertEquals(1L,products.listProducts(list).getTotal());
                    models.verify(calls,postRequestedFor(urlEqualTo("/chat/completions")));
                    var apply=new ProductAiService.Command(ProductAiService.Action.adopt,List.of(selection),false);
                    var outcome=productAi.execute(apply);
                    assertEquals(1,outcome.processed(),outcome.toString());
                    assertEquals(0,productAi.execute(apply).processed());
                    assertEquals(true,productAi.preview(List.of(target)).getFirst().get("saved"));
                    list.setAiStatus("pending");
                    assertEquals(0L,products.listProducts(list).getTotal());
                } else {
                    var approved=service.adoptAnalysis(id,List.of(choice.getFirst(),new ProductEntryService.Adoption(other,"outside")));
                    assertEquals(1,approved.processed());
                    assertEquals(List.of(other),approved.skipped());
                }
                if (existingStyle) {
                    assertEquals("MC",db.queryForObject("SELECT positioning_label FROM rspu_master WHERE rspu_id=?",String.class,target));
                    assertEquals(0,db.queryForObject("SELECT count(*) FROM rspu_style WHERE rspu_id=?",Integer.class,target));
                }
                assertEquals(1L,productAi.report(filter).summary().get("adopted"));
                var stats=productAi.report(filter).quality().stream().filter(stat->"A".equals(stat.get("field"))).findFirst().orElseThrow();
                assertEquals(1L,stats.get("suggested"));
                assertEquals(1L,stats.get("adopted"));
                assertEquals(smart?1L:0L,stats.get("automatic"));
                assertEquals(0L,stats.get("edited"));
                if (smart) {
                    var edit=new com.rsdp.dto.request.ProductUpdateRequest();
                    edit.setColorPrimaryName("灰");
                    products.updateProduct(target,edit);
                    assertEquals("灰",db.queryForObject("SELECT result_data#>>'{fieldEdits,color,value}' FROM async_task WHERE task_id=?",String.class,selection.taskId()));
                    edit.setColorPrimaryName("");
                    products.updateProduct(target,edit);
                    var color=productAi.preview(List.of(target)).getFirst();
                    assertTrue(((Map<?,?>)color.get("fieldSuggestions")).containsKey("color"));
                    assertTrue(productAi.feedback(new ProductAiService.Feedback(selection,Map.of("color",ProductAiService.Verdict.correct))));
                    var colorStats=productAi.report(filter).quality().stream().filter(stat->"color".equals(stat.get("field"))).findFirst().orElseThrow();
                    assertEquals(1L,colorStats.get("cleared"));
                    assertEquals(0L,colorStats.get("corrected"));
                    assertEquals(1L,colorStats.get("correct"));
                }
                // 部分已有标签不重写，用户主动清空的颜色和越界字段不可回填。
                if (!existingStyle && !smart) {
                    String code=db.queryForObject("SELECT rspu_code FROM rspu_master WHERE rspu_id=?",String.class,target);
                    db.update("""
                        UPDATE rspu_master SET six_dim_tags=six_dim_tags-'D',color_primary_name=NULL,
                            manual_override_fields=(manual_override_fields-'/sixDimTags/D') || '{"/colorPrimaryName":{"active":true}}'::jsonb
                        WHERE rspu_id=?
                        """,target);
                    db.update("UPDATE async_task SET result_data=result_data || jsonb_build_object('color','米白') WHERE task_id=?",selection.taskId());
                    var gaps=(List<?>)productAi.preview(List.of(target)).getFirst().get("missingFields");
                    assertTrue(gaps.contains("D"));
                    assertFalse(gaps.contains("color"));
                    assertFalse(gaps.contains("A"));
                    for (var field:List.of("color","price","A","D","D")) {
                        var part=new ProductAiService.Selection(target,selection.taskId(),image,selection.revision(),List.of(field));
                        var outcome=productAi.execute(new ProductAiService.Command(ProductAiService.Action.fill,List.of(part),false));
                        if (field.equals("D") && gaps.contains("D")) {
                            assertEquals(1,outcome.processed(),outcome.toString());
                            gaps=List.of();
                        } else assertEquals(0,outcome.processed());
                    }
                    assertEquals(code,db.queryForObject("SELECT rspu_code FROM rspu_master WHERE rspu_id=?",String.class,target));
                }
                assertEquals("DT-粗柱腿",db.queryForObject("SELECT six_dim_tags#>>'{D,0}' FROM rspu_master WHERE rspu_id=?",String.class,target));
                assertEquals("DT-圆桌",db.queryForObject("SELECT six_dim_tags#>>'{A,0}' FROM rspu_master WHERE rspu_id=?",String.class,target));
                assertEquals(0,service.adoptAnalysis(id,choice).processed());
                assertEquals(1,service.get(id).drafts().getFirst().attempts());
                if (smart) verifyTypeCorrection(filter,selection);
                if (existingStyle) {
                    // 模拟只有老版任务的 Excel 商品。任务不带草稿 ID 或布尔步骤标志。
                    db.update("DELETE FROM product_image_embedding WHERE image_id=?",image);
                    db.update("""
                        UPDATE async_task SET task_type='product_entry',status='partial_success',created_at=created_at-interval '1 day',
                          input_data=jsonb_build_object('rspuId',?::text,'imageId',?::text)
                        WHERE input_data->>'rspuId'=? AND task_type='entry_media'
                        """,target,image,target);
                    var old=productAi.preview(List.of(target)).getFirst();
                    var prior=new ProductAiService.Selection(target,(String)old.get("taskId"),image,selection.revision());
                    var retry=productAi.execute(new ProductAiService.Command(ProductAiService.Action.retry,List.of(prior),false));
                    assertEquals(1,retry.processed(),retry.toString());
                    var recovered=awaitMedia(id);
                    assertEquals(draft,recovered.get("draft"));
                    assertEquals("manual",recovered.get("mode"));
                    assertEquals(false,recovered.get("recognize"));
                    assertEquals(true,recovered.get("vectorReady"));
                    models.verify(calls,postRequestedFor(urlEqualTo("/chat/completions")));
                }
                return;
            }
            assertTrue(service.analysis(id).isEmpty());
            assertTrue(service.inventory(id,draft,2).isEmpty());
            assertThrows(com.rsdp.exception.BusinessException.class,()->service.inventory(id,draft,3));
            assertThrows(com.rsdp.exception.BusinessException.class,()->service.supplement(id,
                new ProductEntryService.Supplement(draft,2,"wrong","scene",List.of())));
            var approval=new ProductEntryService.Supplement(draft,2,hash,"scene",List.of());
            var asset=service.supplement(id,approval);
            assertEquals(List.of(hash),service.inventory(id,draft,2));
            assertTrue(imageAssets.selectCoverCandidates(List.of(target)).isEmpty());
            assertFalse(db.queryForObject("SELECT is_primary FROM image_assets WHERE image_id=?",Boolean.class,asset));
            assertThrows(com.rsdp.exception.BusinessException.class,()->service.supplement(id,approval));
            assertEquals(1,service.get(id).drafts().getFirst().attempts());
        } finally { SecurityContextHolder.clearContext(); }
    }

    private void verifySmartReview(ProductAiService.Selection selection, AiReportQuery filter) {
        String target=selection.rspuId(), task=selection.taskId();
        db.update("UPDATE rspu_master SET color_primary_name=null,color_primary_hsv=null WHERE rspu_id=?",target);
        db.update("""
            UPDATE async_task SET completed_at=now()-interval '10 minutes',
              input_data=input_data || '{"reviewMode":"smart","reviewOwner":"entry"}'::jsonb,
              result_data=result_data || jsonb_build_object('model','approved-model','confidence','high',
                'typeConfidence','high','ambiguousDimensions',jsonb_build_array('E'),'color','米白','autoNote',?::text)
            WHERE task_id=?
            """,ProductAiReview.AUTO_WAIT,task);
        var ready=new EntryMediaProcessor.SmartReview(task,target,"entry","entry");
        var expired=service.analysis(filter.batch()).getFirst();
        assertEquals(false,expired.get("autoPending"));
        assertEquals(true,expired.get("canAdopt"));
        assertTrue(expired.get("autoNote").toString().contains("超时"));
        productAi.onSmartReview(ready);
        assertNull(db.queryForObject("SELECT six_dim_tags->>'A' FROM rspu_master WHERE rspu_id=?",String.class,target));

        String start="UPDATE async_task SET completed_at=now(),result_data=result_data || jsonb_build_object('autoNote',?::text) WHERE task_id=?";
        db.update(start,ProductAiReview.AUTO_WAIT,task);
        productAi.onSmartReview(new EntryMediaProcessor.SmartReview(task,target,"entry","not-owner"));
        assertNull(db.queryForObject("SELECT six_dim_tags->>'A' FROM rspu_master WHERE rspu_id=?",String.class,target));
        db.update(start,ProductAiReview.AUTO_WAIT,task);
        var waiting=service.analysis(filter.batch()).getFirst();
        assertEquals(true,waiting.get("autoPending"));
        assertEquals(List.of(),waiting.get("missingFields"));
        assertFalse(Boolean.TRUE.equals(waiting.get("canAdopt")));
        productAi.onSmartReview(ready);
        productAi.onSmartReview(ready);
        var partial=productAi.preview(List.of(target)).getFirst();
        assertEquals(ProductAiReview.AXES,partial.get("automaticDimensions"),partial.toString());
        assertEquals(List.of(),partial.get("pendingDimensions"));
        assertEquals(true,partial.get("saved"));
        assertEquals(true,partial.get("automatic"));
        assertEquals("米白",db.queryForObject("SELECT color_primary_name FROM rspu_master WHERE rspu_id=?",String.class,target));
        assertEquals(0L,productAi.report(filter).summary().get("pending"));
        db.update("UPDATE rspu_master SET six_dim_tags=six_dim_tags-'D'-'E' WHERE rspu_id=?",target);
        assertEquals(1L,productAi.report(filter).summary().get("pending"));
        for (String axis:List.of("D","E")) {
            var part=new ProductAiService.Selection(target,task,selection.imageId(),selection.revision(),List.of(axis));
            var command=new ProductAiService.Command(ProductAiService.Action.fill,List.of(part),false);
            assertEquals(1,productAi.execute(command).processed());
            assertEquals(0,productAi.execute(command).processed());
        }
        var applied=productAi.preview(List.of(target)).getFirst();
        assertEquals(true,applied.get("saved"));
        assertEquals(List.of("A","B","C","F"),applied.get("automaticDimensions"));
        assertEquals(List.of(),applied.get("pendingDimensions"));
        assertEquals(0L,productAi.report(filter).summary().get("pending"));
        var marks=db.queryForObject("SELECT manual_override_fields::text FROM rspu_master WHERE rspu_id=?",String.class,target);
        assertEquals(List.of("/sixDimTags/D","/sixDimTags/E"),com.rsdp.util.ManualOverrideFields.activePointers(marks)
            .stream().filter(k->k.startsWith("/sixDimTags")).toList());
        assertEquals("manual",db.queryForObject("SELECT result_data#>>'{fieldSaves,D,mode}' FROM async_task WHERE task_id=?",String.class,task));
    }

    private void verifyTypeCorrection(AiReportQuery filter,ProductAiService.Selection selection) {
        assertTrue(productAi.feedback(new ProductAiService.Feedback(selection,Map.of("type",ProductAiService.Verdict.corrected))));
        var edit=new com.rsdp.dto.request.ProductUpdateRequest();
        edit.setProductTypeCode("DINING_TABLE");
        products.updateProduct(selection.rspuId(),edit);
        var report=productAi.report(filter);
        assertEquals(0L,report.summary().get("suggested"),"已失效的建议不能继续采纳");
        var type=report.quality().stream().filter(stat->"type".equals(stat.get("field"))).findFirst().orElseThrow();
        assertEquals(1L,type.get("corrected"));
        assertEquals(1L,type.get("edited"));
        assertEquals(1L,type.get("adopted"));
        assertEquals(1L,report.quality().stream().filter(stat->"color".equals(stat.get("field"))).findFirst().orElseThrow().get("correct"));

        // 另一模型重新识别、补跑副本和模拟数据不覆盖或重复计入原模型。
        db.update("""
            INSERT INTO async_task(task_id,task_type,status,input_data,result_data,created_at,completed_at)
            SELECT gen_random_uuid()::text,task_type,'done',input_data,
              CASE kind WHEN 'copy' THEN result_data || jsonb_build_object('visionTaskId',task_id)
                WHEN 'mock' THEN result_data || '{"mock":true}'::jsonb
                ELSE (result_data-'fieldSaves'-'fieldEdits') || '{"model":"other-model","suggestedType":"DINING_TABLE"}'::jsonb END,
              clock_timestamp(),clock_timestamp()
            FROM async_task CROSS JOIN unnest(ARRAY['copy','mock','new']) AS s(kind) WHERE task_id=?
            """,selection.taskId());
        var stats=productAi.report(filter).quality().stream().filter(stat->"type".equals(stat.get("field"))).toList();
        assertEquals(2,stats.size());
        assertTrue(stats.stream().allMatch(s->Long.valueOf(1).equals(s.get("suggested"))));
        var original=productAi.report(new AiReportQuery(null,filter.batch(),null,null,"approved-model",
            filter.from(),filter.to(),null,1,10));
        assertEquals(List.of(type),original.quality().stream().filter(stat->"type".equals(stat.get("field"))).toList());
        db.update("UPDATE image_assets SET content_revision=content_revision+1 WHERE image_id=?",selection.imageId());
        assertTrue(productAi.report(filter).quality().isEmpty(),"其他主图版本的结果不得混入");
    }

    @Test
    void referenceNeedsConfirmedIndependentProductAndNeverWritesItTwice() throws Exception {
        login();
        String code="LINK-"+System.nanoTime();
        var requests=new ArrayList<ExcelAiMappingRequest>();
        try {
            for (var name:List.of("座椅","搭配")) {
                try(var book=new XSSFWorkbook()) {
                    var sheet=book.createSheet(name);
                    var header=sheet.createRow(0);
                    int col=0;
                    for (String h:List.of("型号","名称","尺寸","出厂价")) header.createCell(col++).setCellValue(h);
                    var row=sheet.createRow(1);
                    row.createCell(0).setCellValue(code);
                    row.createCell(1).setCellValue("主椅");
                    row.createCell(2).setCellValue("580*620*800mm");
                    var cell=row.createCell(3);
                    cell.setCellValue(100);
                    if (name.equals("搭配")) cell.getCTCell().addNewF().setStringValue("[1]座椅!D2");
                    var out=new ByteArrayOutputStream();
                    book.write(out);
                    var upload=service.upload(new MockMultipartFile("file",name+".xlsx","application/octet-stream",out.toByteArray()),0);
                    var r=new ExcelAiMappingRequest();
                    r.setBatchId(upload.getBatchId());
                    r.setExpectedRevision(upload.getPreviewRevision());
                    r.setDefaultFactoryCode("T001");
                    r.setMapping(Map.of("型号","externalCode","名称","productName","尺寸","dimensions"));
                    r.setDefaultProductLevel("A");
                    r.setCategoryMode(CategoryMode.SINGLE);
                    r.setCategoryHint("FS");
                    r.setSelectedPriceColumns(List.of("出厂价"));
                    requests.add(r);
                }
            }
            service.connect("T001",requests.stream().map(ExcelAiMappingRequest::getBatchId).toList());
            var secondary=requests.getLast();
            var held=service.save(new EntryTaskRequest(0,secondary,Map.of()));
            assertEquals("blocked",held.drafts().getFirst().state());
            assertNotNull(service.suggestions(held.id()).getFirst().issue());
            var first=service.save(new EntryTaskRequest(0,requests.getFirst(),Map.of()));
            var initial=service.preview(first.id(),new EntryTaskRequest.Selection(first.revision(),List.of(first.drafts().getFirst().id())));
            var source=service.confirm(first.id(),new EntryTaskRequest.Confirm(initial.token(),UUID.randomUUID())).drafts().getFirst();
            assertEquals("done",source.state(),source.note());
            var found=service.suggestions(held.id()).getFirst();
            assertNull(found.issue(),found.issue());
            var part=found.parts().getFirst();
            var stale=new EntryTaskRequest.Component(0,1,part.supply(),"stale");
            assertThrows(com.rsdp.exception.BusinessException.class,()->service.save(
                new EntryTaskRequest(held.revision(),secondary,Map.of(),Map.of(2,stale))));
            var choice=new EntryTaskRequest.Component(0,1,part.supply(),part.version());
            var picked=service.save(new EntryTaskRequest(held.revision(),secondary,Map.of(),Map.of(2,choice)));
            var plan=service.preview(held.id(),new EntryTaskRequest.Selection(picked.revision(),List.of(held.drafts().getFirst().id())));
            assertEquals(0,plan.products());
            assertEquals(1,plan.references());
            // 预检后供应变价，原凭据只能记录本组失败，重新核对前不能复用。
            db.update("UPDATE rsku_supply SET factory_price=? WHERE rsku_id=?",
                com.rsdp.util.AesEncryptionUtil.encrypt(java.math.BigDecimal.valueOf(101)),part.supply());
            var changed=service.confirm(held.id(),new EntryTaskRequest.Confirm(plan.token(),UUID.randomUUID()));
            assertEquals("failed",changed.drafts().getFirst().state());
            assertTrue(service.suggestions(held.id()).getFirst().issue().contains("含税出厂价"));
            db.update("UPDATE rsku_supply SET factory_price=? WHERE rsku_id=?",
                com.rsdp.util.AesEncryptionUtil.encrypt(java.math.BigDecimal.valueOf(100)),part.supply());
            var refreshed=service.suggestions(held.id()).getFirst().parts().getFirst();
            assertNotEquals(part.version(),refreshed.version());
            var replacement=new EntryTaskRequest.Component(0,1,refreshed.supply(),refreshed.version());
            var retry=service.save(new EntryTaskRequest(changed.revision(),secondary,Map.of(),Map.of(2,replacement)));
            var preview=service.preview(held.id(),new EntryTaskRequest.Selection(retry.revision(),List.of(held.drafts().getFirst().id())));
            var submit=new EntryTaskRequest.Confirm(preview.token(),UUID.randomUUID());
            var done=service.confirm(held.id(),submit);
            assertEquals(source.target(),done.drafts().getFirst().target());
            assertEquals(done.drafts(),service.confirm(held.id(),submit).drafts());
            assertEquals(1,db.queryForObject("SELECT count(*) FROM rsku_supply WHERE rspu_id=?",Integer.class,source.target()));
            assertEquals(1,service.get(first.id()).drafts().getFirst().attempts());
            var other=new SecurityUser("someone","another","disabled",List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));
            SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(other,null,other.getAuthorities()));
            assertThrows(com.rsdp.exception.BusinessException.class,()->service.suggestions(held.id()));
        } finally { SecurityContextHolder.clearContext(); }
    }

    @Test
    void sameFactorySourcesAndMergedFinishes() throws Exception {
        login();
        try {
            String model="QA-"+System.nanoTime();
            var ids=new ArrayList<String>();
            for (String name:List.of("餐桌","餐椅")) {
                try (var book=new XSSFWorkbook()) {
                    var sheet=book.createSheet(name);
                    var head=sheet.createRow(0);
                    int col=0;
                    for (String h:List.of("型号","品名","尺寸","材质","木质颜色","出厂价")) head.createCell(col++).setCellValue(h);
                    for (int i=1;i<=4;i++) {
                        var line=sheet.createRow(i);
                        if (i==1) {
                            line.createCell(0).setCellValue(model);
                            line.createCell(1).setCellValue(name);
                            line.createCell(2).setCellValue("200*95*76");
                            line.createCell(4).setCellValue("黑色/浅色/胡桃色");
                        }
                        line.createCell(3).setCellValue("台面：材质"+i);
                        line.createCell(5).setCellValue(100+i);
                    }
                    for (int index:List.of(0,1,2,4))
                        sheet.addMergedRegion(new org.apache.poi.ss.util.CellRangeAddress(1,4,index,index));
                    var out=new ByteArrayOutputStream();
                    book.write(out);
                    ids.add(service.upload(new MockMultipartFile("file",name+".xlsx","application/octet-stream",out.toByteArray()),0).getBatchId());
                }
            }
            assertThrows(com.rsdp.exception.BusinessException.class,()->service.connect("T001",List.of(ids.getFirst(),ids.getFirst())));
            var collection=service.connect("T001",ids.reversed());
            assertEquals(2,service.list().stream().filter(x->collection.equals(x.get("collection"))).count());
            var mapping=service.reopen(ids.getFirst());
            var r=new ExcelAiMappingRequest();
            r.setBatchId(ids.getFirst());
            r.setDefaultFactoryCode("T001");
            r.setExpectedRevision(mapping.getPreviewRevision());
            r.setMapping(Map.of("型号","externalCode","品名","productName","尺寸","dimensions","材质","description"));
            r.setDefaultProductLevel("A");
            r.setCategoryMode(CategoryMode.SINGLE);
            r.setCategoryHint("TB");
            r.setSelectedPriceColumns(List.of("出厂价"));
            var first=service.save(new EntryTaskRequest(0,r,Map.of()));
            assertEquals(1,first.drafts().size());
            assertTrue(first.drafts().getFirst().note().contains("跨文件"));
            var pending=new EntryTaskRequest.Specification(null,null,"cm","variant",List.of(),false,"single",List.of(),
                Map.of(),null,null,false,true,null,false);
            var saved=service.save(new EntryTaskRequest(first.revision(),r,Map.of(2,pending,3,pending,4,pending,5,pending)));
            var draft=saved.drafts().getFirst();
            assertEquals("ready",draft.state(),draft.note());
            var preview=service.preview(saved.id(),new EntryTaskRequest.Selection(saved.revision(),List.of(draft.id())));
            var done=service.confirm(saved.id(),new EntryTaskRequest.Confirm(preview.token(),UUID.randomUUID())).drafts().getFirst();
            assertEquals("done",done.state(),done.note());
            assertEquals(4,db.queryForObject("""
                SELECT count(*) FROM rspu_variant WHERE rspu_id=? AND dimensions->>'w'='2000'
                AND jsonb_array_length(plan_evidence->0->'colorOptions')=3
                """,Integer.class,done.target()));
            assertEquals(4,db.queryForObject("SELECT count(*) FROM rsku_supply WHERE rspu_id=?",Integer.class,done.target()));
            assertEquals(1,db.queryForObject("SELECT count(*) FROM entry_model_review WHERE rspu_id=?",Integer.class,done.target()));
            String original=(String)service.reviews(saved.id()).getFirst().get("original");
            assertThrows(com.rsdp.exception.BusinessException.class,()->service.correct(saved.id(),
                new ProductEntryService.Correction(done.id(),"changed","FIXED-"+model)));
            service.correct(saved.id(),new ProductEntryService.Correction(done.id(),original,"FIXED-"+model));
            assertTrue(service.reviews(saved.id()).isEmpty());
            assertThrows(com.rsdp.exception.BusinessException.class,()->service.correct(saved.id(),
                new ProductEntryService.Correction(done.id(),original,"OTHER-"+model)));
            var product=productMapper.selectById(done.target());
            assertTrue(product.getDerivedPricing());
            assertNull(product.getRetailPrice());
            assertFactoryPricing(product);
            var offer=service.available(saved.id(),"餐桌").stream().filter(row->db.queryForObject(
                "SELECT rspu_id FROM rsku_supply WHERE rsku_id=?",String.class,row.get("supply")).equals(done.target())).findFirst().orElseThrow();
            var part=new EntryTaskRequest.Component(0,3,(String)offer.get("supply"),(String)offer.get("version"));
            var byModel=service.available(saved.id(),"FIXED-"+model);
            assertEquals(4,byModel.size());
            assertTrue(byModel.stream().allMatch(item->item.get("label").toString().contains("FIXED-"+model)));
            assertTrue(composition.search("T002","FIXED-"+model).isEmpty());
            var suite=Map.of(1,bundle("一桌三椅",List.of(part)));
            EntryComposition.validate(suite);
            composition.verifyReferences("T001",suite);
            assertThrows(com.rsdp.exception.BusinessException.class,()->composition.verifyReferences("T002",suite));
            db.update("UPDATE rsku_supply SET updated_at=now() WHERE rsku_id=?",part.supply());
            assertThrows(com.rsdp.exception.BusinessException.class,()->composition.verifyReferences("T001",suite));
            service.delete(ids.getLast(),0);
            assertThrows(com.rsdp.exception.BusinessException.class,()->service.reopen(ids.getLast()));
            assertEquals(1,service.list().stream().filter(x->collection.equals(x.get("collection"))).count());
            assertEquals(done.target(),service.get(ids.getFirst()).drafts().getFirst().target());
        } finally { SecurityContextHolder.clearContext(); }
    }

    private void login() {
        db.update("INSERT INTO sys_user(user_id,username,password_hash) VALUES('entry','entry','disabled') ON CONFLICT DO NOTHING");
        db.update("INSERT INTO sys_user_role(user_id,role_id) VALUES('entry',1) ON CONFLICT DO NOTHING");
        db.update("INSERT INTO factory_master(factory_code,factory_name,factory_level) VALUES('T001','录入回归工厂','A') ON CONFLICT DO NOTHING");
        var auth = List.of(new SimpleGrantedAuthority("ROLE_ADMIN"),new SimpleGrantedAuthority("product:import"),new SimpleGrantedAuthority("product:update"));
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
                service.delete(manualTask.id(),manualTask.revision());
                assertThrows(com.rsdp.exception.BusinessException.class,()->service.get(manualTask.id()));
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
                var presetId=db.queryForObject("""
                    SELECT b.variant_id FROM supply_bundle b JOIN rspu_variant v USING(variant_id)
                    WHERE v.rspu_id=? AND b.pricing_mode='components'
                    """,String.class,d.target());
                var componentIds=db.queryForList("""
                    SELECT i.variant_id FROM supply_bundle_item i JOIN supply_bundle b USING(bundle_id)
                    WHERE b.variant_id=? ORDER BY i.position
                    """,String.class,presetId);
                var currentProduct=productMapper.selectById(d.target());
                assertBundlePricing(currentProduct, componentIds, presetId);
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
            assertTrue(service.analysis(id).isEmpty());
            service.delete(id,task.revision());
            assertTrue(service.list().stream().noneMatch(row->id.equals(row.get("id"))));
            assertEquals(1,db.queryForObject("SELECT count(*) FROM image_assets WHERE is_primary AND rspu_id=?",Integer.class,sharedTarget));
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
