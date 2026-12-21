<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { useMessage } from 'naive-ui'
import { previewAi, applyAi } from '@/api/productAi'
import type { ProductAiRow, AiAction, AiOutcome } from '@/types/productAi'
import { aiLabel, eligibleFor } from '@/utils/productAi'

const props = defineProps<{ ids: string[]; compact?: boolean; updated?: string }>()
const emit = defineEmits<{ saved: [] }>()
const message = useMessage()
const rows = ref<ProductAiRow[]>([])
const error = ref('')
const loading = ref(false)
const busy = ref(false)
const extras = ref(false)
const open = ref(false)
const excluded = ref<string[]>([])
const outcome = ref<AiOutcome>()
const pending = ref<{ action: AiAction; items: ProductAiRow[]; extras: boolean }>()
const page = ref(1)
const titles = { adopt: '确认采纳', missing: '补识别', retry: '重试失败步骤', recognize: '重新识别' }
const actions = computed<AiAction[]>(() => props.compact ? ['adopt', 'missing', 'retry', 'recognize'] : ['adopt', 'missing', 'retry'])
const eligible = (action: AiAction) => rows.value.filter(r => !excluded.value.includes(r.rspuId) && eligibleFor(r, action))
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
    if (!props.compact) {
      const previous = new Map(rows.value.map(row => [row.rspuId, row]))
      const unchecked = new Set(excluded.value)
      for (const row of data) {
        const before = previous.get(row.rspuId)
        if (row.canAdopt && (row.historical || row.mode === 'smart' || row.mode === 'suggest')
            && (!before?.canAdopt || before.taskId !== row.taskId || before.suggestionTaskId !== row.suggestionTaskId)) {
          unchecked.add(row.rspuId)
        }
      }
      excluded.value = data.filter(row => unchecked.has(row.rspuId)).map(row => row.rspuId)
    }
    rows.value = data
    error.value = data.length ? '' : '没有可维护的商品，请核对权限和归属。'
    if (finished) emit('saved')
    if (data.some(r => r.running || r.autoPending)) timer = setTimeout(refresh, 4000)
  } catch {
    if (current === generation) error.value = '读取识别建议失败，请刷新重试'
  } finally {
    if (current === generation) loading.value = false
  }
}
watch([() => props.ids.join(','), () => props.updated], () => {
  pending.value = undefined
  outcome.value = undefined
  excluded.value = []
  extras.value = false
  page.value = 1
  rows.value = []
  refresh()
}, { immediate: true })
onBeforeUnmount(() => { disposed = true; generation++; clearTimeout(timer) })

function confirm(action: AiAction) {
  pending.value = { action, items: eligible(action), extras: extras.value }
}
async function submit() {
  if (!pending.value || busy.value) return
  const { action, items, extras: withExtras } = pending.value
  busy.value = true
  pending.value = undefined
  try {
    const result = await applyAi(action, items, withExtras)
    outcome.value = result
    const note = (action === 'adopt' ? '已采纳 ' : '已提交 ') + result.processed + ' 款，跳过 ' + result.skipped.length + ' 款'
    if (result.skipped.length) message.warning(note)
    else message.success(note)
    if (result.processed) emit('saved')
    await refresh()
  } catch (e) {
    message.error(e instanceof Error ? e.message : '提交失败，请核对最新状态')
  } finally { busy.value = false }
}
</script>

