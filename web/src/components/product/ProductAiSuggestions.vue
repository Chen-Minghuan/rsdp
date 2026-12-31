<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { NButton, NCheckbox, NCheckboxGroup, NSpin } from 'naive-ui'
import { SIX_DIM_KEYS, useSixDimDictionaries } from '@/composables/useSixDimCatalog'
import type { DictItem } from '@/types/dict'
import type { AiAction, ProductAiRow } from '@/types/productAi'
import { aiLabel, eligibleFor } from '@/utils/productAi'
import { productAiSuggestions } from '@/utils/productAiSuggestions'
import { getSixDimSchema } from '@/utils/sixDimLabels'

const props = defineProps<{
  row?: ProductAiRow
  dictionaries?: Record<string, DictItem[]>
  busy: boolean
  loading: boolean
  error: string
  directFill: boolean
  canFill: boolean
}>()
const chosen = defineModel<string[]>('chosen', { required: true })
const extras = defineModel<boolean>('extras', { required: true })
const emit = defineEmits<{ refresh: []; confirm: [action: AiAction]; assess: [] }>()

const open = ref(false)
const { dicts } = useSixDimDictionaries()
const disabled = computed(() => props.loading || props.busy || !!props.error)
const suggestions = computed(() => {
  const row = props.row
  if (!open.value || !row?.visionReady || !row.current || row.reviewBlocked) return
  return productAiSuggestions(row, getSixDimSchema(row.category).dims, { ...dicts.value, ...props.dictionaries })
})
const single = computed(() => props.directFill && suggestions.value?.suggested[0])
const canAdopt = computed(() => props.row && eligibleFor(props.row, 'adopt'))
const detailsOpen = ref(false)
watch(() => suggestions.value?.fold, fold => { detailsOpen.value = fold === false })
const needsType = computed(() => props.row?.fillType && SIX_DIM_KEYS.some(key => props.row?.missingFields?.includes(key)))
const confidence: Record<string, string> = { high: '高', mid: '中', medium: '中', low: '低' }
</script>

<template>
  <header class="heading">
    <div class="title">
      <h2>
        <svg width="19" height="19" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linejoin="round" stroke-linecap="round" aria-hidden="true">
          <path d="M10 3c1.2 6.3 2.7 7.8 9 9-6.3 1.2-7.8 2.7-9 9-1.2-6.3-2.7-7.8-9-9 6.3-1.2 7.8-2.7 9-9ZM19 2v5m-2.5-2.5h5" />
        </svg>
        AI 商品识别
      </h2>
      <span v-if="row" class="status" :class="{ saved: row.saved, warning: row.historical || row.failed || (row.canAdopt && row.mode !== 'smart') }">
        {{ aiLabel(row) }}
      </span>
    </div>
    <div class="tools">
      <n-button text size="small" class="refresh" title="刷新识别建议" aria-label="刷新" :loading="loading" :disabled="busy" @click="emit('refresh')">
        <template #icon>
          <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linejoin="round" stroke-linecap="round" aria-hidden="true">
            <path d="M20 10a8 8 0 1 0-.6 6M20 4v6h-6" />
          </svg>
        </template>
        <span>刷新</span>
      </n-button>
      <button v-if="row" type="button" class="toggle" :aria-expanded="open" @click="open = !open">
        {{ open ? '收起' : '查看识别建议' }}<i aria-hidden="true" />
      </button>
    </div>
  </header>

  <template v-if="open && row">
    <div v-if="row.running || row.autoPending" class="progress" role="status">
      <n-spin size="small" />{{ row.running ? '识别中 ' + (row.progress || 0) + '%' : '正在自动保存建议' }}
    </div>
    <p v-if="row.failed" class="failure" role="alert">{{ row.errorMessage || '有失败步骤' }}</p>
    <p v-if="row.historical" class="warning">这是同一主图的历史建议，请逐项核对。</p>
    <p v-if="!row.imageId" class="hint">请先添加商品主图。</p>
    <template v-if="suggestions">
      <p v-if="row.autoNote && !row.saved && !row.autoPending" class="warning">{{ row.autoNote }}</p>
      <p v-if="!row.saved && !canAdopt && !row.running && !row.autoPending && row.pendingDimensions?.length" class="hint">
        缺少建议或有冲突的特征，可在「编辑元数据」中补充。
      </p>
      <div v-if="single" class="fill single">
        <div>
          <span class="label">{{ single.name }}建议</span>
          <strong>{{ single.value }}</strong>
          <small v-if="single.note" :class="single.tone">{{ single.note }}</small>
        </div>
        <n-button type="primary" size="small" :disabled="disabled || !canFill" @click="emit('confirm', 'fill')">
          补充{{ single.name }}
        </n-button>
      </div>
      <div v-else-if="suggestions.suggested.length || canAdopt" class="fill">
        <div v-if="suggestions.suggested.length" class="caption">
          <strong>可补充 {{ suggestions.suggested.length }} 项</strong>
          <span>只补空项，保留已有内容</span>
        </div>
        <n-checkbox-group v-if="suggestions.suggested.length" v-model:value="chosen" class="options" :disabled="disabled">
          <n-checkbox v-for="field in suggestions.suggested" :key="field.key" :value="field.key">
            <span class="label">{{ field.name }}</span>{{ field.value }}
            <small v-if="field.note" :class="field.tone">{{ field.note }}</small>
          </n-checkbox>
        </n-checkbox-group>
        <p v-if="needsType" class="hint">
          {{ row.missingFields?.includes('type') ? '补充六维特征时，请同时勾选二级类型。' : '请先在「编辑元数据」中设置二级类型，再补充六维特征。' }}
        </p>
        <div class="save">
          <n-checkbox v-if="canAdopt && (row.color || row.fabric?.length || row.scene?.length)" v-model:checked="extras" :disabled="disabled">
            采纳六维时一并补充主色、面料和场景
          </n-checkbox>
          <div class="buttons">
            <n-button v-if="suggestions.suggested.length" size="small" :type="canAdopt ? 'default' : 'primary'" :disabled="disabled || !canFill" @click="emit('confirm', 'fill')">
              保存所选{{ chosen.length ? '（' + chosen.length + '）' : '' }}
            </n-button>
            <n-button v-if="canAdopt" type="primary" size="small" :disabled="disabled" @click="emit('confirm', 'adopt')">采纳六维</n-button>
          </div>
        </div>
      </div>

      <div v-if="suggestions.other.length || suggestions.written || suggestions.retained || row.adopted" class="recap">
        <span v-if="suggestions.written"><span class="label">自动写入</span>{{ suggestions.written }}</span>
        <span v-else-if="row.adopted">已有采纳记录</span>
        <span v-if="suggestions.retained"><span class="label">保留原值</span>{{ suggestions.retained }}</span>
        <button v-if="suggestions.other.length" type="button" class="toggle" :aria-expanded="detailsOpen" @click="detailsOpen = !detailsOpen">
          识别明细<i aria-hidden="true" />
        </button>
      </div>
      <dl v-if="detailsOpen && suggestions.other.length">
        <div v-for="field in suggestions.other" :key="field.key">
          <dt>{{ field.name }}</dt>
          <dd>
            {{ field.value }}
            <small v-if="field.note" :class="field.tone">{{ field.note }}</small>
          </dd>
        </div>
      </dl>
    </template>
    <footer v-if="row.model || (!row.running && !row.autoPending && row.imageId)">
      <span v-if="row.model">{{ row.model }} · 置信度{{ confidence[row.confidence || ''] || row.confidence || '未评级' }}</span>
      <div class="tools">
        <n-button
          v-if="suggestions && !row.running && !row.autoPending && Object.keys(row.fieldSuggestions || {}).length"
          text size="small" :disabled="disabled" @click="emit('assess')"
        >
          字段抽检
        </n-button>
        <slot />
      </div>
    </footer>
  </template>
