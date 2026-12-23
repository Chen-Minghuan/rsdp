package com.rsdp.service.entry;

import com.rsdp.dto.request.PdfEntry.*;
import com.rsdp.dto.request.SingleEntry;
import com.rsdp.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;
import static com.rsdp.service.entry.SingleEntryService.owner;
import static com.rsdp.security.SecurityOperatorContext.currentUsername;

@Service
@RequiredArgsConstructor
public class PdfEntryService {
    private final ProductEntryLedger ledger;
    private final PdfEntrySources sources;
    private final PdfEntryAccess access;
    private final JdbcTemplate db;
    private final SingleProductWriter writer;
    private final SingleEntryMedia media;
    private final EntryMedia jobs;

    /** 只列本人有效画册，包含已完成的结果。 */
    public List<Map<String,Object>> list() {
        int version=access.version();
        var rows=db.queryForList("""
            SELECT t.task_id AS task,t.updated_at AS saved,t.settings_cipher,
                count(d.draft_id) FILTER(WHERE d.state!='excluded') AS total,count(d.target_id) AS done
            FROM product_entry_task t LEFT JOIN product_entry_draft d USING(task_id)
            WHERE t.source_kind='pdf' AND t.owner_id=? AND t.updated_at>now()-interval '30 days'
            GROUP BY t.task_id ORDER BY t.updated_at DESC
            """,owner());
        rows.removeIf(row->{
            var book=ledger.open((String)row.remove("settings_cipher"),Book.class);
            row.put("name",book.name());
            row.put("pages",book.count());
            return book.operator()!=version;
        });
        return rows;
    }

    /** 读回任务及正在执行的原提交凭据。 */
    @Transactional
    public Task get(String id) {
        long revision=ledger.lock(id,owner());
        var book=access.read(id);
        var running=ledger.active(id);
        var drafts=db.query("SELECT * FROM product_entry_draft WHERE task_id=? ORDER BY source_rows",(rs,index)->{
            var item=ledger.open(rs.getString("payload_cipher"),Candidate.class);
            writer.checkScope(item.form(),null,null);
            return new Draft(rs.getObject("draft_id",UUID.class),item,rs.getString("state"),rs.getString("note"),
                rs.getString("target_id"),rs.getInt("attempts"),rs.getString("joined_by")!=null);
        },id);
        return new Task(id,revision,book,drafts,running==null?null:new SingleEntry.Confirm(running.token(),running.requestId()));
    }

    /** 用稳定组号而非页码作账本键。用户取消的组保留状态，成功组不可修改。 */
    @Transactional
    public Task save(String id,Save input) {
        ledger.editable(id,owner(),input.revision());
        var book=access.read(id);
        var previous=ledger.drafts(id);
        var locked=new HashSet<Integer>();
        var groups=new ArrayList<ProductEntryLedger.Input>();
        for(var d:previous) if (d.target()!=null) {
            locked.add(d.rows().getFirst());
            groups.add(new ProductEntryLedger.Input(d.rows(),null,null,false));
        }
        if (input.items()==null || input.items().size()>1000 ||
            input.workspace()!=null && input.workspace().toString().length()>2_000_000)
            throw new BusinessException("请检查画册草稿大小");
        var seen=new HashSet<Integer>();
        var valid=new HashSet<Integer>();
        for (var p:book.pages()) if (p.preview()!=null) valid.add(p.number());
        for(var item:input.items()) {
            if (item==null || item.key()<=0 || locked.contains(item.key()) || !seen.add(item.key())
                || item.pages()==null || item.pages().isEmpty() || !valid.containsAll(item.pages()))
                throw new BusinessException("商品组或来源页无效，已入库项不能重复修改");
            writer.checkScope(item.form(),null,null);
            for (var image:item.form().pictures()) {
                if (!image.id().matches("(?i)[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}")) throw new BusinessException("仅能使用临时图片");
                var refs=db.queryForList("""
                    SELECT locator->>'pdfTask' AS task,locator->>'page' AS page FROM entry_single_media
                    WHERE media_id=?::uuid AND owner_id=? AND locator->>'pdfTask' IS NOT NULL
                    """,image.id(),owner());
                if (!refs.isEmpty() && (!id.equals(refs.getFirst().get("task"))
                    || !item.pages().contains(Integer.valueOf((String)refs.getFirst().get("page")))))
                    throw new BusinessException("图片来源与商品页不符");
            }
            media.retain(item.form(),id);
            groups.add(new ProductEntryLedger.Input(List.of(item.key()),item,null,item.excluded()!=null));
        }
        if (previous.stream().anyMatch(d->d.target()==null && !seen.contains(d.rows().getFirst())))
            throw new BusinessException("遗漏已有商品，请明确取消");
        ledger.replace(id,groups);
        sources.update(id,new Book(book.name(),book.hash(),book.count(),book.operator(),book.pages(),input.workspace()));
        return get(id);
    }

