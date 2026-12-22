package com.rsdp.service.task;

import com.rsdp.service.ai.AiRecognitionPersistenceService;
import com.rsdp.service.ai.CategoryShadowService;
import com.rsdp.service.ai.EmbeddingService;
import com.rsdp.service.ai.ProductVisionContext;
import com.rsdp.service.ai.StyleMatchingService;
import com.rsdp.service.ai.VisionService;
import com.rsdp.service.product.RspuVariantService;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.dto.AiLabels;
import com.rsdp.dto.Dimensions;
import com.rsdp.dto.OcrResult;
import com.rsdp.dto.StyleMatchResult;
import com.rsdp.entity.AsyncTask;
import com.rsdp.entity.ImageAssets;
import com.rsdp.entity.RspuDuplicateSuspect;
import com.rsdp.entity.RspuMaster;
import com.rsdp.mapper.AsyncTaskMapper;
import com.rsdp.mapper.ImageAssetsMapper;
import com.rsdp.mapper.RspuDuplicateSuspectMapper;
import com.rsdp.mapper.RspuMapper;
import com.rsdp.service.ai.EmbeddingService.ImageEmbedding;
import com.rsdp.service.storage.StorageService;
import com.rsdp.service.vector.ProductVectorStore;
import com.rsdp.service.vector.VectorHit;
import com.rsdp.service.vector.VectorStaleImageException;
import com.rsdp.util.IdGenerator;
import com.rsdp.util.OcrPostProcessor;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.util.StringUtils;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

@Slf4j
@RequiredArgsConstructor
final class ProductRecognitionTask {

    private final AsyncTaskMapper asyncTaskMapper;
    private final RspuMapper rspuMapper;
    private final VisionService visionService;
    private final EmbeddingService embeddingService;
    private final ProductVectorStore productVectorStore;
    private final ImageAssetsMapper imageAssetsMapper;
    private final StorageService storageService;
    private final AiRecognitionPersistenceService persistenceService;
    private final CategoryShadowService categoryShadowService;
    private final StyleMatchingService styleMatchingService;
    private final RspuVariantService rspuVariantService;
    private final RspuDuplicateSuspectMapper duplicateSuspectMapper;
    private final ObjectMapper objectMapper;
    private final String aiModel;
    private final long maxImageSize;
    private final double duplicateSimilarThreshold;
    private final TaskProgress taskProgress;

