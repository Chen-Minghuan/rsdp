import { formatProductPrice } from '@/utils/format'
import { h, computed, type Ref } from 'vue'
import { useRouter } from 'vue-router'
import { NButton, NSpace, NSwitch, NTag, type DataTableColumns } from 'naive-ui'
import { useUserStore } from '@/stores/user'
import { useSelectionStore } from '@/stores/selection'
import HoverZoomImage from '@/components/HoverZoomImage.vue'
import type { ProductSummary } from '@/types/product'
import { entryActorLabel, sourceLabel } from '@/utils/catalogSource'
import { formatCategoryPath, levelTagType } from '@/utils/productList'

interface Options {
  styleOptions: Ref<Array<{ label: string; value: string }>>
  levelOptions: Ref<Array<{ label: string; value: string }>>
  isRecycledTab: Ref<boolean>
  canManageRow: (row: ProductSummary) => boolean
  handleToggleStatus: (row: ProductSummary, target: boolean) => void
  favoritedIds: Ref<Set<string>>
  favoriteToggling: Ref<string | null>
  toggleFavorite: (row: ProductSummary) => void
  handleAddToBasket: (row: ProductSummary) => void
  canDeleteRow: (row: ProductSummary) => boolean
  handleRecycle: (row: ProductSummary) => void
  canDeleteProduct: Ref<boolean>
  handleRestore: (row: ProductSummary) => void
  handlePermanentDelete: (row: ProductSummary) => void
  isPlatformStaff: Ref<boolean>
}

