/**
 * 工厂单条录入结果。
 */
export interface FactoryProductEntryResult {
  sixDimWarning?: string
  rspuId: string
  variantId: string
  rskuId: string
  imageIds: string[]
}

/**
 * 手工录入结果。
 */
export interface ManualProductEntryResult {
  sixDimWarning?: string
  rspuId: string
  variantId: string
  imageIds: string[]
}

/**
 * 工厂单条录入表单（前端用）。
 */
export interface FactoryProductEntryForm {
  // RSPU
  categoryCode: string | null
  positioningLabel: string | null
  colorPrimaryName: string | null
  materialTags: string[]
  fabricTags: string[]
  sceneTags: string[]
  productLevel: string | null
  warrantyYears: number | null

  // 变体
  variantDisplayName: string
  sizeCode: string | null
  dimensions: string | null
  colorCode: string | null
  variantMaterialCode: string | null
  materialMix: string[]

  // RSKU
  factoryCode: string | null
  factorySku: string | null
  factoryPrice: number | null
  moq: number | null
  leadTimeDays: number | null
}

/**
 * 产品列表查询参数。
 */
export interface ProductListParams {
  sourceChannel?: string
  page?: number
  size?: number
  categoryCode?: string
  positioningLabel?: string
  sceneCode?: string
  materialTag?: string
  status?: string
  productLevel?: string
  keyword?: string
  semantic?: boolean
  imageSearchId?: string
  viewMode?: 'own' | 'full'
  factoryCode?: string
  /** SPU 业务编码模糊搜索 */
  rspuCode?: string
  /** 供应商编码（工厂代码）模糊搜索 */
  supplierCode?: string
  /** 创建时间起（yyyy-MM-dd） */
  createdFrom?: string
  /** 创建时间止（yyyy-MM-dd） */
  createdTo?: string
  /** 六维标签筛选（带品类前缀的字典码，如 SF-一字型；E 维不枚举不参与筛选） */
  dimA?: string
  dimB?: string
  dimC?: string
  dimD?: string
  dimE?: string
  productTypeCode?: string
  sixDimMatch?: "any" | "all"
  dimF?: string
  /** 状态页签 */
  statusTab?: SpuStatusTab
  /** 主图资产筛选：true=仅有主图，false=仅无主图 */
  hasPrimaryImage?: boolean
  /** 价格区间下限（闭区间；平台员工按最低出厂价、其他角色按零售参考价，后端自动区分） */
  priceMin?: number
  /** 价格区间上限（闭区间，口径同 priceMin） */
  priceMax?: number
  /** 排序：newest=最新（默认，可不传）、price_asc=价格升序、price_desc=价格降序 */
  sort?: ProductSort
  /** 待归类筛选：true=仅返回无业务编码或存在 pending 疑似同款配对的产品 */
  pendingClassification?: boolean
}

/**
 * 产品列表排序方式。
 */
export type ProductSort = 'newest' | 'price_asc' | 'price_desc'

/**
 * 商品列表状态页签。
 */
export type SpuStatusTab = 'onSale' | 'warehouse' | 'soldOut' | 'recycled'

/**
 * 状态页签统计。
 */
export interface SpuStatusCounts {
  onSale: number
  inWarehouse: number
  soldOut: number
  recycled: number
}

/**
 * 产品列表项。
 */
export interface ProductSummary {
  sourceChannel?: string
  entryActorName?: string
  entryActorUsername?: string
  entryActorKind?: string
  ownerFactoryCode?: string
  ownerFactoryName?: string
  sourceFactoryName?: string
  ownerVerified?: boolean
  rspuId: string
  rspuCode?: string
  categoryCode: string
  categoryPath: string
  positioningLabel: string
  productName?: string
  colorPrimaryName: string
  status: string
  aestheticsConfidence: string
  productLevel?: string
  minFactoryPrice?: number
  /** 零售参考价/销售价（不加密，官网对外展示口径） */
  retailPrice?: number
  primaryImageUrl: string
  factoryCodes?: string[]
  /** RSKU 报价数（工作台「报价×N」chip） */
  rskuCount?: number
  createdAt: string
  updatedAt: string
}

