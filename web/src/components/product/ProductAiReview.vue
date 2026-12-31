<script setup lang="ts">
import {
  NButton, NCheckbox, NCheckboxGroup, NImage, NModal, NPagination, NSelect, NSpace, NSpin, NTag,
  NText, useMessage
} from 'naive-ui'
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { previewAi, applyAi, feedbackAi } from '@/api/productAi'
import { SIX_DIM_KEYS } from '@/composables/useSixDimCatalog'
import type { DictItem } from '@/types/dict'
import type { ProductAiRow, AiAction, AiOutcome, AiVerdict } from '@/types/productAi'
import { aiEstimate, aiFields, aiLabel, automaticLabels, eligibleFor, reviewFields, verdictOptions } from '@/utils/productAi'
import { canFillSingleField } from '@/utils/productAiSuggestions'
import { getSixDimSchema } from '@/utils/sixDimLabels'
import ProductAiSuggestions from './ProductAiSuggestions.vue'

const props = defineProps<{ ids: string[]; compact?: boolean; center?: boolean; updated?: string; dictionaries?: Record<string, DictItem[]> }>()
const emit = defineEmits<{ saved: []; submitted: [ids: string[]]; advice: [row?: ProductAiRow] }>()
const message = useMessage()
const rows = ref<ProductAiRow[]>([])
const error = ref('')
const loading = ref(false)
const busy = ref(false)
const extras = ref(false)
const excluded = ref<string[]>([])
const outcome = ref<AiOutcome>()
const pending = ref<{ action: AiAction; items: ProductAiRow[]; extras: boolean }>()
const page = ref(1)
const statusLabels: Record<string, string> = { pending: '排队中', processing: '处理中', done: '已完成', partial_success: '部分成功', failed: '失败' }
const assessment = ref<ProductAiRow>()
const verdicts = ref<Record<string, AiVerdict>>({})
const chosen = ref<string[]>([])
const axes: readonly string[] = SIX_DIM_KEYS
const available = computed(() => [...new Set(rows.value.flatMap(row => row.missingFields || []))])
const directFill = computed(() => !!props.compact && rows.value.length === 1 && canFillSingleField(rows.value[0]))
const fillRows = computed(() => rows.value.map(row => ({
  ...row, missingFields: row.missingFields?.filter(key => directFill.value || chosen.value.includes(key))
})).filter(row => !(row.missingFields?.some(key => axes.includes(key)) && row.fillType && !row.missingFields?.includes('type'))))
const estimate = computed(() => pending.value && aiEstimate(pending.value.action, pending.value.items))
const fillConfirmation = computed(() => {
  if (!props.compact || pending.value?.action !== 'fill') return
  const item = pending.value.items[0]
  const keys = item.missingFields || []
  const dims = getSixDimSchema(item.category).dims
  return {
    name: item.name || item.code,
    labels: keys.map(key => dims[key]?.label || aiFields[key] || key).join('、'),
    inferred: keys.some(key => item.inferredDimensions?.includes(key))
  }
})
const titles = { fill: '保存所选空字段', vector: '补向量', adopt: '确认采纳', missing: '补识别', retry: '重试失败步骤', recognize: '重新识别' }
const eligible = (action: AiAction) => (action === 'fill' ? fillRows.value : rows.value).filter(r => !excluded.value.includes(r.rspuId) && eligibleFor(r, action))
const actions = computed(() => {
  const candidates: AiAction[] = props.compact ? ['missing', 'vector', 'retry', 'recognize'] : ['adopt', 'missing', 'vector', 'retry']
  return candidates.filter(key => eligible(key).length && !(key === 'recognize' && eligible('missing').length))
})
let timer: ReturnType<typeof setTimeout> | undefined
let generation = 0
let disposed = false
async function refresh() {
  if (disposed || !props.ids.length) return
  const current = ++generation
  clearTimeout(timer)
  loading.value = true
  try {
    const data = await previewAi(props.ids)
    if (current !== generation) return
    const finished = rows.value.some(r => (r.running || r.autoPending) && data.some(d => r.rspuId === d.rspuId && !d.running && !d.autoPending))
    if (props.compact) {
      if (data[0]?.suggestionTaskId !== rows.value[0]?.suggestionTaskId || data[0]?.historical !== rows.value[0]?.historical) {
        chosen.value = []
        extras.value = false
      } else {
        chosen.value = chosen.value.filter(field => data[0]?.missingFields?.includes(field))
      }
    } else {
      const previous = new Map(rows.value.map(row => [row.rspuId, row]))
      const unchecked = new Set(excluded.value)
      for (const row of data) {
        const before = previous.get(row.rspuId)
        if ((row.canAdopt || row.missingFields?.length) && (row.historical || row.mode === 'smart')
            && (!before || before.autoPending || before.taskId !== row.taskId || before.suggestionTaskId !== row.suggestionTaskId)) {
          unchecked.add(row.rspuId)
        }
      }
      excluded.value = data.filter(row => unchecked.has(row.rspuId)).map(row => row.rspuId)
    }
    rows.value = data
    if (props.compact) emit('advice', data[0])
    error.value = data.length ? '' : '没有可维护的商品，请核对权限和归属。'
    if (finished) emit('saved')
    if (data.some(r => r.running || r.autoPending)) timer = setTimeout(refresh, 4000)
  } catch {
    if (current === generation) {
      error.value = '读取识别建议失败，请刷新重试'
      if (props.compact) emit('advice')
    }
  } finally {
    if (current === generation) loading.value = false
  }
}
watch([() => props.ids.join(','), () => props.updated], () => {
  pending.value = undefined
  outcome.value = undefined
  excluded.value = []
  chosen.value = []
  assessment.value = undefined
  extras.value = false
  page.value = 1
  rows.value = []
  if (props.compact) emit('advice')
  refresh()
}, { immediate: true })
onBeforeUnmount(() => { disposed = true; generation++; clearTimeout(timer) })

