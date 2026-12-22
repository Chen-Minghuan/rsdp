package com.rsdp.service.entry;

import com.rsdp.service.factory.SupplierProductRefService;

import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.rsdp.dto.excel.ProductImportRow;
import com.rsdp.dto.request.ExcelAiMappingRequest;
import com.rsdp.entity.ExcelImportBatch;
import com.rsdp.entity.RspuMaster;
import com.rsdp.exception.AttemptLeaseLostException;
import com.rsdp.exception.BusinessException;
import com.rsdp.mapper.RspuMapper;
import com.rsdp.security.SecurityOperatorContext;
import com.rsdp.security.datascope.DataScope;
import com.rsdp.security.datascope.DataScopeHelper;
import com.rsdp.service.entry.ExcelRowImages.DownloadedImage;
import com.rsdp.service.entry.ExcelRowImages.ImageRegistration;
import com.rsdp.service.entry.ExcelRowImages.StoredImage;
import com.rsdp.service.entry.ExcelRowPreparation.PreparedRow;
import com.rsdp.service.entry.ExcelSupplyWriter.VariantRskuOutcome;
import com.rsdp.util.ConstraintViolations;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.DefaultTransactionDefinition;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** 在行事务外准备图片，在事务内写入款式、变体、供应及进度。 */
@Slf4j
@Component
@RequiredArgsConstructor
final class ExcelRowWriter {

    private final RspuMapper rspuMapper;
    private final PlatformTransactionManager transactionManager;
    private final DataScopeHelper dataScopeHelper;
    private final SupplierProductRefService supplierProductRefService;
    private final ExcelImportAttemptService attemptService;
    private final ExcelImageTasks excelImageTasks;
    private final ExcelProductWriter excelProductWriter;
    private final ExcelRowImages excelRowImages;
    private final ExcelRowPreparation excelRowPreparation;
    private final ExcelSupplyWriter excelSupplyWriter;

    /** Supplier Ref provenance：本链路的 source_system 标记（§6，只作 provenance 不参与 Identity） */
    private static final String SOURCE_SYSTEM_EXCEL_AI_IMPORT = "excel-ai-import";

