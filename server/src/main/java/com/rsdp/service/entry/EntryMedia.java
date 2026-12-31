package com.rsdp.service.entry;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.dto.request.EntryTaskRequest;
import com.rsdp.entity.AsyncTask;
import com.rsdp.entity.ImageAssets;
import com.rsdp.exception.BusinessException;
import com.rsdp.mapper.AsyncTaskMapper;
import com.rsdp.mapper.ImageAssetsMapper;
import com.rsdp.security.SecurityOperatorContext;
import com.rsdp.util.IdGenerator;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 在组事务内确定封面、登记任务，提交后才投递。规格图仍保留原用途与所有关联。 */
@Service
@RequiredArgsConstructor
class EntryMedia {
    private final ImageAssetsMapper images;
    private final AsyncTaskMapper tasks;
    private final EntryMediaProcessor processor;
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final ProductEntryLedger ledger;
    private final ProductAiReview reviews;

    private ImageAssets current(String target) {
        return images.selectOne(new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<ImageAssets>()
            .eq("rspu_id",target).eq("is_primary",true).orderByAsc("image_id").last("LIMIT 1"));
    }

    boolean hasCover(String target) {
        return current(target)!=null;
    }

    // 仅确定展示封面，不发起模型任务。补图前和最终入库共用相同的优先级。
    ImageAssets ensureCover(String target) {
        ImageAssets cover=current(target);
        if (cover==null) {
            var candidates=images.selectCoverCandidates(List.of(target));
            if (candidates.isEmpty()) return null;
            cover=candidates.getFirst();
            // 款式封面和规格主图独立。沿用规格图作展示封面，不改变原图及规格主图优先级。
            db.update("UPDATE image_assets SET is_primary=true WHERE image_id=? AND rspu_id=? AND deleted_at IS NULL",
                cover.getImageId(),target);
            db.update("""
                UPDATE product_image_binding SET is_primary=true
                WHERE image_id=? AND rspu_id=? AND role='style' AND variant_id IS NULL
                """,cover.getImageId(),target);
        }
        return cover;
    }

    boolean finish(UUID draft,String target,EntryTaskRequest form) {
        var cover=ensureCover(target);
        if (cover==null) return false;
        if (form.recognize() || form.vectorize()) {
            enqueue(draft,target,cover,form.recognize(),form.vectorize(),"initial",SecurityOperatorContext.currentUsername(),form.reviewMode());
        }
        return true;
    }

    // 调用者持有商品行锁。补跑只处理本次明确指定、且当前封面尚未完成的步骤。
    boolean missing(UUID draft,String target,boolean recognize,boolean vectorize,String operator) {
        var cover=current(target);
        if (cover==null) return false;
        var row=reviews.one(target);
        if (Boolean.TRUE.equals(row.get("running"))) return false;
        boolean vision=recognize && !Boolean.TRUE.equals(row.get("visionReady")) && !Boolean.TRUE.equals(row.get("legacy"));
        boolean vector=vectorize && !Boolean.TRUE.equals(row.get("vectorReady"));
        if (!vision && !vector) return false;
        enqueue(draft,target,cover,vision,vector,UUID.randomUUID().toString(),
            operator,(String)row.get("mode"));
        return true;
    }

    private String originalMode(UUID draft) {
        var cipher=db.queryForObject("""
            SELECT t.settings_cipher FROM product_entry_task t JOIN product_entry_draft d USING(task_id) WHERE d.draft_id=?
            """,String.class,draft);
        try {
            return ledger.open(cipher,EntryTaskRequest.class).reviewMode();
        } catch (RuntimeException ex) {
            return "manual";
        }
    }

