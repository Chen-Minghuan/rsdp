import { apiClient, uploadClient, type ApiResult } from './client'
import type { ProductBatchSalePriceRequest, ProductBatchSalePriceRow } from '@/types/product'
import type { DocumentImportResult, DocumentImportSubmitResult, DuplicateSuspectItem, SuspectPairItem, SuspectCluster, MergeHistoryItem, MergeBatchResult, VariantMergeResult, ExcelAiCategoryRevisionRequest, ExcelAiCategoryRevisionResponse, ExcelAiClassifyCategoriesRequest, ExcelAiClassifyCategoriesResponse, ExcelAiImportStatus, ExcelAiImportSubmitResult, ExcelAiMappingRequest, ExcelAiMappingResponse, ExcelAiPreviewDataResponse, ExcelImportRow, FactoryProductEntryResult, ManualProductEntryResult, MergePreviewResult, MergeResult, PageResult, PreviewRowImage, ProductDetail, ProductListParams, ProductSummary, ProductUpdateRequest, RspuMergeRequest, SpuStatusCounts } from '@/types/product'
import type { ProductEntryResult } from '@/types/task'

export interface ApiOptions {
  signal?: AbortSignal
}

/**
 * 一图多产品区域检测：AI 检测图内每个产品的位置框、预估品类与产品旁说明文字。
 *
 * @param file 单张产品图片
 * @param signal 可选的 AbortSignal，用于取消请求（组件卸载/弹窗关闭时 abort）
 * @returns 检测到的产品区域列表
 */
export async function detectProductRegions(file: File, signal?: AbortSignal): Promise<RegionProduct[]> {
  const formData = new FormData()
  formData.append('image', file)
  const { data: result } = await uploadClient.post<ApiResult<RegionProduct[]>>(
    '/v1/products/entry/detect-regions',
    formData,
    { signal }
  )
  return result.data
}

/**
 * 按选中的产品区域拆分建档：每个区域裁剪后独立创建产品与识别任务。
 *
 * @param file 原图（与 detectProductRegions 同一张）
 * @param regions 选中的产品区域
 * @param signal 可选的 AbortSignal，用于取消请求（组件卸载/弹窗关闭时 abort）
 * @returns 每个区域的录入结果（与传入顺序一致）
 */
export async function entryByRegions(file: File, regions: RegionSelection[], signal?: AbortSignal): Promise<ProductEntryResult[]> {
  const formData = new FormData()
  formData.append('image', file)
  formData.append('regions', JSON.stringify({ regions }))
  const { data: result } = await uploadClient.post<ApiResult<ProductEntryResult[]>>(
    '/v1/products/entry/by-regions',
    formData,
    { signal }
  )
  return result.data
}

/** 图内检测到的单个产品区域。 */
export interface RegionProduct {
  bbox: { x: number; y: number; width: number; height: number }
  estimatedCategory: string | null
  nearbyText: { productName?: string | null; dimensionText?: string | null } | null
}

/** 拆分导入的单个区域选择。 */
export interface RegionSelection {
  bbox: { x: number; y: number; width: number; height: number }
  categoryCode?: string
  productName?: string
  dimensionText?: string
}

/**
 * 新品录入：上传多张产品图片。
 *
 * @param files 图片文件列表，第一张作为主图
 * @param categoryCode 品类码，如 FS/DT/CB
 * @param signal 可选的 AbortSignal，用于取消请求
 * @param force 跳过图片内容查重（用户确认"仍然导入"时传 true）
 * @param details 这组图片对应的商品说明、成品尺寸和首图确认的主体
 * @returns 任务信息
 */
export async function uploadProductImages(files: File[], categoryCode?: string, signal?: AbortSignal, force?: boolean,
  details?: { description?: string; dimensions?: string; subjectImage?: File | null }): Promise<ProductEntryResult> {
  const formData = new FormData()
  files.forEach(file => formData.append('images', file))
  if (categoryCode) {
    formData.append('categoryCode', categoryCode)
  }
  if (force) {
    formData.append('force', 'true')
  }
  if (details?.description?.trim()) formData.append('description', details.description.trim())
  if (details?.dimensions?.trim()) formData.append('dimensions', details.dimensions.trim())
  if (details?.subjectImage) formData.append('subjectImage', details.subjectImage)

  const { data: result } = await uploadClient.post<ApiResult<ProductEntryResult>>(
    '/v1/products/entry',
    formData,
    { signal }
  )
  return result.data
}

