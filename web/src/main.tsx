import { currentAccount } from './api/auth-api'
import { loadAccessMode } from './api/access-mode'
import { saveAuth } from './api/session'
import { createRoot } from 'react-dom/client'
import '@fontsource-variable/manrope/index.css'
import './style.css'
import { migrateBrowserStorage } from './api/browser-storage'
import { AppearanceProvider } from './ui/Appearance'
import { App } from './App'

try { migrateBrowserStorage(window.localStorage) } catch { /* Storage may be unavailable. */ }

async function start() {
  const mode = loadAccessMode()
  try {
    saveAuth(await currentAccount())
  } catch {
    // A missing session or an offline start must not block guest playback.
    saveAuth(null)
  }
  await mode
  createRoot(document.getElementById('root')!).render(<AppearanceProvider><App /></AppearanceProvider>)
}

void start()

if (import.meta.env.PROD && window.isSecureContext && 'serviceWorker' in navigator) {
  void navigator.serviceWorker.register('/sw.js').catch(()=>console.warn('MellTok: service worker unavailable'))
}
