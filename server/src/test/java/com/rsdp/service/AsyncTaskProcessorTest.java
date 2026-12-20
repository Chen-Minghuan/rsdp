package com.rsdp.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.dto.AiLabels;
import com.rsdp.dto.OcrResult;
import com.rsdp.entity.AsyncTask;
import com.rsdp.entity.ImageAssets;
import com.rsdp.service.EmbeddingService.ImageEmbedding;
import com.rsdp.entity.RspuMaster;
import com.rsdp.mapper.AsyncTaskMapper;
import com.rsdp.mapper.ImageAssetsMapper;
import com.rsdp.mapper.RspuMapper;
import com.rsdp.service.storage.StorageService;
import com.rsdp.service.vector.ProductVectorStore;
import com.rsdp.service.vector.VectorHit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link AsyncTaskProcessor} 单元测试。
 */
@ExtendWith(MockitoExtension.class)
class AsyncTaskProcessorTest {

    @Mock
    private AsyncTaskMapper asyncTaskMapper;

    @Mock
    private VisionService visionService;

    @Mock
    private EmbeddingService embeddingService;

    @Mock
    private ProductVectorStore productVectorStore;

    @Mock
    private ImageAssetsMapper imageAssetsMapper;

    @Mock
    private VectorRebuildService vectorRebuildService;

    @Mock
    private StorageService storageService;

    @Mock
    private AiRecognitionPersistenceService persistenceService;

    @Mock
    private CategoryShadowService categoryShadowService;

    @Mock
    private AuditLogService auditLogService;

    @Mock
    private com.rsdp.mapper.RspuDuplicateSuspectMapper duplicateSuspectMapper;

    @Mock
    private StyleMatchingService styleMatchingService;

    @Mock
    private RspuMapper rspuMapper;

    @Mock
    private RspuVariantService rspuVariantService;

    @Mock
    private ProductSubjectCropService subjectCropService;

    private ObjectMapper objectMapper = new ObjectMapper();

    @InjectMocks
    private AsyncTaskProcessor asyncTaskProcessor;

    private String rspuId;
    private String taskId;
    private String imageId;
    private String objectKey;

    @BeforeEach
    void setUp() throws Exception {
        rspuId = "RSPU-TEST01";
        taskId = "TASK-TEST01";
        imageId = "IMG-TEST01";
        objectKey = "images/IMG-TEST01.jpg";

        java.lang.reflect.Field field = AsyncTaskProcessor.class.getDeclaredField("aiModel");
        field.setAccessible(true);
        field.set(asyncTaskProcessor, "qwen3-vl-plus");
        field = AsyncTaskProcessor.class.getDeclaredField("objectMapper");
        field.setAccessible(true);
        field.set(asyncTaskProcessor, objectMapper);

        RspuMaster rspu = new RspuMaster();
        rspu.setRspuId(rspuId);
        rspu.setCategoryCode("FS");
        lenient().when(rspuMapper.selectById(rspuId)).thenReturn(rspu);
        // 默认任务可被认领（pending → processing）；认领失败场景在单个用例中覆盖为 0
        lenient().when(asyncTaskMapper.claimPendingTask(anyString())).thenReturn(1);
        // 默认图片内容版本 1（个别用例覆盖为其他版本以验证向量写入携带的版本）
        ImageAssets defaultImageAsset = new ImageAssets();
        defaultImageAsset.setImageId(imageId);
        defaultImageAsset.setContentRevision(1L);
        lenient().when(imageAssetsMapper.selectById(imageId)).thenReturn(defaultImageAsset);
    }

    @Test
    void processProductEntry_shouldSkipWhenTaskAlreadyClaimed() {
        // Given：任务已被其他执行器认领或不处于 pending 状态
        when(asyncTaskMapper.claimPendingTask(taskId)).thenReturn(0);

        // When
        asyncTaskProcessor.processProductEntry(taskId, rspuId, imageId, objectKey);

        // Then：不再读取图片、不调用 AI、不更新任务状态
        verify(asyncTaskMapper, times(0)).updateById(any(AsyncTask.class));
        verify(persistenceService, times(0)).saveSuccess(anyString(), anyString(), anyString(),
            anyString(), anyString(), any(), org.mockito.ArgumentMatchers.anyInt(), any());
        verify(persistenceService, times(0)).saveFailure(anyString(), anyString(), anyString(),
            anyString(), anyString(), any(), any());
        verify(visionService, times(0)).recognizeImage(any(), any());
    }