    RowResult processRowInTransaction(ExcelRowInput input) {
        var rowIndex = input.rowIndex();
        var currentGroup = input.currentGroup();
        var importCache = input.importCache();
        var attemptRow = input.attemptRow();

        // 事务外预处理：行构建/校验、URL 图片下载、内嵌图提取。
        // 网络与文件 IO 耗时可达数十秒，绝不放入 DB 事务（长事务占用连接池会拖垮全系统）；
        // 同时 MinIO 不参与 DB 事务，先存文件、事务内只登记元数据。
        // 行回滚时可能产生孤儿存储对象，属可接受代价（量大时可加定期清理）。
        PreparedRow prep = excelRowPreparation.prepareRow(input);
        if (prep.earlyResult() != null) {
            return prep.earlyResult();
        }
        // 同一张内嵌图跨多行锚定时，已在多行可见；同一产品组内只存储/登记一次，
        // 避免模块行重复挂同一张图为详情图（P2-17）
        if (importCache.sourceBatch != null && "entry_draft".equals(importCache.sourceBatch.getStatus())) {
            importCache.entryImages.put(rowIndex,java.util.stream.Stream.concat(prep.productImages().stream(),
                prep.variantImages().stream()).map(DownloadedImage::contentHash).filter(Objects::nonNull).distinct().toList());
        }
        boolean sameProductGroup = prep.sameProduct() && currentGroup != null;
        List<DownloadedImage> uniqueProductImages = sameProductGroup
            ? prep.productImages().stream()
                .filter(img -> currentGroup.storedImageHashes.add(img.contentHash()))
                .toList()
            : prep.productImages();
        List<DownloadedImage> uniqueVariantImages = sameProductGroup
            ? prep.variantImages().stream()
                .filter(img -> currentGroup.storedImageHashes.add(img.contentHash()))
                .toList()
            : prep.variantImages();

        if (importCache.specification!=null) {
            // 仅留证据的原图仍在原件或覆盖图中，不能登记到旧相册。跨行重复资源只存一次。
            java.util.function.Predicate<DownloadedImage> keep = image ->
                !importCache.evidenceOnly.contains(image.contentHash()) && importCache.storedEntryImages.add(image.contentHash());
            uniqueProductImages = uniqueProductImages.stream().filter(keep).toList();
            uniqueVariantImages = uniqueVariantImages.stream().filter(keep).toList();
        }
        List<StoredImage> storedProductImages = excelRowImages.storeImages(uniqueProductImages, prep.rowIssues());
        List<StoredImage> storedVariantImages = excelRowImages.storeImages(uniqueVariantImages, prep.rowIssues());

        // 事务内：纯数据库写入（RSPU/关联/变体/RSKU/图片元数据/异步任务），保持短事务
        DefaultTransactionDefinition def = new DefaultTransactionDefinition();
        TransactionStatus status = transactionManager.getTransaction(def);
        try {
            RowResult result = persistRow(input, prep, storedProductImages, storedVariantImages);
            // P0-F（§31/§50.2）：AttemptItem 计数/终态与该行领域写入同事务提交/回滚——
            // 行级原子性：事务回滚则计数不留痕，Recovery 可安全重做
            if (attemptRow != null) {
                int displayRow = input.physicalRowIndex() != null ? input.physicalRowIndex() + 1 : rowIndex;
                attemptService.applyRowOutcome(attemptRow.item(),
                    result.variantCount(),
                    result.rskuIds() != null ? result.rskuIds().size() : 0,
                    result.quoteRejectedCount(),
                    result.skipped(), result.skipReason(),
                    displayRow, result.quotePolicyNotes(), attemptRow.lastRowOfGroup(),
                    attemptRow.leaseOwner(), result.rspuId(), result.groupKey());
            }
            transactionManager.commit(status);
            // 提交成功后才把本行新建的 RSPU 并入批次缓存（回滚行的幻影数据不得被后续行命中）
            importCache.commitRow();
            return result;
        } catch (Exception e) {
            // commit 失败（如内层事务已标 rollback-only）时 status 已完成，
            // 再 rollback 会抛 "Transaction is already completed" 掩盖真实原因
            if (!status.isCompleted()) {
                transactionManager.rollback(status);
            }
            // 逐出本行触碰的缓存条目（脏实体/幻影变体与图片），后续行重查对齐原实时单查语义
            importCache.rollbackRow();
            // 租约易主异常原样上抛（不包装为业务异常）：整批中止，由新持有者续跑
            if (e instanceof AttemptLeaseLostException alle) {
                throw alle;
            }
            if (e instanceof BusinessException be) {
                throw be;
            }
            // 数据库约束冲突转用户可读文案（2.7 起按约束类型细分：唯一冲突才报重复导入，
            // 外键引用失败报引用校验失败并附约束名），不把英文 SQL 原文抛给前端
            if (e instanceof DataIntegrityViolationException dive) {
                log.warn("Excel AI 导入触发数据库约束冲突，rowIndex={}, constraint={}",
                    rowIndex, ConstraintViolations.extractConstraintName(dive), dive);
                throw new BusinessException(ConstraintViolations.toUserMessage(dive,
                    "外部编码或变体属性组合与已有数据冲突，请检查是否重复导入"));
            }
            throw new BusinessException("系统异常: " + ExcelImportExecution.safeErrorMessage(e));
        }
    }

