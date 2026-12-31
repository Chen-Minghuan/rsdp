package com.rsdp.service.entry;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.rsdp.dto.request.EntryTaskRequest;
import com.rsdp.dto.request.EntryTaskRequest.Match;
import com.rsdp.dto.request.PdfEntry;
import com.rsdp.dto.request.RspuFactoryMappingRequest;
import com.rsdp.exception.BusinessException;
import com.rsdp.entity.ExcelImportBatch;
import com.rsdp.service.product.RspuFactoryMappingService;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.*;

import static com.rsdp.service.entry.SingleEntryService.owner;

/** 工作簿负责报价，画册只提供明确采纳的证据。始终先锁工作簿再锁画册。 */
@Component
@RequiredArgsConstructor
class EntryBook {
    private final ProductEntryLedger ledger;
    private final PdfEntryAccess access;
    private final SingleProductWriter writer;
    private final SingleEntryMedia media;
    private final RspuFactoryMappingService factoryMappings;
    private final JdbcTemplate db;
    private final ObjectMapper json;

    record Source(PdfEntry.Book book,Map<UUID,PdfEntry.Candidate> candidates,Set<UUID> photosOnly) {}

    void release(String id) {
        release(id,null);
    }

    // 独立保存按画册任务 → 候选加锁。换册时先按同一顺序锁齐新旧任务，解除时允许旧册已过期。
    private void release(String id,String next) {
        db.queryForList("""
            SELECT task_id FROM product_entry_task
            WHERE source_kind='pdf' AND owner_id=? AND (task_id=? OR task_id IN (
                SELECT task_id FROM product_entry_draft WHERE joined_by=? AND target_id IS NULL
            )) ORDER BY task_id FOR UPDATE
            """,String.class,owner(),next,id);
        db.update("UPDATE product_entry_draft SET joined_by=NULL WHERE joined_by=? AND target_id IS NULL",id);
    }

    private PdfEntry.Book lock(EntryTaskRequest form) {
        var link=form.book();
        if (link.task()==null || link.rows()==null || link.rows().size()>10000) throw new BusinessException("请重新选择画册");
        if (db.queryForList("SELECT task_id FROM product_entry_task WHERE task_id=? AND owner_id=? AND source_kind='pdf'",
                String.class,link.task(),owner()).isEmpty()) throw new BusinessException(410,"画册已关闭或无权访问");
        ledger.editable(link.task(),owner(),link.revision());
        return access.read(link.task());
    }

    // 跨批次按原件、工作表和物理行核对，不以名称或无型号的相似度认定同款。
    Map<Integer,String> historyTargets(ExcelImportBatch batch) {
        var prior=new LinkedHashMap<Integer,String>();
        db.query("""
            SELECT r.excel_row_number,r.generated_rspu_id FROM excel_import_batch b JOIN excel_import_row r USING(batch_id)
            WHERE b.entry_file_hash=? AND b.sheet_index=? AND b.batch_id<>?
              AND r.generated_rspu_id IS NOT NULL AND r.status='success'
            ORDER BY b.created_at DESC
            """,(org.springframework.jdbc.core.RowCallbackHandler) rs -> { prior.putIfAbsent(rs.getInt(1),rs.getString(2)); },
            batch.getEntryFileHash(),batch.getSheetIndex(),batch.getBatchId());
        // 仅拆款先入库时，原行还没有 excel_import_row 成功记录。
        for (var payload:db.queryForList("""
            SELECT d.payload_cipher,d.target_id FROM product_entry_draft d JOIN excel_import_batch b ON d.task_id=b.batch_id
            WHERE b.entry_file_hash=? AND b.sheet_index=? AND b.batch_id<>?
              AND d.state='done' AND d.source_rows[1]<0
            """,batch.getEntryFileHash(),batch.getSheetIndex(),batch.getBatchId())) {
            var row=ledger.open((String)payload.get("payload_cipher"),ExcelAiImportService.EntryRows.class).values().getFirst().get("__splitSource__");
            if (row!=null) prior.putIfAbsent(Integer.parseInt(row),(String)payload.get("target_id"));
        }
        return prior;
    }

    private static final String REPEATED="原件同一工作表的该行已在其他批次入库，请核对历史记录";

