package com.rsdp.dto.response;

import com.rsdp.common.PageResult;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/** 主档统计和调用账分开计量。无人工样本时不推断正确率。 */
public record AiReport(Map<String,Object> summary,List<Map<String,Object>> categories,
                       PageResult<String> products,List<Map<String,Object>> usage,
                       List<Map<String,Object>> quality,BigDecimal dailyBudget,BigDecimal today) {}