export function useProductColumns({
  styleOptions,
  levelOptions,
  isRecycledTab,
  canManageRow,
  handleToggleStatus,
  favoritedIds,
  favoriteToggling,
  toggleFavorite,
  handleAddToBasket,
  canDeleteRow,
  handleRecycle,
  canDeleteProduct,
  handleRestore,
  handlePermanentDelete,
  isPlatformStaff
}: Options) {
  const router = useRouter()
  const selectionStore = useSelectionStore()
  const userStore = useUserStore()
  function resolveDictName(options: { label: string; value: string }[], code?: string): string {
    if (!code) return '-'
    return options.find(o => o.value === code)?.label || code
  }

  function renderExpand(row: ProductSummary) {
    const item = (label: string, value: string, tagType: 'default' | 'success' | 'info' = 'default') =>
      h('div', { style: { display: 'flex', alignItems: 'center', gap: '6px' } }, [
        h('span', { style: { fontWeight: 600, color: '#303133' } }, `${label}:`),
        h(NTag, { size: 'small', type: tagType, bordered: false }, { default: () => value })
      ])
    return h(
      'div',
      {
        style: {
          background: '#fafafa',
          padding: '12px 32px',
          display: 'flex',
          gap: '48px',
          flexWrap: 'wrap',
          fontSize: '13px'
        }
      },
      [
        item('风格', resolveDictName(styleOptions.value, row.positioningLabel), 'info'),
        item('产品等级', resolveDictName(levelOptions.value, row.productLevel)),
        h('div', { style: { display: 'flex', alignItems: 'center', gap: '6px' } }, [
          h('span', { style: { fontWeight: 600, color: '#303133' } }, '更新时间:'),
          h('span', { style: { color: '#606266' } }, row.updatedAt || '-')
        ])
      ]
    )
  }

  const baseColumns: DataTableColumns<ProductSummary> = [
    {
      type: 'selection'
    },
    {
      type: 'expand',
      renderExpand
    },
    {
      title: '商品信息',
      key: 'productInfo',
      width: 220,
      render(row) {
        // objectFit=contain：完整展示产品图（沙发等宽幅图 cover 会切掉两侧）
        const image = h(HoverZoomImage, { src: row.primaryImageUrl, width: 50, height: 50, objectFit: 'contain' })
        return h('div', { style: { display: 'flex', alignItems: 'center', gap: '10px' } }, [
          image,
          h(
            'span',
            {
              style: {
                color: '#303133',
                overflow: 'hidden',
                textOverflow: 'ellipsis',
                whiteSpace: 'nowrap'
              }
            },
            row.productName || formatCategoryPath(row.categoryPath)
          )
        ])
      }
    },
    {
      title: '录入人 / 来源',
      key: 'sourceChannel',
      width: 175,
      ellipsis: { tooltip: true },
      render(row) {
        const actor = entryActorLabel(row.entryActorName, row.entryActorUsername, row.entryActorKind)
        const source = sourceLabel(row.sourceChannel, row.sourceFactoryName || row.ownerFactoryName || row.ownerFactoryCode,
          Boolean(row.sourceFactoryName) || row.ownerVerified)
        if (!actor) return source
        return h('div', [
          h('div', actor),
          h('div', { style: { fontSize: '12px', color: '#626975' } }, source),
        ])
      }
    },
    {
      title: '商品分类',
      key: 'categoryPath',
      width: 140,
      ellipsis: { tooltip: true },
      render(row) {
        return formatCategoryPath(row.categoryPath)
      }
    },
    {
      title: '出厂价',
      key: 'minFactoryPrice',
      width: 110,
      align: 'center',
      render(row) {
        return h(
          'span',
          {
            style: {
              fontWeight: 700,
              color: 'var(--rsdp-price)',
              fontFamily: 'var(--rsdp-font-mono)'
            }
          },
          formatProductPrice(row.minFactoryPrice)
        )
      }
    },
    {
      title: '销售价',
      key: 'retailPrice',
      width: 110,
      align: 'center',
      render(row) {
        return h(
          'span',
          {
            style: {
              fontWeight: 700,
              color: 'var(--rsdp-text)',
              fontFamily: 'var(--rsdp-font-mono)'
            }
          },
          formatProductPrice(row.retailPrice)
        )
      }
    },
    {
      title: 'SPU编码',
      key: 'rspuCode',
      width: 140,
      render(row) {
        return h(
          NButton,
          {
            text: true,
            type: 'primary',
            size: 'small',
            style: { fontFamily: 'var(--rsdp-font-mono)' },
            onClick: () => router.push(`/products/${row.rspuId}`)
          },
          { default: () => row.rspuCode || '-' }
        )
      }
    },
    {
      title: '供应商编码',
      key: 'factoryCodes',
      width: 120,
      render(row) {
        const codes = row.factoryCodes || []
        return codes.length === 0 ? h('span', { style: { color: '#999' } }, '-') : codes.join(', ')
      }
    },
    {
      title: '产品等级',
      key: 'productLevel',
      width: 90,
      align: 'center',
      render(row) {
        if (!row.productLevel) return h('span', { style: { color: '#999' } }, '-')
        return h(
          NTag,
          { size: 'small', type: levelTagType(row.productLevel), bordered: false },
          { default: () => resolveDictName(levelOptions.value, row.productLevel) }
        )
      }
    },
    {
      title: '销售状态',
      key: 'status',
      width: 90,
      align: 'center',
      render(row) {
        if (isRecycledTab.value) {
          return h(NTag, { size: 'small', type: 'default' }, { default: () => '已回收' })
        }
        return h(NSwitch, {
          value: row.status === 'active',
          size: 'small',
          disabled: !canManageRow(row),
          onUpdateValue: (value: boolean) => handleToggleStatus(row, value)
        })
      }
    },
    { title: '创建时间', key: 'createdAt', width: 160 },
    {
      title: '收藏',
      key: 'favorite',
      width: 70,
      render(row) {
        if (isRecycledTab.value) return h('span', { style: { color: '#999' } }, '-')
        const favorited = favoritedIds.value.has(row.rspuId)
        return h(
          NButton,
          {
            size: 'small',
            quaternary: true,
            type: favorited ? 'error' : 'default',
            loading: favoriteToggling.value === row.rspuId,
            onClick: () => toggleFavorite(row)
          },
          { default: () => (favorited ? '♥' : '♡') }
        )
      }
    },
    {
      title: '操作',
      key: 'actions',
      width: 150,
      fixed: 'right',
      render(row) {
        const buttons = [
          h(
            NButton,
            { text: true, type: 'primary', size: 'small', onClick: () => router.push(`/products/${row.rspuId}`) },
            { default: () => '详情' }
          )
        ]
        if (!isRecycledTab.value) {
          // 选品篮：已入篮的项按钮置灰为「已入篮」
          const inBasket = selectionStore.has(row.rspuId)
          buttons.push(
            h(
              NButton,
              {
                text: true,
                type: inBasket ? 'default' : 'primary',
                size: 'small',
                disabled: inBasket,
                onClick: () => handleAddToBasket(row)
              },
              { default: () => (inBasket ? '已入篮' : '入篮') }
            )
          )
          if (canManageRow(row)) {
            buttons.push(
              h(
                NButton,
                { text: true, type: 'primary', size: 'small', onClick: () => router.push(`/products/${row.rspuId}`) },
                { default: () => '修改' }
              )
            )
          }
          if (canDeleteRow(row)) {
            buttons.push(
              h(
                NButton,
                { text: true, type: 'error', size: 'small', onClick: () => handleRecycle(row) },
                { default: () => '回收' }
              )
            )
          }
        } else {
          // 回收站：恢复（product:delete 权限）+ 彻底删除（仅 ADMIN）
          if (canDeleteProduct.value) {
            buttons.push(
              h(
                NButton,
                { text: true, type: 'primary', size: 'small', onClick: () => handleRestore(row) },
                { default: () => '恢复' }
              )
            )
          }
          if (userStore.isAdmin) {
            buttons.push(
              h(
                NButton,
                { text: true, type: 'error', size: 'small', onClick: () => handlePermanentDelete(row) },
                { default: () => '彻底删除' }
              )
            )
          }
        }
        return h(NSpace, { size: 4 }, { default: () => buttons })
      }
    }
  ]

  // 「出厂价」列仅平台运营（ADMIN/EDITOR）可见：后端已将 minFactoryPrice 掩码为 null（兜底层），
  // 前端隐藏列为体验层，两层并存。
  const columns = computed<DataTableColumns<ProductSummary>>(() =>
    isPlatformStaff.value
      ? baseColumns
      : baseColumns.filter((c) => (c as { key?: string }).key !== 'minFactoryPrice')
  )

  return { columns }
}