    @Test
    void processProductEntry_shouldCallPersistenceServiceAndVectorStore() throws Exception {
        // Given
        when(asyncTaskMapper.selectById(anyString())).thenReturn(new AsyncTask());

        InputStream imageStream = new ByteArrayInputStream("fake-image".getBytes());
        when(storageService.get(objectKey)).thenReturn(imageStream);

        // 图片内容版本 3：向量写入必须携带编码时读取到的该版本（防旧写保护）
        ImageAssets imageAsset = new ImageAssets();
        imageAsset.setImageId(imageId);
        imageAsset.setContentRevision(3L);
        when(imageAssetsMapper.selectById(imageId)).thenReturn(imageAsset);

        AiLabels labels = new AiLabels();
        labels.setStyle("中古风");
        labels.setSceneTags(List.of("客厅", "书房"));
        labels.setMaterialTags(List.of("实木", "布艺"));
        labels.setColorPrimaryName("焦糖棕");
        labels.setConfidence("high");
        when(visionService.recognizeImage(any(), eq("FS"))).thenReturn(labels);

        float[] embedding = new float[]{0.1f, 0.2f, 0.3f};
        when(embeddingService.embedImageWithHash(any())).thenReturn(new ImageEmbedding(embedding, "hash-abc"));

        // When
        asyncTaskProcessor.processProductEntry(taskId, rspuId, imageId, objectKey);

        // Then
        ArgumentCaptor<AiLabels> labelsCaptor = ArgumentCaptor.forClass(AiLabels.class);
        verify(persistenceService).saveSuccess(eq(taskId), eq(rspuId), eq(imageId),
            anyString(), eq("qwen3-vl-plus"), labelsCaptor.capture(),
            org.mockito.ArgumentMatchers.anyInt(), any());
        assertThat(labelsCaptor.getValue().getStyle()).isEqualTo("中古风");
        verify(rspuVariantService).initializeDefaultVariant(eq(rspuId), any(AiLabels.class));

        // 向量写入向量存储：携带编码时读取到的内容版本与输入哈希
        verify(productVectorStore).upsert(eq(imageId), eq(3L), eq("hash-abc"), eq(embedding));

        ArgumentCaptor<AsyncTask> taskCaptor = ArgumentCaptor.forClass(AsyncTask.class);
        verify(asyncTaskMapper, times(2)).updateById(taskCaptor.capture());
        AsyncTask finalTask = taskCaptor.getValue();
        assertThat(finalTask.getStatus()).isEqualTo("done");
        assertThat(finalTask.getProgress()).isEqualTo(100);
        assertThat(finalTask.getErrorMessage()).isNull();
    }

    @Test
    void processProductEntry_shouldRecordStageTimingInResultData() throws Exception {
        // Given：任务 2 秒前创建（排队耗时 = 任务创建 → 认领执行）
        AsyncTask task = new AsyncTask();
        task.setTaskId(taskId);
        task.setCreatedAt(LocalDateTime.now().minusSeconds(2));
        when(asyncTaskMapper.selectById(anyString())).thenReturn(task);

        InputStream imageStream = new ByteArrayInputStream("fake-image".getBytes());
        when(storageService.get(objectKey)).thenReturn(imageStream);

        AiLabels labels = new AiLabels();
        labels.setStyle("中古风");
        when(visionService.recognizeImage(any(), eq("FS"))).thenReturn(labels);
        when(embeddingService.embedImageWithHash(any())).thenReturn(new ImageEmbedding(new float[]{0.1f}, "hash-abc"));
        labels.setSixDimCertainty(java.util.Map.of("D", "clear"));
        labels.setSixDimAlternatives(java.util.Map.of("D", List.of("木脚")));
        when(persistenceService.reviewSuggestions(any(), eq(labels)))
            .thenReturn(new SixDimSelectionService.Prediction(java.util.Map.of("D", List.of("FS-木脚")),
                java.util.Map.of("D", "inferred"), "请核对屏片"));

        // When
        asyncTaskProcessor.processProductEntry(taskId, rspuId, imageId, objectKey);

        // Then：result_data 携带分段耗时（排队/视觉/向量生成/入库/向量写入/总计），供批量导入性能分析
        ArgumentCaptor<AsyncTask> taskCaptor = ArgumentCaptor.forClass(AsyncTask.class);
        verify(asyncTaskMapper, times(2)).updateById(taskCaptor.capture());
        AsyncTask finalTask = taskCaptor.getValue();
        assertThat(finalTask.getStatus()).isEqualTo("done");
        var result = objectMapper.readTree(finalTask.getResultData());
        assertThat(result.at("/sixDimSuggestions/D/0").asText()).isEqualTo("FS-木脚");
        assertThat(result.at("/sixDimCertainty/D").asText()).isEqualTo("inferred");
        assertThat(result.path("sixDimWarning").asText()).isEqualTo("请核对屏片");
        assertThat(result.has("sixDimAlternatives")).isFalse();
        assertThat(result.path("sixDimTags").isEmpty()).isTrue();
        com.fasterxml.jackson.databind.JsonNode timing = result.get("stageTiming");
        assertThat(timing).isNotNull();
        assertThat(timing.get("queueWaitMs").asLong()).isGreaterThanOrEqualTo(2000L);
        assertThat(timing.get("visionMs").asLong()).isGreaterThanOrEqualTo(0L);
        assertThat(timing.get("embeddingMs").asLong()).isGreaterThanOrEqualTo(0L);
        assertThat(timing.get("persistMs").asLong()).isGreaterThanOrEqualTo(0L);
        assertThat(timing.get("vectorPersistMs").asLong()).isGreaterThanOrEqualTo(0L);
        assertThat(timing.get("totalMs").asLong()).isGreaterThanOrEqualTo(timing.get("visionMs").asLong());
    }

    @Test
    void reRecognitionPreservesOriginalKeyAndRevision() throws Exception {
        var task = new AsyncTask();
        task.setInputData("{\"source\":\"re_recognize\"}");
        when(asyncTaskMapper.selectById(taskId)).thenReturn(task);
        when(storageService.get(objectKey)).thenReturn(new ByteArrayInputStream("raw".getBytes()));
        when(visionService.recognizeImage(any(), eq("FS"))).thenReturn(new AiLabels());
        when(embeddingService.embedImageWithHash(any())).thenReturn(new ImageEmbedding(new float[]{0.1f}, "hash"));
        asyncTaskProcessor.processProductEntry(taskId, rspuId, imageId, objectKey);
        verify(subjectCropService, times(0)).cropAndReplacePrimary(any(), any(), any(), any(), any());
        verify(productVectorStore).upsert(eq(imageId), eq(1L), eq("hash"), any());
    }

