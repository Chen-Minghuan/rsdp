package com.rsdp.dto.request;

import java.math.BigDecimal;
import java.util.*;

/** 单品表单只暴露允许维护的业务字段。已存在的规格、报价和绑定以原主键定位。 */
public record SingleEntry(String productName, String categoryCode, String positioningLabel, String productLevel,
                          String colorPrimaryName, String productTypeCode, Map<String,Object> sixDimTags,
                          List<String> materialTags, List<String> fabricTags, List<String> sceneTags,
                          Integer warrantyYears, List<Variant> variants, List<Picture> pictures,
                          List<String> protectedFields, boolean vectorize, String description) {
    /** 兼容不含材质说明的单品及画册表单。 */
    public SingleEntry(String productName, String categoryCode, String positioningLabel, String productLevel,
                       String colorPrimaryName, String productTypeCode, Map<String,Object> sixDimTags,
                       List<String> materialTags, List<String> fabricTags, List<String> sceneTags,
                       Integer warrantyYears, List<Variant> variants, List<Picture> pictures,
                       List<String> protectedFields, boolean vectorize) {
        this(productName, categoryCode, positioningLabel, productLevel, colorPrimaryName, productTypeCode,
            sixDimTags, materialTags, fabricTags, sceneTags, warrantyYears, variants, pictures, protectedFields,
            vectorize, null);
    }
    public record Variant(String id, String name, String material, String color, String sizeCode,
                          String size, String unit, String source, String kind, String structure, String direction,
                          String parameters, List<Quote> quotes, String assemblyFactory, List<Part> parts,
                          String status,List<Assembly> bundles) {
        /** 兼容早期未提交的单品草稿。 */
        public Variant { if (bundles==null) bundles=List.of(); }
    }
    public record Assembly(UUID id,String factory,String supply,List<Part> parts) {}
    public record Part(String quote, int quantity) {}
    public record Quote(String id, String factory, String configuration, String material, Integer leadDays,
                        Integer moq, BigDecimal price, boolean locked) {}
    // 旧图按绑定逐条回显。新图可选多个目标，空列表表示整款。
    public record Picture(String id, String role, List<String> targets, boolean primary) {}
    public record Save(String task, long revision, String target, String version, String factory, SingleEntry form) {}
    public record Confirm(UUID token, UUID requestId) {}
}
