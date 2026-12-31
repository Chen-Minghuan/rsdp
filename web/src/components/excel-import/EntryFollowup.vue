<script setup lang="ts">
import { NButton, NImage, NInput, useMessage } from 'naive-ui'
import { computed, ref, watch } from 'vue'
import { useUserStore } from '@/stores/user'
import { PERMISSIONS } from '@/utils/constants'
import { useEntryTask } from '@/stores/entryTask'
import { listEntryReviews, correctEntryModel, type EntryReview } from '@/api/entryTask'
import EntrySupplement from './EntrySupplement.vue'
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
</script>

<template>
  <section v-if="user.hasPermission(PERMISSIONS.PRODUCT_UPDATE)" ref="panel" class="followup">
    <EntrySupplement
      v-if="entry.task && user.hasPermission(PERMISSIONS.PRODUCT_READ)"
      :key="entry.task.id" :batch="entry.task.id" :factory="entry.task.form.settings.defaultFactoryCode" :disabled="pending"
    />
    <strong v-if="reviews.length" class="review-title">厂号核对 · {{ reviews.length }} 项</strong>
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
</template>

<style scoped>
.followup { scroll-margin-top: 68px; padding-top: 14px; border-top: 1px solid var(--rsdp-border); }
form, .edit { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; }
.review-title { display: block; margin-top: 16px; font-size: 16px; }
p, small { color: var(--rsdp-text-secondary); font-size: 13px; }
p { margin: 4px 0 12px; }
.models { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(100%, 530px), 1fr)); gap: 12px; }
form { padding: 12px; border: 1px solid var(--rsdp-border); border-radius: 8px; overflow-wrap: anywhere; }
.origin, .edit :deep(.n-input) { flex: 1 1 150px; min-width: 0; }
small { display: block; }
.edit { flex: 1 1 252px; }
.error { width: 100%; color: var(--rsdp-error); }
</style>