    @Test
    void firstCropPersistsVectorAtCroppedRevision() throws Exception {
        when(asyncTaskMapper.selectById(taskId)).thenReturn(new AsyncTask());
        when(storageService.get(objectKey)).thenReturn(new ByteArrayInputStream("raw".getBytes()));
        when(subjectCropService.cropAndReplacePrimary(any(), any(), any(), any(), any()))
            .thenReturn(java.util.Optional.of("crop".getBytes()));
        when(visionService.recognizeImage(any(), any(byte[].class), eq("FS"))).thenReturn(new AiLabels());
        when(embeddingService.embedImageWithHash(any())).thenReturn(new ImageEmbedding(new float[]{0.1f}, "hash"));
        asyncTaskProcessor.processProductEntry(taskId, rspuId, imageId, objectKey);
        verify(productVectorStore).upsert(eq(imageId), eq(2L), eq("hash"), any());
    }

    @Test
    void confirmedSubjectIsNotRecroppedOnReRecognition() throws Exception {
        var task = new AsyncTask();
        task.setInputData("{\"source\":\"re_recognize\"}");
        when(asyncTaskMapper.selectById(taskId)).thenReturn(task);
        String key = ProductSubjectCropService.confirmedSubjectKey(imageId);
        when(storageService.get(key)).thenReturn(new ByteArrayInputStream("crop".getBytes()));
        when(visionService.recognizeImage(any(), eq("FS"))).thenReturn(new AiLabels());
        when(embeddingService.embedImageWithHash(any())).thenReturn(new ImageEmbedding(new float[]{0.1f}, "hash"));
        asyncTaskProcessor.processProductEntry(taskId, rspuId, imageId, key);
        verify(subjectCropService, times(0)).cropAndReplacePrimary(any(), any(), any(), any(), any());
        verify(visionService).recognizeImage(any(), eq("FS"));
        verify(embeddingService).embedImageWithHash(any());
    }

    @Test
    void processProductEntry_shouldSkipSubjectCropForExcelImportTask() throws Exception {
        // Given：Excel 导入任务（inputData.source=excel_import，图片为直接提取的成品图）
        AsyncTask task = new AsyncTask();
        task.setTaskId(taskId);
        task.setInputData("{\"rspuId\":\"" + rspuId + "\",\"imageId\":\"" + imageId
            + "\",\"objectKey\":\"" + objectKey + "\",\"source\":\"excel_import\"}");
        when(asyncTaskMapper.selectById(taskId)).thenReturn(task);

        InputStream imageStream = new ByteArrayInputStream("fake-image".getBytes());
        when(storageService.get(objectKey)).thenReturn(imageStream);

        AiLabels labels = new AiLabels();
        labels.setStyle("中古风");
        when(visionService.recognizeImage(any(), eq("FS"))).thenReturn(labels);
        when(embeddingService.embedImageWithHash(any())).thenReturn(new ImageEmbedding(new float[]{0.1f, 0.2f}, "hash-abc"));

        // When
        asyncTaskProcessor.processProductEntry(taskId, rspuId, imageId, objectKey);

        // Then：不做 AI 主体裁剪，直接使用原图走单图识别
        verify(subjectCropService, times(0)).cropAndReplacePrimary(any(), any(), any(), any(), any());
        verify(visionService).recognizeImage(any(), eq("FS"));
        verify(visionService, times(0)).recognizeImage(any(), any(byte[].class), any());
    }

    @Test
    void processProductEntry_shouldMarkPartialSuccessWhenVectorStoreFails() throws Exception {
        // Given
        when(asyncTaskMapper.selectById(anyString())).thenReturn(new AsyncTask());

        InputStream imageStream = new ByteArrayInputStream("fake-image".getBytes());
        when(storageService.get(objectKey)).thenReturn(imageStream);

        AiLabels labels = new AiLabels();
        labels.setStyle("中古风");
        when(visionService.recognizeImage(any(), eq("FS"))).thenReturn(labels);

        float[] embedding = new float[]{0.1f, 0.2f, 0.3f};
        when(embeddingService.embedImageWithHash(any())).thenReturn(new ImageEmbedding(embedding, "hash-abc"));

        doThrow(new RuntimeException("向量存储写入失败")).when(productVectorStore)
            .upsert(anyString(), anyLong(), anyString(), any());

        // When
        asyncTaskProcessor.processProductEntry(taskId, rspuId, imageId, objectKey);

        // Then
        verify(rspuVariantService).initializeDefaultVariant(eq(rspuId), any(AiLabels.class));

        // Then
        ArgumentCaptor<AsyncTask> taskCaptor = ArgumentCaptor.forClass(AsyncTask.class);
        verify(asyncTaskMapper, times(2)).updateById(taskCaptor.capture());
        AsyncTask finalTask = taskCaptor.getValue();
        assertThat(finalTask.getStatus()).isEqualTo("partial_success");
        assertThat(finalTask.getProgress()).isEqualTo(100);
        assertThat(finalTask.getErrorMessage()).contains("向量写入向量存储失败");
        assertThat(finalTask.getCompletedAt()).isNotNull();
    }

