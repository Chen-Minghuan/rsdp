package com.rsdp.service.ai;

import com.rsdp.service.dictionary.DictResolverService;
import com.rsdp.service.dictionary.SixDimSelectionService;
import com.rsdp.service.product.RskuCodeService;
import com.rsdp.service.product.RspuCodeService;
import com.rsdp.service.system.AuditLogService;

import com.rsdp.security.SecurityOperatorContext;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.dto.AiLabels;
import com.rsdp.entity.AiRecognition;
import com.rsdp.entity.ImageAssets;
import com.rsdp.entity.RspuMaster;
import com.rsdp.entity.RspuScene;
import com.rsdp.entity.RspuStyle;
import com.rsdp.exception.BusinessException;
import com.rsdp.mapper.AiRecognitionMapper;
import com.rsdp.mapper.ImageAssetsMapper;
import com.rsdp.mapper.RspuMapper;
import com.rsdp.mapper.RspuSceneMapper;
import com.rsdp.mapper.RspuStyleMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.List;

/**
 * AI 识别结果持久化服务。
 *
 * <p>将 AI 识别成功/失败后的数据库写入操作封装为独立短事务，
 * 避免与外部 HTTP 调用（AI / Embedding）共享长事务。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AiRecognitionPersistenceService {

    private final RspuMapper rspuMapper;
    private final ImageAssetsMapper imageAssetsMapper;
    private final AiRecognitionMapper aiRecognitionMapper;
    private final RspuStyleMapper rspuStyleMapper;
    private final RspuSceneMapper rspuSceneMapper;
    private final AuditLogService auditLogService;
    private final DictResolverService dictResolverService;
    private final SixDimSelectionService sixDimSelectionService;
    private final RspuCodeService rspuCodeService;
    private final RskuCodeService rskuCodeService;
    private final ObjectMapper objectMapper;

    /**
     * 在独立事务中保存 AI 识别成功结果。
     *
     * @param taskId         任务 ID
     * @param rspuId         RSPU ID
     * @param imageId        图片 ID
     * @param recognitionId  识别记录 ID
     * @param modelName      模型名称
     * @param labels         AI 识别标签
     * @param processingTime 处理耗时（毫秒）
     * @return 最终生效的产品名称（OCR 品名或品类回退名；无则 null）
     */
    @Transactional
    public String saveSuccess(String taskId, String rspuId, String imageId,
                              String recognitionId, String modelName,
                              AiLabels labels, int processingTime) {
        return saveSuccess(taskId, rspuId, imageId, recognitionId, modelName, labels, processingTime, null);
    }

    /**
     * 在独立事务中保存 AI 识别成功结果（显式指定审计操作人）。
     *
     * <p>异步线程（rsdp-async-*）无 SecurityContext，调用方（AsyncTaskProcessor）从
     * async_task.created_by 读出任务创建人显式传入；operator 为空时回落
     * {@link SecurityOperatorContext#currentUsername()}（同步调用链现状）。</p>
     *
     * @param taskId         任务 ID
     * @param rspuId         RSPU ID
     * @param imageId        图片 ID
     * @param recognitionId  识别记录 ID
     * @param modelName      模型名称
     * @param labels         AI 识别标签
     * @param processingTime 处理耗时（毫秒）
     * @param operator       审计操作人（可空，空时回落当前登录用户）
     * @return 最终生效的产品名称（OCR 品名或品类回退名；无则 null）
     */
    @Transactional
    public String saveSuccess(String taskId, String rspuId, String imageId,
                              String recognitionId, String modelName,
                              AiLabels labels, int processingTime, String operator) {
        // RSPU 不存在（含已软删，@TableLogic 查不到）时整笔跳过：
        // 关联表/识别记录均以 RSPU 为前提，RSPU 缺失时写入只会产生孤儿行
        RspuMaster rspu = rspuMapper.selectForUpdate(rspuId);
        if (rspu == null) {
            log.warn("保存识别结果时 RSPU 不存在，跳过全部写入，rspuId={}", rspuId);
            return null;
        }
        String styleCode = dictResolverService.resolveCodeByName("style", labels.getStyle());
        List<String> secondaryStyleCodes = dictResolverService.resolveCodesByNames("style", labels.getSecondaryStyles());
        List<String> sceneCodes = dictResolverService.resolveCodesByNames("scene", labels.getSceneTags());
        var protectedFields = com.rsdp.util.ManualOverrideFields.activePointers(rspu.getManualOverrideFields());
        // Only accepted E predictions may also feed the material and fabric fields.
        var predictions = !isEmptyJson(rspu.getSixDimTags(), "{}")
            || protectedFields.contains("/sixDimTags") ? java.util.Map.<String,List<String>>of()
            : new java.util.LinkedHashMap<>(sixDimSelectionService.predict(rspu, labels).tags());
        if (!predictions.isEmpty()) {
            predictions.keySet().removeIf(axis -> protectedFields.contains("/sixDimTags/" + axis));
        }
        var materialCodes = new java.util.ArrayList<>(dictResolverService.resolveCodesByNames("material",
            labels.getMaterialTags() == null ? List.of() : labels.getMaterialTags()));
        var fabricCodes = new java.util.ArrayList<>(dictResolverService.resolveCodesByNames("fabric", labels.getFabricTags()));
        for (String item : predictions.getOrDefault("E", List.of())) {
            var codes = item.startsWith("fabric:") ? fabricCodes : materialCodes;
            String code = item.substring(item.indexOf(':') + 1);
            if (!codes.contains(code)) codes.add(code);
        }
        String productName = updateRspu(rspu, labels, styleCode, materialCodes, fabricCodes, sceneCodes, predictions, modelName, operator);
        refreshStyleAssociations(rspuId, styleCode, secondaryStyleCodes, operator);
        refreshSceneAssociations(rspuId, sceneCodes, operator);
        markImageProcessed(imageId);
        insertRecognitionRecord(taskId, rspuId, imageId, recognitionId, modelName, labels, processingTime, "success", null);
        return productName;
    }

    /** 统一录入只留识别证据，正式标签及品类由操作人核对后通过商品编辑保存。 */
    @Transactional
    public void saveSuggestion(String taskId, String rspuId, String imageId, long revision,
                               String model, AiLabels labels, int processingTime) {
        var product=rspuMapper.selectForUpdate(rspuId);
        var image=imageAssetsMapper.selectById(imageId);
        if (product==null || image==null || !rspuId.equals(image.getRspuId())
                || !Boolean.TRUE.equals(image.getPrimary()) || image.getContentRevision()!=revision)
            throw new IllegalStateException("商品主图已变化");
        insertRecognitionRecord(taskId,rspuId,imageId,com.rsdp.util.IdGenerator.recognitionId(),
            model,labels,processingTime,"success",null);
        imageAssetsMapper.update(null,new com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper<ImageAssets>()
            .eq("image_id",imageId).eq("content_revision",revision).set("ai_processed",true));
    }

    // 仅供录入页对照。重新识别时主档可能已被人工保护，不得把主档值冒充模型建议。
    /** 依据商品上下文生成待复核的六维识别建议。 */
    public SixDimSelectionService.Prediction reviewSuggestions(RspuMaster product, AiLabels labels) {
        return sixDimSelectionService.predict(product, labels);
    }

    /**
     * 在独立事务中保存 AI 识别失败结果（RSPU status 保持 processing，不置 active）。
     *
     * @param taskId        任务 ID
     * @param rspuId        RSPU ID
     * @param imageId       图片 ID
     * @param recognitionId 识别记录 ID
     * @param modelName     模型名称
     * @param errorMessage  错误信息
     */
    @Transactional
    public void saveFailure(String taskId, String rspuId, String imageId,
                            String recognitionId, String modelName, String errorMessage) {
        saveFailure(taskId, rspuId, imageId, recognitionId, modelName, errorMessage, null);
    }

    /**
     * 在独立事务中保存 AI 识别失败结果（显式指定审计操作人，语义同
     * {@link #saveSuccess(String, String, String, String, String, AiLabels, int, String)}）。
     *
     * @param taskId        任务 ID
     * @param rspuId        RSPU ID
     * @param imageId       图片 ID
     * @param recognitionId 识别记录 ID
     * @param modelName     模型名称
     * @param errorMessage  错误信息
     * @param operator      审计操作人（可空，空时回落当前登录用户）
     */
    @Transactional
    public void saveFailure(String taskId, String rspuId, String imageId,
                            String recognitionId, String modelName, String errorMessage, String operator) {
        insertRecognitionRecord(taskId, rspuId, imageId, recognitionId, modelName, null, 0, "failed", errorMessage);
        markRspuAsDoubtful(rspuId, modelName, operator);
    }

    /**
     * 解析审计操作人：显式传入优先，为空回落当前登录用户（同步链路现状）。
     *
     * @param operator 显式操作人（可空）
     * @return 有效操作人
     */
    private String resolveOperator(String operator) {
        return StringUtils.hasText(operator) ? operator : SecurityOperatorContext.currentUsername();
    }

    private String updateRspu(RspuMaster rspu, AiLabels labels, String styleCode,
                            List<String> materialCodes, List<String> fabricCodes, List<String> sceneCodes, java.util.Map<String,List<String>> predictions,
                            String modelName, String operator) {
        String rspuId = rspu.getRspuId();
        RspuMaster oldSnapshot = snapshot(rspu);
        // 人工/Excel 已明确提供的字段不被 AI 覆盖，AI 只补空缺
        // （来源判断 = 字段是否为空；Excel 导入与人工录入提供过的字段必然非空）
        if (isBlankOrUnidentified(rspu.getPositioningLabel())) {
            rspu.setPositioningLabel(styleCode != null ? styleCode : labels.getStyle());
        }
        if (!predictions.isEmpty()) {
            rspu.setSixDimTags(toJson(predictions));
        }
        if (!StringUtils.hasText(rspu.getColorPrimaryName())) {
            rspu.setColorPrimaryName(labels.getColorPrimaryName());
        }
        // 产品名称：优先 AI OCR 提取；图上无文字时回退品类名（如「座椅」）；人工/Excel 已填不覆盖
        if (!StringUtils.hasText(rspu.getProductName())) {
            String ocrName = labels.getOcr() != null ? labels.getOcr().getProductName() : null;
            if (StringUtils.hasText(ocrName) && !isUnidentifiedName(ocrName)) {
                rspu.setProductName(ocrName);
            } else {
                String categoryName = dictResolverService.resolveNameByCode("category", rspu.getCategoryCode());
                // resolveNameByCode 找不到时返回原码，原码不作为名称使用
                if (StringUtils.hasText(categoryName) && !categoryName.equals(rspu.getCategoryCode())) {
                    rspu.setProductName(categoryName);
                }
            }
        }
        if (isEmptyJson(rspu.getColorPrimaryHsv(), "[]")) {
            rspu.setColorPrimaryHsv(toJson(labels.getColorPrimaryHsv()));
        }
        if (isEmptyJson(rspu.getMaterialTags(), "[]")
                && !com.rsdp.util.ManualOverrideFields.isActive(rspu.getManualOverrideFields(), "/materialTags")) {
            rspu.setMaterialTags(toJson(materialCodes));
        }
        // 面料标签：与材质同模式，AI 只补空缺。
        // 面料由同一次 AI 调用综合图片文字与视觉输出（模型看图同时读字），
        // 无需像材质那样再做 OCR 文字覆盖
        if (isEmptyJson(rspu.getFabricTags(), "[]")
                && !com.rsdp.util.ManualOverrideFields.isActive(rspu.getManualOverrideFields(), "/fabricTags")) {
            rspu.setFabricTags(toJson(fabricCodes));
        }
        if (isEmptyJson(rspu.getSceneTags(), "[]")) {
            rspu.setSceneTags(toJson(sceneCodes));
        }
        // 置信度是 AI 识别产物（无人工来源），始终更新；
        // 图片向量由 pgvector 向量存储接管（ProductVectorStore）；style_vector 列已于 V15 退役删除
        rspu.setAestheticsConfidence(labels.getConfidence());
        rspu.setSourceAgentVersion(modelName);
        String previousStatus = rspu.getStatus();
        rspu.setStatus(null);

        // AI 识别后尝试生成 RSPU 业务编码；无法推断尺寸或风格时留空不阻断
        assignRspuCodeIfPossible(rspu, styleCode, operator);

        rspu.setUpdatedAt(LocalDateTime.now());
        rspuMapper.updateById(rspu);
        String persistedStatus = previousStatus;
        if ("processing".equals(previousStatus)) {
            int activated = rspuMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper<RspuMaster>()
                .eq("rspu_id", rspuId).eq("status", "processing").set("status", "active"));
            if (activated == 1) {
                persistedStatus = "active";
            } else {
                RspuMaster current = rspuMapper.selectById(rspuId);
                persistedStatus = current == null ? previousStatus : current.getStatus();
            }
        }
        rspu.setStatus(persistedStatus);
        auditLogService.logUpdate("rspu_master", rspuId, oldSnapshot, rspu, resolveOperator(operator));
        return rspu.getProductName();
    }

    /**
     * AI 识别补全风格后补发 RSPU 业务编码（rspu_code 为空时）。
     *
     * <p>品类用 rspu.category_code，风格用新补的风格码（无则用现有定位标签；
     * 缺失/未归一由发号服务降级为 TBD 段）。assignCode 本身幂等
     * （已有 code 直接返回），发号失败（含非业务异常）捕获降级仅记日志，不影响识别主流程。</p>
     */
    private void assignRspuCodeIfPossible(RspuMaster rspu, String styleCode, String operator) {
        if (StringUtils.hasText(rspu.getRspuCode())) {
            return;
        }
        String categoryCode = rspu.getCategoryCode();
        if (!StringUtils.hasText(categoryCode)) {
            return;
        }
        String effectiveStyleCode = StringUtils.hasText(styleCode) ? styleCode : rspu.getPositioningLabel();
        try {
            String code = rspuCodeService.assignCode(rspu.getRspuId(), categoryCode,
                effectiveStyleCode, operator);
            // assignCode 内部已落库；同步到当前实体，避免后续 updateById 用旧快照覆盖
            rspu.setRspuCode(code);
            log.info("AI 识别补全风格后补发 RSPU 业务编码成功，rspuId={}，rspuCode={}", rspu.getRspuId(), code);
            // RSPU 发号成功，联动补发此前因无 rspu_code 而"无码创建"的 RSKU 业务编码
            int backfilled = rskuCodeService.backfillCodesByRspu(rspu.getRspuId(), operator);
            if (backfilled > 0) {
                log.info("RSPU 补码后联动补发 RSKU 业务编码，rspuId={}，补发数量={}", rspu.getRspuId(), backfilled);
            }
        } catch (BusinessException e) {
            // 发号失败不阻断识别主流程（复核机制已移除，仅记日志）
            log.warn("AI 识别后生成 RSPU 业务编码失败，rspuId={}，原因={}", rspu.getRspuId(), e.getMessage());
        } catch (Exception e) {
            // 非业务异常（基础设施故障等）同样降级：不中断识别结果落库
            log.warn("AI 识别后补发 RSPU 业务编码异常，rspuId={}", rspu.getRspuId(), e);
        }
    }

    /**
     * 定位标签是否为空缺（null/空串/「待识别」占位），空缺时允许 AI 填充。
     */
    private boolean isBlankOrUnidentified(String value) {
        return !StringUtils.hasText(value) || "待识别".equals(value.trim());
    }

    /**
     * AI 给出的"无名称"占位值（未知/待识别/unknown）不作为产品名称使用——
     * 图上无文字时模型会返回这类占位，落入名称字段会覆盖掉后续回退品类名的机会。
     */
    private boolean isUnidentifiedName(String value) {
        String v = value.trim();
        return "未知".equals(v) || "待识别".equals(v) || "unknown".equalsIgnoreCase(v);
    }

    /**
     * JSON 字段是否为空缺（null/空串/空数组/空对象），空缺时允许 AI 填充。
     */
    private boolean isEmptyJson(String value, String emptyForm) {
        return !StringUtils.hasText(value) || emptyForm.equals(value.trim());
    }

    /**
     * 识别失败兜底：status 保持 processing（不置 active），记录来源模型版本。
     *
     * <p>识别失败 = 识别未完成，产品应留在 processing 避免进入在售列表/检索/官网
     * （均只消费 active），直到重新识别成功（翻 active）。
     * 复核机制已于 2026-09-28 移除，不再置存疑。</p>
     */
    private void markRspuAsDoubtful(String rspuId, String modelName, String operator) {
        RspuMaster rspu = rspuMapper.selectById(rspuId);
        if (rspu == null) {
            log.warn("识别失败联动更新 RSPU 时记录不存在，rspuId={}", rspuId);
            return;
        }

        RspuMaster oldSnapshot = snapshot(rspu);
        rspu.setSourceAgentVersion(modelName);
        rspu.setUpdatedAt(LocalDateTime.now());
        String previousStatus = rspu.getStatus();
        rspu.setStatus(null);
        rspuMapper.updateById(rspu);
        rspu.setStatus(previousStatus);
        auditLogService.logUpdate("rspu_master", rspuId, oldSnapshot, rspu, resolveOperator(operator));
    }

    private void refreshStyleAssociations(String rspuId, String styleCode, List<String> secondaryStyleCodes, String operator) {
        // 人工/Excel 已明确提供风格关联时不覆盖，AI 只补空缺
        Long existing = rspuStyleMapper.selectCount(new QueryWrapper<RspuStyle>().eq("rspu_id", rspuId));
        if (existing != null && existing > 0) {
            return;
        }
        List<String> insertedCodes = new java.util.ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        // 主风格归一失败（styleCode 为空）只跳过主风格写入，不阻断已归一成功的备选风格
        if (styleCode != null && !styleCode.isBlank()) {
            RspuStyle style = new RspuStyle();
            style.setRspuId(rspuId);
            style.setDictType("style");
            style.setStyleCode(styleCode);
            style.setIsPrimary(true);
            style.setCreatedAt(LocalDateTime.now());
            rspuStyleMapper.insert(style);
            insertedCodes.add(styleCode);
            seen.add(styleCode);
        }
        // 备选风格（AI 识别输出，去重且不与主风格重复）
        if (secondaryStyleCodes != null) {
            for (String secondaryCode : secondaryStyleCodes) {
                if (secondaryCode == null || secondaryCode.isBlank() || !seen.add(secondaryCode)) {
                    continue;
                }
                RspuStyle secondary = new RspuStyle();
                secondary.setRspuId(rspuId);
                secondary.setDictType("style");
                secondary.setStyleCode(secondaryCode);
                secondary.setIsPrimary(false);
                secondary.setCreatedAt(LocalDateTime.now());
                rspuStyleMapper.insert(secondary);
                insertedCodes.add(secondaryCode);
            }
        }
        if (insertedCodes.isEmpty()) {
            return;
        }
        // 汇总审计（P2-5）：每 RSPU 一条，detail 记风格码前后集合（AI 只补空缺，旧集合恒为空）
        auditLogService.logUpdate("rspu_style", rspuId,
            java.util.Map.of("styleCodes", List.of()), java.util.Map.of("styleCodes", insertedCodes),
            resolveOperator(operator));
    }

    private void refreshSceneAssociations(String rspuId, List<String> sceneCodes, String operator) {
        // 人工/Excel 已明确提供场景关联时不覆盖，AI 只补空缺
        Long existing = rspuSceneMapper.selectCount(new QueryWrapper<RspuScene>().eq("rspu_id", rspuId));
        if (existing != null && existing > 0) {
            return;
        }
        if (sceneCodes == null || sceneCodes.isEmpty()) {
            return;
        }
        List<String> insertedCodes = new java.util.ArrayList<>();
        for (String sceneCode : sceneCodes) {
            RspuScene scene = new RspuScene();
            scene.setRspuId(rspuId);
            scene.setDictType("scene");
            scene.setSceneCode(sceneCode);
            scene.setCreatedAt(LocalDateTime.now());
            rspuSceneMapper.insert(scene);
            insertedCodes.add(sceneCode);
        }
        // 汇总审计（P2-5）：每 RSPU 一条，detail 记场景码前后集合（AI 只补空缺，旧集合恒为空）
        auditLogService.logUpdate("rspu_scene", rspuId,
            java.util.Map.of("sceneCodes", List.of()), java.util.Map.of("sceneCodes", insertedCodes),
            resolveOperator(operator));
    }

    private void markImageProcessed(String imageId) {
        ImageAssets imageAsset = imageAssetsMapper.selectById(imageId);
        if (imageAsset != null) {
            imageAsset.setAiProcessed(true);
            imageAssetsMapper.updateById(imageAsset);
        }
    }

    private void insertRecognitionRecord(String taskId, String rspuId, String imageId,
                                         String recognitionId, String modelName,
                                         AiLabels labels, int processingTime,
                                         String status, String errorMessage) {
        AiRecognition rec = new AiRecognition();
        rec.setRecognitionId(recognitionId);
        rec.setImageId(imageId);
        rec.setRspuId(rspuId);
        rec.setTaskId(taskId);
        rec.setModelName(modelName);
        rec.setRecognitionType("label");
        rec.setEndpoint("/chat/completions");
        rec.setStatus(status);
        rec.setProcessingTimeMs(processingTime);
        rec.setCreatedAt(LocalDateTime.now());

        if (labels != null) {
            rec.setOutputData(toJson(labels));
            rec.setParsedStyle(labels.getStyle());
            rec.setParsedSixDim(toJson(labels.getSixDimTags()));
            rec.setParsedColorHsv(toJson(labels.getColorPrimaryHsv()));
            rec.setParsedSceneTags(toJson(labels.getSceneTags()));
            rec.setParsedOcr(toJson(labels.getOcr()));
            rec.setConfidence(labels.getConfidence());
        }

        if (errorMessage != null) {
            rec.setErrorMessage(errorMessage);
        }

        aiRecognitionMapper.insert(rec);
    }

    private RspuMaster snapshot(RspuMaster source) {
        RspuMaster copy = new RspuMaster();
        copy.setRspuId(source.getRspuId());
        copy.setCategoryCode(source.getCategoryCode());
        copy.setCategoryPath(source.getCategoryPath());
        copy.setPositioningLabel(source.getPositioningLabel());
        copy.setColorPrimaryName(source.getColorPrimaryName());
        copy.setColorPrimaryHsv(source.getColorPrimaryHsv());
        copy.setMaterialTags(source.getMaterialTags());
        copy.setFabricTags(source.getFabricTags());
        copy.setSceneTags(source.getSceneTags());
        copy.setSixDimTags(source.getSixDimTags());
        copy.setStatus(source.getStatus());
        copy.setAestheticsConfidence(source.getAestheticsConfidence());
        copy.setProductLevel(source.getProductLevel());
        copy.setSourceAgentVersion(source.getSourceAgentVersion());
        copy.setCreatedAt(source.getCreatedAt());
        copy.setUpdatedAt(source.getUpdatedAt());
        return copy;
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            log.warn("JSON 序列化失败", e);
            return "{}";
        }
    }
}
