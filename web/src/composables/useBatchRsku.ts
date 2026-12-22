import { ref, computed, type Ref } from 'vue'
import { useMessage } from 'naive-ui'
import { batchCreateRskus } from '@/api/rsku'
import type { ProductDetail } from '@/types/product'
import type { RskuBatchCreateRequest, RskuBatchCreateResult, RskuBatchFactoryQuote } from '@/types/rsku'
import type { Factory } from '@/types/factory'
import type { RspuVariant } from '@/types/variant'

interface Options {
  variantList: Ref<RspuVariant[]>
  detail: Ref<ProductDetail | null>
  factories: Ref<Factory[]>
  successMessage: Ref<string>
  message: ReturnType<typeof useMessage>
  errorMessage: Ref<string>
  rspuId: Ref<string>
  loadRskuList: () => Promise<void>
}

export function useBatchRsku({
  variantList,
  detail,
  factories,
  successMessage,
  message,
  errorMessage,
  rspuId,
  loadRskuList
}: Options) {
  const showBatchRskuModal = ref(false)
  const submittingBatchRsku = ref(false)
  const batchRskuForm = ref<RskuBatchCreateRequest>({
    variantIds: [],
    factoryQuotes: [],
    productLevel: undefined,
    autoExtendCapability: false
  })
  const batchRskuResult = ref<RskuBatchCreateResult | null>(null)

  const BATCH_RSKU_LIMIT = 20

  const batchUniformQuote = ref<RskuBatchFactoryQuote>({
    factoryCode: '',
    factorySku: '',
    factoryPrice: 0,
    materialCode: '',
    materialDescription: '',
    leadTimeDays: undefined,
    moq: undefined,
    warrantyYears: undefined,
    shippingFrom: '',
    diffNotes: '',
    quoteConfidence: ''
  })

  const selectedBatchVariants = computed(() =>
    variantList.value.filter(v => batchRskuForm.value.variantIds.includes(v.variantId))
  )

  function createQuoteFromUniform(factoryCode: string): RskuBatchFactoryQuote {
    return {
      factoryCode,
      factorySku: batchUniformQuote.value.factorySku,
      factoryPrice: batchUniformQuote.value.factoryPrice,
      materialCode: batchUniformQuote.value.materialCode,
      materialDescription: batchUniformQuote.value.materialDescription,
      leadTimeDays: batchUniformQuote.value.leadTimeDays,
      moq: batchUniformQuote.value.moq,
      warrantyYears: batchUniformQuote.value.warrantyYears,
      shippingFrom: batchUniformQuote.value.shippingFrom,
      diffNotes: batchUniformQuote.value.diffNotes,
      quoteConfidence: batchUniformQuote.value.quoteConfidence
    }
  }

  const batchFactoryCodes = computed<string[]>({
    get: () => batchRskuForm.value.factoryQuotes.map(q => q.factoryCode),
    set: (codes) => {
      const existing = new Map(batchRskuForm.value.factoryQuotes.map(q => [q.factoryCode, q]))
      batchRskuForm.value.factoryQuotes = codes.map(code =>
        existing.get(code) ?? createQuoteFromUniform(code)
      )
    }
  })

  function applyUniformToAllFactories() {
    for (const quote of batchRskuForm.value.factoryQuotes) {
      quote.factoryPrice = batchUniformQuote.value.factoryPrice
      quote.materialCode = batchUniformQuote.value.materialCode
      quote.materialDescription = batchUniformQuote.value.materialDescription
      quote.leadTimeDays = batchUniformQuote.value.leadTimeDays
      quote.moq = batchUniformQuote.value.moq
      quote.warrantyYears = batchUniformQuote.value.warrantyYears
      quote.shippingFrom = batchUniformQuote.value.shippingFrom
      quote.diffNotes = batchUniformQuote.value.diffNotes
      quote.quoteConfidence = batchUniformQuote.value.quoteConfidence
      // factorySku 保留各家已填的值，不统一覆盖
    }
  }

  const batchRskuTotalCount = computed(() =>
    batchRskuForm.value.variantIds.length * batchRskuForm.value.factoryQuotes.length
  )

  const batchRskuProductLevel = computed(() => {
    if (batchRskuForm.value.productLevel) return batchRskuForm.value.productLevel
    const variants = selectedBatchVariants.value
    const levels = new Set(variants.map(v => v.productLevel).filter(Boolean))
    if (levels.size === 1) return [...levels][0]
    return detail.value?.rspu.productLevel
  })

  function openBatchRskuModal(variantId?: string) {
    batchRskuResult.value = null
    batchRskuForm.value = {
      variantIds: variantId ? [variantId] : variantList.value.length > 0 ? [variantList.value[0].variantId] : [],
      factoryQuotes: [],
      productLevel: undefined,
      autoExtendCapability: false
    }
    batchUniformQuote.value = {
      factoryCode: '',
      factorySku: '',
      factoryPrice: 0,
      materialCode: '',
      materialDescription: '',
      leadTimeDays: undefined,
      moq: undefined,
      warrantyYears: undefined,
      shippingFrom: '',
      diffNotes: '',
      quoteConfidence: ''
    }
    showBatchRskuModal.value = true
  }

  function getBatchFactoryName(code: string): string {
    const factory = factories.value.find(f => f.factoryCode === code)
    return factory ? `${factory.factoryName} (${code})` : code
  }

  function getBatchVariantLabel(variantId?: string): string {
    const variant = variantList.value.find(v => v.variantId === variantId)
    return variant ? `${variant.displayName} (${variant.variantId})` : (variantId || '')
  }

  async function handleBatchCreateRsku() {
    if (batchRskuForm.value.variantIds.length === 0) {
      successMessage.value = ''
      message.error('请至少选择一个变体')
      return
    }
    if (batchRskuForm.value.factoryQuotes.length === 0) {
      successMessage.value = ''
      message.error('请至少选择一个工厂')
      return
    }
    for (const quote of batchRskuForm.value.factoryQuotes) {
      if (!quote.factoryPrice || quote.factoryPrice <= 0) {
        successMessage.value = ''
        message.error(`请为 ${getBatchFactoryName(quote.factoryCode)} 填写有效的出厂价`)
        return
      }
    }

    const level = batchRskuProductLevel.value
    if (!level) {
      successMessage.value = ''
      message.error('请先为产品或变体设置产品等级，或在下方选择产品等级')
      return
    }
    if (batchRskuTotalCount.value > BATCH_RSKU_LIMIT) {
      successMessage.value = ''
      message.error(`单次最多创建 ${BATCH_RSKU_LIMIT} 条报价，当前组合为 ${batchRskuTotalCount.value} 条，请减少变体或工厂数量`)
      return
    }

    submittingBatchRsku.value = true
    errorMessage.value = ''
    successMessage.value = ''
    batchRskuResult.value = null

    try {
      const result = await batchCreateRskus(rspuId.value, batchRskuForm.value)
      batchRskuResult.value = result
      if (result.failedCount === 0) {
        successMessage.value = `成功创建 ${result.successCount} 条报价`
        showBatchRskuModal.value = false
      } else if (result.successCount === 0) {
        message.error('所有报价创建失败，请查看失败明细')
      } else {
        successMessage.value = `成功 ${result.successCount} 条，失败 ${result.failedCount} 条`
      }
      await loadRskuList()
    } catch (e) {
      successMessage.value = ''
      message.error(e instanceof Error ? e.message : '批量添加报价失败')
    } finally {
      submittingBatchRsku.value = false
    }
  }

  return {
    showBatchRskuModal,
    submittingBatchRsku,
    batchRskuForm,
    batchRskuResult,
    BATCH_RSKU_LIMIT,
    batchUniformQuote,
    batchFactoryCodes,
    applyUniformToAllFactories,
    batchRskuTotalCount,
    batchRskuProductLevel,
    openBatchRskuModal,
    getBatchFactoryName,
    getBatchVariantLabel,
    handleBatchCreateRsku
  }
}
