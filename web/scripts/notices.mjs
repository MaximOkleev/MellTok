import { readFileSync } from 'node:fs'

const read = path => readFileSync(new URL('../' + path, import.meta.url), 'utf8').trim()

export function notices() {
  const sections = [read('public/licenses/RIGHTS.txt'), 'Лицензии сторонних компонентов сайта']
  for (const name of ['react', 'react-dom', 'scheduler', 'lucide-react', '@fontsource-variable/manrope']) {
    const dir = 'node_modules/' + name
    const { version } = JSON.parse(read(dir + '/package.json'))
    let text = read(dir + '/LICENSE')
    if (name === '@fontsource-variable/manrope') {
      // WOFF2 name ID 0 in all six shipped subsets. Keep the package notice as well.
      text = 'Copyright 2019 The Manrope Project Authors (https://github.com/sharanda/manrope)\n' + text
    }
    sections.push(name + ' ' + version + '\n' + text)
  }
  for (const file of ['feather/MIT.txt', 'apple-buttons/LICENSE', 'liquid-glass/LICENSE',
    'liquid-glass/NOTICE', 'liquid-glass/licenses/Apache-2.0.txt']) {
    sections.push(file + '\n' + read('public/licenses/' + file))
  }
  return sections.join('\n\n' + '='.repeat(60) + '\n\n') + '\n'
}
