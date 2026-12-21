import { readFile } from 'node:fs/promises'
import ts from 'typescript'

// Compile standalone modules in memory. The production build type-checks all of src.
export async function moduleUrl(path, transform = source => source) {
  const source = await readFile(new URL('../src/' + path, import.meta.url), 'utf8')
  const { outputText } = ts.transpileModule(transform(source), {
    compilerOptions: { module: ts.ModuleKind.ESNext, target: ts.ScriptTarget.ES2020 }
  })
  return 'data:text/javascript;base64,' + Buffer.from(outputText).toString('base64')
}

export async function loadSource(path, transform) {
  return import(await moduleUrl(path, transform))
}