    void processProduct(String taskId,String rspuId,String imageId,String objectKey) {
        log.info("开始异步处理产品录入任务，taskId={}", taskId);
        // 原子认领任务：仅 pending 状态可置为 processing，防止多执行器并发重复处理同一任务
        if (asyncTaskMapper.claimPendingTask(taskId) == 0) {
            log.warn("任务已被认领或不处于 pending 状态，跳过处理，taskId={}", taskId);
            return;
        }

        if (visionService.simulated()) {
            // 旧版录入会直接写入商品，模拟模式不得进入保存或失败改档流程。
            taskProgress.safeUpdateTaskStatus(taskId,"failed",100,null,"模拟模式不生成正式商品识别结果");
            return;
        }
        // 审计操作人和输入数据共用一次任务查询。
        AsyncTask task = taskProgress.loadTaskQuietly(taskId);
        // 审计操作人：异步线程无 SecurityContext（ThreadLocal 为空会落成 anonymous），
        // 显式取任务创建人（async_task.created_by）透传给所有写库审计；取不到按 system
        String operator = TaskProgress.resolveTaskOperator(task);
        com.fasterxml.jackson.databind.JsonNode inputRoot = taskProgress.parseInputDataRoot(task);

        // 分段耗时埋点：排队（任务创建→认领）、视觉识别、向量生成、识别结果入库、向量写入。
        // 用于判断批量识别瓶颈在模型请求还是图片处理/入库；-1 表示该阶段未执行或不可得
        long taskStartMillis = System.currentTimeMillis();
        long queueWaitMs = (task != null && task.getCreatedAt() != null)
            ? Math.max(0L, Duration.between(task.getCreatedAt(), LocalDateTime.now()).toMillis())
            : -1L;

        String recognitionId = IdGenerator.recognitionId();
        String modelName = aiModel;
        int processingTime = 0;
        long embeddingMs = -1L;
        long persistMs = -1L;
        long vectorPersistMs = -1L;

        RspuMaster rspu = rspuMapper.selectById(rspuId);
        String categoryCode = rspu != null ? rspu.getCategoryCode() : null;

        // 任务可能在队列里等待很久。主图删除、迁移或换源后不再为旧任务发起付费调用。
        ImageAssets asset;
        try {
            asset = imageAssetsMapper.selectById(imageId);
        } catch (Exception ex) {
            log.warn("读取识别图片版本失败，taskId={}", taskId, ex);
            taskProgress.safeUpdateTaskStatus(taskId, "failed", 100, null, "暂时无法核对图片版本，请重试");
            return;
        }
        if (rspu == null || asset == null || asset.getDeletedAt() != null
                || (asset.getRspuId() != null && !rspuId.equals(asset.getRspuId()))
                || (asset.getStoragePath() != null && !asset.getStoragePath().equals(objectKey))) {
            taskProgress.safeUpdateTaskStatus(taskId, "failed", 100, null, "商品或图片已失效，请核对后重新识别");
            return;
        }
        long currentRevision = asset.getContentRevision() == null ? 1L : asset.getContentRevision();
        String imageVariantId = asset.getVariantId();

        byte[] imageBytes;
        try (InputStream imageStream = storageService.get(objectKey)) {
            imageBytes = "re_recognize".equals(inputSource(inputRoot))
                ? com.rsdp.util.ImageResizer.readForAnalysis(imageStream, Math.toIntExact(maxImageSize))
                : imageStream.readAllBytes();
            if (imageBytes.length > maxImageSize) {
                String msg = "图片大小超过限制：" + imageBytes.length + " 字节（最大允许 " + maxImageSize + " 字节）";
                log.error("{}，taskId={}", msg, taskId);
                safeSaveFailure(taskId, rspuId, imageId, recognitionId, modelName, msg, operator);
                taskProgress.safeUpdateTaskStatus(taskId, "failed", 100, null, msg);
                return;
            }
        } catch (Exception e) {
            log.error("读取图片失败，taskId={}", taskId, e);
            safeSaveFailure(taskId, rspuId, imageId, recognitionId, modelName, e.getMessage(), operator);
            taskProgress.safeUpdateTaskStatus(taskId, "failed", 100, null, e.getMessage());
            return;
        }

        // 文档和表格导入、已建档商品的重新识别均使用已确定的图片与品类。
        ProductVisionContext context = productContext(rspu, imageVariantId);

        AiLabels labels;
        // 识别成功结果是否已提交：已提交后，后续非关键步骤（默认变体/向量/结果序列化）失败
        // 只能降级为 partial_success，绝不能再走 saveFailure（recognitionId 主键冲突 + 覆盖成功状态）
        boolean successSaved = false;
        try (InputStream imageStream = new ByteArrayInputStream(imageBytes)) {
            long aiStart = System.currentTimeMillis();
            if (context.available()) {
                labels = visionService.recognizeTypedImage(imageStream, null,
                    categoryCode, rspu.getProductTypeCode(), context);
            } else if (rspu != null && StringUtils.hasText(rspu.getProductTypeCode())) {
                labels = visionService.recognizeTypedImage(imageStream, null,
                    categoryCode, rspu.getProductTypeCode());
            } else {
                labels = visionService.recognizeImage(imageStream, categoryCode);
            }
            processingTime = (int) (System.currentTimeMillis() - aiStart);

            // 文档导入时，页面级检测提取的产品旁说明文字合并进 OCR（裁剪图不含这些文字）
            mergePageOcr(labels, extractPageOcr(inputRoot));

            // AI 标签后处理：清洗 OCR 字段，规范化尺寸，OCR 材质兜底
            postProcessLabels(labels);

            // 风格数据库校验：基于 style_matching_formula 计算风格匹配得分
            StyleMatchResult styleMatch = styleMatchingService.match(labels, rspuId, categoryCode);
            if (styleMatch != null) {
                labels.setConfidence(styleMatch.getConfidence());
                log.info("风格匹配评分完成，rspuId={}，style={}，score={}，confidence={}",
                    rspuId, styleMatch.getStyleCode(), styleMatch.getOverallScore(), styleMatch.getConfidence());
            }

            taskProgress.updateTaskStatus(taskId, "processing", 60, null, null);

            long embedStart = System.currentTimeMillis();
            ImageEmbedding imageEmbedding = embedImageSafely(rspuId, imageBytes);
            embeddingMs = System.currentTimeMillis() - embedStart;
            float[] embedding = imageEmbedding != null ? imageEmbedding.vector() : null;

            long persistStart = System.currentTimeMillis();
            String productName = persistenceService.saveSuccess(taskId, rspuId, imageId, recognitionId, modelName,
                labels, processingTime, operator);
            persistMs = System.currentTimeMillis() - persistStart;
            successSaved = true;

            // 扩展品类旁路：异步独立执行，只写 Shadow 结果，不改变本次正式分类或任何业务字段。
            try {
                if (categoryShadowService.isEnabled()) {
                    categoryShadowService.evaluateAndStore(
                        recognitionId, rspuId, imageId, categoryCode, imageBytes, context);
                }
            } catch (Exception e) {
                log.warn("提交扩展品类 Shadow 任务失败，忽略旁路，recognitionId={}", recognitionId, e);
            }

            // 同款检测（写入向量前召回比对）：相似度超阈值时落疑似同款配对，
            // 由合并工具人工裁决保留或合并——不硬拦截（同款不同工厂是合法场景）
            if (embedding != null) {
                try {
                    flagDuplicateSuspect(rspuId, embedding, operator);
                } catch (Exception e) {
                    log.warn("同款检测失败，跳过，rspuId={}", rspuId, e);
                }
            }

            // 以下为非关键步骤，失败仅降级为 partial_success，不影响已提交的识别结果
            String degradeError = null;

            // AI 识别成功后，若该 RSPU 尚无变体，自动创建默认变体，便于后续批量绑定工厂报价
            try {
                rspuVariantService.initializeDefaultVariant(rspuId, labels);
            } catch (Exception e) {
                log.error("创建默认变体失败，rspuId={}", rspuId, e);
                degradeError = "AI 识别完成，但创建默认变体失败";
            }

            boolean vectorPersisted = false;
            if (imageEmbedding != null) {
                // 失败时返回降级文案（区分"存储故障"与"图片已更新被丢弃"），成功返回 null
                long vectorStart = System.currentTimeMillis();
                String vectorError = persistVector(imageId, currentRevision, imageEmbedding);
                vectorPersistMs = System.currentTimeMillis() - vectorStart;
                vectorPersisted = vectorError == null;
                if (vectorError != null) {
                    degradeError = vectorError;
                }
            } else {
                degradeError = "AI 识别完成，但生成图片向量失败，以图搜图功能可能不可用";
            }

            String finalStatus = (vectorPersisted && degradeError == null) ? "done" : "partial_success";
            String resultData = null;
            try {
                // resultData 供录入中心展示：AI 原始标签 + 最终生效的产品名称（OCR 品名或品类回退名）
                com.fasterxml.jackson.databind.node.ObjectNode resultNode = objectMapper.valueToTree(labels);
                // 任务只展示最终合法建议及其状态，备选和模型原始自评留在识别记录内。
                resultNode.remove("sixDimAlternatives");
                resultNode.remove("sixDimCertainty");
                resultNode.put("productName", productName);
                resultNode.put("categoryCode", categoryCode);
                resultNode.put("imageRevision", currentRevision);
                RspuMaster saved = rspuMapper.selectById(rspuId);
                if (saved != null) {
                    resultNode.put("productTypeCode", saved.getProductTypeCode());
                    resultNode.set("sixDimTags", objectMapper.valueToTree(
                        com.rsdp.util.SixDimTags.read(saved.getSixDimTags())));
                    try {
                        var prediction = persistenceService.reviewSuggestions(saved, labels);
                        resultNode.set("sixDimSuggestions", objectMapper.valueToTree(prediction.tags()));
                        resultNode.set("sixDimCertainty", objectMapper.valueToTree(prediction.certainty()));
                        if (prediction.warning() != null) resultNode.put("sixDimWarning", prediction.warning());
                    } catch (RuntimeException ex) {
                        // 建议仅供人工对照，字典异常不能使已成功的识别任务降级。
                        log.warn("读取六维对照建议失败，taskId={}", taskId, ex);
                    }
                }
                // 分段耗时随任务结果落库（免改表），供批量导入性能分析按 taskId 回查
                com.fasterxml.jackson.databind.node.ObjectNode timingNode = resultNode.putObject("stageTiming");
                timingNode.put("queueWaitMs", queueWaitMs);
                timingNode.put("visionMs", processingTime);
                timingNode.put("embeddingMs", embeddingMs);
                timingNode.put("persistMs", persistMs);
                timingNode.put("vectorPersistMs", vectorPersistMs);
                timingNode.put("totalMs", System.currentTimeMillis() - taskStartMillis);
                resultData = objectMapper.writeValueAsString(resultNode);
            } catch (Exception e) {
                log.error("序列化任务结果失败，taskId={}", taskId, e);
                finalStatus = "partial_success";
                degradeError = degradeError != null ? degradeError : "AI 识别完成，但结果序列化失败";
            }
            taskProgress.updateTaskStatus(taskId, finalStatus, 100, resultData, degradeError);
            log.info("产品录入异步任务完成，taskId={}，status={}", taskId, finalStatus);
            log.info("识别分段耗时，taskId={}，queueWait={}ms，vision={}ms，embedding={}ms，persist={}ms，vectorPersist={}ms，total={}ms",
                taskId, queueWaitMs, processingTime, embeddingMs, persistMs, vectorPersistMs,
                System.currentTimeMillis() - taskStartMillis);
        } catch (Exception e) {
            log.error("AI 识别失败，taskId={}", taskId, e);
            log.info("识别分段耗时（失败），taskId={}，queueWait={}ms，elapsed={}ms",
                taskId, queueWaitMs, System.currentTimeMillis() - taskStartMillis);
            if (successSaved) {
                // 识别结果已提交：仅降级任务状态，不重复写 failed 识别记录、不覆盖 RSPU 状态
                taskProgress.safeUpdateTaskStatus(taskId, "partial_success", 100, null,
                    "AI 识别完成，但后续步骤失败: " + e.getMessage());
            } else {
                safeSaveFailure(taskId, rspuId, imageId, recognitionId, modelName, e.getMessage(), operator);
                taskProgress.safeUpdateTaskStatus(taskId, "failed", 100, null, e.getMessage());
            }
        }
    }

