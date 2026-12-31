package com.rsdp.service.entry;

import com.rsdp.service.ai.AiCallScope;
import com.rsdp.service.ai.VisionService;
import com.rsdp.service.system.AuditLogService;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.rsdp.dto.ProductBoundingBox;
import com.rsdp.dto.request.SingleEntry;
import com.rsdp.dto.request.SingleEntry.Picture;
import com.rsdp.entity.ImageAssets;
import com.rsdp.exception.BusinessException;
import com.rsdp.mapper.ImageAssetsMapper;
import com.rsdp.security.SecurityOperatorContext;
import com.rsdp.service.storage.StorageService;
import com.rsdp.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;
import javax.imageio.ImageIO;
import java.io.*;
import java.util.*;
import static com.rsdp.service.entry.SingleEntryService.owner;

@Service
@RequiredArgsConstructor
public class SingleEntryMedia {
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final ImageUploadValidator validator;
    private final ProductEntryLedger ledger;
    private final EntryMediaProcessor processor;
    private final VisionService vision;
    private final StorageService storage;
    private final ImageAssetsMapper images;
    private final AuditLogService audit;
    private final PdfEntryAccess pdf;

    public record Temp(UUID id,int width,int height,String hash) {}
    public record Data(String type,byte[] bytes,String hash,String locator,String pdfTask) {}

    /** 草稿保存时同步顺延有效期。只回收临时数据。 */
    @Scheduled(cron="0 17 3 * * *")
    public void expire() {
        db.update("DELETE FROM entry_single_media WHERE expires_at<now()");
    }

    /** 暂存原图，通过实际文件头判断图片类型及像素。 */
    public Temp upload(MultipartFile file) throws IOException {
        validator.validate(file,10L*1024*1024);
        return store(file.getBytes(),json.createObjectNode().put("file",file.getOriginalFilename()));
    }

    Temp store(byte[] bytes,ObjectNode locator) throws IOException {
        try (var stream=ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
            var readers=ImageIO.getImageReaders(stream);
            if (!readers.hasNext()) throw new BusinessException("无法读取图片，请改用 JPEG 或 PNG");
            var reader=readers.next();
            try {
                reader.setInput(stream);
                int w=reader.getWidth(0), h=reader.getHeight(0);
                String type="image/"+reader.getFormatName().toLowerCase(Locale.ROOT);
                if (!Set.of("image/jpeg","image/png","image/webp").contains(type) || (long)w*h>32000000)
                    throw new BusinessException("请使用不超过 3200 万像素的 JPEG、PNG 或 WebP");
                var id=UUID.randomUUID();
                String hash=ContentHashes.sha256Hex(bytes);
                db.update("""
                    INSERT INTO entry_single_media(media_id,owner_id,content_hash,content_type,pixels,locator)
                    VALUES(?,?,?,?,?,?::jsonb)
                    """,id,owner(),hash,type,bytes,locator.put("width",w).put("height",h).toString());
                return new Temp(id,w,h,hash);
            } finally { reader.dispose(); }
        }
    }

    /** 图片只允许上传账号预览。 */
    public Data data(UUID id) {
        var data=db.query("SELECT *,locator->>'pdfTask' AS pdf_task FROM entry_single_media WHERE media_id=? AND owner_id=? AND expires_at>now()",
            (r,i)->new Data(r.getString("content_type"),r.getBytes("pixels"),r.getString("content_hash"),r.getString("locator"),r.getString("pdf_task")),
            id,owner()).stream().findFirst().orElseThrow(()->new BusinessException(404,"临时图片已过期或无权访问"));
        if (data.pdfTask()!=null) pdf.read(data.pdfTask());
        return data;
    }

    /** 保留来源、相对框和原始尺寸。 */
    public Temp crop(UUID id,ProductBoundingBox box) throws IOException {
        if (!box.isValid()) throw new BusinessException("请核对裁剪边界");
        var input=data(id);
        if (json.readTree(input.locator()).has("pdfTask")) throw new BusinessException("请回画册调整原图选框");
        var original=ImageIO.read(new ByteArrayInputStream(input.bytes));
        var locator=json.createObjectNode().put("parent",id.toString()).put("hash",input.hash);
        locator.set("original",json.readTree(input.locator));
        locator.set("box",json.valueToTree(box));
        return store(ImageCropper.cropToJpeg(original,box,0.94f),locator);
    }

    /** 只生成建议。同一账号、图片、品类和类型串行复用，绝不创建商品。 */
    @Transactional
    public ObjectNode suggest(UUID id,String category,String type) {
        var data=data(id);
        vision.requireProductModel();
        // 来源只取已验证权限的服务端裁图记录，定位、分类、识别共享同一画册预算。
        String batch=data.pdfTask();
        try (var scope=AiCallScope.source(id.toString(),null,batch,batch==null?"single_entry":"pdf_entry",category)) {
            return suggestImage(id,data,category,type);
        }
    }

