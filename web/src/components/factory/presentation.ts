import { h } from 'vue'
import { NSpace, NTag } from 'naive-ui'
import HoverZoomImage from '@/components/HoverZoomImage.vue'

export function parseJsonArray(value?: string): string[] {
  if (!value) return []
  try {
    const parsed = JSON.parse(value)
    return Array.isArray(parsed) ? parsed : []
  } catch {
    return []
  }
}

export function stringifyJsonArray(val: string[]): string {
  return val.length > 0 ? JSON.stringify(val) : '[]'
}

/**
 * 通用 JSON 标签列表（局部函数式组件）。
 * 空值时渲染占位符“-”，避免把字符串“-”当作组件标签名传给 `<component :is>`。
 */
export function JsonTags(props: { value?: string }) {
  const items = parseJsonArray(props.value)
  if (items.length === 0) {
    return h('span', '-')
  }
  return h(
    NSpace,
    { size: 4 },
    {
      default: () => items.map(item =>
        h(NTag, { size: 'small', type: 'info' }, { default: () => item })
      )
    }
  )
}

/**
 * 工厂图片列表（局部函数式组件）。
 */
export function FactoryImages(props: { value?: string }) {
  const items = parseJsonArray(props.value)
  if (items.length === 0) {
    return h('span', '-')
  }
  return h(
    NSpace,
    { size: 8 },
    {
      default: () => items.map((item) =>
        h(HoverZoomImage, {
          src: item,
          width: 120,
          height: 90
        })
      )
    }
  )
}
