package com.rsdp.service.entry;

import com.rsdp.exception.BusinessException;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.xssf.usermodel.XSSFCell;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.util.*;

/** 金额只从数值单元格取底值。文本与公式仍沿用严格文本校验和公式核价。 */
final class EntryAmounts {
    private static final String DISPLAY = "__priceDisplay__";
    private EntryAmounts() {}

    static void read(Row source, Map<Integer,String> columns, Map<String,String> row) {
        if (source == null) return;
        for (var col : columns.entrySet()) {
            var cell = source.getCell(col.getKey());
            if (cell == null || cell.getCellType() != CellType.NUMERIC || DateUtil.isCellDateFormatted(cell)) continue;
            String header = col.getValue();
            String shown = Objects.toString(row.get(header), "");
            BigDecimal value = cell instanceof XSSFCell x && x.getRawValue() != null
                ? new BigDecimal(x.getRawValue()) : BigDecimal.valueOf(cell.getNumericCellValue());
            value = value.stripTrailingZeros();
            if (value.scale() < -308 || value.scale() > 340)
                throw new BusinessException("报价数值超出范围，请核对原件");
            var display = ExcelPriceRules.parseEntryPrice(shown.replaceFirst("(\\.\\d{2})0+(?=\\h*元?\\h*$)","$1"));
            if (display != null && display.compareTo(value) == 0) {
                if (ExcelPriceRules.parseEntryPrice(shown)==null) row.put(header,value.toPlainString());
                continue;
            }
            if (!shown.equals(value.toPlainString())) row.put(DISPLAY + header, shown);
            row.put(header, value.toPlainString());
        }
    }

    /** 人工可选的数字列被指定为普通字段时，保留其显示格式（例如带前导零的货号）。 */
    static void restoreFields(List<Map<String,String>> rows, Map<String,String> mapping) {
        if (mapping.isEmpty()) return;
        for (var row:rows) for (String header:mapping.keySet()) {
            String shown=row.remove(DISPLAY + header);
            if (shown!=null) row.put(header,shown);
        }
    }

    static Map<String,String> displays(Map<String,String> row) {
        Map<String,String> result = new LinkedHashMap<>();
        row.forEach((k,v) -> { if (k.startsWith(DISPLAY)) result.put(k.substring(DISPLAY.length()), v); });
        return result.isEmpty() ? null : result;
    }

    static boolean differs(Map<String,String> row, String header) {
        return row.containsKey(DISPLAY + header);
    }

    static boolean byComponents(Map<String,String> row, Collection<String> selected,
                                com.rsdp.dto.request.EntryTaskRequest.Specification spec) {
        return spec!=null && "bundle".equals(spec.kind()) && spec.components()!=null && !spec.components().isEmpty()
            && selected.stream().noneMatch(h -> StringUtils.hasText(row.get(h)) || row.containsKey("__formula__"+h));
    }

    static String missing(Map<String,String> row, Collection<String> selected) {
        if (selected.isEmpty() || selected.stream().anyMatch(h -> StringUtils.hasText(row.get(h)))) return null;
        return "所选出厂价列均为空，请补价或明确勾选不采用本行报价";
    }
}
