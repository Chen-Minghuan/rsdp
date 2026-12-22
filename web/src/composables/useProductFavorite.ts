import { ref, type Ref } from 'vue'
import { useMessage } from 'naive-ui'
import { addFavorite, checkFavorites, listFavoriteFolders } from '@/api/favorite'
import type { FavoriteFolder } from '@/types/favorite'

interface Options {
  rspuId: Ref<string>
  errorMessage: Ref<string>
  successMessage: Ref<string>
  message: ReturnType<typeof useMessage>
}

export function useProductFavorite({ rspuId, errorMessage, successMessage, message }: Options) {
  /** 当前产品的收藏状态。 */
  const isFavorited = ref(false)
  const favoriteLoading = ref(false)
  const favoriteFolders = ref<FavoriteFolder[]>([])
  const showFavoriteFolderModal = ref(false)
  const selectedFavoriteFolderId = ref<string | null>(null)

  async function refreshFavoriteStatus() {
    try {
      const id = rspuId.value
      const ids = await checkFavorites([id])
      if (id === rspuId.value) isFavorited.value = ids.includes(id)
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

  async function toggleFavorite() {
    if (favoriteLoading.value) return
    errorMessage.value = ''
    successMessage.value = ''

    if (isFavorited.value) {
      message.warning('该产品已在收藏中')
      return
    }

    await loadFavoriteFolders()
    if (favoriteFolders.value.length > 0) {
      selectedFavoriteFolderId.value = null
      showFavoriteFolderModal.value = true
      return
    }

    favoriteLoading.value = true
    try {
      await addFavorite({ rspuId: rspuId.value })
      isFavorited.value = true
      message.success('已加入收藏')
    } catch (e) {
      message.error(e instanceof Error ? e.message : '收藏操作失败')
    } finally {
      favoriteLoading.value = false
    }
  }

  async function confirmAddFavorite() {
    favoriteLoading.value = true
    try {
      await addFavorite({
        rspuId: rspuId.value,
        folderId: selectedFavoriteFolderId.value || undefined
      })
      isFavorited.value = true
      showFavoriteFolderModal.value = false
      message.success('已加入收藏')
    } catch (e) {
      message.error(e instanceof Error ? e.message : '收藏操作失败')
    } finally {
      favoriteLoading.value = false
    }
  }

  return {
    isFavorited,
    favoriteLoading,
    favoriteFolders,
    showFavoriteFolderModal,
    selectedFavoriteFolderId,
    refreshFavoriteStatus,
    toggleFavorite,
    confirmAddFavorite
  }
}