/**
 * 查询产品列表。
 *
 * @param params 查询参数
 * @returns 分页结果
 */
export async function listProducts(params: ProductListParams, options?: ApiOptions): Promise<PageResult<ProductSummary>> {
  const { data: result } = await apiClient.get<ApiResult<PageResult<ProductSummary>>>('/v1/products', { params, signal: options?.signal })
  return result.data
}

/** 上传参考图，返回商品列表可用于分页和筛选的临时搜索 ID。 */
export async function startProductImageSearch(image: File, options?: ApiOptions): Promise<string> {
  const body = new FormData()
  body.append('image', image)
  const { data: result } = await uploadClient.post<ApiResult<string>>('/v1/products/image-search', body, options)
  return result.data
}

/**
 * 商品列表状态页签统计（出售中/仓库中/已售罄/回收站）。
 *
 * @param params 查询条件（statusTab 忽略）
 * @returns 各页签数量
 */
export async function getProductStatusCounts(params: ProductListParams, options?: ApiOptions): Promise<SpuStatusCounts> {
  const { data: result } = await apiClient.get<ApiResult<SpuStatusCounts>>('/v1/products/status-counts', { params, signal: options?.signal })
  return result.data
}

/**
 * 修改产品销售状态（上架 active / 下架 inactive）。
 *
 * @param rspuId RSPU ID
 * @param status 目标状态
 */
export async function updateProductStatus(rspuId: string, status: 'active' | 'inactive'): Promise<void> {
  await updateProduct(rspuId, { status })
}

/** 预览所选商品按系数设置的销售价。 */
export async function previewBatchSalePrice(request: ProductBatchSalePriceRequest): Promise<ProductBatchSalePriceRow[]> {
  const { data: result } = await apiClient.post<ApiResult<ProductBatchSalePriceRow[]>>(
    '/v1/products/batch-sale-price/preview', request
  )
  return result.data
}

/** 将按系数计算的售价写入所选商品的主档。 */
export async function applyBatchSalePrice(request: ProductBatchSalePriceRequest): Promise<ProductBatchSalePriceRow[]> {
  const { data: result } = await apiClient.put<ApiResult<ProductBatchSalePriceRow[]>>(
    '/v1/products/batch-sale-price', request
  )
  return result.data
}

/**
 * 查询产品详情。
 *
 * @param rspuId RSPU ID
 * @returns 产品详情
 */
export async function getProductDetail(rspuId: string, options?: ApiOptions): Promise<ProductDetail> {
  const { data: result } = await apiClient.get<ApiResult<ProductDetail>>(`/v1/products/${rspuId}`, { signal: options?.signal })
  return result.data
}

/**
 * 重新触发产品 AI 识别（识别中产品的手动重试入口）。
 *
 * @param rspuId RSPU ID
 * @returns 新建识别任务信息（taskId）
 */
export async function reRecognizeProduct(rspuId: string): Promise<{ taskId: string; message: string }> {
  const { data: result } = await apiClient.post<ApiResult<{ taskId: string; message: string }>>(
    `/v1/products/${rspuId}/re-recognize`
  )
  return result.data
}

/**
 * 查询产品的 pending 疑似同款配对（合并候选）。
 *
 * @param rspuId RSPU ID
 * @returns 配对列表（含命中产品的编码与品名）
 */
export async function getDuplicateSuspects(rspuId: string): Promise<DuplicateSuspectItem[]> {
  const { data: result } = await apiClient.get<ApiResult<DuplicateSuspectItem[]>>(
    `/v1/products/${rspuId}/duplicate-suspects`
  )
  return result.data
}

/**
 * 合并预览（只读）：字段差异 + 变体映射计划 + RSKU 冲突清单。
 *
 * @param request 仅需 sourceRspuId/targetRspuId
 * @returns 预览结果
 */
export async function previewMerge(request: RspuMergeRequest): Promise<MergePreviewResult> {
  const { data: result } = await apiClient.post<ApiResult<MergePreviewResult>>(
    '/v1/products/merge/preview', request
  )
  return result.data
}