    @Test
    void processProductEntry_shouldMarkPartialSuccessWhenEmbeddingFails() throws Exception {
        // Given
        when(asyncTaskMapper.selectById(anyString())).thenReturn(new AsyncTask());

        InputStream imageStream = new ByteArrayInputStream("fake-image".getBytes());
        when(storageService.get(objectKey)).thenReturn(imageStream);

        AiLabels labels = new AiLabels();
        labels.setStyle("中古风");
        when(visionService.recognizeImage(any(), eq("FS"))).thenReturn(labels);

        when(embeddingService.embedImageWithHash(any())).thenThrow(new RuntimeException("Embedding 服务异常"));

        // When
        asyncTaskProcessor.processProductEntry(taskId, rspuId, imageId, objectKey);

        // Then
        verify(rspuVariantService).initializeDefaultVariant(eq(rspuId), any(AiLabels.class));
        verify(productVectorStore, times(0)).upsert(anyString(), anyLong(), anyString(), any());
        ArgumentCaptor<AsyncTask> taskCaptor = ArgumentCaptor.forClass(AsyncTask.class);
        verify(asyncTaskMapper, times(2)).updateById(taskCaptor.capture());
        AsyncTask finalTask = taskCaptor.getValue();
        assertThat(finalTask.getStatus()).isEqualTo("partial_success");
        assertThat(finalTask.getProgress()).isEqualTo(100);
        assertThat(finalTask.getErrorMessage()).contains("生成图片向量失败");
        assertThat(finalTask.getCompletedAt()).isNotNull();
    }

    @Test
    void processProductEntry_shouldPreferOcrMaterialOverVision() throws Exception {
        // Given：视觉直判给出材质，但图中文字有明确材质说明 → 文字优先，覆盖视觉结果
        when(asyncTaskMapper.selectById(anyString())).thenReturn(new AsyncTask());

        InputStream imageStream = new ByteArrayInputStream("fake-image".getBytes());
        when(storageService.get(objectKey)).thenReturn(imageStream);

        AiLabels labels = new AiLabels();
        labels.setStyle("中古风");
        labels.setMaterialTags(List.of("布艺"));
        OcrResult ocr = new OcrResult();
        ocr.setMaterialDescription("头层牛皮+金属框架");
        labels.setOcr(ocr);
        when(visionService.recognizeImage(any(), eq("FS"))).thenReturn(labels);

        when(embeddingService.embedImageWithHash(any())).thenReturn(new ImageEmbedding(new float[]{0.1f}, "hash-abc"));

        // When
        asyncTaskProcessor.processProductEntry(taskId, rspuId, imageId, objectKey);

        // Then
        ArgumentCaptor<AiLabels> labelsCaptor = ArgumentCaptor.forClass(AiLabels.class);
        verify(persistenceService).saveSuccess(eq(taskId), eq(rspuId), eq(imageId),
            anyString(), eq("qwen3-vl-plus"), labelsCaptor.capture(),
            org.mockito.ArgumentMatchers.anyInt(), any());
        assertThat(labelsCaptor.getValue().getMaterialTags())
            .containsExactly("头层牛皮", "金属框架");
    }

    @Test
    void processProductEntry_shouldKeepVisionMaterialWhenNoOcrText() throws Exception {
        // Given：图中无材质文字说明 → 保留视觉直判结果
        when(asyncTaskMapper.selectById(anyString())).thenReturn(new AsyncTask());

        InputStream imageStream = new ByteArrayInputStream("fake-image".getBytes());
        when(storageService.get(objectKey)).thenReturn(imageStream);

        AiLabels labels = new AiLabels();
        labels.setStyle("中古风");
        labels.setMaterialTags(List.of("布艺"));
        labels.setOcr(new OcrResult());
        when(visionService.recognizeImage(any(), eq("FS"))).thenReturn(labels);

        when(embeddingService.embedImageWithHash(any())).thenReturn(new ImageEmbedding(new float[]{0.1f}, "hash-abc"));

        // When
        asyncTaskProcessor.processProductEntry(taskId, rspuId, imageId, objectKey);

        // Then
        ArgumentCaptor<AiLabels> labelsCaptor = ArgumentCaptor.forClass(AiLabels.class);
        verify(persistenceService).saveSuccess(eq(taskId), eq(rspuId), eq(imageId),
            anyString(), eq("qwen3-vl-plus"), labelsCaptor.capture(),
            org.mockito.ArgumentMatchers.anyInt(), any());
        assertThat(labelsCaptor.getValue().getMaterialTags()).containsExactly("布艺");
    }

    @Test
    void processProductEntry_shouldCallFailureWhenVisionFails() throws Exception {
        // Given
        when(asyncTaskMapper.selectById(anyString())).thenReturn(new AsyncTask());

        InputStream imageStream = new ByteArrayInputStream("fake-image".getBytes());
        when(storageService.get(objectKey)).thenReturn(imageStream);
        when(visionService.recognizeImage(any(), eq("FS"))).thenThrow(new RuntimeException("AI 服务异常"));

        // When
        asyncTaskProcessor.processProductEntry(taskId, rspuId, imageId, objectKey);

        // Then
        verify(persistenceService).saveFailure(eq(taskId), eq(rspuId), eq(imageId),
            anyString(), eq("qwen3-vl-plus"), eq("AI 服务异常"), any());
        verify(productVectorStore, times(0)).upsert(anyString(), anyLong(), anyString(), any());
    }

    @Test
    void processProductEntry_shouldCallFailureWhenStorageFails() throws Exception {
        // Given
        when(storageService.get(objectKey)).thenThrow(new RuntimeException("存储读取失败"));

        // When
        asyncTaskProcessor.processProductEntry(taskId, rspuId, imageId, objectKey);

        // Then
        verify(persistenceService).saveFailure(eq(taskId), eq(rspuId), eq(imageId),
            anyString(), eq("qwen3-vl-plus"), eq("存储读取失败"), any());
        verify(visionService, times(0)).recognizeImage(any(), any());
    }

