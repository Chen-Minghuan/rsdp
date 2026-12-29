<script setup lang="ts">
import { computed, nextTick, ref, watch } from 'vue'
import { NButton, NCheckbox, NImage, NSelect, NSpin, useMessage } from 'naive-ui'
import { needCheck } from './useEntryApproval'
import { getProductDetail, updateProduct } from '@/api/product'
import { applyAi, previewAi } from '@/api/productAi'
import { useSixDimCatalog } from '@/composables/useSixDimCatalog'
import { useUserStore } from '@/stores/user'
import type { EntryMediaJob } from '@/types/entryTask'
import type { ProductDetail } from '@/types/product'
import { hasVerifiedFactoryOwner } from '@/utils/catalogSource'
import { PERMISSIONS, ROLES } from '@/utils/constants'
import { emptyMediaDraft, type MediaDraft, mediaPlan, quickReviewIssue, reviewType, sameMediaAdvice } from '@/utils/entryMediaReview'
import { matchSixDimOption } from '@/utils/sixDimDictionary'
import { entryTermIndex, selectedTermNotes } from '@/utils/sixDimGuidance'
import { formatSixDimValue, getSixDimSchema } from '@/utils/sixDimLabels'

const props = defineProps<{
  jobs: EntryMediaJob[]
  initial: string
  reloadKey: number
  rows: Map<string, string>
  busy: boolean
  stale: boolean
  setSaving: (value: boolean) => void
  refresh: () => Promise<EntryMediaJob[] | undefined>
}>()
const emit = defineEmits<{ detail: [job: EntryMediaJob] }>()
const user = useUserStore()
const toast = useMessage()
const selected = ref(props.initial || props.jobs[0].draft)
const job = computed(() => props.jobs.find(j => j.draft === selected.value) ?? props.jobs[0])
const list = ref<HTMLElement>()
const detail = ref<ProductDetail>()
const loading = ref(false)
const saving = ref(false)
const error = ref('')
const editor = ref('')
const revision = ref(0)
const identity = computed(() => {
  const j = job.value
  return JSON.stringify([j.draft, j.rspuId, j.taskId, j.suggestionTaskId, j.imageId, j.revision, j.category,
    j.reviewReason, j.missingFields, j.typeCode, j.styleCode, j.tags, j.inferredDimensions, j.unknownDimensions,
    j.automaticDimensions, j.pendingDimensions, j.ambiguousDimensions, j.fieldEdits])
})
const drafts = ref(new Map<string, MediaDraft>())
const draft = computed(() => drafts.value.get(identity.value)!)
const category = computed(() => job.value.category)
const knownType = computed(() => detail.value ? reviewType(job.value, detail.value) : '')
const type = computed(() => knownType.value || draft.value?.type || '')
function pickType(code: string) {
  draft.value.type = code
  draft.value.edits = {}
  editor.value = ''
}
const catalog = useSixDimCatalog(category, type)
const { types, profiles, scopedOptions, options, error: catalogError } = catalog
const schema = computed(() => getSixDimSchema(category.value))
const waiting = computed(() => loading.value || catalog.loading.value || catalog.typesLoading.value)
const typeLabel = computed(() => types.value.find(t => t.code === type.value)?.name)
const issue = computed(() => {
  if (!detail.value) return ''
  if (!user.hasPermission(PERMISSIONS.PRODUCT_UPDATE) || !(user.isPlatformStaff ||
    (user.hasRole(ROLES.FACTORY_ADMIN) && hasVerifiedFactoryOwner(detail.value.rspu, user.userInfo?.factoryCodes ?? [])))) {
    return '当前账号只能查看这款商品。'
  }
  return quickReviewIssue(job.value, detail.value) || catalogError.value
    || (!types.value.length || (type.value && !typeLabel.value) ? '请在完整复核中确认商品类型，再核对适用的标签。' : '')
})
const plan = computed(() => !type.value || !detail.value || waiting.value || issue.value ? undefined
  : mediaPlan(job.value, detail.value, scopedOptions, draft.value))
