<script setup lang="ts">
import {
  NCheckbox, NAlert, NButton, NImage, NInput, NModal, NSpace, NSpin, useDialog, useMessage
} from 'naive-ui'
import { computed, onMounted, ref } from 'vue'
import { getProductDetail, updateProduct } from '@/api/product'
import { listVariantsByRspu } from '@/api/variant'
import { useRequestAbort } from '@/composables/useRequestAbort'
import { useUserStore } from '@/stores/user'
import { hasVerifiedFactoryOwner } from '@/utils/catalogSource'
import { PERMISSIONS, ROLES } from '@/utils/constants'
import { reviewCertainty, reviewChanges, reviewDraft, reviewSizes, reviewSuggestions, reviewTags } from '@/utils/entryReview'
import type { DictItem } from '@/types/dict'
import type { OcrResult, ProductDetail } from '@/types/product'
import type { TaskItem } from '@/types/task'
import type { RspuVariant } from '@/types/variant'
import SixDimFields from './SixDimFields.vue'

const props = defineProps<{ task: TaskItem; categories: DictItem[]; prefill?: boolean; fillStyle?: boolean }>()
const emit = defineEmits<{ close: [] }>()
const user = useUserStore()
const message = useMessage()
const dialog = useDialog()
const signal = useRequestAbort()
const loading = ref(false)
const saving = ref(false)
const error = ref('')
const detail = ref<ProductDetail>()
const variants = ref<RspuVariant[]>([])
const draft = ref<ReturnType<typeof reviewDraft>>()
const master = computed(() => detail.value?.rspu)
const image = computed(() => detail.value?.images?.find(row => row.primary))
const category = computed(() => props.categories.find(item => item.dictCode === master.value?.categoryCode)?.dictName
  || master.value?.categoryPath || master.value?.categoryCode)
const ocr = computed(() => props.task.result?.ocr as OcrResult | undefined)
const sizes = computed(() => reviewSizes(variants.value, image.value?.variantId, master.value?.keySpecs?.dimensions, ocr.value))
const simulated = computed(() => props.task.result?.mock === true || String(props.task.result?.model).toLowerCase() === 'mock'
  || ocr.value?.otherInfo?.notes === 'AI Mock 数据')
const comparison = computed(() => props.task.result?.sixDimSuggestions
  ? reviewSuggestions(props.task.result) : reviewTags(props.task.result?.sixDimTags))
const certainty = computed(() => reviewCertainty(props.task.result))
const comparisonLabel = computed(() => props.task.result?.sixDimSuggestions ? 'AI 建议' : '任务记录')
const sameRevision = computed(() => props.task.result?.imageRevision == null ||
  props.task.result.imageRevision === image.value?.contentRevision)
const canAdopt = computed(() => !simulated.value && !!props.task.result?.sixDimSuggestions && !!image.value && sameRevision.value
  && props.task.imageIds?.[0] === image.value.imageId && props.task.result.categoryCode === master.value?.categoryCode)
const suggestedType = computed(() => typeof props.task.result?.suggestedType === 'string' ? props.task.result.suggestedType : '')
const suggestedStyle = computed(() => typeof props.task.result?.suggestedStyle === 'string' ? props.task.result.suggestedStyle : '')
let initialPatch: string | undefined
const acceptStyle = ref(false)
const writable = computed(() => user.hasPermission(PERMISSIONS.PRODUCT_UPDATE) && (user.isPlatformStaff
  || (user.hasRole(ROLES.FACTORY_ADMIN) && hasVerifiedFactoryOwner(master.value, user.userInfo?.factoryCodes ?? []))))
const changes = computed(() => {
  if (!master.value || !draft.value) return null
  const patch = reviewChanges(master.value, draft.value)
  if (!acceptStyle.value || !canAdopt.value || !suggestedStyle.value) return patch
  return { ...patch, expectedUpdatedAt: master.value.updatedAt, styleCodes: [suggestedStyle.value] }
})
const warnings = computed(() => {
  const notes = [...sizes.value.warnings]
  const warning = props.task.result?.sixDimWarning
  if (typeof warning === 'string' && warning) notes.push(`识别建议需复核。${warning}`)
  if (!draft.value?.productTypeCode) notes.push('尚未选择二级类型，请结合实际用途判断。')
  if (props.task.result?.categoryCode && props.task.result.categoryCode !== master.value?.categoryCode) {
    notes.push('识别时的一级品类与当前主档不同，请以实际商品为准。')
  }
  if (!sameRevision.value || (props.task.imageIds?.[0] && image.value?.imageId !== props.task.imageIds[0])) {
    notes.push('当前主图与识别任务的图片不同，请谨慎参考旧建议。')
  }
  return notes
})