    void verifyHistory(ExcelImportBatch batch,EntryTaskRequest form,Collection<Integer> rows) {
        if (form.book()==null) return;
        db.queryForObject("SELECT factory_code FROM entry_file_factory WHERE file_hash=? FOR UPDATE",
            String.class,batch.getEntryFileHash());
        var prior=historyTargets(batch).keySet();
        for (int row:rows) {
            int source=row<0?form.book().rows().get(row).sourceRow():row;
            if (prior.contains(source)) throw new BusinessException(409,REPEATED);
        }
    }

    private void checkSplit(String id,EntryTaskRequest.Book link,int row,String target,ExcelAiImportService.EntryRows split) {
        Match match=link.rows().get(row);
        if (split==null || match==null || match.candidate()==null)
            throw new BusinessException(409,"拆款编号已使用，请重新选择");
        var values=split.values().getFirst();
        // 旧草稿没有来源 UUID，按原画册、候选占用、组号和成功目标核对。
        boolean same=values.containsKey("__splitCandidate__")
            ? link.task().equals(values.get("__splitTask__")) && match.candidate().toString().equals(values.get("__splitCandidate__"))
            : !db.queryForList("""
                SELECT 1 FROM product_entry_draft WHERE task_id=? AND draft_id=? AND joined_by=?
                AND source_rows[1]=? AND target_id IS NOT DISTINCT FROM ?
                """,link.task(),match.candidate(),id,-row,target).isEmpty();
        if (!same || target!=null && !String.valueOf(match.sourceRow()).equals(values.get("__splitSource__")))
            throw new BusinessException(409,"拆款编号与已保存的画册商品不符，请重新选择");
    }

