package com.rsdp.service.entry;

import com.rsdp.service.factory.SupplierIdentityResolutionService;
import com.rsdp.service.factory.SupplierProductRefService;
import com.rsdp.service.system.AuditLogService;

import com.rsdp.config.ExcelAiStandardFields;
import com.rsdp.dto.request.EntryTaskRequest;
import com.rsdp.dto.request.EntryTaskRequest.Specification;
import com.rsdp.dto.response.ExcelAiMappingResponse;
import com.rsdp.entity.ExcelImportBatch;
import com.rsdp.exception.BusinessException;
import com.rsdp.mapper.ExcelImportBatchMapper;
import com.rsdp.security.SecurityOperatorContext;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.util.*;

/** Excel 来源适配与确认。仅在持有单款写入事务时建立正式图片和规格关系。 */
@Service
@RequiredArgsConstructor
public class ProductEntryService {
    private final com.rsdp.mapper.RspuMapper products;
    private final com.rsdp.security.datascope.DataScopeHelper access;
    private final SupplierProductRefService productRefs;
    private final SupplierIdentityResolutionService identities;
    private final AuditLogService audit;
    private final org.springframework.transaction.PlatformTransactionManager transactions;
    private final EntryMedia media;
    private final EntryBook books;
    private final EntryBookText bookText;
    private final EntryRelations relations;
    private final EntryCollection collection;
    private final ProductEntryLedger ledger;
    private final EntryComposition composition;
    private final ExcelAiImportService excel;
    private final EntryHistory history;
    private final ExcelImportBatchMapper batches;
    private final JdbcTemplate db;
    private final ObjectMapper mapper;

    public record Task(String id, String fileName, long revision, List<com.rsdp.dto.response.PriceColumnInfo> prices, EntryTaskRequest form,
                       List<ProductEntryLedger.Draft> drafts, ProductEntryLedger.Receipt active, List<EntryHistory.Conflict> conflicts) {}
    public record Summary(UUID token, int products, int rows, String factory, int references, List<EntryReview> details) {
        /** 兼容此前不包含复用行的确认摘要。 */
        public Summary(UUID token,int products,int rows,String factory) {
            this(token,products,rows,factory,0,List.of());
        }
    }
    private record Frozen(long preview, Map<Integer,List<String>> images) {}

    private String owner() {
        String id = SecurityOperatorContext.currentUserId();
        if (id == null) throw new BusinessException(403,"登录已失效");
        return id;
    }

    /** 解析本地规则和表头，禁用自动模型调用。 */
    public ExcelAiMappingResponse upload(MultipartFile file, int sheet) {
        return upload(file,sheet,0);
    }

    /** 按物理表头区段生成独立映射，整本文件仍共享工厂。 */
    public ExcelAiMappingResponse upload(MultipartFile file, int sheet, int section) {
        owner();
        return completePreview(excel.previewMapping(file,sheet,true,section));
    }

    /** 切换工作表或区段时只接受本人可访问的来源，不接受客户端指定存储路径。 */
    public ExcelAiMappingResponse switchWorkbookSection(String batchId, int sheet, int section) {
        return completePreview(excel.previewStoredWorkbook(source(batchId,false),sheet,section));
    }

    private ExcelAiMappingResponse completePreview(ExcelAiMappingResponse response) {
        var batch = source(response.getBatchId(),false);
        var existing = db.queryForList("SELECT factory_code FROM entry_file_factory WHERE file_hash=?",
            String.class,batch.getEntryFileHash());
        if (!existing.isEmpty()) {
            excel.checkEntryFactory(existing.getFirst());
            if (batch.getFactoryCode()!=null && !batch.getFactoryCode().equals(existing.getFirst()))
                throw new BusinessException("工作表工厂与文件归属不一致，请检查原件");
            response.setSuggestedFactoryCode(existing.getFirst());
        }
        response.setStandardFields(ExcelAiStandardFields.MAPPABLE_FIELDS);
        return response;
    }

    private ExcelImportBatch source(String id, boolean lock) {
        var batch = lock ? batches.selectForUpdate(id) : batches.selectById(id);
        if (batch == null || !"entry_draft".equals(batch.getStatus()) || !owner().equals(batch.getCreatedBy()))
            throw new BusinessException(404,"录入来源不存在或无权访问");
        if (batch.getFactoryCode()!=null) excel.checkEntryFactory(batch.getFactoryCode());
        return batch;
    }

    private EntryTaskRequest read(String id) {
        var data = db.queryForList("SELECT settings_cipher FROM product_entry_task WHERE task_id=? AND owner_id=?",
            String.class,id,owner());
        if (data.isEmpty()) throw new BusinessException(404,"请先保存草稿");
        return ledger.open(data.getFirst(),EntryTaskRequest.class);
    }

    /** 查询本文件对应工厂可直接选择的单品供应，不返回成本。 */
    public List<Map<String,Object>> available(String id,String keyword) {
        var batch=source(id,false);
        excel.checkEntryFactory(batch.getFactoryCode());
        return composition.search(batch.getFactoryCode(),keyword);
    }

    /** 只为本人可访问的同厂联合来源列出明细与引用依据。 */
    public List<EntryRelations.Advice> suggestions(String id) {
        var batch=source(id,false);
        excel.checkEntryFactory(batch.getFactoryCode());
        return relations.suggest(batch);
    }

