package com.rsdp.service.entry;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.dto.request.EntrySupplementRequest;
import com.rsdp.dto.response.EntrySupplementResult;
import com.rsdp.dto.response.EntrySupplementTarget;
import com.rsdp.exception.BusinessException;
import com.rsdp.mapper.ImageAssetsMapper;
import com.rsdp.security.SecurityOperatorContext;
import com.rsdp.security.datascope.DataScope;
import com.rsdp.security.datascope.DataScopeContext;
import com.rsdp.service.product.ProductImageUpload;
import com.rsdp.service.system.AuditLogService;
import com.rsdp.util.ContentHashes;
import com.rsdp.util.ImageUploadValidator;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static com.rsdp.security.SecurityOperatorContext.currentUserId;

/** 以已入库的草稿为授权边界。上传、画册来源共用一条追加路径，不重放建档流程。 */
@Service
@RequiredArgsConstructor
public class EntrySupplementService {
    private static final Set<String> ROLES=Set.of("style","scene","detail","dimension","factory");
    private final ProductEntryService entries;
    private final ProductEntryLedger ledger;
    private final PdfEntrySources pdf;
    private final PdfEntryAccess access;
    private final EntryBook books;
    private final SingleEntryMedia media;
    private final ImageAssetsMapper images;
    private final ImageUploadValidator validator;
    private final DataScopeContext scope;
    private final AuditLogService audit;
    private final JdbcTemplate db;
    private final ObjectMapper json;

    /** 每款返回一个已完成组，避免多行复用同一商品时产生多个相同匹配。 */
    public List<EntrySupplementTarget> targets(String id) {
        var batch=entries.source(id,false);
        var factories=scope.currentDataScope()==DataScope.FACTORY_LIST ? scope.currentFactoryCodes() : List.<String>of();
        return db.query("""
            WITH done AS (
                SELECT DISTINCT ON (d.target_id) d.draft_id,d.target_id,d.source_rows,t.factory_code
                FROM product_entry_task t JOIN product_entry_draft d USING(task_id)
                WHERE t.task_id=? AND t.excel_batch_id=t.task_id AND t.owner_id=? AND t.factory_code=?
                    AND t.source_kind='excel' AND d.state='done'
                ORDER BY d.target_id,d.source_rows
            )
            SELECT d.draft_id,p.rspu_id,coalesce(p.product_name,''),coalesce(p.rspu_code,''),
                ARRAY(SELECT DISTINCT r.source_product_code FROM supplier_product_ref r
                    WHERE r.rspu_id=p.rspu_id AND r.factory_code=d.factory_code ORDER BY r.source_product_code),
                (SELECT i.image_id FROM image_assets i WHERE i.rspu_id=p.rspu_id AND i.deleted_at IS NULL
                    AND i.is_primary AND i.rsku_id IS NULL ORDER BY i.image_id LIMIT 1),
                ARRAY(SELECT DISTINCT i.content_hash FROM image_assets i WHERE i.rspu_id=p.rspu_id
                    AND i.deleted_at IS NULL AND i.content_hash IS NOT NULL ORDER BY i.content_hash)
            FROM done d JOIN rspu_master p ON p.rspu_id=d.target_id
            JOIN rspu_factory_mapping m ON m.rspu_id=p.rspu_id AND m.factory_code=d.factory_code AND m.status='active'
            WHERE p.deleted_at IS NULL AND (? OR (p.owner_type='FACTORY' AND p.owner_verified AND p.owner_factory_code=ANY(?)))
            ORDER BY d.source_rows
            """,(r,i)->new EntrySupplementTarget(r.getObject(1,UUID.class),r.getString(2),r.getString(3),r.getString(4),
                List.of((String[])r.getArray(5).getArray()),r.getString(6),List.of((String[])r.getArray(7).getArray())),
            id,currentUserId(),batch.getFactoryCode(),SecurityOperatorContext.isPlatformStaff(),factories.toArray(String[]::new));
    }