    List<ProductEntryLedger.Input> reserve(ExcelImportBatch batch,EntryTaskRequest form,List<ProductEntryLedger.Input> groups) {
        String id=batch.getBatchId();
        var link=form.book();
        if (link!=null && (link.task()==null || link.rows()==null || link.rows().size()>10000))
            throw new BusinessException("请重新选择画册");
        var result=new ArrayList<>(groups);
        var done=new HashSet<Integer>();
        var previous=ledger.drafts(id);
        var splits=new HashMap<Integer,ExcelAiImportService.EntryRows>();
        if (previous.stream().anyMatch(d->d.rows().getFirst()<0)) {
            db.query("SELECT source_rows[1],payload_cipher FROM product_entry_draft WHERE task_id=? AND source_rows[1]<0",
                rs->{ splits.put(rs.getInt(1),ledger.open(rs.getString(2),ExcelAiImportService.EntryRows.class)); },id);
        }
        var unverified=new HashSet<Integer>();
        for (var d:previous) {
            int row=d.rows().getFirst();
            var split=splits.get(row);
            Match prior=row<0 && link!=null?link.rows().get(row):null;
            if (row<0 && link!=null && link.rows().containsKey(row)) checkSplit(id,link,row,d.target(),split);
            if (d.target()!=null) {
                done.addAll(d.rows());
                if (row<0) {
                    result.add(new ProductEntryLedger.Input(d.rows(),null,null,false));
                    // 先提交了拆款，后续保存（含解除画册）不能悄悄恢复原行整套价格。
                    String source=split.values().getFirst().get("__splitSource__");
                    if (source!=null && (prior==null || prior.sourceRow()!=Integer.parseInt(source) || !prior.originalQuoteVerified()))
                        unverified.add(Integer.parseInt(source));
                }
            } else if (row<0 && d.attempts()>0 && prior==null) {
                result.add(new ProductEntryLedger.Input(d.rows(),split,"已撤回拆款",true));
            }
        }
        release(id,link==null?null:link.task());
        if (link==null) return validateQuote(form,result,unverified);
        var pdf=lock(form);
        if (form.settings().getSkipRows()!=null && form.settings().getSkipRows().stream().anyMatch(n->n==null || n<=0)
                || form.references()!=null && form.references().keySet().stream().anyMatch(n->n==null || n<=0))
            throw new BusinessException("画册拆款不可作为工作表行复用或排除");
        String factory=form.settings().getDefaultFactoryCode();
        db.update("INSERT INTO entry_file_factory(file_hash,factory_code) VALUES(?,?) ON CONFLICT DO NOTHING",pdf.hash(),factory);
        if (!factory.equals(db.queryForObject("SELECT factory_code FROM entry_file_factory WHERE file_hash=?",String.class,pdf.hash()))
            || db.update("UPDATE product_entry_task SET factory_code=? WHERE task_id=? AND (factory_code IS NULL OR factory_code=?)",
                factory,link.task(),factory)!=1) throw new BusinessException("画册与工作簿工厂不一致");
        var index=new HashMap<Integer,Integer>();
        for (int i=0;i<groups.size();i++) for(int row:groups.get(i).rows()) index.put(row,i);
        // 图像匹配只借用图片。同一批次允许多款共图，不能同时将来源当作独立拆款或整款关联。
        record Claim(boolean photosOnly,int group) {}
        var owners=new HashMap<UUID,Claim>();
        var priorRows=historyTargets(batch).keySet();
        var skipped=form.settings().getSkipRows();
        for (int i=0;i<groups.size();i++) {
            var g=groups.get(i);
            if (!g.excluded() && g.rows().stream().anyMatch(n->priorRows.contains(n) && (skipped==null || !skipped.contains(n))))
                result.set(i,new ProductEntryLedger.Input(g.rows(),g.payload(),combine(REPEATED,g.issue()),false));
        }
        for (var pair:link.rows().entrySet()) {
            int row=pair.getKey();
            if (done.contains(row)) continue;
            var m=pair.getValue();
            if (m==null || m.candidate()==null || !index.containsKey(m.sourceRow()) || row==0
                || row>0 && row!=m.sourceRow() || skipped!=null && skipped.contains(m.sourceRow())
                || form.references()!=null && form.references().containsKey(m.sourceRow()))
                throw new BusinessException("画册只能关联参与录入的工作表原始行，排除或复用前请解除关联");
            int group=row<0?row:index.get(row);
            if (m.photosOnly() && (row<0 || m.pictures()==null || m.pictures().isEmpty()))
                throw new BusinessException("按图匹配须为工作表原行选图");
            var claim=new Claim(m.photosOnly(),m.photosOnly()?0:group);
            var prior=owners.putIfAbsent(m.candidate(),claim);
            if (prior!=null && !prior.equals(claim)) throw new BusinessException("同一画册商品只能关联同款规格");
            if (prior==null && db.update("""
                UPDATE product_entry_draft SET joined_by=? WHERE task_id=? AND draft_id=?
                AND state IN ('ready','failed') AND joined_by IS NULL
                """,id,link.task(),m.candidate())!=1)
                throw new BusinessException(409,"画册候选已占用、已完成或已变化，请重新核对");
            checkDepth(m,row,null);
            String issue=m.checked()?null:"请核实画册归属与字段冲突";
            if (row<0) {
                if (!m.originalQuoteVerified()) unverified.add(m.sourceRow());
                if (priorRows.contains(m.sourceRow())) issue=combine(REPEATED,issue);
                var input=new ExcelAiImportService.EntryRows(List.of(Map.of("__rowIndex__",String.valueOf(row),
                    "__splitSource__",String.valueOf(m.sourceRow()),"__splitTask__",link.task(),
                    "__splitCandidate__",m.candidate().toString())));
                result.add(new ProductEntryLedger.Input(List.of(row),input,issue,false));
            } else if (issue!=null) {
                var g=result.get(group);
                result.set(group,new ProductEntryLedger.Input(g.rows(),g.payload(),combine(g.issue(),issue),false));
            }
        }
        return validateQuote(form,result,unverified);
    }

    private static String combine(String first,String next) {
        if (first==null) return next;
        return next==null || first.contains(next)?first:first+"、"+next;
    }

    private List<ProductEntryLedger.Input> validateQuote(EntryTaskRequest form,List<ProductEntryLedger.Input> groups,
                                                          Set<Integer> unverified) {
        unverified.removeIf(n->form.specifications()!=null && form.specifications().get(n)!=null
            && form.specifications().get(n).omitQuote());
        if (form.settings().getSkipRows()!=null) unverified.removeAll(form.settings().getSkipRows());
        if (!unverified.isEmpty()) groups.replaceAll(g->g.issue()==null && !g.excluded() && !Collections.disjoint(g.rows(),unverified)
            ?new ProductEntryLedger.Input(g.rows(),g.payload(),"拆款后请核实原行报价归属或停用报价",false):g);
        return groups;
    }

    void verifySelection(EntryTaskRequest form,List<UUID> selection) {
        if (form.book()==null) return;
        var ids=new HashSet<>(selection);
        if (ledger.drafts(form.settings().getBatchId()).stream().filter(d->ids.contains(d.id()))
                .anyMatch(d->!Collections.disjoint(d.rows(),form.book().rows().keySet()))) lock(form);
    }

