import { useEffect, type ReactNode } from 'react'
import { containerState, EMPTY, EXPOSURE_LABELS, formatBytes, formatPercent } from './format'
import { grafanaUrl } from './overview'
import { edgesOf, nodesOf, type ContainerNode, type Topology } from './topology'

interface Props {
  topology: Topology
  container: ContainerNode
  onClose: () => void
}

export function DetailPanel({ topology, container, onClose }: Props) {
  useEffect(() => {
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key === 'Escape') onClose()
    }
    window.addEventListener('keydown', onKeyDown)
    return () => window.removeEventListener('keydown', onKeyDown)
  }, [onClose])

  const project = nodesOf(topology, 'COMPOSE_PROJECT').find((node) => node.id === container.parent)
  const networks = edgesOf(topology, 'NETWORK_ATTACH').filter((edge) => edge.source === container.id)
  const mounts = edgesOf(topology, 'MOUNT').filter((edge) => edge.source === container.id)
  const domains = edgesOf(topology, 'DOMAIN_ROUTE').filter((edge) => edge.target === container.id)
  const labels = new Map(topology.nodes.map((node) => [node.id, node.label]))
  const { attrs, metrics } = container
  const grafana = grafanaUrl(topology)

  return (
    <aside className="detail" aria-label={`${container.label} 상세 정보`}>
      <header>
        <h2>{container.label}</h2>
        <button type="button" onClick={onClose}>
          닫기
        </button>
      </header>
      <dl>
        <Row name="상태">{containerState(container).label}</Row>
        <Row name="시작">{attrs.startedAt ? new Date(attrs.startedAt).toLocaleString('ko-KR') : EMPTY}</Row>
        <Row name="CPU">{formatPercent(metrics?.cpuPercent)}</Row>
        <Row name="메모리">
          {formatBytes(metrics?.memBytes)}
          {metrics?.memLimitBytes ? ` / 최대 ${formatBytes(metrics.memLimitBytes)}` : ''}
        </Row>
        <Row name="이미지">{attrs.image}</Row>
        <Row name="compose 파일">{project?.attrs.configFiles ?? EMPTY}</Row>
      </dl>
      {domains.length > 0 && (
        <Section title="도메인">
          {domains.map((edge) => (
            <li key={edge.id}>
              {labels.get(edge.source)}
              <small>
                {edge.attrs.proxy} → {edge.attrs.upstream}
              </small>
            </li>
          ))}
        </Section>
      )}
      <Section title="망">
        {networks.map((edge) => (
          <li key={edge.id}>
            {labels.get(edge.target)}
            <small>{edge.attrs.ip || 'IP 없음'}</small>
          </li>
        ))}
      </Section>
      <Section title="포트">
        {attrs.ports.map((port) => (
          <li key={`${port.hostIp}:${port.hostPort}:${port.containerPort}/${port.proto}`}>
            {port.containerPort}/{port.proto}
            <small>
              {EXPOSURE_LABELS[port.exposure]}
              {port.hostPort ? ` · ${port.hostIp}:${port.hostPort}` : ''}
            </small>
          </li>
        ))}
      </Section>
      <Section title="저장 위치">
        {mounts.map((edge) => (
          <li key={edge.id}>
            {labels.get(edge.target)}
            <small>
              컨테이너 안 {edge.attrs.containerPath}
              {edge.attrs.readOnly ? ' · 읽기 전용' : ''}
            </small>
          </li>
        ))}
      </Section>
      {grafana && (
        <a href={grafana} target="_blank" rel="noreferrer">
          Grafana에서 추이 보기 (Tailscale 필요)
        </a>
      )}
    </aside>
  )
}

function Row({ name, children }: { name: string; children: ReactNode }) {
  return (
    <div>
      <dt>{name}</dt>
      <dd>{children}</dd>
    </div>
  )
}

function Section({ title, children }: { title: string; children: ReactNode[] }) {
  return (
    <section>
      <h3>{title}</h3>
      {children.length > 0 ? <ul>{children}</ul> : <p>없음</p>}
    </section>
  )
}