async function assess() {
  if (busy.value || !assessment.value || !Object.keys(verdicts.value).length) return
  busy.value = true
  try {
    await feedbackAi(assessment.value, verdicts.value)
    message.success('已记录本次抽检，商品资料不变')
    assessment.value = undefined
    emit('saved')
    await refresh()
  } catch (e) {
    message.error(e instanceof Error ? e.message : '评价提交失败，请刷新建议')
  } finally { busy.value = false }
}

function confirm(action: AiAction) {
  const items = eligible(action)
  if (items.length) pending.value = { action, items, extras: extras.value }
}
async function submit() {
  if (!pending.value || busy.value) return
  const { action, items, extras: withExtras } = pending.value
  busy.value = true
  pending.value = undefined
  try {
    emit('submitted', items.map(item => item.rspuId))
    const result = await applyAi(action, items, withExtras)
    outcome.value = result
    const note = (action === 'adopt' || action === 'fill' ? '已采纳 ' : '已提交 ') + result.processed + ' 款，跳过 ' + result.skipped.length + ' 款'
    if (result.skipped.length) message.warning(note)
    else message.success(note)
    if (result.processed) emit('saved')
    await refresh()
  } catch (e) {
    message.error(e instanceof Error ? e.message : '提交失败，请核对最新状态')
    await refresh()
  } finally { busy.value = false }
}
</script>

