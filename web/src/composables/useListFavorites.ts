import { ref, type Ref } from 'vue'
import { useMessage } from 'naive-ui'
import { addFavorite, checkFavorites, listFavoriteFolders } from '@/api/favorite'
import type { ProductSummary } from '@/types/product'

interface Options {
  products: Ref<ProductSummary[]>
  isRecycledTab: Ref<boolean>
  message: ReturnType<typeof useMessage>
}

export function useListFavorites({ products, isRecycledTab, message }: Options) {
  // ---------- 收藏 ----------
  const favoritedIds = ref<Set<string>>(new Set())
  const favoriteToggling = ref<string | null>(null)
  const favoriteFolders = ref<{ folderId: string; folderName: string }[]>([])
  const showFavoriteFolderModal = ref(false)
  const selectedFavoriteFolderId = ref<string | null>(null)
  const pendingFavoriteRow = ref<ProductSummary | null>(null)

  async function refreshFavoritedStatus() {
    if (products.value.length === 0 || isRecycledTab.value) {
      favoritedIds.value = new Set()
      return
    }
    try {
      const ids = await checkFavorites(products.value.map(p => p.rspuId))
      favoritedIds.value = new Set(ids)
    } catch (e) {
      console.error('加载收藏状态失败', e)
    }
  }

  async function loadFavoriteFolders() {
    try {
      favoriteFolders.value = await listFavoriteFolders()
    } catch (e) {
      console.error('加载收藏文件夹失败', e)
    }
  }

  async function toggleFavorite(row: ProductSummary) {
    if (favoriteToggling.value) return

    if (favoritedIds.value.has(row.rspuId)) {
      message.warning('该产品已在收藏中')
      return
    }

    favoriteToggling.value = row.rspuId
    try {
      await loadFavoriteFolders()
      if (favoriteFolders.value.length > 0) {
        pendingFavoriteRow.value = row
        selectedFavoriteFolderId.value = null
        showFavoriteFolderModal.value = true
        return
      }

      const result = await addFavorite({ rspuId: row.rspuId })
      favoritedIds.value.add(row.rspuId)
      favoritedIds.value = new Set(favoritedIds.value)
      message.success(`已收藏（${result.favoriteId}）`)
    } catch (e) {
      message.error(e instanceof Error ? e.message : '收藏操作失败')
    } finally {
      favoriteToggling.value = null
    }
  }

  async function confirmAddFavorite() {
    const row = pendingFavoriteRow.value
    if (!row) return
    favoriteToggling.value = row.rspuId
    try {
      const result = await addFavorite({
        rspuId: row.rspuId,
        folderId: selectedFavoriteFolderId.value || undefined
      })
      favoritedIds.value.add(row.rspuId)
      favoritedIds.value = new Set(favoritedIds.value)
      showFavoriteFolderModal.value = false
      pendingFavoriteRow.value = null
      message.success(`已收藏（${result.favoriteId}）`)
    } catch (e) {
      message.error(e instanceof Error ? e.message : '收藏操作失败')
    } finally {
      favoriteToggling.value = null
    }
  }

  return {
    favoritedIds,
    favoriteToggling,
    favoriteFolders,
    showFavoriteFolderModal,
    selectedFavoriteFolderId,
    pendingFavoriteRow,
    refreshFavoritedStatus,
    loadFavoriteFolders,
    toggleFavorite,
    confirmAddFavorite
  }
}
