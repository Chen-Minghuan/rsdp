package com.rsdp.service;

import com.alibaba.excel.EasyExcel;
import com.alibaba.excel.context.AnalysisContext;
import com.alibaba.excel.read.listener.ReadListener;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.beans.BeanUtils;
import com.rsdp.dto.excel.ProductImportRow;
import com.rsdp.dto.request.CategoryMode;
import com.rsdp.dto.request.ExcelAiCategoryRevisionRequest;
import com.rsdp.dto.request.ExcelAiClassifyCategoriesRequest;
import com.rsdp.dto.request.ExcelAiMappingRequest;
import com.rsdp.dto.request.PreviewEdit;
import com.rsdp.dto.request.PriceColumnSelection;
import com.rsdp.dto.request.RspuFactoryMappingRequest;
import com.rsdp.dto.request.RskuCreateRequest;
import com.rsdp.dto.request.RspuVariantCreateRequest;
import com.rsdp.config.ExcelAiStandardFields;
import com.rsdp.dto.response.ExcelAiImportFailure;
import com.rsdp.dto.response.ExcelAiImportResult;
import com.rsdp.dto.response.ExcelAiImportStatusResponse;
import com.rsdp.dto.response.ExcelAiImportSubmitResult;
import com.rsdp.dto.response.ExcelAiMappingResponse;
import com.rsdp.dto.response.ImageColumnHint;
import com.rsdp.dto.response.ExcelAiPreviewDataResponse;
import com.rsdp.dto.response.PreviewDataGroup;
import com.rsdp.dto.response.PreviewDataRow;
import com.rsdp.dto.response.PreviewDataVariant;
import com.rsdp.dto.response.CategoryMappingItem;
import com.rsdp.dto.response.ExcelAiCategoryRevisionResponse;
import com.rsdp.dto.response.ExcelAiClassifyCategoriesResponse;
import com.rsdp.dto.response.ExcelSheetInfo;
import com.rsdp.dto.response.PriceColumnInfo;
import com.rsdp.dto.response.UnmappedColumnInfo;
import com.rsdp.entity.AsyncTask;
import com.rsdp.entity.CategoryDict;
import com.rsdp.entity.ExcelImportAttempt;
import com.rsdp.entity.ExcelImportAttemptItem;
import com.rsdp.entity.ExcelImportBatch;
import com.rsdp.entity.ExcelImportMappingTemplate;
import com.rsdp.entity.ExcelImportPreviewRevision;
import com.rsdp.entity.ExcelImportProductGroup;
import com.rsdp.entity.ExcelImportRow;
import com.rsdp.entity.FactoryLeadTimeRule;
import com.rsdp.entity.FactoryMaster;
import com.rsdp.entity.ImageAssets;
import com.rsdp.entity.RspuMaster;
import com.rsdp.entity.RspuScene;
import com.rsdp.entity.RspuStyle;
import com.rsdp.entity.RspuVariant;
import com.rsdp.entity.SysUser;
import com.rsdp.exception.AttemptLeaseLostException;
import com.rsdp.exception.BusinessException;
import com.rsdp.exception.ExternalServiceException;
import com.rsdp.exception.ForbiddenException;
import com.rsdp.exception.PreviewRevisionConflictException;
import com.rsdp.mapper.AsyncTaskMapper;
import com.rsdp.mapper.FactoryMasterMapper;
import com.rsdp.mapper.ExcelImportBatchMapper;
import com.rsdp.mapper.ExcelImportMappingTemplateMapper;
import com.rsdp.mapper.ImageAssetsMapper;
import com.rsdp.mapper.RspuMapper;
import com.rsdp.mapper.RspuSceneMapper;
import com.rsdp.mapper.RspuStyleMapper;
import com.rsdp.mapper.RspuVariantMapper;
import com.rsdp.mapper.VariantCodeMapper;
import com.rsdp.security.SecurityOperatorContext;
import com.rsdp.security.Permissions;
import com.rsdp.security.SecurityUser;
import com.rsdp.security.datascope.DataScope;
import com.rsdp.security.datascope.DataScopeHelper;
import com.rsdp.service.storage.StorageService;
import com.rsdp.supplychain.hash.SnapshotHasher;
import com.rsdp.supplychain.hash.SnapshotTargetKeys;
import com.rsdp.supplychain.hash.VariantFingerprints;
import com.rsdp.supplychain.policy.ImportPolicy;
import com.rsdp.supplychain.policy.ImportPolicyMaterializer;
import com.rsdp.supplychain.rsku.QuoteTargetAggregator;
import com.rsdp.supplychain.rsku.SupplierConfigurationKeys;
import com.rsdp.util.ContentHashes;
import com.rsdp.util.PriceBands;
import com.rsdp.util.CategoryPaths;
import com.rsdp.util.ConstraintViolations;
import com.rsdp.util.DictNormalizes;
import com.rsdp.util.ExcelFileValidator;
import com.rsdp.util.ExcelHeaderNormalizer;
import com.rsdp.util.ExcelImageExtractor;
import com.rsdp.util.ImageDimensions;
import com.rsdp.util.ImageUrlDownloads;
import com.rsdp.util.ImageUrlValidator;
import com.rsdp.util.SizeSpecParser;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.openxml4j.opc.OPCPackage;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.ClientAnchor;
import org.apache.poi.ss.usermodel.Drawing;
import org.apache.poi.ss.usermodel.Picture;
import org.apache.poi.ss.usermodel.Shape;
import org.apache.poi.ss.usermodel.ShapeContainer;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.util.XMLHelper;
import org.apache.poi.xssf.eventusermodel.XSSFReader;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.NoTransactionException;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.DefaultTransactionDefinition;
import org.springframework.transaction.interceptor.TransactionAspectSupport;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;
import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.XMLReader;
import org.xml.sax.helpers.DefaultHandler;

import java.awt.Image;
import javax.imageio.ImageIO;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.awt.image.BufferedImage;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Objects;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLConnection;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import jakarta.annotation.PostConstruct;

import com.rsdp.util.IdGenerator;

/**
 * Excel AI 辅助导入服务。
 *
 * <p>支持非标准表头的 Excel 产品目录：AI 自动识别字段映射，
 * 支持图片 URL 与 Excel 内嵌图片，每行生成一个 RSPU + 默认变体 + 异步 AI 识别任务。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ExcelAiImportService {

    private static final int MAX_ROWS = 3000;
    private static final long MAX_FILE_SIZE = 500 * 1024 * 1024; // 500 MB
    private static final int PREVIEW_ROW_COUNT = 5;
    private static final int MAX_CATEGORY_SUGGESTIONS = 50;
    /** MIXED 逐行品类分类单次 AI 调用承载的最大逻辑产品数（控制 prompt 长度与超时风险） */
    private static final int CATEGORY_CLASSIFY_CHUNK_SIZE = 20;
    /** 预览阶段懒加载缩略图的原图临时缓存目录前缀 */
    private static final String PREVIEW_IMAGE_CACHE_DIR = "rsdp-preview-images";
    /**
     * Excel 行归一规则集版本（P0-B2，v3.3 §47.1.6）：写入 Snapshot 的 normalizer_version，
     * 归一/分组规则（forward-fill、逻辑产品边界等）变更时必须升级，不得静默改变历史 Hash。
     */
    public static final String EXCEL_NORMALIZER_VERSION = "excel-normalizer/2";
    /** mapping_hash 协议版本（§47.1.4）：column mapping + 用户确认品类映射。 */
    private static final int MAPPING_HASH_VERSION = 1;
    /** 数据清洗页用户上传的临时图片存储前缀（导入成功后应清理） */
    private static final String PREVIEW_UPLOAD_IMAGE_PREFIX = "preview-images";
    /** 标题行扫描上限：公司标题行一般不超过 10 行 */
    private static final int MAX_TITLE_SCAN_ROWS = 10;
    /** 真表头行关键词密度阈值：含 ≥2 个表头关键词的行视为表头行 */
    private static final int HEADER_KEYWORD_THRESHOLD = 2;
    /** 价格列角色：出厂价（建变体 + RSKU） */
    private static final String PRICE_ROLE_FACTORY = "factory";
    /** 历史客户端提交的销售价角色，兼容接收并跳过。 */
    private static final String PRICE_ROLE_SALES = "sales";
    private static final String PRICE_ROLE_REVIEW = "review";
    private static final String PRICE_ROLE_NONE = "none";
    /** 批次导入异步任务类型（async_task.task_type，阶段 3.2 confirm 异步化） */
    public static final String TASK_TYPE_EXCEL_IMPORT = "excel_import";
    /** Supplier Ref provenance：本链路的 source_system 标记（§6，只作 provenance 不参与 Identity） */
    private static final String SOURCE_SYSTEM_EXCEL_AI_IMPORT = "excel-ai-import";

    /**
     * 启动时清理超过 2 小时的预览图片临时缓存，避免磁盘堆积。
     */
    @PostConstruct
    public void cleanStalePreviewImageCache() {
        try {
            Path baseDir = Paths.get(System.getProperty("java.io.tmpdir"), PREVIEW_IMAGE_CACHE_DIR);
            if (!Files.exists(baseDir)) {
                return;
            }
            long cutoff = System.currentTimeMillis() - 2 * 60 * 60 * 1000L;
            try (var stream = Files.list(baseDir)) {
                stream.forEach(dir -> {
                    try {
                        if (Files.isDirectory(dir) && Files.getLastModifiedTime(dir).toMillis() < cutoff) {
                            deleteDirectory(dir);
                        }
                    } catch (Exception e) {
                        log.warn("清理预览图片缓存目录失败: {}", dir, e);
                    }
                });
            }
        } catch (Exception e) {
            log.warn("启动清理预览图片缓存失败", e);
        }
    }

    private void deleteDirectory(Path dir) throws IOException {
        try (var stream = Files.walk(dir)) {
            stream.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.delete(path);
                } catch (Exception e) {
                    log.warn("删除缓存文件失败: {}", path, e);
                }
            });
        }
    }

    private static final String MAPPING_SYSTEM_PROMPT = """
        你是家具产品目录结构化专家。用户上传的是工厂报价单 Excel，表头可能包含中英双语、括号单位、多行父子表头。
        我会先对表头做清洗：去掉英文备注、括号及单位、合并多行表头。你收到的表头已经是清洗后的版本。

        标准字段列表及常见中文表头同义词：
        - categoryCode（品类码，如 FS/SF/DT/BS/OF；对应：品类、分类、产品类别）
        - externalCode（外部编码/型号；对应：型号、编码、编号、ITEM NO）
        - productName（产品名称；对应：品名、名称、产品名称、DESCRIPTION）
        - positioningLabel（风格，如中古风/意式/奶油风；对应：风格、定位标签、STYLE）
        - colorPrimaryName（主色；对应：颜色、主色、COLOR、色系）
        - materialTags（材质标签，多个用逗号分隔；对应：材质、材质说明、面料、布料、皮质、MATERIAL）
        - sceneTags（场景，多个用逗号分隔；对应：场景、空间、SCENE、ROOM）
        - productLevel（产品等级，如 S/A/B/C；对应：等级、产品等级、LEVEL、GRADE）
        - warrantyYears（保修年限，数字；对应：保修、保修年限、WARRANTY）
        - referencePriceBand（价格带 low/mid/high；对应：价格带、参考价格带、PRICE、价格）
        - productTypeCode（二级品类编码或名称，只读取明确的二级品类列，不从商品名推断）
        - sixDimTags（六维标签 JSON；对应：六维标签、标签、TAGS）
        - keySpecs（关键规格 JSON；对应：规格、关键规格、SPEC、参数）
        - primaryImageUrl（主图 URL；对应：主图、图片、IMAGE、产品图样）
        - detailImageUrls（详情图 URLs，多个用逗号分隔；对应：详情图、附图、DETAIL IMAGES）
        - variantDisplayName（变体显示名称；对应：变体、规格/模块、Modular Components、变体名称）
        - sizeCode（尺寸码，仅限字典码 S/M/L/SINGLE/DOUBLE/TRIPLE；对应：尺寸码、尺码、SIZE CODE。注意：W*D*H 形式的尺寸数值不是尺寸码，必须映射为 dimensions）
        - colorCode（颜色码，仅限字典码；对应：颜色码、COLOR CODE。颜色名称请映射 colorPrimaryName）
        - materialCode（材质码，仅限字典码如 WO/PE/FA；对应：材质码、面料码、MATERIAL CODE。材质名称/说明请映射 materialTags）
        - dimensions（尺寸文字，如 800*900*1000mm；对应：尺寸、产品尺寸、规格（数值尺寸）、SIZE CM、DIMENSIONS）。包装、外箱、体积、产品尺寸图不得映射为 dimensions。
        - leadTimeDays（交期天数，数字，单位天；对应：交期、货期、生产周期、交货期、PRODUCTION CYCLE、LEAD TIME）
        - description（长文本描述/配置说明原文，原样保留不加工；对应：材质解析、材质说明、功能配置、配置说明、配置、说明、产品说明、DISPOSE）
        - quantity（数量/件数，仅限单元格为数字时；对应：数量、件数、qty、quantity。当「备注」列单元格为纯数字时映射为 quantity，文本备注仍映射为 description）

        复合表头处理规则：
        - 「型号品名」这类同时包含型号和名称的列，请映射为 "externalCode,productName"（用英文逗号分隔）。
        - 「规格/模块」映射为 variantDisplayName。
        - 「产品尺寸」及明确为成品外廓的 W*D*H 数值尺寸列映射为 dimensions，严禁映射为 sizeCode。

        价格列处理规则（非常重要）：
        - 工作簿由用户事先整理。只导入含税出厂金额，销售、零售或未税金额跳过。
        - 清洗后的表头可能是「价格-A级布」「价格-AA级布」「价格-S级布」「价格-半皮」等父子表头。
        - 每一列价格都对应一个材质版本的变体，请把这种列映射为特殊字段："__PRICE__:材质名"。
        - 例如：「价格-A级布」→ "__PRICE__:A级布"；「价格-半皮」→ "__PRICE__:半皮"。
        - 不要把价格列映射为 referencePriceBand。

        无需映射的列：
        - 产品图样/PICTURE/图片/IMAGE 等含图片列：value 填 null，系统会自动提取内嵌图片。

        输出 JSON：
        {
          "mapping": {"清洗后表头1": "标准字段", "清洗后表头2": "标准字段"},
          "categoryGuess": "FS",
          "notes": "说明"
        }
        约束：
        - 只能使用上面列出的标准字段作为 value；复合映射用英文逗号分隔多个字段。
        - 无法映射或无需映射的表头 value 填 null。
        - 不要输出任何其他文字。
        """;

    private final ExcelImportBatchMapper batchMapper;
    private final ExcelImportMappingTemplateMapper mappingTemplateMapper;
    private final VisionService visionService;
    private final RspuMapper rspuMapper;
    private final RspuStyleMapper rspuStyleMapper;
    private final RspuSceneMapper rspuSceneMapper;
    private final RspuVariantMapper rspuVariantMapper;
    private final RspuVariantService rspuVariantService;
    private final RskuService rskuService;
    private final ImageAssetsMapper imageAssetsMapper;
    private final AsyncTaskMapper asyncTaskMapper;
    private final AsyncTaskProcessor asyncTaskProcessor;
    private final StorageService storageService;
    private final DictService dictService;
    private final SixDimSelectionService sixDimSelectionService;
    private final KnowledgeProductTypeService productTypes;
    private final AuditLogService auditLogService;
    private final RspuAssociationHelper associationHelper;
    private final VariantCodeMapper variantCodeMapper;
    private final ObjectMapper objectMapper;
    private final PlatformTransactionManager transactionManager;
    private final RspuFactoryMappingService rspuFactoryMappingService;
    private final FactoryLeadTimeRuleService factoryLeadTimeRuleService;
    private final ExcelImportRowService excelImportRowService;
    private final DictResolverService dictResolverService;
    private final DictAliasService dictAliasService;
    private final DictUnresolvedService dictUnresolvedService;
    private final RspuPriceSummaryService rspuPriceSummaryService;
    private final DataScopeHelper dataScopeHelper;
    private final RspuCodeService rspuCodeService;
    private final FactoryMasterMapper factoryMasterMapper;
    private final com.rsdp.mapper.SysUserMapper sysUserMapper;
    private final UserRoleService userRoleService;
    private final PermissionService permissionService;
    private final com.rsdp.security.datascope.DataScopeContext dataScopeContext;
    private final SupplierIdentityResolutionService supplierIdentityResolutionService;
    private final SupplierProductRefService supplierProductRefService;
    private final ExcelImportPreviewSnapshotService previewSnapshotService;
    /** P0-E 字段级血缘写入（§40/§41）：行事务内同事务追加，失败随行回滚。 */
    /** P0-F Import Attempt 执行内核（§48-§50）：Replay-first / Lease / AttemptItem 终态 / outcome 汇总。 */
    private final ExcelImportAttemptService attemptService;

    @Value("${rsdp.import.allowed-image-hosts:}")
    private Set<String> allowedImageHosts = Set.of();

    @Value("${rsdp.excel-import.max-total-image-mb:500}")
    private int maxTotalImageMb = 500;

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
     * 仅批次记录的 DB 写入（{@link #saveBatch}）使用编程式事务。</p>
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

    // 同结构的重复页眉仍在原任务内。改变列用途时保留物理行号，单独确定映射和价格角色。
    List<List<IndexedRow>> entrySections(List<IndexedRow> rows) {
        rows = normalizeModelHeaders(rows);
        var values = valuesOf(rows);
        var layout = detectHeaderLayout(values);
        var result = new ArrayList<List<IndexedRow>>();
        int start = 0;
        var headers = sectionHeaders(values,layout);
        for (int i=layout.dataStartIndex(); i+1<rows.size(); i++) {
            var cells = values.get(i);
            if (!cells.values().stream().filter(Objects::nonNull).map(ExcelHeaderNormalizer::clean)
                    .anyMatch(v -> v.matches("(产品|商品|工厂)?(型号|货号|品名|编码|产品名称|商品名称|款号)"))) continue;
            if (ExcelHeaderNormalizer.countHeaderKeywordHits(cells)<HEADER_KEYWORD_THRESHOLD
                    && !isRepeatedHeaderRow(convertRowToKeyMap(cells,headers))) continue;
            var tail = values.subList(i,values.size());
            var next = detectHeaderLayout(tail);
            if (next.headerStartIndex()!=0 || next.dataStartIndex()>=tail.size()) continue;
            var current = sectionHeaders(tail,next);
            if (!current.equals(headers)) {
                result.add(rows.subList(start,i));
                start=i;
                headers=current;
            }
            i+=next.headerRowCount()-1;
        }
        result.add(rows.subList(start,rows.size()));
        // 相同列定义的非连续区段只需要核对一次。保留各段重复表头，隔开向下填充及型号分组。
        var grouped = new LinkedHashMap<Map<Integer,String>,List<IndexedRow>>();
        for (var part : result) {
            var partValues = valuesOf(part);
            var sectionLayout = detectHeaderLayout(partValues);
            var signature = sectionHeaders(partValues,sectionLayout);
            grouped.computeIfAbsent(signature,k -> new ArrayList<>()).addAll(part);
        }
        return new ArrayList<>(grouped.values());
    }

    // 有些报价块把型号写在“名称 / 尺寸 / 材质”小表头首格，下面为空。
    // 只在下一行首列空白、有明确阿拉伯数字型号和结构列时移动型号，不碰价格与图片坐标。
    private List<IndexedRow> normalizeModelHeaders(List<IndexedRow> input) {
        var rows = new ArrayList<>(input);
        for (int i=0; i+1<rows.size(); i++) {
            var head=rows.get(i);
            var cells=head.values();
            String code=trim(cells.get(0));
            if (!StringUtils.hasText(code) || code.length()>64 || !code.matches(".*[0-9].*")
                    || !"名称".equals(trim(cells.get(1))) || !StringUtils.hasText(cells.get(2))
                    || !cells.get(2).contains("长") || !cells.get(2).contains("宽")
                    || !cells.containsValue("材质") || StringUtils.hasText(rows.get(i+1).values().get(0))) continue;
            var title=new LinkedHashMap<>(cells);
            title.put(0,"型号");
            title.put(2,"尺寸-"+cells.get(2));
            int materialColumn = cells.entrySet().stream().filter(e -> "材质".equals(e.getValue()))
                .mapToInt(Map.Entry::getKey).min().orElse(3);
            for (int c=3;c<materialColumn;c++) {
                if (StringUtils.hasText(cells.get(c)) && !cells.get(c).contains("价"))
                    title.put(c,"价格-"+cells.get(c));
            }
            rows.set(i,new IndexedRow(head.physicalRowIndex(),title,head.formulas()));
            var next=rows.get(i+1);
            var first=new LinkedHashMap<>(next.values());
            first.put(0,code);
            rows.set(i+1,new IndexedRow(next.physicalRowIndex(),first,next.formulas()));
        }
        return rows;
    }

    private Map<Integer,String> sectionHeaders(List<Map<Integer,String>> rows,HeaderLayout layout) {
        var headers = new LinkedHashMap<>(ExcelHeaderNormalizer.mergeHeaderRows(layout.mergeSubHeader()
            ? rows.subList(layout.headerStartIndex(),layout.dataStartIndex()) : List.of(rows.get(layout.headerStartIndex()))));
        headers.values().removeIf(v -> !StringUtils.hasText(v));
        return headers;
    }

    ExcelAiMappingResponse previewMapping(MultipartFile file, int sheetIndex, boolean entryTask, int sectionIndex) {
        validateFile(file);

        return previewWorkbook(readFileBytes(file), file.getOriginalFilename(), sheetIndex, entryTask, sectionIndex);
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
        return previewWorkbook(bytes, batch.getFileName(), sheetIndex, true, sectionIndex);
    }

    private ExcelAiMappingResponse previewWorkbook(byte[] fileBytes, String fileName, int sheetIndex,
                                                    boolean entryTask, int sectionIndex) {
        List<ExcelSheetInfo> sheets = listSheets(fileBytes, fileName);
        if (sheetIndex < 0 || sheetIndex >= sheets.size()) {
            throw new BusinessException("工作表不存在: sheetIndex=" + sheetIndex);
        }
        List<IndexedRow> rawRows = parseExcelRaw(fileBytes, sheetIndex);
        if (rawRows.isEmpty()) {
            throw new BusinessException("Excel 文件为空");
        }

        var workbookValues = valuesOf(rawRows);
        var sections = entryTask ? entrySections(rawRows) : List.of(rawRows);
        if (sectionIndex<0 || sectionIndex>=sections.size()) throw new BusinessException("工作表区段不存在");
        rawRows = sections.get(sectionIndex);
        // 定位真表头行（跳过公司标题行），识别单行/双行表头与英文对照副表头行
        List<Map<Integer, String>> rawValues = valuesOf(rawRows);
        HeaderLayout headerLayout = detectHeaderLayout(rawValues);
        // 数据行数上限按实际表头行数判断，不再写死单行表头（P2-5 off-by-one）
        if (rawRows.size() - headerLayout.dataStartIndex() > MAX_ROWS) {
            throw new BusinessException("单次导入不能超过 " + MAX_ROWS + " 行数据");
        }
        List<Map<Integer, String>> headerRows = headerLayout.mergeSubHeader()
            ? rawValues.subList(headerLayout.headerStartIndex(), headerLayout.dataStartIndex())
            : List.of(rawValues.get(headerLayout.headerStartIndex()));
        List<Map<Integer, String>> dataRows = rawValues.subList(headerLayout.dataStartIndex(), rawRows.size());
        List<Integer> dataRowPhysicalIndexes = rawRows.subList(headerLayout.dataStartIndex(), rawRows.size())
            .stream().map(IndexedRow::physicalRowIndex).toList();

        // 同名表头自动加消歧后缀（如两个「价格」→「价格」「价格#2」），
        // 避免以表头为 key 时同名列互相覆盖、前一列数据静默丢失（P2-11）
        Map<Integer, String> mergedHeaders = ExcelHeaderNormalizer.disambiguateDuplicateHeaders(
            completeUnlabeledHeaders(ExcelHeaderNormalizer.mergeHeaderRows(headerRows), dataRows));
        if (entryTask && mergedHeaders.values().stream().anyMatch(h -> h!=null && h.startsWith("__")))
            throw new BusinessException("表头使用了保留前缀，请调整以双下划线开头的列");
        Map<Integer, String> cleanHeaders = new LinkedHashMap<>();
        for (Map.Entry<Integer, String> entry : mergedHeaders.entrySet()) {
            cleanHeaders.put(entry.getKey(), ExcelHeaderNormalizer.clean(entry.getValue()));
        }

        // 标准模板直导（V26）：表头指纹命中已保存的映射模板时跳过 AI 识别，
        // 直接使用模板固化的字段映射与价格列角色（模板在确认导入时由用户勾选保存）
        String headerSignature = computeHeaderSignature(mergedHeaders);
        ExcelImportMappingTemplate mappingTemplate = findMappingTemplate(headerSignature);
        AiMappingResult mappingResult;
        if (mappingTemplate != null) {
            mappingResult = mappingResultFromTemplate(mappingTemplate);
        } else {
            String headersText = buildHeadersText(cleanHeaders);
            String previewText = buildPreviewText(mergedHeaders, dataRows);
            String imageHint = "如果 Excel 包含内嵌图片，主图无需映射，系统会自动将每行第一个内嵌图片作为主图。";

            String aiResponse = entryTask ? null : visionService.chatText(MAPPING_SYSTEM_PROMPT,
                "表头：\n" + headersText + "\n\n样例数据（前 " + Math.min(dataRows.size(), PREVIEW_ROW_COUNT) + " 行）：\n"
                    + previewText + "\n\n" + imageHint);

            mappingResult = entryTask ? new AiMappingResult() : parseMappingResponse(aiResponse);
            if (entryTask) mappingResult.mapping = Map.of();
            ProcessedMapping processed = postProcessMapping(mappingResult.mapping, cleanHeaders, mergedHeaders);
            mappingResult.mapping = processed.mapping();
            mappingResult.priceColumns = processed.priceColumns();
            inferSplitModuleColumn(mappingResult.mapping, mergedHeaders, dataRows);
        }
        refineProductColumnMappings(mappingResult.mapping, cleanHeaders, mergedHeaders, dataRows);

        // 首次上传按批次命名原件，后续切换表或区段复用原件，独立记录预览版本。
        String batchId = IdGenerator.batchId();
        if (entryTask) {
            mappingResult.entry = true;
            mappingResult.mapping=new LinkedHashMap<>(mappingResult.mapping);
            for (var h:mergedHeaders.values()) {
                String cleaned=h.replaceAll("\\s+","");
                if (cleaned.startsWith("配置")) mappingResult.mapping.putIfAbsent(h,"description");
                if (cleaned.startsWith("类别")) mappingResult.mapping.putIfAbsent(h,"categoryCode");
            }
            mappingResult.priceColumns=mappingResult.priceColumns==null?new ArrayList<>():new ArrayList<>(mappingResult.priceColumns);
            for (var cell:mergedHeaders.entrySet()) {
                String header=cell.getValue();
                if (header.matches(".*(另行报价|另询|另议).*")) {
                    mappingResult.mapping.remove(header);
                    mappingResult.priceColumns.removeIf(col->header.equals(col.getHeader()));
                    continue;
                }
                if (mappingResult.priceColumns.stream().anyMatch(col->header.equals(col.getHeader()))) continue;
                if (PRICE_ROLE_NONE.equals(resolvePriceRole(header))) continue;
                var values=dataRows.stream().map(row->row.get(cell.getKey())).filter(StringUtils::hasText).toList();
                String grade=entryGradeHeader(header,values);
                if (grade==null) continue;
                mappingResult.mapping.remove(header);
                var column=new PriceColumnInfo();
                column.setHeader(header);
                column.setMaterialName(grade);
                column.setSuggestedField("__PRICE__:"+grade);
                column.setRole(PRICE_ROLE_FACTORY);
                mappingResult.priceColumns.add(column);
            }
            var priceCandidates=mappingResult.priceColumns.stream().filter(c -> !PRICE_ROLE_NONE.equals(c.getRole())).toList();
            for (var column:priceCandidates) {
                if (!PRICE_ROLE_REVIEW.equals(column.getRole())) continue;
                String header=column.getHeader().replaceAll("\\s+","");
                if ((priceCandidates.size()==1 && header.matches("(?i).*(价格|单价|报价|price).*"))
                        || header.matches(".*(级布|级皮|全皮|半皮|进口布|面料|布艺|真皮).*"))
                    column.setRole(PRICE_ROLE_FACTORY);
            }
            mappingResult.rawRows = rawRows.subList(headerLayout.dataStartIndex(), rawRows.size());
            mappingResult.fileHash = ContentHashes.sha256Hex(fileBytes);
            mappingResult.factory = EntryFactoryMatcher.match(workbookValues, detectHeaderLayout(workbookValues).headerStartIndex(),
                factoryMasterMapper.selectList(null));
            if (mappingResult.factory!=null) checkEntryFactory(mappingResult.factory);
        }
        ExcelImportBatch batch = saveBatch(batchId, fileName, fileBytes, mappingResult,
            mergedHeaders, dataRows, dataRowPhysicalIndexes, sheetIndex,
            repeatedPreambleValues(rawValues, headerLayout, mergedHeaders), headerSignature);

        // P0-B2（v3.3 §4.1/§46）：预览即生成首版 immutable Snapshot（revision=1，尚无品类策略），
        // 后续 mode/categoryHint/candidates/rowCategorySelections 的修改经编辑命令推进 Revision
        ExcelImportPreviewRevision firstRevision = createInitialPreviewRevision(batch, mappingResult.mapping,
            sheets.get(sheetIndex).getName());

        // 内嵌图片列提示（2026-11-05）：扫描图片锚点列（只读锚点不读图，代价低），
        // 录入人在映射页即可知"该列图片自动提取、无需映射"
        List<ImageColumnHint> imageColumnHints = scanImageColumnHints(fileBytes, sheetIndex, mergedHeaders);
        ExcelAiMappingResponse response = buildMappingResponse(batch, mergedHeaders, mappingResult);
        response.setImageColumnHints(imageColumnHints);
        response.setTemplateHit(mappingTemplate != null);
        response.setTemplateName(mappingTemplate != null ? mappingTemplate.getTemplateName() : null);
        response.setPreviewRevision(firstRevision != null ? firstRevision.getPreviewRevision() : null);
        response.setSheetIndex(sheetIndex);
        response.setSheets(sheets);
        // 品类中文名映射建议：字典/别名命中 + AI 批量归一（用户确认后写回别名库自学习）；
        // 工作表名作为品类线索注入（无品类列的多 Sheet 文件常按品类分 sheet）
        response.setEntryTask(entryTask);
        response.setReusableWorkbook(entryTask);
        if (entryTask) {
            response.setSectionIndex(sectionIndex);
            response.setSections(sections.stream().map(part -> new ExcelAiMappingResponse.Section(
                part.get(detectHeaderLayout(valuesOf(part)).headerStartIndex()).physicalRowIndex()+1,
                part.getLast().physicalRowIndex()+1,part.size())).toList());
        }
        response.setSuggestedFactoryCode(mappingResult.factory);
        if (!entryTask) response.setCategoryMappings(suggestCategoryMappings(mappingResult.mapping, mergedHeaders, dataRows,
            sheets.get(sheetIndex).getName()));
        return response;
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
        ExcelImportBatch batch = batchMapper.selectById(request.getBatchId());
        if (batch == null) {
            throw new BusinessException("导入批次不存在: " + request.getBatchId());
        }
        if ("entry_deleted".equals(batch.getStatus())) throw new BusinessException(404,"录入记录已删除");
        if ("entry_draft".equals(batch.getStatus())) throw new BusinessException("请通过录入任务确认清单");
        if (StringUtils.hasText(batch.getOfficeActorId())) {
            throw new com.rsdp.exception.ForbiddenException("旧 Office 批次仅可查询，请在 RSDP 重新预览原表");
        }
        if (request.getExpectedRevision() != null && request.getCategoryMode() == null) {
            throw new BusinessException("确认预览版本时必须指定导入方式");
        }
        if (SecurityOperatorContext.isCurrentUserFactoryAdmin() && !SecurityOperatorContext.isPlatformStaff()) {
            List<String> factories = dataScopeContext.currentFactoryCodes();
            if (!StringUtils.hasText(request.getDefaultFactoryCode()) && factories.size() == 1) {
                request.setDefaultFactoryCode(factories.getFirst());
            }
            if (!StringUtils.hasText(request.getDefaultFactoryCode()) || request.getCategoryMode() == null
                || request.getExpectedRevision() == null) {
                throw new BusinessException("请确认本次导入的工厂和预览版本");
            }
        }
        // 能在抢占前完成的前置校验全部前置：校验失败不应把批次推进 importing（P1-1）
        Map<String, String> mapping = sanitizeMapping(request.getMapping());
        if (mapping == null || mapping.isEmpty()) {
            throw new BusinessException("字段映射不能为空");
        }
        // 出厂价价格列生成 RSKU 必须依赖默认工厂编码；静默跳过会导致「空心成功」（RSPU+变体建成却无报价）
        List<PriceColumnInfo> priceColumns = loadPriceColumns(batch);
        List<PriceColumnInfo> selectedPriceColumns = resolveSelectedPriceColumns(priceColumns, request);
        boolean hasFactoryPriceColumn = !selectedPriceColumns.isEmpty();
        if (hasFactoryPriceColumn && !StringUtils.hasText(request.getDefaultFactoryCode())) {
            throw new BusinessException("存在出厂价价格列，必须填写默认工厂编码");
        }
        // 默认工厂编码必须真实存在：填错（如 TESE/TEST 笔误）会在行内映射创建时逐行失败且报错被事务掩盖，
        // 批次级前置校验直接给出可读提示
        String defaultFactoryCode = StringUtils.hasText(request.getDefaultFactoryCode())
            ? request.getDefaultFactoryCode().trim() : null;
        if (defaultFactoryCode != null && factoryMasterMapper.selectById(defaultFactoryCode) == null) {
            throw new BusinessException("默认工厂编码不存在: " + defaultFactoryCode
                + "，请检查是否填写错误（可在工厂管理中查看已有工厂编码）");
        }
        if (defaultFactoryCode != null && !dataScopeHelper.canAccessFactory(defaultFactoryCode)) {
            throw new BusinessException("无权使用该工厂: " + defaultFactoryCode);
        }
        request.setDefaultFactoryCode(defaultFactoryCode);
        // 保存模板请求的前置校验（P1-1 口径：能在抢占前完成的校验不进入 claim 后流程）
        if (request.isSaveAsTemplate() && !StringUtils.hasText(request.getTemplateName())) {
            throw new BusinessException("保存为模板时必须填写模板名称");
        }
        // 新模式（SINGLE/MIXED）品类前置校验（§20）：品类完整性 + 同一逻辑产品品类唯一性；
        // 在抢占导入权之前完成，校验失败不扰动批次状态；旧路径（未选导入方式）不校验，维持现状。
        // P0-B2：携带 expectedRevision 时切换到 Snapshot 链路——乐观锁校验 +
        // 完整性/唯一性直接读 Snapshot 固化的 finalCategoryCode 并以快照值覆盖请求的行级选择
        boolean snapshotPath = request.getCategoryMode() != null && request.getExpectedRevision() != null;
        if (snapshotPath && request.getPreviewEdits() != null && !request.getPreviewEdits().isEmpty()) {
            throw new BusinessException(409, "请先将单元格修改保存为新的预览版本，再确认导入");
        }

        // P0-F（§47.1.5/§50.0 Replay-first）：snapshot 路径先物化 Policy（补齐默认值 +
        // 未知枚举拒绝），再按 batch + expectedRevision + policy_hash 查找既有 Attempt——
        // done → 原样重放存储结果（不检查 Batch 当前 Revision / Confirm / 新 Issue）；
        // pending/running/failed → 同一 Attempt 恢复/续跑；无既有 Attempt 才校验当前
        // Revision 并 INSERT immutable Attempt + AttemptItems
        ImportPolicyMaterializer.MaterializedPolicy materializedPolicy = null;
        if (snapshotPath) {
            try {
                materializedPolicy = ImportPolicyMaterializer.materialize(ImportPolicy.materialize(
                    request.isUpdateIfExists(), request.getAllowWarnings(),
                    request.getConflictPolicy(), request.getQuotePolicy(),
                    request.getNullValuePolicy(), request.getManualCorrectionPolicy(),
                    request.getOverrideReason()));
            } catch (IllegalArgumentException e) {
                throw new BusinessException(400, "Import Policy 非法: " + e.getMessage());
            }
            ExcelImportAttempt existing = attemptService.findByPolicyKey(batch.getBatchId(),
                request.getExpectedRevision(), materializedPolicy.policyHashVersion(),
                materializedPolicy.policyHash()).orElse(null);
            if (existing != null) {
                return resumeExistingAttempt(batch, request, existing);
            }
        }

        if (snapshotPath) {
            applyConfirmedCategorySnapshot(batch, request);
            // Import 前校验（§72 品类门禁）：confirmed Snapshot 不得有未确定品类行 /
            // 同组多品类（原 import_data_issue 阻断检查，2026-09-24 评审后改为直接校验快照负载）
            assertConfirmedSnapshotCategoryGate(batch.getBatchId(), request.getExpectedRevision());
        } else {
            validateCategoryConfigBeforeImport(batch, request, mapping);
        }
        // 快照上一轮导入结果：抢占会清零计数字段，建任务/投递失败复位时恢复，
        // done 批次重导失败不丢历史结果（行级记录已删无法恢复，批次级结果与失败明细可恢复）
        BatchResultSnapshot previousResult = new BatchResultSnapshot(batch.getStatus(),
            batch.getSuccessCount(), batch.getFailedCount(), batch.getFailures(), batch.getProcessedAt());
        // 原子抢占导入权，防止并发重复导入（替代先查状态再判断的 check-then-act 竞态）；
        // pending / done / failed 均可抢占（done 支持「以更新模式重新导入」，
        // failed 为异步执行致命失败终态，允许重试），importing 拒绝
        if (batchMapper.claimForImport(batch.getBatchId()) == 0) {
            throw new BusinessException("批次正在导入中，请稍后重试: " + batch.getStatus());
        }
        batch.setStatus("importing");
        // 批次状态机审计（P3-8）：抢占 importing 记一条状态变更
        auditLogService.logUpdate("excel_import_batch", batch.getBatchId(),
            Map.of("status", previousResult.status()), Map.of("status", "importing"),
            SecurityOperatorContext.currentUsername());
        // P0-B3 收口（§45/§72）：confirm 成功写 confirmed_revision 指针（CAS 防并发编辑，
        // 失败说明 Revision 在 claim 间隙被改写，抛 409 整事务回滚、批次状态随复位）
        if (snapshotPath
            && batchMapper.confirmRevision(batch.getBatchId(), request.getExpectedRevision(),
                SecurityOperatorContext.currentUserId()) != 1) {
            throw new PreviewRevisionConflictException(batch.getBatchId(), request.getExpectedRevision(),
                batch.getPreviewRevision());
        }
        try {
            // 异步任务携带确认后的请求（映射已清洗），执行线程从 input_data 还原参数
            request.setMapping(mapping);
            // P0-F（§50.0 末分支）：无既有 Attempt —— INSERT immutable Attempt + AttemptItems
            // （与 confirm 指针 CAS / 任务创建同一事务，任一失败整事务回滚不留半截 Attempt）
            ExcelImportAttempt newAttempt = null;
            if (snapshotPath) {
                ExcelImportPreviewSnapshotService.SnapshotView snapshot = previewSnapshotService
                    .getSnapshot(batch.getBatchId(), request.getExpectedRevision())
                    .orElseThrow(() -> new BusinessException(410,
                        "snapshot_expired: 已确认的 Preview Snapshot 不存在"));
                newAttempt = attemptService.createAttemptWithItems(batch.getBatchId(),
                    request.getExpectedRevision(), materializedPolicy, snapshot.getGroups(),
                    null, SecurityOperatorContext.currentUserId());
                if (!ExcelImportAttempt.STATUS_PENDING.equals(newAttempt.getStatus())) {
                    // 并发 confirm 撞 uk_import_attempt 收敛到既有非新建 Attempt：
                    // 本事务已抢占批次，直接整事务回滚，由调用方重试走 Replay-first 查找分支
                    throw new BusinessException(409, "检测到并发导入请求，请稍后重试（Attempt 已存在）");
                }
            }
            String taskId = createExcelImportTask(batch, request,
                newAttempt != null ? newAttempt.getAttemptId() : null, SecurityOperatorContext.currentUserId());
            if (newAttempt != null) {
                attemptService.rebindTask(newAttempt.getAttemptId(), taskId);
            }
            // 标准模板直导（V26）：用户勾选「保存为模板」时把本次确认的映射/价格列角色
            // 按批次表头指纹 upsert 为映射模板（同事务，失败整事务回滚避免半成品模板）
            saveMappingTemplateIfRequested(batch, mapping, request);
            triggerExcelImport(taskId, batch, previousResult);
            log.info("Excel 导入批次已受理，batchId={}，taskId={}，attemptId={}", batch.getBatchId(), taskId,
                newAttempt != null ? newAttempt.getAttemptId() : "-");
            ExcelAiImportSubmitResult submitResult = new ExcelAiImportSubmitResult(
                batch.getBatchId(), taskId, "importing");
            if (newAttempt != null) {
                submitResult.setAttemptId(newAttempt.getAttemptId());
            }
            return submitResult;
        } catch (RuntimeException | Error e) {
            // 抢占成功后任何异常都必须恢复批次状态，否则批次永久卡死 importing、
            // 用户无法重试（claimForImport 只认 pending/done/failed）；恢复本身容错，不掩盖原始异常。
            // 投递被拒绝时 dispatchExcelImportSafely 已完成复位（batch 状态不再是 importing），此处跳过
            if ("importing".equals(batch.getStatus())) {
                restoreBatchQuietly(batch, previousResult);
            }
            throw e;
        }
    }

    /**
     * Replay-first 既有 Attempt 分支（§50.0）：done → 校验存储 Policy Hash 完整性后原样
     * 返回 outcome + result_summary（不检查 Batch 当前 Revision / Confirm / 新 Issue）；
     * running 且 lease 未过期 → 返回当前状态；pending / failed / running+lease 过期 →
     * 同一 Attempt 恢复执行（不创建第二个逻辑 Attempt，failed 重试 retry_count+1 由
     * 执行期 lease CAS 完成）。
     *
     * @param batch    导入批次
     * @param request  确认请求（用于重建执行参数）
     * @param existing 既有 Attempt
     * @return 受理/重放结果
     */
    private ExcelAiImportSubmitResult resumeExistingAttempt(ExcelImportBatch batch,
                                                            ExcelAiMappingRequest request,
                                                            ExcelImportAttempt existing) {
        attemptService.verifyAttemptPolicy(existing);
        ExcelAiImportSubmitResult replay = new ExcelAiImportSubmitResult();
        replay.setBatchId(batch.getBatchId());
        replay.setAttemptId(existing.getAttemptId());
        replay.setTaskId(existing.getTaskId());
        if (ExcelImportAttempt.STATUS_DONE.equals(existing.getStatus())) {
            // done Replay：原样返回存储的 outcome + result_summary（§50.0）
            replay.setStatus("done");
            replay.setReplayed(true);
            replay.setOutcome(existing.getOutcome());
            replay.setResultSummary(existing.getResultSummary());
            log.info("Import Attempt done 重放: attemptId={}, outcome={}", existing.getAttemptId(),
                existing.getOutcome());
            return replay;
        }
        boolean leaseAlive = ExcelImportAttempt.STATUS_RUNNING.equals(existing.getStatus())
            && existing.getLeaseExpiresAt() != null
            && existing.getLeaseExpiresAt().isAfter(LocalDateTime.now());
        if (leaseAlive) {
            // running + lease 未过期：返回当前 Attempt 状态，不创建新执行（§50.1）
            replay.setStatus("importing");
            return replay;
        }

        // pending / failed / running+lease 过期：恢复同一 Attempt——重建异步任务并重新投递。
        // 批次仍卡 importing（崩溃未收割）且 lease 已过期时先复位再抢占，claimForExecution
        // 的 lease CAS 保证僵尸 Worker 不会与新执行并发写
        if (batchMapper.claimForImport(batch.getBatchId()) == 0) {
            if (ExcelImportAttempt.STATUS_RUNNING.equals(existing.getStatus())
                && batchMapper.resetToPending(batch.getBatchId()) == 1
                && batchMapper.claimForImport(batch.getBatchId()) == 1) {
                log.warn("批次卡 importing 且 Attempt lease 已过期，复位后恢复: batchId={}, attemptId={}",
                    batch.getBatchId(), existing.getAttemptId());
            } else {
                throw new BusinessException("批次正在导入中，请稍后重试: " + batch.getStatus());
            }
        }
        String taskId = createExcelImportTask(batch, request, existing.getAttemptId(), existing.getCreatedBy());
        attemptService.rebindTask(existing.getAttemptId(), taskId);
        auditLogService.logUpdate("excel_import_batch", batch.getBatchId(),
            Map.of("status", String.valueOf(batch.getStatus())), Map.of("status", "importing"),
            SecurityOperatorContext.currentUsername());
        BatchResultSnapshot previousResult = new BatchResultSnapshot(batch.getStatus(),
            batch.getSuccessCount(), batch.getFailedCount(), batch.getFailures(), batch.getProcessedAt());
        triggerExcelImport(taskId, batch, previousResult);
        log.info("Import Attempt 恢复执行: attemptId={}, taskId={}, previousStatus={}",
            existing.getAttemptId(), taskId, existing.getStatus());
        replay.setTaskId(taskId);
        replay.setStatus("importing");
        return replay;
    }

    /**
     * 执行 Excel 导入批次本体（由 {@link AsyncTaskProcessor#processExcelImport} 异步驱动，阶段 3.2）。
     *
     * <p>从异步任务 input_data 还原确认请求后执行 {@link #doConfirmImport}（数据预处理链 + 行循环，
     * 行内事务/缓存/结果写回逻辑不变）。异步线程无 SecurityContext：执行前按批次创建人重建
     * 操作人上下文，保证行内数据权限分流（updateIfExists 归属收窄）与审计操作人和原同步口径一致。</p>
     *
     * @param taskId  异步任务 ID
     * @param batchId 批次 ID
     * @return 导入结果
     * @throws BusinessException 批次/任务不存在或参数缺失；执行致命失败时批次已置 failed 后继续抛出
     */
    public ExcelAiImportResult executeImport(String taskId, String batchId) {
        ExcelImportBatch batch = batchMapper.selectById(batchId);
        if (batch == null) {
            throw new BusinessException("导入批次不存在: " + batchId);
        }
        ImportTaskInput taskInput = readImportRequest(taskId);
        ExcelAiMappingRequest request = taskInput.request();
        Map<String, String> mapping = sanitizeMapping(request.getMapping());
        Authentication previousAuthentication = SecurityContextHolder.getContext().getAuthentication();
        // P0-F（§49.1/§50.1）：Attempt 治理链路的执行入口——不可变 Policy 校验 +
        // lease CAS 抢占（重复投递/僵尸任务直接短路，不重复执行）
        ExcelImportAttempt attempt = null;
        try {
            if (taskInput.attemptId() != null) {
                attempt = attemptService.getAttempt(taskInput.attemptId());
                if (attempt == null || !batchId.equals(attempt.getBatchId())) {
                    throw new BusinessException("Import Attempt 不存在或与批次不匹配: " + taskInput.attemptId());
                }
                // 不可变校验：存储 Policy Hash 完整性 + 请求重放一致性（防任务参数篡改，§49/§50.0）
                attemptService.verifyAttemptPolicy(attempt);
                ImportPolicyMaterializer.MaterializedPolicy replayed = materializePolicy(request);
                if (!attempt.getPolicyHash().equals(replayed.policyHash())
                    || attempt.getPolicyHashVersion() != replayed.policyHashVersion()) {
                    throw new BusinessException(409,
                        "导入请求 Policy 与 Attempt 物化 Policy 不一致（policy_hash 失配），禁止执行");
                }
                if (!request.getExpectedRevision().equals(attempt.getPreviewRevision())) {
                    throw new BusinessException(409, "导入请求 Revision 与 Attempt 不一致，禁止执行");
                }
                java.util.Optional<ExcelImportAttempt> claimed =
                    attemptService.claimForExecution(attempt.getAttemptId(), taskId);
                if (claimed.isEmpty()) {
                    // done → 原样重放；running 且 lease 未过期 → 另有活跃 Worker，本次投递短路
                    attempt = attemptService.getAttempt(taskInput.attemptId());
                    if (ExcelImportAttempt.STATUS_DONE.equals(attempt.getStatus())) {
                        return replayDoneAttemptResult(attempt);
                    }
                    log.info("Attempt 已有活跃执行（lease 未过期），本次投递短路: attemptId={}",
                        attempt.getAttemptId());
                    ExcelAiImportResult inProgress = new ExcelAiImportResult();
                    inProgress.setBatchId(batchId);
                    return inProgress;
                }
                attempt = claimed.get();
            }
            // P0-B3 Revalidate（§22/§23/§72）：Import 只读 confirmed snapshot——指针一致性
            // （409）+ 快照存在性（归档 410）+ 哈希 / 策略一致性 / 品类门禁 / 阻断 Issue 复检；
            // 不重新解释 Normalize 结果，不读最新 mapping 推导品类
            List<Map<String, String>> confirmedRows = null;
            AttemptContext attemptCtx = null;
            if (request.getCategoryMode() != null && request.getExpectedRevision() != null) {
                revalidateConfirmedSnapshot(batch, request);
                ExcelImportPreviewSnapshotService.SnapshotView confirmedSnapshot = previewSnapshotService
                    .getSnapshot(batchId, request.getExpectedRevision())
                    .orElseThrow(() -> new BusinessException(410, "snapshot_expired: 已确认的 Preview Snapshot 不存在"));
                confirmedRows = previewSnapshotService.loadSourceRows(confirmedSnapshot);
                if (attempt != null) {
                    attemptCtx = buildAttemptContext(attempt, taskId, confirmedSnapshot);
                }
            }
            String actorId = taskInput.actor() == null ? null : taskInput.actor().path("actorId").asText(null);
            if (!StringUtils.hasText(actorId) && attempt != null) {
                actorId = attempt.getCreatedBy();
            }
            if (!StringUtils.hasText(actorId)) {
                actorId = batch.getConfirmedBy() != null ? batch.getConfirmedBy() : batch.getCreatedBy();
            }
            installBatchOperatorContext(batch, actorId, taskInput.actor() != null && taskInput.actor().hasNonNull("actorId"));
            if (StringUtils.hasText(batch.getOfficeActorId())) {
                throw new com.rsdp.exception.ForbiddenException("旧 Office 批次仅可查询，请在 RSDP 重新预览原表");
            }
            if (taskInput.actor() != null && taskInput.actor().hasNonNull("actorId")
                && StringUtils.hasText(request.getDefaultFactoryCode())
                && !dataScopeHelper.canAccessFactory(request.getDefaultFactoryCode())) {
                throw new com.rsdp.exception.ForbiddenException("录入账号已失去此工厂的导入权限");
            }
            var actor = taskInput.actor() != null ? taskInput.actor()
                : ProductEntrySource.actor(objectMapper, sysUserMapper, actorId);
            return doConfirmImport(batch, request, mapping, confirmedRows, attemptCtx, actor);
        } catch (AttemptLeaseLostException e) {
            // §49.1/§50.1：租约已易主——当前行事务已回滚，不改批次/Attempt 状态，
            // 由新持有者继续执行与收尾；本次投递安静结束
            log.info("{}", e.getMessage());
            ExcelAiImportResult aborted = new ExcelAiImportResult();
            aborted.setBatchId(batchId);
            return aborted;
        } catch (RuntimeException | Error e) {
            // 异步执行致命失败终态（对齐 processDocumentImport 口径）：批次置 failed + 失败原因
            // 写入批次失败明细；批次可重新 confirm 重试（claimForImport 放行 failed）；
            // Attempt 记技术失败终态 failed（可重试同一 Attempt，§49.2.3）
            markImportFailed(batch, e);
            if (attempt != null) {
                attemptService.markAttemptFailedQuietly(attempt.getAttemptId(), taskId,
                    "import_execution_error", e.getMessage());
            }
            throw e;
        } finally {
            clearBatchOperatorContext(previousAuthentication);
        }
    }

    /**
     * 物化请求对应的 Import Policy（§47.1.5：服务端补齐默认值后计算 Hash）。
     */
    private ImportPolicyMaterializer.MaterializedPolicy materializePolicy(ExcelAiMappingRequest request) {
        try {
            return ImportPolicyMaterializer.materialize(ImportPolicy.materialize(
                request.isUpdateIfExists(), request.getAllowWarnings(),
                request.getConflictPolicy(), request.getQuotePolicy(),
                request.getNullValuePolicy(), request.getManualCorrectionPolicy(),
                request.getOverrideReason()));
        } catch (IllegalArgumentException e) {
            throw new BusinessException(400, "Import Policy 非法: " + e.getMessage());
        }
    }

    /**
     * done Attempt 的执行期重放（§50.0/§50.1）：从物化的 result_summary 还原批次结果，
     * 禁止重新执行。
     */
    private ExcelAiImportResult replayDoneAttemptResult(ExcelImportAttempt attempt) {
        ExcelAiImportResult result = new ExcelAiImportResult();
        result.setBatchId(attempt.getBatchId());
        try {
            JsonNode summary = objectMapper.readTree(attempt.getResultSummary());
            result.setSuccessCount(summary.path("rowsSucceeded").asInt(0));
            result.setFailedCount(summary.path("rowsFailed").asInt(0));
            result.setSkippedCount(summary.path("rowsSkipped").asInt(0));
        } catch (Exception e) {
            log.warn("解析 done Attempt result_summary 失败: attemptId={}", attempt.getAttemptId(), e);
        }
        return result;
    }

    /**
     * 构建 Attempt 治理上下文（snapshot 路径）：行 → Group 映射、Issue Target 过滤集
     * 与物化 Policy。
     */
    private AttemptContext buildAttemptContext(ExcelImportAttempt attempt, String taskId,
                                               ExcelImportPreviewSnapshotService.SnapshotView snapshot) {
        Map<Integer, String> groupIdByRowIndex = new HashMap<>();
        for (ExcelImportProductGroup group : snapshot.getGroups()) {
            try {
                JsonNode rows = objectMapper.readTree(group.getNormalizedPayload()).path("rows");
                if (rows.isArray()) {
                    for (JsonNode rowNode : rows) {
                        JsonNode rowIndex = rowNode.get("sourceRowIndex");
                        if (rowIndex != null && rowIndex.isInt()) {
                            groupIdByRowIndex.put(rowIndex.asInt(), group.getGroupId());
                        }
                    }
                }
            } catch (Exception e) {
                throw new BusinessException("Preview Snapshot 负载解析失败: groupId=" + group.getGroupId());
            }
        }
        return new AttemptContext(attempt, taskId,
            ImportPolicyMaterializer.parse(attempt.getPolicyPayload()),
            groupIdByRowIndex);
    }

    /** 异步任务 input_data 还原结果：确认请求 + Attempt ID（P0-F，旧任务为 null）。 */
    private record ImportTaskInput(ExcelAiMappingRequest request, String attemptId,
                                   com.fasterxml.jackson.databind.node.ObjectNode actor) {
    }

    /**
     * 从异步任务 input_data 还原 confirm 阶段确认后的映射请求与 Attempt ID。
     *
     * @param taskId 异步任务 ID
     * @return 任务输入
     */
    private ImportTaskInput readImportRequest(String taskId) {
        AsyncTask task = asyncTaskMapper.selectById(taskId);
        if (task == null || !StringUtils.hasText(task.getInputData())) {
            throw new BusinessException("导入任务不存在或缺少输入参数: " + taskId);
        }
        try {
            com.fasterxml.jackson.databind.JsonNode root = objectMapper.readTree(task.getInputData());
            com.fasterxml.jackson.databind.JsonNode requestNode = root.get("request");
            if (requestNode == null || requestNode.isNull()) {
                throw new BusinessException("导入任务缺少映射请求参数: " + taskId);
            }
            com.fasterxml.jackson.databind.JsonNode attemptNode = root.get("attemptId");
            return new ImportTaskInput(
                objectMapper.treeToValue(requestNode, ExcelAiMappingRequest.class),
                attemptNode != null && attemptNode.isTextual() ? attemptNode.asText() : null,
                root.get("actor") instanceof com.fasterxml.jackson.databind.node.ObjectNode actor ? actor : null);
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.error("解析导入任务参数失败，taskId={}", taskId, e);
            throw new BusinessException("解析导入任务参数失败: " + taskId);
        }
    }

    /**
     * 创建批次导入异步任务（task_type=excel_import）：input_data 携带批次号与确认后的请求。
     *
     * @param batch   导入批次（已抢占为 importing）
     * @param request 已清洗映射的确认请求
     * @return 任务 ID
     */
    private String createExcelImportTask(ExcelImportBatch batch, ExcelAiMappingRequest request,
                                         String attemptId, String actorId) {
        String taskId = IdGenerator.taskId();
        AsyncTask task = new AsyncTask();
        task.setTaskId(taskId);
        task.setTaskType(TASK_TYPE_EXCEL_IMPORT);
        task.setStatus("pending");
        task.setProgress(0);
        // P0-F（§50.3 副作用幂等键）：Attempt 治理任务携带 excel-import-attempt:<attemptId>
        // 幂等键；同一 Attempt 重试/恢复命中既有任务行时复位复用或返回既有任务，不重复建行
        if (attemptId != null) {
            task.setIdempotencyKey("excel-import-attempt:" + attemptId);
        }
        String inputData;
        try {
            Map<String, Object> input = new HashMap<>();
            input.put("batchId", batch.getBatchId());
            input.put("request", request);
            input.put("actor", ProductEntrySource.actor(objectMapper, sysUserMapper, actorId));
            if (attemptId != null) {
                input.put("attemptId", attemptId);
            }
            inputData = objectMapper.writeValueAsString(input);
            task.setInputData(inputData);
        } catch (Exception e) {
            throw new BusinessException("序列化导入任务参数失败: " + e.getMessage());
        }
        task.setCreatedBy(SecurityOperatorContext.currentUsername());
        task.setCreatedAt(LocalDateTime.now());
        try {
            asyncTaskMapper.insert(task);
        } catch (DuplicateKeyException e) {
            if (attemptId == null) {
                throw e;
            }
            // §50.3：同一 Attempt 重复 enqueue → 返回/复位既有任务
            AsyncTask existing = asyncTaskMapper.selectByIdempotencyKey(
                TASK_TYPE_EXCEL_IMPORT, task.getIdempotencyKey());
            if (existing == null) {
                throw e;
            }
            if ("failed".equals(existing.getStatus())) {
                asyncTaskMapper.resetFailedForRetry(existing.getTaskId(),
                    StringUtils.hasText(existing.getInputData()) ? existing.getInputData() : inputData);
            }
            log.info("复用既有导入任务（幂等键命中）: attemptId={}, taskId={}, status={}",
                attemptId, existing.getTaskId(), existing.getStatus());
            return existing.getTaskId();
        }
        return taskId;
    }

    /**
     * 事务提交后投递批次导入任务；无活动事务时直接投递（对齐 {@link #triggerAsyncProcess} 模式）。
     */
    private void triggerExcelImport(String taskId, ExcelImportBatch batch, BatchResultSnapshot previousResult) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    dispatchExcelImportSafely(taskId, batch, previousResult);
                }
            });
        } else {
            dispatchExcelImportSafely(taskId, batch, previousResult);
        }
    }

    /**
     * 投递批次导入任务。线程池队列满（AbortPolicy）时把任务立即标记为 failed 并复位批次
     * （沿用快照恢复，done 批次不丢历史结果），避免批次永久卡死 importing。
     */
    private void dispatchExcelImportSafely(String taskId, ExcelImportBatch batch, BatchResultSnapshot previousResult) {
        try {
            asyncTaskProcessor.processExcelImport(taskId, batch.getBatchId());
        } catch (org.springframework.core.task.TaskRejectedException e) {
            log.error("批次导入任务投递被拒绝（线程池已满），taskId={}，batchId={}", taskId, batch.getBatchId(), e);
            try {
                AsyncTask rejected = new AsyncTask();
                rejected.setTaskId(taskId);
                rejected.setStatus("failed");
                rejected.setProgress(100);
                rejected.setErrorMessage("系统繁忙，任务投递被拒绝，请稍后重试");
                rejected.setCompletedAt(LocalDateTime.now());
                asyncTaskMapper.updateById(rejected);
            } catch (Exception ex) {
                log.error("标记被拒绝任务失败，taskId={}", taskId, ex);
            }
            restoreBatchQuietly(batch, previousResult);
            throw new BusinessException("系统繁忙，导入任务投递被拒绝，请稍后重试");
        }
    }

    /**
     * 异步执行致命失败时把批次置 failed：失败原因写入批次失败明细（行号 0 = 批次级），
     * 前端批次轮询可见；批次可重新 confirm 重试。本方法自身容错，不掩盖原始异常。
     *
     * @param batch 导入批次
     * @param error 致命异常
     */
    private void markImportFailed(ExcelImportBatch batch, Throwable error) {
        try {
            String message = "导入执行失败: " + error.getMessage();
            batch.setStatus("failed");
            batch.setFailures(toJson(List.of(new ExcelAiImportFailure(0, message))));
            batch.setProcessedAt(LocalDateTime.now());
            batch.setUpdatedAt(LocalDateTime.now());
            batchMapper.updateById(batch);
            // 批次状态机审计（P3-8）：importing → failed 记一条状态变更
            auditLogService.logUpdate("excel_import_batch", batch.getBatchId(),
                Map.of("status", "importing"), Map.of("status", "failed"),
                SecurityOperatorContext.currentUsername());
        } catch (Exception markError) {
            log.error("标记导入批次失败状态异常，batchId={}", batch.getBatchId(), markError);
        }
    }

    /**
     * 在异步线程按批次创建人重建 SecurityContext（操作人身份），
     * 使行内数据权限分流与审计操作人和 confirm 请求线程口径一致。
     *
     * @param batch 导入批次（createdBy 为 sys_user.user_id）
     * @return 重建前的 Authentication（通常为 null），用于执行后还原
     */
    private void installBatchOperatorContext(ExcelImportBatch batch, String userId, boolean strict) {
        try {
            if (!StringUtils.hasText(userId)) {
                return;
            }
            SysUser user = sysUserMapper.selectById(userId);
            if (user == null || !StringUtils.hasText(user.getUsername())) {
                if (strict) {
                    throw new com.rsdp.exception.ForbiddenException("录入账号已不存在");
                }
                return;
            }
            List<SimpleGrantedAuthority> authorities = new ArrayList<>();
            for (String roleCode : userRoleService.getRoleCodesByUsername(user.getUsername())) {
                authorities.add(new SimpleGrantedAuthority("ROLE_" + roleCode));
            }
            for (String permission : permissionService.getPermissionsByUserId(userId)) {
                authorities.add(new SimpleGrantedAuthority(permission));
            }
            if (strict && (!"active".equals(user.getStatus())
                || authorities.stream().noneMatch(authority -> Permissions.PRODUCT_IMPORT.equals(authority.getAuthority())))) {
                throw new com.rsdp.exception.ForbiddenException("录入账号已停用或没有商品导入权限");
            }
            SecurityUser securityUser = new SecurityUser(user.getUserId(), user.getUsername(),
                user.getPasswordHash() != null ? user.getPasswordHash() : "", authorities);
            SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(securityUser, null, authorities));
        } catch (Exception e) {
            if (strict) {
                throw e;
            }
            // 上下文重建失败不阻断导入：降级为匿名执行（审计操作人降级、数据权限按最严口径）
            log.warn("重建导入批次操作人上下文失败，按匿名身份执行，batchId={}", batch.getBatchId(), e);
        }
    }

    /**
     * 还原异步线程的 SecurityContext 并清理数据范围缓存，防止执行器线程复用泄漏身份。
     */
    private void clearBatchOperatorContext(Authentication previous) {
        try {
            if (previous != null) {
                SecurityContextHolder.getContext().setAuthentication(previous);
            } else {
                SecurityContextHolder.clearContext();
            }
        } finally {
            dataScopeContext.clearCache();
        }
    }

    /** 上一轮导入结果快照（抢占前捕获，失败复位时恢复）。 */
    private record BatchResultSnapshot(String status, Integer successCount, Integer failedCount,
                                       String failures, java.time.LocalDateTime processedAt) {
    }

    /**
     * 导入主流程异常时恢复批次状态：done 批次恢复历史结果（状态/计数/失败明细/完成时间），
     * 其余复位为 pending。恢复失败只记日志，不再抛出。
     *
     * @param batch    导入批次
     * @param previous 抢占前的结果快照
     */
    private void restoreBatchQuietly(ExcelImportBatch batch, BatchResultSnapshot previous) {
        try {
            if ("done".equals(previous.status())) {
                batchMapper.restoreBatchResult(batch.getBatchId(), previous.successCount(),
                    previous.failedCount(), previous.failures(), previous.processedAt());
                batch.setStatus("done");
            } else {
                batchMapper.resetToPending(batch.getBatchId());
                batch.setStatus("pending");
            }
            // 批次状态机审计（P3-8）：导入异常复位记一条状态变更（importing → 恢复后状态）
            auditLogService.logUpdate("excel_import_batch", batch.getBatchId(),
                Map.of("status", "importing"), Map.of("status", batch.getStatus()),
                SecurityOperatorContext.currentUsername());
        } catch (Exception restoreError) {
            log.error("恢复导入批次状态失败，batchId={}", batch.getBatchId(), restoreError);
        }
    }

    /**
     * 确认导入主流程（批次已抢占为 importing）。
     *
     * @param batch      导入批次
     * @param request    映射确认请求
     * @param mapping    已清洗的字段映射（表头 → 标准字段）
     * <p>主流程只消费一种模型：统一执行输入 {@link RowPreparation}（数据行 + 物理布局 +
     * 行号解析器）与 Attempt 行级治理 {@link AttemptRunTracker}。snapshot 路径直用 confirmed
     * Revision 固化的源行；旧批次（无 Revision）的文本预处理兼容集中在入口
     * {@link #prepareLegacyRows}，tracker 以 NOOP 口径接入。</p>
     *
     * @param attemptCtx P0-F Attempt 治理上下文（snapshot 路径非空，旧路径为 null）
     * @return 导入结果
     */
    private ExcelAiImportResult doConfirmImport(ExcelImportBatch batch, ExcelAiMappingRequest request,
                                                Map<String, String> mapping,
                                                List<Map<String, String>> confirmedRows,
                                                AttemptContext attemptCtx,
                                                com.fasterxml.jackson.databind.node.ObjectNode entryActor) {
        List<Map<String, String>> sourceRows = confirmedRows != null ? confirmedRows : loadRawDataRows(batch);
        if (sourceRows.isEmpty()) {
            throw new BusinessException("Excel 数据为空，无法导入");
        }

        // 批次 sheet 上下文：历史批次 sheet_index 为 null 按 0 处理
        int sheetIndex = batch.getSheetIndex() != null ? batch.getSheetIndex() : 0;
        // 预览时暂存的 AI 品类猜测（category_hint 列），在 applyBatchFactoryInfo 覆盖前捕获，
        // 品类兜底链末位（行类别列 > sheet 名 > 用户品类提示 > categoryGuess）
        String categoryGuess = batch.getCategoryHint();

        // 重新导入（done 批次）前清理上一轮行级结果记录：整体删除比逐行覆盖简单安全，
        // 行记录会按同一批物理行号重建（pending 批次无旧记录，删除为空操作）。
        // 先备份用户在数据清洗页编辑的行级图片覆盖，删除重建后恢复。
        Map<Integer, List<String>> preservedOverrideImages = preserveRowOverrideImages(batch.getBatchId());
        excelImportRowService.deleteByBatch(batch.getBatchId());

        // 从 storage 读取原始 Excel，提取内嵌图片并重建数据行物理布局（图片锚点行/列对齐用）；
        // 物理布局需先于下填加载：description/materialTags 自由文本列的下填限定在合并单元格范围内（A9）
        EmbeddedImagesResult embeddedImagesResult = loadEmbeddedImages(batch);
        Map<String, List<ExcelImageExtractor.EmbeddedImage>> embeddedImages = embeddedImagesResult.images();
        PhysicalLayout physicalLayout = loadPhysicalLayout(batch);

        // 统一行准备：snapshot 路径直用 Revision 固化源行；旧批次兼容预处理
        // （下填/单元格修正/组字段聚合/跳过行过滤）集中在 prepareLegacyRows 入口
        RowPreparation preparation = confirmedRows != null
            ? new RowPreparation(sourceRows, physicalLayout,
                (row, rowIndex, ordinal) -> resolveDisplayRowIndex(row, rowIndex) - 1)
            : prepareLegacyRows(sourceRows, request, mapping, physicalLayout);
        List<Map<String, String>> rawDataRows = preparation.rows();
        physicalLayout = preparation.physicalLayout();

        List<PriceColumnInfo> priceColumns = loadPriceColumns(batch);
        List<PriceColumnInfo> selectedPriceColumns = resolveSelectedPriceColumns(priceColumns, request);

        // 工作表名（品类线索）：优先取物理布局重建结果，失败时无 sheet 名兜底
        String sheetName = physicalLayout != null ? physicalLayout.sheetName() : null;

        Map<String, List<CategoryDict>> dictCache = preloadDicts();
        ExcelAiImportResult result = new ExcelAiImportResult();
        result.setBatchId(batch.getBatchId());
        result.setTotalRows(rawDataRows.size());

        List<ExcelAiImportFailure> failures = new ArrayList<>();
        // 图片提取整体失败/截断对用户可见（不再只写日志）；截断原因区分总字节超限与总张数超限
        if (embeddedImagesResult.errorMessage() != null) {
            failures.add(new ExcelAiImportFailure(0, "图片提取失败：" + embeddedImagesResult.errorMessage()));
        } else if (embeddedImagesResult.truncated()) {
            failures.add(new ExcelAiImportFailure(0,
                "部分图片未提取：" + embeddedImagesResult.truncationReason() + "，已保留前部分图片"));
        }
        List<String> rspuIds = new ArrayList<>();
        List<String> taskIds = new ArrayList<>();
        List<ExcelAiImportResult.TaskLink> tasks = new ArrayList<>();
        int skippedCount = 0;
        int failedRowCount = 0;

        // 保存批次级工厂/发货地信息
        applyBatchFactoryInfo(batch, request);

        // 批次级预加载（消除行循环 N+1）：AI 解析在映射/预览确认阶段已完成，
        // 导入循环内不再调用大模型，行内 externalCode 由映射列 + 复合列拆分确定性得出，
        // 可在循环前收集；身份解析统一走 SupplierIdentityResolutionService
        // （supplier_product_ref 优先 + 受限 legacy fallback，§9 Phase 3），
        // 未命中编码行内 miss 时仍实时单查回填
        BatchImportCache importCache = preloadBatchCache(rawDataRows, mapping, request);
        importCache.entryActor = entryActor;
        importCache.sourceBatch = batch;
        // 3.4 批次级预载续：字典别名（category/size/color/material/scene）与工厂交期规则
        // 各一把查询进内存，行内别名解析/交期匹配不再逐值/逐行查库
        importCache.aliasByType.putAll(safeAliases(dictAliasService.loadAliases(
            List.of("category", "size", "color", "material", "scene", "material_grade"))));
        importCache.leadTimeRules = preloadLeadTimeRules(request);

        int rowIndex = 1; // 第 1 行为表头
        int dataRowOrdinal = 0;
        ProductGroup currentGroup = null;

        // P0-F（§49.2/§50.2）：Attempt 行级治理状态（行 → AttemptItem 映射、组生命周期、
        // 心跳、终态物化）封装进 tracker；旧批次（attemptCtx=null）为 NOOP 口径，
        // 主流程不感知两套状态
        AttemptRunTracker attemptTracker = new AttemptRunTracker(attemptCtx, rawDataRows);
        int attemptLoopOrdinal = 0;

        // 3.4：价格投影延迟重算作用域——行内 RSKU upsert 触发的 recalculate 只登记 RSPU ID 去重，
        // 作用域关闭（行循环结束/异常逃逸）时按 RSPU 去重统一重算一次，投影最终结果与逐次重算一致
        try (RspuPriceSummaryService.DeferralScope ignored = rspuPriceSummaryService.openDeferralScope()) {
            try {
        for (Map<String, String> dataRow : rawDataRows) {
            rowIndex++;
            // 数据行物理行号：优先取重建结果（与 previewRows 顺序一一对应），缺失回退旧换算
            Integer physicalRowIndex = preparation.resolvePhysicalRowIndex(dataRow, rowIndex, dataRowOrdinal);
            dataRowOrdinal++;
            // 失败明细使用 Excel 物理行号（0-based +1），缺失时回退旧的序号换算
            int displayRowIndex = physicalRowIndex != null ? physicalRowIndex + 1 : rowIndex;

            // P0-F：AttemptItem 组生命周期——组切换时 beginGroup（SELECT FOR UPDATE；
            // 终态组 = Recovery 重放，跳过不重复建数据，§50.2 Commit 后崩溃场景）+ 心跳续约；
            // 旧批次 tracker 为 NOOP，attemptGroupId 恒为 null
            String attemptGroupId = attemptTracker.enterRow(attemptLoopOrdinal);
            boolean attemptLastRow = attemptTracker.isLastRowOfGroup(attemptLoopOrdinal);
            attemptLoopOrdinal++;
            Long importRowId = null;
            try {
                // 行级记录与失败明细统一使用 Excel 物理行号（+1 转 1-based 展示口径）；
                // 物理行号单调递增，不撞 (batch_id, excel_row_number) 唯一约束（P2-4）
                Map<String, String> mappedFields = new HashMap<>();
                for (Map.Entry<String, String> entry : mapping.entrySet()) {
                    String fields = entry.getValue();
                    if (StringUtils.hasText(fields)) {
                        String value = dataRow.get(entry.getKey());
                        for (String field : fields.split(",")) {
                            if (StringUtils.hasText(field)) {
                                mappedFields.put(field.trim(), value);
                            }
                        }
                    }
                }
                List<String> selectedPriceHeaders = selectedPriceColumns.stream()
                    .map(PriceColumnInfo::getHeader).toList();
                // 新模式（SINGLE/MIXED）清洗页提交的行级最终品类（§17：后端只认 rowCategorySelections）；
                // 最终值写入行记录 mapped_fields 快照（不为此前给 excel_import_row 加字段）
                String rowCategorySelection = request.getRowCategorySelections() != null
                    ? request.getRowCategorySelections().get(displayRowIndex)
                    : null;
                if (request.getCategoryMode() != null && StringUtils.hasText(rowCategorySelection)) {
                    mappedFields.put("categoryCode", rowCategorySelection);
                }
                importRowId = excelImportRowService.initRow(batch.getBatchId(), displayRowIndex, "product", dataRow, null,
                    mappedFields, selectedPriceHeaders);
                // 恢复数据清洗页编辑的行级图片覆盖
                List<String> preservedImages = preservedOverrideImages.get(displayRowIndex);
                if (preservedImages != null && !preservedImages.isEmpty()) {
                    excelImportRowService.updateImageOverrides(importRowId, preservedImages);
                }
                // P0-F（§50.2）：Recovery 重放——终态组的行直接跳过，不重复建数据
                if (attemptTracker.isCurrentGroupTerminal() && attemptGroupId != null) {
                    excelImportRowService.markSkipped(importRowId, "该组在上次执行已完成（Attempt 重放跳过）");
                    continue;
                }
                // P0-F（§50.2 重跑）：组重跑时上轮已提交的行不重做领域写入（避免重复建
                // 变体/报价/图片/审计），仅恢复组上下文——后续模块行（如上轮失败的行）
                // 经 sameProduct 挂靠回该产品继续补齐缺失的变体与报价
                AttemptRunTracker.RecoveredRow recovered =
                    attemptTracker.recoveredRow(attemptGroupId, displayRowIndex);
                if (recovered != null) {
                    excelImportRowService.markSkipped(importRowId, "上轮已提交（Attempt 恢复跳过）");
                    currentGroup = new ProductGroup();
                    currentGroup.externalCode = recovered.groupKey();
                    currentGroup.rspuId = recovered.rspuId();
                } else {
                    AttemptRowContext attemptRow = attemptTracker.rowContext(attemptGroupId, attemptLastRow);
                    RowResult rowResult = processRowInTransaction(dataRow, mapping, request.getCategoryHint(),
                        selectedPriceColumns, request, embeddedImages, dictCache, rowIndex, importRowId, physicalRowIndex,
                        currentGroup, physicalLayout, sheetIndex, sheetName, categoryGuess, batch.getBatchId(),
                        importCache, rowCategorySelection, batch.getFileName(),
                        computeMappingHash(mapping, request.getCategoryMapping()), attemptRow);
                    if (rowResult.rspuId != null) {
                        // 行内部分失败（如某价格列 RSKU 创建失败）不吞掉：记入批次失败明细，用户可见。
                        // 必须先于 markSuccess 追加：markSuccess 抛异常时行落入 catch 记失败，
                        // 这些真实行级问题（如 RSKU 创建失败原因）不应随之丢失（2026-09-12 冒烟实测暴露）
                        for (String issue : rowResult.issues) {
                            failures.add(new ExcelAiImportFailure(displayRowIndex, issue));
                        }
                        excelImportRowService.markSuccess(importRowId, rowResult.rspuId, rowResult.variantId,
                            rowResult.rskuIds, rowResult.imageCount, rowResult.imageAssetIds, rowResult.taskId);
                        for (String note : rowResult.reviewNotes) {
                            failures.add(new ExcelAiImportFailure(displayRowIndex, note, true));
                        }
                        // 成功计数（rspuIds）必须在 markSuccess 之后累加：
                        // 否则 markSuccess 失败时同一行同时计入成功与失败（冒烟实测曾出现 success=2/failed=2）
                        rspuIds.add(rowResult.rspuId);
                        // 行提交成功后更新产品组状态（回滚行不影响组）
                        // update 模式命中已有 RSPU 的行（createdNewRspu=false 但型号与当前组不同）
                        // 同样开启新组，否则同一产品的后续模块行会对照上一组的 externalCode，
                        // 分组失效 → 每个模块行重复建 AI 任务、重复 updateExistingRspu（0.2 修复）
                        if (rowResult.createdNewRspu || currentGroup == null
                                || !Objects.equals(rowResult.groupKey, currentGroup.externalCode)) {
                            currentGroup = new ProductGroup();
                            currentGroup.externalCode = rowResult.groupKey;
                            currentGroup.rspuId = rowResult.rspuId;
                            currentGroup.hasPrimaryImage = rowResult.primaryImageSaved;
                            currentGroup.hasAiTask = rowResult.taskId != null;
                            if (rowResult.imageHashes() != null) {
                                currentGroup.storedImageHashes.addAll(rowResult.imageHashes());
                            }
                        } else {
                            currentGroup.hasPrimaryImage |= rowResult.primaryImageSaved;
                            currentGroup.hasAiTask |= rowResult.taskId != null;
                            if (rowResult.imageHashes() != null) {
                                currentGroup.storedImageHashes.addAll(rowResult.imageHashes());
                            }
                        }
                    } else if (rowResult.skipped) {
                        skippedCount++;
                        excelImportRowService.markSkipped(importRowId, rowResult.skipReason);
                    }
                    if (rowResult.taskId != null) {
                        taskIds.add(rowResult.taskId);
                        if (rowResult.rspuId != null) {
                            tasks.add(new ExcelAiImportResult.TaskLink(rowResult.taskId, rowResult.rspuId));
                        }
                    }
                }
            } catch (AttemptLeaseLostException e) {
                // 租约易主：不计入行失败，直接中止（executeImport 安静收尾）
                throw e;
            } catch (BusinessException e) {
                failedRowCount++;
                failures.add(new ExcelAiImportFailure(displayRowIndex, e.getMessage()));
                if (importRowId != null) {
                    excelImportRowService.markFailed(importRowId, "validate_or_create", e.getMessage());
                }
                // P0-F（§31）：确定性业务失败累计进 AttemptItem（独立事务——行事务已回滚）；
                // 组末行同事务物化组终态 rejected/partial
                attemptTracker.recordRowFailure(attemptGroupId, displayRowIndex, e.getMessage(),
                    true, attemptLastRow);
            } catch (Exception e) {
                failedRowCount++;
                log.error("Excel AI 导入行处理异常，rowIndex={}", rowIndex, e);
                failures.add(new ExcelAiImportFailure(displayRowIndex, "系统异常: " + safeErrorMessage(e)));
                if (importRowId != null) {
                    excelImportRowService.markFailed(importRowId, "system", e.getMessage());
                }
                // P0-F（§31/§49.2.1）：技术失败 —— AttemptItem 记 failed（可重试）
                attemptTracker.recordRowFailure(attemptGroupId, displayRowIndex, safeErrorMessage(e),
                    false, attemptLastRow);
            }
            attemptTracker.completeGroup(attemptGroupId, attemptLastRow);
            // 批次心跳（3.2）：逐行刷新 updated_at（条件更新仅命中 importing，代价远低于行内图片处理），
            // 防止长导入在后台执行期间被 reapStaleImporting 误判僵死误收割；心跳失败不阻断导入
            try {
                batchMapper.touchImporting(batch.getBatchId());
            } catch (Exception heartbeatError) {
                log.warn("导入批次心跳刷新失败，batchId={}", batch.getBatchId(), heartbeatError);
            }
        }
            } finally {
                // 3.4：批次末聚合落库未归一值采集（finally 保证异常中断时已提交行的采集不丢失，
                // 与原逐条实时落库的可见性一致）；采集失败绝不阻断导入
                flushUnresolvedValuesQuietly(importCache);
            }
        }

        // 口径说明（评估后保持现状）：rspuIds 按「成功处理行」逐行记录，同组模块行会重复同一 RSPU ID，
        // 因此 successCount 语义 = 成功处理行数（与 skippedCount/failedCount 对齐、与前端「成功 N 行」展示一致），
        // 而非去重后的新建产品数；tasks 配对独立构建，不依赖 rspuIds 的重复项，无需去重。
        result.setSuccessCount(rspuIds.size());
        result.setFailedCount(failedRowCount);
        result.setSkippedCount(skippedCount);
        result.setRspuIds(rspuIds);
        result.setTaskIds(taskIds);
        result.setTasks(tasks);
        result.setFailures(failures);

        // P0-F（§49.2.3）：Attempt outcome 汇总与批次结果写回同一事务（tracker 封装）；
        // Attempt 治理路径的批次计数/失败明细从 AttemptItem 终态聚合（权威口径，
        // Recovery 续跑时含此前已提交组的计数，本次运行的行级计数只是增量）；
        // 旧批次 tracker 为 NOOP，直写批次结果
        boolean importFinalized = attemptTracker.finalizeOutcome(batch, request, result);
        if (importFinalized) {
            // 别名自学习：用户确认的品类映射写回别名库，后续导入直接命中，不再调 AI
            learnCategoryAliases(request, importCache);
            // 导入完成：清理数据清洗阶段的全部临时文件（preview-images 前缀残留 + tmpdir 行图缓存）
            // Attempt 未完成/租约易主时不清理：接管方续跑仍需要清洗期临时文件
            try {
                cleanBatchPreviewTempFiles(batch.getBatchId());
            } catch (Exception e) {
                log.warn("清理导入临时文件失败，batchId={}", batch.getBatchId(), e);
            }
        }
        return result;
    }

    /**
     * 旧批次（无 confirmed Revision）行准备兼容入口：从批次 {@code preview_rows} 文本重做
     * 预处理——型号/品名列下填（纵向合并单元格语义）、单元格修正、组字段聚合、跳过行过滤
     * （含物理布局同步收缩），转换为与 snapshot 路径一致的统一执行输入。
     * snapshot 路径的行已在 Revision 中固化上述全部修正，不经过本方法。
     *
     * @param sourceRows     批次 preview_rows 原始数据行
     * @param request        映射确认请求（previewEdits / skipRows 来源）
     * @param mapping        已清洗的字段映射
     * @param physicalLayout 物理布局（原始文件读取失败时为 null，后续逻辑均有 null 兜底）
     * @return 统一执行输入
     */
    private RowPreparation prepareLegacyRows(List<Map<String, String>> sourceRows,
                                             ExcelAiMappingRequest request,
                                             Map<String, String> mapping,
                                             PhysicalLayout physicalLayout) {
        // 型号/品名列向下填充（纵向合并单元格语义，模块行继承上行型号）；
        // description/materialTags 仅在各自列的合并单元格范围内下填，无合并信息时不下填（防整列污染无关行）
        forwardFillKeyColumns(sourceRows, mapping, physicalLayout);
        // 旧批次兼容：只有未走 Revision 的请求仍在执行时应用单元格修正。
        applyPreviewEdits(sourceRows, request.getPreviewEdits());
        propagateGroupFields(sourceRows, mapping, physicalLayout);

        // 应用用户在「导入前全量预览」中标记的跳过行（1-based 物理行号）。
        // 在 propagateGroupFields 之后过滤，确保组内字段聚合不受跳过行影响。
        if (request.getSkipRows() != null && !request.getSkipRows().isEmpty()) {
            Set<Integer> skipRowSet = new HashSet<>(request.getSkipRows());
            List<Map<String, String>> filteredRows = new ArrayList<>();
            List<Integer> filteredPhysicalIndexes = new ArrayList<>();
            for (int i = 0; i < sourceRows.size(); i++) {
                Map<String, String> row = sourceRows.get(i);
                String rowIndexStr = row.get("__rowIndex__");
                int displayRowIndex = StringUtils.hasText(rowIndexStr) ? Integer.parseInt(rowIndexStr) : (i + 2);
                if (!skipRowSet.contains(displayRowIndex)) {
                    filteredRows.add(row);
                    if (physicalLayout != null && i < physicalLayout.dataRowPhysicalIndexes().size()) {
                        filteredPhysicalIndexes.add(physicalLayout.dataRowPhysicalIndexes().get(i));
                    }
                }
            }
            sourceRows = filteredRows;
            // 原始文件读取失败时 physicalLayout 为 null，不得解引用重建
            if (physicalLayout != null) {
                physicalLayout = new PhysicalLayout(filteredPhysicalIndexes, physicalLayout.imageColumns(),
                    physicalLayout.minDataColumn(), physicalLayout.maxDataColumn(),
                    physicalLayout.imageMergedGroups(), physicalLayout.sheetName(),
                    physicalLayout.orderedHeaders(), physicalLayout.mergedRangesByHeader());
            }
        }
        List<Map<String, String>> rows = sourceRows;
        PhysicalLayout rowLayout = physicalLayout;
        return new RowPreparation(rows, rowLayout,
            (row, rowIndex, ordinal) -> rowLayout != null && ordinal < rowLayout.dataRowPhysicalIndexes().size()
                ? rowLayout.dataRowPhysicalIndexes().get(ordinal) : null);
    }

    /**
     * 查询导入批次状态。
     */
    public ExcelAiImportStatusResponse getStatus(String batchId) {
        ExcelImportBatch batch = batchMapper.selectById(batchId);
        if (batch == null) {
            throw new BusinessException("导入批次不存在: " + batchId);
        }
        ExcelAiImportStatusResponse response = new ExcelAiImportStatusResponse();
        response.setBatchId(batch.getBatchId());
        response.setFileName(batch.getFileName());
        response.setStatus(batch.getStatus());
        response.setTotalRows(batch.getTotalRows());
        response.setSuccessCount(batch.getSuccessCount());
        response.setFailedCount(batch.getFailedCount());
        response.setCreatedAt(batch.getCreatedAt());
        response.setUpdatedAt(batch.getUpdatedAt());
        if (StringUtils.hasText(batch.getFailures())) {
            try {
                List<ExcelAiImportFailure> failures = objectMapper.readValue(batch.getFailures(),
                    new TypeReference<List<ExcelAiImportFailure>>() {
                    });
                response.setFailures(failures);
            } catch (Exception e) {
                log.warn("解析批次失败明细失败，batchId={}", batchId, e);
            }
        }
        // 从行级记录聚合识别任务列表与跳过行数：前端超时恢复后可凭 tasks 恢复轮询（P2-15）
        List<ExcelImportRow> rows = excelImportRowService.listByBatch(batchId);
        if (rows == null) {
            rows = List.of();
        }
        List<ExcelAiImportResult.TaskLink> tasks = new ArrayList<>();
        int skippedCount = 0;
        int processedRows = 0;
        for (ExcelImportRow row : rows) {
            if (StringUtils.hasText(row.getAiTaskId()) && StringUtils.hasText(row.getGeneratedRspuId())) {
                tasks.add(new ExcelAiImportResult.TaskLink(row.getAiTaskId(), row.getGeneratedRspuId()));
            }
            if ("skipped".equals(row.getStatus())) {
                skippedCount++;
            }
            // 终态行计入已处理进度：importing 期间前端据此渲染进度条，避免裸转圈无反馈
            if ("success".equals(row.getStatus()) || "failed".equals(row.getStatus())
                || "skipped".equals(row.getStatus())) {
                processedRows++;
            }
        }
        response.setTasks(tasks);
        response.setSkippedCount(skippedCount);
        response.setProcessedRows(processedRows);
        return response;
    }

    /**
     * 查询导入批次的全量预览数据（导入前数据清洗用）。
     *
     * @param batchId 批次 ID
     * @return 全量预览数据
     */
    public ExcelAiPreviewDataResponse getPreviewData(String batchId) {
        return getPreviewData(batchId, null);
    }

    /** 按当前选定的字段映射生成清洗预览；缺省时使用批次初始映射。 */
    public ExcelAiPreviewDataResponse getPreviewData(String batchId, Map<String, String> confirmedMapping) {
        ExcelImportBatch batch = batchMapper.selectById(batchId);
        if (batch == null) {
            throw new BusinessException("导入批次不存在: " + batchId);
        }
        ExcelAiPreviewDataResponse response = new ExcelAiPreviewDataResponse();
        response.setBatchId(batchId);
        // 批次当前 Preview Revision 指针（P0-B2）：前端恢复清洗页上下文时作为编辑命令的 expectedRevision 基准
        response.setPreviewRevision(batch.getPreviewRevision());

        List<Map<String, String>> rawDataRows = loadRawDataRows(batch);
        response.setTotalRows(rawDataRows.size());
        if (rawDataRows.isEmpty()) {
            response.setHeaders(new ArrayList<>());
            response.setRows(new ArrayList<>());
            return response;
        }

        Map<String, String> mapping = confirmedMapping != null && !confirmedMapping.isEmpty()
            ? sanitizeMapping(confirmedMapping) : loadColumnMapping(batch);

        // 预览阶段同时需要图片与物理布局：一次性读取文件字节，避免重复从 storage 拉取/解析
        byte[] fileBytes = null;
        if (StringUtils.hasText(batch.getStoragePath())) {
            try (InputStream in = storageService.get(batch.getStoragePath())) {
                fileBytes = in.readAllBytes();
            } catch (Exception e) {
                log.warn("预览读取批次文件失败，batchId={}", batch.getBatchId(), e);
            }
        }
        EmbeddedImagesResult embeddedImagesResult = loadEmbeddedImages(fileBytes, batch.getFileName(), batch.getBatchId());
        PhysicalLayout physicalLayout = loadPhysicalLayout(fileBytes, batch);

        // 型号/品名/品类列向下填充（纵向合并单元格语义），确保预览页同一型号模块行都能显示外部编码
        forwardFillKeyColumns(rawDataRows, mapping, physicalLayout);
        int sheetIndex = batch.getSheetIndex() != null ? batch.getSheetIndex() : 0;
        Set<Integer> imageColumns = physicalLayout != null ? physicalLayout.imageColumns() : Collections.emptySet();

        // 表头顺序以物理表头为准（A7）：previewRows 经 JSONB 存储后键序不保序，
        // 不能取 keySet；物理布局不可得（原始文件缺失/解析失败）时回退 keySet 旧行为。
        // 与 preview 接口（buildMappingResponse 按物理列序输出表头）口径一致
        List<String> headers = new ArrayList<>();
        if (physicalLayout != null && !physicalLayout.orderedHeaders().isEmpty()) {
            headers.addAll(physicalLayout.orderedHeaders());
        } else {
            for (String key : rawDataRows.get(0).keySet()) {
                if (key.startsWith("__")) {
                    continue;
                }
                headers.add(key);
            }
        }
        response.setHeaders(headers);

        // 加载用户在数据清洗页对该批次各行设置的覆盖图片（临时图片 key 列表）
        Map<Integer, List<String>> rowOverrideImages = loadRowOverrideImages(batchId);

        var entryKeys="entry_draft".equals(batch.getStatus())?computeLogicalGroupKeys(rawDataRows,mapping):null;
        List<PreviewDataRow> rows = new ArrayList<>();
        Map<Integer, String> groupingCodes = new HashMap<>();
        for (int i = 0; i < rawDataRows.size(); i++) {
            Map<String, String> rawRow = rawDataRows.get(i);
            PreviewDataRow row = new PreviewDataRow();
            String rowIndexStr = rawRow.getOrDefault("__rowIndex__", "");
            int displayRowIndex = StringUtils.hasText(rowIndexStr) ? Integer.parseInt(rowIndexStr) : (i + 2);
            row.setRowIndex(displayRowIndex);
            row.setModelStart("true".equals(rawRow.get("__modelStart__")));
            row.setSystemExcluded(isNoteOrEmptyRow(rawRow, mapping)
                || isRepeatedHeaderRow(rawRow) || isPriceGradeHeaderRow(rawRow)
                || isComboSummaryRow(rawRow, mapping));
            Map<String, String> rawValues = new LinkedHashMap<>();
            Map<String, String> mappedFieldByHeader = new LinkedHashMap<>();
            for (String header : headers) {
                rawValues.put(header, rawRow.getOrDefault(header, ""));
                mappedFieldByHeader.put(header, mapping.get(header));
            }
            if (entryKeys!=null) {
                row.setEntryGroup(entryKeys.get(i));
                row.setSystemExcluded(entryKeys.get(i)==null);
                String structure=EntryAttributes.structure(rawRow,mapping);
                row.setSuggestedStructure(structure);
                row.setEntryRole(structure.contains("模块") && !structure.contains("组合")?"module":rawRow.get("__entryRole__"));
                row.setSuggestedName(EntryAttributes.name(rawRow,resolveRowProductName(rawRow,mapping),batch.getFileName()));
                row.setSuggestedFinish(EntryAttributes.finish(rawRow));
                row.setColorOptions(EntryAttributes.colors(rawRow));
                row.setInherited(EntryAttributes.inherited(rawRow));
                row.setFormulaStatus(EntryAttributes.formulas(rawRow));
            }
            String groupingCode = resolveRowGroupingCode(rawRow, mapping);
            if (StringUtils.hasText(groupingCode)) {
                groupingCodes.put(displayRowIndex, groupingCode);
            }
            row.setRawValues(rawValues);
            row.setMappedFieldByHeader(mappedFieldByHeader);
            row.setImages(buildPreviewRowImages(batch.getBatchId(), displayRowIndex, sheetIndex, headers, imageColumns,
                embeddedImagesResult.images()));
            row.setOverrideImageAssetIds(rowOverrideImages.getOrDefault(displayRowIndex, List.of()));
            rows.add(row);
        }
        response.setRows(rows);

        List<PreviewDataGroup> groups = buildPreviewDataGroups(rows, mapping, headers, groupingCodes);
        response.setGroups(groups);
        response.setProductHeaders(headers.stream()
            .filter(h -> isProductLevelHeader(h, mapping))
            .collect(Collectors.toList()));
        response.setVariantHeaders(headers.stream()
            .filter(h -> !isProductLevelHeader(h, mapping))
            .collect(Collectors.toList()));
        return response;
    }

    /**
     * 按型号或纵向合并的商品名称把预览行聚合成商品组。
     *
     * <p>没有 externalCode 且被判定为说明/空行的数据不进入商品组，避免页脚、空白行、重复表头行
     * 在清洗页显示为「第 X 行」商品。</p>
     */
    private List<PreviewDataGroup> buildPreviewDataGroups(List<PreviewDataRow> rows, Map<String, String> mapping,
                                                          List<String> headers, Map<Integer, String> groupingCodes) {
        Map<String, List<PreviewDataRow>> grouped = new LinkedHashMap<>();
        Map<String, String> groupKeyByModelAndName = new HashMap<>();
        String lastCode = null;
        String lastIdentity = null;
        String lastGroupKey = null;
        int sequence = 0;
        for (PreviewDataRow row : rows) {
            if (row.isSystemExcluded()) {
                continue;
            }
            if (row.getEntryGroup()!=null) {
                grouped.computeIfAbsent(row.getEntryGroup(),key -> new ArrayList<>()).add(row);
                continue;
            }
            String externalCode = groupingCodes.get(row.getRowIndex());
            boolean hasCode = StringUtils.hasText(externalCode);
            if (!StringUtils.hasText(externalCode)) {
                // 无外部编码的行：若是说明/空行/重复表头，直接跳过；否则按行号兜底保留
                if (isNoteOrEmptyRow(row.getRawValues(), mapping) || isRepeatedHeaderRow(row.getRawValues())) {
                    continue;
                }
                externalCode = "__ROW_" + row.getRowIndex() + "__";
            }
            String identity = row.isModelStart() || !externalCode.equals(lastCode)
                ? modelAndNameIdentity(externalCode, row.getRawValues(), mapping)
                : lastIdentity;
            boolean compositeStart = row.isModelStart() && !identity.equals(externalCode);
            String currentKey = hasCode && externalCode.equals(lastCode)
                && (!compositeStart || identity.equals(lastIdentity)) ? lastGroupKey : null;
            if (currentKey == null && compositeStart) {
                currentKey = groupKeyByModelAndName.get(identity);
            }
            if (currentKey == null) {
                currentKey = "G" + sequence++;
            }
            if (compositeStart) {
                groupKeyByModelAndName.putIfAbsent(identity, currentKey);
            }
            grouped.computeIfAbsent(currentKey, k -> new ArrayList<>()).add(row);
            lastCode = hasCode ? externalCode : null;
            lastIdentity = hasCode ? identity : null;
            lastGroupKey = hasCode ? currentKey : null;
        }

        List<PreviewDataGroup> groups = new ArrayList<>();
        for (List<PreviewDataRow> members : grouped.values()) {
            PreviewDataRow representative = members.get(0);
            PreviewDataGroup group = new PreviewDataGroup();
            setPreviewProductIdentity(group, representative.getRawValues(), mapping);
            group.setRepresentativeRowIndex(representative.getRowIndex());
            // Excel 浮动图片的锚点不一定在型号首行：合并的产品图样跨多行时，
            // 首行可能只有模块示例图。商品卡片只选图片列的主图候选。
            members.stream()
                .filter(member -> member.getImages().stream().anyMatch(PreviewDataRow.PreviewRowImage::isPrimaryCandidate))
                .findFirst()
                .ifPresent(imageRow -> {
                    group.setImageRowIndex(imageRow.getRowIndex());
                    group.setImages(imageRow.getImages().stream()
                        .filter(PreviewDataRow.PreviewRowImage::isPrimaryCandidate).toList());
                });
            group.setOverrideImageAssetIds(representative.getOverrideImageAssetIds());

            Map<String, String> productRawValues = new LinkedHashMap<>();
            Map<String, String> productMappedFieldByHeader = new LinkedHashMap<>();
            for (String header : headers) {
                if (isProductLevelHeader(header, mapping)) {
                    productRawValues.put(header, representative.getRawValues().getOrDefault(header, ""));
                    productMappedFieldByHeader.put(header, mapping.get(header));
                }
            }
            group.setProductRawValues(productRawValues);
            group.setProductMappedFieldByHeader(productMappedFieldByHeader);

            List<PreviewDataVariant> variants = new ArrayList<>();
            for (PreviewDataRow member : members) {
                PreviewDataVariant variant = new PreviewDataVariant();
                variant.setRowIndex(member.getRowIndex());
                variant.setImages(member.getImages().stream()
                    .filter(image -> !image.isPrimaryCandidate()).toList());
                Map<String, String> variantRawValues = new LinkedHashMap<>();
                Map<String, String> variantMappedFieldByHeader = new LinkedHashMap<>();
                for (String header : headers) {
                    if (!isProductLevelHeader(header, mapping)) {
                        variantRawValues.put(header, member.getRawValues().getOrDefault(header, ""));
                        variantMappedFieldByHeader.put(header, mapping.get(header));
                    }
                }
                variant.setRawValues(variantRawValues);
                variant.setMappedFieldByHeader(variantMappedFieldByHeader);
                variants.add(variant);
            }
            group.setVariants(variants);
            groups.add(group);
        }
        return groups;
    }

    private void setPreviewProductIdentity(PreviewDataGroup group, Map<String, String> rawValues,
                                           Map<String, String> mapping) {
        Map<String, String> displayValues = new LinkedHashMap<>(rawValues);
        for (Map.Entry<String, String> entry : displayValues.entrySet()) {
            String fields = mapping.get(entry.getKey());
            if (entry.getValue() != null && mapsField(fields, "externalCode") && mapsField(fields, "productName")) {
                // 用空格表达复合列中的换行分隔，保留原单元格供清洗编辑。
                entry.setValue(entry.getValue().strip().replaceFirst("\\R", " "));
            }
        }
        String model = resolveRowExternalCode(displayValues, mapping);
        String name = resolveRowProductName(displayValues, mapping);
        group.setExternalCode(Objects.toString(model, ""));
        group.setProductName(Objects.equals(name, model) ? null : name);
    }

    private boolean isProductLevelHeader(String header, Map<String, String> mapping) {
        String field = mapping.get(header);
        if (!StringUtils.hasText(field)) {
            return false;
        }
        return List.of(field.split(",")).stream()
            .map(String::trim)
            .anyMatch(ExcelAiStandardFields.PRODUCT_LEVEL_FIELDS::contains);
    }

    private Map<Integer, List<String>> loadRowOverrideImages(String batchId) {
        return parseRowOverrideImages(batchId, false);
    }

    /**
     * 备份批次下所有行级覆盖图片（重新初始化行记录前调用）。
     */
    private Map<Integer, List<String>> preserveRowOverrideImages(String batchId) {
        return parseRowOverrideImages(batchId, true);
    }

    private Map<Integer, List<String>> parseRowOverrideImages(String batchId, boolean logOnEmpty) {
        Map<Integer, List<String>> result = new HashMap<>();
        try {
            List<ExcelImportRow> rows = excelImportRowService.listByBatch(batchId);
            for (ExcelImportRow importRow : rows) {
                if (!StringUtils.hasText(importRow.getOverrideImageAssetIds())) {
                    continue;
                }
                List<String> keys = objectMapper.readValue(importRow.getOverrideImageAssetIds(),
                    new TypeReference<List<String>>() {
                    });
                if (keys != null && !keys.isEmpty() && importRow.getExcelRowNumber() != null) {
                    result.put(importRow.getExcelRowNumber(), keys);
                }
            }
        } catch (Exception e) {
            log.warn("解析行覆盖图片失败，batchId={}", batchId, e);
        }
        return result;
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
        ExcelImportBatch batch = getAccessibleBatch(batchId);
        if (rowIndex < 1) {
            return List.of();
        }
        int sheetIndex = batch.getSheetIndex() != null ? batch.getSheetIndex() : 0;

        if ("entry_draft".equals(batch.getStatus())) {
            var override = loadRowOverrideImages(batchId).getOrDefault(rowIndex,List.of());
            if (!override.isEmpty()) {
                var result = new ArrayList<PreviewDataRow.PreviewRowImage>();
                for (var key : override) {
                    var image = loadPreviewImage(batchId,key);
                    if (image==null) throw new BusinessException("补充图已失效，请重新选择");
                    var item = new PreviewDataRow.PreviewRowImage();
                    item.setImageKey(key);
                    item.setContentHash(hashBytes(image.bytes()));
                    item.setByteSize(image.bytes().length);
                    item.setThumbnailBase64(createThumbnailBase64(image.bytes(),image.contentType().substring(6),120,120));
                    result.add(item);
                }
                return result;
            }
        }

        // 优先从 getPreviewData 阶段写入的本地临时文件缓存读取原图，
        // 避免每个按行请求都重新解析整个 Excel（大文件并发时会导致 OOM）。
        List<PreviewRowImageRef> refs = listCachedPreviewImages(batchId, sheetIndex, rowIndex - 1);
        if (refs.isEmpty()) {
            // 缓存未命中：可能是缓存过期或 getPreviewData 失败，回退到重新解析 Excel（仅当前行）。
            // 提取后把全量结果写回缓存（5.9 遗留收口）：否则 N 行缓存未命中 = N 次整文件解析，
            // 虽单次提取有 maxTotalImageMb 上限截断，重复解析的 CPU/IO 与瞬时堆占用仍会叠加
            byte[] fileBytes = readBatchFileBytes(batch);
            if (fileBytes == null || fileBytes.length == 0) {
                return List.of();
            }
            EmbeddedImagesResult embeddedImagesResult = loadEmbeddedImages(fileBytes, batch.getFileName(), batchId);
            writeBackEmbeddedImagesToCache(batchId, embeddedImagesResult);
            String key = sheetIndex + "," + (rowIndex - 1);
            List<ExcelImageExtractor.EmbeddedImage> rowImages = embeddedImagesResult.images().getOrDefault(key, List.of());
            List<PreviewDataRow.PreviewRowImage> result = new ArrayList<>();
            for (int i = 0; i < rowImages.size(); i++) {
                ExcelImageExtractor.EmbeddedImage img = rowImages.get(i);
                if (isUnsupportedWebImageFormat(img.extension())) {
                    continue;
                }
                String thumbnail = createThumbnailBase64(img.bytes(), img.extension(), 120, 120);
                if (!StringUtils.hasText(thumbnail)) {
                    continue;
                }
                PreviewDataRow.PreviewRowImage previewImage = new PreviewDataRow.PreviewRowImage();
                previewImage.setImageKey(buildPreviewImageKey(sheetIndex, rowIndex - 1, img.colIndex(), i));
            previewImage.setContentHash(hashBytes(img.bytes()));
                previewImage.setThumbnailBase64(thumbnail);
                previewImage.setByteSize(img.bytes().length);
                result.add(previewImage);
            }
            return result;
        }

        List<PreviewDataRow.PreviewRowImage> result = new ArrayList<>();
        for (PreviewRowImageRef ref : refs) {
            byte[] bytes = loadCachedPreviewImage(batchId, ref.imageKey());
            if (bytes == null || bytes.length == 0) {
                continue;
            }
            String thumbnail = createThumbnailBase64(bytes, ref.extension(), 120, 120);
            if (!StringUtils.hasText(thumbnail)) {
                continue;
            }
            PreviewDataRow.PreviewRowImage previewImage = new PreviewDataRow.PreviewRowImage();
            previewImage.setImageKey(ref.imageKey());
            previewImage.setContentHash(hashBytes(bytes));
            previewImage.setThumbnailBase64(thumbnail);
            previewImage.setByteSize(bytes.length);
            result.add(previewImage);
        }
        return result;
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
        assertBatchEditable(getAccessibleBatch(batchId));
        if (file == null || file.isEmpty()) {
            throw new BusinessException("上传图片不能为空");
        }
        String extension = resolveExtension(file.getContentType());
        String tempImageKey = IdGenerator.imageId();
        String objectKey = previewUploadObjectKey(batchId, tempImageKey, extension);
        try {
            storageService.store(file.getInputStream(), objectKey, file.getSize(), file.getContentType());
        } catch (IOException e) {
            log.error("上传预览图片失败，batchId={}", batchId, e);
            throw new BusinessException("上传预览图片失败: " + safeErrorMessage(e));
        }
        return tempImageKey;
    }

    /**
     * 读取数据清洗阶段上传的临时图片（字节 + 按实际存储扩展名解析的内容类型）。
     *
     * @param batchId      导入批次 ID
     * @param tempImageKey 临时图片 key
     * @return 图片内容与 Content-Type；不存在时返回 null
     */
    public PreviewImageContent loadPreviewImage(String batchId, String tempImageKey) {
        getAccessibleBatch(batchId);
        if (!StringUtils.hasText(tempImageKey)) {
            return null;
        }
        // 临时图片扩展名在存储时已规范化为 web 格式；按 key 反查文件，
        // 命中哪个扩展名就按该扩展名回 Content-Type（不再由调用方猜默认 jpeg）
        for (String ext : List.of("jpeg", "png", "gif", "webp")) {
            String objectKey = previewUploadObjectKey(batchId, tempImageKey, ext);
            try (InputStream in = storageService.get(objectKey)) {
                return new PreviewImageContent(in.readAllBytes(), previewImageContentType(ext));
            } catch (IOException e) {
                // 该扩展名不存在，继续尝试下一个
            }
        }
        return null;
    }

    /**
     * 数据清洗写操作前置状态校验（A8）：仅 pending 批次允许编辑；
     * importing/done/failed 一律拒绝，防止导入进行中/结束后清洗页继续写脏数据。
     *
     * @param batch 已完成归属校验的批次
     * @throws BusinessException 批次非 pending 状态（400）
     */
    public void assertBatchEditable(ExcelImportBatch batch) {
        if (!"pending".equals(batch.getStatus()) && !"entry_draft".equals(batch.getStatus())) {
            throw new BusinessException("批次正在导入中或已结束，不能再编辑（当前状态: " + batch.getStatus() + "）");
        }
    }

    private String previewImageContentType(String extension) {
        return switch (extension.toLowerCase()) {
            case "png" -> "image/png";
            case "gif" -> "image/gif";
            case "webp" -> "image/webp";
            default -> "image/jpeg";
        };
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
        ExcelImportBatch editable = getAccessibleBatch(batchId);
        assertBatchEditable(editable);
        if ("entry_draft".equals(editable.getStatus())) {
            assertBatchEditable(batchMapper.selectForUpdate(batchId));
            if (batchMapper.isEntryLocked(batchId, rowIndex)) throw new BusinessException("已提交的商品不能修改图片");
        }
        ExcelImportRow row = excelImportRowService.findByBatchAndRowNumber(batchId, rowIndex);
        Long rowId;
        if (row == null) {
            // 数据清洗阶段（导入前）ExcelImportRow 尚未创建，需要占位行来持久化覆盖图。
            // 导入主流程开始时会整体删除重建行记录，并通过 preserveRowOverrideImages 恢复覆盖图。
            rowId = excelImportRowService.createPreviewPlaceholderRow(batchId, rowIndex);
        } else {
            rowId = row.getRowId();
        }
        if (rowId == null) {
            throw new BusinessException("导入行不存在: batchId=" + batchId + ", rowIndex=" + rowIndex);
        }
        List<String> effective = tempImageKeys == null ? List.of()
            : tempImageKeys.stream().filter(StringUtils::hasText).distinct().toList();
        excelImportRowService.updateImageOverrides(rowId, effective);
    }

    /**
     * 将源行的全部图片（用户覆盖图 + Excel 内嵌图）克隆到目标行的覆盖图列表。
     *
     * <p>Excel 内嵌图会先从预览缓存读取原图字节，再写入预览上传临时存储并生成新的 key，
     * 保证目标行拥有独立的覆盖图副本。若缓存缺失（如长时间未操作被清理），会回退到重新解析
     * 原始 Excel 文件读取该行的内嵌图。</p>
     *
     * @param batchId        导入批次 ID
     * @param sourceRowIndex 源行号（1-based）
     * @param targetRowIndex 目标行号（1-based）
     * @return 目标行最终生效的覆盖图 key 列表
     */
    @Transactional
    public List<String> cloneRowImages(String batchId, int sourceRowIndex, int targetRowIndex) {
        assertBatchEditable(getAccessibleBatch(batchId));
        if (sourceRowIndex < 1 || targetRowIndex < 1) {
            throw new BusinessException("行号必须大于 0");
        }
        if (sourceRowIndex == targetRowIndex) {
            throw new BusinessException("源行与目标行不能相同");
        }
        ExcelImportBatch batch = batchMapper.selectById(batchId);
        if (batch == null) {
            throw new BusinessException("导入批次不存在: " + batchId);
        }
        int sheetIndex = batch.getSheetIndex() != null ? batch.getSheetIndex() : 0;
        int sourcePhysicalRow = sourceRowIndex - 1;
        List<String> clonedKeys = new ArrayList<>();

        // 1. 复用源行的用户覆盖图 key（同一 batch 内的临时文件可直接引用）
        Map<Integer, List<String>> overrideImages = loadRowOverrideImages(batchId);
        List<String> sourceOverrides = overrideImages.getOrDefault(sourceRowIndex, List.of());
        clonedKeys.addAll(sourceOverrides);
        log.info("复制行图片开始，batchId={}, sourceRow={}, targetRow={}, sourceOverrides={}, hasEmbeddedCache={}",
            batchId, sourceRowIndex, targetRowIndex, sourceOverrides.size(),
            !listCachedPreviewImages(batchId, sheetIndex, sourcePhysicalRow).isEmpty());

        // 2. 把源行的 Excel 内嵌图原图写入临时上传存储，生成新的覆盖图 key
        List<PreviewRowImageRef> embeddedRefs = listCachedPreviewImages(batchId, sheetIndex, sourcePhysicalRow);
        boolean cacheHit = !embeddedRefs.isEmpty();
        for (PreviewRowImageRef ref : embeddedRefs) {
            byte[] bytes = loadCachedPreviewImage(batchId, ref.imageKey());
            if (bytes == null || bytes.length == 0) {
                log.warn("复制行图片缓存读取为空，batchId={}, sourceRow={}, imageKey={}", batchId, sourceRowIndex, ref.imageKey());
                continue;
            }
            String newKey = storeClonedPreviewImage(batchId, bytes, ref.extension());
            if (newKey != null) {
                clonedKeys.add(newKey);
            }
        }

        // 3. 缓存缺失时回退：直接解析原始 Excel 读取该行内嵌图
        if (!cacheHit) {
            log.info("复制行图片缓存未命中，回退解析 Excel，batchId={}, sourceRow={}", batchId, sourceRowIndex);
            byte[] fileBytes = readBatchFileBytes(batch);
            if (fileBytes != null && fileBytes.length > 0) {
                EmbeddedImagesResult embeddedImagesResult = loadEmbeddedImages(fileBytes, batch.getFileName(), batchId);
                String key = sheetIndex + "," + sourcePhysicalRow;
                List<ExcelImageExtractor.EmbeddedImage> rowImages = embeddedImagesResult.images().getOrDefault(key, List.of());
                for (ExcelImageExtractor.EmbeddedImage img : rowImages) {
                    if (isUnsupportedWebImageFormat(img.extension())) {
                        continue;
                    }
                    String newKey = storeClonedPreviewImage(batchId, img.bytes(), img.extension());
                    if (newKey != null) {
                        clonedKeys.add(newKey);
                    }
                }
            }
        }

        List<String> effective = clonedKeys.stream().filter(StringUtils::hasText).distinct().toList();
        setRowImageOverrides(batchId, targetRowIndex, effective);
        log.info("复制行图片完成，batchId={}, sourceRow={}, targetRow={}, clonedCount={}",
            batchId, sourceRowIndex, targetRowIndex, effective.size());
        return effective;
    }

    /**
     * 把图片字节写入预览上传临时存储，返回新的临时图片 key；失败时返回 null。
     */
    private String storeClonedPreviewImage(String batchId, byte[] bytes, String extension) {
        String newKey = IdGenerator.imageId();
        String normalizedExt = normalizeImageFormat(extension);
        String objectKey = previewUploadObjectKey(batchId, newKey, normalizedExt);
        String contentType = switch (normalizedExt.toLowerCase()) {
            case "png" -> "image/png";
            case "gif" -> "image/gif";
            case "webp" -> "image/webp";
            default -> "image/jpeg";
        };
        try {
            storageService.store(new ByteArrayInputStream(bytes), objectKey, bytes.length, contentType);
            return newKey;
        } catch (IOException e) {
            log.warn("克隆行图片写入存储失败，batchId={}, objectKey={}", batchId, objectKey, e);
            return null;
        }
    }

    private String previewUploadObjectKey(String batchId, String tempImageKey, String extension) {
        return PREVIEW_UPLOAD_IMAGE_PREFIX + "/" + sanitizeFileName(batchId) + "/"
            + sanitizeFileName(tempImageKey) + "." + normalizeImageFormat(extension);
    }

    /**
     * 清理数据清洗阶段的全部临时文件（导入完成后调用）。
     *
     * <p>覆盖两类残留：①存储端 {@code preview-images/{batchId}/} 前缀下的全部上传临时图
     * ——含上传后未挂到任何行的残留（原 cleanPreviewUploadImages 只按 overrideImages 清单
     * 逐个删除，清单外的残留永不删除）；②tmpdir 下 {@code rsdp-preview-images/{batchId}}
     * 行图缓存目录（原仅在启动时按 2 小时龄期清理）。已被导入迁移到正式 {@code images/}
     * 路径的覆盖图不受影响。单步失败只记日志，不阻断导入主流程。</p>
     *
     * @param batchId 批次 ID
     */
    private void cleanBatchPreviewTempFiles(String batchId) {
        try {
            int deleted = storageService.deleteByPrefix(
                PREVIEW_UPLOAD_IMAGE_PREFIX + "/" + sanitizeFileName(batchId) + "/");
            if (deleted > 0) {
                log.info("清理预览上传临时图片 {} 个，batchId={}", deleted, batchId);
            }
        } catch (Exception e) {
            log.warn("清理预览上传临时图片失败，batchId={}", batchId, e);
        }
        try {
            Path cacheDir = Paths.get(System.getProperty("java.io.tmpdir"), PREVIEW_IMAGE_CACHE_DIR,
                sanitizeFileName(batchId));
            if (Files.exists(cacheDir)) {
                deleteDirectory(cacheDir);
                log.info("清理预览行图缓存目录，batchId={}", batchId);
            }
        } catch (Exception e) {
            log.warn("清理预览行图缓存失败，batchId={}", batchId, e);
        }
    }

    private String toJsonList(List<String> list) {
        if (list == null || list.isEmpty()) {
            return "[]";
        }
        try {
            return objectMapper.writeValueAsString(list);
        } catch (Exception e) {
            log.warn("序列化字符串列表失败", e);
            return "[]";
        }
    }

    byte[] readBatchFileBytes(ExcelImportBatch batch) {
        if (!StringUtils.hasText(batch.getStoragePath())) {
            return null;
        }
        try (InputStream in = storageService.get(batch.getStoragePath())) {
            return in.readAllBytes();
        } catch (Exception e) {
            log.warn("读取批次文件失败，batchId={}", batch.getBatchId(), e);
            return null;
        }
    }

    Map<String, String> loadColumnMapping(ExcelImportBatch batch) {
        if (!StringUtils.hasText(batch.getColumnMapping())) {
            return new HashMap<>();
        }
        try {
            return objectMapper.readValue(batch.getColumnMapping(), new TypeReference<Map<String, String>>() {
            });
        } catch (Exception e) {
            log.warn("解析批次字段映射失败，batchId={}", batch.getBatchId(), e);
            return new HashMap<>();
        }
    }

    /**
     * 为预览行构建内嵌图片元数据，并把原图字节写入本地临时文件缓存，
     * 供按行懒加载缩略图时直接读取，避免每次请求都重新解析整个 Excel。
     *
     * @param batchId          导入批次 ID
     * @param displayRowIndex  展示行号（1-based）
     * @param sheetIndex       工作表索引
     * @param headers          原始表头列表（按物理列顺序）
     * @param imageColumns     图片列物理索引集合
     * @param embeddedImages   Excel 内嵌图片（key = sheetIndex,physicalRowIndex）
     * @return 该行图片元数据列表
     */
    private List<PreviewDataRow.PreviewRowImage> buildPreviewRowImages(String batchId, int displayRowIndex, int sheetIndex,
                                                                       List<String> headers, Set<Integer> imageColumns,
                                                                       Map<String, List<ExcelImageExtractor.EmbeddedImage>> embeddedImages) {
        List<PreviewDataRow.PreviewRowImage> result = new ArrayList<>();
        if (embeddedImages == null || embeddedImages.isEmpty()) {
            return result;
        }
        // displayRowIndex 是 1-based，embeddedImages key 使用 0-based 物理行号
        int physicalRowIndex = displayRowIndex - 1;
        String key = sheetIndex + "," + physicalRowIndex;
        List<ExcelImageExtractor.EmbeddedImage> rowImages = embeddedImages.get(key);
        if (rowImages == null || rowImages.isEmpty()) {
            return result;
        }
        for (int i = 0; i < rowImages.size(); i++) {
            ExcelImageExtractor.EmbeddedImage img = rowImages.get(i);
            if (isUnsupportedWebImageFormat(img.extension())) {
                continue;
            }
            String imageKey = buildPreviewImageKey(sheetIndex, physicalRowIndex, img.colIndex(), i);
            cachePreviewImage(batchId, imageKey, img.extension(), img.bytes());
            PreviewDataRow.PreviewRowImage previewImage = new PreviewDataRow.PreviewRowImage();
            previewImage.setImageKey(imageKey);
            previewImage.setContentHash(hashBytes(img.bytes()));
            String header = img.colIndex() >= 0 && img.colIndex() < headers.size()
                ? headers.get(img.colIndex())
                : "图片";
            previewImage.setColumnHeader(header);
            previewImage.setPrimaryCandidate(imageColumns.contains(img.colIndex()));
            previewImage.setByteSize(img.bytes().length);
            result.add(previewImage);
        }
        return result;
    }

    /**
     * 缓存未命中回退整文件解析后，把提取结果写回行图缓存（best-effort），
     * 让后续行的懒加载请求直接命中缓存，不再逐行重复整文件解析。
     *
     * @param batchId 批次 ID
     * @param result  内嵌图片提取结果（key 为 "sheetIndex,rowIndex"）
     */
    private void writeBackEmbeddedImagesToCache(String batchId, EmbeddedImagesResult result) {
        if (result == null || result.images() == null || result.images().isEmpty()) {
            return;
        }
        for (Map.Entry<String, List<ExcelImageExtractor.EmbeddedImage>> entry : result.images().entrySet()) {
            String[] parts = entry.getKey().split(",");
            if (parts.length != 2) {
                continue;
            }
            int sheetIndex;
            int rowIndex;
            try {
                sheetIndex = Integer.parseInt(parts[0]);
                rowIndex = Integer.parseInt(parts[1]);
            } catch (NumberFormatException e) {
                continue;
            }
            List<ExcelImageExtractor.EmbeddedImage> rowImages = entry.getValue();
            for (int i = 0; i < rowImages.size(); i++) {
                ExcelImageExtractor.EmbeddedImage img = rowImages.get(i);
                if (isUnsupportedWebImageFormat(img.extension())) {
                    continue;
                }
                cachePreviewImage(batchId, buildPreviewImageKey(sheetIndex, rowIndex, img.colIndex(), i),
                    img.extension(), img.bytes());
            }
        }
    }

    private String buildPreviewImageKey(int sheetIndex, int physicalRowIndex, int colIndex, int imageIndex) {
        return sheetIndex + "," + physicalRowIndex + "," + colIndex + "," + imageIndex;
    }

    /**
     * 预览图片临时文件引用（用于按 sheet/行 列取缓存）。
     */
    private record PreviewRowImageRef(String imageKey, String extension) {
    }

    /**
     * 把预览阶段提取出的原图字节写入本地临时文件缓存。
     */
    private void cachePreviewImage(String batchId, String imageKey, String extension, byte[] bytes) {
        if (!StringUtils.hasText(batchId) || !StringUtils.hasText(imageKey) || bytes == null || bytes.length == 0) {
            return;
        }
        try {
            Path dir = previewImageCacheDir(batchId);
            Files.createDirectories(dir);
            String ext = normalizeImageFormat(extension);
            Path file = dir.resolve(sanitizeFileName(imageKey) + "." + ext);
            Files.write(file, bytes);
        } catch (Exception e) {
            log.warn("写入预览图片缓存失败，batchId={}, imageKey={}", batchId, imageKey, e);
        }
    }

    /**
     * 从本地临时文件缓存读取原图字节。
     */
    private byte[] loadCachedPreviewImage(String batchId, String imageKey) {
        if (!StringUtils.hasText(batchId) || !StringUtils.hasText(imageKey)) {
            return null;
        }
        try {
            Path dir = previewImageCacheDir(batchId);
            String baseName = sanitizeFileName(imageKey);
            // 缓存文件扩展名在写入时已规范化为 web 格式
            for (String ext : List.of("png", "jpeg", "gif", "webp")) {
                Path file = dir.resolve(baseName + "." + ext);
                if (Files.exists(file)) {
                    return Files.readAllBytes(file);
                }
            }
        } catch (Exception e) {
            log.warn("读取预览图片缓存失败，batchId={}, imageKey={}", batchId, imageKey, e);
        }
        return null;
    }

    /**
     * 列出指定 sheet + 物理行在本地缓存中的所有图片引用。
     */
    private List<PreviewRowImageRef> listCachedPreviewImages(String batchId, int sheetIndex, int physicalRowIndex) {
        if (!StringUtils.hasText(batchId)) {
            return List.of();
        }
        String prefix = sheetIndex + "," + physicalRowIndex + ",";
        Path dir = previewImageCacheDir(batchId);
        if (!Files.exists(dir)) {
            return List.of();
        }
        List<PreviewRowImageRef> result = new ArrayList<>();
        try (var stream = Files.list(dir)) {
            stream.forEach(file -> {
                String name = file.getFileName().toString();
                if (!name.startsWith(prefix) || !name.contains(".")) {
                    return;
                }
                String key = name.substring(0, name.lastIndexOf('.'));
                String ext = name.substring(name.lastIndexOf('.') + 1);
                result.add(new PreviewRowImageRef(key, ext));
            });
        } catch (Exception e) {
            log.warn("列取预览图片缓存失败，batchId={}", batchId, e);
        }
        // 按 imageKey 中的 sheetIndex,physicalRowIndex,colIndex,imageIndex 做数值排序，
        // 避免字典序导致 "10" < "2"，从而保证缩略图/克隆顺序与 buildPreviewRowImages 一致。
        result.sort(Comparator.comparing(PreviewRowImageRef::imageKey, ExcelAiImportService::compareImageKeys));
        return result;
    }

    /**
     * 比较两个预览图片 key 的数值顺序。
     *
     * <p>key 格式为 {@code sheetIndex,physicalRowIndex,colIndex,imageIndex}，
     * 必须按整数逐段比较；单纯字符串比较会出现 "10" < "2" 的错误。</p>
     */
    static int compareImageKeys(String k1, String k2) {
        String[] p1 = k1.split(",");
        String[] p2 = k2.split(",");
        int len = Math.min(p1.length, p2.length);
        for (int i = 0; i < len; i++) {
            int cmp = Integer.compare(Integer.parseInt(p1[i]), Integer.parseInt(p2[i]));
            if (cmp != 0) {
                return cmp;
            }
        }
        return Integer.compare(p1.length, p2.length);
    }

    private Path previewImageCacheDir(String batchId) {
        return Paths.get(System.getProperty("java.io.tmpdir"), PREVIEW_IMAGE_CACHE_DIR, sanitizeFileName(batchId));
    }

    private String sanitizeFileName(String name) {
        if (name == null) {
            return "unknown";
        }
        return name.replaceAll("[^a-zA-Z0-9,\\-_]", "_");
    }

    private String extensionFromImageKey(String imageKey) {
        if (!StringUtils.hasText(imageKey)) {
            return "png";
        }
        // imageKey 本身不含扩展名，按缓存写入规则反查文件
        return "jpeg";
    }

    /**
     * 生成 Base64 缩略图 data URL；若图片本身已小于目标尺寸则直接转 Base64。
     */
    private String createThumbnailBase64(byte[] imageBytes, String extension, int maxWidth, int maxHeight) {
        try (ByteArrayInputStream in = new ByteArrayInputStream(imageBytes)) {
            BufferedImage original = ImageIO.read(in);
            if (original == null) {
                return null;
            }
            int w = original.getWidth();
            int h = original.getHeight();
            double scale = Math.min((double) maxWidth / w, (double) maxHeight / h);
            String fmt = normalizeImageFormat(extension);
            if (scale >= 1.0) {
                return toBase64DataUrl(imageBytes, fmt);
            }
            int newW = Math.max(1, (int) (w * scale));
            int newH = Math.max(1, (int) (h * scale));
            BufferedImage thumb = new BufferedImage(newW, newH, BufferedImage.TYPE_INT_RGB);
            thumb.createGraphics().drawImage(original.getScaledInstance(newW, newH, Image.SCALE_SMOOTH), 0, 0, null);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageIO.write(thumb, fmt, out);
            return toBase64DataUrl(out.toByteArray(), fmt);
        } catch (Exception e) {
            log.warn("生成预览缩略图失败，extension={}", extension, e);
            return null;
        }
    }

    private String toBase64DataUrl(byte[] bytes, String format) {
        String mime = switch (format.toLowerCase()) {
            case "jpg", "jpeg" -> "image/jpeg";
            case "png" -> "image/png";
            case "webp" -> "image/webp";
            case "gif" -> "image/gif";
            default -> "image/png";
        };
        return "data:" + mime + ";base64," + Base64.getEncoder().encodeToString(bytes);
    }

    private String normalizeImageFormat(String extension) {
        if (!StringUtils.hasText(extension)) {
            return "png";
        }
        String ext = extension.startsWith(".") ? extension.substring(1) : extension;
        ext = ext.toLowerCase();
        return switch (ext) {
            case "jpg", "jpeg", "png", "webp", "gif" -> ext.equals("jpg") ? "jpeg" : ext;
            default -> "png";
        };
    }

    private boolean isUnsupportedWebImageFormat(String extension) {
        if (!StringUtils.hasText(extension)) {
            return false;
        }
        String ext = extension.startsWith(".") ? extension.substring(1) : extension;
        return Set.of("emf", "wmf", "tiff", "tif").contains(ext.toLowerCase());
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
        ExcelImportBatch batch = batchMapper.selectById(batchId);
        if (batch == null) {
            throw new BusinessException("导入批次不存在: " + batchId);
        }
        if ("entry_deleted".equals(batch.getStatus())) throw new BusinessException(404,"录入记录已删除");
        if ("entry_draft".equals(batch.getStatus())) {
            if (batch.getCreatedBy()==null || !batch.getCreatedBy().equals(SecurityOperatorContext.currentUserId()))
                throw new ForbiddenException("无权读取该录入原件");
            if (batch.getFactoryCode()!=null) checkEntryFactory(batch.getFactoryCode());
        }
        if (SecurityOperatorContext.isCurrentUserAdmin()) {
            return batch;
        }
        // createdBy 为 null 的历史批次无法确认归属，仅 ADMIN 可访问（P2-7）
        if (batch.getCreatedBy() == null
            || !batch.getCreatedBy().equals(SecurityOperatorContext.currentUserId())) {
            throw new ForbiddenException("无权访问该导入批次: " + batchId);
        }
        return batch;
    }

    // ==================== 私有方法 ====================

    private void validateFile(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new BusinessException("上传文件不能为空");
        }
        if (file.getSize() > MAX_FILE_SIZE) {
            throw new BusinessException("文件大小不能超过 " + (MAX_FILE_SIZE / 1024 / 1024) + "MB");
        }
        if (!ExcelFileValidator.isExcelOrCsv(file)) {
            throw new BusinessException("仅支持 Excel (.xlsx/.xls) 或 CSV 文件");
        }
    }

    private byte[] readFileBytes(MultipartFile file) {
        try {
            return file.getBytes();
        } catch (IOException e) {
            log.error("读取上传文件失败", e);
            throw new BusinessException("读取上传文件失败");
        }
    }

    /**
     * 解析 Excel 全部非空行，并保留每行的物理行号（0-based）。
     *
     * <p>物理行号用于将 EasyExcel 行与 POI 图片锚点行精确对齐——真实工厂表格
     * 常见双行表头/标题行/中间空行，不能用「数据序号 + 1」反推物理行号。</p>
     *
     * @param fileBytes  Excel 文件字节
     * @param sheetIndex 待解析的工作表索引（0-based）
     * @return 非空行列表（含物理行号）
     */
    private List<IndexedRow> parseExcelRaw(byte[] fileBytes, int sheetIndex) {
        List<IndexedRow> rows = new ArrayList<>();
        try (InputStream stream = new ByteArrayInputStream(fileBytes)) {
            EasyExcel.read(stream, new ReadListener<Map<Integer, String>>() {
                @Override
                public void invoke(Map<Integer, String> row, AnalysisContext context) {
                    // 行数上限流式控制：超限即中断解析，不把超限文件全量读入内存。
                    // 阈值预留标题/表头余量（MAX_TITLE_SCAN_ROWS + 双行表头），合法文件不受影响，
                    // 精确判定仍由调用方按表头布局复核
                    if (rows.size() >= MAX_ROWS + MAX_TITLE_SCAN_ROWS + 2) {
                        throw new RowLimitExceededException();
                    }
                    Integer rowIndex = context.readRowHolder().getRowIndex();
                    Map<Integer,String> formulas = new LinkedHashMap<>();
                    context.readRowHolder().getCellMap().forEach((column,cell) -> {
                        if (cell instanceof com.alibaba.excel.metadata.data.ReadCellData<?> data
                                && data.getFormulaData()!=null && StringUtils.hasText(data.getFormulaData().getFormulaValue()))
                            formulas.put(column,data.getFormulaData().getFormulaValue());
                    });
                    rows.add(new IndexedRow(rowIndex != null ? rowIndex : rows.size(), row, formulas));
                }

                @Override
                public void doAfterAllAnalysed(AnalysisContext context) {
                }
            }).sheet(sheetIndex).headRowNumber(0).doRead();
        } catch (Exception e) {
            if (isRowLimitExceeded(e)) {
                throw new BusinessException("单次导入不能超过 " + MAX_ROWS + " 行数据");
            }
            log.error("解析 Excel 失败", e);
            throw new BusinessException("解析 Excel 失败，请检查文件格式");
        }
        return rows;
    }

    /** 行数超限中断解析的标记异常（流式上限控制用，见 parseExcelRaw）。 */
    private static final class RowLimitExceededException extends RuntimeException {
    }

    /**
     * 沿异常链查找行数超限标记（EasyExcel 可能将监听器异常包装后抛出）。
     *
     * @param e 解析异常
     * @return true 表示因行数超限中断
     */
    private boolean isRowLimitExceeded(Throwable e) {
        while (e != null) {
            if (e instanceof RowLimitExceededException) {
                return true;
            }
            e = e.getCause();
        }
        return false;
    }

    /**
     * 提取行的数据部分（丢弃物理行号）。
     *
     * @param rows 含物理行号的行列表
     * @return 数据行列表
     */
    private List<Map<Integer, String>> valuesOf(List<IndexedRow> rows) {
        return rows.stream().map(IndexedRow::values).toList();
    }

    /**
     * Excel 非空行（含物理行号，0-based）。
     */
    record IndexedRow(int physicalRowIndex, Map<Integer, String> values, Map<Integer,String> formulas) {
    }

    private Map<Integer, String> completeUnlabeledHeaders(Map<Integer, String> headers,
                                                           List<Map<Integer, String>> dataRows) {
        Map<Integer, String> completed = new LinkedHashMap<>();
        headers.forEach((index, name) -> {
            if (StringUtils.hasText(name)) {
                completed.put(index, name);
            }
        });
        for (Map<Integer, String> row : dataRows) {
            for (Map.Entry<Integer, String> cell : row.entrySet()) {
                if (!completed.containsKey(cell.getKey()) && StringUtils.hasText(cell.getValue())) {
                    completed.put(cell.getKey(), "未命名列" + CellReference.convertNumToColString(cell.getKey()));
                }
            }
        }
        return completed.entrySet().stream().sorted(Map.Entry.comparingByKey())
            .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue,
                (left, right) -> left, LinkedHashMap::new));
    }

    private void inferSplitModuleColumn(Map<String, String> mapping, Map<Integer, String> headers,
                                        List<Map<Integer, String>> dataRows) {
        for (Map.Entry<Integer, String> entry : headers.entrySet()) {
            int column = entry.getKey();
            if (!entry.getValue().startsWith("未命名列") || mapping.containsKey(entry.getValue())) {
                continue;
            }
            String modelHeader = headers.get(column - 1);
            String moduleHeader = headers.get(column + 1);
            if (modelHeader == null || moduleHeader == null
                || !String.valueOf(mapping.get(modelHeader)).contains("externalCode")
                || !"variantDisplayName".equals(mapping.get(moduleHeader))) {
                continue;
            }
            long populated = dataRows.stream().filter(row -> StringUtils.hasText(row.get(column))).count();
            boolean disjoint = dataRows.stream().noneMatch(row ->
                StringUtils.hasText(row.get(column)) && StringUtils.hasText(row.get(column + 1)));
            if (populated > 0 && disjoint) {
                mapping.put(entry.getValue(), "variantDisplayName");
            }
        }
    }

    private Set<String> repeatedPreambleValues(List<Map<Integer, String>> rawRows,
                                                HeaderLayout layout, Map<Integer, String> headers) {
        Integer modelColumn = headers.entrySet().stream()
            .filter(entry -> entry.getValue().contains("型号") || entry.getValue().contains("品名"))
            .map(Map.Entry::getKey).findFirst().orElse(null);
        if (modelColumn == null) {
            return Set.of();
        }
        return rawRows.subList(0, layout.headerStartIndex()).stream()
            .map(row -> row.get(modelColumn))
            .filter(StringUtils::hasText)
            .map(String::trim)
            .collect(Collectors.toSet());
    }

    private String buildHeadersText(Map<Integer, String> headerMap) {
        return headerMap.entrySet().stream()
            .sorted(Map.Entry.comparingByKey())
            .map(e -> "列" + e.getKey() + ": " + (e.getValue() != null ? e.getValue() : "未命名列"))
            .collect(Collectors.joining("\n"));
    }

    private String buildPreviewText(Map<Integer, String> headerMap, List<Map<Integer, String>> dataRows) {
        StringBuilder sb = new StringBuilder();
        int limit = Math.min(dataRows.size(), PREVIEW_ROW_COUNT);
        for (int i = 0; i < limit; i++) {
            sb.append("行").append(i + 2).append(":\n");
            Map<Integer, String> row = dataRows.get(i);
            for (Map.Entry<Integer, String> entry : headerMap.entrySet().stream().sorted(Map.Entry.comparingByKey()).toList()) {
                String header = entry.getValue() != null ? entry.getValue() : "未命名列";
                sb.append("  ").append(header).append("=").append(row.getOrDefault(entry.getKey(), "")).append("\n");
            }
        }
        return sb.toString();
    }

    private AiMappingResult parseMappingResponse(String aiResponse) {
        if (!StringUtils.hasText(aiResponse)) {
            throw new ExternalServiceException("AI 映射返回为空");
        }
        try {
            Map<String, Object> map = objectMapper.readValue(aiResponse, new TypeReference<>() {
            });
            AiMappingResult result = new AiMappingResult();
            Object mappingObj = map.get("mapping");
            if (mappingObj instanceof Map<?, ?> rawMapping) {
                Map<String, String> mapping = new LinkedHashMap<>();
                for (Map.Entry<?, ?> entry : rawMapping.entrySet()) {
                    String key = entry.getKey() != null ? entry.getKey().toString() : null;
                    String value = entry.getValue() != null ? entry.getValue().toString() : null;
                    if (key != null) {
                        mapping.put(key, value);
                    }
                }
                result.mapping = mapping;
            }
            Object categoryGuess = map.get("categoryGuess");
            result.categoryGuess = categoryGuess != null ? categoryGuess.toString() : null;
            Object notes = map.get("notes");
            result.notes = notes != null ? notes.toString() : null;
            return result;
        } catch (Exception e) {
            log.error("解析 AI 映射响应失败，response={}", aiResponse, e);
            throw new BusinessException("解析 AI 字段映射失败，请重试");
        }
    }

    /**
     * 定位表头布局：关键词密度扫描定位真表头行（跳过公司标题行），
     * 再区分单行表头 / 中文父子双行表头 / 中文表头 + 英文对照副表头行。
     *
     * <p>规则：</p>
     * <ul>
     *   <li>自首行起扫描，含 ≥2 个表头关键词（型号/价格/图片/序号/类别/ITEM/NO 等）的行为真表头行，
     *       其前的低密度行视为公司标题行跳过；无命中时回退首行（兼容既有行为）。</li>
     *   <li>表头行下一行为英文对照行（整行 ASCII 为主且与表头列对齐，如 SERIAL/PICTURE/SORT）时：
     *       中文行作为唯一表头（不做父子合并），英文行跳过不进数据区。</li>
     *   <li>表头行下一行为中文子表头（如 A级布/半皮）时：保持既有父子合并（价格-A级布）。</li>
     * </ul>
     *
     * @param rawValues 全部非空行（按物理顺序）
     * @return 表头布局
     */
    private HeaderLayout detectHeaderLayout(List<Map<Integer, String>> rawValues) {
        if (rawValues.isEmpty()) {
            return new HeaderLayout(0, 0, true);
        }
        // 1. 关键词密度扫描：定位真表头行，跳过公司标题/说明行
        int headerStart = 0;
        int scanLimit = Math.min(rawValues.size(), MAX_TITLE_SCAN_ROWS);
        for (int i = 0; i < scanLimit; i++) {
            if (ExcelHeaderNormalizer.countHeaderKeywordHits(rawValues.get(i)) >= HEADER_KEYWORD_THRESHOLD) {
                headerStart = i;
                break;
            }
        }
        // 2. 双行表头判定：英文对照副表头行（跳过不合并）优先于中文子表头（父子合并）
        Map<Integer, String> headerRow = rawValues.get(headerStart);
        if (headerStart + 1 < rawValues.size()) {
            Map<Integer, String> nextRow = rawValues.get(headerStart + 1);
            if (ExcelHeaderNormalizer.looksLikeEnglishMirrorRow(nextRow, headerRow)) {
                return new HeaderLayout(headerStart, 2, false);
            }
            if (ExcelHeaderNormalizer.looksLikeHeaderRow(nextRow)) {
                return new HeaderLayout(headerStart, 2, true);
            }
        }
        return new HeaderLayout(headerStart, 1, true);
    }

    /**
     * 表头布局：真表头行位置 + 表头行数 + 是否父子合并。
     *
     * @param headerStartIndex 真表头行在原始行列表中的下标（其前为公司标题行）
     * @param headerRowCount   表头占用行数（英文对照副表头行计入，数据从下标 headerStartIndex+headerRowCount 开始）
     * @param mergeSubHeader   是否父子合并双行表头（英文对照副表头场景为 false，中文行为唯一表头）
     */
    private record HeaderLayout(int headerStartIndex, int headerRowCount, boolean mergeSubHeader) {
        /**
         * 数据区起始下标（原始行列表）。
         */
        int dataStartIndex() {
            return headerStartIndex + headerRowCount;
        }
    }

    /**
     * 枚举工作簿全部工作表（名称 + 近似行数）。CSV 等非 Excel 内容回退单工作表。
     *
     * <p>xlsx 走 OPCPackage + XSSFReader 只读枚举（不触发 XSSF 全量加载整个工作簿）；
     * .xls 二进制保留 WorkbookFactory 方式（文件量小）。</p>
     *
     * @param fileBytes  文件字节
     * @param fileName   原始文件名（日志用）
     * @return 工作表列表（至少含一个元素）
     */
    private List<ExcelSheetInfo> listSheets(byte[] fileBytes, String fileName) {
        if (isXlsxContent(fileBytes)) {
            List<ExcelSheetInfo> sheets = listXlsxSheets(fileBytes, fileName);
            if (sheets != null) {
                return sheets;
            }
        }
        try (Workbook workbook = WorkbookFactory.create(new ByteArrayInputStream(fileBytes))) {
            List<ExcelSheetInfo> sheets = new ArrayList<>();
            for (int i = 0; i < workbook.getNumberOfSheets(); i++) {
                // lastRowNum + 1 为物理行数上限（含表头/标题行），作为近似行数即可
                sheets.add(new ExcelSheetInfo(i, workbook.getSheetName(i),
                    workbook.getSheetAt(i).getLastRowNum() + 1));
            }
            return sheets.isEmpty() ? List.of(new ExcelSheetInfo(0, "Sheet1", 0)) : sheets;
        } catch (Exception e) {
            // CSV 等非 POI 可解析内容：无工作表概念，按单表处理
            log.debug("枚举工作表失败（按单工作表处理），file={}", fileName, e);
            return List.of(new ExcelSheetInfo(0, "Sheet1", 0));
        }
    }

    /**
     * 按 ZIP 魔数（PK）判断是否为 xlsx 内容。
     *
     * @param fileBytes 文件字节
     * @return true 表示 xlsx（ZIP 容器）
     */
    private boolean isXlsxContent(byte[] fileBytes) {
        return fileBytes != null && fileBytes.length >= 2 && fileBytes[0] == 'P' && fileBytes[1] == 'K';
    }

    /**
     * 用 OPCPackage + XSSFReader 只读枚举 xlsx 工作表：名称直接读取，
     * 行数用 SAX 流式统计 sheet XML 的 row 元素，不做 XSSF 全量加载。
     * 失败返回 null，由调用方回退 WorkbookFactory 方式。
     *
     * @param fileBytes 文件字节
     * @param fileName  原始文件名（日志用）
     * @return 工作表列表；解析失败为 null
     */
    private List<ExcelSheetInfo> listXlsxSheets(byte[] fileBytes, String fileName) {
        List<ExcelSheetInfo> sheets = new ArrayList<>();
        try (OPCPackage pkg = OPCPackage.open(new ByteArrayInputStream(fileBytes))) {
            XSSFReader reader = new XSSFReader(pkg);
            XSSFReader.SheetIterator sheetIterator = (XSSFReader.SheetIterator) reader.getSheetsData();
            int index = 0;
            while (sheetIterator.hasNext()) {
                try (InputStream sheetStream = sheetIterator.next()) {
                    sheets.add(new ExcelSheetInfo(index++, sheetIterator.getSheetName(),
                        countSheetRows(sheetStream)));
                }
            }
            return sheets.isEmpty() ? List.of(new ExcelSheetInfo(0, "Sheet1", 0)) : sheets;
        } catch (Exception e) {
            log.debug("XSSFReader 枚举工作表失败（回退 WorkbookFactory），file={}", fileName, e);
            return null;
        }
    }

    /**
     * SAX 流式统计 sheet XML 中的 row 元素数（近似物理行数，与 lastRowNum+1 同为上限口径）。
     *
     * @param sheetStream sheet XML 输入流
     * @return row 元素数
     */
    private int countSheetRows(InputStream sheetStream) throws Exception {
        XMLReader parser = XMLHelper.newXMLReader();
        int[] rowCount = {0};
        parser.setContentHandler(new DefaultHandler() {
            @Override
            public void startElement(String uri, String localName, String qName, Attributes attributes) {
                if ("row".equals(localName) || "row".equals(qName)) {
                    rowCount[0]++;
                }
            }
        });
        parser.parse(new InputSource(sheetStream));
        return rowCount[0];
    }

    private ProcessedMapping postProcessMapping(Map<String, String> aiMapping,
                                                  Map<Integer, String> cleanHeaders,
                                                  Map<Integer, String> mergedHeaders) {
        Map<String, String> result = new LinkedHashMap<>();
        List<PriceColumnInfo> priceColumns = new ArrayList<>();
        for (Map.Entry<Integer, String> entry : cleanHeaders.entrySet()) {
            Integer index = entry.getKey();
            String cleanHeader = entry.getValue();
            String mergedHeader = mergedHeaders.get(index);
            if (!StringUtils.hasText(mergedHeader)) {
                continue;
            }
            String standardField = aiMapping.get(cleanHeader);
            String fallbackField = fuzzyMatchStandardField(cleanHeader);
            if (!StringUtils.hasText(standardField)) {
                standardField = fallbackField;
            }
            if (!StringUtils.hasText(standardField)) {
                continue;
            }
            standardField = filterDimensionMapping(mergedHeader, standardField);
            if (!StringUtils.hasText(standardField)) continue;
            boolean priceColumn = fallbackField != null && fallbackField.startsWith("__PRICE__:");
            if ((priceColumn || "retailPrice".equals(standardField)) && !standardField.startsWith("__PRICE__:")) {
                standardField = priceColumn ? fallbackField : "__PRICE__:" + cleanHeader;
            }

            // 丢弃纯内嵌图片列被 AI 误映射的 URL 字段：含内嵌图片的列应走图片提取，
            // 不要尝试当 URL 下载；URL 承载表头（主图URL/图片链接等混合列）除外——
            // 单元格可能同时存在链接文字，URL 映射必须保留（混合列：内嵌提取 + URL 下载并行）
            if (isImageUrlField(standardField) && isEmbeddedImageHeader(mergedHeader)
                && !isUrlBearingHeader(mergedHeader)) {
                continue;
            }

            // 识别价格列特殊字段：__PRICE__:材质名
            if (standardField.startsWith("__PRICE__:")) {
                String materialName = standardField.substring("__PRICE__:".length()).trim();
                if (!StringUtils.hasText(materialName) || materialName.equals(cleanHeader)) {
                    // 从合并表头兜底提取材质名
                    materialName = extractMaterialNameFromPriceHeader(mergedHeader);
                }
                // 价格词本身不是材质名（单列「出厂价」等普通价格表头）：置空，
                // 避免污染变体显示名「尺寸-出厂价」、材质原文与未归一采集
                if (!StringUtils.hasText(materialName) || isPriceWord(materialName)) {
                    materialName = null;
                }
                PriceColumnInfo info = new PriceColumnInfo();
                info.setHeader(mergedHeader);
                info.setMaterialName(materialName);
                info.setSuggestedField(standardField);
                info.setRole(resolvePriceRole(mergedHeader));
                priceColumns.add(info);
                continue;
            }

            result.put(mergedHeader, standardField);
        }
        return new ProcessedMapping(result, priceColumns);
    }

    /**
     * 按表头关键词识别价格列角色：出厂价/工厂价/EXW → factory；
     * 明确销售或未税价格跳过。整理后的含税出厂价进入供应报价，泛用价格列待确认。
     *
     * @param header 价格列原始表头
     * @return 价格列角色或待确认状态
     */
    private String resolvePriceRole(String header) {
        if (!StringUtils.hasText(header)) return PRICE_ROLE_REVIEW;
        String h = header.toLowerCase(java.util.Locale.ROOT);
        boolean factory = h.contains("出厂") || h.contains("工厂") || h.contains("供货") || h.contains("采购")
            || h.contains("批发") || h.contains("成本") || h.contains("exw") || h.contains("factory price") || h.contains("wholesale");
        if (h.contains("销售价") || h.contains("零售价") || h.contains("市场价") || h.contains("售价")
            || h.contains("retail price") || h.contains("selling price") || h.contains("未税")
            || h.contains("不含税") || h.contains("税前")) return PRICE_ROLE_NONE;
        return factory || h.contains("含税价") ? PRICE_ROLE_FACTORY : PRICE_ROLE_REVIEW;
    }

    // ==================== 标准模板直导（V26 映射模板） ====================

    /**
     * 计算表头指纹：合并表头按物理列序拼接后取 SHA-256。
     * 指纹键与批次 column_mapping 的 key（合并表头）同口径，模板命中后映射可直接使用。
     *
     * @param mergedHeaders 列索引 → 合并表头
     * @return 表头指纹（64 位十六进制）
     */
    private String computeHeaderSignature(Map<Integer, String> mergedHeaders) {
        StringBuilder sb = new StringBuilder();
        mergedHeaders.entrySet().stream()
            .sorted(Map.Entry.comparingByKey())
            .forEach(entry -> sb.append(entry.getValue() == null ? "" : entry.getValue().trim()).append(''));
        return ContentHashes.sha256Hex(sb.toString().getBytes(StandardCharsets.UTF_8));
    }

    /**
     * 按表头指纹查找映射模板。
     *
     * @param headerSignature 表头指纹
     * @return 命中的模板；未命中为 null
     */
    private ExcelImportMappingTemplate findMappingTemplate(String headerSignature) {
        return mappingTemplateMapper.selectOne(new QueryWrapper<ExcelImportMappingTemplate>()
            .eq("header_signature", headerSignature));
    }

    /**
     * 从命中模板还原映射结果：字段映射与价格列（含角色）直接取模板固化值，不调 AI。
     *
     * @param template 命中的映射模板
     * @return 映射结果（notes 标注模板来源，categoryGuess 为空走原有兜底链）
     */
    private AiMappingResult mappingResultFromTemplate(ExcelImportMappingTemplate template) {
        AiMappingResult result = new AiMappingResult();
        try {
            result.mapping = objectMapper.readValue(template.getColumnMapping(),
                new TypeReference<Map<String, String>>() {
                });
            if (StringUtils.hasText(template.getPriceColumnRoles())) {
                result.priceColumns = objectMapper.readValue(template.getPriceColumnRoles(),
                    new TypeReference<List<PriceColumnInfo>>() {
                    });
                result.priceColumns.forEach(this::normalizeStoredPriceRole);
            }
            var previousPriceFields = new ArrayList<String>();
            result.mapping.forEach((header, field) -> {
                if (!"retailPrice".equals(field)) return;
                previousPriceFields.add(header);
                if (result.priceColumns.stream().anyMatch(column -> header.equals(column.getHeader()))) return;
                var column = new PriceColumnInfo();
                column.setHeader(header);
                column.setRole(resolvePriceRole(header));
                result.priceColumns.add(column);
            });
            previousPriceFields.forEach(result.mapping::remove);
        } catch (Exception e) {
            throw new BusinessException("映射模板数据损坏，请重新保存模板: " + template.getTemplateName());
        }
        result.notes = "已套用映射模板「" + template.getTemplateName() + "」（未调用 AI 识别）";
        return result;
    }

    /**
     * 确认导入时按需保存映射模板：按表头指纹 upsert（同指纹覆盖更新映射/角色/名称）。
     * 旧批次无表头指纹时跳过（不阻断导入）。
     *
     * @param batch   导入批次
     * @param mapping 用户确认后的字段映射
     * @param request 确认请求（saveAsTemplate/templateName/priceColumnSelections）
     */
    private void saveMappingTemplateIfRequested(ExcelImportBatch batch, Map<String, String> mapping,
                                                ExcelAiMappingRequest request) {
        if (!request.isSaveAsTemplate()) {
            return;
        }
        if (!StringUtils.hasText(batch.getHeaderSignature())) {
            log.warn("批次无表头指纹，跳过保存映射模板，batchId={}", batch.getBatchId());
            return;
        }
        try {
            // 价格列角色：用户确认的角色选择优先，未选择的按当前角色落库
            List<PriceColumnInfo> priceColumns = loadPriceColumns(batch);
            if (request.getPriceColumnSelections() != null) {
                Map<String, String> roleByHeader = explicitPriceRoles(request.getPriceColumnSelections());
                for (PriceColumnInfo info : priceColumns) {
                    String selectedRole = roleByHeader.get(info.getHeader());
                    if (selectedRole != null) {
                        info.setRole(selectedRole);
                        info.setRoleConfirmed(true);
                    }
                }
            }
            ExcelImportMappingTemplate template = findMappingTemplate(batch.getHeaderSignature());
            if (template != null) {
                template.setTemplateName(request.getTemplateName().trim());
                template.setColumnMapping(objectMapper.writeValueAsString(mapping));
                template.setPriceColumnRoles(objectMapper.writeValueAsString(priceColumns));
                template.setUpdatedAt(LocalDateTime.now());
                mappingTemplateMapper.updateById(template);
            } else {
                template = new ExcelImportMappingTemplate();
                template.setTemplateId(IdGenerator.mappingTemplateId());
                template.setHeaderSignature(batch.getHeaderSignature());
                template.setTemplateName(request.getTemplateName().trim());
                template.setColumnMapping(objectMapper.writeValueAsString(mapping));
                template.setPriceColumnRoles(objectMapper.writeValueAsString(priceColumns));
                template.setCreatedBy(SecurityOperatorContext.currentUsername());
                template.setCreatedAt(LocalDateTime.now());
                template.setUpdatedAt(LocalDateTime.now());
                try {
                    mappingTemplateMapper.insert(template);
                } catch (DuplicateKeyException e) {
                    // 并发双写撞 uk_import_mapping_template_signature：回读后改为更新
                    ExcelImportMappingTemplate concurrent = findMappingTemplate(batch.getHeaderSignature());
                    if (concurrent == null) {
                        throw e;
                    }
                    concurrent.setTemplateName(template.getTemplateName());
                    concurrent.setColumnMapping(template.getColumnMapping());
                    concurrent.setPriceColumnRoles(template.getPriceColumnRoles());
                    concurrent.setUpdatedAt(LocalDateTime.now());
                    mappingTemplateMapper.updateById(concurrent);
                    template = concurrent;
                }
            }
            log.info("映射模板已保存/更新：name={}，signature={}，batchId={}",
                template.getTemplateName(), batch.getHeaderSignature(), batch.getBatchId());
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw new BusinessException("保存映射模板失败: " + e.getMessage());
        }
    }


    private String extractMaterialNameFromPriceHeader(String header) {
        if (!StringUtils.hasText(header)) {
            return header;
        }
        String cleaned = ExcelHeaderNormalizer.clean(header);
        return cleaned.replaceFirst("^(含税出厂价|出厂含税价|含税价|出厂价|工厂价|供货价|价格)[\\s:/：-]*", "");
    }

    /** 价格词集合：这些词出现在价格列「材质名」位置时一律视为无材质名。 */
    private static final java.util.Set<String> PRICE_WORDS = java.util.Set.of(
        "价格", "出厂价", "单价", "售价", "销售价", "零售价", "市场价", "含税价", "含税出厂价", "批发价",
        "price", "cost", "factory price");

    /**
     * 判断文本是否为价格词（忽略大小写与空白）。
     *
     * @param text 待判定文本（可空）
     * @return true 表示是价格词而非材质名
     */
    private boolean isPriceWord(String text) {
        if (!StringUtils.hasText(text)) {
            return false;
        }
        return PRICE_WORDS.contains(text.trim().toLowerCase());
    }

    private boolean isImageUrlField(String standardField) {
        return "primaryImageUrl".equals(standardField) || "detailImageUrls".equals(standardField);
    }

    /**
     * 判断原始表头是否明显是 Excel 内嵌图片列（而非 URL 图片列）。
     */
    private boolean isEmbeddedImageHeader(String header) {
        if (!StringUtils.hasText(header)) {
            return false;
        }
        String h = header.toLowerCase();
        return h.contains("图样") || h.contains("picture") || h.contains("image")
            || h.contains("photo") || h.contains("产品图")
            || h.contains("主图") || h.contains("附图") || h.contains("详情图")
            || h.contains("图片") || h.contains("照片") || h.contains("效果图");
    }

    /**
     * URL 承载表头（含 url/链接 特征）：单元格内容是链接文字而非（或同时是）内嵌图片。
     * 与 {@link #isEmbeddedImageHeader} 共同用于「混合图片列」判定——
     * 这类列既要做内嵌图片提取，也要保留 URL 字段映射。
     */
    private boolean isUrlBearingHeader(String header) {
        if (!StringUtils.hasText(header)) {
            return false;
        }
        String h = header.toLowerCase();
        return h.contains("url") || h.contains("链接");
    }

    /**
     * 判断一行是否是说明/备注行或完全空行，应跳过不导入。
     *
     * <p>映射上下文校验（A13）：启发式词命中仅在「除命中列外没有任何已映射标准字段
     * （品名/编码/价格等）有值」时才判为备注行——有品名但某单元格含启发式词
     * （如描述里写「注意事项」）的正常行不再被误杀；备注文字写在首列（已映射列）
     * 且其余映射列皆空的经典备注行仍判为备注行。</p>
     *
     * @param dataRow 数据行（表头 → 值）
     * @param mapping 字段映射（表头 → 标准字段），可为 null（无映射信息时维持旧启发式）
     * @return true 表示应跳过
     */
    private boolean isNoteOrEmptyRow(Map<String, String> dataRow, Map<String, String> mapping) {
        if (dataRow == null || dataRow.isEmpty()) {
            return true;
        }
        if ("repeated_preamble".equals(dataRow.get("__sourceRowType__"))) {
            return true;
        }
        boolean hasAnyValue = false;
        for (Map.Entry<String, String> entry : dataRow.entrySet()) {
            String value = entry.getValue();
            if (!StringUtils.hasText(value) || entry.getKey().startsWith("__")) {
                continue;
            }
            hasAnyValue = true;
            if (containsNoteWord(value) && !hasOtherMappedValue(dataRow, mapping, entry.getKey())) {
                return true;
            }
        }
        return !hasAnyValue;
    }

    /**
     * 备注行启发式词匹配（单元格值级别）。
     *
     * <p>下填（forward fill）会跳过命中启发式词的行，避免备注行被上一产品的型号/品名
     * 回填后逃脱 {@link #isNoteOrEmptyRow} 的映射上下文校验。</p>
     */
    private boolean containsNoteWord(String value) {
        String v = value.trim();
        return v.contains("产品下单说明") || v.contains("注意事项") || v.contains("温馨提示")
            || v.startsWith("由于") || v.contains("特别声明") || v.contains("免责声明")
            || v.contains("更新日期") || v.contains("修订日期") || v.startsWith("更新：")
            || v.contains("公司") || v.contains("地址") || v.contains("电话") || v.contains("Tel")
            || v.contains("传真") || v.contains("Fax") || v.contains("官方微信") || v.contains("公众号")
            || v.contains("二维码") || v.contains("网址") || v.contains("邮箱") || v.contains("邮编")
            || v.contains("联系人") || v.contains("版权") || v.contains("备案") || v.contains("网址");
    }

    /**
     * 行内任一单元格命中备注启发式词（跳过 {@code __rowIndex__} 系统键）。
     */
    private boolean containsNoteWordInAnyCell(Map<String, String> row) {
        for (Map.Entry<String, String> entry : row.entrySet()) {
            if (entry.getKey().startsWith("__") || !StringUtils.hasText(entry.getValue())) {
                continue;
            }
            if (containsNoteWord(entry.getValue())) {
                return true;
            }
        }
        return false;
    }

    /**
     * 除指定列外，是否存在其他已映射标准字段有值（备注行误判防护）。
     * 无映射信息时按没有处理，维持旧启发式行为。
     */
    private boolean hasOtherMappedValue(Map<String, String> dataRow, Map<String, String> mapping,
                                        String excludeHeader) {
        if (mapping == null || mapping.isEmpty()) {
            return false;
        }
        for (Map.Entry<String, String> entry : mapping.entrySet()) {
            if (!StringUtils.hasText(entry.getValue()) || entry.getKey().equals(excludeHeader)) {
                continue;
            }
            if (StringUtils.hasText(dataRow.get(entry.getKey()))) {
                return true;
            }
        }
        return false;
    }

    /**
     * 判断一行是否是「重复表头行」：工厂 Excel 常在每个品类区块前重复一次表头，
     * 此类行的单元格值与列名高度自指（如「价格-A级布」列的值为「A级布」、
     * 「型号品名」列的值为「型号品名」），而非真实产品数据。
     *
     * @param dataRow 数据行（表头 → 值）
     * @return 多数非空值均与各自列名自指时为 true
     */
    private boolean isRepeatedHeaderRow(Map<String, String> dataRow) {
        if (dataRow == null || dataRow.isEmpty()) {
            return false;
        }
        int nonBlank = 0;
        int selfRef = 0;
        for (Map.Entry<String, String> entry : dataRow.entrySet()) {
            if (entry.getKey().startsWith("__")) {
                continue;
            }
            if (!StringUtils.hasText(entry.getValue())) {
                continue;
            }
            String value = ExcelHeaderNormalizer.clean(entry.getValue());
            if (!StringUtils.hasText(value) || value.length() < 2) {
                continue;
            }
            nonBlank++;
            String header = ExcelHeaderNormalizer.clean(entry.getKey());
            if (StringUtils.hasText(header) && (header.contains(value)
                || ExcelHeaderNormalizer.matchesEnglishHeader(header, value))) {
                selfRef++;
            }
        }
        return nonBlank >= 2 && selfRef >= 2 && selfRef * 2 >= nonBlank;
    }

    private boolean isPriceGradeHeaderRow(Map<String, String> dataRow) {
        if (dataRow.entrySet().stream().anyMatch(entry ->
            (entry.getKey().contains("型号") || entry.getKey().contains("品名"))
                && StringUtils.hasText(entry.getValue()))) {
            return false;
        }
        List<String> values = dataRow.entrySet().stream()
            .filter(entry -> !entry.getKey().startsWith("__"))
            .map(Map.Entry::getValue).filter(StringUtils::hasText).map(String::trim).toList();
        return !values.isEmpty() && values.stream().allMatch(value ->
            value.matches("(?i)(?:[A-D]{1,2}级|[A-D]{1,2}类).*")
                || value.matches("(?:半皮|全皮|真皮|超纤皮|进口布|国产布).*") );
    }

    /**
     * 判断一行是否是「组合汇总价行」：工厂报价单常把「一桌三椅」「一桌三椅+茶盘+茶车」
     * 等组合套餐作为独立行列出，该行只有汇总价格和组合名，没有具体产品细节。
     *
     * <p>此类行若按普通产品导入，会生成无尺寸、无材质、无独立型号的「假产品」。
     * 识别特征：类别列值为组合/套餐名（含「一桌」「组合」「套餐」「套装」「搭配」或「+」），
     * 且缺少尺寸、尺寸码、材质码等可独立建产品的标识字段。
     * 注意：汇总行可能携带整组补充描述/材质标签，不应仅因存在描述就视为真实产品。</p>
     *
     * @param dataRow 数据行（表头 → 值）
     * @param mapping 确认后的字段映射（表头 → 标准字段）
     * @return true 表示应作为汇总价行跳过
     */
    private boolean isComboSummaryRow(Map<String, String> dataRow, Map<String, String> mapping) {
        // 新草稿保留整套候选，合计公式另行阻断，旧快照维持原过滤语义。
        if (dataRow.containsKey("__entrySection__")) return false;
        return isComboCandidate(dataRow,mapping);
    }

    private boolean isComboCandidate(Map<String,String> dataRow, Map<String,String> mapping) {
        String categoryValue = getMappedCellValue(dataRow, mapping, "categoryCode");
        if (!StringUtils.hasText(categoryValue)) {
            return false;
        }
        String category = categoryValue.trim();
        boolean isComboName = category.contains("一桌")
            || category.contains("组合")
            || category.contains("套餐")
            || category.contains("套装")
            || category.contains("搭配")
            || category.contains("+");
        if (!isComboName) {
            return false;
        }
        // 组合汇总行通常只有价格/件数/描述补充，没有具体产品细节；
        // 判断核心是「缺少可独立建产品的标识」：尺寸、尺寸码、材质码。
        // 描述/材质标签可能作为整组补充说明分散在汇总行，不应因存在描述就视为真实产品。
        String dimensions = getMappedCellValue(dataRow, mapping, "dimensions");
        String sizeCode = getMappedCellValue(dataRow, mapping, "sizeCode");
        String materialCode = getMappedCellValue(dataRow, mapping, "materialCode");
        return !StringUtils.hasText(dimensions)
            && !StringUtils.hasText(sizeCode)
            && !StringUtils.hasText(materialCode);
    }

    /**
     * 根据字段映射从数据行中读取指定标准字段的值（兼容复合映射）。
     *
     * @param dataRow      数据行
     * @param mapping      字段映射
     * @param standardField 标准字段名
     * @return 第一个匹配列的值；无匹配或值为空时返回 null
     */
    private String getMappedCellValue(Map<String, String> dataRow, Map<String, String> mapping,
                                      String standardField) {
        if (mapping == null || dataRow == null) {
            return null;
        }
        for (Map.Entry<String, String> entry : mapping.entrySet()) {
            String mappedField = entry.getValue();
            if (!StringUtils.hasText(mappedField)) {
                continue;
            }
            if (("dimensions".equals(standardField) || "sizeCode".equals(standardField))
                    && nonProductDimensionHeader(entry.getKey())) continue;
            if (mappedField.contains(standardField)) {
                String value = dataRow.get(entry.getKey());
                if (StringUtils.hasText(value)) {
                    return value;
                }
            }
        }
        return null;
    }

    /**
     * 型号/品名列向下填充（纵向合并单元格语义）。
     *
     * <p>工厂 Excel 常把「型号品名」做成纵向合并单元格：同一产品的多个模块行
     * 只有首行有型号，后续行该列为空。导入前把映射到 externalCode/productName
     * 的列向下填充，让模块行继承所属产品的型号品名。重复表头行不参与填充，
     * 避免表头文本污染。品类列（categoryCode）同样按合并单元格语义向下填充，
     * 修复合并「类别」单元格的后续行品类为空导致校验失败的问题。</p>
     *
     * <p>description/materialTags 自由文本字段的下填限定在各自列的合并单元格范围内（A9）：
     * 整列无差别下填会把上一产品的描述/材质污染到无关行；无合并单元格信息
     * （physicalLayout 为 null 或该列无合并区域）时不下填这两列，仅结构性字段下填。</p>
     *
     * @param dataRows       数据行列表（就地修改）
     * @param mapping        确认后的字段映射（表头 → 标准字段）
     * @param physicalLayout 物理布局（含各表头列的合并单元格范围），可为 null
     */
    private void forwardFillKeyColumns(List<Map<String, String>> dataRows, Map<String, String> mapping,
                                       PhysicalLayout physicalLayout) {
        if (!dataRows.isEmpty() && dataRows.getFirst().containsKey("__entrySection__")) {
            if (physicalLayout==null) return;
            var indexed=new HashMap<Integer,Map<String,String>>();
            for (var row:dataRows) indexed.put(resolveDisplayRowIndex(row,-1)-1,row);
            physicalLayout.mergedRangesByHeader().forEach((header,ranges) -> {
                String field=mapping.getOrDefault(header,"");
                boolean shared=header.replaceAll("\\s+","").matches(".*(木质颜色|颜色|台面|材质说明|配置|交期).*") || field.matches(".*(externalCode|productName|categoryCode|description|material|dimensions|color|size|leadTime|module).*");
                for (var range:ranges) {
                    var first=indexed.get(range.startRow());
                    if (first==null || isRepeatedHeaderRow(first) || !StringUtils.hasText(first.get(header))) continue;
                    for (int i=range.startRow()+1;i<=range.endRow();i++) {
                        var row=indexed.get(i);
                        if (row==null || isRepeatedHeaderRow(row) || !Objects.equals(first.get("__entrySection__"),row.get("__entrySection__"))) break;
                        row.put("__mergedFrom__"+header,Integer.toString(range.startRow()+1));
                        if (shared && !header.contains("价") && !first.containsKey("__formula__"+header) && !StringUtils.hasText(row.get(header))) row.put(header,first.get(header));
                    }
                }
            });
            Map<Integer,Integer> positions=new HashMap<>();
            for (int i=0;i<dataRows.size();i++) positions.put(resolveDisplayRowIndex(dataRows.get(i),-1)-1,i);
            markMergedProductGroups(dataRows,mapping,physicalLayout,positions);
            return;
        }
        List<String> structuralHeaders = mapping.entrySet().stream()
            .filter(e -> {
                String field = e.getValue();
                return field != null && (field.contains("externalCode") || field.contains("productName")
                    || field.contains("categoryCode"));
            })
            .map(Map.Entry::getKey)
            .toList();
        fillDownColumns(dataRows, structuralHeaders);

        List<String> freeTextHeaders = mapping.entrySet().stream()
            .filter(e -> {
                String field = e.getValue();
                return field != null && (field.contains("description") || field.contains("materialTags"));
            })
            .map(Map.Entry::getKey)
            .toList();
        if (physicalLayout == null) {
            return;
        }
        // 物理行号 -> 逻辑数据行索引（dataRowPhysicalIndexes 与 dataRows 顺序一一对应）
        Map<Integer, Integer> physicalToLogical = new LinkedHashMap<>();
        for (int i = 0; i < dataRows.size() && i < physicalLayout.dataRowPhysicalIndexes().size(); i++) {
            if (isRepeatedHeaderRow(dataRows.get(i))) {
                continue;
            }
            physicalToLogical.put(physicalLayout.dataRowPhysicalIndexes().get(i), i);
        }
        for (String header : freeTextHeaders) {
            fillDownWithinMergedRanges(dataRows, physicalToLogical,
                physicalLayout.mergedRangesByHeader().getOrDefault(header, List.of()), header);
        }
        markMergedProductGroups(dataRows, mapping, physicalLayout, physicalToLogical);
    }

    private void markMergedProductGroups(List<Map<String, String>> rows, Map<String, String> mapping,
                                         PhysicalLayout layout, Map<Integer, Integer> physicalToLogical) {
        for (String header : layout.orderedHeaders()) {
            if (!mapsField(mapping.get(header), "productName")) continue;
            for (RowRange range : layout.mergedRangesByHeader().getOrDefault(header, List.of())) {
                Integer first = physicalToLogical.get(range.startRow());
                if (first == null || !StringUtils.hasText(rows.get(first).get(header))) continue;
                String group = "MERGED_NAME:" + range.startRow() + ":" + header;
                for (int physicalRow = range.startRow(); physicalRow <= range.endRow(); physicalRow++) {
                    Integer index = physicalToLogical.get(physicalRow);
                    if (index != null) rows.get(index).putIfAbsent("__mergedProductGroup__", group);
                }
            }
        }
    }

    /**
     * 整列向下填充（纵向合并单元格语义；重复表头行不参与填充）。
     *
     * @param dataRows    数据行列表（就地修改）
     * @param fillHeaders 参与下填的表头列
     */
    private void fillDownColumns(List<Map<String, String>> dataRows, List<String> fillHeaders) {
        if (fillHeaders.isEmpty()) {
            return;
        }
        Map<String, String> lastValues = new HashMap<>();
        for (Map<String, String> row : dataRows) {
            if (row.containsKey("__entrySection__") && isRepeatedHeaderRow(row)) lastValues.clear();
            // 重复表头行与备注词命中行不参与填充：备注行若被上一产品的型号/品名回填，
            // 会带着「有映射字段值」的假象逃脱 isNoteOrEmptyRow 的映射上下文校验（A13）
            if ("repeated_preamble".equals(row.get("__sourceRowType__"))
                || isRepeatedHeaderRow(row) || isPriceGradeHeaderRow(row)
                || containsNoteWordInAnyCell(row)) {
                continue;
            }
            for (String header : fillHeaders) {
                String value = row.get(header);
                if (StringUtils.hasText(value)) {
                    lastValues.put(header, value);
                } else {
                    String last = lastValues.get(header);
                    if (last != null) {
                        row.put(header, last);
                    }
                }
            }
        }
    }

    /**
     * 自由文本列的下填限定在合并单元格范围内：范围内空白行继承范围内首个非空值
     * （纵向合并单元格的值物理上落在首行），范围外的行一律不动。
     *
     * @param dataRows          数据行列表（就地修改）
     * @param physicalToLogical 物理行号 → 逻辑数据行索引
     * @param ranges            该表头列的合并单元格物理行范围
     * @param header            目标表头列
     */
    private void fillDownWithinMergedRanges(List<Map<String, String>> dataRows,
                                            Map<Integer, Integer> physicalToLogical,
                                            List<RowRange> ranges, String header) {
        for (RowRange range : ranges) {
            String mergedValue = null;
            List<Integer> blankLogicalIndexes = new ArrayList<>();
            for (int physicalRow = range.startRow(); physicalRow <= range.endRow(); physicalRow++) {
                Integer logicalIndex = physicalToLogical.get(physicalRow);
                if (logicalIndex == null) {
                    continue;
                }
                String value = dataRows.get(logicalIndex).get(header);
                if (StringUtils.hasText(value)) {
                    if (mergedValue == null) {
                        mergedValue = value;
                    }
                } else {
                    blankLogicalIndexes.add(logicalIndex);
                }
            }
            if (mergedValue == null) {
                continue;
            }
            for (Integer logicalIndex : blankLogicalIndexes) {
                dataRows.get(logicalIndex).put(header, mergedValue);
            }
        }
    }

    /**
     * 应用用户在「导入前全量预览」中对原始单元格的编辑。
     *
     * <p>以原始表头为定位键，按 rowIndex 找到对应数据行后直接覆盖；找不到的行/列仅记日志跳过，
     * 不阻断导入。编辑优先级高于 forward fill。</p>
     *
     * @param dataRows     数据行列表（就地修改）
     * @param previewEdits 用户编辑项
     */
    private void applyPreviewEdits(List<Map<String, String>> dataRows, List<PreviewEdit> previewEdits) {
        if (previewEdits == null || previewEdits.isEmpty()) {
            return;
        }
        Map<Integer, Map<String, String>> rowByIndex = new LinkedHashMap<>();
        for (Map<String, String> row : dataRows) {
            String rowIndexStr = row.get("__rowIndex__");
            if (StringUtils.hasText(rowIndexStr)) {
                try {
                    rowByIndex.put(Integer.parseInt(rowIndexStr), row);
                } catch (NumberFormatException ignored) {
                }
            }
        }
        for (PreviewEdit edit : previewEdits) {
            Map<String, String> row = rowByIndex.get(edit.getRowIndex());
            if (row == null) {
                log.warn("previewEdit 目标行不存在，rowIndex={}", edit.getRowIndex());
                continue;
            }
            if (!row.containsKey(edit.getHeader())) {
                log.warn("previewEdit 目标列不存在，rowIndex={}, header={}", edit.getRowIndex(), edit.getHeader());
                continue;
            }
            if (row.containsKey("__entrySection__") && row.containsKey("__formula__"+edit.getHeader())
                    && StringUtils.hasText(edit.getValue()) && !Objects.equals(edit.getValue(),row.get(edit.getHeader())))
                row.put("__manual__"+edit.getHeader(),"confirmed");
            row.put(edit.getHeader(), edit.getValue());
        }
    }

    /**
     * 按图片列合并单元格分组，聚合组内描述/材质并回写到组内每一行。
     *
     * <p>工厂报价单里一张组合图常纵向覆盖 茶桌/主椅/方凳 多行，而「材质解析」只写在其中一行、
     * 甚至写在汇总行（如「一桌四椅」）。本方法把同一图片合并组内的非空 description/materialTags
     * 收集起来（去重、按出现顺序拼接），再写回组内每个成员行，保证每个独立 RSPU 都拿到完整描述。</p>
     *
     * @param dataRows       数据行列表（就地修改）
     * @param mapping        确认后的字段映射（表头 → 标准字段）
     * @param physicalLayout 物理布局（含图片合并组）
     */
    private void propagateGroupFields(List<Map<String, String>> dataRows, Map<String, String> mapping,
                                      PhysicalLayout physicalLayout) {
        if (!dataRows.isEmpty() && dataRows.getFirst().containsKey("__entrySection__")) return;
        if (physicalLayout == null || physicalLayout.imageMergedGroups().isEmpty()) {
            return;
        }
        String descriptionHeader = mapping.entrySet().stream()
            .filter(e -> "description".equals(e.getValue()))
            .map(Map.Entry::getKey)
            .findFirst()
            .orElse(null);
        String materialTagsHeader = mapping.entrySet().stream()
            .filter(e -> "materialTags".equals(e.getValue()))
            .map(Map.Entry::getKey)
            .findFirst()
            .orElse(null);
        if (descriptionHeader == null && materialTagsHeader == null) {
            return;
        }

        // 建立物理行号 -> 逻辑数据行索引的映射（dataRowPhysicalIndexes 与 dataRows 顺序一一对应）
        Map<Integer, Integer> physicalToLogical = new LinkedHashMap<>();
        for (int i = 0; i < dataRows.size() && i < physicalLayout.dataRowPhysicalIndexes().size(); i++) {
            Map<String, String> row = dataRows.get(i);
            if (isRepeatedHeaderRow(row)) {
                continue;
            }
            physicalToLogical.put(physicalLayout.dataRowPhysicalIndexes().get(i), i);
        }

        for (RowRange group : physicalLayout.imageMergedGroups()) {
            List<String> descriptions = new ArrayList<>();
            List<String> materials = new ArrayList<>();
            List<Integer> logicalIndexes = new ArrayList<>();
            for (int physicalRow = group.startRow(); physicalRow <= group.endRow(); physicalRow++) {
                Integer logicalIndex = physicalToLogical.get(physicalRow);
                if (logicalIndex == null) {
                    continue;
                }
                logicalIndexes.add(logicalIndex);
                Map<String, String> row = dataRows.get(logicalIndex);
                collectIfPresent(row, descriptionHeader, descriptions);
                collectIfPresent(row, materialTagsHeader, materials);
            }
            if (logicalIndexes.isEmpty()) {
                continue;
            }
            String mergedDescription = joinUnique(descriptions, "\n");
            String mergedMaterial = joinUnique(materials, ",");
            for (int logicalIndex : logicalIndexes) {
                Map<String, String> row = dataRows.get(logicalIndex);
                if (descriptionHeader != null && StringUtils.hasText(mergedDescription)) {
                    row.put(descriptionHeader, mergedDescription);
                }
                if (materialTagsHeader != null && StringUtils.hasText(mergedMaterial)) {
                    row.put(materialTagsHeader, mergedMaterial);
                }
            }
        }
    }

    private void collectIfPresent(Map<String, String> row, String header, List<String> collector) {
        if (header == null) {
            return;
        }
        String value = row.get(header);
        if (StringUtils.hasText(value)) {
            collector.add(value.trim());
        }
    }

    private String joinUnique(List<String> parts, String delimiter) {
        Set<String> seen = new LinkedHashSet<>();
        for (String part : parts) {
            for (String token : part.split(delimiter.equals("\n") ? "\\r?\\n" : delimiter)) {
                String trimmed = token.trim();
                if (StringUtils.hasText(trimmed)) {
                    seen.add(trimmed);
                }
            }
        }
        return String.join(delimiter, seen);
    }

    private boolean nonProductDimensionHeader(String header) {
        if (header == null) return false;
        String h = header.toLowerCase(java.util.Locale.ROOT).replaceAll("\\s+", "");
        return h.matches(".*(包装|外箱|装箱|纸箱|箱规|体积|尺寸图|尺寸示意|尺寸图片|座板|内空|钢架规格|"
            + "carton|packing|packaging|packagesize|packagedimension|volume|dimensiondrawing).*");
    }

    // 兼容历史的复合映射，只移除误指向尺寸的部分。
    private String filterDimensionMapping(String header, String fields) {
        if (!nonProductDimensionHeader(header) || fields == null || fields.startsWith("__PRICE__:")) return fields;
        return Arrays.stream(fields.split(",")).map(String::trim)
            .filter(field -> !"dimensions".equals(field) && !"sizeCode".equals(field))
            .collect(Collectors.joining(","));
    }

    private Map<String, String> sanitizeMapping(Map<String, String> mapping) {
        if (mapping == null) {
            return Map.of();
        }
        Map<String, String> result = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : mapping.entrySet()) {
            if (isImageUrlField(entry.getValue()) && isEmbeddedImageHeader(entry.getKey())) {
                continue;
            }
            String fields = filterDimensionMapping(entry.getKey(), entry.getValue());
            if (StringUtils.hasText(fields)) result.put(entry.getKey(), fields);
        }
        return result;
    }

    private void refineProductColumnMappings(Map<String, String> mapping, Map<Integer, String> cleanHeaders,
                                             Map<Integer, String> originalHeaders,
                                             List<Map<Integer, String>> dataRows) {
        boolean hasLevel = mapping.values().stream().anyMatch(fields -> mapsField(fields, "productLevel"));
        Integer seriesColumn = null;
        Integer modelColumn = null;
        for (var entry : cleanHeaders.entrySet()) {
            int column = entry.getKey();
            String original = originalHeaders.get(column);
            String clean = entry.getValue();
            if (!hasLevel && Set.of("产品定位", "产品等级", "等级").contains(clean)) {
                List<String> values = dataRows.stream().map(row -> row.get(column))
                    .filter(StringUtils::hasText).map(String::trim).filter(value -> !clean.equals(value)).distinct().toList();
                if (!values.isEmpty() && values.stream().allMatch(value -> value.matches("(?i)[SABC]"))) {
                    mapping.put(original, "productLevel");
                    hasLevel = true;
                }
            }
            if (Set.of("系列名", "系列名称").contains(clean)
                && dataRows.stream().anyMatch(row -> StringUtils.hasText(row.get(column)))) {
                seriesColumn = column;
            }
            if (Set.of("产品型号", "商品型号").contains(clean)
                && dataRows.stream().anyMatch(row -> StringUtils.hasText(row.get(column)))) {
                modelColumn = column;
            }
        }
        if (seriesColumn == null || mapping.values().stream().anyMatch(fields -> mapsField(fields, "productName"))) {
            return;
        }
        String seriesHeader = originalHeaders.get(seriesColumn);
        if (modelColumn == null) {
            mapping.put(seriesHeader, "productName");
            return;
        }
        String modelHeader = originalHeaders.get(modelColumn);
        boolean modelProvidesCode = mapsField(mapping.get(modelHeader), "externalCode");
        boolean hasCode = mapping.values().stream().anyMatch(fields -> mapsField(fields, "externalCode"));
        mapping.put(modelHeader, modelProvidesCode || !hasCode
            ? "externalCode,productName" : "productName");
        mapping.remove(seriesHeader, "categoryCode");
    }

    private boolean mapsField(String fields, String target) {
        return fields != null && Arrays.stream(fields.split(",")).map(String::trim).anyMatch(target::equals);
    }

    private String fuzzyMatchStandardField(String cleanHeader) {
        String h = cleanHeader.toLowerCase();
        if (h.contains("型号") && h.contains("品名")) {
            return "externalCode,productName";
        }
        if (h.contains("型号") || h.contains("编码") || h.contains("编号") || h.contains("item no")) {
            return "externalCode";
        }
        if (h.contains("品名") || h.contains("名称") || h.contains("产品名") || h.contains("description")) {
            return "productName";
        }
        if (h.contains("品类") || h.contains("分类") || h.contains("category")) {
            return "categoryCode";
        }
        if (h.contains("风格") || h.contains("style")) {
            return "positioningLabel";
        }
        // 码类窄匹配必须先于颜色/尺寸宽匹配，否则「颜色码/尺寸码/size code/color code」
        // 会被宽匹配截获成主色/尺寸文字，窄匹配分支成为死代码（P1-3）
        if (h.contains("颜色码") || h.contains("color code")) {
            return "colorCode";
        }
        if (h.contains("尺寸码") || h.contains("尺码") || h.contains("size code")) {
            return "sizeCode";
        }
        if (h.contains("主色") || h.contains("颜色") || h.contains("color")) {
            return "colorPrimaryName";
        }
        if (h.contains("材质码") || h.contains("面料码") || h.contains("material code")) {
            return "materialCode";
        }
        if (h.contains("材质") || h.contains("面料") || h.contains("布料") || h.contains("皮质") || h.contains("material")) {
            return "materialTags";
        }
        if (h.contains("场景") || h.contains("空间") || h.contains("scene") || h.contains("room")) {
            return "sceneTags";
        }
        // 长文本描述类表头：原文写 rspu_master.description；
        // 必须先于「材质」宽匹配，否则「材质解析」会被截获为材质标签
        if (h.contains("材质解析") || h.contains("功能配置") || h.contains("配置说明")
            || h.contains("备注") || h.contains("产品说明")
            || h.contains("dispose") || h.contains("描述")) {
            return "description";
        }
        // 「规格/模块」类表头优先映射为变体显示名（prompt 约定的标准字段）；
        // 必须先于「规格」→ dimensions 宽匹配，「规格」单独出现时仍走 dimensions（P1-3）
        if (h.contains("变体") || h.contains("模块") || h.contains("module") || h.contains("component")) {
            return "variantDisplayName";
        }
        if (h.contains("尺寸") || h.contains("规格") || h.contains("size") || h.contains("dimension")) {
            return nonProductDimensionHeader(h) ? null : "dimensions";
        }
        if (h.contains("交期") || h.contains("货期") || h.contains("生产周期") || h.contains("交货期")
            || h.contains("lead time") || h.contains("cycle")) {
            return "leadTimeDays";
        }
        if (h.contains("价格带") || h.contains("价格区间") || h.contains("价位")) {
            return "referencePriceBand";
        }
        // 价格类表头走价格列通道（由用户在向导中勾选启用），不要误映射为参考价格带
        if (h.contains("价格") || h.contains("price") || h.contains("出厂价") || h.contains("工厂价") || h.contains("供货价") || h.contains("exw")
            || h.contains("售价") || h.contains("销售价") || h.contains("单价") || h.contains("批发价") || h.contains("含税价")
            || h.contains("零售价") || h.contains("市场价") || h.contains("未税价")) {
            return "__PRICE__:" + cleanHeader;
        }
        // 图片列语义（含清洗后 URL 后缀被剥离的「主图/详情图/附图」形态）：
        // 映射为图片 URL 字段后，postProcessMapping 会按 mergedHeader 再判一次——
        // 混合列（主图URL，URL 承载）保留映射，纯内嵌列（主图/附图）仍被丢弃走内嵌提取
        if (h.contains("详情图") || h.contains("附图")) {
            return "detailImageUrls";
        }
        if (h.contains("主图")) {
            return "primaryImageUrl";
        }
        // 图片 URL/链接列：表头同时含「图」与「url/链接」特征，说明单元格是链接文字
        // 而非内嵌图片，必须映射为图片 URL 字段（否则会落进"含图不映射"分支丢链接）
        if ((h.contains("图") || h.contains("picture") || h.contains("image") || h.contains("photo"))
            && (h.contains("url") || h.contains("链接"))) {
            return "primaryImageUrl";
        }
        if (h.contains("图") || h.contains("picture") || h.contains("image") || h.contains("photo")) {
            return null; // 图片列不映射，由内嵌图片提取处理
        }
        return null;
    }

    /**
     * 扫描内嵌图片锚点列（只读锚点元数据，不读图片字节）：统计每列锚定的图片数量，
     * 供映射确认页提示「该列图片自动提取，无需映射」。
     *
     * @param fileBytes     Excel 文件字节
     * @param sheetIndex    工作表索引
     * @param mergedHeaders 列索引 → 合并表头
     * @return 图片列提示列表（按列索引升序）；解析失败返回空列表（不阻断预览）
     */
    private List<ImageColumnHint> scanImageColumnHints(byte[] fileBytes, int sheetIndex,
                                                       Map<Integer, String> mergedHeaders) {
        Map<Integer, Integer> countByColumn = new HashMap<>();
        try (InputStream in = new ByteArrayInputStream(fileBytes);
             Workbook workbook = WorkbookFactory.create(in)) {
            if (sheetIndex < 0 || sheetIndex >= workbook.getNumberOfSheets()) {
                return List.of();
            }
            Sheet sheet = workbook.getSheetAt(sheetIndex);
            Drawing<?> drawing = sheet.getDrawingPatriarch();
            if (drawing == null) {
                return List.of();
            }
            for (Shape shape : drawing) {
                collectImageAnchorCount(shape, countByColumn);
            }
        } catch (Exception e) {
            log.warn("扫描内嵌图片锚点失败（不影响预览）: {}", e.getMessage());
            return List.of();
        }
        List<ImageColumnHint> result = new ArrayList<>();
        for (Map.Entry<Integer, Integer> entry : countByColumn.entrySet().stream()
                .sorted(Map.Entry.comparingByKey()).toList()) {
            String header = mergedHeaders.get(entry.getKey());
            result.add(new ImageColumnHint(
                StringUtils.hasText(header) ? header : "第 " + (entry.getKey() + 1) + " 列",
                entry.getValue()));
        }
        return result;
    }

    /** 递归统计锚点列（ShapeContainer 编组展开，与 ExcelImageExtractor 同口径）。 */
    private void collectImageAnchorCount(Shape shape, Map<Integer, Integer> countByColumn) {
        if (shape instanceof ShapeContainer container && !(shape instanceof Picture)) {
            for (Object child : container) {
                if (child instanceof Shape childShape) {
                    collectImageAnchorCount(childShape, countByColumn);
                }
            }
            return;
        }
        if (!(shape instanceof Picture picture)) {
            return;
        }
        ClientAnchor anchor = picture.getClientAnchor();
        if (anchor != null && anchor.getCol1() >= 0) {
            countByColumn.merge((int) anchor.getCol1(), 1, Integer::sum);
        }
    }

    private String storeOriginalFile(byte[] fileBytes, String originalFilename, String batchId) {
        String extension = resolveFileExtension(originalFilename);
        String objectKey = "excel-imports/" + batchId + "." + extension;
        try {
            storageService.store(new ByteArrayInputStream(fileBytes), objectKey, fileBytes.length,
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
            return objectKey;
        } catch (IOException e) {
            log.error("保存原始 Excel 文件失败", e);
            throw new BusinessException("保存原始 Excel 文件失败");
        }
    }

    // 只有在清单的独立差异确认通过后才从来源行读取原始字节，客户端无法指定任意文件路径。
    String attachEntryImage(ExcelImportBatch batch,int row,String hash,String product) {
        var source=getPreviewRowImages(batch.getBatchId(),row).stream().filter(v->hash.equals(v.getContentHash()))
            .findFirst().orElseThrow(()->new BusinessException("来源图片改变，请重新核对"));
        String key=source.getImageKey();
        byte[] bytes;
        String type;
        if (loadRowOverrideImages(batch.getBatchId()).getOrDefault(row,List.of()).contains(key)) {
            var image=loadPreviewImage(batch.getBatchId(),key);
            if (image==null) throw new BusinessException("补充图已失效");
            bytes=image.bytes();
            type=image.contentType();
        } else {
            var ref=listCachedPreviewImages(batch.getBatchId(),batch.getSheetIndex(),row-1).stream()
                .filter(v->v.imageKey().equals(key)).findFirst().orElseThrow(()->new BusinessException("请刷新原表预览"));
            bytes=loadCachedPreviewImage(batch.getBatchId(),key);
            type=previewImageContentType(ref.extension());
        }
        if (bytes==null || !hash.equals(hashBytes(bytes)) || ImageDimensions.read(bytes)==null)
            throw new BusinessException("原图失效或无法解码");
        var stored=storeImages(List.of(new DownloadedImage("entry:"+row,bytes,type,false,false,hash)),new ArrayList<>());
        if (stored.size()!=1) throw new BusinessException("补图存储失败");
        deleteWorkbookOnRollback(stored.getFirst().objectKey());
        registerImages(product,null,stored,false,true,new BatchImportCache());
        return stored.getFirst().imageId();
    }

    private void deleteWorkbookOnRollback(String path) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) return;
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            /** 仅回收本次新建且已确认回滚的对象。 */
            @Override
            public void afterCompletion(int status) {
                if (status == STATUS_ROLLED_BACK) {
                    try {
                        storageService.delete(path);
                    } catch (IOException ex) {
                        log.warn("回收未保存的工作簿失败，path={}", path, ex);
                    }
                }
            }
        });
    }

    private String resolveFileExtension(String filename) {
        if (filename == null || filename.lastIndexOf(".") == -1) {
            return "xlsx";
        }
        return filename.substring(filename.lastIndexOf(".") + 1).toLowerCase();
    }

    private ExcelImportBatch saveBatch(String batchId, String fileName, byte[] fileBytes, AiMappingResult mappingResult,
                                       Map<Integer, String> headerMap, List<Map<Integer, String>> dataRows,
                                       List<Integer> dataRowPhysicalIndexes, int sheetIndex,
                                       Set<String> preambleValues, String headerSignature) {
        ExcelImportBatch batch = new ExcelImportBatch();
        batch.setBatchId(batchId);
        batch.setFileName(fileName);
        batch.setStatus(mappingResult.entry ? "entry_draft" : "pending");
        batch.setFactoryCode(mappingResult.factory);
        batch.setEntryFileHash(mappingResult.fileHash);
        if (mappingResult.entry) {
            batch.setRetentionHold(false);
            if (!dataRowPhysicalIndexes.isEmpty()) batch.setDataStartRow(dataRowPhysicalIndexes.getFirst()+1);
        }
        batch.setSheetIndex(sheetIndex);
        batch.setHeaderSignature(headerSignature);
        batch.setTotalRows(dataRows.size());
        batch.setSuccessCount(0);
        batch.setFailedCount(0);
        batch.setCreatedBy(SecurityOperatorContext.currentUserId());
        batch.setCreatedAt(LocalDateTime.now());
        batch.setUpdatedAt(LocalDateTime.now());
        // AI 品类猜测暂存 category_hint 列：确认导入时作为行类别列/sheet 名/用户提示之后的最后兜底；
        // 确认时会被请求中的用户品类提示覆盖（applyBatchFactoryInfo），无需新增字段
        if (StringUtils.hasText(mappingResult.categoryGuess)) {
            // category_hint 列宽 VARCHAR(16)，超长截断防御
            String guess = mappingResult.categoryGuess.trim();
            batch.setCategoryHint(guess.length() > 16 ? guess.substring(0, 16) : guess);
        }

        try {
            batch.setColumnMapping(objectMapper.writeValueAsString(mappingResult.mapping));
            batch.setPriceColumns(objectMapper.writeValueAsString(mappingResult.priceColumns));
            List<Map<String, String>> keyedRows = new ArrayList<>();
            Integer modelColumn = headerMap.entrySet().stream()
                .filter(entry -> entry.getValue().contains("型号") || entry.getValue().contains("品名"))
                .map(Map.Entry::getKey).findFirst().orElse(null);
            int section = 0;
            boolean changedHeader = false;
            for (int i = 0; i < dataRows.size(); i++) {
                Map<String, String> keyedRow = convertRowToKeyMap(dataRows.get(i), headerMap);
                int physicalIndex = dataRowPhysicalIndexes.get(i);
                keyedRow.put("__rowIndex__", String.valueOf(physicalIndex + 1));
                if (mappingResult.entry) {
                    if (isRepeatedHeaderRow(keyedRow)) {
                        section++;
                        changedHeader = keyedRow.entrySet().stream().anyMatch(e -> !e.getKey().startsWith("__")
                            && StringUtils.hasText(e.getValue()) && !ExcelHeaderNormalizer.clean(e.getKey())
                            .contains(ExcelHeaderNormalizer.clean(e.getValue())));
                    }
                    keyedRow.put("__entrySection__",String.valueOf(section));
                    if (changedHeader) keyedRow.put("__entryHeaderChanged__","true");
                    mappingResult.rawRows.get(i).formulas().forEach((col,formula) -> {
                        if (headerMap.containsKey(col)) keyedRow.put("__formula__"+headerMap.get(col),formula);
                    });
                }
                String modelValue = modelColumn != null ? dataRows.get(i).get(modelColumn) : null;
                boolean repeatedPreamble = StringUtils.hasText(modelValue) && preambleValues.contains(modelValue.trim());
                if (repeatedPreamble || isSectionTitleBeforeRepeatedHeader(dataRows, i, headerMap)) {
                    keyedRow.put("__sourceRowType__", "repeated_preamble");
                } else if (StringUtils.hasText(modelValue)) {
                    keyedRow.put("__modelStart__", "true");
                }
                keyedRows.add(keyedRow);
            }
            if (mappingResult.entry) {
                if (!isCsvContent(fileBytes,fileName)) {
                    var hidden=EntrySheetFacts.inspect(fileBytes,sheetIndex,headerMap,keyedRows);
                    if (!hidden.isEmpty()) {
                        // 隐藏列只留作公式依赖与原件证据，不默认采用隐藏的历史单价或数量。
                        mappingResult.priceColumns.removeIf(col->hidden.contains(col.getHeader()));
                        mappingResult.mapping.keySet().removeAll(hidden);
                        var active=mappingResult.priceColumns.stream().filter(v->!PRICE_ROLE_NONE.equals(v.getRole())).toList();
                        if (active.size()==1 && PRICE_ROLE_REVIEW.equals(active.getFirst().getRole())
                                && active.getFirst().getHeader().matches("(?i).*(单价|报价|价格|price).*"))
                            active.getFirst().setRole(PRICE_ROLE_FACTORY);
                        batch.setColumnMapping(objectMapper.writeValueAsString(mappingResult.mapping));
                        batch.setPriceColumns(objectMapper.writeValueAsString(mappingResult.priceColumns));
                    }
                }
                for (var row : keyedRows) row.put("__entryRole__",EntrySheetFacts.role(row));
            }
            batch.setPreviewRows(objectMapper.writeValueAsString(keyedRows));
            batch.setFailures("[]");
        } catch (Exception e) {
            log.error("序列化批次数据失败", e);
            throw new BusinessException("保存导入批次失败");
        }

        if (!mappingResult.entry) batch.setStoragePath(storeOriginalFile(fileBytes, fileName, batchId));
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            if (mappingResult.entry) {
                batchMapper.lockWorkbook(batch.getCreatedBy(), batch.getEntryFileHash());
                String path = batchMapper.workbookPath(batch.getCreatedBy(), batch.getEntryFileHash());
                try {
                    if (path == null || !storageService.exists(path)) {
                        path = storeOriginalFile(fileBytes, fileName, batchId);
                        deleteWorkbookOnRollback(path);
                    }
                } catch (IOException ex) {
                    throw new BusinessException("无法核对工作簿原件，请稍后重试");
                }
                batch.setStoragePath(path);
            }
            batchMapper.insert(batch);
        });
        return batch;
    }

    /** 报价册分段标题占用首列图片格，且下一行重新列出表头，不应继承上一个商品的型号。 */
    private boolean isSectionTitleBeforeRepeatedHeader(List<Map<Integer, String>> rows, int index,
                                                       Map<Integer, String> headerMap) {
        if (index + 1 >= rows.size() || headerMap.isEmpty()) {
            return false;
        }
        int firstColumn = Collections.min(headerMap.keySet());
        if (!isEmbeddedImageHeader(headerMap.get(firstColumn))) {
            return false;
        }
        Map<Integer, String> row = rows.get(index);
        String title = row.get(firstColumn);
        if (!StringUtils.hasText(title) || title.stripLeading().startsWith("=") || looksLikeUrl(title)) {
            return false;
        }
        boolean hasOtherContent = row.entrySet().stream().anyMatch(cell -> cell.getKey() != firstColumn
            && StringUtils.hasText(cell.getValue()) && !"#N/A".equals(cell.getValue().trim()));
        return !hasOtherContent && isRepeatedHeaderRow(convertRowToKeyMap(rows.get(index + 1), headerMap));
    }

    private Map<String, String> convertRowToKeyMap(Map<Integer, String> row, Map<Integer, String> headerMap) {
        Map<String, String> result = new LinkedHashMap<>();
        for (Map.Entry<Integer, String> entry : headerMap.entrySet().stream().sorted(Map.Entry.comparingByKey()).toList()) {
            String header = entry.getValue();
            if (!StringUtils.hasText(header)) {
                // 空表头单元格无法作为 JSON key，跳过
                continue;
            }
            String value = row.getOrDefault(entry.getKey(), "");
            result.put(header, value);
        }
        return result;
    }

    private ExcelAiMappingResponse buildMappingResponse(ExcelImportBatch batch, Map<Integer, String> headerMap,
                                                        AiMappingResult mappingResult) {
        ExcelAiMappingResponse response = new ExcelAiMappingResponse();
        response.setBatchId(batch.getBatchId());
        response.setHeaders(headerMap.entrySet().stream()
            .sorted(Map.Entry.comparingByKey())
            .map(Map.Entry::getValue)
            .toList());
        response.setSuggestedMapping(mappingResult.mapping);
        response.setPriceColumns(mappingResult.priceColumns);
        response.setNotes(mappingResult.notes);

        try {
            List<Map<String, String>> previewRows = objectMapper.readValue(batch.getPreviewRows(),
                new TypeReference<List<Map<String, String>>>() {
                });
            response.setPreviewRows(previewRows.subList(0, Math.min(previewRows.size(), PREVIEW_ROW_COUNT)));
            response.setUnmappedColumns(buildUnmappedColumns(headerMap, mappingResult, previewRows));
        } catch (Exception e) {
            log.warn("解析预览行失败，batchId={}", batch.getBatchId(), e);
            response.setPreviewRows(new ArrayList<>());
            response.setUnmappedColumns(new ArrayList<>());
        }
        return response;
    }

    /**
     * 构建未映射列清单：所有非空表头中，未被建议映射且未被识别为价格列的列。
     *
     * @param headerMap     原始表头映射（物理列索引 → 表头）
     * @param mappingResult AI 映射结果
     * @param previewRows   原始数据行（表头 → 值）
     * @return 未映射列信息列表（按列顺序）
     */
    private List<UnmappedColumnInfo> buildUnmappedColumns(Map<Integer, String> headerMap,
                                                          AiMappingResult mappingResult,
                                                          List<Map<String, String>> previewRows) {
        Set<String> mappedHeaders = new HashSet<>(mappingResult.mapping.keySet());
        for (PriceColumnInfo priceColumn : mappingResult.priceColumns) {
            if (StringUtils.hasText(priceColumn.getHeader())) {
                mappedHeaders.add(priceColumn.getHeader());
            }
        }

        List<UnmappedColumnInfo> result = new ArrayList<>();
        int sampleLimit = 3;
        for (String header : headerMap.values()) {
            if (!StringUtils.hasText(header) || mappedHeaders.contains(header)) {
                continue;
            }
            UnmappedColumnInfo info = new UnmappedColumnInfo();
            info.setHeader(header);
            List<String> samples = new ArrayList<>();
            for (Map<String, String> row : previewRows) {
                String value = row.get(header);
                if (StringUtils.hasText(value)) {
                    String trimmed = value.trim();
                    if (!samples.contains(trimmed)) {
                        samples.add(trimmed);
                        if (samples.size() >= sampleLimit) {
                            break;
                        }
                    }
                }
            }
            info.setSampleValues(samples);
            result.add(info);
        }
        return result;
    }

    List<Map<String, String>> loadRawDataRows(ExcelImportBatch batch) {
        if (!StringUtils.hasText(batch.getPreviewRows())) {
            return List.of();
        }
        try {
            return objectMapper.readValue(batch.getPreviewRows(), new TypeReference<List<Map<String, String>>>() {
            });
        } catch (Exception e) {
            log.error("读取批次原始数据失败，batchId={}", batch.getBatchId(), e);
            throw new BusinessException("读取批次原始数据失败");
        }
    }

    List<PriceColumnInfo> loadPriceColumns(ExcelImportBatch batch) {
        if (!StringUtils.hasText(batch.getPriceColumns())) {
            return List.of();
        }
        try {
            List<PriceColumnInfo> columns = objectMapper.readValue(batch.getPriceColumns(), new TypeReference<List<PriceColumnInfo>>() {
            });
            columns.forEach(this::normalizeStoredPriceRole);
            return columns;
        } catch (Exception e) {
            log.error("读取批次价格列失败，batchId={}", batch.getBatchId(), e);
            return List.of();
        }
    }

    private void normalizeStoredPriceRole(PriceColumnInfo column) {
        String headerRole = resolvePriceRole(column.getHeader());
        if (PRICE_ROLE_NONE.equals(headerRole)
            || (PRICE_ROLE_SALES.equals(column.getRole()) && !PRICE_ROLE_FACTORY.equals(headerRole))) {
            column.setRole(PRICE_ROLE_NONE);
        } else if (PRICE_ROLE_SALES.equals(column.getRole())) {
            column.setRole(headerRole);
        }
    }

    private List<PriceColumnInfo> filterSelectedPriceColumns(List<PriceColumnInfo> all,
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
    private List<PriceColumnInfo> resolveSelectedPriceColumns(List<PriceColumnInfo> all,
                                                              ExcelAiMappingRequest request) {
        return resolveSelectedPriceColumns(all, request, false);
    }

    private List<PriceColumnInfo> resolveSelectedPriceColumns(List<PriceColumnInfo> all,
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

    private Map<String, String> explicitPriceRoles(List<PriceColumnSelection> selections) {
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

    private EmbeddedImagesResult loadEmbeddedImages(ExcelImportBatch batch) {
        if (!StringUtils.hasText(batch.getStoragePath())) {
            return new EmbeddedImagesResult(Collections.emptyMap(), false, null, null);
        }
        try (InputStream in = storageService.get(batch.getStoragePath())) {
            return loadEmbeddedImages(in.readAllBytes(), batch.getFileName(), batch.getBatchId());
        } catch (Exception e) {
            log.warn("提取 Excel 内嵌图片失败，batchId={}", batch.getBatchId(), e);
            return new EmbeddedImagesResult(Collections.emptyMap(), false, null, e.getMessage());
        }
    }

    /**
     * 从已加载的文件字节中提取内嵌图片，避免重复读取 storage（预览接口复用）。
     */
    private EmbeddedImagesResult loadEmbeddedImages(byte[] fileBytes, String fileName, String batchId) {
        if (fileBytes == null || fileBytes.length == 0) {
            return new EmbeddedImagesResult(Collections.emptyMap(), false, null, null);
        }
        try {
            // CSV 无内嵌图片概念：直接返回空结果，不走 POI 解析，
            // 避免每个 CSV 批次都产生一条虚假的「图片提取失败」批次级失败明细（P2-9）
            if (isCsvContent(fileBytes, fileName)) {
                return new EmbeddedImagesResult(Collections.emptyMap(), false, null, null);
            }
            long maxBytes = (long) maxTotalImageMb * 1024 * 1024;
            ExcelImageExtractor.ExtractionResult extraction =
                ExcelImageExtractor.extractWithLimit(new MultipartFileAdapter(fileBytes, fileName), maxBytes);
            return new EmbeddedImagesResult(extraction.images(), extraction.truncated(),
                extraction.truncationReason(), null);
        } catch (Exception e) {
            log.warn("提取 Excel 内嵌图片失败，batchId={}", batchId, e);
            return new EmbeddedImagesResult(Collections.emptyMap(), false, null, e.getMessage());
        }
    }

    /**
     * 判断文件内容是否为 CSV（与 ExcelFileValidator 同思路：按魔数判断，文件名为兜底）。
     * 文件已通过上传校验，非 XLSX（ZIP）/XLS（OLE2）魔数即为 CSV。
     *
     * @param bytes    文件字节
     * @param fileName 原始文件名
     * @return true 表示 CSV（无内嵌图片）
     */
    private boolean isCsvContent(byte[] bytes, String fileName) {
        if (bytes != null && bytes.length >= 4) {
            boolean xlsxMagic = bytes[0] == 'P' && bytes[1] == 'K';
            boolean xlsMagic = (bytes[0] & 0xFF) == 0xD0 && (bytes[1] & 0xFF) == 0xCF;
            return !xlsxMagic && !xlsMagic;
        }
        return fileName != null && fileName.toLowerCase().endsWith(".csv");
    }

    /**
     * 内嵌图片提取结果：图片分组 + 是否截断 + 截断原因（区分总字节/总张数超限）+ 整体失败原因。
     */
    private record EmbeddedImagesResult(Map<String, List<ExcelImageExtractor.EmbeddedImage>> images,
                                        boolean truncated, String truncationReason, String errorMessage) {
    }

    /**
     * 重建导入数据行的物理布局（与 previewRows 顺序一一对应）。
     *
     * <p>与预览时解析同一原始文件（EasyExcel 行序确定，两次解析必然一致），
     * 用真实物理行号把数据行与 POI 图片锚点行精确对齐，根治「表头行数假设」
     * 导致的图片挂错行问题。同时从合并表头提取图片列的真实物理列索引——
     * previewRows 经 jsonb 存储后键序被打乱，不能用于推断列位置。
     * 失败时返回 null，调用方回退旧的序号换算行为。</p>
     *
     * @param batch 导入批次
     * @return 物理布局（数据行物理行号序列 + 图片列索引 + 数据列边界），失败为 null
     */
    private PhysicalLayout loadPhysicalLayout(ExcelImportBatch batch) {
        if (!StringUtils.hasText(batch.getStoragePath())) {
            return null;
        }
        LayoutKey key = layoutKey(batch);
        PhysicalLayout cached = physicalLayouts.get(key);
        if (cached != null) return cached;
        try (InputStream in = storageService.get(batch.getStoragePath())) {
            return loadPhysicalLayout(in.readAllBytes(), batch);
        } catch (Exception e) {
            log.warn("重建数据行物理布局失败，batchId={}", batch.getBatchId(), e);
            return null;
        }
    }

    private record LayoutKey(String batchId, String storagePath, int sheetIndex) {}

    private final Map<LayoutKey, PhysicalLayout> physicalLayouts = Collections.synchronizedMap(
        new LinkedHashMap<LayoutKey, PhysicalLayout>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<LayoutKey, PhysicalLayout> eldest) {
                return size() > 24;
            }
        });

    private LayoutKey layoutKey(ExcelImportBatch batch) {
        return new LayoutKey(batch.getBatchId(), batch.getStoragePath(), batch.getSheetIndex() != null ? batch.getSheetIndex() : 0);
    }

    /**
     * 从已经加载的文件重建布局。缓存只保留文件对应的工作表结构，不保留原始数据或图片。
     */
    private PhysicalLayout loadPhysicalLayout(byte[] fileBytes, ExcelImportBatch batch) {
        if (fileBytes == null || fileBytes.length == 0) {
            return null;
        }
        LayoutKey key = layoutKey(batch);
        if (StringUtils.hasText(key.storagePath())) {
            PhysicalLayout cached = physicalLayouts.get(key);
            if (cached != null) return cached;
        }
        try {
            PhysicalLayout layout = readPhysicalLayout(fileBytes, key.sheetIndex(),batch);
            if (StringUtils.hasText(key.storagePath())) physicalLayouts.put(key, layout);
            return layout;
        } catch (Exception e) {
            log.warn("重建数据行物理布局失败，batchId={}", batch.getBatchId(), e);
            return null;
        }
    }

    private PhysicalLayout readPhysicalLayout(byte[] fileBytes, int sheetIndex, ExcelImportBatch batch) {
        List<IndexedRow> rawRows = parseExcelRaw(fileBytes, sheetIndex);
        if ("entry_draft".equals(batch.getStatus()) && batch.getDataStartRow()!=null && !rawRows.isEmpty()) {
            for (var part : entrySections(rawRows)) {
                int first = detectHeaderLayout(valuesOf(part)).dataStartIndex();
                if (first<part.size() && part.get(first).physicalRowIndex()+1==batch.getDataStartRow()
                        && Objects.equals(batch.getTotalRows(),part.size()-first)) {
                    rawRows=part;
                    break;
                }
            }
        }
        List<Map<Integer, String>> rawValues = valuesOf(rawRows);
        HeaderLayout headerLayout = detectHeaderLayout(rawValues);
        List<Integer> indexes = new ArrayList<>();
        for (int i = headerLayout.dataStartIndex(); i < rawRows.size(); i++) {
            indexes.add(rawRows.get(i).physicalRowIndex());
        }
        Map<Integer, String> headerMap = Map.of();
        if (headerLayout.headerRowCount() > 0 && rawValues.size() > headerLayout.headerStartIndex()) {
            List<Map<Integer, String>> headerRows = headerLayout.mergeSubHeader()
                ? rawValues.subList(headerLayout.headerStartIndex(), headerLayout.dataStartIndex())
                : List.of(rawValues.get(headerLayout.headerStartIndex()));
            List<Map<Integer, String>> dataRows = rawValues.subList(headerLayout.dataStartIndex(), rawValues.size());
            headerMap = ExcelHeaderNormalizer.disambiguateDuplicateHeaders(
                completeUnlabeledHeaders(ExcelHeaderNormalizer.mergeHeaderRows(headerRows), dataRows));
        }
        List<Integer> columns = headerMap.keySet().stream().sorted().toList();
        int minCol = columns.isEmpty() ? Integer.MAX_VALUE : columns.getFirst();
        int maxCol = columns.isEmpty() ? -1 : columns.getLast();
        List<String> orderedHeaders = new ArrayList<>();
        Set<Integer> imageColumns = new HashSet<>();
        for (Integer column : columns) {
            String header = headerMap.get(column);
            if (isEmbeddedImageHeader(header)) imageColumns.add(column);
            if (StringUtils.hasText(header)) orderedHeaders.add(header);
        }
        var merges = readSheetMerges(fileBytes, sheetIndex, headerMap, imageColumns);
        return new PhysicalLayout(indexes, imageColumns, minCol, maxCol, merges.imageGroups(),
            merges.name(), orderedHeaders, merges.byHeader());
    }

    private record SheetMerges(String name, List<RowRange> imageGroups, Map<String, List<RowRange>> byHeader) {}

    private SheetMerges readSheetMerges(byte[] fileBytes, int sheetIndex, Map<Integer, String> headerMap,
                                       Set<Integer> imageColumns) {
        try (Workbook workbook = WorkbookFactory.create(new ByteArrayInputStream(fileBytes))) {
            if (sheetIndex < 0 || sheetIndex >= workbook.getNumberOfSheets()) {
                return new SheetMerges(null, List.of(), Map.of());
            }
            Sheet sheet = workbook.getSheetAt(sheetIndex);
            Set<RowRange> imageGroups = new LinkedHashSet<>();
            Map<String, List<RowRange>> byHeader = new HashMap<>();
            for (CellRangeAddress region : sheet.getMergedRegions()) {
                var range = new RowRange(region.getFirstRow(), region.getLastRow());
                int column = region.getFirstColumn();
                if (region.getFirstRow() >= 0 && region.getLastRow() >= region.getFirstRow() && imageColumns.contains(column)) {
                    imageGroups.add(range);
                }
                String header = headerMap.get(column);
                if (region.getFirstRow() != region.getLastRow() && StringUtils.hasText(header)) {
                    byHeader.computeIfAbsent(header, key -> new ArrayList<>()).add(range);
                }
            }
            Comparator<RowRange> byStart = Comparator.comparingInt(RowRange::startRow);
            byHeader.values().forEach(ranges -> ranges.sort(byStart));
            return new SheetMerges(sheet.getSheetName(), imageGroups.stream().sorted(byStart).toList(), byHeader);
        } catch (Exception e) {
            log.warn("读取工作表合并区域失败，sheetIndex={}", sheetIndex, e);
            return new SheetMerges(null, List.of(), Map.of());
        }
    }

    private Map<String, List<CategoryDict>> preloadDicts() {
        Map<String, List<CategoryDict>> cache = new HashMap<>();
        cache.put("category", safeList(dictService.listByType("category")));
        cache.put("style", safeList(dictService.listByType("style")));
        cache.put("grade", safeList(dictService.listByType("grade")));
        cache.put("scene", safeList(dictService.listByType("scene")));
        cache.put("material", safeList(dictService.listByType("material")));
        cache.put("size", safeList(dictService.listByType("size")));
        cache.put("color", safeList(dictService.listByType("color")));
        cache.put("factory_level", safeList(dictService.listByType("factory_level")));
        // material_grade：价格列材质等级解析（4.4 迁入字典体系，替代硬编码 switch）
        cache.put("material_grade", safeList(dictService.listByType("material_grade")));
        return cache;
    }

    private List<CategoryDict> safeList(List<CategoryDict> list) {
        return list == null ? List.of() : list;
    }

    private Map<String, Map<String, String>> safeAliases(Map<String, Map<String, String>> aliases) {
        return aliases == null ? Map.of() : aliases;
    }

    /**
     * 预载本批次工厂的生效交期规则（3.4）：工厂由请求级 defaultFactoryCode 确定，
     * 批次内固定，一把查询后行内走内存匹配，替代原"每价格列每行一次"的逐行查库。
     *
     * @param request 确认导入请求
     * @return 生效规则快照；未指定工厂时为空列表
     */
    private List<FactoryLeadTimeRule> preloadLeadTimeRules(ExcelAiMappingRequest request) {
        String factoryCode = StringUtils.hasText(request.getDefaultFactoryCode())
            ? request.getDefaultFactoryCode() : null;
        if (factoryCode == null) {
            return List.of();
        }
        List<FactoryLeadTimeRule> rules = factoryLeadTimeRuleService.listActiveRules(factoryCode);
        return rules != null ? rules : List.of();
    }

    /**
     * 批次末聚合落库未归一值采集（3.4）：同 (dictType, value, batchId) 在行循环内已按
     * 出现次数累计，此处一次性写库——单次出现的走原 {@code record}（语义逐字不变），
     * 多次出现的走计数聚合版本；最终 occurrence_count 与逐条实时采集完全一致。
     */
    private void flushUnresolvedValuesQuietly(BatchImportCache importCache) {
        if (importCache.unresolvedCounts.isEmpty()) {
            return;
        }
        try {
            String operator = SecurityOperatorContext.currentUsername();
            importCache.unresolvedCounts.forEach((key, count) -> {
                if (count == 1) {
                    dictUnresolvedService.record(key.dictType(), key.rawValue(), key.batchId(), operator);
                } else {
                    dictUnresolvedService.recordOccurrences(key.dictType(), key.rawValue(), count,
                        key.batchId(), operator);
                }
            });
        } catch (Exception e) {
            // 采集是辅助链路，任何失败都不能阻断导入主流程
            log.warn("未归一值批次落库失败", e);
        }
    }

    /**
     * 批次级预加载（消除行循环 N+1）：本批次出现过的全部源商品编码经
     * {@link SupplierIdentityResolutionService#resolveBatch} 统一解析身份
     * （supplier_product_ref 优先 + 受限 legacy fallback，设计文档 v3.3 §9 Phase 3），
     * 建立「编码 → RSPU」缓存，并对命中的 RSPU 各用一把 in 查询批量预载变体与图片快照。
     *
     * <p>AI 解析（字段映射/品类猜测）在预览确认阶段已完成，导入行循环不再调用大模型；
     * 行内 externalCode 由映射列取值 + 复合「型号品名」拆分确定性得出，可在循环前收集。
     * 预加载未命中的编码不写入缓存（不预写 negative），行内 miss 时仍实时单查回填，
     * 与原实现的并发可见性保持一致。</p>
     *
     * @param rawDataRows 数据行（已完成 forward fill / 预览编辑 / 跳过行过滤）
     * @param mapping     表头 → 标准字段映射
     * @param request     导入请求（defaultFactoryCode 提供身份解析的工厂上下文）
     * @return 批次导入缓存
     */
    private BatchImportCache preloadBatchCache(List<Map<String, String>> rawDataRows,
                                               Map<String, String> mapping,
                                               ExcelAiMappingRequest request) {
        BatchImportCache cache = new BatchImportCache();
        Set<String> codes = new LinkedHashSet<>();
        for (Map<String, String> dataRow : rawDataRows) {
            String code = resolveRowExternalCode(dataRow, mapping);
            if (StringUtils.hasText(code)) {
                codes.add(code);
            }
        }
        if (codes.isEmpty()) {
            return cache;
        }
        // 身份解析切换（§9 Phase 3）：supplier_product_ref 优先；legacy fallback 仅在
        // 工厂上下文（defaultFactoryCode）可验证且该工厂下唯一无歧义时命中，
        // 无工厂上下文时不再按 external_code 全局猜测（禁止裸 fallback）
        String factoryCode = StringUtils.hasText(request.getDefaultFactoryCode())
            ? request.getDefaultFactoryCode().trim() : null;
        Map<String, SupplierIdentityResolutionService.ResolvedIdentity> resolved =
            supplierIdentityResolutionService.resolveBatch(factoryCode, null, codes);
        if (resolved.isEmpty()) {
            return cache;
        }
        List<String> resolvedRspuIds = resolved.values().stream()
            .map(SupplierIdentityResolutionService.ResolvedIdentity::getRspuId)
            .distinct()
            .toList();
        // @TableLogic 自动排除软删；行内单查会区分型号从未录入和原商品在回收站。
        Map<String, RspuMaster> rspuById = rspuMapper.selectBatchIds(resolvedRspuIds).stream()
            .collect(Collectors.toMap(RspuMaster::getRspuId, r -> r, (a, b) -> a));
        // 多个编码可能解析到同一 RSPU（ref 归一命中），变体/图片预载按 rspu_id 去重
        Set<String> hitRspuIdSet = new LinkedHashSet<>();
        for (Map.Entry<String, SupplierIdentityResolutionService.ResolvedIdentity> entry : resolved.entrySet()) {
            RspuMaster rspu = rspuById.get(entry.getValue().getRspuId());
            if (rspu != null && !cache.rspuByExternalCode.containsKey(entry.getKey())) {
                cache.rspuByExternalCode.put(entry.getKey(), rspu);
                hitRspuIdSet.add(rspu.getRspuId());
            }
        }
        if (hitRspuIdSet.isEmpty()) {
            return cache;
        }
        List<String> hitRspuIds = new ArrayList<>(hitRspuIdSet);
        // 无变体/图片的命中 RSPU 也初始化为空快照，避免行内首次触碰时再单查
        hitRspuIds.forEach(id -> {
            cache.variantsByRspuId.put(id, new ArrayList<>());
            cache.imagesByRspuId.put(id, new ArrayList<>());
        });
        rspuVariantMapper.selectList(new QueryWrapper<RspuVariant>().in("rspu_id", hitRspuIds))
            .forEach(v -> cache.variantsByRspuId.get(v.getRspuId()).add(v));
        imageAssetsMapper.selectList(new QueryWrapper<ImageAssets>().in("rspu_id", hitRspuIds))
            .forEach(img -> cache.imagesByRspuId.get(img.getRspuId()).add(img));
        return cache;
    }

    /**
     * 预加载用：按 {@link #buildProductImportRow} 同款逻辑解析行 externalCode
     * （映射取值 + 复合「型号品名」拆分），仅供循环前收集编码，不影响行内真实解析；
     * 个别边界情形未收集到时由行内 miss 单查兜底，不影响正确性。
     *
     * @param dataRow 数据行（表头 → 值）
     * @param mapping 表头 → 标准字段映射
     * @return 行 externalCode（trim 后），无值时为 null
     */
    private String resolveRowExternalCode(Map<String, String> dataRow, Map<String, String> mapping) {
        Map<String, String> standardValues = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : dataRow.entrySet()) {
            String standardField = mapping.get(entry.getKey());
            if (!StringUtils.hasText(standardField)) {
                continue;
            }
            if (standardField.contains(",")) {
                for (String field : standardField.split(",")) {
                    putMappedValue(standardValues, field.trim(), entry.getValue());
                }
            } else {
                putMappedValue(standardValues, standardField, entry.getValue());
            }
        }
        String externalCode = getValue(standardValues, "externalCode");
        String productName = getValue(standardValues, "productName");
        // 与 splitExternalCodeAndProductName 同语义：复合列值等于品名时拆分取型号段
        if (externalCode != null && externalCode.equals(productName)) {
            int idx = findSplitIndex(externalCode);
            if (idx > 0) {
                externalCode = externalCode.substring(0, idx).trim();
            }
        }
        return externalCode;
    }

    private void putMappedValue(Map<String, String> values, String field, String value) {
        if (StringUtils.hasText(value) || !values.containsKey(field)) {
            values.put(field, value);
        }
    }

    private String resolveRowProductName(Map<String, String> dataRow, Map<String, String> mapping) {
        if (dataRow == null) {
            return null;
        }
        Map<String, String> values = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : dataRow.entrySet()) {
            String fields = mapping.get(entry.getKey());
            if (StringUtils.hasText(fields)) {
                for (String field : fields.split(",")) {
                    putMappedValue(values, field.trim(), entry.getValue());
                }
            }
        }
        String name = getValue(values, "productName");
        String code = getValue(values, "externalCode");
        if (name != null && name.equals(code)) {
            int index = findSplitIndex(name);
            if (index > 0) {
                return name.substring(nameStartIndex(name, index)).trim();
            }
        }
        return name;
    }

    private String resolveRowGroupingCode(Map<String, String> row, Map<String, String> mapping) {
        String externalCode = resolveRowExternalCode(row, mapping);
        return StringUtils.hasText(externalCode) ? externalCode : mergedProductKey(row, resolveRowProductName(row, mapping));
    }

    private String mergedProductKey(Map<String, String> row, String productName) {
        String marker = row.get("__mergedProductGroup__");
        return StringUtils.hasText(marker) && StringUtils.hasText(productName)
            ? marker + ":" + productName.trim() : null;
    }

    private String modelAndNameIdentity(String externalCode, Map<String, String> row,
                                        Map<String, String> mapping) {
        boolean combinedColumn = mapping.values().stream().anyMatch(fields -> fields != null
            && Arrays.stream(fields.split(",")).map(String::trim).anyMatch("externalCode"::equals)
            && Arrays.stream(fields.split(",")).map(String::trim).anyMatch("productName"::equals));
        return combinedColumn
            ? externalCode + "\u0000" + Objects.toString(resolveRowProductName(row, mapping), "")
            : externalCode;
    }

    private RowResult processRowInTransaction(Map<String, String> dataRow, Map<String, String> mapping,
                                              String categoryHint,
                                              List<PriceColumnInfo> priceColumns,
                                              ExcelAiMappingRequest request,
                                              Map<String, List<ExcelImageExtractor.EmbeddedImage>> embeddedImages,
                                              Map<String, List<CategoryDict>> dictCache, int rowIndex,
                                              Long importRowId, Integer physicalRowIndex,
                                              ProductGroup currentGroup, PhysicalLayout physicalLayout,
                                              int sheetIndex, String sheetName, String categoryGuess,
                                              String batchId, BatchImportCache importCache,
                                              String rowCategorySelection, String originalFilename,
                                              String mappingVersion, AttemptRowContext attemptRow) {
        // 事务外预处理：行构建/校验、URL 图片下载、内嵌图提取。
        // 网络与文件 IO 耗时可达数十秒，绝不放入 DB 事务（长事务占用连接池会拖垮全系统）；
        // 同时 MinIO 不参与 DB 事务，先存文件、事务内只登记元数据。
        // 行回滚时可能产生孤儿存储对象，属可接受代价（量大时可加定期清理）。
        PreparedRow prep = prepareRow(dataRow, mapping, categoryHint, priceColumns, request,
            embeddedImages, dictCache, rowIndex, importRowId, physicalRowIndex,
            currentGroup, physicalLayout, sheetIndex, sheetName, categoryGuess, batchId, importCache,
            rowCategorySelection);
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
        List<StoredImage> storedProductImages = storeImages(uniqueProductImages, prep.rowIssues());
        List<StoredImage> storedVariantImages = storeImages(uniqueVariantImages, prep.rowIssues());

        // 事务内：纯数据库写入（RSPU/关联/变体/RSKU/图片元数据/异步任务），保持短事务
        DefaultTransactionDefinition def = new DefaultTransactionDefinition();
        TransactionStatus status = transactionManager.getTransaction(def);
        try {
            RowResult result = persistRow(prep, storedProductImages, storedVariantImages,
                dataRow, priceColumns, request, dictCache, rowIndex, importRowId, currentGroup, importCache,
                originalFilename, batchId, sheetIndex, physicalRowIndex,
                mappingVersion, mapping, attemptRow);
            // P0-F（§31/§50.2）：AttemptItem 计数/终态与该行领域写入同事务提交/回滚——
            // 行级原子性：事务回滚则计数不留痕，Recovery 可安全重做
            if (attemptRow != null) {
                int displayRow = physicalRowIndex != null ? physicalRowIndex + 1 : rowIndex;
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
            throw new BusinessException("系统异常: " + safeErrorMessage(e));
        }
    }

    /**
     * 行预处理（事务外）：行构建、校验、图片下载/提取、主图策略计算。
     * 返回的 {@link PreparedRow#earlyResult()} 非空时表示该行应直接跳过。
     */
    private PreparedRow prepareRow(Map<String, String> dataRow, Map<String, String> mapping, String categoryHint,
                                   List<PriceColumnInfo> priceColumns,
                                   ExcelAiMappingRequest request,
                                   Map<String, List<ExcelImageExtractor.EmbeddedImage>> embeddedImages,
                                   Map<String, List<CategoryDict>> dictCache, int rowIndex, Long importRowId,
                                   Integer physicalRowIndex,
                                   ProductGroup currentGroup, PhysicalLayout physicalLayout,
                                   int sheetIndex, String sheetName, String categoryGuess, String batchId,
                                   BatchImportCache importCache, String rowCategorySelection) {
        if (isNoteOrEmptyRow(dataRow, mapping)) {
            log.debug("第 {} 行为说明或空行，已跳过", rowIndex);
            return PreparedRow.skip(RowResult.skipped("说明或空行"));
        }
        if (isRepeatedHeaderRow(dataRow) || isPriceGradeHeaderRow(dataRow)) {
            log.debug("第 {} 行为重复表头行，已跳过", rowIndex);
            return PreparedRow.skip(RowResult.skipped("重复表头行"));
        }
        if (isComboSummaryRow(dataRow, mapping)) {
            log.debug("第 {} 行为组合汇总价行，已跳过", rowIndex);
            return PreparedRow.skip(RowResult.skipped("组合汇总价行"));
        }

        excelImportRowService.updateStage(importRowId, "build_product_row");
        boolean categoryModeEnabled = request.getCategoryMode() != null;
        // 新模式（SINGLE/MIXED）下 Sheet 名 / 品类提示 / categoryGuess 不走 buildProductImportRow 的旧兜底链，
        // 只保留行内类别列原值，由下方收敛兜底链解析（§26.1）；
        // 旧路径（未选导入方式）参数原样传入，兜底链维持现状（行类别列 → Sheet 名 → 品类提示 → categoryGuess）
        ProductImportRow row = buildProductImportRow(dataRow, mapping,
            categoryModeEnabled ? null : categoryHint,
            categoryModeEnabled ? null : categoryGuess,
            categoryModeEnabled ? null : sheetName,
            dictCache, importCache);
        if (categoryModeEnabled) {
            // 收敛兜底链：清洗页行级最终选择 → 行内类别列确定性归一 → SINGLE 默认品类；
            // MIXED 无更多兜底（品类完整性由 confirmAndImport 前置校验整批拦截）
            row.setCategoryCode(resolveFinalCategoryCode(dataRow, mapping, rowCategorySelection,
                request.getCategoryMapping(), dictCache,
                request.getCategoryMode() == CategoryMode.SINGLE ? categoryHint : null, importCache));
        } else {
            // 品类分层解析：中文品名/方言 → 字典码（用户确认映射 > 字典码 > 字典名 > 别名库），未命中保留原值
            String normalizedCategory = normalizeCategoryCode(row.getCategoryCode(), request.getCategoryMapping(),
                dictCache, importCache);
            if (normalizedCategory != null) {
                row.setCategoryCode(normalizedCategory);
            }
        }
        if (importCache.specification!=null && !StringUtils.hasText(row.getProductName())) {
            String category=row.getCategoryCode();
            dictCache.getOrDefault("category",List.of()).stream().filter(x->Objects.equals(x.getDictCode(),category))
                .findFirst().ifPresent(x->row.setProductName(x.getDictName()));
        }
        List<String> rowIssues = new ArrayList<>();
        // 风格容错（2026-11-04）：未识别的风格词不再整行失败——可解析值保留，
        // 不可解析值降级为「待识别」（置空由 createRspu 统一兜底），记行级问题。
        // 与 TBD 编码降级、三码容错同一哲学：工厂方言不应阻断建档，AI 看图识别后补风格
        normalizeRowStylesWithFallback(row, dictCache, rowIssues);
        validateSizePricing(row.getDimensionsText(), (priceColumns != null && !priceColumns.isEmpty())
            || StringUtils.hasText(getMappedCellValue(dataRow, mapping, "retailPrice")));
        String error = validateRow(row, dictCache);
        if (error != null) {
            throw new BusinessException(error);
        }

        // 3.4：stage 中间态（download_images/create_rspu/...）不再逐步落库——processing_stage
        // 全链路无读取方，仅保留行进入处理的首个 stage（build_product_row）作诊断标记；
        // 失败语义由 markFailed 的 failure_stage/failure_reason 承载，不受影响
        // 三码容错解析（V19）：未识别的尺寸/颜色/材质码降级为原文保留并采集待治理，不阻断导入
        resolveVariantCodeFields(row, dictCache, rowIssues, batchId, importCache);
        List<DownloadedImage> images = new ArrayList<>();
        // 数据清洗页用户覆盖图片优先级最高；有覆盖时跳过 Excel 内嵌图与 URL 图
        List<DownloadedImage> overrideImages = loadOverrideImages(batchId, importRowId, rowIndex, rowIssues);
        if (!overrideImages.isEmpty()) {
            images.addAll(overrideImages);
        } else {
            images.addAll(downloadUrlImages(row, rowIndex));
            images.addAll(extractEmbeddedImagesForRow(embeddedImages, rowIndex, physicalRowIndex, physicalLayout,
                sheetIndex, rowIssues));
        }

        // 同型号连续行归入上一产品的 RSPU（规格模块共享产品主图，不再创建独立产品）
        String groupKey = trim(row.getExternalCode());
        if (!StringUtils.hasText(groupKey)) {
            groupKey = mergedProductKey(dataRow, row.getProductName());
        }
        if (importCache.specification!=null && importCache.specification.pendingModel()) groupKey="pending";
        boolean sameProduct = currentGroup != null && StringUtils.hasText(groupKey)
            && groupKey.equals(currentGroup.externalCode);

        // 模块行图片：组内已有主图时全部作为详情图；组内尚无主图时允许本行首图升为主图
        boolean allowPrimary = !sameProduct || !currentGroup.hasPrimaryImage;
        // 统一录入先完成逐图决策与共图绑定，再为款式选封面。原始行不得提前提升证据图。
        if (importCache.sourceBatch != null && "entry_draft".equals(importCache.sourceBatch.getStatus())) allowPrimary = false;
        // 表格有图片列时启用严格主图模式：规格模块示例图不兜底升主图，避免示例图被当成产品主图
        boolean strictPrimary = physicalLayout != null && !physicalLayout.imageColumns().isEmpty();
        // 产品级图：URL 图 + 产品图样列内嵌图 → 挂 RSPU；
        // 变体级图：规格模块示例图（锚在模块列等非图片列）→ 挂本行变体，变体无图时展示层回退产品主图
        List<DownloadedImage> productImages = images.stream().filter(img -> !img.variantLevel()).toList();
        List<DownloadedImage> variantImages = images.stream().filter(DownloadedImage::variantLevel).toList();

        return new PreparedRow(row, rowIssues, productImages, variantImages,
            groupKey, sameProduct, allowPrimary, strictPrimary, images.size(), null);
    }

    /**
     * 行持久化（事务内）：纯数据库写入，RSPU/工厂关联/变体/RSKU/图片元数据/异步任务/
     * 字段级血缘（P0-E，同事务追加）。
     */
    private RowResult persistRow(PreparedRow prep, List<StoredImage> storedProductImages,
                                 List<StoredImage> storedVariantImages,
                                 Map<String, String> dataRow, List<PriceColumnInfo> priceColumns,
                                 ExcelAiMappingRequest request, Map<String, List<CategoryDict>> dictCache,
                                 int rowIndex, Long importRowId, ProductGroup currentGroup,
                                 BatchImportCache importCache, String originalFilename, String batchId,
                                 int sheetIndex, Integer physicalRowIndex, String mappingVersion,
                                 Map<String, String> mapping, AttemptRowContext attemptRow) {
        ProductImportRow row = prep.row();
        List<String> rowIssues = prep.rowIssues();
        String groupKey = prep.groupKey();

        // 3.4：原 "create_rspu" stage 中间态落库已移除（processing_stage 无读取方，见 prepareRow 注释）
        // 请求级默认产品等级（对齐 defaultFactoryCode/defaultMoq 模式）：行值缺失时兜底，
        // 统一解析一次避免 createRspu 与变体/RSKU 组装重复记录行级问题
        String defaultProductLevel = resolveDefaultProductLevel(request, dictCache, rowIssues);
        // 请求级默认材质码（同模式）：价格列材质与行级材质均无法归一时兜底
        String defaultMaterialCode = resolveDefaultMaterialCode(request, dictCache, rowIssues);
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
            RspuMaster existing = findRspuByIdentity(trim(row.getExternalCode()), request, importCache);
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
                    updateExistingRspu(existing, row, dictCache, rowIssues, freshOverrideFields);
                    saveStylesAndScenes(rspuId, row, dictCache, rowIssues, importCache);
                } else if (dataScopeHelper.canAccessRspu(rspuId)) {
                    fillExistingRspuGaps(existing, row, dictCache);
                    // 风格/场景关联表是"先删后插"的覆盖语义，非平台身份下不做，
                    // 避免清空平台/他厂维护的共享标签
                } else {
                    rowIssues.add("该产品非本厂已报价产品，跳过更新共享信息，仅登记本厂报价");
                }
                createdNewRspu = false;
                log.debug("第 {} 行外部编码 {} 已存在，复用并更新已有 RSPU {}", rowIndex, groupKey, rspuId);
            } else {
                rspuId = createRspu(row, dictCache, rowIssues, defaultProductLevel, importCache,
                    expectAiTask && !factoryEntry, request.getDefaultFactoryCode(), sourceBatch);
                saveStylesAndScenes(rspuId, row, dictCache, rowIssues, importCache);
                createdNewRspu = true;
            }
        }
        // §9 Phase 4（Stop New Identity Write）：供应商源编码身份写入 supplier_product_ref
        // （新建/复用/同组行统一登记；provenance 记录 source_system 与 import batch）。
        // 同键已绑其他 RSPU 时 resolveOrCreate 抛 SourceCodeReusedException（§6.2），
        // 沿现有行级失败语义整行回滚并落失败明细，绝不自动改绑
        Long supplierRefId = registerSupplierProductRef(rspuId, row, request, batchId);
        // 创建 RSPU-工厂关联与变体（先建变体，模块行的规格示例图要挂到本行变体上）；
        // createdNewRspu 行（本次事务刚 insert 的 RSPU）走录入旁路入口，跳过对
        // "刚创建、尚无本厂 RSKU"的新 RSPU 必然误伤的 assertCanAccessRspu 校验
        VariantRskuOutcome variantRskuOutcome = createRspuFactoryMappingAndVariants(rspuId, dataRow, row,
            priceColumns, request, dictCache, importRowId, rowIssues, defaultProductLevel, defaultMaterialCode,
            importCache, createdNewRspu,
            attemptRow != null ? attemptRow.policy() : null);
        String variantId = variantRskuOutcome.firstVariantId();

        // 登记图片元数据（文件已在事务外写入对象存储）
        ImageRegistration productImageReg = registerImages(rspuId, null, storedProductImages,
            prep.allowPrimary(), prep.strictPrimary(), importCache);
        registerImages(rspuId, variantId, storedVariantImages, false, false, importCache);
        String primaryObjectKey = productImageReg != null ? productImageReg.primaryObjectKey() : null;
        boolean newPrimaryRegistered = productImageReg != null && productImageReg.newPrimaryRegistered();

        String taskId = null;
        // 仅当本行有新的主图入库时才允许创建 AI 识别任务：重导入（updateIfExists）行
        // 图片被 content_hash 查重跳过、主图复用库中值时不再重复烧识别调用（0.2 修复）；
        // 同组行仅在组内尚无 AI 任务时补建（主图后至的场景），避免重复识别
        if (!unified && newPrimaryRegistered) {
            boolean needTask = !prep.sameProduct() || !currentGroup.hasAiTask;
            if (needTask) {
                taskId = createAsyncTask(rspuId, primaryObjectKey, originalFilename, rowIndex);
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
        String sourceCode = trim(row.getExternalCode());
        String factoryCode = request != null && StringUtils.hasText(request.getDefaultFactoryCode())
            ? request.getDefaultFactoryCode().trim() : null;
        if (!StringUtils.hasText(sourceCode) || factoryCode == null) {
            log.debug("本行不建立 Supplier Ref（源编码或工厂上下文缺失），rspuId={}", rspuId);
            return null;
        }
        var ref = supplierProductRefService.resolveOrCreate(new SupplierProductRefService.ResolveCommand(
            rspuId, factoryCode, null, SOURCE_SYSTEM_EXCEL_AI_IMPORT, sourceCode,
            trim(row.getProductName()), batchId));
        return ref != null ? ref.getRefId() : null;
    }

    static void validateSizePricing(String source, boolean hasPrice) {
        if (SizeSpecParser.hasAmbiguousHeight(source)) {
            throw new BusinessException("复合尺寸含义不明确，请区分成品宽深高与座高后再导入");
        }
        if (hasPrice && SizeSpecParser.hasSharedWidths(source)) {
            throw new BusinessException("多宽度共用深高，请拆行确认各规格的价格后再导入");
        }
    }

    private ProductImportRow buildProductImportRow(Map<String, String> dataRow, Map<String, String> mapping,
                                                   String categoryHint, String categoryGuess, String sheetName,
                                                   Map<String, List<CategoryDict>> dictCache,
                                                   BatchImportCache importCache) {
        ProductImportRow row = new ProductImportRow();
        Map<String, String> standardValues = new LinkedHashMap<>();
        String sizeFallback = null;
        for (Map.Entry<String, String> entry : dataRow.entrySet()) {
            String header = entry.getKey();
            String standardField = filterDimensionMapping(header, mapping.get(header));
            if (!StringUtils.hasText(standardField)) {
                continue;
            }
            // 原说明照常保存。仅允许非包装、非图纸列参与成品尺寸兜底。
            if (mapsField(standardField, "description") && !nonProductDimensionHeader(header)
                    && StringUtils.hasText(entry.getValue())) {
                sizeFallback = entry.getValue();
            }
            // 支持复合映射：一个原始列映射到多个标准字段
            if (standardField.contains(",")) {
                for (String field : standardField.split(",")) {
                    putMappedValue(standardValues, field.trim(), entry.getValue());
                }
            } else {
                putMappedValue(standardValues, standardField, entry.getValue());
            }
        }

        row.setExternalCode(getValue(standardValues, "externalCode"));
        // 「规格/模块」列由 prompt 引导映射为标准字段 variantDisplayName，优先读取；
        // 缺失时回退 productName（复合「型号品名」列场景）
        String productName = getValue(standardValues, "productName");
        String variantDisplayName = getValue(standardValues, "variantDisplayName");
        row.setProductName(productName);
        row.setVariantDisplayName(StringUtils.hasText(variantDisplayName) ? variantDisplayName : productName);

        // 复合表头"型号品名"的值同时包含型号和品名时，尝试拆分
        splitExternalCodeAndProductName(row, productName);
        if (importCache!=null && importCache.specification!=null) {
            var choice=importCache.specification;
            String suggested=EntryAttributes.name(dataRow,row.getProductName(),importCache.sourceBatch.getFileName());
            if (StringUtils.hasText(choice.name())) row.setProductName(choice.name().strip());
            else if (StringUtils.hasText(suggested)) row.setProductName(suggested);
            if (choice.pendingModel()) row.setExternalCode(null);
        }
        row.setPositioningLabel(getValue(standardValues, "positioningLabel"));
        row.setColorPrimaryName(getValue(standardValues, "colorPrimaryName"));
        row.setMaterialTags(getValue(standardValues, "materialTags"));
        row.setSceneTags(getValue(standardValues, "sceneTags"));
        row.setProductLevel(getValue(standardValues, "productLevel"));
        row.setWarrantyYears(parseInt(getValue(standardValues, "warrantyYears")));
        row.setReferencePriceBand(getValue(standardValues, "referencePriceBand"));
        row.setProductTypeCode(getValue(standardValues, "productTypeCode"));
        row.setSixDimTags(getValue(standardValues, "sixDimTags"));
        row.setKeySpecs(getValue(standardValues, "keySpecs"));
        row.setPrimaryImageUrl(getValue(standardValues, "primaryImageUrl"));
        row.setDetailImageUrls(getValue(standardValues, "detailImageUrls"));
        row.setSizeCode(getValue(standardValues, "sizeCode"));
        row.setColorCode(getValue(standardValues, "colorCode"));
        row.setMaterialCode(getValue(standardValues, "materialCode"));
        row.setLeadTimeDays(parseDaysValue(getValue(standardValues, "leadTimeDays")));
        // 保留材质解析、功能配置和配置说明等长文本描述原文
        row.setDescription(getValue(standardValues, "description"));
        row.setQuantity(parseInt(getValue(standardValues, "quantity")));

        // 品类兜底链：行类别列 > sheet 名归一 > 用户品类提示 > AI 品类猜测
        String categoryCode = getValue(standardValues, "categoryCode");
        if (!StringUtils.hasText(categoryCode)) {
            categoryCode = resolveCategoryBySheetName(sheetName, dictCache, importCache);
        }
        if (!StringUtils.hasText(categoryCode)) {
            categoryCode = categoryHint;
        }
        if (!StringUtils.hasText(categoryCode)) {
            categoryCode = categoryGuess;
        }
        row.setCategoryCode(categoryCode);

        String dimensions = getValue(standardValues, "dimensions");
        if (dimensions != null && dimensions.toUpperCase(java.util.Locale.ROOT).contains("DISPIMG(")) {
            dimensions = null;
        }
        row.setDimensionsText(StringUtils.hasText(dimensions) ? dimensions : sizeFallback);
        if (StringUtils.hasText(dimensions) && !StringUtils.hasText(row.getKeySpecs())) {
            try {
                row.setKeySpecs(objectMapper.writeValueAsString(Map.of("dimensions", dimensions)));
            } catch (Exception e) {
                log.warn("序列化 dimensions 失败", e);
            }
        }

        return row;
    }

    private void splitExternalCodeAndProductName(ProductImportRow row, String productName) {
        String externalCode = row.getExternalCode();
        if (!StringUtils.hasText(externalCode) || !externalCode.equals(productName)) {
            return;
        }
        // 常见分隔：空格、斜杠、竖线、中文斜杠
        String combined = externalCode;
        int idx = findSplitIndex(combined);
        if (idx > 0) {
            row.setExternalCode(combined.substring(0, idx).trim());
            String namePart = combined.substring(nameStartIndex(combined, idx)).trim();
            row.setProductName(namePart);
            // 仅当变体名同样来自该复合值（无独立「规格/模块」列）时才回填变体名，
            // 避免覆盖 variantDisplayName 标准字段读到的模块名
            if (combined.equals(row.getVariantDisplayName())) {
                row.setVariantDisplayName(namePart);
            }
        }
    }

    private int findSplitIndex(String text) {
        // 厂家型号与中文品名直接相连（如 MJ-S96欧拉沙发）时，型号尾部数字后即为边界。
        java.util.regex.Matcher modelAndName = java.util.regex.Pattern
            .compile("^[A-Za-z]{1,5}-[A-Za-z]{1,5}\\d{1,5}(?=\\p{IsHan})")
            .matcher(text);
        if (modelAndName.find()) {
            return modelAndName.end();
        }
        for (char sep : new char[]{' ', '/', '\\', '|', '／', '、'}) {
            int idx = text.indexOf(sep);
            if (idx > 0 && idx < text.length() - 1) {
                return idx;
            }
        }
        return -1;
    }

    private int nameStartIndex(String combined, int splitIndex) {
        return splitIndex < combined.length()
            && Character.UnicodeScript.of(combined.charAt(splitIndex)) == Character.UnicodeScript.HAN
            ? splitIndex : splitIndex + 1;
    }

    private String getValue(Map<String, String> map, String key) {
        String value = map.get(key);
        return StringUtils.hasText(value) ? value.trim() : null;
    }

    private Integer parseInt(String value) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * 解析天数类数值，容忍「30天」「约30天」「25-30天」等写法（取首个数字串）。
     *
     * @param value 原始文本
     * @return 天数，无法解析时为 null
     */
    private Integer parseDaysValue(String value) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        java.util.regex.Matcher matcher = java.util.regex.Pattern.compile("\\d+").matcher(value);
        if (!matcher.find()) {
            return null;
        }
        try {
            return Integer.parseInt(matcher.group());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * 品类值分层解析：①用户确认映射（最高优先）②字典码 ③字典中文名精确匹配 ④别名库。
     *
     * <p>工厂 Excel 品类列常是中文品名（茶桌/主椅/方凳），逐层归一为字典码；
     * 都无法解析时返回原值（{@code validateRow} 仍会报「品类码不存在」，行为兼容）。</p>
     *
     * @param value       Excel 原始品类值（或 categoryHint 兜底值）
     * @param userMapping 用户在确认页编辑的品类映射（rawValue → dictCode），可为 null
     * @param dictCache   字典缓存
     * @return 归一后的字典码；输入为空返回 null；无法解析返回原值
     */
    private String normalizeCategoryCode(String value, Map<String, String> userMapping,
                                         Map<String, List<CategoryDict>> dictCache,
                                         BatchImportCache importCache) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        String trimmed = value.trim();
        List<CategoryDict> categories = dictCache.get("category");
        // ① 用户确认映射（最高优先）
        if (userMapping != null) {
            String mapped = userMapping.get(trimmed);
            if (StringUtils.hasText(mapped) && isValidDictCode(mapped.trim().toUpperCase(), categories)) {
                return mapped.trim().toUpperCase();
            }
        }
        // ② 本身就是字典码
        if (isValidDictCode(trimmed.toUpperCase(), categories)) {
            return trimmed.toUpperCase();
        }
        // ③ 字典中文名精确匹配
        String byName = dictResolverService.resolveCodeByName("category", trimmed);
        if (StringUtils.hasText(byName)) {
            return byName.trim().toUpperCase();
        }
        // ④ 别名库（3.4：批次内走预载内存快照；批次外的预览/校验路径 importCache 为 null，回退逐值单查）
        String byAlias = importCache != null
            ? importCache.resolveAlias("category", trimmed)
            : dictAliasService.resolveAlias("category", trimmed);
        if (StringUtils.hasText(byAlias) && isValidDictCode(byAlias.trim().toUpperCase(), categories)) {
            return byAlias.trim().toUpperCase();
        }
        // ⑤ 无法解析：返回原值，由 validateRow 报错（行为兼容）
        return trimmed;
    }

    /**
     * 工作表名 → 品类字典码归一（无品类列的多 Sheet 文件常按品类分 sheet，如「茶几」「沙发」）。
     *
     * <p>归一顺序与行级品类一致：①字典码 ②字典中文名 ③别名库；都不命中返回 null，
     * 由调用方继续走用户品类提示/AI 猜测兜底，不报错。</p>
     *
     * @param sheetName 工作表名
     * @param dictCache 字典缓存
     * @return 归一后的品类字典码；无法归一为 null
     */
    private String resolveCategoryBySheetName(String sheetName, Map<String, List<CategoryDict>> dictCache,
                                              BatchImportCache importCache) {
        if (!StringUtils.hasText(sheetName)) {
            return null;
        }
        String name = sheetName.trim();
        List<CategoryDict> categories = dictCache.get("category");
        // ① 本身就是字典码
        if (isValidDictCode(name.toUpperCase(), categories)) {
            return name.toUpperCase();
        }
        // ② 字典中文名精确匹配
        String byName = dictResolverService.resolveCodeByName("category", name);
        if (StringUtils.hasText(byName)) {
            return byName.trim().toUpperCase();
        }
        // ③ 别名库（3.4：走批次预载内存快照）
        String byAlias = importCache.resolveAlias("category", name);
        if (StringUtils.hasText(byAlias) && isValidDictCode(byAlias.trim().toUpperCase(), categories)) {
            return byAlias.trim().toUpperCase();
        }
        return null;
    }

    /**
     * 生成品类映射建议（预览用）：收集映射到 categoryCode 的列的 distinct 非空值（截断 50 个），
     * 字典码/字典名/别名库可直接解析的标记 dict/alias；其余批量一次 AI 归一标记 ai，
     * AI 失败降级为 none，不阻断预览。
     *
     * @param mapping       AI 后处理的字段映射（表头 → 标准字段）
     * @param mergedHeaders 合并表头（列索引 → 表头）
     * @param dataRows      数据行（列索引 → 值）
     * @param sheetName     当前工作表名（品类线索，注入 AI 归一上下文）
     * @return 品类映射建议列表
     */
    private List<CategoryMappingItem> suggestCategoryMappings(Map<String, String> mapping,
                                                              Map<Integer, String> mergedHeaders,
                                                              List<Map<Integer, String>> dataRows,
                                                              String sheetName) {
        try {
            // 找到映射到 categoryCode 的列（兼容复合映射）
            Set<Integer> categoryColumns = new HashSet<>();
            for (Map.Entry<Integer, String> entry : mergedHeaders.entrySet()) {
                String field = mapping.get(entry.getValue());
                if (field == null) {
                    continue;
                }
                for (String f : field.split(",")) {
                    if ("categoryCode".equals(f.trim())) {
                        categoryColumns.add(entry.getKey());
                    }
                }
            }
            if (categoryColumns.isEmpty()) {
                return List.of();
            }

            // distinct 非空值（保持出现顺序），截断到 50 个
            Set<String> seen = new LinkedHashSet<>();
            for (Map<Integer, String> row : dataRows) {
                for (Integer col : categoryColumns) {
                    String value = row.get(col);
                    if (StringUtils.hasText(value)) {
                        seen.add(value.trim());
                    }
                }
            }
            List<String> rawValues = new ArrayList<>(seen);
            if (rawValues.size() > MAX_CATEGORY_SUGGESTIONS) {
                rawValues = rawValues.subList(0, MAX_CATEGORY_SUGGESTIONS);
            }
            if (rawValues.isEmpty()) {
                return List.of();
            }

            List<CategoryDict> categories = safeList(dictService.listByType("category"));
            Map<String, String> aliasMap = dictAliasService.resolveAliases("category", rawValues);

            List<CategoryMappingItem> items = new ArrayList<>();
            List<String> unresolved = new ArrayList<>();
            for (String raw : rawValues) {
                if (isValidDictCode(raw.toUpperCase(), categories)) {
                    items.add(new CategoryMappingItem(raw, raw.toUpperCase(), "dict"));
                    continue;
                }
                String byName = matchDictName(raw, categories);
                if (byName != null) {
                    items.add(new CategoryMappingItem(raw, byName, "dict"));
                    continue;
                }
                String byAlias = aliasMap.get(raw);
                if (StringUtils.hasText(byAlias) && isValidDictCode(byAlias.trim().toUpperCase(), categories)) {
                    items.add(new CategoryMappingItem(raw, byAlias.trim().toUpperCase(), "alias"));
                    continue;
                }
                unresolved.add(raw);
            }

            // 未解析词批量一次 AI 归一；AI 失败降级为 none，不阻断预览
            if (!unresolved.isEmpty()) {
                Map<String, String> aiResolved = tryResolveCategoriesByAi(unresolved, categories, sheetName);
                for (String raw : unresolved) {
                    String code = aiResolved.get(raw);
                    items.add(code != null
                        ? new CategoryMappingItem(raw, code, "ai")
                        : new CategoryMappingItem(raw, null, "none"));
                }
            }
            return items;
        } catch (Exception e) {
            log.warn("生成品类映射建议失败，降级为无建议", e);
            return List.of();
        }
    }

    /**
     * 字典中文名/英文名精确匹配（与 DictResolverService.resolveCodeByName 同语义，基于给定列表本地匹配）。
     */
    private String matchDictName(String name, List<CategoryDict> categories) {
        for (CategoryDict d : categories) {
            if (name.equals(d.getDictName()) || (d.getDictNameEn() != null && name.equalsIgnoreCase(d.getDictNameEn()))) {
                return d.getDictCode();
            }
        }
        return null;
    }

    /**
     * 批量调用 AI 把无法解析的品类词归一到字典码；任何失败都降级为空结果。
     *
     * @param unknownValues 待归一的品类词
     * @param categories    品类字典
     * @param sheetName     当前工作表名（品类线索，注入 AI 上下文）
     * @return rawValue → dictCode（仅含成功归一的词条）
     */
    private Map<String, String> tryResolveCategoriesByAi(List<String> unknownValues,
                                                         List<CategoryDict> categories, String sheetName) {
        try {
            String systemPrompt = """
                你是家具品类归一专家。给定家具产品的中文品类叫法（可能是工厂方言/俗称），把它归一到给定的品类枚举字典码。
                输出 JSON 数组：[{"rawValue":"原始词","dictCode":"字典码"}]，每个输入词恰好一条；
                无法可靠判断时 dictCode 填 null。只输出 JSON，不要输出任何其他文字。
                """;
            String sheetHint = StringUtils.hasText(sheetName)
                ? "\n\n这批数据来自 Excel 工作表「" + sheetName + "」，工作表名可能暗示了品类。"
                : "";
            String userPrompt = "可选品类枚举：" + buildCategoryEnumText(categories)
                + "\n\n待归一品类词：\n"
                + unknownValues.stream().map(v -> "- " + v).collect(Collectors.joining("\n"))
                + sheetHint;
            String aiResponse = visionService.chatText(systemPrompt, userPrompt);
            return parseCategoryAiResponse(aiResponse, categories);
        } catch (Exception e) {
            log.warn("AI 品类归一失败，未解析词降级为 none", e);
            return Map.of();
        }
    }

    /**
     * 解析 AI 品类归一响应（JSON 数组 [{rawValue, dictCode}]），容错截取首个 '['；
     * 只接受合法字典码，非法/空码忽略。
     */
    private Map<String, String> parseCategoryAiResponse(String aiResponse, List<CategoryDict> categories) {
        if (!StringUtils.hasText(aiResponse)) {
            return Map.of();
        }
        String json = aiResponse.trim();
        int start = json.indexOf('[');
        if (start < 0) {
            return Map.of();
        }
        json = json.substring(start);
        try {
            List<Map<String, Object>> list = objectMapper.readValue(json, new TypeReference<>() {
            });
            Map<String, String> result = new HashMap<>();
            for (Map<String, Object> item : list) {
                Object raw = item.get("rawValue");
                Object code = item.get("dictCode");
                if (raw == null || code == null) {
                    continue;
                }
                String codeText = code.toString().trim().toUpperCase();
                if (StringUtils.hasText(raw.toString()) && isValidDictCode(codeText, categories)) {
                    result.put(raw.toString().trim(), codeText);
                }
            }
            return result;
        } catch (Exception e) {
            log.warn("解析 AI 品类归一响应失败，response={}", aiResponse, e);
            return Map.of();
        }
    }

    /**
     * 品类枚举文本（与 VisionService.buildCategoryEnumText 同格式）：FS(沙发)、TB(茶桌)。
     */
    private String buildCategoryEnumText(List<CategoryDict> categories) {
        return categories.stream()
            .filter(d -> d.getDictCode() != null && !d.getDictCode().isBlank())
            .map(d -> d.getDictCode() + "(" + (d.getDictName() != null ? d.getDictName() : "") + ")")
            .sorted()
            .collect(Collectors.joining("、"));
    }

    /**
     * 别名自学习：把用户在确认页提交/确认过的品类映射写回别名库。
     * 单个词条失败不影响其他词条与导入结果。
     *
     * @param request     确认导入请求（含 categoryMapping）
     * @param importCache 批次导入缓存（学到的新别名同步进内存 Map，与库保持一致）
     */
    private void learnCategoryAliases(ExcelAiMappingRequest request, BatchImportCache importCache) {
        Map<String, String> categoryMapping = request.getCategoryMapping();
        if (categoryMapping == null || categoryMapping.isEmpty()) {
            return;
        }
        // 写回前校验目标码是合法 category 字典码，非法值跳过不写，避免污染别名库（P2-6）
        List<CategoryDict> categories = safeList(dictService.listByType("category"));
        String operator = SecurityOperatorContext.currentUsername();
        Map<String, String> learned = new java.util.LinkedHashMap<>();
        for (Map.Entry<String, String> entry : categoryMapping.entrySet()) {
            if (!StringUtils.hasText(entry.getKey()) || !StringUtils.hasText(entry.getValue())) {
                continue;
            }
            String code = entry.getValue().trim().toUpperCase();
            if (!isValidDictCode(code, categories)) {
                log.warn("品类映射目标码不是合法字典码，跳过写回别名库: {} -> {}", entry.getKey(), code);
                continue;
            }
            try {
                dictAliasService.saveAlias("category", entry.getKey().trim(), code, operator);
                learned.put(entry.getKey().trim(), code);
                // 学习成功同步进批次内存别名 Map（当前学习发生在行循环之后，同步主要为
                // 保证缓存与库的最终一致性，便于后续流程内复用）
                importCache.learnAlias("category", entry.getKey().trim(), code);
            } catch (Exception e) {
                log.warn("写回品类别名失败: {} -> {}", entry.getKey(), entry.getValue(), e);
            }
        }
        // 批次级汇总审计（P3-7）：一次确认导入学习的品类别名记一条，不逐条刷量
        if (!learned.isEmpty()) {
            auditLogService.logCreate("dict_alias", "category",
                Map.of("learnedCount", learned.size(), "mappings", learned), operator);
        }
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
     *   <li>MIXED：行内类别列确定性归一命中（可超候选集，Excel 自有数据可信） →
     *       候选集约束的 AI 逐行分类；AI 输出必须 ∈ candidateCategoryCodes，
     *       超出或无法判断时按未识别（null）处理，禁止强制猜测（§7/§15）。</li>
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
        ExcelImportBatch batch = batchMapper.selectById(batchId);
        if (batch == null) {
            throw new BusinessException("导入批次不存在: " + batchId);
        }
        CategoryMode mode = request.getMode();
        if (mode == null) {
            throw new BusinessException("导入方式不能为空");
        }
        List<CategoryDict> categories = safeList(dictService.listByType("category"));
        String singleDefaultCategory = null;
        Set<String> candidateSet = new LinkedHashSet<>();
        if (mode == CategoryMode.SINGLE) {
            if (!StringUtils.hasText(request.getCategoryHint())
                || !isValidDictCode(request.getCategoryHint().trim().toUpperCase(), categories)) {
                throw new BusinessException("请选择默认商品品类");
            }
            singleDefaultCategory = request.getCategoryHint().trim().toUpperCase();
        } else {
            if (request.getCandidateCategoryCodes() == null || request.getCandidateCategoryCodes().size() < 2) {
                throw new BusinessException("混合品类导入请至少选择两个商品品类");
            }
            for (String code : request.getCandidateCategoryCodes()) {
                if (!StringUtils.hasText(code) || !isValidDictCode(code.trim().toUpperCase(), categories)) {
                    throw new BusinessException("候选品类包含非法品类码: " + code);
                }
                candidateSet.add(code.trim().toUpperCase());
            }
        }

        // 映射优先取请求中用户确认的字段映射，缺省回退批次预览时保存的映射
        Map<String, String> mapping = request.getMapping() != null && !request.getMapping().isEmpty()
            ? sanitizeMapping(request.getMapping())
            : loadColumnMapping(batch);
        List<Map<String, String>> rows = loadRawDataRows(batch);
        ExcelAiClassifyCategoriesResponse response = new ExcelAiClassifyCategoriesResponse();
        if (rows.isEmpty()) {
            return response;
        }
        // 复用正式导入的纵向合并分组规则，保证人工选定品类能应用到同组变体。
        forwardFillKeyColumns(rows, mapping, loadPhysicalLayout(batch));
        Map<String, List<CategoryDict>> dictCache = Map.of("category", categories);
        List<String> groupKeys = computeLogicalGroupKeys(rows, mapping);

        // 逻辑产品组 → 成员行下标（保持行顺序）；系统过滤行不归组
        Map<String, List<Integer>> groupMembers = new LinkedHashMap<>();
        for (int i = 0; i < rows.size(); i++) {
            String groupKey = groupKeys.get(i);
            if (groupKey != null) {
                groupMembers.computeIfAbsent(groupKey, k -> new ArrayList<>()).add(i);
            }
        }

        Map<String, String> groupCategory = new HashMap<>();
        Map<String, String> groupSource = new HashMap<>();
        List<String> aiGroupKeys = new ArrayList<>();
        for (Map.Entry<String, List<Integer>> entry : groupMembers.entrySet()) {
            // 行内类别列确定性归一（用户确认映射 > 字典码 > 字典名 > 别名库），
            // 命中不受候选集限制直接采用（§9）；组内取首个可归一的非空类别值
            String hit = null;
            for (Integer rowIdx : entry.getValue()) {
                String rawValue = getMappedCellValue(rows.get(rowIdx), mapping, "categoryCode");
                if (!StringUtils.hasText(rawValue)) {
                    continue;
                }
                String normalized = normalizeCategoryCode(rawValue, request.getCategoryMapping(), dictCache, null);
                if (isValidDictCode(normalized, categories)) {
                    hit = normalized;
                    break;
                }
            }
            if (hit != null) {
                groupCategory.put(entry.getKey(), hit);
                groupSource.put(entry.getKey(), "dict");
            } else if (mode == CategoryMode.SINGLE) {
                // SINGLE 不调 AI：默认品类只补无行内命中的组（§18 默认品类语义）
                groupCategory.put(entry.getKey(), singleDefaultCategory);
                groupSource.put(entry.getKey(), "default");
            } else {
                aiGroupKeys.add(entry.getKey());
            }
        }
        if (!aiGroupKeys.isEmpty() && !"entry_draft".equals(batch.getStatus())) {
            classifyGroupsByAi(aiGroupKeys, groupMembers, rows, mapping, candidateSet, categories,
                request.getSheetName(), groupCategory, groupSource);
        }

        for (int i = 0; i < rows.size(); i++) {
            int displayRowIndex = resolveDisplayRowIndex(rows.get(i), i + 2);
            String groupKey = groupKeys.get(i);
            if (groupKey == null) {
                response.getSuggestions().add(new ExcelAiClassifyCategoriesResponse.RowCategorySuggestion(
                    displayRowIndex, true, null, "none"));
                continue;
            }
            response.getSuggestions().add(new ExcelAiClassifyCategoriesResponse.RowCategorySuggestion(
                displayRowIndex, false, groupCategory.get(groupKey),
                groupSource.getOrDefault(groupKey, "none")));
        }
        return response;
    }

    // ------------------------------------------------------------------
    // P0-B2：品类策略 / 行级最终品类经 Immutable Snapshot 固化
    // （09 方案 v2.3 §16/§17 + 设计文档 v3.3 §4.1/§46/§47）
    // ------------------------------------------------------------------

    /**
     * 预览首版 Snapshot（revision=1，v3.3 §46）：尚无品类策略（categoryMode=null），
     * 行级 finalCategoryCode 均未确定；分组复用 RSPU 归组规则（§14/结论 14）。
     *
     * @param batch     刚保存的预览批次
     * @param mapping   AI 建议并经后处理的字段映射
     * @param sheetName 当前工作表名（Snapshot 元数据）
     * @return 创建的 Revision Header
     */
    private ExcelImportPreviewRevision createInitialPreviewRevision(ExcelImportBatch batch,
                                                                    Map<String, String> mapping,
                                                                    String sheetName) {
        List<Map<String, String>> rows = loadRawDataRows(batch);
        forwardFillKeyColumns(rows, mapping, loadPhysicalLayout(batch));
        SnapshotGroupsBuild build = buildSnapshotGroups(rows, mapping, null, null, null);
        return previewSnapshotService.createNextRevision(
            new ExcelImportPreviewSnapshotService.CreateRevisionCommand(
                batch.getBatchId(), null,
                batch.getSheetIndex() != null ? batch.getSheetIndex() : 0, sheetName,
                null, null, null,
                computeMappingHash(mapping, null), EXCEL_NORMALIZER_VERSION,
                build.groups(), SecurityOperatorContext.currentUserId()));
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
        ExcelImportBatch batch = batchMapper.selectById(batchId);
        if (batch == null) {
            throw new BusinessException("导入批次不存在: " + batchId);
        }
        if ("entry_draft".equals(batch.getStatus())) {
            batch = batchMapper.selectForUpdate(batchId);
            if (batchMapper.isEntryLocked(batchId,-1)) throw new BusinessException("执行中不能修改品类");
        }
        // 仅 pending 批次允许编辑（与清洗页其它写操作同口径，A8）
        assertBatchEditable(batch);
        CategoryMode mode = request.getCategoryMode();
        if (mode == null) {
            throw new BusinessException("导入方式不能为空");
        }

        List<CategoryDict> categories = safeList(dictService.listByType("category"));
        // 策略校验与 confirmAndImport 兜底同口径（§22）：SINGLE 默认品类必填且合法；MIXED 候选集 ≥2 且合法
        String categoryHint = normalizeCategoryPolicy(mode, request.getCategoryHint(),
            request.getCandidateCategoryCodes(), categories);
        List<String> candidates = mode == CategoryMode.MIXED
            ? normalizeCandidates(request.getCandidateCategoryCodes()) : List.of();

        // 行级选择值合法性（防绕过前端提交非法品类码，与 confirm 兜底同口径）
        Map<Integer, String> selections = request.getRowCategorySelections() != null
            ? request.getRowCategorySelections() : Map.of();
        for (Map.Entry<Integer, String> entry : selections.entrySet()) {
            if (!StringUtils.hasText(entry.getValue())
                || !isValidDictCode(entry.getValue().trim().toUpperCase(), categories)) {
                throw new BusinessException("行级品类选择包含非法品类码: " + entry.getValue()
                    + "（行号 " + entry.getKey() + "）");
            }
        }

        // 映射优先取请求中用户确认的字段映射，缺省回退批次预览时保存的映射（与 classify 同口径）
        Map<String, String> mapping = request.getMapping() != null && !request.getMapping().isEmpty()
            ? sanitizeMapping(request.getMapping())
            : loadColumnMapping(batch);
        List<Map<String, String>> rows = loadRawDataRows(batch);
        PhysicalLayout revisionLayout = loadPhysicalLayout(batch);
        forwardFillKeyColumns(rows, mapping, revisionLayout);
        applyPreviewEdits(rows, request.getPreviewEdits());
        propagateGroupFields(rows, mapping, revisionLayout);
        if (request.getSkipRows() != null && !request.getSkipRows().isEmpty()) {
            Set<Integer> skipped = new HashSet<>(request.getSkipRows());
            rows.removeIf(row -> skipped.contains(resolveDisplayRowIndex(row, 0)));
        }

        SnapshotGroupsBuild build = buildSnapshotGroups(rows, mapping, selections,
            request.getCategoryMapping(), mode == CategoryMode.SINGLE ? categoryHint : null);

        var command = new ExcelImportPreviewSnapshotService.CreateRevisionCommand(
            batchId, request.getExpectedRevision(),
            batch.getSheetIndex() != null ? batch.getSheetIndex() : 0, null,
            mode, categoryHint, candidates,
            computeMappingHash(mapping, request.getCategoryMapping()), EXCEL_NORMALIZER_VERSION,
            build.groups(), SecurityOperatorContext.currentUserId());
        ExcelImportPreviewRevision revision = previewSnapshotService.replayCategoryRevision(command, batch.getPreviewRevision())
            .map(replay -> replay.needsReseal()
                ? previewSnapshotService.createNextRevision(command.withExpectedRevision(replay.revision().getPreviewRevision()))
                : replay.revision())
            .orElseGet(() -> previewSnapshotService.createNextRevision(command));

        // 品类门禁（§20）：品类未确定 / 同组多品类不再物化 Issue 表，改为 confirm 时
        // 直接校验 confirmed Snapshot 负载（assertConfirmedSnapshotCategoryGate）
        log.info("品类 Preview Revision 已固化: batchId={}, revision={}, mode={}, rows={}",
            batchId, revision.getPreviewRevision(), mode, build.rows().size());
        ExcelAiCategoryRevisionResponse response = new ExcelAiCategoryRevisionResponse();
        response.setBatchId(batchId);
        response.setPreviewRevision(revision.getPreviewRevision());
        response.setRows(build.rows());
        return response;
    }

    /**
     * 确认导入的 Snapshot 接管（P0-B2）：请求携带 expectedRevision 时，
     * 品类完整性 / 同一逻辑产品品类唯一性校验直接读 Snapshot 固化的 finalCategoryCode
     * （不再从前端内存重算），并用快照值覆盖请求携带的 rowCategorySelections——
     * 导入事实只读 Snapshot（v3.3 §4.1 规则 3/4）。
     *
     * @param batch   导入批次（confirmAndImport 已加载）
     * @param request 确认导入请求（返回时 rowCategorySelections 已被快照值覆盖）
     * @throws PreviewRevisionConflictException expectedRevision 与当前指针不一致（409）
     * @throws BusinessException                Snapshot 缺失 / 哈希失配 / 策略不一致 / 品类校验失败
     */
    private void applyConfirmedCategorySnapshot(ExcelImportBatch batch, ExcelAiMappingRequest request) {
        Long expectedRevision = request.getExpectedRevision();
        // 归档先行判定（§44.2）：受限 GC 已清空指针并留下归档摘要 → 410 snapshot_expired
        if (batch.getPreviewRevision() == null && hasArchiveSummary(batch)) {
            throw new BusinessException(410, "snapshot_expired: Preview Snapshot 已过保留期被归档"
                + "（batchId=" + batch.getBatchId() + "），请重新上传预览");
        }
        if (!Objects.equals(batch.getPreviewRevision(), expectedRevision)) {
            throw new PreviewRevisionConflictException(batch.getBatchId(), expectedRevision,
                batch.getPreviewRevision());
        }
        ExcelImportPreviewSnapshotService.SnapshotView snapshot = previewSnapshotService
            .getSnapshot(batch.getBatchId(), expectedRevision)
            .orElseThrow(() -> new BusinessException(410, "snapshot_expired: Preview Snapshot 不存在或已过期"
                + "（batchId=" + batch.getBatchId() + ", revision=" + expectedRevision + "），请重新预览"));
        // 品类策略一致性：请求携带的策略必须与 Snapshot 固化的策略一致（防旧页面/并发编辑提交）
        ExcelImportPreviewRevision header = snapshot.getRevision();
        if (StringUtils.hasText(header.getNormalizerVersion())
            && !EXCEL_NORMALIZER_VERSION.equals(header.getNormalizerVersion())) {
            throw new BusinessException(409, "该批次使用旧版 Excel 归一规则，请重新上传文件并预览后导入");
        }
        if (StringUtils.hasText(header.getMappingHash())
            && !Objects.equals(header.getMappingHash(), computeMappingHash(
                sanitizeMapping(request.getMapping()), request.getCategoryMapping()))) {
            throw new BusinessException(409, "字段映射与当前 Preview Snapshot 不一致，请重新保存预览后确认导入");
        }
        List<String> snapshotCandidates = parseStringArray(header.getCandidateCategoryCodes());
        boolean policyMatches = Objects.equals(header.getCategoryMode(), request.getCategoryMode().name())
            && Objects.equals(header.getCategoryHint(),
                StringUtils.hasText(request.getCategoryHint()) ? request.getCategoryHint().trim().toUpperCase() : null)
            && (request.getCategoryMode() != CategoryMode.MIXED
                || new HashSet<>(snapshotCandidates).equals(new HashSet<>(
                    normalizeCandidates(request.getCandidateCategoryCodes()))));
        if (!policyMatches) {
            throw new BusinessException(409, "请求的品类策略与当前 Snapshot 不一致，请刷新页面后重试");
        }
        // confirmed snapshot hash 校验（§77.3）：任何字段被篡改都会失配
        if (!previewSnapshotService.verifySnapshotHash(batch.getBatchId(), expectedRevision)) {
            throw new BusinessException("Preview Snapshot 完整性校验失败（snapshot_hash 不匹配），请刷新页面后重试");
        }
        for (ExcelImportProductGroup group : snapshot.getGroups()) {
            try {
                JsonNode payload = objectMapper.readTree(group.getNormalizedPayload());
                if (payload == null || !payload.path("sourceRowsRef").isTextual()) {
                    throw new BusinessException(409, "当前 Preview Revision 未固化源行，请重新保存预览后确认导入");
                }
            } catch (BusinessException e) {
                throw e;
            } catch (Exception e) {
                throw new BusinessException("Preview Snapshot 负载解析失败");
            }
        }

        Map<String, Map<String, List<Integer>>> modelNames = new LinkedHashMap<>();
        for (ExcelImportProductGroup group : snapshot.getGroups()) {
            try {
                JsonNode payload = objectMapper.readTree(group.getNormalizedPayload());
                String code = payload.path("externalCode").asText("").trim();
                String name = payload.path("productName").asText("").trim();
                if (StringUtils.hasText(code) && StringUtils.hasText(name)) {
                    List<Integer> indexes = new ArrayList<>();
                    for (JsonNode rowNode : readSnapshotRows(group)) {
                        indexes.add(rowNode.path("sourceRowIndex").asInt());
                    }
                    modelNames.computeIfAbsent(code, ignored -> new LinkedHashMap<>())
                        .computeIfAbsent(name, ignored -> new ArrayList<>()).addAll(indexes);
                }
            } catch (Exception e) {
                throw new BusinessException("Preview Snapshot 型号校验失败");
            }
        }
        for (Map.Entry<String, Map<String, List<Integer>>> entry : modelNames.entrySet()) {
            if (entry.getValue().size() > 1) {
                List<Integer> indexes = entry.getValue().values().stream().flatMap(List::stream).sorted().toList();
                throw new BusinessException("型号 " + entry.getKey() + " 对应多个商品名称（行号："
                    + joinRowIndexes(indexes) + "），请在数据清洗页修正型号后重新保存预览");
            }
        }

        Map<Integer, String> finalSelections = new LinkedHashMap<>();
        List<Integer> missingRows = new ArrayList<>();
        Map<String, Map<String, List<Integer>>> groupCategoryRows = new LinkedHashMap<>();
        for (ExcelImportProductGroup group : snapshot.getGroups()) {
            for (JsonNode rowNode : readSnapshotRows(group)) {
                int rowIndex = rowNode.get("sourceRowIndex").asInt();
                JsonNode codeNode = rowNode.get("finalCategoryCode");
                String code = codeNode != null && codeNode.isTextual() && StringUtils.hasText(codeNode.asText())
                    ? codeNode.asText().trim().toUpperCase() : null;
                if (code == null) {
                    missingRows.add(rowIndex);
                    continue;
                }
                finalSelections.put(rowIndex, code);
                groupCategoryRows.computeIfAbsent(group.getProductGroupKey(), k -> new LinkedHashMap<>())
                    .computeIfAbsent(code, k -> new ArrayList<>())
                    .add(rowIndex);
            }
        }
        // 品类完整性门禁（§20）：非跳过、非系统过滤行必须有最终品类（与旧校验同一文案）
        if (!missingRows.isEmpty()) {
            throw new BusinessException("仍有 " + missingRows.size() + " 行商品品类未确定（行号："
                + joinRowIndexes(missingRows) + "），请完成数据清洗后再执行导入");
        }
        // 同一逻辑产品只能有一个品类（§20）
        List<Integer> conflictRows = new ArrayList<>();
        for (Map<String, List<Integer>> byCategory : groupCategoryRows.values()) {
            if (byCategory.size() > 1) {
                byCategory.values().forEach(conflictRows::addAll);
            }
        }
        if (!conflictRows.isEmpty()) {
            conflictRows.sort(Integer::compareTo);
            throw new BusinessException("同一逻辑产品存在多个品类（行号：" + joinRowIndexes(conflictRows)
                + "），一个产品只能有一个品类，请在数据清洗页统一后再执行导入");
        }
        // 字典合法性兜底：字典可能在快照固化后被停用/删除
        List<CategoryDict> categories = safeList(dictService.listByType("category"));
        for (Map.Entry<Integer, String> entry : finalSelections.entrySet()) {
            if (!isValidDictCode(entry.getValue(), categories)) {
                throw new BusinessException("行级品类选择包含非法品类码: " + entry.getValue()
                    + "（行号 " + entry.getKey() + "）");
            }
        }
        // 快照值覆盖请求携带的行级选择：导入循环只认 Snapshot 固化的 finalCategoryCode
        request.setRowCategorySelections(finalSelections);
    }

    /**
     * Import 执行的 Revalidate（P0-B3，§22/§23/§72）：Import 只读 confirmed snapshot。
     *
     * <p>语义：批次已处 importing（confirm 时已写 confirmed_revision 指针），执行前复核——</p>
     * <ul>
     *   <li>指针一致性：confirmed_revision 必须等于请求 expectedRevision，否则 409
     *       （confirm 之后 Snapshot 被新编辑取代，confirmed_revision 已被清空/改写）；</li>
     *   <li>快照存在性：指针被受限 GC 归档清空（留有归档摘要）→ 410 snapshot_expired；</li>
     *   <li>哈希 / 策略一致性 / 品类门禁 / 阻断 Issue 复检：复用
     *       {@link #applyConfirmedCategorySnapshot}（LOAD immutable snapshot 只读校验，
     *       不重新解释 Normalize 结果）。</li>
     * </ul>
     *
     * @throws BusinessException 指针失效 / 归档过期 / 校验失败（410 / 409 / 400）
     */
    private void revalidateConfirmedSnapshot(ExcelImportBatch batch, ExcelAiMappingRequest request) {
        Long expected = request.getExpectedRevision();
        Long confirmed = batch.getConfirmedRevision();
        if (confirmed == null) {
            // confirm 后发生任何编辑都会清空 confirmed_revision；若指针整体被归档则 410
            if (batch.getPreviewRevision() == null && hasArchiveSummary(batch)) {
                throw new BusinessException(410, "snapshot_expired: Preview Snapshot 已过保留期被归档"
                    + "（batchId=" + batch.getBatchId() + "），请重新上传预览");
            }
            throw new BusinessException(409, "Preview 确认状态已失效（confirmed_revision 为空，"
                + "confirm 后 Snapshot 可能被修改），请重新确认导入");
        }
        if (!confirmed.equals(expected)) {
            throw new BusinessException(409, "confirmed_revision 与导入请求不一致（confirmed=" + confirmed
                + ", expected=" + expected + "），请重新确认导入");
        }
        // REVALIDATE：LOAD confirmed snapshot + 哈希 / 策略 / 品类门禁 + 阻断 Issue 复检
        applyConfirmedCategorySnapshot(batch, request);
        assertConfirmedSnapshotCategoryGate(batch.getBatchId(), expected);
    }

    /**
     * 已确认快照的品类门禁（§20，替代原 import_data_issue 阻断检查——Issue 表已于
     * 2026-09-24 评审后摘除，改为直接校验快照负载）：带品类策略的 Revision
     * （categoryMode 非空）中，任一行 finalCategoryCode 未确定、或同一逻辑产品组
     * 出现多个品类，拒绝导入；无品类策略的快照维持旧语义不拦截。
     * 快照篡改由 verifySnapshotHash 覆盖，不在本门禁范围。
     *
     * @param batchId  批次 ID
     * @param revision 已确认的 Revision 号
     */
    private void assertConfirmedSnapshotCategoryGate(String batchId, long revision) {
        ExcelImportPreviewSnapshotService.SnapshotView snapshot = previewSnapshotService
            .getSnapshot(batchId, revision)
            .orElseThrow(() -> new BusinessException(410,
                "snapshot_expired: 已确认的 Preview Snapshot 不存在"));
        if (snapshot.getRevision().getCategoryMode() == null) {
            return;
        }
        List<String> problems = new ArrayList<>();
        for (ExcelImportProductGroup group : snapshot.getGroups()) {
            final JsonNode payload;
            try {
                payload = objectMapper.readTree(group.getNormalizedPayload());
            } catch (Exception e) {
                throw new BusinessException("Preview Snapshot 负载解析失败: groupId=" + group.getGroupId());
            }
            Set<String> distinctCodes = new LinkedHashSet<>();
            for (JsonNode rowNode : payload.path("rows")) {
                JsonNode code = rowNode.get("finalCategoryCode");
                if (code == null || !code.isTextual() || !StringUtils.hasText(code.asText())) {
                    problems.add("行 " + rowNode.path("sourceRowIndex").asInt(-1) + " 商品品类未确定");
                } else {
                    distinctCodes.add(code.asText());
                }
            }
            if (distinctCodes.size() > 1) {
                problems.add("同一逻辑产品存在多个品类: " + String.join(" / ", distinctCodes)
                    + "（一个产品只能有一个品类）");
            }
        }
        if (!problems.isEmpty()) {
            throw new BusinessException("已确认快照存在未解决的品类问题，禁止导入："
                + String.join("；", problems));
        }
    }

    /** 批次是否留有受限 GC 的归档摘要（指针已归档的判据，§44.2）。 */
    private boolean hasArchiveSummary(ExcelImportBatch batch) {
        String summary = batch.getSnapshotArchiveSummary();
        return StringUtils.hasText(summary) && !"{}".equals(summary.trim());
    }

    /**
     * 构建 Snapshot 的 Product Group 输入与逐行最终品类清单。
     *
     * <p>分组复用 {@link #computeLogicalGroupKeys}（与正式导入同一 RSPU 归组规则）；
     * 系统过滤行（说明行/重复表头行/组合汇总价行）不进入任何组、不物化进 Snapshot。
     * 行级最终品类按 §26.1 收敛兜底链计算；组内按行号升序。</p>
     *
     * @param rows                  原始数据行（方法内自行 forward-fill，不污染调用方）
     * @param mapping               字段映射
     * @param selections            行级最终品类选择（可为 null）
     * @param categoryMapping       用户确认的品类映射（可为 null）
     * @param singleDefaultCategory SINGLE 默认品类（非 SINGLE 传 null）
     */
    private SnapshotGroupsBuild buildSnapshotGroups(List<Map<String, String>> rows,
                                                    Map<String, String> mapping,
                                                    Map<Integer, String> selections,
                                                    Map<String, String> categoryMapping,
                                                    String singleDefaultCategory) {
        if (rows.isEmpty()) {
            return new SnapshotGroupsBuild(List.of(), List.of());
        }
        List<String> groupKeys = computeLogicalGroupKeys(rows, mapping);
        // 仅在存在品类输入（行级选择或 SINGLE 默认品类）时才做归一解析；
        // 首版 Snapshot（无策略）所有行 finalCategoryCode 均为 null
        boolean resolveCategories = selections != null || singleDefaultCategory != null;
        Map<String, List<CategoryDict>> dictCache = resolveCategories
            ? Map.of("category", safeList(dictService.listByType("category"))) : Map.of();

        // 逻辑产品组 → 成员行（保持行顺序）；系统过滤行不归组、不固化
        Map<String, List<Integer>> groupMembers = new LinkedHashMap<>();
        Map<String, String> groupExternalCode = new HashMap<>();
        List<ExcelAiCategoryRevisionResponse.RowFinalCategory> finalRows = new ArrayList<>();
        // P0-B3（§24.1）：逐行持久化 variantKey（v1 legacy 身份：尺寸/颜色/材质三段 COALESCE，
        // 与变体判重 uk_variant_attrs 同口径），供 Issue Target Protocol 的 VAR: owner 校验
        Map<Integer, RowVariantIdentity> rowVariants = new HashMap<>();
        Map<Integer, Map<String, String>> sourceRowsByIndex = new HashMap<>();
        for (int i = 0; i < rows.size(); i++) {
            String groupKey = groupKeys.get(i);
            if (groupKey == null) {
                continue;
            }
            Map<String, String> row = rows.get(i);
            int displayRowIndex = resolveDisplayRowIndex(row, i + 2);
            sourceRowsByIndex.put(displayRowIndex, row);
            groupMembers.computeIfAbsent(groupKey, k -> new ArrayList<>()).add(displayRowIndex);
            groupExternalCode.putIfAbsent(groupKey, trim(resolveRowExternalCode(row, mapping)));
            String finalCode = resolveCategories
                ? resolveFinalCategoryCode(row, mapping,
                    selections != null ? selections.get(displayRowIndex) : null,
                    categoryMapping, dictCache, singleDefaultCategory, null)
                : null;
            finalRows.add(new ExcelAiCategoryRevisionResponse.RowFinalCategory(displayRowIndex, finalCode));
            RowVariantIdentity identity = resolveRowVariantIdentity(row, mapping);
            if (identity != null) {
                rowVariants.put(displayRowIndex, identity);
            }
        }
        Map<Integer, String> finalCodeByRow = new HashMap<>();
        for (ExcelAiCategoryRevisionResponse.RowFinalCategory r : finalRows) {
            finalCodeByRow.put(r.getRowIndex(), r.getFinalCategoryCode());
        }

        List<ExcelImportPreviewSnapshotService.GroupInput> groups = new ArrayList<>();
        for (Map.Entry<String, List<Integer>> entry : groupMembers.entrySet()) {
            ObjectNode payload = objectMapper.createObjectNode();
            String externalCode = groupExternalCode.get(entry.getKey());
            if (StringUtils.hasText(externalCode)) {
                payload.put("externalCode", externalCode);
            }
            String productName = resolveRowProductName(sourceRowsByIndex.get(entry.getValue().get(0)), mapping);
            if (StringUtils.hasText(productName)) {
                payload.put("productName", productName);
            }
            ArrayNode rowsNode = payload.putArray("rows");
            ArrayNode sourceRowsNode = objectMapper.createArrayNode();
            Map<String, ObjectNode> variantNodes = new LinkedHashMap<>();
            Set<String> distinctFinalCodes = new LinkedHashSet<>();
            int rowArrayIndex = 0;
            for (Integer rowIndex : entry.getValue()) {
                sourceRowsNode.add(objectMapper.valueToTree(sourceRowsByIndex.get(rowIndex)));
                ObjectNode rowNode = rowsNode.addObject();
                rowNode.put("sourceRowIndex", rowIndex);
                String finalCode = finalCodeByRow.get(rowIndex);
                if (StringUtils.hasText(finalCode)) {
                    rowNode.put("finalCategoryCode", finalCode);
                    distinctFinalCodes.add(finalCode);
                } else {
                    rowNode.putNull("finalCategoryCode");
                }
                RowVariantIdentity identity = rowVariants.get(rowIndex);
                if (identity != null) {
                    rowNode.put("variantKey", identity.key());
                    ObjectNode variantNode = variantNodes.computeIfAbsent(identity.key(), key -> {
                        ObjectNode node = objectMapper.createObjectNode();
                        node.put("variantKey", key);
                        ObjectNode identityNode = node.putObject("identity");
                        identityNode.put("size", identity.size());
                        identityNode.put("color", identity.color());
                        identityNode.put("material", identity.material());
                        node.putArray("sourceRowIndexes");
                        return node;
                    });
                    ((ArrayNode) variantNode.get("sourceRowIndexes")).add(rowIndex);
                }
                rowArrayIndex++;
            }
            if (!variantNodes.isEmpty()) {
                ArrayNode variantsArray = payload.putArray("variants");
                variantNodes.values().forEach(variantsArray::add);
            }
            groups.add(new ExcelImportPreviewSnapshotService.GroupInput(entry.getKey(), payload,
                List.of(), sourceRowsNode));
        }
        return new SnapshotGroupsBuild(groups, finalRows);
    }

    /**
     * 解析行级 variantKey（P0-B3，§24.1）：v1 legacy 身份 = 尺寸/颜色/材质三段
     * COALESCE(code, text)（{@link VariantFingerprints#coalesce} 同口径，不 trim/不大写——
     * 单元格原始值先经 trim 去空白再进入身份，与导入行内口径一致）。
     *
     * <p>三段身份全空时不生成 variantKey（身份缺失属「必备 Identity 缺失」问题域，
     * 由后续 Identity 校验链物化 Issue，不在此处凭空造键）。</p>
     *
     * @return 行身份（含稳定 variantKey）；无任何身份字段时返回 null
     */
    private RowVariantIdentity resolveRowVariantIdentity(Map<String, String> row, Map<String, String> mapping) {
        String sizeCode = trimToNull(getMappedCellValue(row, mapping, "sizeCode"));
        String sizeText = trimToNull(getMappedCellValue(row, mapping, "dimensions"));
        String colorCode = trimToNull(getMappedCellValue(row, mapping, "colorCode"));
        String colorText = trimToNull(getMappedCellValue(row, mapping, "colorPrimaryName"));
        String materialCode = trimToNull(getMappedCellValue(row, mapping, "materialCode"));
        String materialText = trimToNull(getMappedCellValue(row, mapping, "materialTags"));
        String size = VariantFingerprints.coalesce(sizeCode, sizeText);
        String color = VariantFingerprints.coalesce(colorCode, colorText);
        String material = VariantFingerprints.coalesce(materialCode, materialText);
        if (size == null && color == null && material == null) {
            return null;
        }
        return new RowVariantIdentity(
            SnapshotTargetKeys.variantKeyV1(sizeCode, sizeText, colorCode, colorText, materialCode, materialText),
            size, color, material);
    }

    private String trimToNull(String value) {
        String trimmed = trim(value);
        return StringUtils.hasText(trimmed) ? trimmed : null;
    }

    /**
     * mapping_hash（§47.1.4）：column mapping + 用户确认品类映射的版本化摘要。
     * 品类策略不参与本哈希（其在 SnapshotHashMaterial 中独立固化）。
     */
    private String computeMappingHash(Map<String, String> mapping, Map<String, String> categoryMapping) {
        ObjectNode material = objectMapper.createObjectNode();
        material.put("mappingHashVersion", MAPPING_HASH_VERSION);
        ObjectNode mappingNode = material.putObject("mapping");
        if (mapping != null) {
            mapping.forEach((k, v) -> mappingNode.put(k, v == null ? "" : v));
        }
        ObjectNode categoryMappingNode = material.putObject("categoryMapping");
        if (categoryMapping != null) {
            categoryMapping.forEach((k, v) -> categoryMappingNode.put(k, v == null ? "" : v));
        }
        return SnapshotHasher.hash(MAPPING_HASH_VERSION, material);
    }

    /**
     * 品类策略配置归一与校验（§22 后端口径，applyCategoryRevision 与 confirm 兜底共用）：
     * SINGLE 默认品类必填且为合法字典码；MIXED 候选集 ≥2 且全部合法。
     *
     * @return SINGLE 归一后的默认品类码（大写）；MIXED 返回 null
     */
    private String normalizeCategoryPolicy(CategoryMode mode, String categoryHint,
                                           List<String> candidateCategoryCodes,
                                           List<CategoryDict> categories) {
        if (mode == CategoryMode.SINGLE) {
            if (!StringUtils.hasText(categoryHint)) {
                throw new BusinessException("请选择默认商品品类");
            }
            String hint = categoryHint.trim().toUpperCase();
            if (!isValidDictCode(hint, categories)) {
                throw new BusinessException("默认商品品类不是合法品类码: " + categoryHint);
            }
            return hint;
        }
        if (candidateCategoryCodes == null || candidateCategoryCodes.size() < 2) {
            throw new BusinessException("混合品类导入请至少选择两个商品品类");
        }
        for (String code : candidateCategoryCodes) {
            if (!StringUtils.hasText(code) || !isValidDictCode(code.trim().toUpperCase(), categories)) {
                throw new BusinessException("候选品类包含非法品类码: " + code);
            }
        }
        return null;
    }

    /** 候选品类码归一（trim + 大写 + 去重，保持顺序）。 */
    private List<String> normalizeCandidates(List<String> candidateCategoryCodes) {
        if (candidateCategoryCodes == null) {
            return List.of();
        }
        Set<String> normalized = new LinkedHashSet<>();
        for (String code : candidateCategoryCodes) {
            if (StringUtils.hasText(code)) {
                normalized.add(code.trim().toUpperCase());
            }
        }
        return List.copyOf(normalized);
    }

    /** 读取 Snapshot 组的 rows 数组；负载缺失/畸形时返回空（hash 校验已先行拦截篡改）。 */
    private List<JsonNode> readSnapshotRows(ExcelImportProductGroup group) {
        try {
            JsonNode payload = objectMapper.readTree(group.getNormalizedPayload());
            JsonNode rowsNode = payload != null ? payload.get("rows") : null;
            if (rowsNode == null || !rowsNode.isArray()) {
                return List.of();
            }
            List<JsonNode> rows = new ArrayList<>();
            rowsNode.forEach(rows::add);
            return rows;
        } catch (Exception e) {
            throw new BusinessException("Preview Snapshot 负载解析失败: groupId=" + group.getGroupId());
        }
    }

    /** candidate_category_codes JSONB 文本 → 字符串列表。 */
    private List<String> parseStringArray(String json) {
        if (!StringUtils.hasText(json)) {
            return List.of();
        }
        try {
            List<String> values = new ArrayList<>();
            for (JsonNode node : objectMapper.readTree(json)) {
                values.add(node.isNull() ? null : node.asText());
            }
            return values;
        } catch (Exception e) {
            return List.of();
        }
    }

    /** Snapshot 分组构建结果：GroupInput 列表 + 逐行最终品类（响应用）。 */
    private record SnapshotGroupsBuild(List<ExcelImportPreviewSnapshotService.GroupInput> groups,
                                       List<ExcelAiCategoryRevisionResponse.RowFinalCategory> rows) {
    }

    /** 行级变体身份（P0-B3 §24.1）：稳定 variantKey + v1 三段 COALESCE 身份。 */
    private record RowVariantIdentity(String key, String size, String color, String material) {
    }

    /**
     * MIXED 候选集约束的 AI 逐行品类分类：按逻辑产品分批调用，
     * 输出必须 ∈ 候选集，超出或解析失败按未识别（null）处理；AI 整体失败不阻断（全部按未识别）。
     */
    private void classifyGroupsByAi(List<String> aiGroupKeys, Map<String, List<Integer>> groupMembers,
                                    List<Map<String, String>> rows, Map<String, String> mapping,
                                    Set<String> candidateSet, List<CategoryDict> categories,
                                    String sheetName,
                                    Map<String, String> groupCategory, Map<String, String> groupSource) {
        List<CategoryDict> candidateDicts = categories.stream()
            .filter(d -> d.getDictCode() != null && candidateSet.contains(d.getDictCode().toUpperCase()))
            .toList();
        for (int from = 0; from < aiGroupKeys.size(); from += CATEGORY_CLASSIFY_CHUNK_SIZE) {
            List<String> chunk = aiGroupKeys.subList(from,
                Math.min(from + CATEGORY_CLASSIFY_CHUNK_SIZE, aiGroupKeys.size()));
            Map<String, String> resolved;
            try {
                String systemPrompt = """
                    你是家具品类分类专家。给定一批家具产品的文本信息和候选品类集合，判断每个产品属于候选集合中的哪个品类。
                    输出 JSON 数组：[{"index":1,"categoryCode":"字典码"}]，每个输入产品恰好一条；
                    categoryCode 只能使用候选品类集合中的字典码；
                    文本信息不足、无法可靠判断时 categoryCode 填 null，禁止强制猜测。
                    只输出 JSON，不要输出任何其他文字。
                    """;
                StringBuilder sb = new StringBuilder();
                sb.append("候选品类集合：").append(buildCategoryEnumText(candidateDicts)).append("\n");
                if (StringUtils.hasText(sheetName)) {
                    // Sheet 名仅作 AI 分类的上下文线索注入，不作每行直接品类来源（§26.8）
                    sb.append("工作表名（仅为上下文线索，不代表每个产品的品类）：「").append(sheetName.trim()).append("」\n");
                }
                sb.append("\n产品列表：\n");
                for (int i = 0; i < chunk.size(); i++) {
                    sb.append(i + 1).append(". ")
                        .append(buildGroupClassifyText(chunk.get(i), groupMembers, rows, mapping))
                        .append("\n");
                }
                resolved = parseCategoryClassifyResponse(
                    visionService.chatText(systemPrompt, sb.toString()), chunk, candidateSet);
            } catch (Exception e) {
                log.warn("AI 逐行品类分类失败，本批 {} 个逻辑产品按未识别处理", chunk.size(), e);
                resolved = Map.of();
            }
            for (String groupKey : chunk) {
                String code = resolved.get(groupKey);
                groupCategory.put(groupKey, code);
                groupSource.put(groupKey, code != null ? "ai" : "none");
            }
        }
    }

    /**
     * 组装逻辑产品的 AI 分类文本（V1 文本 only，§14）：
     * 产品名称 / 型号 / Excel 原始品类 / 规格模块名（组内去重）/ 尺寸 / 材质 / 描述。
     */
    private String buildGroupClassifyText(String groupKey, Map<String, List<Integer>> groupMembers,
                                          List<Map<String, String>> rows, Map<String, String> mapping) {
        List<Integer> memberIndexes = groupMembers.get(groupKey);
        Map<String, String> firstRow = rows.get(memberIndexes.get(0));
        StringBuilder sb = new StringBuilder();
        appendClassifyField(sb, "型号", resolveRowExternalCode(firstRow, mapping));
        appendClassifyField(sb, "品名", getMappedCellValue(firstRow, mapping, "productName"));
        appendClassifyField(sb, "原始品类", getMappedCellValue(firstRow, mapping, "categoryCode"));
        // 模块行（规格/模块列）的名称可能暗示品类（如「方凳」），组内去重拼接
        Set<String> variantNames = new LinkedHashSet<>();
        for (Integer idx : memberIndexes) {
            String name = getMappedCellValue(rows.get(idx), mapping, "variantDisplayName");
            if (StringUtils.hasText(name)) {
                variantNames.add(name.trim());
            }
        }
        appendClassifyField(sb, "规格模块", variantNames.isEmpty() ? null : String.join("/", variantNames));
        appendClassifyField(sb, "尺寸", truncateText(getMappedCellValue(firstRow, mapping, "dimensions"), 80));
        appendClassifyField(sb, "材质", truncateText(getMappedCellValue(firstRow, mapping, "materialTags"), 80));
        appendClassifyField(sb, "描述", truncateText(getMappedCellValue(firstRow, mapping, "description"), 200));
        return sb.toString();
    }

    private void appendClassifyField(StringBuilder sb, String label, String value) {
        if (StringUtils.hasText(value)) {
            if (sb.length() > 0) {
                sb.append("；");
            }
            sb.append(label).append("=").append(value.trim());
        }
    }

    /** 截断长文本，控制 AI prompt 长度。 */
    private String truncateText(String value, int maxLength) {
        if (!StringUtils.hasText(value) || value.length() <= maxLength) {
            return value;
        }
        return value.substring(0, maxLength) + "…";
    }

    /**
     * 解析 AI 逐行分类响应（JSON 数组 [{index, categoryCode}]），容错截取首个 '['；
     * 只接受候选集内的字典码（§15：AI 不能创造候选集外的品类），越界/非法项忽略。
     *
     * @param aiResponse     AI 原始响应
     * @param chunkGroupKeys 本批逻辑产品 key（与 prompt 中的 index 一一对应）
     * @param candidateSet   候选品类码集合（大写）
     * @return groupKey → 品类码（仅含候选集内命中的组）
     */
    private Map<String, String> parseCategoryClassifyResponse(String aiResponse, List<String> chunkGroupKeys,
                                                              Set<String> candidateSet) {
        if (!StringUtils.hasText(aiResponse)) {
            return Map.of();
        }
        String json = aiResponse.trim();
        int start = json.indexOf('[');
        if (start < 0) {
            return Map.of();
        }
        try {
            List<Map<String, Object>> list = objectMapper.readValue(json.substring(start), new TypeReference<>() {
            });
            Map<String, String> result = new HashMap<>();
            for (Map<String, Object> item : list) {
                Object indexObj = item.get("index");
                Object codeObj = item.get("categoryCode");
                if (indexObj == null || codeObj == null) {
                    continue;
                }
                int index;
                try {
                    index = Integer.parseInt(indexObj.toString().trim());
                } catch (NumberFormatException e) {
                    continue;
                }
                if (index < 1 || index > chunkGroupKeys.size()) {
                    continue;
                }
                String code = codeObj.toString().trim().toUpperCase();
                if (candidateSet.contains(code)) {
                    result.put(chunkGroupKeys.get(index - 1), code);
                }
            }
            return result;
        } catch (Exception e) {
            log.warn("解析 AI 逐行品类分类响应失败，response={}", aiResponse, e);
            return Map.of();
        }
    }

    /**
     * 新模式（SINGLE/MIXED）的导入前置品类校验（§20，confirmAndImport 兜底，防前端绕过）。
     *
     * <p>两道校验：①品类完整性——所有非跳过、非系统过滤行（说明行/重复表头行/组合汇总价行）
     * 必须有最终品类；②同一逻辑产品（边界判定复用 RSPU 分组规则
     * {@link #computeLogicalGroupKeys}）下的所有非跳过行必须共享同一个最终品类。
     * 任一不满足整批拒绝并返回行号清单；校验通过后的导入保持逐行容错（失败清单机制不变）。</p>
     *
     * @param batch   导入批次
     * @param request 确认导入请求
     * @param mapping 已清洗的字段映射
     */
    private void validateCategoryConfigBeforeImport(ExcelImportBatch batch, ExcelAiMappingRequest request,
                                                    Map<String, String> mapping) {
        CategoryMode mode = request.getCategoryMode();
        if (mode == null) {
            return; // 旧路径（未选导入方式）不校验，维持现状
        }
        List<CategoryDict> categories = safeList(dictService.listByType("category"));
        // 配置校验（§22 后端兜底）：SINGLE 默认品类必填且合法；MIXED 候选集 ≥2 且全部合法
        if (mode == CategoryMode.SINGLE) {
            if (!StringUtils.hasText(request.getCategoryHint())) {
                throw new BusinessException("请选择默认商品品类");
            }
            if (!isValidDictCode(request.getCategoryHint().trim().toUpperCase(), categories)) {
                throw new BusinessException("默认商品品类不是合法品类码: " + request.getCategoryHint());
            }
        } else {
            List<String> candidates = request.getCandidateCategoryCodes();
            if (candidates == null || candidates.size() < 2) {
                throw new BusinessException("混合品类导入请至少选择两个商品品类");
            }
            for (String code : candidates) {
                if (!StringUtils.hasText(code) || !isValidDictCode(code.trim().toUpperCase(), categories)) {
                    throw new BusinessException("候选品类包含非法品类码: " + code);
                }
            }
        }
        // 行级选择值合法性（防绕过前端提交非法品类码）
        Map<Integer, String> selections = request.getRowCategorySelections() != null
            ? request.getRowCategorySelections()
            : Map.of();
        for (Map.Entry<Integer, String> entry : selections.entrySet()) {
            if (!StringUtils.hasText(entry.getValue())
                || !isValidDictCode(entry.getValue().trim().toUpperCase(), categories)) {
                throw new BusinessException("行级品类选择包含非法品类码: " + entry.getValue()
                    + "（行号 " + entry.getKey() + "）");
            }
        }

        // 与正式导入同口径的行准备：合并单元格处理 → 预览编辑 → 跳过行过滤
        List<Map<String, String>> rows = loadRawDataRows(batch);
        forwardFillKeyColumns(rows, mapping, loadPhysicalLayout(batch));
        applyPreviewEdits(rows, request.getPreviewEdits());
        Set<Integer> skipRowSet = request.getSkipRows() != null ? new HashSet<>(request.getSkipRows()) : Set.of();
        rows = rows.stream()
            .filter(row -> !skipRowSet.contains(resolveDisplayRowIndex(row, -1)))
            .collect(Collectors.toCollection(ArrayList::new));
        Map<String, List<CategoryDict>> dictCache = Map.of("category", categories);
        List<String> groupKeys = computeLogicalGroupKeys(rows, mapping);

        List<Integer> missingRows = new ArrayList<>();
        // 逻辑产品组 → 品类 → 行号清单（品类唯一性校验用）
        Map<String, Map<String, List<Integer>>> groupCategoryRows = new LinkedHashMap<>();
        for (int i = 0; i < rows.size(); i++) {
            String groupKey = groupKeys.get(i);
            if (groupKey == null) {
                continue; // 系统过滤行不要求品类（导入时自动跳过）
            }
            Map<String, String> row = rows.get(i);
            int displayRowIndex = resolveDisplayRowIndex(row, i + 2);
            String resolved = resolveFinalCategoryCode(row, mapping, selections.get(displayRowIndex),
                request.getCategoryMapping(), dictCache,
                mode == CategoryMode.SINGLE ? request.getCategoryHint() : null, null);
            if (!StringUtils.hasText(resolved)) {
                missingRows.add(displayRowIndex);
                continue;
            }
            groupCategoryRows.computeIfAbsent(groupKey, k -> new LinkedHashMap<>())
                .computeIfAbsent(resolved.trim().toUpperCase(), k -> new ArrayList<>())
                .add(displayRowIndex);
        }
        if (!missingRows.isEmpty()) {
            throw new BusinessException("仍有 " + missingRows.size() + " 行商品品类未确定（行号："
                + joinRowIndexes(missingRows) + "），请完成数据清洗后再执行导入");
        }
        // 同一逻辑产品只能有一个品类：人工把同组多行改成不同品类时整批拦截并给出行号（§20）
        List<Integer> conflictRows = new ArrayList<>();
        for (Map<String, List<Integer>> byCategory : groupCategoryRows.values()) {
            if (byCategory.size() > 1) {
                byCategory.values().forEach(conflictRows::addAll);
            }
        }
        if (!conflictRows.isEmpty()) {
            conflictRows.sort(Integer::compareTo);
            throw new BusinessException("同一逻辑产品存在多个品类（行号：" + joinRowIndexes(conflictRows)
                + "），一个产品只能有一个品类，请在数据清洗页统一后再执行导入");
        }
    }

    /**
     * 新模式（SINGLE/MIXED）行级最终品类解析（§26.1 收敛兜底链）：
     * 清洗页行级最终选择（rowCategorySelections，人工最终裁定） →
     * 行内类别列确定性归一命中（可超候选集） → SINGLE 默认品类（categoryHint，只补空值行）。
     *
     * <p>Sheet 名与 categoryGuess 不参与新模式兜底（Sheet 名仅作 AI prompt 上下文）；
     * MIXED 无更多兜底，缺失由导入前置校验整批拦截。行内类别值无法归一为合法字典码时
     * 不算命中（与旧路径「保留原值报错」不同，新模式下行内未识别只是无命中，继续向下兜底）。</p>
     *
     * @param dataRow               数据行（表头 → 值）
     * @param mapping               字段映射
     * @param rowCategorySelection  清洗页提交的行级最终品类（可为 null）
     * @param userCategoryMapping   用户确认的品类映射（rawValue → dictCode，可为 null）
     * @param dictCache             字典缓存
     * @param singleDefaultCategory SINGLE 默认品类（MIXED 传 null）
     * @return 最终品类字典码；无法确定为 null
     */
    private String resolveFinalCategoryCode(Map<String, String> dataRow, Map<String, String> mapping,
                                            String rowCategorySelection, Map<String, String> userCategoryMapping,
                                            Map<String, List<CategoryDict>> dictCache, String singleDefaultCategory,
                                            BatchImportCache importCache) {
        if (StringUtils.hasText(rowCategorySelection)) {
            return rowCategorySelection.trim().toUpperCase();
        }
        String rowColumnValue = getMappedCellValue(dataRow, mapping, "categoryCode");
        if (StringUtils.hasText(rowColumnValue)) {
            String normalized = normalizeCategoryCode(rowColumnValue, userCategoryMapping, dictCache, importCache);
            if (isValidDictCode(normalized, dictCache.get("category"))) {
                return normalized;
            }
        }
        return StringUtils.hasText(singleDefaultCategory) ? singleDefaultCategory.trim().toUpperCase() : null;
    }

    /**
     * 逻辑产品分组（复用正式导入的 RSPU 归组规则，§14/§20 对齐结论 14）：
     * forward-fill 后连续相同 externalCode（含复合「型号品名」拆分语义，与
     * {@link #resolveRowExternalCode} 同口径）的行属同一逻辑产品；
     * 仅复合「型号品名」列在物理型号起始行明确重现相同型号和品名时，跨页复用既有组；
     * externalCode 为空的行各自独立成组并打断前后连续性（与导入循环 sameProduct 判定一致：
     * 空编码永不归组）；系统过滤行（说明行/重复表头行/组合汇总价行）不参与分组、
     * 也不打断前后行的连续性（导入循环中此类行提前跳过、不触碰当前组状态）。
     *
     * <p>供 MIXED 逐行 AI 分类去重与导入前置「同一逻辑产品品类唯一性」校验共同调用，
     * 不另建一套与正式导入不同的分组 key。</p>
     *
     * @param rows    数据行（应已完成 forward-fill / 预览编辑 / 跳过行过滤）
     * @param mapping 字段映射（表头 → 标准字段）
     * @return 与 rows 等长的分组 key 列表；系统过滤行位置为 null
     */
    private List<String> computeLogicalGroupKeys(List<Map<String, String>> rows, Map<String, String> mapping) {
        List<String> keys = new ArrayList<>(rows.size());
        Map<String, String> groupKeyByModelAndName = new HashMap<>();
        String lastCode = null;
        String lastIdentity = null;
        String lastGroupKey = null;
        int seq = 0;
        String section = null;
        for (Map<String, String> row : rows) {
            if (!Objects.equals(section,row.get("__entrySection__"))) {
                lastCode = null;
                if (!row.containsKey("__entrySection__")) groupKeyByModelAndName.clear();
                section = row.get("__entrySection__");
            }
            if ("heading".equals(row.get("__entryRole__"))) {
                keys.add(null);
                lastCode=null;
                continue;
            }
            if (("bundle".equals(row.get("__entryRole__")) && EntryAttributes.field(row,"类别").contains("一桌"))
                    || "total".equals(row.get("__entryRole__"))) {
                keys.add("SET-"+seq++);
                lastCode=null;
                continue;
            }
            if (isNoteOrEmptyRow(row, mapping) || isRepeatedHeaderRow(row)
                || isPriceGradeHeaderRow(row) || isComboSummaryRow(row, mapping)) {
                keys.add(null);
                continue;
            }
            String code = resolveRowGroupingCode(row, mapping);
            if (!StringUtils.hasText(code)) {
                keys.add("EMPTY-" + (seq++));
                lastCode = null;
                lastIdentity = null;
                lastGroupKey = null;
                continue;
            }
            String identity = "true".equals(row.get("__modelStart__")) || !code.equals(lastCode)
                ? modelAndNameIdentity(code, row, mapping)
                : lastIdentity;
            if (row.containsKey("__entrySection__") && "true".equals(row.get("__modelStart__"))) {
                String named=resolveRowProductName(row,mapping);
                if (StringUtils.hasText(named) && !named.equals(code)) identity=code+"\u0000"+named;
            }
            boolean compositeStart = "true".equals(row.get("__modelStart__")) && !identity.equals(code);
            String currentGroupKey = code.equals(lastCode)
                && (!compositeStart || identity.equals(lastIdentity)) ? lastGroupKey : null;
            if (currentGroupKey == null && compositeStart && (!row.containsKey("__entrySection__")
                    || "module".equals(row.get("__entryRole__")) || EntryAttributes.structure(row,mapping).contains("模块"))) {
                currentGroupKey = groupKeyByModelAndName.get(identity);
            }
            if (currentGroupKey == null) {
                currentGroupKey = "G" + seq++;
            }
            if (compositeStart) {
                groupKeyByModelAndName.putIfAbsent(identity, currentGroupKey);
            }
            keys.add(currentGroupKey);
            lastCode = code;
            lastIdentity = identity;
            lastGroupKey = currentGroupKey;
        }
        return keys;
    }

    /**
     * 解析数据行的 Excel 展示行号（1-based 物理行号）：优先 previewRows 携带的
     * {@code __rowIndex__}，缺失时回退调用方给的序号换算（与失败明细口径一致）。
     */
    private int resolveDisplayRowIndex(Map<String, String> row, int fallback) {
        String rowIndexStr = row.get("__rowIndex__");
        if (StringUtils.hasText(rowIndexStr)) {
            try {
                return Integer.parseInt(rowIndexStr);
            } catch (NumberFormatException ignored) {
                // 落回序号换算
            }
        }
        return fallback;
    }

    /** 行号清单拼接（截断展示，避免超长错误消息）。 */
    private String joinRowIndexes(List<Integer> rowIndexes) {
        int limit = Math.min(rowIndexes.size(), 30);
        String joined = rowIndexes.subList(0, limit).stream()
            .map(String::valueOf)
            .collect(Collectors.joining("、"));
        return rowIndexes.size() > limit ? joined + " 等" : joined;
    }

    // 办公职级与普通风格都可作为定位。仅风格能进入 rspu_style。
    static String matchPositioning(ProductImportRow row, String value, Map<String, List<CategoryDict>> dictCache) {
        String style = DictNormalizes.normalizeOrNull(value, dictCache.getOrDefault("style", List.of()));
        if (style != null || !"OF".equalsIgnoreCase(row.getCategoryCode())) {
            return style;
        }
        return DictNormalizes.normalizeOrNull(value, dictCache.getOrDefault("grade", List.of()));
    }

    /**
     * 行级风格容错归一（2026-11-04）：逐个风格值做字典归一，
     * 全部可识别则原样保留；部分可识别则保留可识别值并记行级问题；
     * 全部未识别则置空（createRspu 统一兜底「待识别」，编码风格段 TBD，AI 看图识别后补风格）。
     * 取代此前「定位标签不存在」整行失败的硬校验。
     *
     * @param row        导入行
     * @param dictCache  字典缓存
     * @param rowIssues  行级问题收集器
     */
    private void normalizeRowStylesWithFallback(ProductImportRow row, Map<String, List<CategoryDict>> dictCache,
                                                List<String> rowIssues) {
        if (!StringUtils.hasText(row.getPositioningLabel())) {
            return;
        }
        List<String> valid = new ArrayList<>();
        List<String> unresolved = new ArrayList<>();
        for (String styleName : splitCsv(row.getPositioningLabel())) {
            if (matchPositioning(row, styleName, dictCache) != null) {
                valid.add(styleName.trim());
            } else {
                unresolved.add(styleName.trim());
            }
        }
        if (unresolved.isEmpty()) {
            return;
        }
        row.setPositioningLabel(valid.isEmpty() ? null : String.join(",", valid));
        rowIssues.add("风格未识别: " + String.join("、", unresolved) + "，已按待识别处理（AI 看图识别后补）");
    }

    private String validateRow(ProductImportRow row, Map<String, List<CategoryDict>> dictCache) {
        if (!StringUtils.hasText(row.getCategoryCode())) {
            return "品类码不能为空，请在 Excel 中提供品类字段或在导入时选择品类提示";
        }
        String categoryCode = row.getCategoryCode().trim().toUpperCase();
        if (categoryCode.length() > 16) {
            return "品类码长度不能超过 16";
        }
        if (!isValidDictCode(categoryCode, dictCache.get("category"))) {
            return "品类码不存在: " + categoryCode;
        }

        if (StringUtils.hasText(row.getPositioningLabel())) {
            // 逐项检查风格或办公职级。
            for (String styleName : splitCsv(row.getPositioningLabel())) {
                if (matchPositioning(row, styleName, dictCache) == null) {
                    return "定位标签不存在: " + styleName;
                }
            }
        }
        if (StringUtils.hasText(row.getProductLevel())) {
            String levelCode = normalizeDictCode(row.getProductLevel(), dictCache.get("factory_level"));
            if (!isValidDictCode(levelCode, dictCache.get("factory_level"))) {
                return "产品等级不存在: " + row.getProductLevel();
            }
        }
        if (StringUtils.hasText(row.getReferencePriceBand())) {
            String band = row.getReferencePriceBand().trim().toLowerCase();
            if (!List.of("low", "mid", "high").contains(band)) {
                return "参考价格带必须是 low/mid/high 之一";
            }
        }
        if (row.getWarrantyYears() != null && (row.getWarrantyYears() < 0 || row.getWarrantyYears() > 100)) {
            return "保修年限必须在 0~100 之间";
        }
        // 尺寸码/颜色码/材质码不再强制字典校验（V19：原文为主、码为辅）——
        // 由 prepareRow 中的 resolveVariantCodeFields 做"别名→字典"尽力解析，
        // 未识别值降级为原文保留（*_text）并采集待治理，不阻断导入
        return null;
    }

    /**
     * 解析行内尺寸/颜色/材质三码（V19 容错降级）。
     *
     * <p>尽力归一为字典码（别名 → 字典码 → 字典名）；未识别的值码置空、
     * 原文保留到 *_text 字段，记行级警告并采集到 dict_unresolved_value 待治理。</p>
     *
     * @param row       产品导入行（就地修改）
     * @param dictCache 字典缓存
     * @param rowIssues 行级问题收集器
     * @param batchId   导入批次 ID（采集上下文，可为 null）
     */
    private void resolveVariantCodeFields(ProductImportRow row, Map<String, List<CategoryDict>> dictCache,
                                          List<String> rowIssues, String batchId, BatchImportCache importCache) {
        resolveOneCodeField("size", "尺寸码", row.getSizeCode(), dictCache.get("size"), rowIssues, batchId,
            row::setSizeCode, row::setSizeText, importCache);
        resolveOneCodeField("color", "颜色码", row.getColorCode(), dictCache.get("color"), rowIssues, batchId,
            row::setColorCode, row::setColorText, importCache);
        resolveOneCodeField("material", "材质码", row.getMaterialCode(), dictCache.get("material"), rowIssues, batchId,
            row::setMaterialCode, row::setMaterialText, importCache);
    }

    private void resolveOneCodeField(String dictType, String label, String raw, List<CategoryDict> dicts,
                                     List<String> rowIssues, String batchId,
                                     java.util.function.Consumer<String> codeSetter,
                                     java.util.function.Consumer<String> textSetter,
                                     BatchImportCache importCache) {
        if (!StringUtils.hasText(raw)) {
            return;
        }
        String resolved = normalizeDictCode(dictType, raw, dicts, importCache);
        if (isValidDictCode(resolved, dicts)) {
            codeSetter.accept(resolved);
            return;
        }
        String trimmed = raw.trim();
        codeSetter.accept(null);
        textSetter.accept(trimmed);
        rowIssues.add(label + "未识别: " + trimmed + "，已按原文保留，待治理归一");
        // 3.4：批次聚合采集（此处为事务外调用点，对齐原实时自动提交语义，直接并入已提交计数）
        importCache.recordUnresolved(dictType, trimmed, batchId, false);
    }

    private boolean isValidDictCode(String code, List<CategoryDict> dicts) {
        return DictNormalizes.isValidIgnoreCase(code, dicts);
    }

    private String normalizeDictCode(String input, List<CategoryDict> dicts) {
        return normalizeDictCode(null, input, dicts, null);
    }

    /**
     * 尽力将输入归一为字典码：别名（dict_alias 批次内存快照）→ 字典码（忽略大小写）→ 字典名；
     * 未命中返回原值。
     *
     * @param dictType    字典类型（提供时启用别名解析；为 null 时跳过别名）
     * @param input       原始输入
     * @param dicts       字典列表
     * @param importCache 批次导入缓存（别名内存快照；为 null 时跳过别名解析）
     * @return 归一后的字典码，未命中返回原值
     */
    private String normalizeDictCode(String dictType, String input, List<CategoryDict> dicts,
                                     BatchImportCache importCache) {
        if (!StringUtils.hasText(input)) {
            return null;
        }
        String trimmed = input.trim();
        if (StringUtils.hasText(dictType) && importCache != null) {
            String byAlias = importCache.resolveAlias(dictType, trimmed);
            if (StringUtils.hasText(byAlias)) {
                return byAlias;
            }
        }
        return DictNormalizes.normalize(trimmed, dicts);
    }

    private List<DownloadedImage> downloadUrlImages(ProductImportRow row, int rowIndex) {
        List<DownloadedImage> images = new ArrayList<>();
        if (StringUtils.hasText(row.getPrimaryImageUrl())) {
            String url = row.getPrimaryImageUrl().trim();
            if (!looksLikeUrl(url)) {
                log.debug("第 {} 行主图值不是 URL，跳过: {}", rowIndex, url);
            } else if (ImageUrlValidator.isAllowed(url, allowedImageHosts)) {
                DownloadedImage image = downloadImage(url, true);
                if (image != null) {
                    images.add(image);
                }
            } else {
                log.warn("第 {} 行主图 URL 不安全，已跳过: {}", rowIndex, url);
            }
        }
        if (StringUtils.hasText(row.getDetailImageUrls())) {
            for (String url : row.getDetailImageUrls().split("[，,]")) {
                url = url.trim();
                if (url.isBlank()) {
                    continue;
                }
                if (!looksLikeUrl(url)) {
                    log.debug("第 {} 行详情图值不是 URL，跳过: {}", rowIndex, url);
                    continue;
                }
                if (ImageUrlValidator.isAllowed(url, allowedImageHosts)) {
                    DownloadedImage image = downloadImage(url, false);
                    if (image != null) {
                        images.add(image);
                    }
                } else {
                    log.warn("第 {} 行详情图 URL 不安全，已跳过: {}", rowIndex, url);
                }
            }
        }
        return images;
    }

    private boolean looksLikeUrl(String value) {
        if (!StringUtils.hasText(value)) {
            return false;
        }
        String v = value.trim().toLowerCase();
        // 与 ImageUrlValidator 白名单口径一致：仅放行 http/https
        return v.startsWith("http://") || v.startsWith("https://");
    }

    private DownloadedImage downloadImage(String url, boolean primary) {
        ImageUrlDownloads.FetchResult fetched = ImageUrlDownloads.fetch(url);
        if (fetched == null) {
            return null;
        }
        return new DownloadedImage(url, fetched.bytes(), fetched.contentType(), primary, false,
            hashBytes(fetched.bytes()));
    }

    /**
     * 加载用户在数据清洗页覆盖到当前行的图片（临时存储）。
     *
     * <p>覆盖图片统一视为产品级图片，第一张设为主图候选；导入流程后续会把它迁移到
     * 正式 {@code images/} 路径并登记/更新 image_assets。</p>
     */
    private List<DownloadedImage> loadOverrideImages(String batchId, Long importRowId, int rowIndex,
                                                     List<String> rowIssues) {
        if (importRowId == null || !StringUtils.hasText(batchId)) {
            return List.of();
        }
        ExcelImportRow importRow = excelImportRowService.findById(importRowId);
        if (importRow == null || !StringUtils.hasText(importRow.getOverrideImageAssetIds())) {
            return List.of();
        }
        List<String> tempImageKeys;
        try {
            tempImageKeys = objectMapper.readValue(importRow.getOverrideImageAssetIds(), new TypeReference<List<String>>() {
            });
        } catch (Exception e) {
            log.warn("解析行覆盖图片失败，rowId={}", importRowId, e);
            return List.of();
        }
        if (tempImageKeys == null || tempImageKeys.isEmpty()) {
            return List.of();
        }
        List<DownloadedImage> result = new ArrayList<>();
        boolean primaryAssigned = false;
        for (String key : tempImageKeys) {
            PreviewImageContent image = loadPreviewImage(batchId, key);
            if (image == null || image.bytes() == null || image.bytes().length == 0) {
                log.warn("第 {} 行覆盖图片临时文件缺失，tempImageKey={}", rowIndex, key);
                rowIssues.add("覆盖图片临时文件缺失: " + key);
                continue;
            }
            byte[] bytes = image.bytes();
            // Content-Type 由 loadPreviewImage 按实际存储扩展名解析，不再二次探测
            result.add(new DownloadedImage("override://" + key, bytes, image.contentType(), !primaryAssigned, false,
                hashBytes(bytes)));
            primaryAssigned = true;
        }
        return result;
    }

    private List<DownloadedImage> extractEmbeddedImagesForRow(
        Map<String, List<ExcelImageExtractor.EmbeddedImage>> embeddedImages, int rowIndex, Integer physicalRowIndex,
        PhysicalLayout physicalLayout, int sheetIndex, List<String> rowIssues) {
        // 物理行号（0-based）：优先取导入时重建的真实行号（双行表头/标题行/空行场景仍精确）；
        // 缺失时回退旧的「rowIndex - 1」换算（表头 1 行假设），保证行为不劣化。
        // ExcelImageExtractor 的 key 格式为 "sheetIndex,physicalRowIndex"，按批次 sheet_index 取本工作表的图。
        int physicalRow = physicalRowIndex != null ? physicalRowIndex : rowIndex - 1;
        String key = sheetIndex + "," + physicalRow;
        List<ExcelImageExtractor.EmbeddedImage> images = embeddedImages.get(key);
        if (images == null || images.isEmpty()) {
            return Collections.emptyList();
        }
        List<DownloadedImage> result = new ArrayList<>();
        // 同行图片列锚多张内嵌图时仅首个升主图，其余降为详情图，
        // 避免同一 RSPU 产生多条 is_primary=true（P2-13）
        boolean primaryAssigned = false;
        boolean smallPrimaryReported = false;
        for (ExcelImageExtractor.EmbeddedImage img : images) {
            String extension = img.extension() != null ? img.extension().toLowerCase() : "jpg";
            // 非 web 图片格式（EMF/WMF/TIFF）浏览器无法渲染，跳过不入库并记入行失败明细
            // （提取器内已提前跳过同类格式，此处为双保险）
            if (extension.equals("emf") || extension.equals("wmf") || extension.equals("tiff")) {
                log.warn("第 {} 行内嵌图片格式不支持（{}），已跳过", rowIndex, extension);
                rowIssues.add("不支持的图片格式: " + extension);
                continue;
            }
            boolean primary = false;
            boolean variantLevel = false;
            if (physicalLayout != null && physicalLayout.maxDataColumn() >= 0) {
                // 数据区域之外的图（logo/二维码/装饰图）不视为产品图
                if (img.colIndex() < physicalLayout.minDataColumn() || img.colIndex() > physicalLayout.maxDataColumn()) {
                    log.debug("第 {} 行忽略数据区域外的内嵌图，colIndex={}", rowIndex, img.colIndex());
                    continue;
                }
                // 锚定在图片列的图是产品主图候选（每行仅首个升主图）；
                // 其他数据列（如规格/模块列）的图是模块样式示例图，归属本行变体
                boolean inImageColumn = physicalLayout.imageColumns().contains(img.colIndex());
                // 过小的内嵌图（图标/缩略图/装饰角标）不具升主图资格，降级为详情图，
                // 避免小图被升主图后再被 AI 裁剪放大导致画质崩坏；
                // 首个被拒候选记行级问题——全行图都被尺寸拦截时用户可见根因（2026-11-04 实测暴露：
                // WPS 压缩粘贴的 110px 缩略图导致整批产品无主图且无反馈）
                if (inImageColumn && !primaryAssigned) {
                    if (isTooSmallForPrimary(img.bytes())) {
                        if (!smallPrimaryReported) {
                            rowIssues.add("内嵌图片宽或高不足 " + MIN_PRIMARY_IMAGE_PIXELS
                                + "px，未设为主图（已降级为详情图）；请关闭表格软件的图片压缩后重新插入原图");
                            smallPrimaryReported = true;
                        }
                    } else {
                        primary = true;
                        primaryAssigned = true;
                    }
                }
                variantLevel = !physicalLayout.imageColumns().isEmpty() && !inImageColumn;
            }
            String contentType = switch (extension) {
                case "png" -> "image/png";
                case "gif" -> "image/gif";
                case "bmp" -> "image/bmp";
                default -> "image/jpeg";
            };
            result.add(new DownloadedImage("embedded://" + img.rowIndex() + "-" + img.colIndex(),
                img.bytes(), contentType, primary, variantLevel, hashBytes(img.bytes())));
        }
        return result;
    }

    /** 升主图的最小像素尺寸：小于该尺寸的内嵌图视为图标/缩略图，不具备主图资格
     *  （WPS/Excel 压缩粘贴的 ~110px 缩略图在此被拦截——低清主图不可用，宁缺毋滥） */
    private static final int MIN_PRIMARY_IMAGE_PIXELS = 200;

    /**
     * 判断内嵌图是否过小、不具备升主图资格。
     *
     * <p>解码失败（格式异常等）时返回 false——不阻断原有挂接逻辑，由后续流程容错。</p>
     *
     * @param bytes 图片字节
     * @return 宽或高小于 {@link #MIN_PRIMARY_IMAGE_PIXELS} 像素（图标/装饰级）时返回 true
     */
    private boolean isTooSmallForPrimary(byte[] bytes) {
        return imageDimensionBelow(bytes, MIN_PRIMARY_IMAGE_PIXELS);
    }

    /** 宽或高小于 limit 像素时返回 true；解码失败返回 false（不阻断原流程）。 */
    private boolean imageDimensionBelow(byte[] bytes, int limit) {
        try {
            BufferedImage image = ImageIO.read(new ByteArrayInputStream(bytes));
            if (image == null) {
                return false;
            }
            return image.getWidth() < limit || image.getHeight() < limit;
        } catch (Exception e) {
            log.debug("内嵌图尺寸探测失败，按原逻辑处理：{}", e.getMessage());
            return false;
        }
    }

    /**
     * 新建 RSPU 落库。
     *
     * @param expectAiTask 本行是否会产生 AI 识别任务（persistRow 按主图登记口径预判）：
     *                     true 时 RSPU 置 processing 等异步识别翻转；false（无图行）
     *                     时不会有识别任务，直接落 active，避免永久卡在识别中。
     *                     复核机制已于 2026-09-28 移除：数据清洗环节即人工确认，执行导入直接入库
     */
    private String createRspu(ProductImportRow row, Map<String, List<CategoryDict>> dictCache,
                              List<String> rowIssues, String defaultProductLevel,
                              BatchImportCache importCache, boolean expectAiTask, String entryFactoryCode,
                              ExcelImportBatch sourceBatch) {
        String rspuId = IdGenerator.rspuId();

        RspuMaster rspu = new RspuMaster();
        rspu.setRspuId(rspuId);
        // §9 Phase 5（Contract）：供应商源编码只写 supplier_product_ref
        // （见 persistRow.registerSupplierProductRef），external_code 不再新写（恒为 NULL）
        // 品名落 RSPU 产品名称：productName 优先，缺失时回退变体显示名（复合「型号品名」列场景）
        String productName = StringUtils.hasText(row.getProductName())
            ? row.getProductName()
            : row.getVariantDisplayName();
        rspu.setProductName(trim(productName));
        rspu.setDescription(trim(row.getDescription()));
        rspu.setCategoryCode(row.getCategoryCode().trim().toUpperCase());
        rspu.setCategoryPath(CategoryPaths.resolve(rspu.getCategoryCode()));
        // 多风格时主字段存第一个风格（主风格），其余进 rspu_style 辅风格
        String primaryStyleName = splitCsv(row.getPositioningLabel()).stream().findFirst().orElse(null);
        boolean styleMissing = !StringUtils.hasText(primaryStyleName);
        rspu.setPositioningLabel(styleMissing
            ? "待识别"
            : matchPositioning(row, primaryStyleName, dictCache));
        rspu.setColorPrimaryName(trim(row.getColorPrimaryName()));
        rspu.setMaterialTags(toJson(splitCsv(row.getMaterialTags())));
        rspu.setSceneTags(toJson(splitCsv(row.getSceneTags())));
        if (StringUtils.hasText(row.getProductTypeCode())) {
            rspu.setProductTypeCode(productTypes.resolveImportCode(rspu.getCategoryCode(), row.getProductTypeCode()));
        }
        applyImportedSixDim(rspu, row, false);
        rspu.setReferencePriceBand(StringUtils.hasText(row.getReferencePriceBand())
            ? row.getReferencePriceBand().trim().toLowerCase()
            : null);
        // 产品等级：行值归一优先；行值缺失时回退请求级默认值（persistRow 已统一归一 + 校验）
        rspu.setProductLevel(StringUtils.hasText(row.getProductLevel())
            ? normalizeDictCode(row.getProductLevel(), dictCache.get("factory_level"))
            : defaultProductLevel);
        rspu.setWarrantyYears(row.getWarrantyYears());
        rspu.setKeySpecs(trim(row.getKeySpecs()));
        // 有图行保持 processing 等异步识别翻转；无图行不会产生识别任务，
        // 直接落 active，避免永久卡在识别中
        rspu.setStatus(expectAiTask ? "processing" : "active");
        rspu.setCreatedBy(SecurityOperatorContext.currentUserId());
        rspu.setCreatedAt(LocalDateTime.now());
        rspu.setUpdatedAt(LocalDateTime.now());
        // INTEG-001：录入归属打标（谁录入谁负责）——带工厂上下文的导入归该厂，平台导入归 PLATFORM
        dataScopeHelper.applyOwnershipOnCreate(rspu, entryFactoryCode);
        var actor = importCache.entryActor != null ? importCache.entryActor
            : ProductEntrySource.actor(objectMapper, sysUserMapper, rspu.getCreatedBy());
        if (importCache.specification!=null) rspu.setDerivedPricing(true);
        ProductEntrySource.apply(rspu, actor, "ROOMVIP_EXCEL",
            sourceBatch == null ? null : sourceBatch.getBatchId(),
            sourceBatch == null ? null : sourceBatch.getCreatedBy());
        rspuMapper.insert(rspu);
        auditLogService.logCreate("rspu_master", rspuId, rspu, SecurityOperatorContext.currentUsername());
        // 暂存行事务内新建的 RSPU，提交成功后并入批次缓存——同批次后序同编码行
        // 才能复用本行产品（对齐原实现"同事务后续行单查可见已提交插入"的语义）；
        // 行回滚时 pending 随 rollbackRow 丢弃，不产生幻影缓存。
        // 缓存键取行内源编码（trim）：Phase 4 起实体 external_code 默认不再写入，
        // 不能再以实体字段作键
        String rowExternalCode = trim(row.getExternalCode());
        if (StringUtils.hasText(rowExternalCode)) {
            importCache.pendingNewRspu.put(rowExternalCode, rspu);
        }

        // 业务编码：风格/职级未归一时风格段降级为 TBD 照常发号（2026-10-14 编码规则：
        // 款式编码不再含尺寸段）；品类码非法等发号失败由 assignCode 抛出，沿行级失败语义处理。
        // 不 try/catch BusinessException：REQUIRED 事务内的 RuntimeException 会把外层事务
        // 标记为 rollback-only，导致 commit 时 UnexpectedRollbackException。
        String positioningLabel = rspu.getPositioningLabel();
        rspuCodeService.assignCode(rspuId, rspu.getCategoryCode(), positioningLabel);

        return rspuId;
    }

    /**
     * 解析请求级默认产品等级（对齐 defaultFactoryCode/defaultMoq 既有模式）。
     *
     * <p>经 factory_level 字典归一（normalizeDictCode）并校验合法性；非法值记行级
     * rowIssue 不阻断导入，本行产品等级留空。由 persistRow 统一解析一次后透传，
     * 避免 createRspu 与变体/RSKU 请求组装重复记录行级问题。</p>
     *
     * @param request   导入请求（可为 null）
     * @param dictCache 字典缓存
     * @param rowIssues 行级问题收集器
     * @return 合法默认产品等级码；未提供或非法时返回 null
     */
    private String resolveDefaultProductLevel(ExcelAiMappingRequest request,
                                              Map<String, List<CategoryDict>> dictCache,
                                              List<String> rowIssues) {
        if (request == null || !StringUtils.hasText(request.getDefaultProductLevel())) {
            return null;
        }
        String raw = request.getDefaultProductLevel().trim();
        String normalized = normalizeDictCode(raw, dictCache.get("factory_level"));
        if (!isValidDictCode(normalized, dictCache.get("factory_level"))) {
            log.warn("默认产品等级未识别，本行产品等级留空（不阻断导入）: {}", raw);
            rowIssues.add("默认产品等级未识别: " + raw + "，本行产品等级留空");
            return null;
        }
        return normalized;
    }

    /**
     * 解析请求级默认材质码（对齐 defaultProductLevel 模式）。
     *
     * <p>经 material 字典归一（normalizeDictCode）并校验合法性；非法值记行级
     * rowIssue 不阻断导入，本行按原文保留。由 persistRow 统一解析一次后透传。</p>
     *
     * @param request   导入请求（可为 null）
     * @param dictCache 字典缓存
     * @param rowIssues 行级问题收集器
     * @return 合法默认材质码；未提供或非法时返回 null
     */
    private String resolveDefaultMaterialCode(ExcelAiMappingRequest request,
                                              Map<String, List<CategoryDict>> dictCache,
                                              List<String> rowIssues) {
        if (request == null || !StringUtils.hasText(request.getDefaultMaterialCode())) {
            return null;
        }
        String raw = request.getDefaultMaterialCode().trim();
        String normalized = normalizeDictCode(raw, dictCache.get("material"));
        if (!isValidDictCode(normalized, dictCache.get("material"))) {
            log.warn("默认材质未识别，本行按原文保留（不阻断导入）: {}", raw);
            rowIssues.add("默认材质未识别: " + raw + "，本行按原文保留");
            return null;
        }
        return normalized;
    }

    private String createVariantIfNeeded(String rspuId, ProductImportRow row,
                                         Map<String, List<CategoryDict>> dictCache,
                                         SizeSpecParser.SizeSpec spec, String defaultProductLevel,
                                         BatchImportCache importCache, boolean createdNewRspu) {
        boolean hasVariantInfo = spec != null
            || importCache.specification!=null && StringUtils.hasText(importCache.specification.structure())
            || StringUtils.hasText(row.getVariantDisplayName())
            || StringUtils.hasText(row.getSizeCode()) || StringUtils.hasText(row.getSizeText())
            || StringUtils.hasText(row.getColorCode()) || StringUtils.hasText(row.getColorText())
            || StringUtils.hasText(row.getMaterialCode()) || StringUtils.hasText(row.getMaterialText());

        if (!hasVariantInfo) {
            return null;
        }

        // 多尺寸展开时：尺寸以解析出的规格为准（行级尺寸码不参与，避免所有规格塌缩为同一变体）
        String sizeCode = spec != null ? null
            : (StringUtils.hasText(row.getSizeCode()) ? row.getSizeCode() : null);
        String sizeText = spec != null ? spec.sizeText() : row.getSizeText();

        String displayName;
        if (spec != null) {
            displayName = StringUtils.hasText(row.getVariantDisplayName())
                ? row.getVariantDisplayName().trim() + "-" + spec.sizeText()
                : spec.sizeText();
        } else {
            displayName = StringUtils.hasText(row.getVariantDisplayName())
                ? row.getVariantDisplayName().trim()
                : importCache.specification!=null && StringUtils.hasText(importCache.specification.structure())
                    ? importCache.specification.structure() : buildDefaultVariantName(row);
        }

        // 行内三码已在 prepareRow 阶段完成"别名→字典"解析与降级：码直接用，原文走 *_text
        RspuVariantCreateRequest request = new RspuVariantCreateRequest();
        importCache.applyStructure(request);
        request.setDisplayName(displayName);
        request.setSizeCode(sizeCode);
        request.setSizeText(sizeText);
        request.setDimensions(toDimensionsJson(spec));
        request.setColorCode(StringUtils.hasText(row.getColorCode()) ? row.getColorCode() : null);
        request.setColorText(row.getColorText());
        request.setMaterialCode(StringUtils.hasText(row.getMaterialCode()) ? row.getMaterialCode() : null);
        request.setMaterialText(row.getMaterialText());
        request.setReferencePriceBand(StringUtils.hasText(row.getReferencePriceBand())
            ? row.getReferencePriceBand().trim().toLowerCase()
            : null);
        request.setProductLevel(StringUtils.hasText(row.getProductLevel())
            ? normalizeDictCode(row.getProductLevel(), dictCache.get("factory_level"))
            : defaultProductLevel);
        request.setQuantity(row.getQuantity());

        // 重复/更新导入与组内重复属性：同"码或原文"组合的变体直接复用，
        // 不触发 uk_variant_attrs 唯一索引冲突导致整行失败（与价格列分支同语义）
        String existingVariantId = findExistingVariantId(rspuId, sizeCode, sizeText,
            request.getColorCode(), row.getColorText(), request.getMaterialCode(), row.getMaterialText(),
            importCache);
        if (existingVariantId != null) {
            return existingVariantId;
        }

        // 新建 RSPU 首次建档走录入旁路（跳过 assertCanAccessRspu）；
        // 更新已有 RSPU 的行不旁路，保留原数据权限校验
        var variantResponse = createdNewRspu
            ? rspuVariantService.createVariantForEntry(rspuId, request)
            : rspuVariantService.createVariant(rspuId, request);
        if (variantResponse == null || !StringUtils.hasText(variantResponse.getVariantId())) {
            throw new BusinessException("创建默认变体失败");
        }
        cacheCreatedVariant(importCache, rspuId, variantResponse.getVariantId(), request);
        return variantResponse.getVariantId();
    }

    /**
     * 报价侧产品等级兜底（2026-11-05）：行内等级 → 请求默认等级 → 工厂主等级。
     *
     * <p>工厂报价册普遍无等级列（实测沃高批次 92 个产品等级全空），而 RskuService
     * 的等级硬校验（请为产品或变体设置产品等级）会让全批报价静默失败；
     * 工厂主等级兜底与能力声明自洽（主等级必在该厂能力清单内，不会触发未声明拦截）。
     * 兜底生效时记行级问题提示用户在确认导入页设置默认产品等级。</p>
     *
     * @param baseRow             导入行（行内等级优先）
     * @param defaultProductLevel 请求级默认等级
     * @param factoryCode         报价归属工厂（兜底等级来源）
     * @param dictCache           字典缓存
     * @param rowIssues           行级问题收集器
     * @return 有效等级码；全部落空时为 null
     */
    private String resolveRskuProductLevel(ProductImportRow baseRow, String defaultProductLevel,
                                           String factoryCode, Map<String, List<CategoryDict>> dictCache,
                                           List<String> rowIssues) {
        if (StringUtils.hasText(baseRow.getProductLevel())) {
            return normalizeDictCode(baseRow.getProductLevel(), dictCache.get("factory_level"));
        }
        if (StringUtils.hasText(defaultProductLevel)) {
            return defaultProductLevel;
        }
        if (factoryCode != null) {
            FactoryMaster factory = factoryMasterMapper.selectById(factoryCode);
            if (factory != null && StringUtils.hasText(factory.getFactoryLevel())) {
                String fallback = factory.getFactoryLevel().trim();
                rowIssues.add("产品等级未提供，报价按工厂主等级 " + fallback
                    + " 兜底（如需其他等级请在确认导入页设置默认产品等级）");
                return fallback;
            }
        }
        return null;
    }

    private VariantRskuOutcome createRspuFactoryMappingAndVariants(String rspuId, Map<String, String> dataRow,
                                                        ProductImportRow baseRow,
                                                        List<PriceColumnInfo> priceColumns,
                                                        ExcelAiMappingRequest request,
                                                        Map<String, List<CategoryDict>> dictCache,
                                                        Long importRowId,
                                                        List<String> rowIssues,
                                                        String defaultProductLevel,
                                                        String defaultMaterialCode,
                                                        BatchImportCache importCache,
                                                        boolean createdNewRspu,
                                                        com.rsdp.supplychain.policy.ImportPolicy importPolicy) {
        String factoryCode = StringUtils.hasText(request.getDefaultFactoryCode())
            ? request.getDefaultFactoryCode()
            : null;
        String shippingFrom = StringUtils.hasText(request.getDefaultShippingFrom())
            ? request.getDefaultShippingFrom()
            : null;
        String shippingWarehouseId = StringUtils.hasText(request.getShippingWarehouseId())
            ? request.getShippingWarehouseId()
            : null;
        Integer moq = request.getDefaultMoq() != null ? request.getDefaultMoq() : 1;
        String categoryCode = baseRow.getCategoryCode();

        // 创建 RSPU-工厂映射（仅当指定工厂时）；交期行级 Excel 值优先于请求默认值
        if (factoryCode != null) {
            Integer mappingLeadTimeDays = baseRow.getLeadTimeDays() != null
                ? baseRow.getLeadTimeDays()
                : request.getDefaultLeadTimeDays();
            createRspuFactoryMapping(rspuId, factoryCode, shippingWarehouseId, moq,
                mappingLeadTimeDays, importRowId, createdNewRspu);
        }

        // 报价侧产品等级兜底：行内值 → 请求默认 → 工厂主等级（详见 resolveRskuProductLevel）
        String rskuProductLevel = resolveRskuProductLevel(baseRow, defaultProductLevel, factoryCode,
            dictCache, rowIssues);

        String firstVariantId = null;
        List<String> rskuIds = new ArrayList<>();
        // 材质回退仅需复核，报价失败仍走 rowIssues。多规格重复遇到同一提示时只显示一次。
        var materialNotes = new java.util.LinkedHashSet<String>();
        // 本行涉及变体计数（P0-F AttemptItem 计数用）
        int variantCount = 0;
        // 多尺寸文字展开：尺寸/备注文字明确写了 ≥2 个规格时，按"尺寸 × 材质价格列"展开变体；
        // 单规格同样消费解析结果（携带尺寸原文与结构化 dimensions）——
        // 此前单规格走 null 路径，解析出的尺寸被整体丢弃，变体 dimensions 为空；
        // 未识别出规格时 spec 为 null，逐行走原逻辑
        // 明确填写的规格优先，不能把说明里的局部尺寸追加成另一件可售商品。
        String source = baseRow.getDimensionsText();
        List<SizeSpecParser.SizeSpec> parsedSpecs = SizeSpecParser.parse(source);
        boolean multiSize = parsedSpecs.size() >= 2;
        SizeSpecParser.SizeSpec singleSpec = multiSize
            ? null
            : SizeSpecParser.parseFirst(source);
        List<SizeSpecParser.SizeSpec> specLoop = multiSize
            ? parsedSpecs
            : Collections.singletonList(singleSpec);
        if (importCache.specification != null) {
            importCache.measurements=EntryDimensions.parse(source,importCache.specification.unit(),
                dimensionsHeader(request.getMapping()),importCache.specification.sharedPrice());
            specLoop=importCache.measurements.products();
            multiSize=specLoop.size()>1;
            if (importCache.measurements.facts().stream().anyMatch(f -> f.sourceUnit()==null && f.kind().equals("body")))
                materialNotes.add("缺少明确尺寸单位，已保留原文待补");
        }
        if (multiSize) {
            log.info("识别到 {} 个尺寸规格，本行按尺寸展开创建变体：{}", parsedSpecs.size(),
                parsedSpecs.stream().map(SizeSpecParser.SizeSpec::sizeText).toList());
        }
        // 已确认的含税出厂价列用于生成变体和供应报价
        List<PriceColumnInfo> factoryPriceColumns = priceColumns == null ? List.of() : priceColumns;
        // P0-F Attempt 计数（§47.1.5 / §38.1）：报价被拒绝数与 Policy/聚合决策说明
        int quoteRejectedCount = 0;
        List<String> quotePolicyNotes = new ArrayList<>();
        // 为每个选中的 factory 价格列创建变体 + RSKU
        if (importCache.specification!=null && factoryPriceColumns.stream()
                .noneMatch(col -> StringUtils.hasText(dataRow.get(col.getHeader())))) {
            factoryPriceColumns = List.of();
        }
        if (!factoryPriceColumns.isEmpty()) {
            // ---- 阶段一（§38.1）：逐价格列×规格收集 Quote 候选（确定性校验在此完成，
            // 不立即落库——同一 targetRskuKey 的多份 Quote 必须先聚合收敛再 Persist） ----
            List<PendingQuote> pendingQuotes = new ArrayList<>();
            int quoteSeq = 0;
            for (PriceColumnInfo priceColumn : factoryPriceColumns) {
                // 注意：previewRows 中价格列可能 key 存在但 value 为 null，必须先判空再 trim
                String rawPrice = dataRow.get(priceColumn.getHeader());
                String priceText = rawPrice != null ? rawPrice.trim() : "";
                if (!StringUtils.hasText(priceText)) {
                    continue;
                }
                BigDecimal price = importCache.specification == null ? parsePrice(priceText) : parseEntryPrice(priceText);
                if (price == null && importCache.specification != null) {
                    throw new BusinessException("价格列「" + priceColumn.getHeader() + "」请填写单一正数金额");
                }
                if (price == null) {
                    log.warn("价格解析失败，header={}, value={}", priceColumn.getHeader(), priceText);
                    // 行内部分失败对用户可见（多行单元格取首行数字后仍无法解析）
                    String displayValue = priceText.replaceAll("\\R", " ");
                    rowIssues.add("价格列「" + priceColumn.getHeader() + "」价格解析失败："
                        + (displayValue.length() > 30 ? displayValue.substring(0, 30) + "…" : displayValue));
                    continue;
                }

                String materialName = priceColumn.getMaterialName();
                String materialGradeCode = resolveMaterialGradeCode(materialName,
                    dictCache.get("material_grade"), importCache);
                // 材质码尽力解析（别名→字典）；未识别时依次回退行级材质码、行材质标签首值
                // （复用同一字典缓存），覆盖「单列出厂价 + 行材质列有值」场景；
                // 全部落空才降级为原文（material_text）并采集待治理，不阻断变体/报价创建
                String materialCode = resolveMaterialCode(materialName, dictCache.get("material"), importCache);
                String materialText = null;
                if (materialCode == null) {
                    String fallbackMaterialCode = resolveRowLevelMaterialCode(baseRow, dictCache.get("material"),
                        importCache);
                    if (fallbackMaterialCode != null) {
                        materialCode = fallbackMaterialCode;
                        materialNotes.add(StringUtils.hasText(materialName)
                            ? "价格列材质未识别: " + materialName.trim() + "，已回退行级材质 " + fallbackMaterialCode
                            : "价格列无材质名，已回退行级材质 " + fallbackMaterialCode);
                    } else if (defaultMaterialCode != null) {
                        // 行级材质也无法归一时回退请求级默认材质（对齐 defaultProductLevel 模式）
                        materialCode = defaultMaterialCode;
                        materialNotes.add(StringUtils.hasText(materialName)
                            ? "价格列材质未识别: " + materialName.trim() + "，已使用默认材质 " + defaultMaterialCode
                            : "价格列无材质名，已使用默认材质 " + defaultMaterialCode);
                    } else if (StringUtils.hasText(materialName)) {
                        materialText = materialName.trim();
                        materialNotes.add("材质码未识别: " + materialText + "，已按原文保留，待治理归一");
                        // 3.4：批次聚合采集（行事务内调用点，随行提交并入/回滚丢弃）
                        importCache.recordUnresolved("material", materialText, null, true);
                    }
                }

                if (importCache.specification!=null) {
                    String rowMaterial=resolveRowLevelMaterialCode(baseRow,dictCache.get("material"),importCache);
                    materialCode=rowMaterial!=null ? rowMaterial : defaultMaterialCode;
                    materialText=importCache.finish;
                    if (factoryPriceColumns.size()>1 && !StringUtils.hasText(materialName)) materialName=priceColumn.getHeader();
                    if (factoryPriceColumns.size()==1 && !StringUtils.hasText(materialName))
                        materialName=EntryAttributes.rowTier(dataRow);
                    if (StringUtils.hasText(importCache.specification.priceTier())) {
                        if (factoryPriceColumns.size()>1) throw new BusinessException("多个报价列请分别保留原始档位");
                        materialName=importCache.specification.priceTier().strip();
                    }
                }
                // 交期：行级 Excel 值优先，否则按工厂交期规则动态计算（3.4：批次预载规则内存匹配）
                Integer leadTimeDays = baseRow.getLeadTimeDays() != null
                    ? baseRow.getLeadTimeDays()
                    : calculateLeadTime(factoryCode, categoryCode, materialGradeCode,
                        request.getDefaultLeadTimeDays(), importCache);

                // 按尺寸规格展开：多尺寸时同一价格列对每个尺寸各建/复用一个变体并挂 RSKU
                for (SizeSpecParser.SizeSpec spec : specLoop) {
                    // 多尺寸展开时尺寸码不参与（避免所有规格塌缩为同一变体），与 createVariantIfNeeded 语义一致；
                    // 单规格无塌缩风险，保留行级尺寸码
                    String rowSizeCode = !multiSize && (importCache.specification==null || spec==null) && StringUtils.hasText(baseRow.getSizeCode())
                        ? baseRow.getSizeCode() : null;
                    String rowColorCode = StringUtils.hasText(baseRow.getColorCode())
                        ? baseRow.getColorCode() : null;
                    String specSizeText = spec != null ? spec.sizeText() : baseRow.getSizeText();
                    String specDimensionsJson = toDimensionsJson(spec);

                    // §24.1 目标键：与 findExistingVariantId 同一「码或原文」身份口径；
                    // 未指定工厂时不建 RSKU，候选不参与 Quote 聚合（targetRskuKey=null 直落库）
                    String variantKey = SnapshotTargetKeys.variantKeyV1(rowSizeCode, specSizeText,
                        rowColorCode, baseRow.getColorText(), materialCode, materialText);
                    String targetRskuKey = factoryCode != null
                        ? SnapshotTargetKeys.targetRskuKey(variantKey, factoryCode, SupplierConfigurationKeys.BASE)
                        : null;
                    // 导入行内无币种/计价单位/报价日期列，quoteKey 用确定性的列×规格内部键
                    // （仅用于本行聚合与 Issue 定位，不等于 §24.1 完整 quoteKey 语义）
                    String quoteKey = "QUOTE:col=" + priceColumn.getHeader()
                        + ";size=" + (specSizeText == null ? "" : specSizeText)
                        + ";factory=" + factoryCode;
                    // 敏感价格只携带哈希 Ref（§38.1）：同值 Quote 比较材料相等，异值产生冲突分组
                    QuoteTargetAggregator.QuoteComparisonMaterial comparisonMaterial =
                        new QuoteTargetAggregator.QuoteComparisonMaterial(
                            ContentHashes.sha256Hex(price.stripTrailingZeros().toPlainString()
                                .getBytes(StandardCharsets.UTF_8)),
                            null, null, null, null, null, null, moq, null);
                    String sourceRef = "importRow:" + importRowId + ":col:" + priceColumn.getHeader()
                        + ":seq:" + (++quoteSeq);
                    pendingQuotes.add(new PendingQuote(priceColumn, spec, price, materialName, materialCode,
                        materialText, leadTimeDays, rowSizeCode, rowColorCode, specSizeText, specDimensionsJson,
                        variantKey, targetRskuKey, quoteKey, comparisonMaterial, sourceRef));
                }
            }

            // ---- 阶段二（§38.1）：governed 路径按 targetRskuKey 聚合收敛——
            // 同目标多份非等价 Quote 阻断（报价不落库并计数，变体身份照常创建）；
            // 完全等价重复合并为一次写入（info 提示，即使 allowWarnings=false 也不阻断）。
            // legacy 路径（importPolicy == null）维持原逐列直写语义不变。
            List<PendingQuote> persistableQuotes = pendingQuotes;
            if (importPolicy != null) {
                Map<String, PendingQuote> bySourceRef = new HashMap<>();
                List<QuoteTargetAggregator.QuoteInput> quoteInputs = new ArrayList<>();
                for (PendingQuote pq : pendingQuotes) {
                    if (pq.targetRskuKey() == null) {
                        continue;
                    }
                    bySourceRef.put(pq.sourceRef(), pq);
                    quoteInputs.add(new QuoteTargetAggregator.QuoteInput(pq.quoteKey(), pq.targetRskuKey(),
                        pq.variantKey(), factoryCode, SupplierConfigurationKeys.BASE,
                        pq.comparisonMaterial(), pq.sourceRef()));
                }
                QuoteTargetAggregator.AggregationResult aggregation =
                    QuoteTargetAggregator.aggregate(quoteInputs);
                persistableQuotes = new ArrayList<>();
                for (PendingQuote pq : pendingQuotes) {
                    if (pq.targetRskuKey() == null) {
                        persistableQuotes.add(pq);
                    }
                }
                for (QuoteTargetAggregator.AggregatedQuote aggregated : aggregation.persistableQuotes()) {
                    PendingQuote representative = bySourceRef.get(aggregated.representative().sourceRef());
                    if (representative != null) {
                        persistableQuotes.add(representative);
                    }
                }
                for (QuoteTargetAggregator.QuoteIssue issue : aggregation.issues()) {
                    if (issue.isBlocker()) {
                        quoteRejectedCount += issue.partitions().stream()
                            .mapToInt(partition -> partition.sourceRefs().size()).sum();
                        rowIssues.add(issue.code() + ": " + issue.message());
                    } else {
                        quotePolicyNotes.add(issue.code() + ": " + issue.message());
                    }
                }
            }

            // ---- 落库：变体 + RSKU（逐聚合后候选执行原逻辑） ----
            for (PendingQuote pq : persistableQuotes) {
                PriceColumnInfo priceColumn = pq.priceColumn();
                BigDecimal price = pq.price();
                String materialName = pq.materialName();
                String materialCode = pq.materialCode();
                String materialText = pq.materialText();
                Integer leadTimeDays = pq.leadTimeDays();

                // 创建变体：同 RSPU 下"码或原文"组合相同的变体直接复用（如归组的连续模块行），
                // 避免变体属性组合唯一索引冲突导致整行回滚丢价格；
                // 价格列变体携带行级已解析的尺寸/颜色（三码容错解析已在 prepareRow 完成）
                String variantId = findExistingVariantId(rspuId, pq.rowSizeCode(), pq.specSizeText(),
                    pq.rowColorCode(), baseRow.getColorText(), materialCode, materialText, importCache);
                if (variantId == null) {
                    RspuVariantCreateRequest variantRequest = new RspuVariantCreateRequest();
                    importCache.applyStructure(variantRequest);
                    String variantLabel=buildVariantDisplayName(pq.specSizeText(),
                        importCache.specification==null?materialName:variantRequest.getStructureLabel());
                    variantRequest.setDisplayName(variantLabel);
                    variantRequest.setSizeCode(pq.rowSizeCode());
                    variantRequest.setSizeText(pq.specSizeText());
                    variantRequest.setDimensions(pq.specDimensionsJson());
                    variantRequest.setColorCode(pq.rowColorCode());
                    variantRequest.setColorText(baseRow.getColorText());
                    variantRequest.setMaterialCode(materialCode);
                    variantRequest.setMaterialText(materialText);
                    variantRequest.setReferencePriceBand(resolvePriceBand(price));
                    variantRequest.setProductLevel(rskuProductLevel);
                    variantRequest.setQuantity(baseRow.getQuantity());
                    // 新建 RSPU 首次建档走录入旁路（跳过 assertCanAccessRspu）；
                    // 更新已有 RSPU 的行不旁路，保留原数据权限校验
                    var variantResponse = createdNewRspu
                        ? rspuVariantService.createVariantForEntry(rspuId, variantRequest)
                        : rspuVariantService.createVariant(rspuId, variantRequest);
                    if (variantResponse == null || !StringUtils.hasText(variantResponse.getVariantId())) {
                        log.warn("为价格列创建变体失败，header={}", priceColumn.getHeader());
                        rowIssues.add("创建变体失败: " + priceColumn.getHeader());
                        continue;
                    }
                    variantId = variantResponse.getVariantId();
                    cacheCreatedVariant(importCache, rspuId, variantId, variantRequest);
                }
                if (variantId!=null && importCache.specification!=null) importCache.entryVariants.add(variantId);
                if (firstVariantId == null) {
                    firstVariantId = variantId;
                }
                variantCount++;

                // 创建/更新 RSKU：按 (rspuId, variantId, factoryCode) upsert——
                // 重复导入（updateIfExists）或同组模块行重复报价时更新价格而非撞唯一索引（P1-2）
                if (factoryCode != null) {
                    RskuCreateRequest rskuRequest = new RskuCreateRequest();
                    rskuRequest.setRspuId(rspuId);
                    rskuRequest.setVariantId(variantId);
                    rskuRequest.setFactoryCode(factoryCode);
                    rskuRequest.setFactoryPrice(price);
                    rskuRequest.setTaxIncluded(true);
                    rskuRequest.setMaterialCode(materialCode);
                    rskuRequest.setMaterialDescription(materialName);
                    if (importCache.specification!=null) {
                        String grade=StringUtils.hasText(materialName)?materialName.strip():null;
                        if (grade!=null && grade.length()>128) throw new BusinessException("报价档名过长，请精简");
                        rskuRequest.setSupplierMaterialGradeText(grade);
                        String key=variantId+"|"+SupplierConfigurationKeys.of(null,grade);
                        BigDecimal prior=importCache.entryPrices.putIfAbsent(key,price);
                        if (prior!=null) {
                            if (prior.compareTo(price)!=0) throw new BusinessException("同一规格和档位存在不同报价，请核对材质或独立配置");
                            rskuIds.add(importCache.entrySupply.get(key));
                            continue;
                        }
                        importCache.currentKey=key;
                    }
                    rskuRequest.setLeadTimeDays(leadTimeDays);
                    rskuRequest.setMoq(moq);
                    rskuRequest.setShippingFrom(shippingFrom);
                    rskuRequest.setShippingWarehouseId(shippingWarehouseId);
                    rskuRequest.setProductLevel(rskuProductLevel);
                    if (importPolicy != null) {
                        // governed 链路（§47.1.5）：报价写库按物化 Policy 的日期/同值条件表决策
                        rskuRequest.setQuotePolicy(importPolicy.quotePolicy());
                        rskuRequest.setQuoteOverrideReason(importPolicy.overrideReason());
                        rskuRequest.setQuotePolicyNotes(quotePolicyNotes);
                    }
                    try {
                        String rskuId = rskuService.upsertRsku(rskuRequest);
                        if (importCache.specification!=null) {
                            if (rskuId==null) throw new BusinessException("报价未能写入");
                            importCache.entrySupply.put(importCache.currentKey,rskuId);
                        }
                        if (StringUtils.hasText(rskuId)) {
                            rskuIds.add(rskuId);
                        }
                    } catch (BusinessException e) {
                        // upsertRsku 已配置 noRollbackFor = BusinessException，
                        // 捕获业务异常后仅跳过当前价格列，不影响同一行其他价格列/变体提交
                        rethrowIfTransactionPoisoned(e);
                        if (importPolicy != null && e.getMessage() != null
                            && e.getMessage().startsWith("QUOTE_")) {
                            // §47.1.5 Quote Policy 冲突（条件表判定）：报价被拒，计 quoteRejectedCount，
                            // 不升级为行失败——变体/RSKU 身份与其他字段写入照常提交
                            quoteRejectedCount++;
                            rowIssues.add("报价策略拒绝: " + priceColumn.getHeader() + " - " + safeErrorMessage(e));
                        } else {
                            log.warn("为价格列创建/更新 RSKU 失败，header={}", priceColumn.getHeader(), e);
                            rowIssues.add("工厂报价失败: " + priceColumn.getHeader() + " - " + safeErrorMessage(e));
                        }
                    }
                }
            }
        } else {
            // 没有价格列时创建变体（RSPU + 变体 + 图片，不建 RSKU）：
            // 识别到多尺寸规格时按尺寸各建一个变体，否则维持单默认变体
            for (SizeSpecParser.SizeSpec spec : specLoop) {
                String variantId = createVariantIfNeeded(rspuId, baseRow, dictCache, spec, defaultProductLevel,
                    importCache, createdNewRspu);
                if (variantId!=null && importCache.specification!=null) importCache.entryVariants.add(variantId);
                if (firstVariantId == null) {
                    firstVariantId = variantId;
                }
                if (variantId != null) {
                    variantCount++;
                }
            }
        }

        return new VariantRskuOutcome(firstVariantId, rskuIds, variantCount,
            quoteRejectedCount, List.copyOf(quotePolicyNotes), List.copyOf(materialNotes));
    }

    /** 变体显示名：尺寸+材质组合（"1.8m-真皮"），缺一则用有的部分，均无则为"默认变体"。 */
    private String buildVariantDisplayName(String sizeText, String materialName) {
        boolean hasSize = StringUtils.hasText(sizeText);
        boolean hasMaterial = StringUtils.hasText(materialName);
        if (hasSize && hasMaterial) {
            return sizeText.trim() + "-" + materialName.trim();
        }
        if (hasSize) {
            return sizeText.trim();
        }
        if (hasMaterial) {
            return materialName.trim();
        }
        return "默认变体";
    }

    /** 尺寸规格的结构化三维转 JSON（无结构化信息或序列化失败时返回 null）。 */
    private String toDimensionsJson(SizeSpecParser.SizeSpec spec) {
        if (spec == null || spec.dimensions() == null) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(spec.dimensions());
        } catch (Exception e) {
            log.warn("序列化变体 dimensions 失败", e);
            return null;
        }
    }

    /**
     * 按"码或原文"组合查找已有变体（语义同 uk_variant_attrs 唯一索引与
     * RspuVariantService.assertNoDuplicateDimensions）：比较 COALESCE(code, text) 有效值。
     *
     * @param rspuId       RSPU ID
     * @param sizeCode     尺寸码（可空）
     * @param sizeText     尺寸原文（可空）
     * @param colorCode    颜色码（可空）
     * @param colorText    颜色原文（可空）
     * @param materialCode 材质码（可空）
     * @param materialText 材质原文（可空）
     * @param importCache  批次导入缓存（变体快照按 rspu_id 缓存，miss 时单查回填）
     * @return 已有变体 ID，不存在时为 null
     */
    private String findExistingVariantId(String rspuId, String sizeCode, String sizeText,
                                         String colorCode, String colorText,
                                         String materialCode, String materialText,
                                         BatchImportCache importCache) {
        String effSize = effectiveOf(sizeCode, sizeText);
        String effColor = effectiveOf(colorCode, colorText);
        String effMaterial = effectiveOf(materialCode, materialText);
        List<RspuVariant> existing = loadVariantsCached(rspuId, importCache);
        var shape = new RspuVariantCreateRequest();
        importCache.applyStructure(shape);
        return existing.stream()
            .filter(v -> com.rsdp.util.VariantKeys.sameStructure(v,shape.getVariantKind(),
                shape.getStructureLabel(),shape.getDirectionLabel()))
            .filter(v -> effSize.equals(effectiveOf(v.getSizeCode(), v.getSizeText()))
                && effColor.equals(effectiveOf(v.getColorCode(), v.getColorText()))
                && effMaterial.equals(effectiveOf(v.getMaterialCode(), v.getMaterialText())))
            .map(RspuVariant::getVariantId)
            .findFirst()
            .orElse(null);
    }

    /**
     * 按 RSPU 取变体快照：批次缓存命中直接用，miss 时单查回填（每个 RSPU 每批次最多一次查询，
     * 替代原实现每价格列 × 每尺寸规格一次的重复 selectList）。
     *
     * @param rspuId      RSPU ID
     * @param importCache 批次导入缓存
     * @return 变体快照（可变列表，同事务新建变体由 {@link #cacheCreatedVariant} 追加）
     */
    private List<RspuVariant> loadVariantsCached(String rspuId, BatchImportCache importCache) {
        importCache.touchedRspuIds.add(rspuId);
        return importCache.variantsByRspuId.computeIfAbsent(rspuId,
            id -> new ArrayList<>(rspuVariantMapper.selectList(new QueryWrapper<RspuVariant>().eq("rspu_id", id))));
    }

    /**
     * 把同事务内新建的变体追加进批次缓存（仅判重所需字段），保持与原实现
     * 「同事务 selectList 可查回本行先前插入」一致的可见性；行回滚时由
     * {@link BatchImportCache#rollbackRow()} 按 touchedRspuIds 逐出，不留幻影。
     *
     * @param importCache 批次导入缓存
     * @param rspuId      所属 RSPU
     * @param variantId   新建变体 ID
     * @param request     变体创建请求（判重字段来源）
     */
    private void cacheCreatedVariant(BatchImportCache importCache, String rspuId, String variantId,
                                     RspuVariantCreateRequest request) {
        RspuVariant variant = new RspuVariant();
        variant.setVariantId(variantId);
        variant.setVariantKind(request.getVariantKind());
        variant.setStructureLabel(request.getStructureLabel());
        variant.setDirectionLabel(request.getDirectionLabel());
        variant.setRspuId(rspuId);
        variant.setSizeCode(request.getSizeCode());
        variant.setSizeText(request.getSizeText());
        variant.setColorCode(request.getColorCode());
        variant.setColorText(request.getColorText());
        variant.setMaterialCode(request.getMaterialCode());
        variant.setMaterialText(request.getMaterialText());
        loadVariantsCached(rspuId, importCache).add(variant);
    }

    /** 有效判重值：码优先，无码取原文，均无则为空串（与唯一索引 COALESCE 语义一致）。 */
    private String effectiveOf(String code, String text) {
        if (StringUtils.hasText(code)) {
            return code.trim();
        }
        return StringUtils.hasText(text) ? text.trim() : "";
    }

    /**
     * 按源商品编码解析已有 RSPU 身份（§9 Phase 3：统一经
     * {@link SupplierIdentityResolutionService}，supplier_product_ref 优先，
     * legacy fallback 仅在工厂上下文可验证且该工厂下唯一无歧义时命中；
     * 无工厂上下文不猜测）。
     *
     * <p>批次缓存优先（含预加载命中与 negative cache）；miss 时保持原实现的实时单查并回填，
     * 不牺牲对并发导入新建数据的可见性。行内对缓存实体的修改（updateExistingRspu）若随
     * 事务回滚，由 {@link BatchImportCache#rollbackRow()} 逐出避免脏实体残留。</p>
     *
     * @param externalCode 源商品编码（供应商命名空间内）
     * @param request      导入请求（defaultFactoryCode 提供身份解析的工厂上下文）
     * @param importCache  批次导入缓存
     * @return 已有 RSPU，未命中或编码为空时为 null
     */
    private RspuMaster findRspuByIdentity(String externalCode, ExcelAiMappingRequest request,
                                          BatchImportCache importCache) {
        if (!StringUtils.hasText(externalCode)) {
            return null;
        }
        String key = externalCode.trim();
        importCache.touchedCodes.add(key);
        if (importCache.rspuByExternalCode.containsKey(key)) {
            return importCache.rspuByExternalCode.get(key);
        }
        String factoryCode = StringUtils.hasText(request.getDefaultFactoryCode())
            ? request.getDefaultFactoryCode().trim() : null;
        RspuMaster found = supplierIdentityResolutionService.resolve(factoryCode, null, key)
            .map(identity -> {
                RspuMaster product = rspuMapper.selectById(identity.getRspuId());
                if (product == null) {
                    supplierIdentityResolutionService.rejectRecycledProduct(identity);
                }
                return product;
            })
            .orElse(null);
        importCache.rspuByExternalCode.put(key, found);
        return found;
    }

    /**
     * updateIfExists=true 时复用已有 RSPU：以本行数据更新可变字段并记审计日志。
     *
     * <p>仅显式有值的字段才覆盖已有数据，空单元格不清空已有内容，
     * 与 {@link ProductImportService} 更新模式的「空单元格不覆盖」设计对齐。</p>
     *
     * @param rspu      已有 RSPU 实体
     * @param row       本行数据
     * @param dictCache 字典缓存
     * @param rowIssues 行级问题收集器（跨品类保护提示对用户可见）
     */
    private void updateExistingRspu(RspuMaster rspu, ProductImportRow row,
                                    Map<String, List<CategoryDict>> dictCache, List<String> rowIssues) {
        updateExistingRspu(rspu, row, dictCache, rowIssues, rspu.getManualOverrideFields());
    }

    /**
     * updateIfExists=true 时复用已有 RSPU：以本行数据更新可变字段并记审计日志。
     *
     * <p>仅显式有值的字段才覆盖已有数据，空单元格不清空已有内容，
     * 与 {@link ProductImportService} 更新模式的「空单元格不覆盖」设计对齐。</p>
     *
     * <p>manualCorrectionPolicy=preserve（§47.1.5 默认 / §34.1 P0-F 消费侧强制）：
     * {@code manualOverrideFields} 为同事务重读的权威标记，存在活跃人工修正标记的字段
     * （/productName、/description、/retailPrice 等）不被 Excel/AI 覆盖，跳过并记行级提示。</p>
     *
     * @param rspu                 已有 RSPU 实体
     * @param row                  本行数据
     * @param dictCache            字典缓存
     * @param rowIssues            行级问题收集器（跨品类保护/人工修正保留提示对用户可见）
     * @param manualOverrideFields 同事务重读的 manual_override_fields 权威 JSON（可空）
     */
    private void updateExistingRspu(RspuMaster rspu, ProductImportRow row,
                                    Map<String, List<CategoryDict>> dictCache, List<String> rowIssues,
                                    String manualOverrideFields) {
        RspuMaster oldSnapshot = snapshotRspu(rspu);
        // §34.1：活跃人工修正标记字段不被 Excel/AI 覆盖（manualCorrectionPolicy=preserve）
        java.util.Set<String> preserved = new java.util.HashSet<>(
            com.rsdp.util.ManualOverrideFields.activePointers(manualOverrideFields));
        // 品名取值与 createRspu 一致：productName 优先，缺失时回退变体显示名
        String productName = StringUtils.hasText(row.getProductName())
            ? row.getProductName()
            : row.getVariantDisplayName();
        if (StringUtils.hasText(productName)) {
            if (preserved.contains("/productName")) {
                rowIssues.add("品名存在活跃人工修正标记，已保留人工值（manualCorrectionPolicy=preserve）");
            } else {
                rspu.setProductName(productName.trim());
            }
        }
        // 描述只补空缺：人工已填的内容不被 Excel 导入覆盖
        if (!StringUtils.hasText(rspu.getDescription()) && StringUtils.hasText(row.getDescription())
            && !preserved.contains("/description")) {
            rspu.setDescription(row.getDescription().trim());
        }
        // 跨品类保护（§21.1）：更新模式命中已有 RSPU 时品类不更新——已有品类可能经过人工治理，
        // 导入链路（AI/批量操作）不应静默把 RSPU 改到其他品类；不一致保留原品类并记行级提示，
        // 真正改品类走产品管理。已有品类为空时才补填。
        String rowCategoryCode = row.getCategoryCode().trim().toUpperCase();
        if (!StringUtils.hasText(rspu.getCategoryCode())) {
            rspu.setCategoryCode(rowCategoryCode);
            rspu.setCategoryPath(CategoryPaths.resolve(rowCategoryCode));
        } else if (!rspu.getCategoryCode().equalsIgnoreCase(rowCategoryCode)) {
            rowIssues.add("品类与已有商品不一致（已有：" + rspu.getCategoryCode()
                + "，本次：" + rowCategoryCode + "），已保留原品类");
        }
        String primaryStyleName = splitCsv(row.getPositioningLabel()).stream().findFirst().orElse(null);
        if (StringUtils.hasText(primaryStyleName) && !preserved.contains("/positioningLabel")) {
            rspu.setPositioningLabel(matchPositioning(row, primaryStyleName, dictCache));
        }
        if (StringUtils.hasText(row.getColorPrimaryName()) && !preserved.contains("/colorPrimaryName")) {
            rspu.setColorPrimaryName(trim(row.getColorPrimaryName()));
        }
        if (StringUtils.hasText(row.getMaterialTags()) && !preserved.contains("/materialTags")) {
            rspu.setMaterialTags(toJson(splitCsv(row.getMaterialTags())));
        }
        if (StringUtils.hasText(row.getSceneTags()) && !preserved.contains("/sceneTags")) {
            rspu.setSceneTags(toJson(splitCsv(row.getSceneTags())));
        }
        boolean importTags = StringUtils.hasText(row.getSixDimTags()) && !preserved.contains("/sixDimTags");
        boolean assignedType = false;
        if (StringUtils.hasText(row.getProductTypeCode()) && rowCategoryCode.equalsIgnoreCase(rspu.getCategoryCode())) {
            String type = productTypes.resolveImportCode(rspu.getCategoryCode(), row.getProductTypeCode());
            if (!StringUtils.hasText(rspu.getProductTypeCode()) && !preserved.contains("/productTypeCode")) {
                rspu.setProductTypeCode(type);
                assignedType = true;
            } else if (!type.equals(rspu.getProductTypeCode())) {
                rowIssues.add("二级品类与已有商品或人工标记不一致，保留原分类及六维标签");
                importTags = false;
            }
        }
        if (importTags && rowCategoryCode.equalsIgnoreCase(rspu.getCategoryCode())) {
            applyImportedSixDim(rspu, row, assignedType);
        } else if (assignedType) {
            // Validate the retained tags under the new scope without rewriting a protected field.
            normalizeImportedSixDim(rspu, rspu.getSixDimTags(), true);
            row.setSixDimWarning(sixDimSelectionService.reviewWarning(rspu));
        }
        if (StringUtils.hasText(row.getReferencePriceBand()) && !preserved.contains("/referencePriceBand")) {
            rspu.setReferencePriceBand(row.getReferencePriceBand().trim().toLowerCase());
        }
        if (StringUtils.hasText(row.getProductLevel()) && !preserved.contains("/productLevel")) {
            rspu.setProductLevel(normalizeDictCode(row.getProductLevel(), dictCache.get("factory_level")));
        }
        if (row.getWarrantyYears() != null && !preserved.contains("/warrantyYears")) {
            rspu.setWarrantyYears(row.getWarrantyYears());
        }
        if (StringUtils.hasText(row.getKeySpecs()) && !preserved.contains("/keySpecs")) {
            rspu.setKeySpecs(trim(row.getKeySpecs()));
        }
        rspu.setUpdatedAt(LocalDateTime.now());
        rspuMapper.updateById(rspu);
        auditLogService.logUpdate("rspu_master", rspu.getRspuId(), oldSnapshot, rspu,
            SecurityOperatorContext.currentUsername());
    }

    /**
     * 非平台身份（FACTORY_LIST 等）命中本厂已报价的共管 RSPU 时的「仅补空缺」更新：
     * 只填 RSPU 上为空的字段，已有值一律不覆盖；categoryCode/categoryPath 属分类主数据，
     * 非平台身份下即使本行有值也不允许修改。
     *
     * @param rspu      已有 RSPU 实体
     * @param row       本行数据
     * @param dictCache 字典缓存
     */
    private void fillExistingRspuGaps(RspuMaster rspu, ProductImportRow row,
                                      Map<String, List<CategoryDict>> dictCache) {
        RspuMaster oldSnapshot = snapshotRspu(rspu);
        // 品名取值与 createRspu 一致：productName 优先，缺失时回退变体显示名
        String productName = StringUtils.hasText(row.getProductName())
            ? row.getProductName()
            : row.getVariantDisplayName();
        if (!StringUtils.hasText(rspu.getProductName()) && StringUtils.hasText(productName)) {
            rspu.setProductName(productName.trim());
        }
        if (!StringUtils.hasText(rspu.getDescription()) && StringUtils.hasText(row.getDescription())) {
            rspu.setDescription(row.getDescription().trim());
        }
        // categoryCode / categoryPath 不补不改：分类属共享主数据，非平台身份无权变更
        String primaryStyleName = splitCsv(row.getPositioningLabel()).stream().findFirst().orElse(null);
        if (!StringUtils.hasText(rspu.getPositioningLabel()) && StringUtils.hasText(primaryStyleName)) {
            rspu.setPositioningLabel(matchPositioning(row, primaryStyleName, dictCache));
        }
        if (!StringUtils.hasText(rspu.getColorPrimaryName()) && StringUtils.hasText(row.getColorPrimaryName())) {
            rspu.setColorPrimaryName(trim(row.getColorPrimaryName()));
        }
        if (!StringUtils.hasText(rspu.getMaterialTags()) && StringUtils.hasText(row.getMaterialTags())) {
            rspu.setMaterialTags(toJson(splitCsv(row.getMaterialTags())));
        }
        if (!StringUtils.hasText(rspu.getSceneTags()) && StringUtils.hasText(row.getSceneTags())) {
            rspu.setSceneTags(toJson(splitCsv(row.getSceneTags())));
        }
        if (!StringUtils.hasText(rspu.getSixDimTags()) && StringUtils.hasText(row.getSixDimTags())
                && !com.rsdp.util.ManualOverrideFields.isActive(rspu.getManualOverrideFields(), "/sixDimTags")) {
            if (StringUtils.hasText(row.getProductTypeCode())
                    && !productTypes.resolveImportCode(rspu.getCategoryCode(), row.getProductTypeCode()).equals(rspu.getProductTypeCode())) {
                throw new BusinessException("二级品类与已有商品不一致，请在商品管理中确认分类后再导入六维标签");
            }
            applyImportedSixDim(rspu, row, false);
        }
        if (!StringUtils.hasText(rspu.getReferencePriceBand()) && StringUtils.hasText(row.getReferencePriceBand())) {
            rspu.setReferencePriceBand(row.getReferencePriceBand().trim().toLowerCase());
        }
        if (!StringUtils.hasText(rspu.getProductLevel()) && StringUtils.hasText(row.getProductLevel())) {
            rspu.setProductLevel(normalizeDictCode(row.getProductLevel(), dictCache.get("factory_level")));
        }
        if (rspu.getWarrantyYears() == null && row.getWarrantyYears() != null) {
            rspu.setWarrantyYears(row.getWarrantyYears());
        }
        if (!StringUtils.hasText(rspu.getKeySpecs()) && StringUtils.hasText(row.getKeySpecs())) {
            rspu.setKeySpecs(trim(row.getKeySpecs()));
        }
        rspu.setUpdatedAt(LocalDateTime.now());
        rspuMapper.updateById(rspu);
        auditLogService.logUpdate("rspu_master", rspu.getRspuId(), oldSnapshot, rspu,
            SecurityOperatorContext.currentUsername());
    }

    /**
     * 生成 RSPU 更新前快照（用于审计日志）。
     * 实体中 JSONB 字段以 String + @JsonRawValue 存储，无法做 Jackson 序列化/反序列化往返，
     * 因此使用浅拷贝（字段均为不可变类型 String/Integer/LocalDateTime 等，浅拷贝即安全）。
     */
    private RspuMaster snapshotRspu(RspuMaster source) {
        if (source == null) {
            return null;
        }
        RspuMaster snapshot = new RspuMaster();
        BeanUtils.copyProperties(source, snapshot);
        return snapshot;
    }

    private void createRspuFactoryMapping(String rspuId, String factoryCode, String shippingWarehouseId,
                                          Integer moq, Integer baseLeadTimeDays, Long importRowId,
                                          boolean createdNewRspu) {
        try {
            RspuFactoryMappingRequest mappingRequest = new RspuFactoryMappingRequest();
            mappingRequest.setRspuId(rspuId);
            mappingRequest.setFactoryCode(factoryCode);
            mappingRequest.setIsPrimary(true);
            mappingRequest.setShippingWarehouseId(shippingWarehouseId);
            mappingRequest.setMoq(moq);
            mappingRequest.setBaseLeadTimeDays(baseLeadTimeDays);
            mappingRequest.setStatus("active");
            // 新建 RSPU 首次建档走录入旁路（跳过 assertCanAccessRspu，该校验依赖已存在的
            // 本厂 RSKU，对刚创建的新 RSPU 必然误伤）；更新已有 RSPU 的行不旁路
            if (createdNewRspu) {
                rspuFactoryMappingService.saveMappingForEntry(mappingRequest);
            } else {
                rspuFactoryMappingService.saveMapping(mappingRequest);
            }
        } catch (BusinessException e) {
            // 已存在则不报错
            rethrowIfTransactionPoisoned(e);
            if (!e.getMessage().contains("已关联此工厂")) {
                log.warn("创建 RSPU-工厂映射失败，rspuId={}, factoryCode={}", rspuId, factoryCode, e);
            }
        }
    }

    /**
     * 事务污染防御：行事务内捕获业务异常继续执行前，若当前事务已被内层代理标记
     * rollback-only（内层 @Transactional 漏配 noRollbackFor），直接以真实原因重抛，
     * 让整行按真实错误失败回滚，避免 commit 时才抛出掩盖根因的 UnexpectedRollbackException。
     *
     * <p>注意：行事务是 PlatformTransactionManager 编程式事务，{@link TransactionAspectSupport
     * #currentTransactionStatus()} 仅对 AOP 代理事务有效，编程式事务下会抛
     * NoTransactionException——此时无法探测污染，直接跳过（根因修复依赖内层方法
     * 正确配置 noRollbackFor）。</p>
     *
     * @param e 被捕获的业务异常
     */
    private void rethrowIfTransactionPoisoned(BusinessException e) {
        try {
            if (TransactionAspectSupport.currentTransactionStatus().isRollbackOnly()) {
                log.error("行事务已被内层异常标记 rollback-only，以真实原因失败: {}", e.getMessage());
                throw e;
            }
        } catch (NoTransactionException ignored) {
            // 编程式事务无 AOP 事务上下文，跳过污染检查
        }
    }

    private Integer calculateLeadTime(String factoryCode, String categoryCode, String materialGradeCode,
                                      Integer defaultLeadTimeDays, BatchImportCache importCache) {
        if (factoryCode == null) {
            return defaultLeadTimeDays;
        }
        Integer ruleDays = factoryLeadTimeRuleService.calculateLeadTime(importCache.leadTimeRules, categoryCode,
            materialGradeCode, "standard", 1);
        return ruleDays != null ? ruleDays : defaultLeadTimeDays;
    }

    /**
     * 解析价格列材质等级码（4.4：硬编码 switch 迁入字典体系——
     * 别名快照 → material_grade 字典（码忽略大小写/名），未命中返回 null。
     * 既有 9 个中文名与字典 dict_name 一致故行为不变；新增字典项/别名自动生效）。
     *
     * @param materialName   价格列材质名原文
     * @param materialGrades material_grade 字典（批次预载）
     * @param importCache    批次导入缓存（别名内存快照）
     * @return 材质等级码；未命中返回 null
     */
    private String resolveMaterialGradeCode(String materialName, List<CategoryDict> materialGrades,
                                            BatchImportCache importCache) {
        if (!StringUtils.hasText(materialName) || materialGrades == null) {
            return null;
        }
        String trimmed = materialName.trim();
        String byAlias = importCache.resolveAlias("material_grade", trimmed);
        if (StringUtils.hasText(byAlias)) {
            return byAlias;
        }
        for (CategoryDict dict : materialGrades) {
            if (trimmed.equals(dict.getDictName()) || trimmed.equalsIgnoreCase(dict.getDictCode())) {
                return dict.getDictCode();
            }
        }
        return null;
    }

    /**
     * 解析价格文本。支持多行单元格（如「4700\n特惠价」「3000\n元/平方」）——
     * 取首行并提取第一个数字；首行无数字（如纯备注「元/平方」）返回 null。
     */
    private BigDecimal parsePrice(String text) {
        if (!StringUtils.hasText(text)) {
            return null;
        }
        String firstLine = text.split("\\R")[0]
            .replace(",", "")
            .replace("¥", "")
            .replace("$", "")
            .replace("￥", "")
            .trim();
        java.util.regex.Matcher matcher = java.util.regex.Pattern.compile("\\d+(?:\\.\\d+)?").matcher(firstLine);
        if (!matcher.find()) {
            return null;
        }
        try {
            return new BigDecimal(matcher.group());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private String resolveMaterialCode(String materialName, List<CategoryDict> materials,
                                       BatchImportCache importCache) {
        if (!StringUtils.hasText(materialName) || materials == null) {
            return null;
        }
        String byAlias = importCache.resolveAlias("material", materialName.trim());
        if (StringUtils.hasText(byAlias)) {
            return byAlias;
        }
        for (CategoryDict dict : materials) {
            if (materialName.equals(dict.getDictName()) || materialName.equals(dict.getDictCode())) {
                return dict.getDictCode();
            }
        }
        return null;
    }

    /**
     * 价格列材质未识别时的行级回退：行级材质码（prepareRow 已完成别名→字典归一）优先，
     * 其次取行材质标签首值经同一材质字典缓存归一（resolveMaterialCode 复用）。
     *
     * @param row         产品导入行
     * @param materials   材质字典缓存（与价格列解析共用）
     * @param importCache 批次导入缓存（别名内存快照）
     * @return 回退材质码；行级亦无可用材质时返回 null
     */
    private String resolveRowLevelMaterialCode(ProductImportRow row, List<CategoryDict> materials,
                                               BatchImportCache importCache) {
        if (StringUtils.hasText(row.getMaterialCode())) {
            return row.getMaterialCode();
        }
        String firstTag = splitCsv(row.getMaterialTags()).stream().findFirst().orElse(null);
        return resolveMaterialCode(firstTag, materials, importCache);
    }

    private String resolvePriceBand(BigDecimal price) {
        // 阈值口径收敛 PriceBands（严格小于，与 RSKU 两处一致）
        return PriceBands.of(price);
    }

    private String buildDefaultVariantName(ProductImportRow row) {
        List<String> parts = new ArrayList<>();
        if (StringUtils.hasText(row.getSizeCode())) {
            parts.add(row.getSizeCode());
        }
        if (StringUtils.hasText(row.getColorCode())) {
            parts.add(row.getColorCode());
        }
        if (StringUtils.hasText(row.getMaterialCode())) {
            parts.add(row.getMaterialCode());
        }
        return parts.isEmpty() ? "默认变体" : String.join("-", parts);
    }

    /**
     * 重建 rspu_style / rspu_scene 关联。
     *
     * <p>场景侧（2.7）：逐值归一（别名 → 字典码 → 字典名），未命中 scene 字典的值
     * <strong>不插入</strong>（rspu_scene 有到 category_dict 的复合外键，插脏值会 FK 违例
     * 导致整行回滚），采集到 dict_unresolved_value 并记 rowIssue，不阻断建档；
     * 归一后按码去重。风格侧处理保持不变。</p>
     */
    private void saveStylesAndScenes(String rspuId, ProductImportRow row,
                                     Map<String, List<CategoryDict>> dictCache, List<String> rowIssues,
                                     BatchImportCache importCache) {
        // 风格支持多值（「中古风,奶油风」「中古风/奶油风」等写法）：
        // 第一个值为主风格，其余为辅风格，均可被风格筛选命中
        List<RspuStyle> styleRows = new ArrayList<>();
        List<String> styleNames = splitCsv(row.getPositioningLabel());
        java.util.Set<String> seenStyleCodes = new java.util.HashSet<>();
        boolean firstStyle = true;
        for (String styleName : styleNames) {
            String styleCode = DictNormalizes.normalizeOrNull(styleName, dictCache.get("style"));
            if (styleCode == null || !seenStyleCodes.add(styleCode)) {
                continue;
            }
            RspuStyle style = new RspuStyle();
            style.setRspuId(rspuId);
            style.setDictType("style");
            style.setStyleCode(styleCode);
            style.setIsPrimary(firstStyle);
            style.setCreatedAt(LocalDateTime.now());
            styleRows.add(style);
            firstStyle = false;
        }
        associationHelper.replaceStyles(rspuId, styleRows, null, false);

        List<RspuScene> sceneRows = new ArrayList<>();
        List<String> sceneCodes = splitCsv(row.getSceneTags());
        java.util.Set<String> seenSceneCodes = new java.util.HashSet<>();
        for (String code : sceneCodes) {
            String sceneCode = normalizeDictCode("scene", code, dictCache.get("scene"), importCache);
            if (!StringUtils.hasText(sceneCode)) {
                continue;
            }
            if (!isValidDictCode(sceneCode, dictCache.get("scene"))) {
                // 未归一的场景值不插 rspu_scene（防复合 FK 违例行回滚），采集待治理 + 行级提示（2.7）
                String trimmed = code.trim();
                log.warn("导入场景标签未命中 scene 字典，跳过 rspu_scene 写入，rspuId={}, value={}", rspuId, trimmed);
                rowIssues.add("场景标签未识别: " + trimmed + "，已跳过场景关联写入，待治理归一");
                // 3.4：批次聚合采集（此处为行事务内调用点，随行提交并入/回滚丢弃，对齐原同事务语义）
                importCache.recordUnresolved("scene", trimmed, null, true);
                continue;
            }
            if (!seenSceneCodes.add(sceneCode)) {
                continue;
            }
            RspuScene scene = new RspuScene();
            scene.setRspuId(rspuId);
            scene.setDictType("scene");
            scene.setSceneCode(sceneCode);
            scene.setCreatedAt(LocalDateTime.now());
            sceneRows.add(scene);
        }
        associationHelper.replaceScenes(rspuId, sceneRows, null, false);
    }

    /**
     * 将下载的图片写入对象存储（事务外调用）。
     *
     * <p>MinIO 不参与 DB 事务，必须先于行事务执行；存储失败的图片记入 rowIssues
     * （用户可在批次失败明细中看到），不再静默降级。</p>
     *
     * @param images    已下载的图片
     * @param rowIssues 行级问题收集器
     * @return 存储成功的图片列表
     */
    private List<StoredImage> storeImages(List<DownloadedImage> images, List<String> rowIssues) {
        if (images == null || images.isEmpty()) {
            return List.of();
        }
        List<StoredImage> stored = new ArrayList<>();
        for (DownloadedImage downloaded : images) {
            String imageId = IdGenerator.imageId();
            String extension = resolveExtension(downloaded.contentType());
            String objectKey = "images/" + imageId + "." + extension;
            try {
                storageService.store(new ByteArrayInputStream(downloaded.bytes()), objectKey,
                    downloaded.bytes().length, downloaded.contentType());
            } catch (IOException e) {
                log.error("存储图片失败，imageId={}, source={}", imageId, downloaded.source(), e);
                rowIssues.add("图片存储失败: " + downloaded.source());
                continue;
            }
            int[] dims = ImageDimensions.read(downloaded.bytes());
            stored.add(new StoredImage(imageId, objectKey, extension, downloaded.contentType(),
                downloaded.bytes().length, downloaded.primary(), downloaded.variantLevel(), downloaded.contentHash(),
                dims != null ? dims[0] : null, dims != null ? dims[1] : null));
        }
        return stored;
    }

    /**
     * 登记已存储图片的 image_assets 元数据（事务内调用，纯数据库写入）。
     *
     * @param rspuId        所属 RSPU
     * @param variantId     所属变体（可为 null）
     * @param images        已存储的图片列表
     * @param allowPrimary  是否允许产生主图；false 时全部登记为详情图
     *                      （同产品模块行的规格图不应覆盖组主图）
     * @param strictPrimary 严格主图模式（表格有明确图片列时启用）：
     *                      true 时只有标记为 primary 的图（产品图样列的图）才能成为主图，
     *                      规格模块示例图等不再兜底升主图，行内无产品图样图则该产品无主图；
     *                      false 时保持旧行为（无 primary 标记则首图升主图）
     * @param importCache   批次导入缓存（查重快照按 rspu_id 缓存，miss 时单查回填）
     * @return 登记结果：主图 objectKey + 本次是否新登记了主图；未登记任何图片时为 null
     */
    private ImageRegistration registerImages(String rspuId, String variantId, List<StoredImage> images,
                                             boolean allowPrimary, boolean strictPrimary,
                                             BatchImportCache importCache) {
        if (images == null || images.isEmpty()) {
            return null;
        }
        // 跨导入查重（V31 content_hash）：同 RSPU 已登记同内容图片时跳过重复登记——
        // 重复/更新导入、跨行锚定组合图分发不再产生图片副本；
        // 库中已有主图时本轮不再设新主图（防多主图并存），主图 objectKey 直接复用库中值。
        // 快照按 rspu_id 进批次缓存：原实现每次调用都 selectList，同一产品组的模块行
        // 会重复查同一 RSPU 的全部图片；本行新登记图片追加回缓存，保证同行第二次调用
        // （变体图）与后续同组行可见，对齐原"同事务/已提交 re-select"语义
        importCache.touchedRspuIds.add(rspuId);
        List<ImageAssets> existingImages = importCache.imagesByRspuId.computeIfAbsent(rspuId,
            id -> new ArrayList<>(imageAssetsMapper.selectList(
                new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<ImageAssets>()
                    .eq("rspu_id", id))));
        Map<String, ImageAssets> existingByHash = new HashMap<>();
        String existingPrimaryKey = null;
        for (ImageAssets existing : existingImages) {
            if (StringUtils.hasText(existing.getContentHash())) {
                existingByHash.putIfAbsent(existing.getContentHash(), existing);
            }
            if (Boolean.TRUE.equals(existing.getPrimary()) && existingPrimaryKey == null) {
                existingPrimaryKey = existing.getStoragePath();
            }
        }

        String primaryObjectKey = existingPrimaryKey;
        // 本行是否新登记了主图：库中已有主图（existingPrimaryKey 复用）不算，
        // 供调用方区分「本行新主图入库」与「库中已有主图」，避免重导入重复创建 AI 识别任务（0.2 修复）
        boolean newPrimaryRegistered = false;
        boolean hasPrimary = images.stream().anyMatch(StoredImage::primary);
        List<ImageAssets> newAssets = new ArrayList<>();
        for (int i = 0; i < images.size(); i++) {
            StoredImage stored = images.get(i);
            if (StringUtils.hasText(stored.contentHash()) && existingByHash.containsKey(stored.contentHash())) {
                continue;
            }
            boolean isPrimary = allowPrimary && primaryObjectKey == null
                && (stored.primary() || (!strictPrimary && !hasPrimary && i == 0));
            ImageAssets imageAsset = new ImageAssets();
            imageAsset.setImageId(stored.imageId());
            imageAsset.setRspuId(rspuId);
            imageAsset.setVariantId(variantId);
            imageAsset.setImageType(isPrimary ? "white_bg" : "detail");
            imageAsset.setStoragePath(stored.objectKey());
            imageAsset.setPrimary(isPrimary);
            imageAsset.setAiProcessed(false);
            imageAsset.setFileSize(stored.size());
            imageAsset.setFormat(stored.extension());
            // 内容哈希落库（V31）：StoredImage.contentHash 为组内去重时已算好的 SHA-256
            imageAsset.setContentHash(stored.contentHash());
            imageAsset.setWidth(stored.width());
            imageAsset.setHeight(stored.height());
            imageAsset.setUploadedBy(SecurityOperatorContext.currentUsername());
            imageAsset.setCreatedAt(LocalDateTime.now());
            newAssets.add(imageAsset);
            if (StringUtils.hasText(stored.contentHash())) {
                existingByHash.put(stored.contentHash(), imageAsset);
            }

            if (isPrimary) {
                primaryObjectKey = stored.objectKey();
                newPrimaryRegistered = true;
            }
        }
        if (!newAssets.isEmpty()) {
            // 批量插入（ImageAssetsMapper.insertBatch，与 ProductService 录入路径同一惯例）；
            // 审计保持逐条：审计粒度为每个新建实体一条 audit_log，且 AuditLogService 经
            // AuditLogWriter 异步落库，不占用导入线程的数据库往返
            imageAssetsMapper.insertBatch(newAssets);
            for (ImageAssets imageAsset : newAssets) {
                auditLogService.logCreate("image_assets", imageAsset.getImageId(), imageAsset,
                    SecurityOperatorContext.currentUsername());
            }
            existingImages.addAll(newAssets);
        }
        return new ImageRegistration(primaryObjectKey, newPrimaryRegistered);
    }

    private String createAsyncTask(String rspuId, String primaryObjectKey, String originalFilename, int rowIndex) {
        String taskId = IdGenerator.taskId();
        String imageId = primaryObjectKey.substring(primaryObjectKey.lastIndexOf('/') + 1, primaryObjectKey.lastIndexOf('.'));
        AsyncTask task = new AsyncTask();
        task.setTaskId(taskId);
        task.setTaskType("product_entry");
        task.setStatus("pending");
        task.setProgress(0);
        try {
            task.setInputData(objectMapper.writeValueAsString(Map.of(
                "rspuId", rspuId,
                "imageId", imageId,
                "objectKey", primaryObjectKey,
                // originalFilename 存真实文件名（A11）；文件名不可得时用行号占位，objectKey 已有独立字段
                "originalFilename", StringUtils.hasText(originalFilename)
                    ? originalFilename : "excel-import-第" + rowIndex + "行",
                // Excel 导入图片为表格内嵌/链接直接提取的成品图，不做 AI 主体裁剪
                "source", "excel_import"
            )));
        } catch (Exception e) {
            log.warn("序列化任务输入失败", e);
        }
        task.setCreatedAt(LocalDateTime.now());
        asyncTaskMapper.insert(task);

        triggerAsyncProcess(taskId, rspuId, imageId, primaryObjectKey);
        return taskId;
    }

    private void triggerAsyncProcess(String taskId, String rspuId, String imageId, String objectKey) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    dispatchSafely(taskId, rspuId, imageId, objectKey);
                }
            });
        } else {
            dispatchSafely(taskId, rspuId, imageId, objectKey);
        }
    }

    /**
     * 投递异步任务。线程池队列满（AbortPolicy）时把任务立即标记为 failed，
     * 避免任务永远停留在 pending（收割器 10 分钟兜底前的即时反馈）。
     */
    private void dispatchSafely(String taskId, String rspuId, String imageId, String objectKey) {
        try {
            asyncTaskProcessor.processProductEntry(taskId, rspuId, imageId, objectKey);
        } catch (org.springframework.core.task.TaskRejectedException e) {
            log.error("异步任务投递被拒绝（线程池已满），taskId={}", taskId, e);
            try {
                com.rsdp.entity.AsyncTask rejected = new com.rsdp.entity.AsyncTask();
                rejected.setTaskId(taskId);
                rejected.setStatus("failed");
                rejected.setProgress(100);
                rejected.setErrorMessage("系统繁忙，任务投递被拒绝，请稍后重试");
                rejected.setCompletedAt(LocalDateTime.now());
                asyncTaskMapper.updateById(rejected);
            } catch (Exception ex) {
                log.error("标记被拒绝任务失败，taskId={}", taskId, ex);
            }
        }
    }

    private void applyBatchFactoryInfo(ExcelImportBatch batch, ExcelAiMappingRequest request) {
        batch.setFactoryCode(request.getDefaultFactoryCode());
        batch.setShippingWarehouseId(request.getShippingWarehouseId());
        batch.setShippingFrom(request.getDefaultShippingFrom());
        batch.setDefaultLeadTimeDays(request.getDefaultLeadTimeDays());
        batch.setDefaultMoq(request.getDefaultMoq());
        batch.setCategoryHint(request.getCategoryHint());
        batch.setImportNote(request.getImportNote());
    }

    /**
     * P0-F（§49.2.3）：done Attempt 的物化结果回写批次结果——计数与失败明细以
     * AttemptItem 终态聚合为准（含 Recovery 续跑前已提交组的计数）。
     */
    private void applyAttemptOutcomeToResult(ExcelImportAttempt doneAttempt, ExcelAiImportResult result) {
        try {
            JsonNode summary = objectMapper.readTree(doneAttempt.getResultSummary());
            result.setSuccessCount(summary.path("rowsSucceeded").asInt(result.getSuccessCount()));
            result.setFailedCount(summary.path("rowsFailed").asInt(result.getFailedCount()));
            result.setSkippedCount(summary.path("rowsSkipped").asInt(result.getSkippedCount()));
            // 失败明细（2026-11-05 修复空心成功）：行级问题（报价失败/图片尺寸被拒等
            // rowIssues，行号>0）与批次级问题（行号 0）全部保留，再并入 AttemptItem 聚合的
            // 行级失败（按 行号+原因 去重）；失败计数维持 Attempt 权威口径，不被问题明细撑大
            List<ExcelAiImportFailure> aggregated = new ArrayList<>(result.getFailures());
            Set<String> existingKeys = aggregated.stream()
                .map(f -> f.getRowIndex() + "|" + f.getReason())
                .collect(Collectors.toSet());
            for (ExcelAiImportFailure itemFailure : attemptService.aggregateItemFailures(doneAttempt.getAttemptId())) {
                String key = itemFailure.getRowIndex() + "|" + itemFailure.getReason();
                if (existingKeys.add(key)) {
                    aggregated.add(itemFailure);
                }
            }
            result.setFailures(aggregated);
        } catch (Exception e) {
            log.warn("应用 Attempt outcome 汇总失败（保留行级计数）: attemptId={}",
                doneAttempt.getAttemptId(), e);
        }
    }

    private void updateBatchResult(ExcelImportBatch batch, ExcelAiMappingRequest request, ExcelAiImportResult result) {
        applyBatchFactoryInfo(batch, request);
        batch.setStatus("done");
        batch.setSuccessCount(result.getSuccessCount());
        batch.setFailedCount(result.getFailedCount());
        batch.setProcessedAt(LocalDateTime.now());
        batch.setUpdatedAt(LocalDateTime.now());
        try {
            batch.setFailures(objectMapper.writeValueAsString(result.getFailures()));
        } catch (Exception e) {
            log.warn("序列化失败明细失败，batchId={}", batch.getBatchId(), e);
        }
        batchMapper.updateById(batch);
    }

    private String resolveExtension(String contentType) {
        if (contentType == null) {
            return "jpg";
        }
        return switch (contentType.toLowerCase()) {
            case "image/png" -> "png";
            case "image/gif" -> "gif";
            case "image/webp" -> "webp";
            case "image/bmp" -> "bmp";
            default -> "jpg";
        };
    }

    private List<String> splitCsv(String value) {
        List<String> result = new ArrayList<>();
        if (!StringUtils.hasText(value)) {
            return result;
        }
        for (String part : value.split("[，,/、／]")) {
            if (StringUtils.hasText(part)) {
                result.add(part.trim());
            }
        }
        return result;
    }

    private String toJson(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            log.warn("JSON 序列化失败", e);
            return "[]";
        }
    }

    private void applyImportedSixDim(RspuMaster rspu, ProductImportRow row, boolean typeChanged) {
        rspu.setSixDimTags(normalizeImportedSixDim(rspu, row.getSixDimTags(), typeChanged));
        if (StringUtils.hasText(rspu.getSixDimTags())) {
            row.setSixDimWarning(sixDimSelectionService.reviewWarning(rspu));
        }
    }

    private String normalizeImportedSixDim(RspuMaster rspu, String raw, boolean typeChanged) {
        if (!StringUtils.hasText(raw)) return null;
        try {
            return objectMapper.writeValueAsString(sixDimSelectionService.validate(rspu,
                com.rsdp.util.SixDimTags.parse(raw), typeChanged));
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new BusinessException("无法保存六维标签");
        }
    }

    private String trim(String value) {
        return value != null ? value.trim() : null;
    }

    /**
     * 异常文案兜底（A12）：message 为 null 时回退异常类名，避免 "系统异常: null" 这类不可读文案。
     *
     * @param e 异常
     * @return 用户可读的错误文案
     */
    private static String safeErrorMessage(Throwable e) {
        return e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
    }

    private static class AiMappingResult {
        boolean entry;
        String fileHash;
        List<IndexedRow> rawRows;
        String factory;
        Map<String, String> mapping;
        List<PriceColumnInfo> priceColumns = new ArrayList<>();
        String categoryGuess;
        String notes;
    }

    private record ProcessedMapping(Map<String, String> mapping, List<PriceColumnInfo> priceColumns) {
    }

    /**
     * 图片登记结果：主图 objectKey + 本次调用是否新登记了主图
     * （库中已有主图复用时 newPrimaryRegistered=false，用于决定是否触发 AI 识别任务）。
     */
    private record ImageRegistration(String primaryObjectKey, boolean newPrimaryRegistered) {
    }

    private record RowResult(String rspuId, String variantId, List<String> rskuIds,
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
     * 变体 + RSKU 创建结果：首个变体 ID + 实际创建成功的 RSKU ID 列表 +
     * P0-F Attempt 计数（报价被拒绝数与 Policy 决策说明）。
     */
    private record VariantRskuOutcome(String firstVariantId, List<String> rskuIds,
                                      int variantCount,
                                      int quoteRejectedCount, List<String> quotePolicyNotes, List<String> materialNotes) {
    }

    /**
     * §38.1 聚合前的待落库 Quote 候选：携带落库所需全部上下文（列/规格/价格/材质/交期/
     * 变体身份）与聚合键材料（variantKey / targetRskuKey / quoteKey / 比较材料 / 源坐标）。
     * targetRskuKey 为 null 表示本行未指定工厂、不建 RSKU，候选不参与 Quote 聚合。
     */
    private record PendingQuote(PriceColumnInfo priceColumn, SizeSpecParser.SizeSpec spec, BigDecimal price,
                                String materialName, String materialCode, String materialText,
                                Integer leadTimeDays, String rowSizeCode, String rowColorCode,
                                String specSizeText, String specDimensionsJson,
                                String variantKey, String targetRskuKey, String quoteKey,
                                QuoteTargetAggregator.QuoteComparisonMaterial comparisonMaterial,
                                String sourceRef) {
    }

    /**
     * P0-F Attempt 治理上下文（§48-§50，snapshot 路径）：Attempt + 物化 Policy +
     * 行 → Group 映射。
     */
    private record AttemptContext(ExcelImportAttempt attempt, String taskId,
                                  com.rsdp.supplychain.policy.ImportPolicy policy,
                                  Map<Integer, String> groupIdByRowIndex) {
    }

    /**
     * P0-F 行级 Attempt 上下文：当前行所属 AttemptItem 与组末行标记
     * （领域写入与 AttemptItem 终态同事务，§31/§50.2）。
     */
    private record AttemptRowContext(String attemptId, String groupId, ExcelImportAttemptItem item,
                                     boolean lastRowOfGroup,
                                     com.rsdp.supplychain.policy.ImportPolicy policy,
                                     String leaseOwner) {
    }

    /**
     * 统一执行输入（行准备结果）：最终参与导入的数据行、与行对齐的物理布局
     * （旧批次跳过行过滤后同步收缩；原始文件读取失败时为 null）及行物理行号解析器。
     * snapshot 路径与旧批次路径各自在 {@link #doConfirmImport} 入口构建，
     * 主流程只消费本模型，不再感知两套行来源。
     */
    private record RowPreparation(List<Map<String, String>> rows, PhysicalLayout physicalLayout,
                                  PhysicalRowIndexResolver rowIndexResolver) {

        /**
         * 解析数据行的 Excel 物理行号（0-based）。
         *
         * @param row           数据行
         * @param rowIndex      行序号回退值（第 1 行为表头，首数据行为 2）
         * @param dataRowOrdinal 数据行在 rows 中的 0-based 序号
         * @return 物理行号；不可得时为 null
         */
        Integer resolvePhysicalRowIndex(Map<String, String> row, int rowIndex, int dataRowOrdinal) {
            return rowIndexResolver.resolve(row, rowIndex, dataRowOrdinal);
        }
    }

    /**
     * 行物理行号解析器：snapshot 路径从 Revision 固化源行的 {@code __rowIndex__} 解析；
     * 旧批次从（可能随跳过行过滤收缩的）物理布局按下标取。
     */
    @FunctionalInterface
    private interface PhysicalRowIndexResolver {
        Integer resolve(Map<String, String> row, int rowIndex, int dataRowOrdinal);
    }

    /**
     * P0-F Attempt 行级治理 tracker（§49.2/§50.2）：封装行 → AttemptItem（Group）映射预计算、
     * 组生命周期（beginGroup / 终态组判定 / 心跳）、Issue Target 过滤、行级终态记录与
     * 批次末 outcome 汇总。旧批次（无 Attempt）以 {@code ctx == null} 构造，
     * 全部方法退化为 NOOP（组 ID 恒 null），主流程不感知两套状态。
     */
    private final class AttemptRunTracker {

        private final AttemptContext ctx;
        /** 行（rawDataRows 下标）→ AttemptItem 组 ID；旧批次为空列表。 */
        private final List<String> rowGroupIds;
        /** 组末行标记：「领域写入与 AttemptItem 终态同事务」的终态物化时机。 */
        private final List<Boolean> lastRowFlags;
        private String currentGroupId;
        private ExcelImportAttemptItem currentItem;
        private boolean currentGroupTerminal;

        AttemptRunTracker(AttemptContext ctx, List<Map<String, String>> rows) {
            this.ctx = ctx;
            if (ctx == null) {
                this.rowGroupIds = List.of();
                this.lastRowFlags = List.of();
                return;
            }
            List<String> groupIds = new ArrayList<>(rows.size());
            for (int i = 0; i < rows.size(); i++) {
                int displayIdx = resolveDisplayRowIndex(rows.get(i), i + 2);
                groupIds.add(ctx.groupIdByRowIndex().get(displayIdx));
            }
            this.rowGroupIds = groupIds;
            List<Boolean> flags = new ArrayList<>(groupIds.size());
            for (int i = 0; i < groupIds.size(); i++) {
                String gid = groupIds.get(i);
                boolean last = gid != null && (i == groupIds.size() - 1
                    || !gid.equals(groupIds.get(i + 1)));
                flags.add(last);
            }
            this.lastRowFlags = flags;
        }

        /**
         * 行进入：组切换时 beginGroup（SELECT FOR UPDATE；终态组 = Recovery 重放，
         * §50.2 Commit 后崩溃场景）并心跳续约（lease 易主时返回 false，不阻断当前行——
         * 行内计数更新经 AttemptItem 状态条件兜底，见 applyRowOutcome 的 status='running' 守卫）。
         *
         * @param ordinal 数据行 0-based 序号
         * @return 当前行所属组 ID；旧批次恒为 null
         */
        String enterRow(int ordinal) {
            if (ctx == null) {
                return null;
            }
            String gid = rowGroupIds.get(ordinal);
            if (!Objects.equals(gid, currentGroupId)) {
                currentGroupId = gid;
                currentItem = null;
                currentGroupTerminal = false;
                if (gid != null) {
                    if (attemptService.beginGroup(ctx.attempt().getAttemptId(), gid, ctx.taskId())) {
                        currentItem = attemptService.getItem(ctx.attempt().getAttemptId(), gid);
                    } else {
                        currentGroupTerminal = true;
                    }
                }
            }
            // §49.1：心跳发现租约易主立即中止（返回 false = lease_owner 已非本 Worker）
            if (!attemptService.heartbeat(ctx.attempt().getAttemptId(), ctx.taskId())) {
                throw new AttemptLeaseLostException(ctx.attempt().getAttemptId(), ctx.taskId());
            }
            return gid;
        }

        /** 当前行是否组末行（旧批次恒 false）。 */
        boolean isLastRowOfGroup(int ordinal) {
            return ctx != null && lastRowFlags.get(ordinal);
        }

        /** 当前组是否已终态（Recovery 重放跳过）；旧批次恒 false。 */
        boolean isCurrentGroupTerminal() {
            return currentGroupTerminal;
        }

        /**
         * 恢复行判定（§50.2 重跑）：组重跑时上轮已提交的行不重做领域写入，
         * 仅返回其 rspuId/groupKey 供调用方恢复组上下文（模块行继续挂靠），
         * 区分「导入前已存在」（不在清单，走原有已存在分支）与「本 Attempt 已创建」。
         *
         * @return 命中恢复清单返回行信息；否则 null
         */
        RecoveredRow recoveredRow(String groupId, int displayRowIndex) {
            if (ctx == null || groupId == null || currentItem == null) {
                return null;
            }
            try {
                for (JsonNode r : objectMapper.readTree(currentItem.getResultSummary())
                        .path("recoveredRows")) {
                    if (r.path("row").asInt(-1) == displayRowIndex && r.path("rspuId").isTextual()) {
                        return new RecoveredRow(r.path("rspuId").asText(),
                            r.path("groupKey").asText(null));
                    }
                }
            } catch (Exception e) {
                log.warn("解析 AttemptItem 恢复清单失败，按未恢复处理: groupId={}", groupId, e);
            }
            return null;
        }

        /** 恢复行信息：上轮已提交行产出的 RSPU 与组键。 */
        record RecoveredRow(String rspuId, String groupKey) {
        }

        /** 构建行级 Attempt 上下文；旧批次、无组行或终态组返回 null。 */
        AttemptRowContext rowContext(String groupId, boolean lastRow) {
            if (ctx == null || groupId == null || currentItem == null) {
                return null;
            }
            return new AttemptRowContext(ctx.attempt().getAttemptId(), groupId,
                currentItem, lastRow, ctx.policy(), ctx.taskId());
        }

        /**
         * 记录行失败（§31/§49.2.1：业务失败 rejected/partial，技术失败 failed 可重试）；
         * 旧批次、无组行、终态组为 NOOP。
         */
        void recordRowFailure(String groupId, int displayRowIndex, String message,
                              boolean businessFailure, boolean lastRow) {
            if (ctx == null || groupId == null || currentGroupTerminal) {
                return;
            }
            attemptService.recordRowFailure(ctx.attempt().getAttemptId(), groupId,
                displayRowIndex, message, businessFailure, lastRow, ctx.taskId());
        }

        /** 所有非终态组的末行都经过此处，包括恢复跳过行。 */
        void completeGroup(String groupId, boolean lastRow) {
            if (ctx != null && groupId != null && !currentGroupTerminal && lastRow) {
                attemptService.completeGroup(ctx.attempt().getAttemptId(), groupId, ctx.taskId());
            }
        }

        /**
         * 批次末 outcome 汇总与批次结果写回（§49.2.3）：Attempt 路径 finalize 与
         * {@link #updateBatchResult} 同事务；旧批次直写批次结果。
         *
         * <p>只有 Attempt 确认完成（本 Worker finalize 成功，或并发接管方已完成、
         * 重放其存储口径）才同步批次为 done；Attempt 未完成或租约已易主时批次保持
         * importing，由接管方续跑收尾或收割器复位——不把未完成导入标记为完成。</p>
         *
         * @return true = 批次结果已写回（导入完成）；false = Attempt 未完成/租约易主
         */
        boolean finalizeOutcome(ExcelImportBatch batch, ExcelAiMappingRequest request,
                                ExcelAiImportResult result) {
            if (ctx == null) {
                updateBatchResult(batch, request, result);
                return true;
            }
            final boolean[] completed = {false};
            new TransactionTemplate(transactionManager).executeWithoutResult(tx -> {
                java.util.Optional<ExcelImportAttempt> done = attemptService.finalizeAttemptIfComplete(
                    ctx.attempt().getAttemptId(), ctx.taskId());
                if (done.isEmpty()) {
                    ExcelImportAttempt current = attemptService.getAttempt(ctx.attempt().getAttemptId());
                    if (current != null && ExcelImportAttempt.STATUS_DONE.equals(current.getStatus())) {
                        // 并发接管方已完成：重放其存储口径同步批次
                        done = java.util.Optional.of(current);
                    }
                }
                if (done.isPresent()) {
                    applyAttemptOutcomeToResult(done.get(), result);
                    updateBatchResult(batch, request, result);
                    completed[0] = true;
                } else {
                    log.warn("Attempt 未完成或租约已易主，批次保持 importing 等待续跑: attemptId={}",
                        ctx.attempt().getAttemptId());
                }
            });
            return completed[0];
        }
    }

    /**
     * 计算图片字节数组的内容哈希（SHA-256，十六进制小写），用于跨行锚定图片去重。
     *
     * @param bytes 图片字节
     * @return 十六进制哈希；bytes 为空时返回空字符串
     */
    private static String hashBytes(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            return "";
        }
        try {
            java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(bytes);
            StringBuilder sb = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            // 哈希计算失败时退回到长度+首字节+尾字节的弱标识，基本不会冲突
            return bytes.length + ":" + bytes[0] + ":" + bytes[bytes.length - 1];
        }
    }

    /**
     * 导入循环内维护的「当前产品组」状态：同型号（合并单元格语义）的连续模块行
     * 归入同一 RSPU，组内共享主图与 AI 识别任务。
     */
    private static class ProductGroup {
        String externalCode;
        String rspuId;
        boolean hasPrimaryImage;
        boolean hasAiTask;
        /** 已为本产品组写入对象存储的图片内容哈希，避免跨行锚定的同一张图重复存储/登记。 */
        final Set<String> storedImageHashes = new HashSet<>();
    }

    record EntryRows(List<Map<String,String>> values) {}
    record EntryLine(int row, List<String> variants, List<String> supplies, List<String> hashes,
                     String dimensions, List<EntryDimensions.Fact> measurements, List<String> colors,
                     Map<String,String> inherited, String finish, String pendingCode) {}
    record EntryResult(String target, List<EntryLine> lines, String note) {}

    void checkEntryFactory(String code) {
        var factory = StringUtils.hasText(code) && dataScopeHelper.canAccessFactory(code)
            ? factoryMasterMapper.selectById(code) : null;
        if (factory == null || !"active".equals(factory.getStatus())) {
            throw new BusinessException("请选择有权限的有效工厂");
        }
    }

    private static final java.util.regex.Pattern ENTRY_PRICE = java.util.regex.Pattern.compile(
        "[¥￥]?\\h*((?:[0-9]+|[0-9]{1,3}(?:,[0-9]{3})+)(?:\\.[0-9]{1,2})?)\\h*元?");

    static String entryGradeHeader(String header,List<String> values) {
        String h=header.replaceAll("\\s+","").replaceFirst("#\\d+$","");
        if (!h.matches(".*(面料|布艺|牛皮|真皮|西皮|羊皮|超纤|超仟|皮革).*")
                || h.matches(".*(另行|另议|系数|倍率|数量|备注|说明|尺寸|编码|等级|单个|立方).*")
                || h.length()>48 || values.isEmpty()) return null;
        boolean explicit=h.contains("单价") || h.contains("出厂价");
        if (!explicit && !(h.matches(".*[/／].*") && values.size()>=3)) return null;
        long prices=values.stream().filter(value->parseEntryPrice(value)!=null).count();
        if (prices==0 || prices*5<values.size()*4L) return null;
        return h.replaceFirst("(?:单价|出厂价).*","").strip();
    }

    static BigDecimal parseEntryPrice(String text) {
        if (!StringUtils.hasText(text)) return null;
        var match = ENTRY_PRICE.matcher(text.strip());
        if (!match.matches()) return null;
        BigDecimal amount = new BigDecimal(match.group(1).replace(",", ""));
        return amount.signum() > 0 ? amount : null;
    }

    private static String entryPriceIssue(Map<String,String> row, String header) {
        if (row.containsKey("__formula__" + header) && !row.containsKey("__checked__"+header) && !row.containsKey("__manual__"+header)) return "「" + header + "」含公式报价，请单独核价";
        String raw = row.get(header);
        if (StringUtils.hasText(raw) && parseEntryPrice(raw) == null)
            return "「" + header + "」请填写单一正数金额，最多两位小数";
        return null;
    }

    private String dimensionsHeader(Map<String,String> mapping) {
        return mapping.entrySet().stream().filter(e -> Arrays.asList(e.getValue().split(",")).contains("dimensions"))
            .map(Map.Entry::getKey).findFirst().orElse("");
    }

    List<ProductEntryLedger.Input> entryGroups(ExcelImportBatch batch, com.rsdp.dto.request.EntryTaskRequest form,
                                               EntryCollection.Checks checks,Set<String> pendingModels) {
        var request=form.settings();
        var mapping = sanitizeMapping(request.getMapping());
        if (mapping.isEmpty() || request.getCategoryMode() == null) throw new BusinessException("请确认字段映射与品类方式");
        var rows = loadRawDataRows(batch);
        var layout = loadPhysicalLayout(batch);
        forwardFillKeyColumns(rows, mapping, layout);
        applyPreviewEdits(rows, request.getPreviewEdits());
        propagateGroupFields(rows, mapping, layout);
        var keys = computeLogicalGroupKeys(rows, mapping);
        var locations=new HashMap<String,Map<String,Integer>>();
        for (int i=0;i<rows.size();i++) {
            var row=rows.get(i);
            String code=trim(resolveRowExternalCode(row,mapping));
            if (keys.get(i)!=null && StringUtils.hasText(code))
                locations.computeIfAbsent(code,k->new LinkedHashMap<>()).putIfAbsent(keys.get(i),resolveDisplayRowIndex(row,-1));
        }
        Set<String> modelCodes = rows.stream().map(r -> resolveRowExternalCode(r,mapping))
            .filter(StringUtils::hasText).collect(Collectors.toSet());
        var existing = supplierIdentityResolutionService.resolveBatch(request.getDefaultFactoryCode(),null,modelCodes);
        var priceHeaders = resolveSelectedPriceColumns(loadPriceColumns(batch), request, true)
            .stream().map(PriceColumnInfo::getHeader).toList();
        Map<String,List<Map<String,String>>> groups = new LinkedHashMap<>();
        for (int i=0; i<rows.size(); i++) {
            if (keys.get(i) != null) groups.computeIfAbsent(keys.get(i), k -> new ArrayList<>()).add(rows.get(i));
        }
        var categories = safeList(dictService.listByType("category"));
        var skipped = request.getSkipRows() == null ? Set.<Integer>of() : new HashSet<>(request.getSkipRows());
        var selections = request.getRowCategorySelections() == null ? Map.<Integer,String>of() : request.getRowCategorySelections();
        List<ProductEntryLedger.Input> result = new ArrayList<>();
        for (var group : groups.values()) {
            var numbers = group.stream().map(r -> resolveDisplayRowIndex(r,-1)).toList();
            var included = group.stream().filter(r -> !skipped.contains(resolveDisplayRowIndex(r,-1))).toList();
            Set<String> issues = new LinkedHashSet<>();
            if (included.isEmpty()) issues.add("用户在清洗时排除");
            Set<String> codes = new HashSet<>();
            Map<List<String>,BigDecimal> planned=new HashMap<>();
            for (var row : included) {
                int index = resolveDisplayRowIndex(row,-1);
                var specification=form.specifications()==null?null:form.specifications().get(index);
                try {
                    var sizes=EntryDimensions.parse(getMappedCellValue(row,mapping,"dimensions"),
                        specification==null?null:specification.unit(),dimensionsHeader(mapping),
                        specification!=null && specification.sharedPrice());
                    if (specification==null || !specification.omitQuote()) {
                        String structure=specification!=null && StringUtils.hasText(specification.structure())
                            ?specification.structure():EntryAttributes.structure(row,mapping);
                        String finish=specification!=null && specification.finish()!=null?specification.finish():EntryAttributes.finish(row);
                        String tier=specification!=null && StringUtils.hasText(specification.priceTier())?specification.priceTier():EntryAttributes.rowTier(row);
                        for (String header:priceHeaders) {
                            BigDecimal amount=parseEntryPrice(row.get(header));
                            if (amount==null) continue;
                            for (var size:sizes.products()) {
                                var key=Arrays.asList(header,structure,finish,priceHeaders.size()==1?tier:null,
                                    specification==null?"single":specification.kind(),specification==null?null:specification.direction(),
                                    getMappedCellValue(row,mapping,"colorCode"),getMappedCellValue(row,mapping,"materialCode"),
                                    size==null?getMappedCellValue(row,mapping,"sizeCode"):size.sizeText());
                                BigDecimal other=planned.putIfAbsent(key,amount);
                                if (other!=null && other.compareTo(amount)!=0)
                                    issues.add("第 "+index+" 行同一规格与档位价格不同，请核对结构、材质或单列报价档位");
                            }
                        }
                    }
                } catch (BusinessException ex) { issues.add("第 "+index+" 行"+ex.getMessage()); }
                if ("total".equals(row.get("__entryRole__"))) issues.add("第 "+index+" 行是合计，仅用于核对，请排除或修改类别");
                String model = trim(resolveRowExternalCode(row,mapping));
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
                for (String header : priceHeaders) {
                    if (specification!=null && specification.omitQuote()) continue;
                    String issue = entryPriceIssue(row, header);
                    if (issue != null) issues.add("第 " + index + " 行" + issue);
                }
                String code = resolveFinalCategoryCode(row, mapping, selections.get(index), request.getCategoryMapping(),
                    Map.of("category", categories), request.getCategoryMode()==CategoryMode.SINGLE ? request.getCategoryHint() : null, null);
                if (!isValidDictCode(code, categories)) issues.add("第 " + index + " 行待确认品类");
                else codes.add(code);
                if (!StringUtils.hasText(request.getDefaultProductLevel())
                        && !StringUtils.hasText(getMappedCellValue(row,mapping,"productLevel")))
                    issues.add("第 " + index + " 行缺产品等级");
            }
            if (codes.size()>1) issues.add("同款品类冲突");
            if (included.stream().map(row->form.specifications()==null?null:form.specifications().get(resolveDisplayRowIndex(row,-1)))
                    .map(spec->spec!=null && spec.pendingModel()).distinct().count()>1)
                issues.add("同款各行需统一确认厂号是否待校正");
            result.add(new ProductEntryLedger.Input(numbers,new EntryRows(included),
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
        private final EmbeddedImagesResult embedded;
        private final PhysicalLayout layout;
        private final Map<String,List<CategoryDict>> dicts;

        EntryWriter(ExcelImportBatch batch, ExcelAiMappingRequest request) {
            this.batch = batch;
            this.request = request;
            mapping = sanitizeMapping(request.getMapping());
            byte[] bytes = readBatchFileBytes(batch);
            if (bytes==null || !ContentHashes.sha256Hex(bytes).equals(batch.getEntryFileHash())) throw new BusinessException("原件已不可用，请恢复来源文件");
            embedded = loadEmbeddedImages(bytes, batch.getFileName(), batch.getBatchId());
            if (embedded.errorMessage()!=null || embedded.truncated()) throw new BusinessException("图片提取不完整，请检查原件");
            layout = loadPhysicalLayout(bytes, batch);
            dicts = preloadDicts();
        }

        EntryResult write(EntryRows input, Map<Integer,com.rsdp.dto.request.EntryTaskRequest.Specification> specs) {
            Authentication previous = SecurityContextHolder.getContext().getAuthentication();
            dataScopeContext.clearCache();
            try {
                installBatchOperatorContext(batch,SecurityOperatorContext.currentUserId(),true);
                return writeAuthorized(input,specs);
            } finally {
                clearBatchOperatorContext(previous);
            }
        }

        private EntryResult writeAuthorized(EntryRows input, Map<Integer,com.rsdp.dto.request.EntryTaskRequest.Specification> specs) {
            checkEntryFactory(request.getDefaultFactoryCode());
            var prices = resolveSelectedPriceColumns(loadPriceColumns(batch),request);
            var cache = preloadBatchCache(input.values(),mapping,request);
            cache.sourceBatch = batch;
            for (var spec : specs.values()) {
                if (spec.pictures()!=null) spec.pictures().forEach((hash,picture) -> {
                    if (!"style".equals(picture.role()) && picture.targets().isEmpty()) cache.evidenceOnly.add(hash);
                });
            }
            cache.entryActor = ProductEntrySource.actor(objectMapper,sysUserMapper,SecurityOperatorContext.currentUserId());
            cache.aliasByType.putAll(safeAliases(dictAliasService.loadAliases(
                List.of("category","size","color","material","scene","material_grade"))));
            cache.leadTimeRules = preloadLeadTimeRules(request);
            ProductGroup group = null;
            List<EntryLine> lines = new ArrayList<>();
            List<String> notes = new ArrayList<>();
            for (var row : input.values()) {
                int number = resolveDisplayRowIndex(row,-1);
                cache.specification = specs.get(number);
                cache.entryVariants.clear();
                cache.structure=EntryAttributes.structure(row,mapping);
                String finish=cache.specification.finish();
                if (finish==null) finish=EntryAttributes.finish(row);
                cache.finish=StringUtils.hasText(finish)?finish.strip():null;
                var rowPrices=cache.specification.omitQuote()?List.<PriceColumnInfo>of():prices;
                var prior = excelImportRowService.findByBatchAndRowNumber(batch.getBatchId(),number);
                if (prior != null && !"preview_placeholder".equals(prior.getRowType()))
                    throw new BusinessException("该行已执行，请核对历史入库记录");
                var selected = rowPrices.stream().map(PriceColumnInfo::getHeader).toList();
                // 旧版草稿也必须通过本次报价检查。
                for (String header : selected) {
                    String issue = entryPriceIssue(row, header);
                    if (issue != null) throw new BusinessException("第 " + number + " 行" + issue);
                }
                Long rowId = prior == null ? excelImportRowService.initRow(batch.getBatchId(),number,"product",
                    row,null,mapping,selected) : prior.getRowId();
                if (prior != null) excelImportRowService.recordMapping(rowId,mapping,selected);
                String category = request.getRowCategorySelections()==null ? null : request.getRowCategorySelections().get(number);
                RowResult result = processRowInTransaction(row,mapping,request.getCategoryHint(),rowPrices,request,
                    embedded.images(),dicts,number,rowId,number-1,group,layout,batch.getSheetIndex(),
                    layout==null ? null : layout.sheetName(),batch.getCategoryHint(),batch.getBatchId(),cache,
                    category,batch.getFileName(),computeMappingHash(mapping,request.getCategoryMapping()),null);
                if (result.skipped() || result.rspuId()==null) throw new BusinessException("第 "+number+" 行："+result.skipReason());
                if (!result.issues().isEmpty()) throw new BusinessException("第 "+number+" 行："+String.join("，",result.issues()));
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
                    getMappedCellValue(row,mapping,"dimensions"),cache.measurements.facts(),EntryAttributes.colors(row),
                    EntryAttributes.inherited(row),cache.finish,cache.specification.pendingModel()?resolveRowExternalCode(row,mapping):null));
                notes.addAll(result.reviewNotes());
            }
            flushUnresolvedValuesQuietly(cache);
            return new EntryResult(group.rspuId,lines,notes.isEmpty()?null:String.join("，",notes));
        }
    }

    Map<Integer,List<String>> entryImages(String batch) {
        return loadRowOverrideImages(batch);
    }

    void validateEntryPrices(ExcelImportBatch batch, ExcelAiMappingRequest request) {
        resolveSelectedPriceColumns(loadPriceColumns(batch),request);
        if (request.isUpdateIfExists()) throw new BusinessException("请通过商品编辑确认已有款式变更");
        if (request.isSaveAsTemplate() && !StringUtils.hasText(request.getTemplateName()))
            throw new BusinessException("请输入映射模板名称");
    }

    void saveEntryTemplate(ExcelImportBatch batch, ExcelAiMappingRequest request) {
        saveMappingTemplateIfRequested(batch,sanitizeMapping(request.getMapping()),request);
    }

    /**
     * 批次级导入缓存（消除行循环 N+1），生命周期 = 单次 confirmImport。
     *
     * <p>一致性约定：行级事务内新建的 RSPU 先落 {@link #pendingNewRspu}，事务提交后
     * （{@link #commitRow()}）才并入主缓存；事务回滚（{@link #rollbackRow()}）时逐出本行
     * 触碰的条目（{@link #touchedCodes} / {@link #touchedRspuIds}），避免脏实体
     * （updateExistingRspu 原地修改缓存对象）与幻影变体/图片被后续行命中——
     * 与原来「每行实时单查」的可见性语义保持一致。</p>
     */
    private static class BatchImportCache {
        com.rsdp.dto.request.EntryTaskRequest.Specification specification;
        final Set<String> entryVariants = new LinkedHashSet<>();
        final Map<String,BigDecimal> entryPrices=new HashMap<>();
        final Map<String,String> entrySupply=new HashMap<>();
        String currentKey;
        String structure;
        String finish;
        EntryDimensions measurements;
        final Set<String> evidenceOnly = new HashSet<>();
        final Set<String> storedEntryImages = new HashSet<>();

        void applyStructure(RspuVariantCreateRequest request) {
            if (specification==null) return;
            request.setVariantKind(specification.kind());
            String structure=StringUtils.hasText(specification.structure()) ? specification.structure().strip() : null;
            if (structure==null && StringUtils.hasText(this.structure)) structure=this.structure;
            if (StringUtils.hasText(finish)) structure=structure==null?finish:structure+" · "+finish;
            if (structure!=null && structure.length()>96) throw new BusinessException("请精简结构与材质配置");
            request.setStructureLabel(structure);
            request.setDirectionLabel(StringUtils.hasText(specification.direction()) ? specification.direction().strip() : null);
        }
        final Map<Integer,List<String>> entryImages = new HashMap<>();
        private com.fasterxml.jackson.databind.node.ObjectNode entryActor;
        private ExcelImportBatch sourceBatch;
        /** external_code（trim 后）→ 未软删 RSPU；value 为 null 表示本批次已确认不存在（negative cache） */
        final Map<String, RspuMaster> rspuByExternalCode = new HashMap<>();
        /** 行事务内新建、尚未提交的 RSPU（key 同主缓存），commitRow 时并入 */
        final Map<String, RspuMaster> pendingNewRspu = new HashMap<>();
        /** rspu_id → 变体快照（含同事务内新建追加）；key 不存在 = 尚未加载 */
        final Map<String, List<RspuVariant>> variantsByRspuId = new HashMap<>();
        /** rspu_id → 已登记图片快照（含同事务内新建追加）；key 不存在 = 尚未加载 */
        final Map<String, List<ImageAssets>> imagesByRspuId = new HashMap<>();
        /** 本行读/写过的 external_code，回滚时逐出 */
        final Set<String> touchedCodes = new HashSet<>();
        /** 本行加载/追加过快照的 rspu_id，回滚时逐出 */
        final Set<String> touchedRspuIds = new HashSet<>();
        /** 批次级字典别名快照（3.4）：dictType → (aliasName → dictCode)，行内别名解析走内存 */
        final Map<String, Map<String, String>> aliasByType = new HashMap<>();
        /** 批次工厂交期规则快照（3.4）：行内内存匹配，替代逐行查库 */
        List<FactoryLeadTimeRule> leadTimeRules = List.of();
        /** 已提交行的未归一值采集计数（3.4）：批次末聚合落库，occurrence_count 与逐条采集一致 */
        final Map<UnresolvedKey, Integer> unresolvedCounts = new HashMap<>();
        /** 本行事务内采集、尚未提交的未归一值计数；commitRow 并入，rollbackRow 丢弃（对齐原同事务回滚语义） */
        final Map<UnresolvedKey, Integer> pendingUnresolvedCounts = new HashMap<>();

        /**
         * 内存别名解析（语义同 {@code DictAliasService.resolveAlias}：空输入/未命中返回 null，按 trim 后名称匹配）。
         *
         * @param dictType  字典类型
         * @param aliasName 别名（工厂方言叫法）
         * @return 字典码；不存在返回 null
         */
        String resolveAlias(String dictType, String aliasName) {
            if (!StringUtils.hasText(dictType) || !StringUtils.hasText(aliasName)) {
                return null;
            }
            Map<String, String> byName = aliasByType.get(dictType);
            return byName == null ? null : byName.get(aliasName.trim());
        }

        /** 导入中学到的新别名同步进内存 Map（与库写回配套调用）。 */
        void learnAlias(String dictType, String aliasName, String dictCode) {
            if (!StringUtils.hasText(dictType) || !StringUtils.hasText(aliasName) || !StringUtils.hasText(dictCode)) {
                return;
            }
            aliasByType.computeIfAbsent(dictType, k -> new HashMap<>()).put(aliasName.trim(), dictCode);
        }

        /**
         * 采集一个未归一值到批次聚合器（不落库）。
         *
         * @param inTransaction true = 行事务内采集（先入 pending，随行提交并入/回滚丢弃）；
         *                      false = 事务外采集（原实时自动提交语义，直接并入已提交计数）
         */
        void recordUnresolved(String dictType, String rawValue, String batchId, boolean inTransaction) {
            if (!StringUtils.hasText(dictType) || !StringUtils.hasText(rawValue)) {
                return;
            }
            String value = rawValue.trim();
            // 与 DictUnresolvedService.record 同口径：空值/超长（>128）不采集
            if (value.isEmpty() || value.length() > 128) {
                return;
            }
            UnresolvedKey key = new UnresolvedKey(dictType, value, batchId);
            (inTransaction ? pendingUnresolvedCounts : unresolvedCounts).merge(key, 1, Integer::sum);
        }

        /** 行事务提交成功：并入本行新建 RSPU 与事务内采集的未归一值计数，清空行级追踪。 */
        void commitRow() {
            rspuByExternalCode.putAll(pendingNewRspu);
            pendingNewRspu.clear();
            pendingUnresolvedCounts.forEach((key, count) -> unresolvedCounts.merge(key, count, Integer::sum));
            pendingUnresolvedCounts.clear();
            touchedCodes.clear();
            touchedRspuIds.clear();
        }

        /** 行事务回滚：逐出本行触碰的条目，后续行重查对齐原实时单查语义。 */
        void rollbackRow() {
            touchedCodes.forEach(rspuByExternalCode::remove);
            touchedRspuIds.forEach(variantsByRspuId::remove);
            touchedRspuIds.forEach(imagesByRspuId::remove);
            pendingNewRspu.clear();
            pendingUnresolvedCounts.clear();
            touchedCodes.clear();
            touchedRspuIds.clear();
        }
    }

    /**
     * 未归一值采集聚合键（3.4）：同 (dictType, rawValue, batchId) 批次内按出现次数累计。
     *
     * @param dictType 字典类型
     * @param rawValue 未归一原文（已 trim、已过滤空值/超长）
     * @param batchId  采集上下文批次 ID（可为 null，与原 record 调用点口径一致）
     */
    private record UnresolvedKey(String dictType, String rawValue, String batchId) {
    }

    /**
     * 从原始文件重建的物理布局：数据行物理行号序列 + 图片列物理索引 + 数据列边界 + 工作表名。
     *
     * @param dataRowPhysicalIndexes 数据行物理行号（0-based，与 previewRows 一一对应）
     * @param imageColumns           图片列的物理列索引（表头含 图样/picture/image 等）
     * @param minDataColumn          数据区域最小列索引
     * @param maxDataColumn          数据区域最大列索引（界外视为 logo/装饰图）
     * @param sheetName              批次工作表名（品类线索，不可得为 null）
     * @param orderedHeaders         物理表头顺序（按列索引升序、与 previewRows 键同名）：
     *                               previewRows 经 JSONB 存储后键序不保序，表头顺序以此为准（A7）
     * @param mergedRangesByHeader   各表头列的纵向合并单元格物理行范围（自由文本列下填边界，A9）
     */
    private record PhysicalLayout(List<Integer> dataRowPhysicalIndexes, Set<Integer> imageColumns,
                                  int minDataColumn, int maxDataColumn, List<RowRange> imageMergedGroups,
                                  String sheetName, List<String> orderedHeaders,
                                  Map<String, List<RowRange>> mergedRangesByHeader) {
    }

    /**
     * 物理行范围（0-based，含 start/end）。
     *
     * @param startRow 起始物理行
     * @param endRow   结束物理行
     */
    private record RowRange(int startRow, int endRow) {
    }

    private record DownloadedImage(String source, byte[] bytes, String contentType, boolean primary,
                                   boolean variantLevel, String contentHash) {
    }

    /** 已写入对象存储的图片（事务外产出，事务内只登记元数据）。 */
    private record StoredImage(String imageId, String objectKey, String extension, String contentType,
                               long size, boolean primary, boolean variantLevel, String contentHash,
                               Integer width, Integer height) {
    }

    /**
     * 行预处理结果（事务外产出）。{@code earlyResult} 非空表示该行应直接跳过（说明行/重复表头）。
     */
    private record PreparedRow(ProductImportRow row, List<String> rowIssues,
                               List<DownloadedImage> productImages, List<DownloadedImage> variantImages,
                               String groupKey, boolean sameProduct, boolean allowPrimary, boolean strictPrimary,
                               int imageCount, RowResult earlyResult) {
        static PreparedRow skip(RowResult earlyResult) {
            return new PreparedRow(null, null, null, null, null, false, false, false, 0, earlyResult);
        }
    }

    /**
     * 将 byte[] 包装为 MultipartFile，以便复用 ExcelImageExtractor。
     */
    private static class MultipartFileAdapter implements MultipartFile {

        private final byte[] bytes;
        private final String filename;

        MultipartFileAdapter(byte[] bytes, String filename) {
            this.bytes = bytes;
            this.filename = filename;
        }

        @Override
        public String getName() {
            return filename;
        }

        @Override
        public String getOriginalFilename() {
            return filename;
        }

        @Override
        public String getContentType() {
            return "application/octet-stream";
        }

        @Override
        public boolean isEmpty() {
            return bytes == null || bytes.length == 0;
        }

        @Override
        public long getSize() {
            return bytes.length;
        }

        @Override
        public byte[] getBytes() {
            return bytes;
        }

        @Override
        public InputStream getInputStream() {
            return new ByteArrayInputStream(bytes);
        }

        @Override
        public void transferTo(java.io.File dest) {
            throw new UnsupportedOperationException();
        }
    }
}
