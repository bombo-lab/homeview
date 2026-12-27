import type { ContainerNode, Exposure, Topology, TopologyEdge, TopologyNode } from './topology'

/** 가짜 구성: 앞단(edge), 서비스 두 개(web, worker), 공용 DB(db). */
const base = { parent: null, status: null, metrics: null }

export function container(name: string, project: string | null, image = `${name}:1`): ContainerNode {
  return {
    id: `container:${name}`,
    kind: 'CONTAINER',
    parent: project && `compose:${project}`,
    label: name,
    status: 'RUNNING',
    attrs: { image, health: 'healthy', startedAt: '2026-11-06T10:00:00Z', ports: [] },
    metrics: { cpuPercent: 0.4, memBytes: 128 * 1024 ** 2, memLimitBytes: 512 * 1024 ** 2 },
  }
}

const project = (name: string): TopologyNode => ({
  ...base,
  id: `compose:${name}`,
  kind: 'COMPOSE_PROJECT',
  label: name,
  attrs: { configFiles: `/srv/${name}/compose.yml`, running: 1, total: 1 },
})

const network = (name: string): TopologyNode => ({
  ...base,
  id: `network:${name}`,
  kind: 'NETWORK',
  label: name,
  attrs: { driver: 'bridge', subnet: '10.218.0.0/24' },
})

export function port(address: string, number: number, exposure: Exposure, unit: string | null): TopologyNode {
  return {
    ...base,
    id: `port:tcp:${address}:${number}`,
    kind: 'LISTEN_PORT',
    label: `:${number}`,
    attrs: { proto: 'tcp', address, port: number, owner: unit ? 'sample' : 'UNKNOWN', pid: 1, unit, exposure },
  }
}

const attach = (name: string, to: string): TopologyEdge => ({
  id: `NETWORK_ATTACH:${name}->${to}`,
  kind: 'NETWORK_ATTACH',
  source: `container:${name}`,
  target: `network:${to}`,
  attrs: { ip: '10.218.0.2', aliases: [] },
})

export const mapping = (portId: string, name: string, exposure: Exposure): TopologyEdge => ({
  id: `PORT_MAPPING:${portId}->${name}`,
  kind: 'PORT_MAPPING',
  source: portId,
  target: `container:${name}`,
  attrs: { containerPort: 8080, exposure },
})

export function sampleTopology(): Topology {
  return {
    generatedAt: '2026-11-06T19:00:00+09:00',
    sources: { docker: { status: 'OK' }, prometheus: { status: 'OK' }, host: { status: 'OK' } },
    nodes: [
      {
        ...base,
        id: 'host:sample-server',
        kind: 'HOST',
        label: 'sample-server',
        attrs: { uptimeSeconds: 90_000, diskUsedBytes: 40, diskTotalBytes: 100 },
        metrics: { cpuPercent: 7.5, memBytes: 6, memLimitBytes: 16 },
      },
      ...['edge', 'web', 'worker', 'db'].map(project),
      container('sample-nginx', 'edge', 'nginx:1'),
      container('sample-tunnel', 'edge', 'cloudflare/cloudflared:1'),
      container('sample-web', 'web'),
      container('sample-worker', 'worker'),
      container('sample-db', 'db'),
      ...['tunnel', 'svc_web', 'svc_worker'].map(network),
      {
        ...base,
        id: 'domain:web.example.com',
        kind: 'DOMAIN',
        label: 'web.example.com',
        attrs: { proxy: 'sample-nginx', upstream: 'sample-web:8080' },
      },
      {
        ...base,
        id: 'service:ssh.service',
        kind: 'HOST_SERVICE',
        label: 'ssh.service',
        attrs: { active: 'active', sub: 'running', description: 'SSH server' },
      },
      port('0.0.0.0', 22, 'PUBLIC', 'ssh.service'),
      port('::', 22, 'PUBLIC', 'ssh.service'),
      port('100.64.0.10', 3001, 'TAILNET', 'docker.service'),
      port('100.64.0.10', 41641, 'TAILNET', 'tailscaled.service'),
      port('127.0.0.1', 5432, 'LOCALHOST', 'docker.service'),
    ],
    edges: [
      attach('sample-tunnel', 'tunnel'),
      attach('sample-nginx', 'tunnel'),
      attach('sample-nginx', 'svc_web'),
      attach('sample-web', 'svc_web'),
      attach('sample-db', 'svc_web'),
      attach('sample-worker', 'svc_worker'),
      attach('sample-db', 'svc_worker'),
      mapping('port:tcp:100.64.0.10:3001', 'sample-web', 'TAILNET'),
      mapping('port:tcp:127.0.0.1:5432', 'sample-db', 'LOCALHOST'),
      {
        id: 'DOMAIN_ROUTE:web',
        kind: 'DOMAIN_ROUTE',
        source: 'domain:web.example.com',
        target: 'container:sample-web',
        attrs: { proxy: 'sample-nginx', upstream: 'sample-web:8080' },
      },
    ],
  }
}