    /** 只返回当前本人任务的识别进度，详情按任务权限单独获取。 */
    public List<Map<String,Object>> analysis(String id) {
        source(id,false);
        return media.jobs(id);
    }

    /** 对照已保存的同厂联合草稿，不修改任何匹配决定。 */
    @Transactional
    public com.rsdp.dto.response.BookTextAdvice compareBook(String id,com.rsdp.dto.request.BookTextRequest request) {
        ledger.editable(id,owner(),request.revision());
        var batch=source(id,false);
        var form=read(id);
        if (!id.equals(form.settings().getBatchId()) || !Objects.equals(batch.getFactoryCode(),form.settings().getDefaultFactoryCode())
            || !Objects.equals(batch.getPreviewRevision(),form.settings().getExpectedRevision()))
            throw new BusinessException(409,"工作表或工厂已变化，请重新核对");
        var prices=new HashSet<>(excel.loadPriceColumns(batch).stream().map(com.rsdp.dto.response.PriceColumnInfo::getHeader).toList());
        if (form.settings().getSelectedPriceColumns()!=null) prices.addAll(form.settings().getSelectedPriceColumns());
        if (form.settings().getPriceColumnSelections()!=null)
            for (var column:form.settings().getPriceColumnSelections()) if (column!=null) prices.add(column.getHeader());
        return bookText.compare(form,request,prices);
    }

    public record MissingMedia(List<UUID> drafts,boolean recognize,boolean vectorize) {}
    public record Adoption(UUID draft,String taskId,boolean complete) {
        /** 原完整建议的人工采纳请求。 */
        public Adoption(UUID draft,String taskId) { this(draft,taskId,false); }
    }
    public record MediaResult(int processed,List<UUID> skipped) {}

    /** 只补选中商品当前封面缺失的步骤，跳过复用、无图、已完成及在途任务。 */
    public MediaResult fillMissing(String id,MissingMedia request) {
        if (request==null || (!request.recognize() && !request.vectorize()))
            throw new BusinessException("请选择要补充的识别步骤");
        String operator=SecurityOperatorContext.currentUsername();
        return processMedia(id,request.drafts(),(draft,target)->
            media.missing(draft,target,request.recognize(),request.vectorize(),operator));
    }

    /** 人工采纳或批量补齐智能批次旧建议，逐款校验并记录商品审计。 */
    public MediaResult adoptAnalysis(String id,List<Adoption> selected) {
        var ids=new LinkedHashMap<UUID,Adoption>();
        if (selected==null) throw new BusinessException("请选择识别建议");
        for (var item:selected) {
            if (item==null || item.taskId()==null || item.taskId().isBlank()
                    || ids.putIfAbsent(item.draft(),item)!=null)
                throw new BusinessException("请选择有效且不重复的识别建议");
        }
        return processMedia(id,new ArrayList<>(ids.keySet()),(draft,target)->{
            db.queryForList("SELECT image_id FROM image_assets WHERE rspu_id=? AND is_primary AND deleted_at IS NULL FOR UPDATE",target);
            media.adopt(id,ids.get(draft),target);
            return true;
        });
    }

    private MediaResult processMedia(String id,List<UUID> drafts,java.util.function.BiPredicate<UUID,String> action) {
        if (drafts==null || drafts.isEmpty() || drafts.size()>3000 || drafts.stream().anyMatch(Objects::isNull)
                || new HashSet<>(drafts).size()!=drafts.size()) throw new BusinessException("请选择不重复的已入库商品");
        source(id,false);
        var form=read(id);
        var eligible=new HashSet<UUID>();
        for (var item:ledger.drafts(id)) {
            if ("done".equals(item.state()) && reference(form,item.rows())==null
                    && (item.note()==null || !item.note().startsWith("已复用本厂单品"))) eligible.add(item.id());
        }
        var skipped=new ArrayList<UUID>();
        var tx=new org.springframework.transaction.support.TransactionTemplate(transactions);
        for (UUID draft:drafts) {
            try {
                if (!eligible.contains(draft) || !Boolean.TRUE.equals(tx.execute(status->{
                    String target=editableTarget(source(id,true),draft,null);
                    return action.test(draft,target);
                }))) skipped.add(draft);
            } catch (BusinessException e) {
                skipped.add(draft);
            }
        }
        return new MediaResult(drafts.size()-skipped.size(),skipped);
    }

    /** 锁定原商品并重试其失败子项，不执行商品录入。 */
    @Transactional
    public void retryAnalysis(String id,UUID draft,String previous) {
        String target=editableTarget(source(id,true),draft,null);
        media.retry(draft,target,previous);
    }

    public record Correction(UUID draft,String original,String model) {}
    public record Supplement(UUID draft,int row,String hash,String role,List<String> inventory) {}