/**
 * 同款产品合并：把重复副本合并到目标 RSPU（副本迁空后软删进回收站）。
 *
 * @param request 合并请求（副本/目标 + 字段覆盖选择 + RSKU 冲突裁决）
 * @returns 合并结果统计
 */
export async function mergeProducts(request: RspuMergeRequest): Promise<MergeResult> {
  const { data: result } = await apiClient.post<ApiResult<MergeResult>>(
    '/v1/products/merge', request
  )
  return result.data
}

/**
 * 全局待归类队列（归类工作台）：所有 pending 疑似同款配对。
 *
 * @returns 配对列表（含双侧产品编码/品名/相似度）
 */
export async function listAllPendingSuspects(): Promise<SuspectPairItem[]> {
  const { data: result } = await apiClient.get<ApiResult<SuspectPairItem[]>>(
    '/v1/products/merge/suspects'
  )
  return result.data
}

/**
 * 疑似同款组聚合（归类工作台 V2）：多个互为同款的产品按连通性聚成一组。
 *
 * @returns 同款组列表（members/maxSimilarity/pairCount，按最高相似度降序）
 */
export async function listSuspectClusters(): Promise<SuspectCluster[]> {
  const { data: result } = await apiClient.get<ApiResult<SuspectCluster[]>>(
    '/v1/products/merge/suspect-clusters'
  )
  return result.data
}

/**
 * 合并历史（归类工作台）：历史合并记录，新→旧。
 *
 * @returns 合并历史列表
 */
export async function listMergeHistory(): Promise<MergeHistoryItem[]> {
  const { data: result } = await apiClient.get<ApiResult<MergeHistoryItem[]>>(
    '/v1/products/merge/history'
  )
  return result.data
}

/**
 * 取消合并（回滚）：副本从回收站恢复，变体/报价/图片/供应商身份改挂回副本。
 *
 * @param mergeAuditId 合并审计记录 ID
 * @returns 回滚结果
 */
export async function rollbackMerge(mergeAuditId: number): Promise<{ message: string }> {
  const { data: result } = await apiClient.post<ApiResult<{ message: string }>>(
    `/v1/products/merge/${mergeAuditId}/rollback`
  )
  return result.data
}

/**
 * 人工排除疑似同款配对（确认不是同款）。
 *
 * @param suspectId 配对记录 ID
 */
export async function dismissSuspect(suspectId: number): Promise<void> {
  await apiClient.post<ApiResult<void>>(`/v1/products/merge/suspects/${suspectId}/dismiss`)
}

/**
 * 批量同款合并（逐项独立事务，单项失败不影响其余项）。
 *
 * @param items 合并项列表
 * @returns 汇总（succeeded/failed/results）
 */
export async function batchMergeProducts(items: RspuMergeRequest[]): Promise<MergeBatchResult> {
  const { data: result } = await apiClient.post<ApiResult<MergeBatchResult>>(
    '/v1/products/merge/batch', { items }
  )
  return result.data
}

/**
 * 变体归并（同一产品下语义重复变体收口）。
 *
 * @param rspuId 所属产品 ID
 * @param request 源/目标变体 + RSKU 冲突裁决
 * @returns 归并结果统计
 */
export async function mergeVariants(
  rspuId: string,
  request: { sourceVariantId: string; targetVariantId: string; rskuConflictResolutions?: Record<string, string> }
): Promise<VariantMergeResult> {
  const { data: result } = await apiClient.post<ApiResult<VariantMergeResult>>(
    `/v1/products/${rspuId}/variants/merge`, request
  )
  return result.data
}

/**
 * 更新产品元数据。
 *
 * @param rspuId RSPU ID
 * @param request 更新请求
 */
export async function updateProduct(rspuId: string, request: ProductUpdateRequest): Promise<string | undefined> {
  const { data } = await apiClient.put<ApiResult<void>>(`/v1/products/${rspuId}`, request)
  return data.message === 'success' ? undefined : data.message
}

/**
 * 六维标签单维度修正（PATCH 单字段，替代整对象读-改-写 PUT，消除并发 lost update）。
 *
 * @param rspuId RSPU ID
 * @param dimKey 维度键（A/B/C/D/E/F）
 * @param value  维度值；null 表示清除该维度
 */