    /**
     * 行持久化（事务内）：纯数据库写入，RSPU/工厂关联/变体/RSKU/图片元数据/异步任务/
     * 字段级血缘（P0-E，同事务追加）。
     */
    private RowResult persistRow(ExcelRowInput input, PreparedRow prep,
                                 List<StoredImage> storedProductImages, List<StoredImage> storedVariantImages) {
        var sheet = input.sheet();
        var rowIndex = input.rowIndex();
        var currentGroup = input.currentGroup();
        var importCache = input.importCache();
        var request = sheet.request();
        var dictCache = sheet.dictCache();
        ProductImportRow row = prep.row();
        List<String> rowIssues = prep.rowIssues();
        String groupKey = prep.groupKey();

        // 3.4：原 "create_rspu" stage 中间态落库已移除（processing_stage 无读取方，见 prepareRow 注释）
        // 请求级默认产品等级（对齐 defaultFactoryCode/defaultMoq 模式）：行值缺失时兜底，
        // 统一解析一次避免 createRspu 与变体/RSKU 组装重复记录行级问题
        String defaultProductLevel = ExcelProductWriter.resolveDefaultProductLevel(request, dictCache, rowIssues);
        // 请求级默认材质码（同模式）：价格列材质与行级材质均无法归一时兜底
        String defaultMaterialCode = ExcelProductWriter.resolveDefaultMaterialCode(request, dictCache, rowIssues);
        String rspuId;
        boolean createdNewRspu;
        ExcelImportBatch sourceBatch = importCache.sourceBatch;
        boolean factoryEntry = SecurityOperatorContext.isCurrentUserFactoryAdmin()
            && !SecurityOperatorContext.isPlatformStaff();
        // 新建 RSPU 时预判本行是否会产生 AI 识别任务（判定口径与下方建任务条件一致：
        // 新建 RSPU 无既有图片可查重，allowPrimary 且有产品图且（有 primary 标记图或
        // 非严格主图模式首图兜底）时必新登记主图 → 必建识别任务），供 createRspu
        // 在 insert 时就写对 status：无图行直接 active，避免永久卡在 processing（识别中）
        boolean unified = importCache.sourceBatch != null && "entry_draft".equals(importCache.sourceBatch.getStatus());
        boolean expectAiTask = !unified && prep.allowPrimary() && !storedProductImages.isEmpty()
            && (storedProductImages.stream().anyMatch(StoredImage::primary) || !prep.strictPrimary());
        if (prep.sameProduct()) {
            rspuId = currentGroup.rspuId;
            createdNewRspu = false;
            log.debug("第 {} 行与上一产品同型号（{}），归入已有 RSPU {}", rowIndex, groupKey, rspuId);
        } else {
            // updateIfExists 开关：源商品编码命中已有身份（未软删）时，true 复用并更新已有 RSPU，false 跳过该行
            RspuMaster existing = excelProductWriter.findRspuByIdentity(ExcelRowFields.trim(row.getExternalCode()), request, importCache);
            if (existing != null && (unified || !request.isUpdateIfExists())) {
                log.debug("第 {} 行外部编码 {} 已存在，按配置跳过", rowIndex, groupKey);
                return RowResult.skipped("已存在，跳过: " + groupKey);
            }
            if (existing != null) {
                if (factoryEntry && (!Boolean.TRUE.equals(existing.getOwnerVerified())
                    || !"FACTORY".equals(existing.getOwnerType())
                    || !Objects.equals(request.getDefaultFactoryCode(), existing.getOwnerFactoryCode()))) {
                    throw new BusinessException(409, "仅可批量更新已核验归属的本厂商品");
                }
                rspuId = existing.getRspuId();
                // 归属分流（阶段 1.3）：平台员工（ALL）保持全量更新共享字段；
                // 非 ALL（FACTORY_LIST 等）命中已有 RSPU 时按归属收窄——
                // 本厂已报价的共管产品仅补空缺（不覆盖已有值，categoryCode 不可改）；
                // 非本厂已报价产品跳过共享信息更新，仅继续本行本厂 RSKU 报价登记
                if (factoryEntry || dataScopeHelper.currentDataScope() == DataScope.ALL) {
                    // §34.1（P0-F）：同事务重读 manual_override_fields（不用 Preview/缓存的
                    // 过期标记覆盖并发人工修正），活跃标记字段不被 Excel/AI 覆盖
                    String freshOverrideFields = loadManualOverrideFields(rspuId, existing);
                    excelProductWriter.updateExistingRspu(existing, row, dictCache, rowIssues, freshOverrideFields);
                    excelProductWriter.saveStylesAndScenes(rspuId, row, dictCache, rowIssues, importCache);
                } else if (dataScopeHelper.canAccessRspu(rspuId)) {
                    excelProductWriter.fillExistingRspuGaps(existing, row, dictCache);
                    // 风格/场景关联表是"先删后插"的覆盖语义，非平台身份下不做，
                    // 避免清空平台/他厂维护的共享标签
                } else {
                    rowIssues.add("该产品非本厂已报价产品，跳过更新共享信息，仅登记本厂报价");
                }
                createdNewRspu = false;
                log.debug("第 {} 行外部编码 {} 已存在，复用并更新已有 RSPU {}", rowIndex, groupKey, rspuId);
            } else {
                rspuId = excelProductWriter.createRspu(row, dictCache, rowIssues, defaultProductLevel, importCache,
                    expectAiTask && !factoryEntry, request.getDefaultFactoryCode(), sourceBatch);
                excelProductWriter.saveStylesAndScenes(rspuId, row, dictCache, rowIssues, importCache);
                createdNewRspu = true;
            }
        }
        // §9 Phase 4（Stop New Identity Write）：供应商源编码身份写入 supplier_product_ref
        // （新建/复用/同组行统一登记；provenance 记录 source_system 与 import batch）。
        // 同键已绑其他 RSPU 时 resolveOrCreate 抛 SourceCodeReusedException（§6.2），
        // 沿现有行级失败语义整行回滚并落失败明细，绝不自动改绑
        Long supplierRefId = registerSupplierProductRef(rspuId, row, request, sheet.batchId());
        // 创建 RSPU-工厂关联与变体（先建变体，模块行的规格示例图要挂到本行变体上）；
        // createdNewRspu 行（本次事务刚 insert 的 RSPU）走录入旁路入口，跳过对
        // "刚创建、尚无本厂 RSKU"的新 RSPU 必然误伤的 assertCanAccessRspu 校验
        VariantRskuOutcome variantRskuOutcome = excelSupplyWriter.createRspuFactoryMappingAndVariants(rspuId, input.dataRow(), row,
            input.priceColumns(), request, dictCache, input.importRowId(), rowIssues, defaultProductLevel, defaultMaterialCode,
            importCache, createdNewRspu,
            input.attemptRow() != null ? input.attemptRow().policy() : null);
        String variantId = variantRskuOutcome.firstVariantId();

        // 登记图片元数据（文件已在事务外写入对象存储）
        ImageRegistration productImageReg = excelRowImages.registerImages(rspuId, null, storedProductImages,
            prep.allowPrimary(), prep.strictPrimary(), importCache);
        excelRowImages.registerImages(rspuId, variantId, storedVariantImages, false, false, importCache);
        String primaryObjectKey = productImageReg != null ? productImageReg.primaryObjectKey() : null;
        boolean newPrimaryRegistered = productImageReg != null && productImageReg.newPrimaryRegistered();

        String taskId = null;
        // 仅当本行有新的主图入库时才允许创建 AI 识别任务：重导入（updateIfExists）行
        // 图片被 content_hash 查重跳过、主图复用库中值时不再重复烧识别调用（0.2 修复）；
        // 同组行仅在组内尚无 AI 任务时补建（主图后至的场景），避免重复识别
        if (!unified && newPrimaryRegistered) {
            boolean needTask = !prep.sameProduct() || !currentGroup.hasAiTask;
            if (needTask) {
                taskId = excelImageTasks.createAsyncTask(rspuId, primaryObjectKey, sheet.originalFilename(), rowIndex);
            }
        }

        // 复用已有 RSPU 且本行未建识别任务时，若 RSPU 仍卡在 processing（历史无图导入/
        // 任务丢失等），条件翻转 status 为 active，避免永久识别中；同组已有在途任务
        // （sameProduct 且组内已建任务）时不翻转，等组内任务识别完成后正常翻转。
        boolean groupTaskInflight = prep.sameProduct() && currentGroup != null && currentGroup.hasAiTask;
        if (!unified && !createdNewRspu && taskId == null && !groupTaskInflight) {
            int flipped = rspuMapper.update(null, new UpdateWrapper<RspuMaster>()
                .eq("rspu_id", rspuId)
                .eq("status", "processing")
                .set("status", "active")
                .set("updated_at", LocalDateTime.now()));
            if (flipped > 0) {
                log.info("第 {} 行未建识别任务，将卡在识别中的已有 RSPU {} 翻转为 active", rowIndex, rspuId);
            }
        }

        List<String> imageAssetIds = List.of(); // 目前 registerImages 未返回 ID 列表，后续可扩展
        List<String> imageHashes = new ArrayList<>();
        imageHashes.addAll(storedProductImages.stream().map(StoredImage::contentHash).filter(StringUtils::hasText).toList());
        imageHashes.addAll(storedVariantImages.stream().map(StoredImage::contentHash).filter(StringUtils::hasText).toList());

        List<String> reviewNotes = new ArrayList<>(variantRskuOutcome.materialNotes());
        if (unified) {
            rowIssues.removeIf(issue -> {
                if (!issue.startsWith("内嵌图片宽或高不足 ")) return false;
                reviewNotes.add("图片分辨率偏低，建议补充原图");
                return true;
            });
        }
        if (StringUtils.hasText(row.getSixDimWarning())) reviewNotes.add(row.getSixDimWarning());
        return RowResult.success(rspuId, variantId, variantRskuOutcome.rskuIds(), prep.imageCount(), imageAssetIds,
            taskId, groupKey, createdNewRspu, primaryObjectKey != null, rowIssues, imageHashes,
            variantRskuOutcome.variantCount(), variantRskuOutcome.quoteRejectedCount(),
            variantRskuOutcome.quotePolicyNotes(), List.copyOf(reviewNotes));
    }