    /** 逐张校验本人来源和目标。商品锁内判重，重试或重复点击不新增绑定。 */
    @Transactional(rollbackFor=Exception.class)
    public EntrySupplementResult add(String id,EntrySupplementRequest request) throws IOException {
        if (!ROLES.contains(request.role())) throw new BusinessException("请明确补图用途");
        var file=request.file();
        boolean anyPdf=request.pdfTask()!=null || request.page()!=null || request.asset()!=null;
        if (file!=null && anyPdf || file==null && (request.pdfTask()==null || request.page()==null || request.asset()==null))
            throw new BusinessException("每次请选择一张上传图片或画册图片");

        // 与候选清单使用相同的工作表来源约束，仍按录入任务、工作表的顺序加锁。
        var factories=db.queryForList("""
            SELECT factory_code FROM product_entry_task
            WHERE task_id=? AND owner_id=? AND source_kind='excel' AND excel_batch_id=task_id
            FOR UPDATE
            """,String.class,id,currentUserId());
        if (factories.isEmpty()) throw new BusinessException(404,"录入任务不存在或无权访问");
        var batch=entries.source(id,true);
        if (batch.getFactoryCode()==null || !batch.getFactoryCode().equals(factories.getFirst()))
            throw new BusinessException(409,"任务与工作表的工厂不一致，请重新核对");
        if (ledger.active(id)!=null) throw new BusinessException(409,"正在执行入库，请稍后再补图");
        var locator=json.createObjectNode().put("batch",id).put("supplement",true).put("role",request.role());
        ProductImageUpload upload;
        String bookHash=null;
        if (file!=null) {
            validator.validate(file,10L*1024*1024);
            upload=ProductImageUpload.read(file);
            locator.put("file",file.getOriginalFilename());
        } else {
            var original=pdf.supplement(request.pdfTask(),request.page(),request.asset());
            var asset=original.asset();
            bookHash=original.bookHash();
            upload=new ProductImageUpload(original.bytes(),"png",asset.width(),asset.height());
            locator.put("pdfTask",request.pdfTask()).put("file",original.name()).put("fileHash",bookHash)
                .put("page",request.page()).set("source",json.valueToTree(asset));
        }
        String target=entries.editableTarget(batch,request.draft(),null);
        if (!target.equals(request.target())) throw new BusinessException(409,"商品已变化，请重新匹配");
        String hash=ContentHashes.sha256Hex(upload.bytes());
        images.lockUploadHash(hash);
        var existing=db.queryForList("""
            SELECT image_id FROM image_assets WHERE rspu_id=? AND content_hash=? AND deleted_at IS NULL
            ORDER BY image_id LIMIT 1
            """,String.class,target,hash);
        if (!existing.isEmpty()) return new EntrySupplementResult(existing.getFirst(),true);

        if (bookHash!=null) access.claimFactory(request.pdfTask(),bookHash,batch.getFactoryCode());
        books.checkSharedImage(hash,id);
        record Placement(int order,boolean primary) {}
        var placement=db.queryForObject("""
            SELECT coalesce(max(display_order),-1)+1,
                NOT coalesce(bool_or(is_primary),false)
                  AND NOT EXISTS(SELECT FROM product_image_binding WHERE rspu_id=? AND variant_id IS NULL AND is_primary)
            FROM image_assets WHERE rspu_id=? AND deleted_at IS NULL AND rsku_id IS NULL
            """,(r,i)->new Placement(r.getInt(1),r.getBoolean(2) && "style".equals(request.role())),target,target);
        var data=new SingleEntryMedia.Data("image/"+upload.format(),upload.bytes(),hash,locator.toString(),request.pdfTask());
        String image=media.create(target,data,request.draft(),new int[]{upload.width(),upload.height()},
            placement.primary(),placement.order());
        entries.bindImage(image,target,null,request.role(),placement.primary());
        db.update("UPDATE rspu_master SET updated_at=clock_timestamp() WHERE rspu_id=?",target);
        audit.logUpdate("rspu_master",target,null,Map.of("batch",id,"addedImage",image,"role",request.role(),"primary",placement.primary()),
            SecurityOperatorContext.currentUsername());
        return new EntrySupplementResult(image,false);
    }
}
