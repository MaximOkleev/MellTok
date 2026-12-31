import { type Filters, type FeedMode } from '../site/navigation'
import { type SearchVideosParams, type SearchCoverage } from '../api/search-api'
import { type VideoDto as Video, type LibrarySection } from '../api/video-api'
import { type Dispatch, type SetStateAction } from 'react'
import { type AuthResponse as Auth } from '../api/auth-api'

export type Role = Auth['role']
export type Setter<T> = Dispatch<SetStateAction<T>>

export type DialogMode = 'login' | 'shortcuts' | 'share' | 'edit' | 'settings' | 'appearance' | 'collections' | 'collect' | 'organize' | 'interests' | 'install' | 'about'
export type LoginIntent = 'like' | 'favorite' | 'report' | 'hide' | 'profile' | 'section' | 'collect' | 'watchLater'
export type SavedPage = {
  videos: Video[]; id: number; mode: FeedMode; filters: Filters; cursor: FeedCursor | null; searchCoverage?: SearchCoverage | null
  scroll: number; top: number; time: number; shorts: boolean; path: string; sessionKey?: string
}

export type UndoToast = {
  id: number
  message: string
  actionLabel: string
  onUndo: () => Promise<void> | void
}

export type FeedCursor =
    | { kind: 'library'; section: LibrarySection; page: string }
    | { kind: 'collection'; id: number; page: number }
    | { kind: 'recommended'; sessionId: string; page: number }
    | { kind: 'latest'; page: number }
    | { kind: 'search'; filters: SearchVideosParams; page: number; coverage?: SearchCoverage | null }
export type VideoCollectionSource = (options: { sessionKey?: string; signal: AbortSignal }) =>
    Promise<Video[] | { items: Video[]; cursor: FeedCursor | null; searchCoverage?: SearchCoverage | null }>

export type CollectionSelection = { id: number; name: string; resume: boolean }
export type PendingTime = { id: number; time: number; play: boolean }