    private void enqueue(UUID draft,String target,ImageAssets cover,boolean recognize,boolean vectorize,
                         String attempt,String operator,String mode) {
        String channel=draft==null?"catalog":db.queryForObject("""
            SELECT t.source_kind FROM product_entry_task t JOIN product_entry_draft d USING(task_id) WHERE d.draft_id=?
            """,String.class,draft);
        var input=json.createObjectNode().put("source",draft==null?"catalog":"pdf".equals(channel)?"pdf_entry":"single".equals(channel)?"single_entry":"excel_import")
            .put("rspuId",target).put("imageId",cover.getImageId()).put("objectKey",cover.getStoragePath())
            .put("revision",cover.getContentRevision()).put("recognize",recognize).put("vectorize",vectorize);
        if (draft!=null) input.put("entryDraft",draft.toString());
        if (mode==null && "excel".equals(channel) && !"initial".equals(attempt)) mode=originalMode(draft);
        input.put("reviewMode",mode==null ? "manual" : mode);
        if (recognize && "excel".equals(channel) && "smart".equals(mode) && SecurityOperatorContext.hasAuthority("product:update")
                && SecurityOperatorContext.hasAuthority("product:import")) {
            input.put("reviewOwner",SecurityOperatorContext.currentUserId());
        }
        var task=new AsyncTask();
        task.setTaskType("entry_media");
        task.setTaskId(IdGenerator.taskId());
        task.setStatus("pending");
        task.setProgress(0);
        task.setInputData(input.toString());
        task.setCreatedBy(operator);
        task.setCreatedAt(LocalDateTime.now());
        task.setIdempotencyKey("entry-media:"+draft+":"+attempt);
        tasks.insert(task);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            /** 只有本组提交成功后才能发送图片，队列拒绝不能倒置商品成功状态。 */
            @Override public void afterCommit() {
                try {
                    processor.run(task.getTaskId());
                } catch (org.springframework.core.task.TaskRejectedException ex) {
                    processor.reject(task.getTaskId());
                }
            }
        });
    }

    // 仅在持有商品及封面锁、核对最新任务后调用。产品库不伪造工作簿来源。
    void queueCatalog(String target,Map<String,Object> row,boolean recognize,boolean vectorize) {
        var cover=current(target);
        if (cover==null || !cover.getImageId().equals(row.get("imageId"))
                || !java.util.Objects.equals(cover.getContentRevision(),row.get("revision")))
            throw new BusinessException("主图已改变，请重新核对商品");
        enqueue((UUID)row.get("draft"),target,cover,recognize,vectorize,UUID.randomUUID().toString(),
            SecurityOperatorContext.currentUsername(),(String)row.get("mode"));
    }

    void retry(String target,Map<String,Object> row) {
        if (!Boolean.TRUE.equals(row.get("retryable"))) throw new BusinessException("没有可重试的失败步骤");
        queueCatalog(target,row,Boolean.TRUE.equals(row.get("retryVision")),Boolean.TRUE.equals(row.get("retryVector")));
    }

    List<Map<String,Object>> jobs(String batch) {
        return reviews.batch(batch);
    }

    void adopt(String batch,ProductEntryService.Adoption item,String target) {
        var row=item.complete() ? reviews.forAutomatic(target) : reviews.one(target);
        if (!item.draft().equals(row.get("draft")) || !batch.equals(row.get("batch")))
            throw new BusinessException("任务来源已变更");
        if (!item.complete()) {
            reviews.adopt(row,item.taskId(),false);
            return;
        }
        if (!item.taskId().equals(row.get("suggestionTaskId")) || Boolean.TRUE.equals(row.get("autoPending"))
                || !Boolean.TRUE.equals(row.get("canComplete")) || !reviews.saveAutomatic(row,null))
            throw new BusinessException("当前主图没有可补齐的识别信息");
    }

    void retry(UUID draft,String target,String previous) {
        var latest=reviews.one(target);
        if (!draft.equals(latest.get("draft")) || !previous.equals(latest.get("taskId")))
            throw new BusinessException("任务已变化，请刷新");
        retry(target,latest);
    }
}
