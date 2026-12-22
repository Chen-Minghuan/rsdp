package com.rsdp.service.entry;

import com.rsdp.service.product.ProductService;

import com.rsdp.dto.request.SingleEntry;
import com.rsdp.dto.request.SingleEntry.*;
import com.rsdp.exception.BusinessException;
import com.rsdp.security.Permissions;
import com.rsdp.security.SecurityOperatorContext;
import com.rsdp.security.datascope.DataScopeHelper;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

import static com.rsdp.security.SecurityOperatorContext.*;

/** 草稿与 HTML 表单同生命周期。正式版本只由服务端读取，不能从客户端覆盖基线。 */
@Service
@RequiredArgsConstructor
@Transactional
public class SingleEntryService {
    private final ProductEntryLedger ledger;
    private final JdbcTemplate db;
    private final SingleProductWriter writer;
    private final SingleEntryMaintenance maintenance;
    private final SingleEntryMedia media;
    private final DataScopeHelper scope;
    private final ProductService products;
    private final EntryMedia jobs;

    public record Original(String target, String version, String status, boolean derived, SingleEntry form) {}
    record FrozenPrices(Map<String,java.math.BigDecimal> values) {}
    record Settings(Original original, String factory, int operatorVersion) {}
    public record Task(String task, long revision, Original original, String factory, SingleEntry form, String result) {}
    public record Summary(UUID token, List<String> sizes, List<String> warnings, Map<String,java.math.BigDecimal> salePrices) {}

    static String owner() {
        String owner = currentUserId();
        if (owner == null || !(isPlatformStaff() || isCurrentUserFactoryAdmin()))
            throw new BusinessException(403, "无单品录入权限");
        return owner;
    }

    private int authorize(String target, String factory) {
        owner();
        if (!hasAuthority(target == null ? Permissions.PRODUCT_CREATE : Permissions.PRODUCT_UPDATE))
            throw new BusinessException(403, "商品权限不足");
        if (!isPlatformStaff()) {
            if (factory == null || !scope.canAccessFactory(factory)) throw new BusinessException(403, "请选择授权工厂");
            products.validateFactoryEntryOwnership(factory);
        }
        if (target != null) writer.authorize(target, factory);
        var versions = db.queryForList("SELECT coalesce(token_version,0) FROM sys_user WHERE user_id=? AND status='active'",
            Integer.class, owner());
        if (versions.isEmpty()) throw new BusinessException(403, "账号已失效");
        return versions.getFirst();
    }

    /** 只读载入，不创建空任务。 */
    public Original original(String target, String factory) {
        authorize(target, factory);
        return writer.original(target);
    }

    /** 只列出本人的未完成单品，不返回报价。 */
    public List<Map<String,Object>> list() {
        var rows=db.queryForList("""
            SELECT t.task_id AS task,t.updated_at AS saved,t.revision,t.settings_cipher,d.payload_cipher
            FROM product_entry_task t JOIN product_entry_draft d USING(task_id)
            WHERE t.source_kind='single' AND t.owner_id=? AND d.state='ready'
            AND t.updated_at>now()-interval '30 days' ORDER BY t.updated_at DESC
            """, owner());
        var visible=new ArrayList<Map<String,Object>>();
        int operatorVersion=db.queryForObject("SELECT coalesce(token_version,0) FROM sys_user WHERE user_id=? AND status='active'",Integer.class,owner());
        for (var row:rows) {
            var s=ledger.open((String)row.remove("settings_cipher"),Settings.class);
            var f=ledger.open((String)row.remove("payload_cipher"),SingleEntry.class);
            try {
                if (!hasAuthority(s.original.target==null?Permissions.PRODUCT_CREATE:Permissions.PRODUCT_UPDATE)) continue;
                if (!isPlatformStaff() && !scope.canAccessFactory(s.factory)) continue;
                if (s.original.target!=null) writer.readable(s.original.target,s.factory);
                if (s.operatorVersion!=operatorVersion) continue;
                writer.checkScope(f,s.factory,s.original.form);
            } catch (BusinessException denied) { continue; }
            row.put("name",f.productName());
            row.put("editing",s.original.target!=null);
            row.put("variants",f.variants().size());
            row.put("ready",f.variants().stream().filter(v->v.name()!=null && !v.name().isBlank() && v.material()!=null).count());
            row.put("cover",f.pictures().stream().sorted(Comparator.comparing(Picture::primary).reversed())
                .map(Picture::id).findFirst().orElse(null));
            visible.add(row);
        }
        return visible;
    }

    private Settings settings(String task) {
        ledger.lock(task,owner());
        var cipher=db.queryForList("""
            SELECT settings_cipher FROM product_entry_task WHERE task_id=? AND source_kind='single'
              AND updated_at>now()-interval '30 days'
            """,String.class,task);
        if (cipher.isEmpty()) throw new BusinessException(410,"单品草稿不存在或已过期");
        var s=ledger.open(cipher.getFirst(),Settings.class);
        if (authorize(s.original.target,s.factory)!=s.operatorVersion)
            throw new BusinessException(403,"授权已变化，请重新加载商品");
        return s;
    }