const gaps = computed(() => plan.value?.axes.filter(a => a.missing) ?? [])
const automatic = computed(() => job.value.automaticDimensions?.length ?? 0)
const checkArms = computed(() => {
  const rspu = detail.value?.rspu
  return rspu?.categoryCode === 'FS' && !rspu.sixDimTags?.C?.length && !draft.value?.edits.C
    && (!job.value.pendingDimensions || job.value.pendingDimensions.includes('C'))
    && (!knownType.value || knownType.value === 'ARMCHAIR')
    && (job.value.typeCode === 'ARMCHAIR' || rspu.productName?.includes('餐椅') || knownType.value === 'ARMCHAIR')
})
function confirmSide(code: 'ARMCHAIR' | 'DINING_CHAIR', side: 'FS-扶手' | 'FS-无扶手') {
  draft.value.type = code
  draft.value.edits.C = [side]
  editor.value = ''
}
const uncertain = computed(() => plan.value?.axes.filter(a => ['inferred', 'ambiguous'].includes(a.source)).map(a => label(a.key)) ?? [])
const active = computed(() => plan.value?.axes.find(a => a.key === editor.value) || gaps.value[0])
const termIndex = computed(() => entryTermIndex(catalog.dicts.value))
const evidence = computed(() => {
  const axis = active.value
  return axis ? selectedTermNotes(termIndex.value, axis.key, axis.values, axis.choices) : []
})
const limit = computed(() => {
  const key = active.value?.key
  return key && profiles.value.find(p => p.dims[key]?.maxSelections)?.dims[key].maxSelections
})
function label(key: string) {
  return schema.value.dims[key]?.label || '维度 ' + key
}
function readable(key: string, values: string[]) {
  const terms = options(key)
  return values.map(v => terms.find(o => o.value === v)?.label.replace(/ · (材质|面料)$/, '') || formatSixDimValue(v)).join('、')
}
watch([identity, revision, () => props.reloadKey], async ([key], _, onCleanup) => {
  selected.value = job.value.draft
  if (!drafts.value.has(key)) drafts.value.set(key, emptyMediaDraft())
  detail.value = undefined
  editor.value = ''
  error.value = ''
  const controller = new AbortController()
  onCleanup(() => controller.abort())
  loading.value = true
  try {
    const data = await getProductDetail(job.value.rspuId, { signal: controller.signal })
    if (!controller.signal.aborted) detail.value = data
  } catch (e) {
    if (!controller.signal.aborted) error.value = e instanceof Error ? e.message : '读取商品失败，请重试。'
  } finally {
    if (!controller.signal.aborted) loading.value = false
  }
}, { immediate: true })