    /** 只列出本任务尚未校正的厂号，原始声明保留作审计。 */
    public List<Map<String,Object>> reviews(String id) {
        var batch=source(id,false);
        return db.queryForList("""
            SELECT m.draft_id AS draft,m.raw_model AS original,p.product_name AS name,p.rspu_code AS code
            FROM entry_model_review m JOIN product_entry_draft d ON m.draft_id=d.draft_id AND d.target_id=m.rspu_id
            JOIN rspu_master p ON p.rspu_id=m.rspu_id
            WHERE d.task_id=? AND m.factory_code=? AND m.resolved_at IS NULL AND p.deleted_at IS NULL
            UNION ALL
            SELECT d.draft_id,NULL,p.product_name,p.rspu_code
            FROM product_entry_draft d JOIN rspu_master p ON p.rspu_id=d.target_id
            WHERE d.task_id=? AND d.state='done' AND p.deleted_at IS NULL
              AND EXISTS (SELECT FROM rspu_variant v WHERE v.rspu_id=p.rspu_id AND v.deleted_at IS NULL
                    AND v.plan_evidence @> jsonb_build_array(jsonb_build_object('batch',d.task_id,'missingModel',true)))
              AND NOT EXISTS (SELECT FROM supplier_product_ref r WHERE r.rspu_id=p.rspu_id AND r.factory_code=?)
            ORDER BY code
            """,id,batch.getFactoryCode(),id,batch.getFactoryCode());
    }

    private String editableTarget(ExcelImportBatch batch,UUID draft,Integer row) {
        var found=db.queryForList("""
            SELECT p.rspu_id FROM product_entry_draft d JOIN rspu_master p ON d.target_id=p.rspu_id
            WHERE d.draft_id=? AND d.task_id=? AND d.state='done' AND p.deleted_at IS NULL
              AND (?::int IS NULL OR ?=ANY(d.source_rows))
              AND EXISTS (SELECT FROM rspu_factory_mapping m WHERE m.factory_code=? AND m.rspu_id=p.rspu_id AND m.status='active')
            FOR UPDATE OF p
            """,String.class,draft,batch.getBatchId(),row,row,batch.getFactoryCode());
        if (found.size()!=1) throw new BusinessException("商品来源或工厂已变化，请重新核对");
        access.assertCanManageRspu(products.selectById(found.getFirst()));
        return found.getFirst();
    }

    /** 只允许为本任务已录待核的款式建立正式厂号映射，不能覆盖其他款式。 */
    @Transactional
    public void correct(String id,Correction correction) {
        var batch=source(id,true);
        String factory=batch.getFactoryCode();
        String target=editableTarget(batch,correction.draft(),null);
        String model=Objects.toString(correction.model(),"").strip();
        String key=com.rsdp.util.SourceCodeNormalizer.normalize(model);
        if (model.isBlank() || model.length()>128 || model.matches("(?s).*\\p{Cntrl}.*")
                || key==null || key.isBlank() || key.length()>128)
            throw new BusinessException("请输入有效的工厂型号");
        var unresolved=db.queryForList("""
            SELECT raw_model FROM entry_model_review WHERE factory_code=? AND resolved_at IS NULL AND rspu_id<>?
            """,String.class,factory,target);
        if (unresolved.stream().map(com.rsdp.util.SourceCodeNormalizer::normalize).anyMatch(key::equals)
                || identities.resolve(factory,null,model).isPresent())
            throw new BusinessException("厂号已有归属或存在其他待核记录");
        if (correction.original()==null) {
            if (reviews(id).stream().noneMatch(r -> correction.draft().equals(r.get("draft")) && r.get("original")==null))
                throw new BusinessException("未提供厂号的记录已变化，请刷新");
        } else if (db.update("""
            UPDATE entry_model_review SET corrected_model=?,resolved_by=?,resolved_at=now()
            WHERE draft_id=? AND factory_code=? AND rspu_id=? AND raw_model=? AND resolved_at IS NULL
            """,model,owner(),correction.draft(),factory,target,correction.original())!=1)
            throw new BusinessException("待校正记录已变化，请刷新");
        productRefs.resolveOrCreate(new SupplierProductRefService.ResolveCommand(target,factory,null,"entry_review",model,
            products.selectById(target).getProductName(),id));
        audit.logUpdate("entry_model_review",target,correction.original()==null?"未提供":correction.original(),model,SecurityOperatorContext.currentUsername());
        db.update("UPDATE product_entry_draft SET note='已核实厂号' WHERE draft_id=? AND NOT EXISTS(SELECT FROM entry_model_review WHERE draft_id=? AND resolved_at IS NULL)",
            correction.draft(),correction.draft());
    }

    private List<String> inventory(String target) {
        return db.queryForList("""
            SELECT coalesce(content_hash,image_id) FROM image_assets WHERE rspu_id=? AND deleted_at IS NULL ORDER BY image_id
            """,String.class,target);
    }

    /** 返回当前已保存图片指纹，供新增图片与原图逐一比对。 */
    @Transactional
    public List<String> inventory(String id,UUID draft,int row) {
        return inventory(editableTarget(source(id,false),draft,row));
    }

    /** 只补充明确选定的原图，不替换主图、不删除旧图。 */
    @Transactional
    public String supplement(String id,Supplement choice) {
        var batch=source(id,true);
        String target=editableTarget(batch,choice.draft(),choice.row());
        var old=inventory(target);
        if (!old.equals(choice.inventory()) || choice.hash()==null || old.contains(choice.hash()))
            throw new BusinessException("图片清单已变化或已存在，请重新核对");
        if (choice.role()==null || !Set.of("style","scene","dimension","factory").contains(choice.role()))
            throw new BusinessException("请明确补图用途");
        String image=excel.attachEntryImage(batch,choice.row(),choice.hash(),target);
        bindImage(image,target,null,choice.role(),false);
        db.update("""
            INSERT INTO image_occurrence(occurrence_id,draft_id,image_id,source_locator)
            VALUES(?,?,?,jsonb_build_object('batch',?::text,'sheet',?::int,'row',?::int,'supplement',true))
            """,UUID.randomUUID(),choice.draft(),image,id,batch.getSheetIndex(),choice.row());
        audit.logUpdate("rspu_master",target,old,inventory(target),SecurityOperatorContext.currentUsername());
        return image;
    }

