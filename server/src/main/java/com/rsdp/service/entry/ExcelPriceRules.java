package com.rsdp.service.entry;

import com.rsdp.dto.request.ExcelAiMappingRequest;
import com.rsdp.dto.request.PriceColumnSelection;
import com.rsdp.dto.response.PriceColumnInfo;
import com.rsdp.exception.BusinessException;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** Excel 报价单元格和面料档位列的解析规则。旧批次与新录入分别保留原有金额格式。 */
final class ExcelPriceRules {

    /** 价格列角色：出厂价（建变体 + RSKU） */
    static final String PRICE_ROLE_FACTORY = "factory";
    /** 历史客户端提交的销售价角色，兼容接收并跳过。 */
    private static final String PRICE_ROLE_SALES = "sales";
    static final String PRICE_ROLE_REVIEW = "review";
    static final String PRICE_ROLE_NONE = "none";

    private static final Pattern LEGACY_NUMBER = Pattern.compile("\\d+(?:\\.\\d+)?");
    private static final Pattern ENTRY_PRICE = Pattern.compile(
        "[¥￥]?\\h*((?:[0-9]+|[0-9]{1,3}(?:,[0-9]{3})+)(?:\\.[0-9]{1,2})?)\\h*元?");

    private ExcelPriceRules() {
    }