/**
 * 分页响应。
 */
export interface PageResult<T> {
  total: number
  page: number
  size: number
  rows: T[]
}

/**
 * OCR 识别结果。
 */
export interface OcrResult {
  rawText?: string
  productName?: string
  modelNumber?: string
  brand?: string
  factoryName?: string
  dimensionText?: string
  dimensions?: {
    w?: number
    d?: number
    h?: number
    unit?: string
  }
  materialDescription?: string
  colorText?: string
  priceText?: string
  price?: number
  currency?: string
  otherInfo?: {
    warranty?: string
    moq?: number
    leadTimeDays?: number
    netWeightKg?: number
    packageSize?: string
    notes?: string
  }
}

/**
 * AI 识别历史记录。
 */
export interface RecognitionHistoryItem {
  recognitionId: string
  modelName: string
  parsedStyle: string
  /** OCR 识别结果（JSON 字符串，含品名/型号/尺寸等） */
  parsedOcr?: string
  /** 六维标签识别结果（JSON 字符串） */
  parsedSixDim?: string
  /** 场景标签识别结果（JSON 字符串） */
  parsedSceneTags?: string
  confidence: string
  /** 识别处理耗时（毫秒） */
  processingTimeMs?: number
  status: string
  errorMessage: string
  createdAt: string
}

/**
 * 产品风格匹配结果。
 */
export interface ProductStyleMatch {
  matchId: number
  rspuId: string
  styleCode: string
  styleName: string
  overallScore: number
  confidence: string
  elementMatch: string
  formulaScores: string
  createdAt: string
  updatedAt: string
}

/**
 * 产品详情。
 */
export interface ProductDetail {
  bundleParts?: Array<{ variantId: string; factoryCode: string; pricingMode: 'whole' | 'components'; moduleVariantId?: string; quantity?: number }>
  imageBindings?: Array<{ imageId: string; variantId?: string; role: string; primary: boolean }>
  ownerFactoryName?: string
  sourceFactoryName?: string
  entrySource?: {
    actorId: string
    actorName?: string
    actorUsername?: string
    actorKind?: string
    batchId?: string
    recordedAt: string
  }
  rspu: {
    sourceChannel?: string
    ownerFactoryCode?: string
    ownerVerified?: boolean
    rspuId: string
    rspuCode?: string
    /** 外部编码（导入来源编码） */
    externalCode?: string
    categoryCode: string
    categoryPath: string
    positioningLabel: string
    /** 商品名称 */
    productName?: string
    /** 长文本描述原文（材质解析/功能配置/配置说明等） */
    description?: string
    sixDimTags: Record<string, string[]>
    productTypeCode?: string
    colorPrimaryName: string
    colorPrimaryHsv: number[]
    /** 辅色名 */
    colorSecondary?: string
    materialTags: string[]
    /** 面料标签字典码数组（字典类型 fabric） */
    fabricTags?: string[]
    sceneTags: string[]
    referencePriceBand: string
    /** 零售参考价/销售价（不加密，官网对外展示） */
    retailPrice?: number
    derivedPricing?: boolean
    productLevel?: string
    warrantyYears: number
    keySpecs: Record<string, string>
    status: string
    aestheticsConfidence: string
    /** 来源模型版本（AI 识别录入时写入） */
    sourceAgentVersion?: string
    createdAt: string
    updatedAt: string
  }
  images: Array<{
    imageId: string
    variantId?: string
    imageType: string
    storagePath: string
    storageUrl: string
    /** 是否主图（后端 Jackson 序列化字段为 primary） */
    primary: boolean
    contentRevision?: number
    width?: number
    height?: number
    format?: string
    /** 文件大小（字节） */
    fileSize?: number
  }>
  recognitions: RecognitionHistoryItem[]
  styleMatches: ProductStyleMatch[]
  /** 风格字典码列表（主风格在前），供编辑表单回填 */
  styleCodes?: string[]
  officialMatches?: RelatedProduct[]
  matchedBy?: RelatedProduct[]
}

/**
 * 关联/搭配产品。
 */
