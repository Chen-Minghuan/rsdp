package com.rsdp.service.entry;

import com.rsdp.service.ai.AiCallLedger;
import com.rsdp.service.identity.SecurityUserDetailsService;
import com.rsdp.service.product.ProductQueryService;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.rsdp.entity.RspuMaster;
import com.rsdp.exception.BusinessException;
import com.rsdp.mapper.RspuMapper;
import com.rsdp.security.SecurityOperatorContext;
import com.rsdp.security.datascope.DataScopeHelper;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.*;

/** 在商品范围内按最新主图复核，批量操作逐款隔离。 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ProductAiService {
    private final ProductAiReport reports;
    private final AiCallLedger ledger;
    private final RspuMapper products;
    private final ProductAiReview reviews;
    private final EntryMedia media;
    private final DataScopeHelper access;
    private final ProductQueryService query;
    private final SecurityUserDetailsService users;
    private final PlatformTransactionManager transactions;
    private final JdbcTemplate db;

    @Value("${rsdp.ai.auto-adopt-scopes:}")
    private String scopes;
    @Value("${rsdp.ai.auto-review-fields:}")
    private String manualFields="";
    @Value("${rsdp.ai.mock.enabled:false}")
    private boolean mock;

    public record Selection(@NotBlank @Size(max=64) String rspuId,@Size(max=64) String taskId,
                            @Size(max=64) String imageId,Long revision,
                            @Size(max=12) List<@NotBlank @Size(max=12) String> fields) {
        /** 兼容原有完整建议和任务操作。 */
        public Selection(String rspuId,String taskId,String imageId,Long revision) {
            this(rspuId,taskId,imageId,revision,null);
        }
    }
    public record Command(@NotNull Action action,@NotEmpty @Size(max=500) List<@Valid @NotNull Selection> items,
                          boolean extras) {}
    public enum Action { adopt, missing, retry, recognize, vector, fill }
    public record Skipped(String rspuId,String reason) {}
    public record Outcome(int processed,List<Skipped> skipped) {}

    /** 按商品维护范围汇总质量及费用。 */
    public com.rsdp.dto.response.AiReport report(com.rsdp.dto.request.AiReportQuery query) {
        return reports.report(query);
    }

    public record Feedback(@NotNull @Valid Selection item,
        @NotEmpty @Size(max=12) Map<@Pattern(regexp="[A-F]|type|style|color|material|fabric|scene") String,@NotNull Verdict> verdicts) {}
    public enum Verdict { correct, incorrect, corrected }

    /** 人工逐字段判定原建议，不写商品。更改结论时该任务该字段仅计最后一次。 */
    @org.springframework.transaction.annotation.Transactional
    public boolean feedback(Feedback request) {
        var item=request.item();
        var row=lock(item.rspuId());
        if (item.taskId()==null || !item.taskId().equals(row.get("suggestionTaskId"))
                || !Objects.equals(item.revision(),row.get("revision")) || !Objects.equals(item.imageId(),row.get("imageId"))
                || !(row.get("fieldSuggestions") instanceof Map<?,?> tags))
            throw new BusinessException("建议已过期，请刷新");
        for (var entry:request.verdicts().entrySet()) {
            if (!(tags.get(entry.getKey()) instanceof List<?> values) || values.isEmpty())
                throw new BusinessException("该字段没有可评测的建议");
            db.update("""
                INSERT INTO ai_field_review(task_id,rspu_id,category_code,model,field_name,verdict,reviewer)
                VALUES(?,?,?,?,?,?,?) ON CONFLICT(task_id,field_name) DO UPDATE
                  SET verdict=excluded.verdict,reviewer=excluded.reviewer,reviewed_at=clock_timestamp()
                """,row.get("visionTaskId"),item.rspuId(),row.get("category"),Objects.toString(row.get("model"),"unknown"),
                entry.getKey(),entry.getValue().name(),SecurityOperatorContext.currentUsername());
        }
        return true;
    }

    /** 批量预览仅返回当前有维护权的商品，不读取原工作簿、报价或模型原文。 */
    public List<Map<String,Object>> preview(List<String> ids) {
        var managed=new ArrayList<String>();
        var visible=products.selectList(new QueryWrapper<RspuMaster>().in("rspu_id",ids)
            .select("rspu_id","owner_type","owner_factory_code","owner_verified"));
        for (var item:visible) {
            try {
                access.assertCanManageRspu(item);
                managed.add(item.getRspuId());
            } catch (BusinessException ignored) {
                // 不区分失权和不存在，其他商品仍可处理。
            }
        }
        var rows=reviews.catalog(managed);
        for (var row:rows) {
            row.put("chatEstimate",ledger.unit(false));
            row.put("vectorEstimate",ledger.unit(true));
            row.remove("draft");
            row.remove("batch");
        }
        return rows;
    }

    /** 只接受商品和预览版本，标签始终从服务端读取。强制重识别仅供单款显式调用。 */
    public Outcome execute(Command command) {
        if (command.action()==Action.recognize && command.items().size()!=1)
            throw new BusinessException("重新识别仅支持单个商品");
        if (command.items().stream().map(Selection::rspuId).distinct().count()!=command.items().size())
            throw new BusinessException("商品不可重复");
        var skipped=new ArrayList<Skipped>();
        var tx=new TransactionTemplate(transactions);
        for (var item:command.items()) {
            try {
                tx.executeWithoutResult(status->process(item,command));
            } catch (BusinessException ex) {
                skipped.add(new Skipped(item.rspuId(),ex.getMessage()));
            } catch (RuntimeException ex) {
                log.warn("商品识别操作失败 rspu={}",item.rspuId(),ex);
                skipped.add(new Skipped(item.rspuId(),"提交失败，请刷新后重试"));
            }
        }
        return new Outcome(command.items().size()-skipped.size(),skipped);
    }

    private Map<String,Object> lock(String target) {
        var product=products.selectForUpdate(target);
        if (product==null) throw new BusinessException("商品已失效");
        access.assertCanManageRspu(product);
        db.queryForList("SELECT image_id FROM image_assets WHERE rspu_id=? AND is_primary AND deleted_at IS NULL FOR UPDATE",target);
        var row=reviews.one(target);
        if (Boolean.TRUE.equals(row.get("running"))) throw new BusinessException("已有识别任务在途");
        if (row.get("imageId")==null) throw new BusinessException("商品没有主图");
        return row;
    }

    private void process(Selection item,Command command) {
        String id=item.rspuId();
        var row=lock(id);
        boolean useSuggestion=command.action()==Action.adopt || command.action()==Action.fill;
        if (!Objects.equals(row.get(useSuggestion?"suggestionTaskId":"taskId"),item.taskId())
            || !Objects.equals(row.get("imageId"),item.imageId())
            || !Objects.equals(row.get("revision"),item.revision()))
            throw new BusinessException("任务或主图已变化，请刷新");
        if (command.action()==Action.vector) {
            if (Boolean.TRUE.equals(row.get("vectorReady"))) throw new BusinessException("已有当前主图向量");
            media.queueCatalog(id,row,false,true);
            return;
        }
        if (command.action()==Action.fill) {
            if (item.taskId()==null) throw new BusinessException("缺少建议版本");
            var change=reviews.fill(row,item.fields());
            apply(row,item.taskId(),change,false,item.fields());
            return;
        }
        if (command.action()==Action.adopt) {
            save(row,item.taskId(),false,command.extras());
            return;
        }
        if (command.action()==Action.retry) {
            media.retry(id,row);
            return;
        }
        if (command.action()==Action.missing && (Boolean.TRUE.equals(row.get("visionReady")) || Boolean.TRUE.equals(row.get("legacy"))))
            throw new BusinessException("已有有效识别结果");
        media.queueCatalog(id,row,true,false);
    }

    private void save(Map<String,Object> row,String taskId,boolean automatic,boolean extras) {
        var request=reviews.change(row,taskId,extras);
        if (automatic) {
            String scope=row.get("model")+"/"+row.get("category")+"/";
            var permitted=Arrays.stream(scopes.split(",")).map(String::strip).toList();
            if (!permitted.contains(scope+"color") || ProductAiFields.manual(manualFields,row,"color")) request.setColorPrimaryName(null);
            if (!permitted.contains(scope+"fabric") || ProductAiFields.manual(manualFields,row,"fabric")) request.setFabricTags(null);
            if (!permitted.contains(scope+"scene") || ProductAiFields.manual(manualFields,row,"scene")) request.setSceneTags(null);
        }
        apply(row,taskId,request,automatic,null);
    }

    private void apply(Map<String,Object> row,String taskId,com.rsdp.dto.request.ProductUpdateRequest request,
                       boolean automatic,List<String> fields) {
        var warning=query.applyRecognition((String)row.get("rspuId"),request,automatic);
        if (warning!=null && !warning.isBlank()) throw new BusinessException("六维建议需逐项核对");
        reviews.adopted(taskId,request,fields,automatic);
    }

    boolean allowed(Map<String,Object> row) {
        if (ProductAiReview.AXES.stream().anyMatch(k->ProductAiFields.manual(manualFields,row,k))
            || Boolean.TRUE.equals(row.get("fillType")) && ProductAiFields.manual(manualFields,row,"type")
            || Boolean.TRUE.equals(row.get("fillStyle")) && ProductAiFields.manual(manualFields,row,"style")) return false;
        return !mock && row.get("model") instanceof String model && !model.isBlank() && !"disabled".equalsIgnoreCase(model)
            && Boolean.TRUE.equals(row.get("canAdopt")) && Boolean.TRUE.equals(row.get("reliable"))
            && "done".equals(row.get("status")) && "smart".equals(row.get("mode"))
            && Arrays.stream(scopes.split(",")).map(String::strip)
                .anyMatch(key->key.equals(row.get("model")+"/"+row.get("category")));
    }

    /** 异步完成后重新加载操作人和权限。未验收或失权时保留建议，不影响识别结果。 */
    @EventListener
    public void onSmartReview(EntryMediaProcessor.SmartReview event) {
        var previous=SecurityContextHolder.getContext();
        String note="未达到已验收的自动采纳条件，请人工复核";
        try {
            if (!allowed(reviews.one(event.target()))) return;
            var user=users.loadUserByUsername(event.username());
            if (!user.isEnabled()) return;
            var context=SecurityContextHolder.createEmptyContext();
            context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(user,null,user.getAuthorities()));
            SecurityContextHolder.setContext(context);
            if (!event.owner().equals(SecurityOperatorContext.currentUserId())
                || !SecurityOperatorContext.hasAuthority("product:update") || !SecurityOperatorContext.hasAuthority("product:import")) return;
            new TransactionTemplate(transactions).executeWithoutResult(status->{
                var row=lock(event.target());
                if (!allowed(row) || !Boolean.TRUE.equals(db.queryForObject("""
                    SELECT EXISTS (SELECT FROM product_entry_task e JOIN product_entry_draft d USING(task_id)
                        JOIN rspu_factory_mapping m ON m.factory_code=e.factory_code AND m.rspu_id=d.target_id AND m.status='active'
                        WHERE d.draft_id=? AND e.owner_id=? AND d.target_id=? AND d.state='done' AND e.source_kind='excel')
                    """,Boolean.class,row.get("draft"),event.owner(),event.target())))
                    throw new BusinessException("录入来源已变更");
                save(row,event.taskId(),true,true);
                if (db.update("""
                    UPDATE async_task SET result_data=(result_data-'autoNote') || jsonb_build_object('automatic',true)
                    WHERE task_id=? AND completed_at > clock_timestamp()-make_interval(secs => ?)
                    """,event.taskId(),ProductAiReview.AUTO_SECONDS)!=1)
                    throw new BusinessException("智能采纳超时，已转人工复核");
            });
            note=null;
        } catch (RuntimeException ex) {
            log.warn("自动采纳转人工 task={}",event.taskId(),ex);
            note="权限、商品或建议需重新核对";
        } finally {
            SecurityContextHolder.setContext(previous);
            if (note!=null) db.update("UPDATE async_task SET result_data=result_data || jsonb_build_object('autoNote',?::text) WHERE task_id=?",
                note,event.taskId());
        }
    }
}
