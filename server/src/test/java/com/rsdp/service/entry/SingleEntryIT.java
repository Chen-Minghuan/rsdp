package com.rsdp.service.entry;

import com.rsdp.service.ai.EmbeddingService;
import com.rsdp.service.ai.VisionService;
import com.rsdp.service.order.OrderService;
import com.rsdp.service.product.ProductQueryService;
import com.rsdp.service.product.PublicCatalogService;
import com.rsdp.service.quote.QuoteService;
import com.rsdp.service.scheme.SchemeService;

import com.rsdp.dto.request.*;
import com.rsdp.security.SecurityUser;
import com.rsdp.dto.request.SingleEntry.*;
import com.rsdp.controller.SingleEntryController;
import com.rsdp.exception.BusinessException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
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
    "spring.data.redis.enabled=false","spring.profiles.active=entry-test","spring.datasource.url=jdbc:postgresql://127.0.0.1:55489/entry_test",
    "spring.datasource.username=rsdp","spring.datasource.password=rsdp","spring.flyway.enabled=false",
    "rsdp.order.invite-secret=isolated-entry-test-only-never-for-production","rsdp.ai.model=disabled","rsdp.ai.embedding-model=disabled","rsdp.ai.embedding-base-url=http://127.0.0.1:1","rsdp.ai.base-url=http://127.0.0.1:1","spring.ai.dashscope.api-key=test",
    "storage.type=local","storage.local-path=target/isolated-entry",
    "mybatis-plus.type-handlers-package=com.rsdp.config.typehandler"})
class SingleEntryIT {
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

    @Autowired com.rsdp.security.datascope.DataScopeContext scope;
    @Autowired SingleEntryController api;
    @Autowired ProductAiService ai;
    @Autowired VisionService vision;
    @Autowired ProductAiReview reviews;
    @Autowired JdbcTemplate db;
    @Autowired com.rsdp.migration.ProductCreatePermissionMigration permissionNames;

    @Test
    @org.springframework.transaction.annotation.Transactional
    void productCreatePermissionKeepsItsIdentityAndCustomLabel() {
        String sql="SELECT permission_name FROM sys_permission WHERE permission_code='product:create'";
        String update="UPDATE sys_permission SET permission_name=? WHERE permission_code='product:create'";
        assertEquals("创建商品",db.queryForObject(sql,String.class));
        db.update(update,"新品录入");
        permissionNames.execute();
        assertEquals("创建商品",db.queryForObject(sql,String.class));
        db.update(update,"商品建档");
        permissionNames.execute();
        assertEquals("商品建档",db.queryForObject(sql,String.class));
    }
    @Autowired ObjectMapper json;

    @org.junit.jupiter.api.BeforeEach
    void login() {
        db.update("INSERT INTO sys_user(user_id,username,password_hash) VALUES('single','single','disabled') ON CONFLICT DO NOTHING");
        db.update("INSERT INTO sys_user_role(user_id,role_id) VALUES('single',1) ON CONFLICT DO NOTHING");
        db.update("INSERT INTO factory_master(factory_code,factory_name,factory_level) VALUES('T011','单品回归工厂','A') ON CONFLICT DO NOTHING");
        auth("single");
    }

    @org.junit.jupiter.api.AfterEach
    void clear() { scope.clearCache(); SecurityContextHolder.clearContext(); }