export interface RelatedProduct {
  relationId: string
  anchorRspuId: string
  relatedRspuId: string
  relationType: string
  reason?: string
  sortOrder: number
  status: string
  targetRspuId: string
  targetDisplayName?: string
  targetImageUrl?: string
  targetCategoryPath?: string
  targetMinPrice?: number
  createdAt: string
  updatedAt: string
}

/**
 * 产品元数据更新请求。
 *
 * 所有字段可选，未传字段保持不变。
 */
export interface ProductBatchSalePriceRequest {
  rspuIds: string[]
  multiplier: number
  overwriteExisting: boolean
}

export interface ProductBatchSalePriceRow {
  rspuId: string
  rspuCode: string | null
  productName: string | null
  minFactoryPrice: number | null
  currentSalePrice: number | null
  newSalePrice: number | null
  status: 'READY' | 'UPDATED' | 'EXISTING' | 'UNCHANGED' | 'NO_COST' | 'INVALID_PRICE' | 'UNAVAILABLE'
  variants: Array<{
    variantId: string
    displayName: string | null
    minFactoryPrice: number | null
    currentSalePrice: number | null
    newSalePrice: number | null
    status: ProductBatchSalePriceRow['status']
  }>
}

export interface ProductUpdateRequest {
  expectedUpdatedAt?: string
  positioningLabel?: string
  /** 商品名称 */
  productName?: string
  /** 长文本描述原文（材质解析/功能配置/配置说明等） */
  description?: string
  /** 风格字典码列表（多风格），第一个为主风格；提供时优先于 positioningLabel */
  styleCodes?: string[]
  colorPrimaryName?: string
  colorPrimaryHsv?: number[]
  materialTags?: string[]
  /** 面料标签字典码数组（字典类型 fabric） */
  fabricTags?: string[]
  sceneTags?: string[]
  sixDimTags?: Record<string, string[]>
  sixDimTagChanges?: Record<string, string[]>
  productTypeCode?: string
  referencePriceBand?: string
  /** 零售参考价/销售价（必须大于 0；未传则不更新） */
  retailPrice?: number
  productLevel?: string
  warrantyYears?: number
  keySpecs?: Record<string, string>
  /** 销售状态：active=上架、inactive=下架 */
  status?: 'active' | 'inactive'
}

/**
 * 文档导入失败明细。
 */
export interface DocumentImportFailure {
  pageIndex: number
  reason: string
}

/**
 * 文档导入提交响应（阶段 3.1 异步化：提交即返回，仅含批次号）。
 */
export interface DocumentImportSubmitResult {
  batchId: string
}

/**
 * 文档批量导入批次状态（批次轮询响应）。
 */
export type DocumentImportBatchStatus = 'pending' | 'processing' | 'done' | 'partial_success' | 'failed'

/**
 * 文档批量导入批次结果（GET /v1/products/document-import/{batchId}）。
 */
export interface DocumentImportResult {
  batchId: string
  /** 批次状态 */
  status: DocumentImportBatchStatus
  /** 批次级错误信息（failed 时） */
  errorMessage?: string
  totalPages: number
  /** 已处理页数（进度轮询） */
  processedPages: number
  productPages: number
  totalProducts: number
  successCount: number
  failedCount: number
  /** 图片查重命中（已存在）跳过建档的数量 */
  skippedCount: number
  taskIds: string[]
  rspuIds: string[]
  failures: DocumentImportFailure[]
}

/**
 * 价格列角色：factory=出厂价（生成工厂报价 RSKU）；sales=销售价（仅记录为产品参考零售价）。
 */
export type PriceColumnRole = 'factory' | 'sales'

/**
 * 逐列选择的角色或跳过。
 */
export type PriceColumnImportMode = PriceColumnRole | 'none'

/**
 * Excel AI 导入中识别出的价格列。
 */
export interface PriceColumnInfo {
  header: string
  materialName: string
  suggestedField: string
  /** 后端建议的价格列角色；缺省时前端默认 factory */
  role?: PriceColumnImportMode | 'review'
}

/**
 * 用户确认后的价格列选择。
 */
export interface PriceColumnSelection {
  header: string
  role: PriceColumnImportMode
}