    @Test
    void processProductEntry_shouldFlagDuplicateSuspectWhenSimilarVectorFound() throws Exception {
        // Given：库内存在向量相似度超阈值的其他产品
        when(asyncTaskMapper.selectById(anyString())).thenReturn(new AsyncTask());
        when(storageService.get(objectKey)).thenReturn(new ByteArrayInputStream("fake-image".getBytes()));

        AiLabels labels = new AiLabels();
        labels.setStyle("侘寂");
        when(visionService.recognizeImage(any(), eq("FS"))).thenReturn(labels);
        when(embeddingService.embedImageWithHash(any())).thenReturn(new ImageEmbedding(new float[]{0.1f, 0.2f}, "hash-abc"));

        java.lang.reflect.Field thresholdField = AsyncTaskProcessor.class.getDeclaredField("duplicateSimilarThreshold");
        thresholdField.setAccessible(true);
        thresholdField.set(asyncTaskProcessor, 0.95);

        // 距离 0.06 → 相似度 0.97 ≥ 0.95
        when(productVectorStore.search(any(), org.mockito.ArgumentMatchers.anyInt(), any(), eq(false)))
            .thenReturn(List.of(new VectorHit("IMG-OTHER", "RSPU-DUP01", 0.06)));

        // When
        asyncTaskProcessor.processProductEntry(taskId, rspuId, imageId, objectKey);

        // Then：落结构化同款配对（合并工具候选队列），不再翻转复核状态（机制已移除）
        ArgumentCaptor<com.rsdp.entity.RspuDuplicateSuspect> captor =
            ArgumentCaptor.forClass(com.rsdp.entity.RspuDuplicateSuspect.class);
        verify(duplicateSuspectMapper).insert(captor.capture());
        assertThat(captor.getValue().getRspuId()).isEqualTo(rspuId);
        assertThat(captor.getValue().getMatchedRspuId()).isEqualTo("RSPU-DUP01");
        assertThat(captor.getValue().getStatus()).isEqualTo("pending");
        assertThat(captor.getValue().getSimilarity().doubleValue()).isCloseTo(0.97,
            org.assertj.core.data.Offset.offset(0.001));
    }

    @Test
    void processProductEntry_shouldNotFlagDuplicateWhenBelowThreshold() throws Exception {
        // Given：库内最相似产品相似度低于阈值（距离 0.5 → 相似度 0.75 < 0.95）
        when(asyncTaskMapper.selectById(anyString())).thenReturn(new AsyncTask());
        when(storageService.get(objectKey)).thenReturn(new ByteArrayInputStream("fake-image".getBytes()));

        AiLabels labels = new AiLabels();
        labels.setStyle("侘寂");
        when(visionService.recognizeImage(any(), eq("FS"))).thenReturn(labels);
        when(embeddingService.embedImageWithHash(any())).thenReturn(new ImageEmbedding(new float[]{0.1f}, "hash-abc"));

        java.lang.reflect.Field thresholdField = AsyncTaskProcessor.class.getDeclaredField("duplicateSimilarThreshold");
        thresholdField.setAccessible(true);
        thresholdField.set(asyncTaskProcessor, 0.95);

        when(productVectorStore.search(any(), org.mockito.ArgumentMatchers.anyInt(), any(), eq(false)))
            .thenReturn(List.of(new VectorHit("IMG-OTHER", "RSPU-OTHER", 0.5)));

        // When
        asyncTaskProcessor.processProductEntry(taskId, rspuId, imageId, objectKey);

        // Then：不落同款配对
        verify(duplicateSuspectMapper, org.mockito.Mockito.never()).insert(any(com.rsdp.entity.RspuDuplicateSuspect.class));
    }

    @Test
    void processProductEntry_shouldMergePageOcrIntoLabels() throws Exception {
        // Given：任务 input_data 含页面级 OCR 文字（文档导入场景）
        AsyncTask task = new AsyncTask();
        task.setInputData("{\"rspuId\":\"RSPU-TEST01\",\"pageOcr\":{"
            + "\"productName\":\"页面品名\","
            + "\"modelNumber\":\"LK-2450\","
            + "\"dimensionText\":\"2450*900*850mm\","
            + "\"rawText\":\"页面原始文字\"}}");
        when(asyncTaskMapper.selectById(anyString())).thenReturn(task);

        InputStream imageStream = new ByteArrayInputStream("fake-image".getBytes());
        when(storageService.get(objectKey)).thenReturn(imageStream);

        // 页面级品名来自真实说明文字，优先于图像 OCR 的猜测性品名（覆盖）；
        // 型号/尺寸图像 OCR 缺失，由页面文字补缺
        AiLabels labels = new AiLabels();
        labels.setStyle("中古风");
        OcrResult cropOcr = new OcrResult();
        cropOcr.setProductName("裁剪图品名");
        cropOcr.setRawText("裁剪图文字");
        labels.setOcr(cropOcr);
        when(visionService.recognizeImage(any(), eq("FS"))).thenReturn(labels);

        when(embeddingService.embedImageWithHash(any())).thenReturn(new ImageEmbedding(new float[]{0.1f}, "hash-abc"));

        // When
        asyncTaskProcessor.processProductEntry(taskId, rspuId, imageId, objectKey);

        // Then：合并后的 OCR 结果随 labels 持久化
        ArgumentCaptor<AiLabels> labelsCaptor = ArgumentCaptor.forClass(AiLabels.class);
        verify(persistenceService).saveSuccess(eq(taskId), eq(rspuId), eq(imageId),
            anyString(), eq("qwen3-vl-plus"), labelsCaptor.capture(),
            org.mockito.ArgumentMatchers.anyInt(), any());
        OcrResult merged = labelsCaptor.getValue().getOcr();
        assertThat(merged.getProductName()).isEqualTo("页面品名");
        assertThat(merged.getModelNumber()).isEqualTo("LK-2450");
        assertThat(merged.getDimensionText()).isEqualTo("2450*900*850mm");
        assertThat(merged.getRawText()).isEqualTo("页面原始文字\n裁剪图文字");
    }

