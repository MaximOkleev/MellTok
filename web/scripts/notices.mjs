import { readFileSync } from 'node:fs'

const read = path => readFileSync(new URL('../' + path, import.meta.url), 'utf8').trim()
const separator = '\n\n' + '='.repeat(60) + '\n\n'

export function licenseEntries() {
  const author = read('public/licenses/RIGHTS.txt')
  const entries = []
  const packages = [
    ['react', 'React'], ['react-dom', 'React DOM'], ['scheduler', 'Scheduler'],
    ['lucide-react', 'Lucide'], ['@fontsource-variable/manrope', 'Manrope'],
    ['qrcode-generator', 'QR Code Generator']
  ]
  for (const [name, title] of packages) {
    const dir = 'node_modules/' + name
    const { version, license } = JSON.parse(read(dir + '/package.json'))
    let text = name === 'qrcode-generator' && version === '2.0.4'
      ? read('public/licenses/qrcode-generator-MIT.txt') : read(dir + '/LICENSE')
    if (name === '@fontsource-variable/manrope') {
      text = 'Copyright 2019 The Manrope Project Authors (https://github.com/sharanda/manrope)\n' + text
    }
    entries.push({ heading: name + ' ' + version, title, version, license, text })
  }
  for (const [file, title, license] of [
    ['feather/MIT.txt', 'Feather Icons', 'MIT'],
    ['apple-buttons/LICENSE', 'Apple Buttons', 'MIT'],
    ['liquid-glass/LICENSE', 'Liquid Glass', 'MIT'],
    ['liquid-glass/NOTICE', 'Liquid Glass · уведомление', 'NOTICE'],
    ['liquid-glass/licenses/Apache-2.0.txt', 'AndroidLiquidGlass', 'Apache-2.0']
  ]) {
    entries.push({ heading: file, title, license, text: read('public/licenses/' + file) })
  }
  return { author, entries }
}

export function notices() {
  const { author, entries } = licenseEntries()
  return [author, 'Лицензии сторонних компонентов сайта',
    ...entries.map(entry => entry.heading + '\n' + entry.text)].join(separator) + '\n'
}

export function escapeHtml(value) {
  const entities = { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }
  return String(value).replace(/[&<>"']/g, char => entities[char])
}

export function noticesPage() {
  const { author, entries } = licenseEntries()
  const cards = entries.map((entry, index) => {
    const title = escapeHtml(entry.title)
    const version = entry.version ? ' <span class="version">' + escapeHtml(entry.version) + '</span>' : ''
    return `<details class="license-card" id="license-${index + 1}">
      <summary>
        <span class="component"><strong>${title}${version}</strong><small>${escapeHtml(entry.heading)}</small></span>
        <span class="badge">${escapeHtml(entry.license || 'Лицензия')}</span>
        <span class="chevron" aria-hidden="true"></span>
      </summary>
      <div class="license-body"><pre>${escapeHtml(entry.text)}</pre></div>
    </details>`
  }).join('\n')
  return `<!doctype html>
<html lang="ru">
<head>
  <meta charset="UTF-8">
  <meta name="viewport" content="width=device-width, initial-scale=1, viewport-fit=cover">
  <meta name="color-scheme" content="dark light">
  <title>Лицензии · MellTok</title>
  <link rel="icon" href="/mell-32.png" type="image/png" sizes="32x32">
  <link rel="stylesheet" href="/licenses/notices.css">
</head>
<body>
  <a class="skip" href="#content">К содержимому</a>
  <header class="top">
    <a class="brand" href="/"><img src="/mell-192.png" width="38" height="38" alt=""><span>MellTok</span></a>
    <a class="back" href="/">← К ленте</a>
  </header>
  <main id="content">
    <section class="hero" aria-labelledby="page-title">
      <span class="eyebrow">ПРОЗРАЧНОСТЬ И АВТОРСТВО</span>
      <h1 id="page-title">Лицензии и<br class="desktop-break"> авторские права</h1>
      <p class="lead">Оригинальные материалы MellTok и уведомления о сторонних компонентах, используемых на сайте.</p>
      <div class="hero-actions">
        <a class="primary" href="/licenses/notices.txt" download="MellTok-notices.txt">Скачать TXT <span aria-hidden="true">↓</span></a>
        <a class="secondary" href="#third-party">К списку лицензий <span aria-hidden="true">↓</span></a>
      </div>
    </section>
    <section class="author panel" aria-labelledby="author-title">
      <div class="section-head">
        <div><p class="kicker">01 · Оригинальные материалы</p><h2 id="author-title">Права MellTok</h2></div>
        <span class="badge author-badge">Все права сохранены</span>
      </div>
      <pre class="rights">${escapeHtml(author)}</pre>
    </section>
    <section id="third-party" aria-labelledby="third-party-title">
      <div class="section-head outside">
        <div><p class="kicker">02 · Сторонние компоненты</p><h2 id="third-party-title">Лицензии библиотек</h2></div>
        <span class="count">${entries.length} уведомлений</span>
      </div>
      <p class="section-description">Раскройте нужную карточку, чтобы прочитать оригинальный текст лицензии или уведомления.</p>
      <div class="licenses">${cards}</div>
    </section>
    <footer><span>MellTok · Уведомления о лицензиях сайта</span><a href="/licenses/notices.txt">Оригинальный TXT ↗</a></footer>
  </main>
</body>
</html>
`
}
