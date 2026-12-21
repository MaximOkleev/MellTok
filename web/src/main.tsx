import { createRoot } from 'react-dom/client'
import '@fontsource-variable/manrope/index.css'
import './style.css'
import { migrateBrowserStorage } from './api/browser-storage'
import { AppearanceProvider } from './ui/Appearance'
import { App } from './App'

try { migrateBrowserStorage(window.localStorage) } catch { /* Storage may be unavailable. */ }

createRoot(document.getElementById('root')!).render(<AppearanceProvider><App /></AppearanceProvider>)
