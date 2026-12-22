export type * from './productImport'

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
  aiStatus?: string
  entryBatch?: string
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
