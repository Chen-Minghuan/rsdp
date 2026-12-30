<script setup lang="ts">
import { computed, nextTick, onMounted, onBeforeUnmount, ref, watch } from 'vue'
import { onBeforeRouteLeave, onBeforeRouteUpdate, useRoute, useRouter } from 'vue-router'
import { useEventListener } from '@vueuse/core'
import {
  NCheckbox,
  NPopover,
  NAlert,
  NButton,
  NInput,
  NInputNumber,
  NPopconfirm,
  NSelect,
  NSpace,
  NSpin,
  useMessage
} from 'naive-ui'
import { listDicts } from '@/api/dict'
import { getFactory, listFactories } from '@/api/factory'
import { single } from '@/api/singleEntry'
import { useUserStore } from '@/stores/user'
import { PERMISSIONS, ROLES } from '@/utils/constants'
import { copyProduct, blank, differences, issues, newProductMaterials, protect } from '@/utils/singleEntry'
import { materialChoices } from '@/utils/productMaterials'
import type { Form, Option, Original, Summary, Task } from '@/types/singleEntry'
import SingleVariants from './SingleVariants.vue'
import SinglePictures from './SinglePictures.vue'
import SixDimFields from './SixDimFields.vue'
import ProductMaterialField from './ProductMaterialField.vue'

const router = useRouter(),
  route = useRoute(),
  user = useUserStore(),
  message = useMessage()