    /**
     * saveFailure 自身的持久化失败（如主键冲突、DB 故障）不能中断后续任务状态更新。
     */
    private void safeSaveFailure(String taskId, String rspuId, String imageId,
                                 String recognitionId, String modelName, String errorMessage, String operator) {
        try {
            persistenceService.saveFailure(taskId, rspuId, imageId, recognitionId, modelName, errorMessage, operator);
        } catch (Exception ex) {
            log.error("保存识别失败记录异常，taskId={}", taskId, ex);
        }
    }

    private static String inputSource(com.fasterxml.jackson.databind.JsonNode inputRoot) {
        com.fasterxml.jackson.databind.JsonNode source = inputRoot != null ? inputRoot.get("source") : null;
        return source != null ? source.asText() : null;
    }

    private ProductVisionContext productContext(RspuMaster product, String imageVariantId) {
        if (product == null) return ProductVisionContext.EMPTY;
        try {
            var main = ProductVisionContext.from(objectMapper, product.getDescription(), product.getKeySpecs());
            if (!StringUtils.hasText(imageVariantId) && !main.dimensions().isEmpty()) return main;
            String size = rspuVariantService.visionSize(product.getRspuId(), imageVariantId);
            if (StringUtils.hasText(size) || StringUtils.hasText(imageVariantId)) {
                return new ProductVisionContext(main.features(), size == null ? "" : size);
            }
            return main;
        } catch (RuntimeException e) {
            log.warn("成品规格读取失败，回退纯图片识别，rspuId={}", product.getRspuId(), e);
            return ProductVisionContext.EMPTY;
        }
    }