    private void standalone(UUID draft) {
        if (!db.queryForList("SELECT joined_by FROM product_entry_draft WHERE draft_id=? AND joined_by IS NOT NULL",draft).isEmpty())
            throw new BusinessException(409,"该商品已关联 Excel，请从联合任务提交或先解除关联");
    }

    private Line check(UUID id,Candidate item) {
        if (!item.verified()) throw new BusinessException("请先核实型号及图文归属");
        var f=item.form();
        writer.checkScope(f,null,null);
        writer.validate(f,null,null,null);
        media.validate(f,null);
        var warnings=new ArrayList<String>();
        if (f.pictures().isEmpty()) warnings.add("未设置图片，可后补");
        else if (f.pictures().stream().noneMatch(p->p.primary() && p.targets().isEmpty()))
            warnings.add("未指定款式主图");
        if (f.variants().stream().allMatch(v->v.quotes().isEmpty())) warnings.add("无报价，仅建档");
        return new Line(id,writer.sizes(f,null,null,warnings),warnings,writer.salePrices(f,true));
    }

    /** 冻结所选商品、系统售价和清洗提示。 */
    @Transactional
    public Plan preview(String id,Selection input) {
        ledger.editable(id,owner(),input.revision());
        var task=get(id);
        ProductEntryLedger.validate(ledger.drafts(id),input.ids());
        var lines=new ArrayList<Line>();
        for(var draft:task.drafts()) if (input.ids().contains(draft.id())) {
            standalone(draft.id());
            try { lines.add(check(draft.id(),draft.item())); }
            catch(BusinessException ex) {
                throw new BusinessException(ex.getCode(),"商品 #"+draft.item().key()+" · "+ex.getMessage());
            }
        }
        UUID token=ledger.preview(id,owner(),input.revision(),input.ids(),new Plan(null,lines));
        return new Plan(token,lines);
    }

    /** 独立执行每款，确认后才创建正式商品、变体、报价、图片及向量任务。 */
    public void confirm(String id,SingleEntry.Confirm request) {
        access.read(id);
        ledger.execute(id,owner(),request.token(),request.requestId(),cipher->{
            access.read(id);
            for (var line:ledger.open(cipher,Plan.class).lines()) standalone(line.id());
        },work->{
            var book=access.read(id);
            var plan=ledger.open(db.queryForObject("""
                SELECT snapshot_cipher FROM product_entry_confirmation WHERE task_id=? AND token=?
                """,String.class,id,request.token()),Plan.class);
            var frozen=plan.lines().stream().filter(l->l.id().equals(work.id())).findFirst().orElseThrow();
            var item=ledger.open(work.payload(),Candidate.class);
            standalone(work.id());
            var current=check(work.id(),item);
            if (!current.salePrices().equals(frozen.salePrices())) throw new BusinessException("系统定价已变更，请重新核对");
            var task=new SingleEntryService.Task(id,0,new SingleEntryService.Original(null,null,null,true,null),null,item.form(),null);
            var result=writer.write(task,work.id(),new SingleProductWriter.PdfOrigin(book.hash(),item.pages()));
            media.apply(task,result.target(),result.variants(),work.id());
            if (item.form().vectorize()) jobs.missing(work.id(),result.target(),false,true,currentUsername());
            return new ProductEntryLedger.Written(result.target(),null);
        });
    }

    /** 放弃未完成项，已确认的记录和正式图片不变。 */
    @Transactional
    public void discard(String id,long revision) {
        ledger.editable(id,owner(),revision);
        access.read(id);
        if (!db.queryForList("SELECT draft_id FROM product_entry_draft WHERE task_id=? AND joined_by IS NOT NULL AND target_id IS NULL",id).isEmpty())
            throw new BusinessException(409,"请先解除 Excel 联合任务的关联");
        db.update("UPDATE product_entry_task SET source_kind='pdf_closed',revision=revision+1 WHERE task_id=?",id);
        db.update("UPDATE product_entry_draft SET state='excluded' WHERE task_id=? AND target_id IS NULL",id);
        db.update("DELETE FROM entry_pdf_asset WHERE task_id=?",id);
        db.update("DELETE FROM entry_single_media WHERE owner_id=? AND locator->>'pdfTask'=?",owner(),id);
    }
}
