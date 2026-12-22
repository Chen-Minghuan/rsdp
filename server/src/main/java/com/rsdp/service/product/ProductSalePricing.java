package com.rsdp.service.product;

import com.rsdp.service.pricing.PricingService;
import com.rsdp.service.system.AuditLogService;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.rsdp.dto.request.ProductBatchSalePriceRequest;
import com.rsdp.dto.response.ProductBatchSalePriceRow.Status;
import com.rsdp.dto.response.ProductBatchSalePriceRow.VariantPrice;
import com.rsdp.dto.response.ProductBatchSalePriceRow;
import com.rsdp.entity.RskuSupply;
import com.rsdp.entity.RspuMaster;
import com.rsdp.entity.RspuVariant;
import com.rsdp.exception.BusinessException;
import com.rsdp.mapper.RskuSupplyMapper;
import com.rsdp.mapper.RspuMapper;
import com.rsdp.mapper.RspuVariantMapper;
import com.rsdp.security.SecurityOperatorContext;
import com.rsdp.util.ManualOverrideFields;
import com.rsdp.util.RskuAvailability;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Component
@RequiredArgsConstructor
final class ProductSalePricing {

    private final RspuMapper rspuMapper;
    private final RspuVariantMapper rspuVariantMapper;
    private final AuditLogService auditLogService;
    private final RskuSupplyMapper rskuSupplyMapper;

    List<ProductBatchSalePriceRow> previewBatchSalePrice(ProductBatchSalePriceRequest request) {
        return batchSalePrice(request, false);
    }