    /**
     * §34.1（P0-F 消费侧强制）：同事务重读目标实体的 manual_override_fields，
     * 不使用 Preview 时缓存的过期标记覆盖并发人工修正；读取失败/无记录回退缓存值。
     */
    private String loadManualOverrideFields(String rspuId, RspuMaster cached) {
        try {
            RspuMaster fresh = rspuMapper.selectById(rspuId);
            if (fresh != null) {
                return fresh.getManualOverrideFields();
            }
        } catch (Exception e) {
            log.warn("重读 manual_override_fields 失败，回退缓存实体标记: rspuId={}", rspuId, e);
        }
        return cached.getManualOverrideFields();
    }

    /**
     * §9 Phase 4（Stop New Identity Write）：把本行供应商源编码身份写入
     * {@code supplier_product_ref}（经 {@link SupplierProductRefService#resolveOrCreate}）。
     *
     * <ul>
     *   <li>工厂上下文取请求级 {@code defaultFactoryCode}（与读路径身份解析同一口径，
     *       请求校验阶段已强制验真）；</li>
     *   <li>provenance：{@code source_system} 固定为 {@value #SOURCE_SYSTEM_EXCEL_AI_IMPORT}，
     *       {@code import_batch_id} 取本批次 ID；namespace 默认 default（§6.1）；</li>
     *   <li>同键同 RSPU 复用（重导入/同组模块行只刷新 provenance，不产生重复 ref）；</li>
     *   <li>同键已绑其他 RSPU：{@link com.rsdp.exception.SourceCodeReusedException}
     *       向上传播 → 行事务回滚 → 行级失败（§6.2，绝不自动改绑）；</li>
     *   <li>行无源编码或无工厂上下文时不建立身份（§6 身份键含 factory_code），
     *       本行仅停写 external_code，不阻断导入。</li>
     * </ul>
     * @return 登记/复用的 supplier_product_ref 主键；行无源编码或无工厂上下文时为 null
     */
    private Long registerSupplierProductRef(String rspuId, ProductImportRow row,
                                            ExcelAiMappingRequest request, String batchId) {
        String sourceCode = ExcelRowFields.trim(row.getExternalCode());
        String factoryCode = request != null && StringUtils.hasText(request.getDefaultFactoryCode())
            ? request.getDefaultFactoryCode().trim() : null;
        if (!StringUtils.hasText(sourceCode) || factoryCode == null) {
            log.debug("本行不建立 Supplier Ref（源编码或工厂上下文缺失），rspuId={}", rspuId);
            return null;
        }
        var ref = supplierProductRefService.resolveOrCreate(new SupplierProductRefService.ResolveCommand(
            rspuId, factoryCode, null, SOURCE_SYSTEM_EXCEL_AI_IMPORT, sourceCode,
            ExcelRowFields.trim(row.getProductName()), batchId));
        return ref != null ? ref.getRefId() : null;
    }