    private ObjectNode suggestImage(UUID id,Data data,String category,String type) {
        String context=Objects.toString(category,"")+"/"+Objects.toString(type,"");
        db.queryForList("SELECT pg_advisory_xact_lock(hashtext(?))",owner()+data.hash);
        for (var cipher:db.queryForList("""
            SELECT suggestion_cipher FROM entry_single_media
            WHERE owner_id=? AND content_hash=? AND expires_at>now() AND suggestion_cipher IS NOT NULL
            """,String.class,owner(),data.hash)) {
            var cached=ledger.open(cipher,ObjectNode.class);
            if (!vision.suggestionVersion().equals(cached.path("model").asText())) continue;
            String filled=cached.path("categoryCode").asText()+"/"+cached.path("suggestedType").asText("");
            if (context.equals(cached.path("context").asText()) || context.equals(filled)) return cached;
        }
        if (category==null || category.isBlank()) category=vision.classifyCategory(new ByteArrayInputStream(data.bytes));
        if (category==null || category.isBlank()) throw new BusinessException("未识别品类，请手工选择");
        var result=json.createObjectNode().put("context",context).put("model",vision.suggestionVersion());
        if (type!=null && !type.isBlank()) result.put("suggestedType",type);
        processor.analyze(id.toString(),category,type,1,data.bytes,result);
        if (result.hasNonNull("color")) result.set("colorPrimaryName",result.get("color"));
        // 原始追溯候选不得成为单品表单的可填值。
        var suggestions=result.withObject("/sixDimSuggestions");
        var keys=suggestions.fieldNames();
        while (keys.hasNext()) {
            String level=result.path("sixDimCertainty").path(keys.next()).asText();
            if (!"clear".equals(level) && !"inferred".equals(level)) keys.remove();
        }
        db.update("UPDATE entry_single_media SET suggestion_cipher=? WHERE media_id=?",ledger.seal(result),id);
        return result;
    }

    List<Picture> original(String target) {
        return db.query("""
            SELECT a.image_id,b.binding_id,b.role,CASE WHEN b.binding_id IS NULL THEN a.variant_id ELSE b.variant_id END AS variant_id,coalesce(b.is_primary,a.is_primary) AS main
            FROM image_assets a LEFT JOIN product_image_binding b ON a.image_id=b.image_id AND a.rspu_id=b.rspu_id
            WHERE a.rspu_id=? AND a.deleted_at IS NULL AND a.rsku_id IS NULL ORDER BY a.display_order,a.image_id,b.binding_id
            """,(r,i)->new Picture(r.getString("image_id")+":"+Objects.toString(r.getString("binding_id"),""),
                Objects.toString(r.getString("role"),r.getString("variant_id")==null?"style":"variant"),r.getString("variant_id")==null?List.of():List.of(r.getString("variant_id")),
                r.getBoolean("main")),target);
    }

    private UUID temp(String key) {
        try { return UUID.fromString(key); }
        catch (Exception e) { throw new BusinessException("图片不属于本商品"); }
    }

    void retain(SingleEntry f) { retain(f,null); }

    void retain(SingleEntry f,String pdfTask) {
        for (var p:f.pictures()) if (!p.id().contains(":") && db.update("""
            UPDATE entry_single_media SET expires_at=now()+interval '30 days'
            WHERE media_id=? AND owner_id=? AND expires_at>now()
              AND (locator->>'pdfTask' IS NULL OR locator->>'pdfTask'=?)
            """,temp(p.id()),owner(),pdfTask)!=1) throw new BusinessException("临时图片已过期或无权使用");
    }

    private static List<String> targets(Picture p) { return p.targets().isEmpty()?List.of(""):p.targets(); }

    void validate(SingleEntry f,SingleEntry base) {
        Set<String> ids=new HashSet<>(), primary=new HashSet<>(), hashes=new HashSet<>();
        var original=base==null?List.<Picture>of():base.pictures();
        var links=new HashSet<List<String>>();
        var allowed=f.variants().stream().map(SingleEntry.Variant::id).toList();
        for (var p:f.pictures()) {
            if (!ids.add(p.id()) || !Set.of("style","variant","module","bundle","scene","dimension","factory","detail").contains(p.role())
                    || !allowed.containsAll(p.targets()) || p.targets().size()!=new HashSet<>(p.targets()).size())
                throw new BusinessException("请核对图片用途和适用规格");
            for (String key:targets(p)) if (!links.add(List.of(p.id().split(":")[0],key,p.role())))
                throw new BusinessException("同一图片的用途和适用范围重复");
            if (p.primary()) for (String key:targets(p)) if (!primary.add(key))
                throw new BusinessException("同一范围只能选一张主图");
            if (original.stream().noneMatch(o->o.id().equals(p.id()))) {
                var input=data(temp(p.id()));
                if (!hashes.add(input.hash) || images.selectByContentHash(input.hash)!=null)
                    throw new BusinessException("图片已存在，请核对或移除重复图片");
            }
        }
    }

