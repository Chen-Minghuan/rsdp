package com.rsdp.service;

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
    private final ProductEntryLedger ledger;
    private final EntryComposition composition;
    private final ExcelAiImportService excel;
    private final ExcelImportBatchMapper batches;
    private final JdbcTemplate db;
    private final ObjectMapper mapper;

    public record Task(String id, String fileName, long revision, List<com.rsdp.dto.response.PriceColumnInfo> prices, EntryTaskRequest form,
                       List<ProductEntryLedger.Draft> drafts, ProductEntryLedger.Receipt active) {}
    public record Summary(UUID token, int products, int rows, String factory) {}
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

    /** 只列出当前用户仍有权访问的任务。 */
    public List<Map<String,Object>> list() {
        var tasks = db.queryForList("""
            SELECT t.task_id AS id,b.file_name AS name,t.factory_code AS factory,
                b.sheet_index AS sheet, min(d.source_rows[1]) AS first_row, count(*) AS total,
                count(*) FILTER (WHERE d.state='done') AS done,
                count(*) FILTER (WHERE d.state NOT IN ('done','excluded')) AS remaining
            FROM product_entry_task t JOIN excel_import_batch b ON b.batch_id=t.excel_batch_id
            JOIN product_entry_draft d ON d.task_id=t.task_id WHERE t.owner_id=?
            GROUP BY t.task_id,b.file_name,b.sheet_index ORDER BY t.updated_at DESC
            """,owner());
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
        return new Task(id,batch.getFileName(),revision,excel.loadPriceColumns(batch),read(id),ledger.drafts(id),ledger.active(id));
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
        var groups = excel.entryGroups(batch,request);
        if (groups.isEmpty()) throw new BusinessException("没有可核对的商品，请检查映射");
        ledger.replace(id,groups);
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
        int count = 0;
        for (var draft : ledger.drafts(id)) {
            if (!selected.contains(draft.id())) continue;
            var included = new HashSet<>(draft.rows());
            if (form.settings().getSkipRows()!=null) included.removeAll(form.settings().getSkipRows());
            count += included.size();
            var specs = specifications(form,included);
            EntryComposition.validate(specs);
            var primaries = new HashMap<Integer,String>();
            for (var picture : pictures(specs).entrySet()) {
                var v = picture.getValue();
                if (!ROLES.contains(v.role()) || v.targets()==null || !included.containsAll(v.targets()))
                    throw new BusinessException("图片用途或适用规格不属于本款本次清单");
                var targets = "style".equals(v.role()) ? List.of(-1) : v.targets();
                if (v.primary()) {
                    if (targets.isEmpty() || Set.of("scene","dimension").contains(v.role()))
                        throw new BusinessException("未绑定的图片、场景或尺寸证据不能设为主图");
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
                if (spec.primary() && Set.of("scene","dimension").contains(spec.imageRole()))
                    throw new BusinessException("场景或尺寸证据不能设为主图");
            }
        }
        return new Summary(token,selected.size(),count,batch.getFactoryCode());
    }

    /** 同键重试只处理原清单中尚无结果的组。 */
    public Task confirm(String id, EntryTaskRequest.Confirm confirm) {
        var batch = source(id,false);
        var form = read(id);
        var previous = ledger.find(id,confirm.token());
        if (previous.requestId()!=null && !confirm.requestId().equals(previous.requestId()))
            throw new BusinessException(409,"确认已受理，请查询原提交结果");
        if ("done".equals(previous.status()) && confirm.requestId().equals(previous.requestId())) return get(id);
        var writer = excel.openWriter(batch,form.settings());
        ledger.execute(id,owner(),confirm.token(),confirm.requestId(),cipher -> {
            var latest = source(id,true);
            if (!ledger.open(cipher,Frozen.class).equals(frozen(latest,form)))
                throw new BusinessException(409,"图片或来源已变化，请重新预检");
            excel.saveEntryTemplate(latest,form.settings());
        },work -> {
            var input = ledger.open(work.payload(),ExcelAiImportService.EntryRows.class);
            Set<Integer> primary = new HashSet<>();
            if (form.specifications()!=null) form.specifications().forEach((row,s) -> {
                if (s.primary() && "style".equals(s.imageRole())) primary.add(row);
            });
            var specs = specifications(form,input.values().stream().map(row -> Integer.valueOf(row.get("__rowIndex__"))).toList());
            EntryComposition.validate(specs);
            var result = writer.write(input,primary,specs);
            composition.save(batch.getFactoryCode(),specs,result.lines());
            bind(work.id(),batch,form,result);
            return new ProductEntryLedger.Written(result.target(),result.note());
        });
        return get(id);
    }

    private Specification spec(EntryTaskRequest form, int row) {
        var value = form.specifications()==null ? null : form.specifications().get(row);
        return value==null ? new Specification(null,null,null,"variant",List.of(),false) : value;
    }

    private void bind(UUID draft, ExcelImportBatch batch, EntryTaskRequest form, ExcelAiImportService.EntryResult result) {
        var specs = specifications(form,result.lines().stream().map(ExcelAiImportService.EntryLine::row).toList());
        var decisions = pictures(specs);
        var found = new HashSet<String>();
        var variants = new HashMap<Integer,List<String>>();
        var used = new HashSet<String>();
        for (var line : result.lines()) {
            if (line.variants().isEmpty() || !line.variants().stream().allMatch(used::add))
                throw new BusinessException("第 "+line.row()+" 行缺少独立规格，请核对方向、模块、配置和报价归属");
            variants.put(line.row(),line.variants());
        }
        for (var line : result.lines()) {
            var s = specs.get(line.row());
            var source = mapper.createObjectNode().put("batch",batch.getBatchId()).put("sheet",batch.getSheetIndex())
                .put("row",line.row()).put("revision",batch.getPreviewRevision());
            for (var variant : line.variants()) {
                var facts = source.deepCopy().put("dimensions",line.dimensions()).put("structure",s.structure())
                    .put("direction",s.direction()).put("unit",s.unit()).put("kind",s.kind());
                db.update("""
                    UPDATE rspu_variant SET plan_evidence=coalesce(plan_evidence,'[]'::jsonb)||jsonb_build_array(?::jsonb)
                    WHERE rspu_id=? AND variant_id=?
                    """,facts.toString(),result.target(),variant);
            }
            int offset=0;
            for (String hash : line.hashes()) {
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
                String role = s.imageRole();
                boolean primary = s.primary() && offset==0;
                offset++;
                if (decision!=null) {
                    if (!first) continue;
                    role=decision.role();
                    primary=decision.primary();
                    targets.addAll(decision.targets());
                } else {
                    targets.add(line.row());
                    if (s.shareWith()!=null) targets.addAll(s.shareWith());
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
        if (!found.containsAll(decisions.keySet())) throw new BusinessException("来源图片已变更，请重新核对选图");
    }

    private void bindImage(String image,String target,String variant,String role,boolean primary) {
        db.update("""
            INSERT INTO product_image_binding(binding_id,image_id,rspu_id,variant_id,role,is_primary)
            VALUES(?,?,?,?,?,?) ON CONFLICT(image_id,rspu_id,variant_id,role)
            DO UPDATE SET is_primary=product_image_binding.is_primary OR excluded.is_primary
            """,UUID.randomUUID(),image,target,variant,role,primary);
    }

    private static final Set<String> ROLES=Set.of("style","variant","module","bundle","scene","dimension","factory");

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