</template>

<style scoped>
.heading, .title, h2, .tools, .toggle, .progress, .single, .caption, .save, .buttons, .recap, footer {
  display: flex; align-items: center; flex-wrap: wrap; gap: 8px 12px;
}
.heading, .single, .save, footer { justify-content: space-between; }
.tools, .buttons, .recap .toggle { margin-left: auto; }
.tools { gap: 18px; }
h2 { margin: 0; font-size: 16px; gap: 7px; }
h2 svg, .toggle { color: #365f51; }
.status, small { padding: 2px 7px; border-radius: 5px; font-size: 12px; background: var(--rsdp-bg); }
.saved { color: #365f51; background: var(--rsdp-success-bg); }
.warning { color: #845421; background: #faf3e8; }
.failure { color: var(--rsdp-error); background: var(--rsdp-error-bg); }
.toggle { gap: 8px; background: none; font: inherit; font-size: 13px; cursor: pointer; padding: 4px 2px; border: none; }
.toggle i { width: 6px; height: 6px; border: solid currentColor; border-width: 0 1.5px 1.5px 0; transform: translateY(-2px) rotate(45deg); }
.toggle[aria-expanded=true] i { transform: translateY(2px) rotate(225deg); }
.toggle:hover { text-decoration: underline; }
p { margin: 0; font-size: 13px; }
p.warning, p.failure { padding: 8px 12px; border-radius: 6px; }
.fill { background: #f3f6f4; padding: 14px 16px; border-radius: 10px; }
.label, dt, .caption span, .hint, footer { font-size: 13px; color: #617069; }
.label { margin-right: 12px; }
.single .label { color: #365f51; }
.single strong { font-size: 15px; }
.single > div { min-width: 0; flex: 1; }
small { display: inline-block; margin-left: 4px; padding: 1px 5px; }
.options, dl { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 12px 20px; margin: 14px 0; }
.options :deep(.n-checkbox__label) { min-width: 0; }
.options .label { display: inline-block; min-width: 5em; }
.save:not(:first-child) { border-top: 1px solid #dce4df; margin-top: 12px; padding-top: 12px; }
.recap { gap: 4px 28px; }
dl { grid-template-columns: repeat(3, minmax(0, 1fr)); margin: 0 0 2px; }
dd { margin: 3px 0 0; }
footer { border-top: 1px solid var(--rsdp-border); padding-top: 12px; }
@container (max-width: 600px) {
  .options { grid-template-columns: 1fr; }
  dl { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .recap { gap: 6px 14px; }
}
@container (max-width: 460px) {
  .title { gap: 6px; }
  .heading .tools { gap: 10px; }
  .refresh span { display: none; }
  .refresh :deep(.n-button__icon) { margin: 0; }
  .single .label, .single strong { display: block; }
  .fill { padding: 12px; }
  .recap > span:first-child { width: 100%; }
  footer .tools { margin-left: 0; }
}
</style>