const props = defineProps<{ embedded?: Form; embeddedKey?: number; bookImages?: string[] }>()
const emit = defineEmits<{ working: [value: boolean] }>()
const local = ref(blank())
const form = computed({
  get: () => props.embedded ?? local.value,
  set: (value) => { local.value = value }
})
const factories = ref<Option[]>([])
const dict = ref<Record<string, Option[]>>({})
const isFactory = user.hasRole(ROLES.FACTORY_ADMIN) && !user.hasAnyRole([ROLES.ADMIN, ROLES.EDITOR])
const factory = ref<string | null>(
  isFactory ? String(route.query.factory || user.userInfo?.factoryCodes?.[0] || '') : null
)
const drafts = ref<Awaited<ReturnType<typeof single.list>>>([])
const more = ref(route.query.next != null)
const variants = ref<InstanceType<typeof SingleVariants>>()
const latest = ref<Original>()
async function compareLatest() {
  if (original.value?.target) latest.value = await single.original(original.value.target, factory.value)
}
const original = ref<Original>()
const task = ref<Task>()
const plan = ref<Summary>()
const error = ref('')
const saved = ref('')
const ready = ref(false)
const busy = ref(false)
watch(busy, (value) => emit('working', value), { flush: 'sync' })
const submitted = ref(false)
const reviewing = ref(false)
const editing = computed(() => !!original.value?.target)
const changes = computed(() => (original.value?.form ? differences(original.value.form, form.value) : []))
const unchanged = computed(() => editing.value && !changes.value.length)
const dirty = computed(() => ready.value && !submitted.value && JSON.stringify(form.value) !== saved.value)
const capabilities = ref<Record<string, string[]>>({})
const allowedLevels = computed(() => capabilities.value[factory.value || ''])
const problems = computed(() =>
  issues(form.value, editing.value, allowedLevels.value, original.value?.form?.productLevel)
)
const levels = computed(() => {
  const allowed = allowedLevels.value
  return (dict.value.factory_level || []).map((o) => ({
    ...o,
    disabled: !!allowed?.length && !allowed.includes(o.value)
  }))
})
function changeFactory(code: string) {
  factory.value = code
  const allowed = allowedLevels.value
  if (allowed?.length && !allowed.includes(form.value.productLevel || ''))
    form.value.productLevel = allowed.length === 1 ? allowed[0] : null
}
const currentFactories = computed(() => factories.value.filter((f) => !isFactory || f.value === factory.value))
const position = computed(() =>
  form.value.categoryCode === 'OF' ? [...dict.value.grade, ...dict.value.style] : dict.value.style
)
let key = ''
let alive = true
onBeforeUnmount(() => {
  alive = false
})
watch(
  form,
  () => {
    plan.value = undefined
  },
  { deep: true, flush: 'sync' }
)
function guard() {
  if (props.embedded) return true
  if (submitted.value) return true
  if (busy.value && ready.value) return false
  return !dirty.value || unchanged.value || window.confirm('有未暂存的修改，仍要离开吗？')
}
onBeforeRouteLeave(guard)
onBeforeRouteUpdate(guard)
useEventListener(window, 'beforeunload', (e) => {
  if (!props.embedded && dirty.value && !unchanged.value) {
    e.preventDefault()
    e.returnValue = ''
  }
})
useEventListener(window, 'keydown', (e) => {
  if (e.isComposing || busy.value || (props.embedded && !(e.altKey && e.code === 'KeyN'))) return
  if (
    (e.ctrlKey || e.metaKey) &&
    (e.key === 'Enter' || e.key.toLowerCase() === 's') &&
    e.target instanceof HTMLInputElement
  ) {
    e.target.blur()
  }
  if (ready.value && !busy.value && e.altKey && e.code === 'KeyN') {
    e.preventDefault()
    variants.value?.add()
  }
  if (ready.value && !busy.value && (e.ctrlKey || e.metaKey) && e.key === 'Enter' && !unchanged.value && !plan.value) {
    e.preventDefault()
    void run(review)
  }
  if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 's') {
    e.preventDefault()
    if (ready.value && dirty.value && !unchanged.value) void run(() => save())
  }
})
async function run(action: () => Promise<void>) {
  if (busy.value) return
  busy.value = true
  error.value = ''
  try {
    await action()
  } catch (e) {
    if (alive) error.value = e instanceof Error ? e.message : '操作失败，请重试'
  } finally {
    busy.value = false
  }
}
function finish(id: string) {
  if (!alive) return
  submitted.value = true
  if (more.value && !editing.value) {
    message.success('已建档，可继续录入')
    void router.replace({ name: 'SingleEntry', query: { next: id, factory: factory.value } })
  } else void router.replace('/products/' + id)
}
async function init() {
  const types = ['category', 'style', 'grade', 'material', 'fabric', 'scene', 'color', 'factory_level']
  const [items, list, records] = await Promise.all([
    Promise.all(
      types.map(async (type) => {
        const items = await listDicts(type)
        const options = type === 'material' ? materialChoices(items) : items.map(d => ({ label: d.dictName, value: d.dictCode }))
        return [type, options] as const
      })
    ),
    !user.hasPermission(PERMISSIONS.FACTORY_READ)
      ? Promise.resolve([])
      : isFactory
        ? Promise.all((user.userInfo?.factoryCodes || []).map((code) => getFactory(code))).catch(() => [])
        : listFactories(),
    props.embedded ? [] : single.list()
  ])
  dict.value = Object.fromEntries(items)
  capabilities.value = Object.fromEntries(
    list.map((f) => [f.factoryCode, f.capableLevels?.length ? f.capableLevels : [f.factoryLevel]])
  )
  factories.value = isFactory
    ? (user.userInfo?.factoryCodes || []).map((value) => ({ value, label: value }))
    : list.map((f) => ({ value: f.factoryCode, label: f.factoryCode + ' · ' + f.factoryName }))
  if (props.embedded) {
    ready.value = true
    return
  }
  drafts.value = records
  if (route.query.task) {
    const t = await single.resume(String(route.query.task))
    if (t.result) return finish(t.result)
    task.value = t
    original.value = t.original
    factory.value = t.factory
    form.value = structuredClone(t.form)
    if (!t.original.target && !t.form.description && t.form.materialTags?.length) {
      Object.assign(form.value, newProductMaterials(t.form, dict.value.material))
    }
  } else if (route.query.copy) {
    const base = await single.original(String(route.query.copy), factory.value)
    if (!base.form) throw new Error('商品已不存在')
    form.value = copyProduct(base.form, dict.value.material)
  } else if (route.query.target) {
    const base = await single.original(String(route.query.target), factory.value)
    if (!base.form) throw new Error('商品已不存在')
    original.value = base
    form.value = structuredClone(base.form)
  }
  if (!route.query.task && !route.query.copy && !editing.value && factory.value) {
    const possible = levels.value.filter((x) => !x.disabled)
    if (possible.length === 1) form.value.productLevel = possible[0].value
  }
  saved.value = route.query.copy && !route.query.task ? '' : JSON.stringify(form.value)
  ready.value = true
}
onMounted(() => run(init))
function locate(id: string) {
  const section = document.getElementById(id)
  if (section instanceof HTMLDetailsElement) section.open = true
  section?.scrollIntoView({ block: 'center' })
  section?.querySelector('input')?.focus({ preventScroll: true })
}
async function save(quiet = false) {
  if (unchanged.value || (!dirty.value && task.value)) return
  const snapshot = JSON.stringify(form.value)
  const t = await single.save(task.value, original.value, factory.value, form.value)
  task.value = t
  saved.value = snapshot
  drafts.value = [
    {
      task: t.task,
      revision: t.revision,
      name: t.form.productName,
      saved: new Date().toISOString(),
      editing: !!t.original.target,
      variants: t.form.variants.length,
      ready: t.form.variants.filter((v) => v.name?.trim() && v.material).length,
      cover: (t.form.pictures.find((p) => p.primary) || t.form.pictures[0])?.id || null
    },
    ...drafts.value.filter((d) => d.task !== t.task)
  ]
  if (!quiet) message.success('草稿已保存，可从单品录入继续')
}
async function review() {
  reviewing.value = true
  if (problems.value.length) return locate(problems.value[0].id)
  await save(true)
  if (!task.value || dirty.value) return
  plan.value = await single.preview(task.value)
  key = plan.value.token
  await nextTick()
  document.getElementById('review')?.scrollIntoView({ block: 'center' })
}
async function confirm() {
  if (!plan.value || !task.value) return
  const t = task.value
  try {
    finish(await single.confirm(t, plan.value.token, key))
  } catch (e) {
    const latest = await single.resume(t.task)
    if (latest.result) return finish(latest.result)
    plan.value = undefined
    throw e
  }
}
function exit() {
  void router.push(original.value?.target ? '/products/' + original.value.target : '/products')
}
async function discard() {
  if (task.value) await single.discard(task.value)
  submitted.value = true
  exit()
}
function categoryChanged() {
  protect(form.value, 'categoryCode')
  if (!position.value.some((o) => o.value === form.value.positioningLabel)) form.value.positioningLabel = null
  form.value.productTypeCode = null
  form.value.sixDimTags = {}
}
</script>

