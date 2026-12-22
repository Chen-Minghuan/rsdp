package com.rsdp.service.product;

import com.rsdp.dto.request.RskuCreateRequest;
import com.rsdp.entity.RskuSupply;
import com.rsdp.entity.RspuMaster;
import com.rsdp.entity.RspuVariant;
import com.rsdp.exception.BusinessException;
import com.rsdp.supplychain.rsku.SupplierConfigurationKeys;
import com.rsdp.util.IdGenerator;
import com.rsdp.util.PriceBands;
import com.rsdp.util.SupplierConfigurationNormalizer;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

final class RskuQuoteRules {
    private RskuQuoteRules() {}

    /**
     * 构造新 RSKU 实体（createRsku / upsertRsku 并发插入共用）。
     *
     * <p>v3.3 §34：supplierConfigurationKey / normalizerVersion 必须显式写入
     * （无数据库 DEFAULT）；Key 优先级：请求显式携带（Snapshot 固化路径）→
     * grade code/text 推导（§18.2）→ BASE。</p>
     */
    static RskuSupply buildNewRsku(RskuCreateRequest request, String productLevel, RspuVariant variant) {
        RskuSupply rsku = new RskuSupply();
        String rskuId = IdGenerator.rskuId();
        rsku.setRskuId(rskuId);
        rsku.setRspuId(request.getRspuId());
        rsku.setVariantId(request.getVariantId());
        rsku.setFactoryCode(request.getFactoryCode());
        rsku.setFactorySku(request.getFactorySku());
        rsku.setFactoryPrice(request.getFactoryPrice());
        rsku.setPriceBand(resolvePriceBand(request.getFactoryPrice()));
        rsku.setProductLevel(productLevel);
        String materialCode = resolveMaterialCode(request.getMaterialCode(), variant);
        rsku.setMaterialCode(materialCode);
        rsku.setMaterialDescription(request.getMaterialDescription());
        rsku.setLeadTimeDays(request.getLeadTimeDays());
        rsku.setMoq(request.getMoq());
        rsku.setWarrantyYears(request.getWarrantyYears());
        rsku.setShippingFrom(request.getShippingFrom());
        rsku.setShippingWarehouseId(request.getShippingWarehouseId());
        rsku.setDiffNotes(request.getDiffNotes());
        rsku.setQuoteConfidence(request.getQuoteConfidence());
        rsku.setPriceUpdated(LocalDate.now());
        rsku.setCreatedAt(LocalDateTime.now());
        rsku.setUpdatedAt(LocalDateTime.now());

        // v3.3 P0-D：Supplier Configuration Identity（§18.2/§32.1）显式赋值
        rsku.setSupplierConfigurationKey(resolveConfigKey(request));
        rsku.setSupplierConfigurationNormalizerVersion(
            String.valueOf(SupplierConfigurationNormalizer.CURRENT_VERSION));
        rsku.setSupplierMaterialGradeCode(request.getSupplierMaterialGradeCode());
        rsku.setSupplierMaterialGradeText(request.getSupplierMaterialGradeText());
        // Quote 基础口径 / 有效期（§34；请求未携带时由数据库默认/NULL 承担）
        if (StringUtils.hasText(request.getCurrencyCode())) {
            rsku.setCurrencyCode(request.getCurrencyCode().trim().toUpperCase());
        }
        rsku.setTaxIncluded(true);
        rsku.setQuoteDate(request.getQuoteDate());
        rsku.setEffectiveFrom(request.getEffectiveFrom());
        rsku.setEffectiveTo(request.getEffectiveTo());
        return rsku;
    }

    /**
     * 解析请求落定的 Supplier Configuration Key：显式携带（须形态合法）→
     * grade code/text 推导（§18.2 优先级）→ BASE。
     */
    static String resolveConfigKey(RskuCreateRequest request) {
        if (StringUtils.hasText(request.getSupplierConfigurationKey())) {
            String key = request.getSupplierConfigurationKey().trim();
            if (!SupplierConfigurationKeys.isWellFormed(key)) {
                throw new BusinessException("supplierConfigurationKey 形态非法（须为 BASE 或 CODE:/TEXT: 前缀）: " + key);
            }
            return key;
        }
        return SupplierConfigurationKeys.of(
            request.getSupplierMaterialGradeCode(), request.getSupplierMaterialGradeText());
    }

    /**
     * quoteValueSame（§47.1.5）：比较标准化后的价格、MOQ 与有效期等业务字段，
     * 排除 quote_date、来源坐标与 Runtime 字段。请求字段为 null 视为「未提供」
     * （nullValuePolicy=preserve_existing），不参与差异判定。
     */
    static boolean quoteValueSame(RskuCreateRequest request, RskuSupply existing) {
        if (request.getFactoryPrice() != null && (existing.getFactoryPrice() == null
            || existing.getFactoryPrice().compareTo(request.getFactoryPrice()) != 0)) {
            return false;
        }
        if (request.getMoq() != null && !request.getMoq().equals(existing.getMoq())) {
            return false;
        }
        if (request.getEffectiveFrom() != null
            && !request.getEffectiveFrom().equals(existing.getEffectiveFrom())) {
            return false;
        }
        return request.getEffectiveTo() == null
            || request.getEffectiveTo().equals(existing.getEffectiveTo());
    }