export async function patchProductSixDimTag(rspuId: string, dimKey: string, value: string[]): Promise<string | undefined> {
  const { data } = await apiClient.patch<ApiResult<void>>(`/v1/products/${rspuId}/six-dim-tags`, { dimKey, value })
  return data.message === 'success' ? undefined : data.message
}

/**
 * 软删除产品。
 *
 * @param rspuId RSPU ID
 */
export async function deleteProduct(rspuId: string): Promise<void> {
  await apiClient.delete<ApiResult<void>>(`/v1/products/${rspuId}`)
}

/**
 * 从回收站恢复产品（连带恢复级联软删的变体/报价/图片/搭配关系）。
 *
 * @param rspuId RSPU ID
 */
export async function restoreProduct(rspuId: string): Promise<void> {
  await apiClient.post<ApiResult<void>>(`/v1/products/${rspuId}/restore`)
}

/**
 * 彻底删除回收站中的产品（物理删除 + 清理存储文件，仅 ADMIN，不可恢复）。
 *
 * @param rspuId RSPU ID
 */
export async function permanentDeleteProduct(rspuId: string): Promise<void> {
  await apiClient.delete<ApiResult<void>>(`/v1/products/${rspuId}/permanent`)
}

/**
 * 批量软删除结果。
 */
export interface ProductBatchDeleteResult {
  /** 成功删除数量 */
  deletedCount: number
  /** 失败数量 */
  failedCount: number
  /** 失败明细 */
  failures: Array<{ rspuId: string; reason: string }>
}

/**
 * 批量软删除产品（单次最多 100 个）。单个失败不影响其他产品，失败明细逐个返回。
 *
 * @param rspuIds 待删除的 RSPU ID 列表
 * @returns 删除结果（成功数 + 失败明细）
 */
export async function batchDeleteProducts(rspuIds: string[]): Promise<ProductBatchDeleteResult> {
  const { data: result } = await apiClient.post<ApiResult<ProductBatchDeleteResult>>(
    '/v1/products/batch-delete',
    { rspuIds }
  )
  return result.data
}

/**
 * 工厂单条录入：一次性创建 RSPU + 默认变体 + 首条 RSKU。
 *
 * @param formData multipart/form-data，包含 request (JSON 字符串) 与 images
 * @returns 创建结果
 */
export async function factoryEntry(formData: FormData, requestId: string): Promise<FactoryProductEntryResult> {
  const { data: result } = await uploadClient.post<ApiResult<FactoryProductEntryResult>>(
    '/v1/products/factory-entry',
    formData,
    { headers: { 'Idempotency-Key': requestId } }
  )
  return result.data
}

/**
 * 传统手工录入：一次性创建 RSPU + 默认变体（不调用 AI、不关联工厂报价）。
 *
 * @param formData multipart/form-data，包含 request (JSON 字符串) 与 images（可选）
 * @returns 创建结果
 */
export async function manualEntry(formData: FormData): Promise<ManualProductEntryResult> {
  const { data: result } = await uploadClient.post<ApiResult<ManualProductEntryResult>>(
    '/v1/products/manual-entry',
    formData
  )
  return result.data
}

/**
 * 从 PDF 文档批量导入产品（阶段 3.1 异步化：校验 + 建批次后立即返回 batchId，
 * 处理进度走 getDocumentImportBatch 轮询）。
 *
 * @param file PDF 文件
 * @param categoryHint 品类提示，如 SF/TB/FC
 * @param signal 可选的 AbortSignal，用于取消请求
 * @returns 提交结果（batchId）
 */
export async function importProductsFromDocument(file: File, categoryHint?: string, signal?: AbortSignal): Promise<DocumentImportSubmitResult> {
  const formData = new FormData()
  formData.append('file', file)
  if (categoryHint) {
    formData.append('categoryHint', categoryHint)
  }

  const { data: result } = await uploadClient.post<ApiResult<DocumentImportSubmitResult>>(
    '/v1/products/document-import',
    formData,
    { signal }
  )
  return result.data
}

/**
 * 查询文档导入批次状态/进度/结果（含 taskIds/rspuIds 配对，供继续轮询各产品识别任务）。
 *
 * @param batchId 批次号
 * @param signal 可选的 AbortSignal
 */