    record RowResult(String rspuId, String variantId, List<String> rskuIds,
                             Integer imageCount, List<String> imageAssetIds,
                              String taskId, boolean skipped, String skipReason,
                              String groupKey, boolean createdNewRspu, boolean primaryImageSaved,
                              List<String> issues, List<String> imageHashes,
                              int variantCount, int quoteRejectedCount, List<String> quotePolicyNotes,
                              List<String> reviewNotes) {

        static RowResult success(String rspuId, String variantId, List<String> rskuIds,
                                 Integer imageCount, List<String> imageAssetIds, String taskId,
                                 String groupKey, boolean createdNewRspu, boolean primaryImageSaved,
                                 List<String> issues, List<String> imageHashes) {
            return new RowResult(rspuId, variantId, rskuIds, imageCount, imageAssetIds, taskId, false, null,
                groupKey, createdNewRspu, primaryImageSaved, issues, imageHashes, 0, 0, List.of(), List.of());
        }

        static RowResult success(String rspuId, String variantId, List<String> rskuIds,
                                 Integer imageCount, List<String> imageAssetIds, String taskId,
                                 String groupKey, boolean createdNewRspu, boolean primaryImageSaved,
                                 List<String> issues, List<String> imageHashes,
                                 int variantCount, int quoteRejectedCount, List<String> quotePolicyNotes,
                                 List<String> reviewNotes) {
            return new RowResult(rspuId, variantId, rskuIds, imageCount, imageAssetIds, taskId, false, null,
                groupKey, createdNewRspu, primaryImageSaved, issues, imageHashes,
                variantCount, quoteRejectedCount, quotePolicyNotes, reviewNotes);
        }

        static RowResult skipped(String reason) {
            return new RowResult(null, null, null, 0, null, null, true, reason, null, false, false, null,
                List.of(), 0, 0, List.of(), List.of());
        }
    }

    /**
     * 导入循环内维护的「当前产品组」状态：同型号（合并单元格语义）的连续模块行
     * 归入同一 RSPU，组内共享主图与 AI 识别任务。
     */
    static class ProductGroup {
        String externalCode;
        String rspuId;
        boolean hasPrimaryImage;
        boolean hasAiTask;
        /** 已为本产品组写入对象存储的图片内容哈希，避免跨行锚定的同一张图重复存储/登记。 */
        final Set<String> storedImageHashes = new HashSet<>();
    }
}
