package com.rsdp.service.product;

import com.rsdp.entity.RspuMaster;
import com.rsdp.mapper.RspuMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** 录入集成测试在商品目录包内核对派生价格，避免为断言公开内部查询构造器。 */
public abstract class CatalogPriceChecks {
    @Autowired private CatalogMarkup markup;
    @Autowired private JdbcTemplate db;
    @Autowired private RspuMapper productMapper;

    protected void assertFactoryPricing(RspuMaster product) {
        assertEquals(4,markup.prices(List.of(product),true,"T001").size());
        assertEquals(markup.prices(List.of(product),false,null).get(product.getRspuId()),
            db.queryForObject("SELECT "+CatalogMarkup.DISPLAY_SQL+" FROM rspu_master WHERE rspu_id=?",
                java.math.BigDecimal.class,product.getRspuId()));
        var otherFactory=new CatalogSearchQuery("T002");
        otherFactory.eq("rspu_id",product.getRspuId()).apply(otherFactory.displayPrice(markup)+" IS NULL");
        assertEquals(1,productMapper.selectList(otherFactory).size());
        var sameFactory=new CatalogSearchQuery("T001");
        sameFactory.eq("rspu_id",product.getRspuId()).apply(sameFactory.displayPrice(markup)+" IS NOT NULL");
        assertEquals(1,productMapper.selectList(sameFactory).size());
        db.update("UPDATE rsku_supply SET tax_included=false WHERE rspu_id=?",product.getRspuId());
        var unavailable=new CatalogSearchQuery();
        unavailable.eq("rspu_id",product.getRspuId()).apply(unavailable.displayPrice(markup)+" IS NULL");
        assertTrue(markup.prices(List.of(product),false,null).isEmpty());
        assertEquals(1,productMapper.selectList(unavailable).size());
        db.update("UPDATE rsku_supply SET tax_included=true WHERE rspu_id=?",product.getRspuId());
        db.update("UPDATE rspu_variant SET status='discontinued' WHERE rspu_id=?",product.getRspuId());
        var discontinued=new CatalogSearchQuery();
        discontinued.eq("rspu_id",product.getRspuId()).apply(discontinued.displayPrice(markup)+" IS NULL");
        assertEquals(1,productMapper.selectList(discontinued).size());
        db.update("UPDATE rspu_variant SET status='active' WHERE rspu_id=?",product.getRspuId());
    }

    protected void assertBundlePricing(RspuMaster currentProduct, List<String> componentIds, String presetId) {
        var amounts=markup.prices(List.of(currentProduct),true,"T001");
        assertEquals(amounts.get(componentIds.getFirst()).multiply(java.math.BigDecimal.TWO)
            .add(amounts.get(componentIds.getLast())),amounts.get(presetId));
        assertTrue(markup.prices(List.of(currentProduct),true,"T002").isEmpty());
        var filtered=new CatalogSearchQuery();
        String expression=filtered.displayPrice(markup);
        assertTrue(expression.contains("jsonb_exists"));
        filtered.eq("rspu_id",currentProduct.getRspuId()).apply(expression+" = {0}",
            amounts.values().stream().min(java.math.BigDecimal::compareTo).orElseThrow());
        filtered.last("ORDER BY "+expression+" DESC");
        assertEquals(1,productMapper.selectList(filtered).size());
    }
}
