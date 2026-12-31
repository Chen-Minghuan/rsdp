package com.rsdp.dto.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 保存整份 Excel 修订，版本号与 Excel 预览版本分别校验。 */
public record EntryTaskRequest(long revision, @Valid @NotNull ExcelAiMappingRequest settings,
                               Map<Integer, Specification> specifications, Map<Integer,Component> references,
                               boolean recognize, boolean vectorize, Book book,
                               @jakarta.validation.constraints.Pattern(regexp="manual|smart") String reviewMode) {
    /** 旧版仅建议和未选模式的草稿恢复为人工复核，不扩大自动写入范围。 */
    public EntryTaskRequest {
        if (reviewMode == null || "suggest".equals(reviewMode)) reviewMode = "manual";
    }

    /** 旧草稿沿用人工复核。 */
    public EntryTaskRequest(long revision, ExcelAiMappingRequest settings, Map<Integer,Specification> specifications,
                            Map<Integer,Component> references, boolean recognize, boolean vectorize, Book book) {
        this(revision,settings,specifications,references,recognize,vectorize,book,"manual");
    }
    /** 保留独立工作簿的保存入口。 */
    public EntryTaskRequest(long revision, ExcelAiMappingRequest settings, Map<Integer,Specification> specifications,
                            Map<Integer,Component> references, boolean recognize, boolean vectorize) {
        this(revision,settings,specifications,references,recognize,vectorize,null);
    }
    /** 正数键为工作表行，负数键为本工作簿任务内的拆款编号，关联由画册任务和候选 UUID 标识。 */
    public record Book(String task,long revision,Map<Integer,Match> rows) {}
    public record Match(UUID candidate,int sourceRow,boolean checked,Map<UUID,Picture> pictures,boolean originalQuoteVerified,
                        Integer depthPage,Integer depthMm,boolean photosOnly) {
        /** 旧草稿的画册商品保持独占绑定，图片匹配只借用已选图片。 */
        public Match(UUID candidate,int sourceRow,boolean checked,Map<UUID,Picture> pictures,boolean originalQuoteVerified,
                     Integer depthPage,Integer depthMm) {
            this(candidate,sourceRow,checked,pictures,originalQuoteVerified,depthPage,depthMm,false);
        }
        /** 未手工测读深度的工作簿沿用原关联。 */
        public Match(UUID candidate,int sourceRow,boolean checked,Map<UUID,Picture> pictures,boolean originalQuoteVerified) {
            this(candidate,sourceRow,checked,pictures,originalQuoteVerified,null,null);
        }
        /** 未明确指定时不确认拆款的原行报价。 */
        public Match(UUID candidate,int sourceRow,boolean checked,Map<UUID,Picture> pictures) {
            this(candidate,sourceRow,checked,pictures,false);
        }
    }
    /** 未选择时旧草稿绝不触发外部调用。 */
    public EntryTaskRequest(long revision, ExcelAiMappingRequest settings, Map<Integer,Specification> specifications,
                            Map<Integer,Component> references) {
        this(revision,settings,specifications,references,false,false);
    }
    /** 兼容无跨表复用决策的原始草稿。 */
    public EntryTaskRequest(long revision, ExcelAiMappingRequest settings, Map<Integer,Specification> specifications) {
        this(revision,settings,specifications,null);
    }

    /** 规格证据、展示用途及明确共图范围，按原始行定位。 */
    public record Specification(String structure, String direction, String unit, String imageRole,
                                List<Integer> shareWith, boolean primary, String kind,
                                List<Component> components, Map<String, Picture> pictures,
                                String name, String finish, boolean sharedPrice, boolean pendingModel,
                                String priceTier, boolean omitQuote, String rowAction, boolean missingModel) {
        /** 旧草稿未选择原行归属或无厂号建档。 */
        public Specification(String structure, String direction, String unit, String imageRole,
                             List<Integer> shareWith, boolean primary, String kind, List<Component> components,
                             Map<String, Picture> pictures, String name, String finish, boolean sharedPrice,
                             boolean pendingModel, String priceTier, boolean omitQuote) {
            this(structure,direction,unit,imageRole,shareWith,primary,kind,components,pictures,name,finish,
                sharedPrice,pendingModel,priceTier,omitQuote,null,false);
        }
        /** 兼容旧版逐图配置请求。 */
        public Specification(String structure, String direction, String unit, String imageRole,
                             List<Integer> shareWith, boolean primary, String kind,
                             List<Component> components, Map<String, Picture> pictures) {
            this(structure,direction,unit,imageRole,shareWith,primary,kind,components,pictures,null,null,false,false,null,false);
        }
        /** 兼容原先按行配置的草稿。 */
        public Specification(String structure, String direction, String unit, String imageRole,
                             List<Integer> shareWith, boolean primary) {
            this(structure,direction,unit,imageRole,shareWith,primary,"single",List.of(),Map.of());
        }
        /** 旧草稿未指定类型时仍为普通单件。 */
        public String kind() { return kind == null ? "single" : kind; }
    }
    /** 行号用于本组模块，已有单件按本厂供应和预选版本引用。 */
    public record Component(int row, int quantity, String supply, String version) {
        /** 原有模块行引用保持兼容。 */
        public Component(int row,int quantity) { this(row,quantity,null,null); }
    }
    /** 按图片内容独立指定用途与目标，空目标仅作为来源证据。 */
    public record Picture(String role, List<Integer> targets, boolean primary) {}
    /** 冻结勾选集合。 */
    public record Selection(long revision, @NotNull List<UUID> ids) {}
    /** 原请求重试沿用同一标识。 */
    public record Confirm(@NotNull UUID token, @NotNull UUID requestId) {}
}