    @Test
    void processProductEntry_shouldUsePageOcrWhenCropOcrMissing() throws Exception {
        // Given：裁剪图 OCR 整体缺失时，直接采用页面级 OCR
        AsyncTask task = new AsyncTask();
        task.setInputData("{\"pageOcr\":{\"productName\":\"页面品名\",\"rawText\":\"页面原始文字\"}}");
        when(asyncTaskMapper.selectById(anyString())).thenReturn(task);

        InputStream imageStream = new ByteArrayInputStream("fake-image".getBytes());
        when(storageService.get(objectKey)).thenReturn(imageStream);

        AiLabels labels = new AiLabels();
        labels.setStyle("中古风");
        when(visionService.recognizeImage(any(), eq("FS"))).thenReturn(labels);

        when(embeddingService.embedImageWithHash(any())).thenReturn(new ImageEmbedding(new float[]{0.1f}, "hash-abc"));

        // When
        asyncTaskProcessor.processProductEntry(taskId, rspuId, imageId, objectKey);

        // Then
        ArgumentCaptor<AiLabels> labelsCaptor = ArgumentCaptor.forClass(AiLabels.class);
        verify(persistenceService).saveSuccess(eq(taskId), eq(rspuId), eq(imageId),
            anyString(), eq("qwen3-vl-plus"), labelsCaptor.capture(),
            org.mockito.ArgumentMatchers.anyInt(), any());
        OcrResult merged = labelsCaptor.getValue().getOcr();
        assertThat(merged.getProductName()).isEqualTo("页面品名");
        assertThat(merged.getRawText()).isEqualTo("页面原始文字");
    }

    @Test
    void processProductEntry_shouldPassTaskCreatorAsAuditOperator() throws Exception {
        // Given：P0-1 异步线程无 SecurityContext，审计操作人显式取任务 createdBy
        AsyncTask task = new AsyncTask();
        task.setTaskId(taskId);
        task.setCreatedBy("editor01");
        when(asyncTaskMapper.selectById(anyString())).thenReturn(task);

        when(storageService.get(objectKey)).thenReturn(new ByteArrayInputStream("fake-image".getBytes()));

        AiLabels labels = new AiLabels();
        labels.setStyle("中古风");
        when(visionService.recognizeImage(any(), eq("FS"))).thenReturn(labels);
        when(embeddingService.embedImageWithHash(any())).thenReturn(new ImageEmbedding(new float[]{0.1f}, "hash-abc"));

        // When
        asyncTaskProcessor.processProductEntry(taskId, rspuId, imageId, objectKey);

        // Then：saveSuccess 第 8 个参数（operator）= 任务创建人，而非 anonymous
        verify(persistenceService).saveSuccess(eq(taskId), eq(rspuId), eq(imageId),
            anyString(), eq("qwen3-vl-plus"), any(AiLabels.class),
            org.mockito.ArgumentMatchers.anyInt(), eq("editor01"));
    }

    @Test
    void processProductEntry_shouldFallbackOperatorToSystemWhenNoCreator() throws Exception {
        // Given：任务无 createdBy 时审计操作人按 system
        when(asyncTaskMapper.selectById(anyString())).thenReturn(new AsyncTask());
        when(storageService.get(objectKey)).thenReturn(new ByteArrayInputStream("fake-image".getBytes()));

        AiLabels labels = new AiLabels();
        labels.setStyle("中古风");
        when(visionService.recognizeImage(any(), eq("FS"))).thenReturn(labels);
        when(embeddingService.embedImageWithHash(any())).thenReturn(new ImageEmbedding(new float[]{0.1f}, "hash-abc"));

        // When
        asyncTaskProcessor.processProductEntry(taskId, rspuId, imageId, objectKey);

        // Then
        verify(persistenceService).saveSuccess(eq(taskId), eq(rspuId), eq(imageId),
            anyString(), eq("qwen3-vl-plus"), any(AiLabels.class),
            org.mockito.ArgumentMatchers.anyInt(), eq("system"));
    }

    @Test
    void productContextUsesImageVariantBeforeMasterAndKeepsConfirmedType() throws Exception {
        var product = new RspuMaster();
        product.setRspuId(rspuId);
        product.setCategoryCode("OF");
        product.setProductTypeCode("TASK_CHAIR");
        product.setDescription("办公椅，固定扶手");
        product.setKeySpecs("{\"dimensions\":\"900*900*900\"}");
        when(rspuMapper.selectById(rspuId)).thenReturn(product);
        var image = new ImageAssets();
        image.setRspuId(rspuId);
        image.setVariantId("V2");
        when(imageAssetsMapper.selectById(imageId)).thenReturn(image);
        when(rspuVariantService.visionSize(rspuId, "V2")).thenReturn("600×500×800mm");
        when(storageService.get(objectKey)).thenReturn(new ByteArrayInputStream(new byte[]{1}));
        var context = new ProductVisionContext("办公固定扶手", "600×500×800mm");
        when(visionService.recognizeTypedImage(any(), eq(null), eq("OF"), eq("TASK_CHAIR"), eq(context)))
            .thenReturn(new AiLabels());
        when(embeddingService.embedImageWithHash(any())).thenReturn(new ImageEmbedding(new float[]{0.1f}, "hash"));
        asyncTaskProcessor.processProductEntry(taskId, rspuId, imageId, objectKey);
        verify(visionService).recognizeTypedImage(any(), eq(null), eq("OF"), eq("TASK_CHAIR"), eq(context));
        verify(persistenceService).saveSuccess(eq(taskId), eq(rspuId), eq(imageId), anyString(), anyString(),
            any(), org.mockito.ArgumentMatchers.anyInt(), any());
    }

