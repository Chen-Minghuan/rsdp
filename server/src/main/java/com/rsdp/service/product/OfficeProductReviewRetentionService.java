package com.rsdp.service.product;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;
import java.util.UUID;

/** 清理已满七天的 Office 商品审核单，保留审核结论与幂等回执。 */
@Service
@RequiredArgsConstructor
public class OfficeProductReviewRetentionService {
    private final NamedParameterJdbcTemplate jdbc;

    /** 原子记录审核结论并删除审核单、候选快照和审核图片。 */
    @Transactional
    public int purgeCompleted(int batchSize) {
        if (batchSize < 1) {
            return 0;
        }
        var limit = Map.of("limit", batchSize);
        // 早期被新版替代的旧项没有处理时间，从首次清理发现起保留七天。
        jdbc.update("""
            with legacy as (
                select item_id from office_product_review_item
                where state = 'SUPERSEDED' and reviewed_at is null
                order by item_id limit :limit for update skip locked
            )
            update office_product_review_item i set reviewed_at = statement_timestamp()
            from legacy where i.item_id = legacy.item_id
            """, limit);

        var reviewIds = jdbc.query("""
            select r.review_id from office_product_review r
            where exists (select 1 from office_product_review_item i where i.review_id = r.review_id)
              and not exists (
                  select 1 from office_product_review_item i where i.review_id = r.review_id
                  and (i.state = 'PENDING' or i.reviewed_at is null
                       or i.reviewed_at > statement_timestamp() - interval '168 hours')
              )
            order by r.created_at, r.review_id limit :limit for update of r skip locked
            """, limit, (row, index) -> row.getObject("review_id", UUID.class));
        if (reviewIds.isEmpty()) {
            return 0;
        }

        var batch = Map.of("ids", reviewIds);
        jdbc.update("""
            insert into office_product_review_receipt
                (review_id, workspace_id, batch_id, actor_id, request_hash, completed_at, decisions)
            select r.review_id, r.workspace_id, r.batch_id, r.actor_id, r.request_hash, max(i.reviewed_at),
                jsonb_agg(jsonb_strip_nulls(jsonb_build_object(
                    'officeProductId', i.office_product_id, 'sourceRevision', i.source_revision, 'state', i.state,
                    'reviewerId', i.reviewer_id, 'reviewedAt', i.reviewed_at, 'reason', i.reason, 'rspuId', i.rspu_id
                )) order by i.item_id)
            from office_product_review r join office_product_review_item i on i.review_id = r.review_id
            where r.review_id in (:ids) group by r.review_id
            """, batch);
        jdbc.update("""
            delete from office_product_review_image image using office_product_review_item item
            where image.item_id = item.item_id and item.review_id in (:ids)
            """, batch);
        jdbc.update("delete from office_product_review_item where review_id in (:ids)", batch);
        return jdbc.update("delete from office_product_review where review_id in (:ids)", batch);
    }
}
