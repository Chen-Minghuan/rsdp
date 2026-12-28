<script setup lang="ts">
import {
  NButton, NEmpty, NImage, NInput, NModal, NSelect, NSpace, NText, useMessage
} from 'naive-ui'
import { computed, ref, watch } from 'vue'
import { useUserStore } from '@/stores/user'
import { PERMISSIONS } from '@/utils/constants'
import { useEntryTask } from '@/stores/entryTask'
import { getExcelAiPreviewRowImages } from '@/api/product'
import { listEntryReviews, correctEntryModel, entryInventory, supplementEntryImage, type EntryReview } from '@/api/entryTask'
import type { PreviewRowImage } from '@/types/product'
import { factoryNumberKey } from '@/utils/entryMediaReview'

defineProps<{ images: Map<string, string> }>()
const user = useUserStore()
const entry = useEntryTask()
const toast = useMessage()
const reviews = ref<EntryReview[]>([])
const edits = ref<Record<string, string>>({})
const panel = ref<HTMLElement>()
defineExpose({
  remaining: computed(() => user.hasPermission(PERMISSIONS.PRODUCT_UPDATE) ? reviews.value.length : 0),
  focusReview: () => panel.value?.scrollIntoView({ block: 'start', behavior: 'smooth' })
})
const attempted = ref('')
const correctionError = ref('')
const reviewKey = (item: EntryReview) => JSON.stringify([item.draft, item.original])
const sources = computed(() => new Map(entry.done.map(d => [
  d.id, d.rows[0] < 0 ? '画册拆款 #' + -d.rows[0] : '第 ' + d.rows.join('、') + ' 行'
])))
const numbers = computed(() => {
  const map = new Map<string, Set<string>>()
  for (const item of reviews.value) {
    const key = factoryNumberKey(item.original)
    if (!key) continue
    if (!map.has(key)) map.set(key, new Set())
    map.get(key)!.add(item.draft)
  }
  return map
})
function conflict(item: EntryReview, number: string | null) {
  const others = numbers.value.get(factoryNumberKey(number))
  return !!others && (others.size > 1 || !others.has(item.draft))
}
function proposed(item: EntryReview) {
  return edits.value[reviewKey(item)] ?? (conflict(item, item.original) ? '' : item.original ?? '')
}
const duplicates = computed(() => [...numbers.value.values()].some(set => set.size > 1))
const pending = ref(false)
const opened = ref(false)
const row = ref<number | null>(null)
const role = ref('style')
const inventory = ref<string[]>([])
const photos = ref<PreviewRowImage[]>([])
const hash = ref('')
const source = computed(() => entry.done.find(d => row.value && d.rows.includes(row.value)))
const rows = computed(() => entry.done.flatMap(d => d.rows.map(n => ({
  value: n, label: '第 ' + n + ' 行 · ' + (entry.specs[n]?.name || d.target)
}))))
const roles = [{ value: 'style', label: '款式图' }, { value: 'scene', label: '场景图' },
  { value: 'dimension', label: '尺寸图' }, { value: 'factory', label: '工厂实拍' }]
function errorText(e: unknown) {
  toast.error(e instanceof Error ? e.message : '请刷新后重试')
}
watch(() => entry.task?.revision, async () => {
  const current = entry.task
  if (!current) return
  try {
    const result = await listEntryReviews(current.id)
    if (entry.task === current) reviews.value = result
  } catch (e) { errorText(e) }
}, { immediate: true })
async function correct(selected: EntryReview) {
  const current = entry.task
  const model = proposed(selected).trim()
  if (!current || !model || conflict(selected, model) || pending.value) return
  attempted.value = reviewKey(selected)
  correctionError.value = ''
  pending.value = true
  try {
    await correctEntryModel(current.id, selected, model)
    if (entry.task !== current) return
    reviews.value = reviews.value.filter(item => item !== selected)
    const draft = entry.done.find(d => d.id === selected.draft)
    if (draft && !reviews.value.some(v => v.draft === draft.id)) draft.note = '已核实厂号'
    delete edits.value[reviewKey(selected)]
    toast.success(selected.name + ' · 厂号已确认，款式和供应编码保持不变')
  } catch (e) {
    correctionError.value = e instanceof Error ? e.message : '请核实厂号后重试'
  } finally { pending.value = false }
}
async function preview(n: number) {
  const task = entry.task
  row.value = n
  photos.value = []
  inventory.value = []
  hash.value = ''
  if (!task || !source.value) return
  pending.value = true
  try {
    const [existing, candidates] = await Promise.all([
      entryInventory(task.id, source.value.id, n), getExcelAiPreviewRowImages(task.id, n)
    ])
    if (task !== entry.task || row.value !== n) return
    inventory.value = existing
    photos.value = candidates.filter(p => !!p.contentHash && !!p.thumbnailBase64)
  } catch (e) { errorText(e) } finally { pending.value = false }
}
async function add() {
  if (!entry.task || !source.value || !row.value || !hash.value || pending.value) return
  pending.value = true
  try {
    await supplementEntryImage(entry.task.id, source.value.id, row.value, hash.value, role.value, inventory.value)
    toast.success('已新增一张图片，原主图保留')
    opened.value = false
    hash.value = ''
  } catch (e) { errorText(e) } finally { pending.value = false }
}
</script>

