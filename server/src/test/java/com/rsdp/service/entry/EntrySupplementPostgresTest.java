package com.rsdp.service.entry;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.util.ContentHashes;
import com.rsdp.util.JwtUtil;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** 隔离库从 HTTP 校验商品筛选、图片内容、画册页、权限、来源与重试。 */
@EnabledIfSystemProperty(named="entry.isolated",matches="true")
@SpringBootTest(properties={
    "spring.data.redis.enabled=false","spring.profiles.active=entry-test","spring.flyway.enabled=false",
    "spring.datasource.url=jdbc:postgresql://127.0.0.1:${entry.image.port:55489}/entry_test",
    "spring.datasource.username=rsdp","spring.datasource.password=rsdp",
    "rsdp.order.invite-secret=isolated-entry-test-only-never-for-production",
    "rsdp.jwt.secret=YWJjZGVmZ2hpamtsbW5vcHFyc3R1dnd4eXoxMjM0NTY=",
    "rsdp.ai.model=disabled","rsdp.ai.embedding-model=disabled","spring.ai.dashscope.api-key=test",
    "rsdp.ai.base-url=http://127.0.0.1:1","rsdp.ai.embedding-base-url=http://127.0.0.1:1",
    "storage.type=local","storage.local-path=target/isolated-product-images",
    "mybatis-plus.type-handlers-package=com.rsdp.config.typehandler"
})
@AutoConfigureMockMvc
@Transactional
class EntrySupplementPostgresTest {
    private static final String PATH="/api/v1/products/entry-tasks/album/supplement-images";
    private static final String PDF="/api/v1/products/pdf-entry";
    private final String draft=UUID.randomUUID().toString();
    @Autowired JdbcTemplate db;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JwtUtil jwt;
    private String editor;

    @BeforeEach void setup() {
        db.update("INSERT INTO sys_user(user_id,username,password_hash) VALUES('album','album','disabled')");
        db.update("INSERT INTO sys_user_role(user_id,role_id) SELECT 'album',role_id FROM sys_role WHERE role_code='EDITOR'");
        db.update("""
            INSERT INTO factory_master(factory_code,factory_name,factory_level)
            VALUES('FIMG','图册工厂','A'),('FALT','其他工厂','A')
            """);
        db.update("""
            INSERT INTO rspu_master(rspu_id,rspu_code,product_name,category_code,category_path,positioning_label)
            VALUES('sofa','SF-MC-9876','沙发','SF','沙发','MC'),('chair','SF-MC-9877','单椅','SF','沙发','MC')
            """);
        db.update("INSERT INTO rspu_factory_mapping(rspu_id,factory_code) VALUES('sofa','FIMG'),('chair','FIMG')");
        db.update("""
            INSERT INTO supplier_product_ref(rspu_id,factory_code,source_product_code,normalized_source_product_code,code_normalizer_version)
            VALUES('sofa','FIMG','A201','A201','v1'),('sofa','FALT','A202','A202','v1')
            """);
        db.update("""
            INSERT INTO excel_import_batch(batch_id,file_name,status,factory_code,created_by)
            VALUES('album','test.xlsx','entry_draft','FIMG','album')
            """);
        db.update("""
            INSERT INTO product_entry_task(task_id,owner_id,source_kind,excel_batch_id,factory_code,settings_cipher)
            VALUES('album','album','excel','album','FIMG','test')
            """);
        db.update("""
            INSERT INTO product_entry_draft(draft_id,task_id,source_rows,payload_cipher,state,target_id)
            VALUES(?::uuid,'album','{3}','test','done','sofa'),(?,'album','{4}','test','done','sofa'),
                (?,'album','{5}','test','ready',null)
            """,draft,UUID.randomUUID(),UUID.randomUUID());
        editor=token("product:read","product:import","product:update","product:create");
    }

    private String token(String... permissions) {
        return "Bearer "+jwt.generateToken("album","album","补图测试","EDITOR",List.of(permissions),0);
    }

