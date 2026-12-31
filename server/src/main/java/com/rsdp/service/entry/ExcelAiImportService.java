package com.rsdp.service.entry;

import com.rsdp.service.dictionary.DictAliasService;
import com.rsdp.service.dictionary.DictService;
import com.rsdp.service.factory.SupplierIdentityResolutionService;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsdp.dto.excel.ProductImportRow;
import com.rsdp.dto.request.CategoryMode;
import com.rsdp.dto.request.ExcelAiCategoryRevisionRequest;
import com.rsdp.dto.request.ExcelAiClassifyCategoriesRequest;
import com.rsdp.dto.request.ExcelAiMappingRequest;
import com.rsdp.dto.response.ExcelAiCategoryRevisionResponse;
import com.rsdp.dto.response.ExcelAiClassifyCategoriesResponse;
import com.rsdp.dto.response.ExcelAiImportResult;
import com.rsdp.dto.response.ExcelAiImportStatusResponse;
import com.rsdp.dto.response.ExcelAiImportSubmitResult;
import com.rsdp.dto.response.ExcelAiMappingResponse;
import com.rsdp.dto.response.ExcelAiPreviewDataResponse;
import com.rsdp.dto.response.PreviewDataRow;
import com.rsdp.dto.response.PriceColumnInfo;
import com.rsdp.entity.CategoryDict;
import com.rsdp.entity.ExcelImportBatch;
import com.rsdp.exception.BusinessException;
import com.rsdp.exception.ForbiddenException;
import com.rsdp.exception.PreviewRevisionConflictException;
import com.rsdp.security.SecurityOperatorContext;
import com.rsdp.service.entry.ExcelBatchData.BatchImportCache;
import com.rsdp.service.entry.ExcelRowImages.DownloadedImage;
import com.rsdp.service.entry.ExcelRowWriter.ProductGroup;
import com.rsdp.service.entry.ExcelRowWriter.RowResult;
import com.rsdp.service.storage.StorageService;
import com.rsdp.util.ContentHashes;
import com.rsdp.util.ImageDimensions;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import org.apache.poi.ss.usermodel.Sheet;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Excel AI 辅助导入服务。
 *
 * <p>支持非标准表头的 Excel 产品目录：AI 自动识别字段映射，
 * 处理传统批次和录入草稿的预览、确认与写入。同款可包含多行、多个变体和多档供应报价。</p>
 *
 * <p>读取原件见 {@link ExcelWorkbookReader}，表头与分段见 {@link ExcelSheetLayout}，
 * 字段映射见 {@link ExcelHeaderMapping}，报价见 {@link ExcelPriceRules}，
 * 预览图与临时文件清理见 {@link ExcelPreviewImages}。</p>
 */
@Service
@RequiredArgsConstructor
public class ExcelAiImportService {

    private final ExcelPreviewImages previewImages;
    private final StorageService storageService;
    private final DictService dictService;
    private final ObjectMapper objectMapper;
    private final ExcelImportRowService excelImportRowService;
    private final DictAliasService dictAliasService;
    private final com.rsdp.mapper.SysUserMapper sysUserMapper;
    private final com.rsdp.security.datascope.DataScopeContext dataScopeContext;
    private final SupplierIdentityResolutionService supplierIdentityResolutionService;
    private final ExcelBatchCodec excelBatchCodec;
    private final ExcelBatchData excelBatchData;
    private final ExcelCategoryCodes excelCategoryCodes;
    private final ExcelCategoryReview excelCategoryReview;
    private final ExcelImportCoordinator excelImportCoordinator;
    private final ExcelImportExecution excelImportExecution;
    private final ExcelImportStatus excelImportStatus;
    private final ExcelMappingTemplates excelMappingTemplates;
    private final ExcelPhysicalLayout excelPhysicalLayout;
    private final ExcelPreviewEdits excelPreviewEdits;
    private final ExcelRowImages excelRowImages;
    private final ExcelRowWriter excelRowWriter;
    private final ExcelSnapshotGroups excelSnapshotGroups;
    private final ExcelWorkbookFiles excelWorkbookFiles;
    private final ExcelWorkbookPreview excelWorkbookPreview;

    static final long MAX_FILE_SIZE = 500 * 1024 * 1024; // 500 MB

    static final int PREVIEW_ROW_COUNT = 5;

    /**
     * Excel 行归一规则集版本（P0-B2，v3.3 §47.1.6）：写入 Snapshot 的 normalizer_version，
     * 归一/分组规则（forward-fill、逻辑产品边界等）变更时必须升级，不得静默改变历史 Hash。
     */
    public static final String EXCEL_NORMALIZER_VERSION = "excel-normalizer/2";

    /** 批次导入异步任务类型（async_task.task_type，阶段 3.2 confirm 异步化） */
    public static final String TASK_TYPE_EXCEL_IMPORT = "excel_import";

    /**
     * 启动时清理超过 2 小时的预览图片临时缓存，避免磁盘堆积。
     */
    @PostConstruct
    public void cleanStalePreviewImageCache() {
        previewImages.cleanStale();
    }

