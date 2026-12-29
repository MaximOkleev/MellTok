import { ArrowLeft } from 'lucide-react'
import { AppleButton } from '../ui/Appearance'
import { UsersTab } from './UsersTab'
import { ReportsTab } from './ReportsTab'
import { FiltersTab } from './FiltersTab'
import { EditorTab } from './EditorTab'
import { TelegramTab } from './TelegramTab'
import { AnalysisTab } from './AnalysisTab'
import { SystemTab } from './SystemTab'
import { StatisticsTab } from './StatisticsTab'
import { type StudioModel } from './useStudio'

type Props = {
  studio: StudioModel
  leaveSection: () => void
  navigate: (path: string) => void
}

export default function Studio({ studio, leaveSection, navigate }: Props) {
  const { contentTab } = studio
  return (
    <div className="studio">
      <div className="bulk-modal content-center-modal">
        <div className="studio-head">
          <a className="wordmark" href="/" onClick={e=>{e.preventDefault();navigate('/')}}><img src="/mell-192.png" alt=""/>MellTok</a>
          <span>Управление</span>
          <AppleButton className="soft" onClick={leaveSection}><ArrowLeft/>К просмотру</AppleButton>
        </div>
        <nav className="content-tabs" aria-label="Управление">
          {Object.entries({filters:'Каталог',editor:'Редактор',telegram:'Telegram',ai:'AI',stats:'Статистика',reports:'Жалобы',users:'Пользователи',system:'Система'}).map(([key,label])=>
            <button key={key} type="button" className={contentTab===key?'active':''} onClick={()=>navigate('/admin/'+key)}>{label}</button>)}
        </nav>
        {contentTab === 'users' && <UsersTab {...studio.users}/>}
        {contentTab === 'reports' && <ReportsTab {...studio.reports}/>}
        {contentTab === 'filters' && <FiltersTab {...studio.filters}/>}
        {contentTab === 'editor' && <EditorTab {...studio.editor}/>}
        {contentTab === 'telegram' && <TelegramTab {...studio.telegram}/>}
        {contentTab === 'ai' && <AnalysisTab key={studio.ai.sessionKey} {...studio.ai}/>}
        {contentTab === 'system' && <SystemTab {...studio.system}/>}
        {contentTab === 'stats' && <StatisticsTab {...studio.stats}/>}
      </div>
    </div>
  )
}
