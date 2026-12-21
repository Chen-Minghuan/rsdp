export const kinds = [
  { label: '普通单件', value: 'single' },
  { label: '原子模块', value: 'module' },
  { label: '整套 / 预设', value: 'bundle' }
]
export const roles = ['规格图', '款式封面', '模块图', '组合图', '场景图', '尺寸图', '工厂实拍', '局部细节'].map((label, i) => ({
  label,
  value: ['variant', 'style', 'module', 'bundle', 'scene', 'dimension', 'factory', 'detail'][i]
}))