    /**
     * 上传 Excel 并请求 AI 生成字段映射预览（默认解析第一个工作表）。
     *
     * @param file Excel 文件
     * @return 映射预览响应
     */
    public ExcelAiMappingResponse previewMapping(MultipartFile file) {
        return previewMapping(file, 0);
    }

    /**
     * 上传 Excel 并请求 AI 生成字段映射预览。
     *
     * <p>不使用方法级事务：AI 调用与文件存储耗时较长，长事务会占用数据库连接；
     * 仅批次记录的 DB 写入（{@link ExcelWorkbookPreview#saveBatch}）使用编程式事务。</p>
     *
     * @param file       Excel 文件
     * @param sheetIndex 待解析的工作表索引（0-based，多 Sheet 文件逐一导入用）
     * @return 映射预览响应
     */
    public ExcelAiMappingResponse previewMapping(MultipartFile file, int sheetIndex) {
        return previewMapping(file, sheetIndex, false);
    }

    ExcelAiMappingResponse previewMapping(MultipartFile file, int sheetIndex, boolean entryTask) {
        return previewMapping(file,sheetIndex,entryTask,0);
    }

    ExcelAiMappingResponse previewMapping(MultipartFile file, int sheetIndex, boolean entryTask, int sectionIndex) {
        ExcelWorkbookPreview.validateFile(file);

        return excelWorkbookPreview.previewWorkbook(ExcelWorkbookPreview.readFileBytes(file), file.getOriginalFilename(), sheetIndex, entryTask, sectionIndex);
    }

    ExcelAiMappingResponse previewStoredWorkbook(ExcelImportBatch batch, int sheetIndex, int sectionIndex) {
        byte[] bytes;
        try (InputStream in = storageService.get(batch.getStoragePath())) {
            bytes = in.readAllBytes();
        } catch (IOException ex) {
            throw new BusinessException("工作簿原件不可用，请重新上传");
        }
        if (!ContentHashes.sha256Hex(bytes).equals(batch.getEntryFileHash()))
            throw new BusinessException("工作簿原件已变化，请重新上传");
        return excelWorkbookPreview.previewWorkbook(bytes, batch.getFileName(), sheetIndex, true, sectionIndex);
    }

    /**
     * 确认字段映射并受理导入（阶段 3.2：异步化）。
     *
     * <p>本方法只做：前置校验（映射/工厂/权限）→ 原子抢占批次 → 建异步任务
     * （task_type=excel_import，input_data 携带批次号与确认后的请求）→ 事务提交后投递，
     * 立即返回受理状态；导入本体（行循环）由 {@link AsyncTaskProcessor#processExcelImport}
     * 异步驱动 {@link #executeImport} 执行，客户端凭 batchId 轮询批次状态获取结果。</p>
     *
     * @param request 映射确认请求
     * @return 受理结果（batchId / taskId / status=importing）
     */
    @Transactional
    public ExcelAiImportSubmitResult confirmAndImport(ExcelAiMappingRequest request) {
        return excelImportCoordinator.confirmAndImport(request);
    }

    /**
     * 执行 Excel 导入批次本体（由 {@link AsyncTaskProcessor#processExcelImport} 异步驱动，阶段 3.2）。
     *
     * <p>从异步任务 input_data 还原确认请求后执行 {@link ExcelImportRun#doConfirmImport}（数据预处理链 + 行循环，
     * 行内事务/缓存/结果写回逻辑不变）。异步线程无 SecurityContext：执行前按批次创建人重建
     * 操作人上下文，保证行内数据权限分流（updateIfExists 归属收窄）与审计操作人和原同步口径一致。</p>
     *
     * @param taskId  异步任务 ID
     * @param batchId 批次 ID
     * @return 导入结果
     * @throws BusinessException 批次/任务不存在或参数缺失；执行致命失败时批次已置 failed 后继续抛出
     */
    public ExcelAiImportResult executeImport(String taskId, String batchId) {
        return excelImportCoordinator.executeImport(taskId, batchId);
    }

    /**
     * 查询导入批次状态。
     */
    public ExcelAiImportStatusResponse getStatus(String batchId) {
        return excelImportStatus.getStatus(batchId);
    }

    /**
     * 查询导入批次的全量预览数据（导入前数据清洗用）。
     *
     * @param batchId 批次 ID
     * @return 全量预览数据
     */
    public ExcelAiPreviewDataResponse getPreviewData(String batchId) {
        return excelImportStatus.getPreviewData(batchId);
    }

    /** 按当前选定的字段映射生成清洗预览；缺省时使用批次初始映射。 */
    public ExcelAiPreviewDataResponse getPreviewData(String batchId, Map<String, String> confirmedMapping) {
        return excelImportStatus.getPreviewData(batchId, confirmedMapping);
    }

