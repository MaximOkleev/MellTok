import { defineConfig } from 'vite'
import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import react from '@vitejs/plugin-react'
import { notices, noticesPage } from './scripts/notices.mjs'

const fileName = 'licenses/notices.txt'
const pageName = 'licenses/notices.html'

export default defineConfig({
  plugins: [react(), {
    name: 'melltok-notices',
    configureServer(server) {
      server.middlewares.use('/' + fileName, (_req, res) => {
        res.setHeader('Content-Type', 'text/plain; charset=utf-8')
        res.end(notices())
      })
      server.middlewares.use('/' + pageName, (_req, res) => {
        res.setHeader('Content-Type', 'text/html; charset=utf-8')
        res.end(noticesPage())
      })
    },
    generateBundle() {
      this.emitFile({ type: 'asset', fileName, source: notices() })
      this.emitFile({ type: 'asset', fileName: pageName, source: noticesPage() })
    },
    writeBundle({ dir }) {
      if (!dir) throw new Error('Missing build directory')
      const read = (file: string) => readFileSync(resolve(dir, file), 'utf8').replace(/\r\n/g, '\n')
      const shipped = read(fileName)
      for (const pkg of JSON.parse(read('licenses/bundle.json'))) {
        // qrcode-generator 2.0.4's npm tarball omits LICENSE. The upstream MIT
        // text is carried explicitly; all other dependencies still require package notices.
        const text = pkg.text || (pkg.name === 'qrcode-generator' && pkg.version === '2.0.4' &&
          pkg.identifier === 'MIT' ? read('licenses/qrcode-generator-MIT.txt') : '')
        if (!text.trim() || !shipped.includes(pkg.name + ' ' + pkg.version) ||
            !shipped.includes(text.replace(/\r\n/g, '\n').trim())) {
          throw new Error('Missing third-party notice for ' + pkg.name)
        }
      }
    }
  }],
  // Keep even the small font subsets as same-origin files under font-src 'self'.
  build: { assetsInlineLimit: 0, license: { fileName: 'licenses/bundle.json' } },
  server: {
    host: '127.0.0.1',
    port: 5173,
    proxy: {
      '/api': { target: 'http://localhost:8080', changeOrigin: true }
    }
  }
})
