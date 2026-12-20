export const appearances = [
  {id:'glass', label:'Liquid Glass', hint:'Преломление света и плавное движение кнопок'},
  {id:'light', label:'Облегчённый', hint:'Матовое стекло и анимация кнопок'},
  {id:'classic', label:'Классический', hint:'Без стекла и пружинных анимаций'}
] as const
export type Appearance = typeof appearances[number]['id']
const key = 'melltok_appearance'

export function readAppearance(): Appearance {
  try {
    const saved = window.localStorage.getItem(key)
    return appearances.find(item=>item.id===saved)?.id ?? 'glass'
  } catch { return 'glass' }
}

export function saveAppearance(value: Appearance) {
  try { window.localStorage.setItem(key,value) } catch { /* The choice still applies to this page. */ }
}

export function effectiveAppearance(choice: Appearance, reduceTransparency: boolean, reduceMotion: boolean): Appearance {
  if (reduceTransparency) return 'classic'
  return reduceMotion && choice==='glass' ? 'light' : choice
}