    /**
     * 懒加载某一行预览图片的 Base64 缩略图。
     *
     * <p>与 {@link #getPreviewData} 解耦：全量预览只返回轻量图片元数据，
     * 前端按行进入可视区域时再调用本接口生成缩略图，避免大文件预览超时。</p>
     *
     * @param batchId  导入批次 ID
     * @param rowIndex Excel 展示行号（1-based）
     * @return 该行图片缩略图列表（仅填充 imageKey/thumbnailBase64/byteSize）
     */
    public List<PreviewDataRow.PreviewRowImage> getPreviewRowImages(String batchId, int rowIndex) {
        return excelPreviewEdits.getPreviewRowImages(batchId, rowIndex);
    }

    /**
     * 上传本地图片作为某行的覆盖图片（数据清洗阶段）。
     *
     * <p>图片保存到临时路径 {@code preview-images/{batchId}/{tempImageKey}.{ext}}，
     * 导入成功后再由导入流程统一迁移到正式 {@code images/} 路径并登记 image_assets。</p>
     *
     * @param batchId 导入批次 ID
     * @param file    上传的图片文件
     * @return 临时图片 key，前端用它作为 overrideImageAssetIds 的元素
     */
    public String uploadPreviewImage(String batchId, MultipartFile file) {
        return excelPreviewEdits.uploadPreviewImage(batchId, file);
    }

    /**
     * 读取数据清洗阶段上传的临时图片（字节 + 按实际存储扩展名解析的内容类型）。
     *
     * @param batchId      导入批次 ID
     * @param tempImageKey 临时图片 key
     * @return 图片内容与 Content-Type；不存在时返回 null
     */
    public PreviewImageContent loadPreviewImage(String batchId, String tempImageKey) {
        return excelPreviewEdits.loadPreviewImage(batchId, tempImageKey);
    }

    /**
     * 数据清洗写操作前置状态校验（A8）：仅 pending 批次允许编辑；
     * importing/done/failed 一律拒绝，防止导入进行中/结束后清洗页继续写脏数据。
     *
     * @param batch 已完成归属校验的批次
     * @throws BusinessException 批次非 pending 状态（400）
     */
    public void assertBatchEditable(ExcelImportBatch batch) {
        ExcelPreviewEdits.assertBatchEditable(batch);
    }

    /**
     * 数据清洗阶段临时图片内容：字节 + 按实际存储扩展名解析的 Content-Type。
     */
    public record PreviewImageContent(byte[] bytes, String contentType) {
    }

    /**
     * 设置某行的用户覆盖图片列表。
     *
     * @param batchId        导入批次 ID
     * @param rowIndex       Excel 展示行号（1-based）
     * @param tempImageKeys  临时图片 key 列表；null/空表示清空覆盖
     */
    @Transactional
    public void setRowImageOverrides(String batchId, int rowIndex, List<String> tempImageKeys) {
        excelPreviewEdits.setRowImageOverrides(batchId, rowIndex, tempImageKeys);
    }

    /**
     * 将源行生效的图片克隆到目标行的覆盖图列表。已换图时只复用覆盖图，否则按主图优先复制内嵌图。
     *
     * <p>Excel 内嵌图会先从预览缓存读取原图字节，再写入预览上传临时存储并生成新的 key，
     * 保证目标行拥有独立的覆盖图副本。若缓存缺失（如长时间未操作被清理），会回退到重新解析
     * 原始 Excel 文件读取该行的内嵌图。</p>
     *
     * @param batchId        导入批次 ID
     * @param sourceRowIndex 源行号（1-based）
     * @param targetRowIndex 目标行号（1-based）
     * @param excludedHashes 当前来源款已排除的图片内容哈希
     * @return 目标行最终生效的覆盖图 key 列表
     */
    @Transactional
    public List<String> cloneRowImages(String batchId, int sourceRowIndex, int targetRowIndex, Set<String> excludedHashes) {
        return excelPreviewEdits.cloneRowImages(batchId, sourceRowIndex, targetRowIndex, excludedHashes);
    }

    byte[] readBatchFileBytes(ExcelImportBatch batch) {
        return excelWorkbookFiles.readBatchFileBytes(batch);
    }

    Map<String, String> loadColumnMapping(ExcelImportBatch batch) {
        return excelBatchCodec.loadColumnMapping(batch);
    }

    /**
     * 查询导入批次并校验归属：仅批次创建者本人或平台 ADMIN 可访问。
     *
     * @param batchId 批次 ID
     * @return 批次实体
     * @throws BusinessException  批次不存在
     * @throws ForbiddenException 无权访问该批次
     */
    public ExcelImportBatch getAccessibleBatch(String batchId) {
        return excelWorkbookFiles.getAccessibleBatch(batchId);
    }