<template>
  <main class="editor single-entry" :class="{ embedded }">
    <header v-if="!embedded">
      <h2>{{ editing ? '编辑商品' : '单品录入' }}</h2>
      <n-space align="center">
        <n-button
          v-if="original?.target && user.hasPermission(PERMISSIONS.PRODUCT_CREATE)"
          :disabled="busy || dirty"
          @click="router.push({ name: 'SingleEntry', query: { copy: original.target, factory } })"
        >
          复制为新品
        </n-button>
        <n-popover v-if="drafts.length" trigger="click" placement="bottom-end">
          <template #trigger>
            <n-button :disabled="busy">继续草稿 · {{ drafts.length }}</n-button>
          </template>
          <div class="drafts">
            <button
              v-for="d in drafts"
              :key="d.task"
              :disabled="task?.task === d.task"
              @click="router.push({ name: 'SingleEntry', query: { task: d.task } })"
            >
              <img v-if="d.cover" :src="single.image(d.cover)" loading="lazy" alt="">
              <span>{{ d.editing ? '编辑' : '新增' }} · {{ d.name || '未命名商品' }}<br><small>{{ new Date(d.saved).toLocaleString() }} · 规格已填 {{ d.ready }}/{{ d.variants }}</small></span>
            </button>
          </div>
        </n-popover>
        <n-button v-if="ready" :disabled="busy || !dirty || unchanged" @click="run(() => save())" title="Ctrl + S">
          暂存草稿
        </n-button>
        <n-button :disabled="busy" @click="exit">退出</n-button>
      </n-space>
    </header>
    <n-alert v-if="route.query.copy && !task" type="info">
      已复制基本资料和规格。请重新核实尺寸与来源，按需补充报价、组合与图片。
    </n-alert>
    <n-alert v-if="error || latest" type="error" role="alert">
      {{ error || '当前输入和最新资料对照' }}
      <n-button v-if="!ready" text @click="run(init)">重试</n-button>
      <n-button v-if="original?.target" text @click="run(compareLatest)">对照最新修改</n-button>
      <a
        v-if="original?.target"
        :href="router.resolve({ name: 'SingleEntry', query: { target: original.target, factory } }).href"
        target="_blank"
      >新窗口查看最新资料</a>
    </n-alert>
    <section v-if="latest?.form && original?.form" class="fields">
      <div>
        <strong>其他人已保存的修改</strong>
        <p v-for="line in differences(original.form, latest.form)" :key="line">{{ line }}</p>
      </div>
      <div>
        <strong>我的修改</strong>
        <p v-for="line in changes" :key="line">{{ line }}</p>
      </div>
      <div>
        两栏均以打开时的资料为基准，当前输入已保留。请在最新版本中核实后重新录入变更。<n-button
          text
          @click="latest = undefined"
        >
          收起
        </n-button>
      </div>
    </section>
    <n-spin :show="busy">
      <div v-if="ready" :key="embeddedKey" :inert="busy" class="content">
        <section id="basic">
          <strong>基本信息</strong>
          <div class="fields">
            <label v-if="isFactory">归属工厂 *<n-select
              :value="factory"
              @update:value="changeFactory"
              :disabled="!!task || editing || form.variants.some((v) => v.quotes.length > 0)"
              :options="factories"
            /></label>
            <label>商品名称<n-input v-model:value="form.productName" placeholder="选填，如 云屿沙发" /></label>
            <label>品类 *<n-select
              v-model:value="form.categoryCode"
              :disabled="editing"
              filterable
              :options="dict.category"
              @update:value="categoryChanged"
            /></label>
            <label>风格 / 职级 *<n-select
              v-model:value="form.positioningLabel"
              filterable
              :options="position"
              @update:value="protect(form, 'positioningLabel')"
            /></label>
            <label>产品等级 *<n-select v-model:value="form.productLevel" :options="levels" /></label>
            <label>主色<n-input
              v-model:value="form.colorPrimaryName"
              placeholder="如 燕麦白"
              @update:value="protect(form, 'colorPrimaryName')"
            /></label>
            <label>保修 / 年<n-input-number v-model:value="form.warrantyYears" clearable placeholder="未填写" :min="0" :precision="0" /></label>
          </div>
          <details :open="!!form.productTypeCode || !!Object.keys(form.sixDimTags).length">
            <summary>二级类型、六维标签、材质与使用场景</summary>
            <div class="fields">
              <label>标准材质标签
                <ProductMaterialField
                  v-model="form.materialTags" :initial="original?.form?.materialTags"
                  :description="original?.form?.description ?? form.description" :options="dict.material" :disabled="busy"
                />
              </label>
              <label>面料<n-select v-model:value="form.fabricTags" multiple filterable :options="dict.fabric" /></label>
              <label>场景<n-select v-model:value="form.sceneTags" multiple filterable :options="dict.scene" /></label>
            </div>
            <six-dim-fields
              v-model="form.sixDimTags"
              v-model:product-type-code="form.productTypeCode"
              :category-code="form.categoryCode"
              with-product-type
              @change="(key) => protect(form, 'sixDimTags/' + key)"
              @update:product-type-code="protect(form, 'productTypeCode')"
            />
          </details>
        </section>
        <single-pictures
          :book-images="bookImages"
          :baseline="original?.form?.pictures"
          :target="original?.target"
          v-model="form"
          v-model:busy="busy"
        />
        <section class="wide">
          <single-variants
            ref="variants"
            v-model="form"
            :factories="currentFactories"
            :materials="dict.material"
            :colors="dict.color"
          />
        </section>
        <section v-if="editing || plan" id="review" class="wide summary">
          <strong>{{ editing ? '修改范围' : '清洗结果' }}</strong>
          <p v-if="!editing && plan">
            {{ form.productName || '未命名商品' }} · {{ form.variants.length }} 个规格 ·
            {{ form.pictures.length }} 张图片 · 含税出厂价按系统倍率定价
          </p>
          <p v-if="editing">
            原状态
            {{
              original?.status === 'active' ? '已上架' : original?.status === 'inactive' ? '已下架' : original?.status
            }}
            · {{ original?.derived ? '系统倍率定价' : '沿用原定价方式' }} · 此次不改变上下架状态
          </p>
          <p v-for="(line, i) in changes" :key="i">{{ line }}</p>
          <p v-if="unchanged">暂无商品修改，可直接退出。</p>
          <template v-if="plan">
            <p v-for="(size, i) in plan.sizes" :key="i">{{ size }}</p>
            <template v-for="v in form.variants" :key="v.id">
              <template v-for="q in v.quotes" :key="q.id">
                <p v-if="plan.salePrices[q.id] != null" class="rsdp-mono">
                  {{ v.name }} · {{ q.factory }} {{ q.configuration }} · 含税出厂价 ¥{{ q.price }} → 系统售价 ¥{{
                    plan.salePrices[q.id]
                  }}
                </p>
              </template>
            </template>
            <p v-for="(warning, i) in plan.warnings" :key="'w' + i" class="warning">{{ warning }}</p>
          </template>
        </section>
      </div>
    </n-spin>
    <footer v-if="ready && !embedded">
      <div v-if="error" class="warning">{{ error }}</div>
      <div v-if="reviewing && problems.length" class="problems">
        <n-button v-for="(p, i) in problems" :key="i" text type="error" @click="locate(p.id)">{{ p.text }}</n-button>
      </div>
      <span>{{ dirty ? '未暂存' : task ? '已暂存 · 第 ' + task.revision + ' 版' : '单品草稿' }} ·
        {{ form.variants.length }} 个规格 ·
        {{ form.variants.reduce((sum, v) => sum + v.quotes.length, 0) }} 条报价</span>
      <n-space>
        <n-popconfirm v-if="task" @positive-click="run(discard)">
          <template #trigger><n-button text :disabled="busy">放弃草稿</n-button></template>放弃当前版本和未保存的修改？
        </n-popconfirm>
        <n-checkbox v-if="!editing" v-model:checked="more">确认后继续新增</n-checkbox>
        <n-button v-if="unchanged" type="primary" @click="exit">直接退出</n-button>
        <n-button v-else-if="plan" type="primary" :disabled="busy" @click="run(confirm)">
          {{ editing ? '确认修改' : '确认建档' }}
        </n-button>
        <n-button v-else type="primary" :disabled="busy" @click="run(review)" title="Ctrl + Enter">
          核对清洗结果
        </n-button>
      </n-space>
    </footer>
  </main>