<template>
  <section class="ai-review">
    <n-space align="center" justify="space-between">
      <n-space align="center" :size="8">
        <strong>AI 商品识别</strong>
        <n-tag v-if="compact && rows.length" size="small" :type="rows[0].canAdopt ? 'warning' : 'default'">{{ aiLabel(rows[0]) }}</n-tag>
        <span v-else-if="!compact">可维护 {{ rows.length }} / {{ ids.length }} 款</span>
      </n-space>
      <n-space>
        <n-button v-if="compact && rows.length" size="small" secondary type="primary" @click="open = !open">{{ open ? '收起' : '查看识别建议' }}</n-button>
        <n-button text :loading="loading" :disabled="busy" @click="refresh">刷新</n-button>
      </n-space>
    </n-space>
    <n-text v-if="error" type="error">{{ error }}</n-text>
    <template v-if="(!compact || open) && rows.length">
      <n-space v-if="!compact" align="center">
        <n-checkbox
          :checked="excluded.length === 0" :indeterminate="excluded.length > 0 && excluded.length < rows.length"
          @update:checked="(v: boolean) => excluded = v ? [] : rows.map(r => r.rspuId)"
        >
          跨页全选
        </n-checkbox>
        <span>已选 {{ rows.length - excluded.length }} 款</span>
        <n-text v-if="ids.length > rows.length" type="warning">已排除 {{ ids.length - rows.length }} 款无权维护或已删除的商品</n-text>
      </n-space>
      <n-text depth="3">只补空缺字段，保留人工修订和已有标注。缺少建议或存在冲突时，请在商品详情中编辑元数据。</n-text>
      <div v-for="row in rows.slice((page-1)*10, page*10)" :key="row.rspuId" class="row">
        <n-checkbox
          v-if="!compact" :checked="!excluded.includes(row.rspuId)" :aria-label="'选择 ' + row.code"
          @update:checked="(v: boolean) => excluded = v ? excluded.filter(id => id !== row.rspuId) : [...excluded, row.rspuId]"
        />
        <n-image v-if="row.imageId && !compact" width="56" height="56" object-fit="contain" :src="'/api/v1/images/' + row.imageId" />
        <div class="body">
          <n-space align="center" :size="8">
            <strong v-if="!compact">{{ row.name }} · {{ row.code }}</strong>
            <n-tag v-if="!compact" size="small">{{ aiLabel(row) }}</n-tag>
            <n-text v-if="row.model" depth="3">{{ row.model }} · {{ row.confidence || '未评级' }}</n-text>
            <n-text v-if="row.historical" type="warning">同版主图的历史建议，请手动复核</n-text>
            <n-text v-if="row.failed" type="error">{{ row.errorMessage || '有失败步骤' }}</n-text>
          </n-space>
          <template v-if="row.visionReady && row.current">
            <div>{{ row.fillType ? row.typeName || row.typeCode || '二级类型待核实' : '保留二级类型' }} · {{ row.fillStyle ? row.style || '风格待核实' : '保留原风格' }}</div>
            <div class="tags">
              <n-text v-for="dim in ['A','B','C','D','E','F']" :key="dim" :type="row.inferredDimensions?.includes(dim) ? 'warning' : 'default'">
                {{ dim }} {{ row.tags?.[dim]?.join('、') || '待核实' }}{{ row.inferredDimensions?.includes(dim) ? '（推测）' : '' }}
              </n-text>
            </div>
            <n-space v-if="row.canAdopt">
              <span v-if="row.color">主色 {{ row.color }}</span>
              <span v-if="row.fabric?.length">面料 {{ row.fabric.join('、') }}</span>
              <span v-if="row.scene?.length">场景 {{ row.scene.join('、') }}</span>
            </n-space>
            <n-text v-if="row.autoNote && !row.saved" type="warning">{{ row.autoNote }}</n-text>
          </template>
        </div>
      </div>
      <n-pagination v-if="rows.length > 10" v-model:page="page" :item-count="rows.length" :page-size="10" />
      <n-checkbox v-if="eligible('adopt').some(r => r.color || r.fabric?.length || r.scene?.length)" v-model:checked="extras">同时补齐上方主色、面料和场景建议</n-checkbox>
      <n-space>
        <template v-for="action in actions" :key="action">
          <n-button
            v-if="eligible(action).length && !(action === 'recognize' && eligible('missing').length)"
            :type="action === 'adopt' ? 'primary' : 'default'" size="small" :disabled="loading || busy || !!error" @click="confirm(action)"
          >
            {{ titles[action] }} {{ compact ? '' : eligible(action).length + ' 款' }}
          </n-button>
        </template>
      </n-space>
      <n-text v-for="item in outcome?.skipped" :key="item.rspuId" type="warning">{{ rows.find(r => r.rspuId === item.rspuId)?.code || item.rspuId }} · {{ item.reason }}</n-text>
    </template>
    <n-modal
      :show="!!pending" preset="dialog" :title="pending ? titles[pending.action] : ''" positive-text="确认" negative-text="取消"
      @positive-click="submit" @negative-click="pending = undefined" @close="pending = undefined" :mask-closable="false" :close-on-esc="false"
    >
      <template v-if="pending">
        本次处理 {{ pending.items.length }} 款{{ pending.items.length === 1 ? '（' + pending.items[0].name + '）' : '' }}。
        <template v-if="pending.action === 'adopt'">
          将保存完整六维及缺失的类型和风格{{ pending.extras ? '，并补齐可用的主色、面料和场景' : '' }}。
          其中 {{ pending.items.filter(r => r.inferredDimensions?.length).length }} 款含推测标签。不会重新调用模型。
        </template>
        <template v-else>会向外部服务发送主图，可能产生费用。结果保存为建议，仍需复核。</template>
      </template>
    </n-modal>
  </section>
</template>

<style scoped>
.ai-review { display: grid; gap: 12px; padding: 12px 0; border-top: 1px solid var(--n-border-color, #e4e7e5); }
.row { display: flex; gap: 12px; align-items: center; padding: 10px 0; border-bottom: 1px solid #eee; }
.body { min-width: 0; flex: 1; display: grid; gap: 6px; overflow-wrap: anywhere; }
.tags { display: grid; grid-template-columns: repeat(auto-fit, minmax(170px, 1fr)); gap: 6px; font-size: 13px; }
</style>