    // 只有在清单的独立差异确认通过后才从来源行读取原始字节，客户端无法指定任意文件路径。
    String attachEntryImage(ExcelImportBatch batch,int row,String hash,String product) {
        var source=excelPreviewEdits.getPreviewRowImages(batch.getBatchId(),row).stream().filter(v->hash.equals(v.getContentHash()))
            .findFirst().orElseThrow(()->new BusinessException("来源图片改变，请重新核对"));
        String key=source.getImageKey();
        byte[] bytes;
        String type;
        if (excelPreviewEdits.loadRowOverrideImages(batch.getBatchId()).getOrDefault(row,List.of()).contains(key)) {
            var image=excelPreviewEdits.loadPreviewImage(batch.getBatchId(),key);
            if (image==null) throw new BusinessException("补充图已失效");
            bytes=image.bytes();
            type=image.contentType();
        } else {
            var ref=previewImages.list(batch.getBatchId(),batch.getSheetIndex(),row-1).stream()
                .filter(v->v.imageKey().equals(key)).findFirst().orElseThrow(()->new BusinessException("请刷新原表预览"));
            bytes=previewImages.read(batch.getBatchId(),key);
            type=ExcelPreviewEdits.previewImageContentType(ref.extension());
        }
        return storeEntryImage(row,hash,product,bytes,type);
    }

    private String storeEntryImage(int row,String hash,String product,byte[] bytes,String type) {
        if (bytes==null || !hash.equals(ExcelPreviewImages.contentHash(bytes)) || ImageDimensions.read(bytes)==null)
            throw new BusinessException("原图失效或无法解码");
        var stored=excelRowImages.storeImages(List.of(new DownloadedImage("entry:"+row,bytes,type,false,false,hash)),new ArrayList<>());
        if (stored.size()!=1) throw new BusinessException("补图存储失败");
        excelWorkbookPreview.deleteWorkbookOnRollback(stored.getFirst().objectKey());
        excelRowImages.registerImages(product,null,stored,false,true,new BatchImportCache());
        return stored.getFirst().imageId();
    }

    List<Map<String, String>> loadRawDataRows(ExcelImportBatch batch) {
        return excelBatchCodec.loadRawDataRows(batch);
    }

    List<PriceColumnInfo> loadPriceColumns(ExcelImportBatch batch) {
        return excelBatchCodec.loadPriceColumns(batch);
    }

    static void validateSizePricing(String source, boolean hasPrice) {
        ExcelRowFields.validateSizePricing(source, hasPrice);
    }

    /**
     * 行级品类预分类（进入数据清洗页时由前端触发；幂等：纯计算不写库）。
     *
     * <p>AI 调用时序约定（方案 §9/§26.12）：Preview 阶段只做确定性归一，
     * 候选集约束的 AI（品类归一 fallback + 逐行分类）推迟到用户在 Step 2 选定
     * 导入方式与候选集之后，由本接口承载。</p>
     *
     * <ul>
     *   <li>SINGLE：行内类别列确定性归一命中 → 默认品类（categoryHint）兜底；
     *       不进行品类 AI 识别（§4.1）。</li>
     *   <li>MIXED 优先采用行内类别列的确定性结果。新任务由管理端继续按品名匹配有效字典。
     *       旧批次按候选集进行 AI 逐行分类，超出候选集或无法判断时保留未识别状态。</li>
     * </ul>
     *
     * <p>去重按逻辑产品（复用 RSPU 分组规则 {@link #computeLogicalGroupKeys}）：
     * 同一逻辑产品的多价格列变体行只分类一次、共享结果。V1 文本 only，图片不参与分类（§14）。</p>
     *
     * @param batchId 导入批次 ID
     * @param request 预分类请求（导入方式 + 默认品类/候选集 + 确认映射）
     * @return 逐行品类建议（仅前端预填展示用，最终品类以 rowCategorySelections 为准）
     */
    public ExcelAiClassifyCategoriesResponse classifyRowCategories(String batchId,
                                                                   ExcelAiClassifyCategoriesRequest request) {
        return excelCategoryReview.classifyRowCategories(batchId, request);
    }

    /**
     * 品类 Preview Edit 命令：用户对导入方式 / 默认品类 / 候选品类 / 行级最终品类的修改
     * 物化为新的 immutable Preview Revision（09 v2.3 §16/§17；v3.3 §46：任何编辑 +1）。
     *
     * <p>行级最终品类按 §26.1 收敛兜底链计算后固化：行级选择（人工最终裁定）→
     * 行内类别列确定性归一（可超候选集）→ SINGLE 默认品类；MIXED 无更多兜底，
     * 未确定行以 finalCategoryCode=null 固化，由确认导入时的快照校验整批拦截。</p>
     *
     * @param batchId 批次 ID
     * @param request 编辑命令（携带 expectedRevision 乐观锁）
     * @return 新 Revision 号与逐行最终品类（前端以响应为准同步本地状态）
     * @throws BusinessException                批次不存在 / 非 pending / 策略或品类码不合法（400/410）
     * @throws PreviewRevisionConflictException Revision 冲突（409）
     */
    @Transactional
    public ExcelAiCategoryRevisionResponse applyCategoryRevision(String batchId,
                                                                 ExcelAiCategoryRevisionRequest request) {
        return excelCategoryReview.applyCategoryRevision(batchId, request);
    }

