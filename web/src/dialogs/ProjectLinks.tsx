import { ArrowUpRight, BookOpen, Github, MessageCircle, MessageSquarePlus, Send, Video } from 'lucide-react'

const links = [
  { title: 'Telegram-канал', description: 'Новости, обновления и анонсы', url: 'https://t.me/MellTokMellTok', icon: Send },
  { title: 'Предложка', description: 'Предложить видео со ссылкой на источник', url: 'https://t.me/MelltokMelltoktalk', icon: MessageSquarePlus },
  { title: 'Обратная связь', description: 'Вопросы, отзывы и сообщения об ошибках', url: 'https://t.me/MellTokMellTokFeedback', icon: MessageCircle },
  { title: 'TikTok', description: 'Ролики MellTok', url: 'https://www.tiktok.com/@sloppy4249', icon: Video },
  { title: 'GitHub', description: 'Исходный код и развитие проекта', url: 'https://github.com/MellTok/MellTok', icon: Github },
  { title: 'Инструкция', description: 'Регистрация и установка приложения', url: 'https://github.com/MellTok/MellTok/blob/main/docs/cloud-user-guide.md', icon: BookOpen },
] as const

export function ProjectLinks() {
  return <>
    <p>Официальные ссылки проекта. Общайтесь с нами, следите за обновлениями и предлагайте идеи.</p>
    <nav className="project-links" aria-label="Полезные ссылки MellTok">
      {links.map(({title, description, url, icon: Icon}) =>
        <a key={url} href={url} target="_blank" rel="noopener noreferrer">
          <Icon aria-hidden="true"/>
          <span><strong>{title}</strong><small>{description}</small></span>
          <ArrowUpRight aria-hidden="true"/>
        </a>
      )}
    </nav>
  </>
}

export function ProjectHelpLink() {
  return <a className="project-help-link" href={links[0].url} target="_blank" rel="noopener noreferrer">
    <Send aria-hidden="true"/> Новости и помощь в Telegram <ArrowUpRight aria-hidden="true"/>
  </a>
}
