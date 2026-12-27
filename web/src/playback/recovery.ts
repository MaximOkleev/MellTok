// One retry budget per active slot. A metadata event is not evidence that the
// next range can be fetched, so it must not reset the budget.
const delays = [500, 1500, 3000]
const stallMs = 8000

export function retryMedia(node: HTMLVideoElement | null) {
  node?.dispatchEvent(new Event('melltok:retry'))
}

export function attachRecovery(
  node: HTMLVideoElement,
  blocked: () => boolean,
  unavailable: (failed: boolean) => void
) {
  let attempts = 0
  let timer: number | undefined
  // null means no metadata has ever arrived. The first successful load still
  // needs the normal deep-link or saved-progress seek, even after a retry.
  let lastTime: number | null = null
  let restoreAt: number | null = null
  let intended = !node.paused
  let interrupted = false
  let exhausted = false
  let background = false

  function cancel() {
    window.clearTimeout(timer)
    timer = undefined
  }
  function remember() {
    if (restoreAt === null && node.readyState >= 1 && Number.isFinite(node.currentTime)) {
      lastTime = node.currentTime
    }
  }
  function resume() {
    if (intended && !document.hidden && !blocked() && !node.ended && node.paused) {
      void node.play().catch(() => { /* Media events handle failures; autoplay can be denied. */ })
    }
  }
  function reload() {
    cancel()
    if (document.hidden || !navigator.onLine) return
    interrupted = false
    remember()
    restoreAt = lastTime
    node.load()
    resume()
    watchStall()
  }
  function fail() {
    cancel()
    exhausted = true
    unavailable(true)
  }
  function schedule() {
    if (exhausted || timer !== undefined || !navigator.onLine || document.hidden) return
    if (attempts >= delays.length) return fail()
    timer = window.setTimeout(() => {
      timer = undefined
      if (document.hidden || !navigator.onLine) return
      attempts++
      reload()
    }, delays[attempts])
  }
  function interrupt() {
    if (!interrupted) cancel()
    interrupted = true
    schedule()
  }
  function error() {
    // A media element without metadata may report an unreachable source as
    // SRC_NOT_SUPPORTED (4) instead of NETWORK (2).
    if (node.error?.code === 3 || node.error?.code === 1) return fail()
    interrupt()
  }
  function watchStall() {
    if (timer !== undefined || !intended || node.paused || document.hidden || !navigator.onLine ||
        node.readyState >= 3 || exhausted || interrupted) return
    const position = node.currentTime
    timer = window.setTimeout(() => {
      timer = undefined
      if (node.readyState >= 3 || !intended || node.ended || node.paused) return
      if (node.currentTime === position) interrupt()
      else watchStall()
    }, stallMs)
  }
  function play() {
    intended = true
    watchStall()
  }
  function pause() {
    // Resource reset, a network failure and hiding a tab can all pause the
    // decoder. Only an ordinary pause cancels the user's playback intent.
    if (document.hidden || node.error || !node.paused) return
    intended = false
    if (!interrupted) cancel()
  }
  function ready() {
    if (node.error || node.readyState < 3) return
    cancel()
    interrupted = false
    if (exhausted) {
      exhausted = false
      unavailable(false)
    }
  }
  function offline() {
    cancel()
    remember()
  }
  function reconnect() {
    if (exhausted || document.hidden) return
    if (interrupted || node.error) interrupt()
    else watchStall()
  }
  function visibility() {
    if (document.hidden) {
      cancel()
      background = !node.paused && !node.ended
      if (background) node.pause()
    } else {
      if (background && !interrupted && !node.error) resume()
      background = false
      reconnect()
    }
  }
  function retry() {
    if (!navigator.onLine || document.hidden) return
    unavailable(false)
    attempts = 0
    exhausted = false
    intended = true
    reload()
  }
  const handlers = {
    play, pause, error, playing: ready, canplay: ready, waiting: watchStall, stalled: watchStall,
    seeking: remember, timeupdate: remember, 'melltok:retry': retry
  }
  for (const [name, handler] of Object.entries(handlers)) node.addEventListener(name, handler)
  document.addEventListener('visibilitychange', visibility)
  window.addEventListener('offline', offline)
  window.addEventListener('online', reconnect)

  return {
    restore() {
      if (restoreAt === null) return false
      const end = Number.isFinite(node.duration) ? Math.max(0, node.duration - 0.1) : Infinity
      if (restoreAt > 0) node.currentTime = Math.min(restoreAt, end)
      restoreAt = null
      return true
    },
    dispose() {
      cancel()
      for (const [name, handler] of Object.entries(handlers)) node.removeEventListener(name, handler)
      document.removeEventListener('visibilitychange', visibility)
      window.removeEventListener('offline', offline)
      window.removeEventListener('online', reconnect)
    }
  }
}
