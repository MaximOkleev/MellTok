import type { SearchCoverage, VideoPageDto } from '../api/search-api'

export function searchMetadataOnly(coverage?: SearchCoverage | null): boolean {
  return coverage === 'METADATA' || coverage === 'UNAVAILABLE'
}

export function stableSearchPage(coverage: SearchCoverage | null | undefined, page: VideoPageDto): VideoPageDto {
  if (coverage && (searchMetadataOnly(coverage) ? page.searchCoverage !== 'METADATA' : page.searchCoverage !== coverage)) {
    throw new Error('Режим поиска изменился. Обновите результаты перед загрузкой следующих видео.')
  }
  return page
}
