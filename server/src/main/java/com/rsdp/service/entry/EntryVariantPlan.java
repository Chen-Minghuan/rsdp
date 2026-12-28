package com.rsdp.service.entry;

import com.rsdp.dto.request.EntryTaskRequest.Specification;
import com.rsdp.exception.BusinessException;
import org.springframework.util.StringUtils;
import java.util.*;

/** 预检和写入按相同的规格依据判定。款名、图片和款式级标签不构成独立规格。 */
final class EntryVariantPlan {
    private EntryVariantPlan() {}

    static boolean hasFields(Specification choice, String... values) {
        return choice!=null && (StringUtils.hasText(choice.structure()) || StringUtils.hasText(choice.finish()))
            || Arrays.stream(values).anyMatch(StringUtils::hasText);
    }

    static EntryDimensions evaluate(Map<String,String> row,Map<String,String> mapping,
                                    Specification spec,Collection<String> prices) {
        String source=ExcelRowRules.getMappedCellValue(row,mapping,"dimensions");
        boolean quoted=(spec==null || !spec.omitQuote()) &&
            prices.stream().anyMatch(h->ExcelPriceRules.parseEntryPrice(row.get(h))!=null);
        ExcelRowFields.validateSizePricing(source,quoted);
        var plan=EntryDimensions.parse(source,spec==null?null:spec.unit(),
            ExcelSupplyWriter.dimensionsHeader(mapping),spec!=null && spec.sharedPrice());
        String[] fields=List.of("variantDisplayName","sizeCode","colorCode","materialCode").stream()
            .map(key->ExcelRowRules.getMappedCellValue(row,mapping,key)).toArray(String[]::new);
        boolean other=quoted || hasFields(spec,fields);
        boolean mixed=plan.facts().stream().anyMatch(f -> "packing".equals(f.kind()));
        boolean unknown=plan.facts().stream().anyMatch(f -> "body".equals(f.kind()) && f.sourceUnit()==null);
        if (!other && mixed && unknown)
            throw new BusinessException("拆装说明与尺寸混排，请核实尺寸单位或补充独立规格名");
        if (!other && plan.products().stream().noneMatch(Objects::nonNull))
            throw new BusinessException("缺少独立规格，请补规格名、结构或已核实的尺寸");
        return plan;
    }
}