async function load() {
  if (loading.value || saving.value) return
  loading.value = true
  error.value = ''
  try {
    const [product, rows] = await Promise.all([
      getProductDetail(props.task.rspuId, { signal }),
      listVariantsByRspu(props.task.rspuId, { signal })
    ])
    if (signal.aborted) return
    detail.value = product
    variants.value = rows
    acceptStyle.value = false
    const original = product.rspu
    const canPrefill = props.prefill && canAdopt.value && writable.value && !original.productTypeCode
      && !Object.values(reviewTags(original.sixDimTags)).some(values => values.length)
    draft.value = reviewDraft(original, canPrefill ? props.task.result : undefined)
    acceptStyle.value = !!(canPrefill && props.fillStyle && suggestedStyle.value
      && ['', '待识别', 'TBD'].includes(original.positioningLabel?.trim() ?? ''))
    initialPatch = JSON.stringify(changes.value)
  } catch (e) {
    error.value = e instanceof Error ? e.message : '读取商品资料失败'
  } finally {
    loading.value = false
  }
}
onMounted(load)

function discardThen(action: () => void) {
  if (saving.value) return
  if (!changes.value || initialPatch === JSON.stringify(changes.value)) return action()
  dialog.warning({
    title: '放弃未保存的修改？',
    content: '当前修改尚未写入商品。',
    positiveText: '放弃修改',
    negativeText: '继续核对',
    onPositiveClick: action
  })
}

async function save() {
  if (!writable.value || !changes.value || saving.value || loading.value || !master.value) return
  if (!draft.value?.productName.trim() && changes.value.productName !== undefined) {
    error.value = '请填写商品名称'
    return
  }
  saving.value = true
  error.value = ''
  try {
    const warning = await updateProduct(master.value.rspuId, changes.value)
    if (!signal.aborted) {
      if (warning) message.warning(warning, { duration: 9000 })
      else message.success('商品修改已保存，识别任务记录保留原值')
      emit('close')
    }
  } catch (e) {
    error.value = e instanceof Error ? e.message : '保存失败，请检查商品资料'
  } finally {
    saving.value = false
  }
}
</script>

