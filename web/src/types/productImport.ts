/**
 * 文档导入失败明细。
 */
export interface DocumentImportFailure {
  pageIndex: number
  reason: string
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
  manualOnly?: boolean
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
 * SINGLE 指定默认品类。MIXED 在新录入任务中按品名匹配启用品类，在旧批次中按候选集预填。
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
  /** MIXED 新录入任务可选优先品类，旧批次需至少两个候选品类。 */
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
  /** MIXED 新录入任务可选优先品类，旧批次需至少两个候选品类。 */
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
  /** MIXED 新录入任务可选优先品类，旧批次需至少两个候选品类。 */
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
  /** 合并图片单元格的原图行号（1-based），仅用于显示来源，取图仍使用本行 imageKey。 */
  sharedFromRow?: number | null
  /** 图片唯一键，格式 sheetIndex,physicalRowIndex,colIndex,imageIndex */
  imageKey: string
  /** 图片所在原始表头列 */
  columnHeader: string
  /** Base64 缩略图，可直接用于 img src；getPreviewData 返回时可能为 null */
  thumbnailBase64?: string | null
  /** 是否为主图候选（通常为产品图样列） */
  primaryCandidate: boolean
  /** 原表木色或色板图片，默认作为规格细节图。 */
  swatch?: boolean
  /** 原始图片大小（字节） */
  byteSize?: number
}

export interface PreviewDataRow {
  /** 合并区域内无法确定商品图时的核对提示。 */
  imageReviewHint?: string | null
  priceDisplays?: Record<string, string>
  rowHint?: 'note' | 'continuation' | 'accessory'
  previousRow?: number
  entryGroup?: string
  entryRole?: string
  suggestedName?: string
  suggestedFinish?: string
  suggestedStructure?: string
  inherited?: Record<string, string>
  formulaStatus?: Record<string, string>
  colorOptions?: string[]
  swatchCode?: string | null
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
  /** 服务端按原表合并关系识别的主型号。完整厂号和图片仍以各原表行为准。 */
  variantModelPrefix?: string | null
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
  /** 仅逐格核实公式原值时提交。 */
  confirmedPrice?: boolean
}