    /** 获取保存值和原始快照，断网重开也能查询确认结果。 */
    public Task get(String task) {
        var s=settings(task);
        var form=ledger.open(db.queryForObject("SELECT payload_cipher FROM product_entry_draft WHERE task_id=?",
            String.class,task),SingleEntry.class);
        writer.checkScope(form,s.factory,s.original.form);
        if (s.original.form!=null) writer.checkScope(s.original.form,s.factory,s.original.form);
        return new Task(task,ledger.lock(task,owner()),s.original,s.factory,form,ledger.drafts(task).getFirst().target());
    }

    /** 不完整表单也可暂存。续办必须携带原任务版本及同一目标。 */
    public Task save(Save input) {
        String task=input.task();
        Settings s;
        if (task==null) {
            int version=authorize(input.target(),input.factory());
            Original base=input.target()==null ? new Original(null,null,null,true,null) : writer.original(input.target());
            if (!Objects.equals(input.version(),base.version)) throw conflict();
            s=new Settings(base,input.factory(),version);
            task="single-"+UUID.randomUUID();
            db.update("""
                INSERT INTO product_entry_task(task_id,owner_id,source_kind,settings_cipher)
                VALUES(?,?,'single',?)
                """,task,owner(),ledger.seal(s));
        } else {
            s=settings(task);
            ledger.editable(task,owner(),input.revision());
            if (!Objects.equals(s.original.target,input.target()) || !Objects.equals(s.original.version,input.version())
                    || !Objects.equals(input.factory(),s.factory) || ledger.drafts(task).getFirst().target()!=null)
                throw conflict();
            db.update("UPDATE product_entry_task SET revision=revision+1,updated_at=now() WHERE task_id=?",task);
        }
        writer.checkScope(input.form(),s.factory,s.original.form);
        media.retain(input.form());
        ledger.replace(task,List.of(new ProductEntryLedger.Input(List.of(1),input.form(),null,false)));
        return get(task);
    }

    /** 仅允许放弃未确认的本人草稿。 */
    public void discard(String task,long revision) {
        settings(task);
        ledger.editable(task,owner(),revision);
        if (ledger.drafts(task).getFirst().target()!=null) throw conflict();
        db.update("DELETE FROM product_entry_confirmation WHERE task_id=?",task);
        db.update("DELETE FROM product_entry_draft WHERE task_id=?",task);
        db.update("DELETE FROM product_entry_task WHERE task_id=?",task);
    }

    private static BusinessException conflict() {
        return new BusinessException(409,"商品或草稿已变更，请打开最新资料核对");
    }

    private boolean vectorOnly(Task task) {
        return task.form.vectorize() && writer.unchanged(task.form,task.original.form);
    }

    private List<String> check(Task task,List<String> warnings) {
        if (task.result!=null || (!task.form.vectorize() && writer.unchanged(task.form,task.original.form))) throw new BusinessException("没有待确认的修改");
        if (task.original.target!=null && !writer.version(task.original.target).equals(task.original.version)) throw conflict();
        if (vectorOnly(task)) {
            if (!jobs.hasCover(task.original.target)) throw new BusinessException("请先设置款式封面再补齐检索向量");
            warnings.add("仅补齐当前封面的检索向量。已完成或正在处理的任务不会重复执行。");
            return List.of();
        }
        writer.validate(task.form,task.original.form,task.original.target,task.factory);
        media.validate(task.form,task.original.form);
        return writer.sizes(task.form,task.original.form,task.original.target,warnings);
    }

    private Map<String,java.math.BigDecimal> previewPrices(Task task) {
        return vectorOnly(task)?Map.of():writer.salePrices(task.form,task.original.derived);
    }

    /** 冻结版本，返回清洗后的尺寸及非阻断提示。 */
    public Summary preview(String id,long revision) {
        var task=get(id);
        var warnings=new ArrayList<String>();
        var sizes=check(task,warnings);
        if (task.original.target!=null && maintenance.referenced(task.original.target))
            warnings.add("该商品已有方案、订单或报价记录。本次只维护当前商品，历史快照不回写。");
        if (task.form.pictures().isEmpty()) warnings.add("未设置商品图片，可后补");
        var prices=previewPrices(task);
        var token=ledger.preview(id,owner(),revision,List.of(ledger.drafts(id).getFirst().id()),new FrozenPrices(prices));
        return new Summary(token,sizes,warnings,prices);
    }

    /** 锁住任务和正式商品后重新验证，确认、审计及成功记录原子提交。 */
    public String confirm(String id,Confirm input) {
        var task=get(id);
        return ledger.single(id,owner(),input.token(),input.requestId(),snapshot -> {
            check(task,new ArrayList<>());
            var prices=previewPrices(task);
            if (!ledger.open(snapshot,FrozenPrices.class).values().equals(prices))
                throw new BusinessException(409,"系统定价已变化，请重新核对售价");
        },work -> {
            if (vectorOnly(task)) {
                jobs.missing(work.id(),task.original.target,false,true,currentUsername());
                return task.original.target;
            }
            var result=writer.write(task,work.id());
            media.apply(task,result.target(),result.variants(),work.id());
            if (task.form.vectorize())
                jobs.missing(work.id(),result.target(),false,true,SecurityOperatorContext.currentUsername());
            return result.target();
        });
    }
}