    private OcrResult extractPageOcr(com.fasterxml.jackson.databind.JsonNode inputRoot) {
        if (inputRoot == null) {
            return null;
        }
        try {
            com.fasterxml.jackson.databind.JsonNode pageOcrNode = inputRoot.get("pageOcr");
            if (pageOcrNode == null || pageOcrNode.isNull()) {
                return null;
            }
            return objectMapper.treeToValue(pageOcrNode, OcrResult.class);
        } catch (Exception e) {
            log.warn("解析任务 pageOcr 失败，忽略页面文字", e);
            return null;
        }
    }

    /**
     * 将页面级检测提取的产品旁说明文字合并进裁剪图 OCR 结果。
     *
     * <p>文档（PDF）导入时，品名/型号/尺寸/价格等文字排在产品图旁边，裁剪图 OCR 看不到；
     * 页面级文字逐字段补缺（裁剪图 OCR 已识别出的字段不覆盖），rawText 拼接在前面。
     * 例外：品名以页面级文字为准（覆盖）——裁剪图不含文字，图像 OCR 的品名是模型猜测。</p>
     *
     * @param labels  AI 识别标签（原地修改）
     * @param pageOcr 页面级 OCR 文字，可为 null
     */
    private static void mergePageOcr(AiLabels labels, OcrResult pageOcr) {
        if (labels == null || pageOcr == null) {
            return;
        }
        OcrResult ocr = labels.getOcr();
        if (ocr == null) {
            labels.setOcr(pageOcr);
            return;
        }
        // 品名以页面级文字为准（覆盖而非补缺）：裁剪图刻意不含说明文字，
        // 图像 OCR 的品名是模型看图猜测的描述性命名（如「三人位布艺沙发」甚至「未知」），
        // 页面级品名来自真实说明文字，必须优先（实测「云沙发」被猜成「三人位布艺沙发」）
        if (StringUtils.hasText(pageOcr.getProductName())) {
            ocr.setProductName(pageOcr.getProductName());
        }
        if (!StringUtils.hasText(ocr.getModelNumber())) {
            ocr.setModelNumber(pageOcr.getModelNumber());
        }
        if (!StringUtils.hasText(ocr.getBrand())) {
            ocr.setBrand(pageOcr.getBrand());
        }
        if (!StringUtils.hasText(ocr.getFactoryName())) {
            ocr.setFactoryName(pageOcr.getFactoryName());
        }
        if (!StringUtils.hasText(ocr.getDimensionText())) {
            ocr.setDimensionText(pageOcr.getDimensionText());
        }
        if (ocr.getDimensions() == null) {
            ocr.setDimensions(pageOcr.getDimensions());
        }
        if (!StringUtils.hasText(ocr.getMaterialDescription())) {
            ocr.setMaterialDescription(pageOcr.getMaterialDescription());
        }
        if (!StringUtils.hasText(ocr.getColorText())) {
            ocr.setColorText(pageOcr.getColorText());
        }
        if (!StringUtils.hasText(ocr.getPriceText())) {
            ocr.setPriceText(pageOcr.getPriceText());
        }
        if (ocr.getPrice() == null) {
            ocr.setPrice(pageOcr.getPrice());
        }
        if (!StringUtils.hasText(ocr.getCurrency())) {
            ocr.setCurrency(pageOcr.getCurrency());
        }
        if (ocr.getOtherInfo() == null || ocr.getOtherInfo().isEmpty()) {
            ocr.setOtherInfo(pageOcr.getOtherInfo());
        }
        if (StringUtils.hasText(pageOcr.getRawText())) {
            ocr.setRawText(StringUtils.hasText(ocr.getRawText())
                ? pageOcr.getRawText() + "\n" + ocr.getRawText()
                : pageOcr.getRawText());
        }
    }

