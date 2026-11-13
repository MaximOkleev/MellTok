export const playbackRates = [0.5, 0.75, 1, 1.25, 1.5, 2]
export type PlayerSettings = { volume: number; muted: boolean; rate: number }
export const defaultPlayerSettings: PlayerSettings = { volume: 1, muted: false, rate: 1 }

export function readPlayerSettings(storage: Pick<Storage, 'getItem'>): PlayerSettings {
  try {
    const value = JSON.parse(storage.getItem('melltok_player_settings') || '{}')
    return {
      volume: typeof value.volume === 'number' && Number.isFinite(value.volume) && value.volume >= 0 && value.volume <= 1 ? value.volume : 1,
      muted: value.muted === true,
      rate: playbackRates.includes(value.rate) ? value.rate : 1
    }
  } catch { return { ...defaultPlayerSettings } }
}

export function savePlayerSettings(storage: Pick<Storage, 'setItem'>, settings: PlayerSettings): void {
  try { storage.setItem('melltok_player_settings', JSON.stringify(settings)) } catch { /* Playback works without storage. */ }
}