    // 办公职级与普通风格都可作为定位。仅风格能进入 rspu_style。
    static String matchPositioning(ProductImportRow row, String value, Map<String, List<CategoryDict>> dictCache) {
        return ExcelRowValidation.matchPositioning(row, value, dictCache);
    }

    record EntryRows(List<Map<String,String>> values, Map<String,Integer> sharedPhotos) {
        EntryRows(List<Map<String,String>> values) { this(values,Map.of()); }
    }

    record EntryImage(String hash, boolean swatch) {}

    record EntryLine(int row, List<String> variants, List<String> supplies, List<EntryImage> images,
                     String dimensions, List<EntryDimensions.Fact> measurements, List<String> colors,
                     Map<String,String> inherited, String finish, String pendingCode, String swatchCode) {}

    record EntryResult(String target, List<EntryLine> lines, String note) {}

    void checkEntryFactory(String code) {
        excelWorkbookFiles.checkEntryFactory(code);
    }

    List<ProductEntryLedger.Input> entryGroups(ExcelImportBatch batch, com.rsdp.dto.request.EntryTaskRequest form,
                                               EntryCollection.Checks checks,Set<String> pendingModels,Set<Integer> executedSingles) {
        var request=form.settings();
        var mapping = ExcelHeaderMapping.sanitizeMapping(request.getMapping());
        EntryColumns.requireUniqueModel(mapping);
        if (mapping.isEmpty() || request.getCategoryMode() == null) throw new BusinessException("请确认字段映射与品类方式");
        var rows = excelBatchCodec.loadRawDataRows(batch);
        EntryAmounts.restoreFields(rows,mapping);
        EntryRowChoices.classify(rows,mapping,form.specifications());
        var layout = excelPhysicalLayout.loadPhysicalLayout(batch);
        ExcelRowCleaning.forwardFillKeyColumns(rows, mapping, layout);
        var previewKeys = EntryModelVariants.previewKeys(rows,mapping,layout);
        ExcelRowCleaning.applyPreviewEdits(rows, request.getPreviewEdits());
        EntryRowChoices.link(rows,mapping,form.specifications(),request.getSkipRows()==null?List.of():request.getSkipRows());
        ExcelRowCleaning.propagateGroupFields(rows, mapping, layout);
        var keys = EntryModelVariants.revisedKeys(rows,mapping,previewKeys,form,executedSingles);
        var locations=new HashMap<String,Map<String,Integer>>();
        for (int i=0;i<rows.size();i++) {
            var row=rows.get(i);
            String code=ExcelRowFields.trim(ExcelRowFields.resolveRowExternalCode(row,mapping));
            if (keys.get(i)!=null && StringUtils.hasText(code))
                locations.computeIfAbsent(code,k->new LinkedHashMap<>()).putIfAbsent(keys.get(i),ExcelRowRules.resolveDisplayRowIndex(row,-1));
        }
        Set<String> modelCodes = rows.stream().map(r -> ExcelRowFields.resolveRowExternalCode(r,mapping))
            .filter(StringUtils::hasText).collect(Collectors.toSet());
        var existing = supplierIdentityResolutionService.resolveBatch(request.getDefaultFactoryCode(),null,modelCodes);
        var priceHeaders = entryPrices(batch,request,true);
        Map<String,List<Map<String,String>>> groups = new LinkedHashMap<>();
        for (int i=0; i<rows.size(); i++) {
            if (keys.get(i) != null) groups.computeIfAbsent(keys.get(i), k -> new ArrayList<>()).add(rows.get(i));
        }
        var categories = ExcelBatchData.safeList(dictService.listByType("category"));
        var skipped = request.getSkipRows() == null ? Set.<Integer>of() : new HashSet<>(request.getSkipRows());
        var selections = request.getRowCategorySelections() == null ? Map.<Integer,String>of() : request.getRowCategorySelections();
        List<ProductEntryLedger.Input> result = new ArrayList<>();
        var sharedPhotos=new EntrySharedPhotos(excelWorkbookFiles,batch,layout);
        for (var group : groups.values()) {
            var numbers = group.stream().map(r -> ExcelRowRules.resolveDisplayRowIndex(r,-1)).toList();
            var included = group.stream().filter(r -> !skipped.contains(ExcelRowRules.resolveDisplayRowIndex(r,-1))).toList();
            Set<String> issues = new LinkedHashSet<>();
            if (included.isEmpty()) issues.add("用户在清洗时排除");
            Set<String> codes = new HashSet<>();
            Map<List<String>,BigDecimal> planned=new HashMap<>();
            var modelReview = new EntryModelVariants.Review();
            for (var row : included) {
                int index = ExcelRowRules.resolveDisplayRowIndex(row,-1);
                var specification=form.specifications()==null?null:form.specifications().get(index);
                try {
                    var sizes=EntryVariantPlan.evaluate(row,mapping,specification,priceHeaders);
                    modelReview.check(row,mapping,specification,sizes,index,issues);
                    if (specification==null || !specification.omitQuote()) {
                        String structure=specification!=null && StringUtils.hasText(specification.structure())
                            ?specification.structure():EntryAttributes.structure(row,mapping);
                        String finish=EntryModelVariants.finish(row,specification);
                        String tier=specification!=null && StringUtils.hasText(specification.priceTier())?specification.priceTier():EntryAttributes.rowTier(row);
                        for (String header:priceHeaders) {
                            BigDecimal amount = ExcelPriceRules.parseEntryPrice(row.get(header));
                            if (amount==null) continue;
                            for (var size:sizes.products()) {
                                var key=Arrays.asList(header,structure,finish,priceHeaders.size()==1?tier:null,
                                    specification==null?"single":specification.kind(),specification==null?null:specification.direction(),
                                    ExcelRowRules.getMappedCellValue(row,mapping,"colorCode"),ExcelRowRules.getMappedCellValue(row,mapping,"materialCode"),
                                    size==null?ExcelRowRules.getMappedCellValue(row,mapping,"sizeCode"):size.sizeText());
                                BigDecimal other=planned.putIfAbsent(key,amount);
                                if (other!=null && other.compareTo(amount)!=0)
                                    issues.add("第 "+index+" 行同一规格与档位价格不同，请核对结构、材质或单列报价档位");
                            }
                        }
                    }
                } catch (BusinessException ex) { issues.add("第 "+index+" 行"+ex.getMessage()); }
                if ("total".equals(row.get("__entryRole__"))) issues.add("第 "+index+" 行是合计，仅用于核对，请排除或修改类别");
                String model = ExcelRowFields.trim(ExcelRowFields.resolveRowExternalCode(row,mapping));
                EntryRowChoices.check(row,specification,model,issues,index);
                boolean pending=specification!=null && specification.pendingModel();
                if (EntryAttributes.conditional(row) && (specification==null || !specification.omitQuote()))
                    issues.add("第 "+index+" 行含面积、长度或条件价，请核实整件含税价或暂不采用报价");
                if (row.values().stream().anyMatch("可选配色方案"::equals))
                    issues.add("第 "+index+" 行为配色说明，请排除说明行并保留原件");
                if (!pending && !checks.conflicts().containsKey(index) && !EntryRelations.links(row).isEmpty()
                        && !"bundle".equals(row.get("__entryRole__")))
                    issues.add("第 "+index+" 行跨表引用未核实，请先补充独立来源并确认复用");
                if (!pending && checks.conflicts().containsKey(index)) issues.add("第 "+index+" 行"+checks.conflicts().get(index));
                if (!pending && pendingModels.contains(model)) issues.add("厂号存在待校正商品，请核实后再关联");
                var checked=checks.checked().get(index);
                if (checked!=null) for (String header:priceHeaders) {
                    String address=row.get("__numericCache__"+header);
                    if (address!=null && checked.contains(address)) row.put("__checked__"+header,address);
                }
                if (!pending && StringUtils.hasText(model)) {
                    if (existing.containsKey(model)) issues.add("第 " + index + " 行本厂型号已存在，请核对已有商品");
                    var peers=locations.get(model);
                    if (peers!=null && peers.size()>1) issues.add("同一厂号分属多组，原表行 "+peers.values()+"，请比对图片、尺寸和材质，核实厂号");
                }
                if ("bundle".equals(row.get("__entryRole__")) && EntryAttributes.field(row,"类别").contains("一桌")
                        && (specification==null || !"bundle".equals(specification.kind())))
                    issues.add("第 "+index+" 行为套装，请选择整套并确认计价或排除合计");
                if (row.containsKey("__entryHeaderChanged__"))
                    issues.add("第 " + index + " 行所在区段表头变化，请核对并单独映射");
                if (specification==null || !specification.omitQuote()) {
                    var missing = EntryAmounts.missing(row, priceHeaders);
                    if (missing!=null && !EntryAmounts.byComponents(row,priceHeaders,specification)) issues.add("第 " + index + " 行" + missing);
                }
                for (String header : priceHeaders) {
                    if (specification!=null && specification.omitQuote()) continue;
                    String issue = ExcelPriceRules.entryPriceIssue(row, header);
                    if (issue != null) issues.add("第 " + index + " 行" + issue);
                }
                String code = excelCategoryCodes.resolveFinalCategoryCode(row, mapping, selections.get(index), request.getCategoryMapping(),
                    Map.of("category", categories), request.getCategoryMode()==CategoryMode.SINGLE ? request.getCategoryHint() : null, null);
                if (!ExcelRowValidation.isValidDictCode(code, categories)) issues.add("第 " + index + " 行待确认品类");
                else codes.add(code);
                if (!StringUtils.hasText(request.getDefaultProductLevel())
                        && !StringUtils.hasText(ExcelRowRules.getMappedCellValue(row,mapping,"productLevel")))
                    issues.add("第 " + index + " 行缺产品等级");
            }
            if (codes.size()>1) issues.add("同款品类冲突");
            if (included.stream().map(row->form.specifications()==null?null:form.specifications().get(ExcelRowRules.resolveDisplayRowIndex(row,-1)))
                    .map(spec->spec!=null && spec.pendingModel()).distinct().count()>1)
                issues.add("同款各行需统一确认厂号是否待校正");
            var sources = sharedPhotos.resolve(numbers,skipped,form,issues);
            result.add(new ProductEntryLedger.Input(numbers,new EntryRows(included,sources),
                issues.isEmpty() ? null : String.join("、",issues),included.isEmpty()));
        }
        return result;
    }

