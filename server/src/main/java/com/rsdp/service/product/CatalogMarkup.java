package com.rsdp.service.product;

import com.rsdp.service.pricing.PricingService;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.rsdp.entity.RskuSupply;
import com.rsdp.entity.RspuMaster;
import com.rsdp.mapper.RskuSupplyMapper;
import com.rsdp.util.RskuAvailability;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.*;

/** 只向目录返回已换算的售价。未指定配置时按当前可售的供应显示起价。 */
@Service
@RequiredArgsConstructor
class CatalogMarkup {
    private final RskuSupplyMapper supplies;
    private final PricingService pricing;
    private final com.rsdp.mapper.RspuMapper products;
    private final org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate db;

    // 价格筛选沿用现有款式投影，倍率优先使用品类规则，与 PricingService 同步。
    static final String DISPLAY_SQL="(CASE WHEN derived_pricing THEN "
        + "(SELECT sale_price FROM entry_catalog_sale sc WHERE sc.rspu_id=rspu_master.rspu_id) ELSE retail_price END)";

    // 价格投影不区分含税、变体可售状态或工厂。仅对不能直接使用投影的款式批量重算，
    // 通过绑定参数带入数据库分页。没有可售价格也要显式返回 null，避免回落到成本投影。
    Map<String,BigDecimal> priceOverrides(String factory) {
        var query=new QueryWrapper<RspuMaster>().select("rspu_id","category_code","derived_pricing")
            .eq("derived_pricing",true);
        if (factory!=null) {
            query.apply("""
                rspu_id IN (SELECT rspu_id FROM rsku_supply WHERE factory_code={0} AND deleted_at IS NULL
                    UNION SELECT v.rspu_id FROM supply_bundle b JOIN rspu_variant v ON v.variant_id=b.variant_id
                    WHERE b.factory_code={0} AND v.deleted_at IS NULL)
                """,factory);
        } else {
            query.inSql("rspu_id","""
                SELECT v.rspu_id FROM supply_bundle b JOIN rspu_variant v ON v.variant_id=b.variant_id
                    WHERE b.pricing_mode='components' AND v.deleted_at IS NULL
                UNION SELECT s.rspu_id FROM rsku_supply s
                    LEFT JOIN rspu_variant v ON v.variant_id=s.variant_id AND v.rspu_id=s.rspu_id
                    LEFT JOIN rspu_price_summary ps ON ps.rspu_id=s.rspu_id
                    WHERE s.deleted_at IS NULL AND s.status='active' AND s.currency_code='CNY'
                      AND s.factory_price IS NOT NULL AND (s.tax_included IS NOT TRUE OR v.variant_id IS NULL
                        OR v.status IS DISTINCT FROM 'active' OR v.deleted_at IS NOT NULL
                        OR s.effective_from IS NOT NULL OR s.effective_to IS NOT NULL OR ps.min_factory_price IS NULL)
                """);
        }
        var exceptions=products.selectList(query);
        if (exceptions.isEmpty()) return Map.of();
        Map<String,BigDecimal> result=new HashMap<>();
        for (int start=0; start<exceptions.size(); start+=200) {
            var group=exceptions.subList(start,Math.min(exceptions.size(),start+200));
            var amounts=prices(group,false,factory);
            group.forEach(v->result.put(v.getRspuId(),amounts.get(v.getRspuId())));
        }
        return result;
    }