function choose(id: string) {
  selected.value = id
  nextTick(() => {
    const item = list.value?.querySelector<HTMLElement>('[aria-pressed=true]')
    if (!item || !list.value) return
    const thumb = item.getBoundingClientRect()
    const frame = list.value.getBoundingClientRect()
    if (thumb.top < frame.top || thumb.bottom > frame.bottom) list.value.scrollTop += thumb.top - frame.top
    if (thumb.left < frame.left || thumb.right > frame.right) list.value.scrollLeft += thumb.left - frame.left
  })
}
function nextId() {
  return props.jobs[(props.jobs.indexOf(job.value) + 1) % props.jobs.length].draft
}
function update(values: string[]) {
  if (!active.value) return
  if (limit.value && values.length > limit.value) {
    toast.warning('该项最多选择 ' + limit.value + ' 个标签')
    return
  }
  // 仍有缺项时继续逐项补齐，最后一项保留判据供提交前检查。
  const key = active.value.key
  draft.value.edits[key] = values
  if (!gaps.value.length) editor.value = key
}
async function reload() {
  if (await props.refresh()) revision.value++
}
async function save() {
  const p = plan.value
  if (saving.value || props.stale || props.busy || !p?.ready || !p.patch) return
  const item = job.value
  const key = identity.value
  const next = nextId()
  saving.value = true
  props.setSaving(true)
  error.value = ''
  try {
    if (p.manual) {
      const [current] = await previewAi([item.rspuId])
      if (identity.value !== key || !sameMediaAdvice(item, current)) {
        error.value = '任务或可补项已变化，请刷新后重新核对。'
        return
      }
      const warning = await updateProduct(item.rspuId, p.patch)
      if (warning) toast.warning(warning)
    } else {
      const result = await applyAi('fill', [{ ...item, missingFields: p.fields }], false)
      if (result.processed !== 1) {
        error.value = result.skipped[0]?.reason || '本款未保存，请刷新后重试。'
        return
      }
    }
    const rows = await props.refresh()
    if (!rows) {
      toast.warning('保存请求已成功，请刷新确认复核结果。')
      return
    }
    drafts.value.set(key, emptyMediaDraft())
    if (rows.some(j => j.draft === item.draft && needCheck(j))) {
      revision.value++
      toast.warning('已保存修改，这款商品仍有需要核对的内容。')
    } else {
      if (rows.some(j => j.rspuId === item.rspuId && (j.saved || j.pendingDimensions?.length === 0))) toast.success(item.name + ' 已通过复核')
      else toast.warning('已保存修改，商品状态已变化，请核对最新结果。')
      if (props.jobs.length) choose(next)
    }
  } catch (e) {
    error.value = e instanceof Error ? e.message : '保存失败，请重试。'
  } finally {
    saving.value = false
    props.setSaving(false)
  }
}
</script>

