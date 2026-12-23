package com.rsdp.dto.response;

import java.util.List;
import java.util.UUID;

/** 无匹配与接口降级分别展示。 */
public record BookTextAdvice(String status,String model,List<Option> matches,String reason,boolean cached) {
    public record Option(UUID candidate,double confidence,String reason,List<String> conflicts) {}
}
