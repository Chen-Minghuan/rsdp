package com.rsdp.service.dictionary;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.rsdp.entity.KnowledgeProductType;
import com.rsdp.mapper.KnowledgeProductTypeMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;

/** 二级产品类型知识读取服务。 */
@Service
@RequiredArgsConstructor
public class KnowledgeProductTypeService {

    private final KnowledgeProductTypeMapper mapper;
    private final com.fasterxml.jackson.databind.ObjectMapper objectMapper;
    private final org.springframework.jdbc.core.JdbcTemplate jdbcTemplate;

    /**
     * 查询启用的二级产品类型，供 Shadow prompt 注入。
     *
     * @return 按业务品类和排序号排列的类型列表
     */
    public List<KnowledgeProductType> listActive() {
        return mapper.selectList(new QueryWrapper<KnowledgeProductType>()
            .eq("status", "active")
            .orderByAsc("business_category_code", "sort_order", "type_code"));
    }
    /** Lists active secondary types for the category's recording and filtering forms. */
    public List<TypeOption> listOptions(String categoryCode) {
        return mapper.selectList(new QueryWrapper<KnowledgeProductType>()
                .eq("status", "active")
                .eq("schema_category_code", categoryCode)
                .orderByAsc("sort_order", "type_code")).stream()
            .map(type -> new TypeOption(type.getTypeCode(), type.getTypeName(), aliases(type)))
            .toList();
    }

    /** Verifies the type belongs to the current category schema. A blank selection clears it. */
    public String validateCode(String categoryCode, String typeCode) {
        if (typeCode == null || typeCode.isBlank()) return null;
        String code = typeCode.trim().toUpperCase(java.util.Locale.ROOT);
        KnowledgeProductType type = mapper.selectById(code);
        if (type == null || !"active".equals(type.getStatus()) || !categoryCode.equals(type.getSchemaCategoryCode())) {
            throw new com.rsdp.exception.BusinessException("二级产品类型不适用于当前品类: " + code);
        }
        return code;
    }

    /** Lightweight product type entry for a selection control. */
    public record TypeOption(String code, String name, List<String> aliases) {}

    private List<String> aliases(KnowledgeProductType type) {
        if (type.getAliases() == null) return List.of();
        try {
            return objectMapper.readValue(type.getAliases(), new com.fasterxml.jackson.core.type.TypeReference<List<String>>() {});
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new com.rsdp.exception.BusinessException("二级品类别名格式错误 " + type.getTypeCode());
        }
    }

    /** Accept an explicit type code, name or unique alias within the imported category. */
    public String resolveImportCode(String category, String input) {
        String word = input.trim();
        var matches = listOptions(category).stream().filter(option -> option.code().equalsIgnoreCase(word)
            || option.name().equals(word) || option.aliases().contains(word)).toList();
        if (matches.size() != 1) throw new com.rsdp.exception.BusinessException("请核对二级品类 " + word + " 与一级品类 " + category);
        return matches.getFirst().code();
    }

    /** Returns the applicable A–F descriptions, option codes and 2D notes for a confirmed type. */
    public List<TypeProfile> listProfiles(String categoryCode, String typeCode) {
        String code = validateCode(categoryCode, typeCode);
        if (code == null) return List.of();
        return jdbcTemplate.query("""
            SELECT profile_code, profile_name, dims::text, layout_note
            FROM knowledge_six_dim_profile WHERE product_type_code = ?
            ORDER BY profile_code
            """, (row, index) -> new TypeProfile(row.getString("profile_code"), row.getString("profile_name"),
                row.getString("dims"), row.getString("layout_note")), code);
    }

    /** A scoped dictionary profile. E options use the shared material and fabric dictionaries. */
    public record TypeProfile(String code, String name,
        @com.fasterxml.jackson.annotation.JsonRawValue String dims, String layoutNote) {}
}