    @Test
    void processProductEntry_shouldAuditCategoryCorrectionWithTaskCreator() throws Exception {
        // Given：P0-2 品类自动判定纠正此前绕过审计；任务创建人 editor01
        AsyncTask task = new AsyncTask();
        task.setTaskId(taskId);
        task.setCreatedBy("editor01");
        task.setInputData("{\"categoryAutoDetect\":true}");
        when(asyncTaskMapper.selectById(anyString())).thenReturn(task);

        when(storageService.get(objectKey)).thenReturn(new ByteArrayInputStream("fake-image".getBytes()));
        when(visionService.classifyCategory(any())).thenReturn("TB");

        AiLabels labels = new AiLabels();
        labels.setStyle("中古风");
        when(visionService.recognizeImage(any(), eq("TB"))).thenReturn(labels);
        when(embeddingService.embedImageWithHash(any())).thenReturn(new ImageEmbedding(new float[]{0.1f}, "hash-abc"));

        // When
        asyncTaskProcessor.processProductEntry(taskId, rspuId, imageId, objectKey);

        // Then：品类纠正有 logUpdate 审计，操作人=任务创建人，旧值 FS → 新值 TB
        ArgumentCaptor<Object> oldCaptor = ArgumentCaptor.forClass(Object.class);
        ArgumentCaptor<Object> newCaptor = ArgumentCaptor.forClass(Object.class);
        verify(auditLogService).logUpdate(eq("rspu_master"), eq(rspuId),
            oldCaptor.capture(), newCaptor.capture(), eq("editor01"));
        assertThat(((RspuMaster) oldCaptor.getValue()).getCategoryCode()).isEqualTo("FS");
        assertThat(((RspuMaster) newCaptor.getValue()).getCategoryCode()).isEqualTo("TB");
    }

    // ==================== 文档导入批次任务（阶段 3.1） ====================

    @Test
    void processDocumentImport_shouldCompleteTaskWithBatchFinalStatus() throws Exception {
        // Given：批次执行成功收尾（done）
        PdfImportService pdfImportService = installPdfImportServiceProvider();

        com.rsdp.entity.DocumentImportBatch batch = new com.rsdp.entity.DocumentImportBatch();
        batch.setBatchId("BATCH-1");
        batch.setStatus("done");
        when(pdfImportService.executeImport("BATCH-1")).thenReturn(batch);

        AsyncTask task = new AsyncTask();
        task.setTaskId(taskId);
        task.setStatus("processing");
        when(asyncTaskMapper.selectById(taskId)).thenReturn(task);

        // When
        asyncTaskProcessor.processDocumentImport(taskId, "BATCH-1");

        // Then：任务状态对齐批次终态 done，进度 100
        ArgumentCaptor<AsyncTask> taskCaptor = ArgumentCaptor.forClass(AsyncTask.class);
        verify(asyncTaskMapper).updateById(taskCaptor.capture());
        assertThat(taskCaptor.getValue().getStatus()).isEqualTo("done");
        assertThat(taskCaptor.getValue().getProgress()).isEqualTo(100);
        assertThat(taskCaptor.getValue().getCompletedAt()).isNotNull();
    }

    @Test
    void processDocumentImport_shouldMarkTaskFailedWhenBatchFailed() throws Exception {
        // Given：批次全部失败（failed + errorMessage）
        PdfImportService pdfImportService = installPdfImportServiceProvider();

        com.rsdp.entity.DocumentImportBatch batch = new com.rsdp.entity.DocumentImportBatch();
        batch.setBatchId("BATCH-2");
        batch.setStatus("failed");
        batch.setErrorMessage("未成功建档任何产品");
        when(pdfImportService.executeImport("BATCH-2")).thenReturn(batch);

        AsyncTask task = new AsyncTask();
        task.setTaskId(taskId);
        task.setStatus("processing");
        when(asyncTaskMapper.selectById(taskId)).thenReturn(task);

        // When
        asyncTaskProcessor.processDocumentImport(taskId, "BATCH-2");

        // Then：任务 failed，错误文案透传批次 errorMessage
        ArgumentCaptor<AsyncTask> taskCaptor = ArgumentCaptor.forClass(AsyncTask.class);
        verify(asyncTaskMapper).updateById(taskCaptor.capture());
        assertThat(taskCaptor.getValue().getStatus()).isEqualTo("failed");
        assertThat(taskCaptor.getValue().getErrorMessage()).isEqualTo("未成功建档任何产品");
    }

    @Test
    void processDocumentImport_shouldMarkTaskFailedWhenServiceThrows() throws Exception {
        // Given：批次服务抛异常（致命错误）
        PdfImportService pdfImportService = installPdfImportServiceProvider();
        when(pdfImportService.executeImport("BATCH-3")).thenThrow(new RuntimeException("db down"));

        AsyncTask task = new AsyncTask();
        task.setTaskId(taskId);
        task.setStatus("processing");
        when(asyncTaskMapper.selectById(taskId)).thenReturn(task);

        // When
        asyncTaskProcessor.processDocumentImport(taskId, "BATCH-3");

        // Then：任务 failed，异常文案落 errorMessage
        ArgumentCaptor<AsyncTask> taskCaptor = ArgumentCaptor.forClass(AsyncTask.class);
        verify(asyncTaskMapper).updateById(taskCaptor.capture());
        assertThat(taskCaptor.getValue().getStatus()).isEqualTo("failed");
        assertThat(taskCaptor.getValue().getErrorMessage()).contains("db down");
    }