<template>
  <div class="workspace">
    <nav ref="list" aria-label="待核对的商品">
      <button
        v-for="j in jobs" :key="j.draft" type="button" :aria-pressed="job.draft === j.draft"
        :disabled="busy" @click="choose(j.draft)"
      >
        <img :src="'/api/v1/images/' + j.imageId" alt="" loading="lazy">
        <span><b>{{ j.name }}</b><small>{{ j.code }}</small><small>{{ rows.get(j.draft) }}</small></span>
      </button>
    </nav>
    <div class="photo">
      <n-image :key="job.imageId" :src="'/api/v1/images/' + job.imageId" :alt="job.name + '主图'" object-fit="contain" />
      <small>点击主图放大</small>
    </div>
    <div class="decision" aria-live="polite">
      <div class="title">
        <strong>{{ job.name }}</strong>
        <small>{{ job.code }} · {{ rows.get(job.draft) }}</small>
        <n-button v-if="!issue" text size="small" :disabled="busy" @click="emit('detail', job)">修改类型与全部标签 ↗</n-button>
      </div>
      <n-spin v-if="waiting" size="small" description="读取已保存的标签" />
      <p v-else-if="issue" class="notice">{{ issue }}</p>
      <div v-else-if="detail && checkArms" class="notice">
        <b>座面两侧有能托住前臂的扶手吗？</b> 座下横档和靠背立柱不算扶手。
        <div v-if="!knownType" class="editor choices">
          <template v-if="detail.rspu.productName?.includes('餐椅') && types.some(t => t.code === 'DINING_CHAIR')">
            <n-button size="small" :disabled="busy" @click="confirmSide('DINING_CHAIR', 'FS-无扶手')">无扶手 · 餐椅</n-button>
            <n-button size="small" :disabled="busy" @click="confirmSide('DINING_CHAIR', 'FS-扶手')">有扶手 · 餐椅</n-button>
          </template>
          <n-button v-if="types.some(t => t.code === 'ARMCHAIR')" size="small" :disabled="busy" @click="confirmSide('ARMCHAIR', 'FS-扶手')">
            有扶手 · 扶手椅
          </n-button>
        </div>
        <template v-else>若无扶手，请点“修改类型与全部标签”先更正已存类型。</template>
      </div>
      <div v-if="detail && !waiting && !issue && !knownType" class="editor">
        <b>{{ type ? '商品类型' : checkArms ? '或选择其他类型' : '先按图选择商品类型' }}</b>
        <n-select
          filterable :disabled="busy" :value="type || null" :options="types" label-field="name" value-field="code"
          placeholder="选择类型后匹配适用标签" @update:value="pickType"
        />
      </div>
      <template v-if="plan && detail">
        <div class="metadata">
          <span v-if="knownType">类型 · {{ typeLabel }}</span>
          <n-checkbox v-if="plan.style" v-model:checked="draft.style" :disabled="busy">补入风格 · {{ job.style || plan.style }}</n-checkbox>
          <span v-else-if="detail.rspu.positioningLabel && detail.rspu.positioningLabel !== 'TBD'">风格 · {{ detail.rspu.positioningLabel }}</span>
          <small v-if="automatic">已自动保存 {{ automatic }} 维，点击可修改</small>
        </div>
        <div class="notice">
          <b v-if="gaps.length">还需选择{{ gaps.map(a => label(a.key)).join('、') }}。</b>
          <template v-if="uncertain.length">{{ uncertain.join('、') }}为推测或有备选，请核对。</template>
          <template v-if="!gaps.length && !uncertain.length">待填项已齐，请对照主图确认，点击建议可调整。</template>
        </div>
        <div class="axes">
          <button
            v-for="a in plan.axes" :key="a.key" type="button" :class="{
              attention: a.missing || a.source === 'inferred' || a.source === 'ambiguous',
              changed: a.source === 'edited' || a.source === 'automatic', selected: active?.key === a.key
            }"
            :disabled="busy || a.source === 'saved' || a.source === 'protected'" @click="editor = editor === a.key ? '' : a.key"
          >
            <small>
              {{ label(a.key) }}
              <span v-if="a.source === 'automatic'">智能采纳</span>
              <span v-else-if="a.source === 'saved'">已填</span>
              <span v-else-if="a.source === 'protected'">人工保留</span>
              <span v-else-if="a.source === 'ambiguous'">有备选</span>
              <span v-else-if="a.source === 'inferred'">推测</span><span v-else-if="a.source === 'edited' && !a.missing">已调整</span>
            </small>
            <b>{{ a.source === 'protected' ? '留空' : a.missing ? '请选择' : readable(a.key, a.values) }}</b>
          </button>
        </div>
        <div v-if="active" class="editor">
          <b>{{ label(active.key) }}</b>
          <n-select
            :key="active.key" multiple filterable clearable :disabled="busy" :value="active.values"
            :options="active.choices" :filter="matchSixDimOption" :placeholder="'按图选择' + label(active.key)"
            @update:value="update"
          />
          <n-button v-if="draft.edits[active.key]" text :disabled="busy" @click="delete draft.edits[active.key]; editor = ''">重置</n-button>
          <small v-for="note in evidence" :key="note" class="criterion">{{ note }}</small>
        </div>
      </template>
      <div v-if="error || stale" class="failure">
        {{ error || '任务列表未更新，刷新后再继续。' }}
        <n-button size="small" :disabled="busy" @click="reload">重新读取</n-button>
      </div>
      <div class="actions">
        <n-button v-if="jobs.length > 1" :disabled="busy" @click="choose(nextId())">先看下一款</n-button>
        <n-button v-if="issue && !waiting" type="primary" :disabled="busy" @click="emit('detail', job)">打开完整复核</n-button>
        <n-button v-else type="primary" :loading="saving" :disabled="busy || stale || !plan?.ready" @click="save">
          {{ jobs.length > 1 ? '通过并保存，下一款 →' : '通过并保存' }}
        </n-button>
      </div>
    </div>
  </div>
</template>

<style scoped src="./EntryMediaReview.css"></style>
