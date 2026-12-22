import { formatQuotePrice } from '@/utils/format'
import { computed, h, type Ref } from 'vue'
import { type DataTableColumns } from 'naive-ui'
import HoverZoomImage from '@/components/HoverZoomImage.vue'
import { useUserStore } from '@/stores/user'
import type { Rsku } from '@/types/rsku'
import type { QuoteResponse, QuoteItem, QuoteMode } from '@/types/quote'

interface Options {
  quoteResultMode: Ref<QuoteMode>
  quoteResult: Ref<QuoteResponse | null>
  selectedRskuMap: Record<string, string>
  rskuMap: Ref<Record<string, Rsku[]>>
  quantityMap: Record<string, number>
}

export function useQuoteColumns({ quoteResultMode, quoteResult, selectedRskuMap, rskuMap, quantityMap }: Options) {
  const userStore = useUserStore()

  /** 报价结果表格列：图片 + 售价口径全角色可见；出厂价/成本小计仅平台员工（cost 口径）。 */
  const quoteColumns = computed<DataTableColumns<QuoteItem>>(() => {
    const saleMode = quoteResultMode.value === 'sale'
    const isPlatform = userStore.isPlatformStaff
    const columns: DataTableColumns<QuoteItem> = [
      {
        title: '产品',
        key: 'productName',
        render: (row: QuoteItem) => h('div', { style: { display: 'flex', alignItems: 'center', gap: '10px' } }, [
          h(HoverZoomImage, { src: row.primaryImageUrl, width: 44, height: 44, objectFit: 'contain' }),
          h('span', row.productName || row.rspuName)
        ])
      },
      {
        title: 'RSKU ID',
        key: 'rskuId',
        width: 160,
        render(row: QuoteItem) {
          return h('span', { class: 'rsdp-mono', style: { fontSize: '12px' } }, row.rskuId)
        }
      },
      { title: '工厂', key: 'factoryName' },
      // 售价列全角色可见（sale 口径=计价单价；cost 口径=参考售价），设计师不再面对空列
      {
        title: saleMode ? '销售价' : '售价',
        key: 'salePrice',
        width: 120,
        render(row: QuoteItem) {
          return h('span', { class: 'rsdp-mono' }, formatQuotePrice(row.salePrice))
        }
      },
      {
        title: '数量',
        key: 'quantity',
        width: 80,
        render(row: QuoteItem) {
          return row.quantity ?? '-'
        }
      },
      {
        title: '小计(售价)',
        key: 'saleSubtotal',
        width: 120,
        render(row: QuoteItem) {
          return row.salePrice != null
            ? h('span', { class: 'rsdp-mono' }, formatQuotePrice(row.salePrice * (row.quantity || 1)))
            : '-'
        }
      }
    ]
    // 成本口径仅平台员工可见（cost 模式）
    if (!saleMode && isPlatform) {
      columns.push({
        title: '出厂价',
        key: 'factoryPrice',
        width: 120,
        render(row: QuoteItem) {
          return h('span', { class: 'rsdp-mono' }, formatQuotePrice(row.factoryPrice))
        }
      }, {
        title: '小计(成本)',
        key: 'subtotal',
        width: 120,
        render(row: QuoteItem) {
          return h('span', { class: 'rsdp-mono' }, formatQuotePrice(row.subtotal))
        }
      })
    }
    if (quoteResult.value?.items.some(item => item.spaceTagName)) {
      // 方案语境报价附带空间信息时才显示「空间」列（独立构建器恒空不出现）
      columns.push({
        title: '空间',
        key: 'spaceTagName',
        width: 100,
        render(row: QuoteItem) {
          return row.spaceTagName || '-'
        }
      })
    }
    columns.push(
      { title: '交期(天)', key: 'leadTimeDays', width: 100 },
      { title: 'MOQ', key: 'moq', width: 100 }
    )
    return columns
  })

  function isFactoryCapable(rsku: Rsku | undefined): boolean {
    if (!rsku || !rsku.productLevel) return true
    return (rsku.factoryCapableLevels || []).includes(rsku.productLevel)
  }

  function selectedRsku(rspuId: string): Rsku | undefined {
    const rskuId = selectedRskuMap[rspuId]
    if (!rskuId) return undefined
    return rskuMap.value[rspuId]?.find(r => r.rskuId === rskuId)
  }

  function roundPrice(value: number): number {
    return Math.round(value * 100) / 100
  }

  function selectedSubtotal(rspuId: string): number {
    const rsku = selectedRsku(rspuId)
    if (!rsku || rsku.factoryPrice == null) return 0
    const quantity = quantityMap[rspuId] ?? 1
    return roundPrice(rsku.factoryPrice * quantity)
  }

  function resolveMoq(rspuId: string): number {
    const rsku = selectedRsku(rspuId)
    return rsku?.moq ?? 1
  }

  function validateMoq(): string | null {
    for (const [rspuId, rskuId] of Object.entries(selectedRskuMap)) {
      if (!rskuId) continue
      const moq = resolveMoq(rspuId)
      const quantity = quantityMap[rspuId] ?? 1
      if (quantity < moq) {
        const rsku = selectedRsku(rspuId)
        return `${rsku?.factoryName || rsku?.factoryCode || rskuId} 的 MOQ 为 ${moq}，当前数量 ${quantity} 不足`
      }
    }
    return null
  }

  return {
    quoteColumns,
    isFactoryCapable,
    selectedRsku,
    selectedSubtotal,
    resolveMoq,
    validateMoq
  }
}