    Source check(EntryTaskRequest form,Collection<Integer> rows,Map<Integer,String> primaries) {
        var link=form.book();
        if (link==null || Collections.disjoint(link.rows().keySet(),rows)) return null;
        var book=lock(form);
        var candidates=new LinkedHashMap<UUID,PdfEntry.Candidate>();
        var chosen=new HashSet<UUID>();
        var photosOnly=new HashSet<UUID>();
        for(int row:rows) {
            Match m=link.rows().get(row);
            if (m==null) continue;
            if (!m.checked()) throw new BusinessException("请核实画册归属");
            if (m.photosOnly()) photosOnly.add(m.candidate());
            var c=candidates.computeIfAbsent(m.candidate(),key->{
                var payload=db.queryForList("""
                    SELECT payload_cipher FROM product_entry_draft WHERE draft_id=? AND task_id=? AND joined_by=?
                    AND state IN ('ready','failed')
                    """,String.class,key,link.task(),form.settings().getBatchId());
                if (payload.isEmpty()) throw new BusinessException(409,"请重新核对画册关联");
                return ledger.open(payload.getFirst(),PdfEntry.Candidate.class);
            });
            checkDepth(m,row,c.pages());
            var f=c.form();
            writer.checkScope(f,null,null);
            if (f.variants().stream().anyMatch(v->!v.quotes().isEmpty() || !v.bundles().isEmpty() || !v.parts().isEmpty()))
                throw new BusinessException("联合录入仅使用工作簿报价，请移除画册报价和组合引用");
            if (row<0) {
                if (m.pictures()!=null && !m.pictures().isEmpty()) throw new BusinessException("拆款图片请在画册中核实");
                if (!c.verified() || f.vectorize()) throw new BusinessException("请在画册核实拆款资料并关闭自动向量任务");
                writer.validate(f,null,null,null);
                media.validate(f,null);
                for (var p:f.pictures()) {
                    if (p.primary() && !Set.of("style","variant").contains(p.role()))
                        throw new BusinessException("拆款请使用款式或规格图作为主图");
                    verifyImage(link.task(),c,UUID.fromString(p.id()));
                }
            } else if (m.pictures()!=null) for(var pic:m.pictures().entrySet()) {
                var p=pic.getValue();
                if (p==null || p.role()==null || !Set.of("style","variant","scene","dimension","module","bundle","detail").contains(p.role())
                    || p.targets()==null || !rows.containsAll(p.targets()) || !m.photosOnly() && !chosen.add(pic.getKey())
                    || p.targets().size()!=new HashSet<>(p.targets()).size()
                    || "style".equals(p.role())!=p.targets().isEmpty()
                    || p.primary() && !Set.of("style","variant").contains(p.role()))
                    throw new BusinessException("画册图片重复、用途或共图范围无效");
                verifyImage(link.task(),c,pic.getKey());
                if (p.primary()) for(int key:p.targets().isEmpty()?List.of(-1):p.targets())
                    if (primaries.putIfAbsent(key,pic.getKey().toString())!=null)
                        throw new BusinessException("同一范围只能有一张主图");
            }
        }
        return new Source(book,candidates,photosOnly);
    }

    private void verifyImage(String task,PdfEntry.Candidate c,UUID id) {
        if (c.form().pictures().stream().noneMatch(p->id.toString().equals(p.id()))
            || db.queryForList("""
                SELECT (locator->>'page')::int FROM entry_single_media WHERE media_id=? AND owner_id=?
                AND expires_at>now() AND locator->>'pdfTask'=?
                """,Integer.class,id,owner(),task).stream().noneMatch(c.pages()::contains))
            throw new BusinessException("选图不属于当前商品的来源页或已过期");
    }

    static void checkDepth(Match m,int row,List<Integer> pages) {
        if (m.depthMm()==null && m.depthPage()==null) return;
        if (row<=0 || m.depthMm()==null || m.depthPage()==null || m.depthMm()<=0 || m.depthMm()>100000
            || m.depthPage()<1 || pages!=null && !pages.contains(m.depthPage()))
            throw new BusinessException("第 "+m.sourceRow()+" 行请核对画册来源页及深度（1–100000 毫米）");
    }