    List<ProductBatchSalePriceRow> applyBatchSalePrice(ProductBatchSalePriceRequest request) {
        List<ProductBatchSalePriceRow> rows = batchSalePrice(request, true);
        String operator = SecurityOperatorContext.currentUsername();
        Runnable audit = () -> {
            for (ProductBatchSalePriceRow row : rows) {
                if (row.status() == Status.UPDATED) {
                    auditLogService.logUpdate("rspu_master", row.rspuId(),
                        Collections.singletonMap("retailPrice", row.currentSalePrice()),
                        Map.of("retailPrice", row.newSalePrice()), operator);
                }
                for (VariantPrice variant : row.variants()) {
                    if (variant.status() == Status.UPDATED) {
                        auditLogService.logUpdate("rspu_variant", variant.variantId(),
                            Collections.singletonMap("retailPrice", variant.currentSalePrice()),
                            Map.of("retailPrice", variant.newSalePrice()), operator);
                    }
                }
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    audit.run();
                }
            });
        } else {
            audit.run();
        }
        return rows;
    }

    private List<ProductBatchSalePriceRow> batchSalePrice(ProductBatchSalePriceRequest request, boolean apply) {
        List<String> ids = request.rspuIds().stream().distinct().toList();
        QueryWrapper<RspuMaster> query = new QueryWrapper<RspuMaster>()
            .select("rspu_id", "rspu_code", "product_name", "retail_price", "derived_pricing", "manual_override_fields")
            .in("rspu_id", ids)
            .orderByAsc("rspu_id");
        if (apply) {
            query.last("FOR UPDATE");
        }
        Map<String, RspuMaster> products = rspuMapper.selectList(query).stream()
            .collect(Collectors.toMap(RspuMaster::getRspuId, product -> product));
        List<RskuSupply> quotes = products.isEmpty() ? List.of()
            : rskuSupplyMapper.selectList(RskuAvailability.applyAvailableFactoryQuote(new QueryWrapper<RskuSupply>()
                .select("rspu_id", "variant_id", "factory_price")
                .and(tax -> tax.isNull("tax_included").or().eq("tax_included", true))
                .in("rspu_id", products.keySet())))
            .stream()
            .filter(quote -> quote.getFactoryPrice() != null && quote.getFactoryPrice().signum() > 0)
            .toList();
        Map<String, BigDecimal> costs = quotes.stream()
            .collect(Collectors.toMap(RskuSupply::getRspuId, RskuSupply::getFactoryPrice, BigDecimal::min));
        Map<String, BigDecimal> variantCosts = quotes.stream().filter(quote -> quote.getVariantId() != null)
            .collect(Collectors.toMap(RskuSupply::getVariantId, RskuSupply::getFactoryPrice, BigDecimal::min));
        Map<String, List<RspuVariant>> variants = Map.of();
        if (!products.isEmpty()) {
            QueryWrapper<RspuVariant> variantQuery = new QueryWrapper<RspuVariant>()
                .in("rspu_id", products.keySet()).eq("status", "active").orderByAsc("variant_id");
            if (apply) variantQuery.last("FOR UPDATE");
            variants = rspuVariantMapper.selectList(variantQuery).stream()
                .collect(Collectors.groupingBy(RspuVariant::getRspuId));
        }

        List<ProductBatchSalePriceRow> rows = new ArrayList<>(ids.size());
        for (String id : ids) {
            RspuMaster product = products.get(id);
            if (product == null || PricingService.derived(product)) {
                rows.add(new ProductBatchSalePriceRow(id, null, null, null, null, null, Status.UNAVAILABLE, List.of()));
                continue;
            }
            BigDecimal cost = costs.get(id);
            BigDecimal current = product.getRetailPrice();
            BigDecimal proposed = multiplySalePrice(cost, request.multiplier());
            Status status = batchSalePriceStatus(current, proposed, request.overwriteExisting());
            if (apply && status == Status.READY) {
                saveCalculatedSalePrice(product, proposed);
                status = Status.UPDATED;
            }
            List<VariantPrice> variantPrices = variants.getOrDefault(id, List.of()).stream()
                .map(variant -> batchVariantSalePrice(variant, variantCosts.get(variant.getVariantId()), request, apply))
                .toList();
            rows.add(new ProductBatchSalePriceRow(id, product.getRspuCode(), product.getProductName(),
                cost, current, proposed, status, variantPrices));
        }
        return rows;
    }

    private VariantPrice batchVariantSalePrice(RspuVariant variant, BigDecimal cost,
                                               ProductBatchSalePriceRequest request, boolean apply) {
        BigDecimal current = variant.getRetailPrice();
        BigDecimal proposed = multiplySalePrice(cost, request.multiplier());
        Status status = batchSalePriceStatus(current, proposed, request.overwriteExisting());
        if (apply && status == Status.READY) {
            RspuVariant update = new RspuVariant();
            update.setVariantId(variant.getVariantId());
            update.setRetailPrice(proposed);
            update.setUpdatedAt(LocalDateTime.now());
            if (rspuVariantMapper.updateById(update) != 1) {
                throw new BusinessException("规格售价保存失败: " + variant.getVariantId());
            }
            status = Status.UPDATED;
        }
        return new VariantPrice(variant.getVariantId(), variant.getDisplayName(), cost, current, proposed, status);
    }

    private static BigDecimal multiplySalePrice(BigDecimal cost, BigDecimal multiplier) {
        return cost == null ? null : cost.multiply(multiplier).setScale(2, RoundingMode.HALF_UP);
    }

    private static Status batchSalePriceStatus(BigDecimal current, BigDecimal proposed, boolean overwriteExisting) {
        if (current != null && !overwriteExisting) {
            return Status.EXISTING;
        }
        if (proposed == null) {
            return Status.NO_COST;
        }
        if (proposed.signum() <= 0 || proposed.precision() > 14) {
            return Status.INVALID_PRICE;
        }
        return current != null && current.compareTo(proposed) == 0 ? Status.UNCHANGED : Status.READY;
    }

    private void saveCalculatedSalePrice(RspuMaster product, BigDecimal price) {
        String operator = SecurityOperatorContext.currentUsername();
        RspuMaster update = new RspuMaster();
        update.setRspuId(product.getRspuId());
        update.setRetailPrice(price);
        update.setManualOverrideFields(ManualOverrideFields.markActive(product.getManualOverrideFields(),
            "/retailPrice", operator, ManualOverrideFields.SOURCE_PRODUCT_UI));
        update.setUpdatedAt(LocalDateTime.now());
        if (rspuMapper.updateById(update) != 1) {
            throw new BusinessException("商品售价保存失败: " + product.getRspuId());
        }
    }
}
