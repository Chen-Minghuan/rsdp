import { nextTick, ref } from 'vue'
import { expect, it } from 'vitest'
import { useEntryPositioning } from './useEntryPositioning'

it('办公家具可选职级，切换品类时清除职级并保留通用风格', async () => {
  const form = ref({ categoryCode: 'OF', positioningLabel: 'ST' as string | null })
  const { styleOptions, gradeOptions, positioningOptions } = useEntryPositioning(form)
  gradeOptions.value = [{ dictCode: 'ST', dictName: '职员级' }]
  styleOptions.value = [{ dictCode: 'MC', dictName: '中古风' }]
  expect(positioningOptions.value.map(item => item.dictCode)).toEqual(['ST', 'MC'])
  form.value.categoryCode = 'FS'
  await nextTick()
  expect(form.value.positioningLabel).toBeNull()
  expect(positioningOptions.value).toEqual(styleOptions.value)
  form.value.positioningLabel = 'MC'
  form.value.categoryCode = 'OF'
  await nextTick()
  expect(form.value.positioningLabel).toBe('MC')
})
