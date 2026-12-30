<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { NButton } from 'naive-ui'
import type { PreviewDataRow } from '@/types/product'
import { useBookSheetPrices } from './useBookSheetPrices'

const props = defineProps<{ row: PreviewDataRow; disabled: boolean }>()
const { prices, summary, omitted, pending, impact, apply } = useBookSheetPrices(props)
const expanded = ref(false)
const shown = computed(() => summary.value.slice().sort((a, b) => Number(b.factory) - Number(a.factory)).slice(0, 2))
watch(() => props.row.rowIndex, () => { expanded.value = false })
</script>

<template>
  <section class="quotes" aria-label="Excel 报价">
    <div class="line">
      <strong>Excel 报价</strong>
      <span v-if="omitted">本行已停用报价</span>
      <span v-else-if="!summary.length">{{ prices.length ? '本行未填写金额' : '本表未配置报价列' }}</span>
      <template v-else>
        <span v-for="p in shown" :key="p.header" class="amount">
          {{ p.header }} <b>{{ p.current }}</b>
          <span :class="{ used: p.factory && !p.review, warn: p.canChoose || p.review }">
            {{ p.state }}{{ p.review && p.filled ? ' · 待核价' : '' }}{{ p.changed ? ' · 已修改' : '' }}
          </span>
        </span>
        <span v-if="summary.length > shown.length">另有 {{ summary.length - shown.length }} 列</span>
        <n-button v-if="summary.length === 1 && summary[0].canChoose && !impact" size="small" @click="pending = summary[0].header">
          设整列为出厂价
        </n-button>
      </template>
      <n-button v-if="prices.length" size="small" text class="more" :aria-expanded="expanded" @click="expanded = !expanded">
        {{ expanded ? '收起明细' : '报价明细' }}
      </n-button>
    </div>
    <div v-if="expanded" class="details">
      <table aria-label="原行报价核对">
        <thead>
          <tr><th>报价列</th><th>原表金额</th><th>当前金额</th><th>本次用途</th></tr>
        </thead>
        <tbody>
          <tr v-for="p in prices" :key="p.header">
            <td>{{ p.header }}</td>
            <td>{{ p.original }}</td>
            <td :class="{ warn: p.changed }">{{ p.current }}</td>
            <td>
              {{ p.state }}
              <n-button v-if="summary.length > 1 && p.canChoose && !impact" size="small" text @click="pending = p.header">
                设整列为出厂价
              </n-button>
            </td>
          </tr>
        </tbody>
      </table>
      <p>报价只取自 Excel。需要同时导入多列时，可在字段映射中指定各列用途。</p>
    </div>
    <div v-if="impact" class="confirm line" role="group" aria-label="确认报价列用途">
      <p v-if="impact.split">第 {{ impact.split }} 行已拆款，请先核对原行报价归属或停用该行报价。</p>
      <p v-else>
        确认「{{ impact.header }}」整列都是含税出厂价？本表待录入的 {{ impact.rows.length }} 行有值，保留现有金额和其他列设置。涉及的画册匹配和共价需重新核对。
      </p>
      <n-button size="small" @click="pending = ''">{{ impact.split ? '知道了' : '取消' }}</n-button>
      <n-button v-if="!impact.split" type="primary" size="small" @click="apply">确认整列</n-button>
    </div>
  </section>
</template>

<style scoped>
.quotes {
  padding: 10px 14px;
  background: var(--rsdp-bg);
  border-radius: 8px;
  font-size: 13px;
  color: #626262;
  overflow-wrap: anywhere;
}
.line { display: flex; flex-wrap: wrap; align-items: center; gap: 8px 14px; }
strong, b { color: var(--rsdp-text); }
.amount b { margin: 0 5px; font: bold 15px var(--rsdp-font-mono); }
.used { color: #436351; }
.warn { color: #975219; }
.more { margin-left: auto; }
.confirm, .details { margin-top: 10px; padding-top: 8px; border-top: 1px solid var(--rsdp-border); }
p { margin: 4px 0; }
.confirm p { flex: 1 1 300px; color: var(--rsdp-text); }
table { width: 100%; text-align: left; table-layout: fixed; font-variant-numeric: tabular-nums; }
th, td { padding: 4px; }
th:last-child { width: 32%; }
td .n-button { display: block; margin: 4px 0; }
@media (max-width: 520px) {
  .quotes { padding: 10px; }
  .amount { flex-basis: 100%; }
  table { font-size: 12px; }
  th, td { padding: 3px 1px; }
  td .n-button { font-size: 11px; }
}
</style>