    @Test
    void processDocumentImport_shouldSkipWhenTaskAlreadyClaimed() {
        // Given：任务已被其他执行器认领
        when(asyncTaskMapper.claimPendingTask(taskId)).thenReturn(0);

        // When
        asyncTaskProcessor.processDocumentImport(taskId, "BATCH-4");

        // Then：不再更新任务状态
        verify(asyncTaskMapper, times(0)).updateById(any(AsyncTask.class));
    }

    /**
     * 安装 PdfImportService 的 ObjectProvider 桩（反射注入，避免 @InjectMocks 对多个
     * ObjectProvider 字段的类型擦除歧义）。
     *
     * @return PdfImportService mock
     */
    @SuppressWarnings("unchecked")
    private PdfImportService installPdfImportServiceProvider() throws Exception {
        PdfImportService pdfImportService = org.mockito.Mockito.mock(PdfImportService.class);
        org.springframework.beans.factory.ObjectProvider<PdfImportService> provider =
            org.mockito.Mockito.mock(org.springframework.beans.factory.ObjectProvider.class);
        when(provider.getObject()).thenReturn(pdfImportService);
        java.lang.reflect.Field providerField =
            AsyncTaskProcessor.class.getDeclaredField("pdfImportServiceProvider");
        providerField.setAccessible(true);
        providerField.set(asyncTaskProcessor, provider);
        return pdfImportService;
    }

    // ==================== Excel 导入批次任务（阶段 3.2） ====================

    @Test
    void processExcelImport_shouldCompleteTaskWhenImportSucceeds() throws Exception {
        // Given：批次执行成功（executeImport 正常返回，批次终态由服务侧落库）
        ExcelAiImportService excelAiImportService = installExcelImportServiceProvider();

        AsyncTask task = new AsyncTask();
        task.setTaskId(taskId);
        task.setStatus("processing");
        when(asyncTaskMapper.selectById(taskId)).thenReturn(task);

        // When
        asyncTaskProcessor.processExcelImport(taskId, "BATCH-E1");

        // Then：分发到 executeImport，任务 done、进度 100
        verify(excelAiImportService).executeImport(taskId, "BATCH-E1");
        ArgumentCaptor<AsyncTask> taskCaptor = ArgumentCaptor.forClass(AsyncTask.class);
        verify(asyncTaskMapper).updateById(taskCaptor.capture());
        assertThat(taskCaptor.getValue().getStatus()).isEqualTo("done");
        assertThat(taskCaptor.getValue().getProgress()).isEqualTo(100);
        assertThat(taskCaptor.getValue().getCompletedAt()).isNotNull();
    }

    @Test
    void processExcelImport_shouldMarkTaskFailedWhenServiceThrows() throws Exception {
        // Given：批次服务抛异常（致命错误，批次侧已置 failed）
        ExcelAiImportService excelAiImportService = installExcelImportServiceProvider();
        when(excelAiImportService.executeImport(taskId, "BATCH-E2"))
            .thenThrow(new RuntimeException("db down"));

        AsyncTask task = new AsyncTask();
        task.setTaskId(taskId);
        task.setStatus("processing");
        when(asyncTaskMapper.selectById(taskId)).thenReturn(task);

        // When
        asyncTaskProcessor.processExcelImport(taskId, "BATCH-E2");

        // Then：任务 failed，异常文案落 errorMessage
        ArgumentCaptor<AsyncTask> taskCaptor = ArgumentCaptor.forClass(AsyncTask.class);
        verify(asyncTaskMapper).updateById(taskCaptor.capture());
        assertThat(taskCaptor.getValue().getStatus()).isEqualTo("failed");
        assertThat(taskCaptor.getValue().getErrorMessage()).contains("db down");
    }

    @Test
    void processExcelImport_shouldSkipWhenTaskAlreadyClaimed() throws Exception {
        // Given：任务已被其他执行器认领
        ExcelAiImportService excelAiImportService = installExcelImportServiceProvider();
        when(asyncTaskMapper.claimPendingTask(taskId)).thenReturn(0);

        // When
        asyncTaskProcessor.processExcelImport(taskId, "BATCH-E3");

        // Then：不分发、不更新任务状态
        verify(excelAiImportService, times(0)).executeImport(any(), any());
        verify(asyncTaskMapper, times(0)).updateById(any(AsyncTask.class));
    }

    /**
     * 安装 ExcelAiImportService 的 ObjectProvider 桩（反射注入，同 PdfImportService 桩模式）。
     *
     * @return ExcelAiImportService mock
     */
    @SuppressWarnings("unchecked")
    private ExcelAiImportService installExcelImportServiceProvider() throws Exception {
        ExcelAiImportService excelAiImportService = org.mockito.Mockito.mock(ExcelAiImportService.class);
        org.springframework.beans.factory.ObjectProvider<ExcelAiImportService> provider =
            org.mockito.Mockito.mock(org.springframework.beans.factory.ObjectProvider.class);
        // lenient：任务已被认领的用例不会走到 getObject()
        lenient().when(provider.getObject()).thenReturn(excelAiImportService);
        java.lang.reflect.Field providerField =
            AsyncTaskProcessor.class.getDeclaredField("excelImportServiceProvider");
        providerField.setAccessible(true);
        providerField.set(asyncTaskProcessor, provider);
        return excelAiImportService;
    }
}