<template>
  <section class="ai-review" :class="{ compact }">
    <ProductAiSuggestions
      v-if="compact" v-model:chosen="chosen" v-model:extras="extras"
      :row="rows[0]" :dictionaries="dictionaries" :busy="busy" :loading="loading" :error="error"
      :direct-fill="directFill" :can-fill="!!eligible('fill').length"
      @refresh="refresh" @confirm="confirm" @assess="assessment = rows[0]; verdicts = {}"
    >
      <n-button
        v-for="action in actions" :key="action" text size="small" :disabled="loading || busy || !!error"
        @click="confirm(action)"
      >
        {{ titles[action] }}
      </n-button>
    </ProductAiSuggestions>
    <n-space v-else align="center" justify="space-between">
      <n-space align="center" :size="8">
        <strong>AI 商品识别</strong>
        <span>可维护 {{ rows.length }} / {{ ids.length }} 款</span>
      </n-space>
      <n-button text :loading="loading" :disabled="busy" @click="refresh">刷新</n-button>
    </n-space>
    <n-text v-if="error" type="error" role="alert">{{ error }}</n-text>
    <template v-if="!compact && rows.length">
      <n-space align="center">
        <n-checkbox
          :checked="excluded.length === 0" :indeterminate="excluded.length > 0 && excluded.length < rows.length"
          @update:checked="(v: boolean) => excluded = v ? [] : rows.map(r => r.rspuId)"
        >
          {{ center ? '本批全选' : '跨页全选' }}
        </n-checkbox>
        <span>已选 {{ rows.length - excluded.length }} 款</span>
        <n-text v-if="ids.length > rows.length" type="warning">已排除 {{ ids.length - rows.length }} 款无权维护或已删除的商品</n-text>
      </n-space>
      <n-text depth="3">只补空缺字段，保留人工修订和已有标注。缺少建议或存在冲突时，请在商品详情中编辑元数据。</n-text>
      <n-space v-if="rows.some(row => row.running)" align="center">
        <n-spin size="small" /> 识别中 {{ rows.filter(row => row.running).length }} 款 · 已生成建议 {{ rows.filter(row => row.current).length }} 款
      </n-space>
      <div v-for="row in rows.slice((page-1)*10, page*10)" :key="row.rspuId" class="row">
        <n-checkbox
          :checked="!excluded.includes(row.rspuId)" :aria-label="'选择 ' + row.code"
          @update:checked="(v: boolean) => excluded = v ? excluded.filter(id => id !== row.rspuId) : [...excluded, row.rspuId]"
        />
        <n-image v-if="row.imageId" width="56" height="56" object-fit="contain" :src="'/api/v1/images/' + row.imageId" />
        <div class="body">
          <n-space align="center" :size="8">
            <router-link v-if="center" :to="'/products/' + row.rspuId">{{ row.name || '未命名商品' }} · {{ row.code || row.rspuId }}</router-link>
            <strong v-else>{{ row.name }} · {{ row.code }}</strong>
            <n-tag size="small">{{ aiLabel(row) }}</n-tag>
            <n-tag v-if="center" size="small" :type="row.vectorReady ? 'success' : 'default'">{{ row.vectorReady ? '向量就绪' : '缺向量' }}</n-tag>
            <n-text v-if="center && row.current" depth="3">已识别 · {{ row.missingFields?.length ? '有可补建议' : '已生成建议' }}</n-text>
            <n-text v-if="automaticLabels(row).length" type="success">自动写入记录 · {{ automaticLabels(row).join('、') }}</n-text>
            <n-text v-else-if="row.adopted" type="success">已有采纳记录</n-text>
            <n-text v-if="row.model" depth="3">{{ row.model }} · {{ row.confidence || '未评级' }}</n-text>
            <n-text v-if="row.historical" type="warning">同版主图的历史建议，请手动复核</n-text>
            <n-text v-if="row.failed" type="error">{{ row.errorMessage || '有失败步骤' }}</n-text>
          </n-space>
          <n-text v-if="center && row.taskId" depth="3">任务 {{ row.taskId }} · {{ statusLabels[row.status || ''] || row.status }} {{ row.running ? (row.progress || 0) + '%' : '' }}</n-text>
          <template v-if="row.visionReady && row.current && !row.reviewBlocked">
            <div>{{ row.fillType ? row.typeName || row.typeCode || '二级类型待核实' : '保留二级类型' }} · {{ row.fillStyle ? row.style || '风格待核实' : '保留原风格' }}</div>
            <div class="tags">
              <n-text v-for="dim in axes" :key="dim" :type="row.inferredDimensions?.includes(dim) ? 'warning' : 'default'">
                {{ dim }} {{ row.tags?.[dim]?.join('、') || '无法判断' }}{{ row.inferredDimensions?.includes(dim) ? '（推测）' : '' }}
                <n-text v-if="row.ambiguousDimensions?.includes(dim)" type="warning">（有备选）</n-text>
                <n-text v-if="row.verdicts?.[dim]" :type="row.verdicts[dim] === 'correct' ? 'success' : 'error'">
                  {{ verdictOptions.find(v => v.value === row.verdicts?.[dim])?.label }}
                </n-text>
              </n-text>
            </div>
            <n-space v-if="row.canAdopt || row.missingFields?.length">
              <span v-if="row.material?.length">材质 {{ row.material.join('、') }}</span>
              <span v-if="row.color">主色 {{ row.color }}</span>
              <span v-if="row.fabric?.length">面料 {{ row.fabric.join('、') }}</span>
              <span v-if="row.scene?.length">场景 {{ row.scene.join('、') }}</span>
            </n-space>
            <n-space v-if="center">
              <n-text v-if="row.missingFields?.length" type="info">可补 {{ row.missingFields.map(k => aiFields[k] || k).join('、') }}</n-text>
              <n-button v-if="!row.running && !row.autoPending && !!Object.keys(row.fieldSuggestions || {}).length" text @click="assessment = row; verdicts = {}">字段抽检</n-button>
            </n-space>
            <n-text v-if="row.autoNote && !row.saved" type="warning">{{ row.autoNote }}</n-text>
          </template>
        </div>
      </div>
      <n-pagination v-if="rows.length > 10" :page-slot="5" v-model:page="page" :item-count="rows.length" :page-size="10" />
      <div v-if="available.length" class="fields">
        <strong>按字段补缺</strong>
        <n-checkbox-group v-model:value="chosen">
          <n-space>
            <n-checkbox v-for="field in available" :key="field" :value="field">{{ aiFields[field] || field }}</n-checkbox>
          </n-space>
        </n-checkbox-group>
        <n-text depth="3">只保存所选商品的可补字段。缺二级类型且有建议时，请与六维一起勾选。人工确认只保护所选维度。</n-text>
        <n-button :disabled="!eligible('fill').length || loading || busy || !!error" size="small" @click="confirm('fill')">保存所选空字段 {{ eligible('fill').length }} 款</n-button>
      </div>
      <n-checkbox v-if="eligible('adopt').some(r => r.color || r.fabric?.length || r.scene?.length)" v-model:checked="extras">同时补齐上方主色、面料和场景建议</n-checkbox>
      <n-space>
        <n-button
          v-for="action in actions" :key="action"
          :type="action === 'adopt' ? 'primary' : 'default'" size="small" :disabled="loading || busy || !!error" @click="confirm(action)"
        >
          {{ titles[action] }} {{ eligible(action).length }} 款
        </n-button>
      </n-space>
    </template>
    <n-text v-for="item in outcome?.skipped" :key="item.rspuId" type="warning">{{ rows.find(r => r.rspuId === item.rspuId)?.code || item.rspuId }} · {{ item.reason }}</n-text>
    <n-modal
      :show="!!pending" preset="dialog" :title="fillConfirmation ? '确认补充' : pending ? titles[pending.action] : ''" positive-text="确认" negative-text="取消"
      @positive-click="submit" @negative-click="pending = undefined" @close="pending = undefined" :mask-closable="false" :close-on-esc="false"
    >
      <template v-if="fillConfirmation">
        将为「{{ fillConfirmation.name }}」补充{{ fillConfirmation.labels }}，保留已有内容。
        <template v-if="fillConfirmation.inferred">所选建议包含推测标签。</template>
        本次不会重新调用模型。
      </template>
      <template v-else-if="pending">
        本次处理 {{ pending.items.length }} 款{{ pending.items.length === 1 ? '（' + pending.items[0].name + '）' : '' }}。
        <template v-if="pending.action === 'adopt'">
          将保存完整六维及缺失的类型和风格{{ pending.extras ? '，并补齐可用的主色、面料和场景' : '' }}。
          其中 {{ pending.items.filter(r => r.inferredDimensions?.length).length }} 款含推测标签。不会重新调用模型。
        </template>
        <template v-else-if="pending.action === 'fill'">
          将正式保存 {{ [...new Set(pending.items.flatMap(item => item.missingFields || []))].map(k => aiFields[k] || k).join('、') }} 的可用建议。
          其中 {{ pending.items.filter(r => r.inferredDimensions?.some(k => r.missingFields?.includes(k))).length }} 款含推测标签。不会调用模型。
        </template>
        <template v-else-if="estimate">
          预计最多 {{ estimate.chats }} 次视觉请求、{{ estimate.vectors }} 次向量请求，不含重试。
          {{ estimate.cost == null ? '未配置完整单价，费用未知。' : '估算 ¥' + estimate.cost + '，以实际账单为准。' }}
          将向外部服务发送主图。自动采纳批次会补充六维、适用场景、主色和面料的空项，保留已有标注和人工修改。
        </template>
      </template>
    </n-modal>
    <n-modal
      :show="!!assessment" preset="dialog" title="字段抽检" style="width: min(660px, 94vw); max-height: 88vh; overflow: auto" positive-text="记录评价" negative-text="取消"
      :positive-button-props="{ disabled: busy || !Object.keys(verdicts).length }"
      @positive-click="assess" @negative-click="assessment = undefined" @close="assessment = undefined"
    >
      <template v-if="assessment">
        <p>{{ assessment.name }} · 只评价已核实的原始建议。后续业务调整不会自动判错。再次提交仅更新本次选择的字段。</p>
        <n-image width="150" :src="'/api/v1/images/' + assessment.imageId" />
        <p>{{ assessment.model }} · 主图版本 {{ assessment.revision }} · {{ assessment.visionTaskId }}</p>
        <div v-for="field in reviewFields(assessment)" :key="field.key" class="row">
          <span class="body">
            {{ field.name }} · 建议 {{ field.suggestion }}
            <small v-if="field.saved"><br>{{ field.saved }}</small>
            <small v-if="field.edited"> · {{ field.edited }}</small>
          </span>
          <n-select
            v-model:value="verdicts[field.key]" :options="verdictOptions"
            :placeholder="verdictOptions.find(v => v.value === assessment?.verdicts?.[field.key])?.label || '未评价'"
            style="width: 162px"
          />
        </div>
      </template>
    </n-modal>
  </section>
</template>

<style scoped>
.fields { display: grid; gap: 8px; justify-items: start; padding: 12px; background: var(--rsdp-bg); border-radius: 6px; }
.body a { color: var(--rsdp-text); font-weight: 600; }
.ai-review { display: grid; min-width: 0; grid-template-columns: minmax(0, 1fr); gap: 12px; padding: 12px 0; border-top: 1px solid var(--n-border-color, #e4e7e5); }
.ai-review.compact { margin-top: 20px; padding: 14px 0 0; border-color: var(--rsdp-border); container-type: inline-size; }
.row { display: flex; gap: 12px; align-items: center; padding: 10px 0; border-bottom: 1px solid #eee; }
.body { min-width: 0; flex: 1; display: grid; gap: 6px; overflow-wrap: anywhere; }
.tags { display: grid; grid-template-columns: repeat(auto-fit, minmax(170px, 1fr)); gap: 6px; font-size: 13px; }
</style>