/**
 * Excel 工作表（Sheet）信息。
 */
export interface SheetInfo {
  index: number
  name: string
  rowCount: number
}

/**
 * Excel AI 辅助导入：品类原始值 → 字典码归一建议。
 */
export interface CategoryMappingItem {
  /** Excel 中的原始品类值，如「茶桌」 */
  rawValue: string
  /** 建议的字典码，如 "TB"；无法归一为 null */
  suggestedCode: string | null
  /** 建议来源：字典名匹配/别名库/AI 归一/无建议 */
  source: 'dict' | 'alias' | 'ai' | 'none'
}

/**
 * Excel 导入方式（按 Sheet/批次生效）：
 * SINGLE 单一品类（指定一个默认品类，不做品类 AI）；MIXED 混合品类（候选集约束的 AI 逐行预填）。
 */
export type ExcelCategoryMode = 'SINGLE' | 'MIXED'

/**
 * Excel AI 导入：行级品类预分类请求（进入数据清洗页时调用，幂等）。
 */
export interface ExcelAiClassifyCategoriesRequest {
  /** 导入方式 */
  mode: ExcelCategoryMode
  /** SINGLE 的默认品类 */
  categoryHint?: string
  /** MIXED 候选品类码列表（≥2 个），AI 输出必须落在该集合内 */
  candidateCategoryCodes?: string[]
  /** 当前工作表名（仅作为 AI 分类的上下文线索，不作直接品类来源） */
  sheetName?: string
  /** 用户确认后的字段映射（原始表头 → 系统字段）；缺省时后端回退批次预览保存的映射 */
  mapping?: Record<string, string>
  /** 用户确认的品类映射（rawValue → dictCode），行内类别列确定性归一的最高优先级 */
  categoryMapping?: Record<string, string>
}

/**
 * Excel AI 导入：单行品类建议（仅前端预填展示用，不提交后端）。
 */
export interface ExcelAiRowCategorySuggestion {
  /** Excel 物理行号（1-based） */
  rowIndex: number
  /** 系统过滤行（说明行/重复表头行/组合汇总价行），导入时自动跳过，无需确定品类 */
  filtered: boolean
  /** 建议品类码；未识别为 null */
  suggestedCategoryCode: string | null
  /** 建议来源：dict=行内类别列确定性归一；ai=候选集约束 AI 推荐；default=SINGLE 默认品类；none=未识别 */
  source: 'dict' | 'ai' | 'default' | 'none'
}

export interface ExcelAiClassifyCategoriesResponse {
  suggestions: ExcelAiRowCategorySuggestion[]
}

/**
 * Excel AI 辅助导入字段映射预览响应。
 */
export interface UnmappedColumnInfo {
  header: string
  sampleValues: string[]
}

export interface ExcelAiMappingResponse {
  entryTask?: boolean
  reusableWorkbook?: boolean
  sectionIndex?: number
  sections?: { headerRow: number; lastRow: number; sourceRows: number }[]
  suggestedFactoryCode?: string
  batchId: string
  headers: string[]
  suggestedMapping: Record<string, string | null>
  previewRows: Record<string, string>[]
  priceColumns: PriceColumnInfo[]
  categoryMappings?: CategoryMappingItem[]
  /** 未被映射到系统字段的列（含样例值），供用户选择忽略或手动映射 */
  unmappedColumns?: UnmappedColumnInfo[]
  /** 本次预览的工作表索引（回显） */
  sheetIndex?: number
  /** 文件内全部工作表列表；多 sheet 时前端展示切换器 */
  sheets?: SheetInfo[]
  /** 后端下发的可映射标准字段清单（缺省时前端用本地硬编码兜底） */
  standardFields?: StandardFieldOption[]
  notes?: string
  /** 预览生成的首版 Immutable Snapshot Revision 号（P0-B2，正常为 1） */
  previewRevision?: number
  /** 是否命中已保存的映射模板（标准模板直导：true 时映射来自模板，未调用 AI） */
  templateHit?: boolean
  /** 命中的映射模板名称 */
  templateName?: string
  /** 内嵌图片列提示：含锚定图片的列 + 数量（该列图片自动按行提取，无需映射） */
  imageColumnHints?: ImageColumnHint[]
}

