<script setup lang="ts">
import { computed, nextTick, ref } from 'vue'
import { NButton, NInput, NInputNumber, NSelect, NSpace } from 'naive-ui'
import type { Form, Option, Variant } from '@/types/singleEntry'
import { fresh, newId, variant } from '@/utils/singleEntry'
import { kinds } from '@/utils/entryOptions'
import { useUserStore } from '@/stores/user'
import { PERMISSIONS } from '@/utils/constants'
import { listPriceHistory } from '@/api/rsku'
import type { PriceHistory } from '@/types/rsku'
import EntryGeometry from './EntryGeometry.vue'
const history = ref<Record<string, PriceHistory[]>>({})
const open = ref('')
async function showHistory(id: string) {
  if (open.value === id) {
    open.value = ''
    return
  }
  open.value = id
  try {
    history.value[id] = await listPriceHistory(id)
  } catch {
    open.value = ''
  }
}
const props = defineProps<{ factories: Option[]; materials: Option[]; colors: Option[] }>()
const form = defineModel<Form>({ required: true })
const user = useUserStore()
const commonColor = ref<string | null>(null)
function applyCommon() {
  for (const v of form.value.variants) {
    if (common.value) v.material = common.value
    if (commonColor.value) v.color = commonColor.value
  }
}
defineExpose({ add })
const common = ref<string | null>(null)
const modules = computed(() =>
  form.value.variants
    .filter((v) => v.kind === 'module' && v.status !== 'inactive' && v.status !== 'delete')
    .flatMap((v) =>
      v.quotes.map((q) => ({
        label: [v.name, q.configuration, q.price].filter(Boolean).join(' · '),
        value: q.id,
        factory: q.factory
      }))
    )
)
function add(copy?: Variant) {
  const v = variant(copy)
  if (commonColor.value && !copy) v.color = commonColor.value
  if (common.value && !copy) v.material = common.value
  form.value.variants.push(v)
  nextTick(() => document.getElementById(v.id)?.querySelector('input')?.focus())
}
function remove(v: Variant) {
  for (const p of form.value.pictures) if (p.targets.includes(v.id)) return
  form.value.variants.splice(form.value.variants.indexOf(v), 1)
}
function quote(v: Variant) {
  v.quotes.push({
    id: newId(),
    factory: props.factories.length === 1 ? props.factories[0].value : null,
    configuration: null,
    material: v.material,
    price: null,
    leadDays: null,
    moq: null,
    locked: false
  })
}
</script>
<template>
  <div class="bar">
    <strong>规格与报价 · {{ form.variants.length }}</strong>
    <n-space align="center">
      <template v-if="form.variants.length > 1">
        <n-select
          v-model:value="common"
          clearable
          style="width: 150px"
          size="small"
          placeholder="共有主材质"
          filterable
          :options="materials"
        />
        <n-select
          v-model:value="commonColor"
          clearable
          style="width: 130px"
          size="small"
          placeholder="共有颜色"
          filterable
          :options="colors"
        />
        <n-button size="small" :disabled="!common && !commonColor" @click="applyCommon"> 应用到全部规格 </n-button>
      </template>
      <n-button size="small" @click="add()">＋ 新规格 · Alt N</n-button>
    </n-space>
  </div>
  <details v-for="(v, i) in form.variants" :id="v.id" :key="v.id" :open="i === 0 || fresh(v.id)">
    <summary>
      {{ i + 1 }} · {{ v.name || '新规格' }} · {{ v.size || '尺寸待补' }} ·
      {{ materials.find((m) => m.value === v.material)?.label || v.material || '材质待选' }} ·
      {{ v.quotes.length ? v.quotes.length + ' 条报价' : '报价可后补' }}
      <span v-if="v.status === 'inactive' || v.status === 'delete'">
        · {{ v.status === 'delete' ? '待删除' : '停用' }}</span>
    </summary>
    <n-space v-if="!fresh(v.id)" align="center">
      <span>规格状态</span>
      <n-select
        v-model:value="v.status"
        size="small"
        style="width: 150px"
        :options="[
          { label: '启用', value: 'active' },
          { label: '停用', value: 'inactive', disabled: !!v.quotes.length },
          ...(user.hasPermission(PERMISSIONS.PRODUCT_DELETE)
            ? [{ label: '删除未引用规格', value: 'delete', disabled: !!v.quotes.length }]
            : [])
        ]"
      />
      <small>不改变商品上下架状态。关联供应、组合或历史单据的规格受保护。</small>
    </n-space>
    <div class="grid" :inert="v.status === 'delete'">
      <label>规格名称 *<n-input v-model:value="v.name" placeholder="如 三人座" /></label>
      <label>主材质 *<n-select v-model:value="v.material" filterable :options="materials" /></label>
      <label>颜色<n-select v-model:value="v.color" clearable filterable :options="colors" /></label>
      <label>规格类型<n-select
        v-model:value="v.kind"
        :disabled="!fresh(v.id)"
        :options="kinds"
        @update:value="v.parts = []"
      /></label>
    </div>
    <div class="size">
      <n-input v-model:value="v.size" placeholder="宽×深×高，如 2100×860×810" />
      <entry-geometry
        v-model:structure="v.structure"
        v-model:direction="v.direction"
        v-model:unit="v.unit"
        required-unit
      />
    </div>
    <details class="extra">
      <summary>
        尺寸来源与平面图参数 · {{ !v.direction || !v.structure || !v.size ? '资料待补 · 不阻断建档' : '待核实' }}
      </summary>
      <p>
        成品尺寸后用分号分隔辅助尺寸，如「展开 2100×1300×810；座高 420；包装
        2200×950×900」。方向按面对商品时的左右填写。只填辅助参数会保留原主体尺寸，清空整个尺寸栏会移除主体尺寸。
      </p>
      <n-space>
        <n-input v-model:value="v.source" placeholder="来源、页码或实测记录" />
        <n-input v-model:value="v.parameters" placeholder="轮廓、部件、开启范围等" />
        <n-input v-model:value="v.sizeCode" placeholder="尺寸码（可选）" />
      </n-space>
    </details>
    <div v-for="(q, index) in v.quotes" :key="q.id" class="quote">
      <label>供应工厂<n-select v-model:value="q.factory" filterable :disabled="!fresh(q.id)" :options="factories" /></label>
      <label>配置 / 档次<n-input v-model:value="q.configuration" :disabled="!fresh(q.id)" placeholder="如 真皮 A 档" /></label>
      <label>报价材质<n-select v-model:value="q.material" filterable :disabled="!fresh(q.id)" :options="materials" /></label>
      <label>{{ q.locked ? '历史价（只读）' : '含税出厂价 ¥'
      }}<n-input-number
        v-model:value="q.price"
        :disabled="q.locked || (!fresh(q.id) && !user.hasPermission(PERMISSIONS.RSKU_UPDATE))"
        :min="0.01"
        :precision="2"
        :show-button="false"
      /></label>
      <label>交期 / 天<n-input-number
        v-model:value="q.leadDays"
        :precision="0"
        :disabled="!fresh(q.id)"
        :min="0"
        :show-button="false"
      /></label>
      <label>起订量<n-input-number
        v-model:value="q.moq"
        :precision="0"
        :disabled="!fresh(q.id)"
        :min="1"
        :show-button="false"
      /></label>
      <n-button v-if="fresh(q.id)" text @click="v.quotes.splice(index, 1)">移除</n-button>
      <n-button v-else text @click="showHistory(q.id)">{{ open === q.id ? '收起' : '价格记录' }}</n-button>
      <div v-if="open === q.id" style="grid-column: 1/-1">
        <small v-if="!history[q.id]?.length">{{ history[q.id] ? '暂无历史记录' : '正在读取…' }}</small>
        <div v-for="r in history[q.id]" :key="r.historyId">
          {{ new Date(r.createdAt).toLocaleString() }} · {{ r.oldPrice ?? '首次报价' }} → {{ r.newPrice }} ·
          {{ r.changeReason }} {{ r.changedBy }}
        </div>
      </div>
    </div>
    <details v-for="b in v.bundles" :key="b.id">
      <summary>
        {{ b.factory }} ·
        {{
          b.supply
            ? '整套独立计价 ' + (v.quotes.find((q) => q.id === b.supply)?.configuration || b.supply.slice(-6))
            : '模块计价'
        }}
        · {{ b.parts.length }} 项明细
      </summary>
      <p v-if="b.parts.some((p) => p.quote && !modules.some((m) => m.value === p.quote))">
        含跨款或不可用模块，保留原组合。请在原流程核对。
      </p>
      <div v-else :inert="!user.hasPermission(PERMISSIONS.RSKU_UPDATE)">
        <n-space v-for="(part, k) in b.parts" :key="k" style="margin-bottom: 8px">
          <n-select
            v-model:value="part.quote"
            style="width: 270px"
            :options="modules.filter((m) => m.factory === b.factory)"
            placeholder="本厂模块及配置"
          />
          <n-input-number v-model:value="part.quantity" :min="1" :max="999" :precision="0" />
          <n-button @click="b.parts.splice(k, 1)">移除</n-button>
        </n-space>
        <n-button size="small" @click="b.parts.push({ quote: '', quantity: 1 })">＋ 同厂模块</n-button>
      </div>
    </details>
    <template v-if="v.kind === 'bundle' && fresh(v.id)">
      <p>整套报价可跨厂比较。实际组合只使用下方选定工厂的模块。</p>
      <n-space>
        <n-select
          v-model:value="v.assemblyFactory"
          style="width: 200px"
          placeholder="组合工厂"
          filterable
          :options="factories"
          @update:value="v.parts = []"
        />
        <n-button :disabled="!v.assemblyFactory" @click="v.parts.push({ quote: '', quantity: 1 })">添加模块</n-button>
      </n-space>
      <n-space v-for="(part, j) in v.parts" :key="j" style="margin-top: 8px">
        <n-select
          v-model:value="part.quote"
          style="width: 270px"
          :options="modules.filter((m) => m.factory === v.assemblyFactory)"
          placeholder="本厂模块及配置"
        />
        <n-input-number v-model:value="part.quantity" :min="1" :max="999" :precision="0" />
        <n-button @click="v.parts.splice(j, 1)">移除</n-button>
      </n-space>
    </template>
    <n-space style="margin-top: 14px">
      <n-button
        v-if="user.hasPermission(PERMISSIONS.RSKU_CREATE)"
        size="small"
        :disabled="v.status === 'inactive' || v.status === 'delete'"
        @click="quote(v)"
      >
        ＋ 供应报价
      </n-button>
      <n-button size="small" @click="add(v)">复制规格参数</n-button>
      <n-button
        v-if="fresh(v.id) && form.variants.length > 1"
        size="small"
        :disabled="form.pictures.some((p) => p.targets.includes(v.id))"
        @click="remove(v)"
      >
        移除规格
      </n-button>
    </n-space>
  </details>
</template>
<style scoped>
.bar,
.size {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  flex-wrap: wrap;
}
.size {
  margin-top: 12px;
}
.size > :first-child {
  flex: 1;
  min-width: 200px;
}
details {
  border-top: 1px solid var(--rsdp-border);
  margin-top: 14px;
  scroll-margin: 88px;
}
summary {
  cursor: pointer;
  padding: 12px 0;
  overflow-wrap: anywhere;
  font-weight: 500;
}
.grid,
.quote {
  display: grid;
  gap: 10px;
  align-items: end;
  grid-template-columns: repeat(4, minmax(0, 1fr));
}
.quote {
  grid-template-columns: 1.5fr 1.3fr 1fr 1fr 0.7fr 0.7fr auto;
  margin-top: 10px;
  padding: 12px;
  background: var(--rsdp-bg);
  border-radius: var(--rsdp-radius);
}
label,
.extra {
  font-size: 13px;
  color: var(--rsdp-text-secondary);
  min-width: 0;
}
.extra {
  border: none;
  margin: 0;
}
@media (max-width: 920px) {
  .grid,
  .quote {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
</style>
