export const interestTopics = ['Мемы', 'Игры', 'Животные', 'Музыка', 'Спорт', 'Места', 'Транспорт', 'Еда', 'Люди', 'Быт'] as const
export const quickCategories = [...interestTopics, 'Другое'] as const

export function normalizeInterests(values: string[]): string[] {
  const keys = new Set(values.map(value => value.trim().toLowerCase()))
  if (keys.has('путешествия')) keys.add('места')
  return interestTopics.map(topic => topic.toLowerCase()).filter(key => keys.has(key))
}

export const quickTags = [
  'мемы',
  'платформа',
  'общага',
  'мурино',
  'баня',
  'молочное',
  'мытищи',
  'мем-нарезка',
  'плохое качество'
]