    /**
     * Quote 基础口径一致性（§47.1.5：currency_code + tax_included）。
     * 请求字段为 null 视为「未提供」，以既有值为准（不产生口径差异）。
     */
    static boolean quoteBasisSame(RskuCreateRequest request, RskuSupply existing) {
        if (StringUtils.hasText(request.getCurrencyCode())
            && !request.getCurrencyCode().trim().toUpperCase()
                .equals(existing.getCurrencyCode() == null ? "CNY" : existing.getCurrencyCode())) {
            return false;
        }
        // null 与 false 是不同材料（§38.1 同口径）；请求未提供（null）时不构成差异
        // 历史报价可能没有记录含税标记。保留既有日期/金额规则，明确未税的报价仍按口径冲突处理。
        return request.getTaxIncluded() == null || existing.getTaxIncluded() == null
            || request.getTaxIncluded().equals(existing.getTaxIncluded());
    }

    /** 追加 Quote Policy 决策说明（导入行循环汇总为用户可见的行级问题）。 */
    static void addQuotePolicyNote(RskuCreateRequest request, String note) {
        if (request.getQuotePolicyNotes() != null) {
            request.getQuotePolicyNotes().add(note);
        }
    }

    static String resolveProductLevel(RskuCreateRequest request, RspuMaster rspu, RspuVariant variant) {
        if (StringUtils.hasText(request.getProductLevel())) {
            return request.getProductLevel().trim();
        }
        if (StringUtils.hasText(variant.getProductLevel())) {
            return variant.getProductLevel();
        }
        if (StringUtils.hasText(rspu.getProductLevel())) {
            return rspu.getProductLevel();
        }
        throw new BusinessException("请为产品或变体设置产品等级，或在报价中指定产品等级");
    }

    /**
     * 解析材质码：请求显式值 → 变体材质码 → null。
     *
     * <p>2026-11-04 起允许为空：RSKU 业务编码（V25 起为 rspu_code-工厂-流水）不再含材质段，
     * 材质是报价属性而非编码要素；报价册无材质信息时材质码留空（材质说明/变体原文仍可携带），
     * 不再阻断报价建档（此前抛错导致无材质列的报价册全批 RSKU 静默失败）。</p>
     *
     * @param requestMaterialCode 请求材质码（可空）
     * @param variant             关联变体（可空）
     * @return 归一后的材质码；无法解析时返回 null
     */
    private static String resolveMaterialCode(String requestMaterialCode, RspuVariant variant) {
        if (StringUtils.hasText(requestMaterialCode)) {
            return requestMaterialCode.trim().toUpperCase();
        }
        if (variant != null && StringUtils.hasText(variant.getMaterialCode())) {
            return variant.getMaterialCode().trim().toUpperCase();
        }
        return null;
    }

    static RskuSupply snapshot(RskuSupply source) {
        RskuSupply copy = new RskuSupply();
        copy.setRskuId(source.getRskuId());
        copy.setRskuCode(source.getRskuCode());
        copy.setRspuId(source.getRspuId());
        copy.setVariantId(source.getVariantId());
        copy.setFactoryCode(source.getFactoryCode());
        copy.setFactorySku(source.getFactorySku());
        copy.setFactoryPrice(source.getFactoryPrice());
        copy.setPriceBand(source.getPriceBand());
        copy.setProductLevel(source.getProductLevel());
        copy.setMaterialCode(source.getMaterialCode());
        copy.setMaterialDescription(source.getMaterialDescription());
        copy.setLeadTimeDays(source.getLeadTimeDays());
        copy.setMoq(source.getMoq());
        copy.setWarrantyYears(source.getWarrantyYears());
        copy.setShippingFrom(source.getShippingFrom());
        copy.setDiffNotes(source.getDiffNotes());
        copy.setQuoteConfidence(source.getQuoteConfidence());
        copy.setPriceUpdated(source.getPriceUpdated());
        copy.setStatus(source.getStatus());
        copy.setCurrencyCode(source.getCurrencyCode());
        copy.setTaxIncluded(source.getTaxIncluded());
        copy.setQuoteDate(source.getQuoteDate());
        copy.setEffectiveFrom(source.getEffectiveFrom());
        copy.setEffectiveTo(source.getEffectiveTo());
        copy.setSupplierMaterialGradeCode(source.getSupplierMaterialGradeCode());
        copy.setSupplierMaterialGradeText(source.getSupplierMaterialGradeText());
        copy.setSupplierConfigurationKey(source.getSupplierConfigurationKey());
        copy.setSupplierConfigurationNormalizerVersion(source.getSupplierConfigurationNormalizerVersion());
        copy.setQuoteVersion(source.getQuoteVersion());
        copy.setManualOverrideFields(source.getManualOverrideFields());
        copy.setCreatedAt(source.getCreatedAt());
        copy.setUpdatedAt(source.getUpdatedAt());
        return copy;
    }

    static String resolvePriceBand(BigDecimal price) {
        if (price == null) {
            return "unknown";
        }
        return PriceBands.of(price);
    }
}
