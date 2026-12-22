import type { Ref } from 'vue'
import { useDialog, useMessage } from 'naive-ui'
import { ref, computed } from 'vue'
import { updateProductStatus, deleteProduct, restoreProduct, permanentDeleteProduct, batchDeleteProducts } from '@/api/product'
import { useUserStore } from '@/stores/user'
import type { ProductSummary } from '@/types/product'
import { hasVerifiedFactoryOwner } from '@/utils/catalogSource'
import { formatCategoryPath } from '@/utils/productList'

interface Options {
  products: Ref<ProductSummary[]>
  selectedRowKeys: Ref<string[]>
  page: Ref<number>
  errorMessage: Ref<string>
  refreshAll: () => void
  canDeleteProduct: Ref<boolean>
  canUpdateProduct: Ref<boolean>
  isReadOnlyFullCatalog: Ref<boolean>
  isRecycledTab: Ref<boolean>
  isPlatformStaff: Ref<boolean>
  isFactoryAdmin: Ref<boolean>
  hasSelection: Ref<boolean>
  factoryCodes: Ref<string[]>
}

export function useProductListActions({
  products, selectedRowKeys, page, errorMessage, refreshAll, canDeleteProduct, canUpdateProduct,
  isReadOnlyFullCatalog, isRecycledTab, isPlatformStaff, isFactoryAdmin, hasSelection, factoryCodes
}: Options) {
  const dialog = useDialog()
  const message = useMessage()
  const userStore = useUserStore()

  const batchDeleting = ref(false)
  const batchRestoring = ref(false)
  const batchPurging = ref(false)
  const batchPriceVisible = ref(false)
  const batchPriceIds = ref<string[]>([])
  const batchStatusVisible = ref(false)
  const batchStatusValue = ref<'active' | 'inactive'>('active')
  const batchStatusSaving = ref(false)
  function canDeleteRow(row: ProductSummary): boolean {
    if (!canDeleteProduct.value || isReadOnlyFullCatalog.value) return false
    if (isPlatformStaff.value) return true
    const codes = row.factoryCodes || []
    return factoryCodes.value.some(c => codes.includes(c))
  }

  function canManageRow(row: ProductSummary): boolean {
    return canUpdateProduct.value
      && (isPlatformStaff.value || (isFactoryAdmin.value && hasVerifiedFactoryOwner(row, factoryCodes.value)))
  }

  /** 已勾选且当前用户有权删除的行（无权限的行由后端逐条返回失败明细，前端只提交可删行） */
  const deletableSelectedKeys = computed(() => {
    if (!hasSelection.value) return [] as string[]
    const selected = new Set(selectedRowKeys.value)
    return products.value
      .filter((row) => selected.has(row.rspuId) && canDeleteRow(row))
      .map((row) => row.rspuId)
  })

  /** 回收站中已勾选且有权恢复的行（恢复权限与回收一致：product:delete + 数据归属） */
  const restorableSelectedKeys = computed(() => {
    if (!isRecycledTab.value) return [] as string[]
    return deletableSelectedKeys.value
  })

  /** 回收站中已勾选且可彻底删除的行（仅 ADMIN，物理删除不做行级归属过滤） */
  const purgeableSelectedKeys = computed(() => {
    if (!isRecycledTab.value || !userStore.isAdmin) return [] as string[]
    return selectedRowKeys.value
  })

  // ---------- 交互动作 ----------
  function handleToggleStatus(row: ProductSummary, target: boolean) {
    const action = target ? '上架' : '下架'
    dialog.warning({
      title: `确认${action}`,
      content: `确定要${action}商品「${formatCategoryPath(row.categoryPath)}」吗？`,
      positiveText: `确认${action}`,
      negativeText: '取消',
      onPositiveClick: async () => {
        try {
          await updateProductStatus(row.rspuId, target ? 'active' : 'inactive')
          message.success(`已${action}`)
          refreshAll()
        } catch (e) {
          message.error(e instanceof Error ? e.message : `${action}失败`)
        }
      }
    })
  }

  function handleRecycle(row: ProductSummary) {
    dialog.warning({
      title: '确认回收',
      content: `确定要回收商品「${formatCategoryPath(row.categoryPath)}」吗？回收后可在「回收站」页签查看，删除后可在数据库中恢复。`,
      positiveText: '确认回收',
      negativeText: '取消',
      onPositiveClick: async () => {
        try {
          await deleteProduct(row.rspuId)
          message.success('已回收')
          refreshAll()
        } catch (e) {
          message.error(e instanceof Error ? e.message : '回收失败')
        }
      }
    })
  }

  function handleRestore(row: ProductSummary) {
    dialog.info({
      title: '确认恢复',
      content: `确定要恢复商品「${row.productName || formatCategoryPath(row.categoryPath)}」吗？变体/报价/图片/搭配关系将一并恢复（风格、场景关联删除时已清除，需重新识别或补充）。`,
      positiveText: '确认恢复',
      negativeText: '取消',
      onPositiveClick: async () => {
        try {
          await restoreProduct(row.rspuId)
          message.success('已恢复')
          refreshAll()
        } catch (e) {
          message.error(e instanceof Error ? e.message : '恢复失败')
        }
      }
    })
  }

  function handlePermanentDelete(row: ProductSummary) {
    dialog.error({
      title: '确认彻底删除',
      content: `彻底删除商品「${row.productName || formatCategoryPath(row.categoryPath)}」将物理删除全部数据与图片文件，不可恢复！确定继续吗？`,
      positiveText: '彻底删除',
      negativeText: '取消',
      onPositiveClick: async () => {
        try {
          await permanentDeleteProduct(row.rspuId)
          message.success('已彻底删除')
          refreshAll()
        } catch (e) {
          message.error(e instanceof Error ? e.message : '彻底删除失败')
        }
      }
    })
  }

  function handleBatchStatus() {
    if (selectedRowKeys.value.length === 0) {
      message.warning('请先选择商品')
      return
    }
    batchStatusValue.value = 'active'
    batchStatusVisible.value = true
  }

  async function confirmBatchStatus() {
    batchStatusSaving.value = true
    try {
      const results = await Promise.allSettled(
        selectedRowKeys.value.map(id => updateProductStatus(id, batchStatusValue.value))
      )
      const failed = results.filter(r => r.status === 'rejected').length
      const succeeded = results.length - failed
      if (failed === 0) {
        message.success(`已批量${batchStatusValue.value === 'active' ? '上架' : '下架'} ${succeeded} 个商品`)
      } else {
        message.warning(`成功 ${succeeded} 个，失败 ${failed} 个`)
      }
      batchStatusVisible.value = false
      selectedRowKeys.value = []
      refreshAll()
    } finally {
      batchStatusSaving.value = false
    }
  }

  function handleBatchPrice() {
    if (selectedRowKeys.value.length === 0) {
      message.warning('请先选择商品')
      return
    }
    if (selectedRowKeys.value.length > 500) {
      message.warning('单次最多为 500 个商品设置售价')
      return
    }
    batchPriceIds.value = [...selectedRowKeys.value]
    batchPriceVisible.value = true
  }

  function handleBatchPriceSaved() {
    selectedRowKeys.value = []
    refreshAll()
  }
  function handleBatchDelete() {
    const ids = deletableSelectedKeys.value
    if (ids.length === 0 || batchDeleting.value) return
    const skippedCount = selectedRowKeys.value.length - ids.length
    dialog.warning({
      title: '批量删除确认',
      content: skippedCount > 0
        ? `确定要删除选中的 ${ids.length} 个产品吗？（另有 ${skippedCount} 个无权限删除，将被跳过）删除后可在数据库中恢复，前端列表将不再展示。`
        : `确定要删除选中的 ${ids.length} 个产品吗？删除后可在数据库中恢复，前端列表将不再展示。`,
      positiveText: '确认删除',
      negativeText: '取消',
      onPositiveClick: async () => {
        batchDeleting.value = true
        try {
          const result = await batchDeleteProducts(ids)
          if (result.failedCount === 0) {
            message.success(`已删除 ${result.deletedCount} 个产品`)
            selectedRowKeys.value = []
          } else {
            // 部分失败：保留失败项勾选，便于用户核对后重试
            const failedIds = result.failures.map((f) => f.rspuId)
            selectedRowKeys.value = failedIds
            dialog.warning({
              title: `删除完成：成功 ${result.deletedCount} 个，失败 ${result.failedCount} 个`,
              content: result.failures.map((f) => `${f.rspuId}：${f.reason}`).join('\n'),
              positiveText: '确定'
            })
          }
          // 与恢复/彻底删除同口径：回第一页并同时刷新列表与页签计数——
          // 大批量删除后当前页可能超出范围（空页看似"没刷新"），计数也需同步更新
          page.value = 1
          refreshAll()
        } catch (e: unknown) {
          errorMessage.value = e instanceof Error ? e.message : '批量删除产品失败'
        } finally {
          batchDeleting.value = false
        }
      }
    })
  }

  function handleBatchRestore() {
    const ids = restorableSelectedKeys.value
    if (ids.length === 0 || batchRestoring.value) return
    const skippedCount = selectedRowKeys.value.length - ids.length
    dialog.info({
      title: '批量恢复确认',
      content: skippedCount > 0
        ? `确定要恢复选中的 ${ids.length} 个产品吗？（另有 ${skippedCount} 个无权限恢复，将被跳过）变体/报价/图片/搭配关系将一并恢复。`
        : `确定要恢复选中的 ${ids.length} 个产品吗？变体/报价/图片/搭配关系将一并恢复（风格、场景关联删除时已清除，需重新识别或补充）。`,
      positiveText: '确认恢复',
      negativeText: '取消',
      onPositiveClick: async () => {
        batchRestoring.value = true
        try {
          const results = await Promise.allSettled(ids.map(id => restoreProduct(id)))
          const failedIds = ids.filter((_, i) => results[i].status === 'rejected')
          if (failedIds.length === 0) {
            message.success(`已恢复 ${ids.length} 个产品`)
            selectedRowKeys.value = []
          } else {
            // 部分失败：保留失败项勾选，便于核对后重试
            selectedRowKeys.value = failedIds
            message.warning(`恢复完成：成功 ${ids.length - failedIds.length} 个，失败 ${failedIds.length} 个`)
          }
          refreshAll()
        } finally {
          batchRestoring.value = false
        }
      }
    })
  }

  function handleBatchPurge() {
    const ids = purgeableSelectedKeys.value
    if (ids.length === 0 || batchPurging.value) return
    dialog.error({
      title: '批量彻底删除确认',
      content: `彻底删除选中的 ${ids.length} 个产品将物理删除全部数据与图片文件，不可恢复！确定继续吗？`,
      positiveText: '彻底删除',
      negativeText: '取消',
      onPositiveClick: async () => {
        batchPurging.value = true
        try {
          const results = await Promise.allSettled(ids.map(id => permanentDeleteProduct(id)))
          const failedIds = ids.filter((_, i) => results[i].status === 'rejected')
          if (failedIds.length === 0) {
            message.success(`已彻底删除 ${ids.length} 个产品`)
            selectedRowKeys.value = []
          } else {
            selectedRowKeys.value = failedIds
            message.warning(`彻底删除完成：成功 ${ids.length - failedIds.length} 个，失败 ${failedIds.length} 个`)
          }
          refreshAll()
        } finally {
          batchPurging.value = false
        }
      }
    })
  }

  return {
    batchDeleting, batchRestoring, batchPurging, batchPriceVisible, batchPriceIds, batchStatusVisible,
    batchStatusValue, batchStatusSaving, canDeleteRow, canManageRow, deletableSelectedKeys,
    restorableSelectedKeys, purgeableSelectedKeys, handleToggleStatus, handleRecycle, handleRestore,
    handlePermanentDelete, handleBatchStatus, confirmBatchStatus, handleBatchPrice,
    handleBatchPriceSaved, handleBatchDelete, handleBatchRestore, handleBatchPurge
  }
}
