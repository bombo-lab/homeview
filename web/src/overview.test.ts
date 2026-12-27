import { describe, expect, it } from 'vitest'
import { buildOverview, grafanaUrl } from './overview'
import { container, mapping, port, sampleTopology } from './testData'

describe('buildOverview', () => {
  const overview = buildOverview(sampleTopology())

  it('터널과 프록시는 앞단, 여러 서비스와 만나는 컨테이너는 공용, 나머지는 서비스로 나눈다', () => {
    expect(Object.fromEntries(overview.groups.map((group) => [group.label, group.role]))).toEqual({
      edge: 'edge',
      web: 'service',
      worker: 'service',
      db: 'shared',
    })
  })

  it('앞단은 터널, 프록시 순서이고 서비스에는 도메인이 붙는다', () => {
    const group = (label: string) => overview.groups.find((item) => item.label === label)
    expect(group('edge')?.containers.map((item) => item.label)).toEqual(['sample-tunnel', 'sample-nginx'])
    expect(group('web')?.domains).toEqual(['web.example.com'])
  })

  it('요청 경로를 터널 → 프록시 → 서비스로 잇는다', () => {
    expect(overview.routes).toEqual([
      { source: 'container:sample-tunnel', target: 'container:sample-nginx' },
      { source: 'container:sample-nginx', target: 'container:sample-web' },
    ])
  })

  it('밖에서 접속할 수 있는 포트만 들어오는 길로 잇고, 같은 포트의 IPv4와 IPv6는 하나로 합친다', () => {
    expect(overview.entryLinks).toEqual([
      { entry: 'INTERNET', target: 'container:sample-tunnel', label: '' },
      { entry: 'TAILNET', target: 'container:sample-web', label: ':3001 sample-web' },
      { entry: 'PUBLIC', target: 'host', label: ':22 SSH' },
    ])
  })

  it('포트 표는 공개 범위가 넓은 순서이고, 도메인을 거치지 않는 길을 표시한다', () => {
    expect(overview.ports.map((row) => [row.exposure, row.port, row.note])).toEqual([
      ['PUBLIC', 22, null],
      ['TAILNET', 3001, '도메인을 거치지 않고 바로 열림'],
      ['TAILNET', 41641, null],
      ['LOCALHOST', 5432, null],
    ])
    expect(overview.ports[0].addresses).toEqual(['0.0.0.0', '::'])
  })

  it('소유자를 모르는 포트는 미확인으로 표시한다', () => {
    const topology = sampleTopology()
    topology.nodes.push(port('127.0.0.1', 40229, 'LOCALHOST', null))
    expect(buildOverview(topology).ports.find((row) => row.port === 40229)?.target).toBe('미확인 프로그램')
  })

  it('망마다 들어 있는 컨테이너를 모은다', () => {
    const row = overview.networks.find((item) => item.network.label === 'svc_web')
    expect(row?.members).toEqual(['sample-db', 'sample-nginx', 'sample-web'])
  })
})

describe('grafanaUrl', () => {
  it('Grafana에 연결된 Tailscale 포트로 주소를 만든다', () => {
    const topology = sampleTopology()
    topology.nodes.push(container('sample-grafana', null, 'grafana/grafana:latest'), port('100.64.0.10', 3000, 'TAILNET', null))
    topology.edges.push(mapping('port:tcp:100.64.0.10:3000', 'sample-grafana', 'TAILNET'))
    expect(grafanaUrl(topology)).toBe('http://100.64.0.10:3000')
  })

  it('Grafana가 없으면 null이다', () => {
    expect(grafanaUrl(sampleTopology())).toBeNull()
  })
})