    private static void postProcessLabels(AiLabels labels) {
        if (labels == null) {
            return;
        }
        OcrResult ocr = labels.getOcr();
        if (ocr == null) {
            return;
        }

        OcrPostProcessor.clean(ocr);

        // 材质优先级：文字明确说明的优先于视觉识别。
        // OCR/页面文字提取到材质描述且能解析出标签时，覆盖视觉直判结果；
        // 没有明确文字说明时才保留视觉识别结果
        if (StringUtils.hasText(ocr.getMaterialDescription())) {
            List<String> parsedMaterials = OcrPostProcessor.parseMaterials(ocr.getMaterialDescription());
            if (!parsedMaterials.isEmpty()) {
                labels.setMaterialTags(parsedMaterials);
            }
        }

        // 规范化尺寸：取解析结果的第一组有效尺寸写回 ocr.dimensions
        if (StringUtils.hasText(ocr.getDimensionText())) {
            List<Dimensions> parsed = OcrPostProcessor.parseDimensions(ocr.getDimensionText());
            if (!parsed.isEmpty()) {
                ocr.setDimensions(parsed.get(0));
            }
        }
    }

    private ImageEmbedding embedImageSafely(String rspuId, byte[] imageBytes) {
        try {
            return embeddingService.forEntry(new ByteArrayInputStream(imageBytes));
        } catch (Exception e) {
            log.error("生成图片 embedding 失败，rspuId={}", rspuId, e);
            return null;
        }
    }