    // 一次确认只打开一次原件。正式写入只接受账本已经锁定的单组密文，不走旧整批循环。
    EntryWriter openWriter(ExcelImportBatch batch, ExcelAiMappingRequest request) {
        return new EntryWriter(batch,request);
    }

    final class EntryWriter {
        private final ExcelImportBatch batch;
        private final ExcelAiMappingRequest request;
        private final Map<String,String> mapping;
        private final ExcelRowInput.Sheet sheet;

        EntryWriter(ExcelImportBatch batch, ExcelAiMappingRequest request) {
            this.batch = batch;
            this.request = request;
            mapping = ExcelHeaderMapping.sanitizeMapping(request.getMapping());
            byte[] bytes = excelWorkbookFiles.readBatchFileBytes(batch);
            if (bytes==null || !ContentHashes.sha256Hex(bytes).equals(batch.getEntryFileHash())) throw new BusinessException("原件已不可用，请恢复来源文件");
            var embedded = excelWorkbookFiles.loadEmbeddedImages(bytes, batch);
            EntryWorkbookCheck.imageRows(embedded,batch.getSheetIndex(),"正式提交");
            sheet = new ExcelRowInput.Sheet(batch, request, mapping,
                excelSnapshotGroups.computeMappingHash(mapping, request.getCategoryMapping()),
                embedded.images(), excelBatchData.preloadDicts(), excelPhysicalLayout.loadPhysicalLayout(bytes, batch));
        }

