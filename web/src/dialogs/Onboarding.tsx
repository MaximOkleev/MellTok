import { useMemo, useState } from 'react'
import { saveOnboardingInterests, type AuthResponse as Auth } from '../api/auth-api'
import { getUserErrorMessage } from '../api/errors'
import { type VideoDto as Video, toggleVideoLike } from '../api/video-api'
import { type Setter } from '../app/types'
import { readError, api } from '../api/request'
import { smartTitle, mediaUrl } from '../site/video'

export const onboardingInterests = ['Мемы', 'Игры', 'Животные', 'Музыка', 'Спорт', 'Еда', 'Транспорт', 'Путешествия', 'Люди', 'Места', 'Быт', 'Другое']

type Props = {
  auth: Auth | null
  videos: Video[]
  setVideos: Setter<Video[]>
  busy: boolean
  setBusy: Setter<boolean>
  setMessage: Setter<string>
  setError: Setter<string>
  setLocalDurations: Setter<Record<number, number>>
  setShowOnboarding: Setter<boolean>
  loadHome: (sessionOverride?: string | null) => Promise<void>
}

export function Onboarding({
  auth, videos, setVideos, busy, setBusy, setMessage, setError, setLocalDurations,
  setShowOnboarding, loadHome
}: Props) {
  const [onboardingStep, setOnboardingStep] = useState<'topics' | 'cards'>('topics')
  const [selectedInterests, setSelectedInterests] = useState<string[]>([])
  const [onboardingCardIndex, setOnboardingCardIndex] = useState(0)

  const onboardingCards = useMemo(() => videos.slice(0, 15), [videos])
  const onboardingVideo = onboardingCards[onboardingCardIndex] ?? null

  function toggleOnboardingInterest(interest: string): void {
    setSelectedInterests((current) =>
        current.includes(interest)
            ? current.filter((item) => item !== interest)
            : [...current, interest]
    )
  }

  async function submitOnboardingInterests(): Promise<void> {
    if (!auth?.sessionKey || selectedInterests.length < 3) return

    setBusy(true)
    setError('')
    setMessage('')

    try {
      await saveOnboardingInterests(auth.sessionKey, selectedInterests)

      setOnboardingStep('cards')
      setOnboardingCardIndex(0)
      await loadHome()
    } catch (err) {
      setError(getUserErrorMessage(err, 'Не удалось сохранить интересы'))
    } finally {
      setBusy(false)
    }
  }

  async function finishOnboarding(): Promise<void> {
    setShowOnboarding(false)
    setOnboardingStep('topics')
    setOnboardingCardIndex(0)
    if (auth?.sessionKey) await loadHome()
    setMessage('Готово. Персональная лента уже подстроилась под первые сигналы.')
  }

  async function rateOnboardingVideo(action: 'like' | 'dislike' | 'skip'): Promise<void> {
    if (!auth?.sessionKey || !onboardingVideo) {
      await finishOnboarding()
      return
    }

    setBusy(true)
    setError('')

    try {
      if (action === 'like') {
        const updated = await toggleVideoLike(onboardingVideo.id, auth.sessionKey)
        setVideos((current) => current.map((video) => video.id === updated.id ? { ...video, ...updated } : video))
      } else if (action === 'dislike') {
        const response = await api(`/api/videos/${onboardingVideo.id}/not-interested`, { method: 'POST' }, auth.sessionKey)
        if (!response.ok) throw new Error(await readError(response))
      }

      const nextIndex = onboardingCardIndex + 1
      if (nextIndex >= Math.min(15, onboardingCards.length)) {
        await finishOnboarding()
      } else {
        setOnboardingCardIndex(nextIndex)
      }
    } catch (err) {
      setError(getUserErrorMessage(err, 'Не удалось сохранить реакцию'))
    } finally {
      setBusy(false)
    }
  }

  return (
    <div className="modal-backdrop" onClick={() => setShowOnboarding(false)}>
      <div className="onboarding-modal" onClick={(event) => event.stopPropagation()}>
        {onboardingStep === 'topics' ? (
            <>
              <div className="users-modal-head">
                <div>
                  <h2>Выберите интересы</h2>
                  <p>Минимум три темы для первой персональной ленты</p>
                </div>

                <button className="btn btn-ghost" type="button" onClick={() => setShowOnboarding(false)}>
                  Позже
                </button>
              </div>

              <div className="onboarding-topic-grid">
                {onboardingInterests.map((interest) => (
                    <button
                        key={interest}
                        type="button"
                        className={selectedInterests.includes(interest) ? 'active' : ''}
                        aria-pressed={selectedInterests.includes(interest)}
                        onClick={() => toggleOnboardingInterest(interest)}
                    >
                      {interest}
                    </button>
                ))}
              </div>

              <div className="onboarding-footer">
                <span>{selectedInterests.length} / 3 выбрано</span>
                <button
                    className="btn btn-primary"
                    type="button"
                    onClick={() => void submitOnboardingInterests()}
                    disabled={busy || selectedInterests.length < 3}
                >
                  Продолжить
                </button>
              </div>
            </>
        ) : (
            <>
              <div className="users-modal-head">
                <div>
                  <h2>Быстрая настройка</h2>
                  <p>{Math.min(onboardingCardIndex + 1, onboardingCards.length)} / {Math.min(15, onboardingCards.length)} карточек</p>
                </div>

                <button className="btn btn-ghost" type="button" onClick={() => void finishOnboarding()}>
                  Готово
                </button>
              </div>

              {onboardingVideo ? (
                  <div className="onboarding-card">
                    <video
                        key={onboardingVideo.id}
                        className="onboarding-card-video"
                        src={mediaUrl(onboardingVideo.url)}
                        poster={onboardingVideo.previewUrl ? mediaUrl(onboardingVideo.previewUrl) : undefined}
                        controls
                        playsInline
                        preload="auto"
                        autoPlay
                        onLoadedMetadata={(event) => {
                          const duration = Math.round(event.currentTarget.duration || 0)
                          if (duration > 0) {
                            setLocalDurations((current) => ({ ...current, [onboardingVideo.id]: duration }))
                          }
                        }}
                        onError={() => setError('Видео в onboarding недоступно')}
                    />

                    <div className="onboarding-card-copy">
                      <strong>{smartTitle(onboardingVideo)}</strong>
                      <span>{onboardingVideo.category || 'Без категории'} · {onboardingVideo.tags || 'Без тегов'}</span>
                    </div>

                    <div className="onboarding-card-actions">
                      <button className="btn btn-secondary" type="button" onClick={() => void rateOnboardingVideo('dislike')} disabled={busy}>
                        Не нравится
                      </button>
                      <button className="btn btn-ghost" type="button" onClick={() => void rateOnboardingVideo('skip')} disabled={busy}>
                        Пропустить
                      </button>
                      <button className="btn btn-primary" type="button" onClick={() => void rateOnboardingVideo('like')} disabled={busy}>
                        Нравится
                      </button>
                    </div>
                  </div>
              ) : (
                  <div className="empty-state">
                    <img src="/mell.svg" alt="" />
                    <h2>Карточек пока нет</h2>
                    <p>Интересы уже сохранены, лента начнёт подстраиваться сразу.</p>
                    <button className="btn btn-primary" type="button" onClick={() => void finishOnboarding()}>
                      Открыть ленту
                    </button>
                  </div>
              )}
            </>
        )}
      </div>
    </div>
  )
}
