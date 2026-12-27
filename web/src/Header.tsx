import { useEffect, useState } from 'react'
import { containerState, formatBytes, formatDuration, formatPercent, formatRatio } from './format'
import { nodesOf, type SourceStatus, type Topology } from './topology'

const SOURCES = [
  ['docker', 'Docker'],
  ['prometheus', '사용량'],
  ['host', '서버 정보'],
] as const
const STATUS: Record<SourceStatus, string> = { OK: '정상', STALE: '지연', ERROR: '오류' }

export function Header({ topology }: { topology: Topology }) {
  const host = nodesOf(topology, 'HOST')[0]
  const containers = nodesOf(topology, 'CONTAINER')
  const running = containers.filter((container) => container.status === 'RUNNING').length
  const trouble = containers.filter((container) => containerState(container).tone !== 'ok')
  const { metrics, attrs } = host ?? {}
  return (
    <header className="top">
      <h1>{host?.label ?? 'homeview'}</h1>
      <Stat name="CPU" value={formatPercent(metrics?.cpuPercent)} />
      <Stat name="메모리" value={formatRatio(metrics?.memBytes, metrics?.memLimitBytes)} detail={formatBytes(metrics?.memLimitBytes)} />
      <Stat name="디스크" value={formatRatio(attrs?.diskUsedBytes, attrs?.diskTotalBytes)} detail={formatBytes(attrs?.diskTotalBytes)} />
      <Stat name="켜진 지" value={formatDuration(attrs?.uptimeSeconds)} />
      <Stat name="컨테이너" value={topology.sources.docker.status === 'ERROR' ? '—' : `${running} / ${containers.length} 실행 중`} />
      {trouble.length > 0 && (
        <span className="badge status-ERROR">확인 필요: {trouble.map((container) => container.label).join(', ')}</span>
      )}
      <ul className="sources" aria-label="정보 수집 상태">
        {SOURCES.map(([key, name]) => {
          const source = topology.sources[key]
          return (
            <li key={key} className={`badge status-${source.status}`} title={source.message ?? undefined}>
              {name} {STATUS[source.status]}
              {source.status === 'STALE' && source.snapshotAt && ` (${age(source.snapshotAt, topology.generatedAt)} 전)`}
            </li>
          )
        })}
      </ul>
    </header>
  )
}

const age = (from: string, to: string) => formatDuration((Date.parse(to) - Date.parse(from)) / 1000)

function Stat({ name, value, detail }: { name: string; value: string; detail?: string }) {
  return (
    <span className="stat">
      <span>{name}</span> <b>{value}</b>
      {detail && value !== '—' && <span> / {detail}</span>}
    </span>
  )
}

interface FreshnessProps {
  receivedAt: number | null
  failed: boolean
  onRefresh: () => void
}

/** 1초마다 바뀌는 부분만 따로 그린다. */
export function Freshness({ receivedAt, failed, onRefresh }: FreshnessProps) {
  const [now, setNow] = useState(() => Date.now())
  useEffect(() => {
    const timer = window.setInterval(() => setNow(Date.now()), 1000)
    return () => window.clearInterval(timer)
  }, [])
  const elapsed = receivedAt === null ? null : formatDuration((now - receivedAt) / 1000)
  if (failed) {
    return (
      <div className="banner" role="alert">
        <span>연결 끊김{elapsed && ` · ${elapsed} 전 데이터`}. 로그인이 만료됐을 수 있습니다.</span>
        <button type="button" onClick={() => window.location.reload()}>
          페이지 다시 열기
        </button>
      </div>
    )
  }
  return (
    <div className="fresh">
      <span>{elapsed === null ? '불러오는 중' : `${elapsed} 전 갱신`}</span>
      <button type="button" onClick={onRefresh}>
        새로고침
      </button>
    </div>
  )
}
