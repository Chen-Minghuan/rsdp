import { ref } from 'vue'
import { uploadExcelAiPreviewImage, setExcelAiRowImageOverrides, cloneExcelAiRowImages } from '@/api/product'

export function useExcelImages() {
  /** 用户在数据清洗页对每行图片的覆盖：rowIndex → 临时图片 key 列表 */
  const rowImageOverrides = ref<Record<number, string[]>>({})

  /**
   * 获取某行的用户覆盖图片 key 列表（编辑后未保存到后端）。
   */
  function getRowImageOverrides(rowIndex: number): string[] {
    return rowImageOverrides.value[rowIndex] ?? []
  }

  /**
   * 行级覆盖图保存串行链：同一行的上传/粘贴/删除串行执行，
   * 避免并发 PUT 全量列表时后完成的请求用旧快照覆盖先完成的（lost update）。
   */
  const rowImageSaveChains = new Map<number, Promise<unknown>>()

  function enqueueRowImageSave(rowIndex: number, task: () => Promise<void>): Promise<void> {
    const chained = (rowImageSaveChains.get(rowIndex) ?? Promise.resolve()).then(task)
    // 链上任务失败不阻断后续任务，错误由调用方各自的 catch 处理
    rowImageSaveChains.set(rowIndex, chained.catch(() => {}))
    return chained
  }

  /**
   * 上传本地图片并追加到某行覆盖图片列表。
   *
   * @param batchId  预览批次号
   * @param rowIndex Excel 物理行号（1-based）
   * @param file     图片文件
   * @return 临时图片 key
   */
  async function uploadRowImage(batchId: string, rowIndex: number, file: File): Promise<string> {
    const tempImageKey = await uploadExcelAiPreviewImage(batchId, file)
    await enqueueRowImageSave(rowIndex, async () => {
      const next = { ...rowImageOverrides.value }
      next[rowIndex] = [...(next[rowIndex] ?? []), tempImageKey]
      rowImageOverrides.value = next
      await saveRowImageOverrides(batchId, rowIndex)
    })
    return tempImageKey
  }

  /**
   * 设置某行的覆盖图片列表（用于粘贴、删除后的覆盖）。
   *
   * @param batchId  预览批次号
   * @param rowIndex Excel 物理行号（1-based）
   * @param keys     临时图片 key 列表
   */
  async function setRowImageOverridesLocal(batchId: string, rowIndex: number, keys: string[]) {
    await enqueueRowImageSave(rowIndex, async () => {
      const next = { ...rowImageOverrides.value }
      if (keys.length === 0) {
        delete next[rowIndex]
      } else {
        next[rowIndex] = keys
      }
      rowImageOverrides.value = next
      await saveRowImageOverrides(batchId, rowIndex)
    })
  }

  /**
   * 从某行移除一张覆盖图片。
   *
   * @param batchId      预览批次号
   * @param rowIndex     Excel 物理行号（1-based）
   * @param tempImageKey 要移除的临时图片 key
   */
  async function removeRowImage(batchId: string, rowIndex: number, tempImageKey: string) {
    const current = rowImageOverrides.value[rowIndex] ?? []
    const next = current.filter(k => k !== tempImageKey)
    await setRowImageOverridesLocal(batchId, rowIndex, next)
  }

  /**
   * 将源行的全部图片克隆到目标行的覆盖图列表。
   *
   * <p>与上传/删除一样走目标行的串行链，避免并发粘贴/删除时
   * 后完成的请求用旧快照覆盖先完成的（lost update）。</p>
   *
   * @param batchId        预览批次号
   * @param sourceRowIndex 源行号（1-based）
   * @param targetRowIndex 目标行号（1-based）
   * @return 目标行最终生效的覆盖图 key 列表
   */
  async function cloneRowImages(batchId: string, sourceRowIndex: number, targetRowIndex: number): Promise<string[]> {
    let resultKeys: string[] = []
    await enqueueRowImageSave(targetRowIndex, async () => {
      const keys = await cloneExcelAiRowImages(batchId, sourceRowIndex, targetRowIndex)
      const next = { ...rowImageOverrides.value }
      if (keys.length === 0) {
        delete next[targetRowIndex]
      } else {
        next[targetRowIndex] = keys
      }
      rowImageOverrides.value = next
      resultKeys = keys
    })
    return resultKeys
  }

  async function saveRowImageOverrides(batchId: string, rowIndex: number) {
    const keys = rowImageOverrides.value[rowIndex] ?? []
    await setExcelAiRowImageOverrides(batchId, rowIndex, keys)
  }

  return {
    rowImageOverrides,
    getRowImageOverrides,
    uploadRowImage,
    setRowImageOverridesLocal,
    removeRowImage,
    cloneRowImages
  }
}