    /** 关联一组同厂工作簿。 */
    @Transactional
    public UUID connect(String factory,List<String> ids) {
        if (ids==null || ids.size()<2 || ids.size()>32 || ids.stream().anyMatch(Objects::isNull)
                || new HashSet<>(ids).size()!=ids.size()) throw new BusinessException("请选择 2–32 份不同的文件");
        excel.checkEntryFactory(factory);
        var sources=ids.stream().sorted().map(id->source(id,true)).toList();
        for (var batch:sources) {
            db.update("INSERT INTO entry_file_factory VALUES(?,?) ON CONFLICT DO NOTHING",batch.getEntryFileHash(),factory);
            if (!factory.equals(db.queryForObject("SELECT factory_code FROM entry_file_factory WHERE file_hash=?",
                    String.class,batch.getEntryFileHash()))) throw new BusinessException("工作簿已关联其他工厂");
        }
        return collection.connect(sources,factory);
    }

    /** 从同一用户的联合任务继续配置尚未提交的文件。 */
    public ExcelAiMappingResponse reopen(String id) {
        var batch=source(id,false);
        if (!db.queryForObject("SELECT EXISTS(SELECT FROM entry_source_member WHERE batch_id=?)",Boolean.class,id))
            throw new BusinessException("联合来源不存在");
        var result=new ExcelAiMappingResponse();
        result.setEntryTask(true);
        result.setBatchId(id);
        result.setSuggestedFactoryCode(batch.getFactoryCode());
        result.setSuggestedMapping(excel.loadColumnMapping(batch));
        result.setPriceColumns(excel.loadPriceColumns(batch));
        result.setHeaders(excel.getPreviewData(id).getHeaders());
        result.setSheetIndex(batch.getSheetIndex());
        result.setPreviewRevision(batch.getPreviewRevision());
        result.setStandardFields(ExcelAiStandardFields.MAPPABLE_FIELDS);
        return result;
    }

    // 重新检查后台任务，避免图片处理尚未结束时丢失进度与重试入口。
    private static final String ACTIVE_SQL = """
        EXISTS (SELECT FROM product_entry_confirmation c WHERE c.task_id=b.batch_id AND c.status='running')
        OR EXISTS (SELECT FROM async_task a JOIN product_entry_draft x ON x.draft_id::text=a.input_data->>'entryDraft'
                   WHERE x.task_id=b.batch_id AND a.task_type='entry_media' AND a.status IN ('pending','processing'))
        """;

    /** 删除列表记录及其续办入口。已确认的商品、来源、跨表引用与审计账本继续保留。 */
    @Transactional
    public void delete(String id, long revision) {
        // 锁顺序与预检、确认、保存一致。尚未配置的联合文件只有来源锁。
        if (revision < 0) throw new BusinessException("录入记录版本无效");
        if (revision > 0) ledger.editable(id,owner(),revision);
        var batch = source(id,true);
        if (revision == 0 && !Boolean.TRUE.equals(db.queryForObject("""
            SELECT EXISTS(SELECT FROM entry_source_member WHERE batch_id=?)
               AND NOT EXISTS(SELECT FROM product_entry_task WHERE excel_batch_id=?)
            """,Boolean.class,id,id)))
            throw new BusinessException(409,"录入记录已变化，请刷新后再删除");
        if (Boolean.TRUE.equals(db.queryForObject("SELECT ("+ACTIVE_SQL+") FROM excel_import_batch b WHERE batch_id=?",
                Boolean.class,id)))
            throw new BusinessException(409,"任务正在执行，请等待结束后再删除");

        books.release(id);
        // 作废未提交的确认凭据。历史执行结果仍由草稿外键关联，不能级联删除。
        db.update("DELETE FROM product_entry_confirmation WHERE task_id=? AND status='preview' AND request_id IS NULL",id);
        db.update("UPDATE excel_import_batch SET status='entry_deleted', updated_at=now() WHERE batch_id=?",id);
        audit.logDelete("excel_import_batch",id,Map.of("source","entry_draft","revision",revision,
            "factory",batch.getFactoryCode()),SecurityOperatorContext.currentUsername());
    }

    /** 只列出当前用户仍有权访问的任务。 */
    public List<Map<String,Object>> list() {
        var tasks = db.queryForList("""
            SELECT b.batch_id AS id,b.file_name AS name,b.factory_code AS factory,
                b.sheet_index AS sheet,coalesce(min(d.source_rows[1]),b.data_start_row) AS first_row,
                count(d.draft_id) AS total,count(*) FILTER (WHERE d.state='done') AS done,
                count(*) FILTER (WHERE d.state NOT IN ('done','excluded')) AS remaining,
                m.collection_id AS collection, t.task_id IS NULL AS unmapped,
                coalesce(t.revision,0) AS revision, (%s) AS active
            FROM excel_import_batch b LEFT JOIN product_entry_task t ON t.excel_batch_id=b.batch_id
            LEFT JOIN entry_source_member m ON m.batch_id=b.batch_id
            LEFT JOIN product_entry_draft d ON d.task_id=t.task_id
            WHERE b.status='entry_draft' AND b.created_by=? AND (t.owner_id=? OR (m.batch_id IS NOT NULL AND t.task_id IS NULL))
            GROUP BY b.batch_id,t.task_id,m.collection_id,t.updated_at
            ORDER BY coalesce(t.updated_at,b.updated_at) DESC
            """.formatted(ACTIVE_SQL),owner(),owner());
        return tasks.stream().filter(t -> {
            try { excel.checkEntryFactory((String)t.get("factory")); return true; }
            catch (BusinessException denied) { return false; }
        }).toList();
    }

