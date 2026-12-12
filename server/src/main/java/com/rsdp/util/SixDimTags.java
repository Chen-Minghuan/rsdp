package com.rsdp.util;

import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonSerializer;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializerProvider;
import com.rsdp.exception.BusinessException;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Canonical A–F array contract, including reads of historical string values. */
public final class SixDimTags {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final TypeReference<Map<String, Object>> OBJECT = new TypeReference<>() {};
    private static final Set<String> KEYS = Set.of("A", "B", "C", "D", "E", "F");

    private SixDimTags() {}

    /** Converts incoming values, preserving order and removing blank and duplicate entries. */
    public static Map<String, List<String>> normalize(Map<String, ?> fields) {
        Map<String, List<String>> result = new LinkedHashMap<>();
        if (fields == null) return result;
        fields.forEach((field, value) -> {
            String key = field.trim().toUpperCase(Locale.ROOT);
            if (KEYS.contains(key)) {
                result.merge(key, values(value), (first, second) -> {
                    var combined = new LinkedHashSet<>(first);
                    combined.addAll(second);
                    return List.copyOf(combined);
                });
            }
        });
        return result;
    }

    /** Accepts a historical string or a collection of strings without splitting compound labels. */
    public static List<String> values(Object value) {
        Collection<?> items = value instanceof Collection<?> collection ? collection
            : value == null ? List.of() : List.of(value);
        return items.stream()
            .filter(String.class::isInstance)
            .map(String.class::cast)
            .map(String::trim)
            .filter(v -> !v.isEmpty())
            .distinct()
            .toList();
    }

    /** Reads a legacy or canonical JSON string for display and matching. */
    public static Map<String, List<String>> read(String json) {
        try {
            return normalize(parse(json));
        } catch (BusinessException e) {
            LoggerFactory.getLogger(SixDimTags.class).warn("存量六维标签不是 JSON 对象，读取为空");
            return new LinkedHashMap<>();
        }
    }

    /** Parses a supplied JSON object, rejecting invalid input before a product is overwritten. */
    public static Map<String, Object> parse(String json) {
        if (json == null || json.isBlank()) return Map.of();
        try {
            Map<String, Object> fields = MAPPER.readerFor(OBJECT)
                .with(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readValue(json);
            if (fields == null) throw new BusinessException("六维标签必须是 JSON 对象");
            return fields;
        } catch (IOException e) {
            throw new BusinessException("六维标签必须是包含 A–F 的 JSON 对象");
        }
    }

    /** Validates API/Excel input and normalizes both historical strings and canonical arrays. */
    public static Map<String, List<String>> input(Map<String, ?> fields) {
        if (fields == null) return null;
        fields.forEach((key, value) -> {
            if (!KEYS.contains(key.trim().toUpperCase(Locale.ROOT)) || !validValue(value)) {
                throw new BusinessException("六维标签 " + key + " 必须是 A–F 维的字符串数组");
            }
        });
        return normalize(fields);
    }

    private static boolean validValue(Object value) {
        return value == null || value instanceof String
            || value instanceof Collection<?> items && items.stream().allMatch(String.class::isInstance);
    }

    /** Reads one dimension without coercing numbers or silently dropping invalid items. */
    public static List<String> inputValues(Object value) {
        if (!validValue(value)) throw new BusinessException("六维标签必须是字符串或字符串数组");
        return values(value);
    }

    /** Serializes a JSONB String field with the API array shape. */
    public static final class StoredSerializer extends JsonSerializer<String> {
        @Override
        public void serialize(String value, JsonGenerator generator, SerializerProvider provider) throws IOException {
            generator.writeObject(read(value));
        }
    }
}