    void auth(String id) {
        scope.clearCache();
        var roles=List.of((id.equals("single-factory") || id.equals("single-two"))?"ROLE_FACTORY_ADMIN":"ROLE_ADMIN","product:create","product:read","product:update","product:delete","rsku:read","rsku:create","rsku:update")
            .stream().map(SimpleGrantedAuthority::new).toList();
        var user=new SecurityUser(id,id,"disabled",roles);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(user,null,roles));
    }

    Variant variant(String id,String size,List<Quote> quotes) {
        return new Variant(id,"三人座","MT",null,null,size,"cm","工厂图纸","single","直排","左","座高 420 mm",quotes,null,List.of(),"active",List.of());
    }

    Quote quote(String key) {
        return new Quote("new-"+key,"T011",key,"MT",10,1,new BigDecimal("420.00"),false);
    }

    SingleEntry form(boolean prices) {
        var items=List.of(variant("new-a","180×80×90；包装 190×90×100",prices?List.of(quote("实木"),quote("金属")):List.of()),
            variant("new-b","210×85×90",List.of()));
        return new SingleEntry("单品"+UUID.randomUUID(),"SF","MC","A",null,null,Map.of(),List.of(),List.of(),
            List.of(),null,items,new ArrayList<>(),List.of(),false);
    }

    SingleEntryService.Task save(SingleEntry form) {
        return api.save(new Save(null,0,null,null,null,form)).getData();
    }

    String commit(SingleEntryService.Task t) {
        var token=api.preview(t.task(),t.revision()).getData().token();
        var request=new Confirm(token,UUID.randomUUID());
        var id=api.confirm(t.task(),request).getData();
        assertEquals(id,api.confirm(t.task(),request).getData());
        assertThrows(BusinessException.class,()->api.confirm(t.task(),new Confirm(token,UUID.randomUUID())));
        return id;
    }

    @Test void draftOwnershipExpiryAndDiscard() {
        var t=save(form(false));
        var token=api.preview(t.task(),1).getData().token();
        assertEquals(0,db.queryForObject("SELECT count(*) FROM rspu_master WHERE product_name=?",Integer.class,t.form().productName()));
        auth("other");
        assertThrows(BusinessException.class,()->api.get(t.task()));
        auth("single");
        db.update("UPDATE product_entry_confirmation SET expires_at=now() WHERE token=?",token);
        assertThrows(BusinessException.class,()->api.confirm(t.task(),new Confirm(token,UUID.randomUUID())));
        var next=api.save(new Save(t.task(),1,null,null,null,t.form())).getData();
        assertThrows(BusinessException.class,()->api.discard(t.task(),1));
        api.discard(t.task(),next.revision());
        assertThrows(BusinessException.class,()->api.get(t.task()));
    }

    @Test void rejectExpiredDraftAndUnmodifiedEdit() {
        var draft=save(form(false));
        db.update("UPDATE product_entry_task SET updated_at=now()-interval '31 days' WHERE task_id=?",draft.task());
        assertThrows(BusinessException.class,()->api.get(draft.task()));
        var id=commit(save(form(false)));
        var base=api.original(id,null).getData();
        var same=api.save(new Save(null,0,id,base.version(),null,base.form())).getData();
        assertThrows(BusinessException.class,()->api.preview(same.task(),same.revision()));
    }

    @Test void copyKeepsMaterialSourceThroughResumeAndOnlyCreatesValidTags() {
        String source="头层牛皮\n靠背为亚麻";
        var copy=json.<com.fasterxml.jackson.databind.node.ObjectNode>valueToTree(form(false));
        copy.put("description","材质原文 · "+source);
        var draft=save(json.convertValue(copy,SingleEntry.class));
        var resumed=api.get(draft.task()).getData();
        assertEquals("材质原文 · "+source,resumed.form().description());
        var target=commit(resumed);
        var created=api.original(target,null).getData().form();
        assertEquals(List.of(),created.materialTags());
        assertEquals("材质原文 · "+source,created.description());

        // 旧版复制草稿没有说明，且把工厂说明和编码一起放进标签。
        copy.remove("description");
        copy.putArray("materialTags").add("mt").add(source).add("MT");
        var oldCopy=commit(save(json.convertValue(copy,SingleEntry.class)));
        var normalized=api.original(oldCopy,null).getData().form();
        assertEquals(List.of("MT"),normalized.materialTags());
        assertEquals("材质原文 · "+source,normalized.description());
    }

    @Test void editingLegacyProductKeepsOriginalValuesAndDescriptionIsReadOnly() {
        var target=commit(save(form(false)));
        String source="面料 · 棉麻\n配色按色卡";
        var tags=List.of("老款皮料","mt");
        db.update("UPDATE rspu_master SET material_tags=?::jsonb, description=? WHERE rspu_id=?",
            json.valueToTree(tags).toString(),source,target);
        var change=edit(target,"","description","不能在此改写原文");
        assertThrows(BusinessException.class,()->api.preview(change.task(),change.revision()));
        commit(edit(target,"","productName","仅改名"));
        var renamed=api.original(target,null).getData().form();
        assertEquals(tags,renamed.materialTags());
        assertEquals(source,renamed.description());
        commit(edit(target,"","materialTags",List.of("MT")));
        var updated=api.original(target,null).getData().form();
        assertEquals(List.of("MT"),updated.materialTags());
        assertEquals(source+"\n材质原文 · 老款皮料",updated.description());
    }

    @Test void noModelNoPricesAndConflict() {
        String id=commit(save(form(false)));
        assertEquals(0,db.queryForObject("SELECT count(*) FROM rsku_supply WHERE rspu_id=?",Integer.class,id));
        var o=api.original(id,null).getData();
        var tree=json.valueToTree(o.form());
        ((com.fasterxml.jackson.databind.node.ObjectNode)tree).put("productName","改名");
        var t=api.save(new Save(null,0,id,o.version(),null,json.convertValue(tree,SingleEntry.class))).getData();
        assertThrows(BusinessException.class,()->api.save(new Save(t.task(),1,"other",o.version(),null,t.form())));
        var token=api.preview(t.task(),1).getData().token();
        db.update("UPDATE rspu_variant SET direction_label='右' WHERE rspu_id=?",id);
        assertThrows(BusinessException.class,()->api.confirm(t.task(),new Confirm(token,UUID.randomUUID())));
        assertEquals(o.form().productName(),api.original(id,null).getData().form().productName());
    }

    @Test void sharedPictureDoesNotRewritePrices() throws Exception {
        var priced=save(form(true));
        assertEquals(2,api.preview(priced.task(),1).getData().salePrices().size());
        String id=commit(priced);
        var o=api.original(id,null).getData();
        String sql="SELECT rsku_id,quote_version,xmin::text FROM rsku_supply WHERE rspu_id=? ORDER BY 1";
        var before=db.queryForList(sql,id);
        assertEquals(2,before.size());
        assertEquals(2,o.form().variants().stream().mapToInt(v->v.quotes().size()).sum());
        var out=new ByteArrayOutputStream();
        var image=new java.awt.image.BufferedImage(80,80,1);
        image.setRGB(1,1,new Random().nextInt());
        javax.imageio.ImageIO.write(image,"png",out);
        var temp=api.upload(new MockMultipartFile("file","临时.png","image/png",out.toByteArray())).getData();
        o.form().pictures().add(new Picture(temp.id().toString(),"variant",o.form().variants().stream().map(Variant::id).toList(),true));
        var t=api.save(new Save(null,0,id,o.version(),null,o.form())).getData();
        String count="SELECT count(*) FROM product_image_binding WHERE rspu_id=?";
        assertEquals(0,db.queryForObject(count,Integer.class,id));
        commit(t);
        assertEquals(before,db.queryForList(sql,id));
        assertEquals(2,db.queryForObject(count,Integer.class,id));
        var gallery=publicCatalog.getProductDetail(id).getImages();
        assertEquals(1,gallery.size());
        assertEquals(o.form().variants().stream().map(Variant::id).sorted().toList(),gallery.getFirst().getVariantIds());
        assertEquals(gallery.getFirst().getVariantIds(),gallery.getFirst().getPrimaryVariantIds());
        var snapshot=api.original(id,null).getData();
        String imageSql="SELECT binding_id,xmin::text FROM product_image_binding WHERE rspu_id=? ORDER BY binding_id";
        var binding=db.queryForList(imageSql,id);
        var tree=json.<com.fasterxml.jackson.databind.node.ObjectNode>valueToTree(snapshot.form());
        ((com.fasterxml.jackson.databind.node.ObjectNode)tree.at("/variants/0/quotes/0")).put("price",555);
        var edit=api.save(new Save(null,0,id,snapshot.version(),null,json.convertValue(tree,SingleEntry.class))).getData();
        commit(edit);
        assertEquals(binding,db.queryForList(imageSql,id));
        assertEquals(1,db.queryForList(sql,id).stream().filter(before::contains).count());
        assertEquals(555,api.original(id,null).getData().form().variants().getFirst().quotes().getFirst().price().intValue());
        assertEquals(1800,db.queryForObject("SELECT min((dimensions->>'w')::int) FROM rspu_variant WHERE rspu_id=?",Integer.class,id));
    }

    @Test void factoryRequiresVerifiedOwner() {
        String platform=commit(save(form(false)));
        db.update("INSERT INTO sys_user(user_id,username,password_hash) VALUES('single-factory','single-factory','disabled') ON CONFLICT DO NOTHING");
        db.update("INSERT INTO sys_user_role(user_id,role_id) SELECT 'single-factory',role_id FROM sys_role WHERE role_code='FACTORY_ADMIN' ON CONFLICT DO NOTHING");
        db.update("INSERT INTO sys_user_factory(user_id,factory_code) VALUES('single-factory','T011') ON CONFLICT DO NOTHING");
        auth("single-factory");
        assertThrows(BusinessException.class,()->api.original(platform,"T011"));
        assertThrows(BusinessException.class,()->api.save(new Save(null,0,null,null,"T012",form(false))));
        var f=form(true);
        var id=commit(api.save(new Save(null,0,null,null,"T011",f)).getData());
        assertEquals(id,api.original(id,"T011").getData().target());
        var report=new com.rsdp.dto.request.AiReportQuery(null,null,null,id,null,null,null,"all",1,10);
        assertEquals(List.of(id),ai.report(report).products().getRows());
        assertNull(ai.report(report).today());
        var foreign=new com.rsdp.dto.request.AiReportQuery(null,null,null,platform,null,null,null,"all",1,10);
        assertEquals(0L,ai.report(foreign).summary().get("total"));
        assertTrue(ai.report(foreign).usage().isEmpty());
        assertEquals(1,ai.preview(List.of(id,platform)).size());
        assertThrows(BusinessException.class,()->ai.report(
            new com.rsdp.dto.request.AiReportQuery("T013",null,null,null,null,null,null,null,1,10)));
        assertThrows(BusinessException.class,()->ai.report(
            new com.rsdp.dto.request.AiReportQuery(null,"other",null,null,null,null,null,null,1,10)));
        var draft=api.save(new Save(null,0,null,null,"T011",form(false))).getData();
        db.update("DELETE FROM sys_user_factory WHERE user_id='single-factory' AND factory_code='T011'");
        auth("single-factory");
        assertThrows(BusinessException.class,()->api.preview(draft.task(),1));
        assertThrows(BusinessException.class,()->ai.report(report));
        assertTrue(api.list().getData().isEmpty());
    }

    @Test void twoFactoriesAndTwoWholePricesStayIndependent() {
        db.update("INSERT INTO factory_master(factory_code,factory_name,factory_level) VALUES('T013','另一测试厂','A') ON CONFLICT DO NOTHING");
        db.update("INSERT INTO sys_user(user_id,username,password_hash) VALUES('single-two','single-two','disabled') ON CONFLICT DO NOTHING");
        db.update("INSERT INTO sys_user_role(user_id,role_id) SELECT 'single-two',role_id FROM sys_role WHERE role_code='FACTORY_ADMIN' ON CONFLICT DO NOTHING");
        db.update("INSERT INTO sys_user_factory(user_id,factory_code) VALUES('single-two','T011'),('single-two','T013') ON CONFLICT DO NOTHING");
        auth("single-two");
        var tree=json.<com.fasterxml.jackson.databind.node.ObjectNode>valueToTree(form(true));
        var v=(com.fasterxml.jackson.databind.node.ObjectNode)tree.at("/variants/0");
        v.put("kind","module");
        var b=(com.fasterxml.jackson.databind.node.ObjectNode)tree.at("/variants/1");
        b.put("kind","bundle").put("assemblyFactory","T011");
        b.putArray("parts").addObject().put("quote","new-实木").put("quantity",1);
        b.putArray("quotes").add(json.<com.fasterxml.jackson.databind.JsonNode>valueToTree(quote("整套")));
        var own=api.save(new Save(null,0,null,null,"T011",json.convertValue(tree,SingleEntry.class))).getData();
        var id=commit(own);
        assertThrows(BusinessException.class,()->api.original(id,"T013"));
        auth("single");
        var o=api.original(id,null).getData();
        var updated=json.<com.fasterxml.jackson.databind.node.ObjectNode>valueToTree(o.form());
        for (int i=0;i<2;i++) {
            ((com.fasterxml.jackson.databind.node.ArrayNode)updated.at("/variants/"+i+"/quotes"))
                .add(json.<com.fasterxml.jackson.databind.node.ObjectNode>valueToTree(quote("比价"+i)).put("factory","T013"));
        }
        commit(api.save(new Save(null,0,id,o.version(),null,json.convertValue(updated,SingleEntry.class))).getData());
        var both=api.original(id,null).getData().form().variants();
        assertEquals(2,both.getLast().bundles().size());
        int ownIndex="T011".equals(both.getLast().bundles().getFirst().factory())?0:1;
        var foreign=both.getFirst().quotes().stream().filter(q->q.factory().equals("T013")).findFirst().orElseThrow();
        var mixed=edit(id,"/variants/1/bundles/"+ownIndex+"/parts/0","quote",foreign.id());
        assertThrows(BusinessException.class,()->api.preview(mixed.task(),1));
        assertEquals(1,db.queryForObject("SELECT count(*) FROM supply_bundle_item WHERE bundle_id=?",Integer.class,
            both.getLast().bundles().get(ownIndex).id()));
        auth("single-two");
        var scoped=api.original(id,"T011").getData().form();
        assertEquals(1,scoped.variants().getLast().bundles().size());
        assertTrue(scoped.variants().stream().flatMap(x->x.quotes().stream()).allMatch(q->q.factory().equals("T011")));
        assertThrows(BusinessException.class,()->api.save(new Save(null,0,id,api.original(id,"T011").getData().version(),
            "T011",json.convertValue(updated,SingleEntry.class))));
    }

    @Test void editOnlyRequestedFieldsAndPreserveStatusAndSeries() {
        String id=commit(save(form(true)));
        db.update("UPDATE rspu_master SET status='inactive',series_id='test-existing' WHERE rspu_id=?",id);
        String sql="SELECT rspu_code,series_id,status,derived_pricing FROM rspu_master WHERE rspu_id=?";
        var original=db.queryForMap(sql,id);
        var o=api.original(id,null).getData();
        assertEquals(200,api.list().getCode());
        var tree=json.<com.fasterxml.jackson.databind.node.ObjectNode>valueToTree(o.form());
        tree.putNull("productName");
        ((com.fasterxml.jackson.databind.node.ObjectNode)tree.at("/variants/1")).put("size","240×80×90");
        var t=api.save(new Save(null,0,id,o.version(),null,json.convertValue(tree,SingleEntry.class))).getData();
        commit(t);
        assertEquals(original,db.queryForMap(sql,id));
        assertNull(api.original(id,null).getData().form().productName());
        assertEquals(2400,db.queryForObject("SELECT max((dimensions->>'w')::int) FROM rspu_variant WHERE rspu_id=?",Integer.class,id));
    }

    @Test void sameFactoryModulesAndWholePrice() {
        var tree=json.<com.fasterxml.jackson.databind.node.ObjectNode>valueToTree(form(true));
        var v=(com.fasterxml.jackson.databind.node.ObjectNode)tree.at("/variants/0");
        v.put("kind","module");
        var set=(com.fasterxml.jackson.databind.node.ObjectNode)tree.at("/variants/1");
        set.put("kind","bundle").put("assemblyFactory","T012");
        set.putArray("parts").addObject().put("quote","new-实木").put("quantity",2);
        set.putArray("quotes").add(json.<com.fasterxml.jackson.databind.JsonNode>valueToTree(quote("整套")));
        var bad=save(json.convertValue(tree,SingleEntry.class));
        assertThrows(BusinessException.class,()->api.preview(bad.task(),1));
        set.put("assemblyFactory","T011");
        var target=commit(save(json.convertValue(tree,SingleEntry.class)));
        var path="/variants/1/bundles/0/parts/0";
        var invalid=edit(target,path,"quote","unknown-supply");
        assertThrows(BusinessException.class,()->api.preview(invalid.task(),1));
        commit(edit(target,path,"quantity",3));
        assertEquals(3,db.queryForObject("SELECT quantity FROM supply_bundle_item i JOIN rsku_supply s USING(rsku_id) WHERE s.rspu_id=?",Integer.class,target));
    }

    SingleEntryService.Task edit(String id,String path,String field,Object value) {
        var original=api.original(id,null).getData();
        var tree=json.valueToTree(original.form());
        ((com.fasterxml.jackson.databind.node.ObjectNode)tree.at(path)).set(field,json.valueToTree(value));
        return api.save(new Save(null,0,id,original.version(),null,json.convertValue(tree,SingleEntry.class))).getData();
    }

    @Test void pictureOrderChangesWithoutRebinding() throws Exception {
        var f=form(false);
        for (int i=0;i<2;i++) {
            var bytes=new ByteArrayOutputStream();
            var image=new java.awt.image.BufferedImage(65+i,71,1);
            image.setRGB(2,1,new Random().nextInt());
            javax.imageio.ImageIO.write(image,"png",bytes);
            var temp=api.upload(new MockMultipartFile("file","顺序.png","image/png",bytes.toByteArray())).getData();
            f.pictures().add(new Picture(temp.id().toString(),"style",List.of(),i==0));
        }
        var draft=save(f);
        var summary=api.list().getData().stream().filter(d->draft.task().equals(d.get("task"))).findFirst().orElseThrow();
        assertEquals(f.pictures().getFirst().id(),summary.get("cover"));
        assertFalse(summary.containsKey("payload_cipher"));
        var id=commit(draft);
        var original=api.original(id,null).getData();
        String sql="SELECT binding_id,is_primary,xmin::text FROM product_image_binding WHERE rspu_id=? ORDER BY binding_id";
        var before=db.queryForList(sql,id);
        Collections.reverse(original.form().pictures());
        commit(api.save(new Save(null,0,id,original.version(),null,original.form())).getData());
        assertEquals(before,db.queryForList(sql,id));
        assertEquals(original.form().pictures(),api.original(id,null).getData().form().pictures());
    }

    @Test void lifecycleAndHistory() {
        var id=commit(save(form(false)));
        commit(edit(id,"/variants/1","status","inactive"));
        assertEquals("inactive",api.original(id,null).getData().form().variants().getLast().status());
        commit(edit(id,"/variants/1","status","active"));
        commit(edit(id,"/variants/1","status","delete"));
        assertEquals(1,api.original(id,null).getData().form().variants().size());
        var last=edit(id,"/variants/0","status","delete");
        assertThrows(BusinessException.class,()->api.preview(last.task(),1));
        var priced=commit(save(form(true)));
        var linked=edit(priced,"/variants/0","status","delete");
        assertThrows(BusinessException.class,()->api.preview(linked.task(),1));
        var order=UUID.randomUUID().toString();
        db.update("INSERT INTO design_order(order_id,order_no,created_by) VALUES(?,?,'single')",order,order.substring(0,20));
        db.update("INSERT INTO design_order_item(order_id,rspu_id,list_price,snapshot_json) VALUES(?,?,999,'{}')",order,priced);
        var historical=edit(priced,"/variants/1","status","inactive");
        assertThrows(BusinessException.class,()->api.preview(historical.task(),1));
        var price=edit(priced,"/variants/0/quotes/0","price",888);
        assertTrue(api.preview(price.task(),1).getData().warnings().stream().anyMatch(w->w.contains("历史快照")));
        commit(price);
        assertEquals(999,db.queryForObject("SELECT list_price FROM design_order_item WHERE order_id=?",Integer.class,order));
    }

    @Test void simultaneousEditsOnlyOneWins() throws Exception {
        var id=commit(save(form(false)));
        db.update("INSERT INTO sys_user(user_id,username,password_hash) VALUES('single-peer','single-peer','disabled') ON CONFLICT DO NOTHING");
        db.update("INSERT INTO sys_user_role(user_id,role_id) VALUES('single-peer',1) ON CONFLICT DO NOTHING");
        var barrier=new java.util.concurrent.CyclicBarrier(2);
        var first=edit(id,"","productName","并发A");
        auth("single-peer");
        var tasks=List.of(first,edit(id,"","productName","并发B"));
        try (var pool=java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var results=tasks.stream().map(t->pool.submit(()->{
                auth(t==first?"single":"single-peer");
                try {
                    var p=api.preview(t.task(),1).getData();
                    barrier.await(20,java.util.concurrent.TimeUnit.SECONDS);
                    return id.equals(api.confirm(t.task(),new Confirm(p.token(),UUID.randomUUID())).getData());
                } catch(BusinessException conflict) {
                    assertEquals(409,conflict.getCode());
                    return false;
                } finally { clear(); }
            })).toList();
            assertNotEquals(results.getFirst().get(),results.getLast().get());
        }
    }

    @Autowired ProductQueryService productQuery;
    @Autowired PublicCatalogService publicCatalog;
    @Autowired OrderService orders;
    @Autowired SchemeService schemes;

    @Test void catalogSearchFindsTheStyleAndItsLiveSupplierOnlyOnce() {
        var id = commit(save(form(true)));
        var code = db.queryForObject("SELECT rspu_code FROM rspu_master WHERE rspu_id=?", String.class, id);
        assertNotNull(code);
        var request = new ProductListRequest();
        request.setRspuId(id);
        request.setViewMode("full");
        request.setSemantic(true);
        for (String keyword : List.of(code.toLowerCase(Locale.ROOT), "t011")) {
            request.setKeyword(keyword);
            var page = productQuery.listProducts(request);
            assertEquals(1L, page.getTotal());
            assertEquals(id, page.getRows().getFirst().getRspuId());
            var counts = productQuery.statusCounts(request);
            assertEquals(1L, counts.getOnSale() + counts.getInWarehouse());
        }
        request.setCategoryCode("BD");
        assertEquals(0L, productQuery.listProducts(request).getTotal());
        request.setCategoryCode("SF");
        db.update("UPDATE rsku_supply SET deleted_at=now() WHERE rspu_id=?", id);
        assertEquals(0L, productQuery.listProducts(request).getTotal());
    }

    @Test void crossDayResumeRenewsMediaAndInvalidatesExpiredConfirmation() throws Exception {
        var f=form(true);
        var out=new ByteArrayOutputStream();
        var image=new java.awt.image.BufferedImage(82,53,1);
        image.setRGB(3,1,new Random().nextInt());
        javax.imageio.ImageIO.write(image,"png",out);
        var temp=api.upload(new MockMultipartFile("file","跨日.png","image/png",out.toByteArray())).getData();
        f.pictures().add(new Picture(temp.id().toString(),"variant",List.of("new-b"),true));
        var draft=save(f);
        var preview=api.preview(draft.task(),1).getData();
        db.update("UPDATE product_entry_task SET updated_at=now()-interval '29 days' WHERE task_id=?",draft.task());
        db.update("UPDATE entry_single_media SET expires_at=now()+interval '1 day' WHERE media_id=?",temp.id());
        db.update("UPDATE product_entry_confirmation SET expires_at=now()-interval '28 days' WHERE token=?",preview.token());
        clear();
        auth("single");
        var resumed=api.get(draft.task()).getData();
        assertEquals(f.productName(),resumed.form().productName());
        assertArrayEquals(out.toByteArray(),api.data(temp.id()).getBody());
        assertEquals(409,assertThrows(BusinessException.class,()->api.confirm(draft.task(),
            new Confirm(preview.token(),UUID.randomUUID()))).getCode());
        assertEquals(0,db.queryForObject("SELECT count(*) FROM rspu_master WHERE product_name=?",Integer.class,f.productName()));
        var saved=api.save(new Save(resumed.task(),resumed.revision(),null,null,null,resumed.form())).getData();
        assertTrue(db.queryForObject("SELECT expires_at>now()+interval '29 days' FROM entry_single_media WHERE media_id=?",
            Boolean.class,temp.id()));
        var id=commit(saved);
        var restored=api.original(id,null).getData().form();
        assertEquals(List.of(restored.variants().getLast().id()),restored.pictures().getFirst().targets());
        assertEquals(2,restored.variants().getFirst().quotes().size());
        assertEquals("工厂图纸",restored.variants().getFirst().source());
        assertEquals(1,publicCatalog.getProductDetail(id).getImages().size());
        commit(edit(id,"/variants/1","status","inactive"));
        var published=publicCatalog.getProductDetail(id);
        assertEquals(1,published.getVariants().size());
        assertTrue(published.getImages().isEmpty());
        var row=publicCatalog.listProducts(1,10,null,null,null,null,null,null,null,f.productName(),null,null)
            .getRows().getFirst();
        assertEquals(1,row.getVariantCount());
        assertEquals(2,api.original(id,null).getData().form().variants().size());
    }

    private void checkPrices(String id,String name,String variant,BigDecimal expected) {
        assertEquals(0,expected.compareTo(productQuery.getProductDetail(id).getRspu().getRetailPrice()));
        var detail=publicCatalog.getProductDetail(id);
        assertEquals(0,expected.compareTo(detail.getRetailPrice()));
        var published=detail.getVariants().stream().filter(v->v.getVariantId().equals(variant)).findFirst().orElseThrow();
        assertEquals(0,expected.compareTo(published.getRetailPrice()));
        var page=publicCatalog.listProducts(1,10,null,null,null,null,expected,expected,"price_asc",name,null,null);
        assertTrue(page.getRows().stream().anyMatch(r->id.equals(r.getRspuId()) && expected.compareTo(r.getRetailPrice())==0));
        assertEquals(0,expected.compareTo(productQuery.variantRetailPrices(List.of(variant),"full",null).get(variant)));
    }

    @Test void legacyPricingAndImageScopesSurviveSingleEdit() {
        String id=commit(save(form(true)));
        var original=api.original(id,null).getData().form();
        var first=original.variants().getFirst();
        var other=original.variants().getLast();
        db.update("UPDATE rspu_master SET derived_pricing=false, retail_price=1888 WHERE rspu_id=?",id);
        db.update("UPDATE rspu_variant SET retail_price=1666 WHERE variant_id=?",first.id());
        db.update("UPDATE rspu_variant SET status=NULL WHERE variant_id=?",other.id());
        String legacy="IMG-"+UUID.randomUUID();
        db.update("""
            INSERT INTO image_assets(image_id,rspu_id,variant_id,image_type,storage_path,is_primary)
            VALUES(?,?,?,'detail',?,true)
            """,legacy,id,other.id(),legacy+".png");
        var change=edit(id,"/variants/0/quotes/0","price",455);
        assertTrue(api.preview(change.task(),1).getData().salePrices().isEmpty());
        commit(change);
        var detail=publicCatalog.getProductDetail(id);
        assertEquals(1888,detail.getRetailPrice().intValueExact());
        assertEquals(2,detail.getVariants().size());
        assertEquals(other.id(),detail.getImages().getFirst().getVariantId());
        assertEquals(List.of(other.id()),detail.getImages().getFirst().getVariantIds());
        var prices=productQuery.variantRetailPrices(List.of(first.id(),other.id()),"full",null);
        assertEquals(1666,prices.get(first.id()).intValueExact());
        assertEquals(1888,prices.get(other.id()).intValueExact());
        commit(edit(id,"/variants/1","status","inactive"));
        assertTrue(publicCatalog.getProductDetail(id).getImages().isEmpty());
        var row=publicCatalog.listProducts(1,10,null,null,null,null,null,null,null,original.productName(),null,null)
            .getRows().getFirst();
        assertNull(row.getPrimaryImageUrl());
        assertEquals(1,row.getVariantCount());
        assertEquals(1888,row.getRetailPrice().intValueExact());
    }

    @Test void selectedQuoteAndOrderSnapshotRemainDistinctFromCatalogMinimum() {
        var f=form(true);
        var draft=save(f);
        var initial=api.preview(draft.task(),1).getData().salePrices().get("new-实木");
        var id=commit(draft);
        var variant=api.original(id,null).getData().form().variants().getFirst();
        var supply=variant.quotes().getFirst().id();
        checkPrices(id,f.productName(),variant.id(),initial);
        var request=new SchemeCreateRequest();
        request.setSchemeName("单品对价"+UUID.randomUUID());
        var item=new SchemeItemRequest();
        item.setRspuId(id);
        item.setRskuId(supply);
        item.setQuantity(2);
        request.setItems(List.of(item));
        var scheme=schemes.createScheme(request).getSchemeId();
        var create=new OrderCreateRequest();
        create.setSchemeId(scheme);
        var first=orders.create(create);
        assertEquals(0,initial.compareTo(first.getItems().getFirst().getListPrice()));
        var change=edit(id,"/variants/0/quotes/0","price",new BigDecimal("510.75"));
        var adjusted=api.preview(change.task(),1).getData().salePrices().get(supply);
        commit(change);
        checkPrices(id,f.productName(),variant.id(),initial);
        var regenerated=schemes.generateQuote(scheme,QuoteService.MODE_SALE);
        var selected=regenerated.getItems().getFirst();
        assertEquals(0,adjusted.compareTo(selected.getSalePrice()));
        assertNull(selected.getFactoryPrice());
        assertEquals(0,adjusted.multiply(BigDecimal.TWO).compareTo(selected.getSubtotal()));
        assertEquals(0,new BigDecimal("420").compareTo(regenerated.getPriceChanges().getFirst().getOldPrice()));
        assertEquals(0,initial.compareTo(orders.detail(first.getOrderId()).getItems().getFirst().getListPrice()));
        assertEquals(0,adjusted.compareTo(orders.create(create).getItems().getFirst().getListPrice()));
        var lower=edit(id,"/variants/0/quotes/0","price",new BigDecimal("380.15"));
        var minimum=api.preview(lower.task(),1).getData().salePrices().get(supply);
        commit(lower);
        checkPrices(id,f.productName(),variant.id(),minimum);
    }
    @Autowired org.springframework.transaction.PlatformTransactionManager tx;

    // 仅显式提供本地样本目录才运行。文件只读，含税口径、等级及工厂是测试条件。
    @org.junit.jupiter.api.TestFactory
    List<org.junit.jupiter.api.DynamicTest> sampleBooks() {
        String root=System.getProperty("entry.samples");
        if (root==null) return List.of();
        var books=List.of(
            new SingleEntryBookChecks("目居","2025-7-3-MUJU产品清单/餐桌.xlsx",4,0,1,2,5,"cm","DT",2600),
            new SingleEntryBookChecks("沃高","沃高茶家具（2026年报价表）3月5日/实木茶桌.xlsx",4,1,3,4,7,"mm","TB",2600),
            new SingleEntryBookChecks("亿尚","亿尚软体报价/2025办公休闲沙发.xlsx",3,2,1,3,8,"mm","SF",620));
        return books.stream().map(book->org.junit.jupiter.api.DynamicTest.dynamicTest(book.supplier(),
            ()->book.verify(java.nio.file.Path.of(root),this::sample))).toList();
    }

    void sample(SingleEntryBookChecks.Sample sample) {
        var tree=json.<com.fasterxml.jackson.databind.node.ObjectNode>valueToTree(form(true));
        tree.put("categoryCode",sample.category()).put("productName",sample.title());
        ((com.fasterxml.jackson.databind.node.ArrayNode)tree.get("variants")).remove(1);
        var v=(com.fasterxml.jackson.databind.node.ObjectNode)tree.at("/variants/0");
        var normalized=java.text.Normalizer.normalize(sample.raw(),java.text.Normalizer.Form.NFKC)
            .replaceAll("H|[(][0-9]+[)]","").replaceAll("[*xX]","×").strip();
        v.put("source",sample.source()).put("unit",sample.unit()).put("size",normalized);
        ((com.fasterxml.jackson.databind.node.ArrayNode)v.get("quotes")).remove(1);
        ((com.fasterxml.jackson.databind.node.ObjectNode)v.at("/quotes/0")).put("price",sample.amount());
        var data=sample.picture();
        var bytes=data.getData();
        new org.springframework.transaction.support.TransactionTemplate(tx).executeWithoutResult(status->{
            status.setRollbackOnly();
            var f=json.convertValue(tree,SingleEntry.class);
            var image=new MockMultipartFile("file","样本."+data.suggestFileExtension(),data.getMimeType(),bytes);
            SingleEntryMedia.Temp temp;
            try { temp=api.upload(image).getData(); } catch(java.io.IOException ex) { throw new java.io.UncheckedIOException(ex); }
            f.pictures().add(new Picture(temp.id().toString(),"style",List.of(),true));
            var draft=save(f);
            var plan=api.preview(draft.task(),1).getData();
            var id=api.confirm(draft.task(),new Confirm(plan.token(),UUID.randomUUID())).getData();
            var result=api.original(id,null).getData().form().variants().getFirst();
            assertTrue(sample.amount().compareTo(result.quotes().getFirst().price())==0);
            assertEquals(sample.source(),result.source());
            var mm=db.queryForObject("""
                SELECT (dimensions->>'w')::int,(dimensions->>'d')::int,(dimensions->>'h')::int
                FROM rspu_variant WHERE rspu_id=? AND dimensions->>'unit'='mm'
                """,(r,i)->List.of(r.getInt(1),r.getInt(2),r.getInt(3)),id);
            assertEquals(sample.mm(),mm);
            assertEquals(com.rsdp.util.ContentHashes.sha256Hex(bytes),db.queryForObject(
                "SELECT a.content_hash FROM image_assets a JOIN product_image_binding b USING(image_id) WHERE b.rspu_id=? AND b.is_primary",String.class,id));
            checkPrices(id,f.productName().strip(),result.id(),plan.salePrices().get("new-实木"));
        });
    }

    @Autowired EmbeddingService embedding;

    @Test void searchAndEntryReuseOnlySuccessfulVectors() throws Exception {
        var output=Map.of("output",Map.of("embeddings",List.of(Map.of("embedding",Collections.nCopies(1024,0.03125)))));
        models.stubFor(post(urlEqualTo("/embed")).willReturn(okJson(json.writeValueAsString(output))));
        int before=models.findAll(postRequestedFor(urlEqualTo("/embed"))).size();
        var bytes=new ByteArrayOutputStream();
        var image=new java.awt.image.BufferedImage(84,84,1);
        javax.imageio.ImageIO.write(image,"png",bytes);
        var first=embedding.embedImage(new java.io.ByteArrayInputStream(bytes.toByteArray()));
        first[0]=0;
        var second=embedding.forEntry(new java.io.ByteArrayInputStream(bytes.toByteArray()));
        assertEquals(0.03125f,second.vector()[0]);
        models.verify(before+1,postRequestedFor(urlEqualTo("/embed")));
    }

    @Test void croppedImageAndCachedAdvice() throws Exception {
        var out=new ByteArrayOutputStream();
        var image=new java.awt.image.BufferedImage(160,120,1);
        image.setRGB(1,1,new Random().nextInt());
        javax.imageio.ImageIO.write(image,"png",out);
        var temp=api.upload(new MockMultipartFile("file","来源.png","image/png",out.toByteArray())).getData();
        var crop=api.crop(temp.id(),new com.rsdp.dto.ProductBoundingBox(0,0,.5,1)).getData();
        assertEquals(80,crop.width());
        auth("other");
        assertThrows(BusinessException.class,()->api.data(crop.id()));
        auth("single");
        String labels=json.writeValueAsString(Map.of("style","中古风","sixDimTags",Map.of("A",List.of("FS-一字型"))));
        models.stubFor(post(urlEqualTo("/chat/completions")).willReturn(okJson(json.writeValueAsString(Map.of(
            "choices",List.of(Map.of("message",Map.of("role","assistant","content",labels))))))));
        var advice=api.suggest(temp.id(),"FS",null).getData();
        int count=models.findAll(postRequestedFor(urlEqualTo("/chat/completions"))).size();
        assertTrue(count>0);
        assertEquals(json.writeValueAsString(advice),json.writeValueAsString(api.suggest(temp.id(),"FS",null).getData()));
        assertEquals("MC",json.valueToTree(advice).path("suggestedStyle").asText());
        assertFalse(json.valueToTree(advice).path("sixDimSuggestions").has("A"));
        // 即使有缓存也不能在模拟模式下复用表单建议。
        org.springframework.test.util.ReflectionTestUtils.setField(vision,"mockEnabled",true);
        try {
            assertThrows(BusinessException.class,()->api.suggest(temp.id(),"FS",null));
            assertThrows(BusinessException.class,()->api.suggest(crop.id(),"FS",null));
        } finally {
            org.springframework.test.util.ReflectionTestUtils.setField(vision,"mockEnabled",false);
        }
        models.verify(count,postRequestedFor(urlEqualTo("/chat/completions")));
    }

    private Picture uploadTestImage(String role,List<String> targets) throws Exception {
        var out=new ByteArrayOutputStream();
        var image=new java.awt.image.BufferedImage(78,73,1);
        image.setRGB(3,3,new Random().nextInt());
        javax.imageio.ImageIO.write(image,"png",out);
        var temp=api.upload(new MockMultipartFile("file","单品测试.png","image/png",out.toByteArray())).getData();
        return new Picture(temp.id().toString(),role,targets,true);
    }

    @Test void disabledFactoryBetweenPreviewAndConfirmRejectsPricesButNotUnrelatedEdits() {
        var existing=commit(save(form(true)));
        var t=save(form(true));
        var token=api.preview(t.task(),1).getData().token();
        try {
            db.update("UPDATE factory_master SET status='inactive' WHERE factory_code='T011'");
            assertThrows(BusinessException.class,()->api.confirm(t.task(),new Confirm(token,token)));
            assertEquals(0,db.queryForObject("SELECT count(*) FROM rspu_master WHERE product_name=?",Integer.class,t.form().productName()));
            var change=edit(existing,"/variants/0/quotes/0","price",999);
            assertThrows(BusinessException.class,()->api.preview(change.task(),1));
            commit(edit(existing,"","productName","只改名"+UUID.randomUUID()));
        } finally {
            db.update("UPDATE factory_master SET status='active' WHERE factory_code='T011'");
        }
        assertNotNull(api.preview(t.task(),1).getData().token());
    }

    @Test void auxiliaryOnlyChangeKeepsExistingBodyAndEvidenceUntilExplicitClear() {
        var id=commit(save(form(false)));
        String sql="SELECT size_text,dimensions::text FROM rspu_variant WHERE variant_id=?";
        var variant=api.original(id,null).getData().form().variants().getFirst().id();
        var before=db.queryForMap(sql,variant);
        var task=edit(id,"/variants/0","size","座高 45；包装 190×90×100");
        var preview=api.preview(task.task(),1).getData();
        assertTrue(preview.warnings().stream().anyMatch(w->w.contains("保留原主体尺寸") && w.contains("1800")));
        api.confirm(task.task(),new Confirm(preview.token(),preview.token()));
        assertEquals(before,db.queryForMap(sql,variant));
        var restored=api.original(id,null).getData().form().variants().getFirst();
        assertTrue(restored.size().contains("1800") && restored.size().contains("座高 45"));
        assertEquals(450,db.queryForObject("SELECT (plan_evidence->-1->'measurements'->0->>'widthMm')::int FROM rspu_variant WHERE variant_id=?",Integer.class,variant));
        commit(edit(id,"/variants/0","size",""));
        assertNull(db.queryForMap(sql,variant).get("dimensions"));
    }

    @Test void restoreProductKeepsEarlierRemovedImagesDeleted() throws Exception {
        var f=form(false);
        f.pictures().add(uploadTestImage("variant",List.of("new-b")));
        f.pictures().add(uploadTestImage("style",List.of()));
        String id=commit(save(f));
        var cover=api.original(id,null).getData().form().pictures().getLast();
        commit(edit(id,"","pictures",List.of(cover)));
        productQuery.deleteProduct(id);
        productQuery.restoreProduct(id);
        assertEquals(List.of(cover),api.original(id,null).getData().form().pictures());
        assertEquals(1,publicCatalog.getProductDetail(id).getImages().size());
    }

    @Test void preflightRejectsDuplicatesAgainstExistingAndEditedVariants() {
        var id=commit(save(form(false)));
        var o=api.original(id,null).getData();
        var tree=json.valueToTree(o.form());
        var copy=(com.fasterxml.jackson.databind.node.ObjectNode)tree.at("/variants/0").deepCopy();
        copy.put("id","new-copy").put("name","同规格不同名").put("size","1800×800×900").put("unit","mm");
        ((com.fasterxml.jackson.databind.node.ArrayNode)tree.at("/variants")).add(copy);
        var task=api.save(new Save(null,0,id,o.version(),null,json.convertValue(tree,SingleEntry.class))).getData();
        assertTrue(assertThrows(BusinessException.class,()->api.preview(task.task(),1)).getMessage().contains("规格重复"));
        var changed=edit(id,"/variants/0","size","210×85×90");
        assertThrows(BusinessException.class,()->api.preview(changed.task(),1));
        assertEquals(2,api.original(id,null).getData().form().variants().size());
    }

    @Test void explicitWarrantyClearIsDistinctFromOmittedPatch() {
        var id=commit(save(form(false)));
        commit(edit(id,"","warrantyYears",3));
        commit(edit(id,"","productName","保修测试"+UUID.randomUUID()));
        assertEquals(3,api.original(id,null).getData().form().warrantyYears());
        commit(edit(id,"","warrantyYears",null));
        var actual=api.original(id,null).getData().form();
        assertNull(actual.warrantyYears());
        assertTrue(actual.protectedFields().contains("/warrantyYears"));
    }

    @Test void inactiveBindingCannotRemainPublicListCover() throws Exception {
        var f=form(false);
        f.pictures().add(uploadTestImage("variant",List.of("new-b")));
        var id=commit(save(f));
        // 模拟 Excel 从规格图提升款式封面，资源本身无旧 variant_id。
        db.update("UPDATE image_assets SET is_primary=true WHERE rspu_id=?",id);
        assertNotNull(publicCatalog.listProducts(1,10,null,null,null,null,null,null,null,f.productName(),null,null)
            .getRows().getFirst().getPrimaryImageUrl());
        commit(edit(id,"/variants/1","status","inactive"));
        assertTrue(publicCatalog.getProductDetail(id).getImages().isEmpty());
        var row=publicCatalog.listProducts(1,10,null,null,null,null,null,null,null,f.productName(),null,null).getRows().getFirst();
        assertNull(row.getPrimaryImageUrl());
    }

    @Test void sharedExcelEvidenceUsesIndividualMillimetreSizes() {
        var id=commit(save(form(false)));
        db.update("""
            UPDATE rspu_variant SET plan_evidence=jsonb_build_array(jsonb_build_object(
            'batch','sample','row',4,'dimensions','180×80×90；210×85×90','unit','cm')) WHERE rspu_id=?
            """,id);
        var o=api.original(id,null).getData().form();
        assertEquals(List.of("1800×800×900 mm","2100×850×900 mm"),o.variants().stream().map(Variant::size).toList());
        assertTrue(o.variants().stream().allMatch(v->"mm".equals(v.unit())));
        commit(edit(id,"/variants/1","size","2200×850×900"));
        assertEquals(2,db.queryForObject("SELECT count(*) FROM rspu_variant WHERE rspu_id=? AND plan_evidence->0->>'batch'='sample'",Integer.class,id));
    }

    @Test void factoryLevelAppliesEvenBeforeFirstPrice() {
        db.update("INSERT INTO sys_user(user_id,username,password_hash) VALUES('single-factory','single-factory','disabled') ON CONFLICT DO NOTHING");
        db.update("INSERT INTO sys_user_role(user_id,role_id) SELECT 'single-factory',role_id FROM sys_role WHERE role_code='FACTORY_ADMIN' ON CONFLICT DO NOTHING");
        db.update("INSERT INTO sys_user_factory(user_id,factory_code) VALUES('single-factory','T011') ON CONFLICT DO NOTHING");
        auth("single-factory");
        var tree=json.<com.fasterxml.jackson.databind.node.ObjectNode>valueToTree(form(false));
        tree.put("productLevel","B");
        var t=api.save(new Save(null,0,null,null,"T011",json.convertValue(tree,SingleEntry.class))).getData();
        assertThrows(BusinessException.class,()->api.preview(t.task(),1));
        var id=commit(api.save(new Save(null,0,null,null,"T011",form(false))).getData());
        var original=api.original(id,"T011").getData();
        tree=json.valueToTree(original.form());
        tree.put("productLevel","B");
        var change=api.save(new Save(null,0,id,original.version(),"T011",json.convertValue(tree,SingleEntry.class))).getData();
        assertThrows(BusinessException.class,()->api.preview(change.task(),1));
        assertEquals("A",api.original(id,"T011").getData().form().productLevel());
    }

    private Map<String,Object> mediaStep(String id,ProductAiService.Action action) {
        var before=ai.preview(List.of(id)).getFirst();
        var item=new ProductAiService.Selection(id,(String)before.get("taskId"),(String)before.get("imageId"),(Long)before.get("revision"));
        var outcome=ai.execute(new ProductAiService.Command(action,List.of(item),false));
        assertEquals(1,outcome.processed(),outcome.toString());
        // 预览有数据归属校验，在已认证的测试线程轮询。
        org.awaitility.Awaitility.await().pollInSameThread().atMost(java.time.Duration.ofSeconds(10)).until(()->
            !Boolean.TRUE.equals(ai.preview(List.of(id)).getFirst().get("running")));
        return ai.preview(List.of(id)).getFirst();
    }

    @Test void simulationCreatesNoAdviceAndVectorOnlyDoesNotHideFailedVision() throws Exception {
        var f=form(false);
        f.pictures().add(uploadTestImage("style",List.of()));
        String id=commit(save(f));
        models.resetAll();
        org.springframework.test.util.ReflectionTestUtils.setField(vision,"mockEnabled",true);
        try {
            var failed=mediaStep(id,ProductAiService.Action.missing);
            assertEquals(true,failed.get("retryVision"));
            assertNull(failed.get("suggestionTaskId"));
            assertFalse(failed.containsKey("missingFields"));
            assertTrue(failed.get("errorMessage").toString().contains("模拟"));
            assertEquals(0,db.queryForObject("SELECT count(*) FROM ai_recognition WHERE rspu_id=?",Integer.class,id));
            models.verify(0,postRequestedFor(urlEqualTo("/chat/completions")));
        } finally {
            org.springframework.test.util.ReflectionTestUtils.setField(vision,"mockEnabled",false);
        }
        var output=Map.of("output",Map.of("embeddings",List.of(Map.of("embedding",Collections.nCopies(1024,0.03125)))));
        models.stubFor(post(urlEqualTo("/embed")).willReturn(okJson(json.writeValueAsString(output))));
        var vector=mediaStep(id,ProductAiService.Action.vector);
        assertEquals("done",vector.get("status"));
        assertEquals(true,vector.get("vectorReady"));
        assertEquals(true,vector.get("retryVision"));
        assertEquals(false,vector.get("retryVector"));
        var q=new AiReportQuery(null,null,null,id,null,null,null,"failed",1,10);
        assertEquals(List.of(id),ai.report(q).products().getRows());
        var labels=json.writeValueAsString(Map.of("style","中古风","colorPrimaryName","米白"));
        models.stubFor(post(urlEqualTo("/chat/completions")).willReturn(okJson(json.writeValueAsString(Map.of(
            "choices",List.of(Map.of("message",Map.of("role","assistant","content",labels))))))));
        var done=mediaStep(id,ProductAiService.Action.retry);
        assertEquals(true,done.get("visionReady"));
        assertEquals(false,done.get("vectorize"));
        assertEquals(false,done.get("failed"));
        assertTrue(ai.report(q).products().getRows().isEmpty());
        models.verify(1,postRequestedFor(urlEqualTo("/embed")));
        // 旧模拟数据沿用了真实模型名称。即使已经切回正式模式，预览、采纳、抽检均不可用。
        String task=(String)done.get("suggestionTaskId");
        assertTrue(((List<?>)done.get("missingFields")).contains("color"));
        var item=new ProductAiService.Selection(id,task,(String)done.get("imageId"),(Long)done.get("revision"),List.of("color"));
        org.springframework.test.util.ReflectionTestUtils.setField(reviews,"mock",true);
        try {
            assertEquals(true,ai.preview(List.of(id)).getFirst().get("reviewBlocked"));
            assertEquals(0,ai.execute(new ProductAiService.Command(ProductAiService.Action.fill,List.of(item),false)).processed());
        } finally {
            org.springframework.test.util.ReflectionTestUtils.setField(reviews,"mock",false);
        }
        db.update("""
            UPDATE ai_recognition SET model_name='qwen3-vl-plus',
              output_data='{"ocr":{"otherInfo":{"notes":"AI Mock 数据"}}}'::jsonb WHERE task_id=?
            """,task);
        assertNull(ai.preview(List.of(id)).getFirst().get("suggestionTaskId"));
        assertEquals(0,ai.execute(new ProductAiService.Command(ProductAiService.Action.fill,List.of(item),false)).processed());
        assertThrows(BusinessException.class,()->ai.feedback(new ProductAiService.Feedback(item,Map.of("A",ProductAiService.Verdict.correct))));
        assertEquals(0L,ai.report(q).summary().get("recognized"));
        assertNull(db.queryForObject("SELECT color_primary_name FROM rspu_master WHERE rspu_id=?",String.class,id));
    }

    @Test void vectorFailureSurvivesVisionAndRetryOnlySendsVector() throws Exception {
        var f=form(false);
        f.pictures().add(uploadTestImage("style",List.of()));
        String id=commit(save(f));
        models.resetAll();
        models.stubFor(post(urlEqualTo("/embed")).willReturn(aResponse().withStatus(400)));
        assertEquals(true,mediaStep(id,ProductAiService.Action.vector).get("retryVector"));
        var labels=json.writeValueAsString(Map.of("style","中古风","colorPrimaryName","棕色"));
        models.stubFor(post(urlEqualTo("/chat/completions")).willReturn(okJson(json.writeValueAsString(Map.of(
            "choices",List.of(Map.of("message",Map.of("role","assistant","content",labels))))))));
        var visual=mediaStep(id,ProductAiService.Action.missing);
        assertEquals(true,visual.get("retryVector"));
        assertEquals(false,visual.get("retryVision"));
        int requests=models.findAll(postRequestedFor(urlEqualTo("/chat/completions"))).size();
        var output=Map.of("output",Map.of("embeddings",List.of(Map.of("embedding",Collections.nCopies(1024,0.03125)))));
        models.stubFor(post(urlEqualTo("/embed")).willReturn(okJson(json.writeValueAsString(output))));
        var retry=mediaStep(id,ProductAiService.Action.retry);
        assertEquals(false,retry.get("failed"));
        assertEquals(true,retry.get("vectorReady"));
        assertEquals(visual.get("taskId"),retry.get("suggestionTaskId"));
        models.verify(requests,postRequestedFor(urlEqualTo("/chat/completions")));
    }

    @Test void vectorOnlyUsesWireMockOnceWithoutRewritingProductOrBinding() throws Exception {
        var output=Map.of("output",Map.of("embeddings",List.of(Map.of("embedding",Collections.nCopies(1024,0.03125)))));
        models.stubFor(post(urlEqualTo("/embed")).willReturn(okJson(json.writeValueAsString(output))));
        int before=models.findAll(postRequestedFor(urlEqualTo("/embed"))).size();
        var f=form(true);
        f.pictures().add(uploadTestImage("style",List.of()));
        String id=commit(save(f));
        var original=api.original(id,null).getData();
        var task=edit(id,"","vectorize",true);
        assertTrue(api.preview(task.task(),1).getData().salePrices().isEmpty());
        assertEquals(id,commit(task));
        org.awaitility.Awaitility.await().atMost(java.time.Duration.ofSeconds(10)).until(()->db.queryForObject("""
            SELECT count(*) FROM async_task WHERE task_type='entry_media' AND input_data->>'rspuId'=? AND status='done'
            """,Integer.class,id)==1);
        assertEquals(original.version(),api.original(id,null).getData().version());
        assertEquals(id,commit(edit(id,"","vectorize",true)));
        models.verify(before+1,postRequestedFor(urlEqualTo("/embed")));
        assertEquals(1,db.queryForObject("SELECT count(*) FROM async_task WHERE input_data->>'rspuId'=?",Integer.class,id));
        var noCover=edit(commit(save(form(false))),"","vectorize",true);
        assertThrows(BusinessException.class,()->api.preview(noCover.task(),1));
    }
}