    /** 历史导入允许附带备注，仅提取首行的第一个数字。 */
    static BigDecimal parseLegacyPrice(String text) {
        if (!StringUtils.hasText(text)) {
            return null;
        }
        String firstLine = text.split("\\R")[0]
            .replace(",", "")
            .replace("¥", "")
            .replace("$", "")
            .replace("￥", "")
            .trim();
        var matcher = LEGACY_NUMBER.matcher(firstLine);
        if (!matcher.find()) {
            return null;
        }
        try {
            return new BigDecimal(matcher.group());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** 草稿报价须为单一正数金额，最多两位小数。 */
    static BigDecimal parseEntryPrice(String text) {
        if (!StringUtils.hasText(text)) {
            return null;
        }
        var match = ENTRY_PRICE.matcher(text.strip());
        if (!match.matches()) {
            return null;
        }
        BigDecimal amount = new BigDecimal(match.group(1).replace(",", ""));
        return amount.signum() > 0 ? amount : null;
    }

    /** 显式单价列或至少三个样本的组合面料列中，至少八成样本须为有效报价。 */
    static String entryGradeHeader(String header, List<String> values) {
        String name = header.replaceAll("\\s+", "").replaceFirst("#\\d+$", "");
        if (!name.matches(".*(面料|布艺|牛皮|真皮|西皮|羊皮|超纤|超仟|皮革).*")
                || name.matches(".*(另行|另议|系数|倍率|数量|备注|说明|尺寸|编码|等级|单个|立方).*")
                || name.length() > 48 || values.isEmpty()) {
            return null;
        }
        boolean explicit = name.contains("单价") || name.contains("出厂价");
        if (!explicit && !(name.matches(".*[/／].*") && values.size() >= 3)) {
            return null;
        }
        long prices = values.stream().filter(value -> parseEntryPrice(value) != null).count();
        if (prices == 0 || prices * 5 < values.size() * 4L) {
            return null;
        }
        return name.replaceFirst("(?:单价|出厂价).*", "").strip();
    }

    /** 未核实的公式需单独核价，已核实或人工改过的单元格仍须校验金额。 */
    static String entryPriceIssue(Map<String, String> row, String header) {
        if (row.containsKey("__formula__" + header) && !row.containsKey("__checked__" + header)
                && !row.containsKey("__manual__" + header)) {
            return "「" + header + "」含公式报价，请单独核价";
        }
        if (EntryAmounts.differs(row, header) && !row.containsKey("__manual__"+header))
            return "「" + header + "」显示金额与原始数值不同，请在数据清洗中核实原值或手工修订";
        String raw = row.get(header);
        if (StringUtils.hasText(raw) && parseEntryPrice(raw) == null) {
            return "「" + header + "」请填写单一正数金额，最多两位小数";
        }
        return null;
    }

    /**
     * 按表头关键词识别价格列角色：出厂价/工厂价/EXW → factory；
     * 明确销售或未税价格跳过。整理后的含税出厂价进入供应报价，泛用价格列待确认。
     *
     * @param header 价格列原始表头
     * @return 价格列角色或待确认状态
     */
    static String resolvePriceRole(String header) {
        if (!StringUtils.hasText(header)) return PRICE_ROLE_REVIEW;
        String h = header.toLowerCase(java.util.Locale.ROOT);
        boolean factory = h.contains("出厂") || h.contains("工厂") || h.contains("供货") || h.contains("采购")
            || h.contains("批发") || h.contains("成本") || h.contains("exw") || h.contains("factory price") || h.contains("wholesale");
        if (h.replaceAll("\\s+","").matches(".*(面价|附加费|加价|另行报价|另询|另议|销售价|零售价|未税|不含税).*")
            || h.contains("销售价") || h.contains("零售价") || h.contains("市场价") || h.contains("售价")
            || h.contains("retail price") || h.contains("selling price") || h.contains("未税")
            || h.contains("不含税") || h.contains("税前")) return PRICE_ROLE_NONE;
        return factory || h.contains("含税价") ? PRICE_ROLE_FACTORY : PRICE_ROLE_REVIEW;
    }

    static void normalizeStoredPriceRole(PriceColumnInfo column) {
        String headerRole = resolvePriceRole(column.getHeader());
        if (PRICE_ROLE_NONE.equals(headerRole)
            || (PRICE_ROLE_SALES.equals(column.getRole()) && !PRICE_ROLE_FACTORY.equals(headerRole))) {
            column.setRole(PRICE_ROLE_NONE);
        } else if (PRICE_ROLE_SALES.equals(column.getRole())) {
            column.setRole(headerRole);
        }
    }

    static List<PriceColumnInfo> filterSelectedPriceColumns(List<PriceColumnInfo> all,
                                                             List<String> selectedHeaders) {
        // 前端契约：字段缺省/null = 未提供 → 默认全部；显式空数组 [] = 用户明确不选任何价格列（P2-10）
        if (selectedHeaders == null) {
            return all;
        }
        if (selectedHeaders.isEmpty()) {
            return List.of();
        }
        return all.stream()
            .filter(p -> selectedHeaders.contains(p.getHeader()))
            .toList();
    }

    /**
     * 解析确认请求中的价格列选择（含角色）。
     *
     * <p>新契约逐列选择含税出厂价或跳过，旧选择只在识别出的出厂价列上生效。</p>
     *
     * @param all     批次识别的全部价格列
     * @param request 确认导入请求
     * @return 选中价格列（角色已按请求覆盖）
     */
    static List<PriceColumnInfo> resolveSelectedPriceColumns(List<PriceColumnInfo> all,
                                                              ExcelAiMappingRequest request) {
        return resolveSelectedPriceColumns(all, request, false);
    }

    static List<PriceColumnInfo> resolveSelectedPriceColumns(List<PriceColumnInfo> all,
                                                              ExcelAiMappingRequest request, boolean draft) {
        Map<String, String> roleByHeader = explicitPriceRoles(request.getPriceColumnSelections());
        var pending = all.stream().filter(column -> PRICE_ROLE_REVIEW.equals(column.getRole()))
            .map(PriceColumnInfo::getHeader).filter(header -> !roleByHeader.containsKey(header)).toList();
        if (!draft && !pending.isEmpty()) {
            throw new BusinessException("请确认价格列用途：" + String.join("、", pending));
        }
        if (request.getPriceColumnSelections() != null) {
            List<PriceColumnInfo> result = new ArrayList<>();
            for (PriceColumnInfo column : all) {
                String role = roleByHeader.get(column.getHeader());
                if (!PRICE_ROLE_FACTORY.equals(role) || PRICE_ROLE_NONE.equals(resolvePriceRole(column.getHeader()))) {
                    continue;
                }
                if (Boolean.TRUE.equals(column.getManualOnly()) && request.getMapping()!=null
                        && StringUtils.hasText(request.getMapping().get(column.getHeader())))
                    throw new BusinessException("人工报价列不能同时映射为普通字段：" + column.getHeader());
                column.setRole(role);
                result.add(column);
            }
            return result;
        }
        // 旧契约：selectedPriceColumns 选择的价格列全部视为 factory
        List<PriceColumnInfo> selected = filterSelectedPriceColumns(all, request.getSelectedPriceColumns())
            .stream().filter(p -> !PRICE_ROLE_NONE.equals(p.getRole()))
            .filter(p -> !draft || !PRICE_ROLE_REVIEW.equals(p.getRole())).toList();
        if (request.getSelectedPriceColumns() != null) {
            selected.forEach(p -> p.setRole(PRICE_ROLE_FACTORY));
        }
        return selected;
    }

    static Map<String, String> explicitPriceRoles(List<PriceColumnSelection> selections) {
        if (selections == null) return Map.of();
        Map<String, String> roles = new HashMap<>();
        for (PriceColumnSelection selection : selections) {
            if (selection == null || !StringUtils.hasText(selection.getHeader())) continue;
            String role = selection.getRole();
            if (PRICE_ROLE_SALES.equals(role) || PRICE_ROLE_FACTORY.equals(role) || PRICE_ROLE_NONE.equals(role)) {
                roles.put(selection.getHeader(), role);
            }
        }
        return roles;
    }
}
