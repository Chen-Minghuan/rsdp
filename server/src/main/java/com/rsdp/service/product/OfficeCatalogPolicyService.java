package com.rsdp.service.product;

import com.rsdp.service.system.AuditLogService;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.dto.response.OfficeCatalogPolicyResponse;
import com.rsdp.dto.response.OfficeCatalogPolicyResponse.Link;
import com.rsdp.dto.response.OfficeCatalogPolicyResponse.Price;
import com.rsdp.exception.BusinessException;
import com.rsdp.security.SecurityOperatorContext;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class OfficeCatalogPolicyService {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final AuditLogService audit;

    private record PriceAudit(String workspaceId, BigDecimal amount) {}

    /** A consistent view of confirmed mappings and currently authorized Office prices. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public OfficeCatalogPolicyResponse policy(String workspace) {
        var links = jdbc.query("""
            select office_product_id, rspu_id, variant_mapping::text from office_product_review_source
            where workspace_id = ? and rspu_id is not null order by office_product_id
            """, (row, index) -> new Link(row.getString(1), row.getString(2), variants(row.getString(3))), workspace);
        var prices = jdbc.query("""
            select v.rspu_id, v.variant_id, p.amount from office_catalog_display_price p
            join rspu_variant v on v.variant_id = p.variant_id
            join rspu_master m on m.rspu_id = v.rspu_id
            where p.workspace_id = ? and m.status = 'active' and m.deleted_at is null
                and v.status = 'active' and v.deleted_at is null
                and not exists (select 1 from office_product_review_source s
                    where s.workspace_id = p.workspace_id and s.rspu_id = v.rspu_id)
            order by v.variant_id
            """, (row, index) -> new Price(row.getString(1), row.getString(2), row.getBigDecimal(3)), workspace);
        return new OfficeCatalogPolicyResponse(links, prices);
    }

    /** Returns existing grants, including grants currently suspended by product availability. */
    public List<Price> configuredPrices(String workspace, String rspuId) {
        return jdbc.query("""
            select v.rspu_id, v.variant_id, p.amount from office_catalog_display_price p
            join rspu_variant v on v.variant_id = p.variant_id
            where p.workspace_id = ? and v.rspu_id = ? order by v.variant_id
            """, (row, index) -> new Price(row.getString(1), row.getString(2), row.getBigDecimal(3)), workspace, rspuId);
    }

    /** Sets or revokes one Office display price and records the administrator's change. */
    @Transactional
    public void changePrice(String workspace, String variant, BigDecimal amount) {
        if (amount != null && (amount.signum() <= 0 || amount.stripTrailingZeros().scale() > 2
                || amount.compareTo(new BigDecimal("9999999999.99")) > 0)) {
            throw new BusinessException("Office 展示价须大于 0，最多两位小数");
        }
        if (jdbc.queryForList("select variant_id from rspu_variant where variant_id = ? for update", String.class, variant).isEmpty()) {
            throw new BusinessException("商品规格不存在");
        }
        var existing = jdbc.queryForList("select amount from office_catalog_display_price where workspace_id = ? and variant_id = ?",
            BigDecimal.class, workspace, variant);
        BigDecimal before = existing.isEmpty() ? null : existing.getFirst();
        if (amount == null) {
            if (before == null) return;
            jdbc.update("delete from office_catalog_display_price where workspace_id = ? and variant_id = ?", workspace, variant);
        } else {
            if (before != null && before.compareTo(amount) == 0) return;
            jdbc.update("""
                insert into office_catalog_display_price(workspace_id, variant_id, amount) values (?, ?, ?)
                on conflict (workspace_id, variant_id) do update set amount = excluded.amount
                """, workspace, variant, amount);
        }
        audit.logUpdate("office_catalog_display_price", variant,
            new PriceAudit(workspace, before), new PriceAudit(workspace, amount), SecurityOperatorContext.currentUsername());
    }

    private Map<String, String> variants(String value) {
        try {
            return json.readValue(value, new TypeReference<>() {});
        } catch (JsonProcessingException invalid) {
            throw new IllegalStateException("Office 商品关联数据无效", invalid);
        }
    }
}