export async function getDocumentImportBatch(batchId: string, signal?: AbortSignal): Promise<DocumentImportResult> {
  const { data: result } = await apiClient.get<ApiResult<DocumentImportResult>>(
    `/v1/products/document-import/${batchId}`,
    { signal }
  )
  return result.data
}

/**
 * Excel AI 辅助导入：上传文件并预览字段映射。
 *
 * @param file Excel 文件
 * @param sheetIndex 可选，预览的工作表索引（默认 0），多 sheet 文件切换时使用
 * @param signal 可选的 AbortSignal，用于取消请求
 */
export async function previewExcelAiImport(file: File, sheetIndex?: number, signal?: AbortSignal, sectionIndex = 0): Promise<ExcelAiMappingResponse> {
  const formData = new FormData()
  formData.append('file', file)
  formData.append('sectionIndex', String(sectionIndex))
  if (sheetIndex !== undefined) {
    formData.append('sheetIndex', String(sheetIndex))
  }

  const { data: result } = await uploadClient.post<ApiResult<ExcelAiMappingResponse>>(
    '/v1/products/entry-tasks/excel',
    formData,
    { signal }
  )
  return result.data
}

/** 原件已在服务端，切换工作表或区段只提交来源批次和物理位置。 */
export async function previewWorkbookSection(batchId: string, sheetIndex: number, sectionIndex: number, signal?: AbortSignal): Promise<ExcelAiMappingResponse> {
  const { data: result } = await uploadClient.post<ApiResult<ExcelAiMappingResponse>>(
    `/v1/products/entry-tasks/excel/${encodeURIComponent(batchId)}/sections`,
    null,
    { params: { sheetIndex, sectionIndex }, signal }
  )
  return result.data
}

/**
 * Excel AI 辅助导入：确认映射并受理导入（阶段 3.2 异步化）。
 *
 * 接口立即返回受理状态（batchId/taskId/importing），导入在后台批次执行；
 * 结果凭 batchId 轮询批次状态接口获取，不再同步等待导入结果。
 * 保留 uploadClient（300s 超时）无实际必要但无害：confirm 只做短 DB 写入，正常秒级返回。
 */
export async function confirmExcelAiImport(request: ExcelAiMappingRequest, signal?: AbortSignal): Promise<ExcelAiImportSubmitResult> {
  const { data: result } = await uploadClient.post<ApiResult<ExcelAiImportSubmitResult>>(
    '/v1/products/excel-ai-import/import',
    request,
    { signal }
  )
  return result.data
}

/**
 * Excel AI 辅助导入：获取导入前全量预览数据（含原始表头与映射关系）。
 *
 * @param batchId 预览批次号
 */
export async function getExcelAiPreviewData(batchId: string, mapping?: Record<string, string>): Promise<ExcelAiPreviewDataResponse> {
  // 预览接口只返回轻量图片元数据，缩略图按行懒加载，超时保持默认即可
  const path = `/v1/products/excel-ai-import/${batchId}/preview-data`
  const { data: result } = mapping
    ? await apiClient.post<ApiResult<ExcelAiPreviewDataResponse>>(path, mapping)
    : await apiClient.get<ApiResult<ExcelAiPreviewDataResponse>>(path)
  return result.data
}

/**
 * Excel AI 辅助导入：懒加载指定预览行的内嵌图片缩略图。
 *
 * @param batchId  预览批次号
 * @param rowIndex Excel 展示行号（1-based）
 */
export async function getExcelAiPreviewRowImages(
  batchId: string,
  rowIndex: number
): Promise<PreviewRowImage[]> {
  const { data: result } = await apiClient.get<ApiResult<PreviewRowImage[]>>(
    `/v1/products/excel-ai-import/${batchId}/preview-data/rows/${rowIndex}/images`
  )
  return result.data
}

/**
 * Excel AI 辅助导入：上传本地图片作为某行的覆盖图片。
 *
 * @param batchId 预览批次号
 * @param file    图片文件
 */
