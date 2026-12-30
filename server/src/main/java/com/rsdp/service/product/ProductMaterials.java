package com.rsdp.service.product;

import com.rsdp.entity.CategoryDict;
import org.springframework.util.StringUtils;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.TreeMap;

/** 商品编辑和复制只沿用有效字典码，旧标签中的工厂原文单独保留。 */
public record ProductMaterials(List<String> codes, List<String> unmatched) {
    /** 按字典编码（忽略大小写）区分标准标签和原文，保留首次出现的顺序。 */
    public static ProductMaterials read(List<String> values, List<CategoryDict> materials) {
        var active = new TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER);
        for (var item : materials) {
            if (StringUtils.hasText(item.getDictCode()) && (item.getStatus() == null || "active".equals(item.getStatus()))) {
                active.put(item.getDictCode(), item.getDictCode());
            }
        }
        var codes = new LinkedHashSet<String>();
        var unmatched = new LinkedHashSet<String>();
        for (String raw : values) {
            if (!StringUtils.hasText(raw)) continue;
            String value = raw.strip();
            String code = active.get(value);
            if (code != null) codes.add(code);
            else unmatched.add(value);
        }
        return new ProductMaterials(List.copyOf(codes), List.copyOf(unmatched));
    }

    /** 只追加说明里尚未备份的原文，保留空说明和现有换行。 */
    public String preserveIn(String description) {
        var text = Objects.toString(description, "");
        var missing = unmatched.stream().filter(value -> !text.contains(value)).toList();
        if (missing.isEmpty()) return description;
        var source = "材质原文 · " + String.join("、", missing);
        return text.isBlank() ? source : text + "\n" + source;
    }
}
