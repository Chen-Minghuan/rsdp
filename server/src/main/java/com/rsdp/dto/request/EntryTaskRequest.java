package com.rsdp.dto.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 保存整份 Excel 修订，版本号与 Excel 预览版本分别校验。 */
public record EntryTaskRequest(long revision, @Valid @NotNull ExcelAiMappingRequest settings,
                               Map<Integer, Specification> specifications) {
    /** 规格证据、展示用途及明确共图范围，按原始行定位。 */
    public record Specification(String structure, String direction, String unit, String imageRole,
                                List<Integer> shareWith, boolean primary, String kind,
                                List<Component> components, Map<String, Picture> pictures) {
        /** 兼容原先按行配置的草稿。 */
        public Specification(String structure, String direction, String unit, String imageRole,
                             List<Integer> shareWith, boolean primary) {
            this(structure,direction,unit,imageRole,shareWith,primary,"single",List.of(),Map.of());
        }
        /** 旧草稿未指定类型时仍为普通单件。 */
        public String kind() { return kind == null ? "single" : kind; }
    }
    /** 明细只允许引用本次同组内已核实的模块行。 */
    public record Component(int row, int quantity) {}
    /** 按图片内容独立指定用途与目标，空目标仅作为来源证据。 */
    public record Picture(String role, List<Integer> targets, boolean primary) {}
    /** 冻结勾选集合。 */
    public record Selection(long revision, @NotNull List<UUID> ids) {}
    /** 原请求重试沿用同一标识。 */
    public record Confirm(@NotNull UUID token, @NotNull UUID requestId) {}
}
