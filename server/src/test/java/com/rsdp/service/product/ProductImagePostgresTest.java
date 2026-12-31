package com.rsdp.service.product;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.util.ContentHashes;
import com.rsdp.util.JwtUtil;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** 只在录入专用测试库验证正式 HTTP 鉴权、图片绑定与主图切换。 */
@EnabledIfSystemProperty(named = "entry.isolated", matches = "true")
@SpringBootTest(properties = {
    "spring.data.redis.enabled=false", "spring.profiles.active=entry-test", "spring.flyway.enabled=false",
    "spring.datasource.url=jdbc:postgresql://127.0.0.1:${entry.image.port:55489}/entry_test",
    "spring.datasource.username=rsdp", "spring.datasource.password=rsdp",
    "rsdp.order.invite-secret=isolated-entry-test-only-never-for-production",
    "rsdp.jwt.secret=YWJjZGVmZ2hpamtsbW5vcHFyc3R1dnd4eXoxMjM0NTY=",
    "rsdp.ai.model=disabled", "rsdp.ai.embedding-model=disabled", "spring.ai.dashscope.api-key=test",
    "rsdp.ai.base-url=http://127.0.0.1:1", "rsdp.ai.embedding-base-url=http://127.0.0.1:1",
    "storage.type=local", "storage.local-path=target/isolated-product-images",
    "mybatis-plus.type-handlers-package=com.rsdp.config.typehandler"
})
@AutoConfigureMockMvc
@Transactional
class ProductImagePostgresTest {
    private static final String IMAGES = "/api/v1/products/photo-first/images";
    @Autowired JdbcTemplate db;
    @Autowired MockMvc mvc;
    @Autowired JwtUtil jwt;
    @Autowired ObjectMapper json;
    @Autowired PlatformTransactionManager transactions;
    private String editor;

    @BeforeEach
    void setUp() {
        db.update("INSERT INTO sys_user(user_id, username, password_hash) VALUES ('photos', 'photos', 'disabled')");
        db.update("""
            INSERT INTO rspu_master(rspu_id, category_code, category_path, positioning_label)
            VALUES ('photo-first', 'SF', '沙发', 'MC'), ('photo-other', 'SF', '沙发', 'MC')
            """);
        editor = token("EDITOR", "product:update");
    }

    private String token(String role, String permission) {
        return "Bearer " + jwt.generateToken("photos", "photos", "图片测试", role, List.of(permission), 0);
    }