/** 内嵌图片列提示 */
export interface ImageColumnHint {
  header: string
  imageCount: number
}

/**
 * Excel AI 导入：品类 Preview Edit 命令（P0-B2，09 方案 v2.3 + v3.3 §46/§47）。
 * 导入方式 / 默认品类 / 候选品类 / 行级最终品类的修改物化为新的 immutable Revision。
 */
export interface ExcelAiCategoryRevisionRequest {
  /** 期望的当前 Preview Revision（乐观锁）；null = 期望尚无快照 */
  expectedRevision: number | null
  /** 导入方式 */
  categoryMode: ExcelCategoryMode
  /** SINGLE 的默认品类 */
  categoryHint?: string
  /** MIXED 候选品类码列表（≥2 个） */
  candidateCategoryCodes?: string[]
  /** 用户确认后的字段映射（原始表头 → 系统字段） */
  mapping: Record<string, string>
  /** 用户确认的品类映射（rawValue → dictCode） */
  categoryMapping?: Record<string, string>
  /** 行级最终品类：Excel 物理行号（1-based）→ 品类字典码（组级/批量设置由前端展开为行级集合） */
  rowCategorySelections: Record<number, string>
  /** Cell corrections and skipped rows become part of this revision's sealed source input. */
  previewEdits?: PreviewEdit[]
  skipRows?: number[]
}

/** 品类 Preview Edit 命令的物化结果：新 Revision 号 + 后端按收敛兜底链计算的逐行最终品类。 */
export interface ExcelAiCategoryRevisionResponse {
  batchId: string
  previewRevision: number
  rows: { rowIndex: number; finalCategoryCode: string | null }[]
}

/** 可映射标准字段选项（后端 ExcelAiStandardFields 下发）。 */
export interface StandardFieldOption {
  label: string
  value: string
}

/**
 * Excel AI 辅助导入确认请求。
 */
export interface ExcelAiMappingRequest {
  batchId: string
  mapping: Record<string, string>
  updateIfExists?: boolean
  /**
   * 品类提示。SINGLE 导入方式下即「默认商品品类」（同一字段）：
   * 行内类别列确定性归一命中时以行内值为准，本字段只补空值行
   */
  categoryHint?: string
  /** 导入方式（SINGLE 单一品类 / MIXED 混合品类），按 Sheet 生效；缺省为未选模式的旧路径 */
  categoryMode?: ExcelCategoryMode
  /** MIXED 候选品类码列表（≥2 个），限定 AI 逐行分类的识别范围 */
  candidateCategoryCodes?: string[]
  /** 数据清洗后的行级最终品类：Excel 物理行号（1-based）→ 品类字典码。新模式下后端只认本集合 */
  rowCategorySelections?: Record<number, string>
  /** 确认导入所基于的 Preview Revision（P0-B2 乐观锁）；不一致返回 409 preview_revision_conflict */
  expectedRevision?: number
  /** 用户确认后的品类归一映射（rawValue → dictCode） */
  categoryMapping?: Record<string, string>
  defaultFactoryCode?: string
  defaultShippingFrom?: string
  defaultMoq?: number
  /** 默认产品等级（factory_level 字典码，如 S/A/B/C）；行内无产品等级时用于报价（RSKU）创建 */
  defaultProductLevel?: string
  /** 默认材质码（material 字典码或名称）；价格列与行内材质均无法识别时使用 */
  defaultMaterialCode?: string
  /** 旧版价格列选择（保留兼容；不传 priceColumnSelections 时后端按全 factory 处理）。空数组=不选，缺省=全部 */
  selectedPriceColumns?: string[]
  /** 价格列角色选择（优先于 selectedPriceColumns；「不导入」的列不进数组）。空数组=不选，缺省=全部按 factory */
  priceColumnSelections?: PriceColumnSelection[]
  /** 用户在「导入前全量预览」中对原始单元格的编辑项 */
  previewEdits?: PreviewEdit[]
  /** 用户在「导入前全量预览」中标记跳过的 Excel 物理行号（1-based） */
  skipRows?: number[]
  /** 确认导入时把本次映射保存为标准模板（后续同结构表头直接套用，跳过 AI 识别） */
  saveAsTemplate?: boolean
  /** 模板名称（saveAsTemplate=true 时必填） */
  templateName?: string
}