<template>
  <n-modal
    show preset="card" title="核对商品资料" :mask-closable="false" :close-on-esc="!saving" :closable="!saving"
    style="width: min(1020px, 95vw)" @update:show="value => !value && discardThen(() => emit('close'))"
  >
    <n-spin :show="loading">
      <div v-if="master && draft" class="review">
        <aside>
          <div class="photo">
            <n-image
              v-if="image" :src="'/api/v1/images/' + image.imageId" alt="当前商品主图"
              object-fit="contain" width="100%" height="220"
            />
            <span v-else>暂无主图</span>
          </div>
          <h3>{{ category }} · {{ master.rspuCode || '尚未发号' }}</h3>
          <dl>
            <dt>变体尺寸</dt><dd>{{ sizes.variant || '未确定' }}</dd>
            <dt>主档规格</dt><dd>{{ sizes.master || '未填写' }}</dd>
            <dt>图片读数</dt><dd>{{ sizes.detected || '未识别' }}</dd>
            <dt>图片品名</dt><dd>{{ ocr?.productName || '未识别' }}</dd>
          </dl>
          <div v-if="master.description" class="description">{{ master.description }}</div>
          <p class="note">一级品类与尺寸在此仅供核对，图片读数不会覆盖规格。</p>
        </aside>
        <section>
          <n-alert v-if="warnings.length" type="warning" :show-icon="false" class="warnings">
            <div v-for="note in warnings" :key="note">{{ note }}</div>
          </n-alert>
          <label for="review-name">商品名称</label>
          <n-input
            v-model:value="draft.productName" :input-props="{ id: 'review-name' }"
            :maxlength="256" :disabled="!writable || saving || loading" placeholder="请填写商品名称"
          />
          <n-space v-if="task.result?.imageRevision" vertical style="margin-top: 12px">
            <span v-if="task.result.style">风格建议 · {{ task.result.style }}</span>
            <n-checkbox
              v-if="canAdopt && suggestedStyle && writable && (!prefill || fillStyle) && ['TBD', '待识别', ''].includes(master.positioningLabel || '')"
              v-model:checked="acceptStyle" :disabled="saving"
            >
              采用建议风格
            </n-checkbox>
            <n-space v-if="suggestedType" align="center">
              <span>二级类型建议 · {{ task.result.suggestedTypeName || suggestedType }}</span>
              <n-button
                v-if="canAdopt && writable && !draft.productTypeCode" text type="primary"
                :disabled="saving" @click="draft.productTypeCode = suggestedType"
              >
                采用类型
              </n-button>
            </n-space>
          </n-space>
          <h3>二级类型与六维特征</h3>
          <n-alert v-if="simulated" type="warning">历史模拟结果，仅供查看，不能采纳。</n-alert>
          <p v-else-if="Object.keys(certainty).length" class="note">请优先核对推测项。标记只说明本次 AI 建议的依据，修改后需保存。</p>
          <p v-else class="note">选框显示当前主档，下方为{{ comparisonLabel }}。本次任务未记录逐维判断。</p>
          <SixDimFields
            v-model="draft.tags" v-model:product-type-code="draft.productTypeCode"
            with-product-type :category-code="master.categoryCode" :disabled="!writable || saving || loading"
            :comparison="comparison" :comparison-label="comparisonLabel" :allow-suggestions="canAdopt" :certainty="certainty"
          />
        </section>
      </div>
      <div v-else-if="loading" style="min-height: 160px" />
    </n-spin>
    <template #footer>
      <n-alert v-if="error" type="error" style="margin-bottom: 12px">{{ error }}</n-alert>
      <div class="footer">
        <span class="note">{{ !writable ? '仅查看' : changes ? '保存后，人工修改和清空的标签将受保护。' : '核对无修改时，无需保存。' }}</span>
        <n-space>
          <n-button v-if="error" :disabled="saving || loading" @click="discardThen(load)">重新加载</n-button>
          <n-button :disabled="saving" @click="discardThen(() => emit('close'))">{{ changes ? '取消' : '完成核对' }}</n-button>
          <n-button v-if="writable" type="primary" :loading="saving" :disabled="!changes || loading" @click="save">
            保存修改
          </n-button>
        </n-space>
      </div>
    </template>
  </n-modal>
</template>

<style scoped>
.review { display: grid; grid-template-columns: 32% minmax(0, 1fr); gap: 24px; max-height: 67vh; overflow: auto; }
aside, section { min-width: 0; }
aside { background: var(--rsdp-bg); padding: 14px; overflow-wrap: anywhere; }
.photo { background: var(--rsdp-card-bg); display: grid; place-items: center; min-height: 88px; }
h3 { font-size: 15px; margin: 16px 0 6px; }
dl { display: grid; grid-template-columns: auto 1fr; gap: 6px 14px; }
dd { margin: 0; }
.description { max-height: 108px; overflow: auto; white-space: pre-line; }
.note, dt { font-size: 13px; color: var(--rsdp-text-secondary); }
.note { margin: 0 0 10px; }
aside .note { margin: 12px 0 0; }
.footer { display: flex; flex-wrap: wrap; gap: 8px; align-items: center; justify-content: space-between; }
.footer .note { margin: 0; }
.warnings { margin-bottom: 12px; }
label { display: block; margin-bottom: 4px; }
.review :deep(.six-dim-fields) { grid-template-columns: repeat(2, minmax(0, 1fr)); }
.review :deep(.six-dim-fields > div:first-child) { grid-column: 1 / -1; }
@media (max-width: 760px) {
  .review { grid-template-columns: minmax(0, 1fr); gap: 14px; max-height: 60vh; }
  .review :deep(.six-dim-fields) { grid-template-columns: minmax(0, 1fr); }
}
</style>
