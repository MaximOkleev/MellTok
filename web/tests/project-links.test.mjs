import test from 'node:test'
import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import ts from 'typescript'
import { createElement } from 'react'
import { renderToStaticMarkup } from 'react-dom/server'

const file = await readFile(new URL('../src/dialogs/ProjectLinks.tsx', import.meta.url), 'utf8')
const { outputText } = ts.transpileModule(file, {
  compilerOptions: { module: ts.ModuleKind.ESNext, target: ts.ScriptTarget.ES2020, jsx: ts.JsxEmit.ReactJSX }
})
const resolved = outputText.replace(/from ["'](react\/jsx-runtime|lucide-react)["']/g, (_, specifier) => 'from ' + JSON.stringify(import.meta.resolve(specifier)))
const { ProjectLinks, ProjectHelpLink } = await import('data:text/javascript;base64,' + Buffer.from(resolved).toString('base64'))

test('project links render official HTTPS destinations without referrer or opener', () => {
  const html = renderToStaticMarkup(createElement(ProjectLinks))
  const urls = [...html.matchAll(/href="([^"]+)"/g)].map(match=>match[1])
  assert.deepEqual(urls, [
    'https://t.me/MellTokMellTok',
    'https://t.me/MelltokMelltoktalk',
    'https://t.me/MellTokMellTokFeedback',
    'https://www.tiktok.com/@sloppy4249',
    'https://github.com/MellTok/MellTok',
    'https://github.com/MellTok/MellTok/blob/main/docs/cloud-user-guide.md',
  ])
  assert.equal((html.match(/target="_blank" rel="noopener noreferrer"/g)||[]).length, urls.length)
})

test('login help links to the official Telegram channel only', () => {
  const html = renderToStaticMarkup(createElement(ProjectHelpLink))
  assert.match(html, /href="https:\/\/t\.me\/MellTokMellTok" target="_blank" rel="noopener noreferrer"/)
})