/**
 * Excel AI 辅助导入失败明细。
 */
export interface ExcelAiImportFailure {
  rowIndex: number
  reason: string
  /** 成功行复核提示，排除在失败重试列表外。 */
  reviewOnly?: boolean
}

/**
 * Excel AI 辅助导入受理结果（阶段 3.2：confirm 异步化）。
 * confirm 接口立即返回受理状态，导入在后台批次执行，结果凭 batchId 轮询批次状态获取。
 */
export interface ExcelAiImportSubmitResult {
  batchId: string
  /** 批次导入异步任务 ID（task_type=excel_import） */
  taskId: string
  /** 受理后批次状态（固定 importing） */
  status: string
}

/**
 * Excel AI 辅助导入执行结果。
 */
export interface ExcelAiImportResult {
  batchId: string
  totalRows: number
  successCount: number
  failedCount: number
  /** 跳过行数（说明行/重复表头/已存在跳过），成功+失败+跳过 ≈ 总行数 */
  skippedCount?: number
  taskIds: string[]
  rspuIds: string[]
  /** 异步任务与 RSPU 的配对列表（优先使用；旧 taskIds/rspuIds 数组不保证对齐）。taskId 为 null 表示该 RSPU 无识别任务 */
  tasks?: { taskId: string | null; rspuId: string }[]
  failures: ExcelAiImportFailure[]
}

/**
 * Excel AI 辅助导入批次状态。
 */
export interface ExcelAiImportStatus {
  batchId: string
  fileName: string
  /** 批次状态机：pending → importing → done / failed */
  status: string
  totalRows: number
  successCount: number
  failedCount: number
  /** 已处理行数（success+failed+skipped 终态行聚合），importing 期间前端进度展示用 */
  processedRows?: number
  /** 跳过行数（说明行/重复表头/已存在跳过） */
  skippedCount?: number
  /** 异步任务与 RSPU 的配对列表（用于超时恢复识别进度轮询）。taskId 为 null 表示该 RSPU 无识别任务 */
  tasks?: { taskId: string | null; rspuId: string }[]
  failures: ExcelAiImportFailure[]
  createdAt: string
  updatedAt: string
}

/**
 * Excel AI 辅助导入行级明细（后端 excel_import_row 表）。
 */
export interface ExcelImportRow {
  rowId: number
  batchId: string
  /** Excel 原始行号（表头为 1 起算） */
  excelRowNumber: number
  /** 行类型（product 等） */
  rowType: string
  /** 原始行数据（JSON 字符串） */
  rawData?: string
  /** 行处理状态机：pending → success / failed / skipped */
  status: string
  /** 生成的 RSPU 主键（成功行） */
  generatedRspuId?: string
  /** 失败/跳过原因（skipped 行复用此字段记录跳过原因） */
  failureReason?: string
  /** 失败阶段（解析/建 RSPU/建变体等） */
  failureStage?: string
}

/**
 * Excel AI 导入前全量预览中的单行数据。
 *
 * 以原始表头为视角展示，避免复合映射列（如「型号品名」同时映射到
 * externalCode 与 productName）编辑时产生歧义。
 */
export interface PreviewRowImage {
  contentHash?: string
  /** 图片唯一键，格式 sheetIndex,physicalRowIndex,colIndex,imageIndex */
  imageKey: string
  /** 图片所在原始表头列 */
  columnHeader: string
  /** Base64 缩略图，可直接用于 img src；getPreviewData 返回时可能为 null */
  thumbnailBase64?: string | null
  /** 是否为主图候选（通常为产品图样列） */
  primaryCandidate: boolean
  /** 原始图片大小（字节） */
  byteSize?: number
}