    /** 重开任务，单款成功状态和原提交标识均由服务端恢复。 */
    @Transactional
    public Task get(String id) {
        long revision = ledger.lock(id,owner());
        var batch = source(id,false);
        var form=read(id);
        var drafts=ledger.drafts(id);
        return new Task(id,batch.getFileName(),revision,excel.loadPriceColumns(batch),form,drafts,ledger.active(id),
            history.lookup(batch,form,drafts));
    }

    /** 保存完整修订，工厂归属仅首次确定，一次只绑定一个授权工厂。 */
    @Transactional
    public Task save(EntryTaskRequest form) {
        var request = form.settings();
        if (request.isUpdateIfExists()) throw new BusinessException("录入任务不能覆盖已有商品，请单独核对");
        String id = request.getBatchId();
        String factory = request.getDefaultFactoryCode();
        excel.checkEntryFactory(factory);
        if (request.getPreviewEdits()!=null && request.getPreviewEdits().stream()
            .anyMatch(e -> e.getHeader()==null || e.getHeader().startsWith("__")))
            throw new BusinessException("来源定位不可修改");
        if (form.revision()==0) {
            source(id,true);
            int created = db.update("""
                INSERT INTO product_entry_task(task_id,excel_batch_id,owner_id,source_kind,factory_code,settings_cipher)
                VALUES(?,?,?,'excel',?,?) ON CONFLICT DO NOTHING
                """,id,id,owner(),factory,ledger.seal(form));
            if (created==0) throw new BusinessException(409,"该任务已保存，请从录入记录打开");
        } else {
            ledger.editable(id,owner(),form.revision());
        }
        var batch = source(id,true);
        if (batch.getFactoryCode()!=null && !factory.equals(batch.getFactoryCode()))
            throw new BusinessException("文件工厂与授权工厂不一致，不能更改来源工厂");
        if (!Objects.equals(request.getExpectedRevision(),batch.getPreviewRevision()))
            throw new BusinessException(409,"Excel 预览已变化，请重新核对");
        db.update("INSERT INTO entry_file_factory(file_hash,factory_code) VALUES(?,?) ON CONFLICT DO NOTHING",
            batch.getEntryFileHash(),factory);
        if (!factory.equals(db.queryForObject("SELECT factory_code FROM entry_file_factory WHERE file_hash=?",
                String.class,batch.getEntryFileHash()))) throw new BusinessException("同一工作簿的所有工作表必须使用同一工厂");
        var pending=db.queryForList("SELECT raw_model FROM entry_model_review WHERE factory_code=? AND resolved_at IS NULL",String.class,factory);
        // 旧任务里已按独立厂号执行的行不能因新版自动归组而重新分配。
        var executedSingles = ledger.drafts(id).stream().filter(d -> d.rows().size()==1 && (d.target()!=null || d.attempts()>0))
            .map(d -> d.rows().getFirst()).collect(java.util.stream.Collectors.toSet());
        var groups = excel.entryGroups(batch,form,collection.checks(id),new HashSet<>(pending),executedSingles);
        if (groups.isEmpty()) throw new BusinessException("没有可核对的商品，请检查映射");
        relations.validate(batch,form.references(),groups);
        ledger.replace(id,books.reserve(batch,form,groups.stream().map(group->{
            if (reference(form,group.rows())==null) return group;
            int row=group.rows().getFirst();
            var spec=spec(form,row);
            if (spec.pendingModel() || spec.missingModel() || spec.rowAction()!=null || spec.primary() || !"single".equals(spec.kind())
                || spec.pictures()!=null && !spec.pictures().isEmpty()
                || request.getPreviewEdits()!=null && request.getPreviewEdits().stream().anyMatch(v->v.getRowIndex()==row))
                throw new BusinessException("第 "+row+" 行引用与独立编辑冲突，请先撤销其中一项");
            return new ProductEntryLedger.Input(group.rows(),group.payload(),null,false);
        }).toList()));
        db.update("UPDATE excel_import_batch SET factory_code=?,retention_hold=true WHERE batch_id=?",factory,id);
        if (form.revision()!=0) {
            db.update("UPDATE product_entry_task SET settings_cipher=?,revision=revision+1,updated_at=now() WHERE task_id=?",
                ledger.seal(form),id);
        }
        return get(id);
    }

    private Frozen frozen(ExcelImportBatch batch, EntryTaskRequest form) {
        var request = form.settings();
        if (!Objects.equals(request.getExpectedRevision(),batch.getPreviewRevision())
                || !Objects.equals(request.getDefaultFactoryCode(),batch.getFactoryCode()))
            throw new BusinessException(409,"来源已变更，请重新保存");
        excel.validateEntryPrices(batch,request);
        return new Frozen(batch.getPreviewRevision(),excel.entryImages(batch.getBatchId()));
    }

