package com.rsdp.service.entry;

import com.rsdp.dto.response.PriceColumnInfo;
import com.rsdp.exception.BusinessException;
import org.springframework.util.StringUtils;

import java.util.*;
import java.util.regex.Pattern;

/** 统一录入的来源列判断。只建议用途，数值密集的普通列不能自行变为出厂价。 */
final class EntryColumns {
    private static final Pattern GRADE = Pattern.compile("布艺|面料|牛皮|真皮|西皮|羊皮|超纤|超仟|皮革|半皮|全皮|级布|级皮");
    private static final Pattern NON_PRICE = Pattern.compile(
        "(?i)序号|编号|型号|编码|尺寸|规格|高度|宽度|长度|数量|件数|包装|立方|体积|重量|毛重|净重|倍[率数]|系数|交期|备注|说明|另询|另议|另行|加价|附加|运费|面价|流通价|折扣|税率|[％%]|\\b(qty|sku|sap|cbm|kg|mm|cm)\\b");

    private EntryColumns() {}

    static void suggestModel(Map<String,String> mapping) {
        var sources = sources(mapping);
        for (var header : sources) {
            var key = header.replaceAll("\\s+", "").replaceFirst("#\\d+$", "");
            if (key.matches("(?i)(序号|编号|行号|项次|NO\\.?|SAP(?:编号|编码|代码|物料号|物料编码)?|物料编码|条形码)"))
                removeCode(mapping, header);
        }
        var remaining = sources(mapping);
        var preferred = remaining.stream().filter(h -> h.contains("型号")).toList();
        if (preferred.size() == 1) {
            for (var header : remaining) if (!preferred.contains(header)) removeCode(mapping, header);
        }
    }

    private static void removeCode(Map<String,String> mapping, String header) {
        String fields = String.join(",", Arrays.stream(mapping.get(header).split(","))
            .map(String::trim).filter(s -> !s.equals("externalCode")).toList());
        if (fields.isEmpty()) mapping.remove(header);
        else mapping.put(header, fields);
    }

    private static List<String> sources(Map<String,String> mapping) {
        return mapping.entrySet().stream().filter(e -> ExcelHeaderMapping.mapsField(e.getValue(),"externalCode"))
            .map(Map.Entry::getKey).toList();
    }

    static void requireUniqueModel(Map<String,String> mapping) {
        var sources = sources(mapping);
        if (sources.size() > 1)
            throw new BusinessException("外部编码只能选择一列，请核对：" + String.join("、", sources));
    }

    static void checkPrices(com.rsdp.dto.request.ExcelAiMappingRequest request, List<String> selected) {
        var mapping=ExcelHeaderMapping.sanitizeMapping(request.getMapping());
        for (String h:selected) if (mapping.containsKey(h))
            throw new BusinessException("报价列不能同时用作普通字段：" + h);
        if (request.getPriceColumnSelections()==null) return;
        for (var choice:request.getPriceColumnSelections())
            if (choice!=null && "factory".equals(choice.getRole()) && !selected.contains(choice.getHeader()))
                throw new BusinessException("所选出厂价列不可用，请核对来源和列用途：" + choice.getHeader());
    }

    static void addPriceOptions(Map<Integer,String> headers, List<Map<Integer,String>> data,
                                Map<String,String> mapping, List<PriceColumnInfo> prices) {
        var known = new HashSet<String>();
        prices.forEach(p -> known.add(p.getHeader()));
        for (var pair : headers.entrySet()) {
            String header = pair.getValue();
            if (!StringUtils.hasText(header) || known.contains(header) || mapping.containsKey(header)) continue;
            String name = header.replaceAll("\\s+", "").replaceFirst("#\\d+$", "");
            if (NON_PRICE.matcher(name).find() || "none".equals(ExcelPriceRules.resolvePriceRole(name))) continue;
            var values = data.stream().map(row -> row.get(pair.getKey())).filter(StringUtils::hasText).toList();
            long count = values.stream().filter(value -> ExcelPriceRules.parseEntryPrice(value) != null).count();
            if (count == 0) continue;
            boolean suggest = GRADE.matcher(name).find() && values.size() >= 3 && count * 5 >= values.size() * 4L;
            var col = new PriceColumnInfo();
            col.setHeader(header);
            col.setMaterialName(name);
            col.setSuggestedField("__PRICE__:" + name);
            col.setRole(suggest ? "review" : "none");
            if (!suggest) col.setManualOnly(true);
            prices.add(col);
        }
    }
}