export interface PreviewDataRow {
  entryGroup?: string
  entryRole?: string
  suggestedName?: string
  suggestedFinish?: string
  suggestedStructure?: string
  inherited?: Record<string, string>
  formulaStatus?: Record<string, string>
  colorOptions?: string[]
  /** Excel 物理行号（1-based），与导入失败明细中的 rowIndex 口径一致 */
  rowIndex: number
  /** 源文件中的物理产品起始行 */
  modelStart?: boolean
  /** 分页重复标题、表头或说明行 */
  systemExcluded?: boolean
  /** 原始表头 → 单元格值（按列顺序） */
  rawValues: Record<string, string>
  /** 原始表头 → 系统字段（用于 UI 展示映射关系；未映射列为 null） */
  mappedFieldByHeader: Record<string, string | null>
  /** 该行在 Excel 中的内嵌图片缩略图 */
  images: PreviewRowImage[]
  /** 用户在数据清洗页覆盖到该行的临时图片 key 列表 */
  overrideImageAssetIds?: string[]
}

export interface PreviewDataVariant {
  /** Excel 物理行号（1-based） */
  rowIndex: number
  /** 本行模块/变体示意图，不含产品图样列 */
  images: PreviewRowImage[]
  /** 变体级原始表头 → 单元格值 */
  rawValues: Record<string, string>
  /** 变体级原始表头 → 系统字段 */
  mappedFieldByHeader: Record<string, string | null>
}

export interface PreviewDataGroup {
  /** 商品外部编码（型号） */
  externalCode: string
  /** 清洗预览中解析出的商品名称 */
  productName?: string | null
  /** 商品级原始表头 → 单元格值 */
  productRawValues: Record<string, string>
  /** 商品级原始表头 → 系统字段 */
  productMappedFieldByHeader: Record<string, string | null>
  /** 商品图样列图片；可能锚定在组内后续行 */
  images: PreviewRowImage[]
  /** 商品图片实际所在的 Excel 物理行号 */
  imageRowIndex: number
  /** 用户在数据清洗页覆盖到该商品组的图片 asset ID 列表 */
  overrideImageAssetIds?: string[]
  /** 该商品下的全部变体行 */
  variants: PreviewDataVariant[]
  /** 组内代表行的 Excel 物理行号 */
  representativeRowIndex: number
}

/**
 * Excel AI 导入前全量预览响应。
 */
export interface ExcelAiPreviewDataResponse {
  /** 导入批次号 */
  batchId: string
  /** 总行数 */
  totalRows: number
  /** 原始表头列表（按列顺序） */
  headers: string[]
  /** 商品级字段原始表头 */
  productHeaders: string[]
  /** 变体级字段原始表头 */
  variantHeaders: string[]
  /** 全量数据行（兼容旧接口） */
  rows: PreviewDataRow[]
  /** 按商品聚合后的商品组列表 */
  groups: PreviewDataGroup[]
  /** 批次当前 Preview Revision 指针（P0-B2；尚无快照的旧批次为 null） */
  previewRevision?: number | null
}

/**
 * Excel AI 导入前全量预览中的单元格编辑项。
 *
 * 以原始表头为定位键，后端直接应用到原始数据行对应值。
 */
export interface PreviewEdit {
  /** Excel 物理行号（1-based） */
  rowIndex: number
  /** 原始表头 */
  header: string
  /** 修改后的单元格值；null 表示清空 */
  value: string | null
}

// ==================== 同款合并（决策点②共享主档模型，M4） ====================

/** 疑似同款配对单侧产品信息（归类工作台卡片展示） */
export interface SuspectSideInfo {
  rspuId: string
  rspuCode: string | null
  productName: string | null
  /** 品类路径（JSON 数组字符串，如 ["家具","座椅"]） */
  categoryPath: string | null
  positioningLabel: string | null
  colorPrimaryName: string | null
  primaryImageUrl: string | null
  retailPrice: number | null
  /** 最低出厂价（价格投影；无报价为 null） */
  minFactoryPrice: number | null
  /** 有效报价（RSKU）数 */
  activeRskuCount: number
}