    Map<String,BigDecimal> prices(Collection<RspuMaster> products,boolean byVariant,String factory) {
        Map<String,RspuMaster> targets=new HashMap<>();
        for (var product:products) if (PricingService.derived(product)) targets.put(product.getRspuId(),product);
        if (targets.isEmpty()) return Map.of();
        var query=RskuAvailability.applyAvailableFactoryQuote(new QueryWrapper<RskuSupply>())
            .in("rspu_id",targets.keySet()).eq("tax_included",true)
            .exists("SELECT FROM rspu_variant v WHERE v.variant_id=rsku_supply.variant_id "
                +"AND v.rspu_id=rsku_supply.rspu_id AND v.deleted_at IS NULL AND v.status='active'");
        if (factory!=null && !factory.isBlank()) query.eq("factory_code",factory);
        Map<String,BigDecimal> results=new HashMap<>();
        for (var quote:supplies.selectList(query)) {
            BigDecimal price=pricing.resolveSalePrice(targets.get(quote.getRspuId()),quote);
            if (price!=null) results.merge(byVariant?quote.getVariantId():quote.getRspuId(),price,BigDecimal::min);
        }
        addPresets(results,targets.keySet(),byVariant,factory);
        return results;
    }

    private record Part(UUID bundle,String product,String variant,String factory,String quote,String component,int quantity) {}

    // 整套价和明细价互斥。只有全部明细当前可售时，才显示按各自品类换算、逐件舍入后的合计。
    private void addPresets(Map<String,BigDecimal> results,Set<String> ids,boolean byVariant,String factory) {
        var rows=db.query("""
            SELECT b.bundle_id, v.rspu_id, b.variant_id, b.factory_code, i.rsku_id, i.variant_id, i.quantity
            FROM rspu_variant v JOIN supply_bundle b ON v.variant_id=b.variant_id
            JOIN supply_bundle_item i ON i.bundle_id=b.bundle_id AND i.factory_code=b.factory_code
            WHERE v.rspu_id IN (:ids) AND v.deleted_at IS NULL AND v.status='active'
              AND v.variant_kind='bundle' AND b.pricing_mode='components'
            """,Map.of("ids",ids),(rs,n)->new Part(rs.getObject(1,UUID.class),rs.getString(2),rs.getString(3),
                rs.getString(4),rs.getString(5),rs.getString(6),rs.getInt(7)));
        if (rows.isEmpty()) return;
        var parts=rows.stream().filter(p->factory==null || factory.isBlank() || factory.equals(p.factory()))
            .collect(java.util.stream.Collectors.groupingBy(Part::bundle));
        if (parts.isEmpty()) return;
        var quotes=supplies.selectList(RskuAvailability.applyAvailableFactoryQuote(new QueryWrapper<RskuSupply>())
            .in("rsku_id",parts.values().stream().flatMap(List::stream).map(Part::quote).distinct().toList())
            .eq("tax_included",true).inSql("variant_id","SELECT variant_id FROM rspu_variant WHERE status='active' AND deleted_at IS NULL AND variant_kind IN ('single','module')"));
        if (quotes.isEmpty()) return;
        var owners=new HashMap<String,RspuMaster>();
        products.selectList(new QueryWrapper<RspuMaster>().eq("status","active")
            .in("rspu_id",quotes.stream().map(RskuSupply::getRspuId).distinct().toList()))
            .forEach(p->owners.put(p.getRspuId(),p));
        var variants=pricing.loadSalePriceVariants(quotes);
        var lookup=new HashMap<String,RskuSupply>();
        quotes.forEach(q->lookup.put(q.getRskuId(),q));
        presets: for (var lines:parts.values()) {
            BigDecimal sum=BigDecimal.ZERO;
            for (Part p:lines) {
                var quote=lookup.get(p.quote());
                if (quote==null || !p.factory().equals(quote.getFactoryCode()) || !p.component().equals(quote.getVariantId()))
                    continue presets;
                var owner=owners.get(quote.getRspuId());
                if (owner==null) continue presets;
                var amount=pricing.resolveCatalogSalePrice(owner,quote,variants);
                if (amount==null || amount.signum()<=0) continue presets;
                sum=sum.add(amount.multiply(BigDecimal.valueOf(p.quantity())));
            }
            Part first=lines.getFirst();
            results.merge(byVariant?first.variant():first.product(),sum,BigDecimal::min);
        }
    }
}
