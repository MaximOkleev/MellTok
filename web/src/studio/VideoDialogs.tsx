import { Dialog } from '../dialogs/Dialog'
import { AppleButton } from '../ui/Appearance'
import { type AuthResponse as Auth } from '../api/auth-api'
import { type DialogMode } from '../app/types'
import { caption, mediaUrl } from '../site/video'
import { quickCategories } from './categories'
import { type StudioModel } from './useStudio'

type Props = {
  studio: StudioModel
  dialog: DialogMode | null
  auth: Auth | null
  busy: boolean
  error: string
  message: string
  closeDialog: () => void
  studioOpen: boolean
}

export function VideoDialogs({ studio, dialog, auth, busy, error, message, closeDialog, studioOpen }: Props) {
  const { adminPreview, setAdminPreview } = studio
  const { editCaption, setEditCaption, editCategory, setEditCategory, editTags, setEditTags, saveVideoMeta } = studio.edit

  return (
    <>
      {dialog==='edit' && auth?.role==='ADMIN' && <Dialog title="Редактировать видео" close={closeDialog}>
        <label>Подпись<textarea value={editCaption} onChange={e=>setEditCaption(e.target.value)}/></label>
        <label>Категория<select value={editCategory} onChange={e=>setEditCategory(e.target.value)}><option value="">Без категории</option>{quickCategories.map(c=><option key={c}>{c}</option>)}</select></label>
        <label>Теги<input value={editTags} onChange={e=>setEditTags(e.target.value)}/></label>
        <p role="status">{error || message}</p>
        <AppleButton className="hot" disabled={busy} onClick={()=>void saveVideoMeta()}>Сохранить</AppleButton>
      </Dialog>}
      {studioOpen && auth?.role==='ADMIN' && adminPreview && <Dialog title="Просмотр видео" close={()=>setAdminPreview(null)}>
        <video className="studio-video" src={mediaUrl(adminPreview.url)} controls playsInline autoPlay/>
        <p>{caption(adminPreview)}</p>
      </Dialog>}
    </>
  )
}