    /** 以任务版本冻结选中集合、上传图覆盖和来源版本。 */
    @Transactional
    public Summary preview(String id, EntryTaskRequest.Selection selection) {
        ledger.editable(id,owner(),selection.revision());
        var batch = source(id,true);
        var form = read(id);
        var token = ledger.preview(id,owner(),selection.revision(),selection.ids(),frozen(batch,form));
        var selected = new HashSet<>(selection.ids());
        int count = 0, reused = 0;
        var reviewed=new LinkedHashSet<UUID>();
        for (var draft : ledger.drafts(id)) {
            if (!selected.contains(draft.id())) continue;
            var included = new HashSet<>(draft.rows());
            if (form.settings().getSkipRows()!=null) included.removeAll(form.settings().getSkipRows());
            count += included.size();
            books.verifyHistory(batch,form,included);
            if (draft.rows().getFirst()<0) {
                books.check(form,included,new HashMap<>());
                continue;
            }
            var reuse=reference(form,included);
            if (reuse!=null) {
                composition.referenceTarget(batch.getFactoryCode(),reuse);
                reused++;
                continue;
            }
            reviewed.add(draft.id());
            var specs = specifications(form,included);
            EntryComposition.validate(specs);
            composition.verifyReferences(batch.getFactoryCode(),specs);
            var primaries = new HashMap<Integer,String>();
            for (var picture : pictures(specs).entrySet()) {
                var v = picture.getValue();
                if (!ROLES.contains(v.role()) || v.targets()==null || !included.containsAll(v.targets()))
                    throw new BusinessException("图片用途或适用规格不属于本款本次清单");
                var targets = "style".equals(v.role()) ? List.of(-1) : v.targets();
                if (v.primary()) {
                    if (targets.isEmpty() || NON_PRIMARY_ROLES.contains(v.role()))
                        throw new BusinessException("未绑定的图片、场景图、细节图或尺寸证据不能设为主图");
                    for (int target : targets)
                        if (primaries.putIfAbsent(target,picture.getKey())!=null)
                            throw new BusinessException("同一规格只能指定一张主图");
                }
            }
            for (int row : included) {
                var spec = spec(form,row);
                if (spec.shareWith()!=null && !included.containsAll(spec.shareWith()))
                    throw new BusinessException("共图只能选择本款参与提交的规格");
                if (spec.imageRole()==null || !ROLES.contains(spec.imageRole()))
                    throw new BusinessException("请核对图片用途");
                if (spec.primary() && form.book()!=null)
                    primaries.putIfAbsent("style".equals(spec.imageRole())?-1:row,"excel");
                if (spec.primary() && NON_PRIMARY_ROLES.contains(spec.imageRole()))
                    throw new BusinessException("场景图、细节图或尺寸证据不能设为主图");
            }
            books.check(form,included,primaries);
        }
        var details=new ArrayList<EntryReview>();
        if (!reviewed.isEmpty()) {
            var prices=excel.entryPrices(batch,form.settings(),false);
            db.query("SELECT payload_cipher FROM product_entry_draft WHERE task_id=? AND draft_id=ANY(?)",
                (org.springframework.jdbc.core.RowCallbackHandler) rs -> {
                    var input=ledger.open(rs.getString(1),ExcelAiImportService.EntryRows.class);
                    details.addAll(EntryReview.describe(input,form,prices));
                },id,reviewed.toArray(UUID[]::new));
            details.sort(Comparator.comparingInt(EntryReview::row));
        }
        return new Summary(token,selected.size()-reused,count,batch.getFactoryCode(),reused,details);
    }

    private int operatorVersion() {
        var versions=db.queryForList("SELECT coalesce(token_version,0) FROM sys_user WHERE user_id=? AND status='active'",
            Integer.class,owner());
        if (versions.isEmpty()) throw new BusinessException(403,"用户权限已失效");
        return versions.getFirst();
    }

