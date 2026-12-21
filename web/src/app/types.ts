import { type Filters, type FeedMode } from '../site/navigation'
import { type SearchVideosParams } from '../api/search-api'
import { type VideoDto as Video } from '../api/video-api'
import { type Dispatch, type SetStateAction } from 'react'
import { type AuthResponse as Auth } from '../api/auth-api'

export type Role = Auth['role']
export type Setter<T> = Dispatch<SetStateAction<T>>

export type DialogMode = 'login' | 'shortcuts' | 'share' | 'edit' | 'settings' | 'appearance'
export type LoginIntent = 'like' | 'favorite' | 'report' | 'hide' | 'profile' | 'section'
export type SavedPage = {
  videos: Video[]; id: number; mode: FeedMode; filters: Filters; cursor: FeedCursor | null
  scroll: number; top: number; time: number; shorts: boolean; path: string; token?: string
}

export type UndoToast = {
  id: number
  message: string
  actionLabel: string
  onUndo: () => Promise<void> | void
}

export type FeedCursor =
    | { kind: 'recommended'; sessionId: string; page: number }
    | { kind: 'latest'; page: number }
    | { kind: 'search'; filters: SearchVideosParams; page: number }
export type VideoCollectionSource = (options: { token?: string; signal: AbortSignal }) =>
    Promise<Video[] | { items: Video[]; cursor: FeedCursor | null }>