export async function uploadExcelAiPreviewImage(
  batchId: string,
  file: File
): Promise<string> {
  const formData = new FormData()
  formData.append('file', file)
  const { data: result } = await uploadClient.post<ApiResult<string>>(
    `/v1/products/excel-ai-import/${batchId}/preview-images`,
    formData
  )
  return result.data
}

/**
 * Excel AI 辅助导入：读取数据清洗阶段上传的临时图片 URL。
 *
 * @param batchId      预览批次号
 * @param tempImageKey 临时图片 key
 */
export function getExcelAiPreviewImageUrl(batchId: string, tempImageKey: string): string {
  return `/api/v1/products/excel-ai-import/${batchId}/preview-images/${tempImageKey}`
}

/**
 * Excel AI 辅助导入：设置某行的用户覆盖图片列表。
 *
 * @param batchId       预览批次号
 * @param rowIndex      Excel 展示行号（1-based）
 * @param tempImageKeys 临时图片 key 列表
 */
export async function setExcelAiRowImageOverrides(
  batchId: string,
  rowIndex: number,
  tempImageKeys: string[]
): Promise<void> {
  await apiClient.put<ApiResult<void>>(
    `/v1/products/excel-ai-import/${batchId}/rows/${rowIndex}/images`,
    { tempImageKeys }
  )
}

/**
 * Excel AI 辅助导入：将源行的全部图片克隆到目标行的覆盖图列表。
 *
 * @param batchId        预览批次号
 * @param sourceRowIndex 源行号（1-based）
 * @param targetRowIndex 目标行号（1-based）
 */
export async function cloneExcelAiRowImages(
  batchId: string,
  sourceRowIndex: number,
  targetRowIndex: number
): Promise<string[]> {
  const { data: result } = await apiClient.post<ApiResult<string[]>>(
    `/v1/products/excel-ai-import/${batchId}/rows/${sourceRowIndex}/clone-images-to/${targetRowIndex}`
  )
  return result.data
}

/**
 * Excel AI 辅助导入：行级品类预分类（进入数据清洗页时调用，幂等）。
 *
 * SINGLE 只做行内类别列确定性归一 + 默认品类兜底（不调 AI）；
 * MIXED 在候选集约束下做 AI 逐行分类。返回的建议仅作前端预填展示。
 *
 * @param batchId 预览批次号
 * @param request 预分类请求（导入方式 + 默认品类/候选集 + 确认映射）
 */
export async function classifyExcelAiRowCategories(
  batchId: string,
  request: ExcelAiClassifyCategoriesRequest
): Promise<ExcelAiClassifyCategoriesResponse> {
  const { data: result } = await apiClient.post<ApiResult<ExcelAiClassifyCategoriesResponse>>(
    `/v1/products/excel-ai-import/${batchId}/classify-categories`,
    request
  )
  return result.data
}

/**
 * 品类 Preview Edit 命令（P0-B2）：导入方式/默认品类/候选品类/行级最终品类的修改
 * 物化为新的 immutable Revision；409 preview_revision_conflict 时调用方需提示刷新。
 *
 * @param batchId 预览批次号
 * @param request 编辑命令（携带 expectedRevision 乐观锁）
 */
export async function applyExcelAiCategoryRevision(
  batchId: string,
  request: ExcelAiCategoryRevisionRequest
): Promise<ExcelAiCategoryRevisionResponse> {
  const { data: result } = await apiClient.post<ApiResult<ExcelAiCategoryRevisionResponse>>(
    `/v1/products/excel-ai-import/${batchId}/category-revision`,
    request,
    { timeout: 90000 }
  )
  return result.data
}

/**
 * 查询 Excel AI 辅助导入批次状态。
 */
export async function getExcelAiImportStatus(batchId: string): Promise<ExcelAiImportStatus> {
  const { data: result } = await apiClient.get<ApiResult<ExcelAiImportStatus>>(
    `/v1/products/excel-ai-import/${batchId}`
  )
  return result.data
}

/**
 * 查询 Excel AI 辅助导入批次的行级明细（每行状态/原始值/失败或跳过原因）。
 */
export async function getExcelAiImportRows(batchId: string): Promise<ExcelImportRow[]> {
  const { data: result } = await apiClient.get<ApiResult<ExcelImportRow[]>>(
    `/v1/products/excel-ai-import/${batchId}/rows`
  )
  return result.data
}
