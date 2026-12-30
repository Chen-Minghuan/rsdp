import type { Ref } from 'vue'
import axios from 'axios'
import { joinEntries, reopenMapping } from '@/api/entryTask'
import { ref, computed } from 'vue'
import type { UploadFileInfo } from 'naive-ui'
import { previewExcelAiImport, previewWorkbookSection, getExcelAiPreviewData } from '@/api/product'
import type {
  ExcelAiMappingResponse, ExcelCategoryMode, PriceColumnImportMode, SheetInfo, PreviewDataGroup,
  PreviewDataRow, PreviewEdit
} from '@/types/product'
import { useExcelImages } from '@/stores/useExcelImages'
import { useExcelCategoryReview } from '@/stores/useExcelCategoryReview'

interface Options {
  fileList: Ref<UploadFileInfo[]>
  uploading: Ref<boolean>
  errorMessage: Ref<string>
  currentStep: Ref<number>
}

/** 按工作表管理预览、映射和清洗状态，切换来源后旧请求不再写入当前预览。 */
export function useExcelPreview({ fileList, uploading, errorMessage, currentStep }: Options) {
  let uploadAbortController: AbortController | null = null
  let previewVersion = 0

  function cancelPreview() {
    previewVersion++
    uploadAbortController?.abort()
    uploadAbortController = null
  }

  const mappingResponse = ref<ExcelAiMappingResponse | null>(null)
  const confirmedMapping = ref<Record<string, string | null>>({})
  /** 品类中文名 → 字典码的用户确认映射（rawValue → dictCode，空字符串表示不映射） */
  const confirmedCategoryMapping = ref<Record<string, string | null>>({})
  const categoryHint = ref<string | null>(null)
  const updateIfExists = ref(false)

  /** 导入方式（SINGLE 单一品类 / MIXED 混合品类），按 Sheet（批次）生效；null = 未选择 */
  const categoryMode = ref<ExcelCategoryMode | null>(null)
  /** MIXED 新录入任务的可选优先品类，旧批次仍限定至少两个候选品类。 */
  const candidateCategoryCodes = ref<string[]>([])

  const selectedPriceColumns = ref<string[]>([])
  /** 价格列导入模式（表头 → factory/sales/none），初始值取后端建议 role，缺省 factory */
  const priceColumnRoles = ref<Record<string, PriceColumnImportMode | 'review'>>({})
  const unconfirmedPriceColumns = computed(() => Object.entries(priceColumnRoles.value)
    .filter(([, role]) => role === 'review').map(([header]) => header))
  /** 文件内全部工作表（多 sheet 时展示切换器；后端未返回时为空数组，按单 sheet 处理） */
  const sheets = ref<SheetInfo[]>([])
  const currentSheetIndex = ref(0)
  const defaultFactoryCode = ref<string>('')
  const defaultShippingFrom = ref<string>('')
  const defaultMoq = ref<number | null>(1)
  /** 默认产品等级（factory_level 字典码）；行内无产品等级时使用，报价（RSKU）创建必填等级 */
  const defaultProductLevel = ref<string | null>(null)
  /** 默认材质码（material 字典码）；价格列与行内材质均无法识别时使用 */
  const defaultMaterialCode = ref<string | null>(null)
  /** 确认导入时把本次映射保存为标准模板（V26：后续同结构表头跳过 AI 识别直接套用） */
  const saveAsTemplate = ref(false)
  const templateName = ref<string>('')

  /** 导入前全量预览数据（原始表头视角，兼容旧接口） */
  const previewData = ref<PreviewDataRow[]>([])
  /** 导入前全量预览数据按商品（externalCode）聚合后的商品组列表 */
  const previewGroups = ref<PreviewDataGroup[]>([])
  /** 商品级字段原始表头 */
  const productHeaders = ref<string[]>([])
  /** 变体级字段原始表头 */
  const variantHeaders = ref<string[]>([])
  /** 用户对预览数据的编辑项：以 rowIndex + header 为键 */
  const previewEdits = ref<Record<string, PreviewEdit>>({})
  /** 用户在数据清洗页标记跳过的 Excel 物理行号（1-based） */
  const skippedRows = ref<Set<number>>(new Set())

  const {
    rowImageOverrides,
    getRowImageOverrides,
    uploadRowImage,
    setRowImageOverridesLocal,
    removeRowImage,
    cloneRowImages
  } = useExcelImages()

  function setPreviewLayout(response: import('@/types/product').ExcelAiPreviewDataResponse) {
    previewData.value = response.rows
    previewGroups.value = response.groups ?? []
    productHeaders.value = response.productHeaders ?? []
    variantHeaders.value = response.variantHeaders ?? []
  }

  const selectedFile = computed(() => {
    const item = fileList.value[0]
    return item?.file ?? null
  })
  const hasSelectedFile = computed(() => selectedFile.value !== null)
  /** 当前导入的工作表名（结果页/失败明细展示用；单 sheet 或后端未返回时为空串） */
  const currentSheetName = computed(() => {
    const sheet = sheets.value.find(s => s.index === currentSheetIndex.value)
    return sheet?.name ?? ''
  })

  const {
    rowCategorySelections,
    suggestedCategoryCodes,
    rowCategorySourceTags,
    systemFilteredRows,
    userEditedCategoryRows,
    classifyingCategories,
    currentRevision,
    categoryRevisionDirty,
    setRowCategory,
    setGroupCategory,
    setGroupsCategory,
    materializeCategoryRevision,
    resetRowCategoryState,
    classifyRowCategories
  } = useExcelCategoryReview({
    skippedRows,
    mappingResponse,
    categoryMode,
    confirmedMapping,
    confirmedCategoryMapping,
    categoryHint,
    candidateCategoryCodes,
    previewEdits,
    errorMessage,
    currentSheetName
  })

  const MAX_FILE_SIZE_BYTES = 500 * 1024 * 1024

  function isExcelFile(file: File): boolean {
    const name = file.name.toLowerCase()
    return name.endsWith('.xlsx') || name.endsWith('.xls') || name.endsWith('.csv')
  }

  async function handlePreview() {
    if (uploading.value) return
    const file = selectedFile.value
    if (!file) {
      errorMessage.value = '请先选择 Excel 文件'
      return
    }
    if (!isExcelFile(file)) {
      errorMessage.value = '仅支持 .xlsx / .xls / .csv 文件'
      return
    }
    if (file.size > MAX_FILE_SIZE_BYTES) {
      errorMessage.value = 'Excel 文件大小不能超过 500MB'
      return
    }
    if (fileList.value.length > 1) {
      uploading.value = true
      errorMessage.value = ''
      const sources: ExcelAiMappingResponse[] = []
      cancelPreview()
      const controller = new AbortController()
      uploadAbortController = controller
      try {
        let factory = defaultFactoryCode.value
        for (const item of fileList.value) {
          if (!item.file || !isExcelFile(item.file) || item.file.size > MAX_FILE_SIZE_BYTES || /\.csv$/i.test(item.name)) {
            throw new Error('联合处理仅支持有效的 Excel 工作簿，每份不超过 500MB')
          }
          const source = await previewExcelAiImport(item.file, 0, controller.signal)
          if (factory && source.suggestedFactoryCode && factory !== source.suggestedFactoryCode) {
            throw new Error(item.name + ' 的工厂与同批资料不一致，请分开处理')
          }
          factory ||= source.suggestedFactoryCode ?? ''
          sources.push(source)
        }
        if (!factory) throw new Error('未匹配到工厂，请先选择本批文件的工厂')
        if (controller.signal.aborted) return
        await joinEntries(factory, sources.map(source => source.batchId))
        if (controller.signal.aborted) return
        defaultFactoryCode.value = factory
        await openLinkedSource(sources[0].batchId)
      } catch (error) {
        if (!controller.signal.aborted) errorMessage.value = error instanceof Error ? error.message : '联合核对失败'
      } finally {
        if (uploadAbortController === controller) {
          uploadAbortController = null
          uploading.value = false
        }
      }
      return
    }
    await runPreview(file, 0)
  }

  const previewSource = computed(() => mappingResponse.value?.reusableWorkbook
    ? mappingResponse.value.batchId : selectedFile.value)

  /**
   * 用同一文件按指定 sheet 重新预览，并重建映射确认状态。
   * 切换 sheet 时调用：原 sheet 的确认状态不保留，导入按当前 sheet 建独立批次。
   */
  async function handleSwitchSheet(sheetIndex: number) {
    const source = previewSource.value
    if (!source || uploading.value || sheetIndex === currentSheetIndex.value) {
      return
    }
    await runPreview(source, sheetIndex)
  }

  async function switchSection(index: number) {
    const source = previewSource.value
    if (!source || uploading.value || index === mappingResponse.value?.sectionIndex) return
    await runPreview(source, currentSheetIndex.value, index)
  }

  /**
   * 预览指定 sheet 并按响应重建全部映射确认状态（字段映射/品类归一/价格列角色）。
   */
  async function openLinkedSource(id: string) {
    await runPreview(id, 0, 0, true)
  }

  async function runPreview(source: File | string, sheetIndex: number, sectionIndex = 0, linked = false) {
    errorMessage.value = ''
    uploading.value = true
    cancelPreview()
    const controller = new AbortController()
    uploadAbortController = controller

    try {
      const result = linked ? await reopenMapping(String(source)) : typeof source === 'string'
        ? await previewWorkbookSection(source, sheetIndex, sectionIndex, controller.signal)
        : await previewExcelAiImport(source, sheetIndex, controller.signal, sectionIndex)
      if (controller.signal.aborted) return
      if (result.entryTask) {
        if (result.suggestedFactoryCode && defaultFactoryCode.value && result.suggestedFactoryCode !== defaultFactoryCode.value) {
          errorMessage.value = '文件内工厂与所选工厂不一致，请核对后重新上传'
          return
        }
        defaultFactoryCode.value = result.suggestedFactoryCode || defaultFactoryCode.value
        updateIfExists.value = false
      }
      mappingResponse.value = result
      sheets.value = result.sheets ?? []
      currentSheetIndex.value = result.sheetIndex ?? sheetIndex
      confirmedMapping.value = { ...result.suggestedMapping }
      // 品类归一初始值取后端建议码
      confirmedCategoryMapping.value = Object.fromEntries(
        (result.categoryMappings || []).map(c => [c.rawValue, c.suggestedCode])
      )
      // 历史预览可能没有角色。新预览中的 review 保留为未选择状态。
      priceColumnRoles.value = Object.fromEntries(
        (result.priceColumns || []).map(p => [p.header, p.role ?? 'factory'])
      )
      selectedPriceColumns.value = (result.priceColumns || [])
        .filter(p => p.role !== 'review' && p.role !== 'none').map(p => p.header)
      // 导入方式 per-sheet 生效：切换 sheet / 重新预览即新批次，重置方式与行级品类状态
      categoryMode.value = result.entryTask ? 'MIXED' : null
      candidateCategoryCodes.value = []
      resetRowCategoryState()
      // P0-B2：预览即生成首版 immutable Snapshot（revision=1）
      currentRevision.value = result.previewRevision ?? null
      categoryRevisionDirty.value = !!result.entryTask
      // 加载全量预览数据并清空上次编辑
      await loadPreviewData(result.batchId)
      if (!controller.signal.aborted) currentStep.value = 2
    } catch (e) {
      if (controller.signal.aborted) return
      if (axios.isCancel(e)) {
        errorMessage.value = '上传已取消'
      } else {
        errorMessage.value = e instanceof Error ? e.message : '预览失败'
      }
    } finally {
      if (uploadAbortController === controller) {
        uploading.value = false
        uploadAbortController = null
      }
    }
  }

  /**
   * 加载导入前全量预览数据，并清空已有编辑缓存。
   */
  async function loadPreviewData(batchId: string) {
    const version = ++previewVersion
    const response = await getExcelAiPreviewData(batchId)
    if (version !== previewVersion) return
    setPreviewLayout(response)
    previewEdits.value = {}
    skippedRows.value = new Set()
    const overrides: Record<number, string[]> = {}
    for (const row of response.rows) {
      if (row.overrideImageAssetIds && row.overrideImageAssetIds.length > 0) {
        overrides[row.rowIndex] = row.overrideImageAssetIds
      }
    }
    rowImageOverrides.value = overrides
  }

  /**
   * 更新单个单元格的编辑项。
   *
   * @param rowIndex Excel 物理行号（1-based）
   * @param header 原始表头
   * @param value 修改后的值；null 表示清空
   */
  function updatePreviewEdit(rowIndex: number, header: string, value: string | null) {
    const key = `${rowIndex}:${header}`
    previewEdits.value[key] = { rowIndex, header, value }
    categoryRevisionDirty.value = true
  }

  /** 恢复原值时删除覆盖项，显式 null 则表示本次清空。 */
  function restorePreviewCell(rowIndex: number, header: string) {
    const key = `${rowIndex}:${header}`
    if (!previewEdits.value[key]) return
    delete previewEdits.value[key]
    categoryRevisionDirty.value = true
  }

  /**
   * 切换某行的跳过状态。
   *
   * @param rowIndex Excel 物理行号（1-based）
   */
  function toggleSkipRow(rowIndex: number) {
    setRowsSkipped([rowIndex], !skippedRows.value.has(rowIndex))
  }

  /** 设置所选商品的全部变体行是否参与本次导入。 */
  function setRowsSkipped(rowIndexes: number[], skipped: boolean) {
    if (rowIndexes.length === 0) return
    const next = new Set(skippedRows.value)
    for (const rowIndex of rowIndexes) {
      if (skipped) {
        next.add(rowIndex)
      } else {
        next.delete(rowIndex)
      }
    }
    skippedRows.value = next
    categoryRevisionDirty.value = true
  }

  /**
   * 判断某行是否被标记为跳过。
   */
  function isSkippedRow(rowIndex: number): boolean {
    return skippedRows.value.has(rowIndex)
  }

  /**
   * 按列批量填充默认值：把指定表头列所有空单元格设为默认值。
   *
   * @param header 原始表头
   * @param defaultValue 默认值
   */
  function fillDefaultValue(header: string, defaultValue: string) {
    for (const row of previewData.value) {
      const current = getPreviewCellValue(row, header)
      if (current === '' || current == null) {
        updatePreviewEdit(row.rowIndex, header, defaultValue)
      }
    }
  }

  /**
   * 获取单元格当前应展示的值：优先取用户编辑，否则取原始值。
   */
  function getPreviewCellValue(row: PreviewDataRow, header: string): string | null {
    const edit = previewEdits.value[`${row.rowIndex}:${header}`]
    if (edit) {
      return edit.value
    }
    return row.rawValues[header] ?? null
  }

  return {
    cancelPreview,
    mappingResponse, confirmedMapping, confirmedCategoryMapping, categoryHint, categoryMode,
    candidateCategoryCodes, rowCategorySelections, suggestedCategoryCodes, rowCategorySourceTags,
    systemFilteredRows, classifyingCategories, currentRevision, categoryRevisionDirty, updateIfExists,
    selectedPriceColumns, priceColumnRoles, unconfirmedPriceColumns, sheets, currentSheetIndex,
    currentSheetName, defaultFactoryCode, defaultShippingFrom, defaultMoq, defaultProductLevel,
    defaultMaterialCode, saveAsTemplate, templateName, previewData, previewGroups, productHeaders,
    variantHeaders, previewEdits, skippedRows, rowImageOverrides, hasSelectedFile, handlePreview,
    openLinkedSource, handleSwitchSheet, switchSection, loadPreviewData, setPreviewLayout,
    userEditedCategoryRows, updatePreviewEdit, restorePreviewCell, toggleSkipRow, setRowsSkipped, isSkippedRow,
    setRowCategory, setGroupCategory, setGroupsCategory, materializeCategoryRevision,
    resetRowCategoryState, classifyRowCategories, fillDefaultValue, getPreviewCellValue,
    getRowImageOverrides, uploadRowImage, setRowImageOverridesLocal, removeRowImage, cloneRowImages
  }
}