    private MockMultipartFile picture(int width) throws Exception {
        var output = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(width, 13, BufferedImage.TYPE_INT_RGB), "png", output);
        return new MockMultipartFile("file", "商品图.png", "image/png", output.toByteArray());
    }

    private String add(MockMultipartFile file) throws Exception {
        var response = mvc.perform(multipart(IMAGES).file(file).header("Authorization", editor))
            .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(200)).andReturn().getResponse();
        return json.readTree(response.getContentAsByteArray()).path("data").asText();
    }

    private void remove(String id) throws Exception {
        mvc.perform(delete(IMAGES + "/{id}", id).header("Authorization", editor))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data").value(true));
    }

    private List<String> covers() {
        return db.queryForList("""
            SELECT a.image_id FROM image_assets a JOIN product_image_binding b USING(image_id, rspu_id)
            WHERE a.rspu_id = 'photo-first' AND a.deleted_at IS NULL AND a.is_primary AND b.is_primary
              AND b.role = 'style' AND b.variant_id IS NULL
            """, String.class);
    }

    @Test
    void addsWithoutReplacingCoverAndRemovesAllSharedBindings() throws Exception {
        String first = add(picture(11));
        String second = add(picture(12));
        assertEquals(List.of(first), covers());
        assertNotNull(db.queryForObject("SELECT updated_at FROM rspu_master WHERE rspu_id = 'photo-first'", String.class));
        for (String variant : List.of("photo-a", "photo-b")) {
            db.update("INSERT INTO rspu_variant(variant_id, rspu_id, size_text) VALUES (?, 'photo-first', ?)", variant, variant);
            db.update("""
                INSERT INTO product_image_binding(binding_id, image_id, rspu_id, variant_id, role)
                VALUES (?, ?, 'photo-first', ?, 'variant')
                """, UUID.randomUUID(), first, variant);
        }
        remove(first);
        assertEquals(List.of(second), covers());
        assertEquals(0, db.queryForObject("SELECT count(*) FROM product_image_binding WHERE image_id = ?", Integer.class, first));
        assertTrue(db.queryForObject("SELECT deleted_at IS NOT NULL AND NOT is_primary FROM image_assets WHERE image_id = ?",
            Boolean.class, first));
        remove(second);
        assertTrue(covers().isEmpty());
        assertNotEquals(first, add(picture(11)));
    }

    @Test
    void neverUsesSceneOrSwatchAsCover() throws Exception {
        String cover = add(picture(23));
        String scene = add(picture(24));
        String swatch = add(picture(25));
        db.update("UPDATE product_image_binding SET role = 'scene' WHERE image_id = ?", scene);
        db.update("UPDATE product_image_binding SET role = 'detail' WHERE image_id = ?", swatch);
        remove(cover);
        assertEquals(0, db.queryForObject("""
            SELECT count(*) FROM image_assets WHERE rspu_id = 'photo-first' AND is_primary AND deleted_at IS NULL
            """, Integer.class));
        String replacement = add(picture(26));
        remove(swatch);
        assertEquals(List.of(replacement), covers());
    }

    @Test
    void uploadHoldsTheContentLockAcrossProductsUntilCommit() throws Exception {
        var file = picture(18);
        add(file);
        var concurrent = new TransactionTemplate(transactions);
        concurrent.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        String key = "product-image:" + ContentHashes.sha256Hex(file.getBytes());
        Boolean available = concurrent.execute(status -> db.queryForObject(
            "SELECT pg_try_advisory_xact_lock(hashtextextended(?, 0))", Boolean.class, key));
        assertEquals(Boolean.FALSE, available);
    }

    @Test
    void protectsOnlyThePictureBeingWrittenBackByLegacyRecognition() throws Exception {
        String cover = add(picture(19));
        String extra = add(picture(20));
        db.update("""
            INSERT INTO async_task(task_id, task_type, status, input_data)
            VALUES ('recognizing-photo', 'product_entry', 'processing',
                jsonb_build_object('rspuId', 'photo-first', 'imageId', ?::text))
            """, cover);
        mvc.perform(delete(IMAGES + "/{id}", cover).header("Authorization", editor))
            .andExpect(jsonPath("$.code").value(409));
        assertEquals(List.of(cover), covers());
        remove(extra);
        db.update("UPDATE async_task SET status='done' WHERE task_id='recognizing-photo'");
        remove(cover);
        assertTrue(covers().isEmpty());
    }

    @Test
    void duplicateFakeAndWrongOwnerDoNotChangeTheProduct() throws Exception {
        var file = picture(16);
        String id = add(file);
        mvc.perform(multipart(IMAGES).file(file).header("Authorization", editor))
            .andExpect(jsonPath("$.code").value(400));
        mvc.perform(multipart(IMAGES).file(new MockMultipartFile("file", "fake.png", "image/png", "%PDF".getBytes()))
            .header("Authorization", editor)).andExpect(jsonPath("$.code").value(400));
        mvc.perform(delete("/api/v1/products/photo-other/images/{id}", id).header("Authorization", editor))
            .andExpect(jsonPath("$.code").value(404));
        mvc.perform(delete(IMAGES + "/{id}", id).header("Authorization", token("EDITOR", "product:read")))
            .andExpect(status().isForbidden());
        mvc.perform(delete(IMAGES + "/{id}", id).header("Authorization", token("FACTORY_ADMIN", "product:update")))
            .andExpect(jsonPath("$.code").value(400));
        assertEquals(List.of(id), covers());
    }
}
