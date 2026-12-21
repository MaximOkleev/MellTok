import { useEffect, useRef, useState } from 'react'
import { getUserErrorMessage } from '../api/errors'
import { type Setter, type UndoToast } from './types'

type Options = {
  setMessage: Setter<string>
  setError: Setter<string>
}

export function useUndo({ setMessage, setError }: Options) {
  const [undoToast, setUndoToast] = useState<UndoToast | null>(null)

  const undoToastTimerRef = useRef<number | null>(null)

  useEffect(() => () => {
    if (undoToastTimerRef.current != null) window.clearTimeout(undoToastTimerRef.current)
  }, [])

  function showUndo(message: string, onUndo: UndoToast['onUndo'], actionLabel = 'Отменить'): void {
    if (undoToastTimerRef.current != null) window.clearTimeout(undoToastTimerRef.current)
    const id = Date.now()
    setUndoToast({ id, message, actionLabel, onUndo })
    setMessage('')
    setError('')
    undoToastTimerRef.current = window.setTimeout(() => {
      setUndoToast((current) => current?.id === id ? null : current)
    }, 7000)
  }

  async function runUndo(): Promise<void> {
    const toast = undoToast
    if (!toast) return
    if (undoToastTimerRef.current != null) window.clearTimeout(undoToastTimerRef.current)
    setUndoToast(null)
    try {
      await toast.onUndo()
    } catch (err) {
      setError(getUserErrorMessage(err, 'Не удалось отменить действие'))
    }
  }

  return { undoToast, setUndoToast, showUndo, runUndo }
}