    private MockMultipartFile photo(int width) throws Exception {
        var output=new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(width,39,BufferedImage.TYPE_INT_RGB),"png",output);
        return new MockMultipartFile("file","A201.png","image/png",output.toByteArray());
    }

    private JsonNode ok(MockHttpServletRequestBuilder request) throws Exception {
        var response=mvc.perform(request.header("Authorization",editor)).andExpect(status().isOk())
            .andExpect(jsonPath("$.code").value(200)).andReturn().getResponse();
        return json.readTree(response.getContentAsByteArray()).path("data");
    }

    private MockHttpServletRequestBuilder upload(MockMultipartFile file,String role) {
        return multipart(PATH).file(file).param("draft",draft).param("target","sofa").param("role",role);
    }

    private MockHttpServletRequestBuilder book(String task,String asset) {
        return multipart(PATH).param("draft",draft).param("target","sofa").param("role","scene")
            .param("pdfTask",task).param("page","1").param("asset",asset);
    }

    @Test void onlyConfirmedProductsReceivePhotosWithoutChangingCoverOrBindings() throws Exception {
        var initial=ok(get(PATH));
        assertEquals(1,initial.size());
        assertEquals(draft,initial.at("/0/draft").asText());
        assertEquals("sofa",initial.at("/0/target").asText());
        assertEquals(json.valueToTree(List.of("A201")),initial.at("/0/models"));
        var file=photo(64);
        var detail=ok(upload(file,"detail"));
        assertFalse(detail.get("duplicate").asBoolean());
        assertTrue(ok(get(PATH)).at("/0/imageId").isNull());
        var cover=ok(upload(photo(65),"style"));
        ok(upload(photo(66),"style"));
        var repeat=ok(upload(file,"style"));
        assertTrue(repeat.get("duplicate").asBoolean());
        assertEquals(detail.get("imageId"),repeat.get("imageId"));
        var after=ok(get(PATH)).get(0);
        assertEquals(cover.get("imageId"),after.get("imageId"));
        assertEquals(3,after.get("hashes").size());
        assertTrue(after.get("hashes").toString().contains(ContentHashes.sha256Hex(file.getBytes())));
        assertEquals(List.of("detail","style","style"),db.queryForList("""
            SELECT b.role FROM product_image_binding b JOIN image_assets a USING(image_id,rspu_id)
                JOIN image_occurrence o USING(image_id)
            WHERE b.rspu_id='sofa' AND o.source_locator->>'file'='A201.png' AND a.is_primary=b.is_primary
            ORDER BY a.display_order
            """,String.class));
        db.update("UPDATE rspu_factory_mapping SET status='paused' WHERE rspu_id='sofa'");
        assertTrue(ok(get(PATH)).isEmpty());
        mvc.perform(upload(photo(67),"style").header("Authorization",editor)).andExpect(jsonPath("$.code").value(400));
    }

    @Test void realPdfPageAndImageAreCheckedAndCopiedIndependentlyOfWorkbook() throws Exception {
        var out=new ByteArrayOutputStream();
        try (var doc=new PDDocument()) {
            var page=new PDPage(new PDRectangle(300,180));
            doc.addPage(page);
            var pixels=new BufferedImage(240,154,BufferedImage.TYPE_INT_RGB);
            pixels.setRGB(4,8,0xFFCC00);
            try (var stream=new PDPageContentStream(doc,page)) {
                stream.drawImage(LosslessFactory.createFromImage(doc,pixels),15,12);
            }
            doc.save(out);
        }
        var pdf=ok(multipart(PDF).file(new MockMultipartFile("file","画册.pdf","application/pdf",out.toByteArray())));
        var task=pdf.get("task").asText();
        var parsed=ok(post(PDF+"/{id}/pages/1",task).param("revision",pdf.get("revision").asText()));
        var asset=parsed.at("/images/0/id").asText();
        assertFalse(asset.isBlank());
        mvc.perform(book(task,parsed.at("/thumbnail/id").asText()).header("Authorization",editor))
            .andExpect(jsonPath("$.code").value(400));
        mvc.perform(book(task,asset).header("Authorization",token("product:import","product:update")))
            .andExpect(jsonPath("$.code").value(403));
        db.update("UPDATE product_entry_task SET factory_code='FALT' WHERE task_id=?",task);
        mvc.perform(book(task,asset).header("Authorization",editor)).andExpect(jsonPath("$.code").value(400));
        db.update("UPDATE product_entry_task SET factory_code=NULL WHERE task_id=?",task);
        var image=ok(book(task,asset));
        assertTrue(ok(book(task,asset)).get("duplicate").asBoolean());
        assertEquals("FIMG",db.queryForObject("SELECT factory_code FROM product_entry_task WHERE task_id=?",String.class,task));
        assertEquals(parsed.at("/images/0/hash").asText(),db.queryForObject("""
            SELECT a.content_hash FROM image_assets a JOIN image_occurrence o USING(image_id)
            WHERE a.image_id=? AND o.source_locator->>'pdfTask'=? AND o.source_locator->>'page'='1'
                AND a.rspu_id='sofa' AND NOT a.is_primary
            """,String.class,image.get("imageId").asText(),task));
        assertFalse(ok(book(task,parsed.at("/preview/id").asText())).get("duplicate").asBoolean());
    }

    @Test void sharingRequiresEvidenceFromTheSameBatch() throws Exception {
        var second=UUID.randomUUID().toString();
        db.update("""
            UPDATE product_entry_draft SET state='done',target_id='chair',draft_id=?::uuid
            WHERE task_id='album' AND state='ready'
            """,second);
        var shared=photo(72);
        var first=ok(upload(shared,"factory"));
        var next=ok(multipart(PATH).file(shared).param("draft",second).param("target","chair").param("role","factory"));
        assertNotEquals(first.get("imageId"),next.get("imageId"));
        var external=photo(73);
        db.update("""
            INSERT INTO image_assets(image_id,rspu_id,image_type,storage_path,content_hash)
            VALUES('unrelated','chair','original','test.png',?)
            """,ContentHashes.sha256Hex(external.getBytes()));
        mvc.perform(upload(external,"factory").header("Authorization",editor)).andExpect(jsonPath("$.code").value(400));
        assertEquals(1,db.queryForObject("SELECT count(*) FROM image_assets WHERE rspu_id='sofa'",Integer.class));
    }

    @Test void forbidsStaleTargetForeignBatchAndMixedSources() throws Exception {
        var file=photo(59);
        mvc.perform(get(PATH).header("Authorization",token("product:read","product:import"))).andExpect(status().isForbidden());
        mvc.perform(upload(file,"style").header("Authorization",token("product:update"))).andExpect(status().isForbidden());
        mvc.perform(upload(file,"style").param("page","1").header("Authorization",editor))
            .andExpect(jsonPath("$.code").value(400));
        mvc.perform(upload(file,"variant").header("Authorization",editor)).andExpect(jsonPath("$.code").value(400));
        mvc.perform(upload(new MockMultipartFile("file","bad.jpg","image/jpeg",file.getBytes()),"style")
            .header("Authorization",editor)).andExpect(jsonPath("$.code").value(400));
        mvc.perform(multipart(PATH).file(file).param("draft",draft).param("target","chair").param("role","style")
            .header("Authorization",editor)).andExpect(jsonPath("$.code").value(409));
        db.update("UPDATE product_entry_task SET owner_id='another' WHERE task_id='album'");
        mvc.perform(upload(file,"scene").header("Authorization",editor)).andExpect(jsonPath("$.code").value(404));
        assertTrue(ok(get(PATH)).isEmpty());
        assertEquals(0,db.queryForObject("SELECT count(*) FROM image_assets WHERE rspu_id IN ('sofa','chair')",Integer.class));
    }

    @Test void cannotWriteWhenTaskAndWorkbookNoLongerMatch() throws Exception {
        db.update("UPDATE product_entry_task SET factory_code='FALT' WHERE task_id='album'");
        assertTrue(ok(get(PATH)).isEmpty());
        mvc.perform(upload(photo(60),"style").header("Authorization",editor)).andExpect(jsonPath("$.code").value(409));
        db.update("UPDATE product_entry_task SET factory_code='FIMG',excel_batch_id=NULL WHERE task_id='album'");
        assertTrue(ok(get(PATH)).isEmpty());
        mvc.perform(upload(photo(61),"style").header("Authorization",editor)).andExpect(jsonPath("$.code").value(404));
        assertEquals(0,db.queryForObject("SELECT count(*) FROM image_assets WHERE rspu_id='sofa'",Integer.class));
    }
}
