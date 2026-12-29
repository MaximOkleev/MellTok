// A feed failure belongs to the current request, independently of transient notifications.
export type FeedLoad = { loading: boolean; error: string }
type Event = { type: 'start' | 'finish' | 'reset' } | { type: 'failure'; message: string }

export function updateFeedLoad(state: FeedLoad, event: Event): FeedLoad {
  switch (event.type) {
    case 'start': return { loading: true, error: '' }
    case 'reset': return { loading: false, error: '' }
    case 'failure': return { loading: false, error: event.message }
    case 'finish': return state.loading ? { loading: false, error: '' } : state
  }
}