    String create(String target,Data data,UUID draft) {
        return create(target,data,draft,ImageDimensions.read(data.bytes),false,null);
    }

    // 已校验像素尺寸的来源无需为正式存储再次解码整张原图。
    String create(String target,Data data,UUID draft,int[] dims,boolean primary,Integer order) {
        String id=IdGenerator.imageId();
        String ext=data.type.substring(6);
        String path;
        try {
            path=storage.store(new ByteArrayInputStream(data.bytes),"images/"+id+"."+ext,data.bytes.length,data.type);
        } catch(IOException ex) { throw new BusinessException("保存图片失败",ex); }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            /** 回滚不保留本次分配的正式文件。 */
            @Override public void afterCompletion(int status) {
                if (status==STATUS_ROLLED_BACK) try { storage.delete(path); } catch (IOException e) { throw new UncheckedIOException(e); }
            }
        });
        var asset=new ImageAssets();
        asset.setImageId(id);
        asset.setRspuId(target);
        asset.setContentHash(data.hash);
        asset.setImageType("detail");
        asset.setStoragePath(path);
        asset.setFormat(ext);
        asset.setFileSize((long)data.bytes.length);
        if (dims!=null) { asset.setWidth(dims[0]); asset.setHeight(dims[1]); }
        asset.setUploadedBy(SecurityOperatorContext.currentUsername());
        asset.setPrimary(primary);
        asset.setDisplayOrder(order);
        images.insert(asset);
        db.update("INSERT INTO image_occurrence VALUES(?,?,?,?::jsonb)",UUID.randomUUID(),draft,id,data.locator);
        audit.logCreate("image_assets",id,asset,SecurityOperatorContext.currentUsername());
        return id;
    }

    void apply(SingleEntryService.Task task,String target,Map<String,String> variants,UUID draft) {
        var base=task.original().form();
        var before=base==null?List.<Picture>of():base.pictures();
        var after=task.form().pictures();
        if (before.equals(after)) return;
        var touched=new HashSet<String>();
        for (var p:before) if (!after.contains(p)) {
            var pair=p.id().split(":",-1);
            touched.add(pair[0]);
            if (!pair[1].isEmpty()) db.update("DELETE FROM product_image_binding WHERE binding_id=? AND rspu_id=?",UUID.fromString(pair[1]),target);
            if (p.primary() && p.targets().isEmpty())
                db.update("UPDATE image_assets SET is_primary=false WHERE image_id=?",pair[0]);
        }
        var order=new LinkedHashSet<String>();
        for (var p:after) {
            String image=p.id().contains(":")?p.id().split(":")[0]:create(target,data(temp(p.id())),draft);
            order.add(image);
            if (before.contains(p)) continue;
            if (p.id().endsWith(":"))
                db.update("UPDATE image_assets SET variant_id=NULL,is_primary=false WHERE image_id=? AND rspu_id=?",image,target);
            for (String key:targets(p)) db.update("""
                INSERT INTO product_image_binding(binding_id,image_id,rspu_id,variant_id,role,is_primary)
                VALUES(?,?,?,?,?,?)
                """,UUID.randomUUID(),image,target,variants.get(key),p.role(),p.primary());
            if (p.primary() && p.targets().isEmpty())
                db.update("UPDATE image_assets SET is_primary=(image_id=?) WHERE rspu_id=? AND (is_primary OR image_id=?)",image,target,image);
        }
        int position=0;
        for (String id:order) {
            db.update("UPDATE image_assets SET display_order=? WHERE image_id=? AND rspu_id=? AND display_order IS DISTINCT FROM ?",
                position,id,target,position);
            position++;
        }
        for (var id:touched) db.update("""
            UPDATE image_assets SET deleted_at=now(),is_primary=false WHERE image_id=? AND rspu_id=?
            AND NOT EXISTS(SELECT FROM product_image_binding WHERE image_id=?)
            """,id,target,id);
        audit.logUpdate("rspu_master",target,Map.of("images",before),Map.of("images",after),SecurityOperatorContext.currentUsername());
    }
}