/** 合并历史记录项（GET /products/merge/history） */
export interface MergeHistoryItem {
  /** 合并审计记录 ID（回滚入参） */
  mergeAuditId: number
  sourceRspuId: string
  sourceRspuCode: string | null
  sourceProductName: string | null
  targetRspuId: string
  changedFields?: string[]
  movedVariants?: number
  movedImages?: number
  migratedRskuCount?: number
  movedSupplierRefs?: number
  operator: string
  createdAt: string
  /** 是否已被回滚 */
  rolledBack: boolean
}

/** 疑似同款组（GET /products/merge/suspect-clusters，归类工作台聚合视图） */
export interface SuspectCluster {
  clusterKey: string
  members: SuspectSideInfo[]
  memberCount: number
  /** 组内最高相似度 */
  maxSimilarity: number
  /** 组内配对数 */
  pairCount: number
  /** 组内配对相似度明细（算成员对基准的相似度用） */
  pairs: { rspuId: string; matchedRspuId: string; similarity: number }[]
}

/** 全局待归类配对项（GET /products/merge/suspects，归类工作台） */
export interface SuspectPairItem {
  suspectId: number
  /** 检测侧（合并时的副本） */
  sideA: SuspectSideInfo
  /** 命中侧（合并时的目标） */
  sideB: SuspectSideInfo
  /** 向量相似度（0~1，图片 embedding 余弦距离换算） */
  similarity: number
  createdAt: string
}

/** 批量合并单项结果 */
export interface MergeBatchItemResult {
  sourceRspuId: string
  targetRspuId: string
  ok: boolean
  message?: string
}

/** 批量合并汇总（POST /products/merge/batch） */
export interface MergeBatchResult {
  succeeded: number
  failed: number
  results: MergeBatchItemResult[]
}

/** 变体归并结果（POST /products/{rspuId}/variants/merge） */
export interface VariantMergeResult {
  sourceVariantId: string
  targetVariantId: string
  migratedRskuCount: number
  migratedRskuIds: string[]
  conflictKeepTargetDeleted: string[]
  conflictKeepSourceReplaced: string[]
  movedImageCount: number
}

/** 疑似同款配对项（GET /products/{rspuId}/duplicate-suspects） */
export interface DuplicateSuspectItem {
  suspectId: number
  matchedRspuId: string
  matchedRspuCode: string | null
  matchedProductName: string | null
  similarity: number
  createdAt: string
}

/** 合并预览字段差异项 */
export interface MergeFieldDiff {
  field: string
  label: string
  sourceValue: unknown
  targetValue: unknown
  /** 默认行为 = 仅补空缺：源有值且目标空缺时自动填入 */
  willFill: boolean
}

/** 合并预览 RSKU 冲突项 */
export interface MergeConflictItem {
  rskuId: string
  factoryCode: string
  conflictRskuId: string
}

/** 合并预览结果（POST /products/merge/preview） */
export interface MergePreviewResult {
  sourceRspuId: string
  targetRspuId: string
  fieldDiffs: MergeFieldDiff[]
  conflicts: MergeConflictItem[]
  movedVariantCount: number
  rskuCount: number
  imageCount: number
  /** 副本名下的供应商身份记录数（合并时改指目标） */
  supplierRefCount?: number
}

/** 同款合并请求（POST /products/merge） */
export interface RspuMergeRequest {
  sourceRspuId: string
  targetRspuId: string
  /** 指定这些字段取副本值覆盖目标（白名单字段） */
  takeSourceFields?: string[]
  /** RSKU 冲突裁决：副本 rskuId → keepSource/keepTarget */
  rskuConflictResolutions?: Record<string, 'keepSource' | 'keepTarget'>
}

/** 同款合并结果 */
export interface MergeResult {
  sourceRspuId: string
  targetRspuId: string
  changedFields: string[]
  movedVariantCount: number
  migratedCount: number
  migratedRskuIds: string[]
  conflictKeepTargetDeleted: string[]
  conflictKeepSourceReplaced: string[]
  movedImageCount: number
  /** 改指目标的供应商身份记录数 */
  movedSupplierRefs?: number
  /** 与目标撞身份键被去重删除的副本身份记录数 */
  removedDuplicateSupplierRefs?: number
  message: string
}