    void evidence(ObjectNode facts,Source source,Match m) {
        var c=source.candidates().get(m.candidate());
        var book=facts.putObject("book").put("pdfHash",source.book().hash()).put("model",c.model())
            .put("name",c.form().productName()).put("candidate",m.candidate().toString())
            .put("ruleVersion",1).put("checked",true).put("operator",owner());
        book.set("pages",json.valueToTree(c.pages()));
        if (m.photosOnly()) book.put("photosOnly",true);
        if (m.depthMm()!=null) book.put("manualDepthMm",m.depthMm()).put("depthPage",m.depthPage());
        var hints=book.putArray("pageHints");
        for (var page:source.book().pages()) if (c.pages().contains(page.number()))
            for (var h:page.hints()) if (Objects.equals(h.model(),c.model()) && Objects.equals(h.name(),c.form().productName()))
                hints.addObject().put("page",page.number()).put("size",h.size()).put("unit",h.unit())
                    .put("material",h.material()).put("color",h.color());
        var variants=book.putArray("variants");
        for (var v:c.form().variants()) variants.addObject().put("size",v.size()).put("unit",v.unit())
            .put("material",v.material()).put("color",v.color());
    }

    String image(String target,UUID id,UUID draft,String sharedBatch) {
        var data=media.data(id);
        var existing=db.queryForList("SELECT image_id FROM image_assets WHERE rspu_id=? AND content_hash=? AND deleted_at IS NULL",
            String.class,target,data.hash());
        if (existing.isEmpty()) {
            checkSharedImage(data.hash(),sharedBatch);
            return media.create(target,data,draft);
        }
        db.update("INSERT INTO image_occurrence VALUES(?,?,?,?::jsonb)",UUID.randomUUID(),draft,existing.getFirst(),data.locator());
        return existing.getFirst();
    }

    // 仅允许复用同一录入任务的图片，不能凭相同的文件内容关联其他批次的来源。
    void checkSharedImage(String hash,String sharedBatch) {
        if (Boolean.TRUE.equals(db.queryForObject("""
                SELECT EXISTS (SELECT FROM image_assets a WHERE a.content_hash=? AND a.deleted_at IS NULL
                    AND NOT EXISTS (SELECT FROM image_occurrence o JOIN product_entry_draft d USING(draft_id)
                        WHERE o.image_id=a.image_id AND d.task_id=?))
                """,Boolean.class,hash,sharedBatch)))
            throw new BusinessException("图片已在其他商品使用，请核对重复来源");
    }

    ProductEntryLedger.Written split(EntryTaskRequest form,int row,Source source,UUID draft) {
        var m=form.book().rows().get(row);
        var c=source.candidates().get(m.candidate());
        var task=new SingleEntryService.Task(form.book().task(),0,new SingleEntryService.Original(null,null,null,true,null),null,c.form(),null);
        var origin=new SingleProductWriter.PdfOrigin(source.book().hash(),c.pages(),form.settings().getBatchId(),m.sourceRow());
        var result=writer.write(task,draft,origin);
        // 识别结果写回时仍须核对同厂关联。拆款不指定主供，也不继承原行报价。
        var mapping=new RspuFactoryMappingRequest();
        mapping.setRspuId(result.target());
        mapping.setFactoryCode(form.settings().getDefaultFactoryCode());
        factoryMappings.saveMappingForEntry(mapping);
        media.apply(task,result.target(),result.variants(),draft);
        complete(source,result.target(),form,draft);
        return new ProductEntryLedger.Written(result.target(),"拆款仅建档，未复制原行报价");
    }

    void complete(Source source,String target,EntryTaskRequest form,UUID draft) {
        if (source==null) return;
        for (UUID id:source.candidates().keySet()) {
            if (source.photosOnly().contains(id)) {
                // 当前商品的结果在返回后才落账。部分提交或失败时保留其他行占用，最后一行成功才释放。
                var rows=form.book().rows().entrySet().stream().filter(e->id.equals(e.getValue().candidate()))
                    .map(Map.Entry::getKey).toArray(Integer[]::new);
                db.update("""
                    UPDATE product_entry_draft p SET joined_by=NULL WHERE p.draft_id=? AND p.joined_by=?
                    AND NOT EXISTS (SELECT FROM product_entry_draft d WHERE d.task_id=p.joined_by
                        AND d.draft_id<>? AND d.target_id IS NULL AND d.source_rows && ?)
                    """,id,form.settings().getBatchId(),draft,rows);
            } else if (db.update("UPDATE product_entry_draft SET target_id=?,state='done',note='联合录入完成' WHERE draft_id=? AND target_id IS NULL",
                    target,id)!=1) throw new BusinessException(409,"画册商品已处理");
        }
    }
}
