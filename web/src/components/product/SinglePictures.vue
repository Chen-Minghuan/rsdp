<script setup lang="ts">
import { onBeforeUnmount, computed, ref, shallowRef, watch } from 'vue'
import { useEventListener } from '@vueuse/core'
import { NButton, NCheckbox, NImage, NSelect, NSpace, useMessage } from 'naive-ui'
import type { Form, Picture } from '@/types/singleEntry'
import { roles } from '@/utils/entryOptions'
import { single } from '@/api/singleEntry'
import { startProductImageSearch, listProducts } from '@/api/product'
import type { ProductSummary } from '@/types/product'
import { uploadPictures, applyAdvice, movePicture, assetKey } from '@/utils/singleEntry'
import ProductSubjectPicker from './ProductSubjectPicker.vue'

const props = defineProps<{ bookImages?: string[]; baseline?: Picture[]; target?: string | null }>()
const dragged = ref<number>()
const undo = ref<Picture[][]>([])
const hashes = new Map<string, string>()
const matches = ref<Record<string, ProductSummary[]>>({})
const shown = ref('')
function snapshot() {
  undo.value.push(JSON.parse(JSON.stringify(form.value.pictures)))
  if (undo.value.length > 20) undo.value.shift()
}
function restore(original = false) {
  const pics = original ? JSON.parse(JSON.stringify(props.baseline || [])) : undo.value.pop()
  if (pics) {
    if (original) snapshot()
    form.value.pictures = pics
    selected.value = undefined
    source.value = undefined
    advice.value = ''
    shown.value = ''
  }
}
function move(from: number, to: number) {
  snapshot()
  movePicture(form.value, from, to)
  dragged.value = undefined
}
function startDrag(event: DragEvent, i: number) {
  dragged.value = i
  event.dataTransfer?.setData('text/plain', String(i))
}
function drop(e: DragEvent, to: number) {
  if (dragged.value != null) move(dragged.value, to)
  else upload(e.dataTransfer?.files)
}
function step(i: number, delta: number) {
  const pics = form.value.pictures
  let j = i + delta
  while (pics[j] && assetKey(pics[j].id) === assetKey(pics[i].id)) j += delta
  if (pics[j]) move(i, j)
}
function remove(i: number) {
  snapshot()
  form.value.pictures.splice(i, 1)
  advice.value = ''
  shown.value = ''
}
function search(pic: Picture) {
  const image = source.value
  if (!image || selected.value !== pic) return
  void run(async () => {
    const key = hashes.get(pic.id) || assetKey(pic.id)
    if (!matches.value[key]) {
      const imageSearchId = await startProductImageSearch(image)
      const result = await listProducts({ imageSearchId, page: 1, size: 5 })
      matches.value[key] = result.rows.filter((p) => p.rspuId !== props.target)
    }
    shown.value = key
  })
}
const form = defineModel<Form>({ required: true })
watch(
  () => form.value.pictures.length,
  (count) => {
    if (!count) form.value.vectorize = false
  }
)
const busy = defineModel<boolean>('busy', { required: true })
const message = useMessage()
const input = ref<HTMLInputElement>()
const lifetime = new AbortController()
onBeforeUnmount(() => lifetime.abort())
const failures = shallowRef<Awaited<ReturnType<typeof uploadPictures>>>([])
const retryTarget = ref<Picture>()
const replacing = ref<Picture>()
const source = shallowRef<File>()
const selected = ref<Picture>()
const advice = ref('')
const options = computed(() =>
  form.value.variants.map((v, i) => ({ label: i + 1 + ' · ' + (v.name || '未命名'), value: v.id }))
)
const cropped = ref<File | null>(null)