        String sharedImage(int row,String hash,String product) {
            var image=sheet.embeddedImages().getOrDefault(sheet.sheetIndex()+","+(row-1), List.of()).stream()
                .filter(img -> sheet.physicalLayout()!=null && sheet.physicalLayout().imageColumns().contains(img.colIndex()))
                .filter(img -> hash.equals(ExcelPreviewImages.contentHash(img.bytes())))
                .findFirst().orElseThrow(() -> new BusinessException("来源款图已变化，请重新核对"));
            return storeEntryImage(row,hash,product,image.bytes(),ExcelPreviewEdits.previewImageContentType(image.extension()));
        }

        EntryResult write(EntryRows input, Map<Integer,com.rsdp.dto.request.EntryTaskRequest.Specification> specs) {
            Authentication previous = SecurityContextHolder.getContext().getAuthentication();
            dataScopeContext.clearCache();
            try {
                excelImportExecution.installBatchOperatorContext(batch,SecurityOperatorContext.currentUserId(),true);
                return writeAuthorized(input,specs);
            } finally {
                excelImportExecution.clearBatchOperatorContext(previous);
            }
        }

        private EntryResult writeAuthorized(EntryRows input, Map<Integer,com.rsdp.dto.request.EntryTaskRequest.Specification> specs) {
            excelWorkbookFiles.checkEntryFactory(request.getDefaultFactoryCode());
            var prices = ExcelPriceRules.resolveSelectedPriceColumns(excelBatchCodec.loadPriceColumns(batch),request);
            var cache = excelBatchData.preloadBatchCache(input.values(),mapping,request);
            cache.sourceBatch = batch;
            for (var spec : specs.values()) {
                if (spec.pictures()!=null) spec.pictures().forEach((hash,picture) -> {
                    if (!"style".equals(picture.role()) && picture.targets().isEmpty()) cache.evidenceOnly.add(hash);
                });
            }
            cache.entryActor = ProductEntrySource.actor(objectMapper,sysUserMapper,SecurityOperatorContext.currentUserId());
            cache.aliasByType.putAll(ExcelBatchData.safeAliases(dictAliasService.loadAliases(
                List.of("category","size","color","material","scene","material_grade"))));
            cache.leadTimeRules = excelBatchData.preloadLeadTimeRules(request);
            ProductGroup group = null;
            List<EntryLine> lines = new ArrayList<>();
            var groupVariants = new HashSet<String>();
            List<String> notes = new ArrayList<>();
            for (var row : input.values()) {
                int number = ExcelRowRules.resolveDisplayRowIndex(row,-1);
                cache.specification = specs.get(number);
                cache.entryVariants.clear();
                cache.structure=EntryAttributes.structure(row,mapping);
                String finish=EntryModelVariants.finish(row,cache.specification);
                cache.finish=StringUtils.hasText(finish)?finish.strip():null;
                var rowPrices=cache.specification.omitQuote()?List.<PriceColumnInfo>of():prices;
                var prior = excelImportRowService.findByBatchAndRowNumber(batch.getBatchId(),number);
                if (prior != null && !"preview_placeholder".equals(prior.getRowType()))
                    throw new BusinessException("该行已执行，请核对历史入库记录");
                var selected = rowPrices.stream().map(PriceColumnInfo::getHeader).toList();
                var missing = EntryAmounts.missing(row, selected);
                boolean byComponents=EntryAmounts.byComponents(row,selected,cache.specification);
                if (missing!=null && !byComponents) throw new BusinessException("第 " + number + " 行" + missing);
                EntryRowChoices.verify(row,mapping,cache.specification,number);
                var planned=EntryVariantPlan.evaluate(row,mapping,cache.specification,selected);
                // 旧版草稿也必须通过本次报价检查。
                for (String header : selected) {
                    String issue = ExcelPriceRules.entryPriceIssue(row, header);
                    if (issue != null) throw new BusinessException("第 " + number + " 行" + issue);
                }
                Long rowId = prior == null ? excelImportRowService.initRow(batch.getBatchId(),number,"product",
                    row,null,mapping,selected) : prior.getRowId();
                if (prior != null) excelImportRowService.recordMapping(rowId,mapping,selected);
                String category = request.getRowCategorySelections()==null ? null : request.getRowCategorySelections().get(number);
                var rowInput = new ExcelRowInput(sheet, row, rowPrices, number, rowId, number - 1,
                    group, cache, category, null);
                RowResult result = excelRowWriter.processRowInTransaction(rowInput);
                if (result.skipped() || result.rspuId()==null) throw new BusinessException("第 "+number+" 行："+result.skipReason());
                if (!result.issues().isEmpty()) throw new BusinessException("第 "+number+" 行："+String.join("，",result.issues()));
                if (cache.entryVariants.size()!=planned.products().size())
                    throw new BusinessException("第 "+number+" 行实际规格数和预检不同，请核对尺寸和结构");
                EntryModelVariants.checkDistinct(row,groupVariants,cache.entryVariants,number);
                if (!selected.isEmpty() && !byComponents && result.rskuIds().isEmpty())
                    throw new BusinessException("第 "+number+" 行未生成供应报价，请核实出厂价或选择仅建档");
                if (group==null) {
                    group = new ProductGroup();
                    group.externalCode = result.groupKey();
                    group.rspuId = result.rspuId();
                }
                if (!group.rspuId.equals(result.rspuId())) throw new BusinessException("商品归组冲突，请核对型号");
                group.hasPrimaryImage |= result.primaryImageSaved();
                group.storedImageHashes.addAll(result.imageHashes());
                excelImportRowService.markSuccess(rowId,result.rspuId(),result.variantId(),result.rskuIds(),
                    result.imageCount(),result.imageAssetIds(),null);
                lines.add(new EntryLine(number,List.copyOf(cache.entryVariants),result.rskuIds(),cache.entryImages.getOrDefault(number,List.of()),
                    ExcelRowRules.getMappedCellValue(row,mapping,"dimensions"),cache.measurements.facts(),EntryAttributes.colors(row),
                    EntryAttributes.inherited(row),cache.finish,cache.specification.pendingModel()?ExcelRowFields.resolveRowExternalCode(row,mapping):null,
                    EntryAttributes.swatchCode(row)));
                notes.addAll(result.reviewNotes());
            }
            excelBatchData.flushUnresolvedValuesQuietly(cache);
            return new EntryResult(group.rspuId,lines,notes.isEmpty()?null:String.join("，",notes));
        }
    }