<template>
  <section v-if="user.hasPermission(PERMISSIONS.PRODUCT_UPDATE)" ref="panel" class="followup">
    <div class="tools">
      <strong v-if="reviews.length">厂号核对 · {{ reviews.length }} 项</strong>
      <n-button size="small" :disabled="pending" @click="opened = true; row = null; photos = []; hash = ''; inventory = []">已入库商品补图</n-button>
    </div>
    <p v-if="duplicates">多款商品用了同一个厂号。先给需要改号的款填入工厂确认的新号，剩下的一款会自动带入原号，供你确认。</p>
    <p v-else-if="reviews.length">请按工厂确认的信息核对厂号。原表记录和商品编码都会保留。</p>
    <div v-if="reviews.length" class="models">
      <form v-for="item in reviews" :key="reviewKey(item)" @submit.prevent="correct(item)">
        <n-image v-if="images.get(item.draft)" :src="'/api/v1/images/' + images.get(item.draft)" :width="60" :height="60" object-fit="contain" :alt="item.name" />
        <div class="origin">
          <b>{{ item.name }} · {{ sources.get(item.draft) }}</b>
          <small>{{ item.code }} · {{ item.original ? '原号 ' + item.original : '原表未提供厂号' }}</small>
        </div>
        <div class="edit">
          <n-input
            :value="proposed(item)" :maxlength="128" :disabled="pending" clearable
            :placeholder="conflict(item, item.original) ? '工厂确认的新厂号' : '核实后的厂号'"
            :input-props="{ 'aria-label': item.code + ' 的厂号' }"
            @update:value="value => { edits[reviewKey(item)] = value; correctionError = '' }"
          />
          <n-button
            attr-type="submit" :loading="pending && attempted === reviewKey(item)"
            :disabled="pending || !proposed(item).trim() || conflict(item, proposed(item))"
          >
            {{ item.original && proposed(item) === item.original ? '确认原号' : '保存厂号' }}
          </n-button>
        </div>
        <small v-if="conflict(item, proposed(item))" class="error">该厂号还有其他商品在用，请先核对另一款。</small>
        <small v-else-if="attempted === reviewKey(item) && correctionError" class="error">{{ correctionError }}</small>
      </form>
    </div>
  </section>
  <n-modal v-model:show="opened" preset="card" title="核对来源图片" style="width: min(620px, 96vw)">
    <n-space vertical>
      <n-select :value="row" filterable :options="rows" :disabled="pending" placeholder="选择已入库或复用单品的原表行" @update:value="preview" />
      <template v-if="row && !pending">
        <n-text>目标 {{ source?.target }} · 保留原有 {{ inventory.length }} 张图片及主图，新增 1 张详情图。</n-text>
        <n-empty v-if="!photos.length" description="此行没有可用原图" />
        <n-space>
          <n-button
            v-for="photo in photos" :key="photo.imageKey" style="height: auto; padding: 6px"
            :type="hash === photo.contentHash ? 'primary' : 'default'" :disabled="inventory.includes(photo.contentHash!)"
            @click="hash = photo.contentHash!"
          >
            <img :src="photo.thumbnailBase64!" alt="原表图片" style="max-width: 100px">
            {{ inventory.includes(photo.contentHash!) ? '已存在' : '新增' }}
          </n-button>
        </n-space>
        <n-select v-model:value="role" :options="roles" />
      </template>
      <n-button :loading="pending" :disabled="!hash" type="primary" @click="add">确认补图</n-button>
    </n-space>
  </n-modal>
</template>

<style scoped>
.followup { scroll-margin-top: 68px; padding-top: 14px; border-top: 1px solid var(--rsdp-border); }
.tools, form, .edit { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; }
.tools { justify-content: space-between; }
.tools strong { font-size: 16px; }
p, small { color: var(--rsdp-text-secondary); font-size: 13px; }
p { margin: 4px 0 12px; }
.models { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(100%, 530px), 1fr)); gap: 12px; }
form { padding: 12px; border: 1px solid var(--rsdp-border); border-radius: 8px; overflow-wrap: anywhere; }
.origin, .edit :deep(.n-input) { flex: 1 1 150px; min-width: 0; }
small { display: block; }
.edit { flex: 1 1 252px; }
.error { width: 100%; color: var(--rsdp-error); }
</style>
