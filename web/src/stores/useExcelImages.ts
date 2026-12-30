import { ref } from 'vue'
import { uploadExcelAiPreviewImage, setExcelAiRowImageOverrides, cloneExcelAiRowImages } from '@/api/product'

export function useExcelImages(currentBatch: () => string | undefined) {
  /** 用户在数据清洗页对每行图片的覆盖：rowIndex → 临时图片 key 列表 */
  const rowImageOverrides = ref<Record<number, string[]>>({})

  /**
   * 行级覆盖图保存串行链：同一行的上传/粘贴/删除串行执行，
   * 避免并发 PUT 全量列表时后完成的请求用旧快照覆盖先完成的（lost update）。
   */
  const rowImageSaveChains = new Map<string, Promise<void>>()

  async function changeImages(batch: string, row: number, save: (keys: string[]) => Promise<string[]>) {
    const key = batch + ':' + row
    const chained = (rowImageSaveChains.get(key) ?? Promise.resolve()).then(async () => {
      if (currentBatch() !== batch) return []
      const images = await save(rowImageOverrides.value[row] ?? [])
      // 成功后再切换预览版本，避免提前请求到尚未保存的旧图。
      if (currentBatch() === batch) {
        if (images.length) rowImageOverrides.value[row] = images
        else delete rowImageOverrides.value[row]
      }
      return images
    })
    const tail = chained.then(() => {}, () => {})
    rowImageSaveChains.set(key, tail)
    try {
      return await chained
    } finally {
      if (rowImageSaveChains.get(key) === tail) rowImageSaveChains.delete(key)
    }
  }

  async function replace(batch: string, row: number, keys: string[]) {
    await setExcelAiRowImageOverrides(batch, row, keys)
    return keys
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
    const images = await changeImages(batchId, rowIndex, async keys => {
      const uploaded = await uploadExcelAiPreviewImage(batchId, file)
      return replace(batchId, rowIndex, [...keys, uploaded])
    })
    return images.at(-1) ?? ''
  }

  /**
   * 从某行移除一张覆盖图片。
   *
   * @param batchId      预览批次号
   * @param rowIndex     Excel 物理行号（1-based）
   * @param tempImageKey 要移除的临时图片 key
   */
  async function removeRowImage(batchId: string, rowIndex: number, tempImageKey: string) {
    await changeImages(batchId, rowIndex, keys => replace(batchId, rowIndex, keys.filter(k => k !== tempImageKey)))
  }

  /**
   * 将源行生效的图片复制到目标行的覆盖图列表。
   *
   * <p>与上传/删除一样走目标行的串行链，避免并发粘贴/删除时
   * 后完成的请求用旧快照覆盖先完成的（lost update）。</p>
   *
   * @param batchId        预览批次号
   * @param sourceRowIndex 源行号（1-based）
   * @param targetRowIndex 目标行号（1-based）
   * @param excludedHashes 当前来源款已排除的图片内容哈希
   * @return 目标行最终生效的覆盖图 key 列表
   */
  async function cloneRowImages(batchId: string, sourceRowIndex: number, targetRowIndex: number, excludedHashes: string[] = []) {
    const pendingSource = rowImageSaveChains.get(batchId + ':' + sourceRowIndex)
    return changeImages(batchId, targetRowIndex, async () => {
      await pendingSource
      return cloneExcelAiRowImages(batchId, sourceRowIndex, targetRowIndex, excludedHashes)
    })
  }

  return {
    rowImageOverrides,
    uploadRowImage,
    removeRowImage,
    cloneRowImages
  }
}