    Map<Integer,List<String>> entryImages(String batch) {
        return excelPreviewEdits.loadRowOverrideImages(batch);
    }

    List<String> entryPrices(ExcelImportBatch batch, ExcelAiMappingRequest request, boolean draft) {
        var columns=excelBatchCodec.loadPriceColumns(batch);
        var selected=ExcelPriceRules.resolveSelectedPriceColumns(columns,request,draft).stream()
            .map(PriceColumnInfo::getHeader).toList();
        EntryColumns.checkPrices(request,selected);
        return selected;
    }

    void validateEntryPrices(ExcelImportBatch batch, ExcelAiMappingRequest request) {
        EntryColumns.requireUniqueModel(ExcelHeaderMapping.sanitizeMapping(request.getMapping()));
        entryPrices(batch,request,false);
        if (request.isUpdateIfExists()) throw new BusinessException("请通过商品编辑确认已有款式变更");
        if (request.isSaveAsTemplate() && !StringUtils.hasText(request.getTemplateName()))
            throw new BusinessException("请输入映射模板名称");
    }

    void saveEntryTemplate(ExcelImportBatch batch, ExcelAiMappingRequest request) {
        excelMappingTemplates.saveMappingTemplateIfRequested(batch,ExcelHeaderMapping.sanitizeMapping(request.getMapping()),request);
    }
}