    /** 同键重试只处理原清单中尚无结果的组。 */
    public Task confirm(String id, EntryTaskRequest.Confirm confirm) {
        var batch = source(id,false);
        var form = read(id);
        var previous = ledger.find(id,confirm.token());
        if (previous.requestId()!=null && !confirm.requestId().equals(previous.requestId()))
            throw new BusinessException(409,"确认已受理，请查询原提交结果");
        if ("done".equals(previous.status()) && confirm.requestId().equals(previous.requestId())) return get(id);
        int authVersion=operatorVersion();
        var writer = excel.openWriter(batch,form.settings());
        ledger.execute(id,owner(),confirm.token(),confirm.requestId(),cipher -> {
            var latest = source(id,true);
            if (!ledger.open(cipher,Frozen.class).equals(frozen(latest,form)))
                throw new BusinessException(409,"图片或来源已变化，请重新预检");
            books.verifySelection(form,previous.selection());
            excel.saveEntryTemplate(latest,form.settings());
        },work -> {
            var input = ledger.open(work.payload(),ExcelAiImportService.EntryRows.class);
            if (operatorVersion()!=authVersion) throw new BusinessException(403,"账号权限已变化，请重新登录后续办");
            excel.checkEntryFactory(batch.getFactoryCode());
            var rows=input.values().stream().map(row -> Integer.valueOf(row.get("__rowIndex__"))).toList();
            books.verifyHistory(batch,form,rows);
            var joint=books.check(form,rows,new HashMap<>());
            if (rows.getFirst()<0)
                return finishMedia(work.id(),form,books.split(form,rows.getFirst(),joint,work.id()));
            var reuse=reference(form,rows);
            if (reuse!=null) {
                String existing=composition.referenceTarget(batch.getFactoryCode(),reuse);
                return new ProductEntryLedger.Written(existing,"已复用本厂单品，未新增报价或改写原商品");
            }
            var specs = specifications(form,input.values().stream().map(row -> Integer.valueOf(row.get("__rowIndex__"))).toList());
            EntryComposition.validate(specs);
            composition.verifyReferences(batch.getFactoryCode(),specs);
            var result = writer.write(input,specs);
            composition.save(batch.getFactoryCode(),specs,result.lines());
            bind(work.id(),batch,form,result,joint,input.sharedPhotos(),writer);
            books.complete(joint,result.target(),form,work.id());
            String note=result.note();
            if (specs.values().stream().anyMatch(Specification::missingModel))
                note="已独立建档，厂号待补"+(note==null?"":"，"+note);
            if (result.lines().stream().anyMatch(line -> line.pendingCode()!=null))
                note="已录入，厂号待校正"+(note==null?"":"，"+note);
            return finishMedia(work.id(),form,new ProductEntryLedger.Written(result.target(),note));
        });
        return get(id);
    }

    // 画册拆款也归属 Excel 草稿，统一用本批次开关处理最终主图。
    private ProductEntryLedger.Written finishMedia(UUID draft,EntryTaskRequest form,ProductEntryLedger.Written product) {
        boolean hasCover=media.finish(draft,product.target(),form);
        if (hasCover || (!form.recognize() && !form.vectorize())) return product;
        return new ProductEntryLedger.Written(product.target(),"无可用封面，未发起图片任务"
            +(product.note()==null?"":"，"+product.note()));
    }

    private EntryTaskRequest.Component reference(EntryTaskRequest form,Collection<Integer> included) {
        if (form.references()==null || included.size()!=1) return null;
        return form.references().get(included.iterator().next());
    }

    private Specification spec(EntryTaskRequest form, int row) {
        var value = form.specifications()==null ? null : form.specifications().get(row);
        return value==null ? new Specification(null,null,null,"variant",List.of(),false) : value;
    }

    private void bind(UUID draft, ExcelImportBatch batch, EntryTaskRequest form, ExcelAiImportService.EntryResult result, EntryBook.Source joint,
                      Map<String,Integer> sharedPhotos, ExcelAiImportService.EntryWriter writer) {
        var specs = specifications(form,result.lines().stream().map(ExcelAiImportService.EntryLine::row).toList());
        var decisions = pictures(specs);
        var found = new HashSet<String>();
        var variants = new HashMap<Integer,List<String>>();
        for (var line : result.lines()) {
            if (line.variants().isEmpty())
                throw new BusinessException("第 "+line.row()+" 行缺少独立规格，请核对方向、模块、配置和报价归属");
            variants.put(line.row(),line.variants());
        }
        for (var line : result.lines()) {
            var s = specs.get(line.row());
            var source = mapper.createObjectNode().put("batch",batch.getBatchId()).put("sheet",batch.getSheetIndex())
                .put("row",line.row()).put("revision",batch.getPreviewRevision());
            if (line.pendingCode()!=null && !line.pendingCode().isBlank())
                db.update("INSERT INTO entry_model_review(rspu_id,factory_code,raw_model,draft_id) VALUES(?,?,?,?) ON CONFLICT DO NOTHING",
                    result.target(),batch.getFactoryCode(),line.pendingCode(),draft);
            for (var variant : line.variants()) {
                var facts = source.deepCopy().put("dimensions",line.dimensions()).put("structure",s.structure())
                    .put("direction",s.direction()).put("unit",s.unit()).put("kind",s.kind());
                facts.set("measurements",mapper.valueToTree(line.measurements()));
                facts.set("colorOptions",mapper.valueToTree(line.colors()));
                if (line.swatchCode()!=null) facts.put("swatchCode",line.swatchCode());
                facts.set("inherited",mapper.valueToTree(line.inherited()));
                facts.put("finish",line.finish());
                if (joint!=null && form.book().rows().containsKey(line.row()))
                    books.evidence(facts,joint,form.book().rows().get(line.row()));
                if (line.pendingCode()!=null) facts.put("pendingModel",line.pendingCode());
                if (s.missingModel()) facts.put("missingModel",true);
                db.update("""
                    UPDATE rspu_variant SET plan_evidence=coalesce(plan_evidence,'[]'::jsonb)||jsonb_build_array(?::jsonb)
                    WHERE rspu_id=? AND variant_id=?
                    """,facts.toString(),result.target(),variant);
            }
            int offset=0;
            for (var photo : line.images()) {
                String hash = photo.hash();
                var decision = decisions.get(hash);
                boolean first = found.add(hash);
                if (decision!=null && !"style".equals(decision.role()) && decision.targets().isEmpty()) {
                    offset++;
                    continue;
                }
                String image = db.queryForObject("""
                    SELECT image_id FROM image_assets WHERE rspu_id=? AND content_hash=? AND deleted_at IS NULL
                    ORDER BY image_id LIMIT 1
                    """,String.class,result.target(),hash);
                db.update("INSERT INTO image_occurrence VALUES(?,?,?,?::jsonb)",UUID.randomUUID(),draft,image,
                    source.put("index",offset).toString());
                var targets = new LinkedHashSet<Integer>();
                String role = photo.swatch() ? "detail" : s.imageRole();
                boolean primary = !photo.swatch() && s.primary() && offset==0;
                offset++;
                if (decision!=null) {
                    if (!first) continue;
                    role=decision.role();
                    primary=decision.primary();
                    targets.addAll(decision.targets());
                } else {
                    targets.add(line.row());
                    if (!photo.swatch() && s.shareWith()!=null) targets.addAll(s.shareWith());
                }
                if ("style".equals(role)) {
                    bindImage(image,result.target(),null,role,primary);
                    if (primary) {
                        db.update("UPDATE image_assets SET is_primary=(image_id=?) WHERE rspu_id=? AND deleted_at IS NULL",
                            image,result.target());
                    }
                } else for (int target : targets) {
                    if (!variants.containsKey(target)) throw new BusinessException("图片目标不属于本款");
                    for (String variant : variants.get(target))
                        bindImage(image,result.target(),variant,role,primary);
                }
            }
        }
        if (sharedPhotos!=null) for (var source:sharedPhotos.entrySet()) {
            String hash=source.getKey();
            var decision=decisions.get(hash);
            if (decision==null) throw new BusinessException("共用图片选择已变化，请重新核对");
            if (!found.add(hash) || (!"style".equals(decision.role()) && decision.targets().isEmpty())) continue;
            String id=writer.sharedImage(source.getValue(),hash,result.target());
            var locator=mapper.createObjectNode().put("batch",batch.getBatchId()).put("sheet",batch.getSheetIndex())
                .put("row",source.getValue()).put("revision",batch.getPreviewRevision()).put("shared",true);
            db.update("INSERT INTO image_occurrence VALUES(?,?,?,?::jsonb)",UUID.randomUUID(),draft,id,locator.toString());
            bindSelectedImage(id,result.target(),decision,variants);
        }
        if (joint!=null) bindBookImages(draft,batch,form,result.target(),variants);
        if (!found.containsAll(decisions.keySet())) throw new BusinessException("来源图片已变更，请重新核对选图");
    }

