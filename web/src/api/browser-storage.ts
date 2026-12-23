const legacyPrefix = 'tgfeed_'
const currentPrefix = 'melltok_'

export function migrateBrowserStorage(storage: Storage): void {
  storage.removeItem('tgfeed_auth')
  storage.removeItem('melltok_auth')
  const keys: string[] = []
  for (let index = 0; index < storage.length; index++) {
    const key = storage.key(index)
    if (key) keys.push(key)
  }
  for (const key of keys) {
    if (!key.startsWith(legacyPrefix)) continue
    const suffix = key.slice(legacyPrefix.length)
    if (!['auto_next', 'player_settings'].includes(suffix) && !/^progress_queue:v2:[1-9][0-9]*$/.test(suffix)) continue
    const value = storage.getItem(key)
    if (value === null) continue
    const target = currentPrefix + suffix
    if (storage.getItem(target) === null) storage.setItem(target, value)
    storage.removeItem(key)
  }
}