    /**
     * 同款检测：用本次 embedding 在向量存储召回，找到其他 RSPU 且相似度超阈值时，
     * 落结构化同款配对（合并工具候选队列）——不硬拦截（同款不同工厂是合法场景）。
     *
     * <p>复核机制已于 2026-09-28 移除：不再翻转 review_status/写存疑备注，
     * 疑似同款统一经 {@code rspu_duplicate_suspect} 由合并工具人工处置。</p>
     *
     * @param rspuId    当前 RSPU ID
     * @param embedding 本次主图向量
     * @param operator  审计操作人（任务创建人；当前未使用，保留签名便于后续审计扩展）
     */
    private void flagDuplicateSuspect(String rspuId, float[] embedding, String operator) {
        List<VectorHit> hits = productVectorStore.search(embedding, 5, null, false);
        if (hits == null || hits.isEmpty()) {
            return;
        }
        for (VectorHit hit : hits) {
            String dupRspu = hit.rspuId();
            if (dupRspu == null || rspuId.equals(dupRspu)) {
                continue;
            }
            // cosine distance [0,2] 映射相似度 [0,1]；结果按距离升序，低于阈值即终止
            double similarity = Math.max(0.0, Math.min(1.0, 1.0 - hit.distance() / 2.0));
            if (similarity < duplicateSimilarThreshold) {
                return;
            }
            // 结构化落库（M2）：同款配对是合并工具的候选队列；
            // UNIQUE(rspu_id, matched_rspu_id) 兜底幂等，重复识别/重复导入不产生重复行
            insertSuspectQuietly(rspuId, dupRspu.toString(), similarity);
            log.info("疑似同款配对入库：rspuId={}，命中 {}，相似度 {}%", rspuId, dupRspu,
                Math.round(similarity * 100));
        }
    }

    /**
     * 落一条疑似同款结构化记录（M2）。唯一键冲突（同一配对已记录）静默忽略。
     *
     * @param rspuId        被标存疑的新品
     * @param matchedRspuId 召回命中的疑似同款
     * @param similarity    向量相似度（0~1）
     */
    private void insertSuspectQuietly(String rspuId, String matchedRspuId, double similarity) {
        try {
            RspuDuplicateSuspect suspect = new RspuDuplicateSuspect();
            suspect.setRspuId(rspuId);
            suspect.setMatchedRspuId(matchedRspuId);
            suspect.setSimilarity(BigDecimal.valueOf(similarity).setScale(4, RoundingMode.HALF_UP));
            suspect.setStatus("pending");
            suspect.setCreatedAt(LocalDateTime.now());
            duplicateSuspectMapper.insert(suspect);
        } catch (DuplicateKeyException e) {
            log.debug("疑似同款配对已存在，跳过落库：rspuId={}，matched={}", rspuId, matchedRspuId);
        } catch (Exception e) {
            // 结构化落库失败不影响主链路
            log.warn("疑似同款配对落库失败：rspuId={}，matched={}", rspuId, matchedRspuId, e);
        }
    }

    /**
     * 向量写入 pgvector（幂等，冲突覆盖）。写入时由存储层核验图片内容版本，
     * 编码期间图片被更新/删除则丢弃本次向量，由重建任务重新编码。
     *
     * @param imageId         图片 ID
     * @param currentRevision 编码前读取到的图片内容版本
     * @param embed           embedding 结果（向量 + 输入哈希）
     * @return 成功返回 null；失败返回降级文案（区分存储故障与图片已更新）
     */
    private String persistVector(String imageId, long currentRevision, ImageEmbedding embed) {
        try {
            productVectorStore.upsert(imageId, currentRevision, embed.inputHash(), embed.vector());
            log.info("向量已写入向量存储，imageId={}", imageId);
            return null;
        } catch (VectorStaleImageException e) {
            log.warn("图片内容已更新，向量已丢弃，将由重建任务重新编码，imageId={}", imageId, e);
            return "AI 识别完成，但图片内容已更新，向量已丢弃，将由重建任务重新编码";
        } catch (Exception e) {
            log.error("写入向量存储失败，imageId={}", imageId, e);
            return "AI 识别完成，但向量写入向量存储失败，以图搜图功能可能不可用";
        }
    }
}