    private void bindBookImages(UUID draft,ExcelImportBatch batch,EntryTaskRequest form,String target,
                                Map<Integer,List<String>> variants) {
        var matches=variants.keySet().stream().map(form.book().rows()::get)
            .filter(m->m!=null && m.pictures()!=null).toList();
        // 自动补充的整款图不能抢占工作表规格图的封面。手工指定主图时沿用原有选图规则。
        if (matches.stream().anyMatch(EntryTaskRequest.Match::photosOnly)
                && matches.stream().flatMap(m->m.pictures().values().stream()).noneMatch(EntryTaskRequest.Picture::primary))
            media.ensureCover(target);
        for (var match:matches) {
            for (var item:match.pictures().entrySet()) {
                var pic=item.getValue();
                String image=books.image(target,item.getKey(),draft,match.photosOnly()?batch.getBatchId():null);
                bindSelectedImage(image,target,pic,variants);
            }
        }
    }

    private void bindSelectedImage(String image,String product,EntryTaskRequest.Picture pic,Map<Integer,List<String>> variants) {
        if ("style".equals(pic.role())) {
            bindImage(image,product,null,pic.role(),pic.primary());
            if (pic.primary()) db.update("UPDATE image_assets SET is_primary=(image_id=?) WHERE rspu_id=? AND deleted_at IS NULL",
                image,product);
        } else for (int target:pic.targets()) {
            if (!variants.containsKey(target)) throw new BusinessException("图片目标不属于本款");
            for (String variant:variants.get(target)) bindImage(image,product,variant,pic.role(),pic.primary());
        }
    }

    private void bindImage(String image,String target,String variant,String role,boolean primary) {
        db.update("""
            INSERT INTO product_image_binding(binding_id,image_id,rspu_id,variant_id,role,is_primary)
            VALUES(?,?,?,?,?,?) ON CONFLICT(image_id,rspu_id,variant_id,role)
            DO UPDATE SET is_primary=product_image_binding.is_primary OR excluded.is_primary
            """,UUID.randomUUID(),image,target,variant,role,primary);
    }

    private static final Set<String> ROLES=Set.of("style","variant","module","bundle","scene","dimension","factory","detail");
    private static final Set<String> NON_PRIMARY_ROLES=Set.of("scene","dimension","detail");

    private Map<Integer,Specification> specifications(EntryTaskRequest form,Collection<Integer> rows) {
        var result=new LinkedHashMap<Integer,Specification>();
        for (int row : rows) result.put(row,spec(form,row));
        return result;
    }

    private Map<String,EntryTaskRequest.Picture> pictures(Map<Integer,Specification> specs) {
        var result=new HashMap<String,EntryTaskRequest.Picture>();
        for (var s : specs.values()) {
            if (s.pictures()==null) continue;
            s.pictures().forEach((hash,v) -> {
                if (v==null || v.role()==null || !hash.matches("[0-9a-f]{64}") || result.putIfAbsent(hash,v)!=null)
                    throw new BusinessException("请核对重复或无效的选图");
            });
        }
        return result;
    }
}
