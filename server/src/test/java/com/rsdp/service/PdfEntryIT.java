package com.rsdp.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.rsdp.controller.PdfEntryController;
import com.rsdp.dto.ProductBoundingBox;
import com.rsdp.dto.request.PdfEntry.*;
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
import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.*;
import java.util.*;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfSystemProperty(named="entry.isolated",matches="true")
@SpringBootTest(properties={
    "spring.data.redis.enabled=false","spring.profiles.active=entry-test","spring.datasource.url=jdbc:postgresql://127.0.0.1:55489/entry_test",
    "spring.datasource.username=rsdp","spring.datasource.password=rsdp","spring.flyway.enabled=false",
    "rsdp.order.invite-secret=isolated-entry-test-only-never-for-production","rsdp.ai.model=wiremock-only","rsdp.ai.embedding-model=disabled",
    "rsdp.ai.embedding-base-url=http://127.0.0.1:1","spring.ai.dashscope.api-key=test","rsdp.ai.api-key=local-wiremock",
    "storage.type=local","storage.local-path=target/isolated-pdf","mybatis-plus.type-handlers-package=com.rsdp.config.typehandler"})
class PdfEntryIT {
    static final WireMockServer models=new WireMockServer(0);
    @DynamicPropertySource
    static void setup(DynamicPropertyRegistry props) {
        models.start();
        props.add("rsdp.ai.base-url",models::baseUrl);
        props.add("rsdp.ai.mock.enabled",()->false);
    }
    @AfterAll static void stop() { models.stop(); }
    @Autowired PdfEntryController api;
    @Autowired JdbcTemplate db;
    @Autowired ObjectMapper json;
    @Autowired SingleEntryMedia media;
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
        var before=counts();
        var id=start().task();
        var page=api.parse(id,1,1,0,false).getData();
        assertNull(page.failure());
        var image=page.images().getFirst();
        assertEquals(180,image.width());
        assertEquals(300,image.height());
        assertEquals(image.id(),api.parse(id,2,2,0,false).getData().images().getFirst().id());
        var first=api.crop(id,3,new Crop(1,image.id(),new ProductBoundingBox(0,0,1,.5),1)).getData();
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
