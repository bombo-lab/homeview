import type { ContainerNode, Exposure } from './topology'

export const EMPTY = '—'
/** docker와 df가 쓰는 1024 단위이다. compose의 512m이 512MB로 보인다. */
const MB = 1024 ** 2
const GB = 1024 ** 3

export function formatPercent(value: number | null | undefined): string {
  if (value == null) return EMPTY
  return `${value.toFixed(value < 10 ? 1 : 0)}%`
}

export function formatRatio(used: number | null | undefined, total: number | null | undefined): string {
  if (used == null || !total) return EMPTY
  return `${Math.round((used / total) * 100)}%`
}

export function formatBytes(value: number | null | undefined): string {
  if (value == null) return EMPTY
  if (value >= GB) return `${(value / GB).toFixed(1)}GB`
  if (value >= MB) return `${Math.round(value / MB)}MB`
  return `${Math.round(value / 1024)}KB`
}

export function formatDuration(seconds: number | null | undefined): string {
  if (seconds == null) return EMPTY
  if (seconds < 60) return `${Math.max(0, Math.floor(seconds))}초`
  if (seconds < 3600) return `${Math.floor(seconds / 60)}분`
  if (seconds < 86400) return `${Math.floor(seconds / 3600)}시간`
  return `${Math.floor(seconds / 86400)}일`
}

/** 폭 추정으로 자른다. SVG 글자에는 CSS 말줄임이 없다. */
export function truncate(text: string, maxChars: number): string {
  return text.length <= maxChars ? text : `${text.slice(0, maxChars - 1)}…`
}

export type Tone = 'ok' | 'warn' | 'error' | 'off'

export function containerState(container: ContainerNode): { label: string; tone: Tone } {
  if (container.status !== 'RUNNING') {
    if (container.status === 'EXITED') return { label: '중지됨', tone: 'off' }
    if (container.status === 'RESTARTING') return { label: '재시작 반복', tone: 'error' }
    return { label: container.status ?? '알 수 없음', tone: 'off' }
  }
  switch (container.attrs.health) {
    case 'healthy':
      return { label: '정상', tone: 'ok' }
    case 'starting':
      return { label: '시작 중', tone: 'warn' }
    case 'unhealthy':
      return { label: '이상', tone: 'error' }
    default:
      return { label: '실행 중', tone: 'ok' }
  }
}

export const EXPOSURE_LABELS: Record<Exposure, string> = {
  PUBLIC: '서버 제한 없음',
  OTHER: '특정 주소',
  TAILNET: 'Tailscale 기기',
  LOCALHOST: '서버 안에서만',
  INTERNAL: '컨테이너끼리만',
}