</template>
<style scoped>
.editor.embedded { padding: 0; }
.embedded .content { grid-template-columns: minmax(0,1fr); gap: 8px; }
.embedded .fields { grid-template-columns: repeat(auto-fit,minmax(135px,1fr)); }
.embedded section { padding: 12px; }

/* 让操作区随外层管理端滚动，不在自适应高度的内层布局里失去吸附。 */
:global(.n-layout:has(> .n-layout-scroll-container > main.editor.single-entry)),
:global(.n-layout-scroll-container:has(> main.editor.single-entry)) {
  overflow: visible !important;
}

.drafts {
  max-height: 50vh;
  overflow: auto;
  width: min(340px, 75vw);
}
.drafts button {
  display: flex;
  width: 100%;
  gap: 12px;
  text-align: left;
  overflow-wrap: anywhere;
  align-items: center;
  cursor: pointer;
  padding: 10px;
  border: 0;
  border-bottom: 1px solid var(--rsdp-border);
  background: transparent;
  color: var(--rsdp-text);
}
.drafts button:hover {
  background: var(--rsdp-bg);
}
.drafts small {
  color: var(--rsdp-text-secondary);
}
.drafts img {
  width: 46px;
  height: 46px;
  object-fit: contain;
}

.editor {
  max-width: 1240px;
  margin: auto;
  padding: var(--rsdp-page-padding);
  color: var(--rsdp-text);
}
header,
footer {
  display: flex;
  gap: 12px;
  align-items: center;
  flex-wrap: wrap;
  justify-content: space-between;
}
h2 {
  font-size: 22px;
  margin: 0;
  letter-spacing: 1px;
}
header {
  margin-bottom: 16px;
}
.content {
  display: grid;
  grid-template-columns: minmax(0, 1.8fr) minmax(325px, 1fr);
  gap: 16px;
  align-items: stretch;
}
.wide,
.problems,
.warning {
  grid-column: 1/-1;
}
section,
footer {
  background: var(--rsdp-card-bg);
  border: 1px solid var(--rsdp-border);
  padding: 16px 18px;
  border-radius: var(--rsdp-radius-lg);
  min-width: 0;
}
.fields {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 8px 14px;
  margin: 8px 0 12px;
}
label {
  font-size: 13px;
  color: var(--rsdp-text-secondary);
  line-height: 2;
  min-width: 0;
}
summary {
  border-top: 1px solid var(--rsdp-border);
  padding-top: 10px;
  cursor: pointer;
}
.summary p {
  margin: 5px 0;
  overflow-wrap: anywhere;
}
.warning {
  color: var(--rsdp-warning);
}
footer {
  position: sticky;
  bottom: 8px;
  margin-top: 14px;
  z-index: 3;
  padding: 10px 68px 10px 18px;
  box-shadow: 0 -3px 18px #00000008;
}
.problems,
footer .warning {
  width: 100%;
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
  max-height: 90px;
  overflow: auto;
}
@media (max-width: 880px) {
  footer {
    padding-right: 58px;
    gap: 6px;
    font-size: 12px;
  }
  .content {
    grid-template-columns: 1fr;
  }
  .editor {
    padding: 12px;
  }
  .fields {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
</style>