async function run(action: () => Promise<void>) {
  if (busy.value) return
  busy.value = true
  try {
    await action()
  } catch (e) {
    if (!lifetime.signal.aborted) message.error(e instanceof Error ? e.message : '操作失败，可继续填写单品资料')
  } finally {
    busy.value = false
  }
}
function choose(pic?: Picture) {
  replacing.value = pic
  if (input.value) {
    input.value.multiple = !pic
    input.value.value = ''
    input.value.click()
  }
}
function upload(files?: FileList | File[] | null, replace?: Picture, retrying = false) {
  if (!files?.length) return
  if (replace && !form.value.pictures.includes(replace)) {
    message.warning('原图片已移除或还原，请重新选择需要替换的图片')
    return
  }
  void run(async () => {
    retryTarget.value = replace
    const previous = retrying ? failures.value.filter((item) => !item.retry) : []
    const errors = await uploadPictures(
      Array.from(files),
      async (file) => {
        const temp = await single.upload(file, lifetime.signal)
        if (lifetime.signal.aborted) return
        if (Math.min(temp.width, temp.height) < 400) message.warning('图片分辨率偏低，仍可用于建档')
        if (form.value.pictures.some((p) => hashes.get(p.id) === temp.hash)) {
          message.warning('已添加这张图片，可直接选择多个适用规格')
          return
        }
        snapshot()
        hashes.set(temp.id, temp.hash)
        shown.value = ''
        if (replace) replace.id = temp.id
        else form.value.pictures.push({ id: temp.id, targets: [], role: 'style', primary: !form.value.pictures.length })
        selected.value = replace || form.value.pictures.at(-1)
        source.value = file
        advice.value = ''
      },
      lifetime.signal
    )
    failures.value = [...previous, ...errors]
  })
}
function retry() {
  const items = failures.value.filter((item) => item.retry)
  upload(
    items.map((item) => item.file),
    retryTarget.value,
    true
  )
}
useEventListener(window, 'paste', (e) => {
  if (e.clipboardData?.files.length) upload(e.clipboardData.files)
})
function primary(pic: Picture, value: boolean) {
  snapshot()
  if (value)
    for (const other of form.value.pictures) {
      if (pic.targets.length ? pic.targets.some((id) => other.targets.includes(id)) : !other.targets.length)
        other.primary = false
    }
  pic.primary = value
}
function prepare(pic: Picture) {
  void run(async () => {
    const res = await fetch(single.image(pic.id))
    if (!res.ok) throw new Error('图片读取失败')
    const blob = await res.blob()
    const file = new File([blob], '商品.' + (blob.type.split('/')[1] || 'jpg'), { type: blob.type })
    source.value = file
    selected.value = pic
  })
}
async function temporary(pic: Picture) {
  if (!pic.id.includes(':')) return pic.id
  if (selected.value !== pic || !source.value) throw new Error('请先选择图片')
  return (await single.upload(source.value)).id
}
function crop(pic: Picture, box: Parameters<typeof single.crop>[1]) {
  void run(async () => {
    const next = await single.crop(await temporary(pic), box)
    snapshot()
    hashes.set(next.id, next.hash)
    shown.value = ''
    pic.id = next.id
    source.value = undefined
    advice.value = ''
  })
}
function suggest(pic: Picture) {
  void run(async () => {
    const f = form.value
    const result = await single.suggest(await temporary(pic), f)
    if (form.value !== f || !f.pictures.includes(pic)) return
    applyAdvice(f, result)
    advice.value =
      [
        result.categoryCode,
        result.suggestedStyle,
        result.suggestedType,
        result.colorPrimaryName,
        ...Object.values(result.sixDimSuggestions || {}).flat(),
        result.sixDimWarning
      ]
        .filter(Boolean)
        .join(' · ') || '未获得合适建议'
  })
}
</script>
<template>
  <section @dragover.prevent @drop.prevent="upload($event.dataTransfer?.files)">
    <input
      ref="input"
      type="file"
      hidden
      accept="image/png,image/jpeg,image/webp"
      @change="upload(input?.files, replacing)"
    >
    <div class="bar">
      <strong>商品图片 · {{ form.pictures.length }}</strong><n-space>
        <n-button v-if="undo.length" text @click="restore()">撤销</n-button><n-button v-if="baseline?.length" text @click="restore(true)">还原原图</n-button><n-button size="small" @click="choose()">上传图片</n-button>
      </n-space>
    </div>
    <button v-if="!form.pictures.length" type="button" class="drop" @click="choose()">
      ＋ 拖入、粘贴或选择图片<br>可从图片填充，亦可稍后补图
    </button>
    <div v-if="failures.length" role="alert" class="failed">
      <div v-for="(item, i) in failures" :key="i">{{ item.file.name }} · {{ item.reason }}</div>
      <n-space>
        <n-button v-if="failures.some((item) => item.retry)" text @click="retry">重试失败图片</n-button><n-button text @click="failures = []">关闭</n-button>
      </n-space>
    </div>
    <div class="album">
      <div
        v-for="(pic, i) in form.pictures"
        :key="pic.id"
        class="photo"
        @dragover.prevent
        @drop.prevent.stop="drop($event, i)"
      >
        <div class="bar" style="grid-column: 1/-1">
          <span draggable="true" style="cursor: grab" @dragstart="startDrag($event, i)" @dragend="dragged = undefined">⠿ 拖动排序 · {{ i + 1 }}</span>
          <n-space>
            <n-button text :disabled="!i" @click="step(i, -1)">上移</n-button><n-button text :disabled="i === form.pictures.length - 1" @click="step(i, 1)">下移</n-button>
          </n-space>
        </div>
        <n-image :src="single.image(pic.id)" width="76" height="76" object-fit="contain" />
        <div class="group">
          <div class="bar">
            <n-select
              :value="pic.role"
              @update:value="
                (value) => {
                  snapshot()
                  pic.role = value
                }
              "
              size="small"
              :options="roles"
            />
            <n-checkbox :checked="pic.primary" style="white-space: nowrap" @update:checked="primary(pic, $event)">
              主图
            </n-checkbox>
          </div>
          <n-select
            :value="pic.targets"
            @update:value="
              (value) => {
                snapshot()
                pic.targets = value
              }
            "
            size="small"
            multiple
            clearable
            placeholder="整款适用"
            :options="options"
          />
        </div>
        <n-space align="center" style="grid-column: 1/-1">
          <template v-if="selected === pic && source">
            <n-button size="small" secondary @click="suggest(pic)">从图片填充</n-button>
            <n-button size="small" @click="search(pic)">查相似商品</n-button>
            <product-subject-picker
              v-if="!bookImages?.includes(pic.id)"
              v-model="cropped"
              inline-crop
              :source="source"
              :disabled="busy"
              @crop="crop(pic, $event)"
            />
          </template>
          <n-button v-else size="small" @click="prepare(pic)">{{ bookImages?.includes(pic.id) ? '识别 / 相似' : '裁剪 / 识别' }}</n-button>
          <n-button text @click="choose(pic)">替换</n-button>
          <n-button text type="error" @click="remove(i)">移除</n-button>
        </n-space>
      </div>
    </div>
    <div v-if="shown">
      <strong>{{ matches[shown]?.length ? '相似商品 · 请核对是否重复' : '暂无其他匹配商品' }}</strong>
      <p v-for="item in matches[shown]" :key="item.rspuId">
        <a :href="'/products/' + item.rspuId" target="_blank" rel="noopener">{{ item.rspuCode }} · {{ item.productName || item.rspuId }}</a>
      </p>
    </div>
    <p v-if="advice">图片建议已填入可用空项，请核对<br>{{ advice }}</p>
    <n-checkbox v-if="form.pictures.length" v-model:checked="form.vectorize">确认后补齐封面检索向量</n-checkbox>
  </section>
</template>
<style scoped>
.failed {
  font-size: 13px;
  overflow-wrap: anywhere;
  color: var(--rsdp-warning);
  max-height: 130px;
  overflow: auto;
  margin: 10px 0;
}

.album {
  max-height: clamp(340px, 50vh, 640px);
  overflow: auto;
}

.bar,
.photo,
.group {
  display: grid;
  gap: 8px;
  align-items: center;
  min-width: 0;
}
.bar {
  grid-template-columns: 1fr auto;
}
.photo {
  grid-template-columns: 76px minmax(0, 1fr);
  border-bottom: 1px solid var(--rsdp-border);
  padding: 12px 0;
  margin-bottom: 10px;
}
.drop {
  width: 100%;
  margin-top: 14px;
  border: 1px dashed var(--rsdp-border);
  background: var(--rsdp-bg);
  color: var(--rsdp-text-secondary);
  line-height: 2;
  padding: 42px 4px;
  cursor: pointer;
  border-radius: var(--rsdp-radius);
}
p {
  overflow-wrap: anywhere;
  color: var(--rsdp-success);
}
</style>
