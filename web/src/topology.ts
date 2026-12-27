/** GET /api/topology 응답 (SPEC 4절). */
export type SourceStatus = 'OK' | 'STALE' | 'ERROR'
export type Exposure = 'PUBLIC' | 'TAILNET' | 'LOCALHOST' | 'INTERNAL' | 'OTHER'

export interface SourceState {
  status: SourceStatus
  snapshotAt?: string | null
  message?: string | null
}

export interface ContainerPort {
  containerPort: number
  proto: string
  hostIp: string | null
  hostPort: number | null
  exposure: Exposure
}

interface BaseNode {
  id: string
  parent: string | null
  label: string
  status: string | null
  metrics: Metrics | null
}

export interface Metrics {
  cpuPercent: number | null
  memBytes: number | null
  memLimitBytes: number | null
}

export interface HostNode extends BaseNode {
  kind: 'HOST'
  attrs: { uptimeSeconds: number | null; diskUsedBytes: number | null; diskTotalBytes: number | null }
}
export interface ProjectNode extends BaseNode {
  kind: 'COMPOSE_PROJECT'
  attrs: { configFiles: string | null; running: number; total: number }
}
export interface ContainerNode extends BaseNode {
  kind: 'CONTAINER'
  attrs: { image: string; health: string | null; startedAt: string | null; ports: ContainerPort[] }
}
export interface NetworkNode extends BaseNode {
  kind: 'NETWORK'
  attrs: { driver: string | null; subnet: string | null }
}
export interface VolumeNode extends BaseNode {
  kind: 'VOLUME'
  attrs: { type: 'named' | 'bind'; source: string }
}
export interface ServiceNode extends BaseNode {
  kind: 'HOST_SERVICE'
  attrs: { active: string; sub: string; description: string | null }
}
export interface PortNode extends BaseNode {
  kind: 'LISTEN_PORT'
  attrs: {
    proto: string
    address: string
    port: number
    owner: string
    pid: number | null
    unit: string | null
    exposure: Exposure
  }
}
export interface DomainNode extends BaseNode {
  kind: 'DOMAIN'
  attrs: { proxy: string; upstream: string }
}

export type TopologyNode =
  | HostNode
  | ProjectNode
  | ContainerNode
  | NetworkNode
  | VolumeNode
  | ServiceNode
  | PortNode
  | DomainNode

interface BaseEdge {
  id: string
  source: string
  target: string
}
export type TopologyEdge =
  | (BaseEdge & { kind: 'NETWORK_ATTACH'; attrs: { ip: string | null; aliases: string[] } })
  | (BaseEdge & { kind: 'MOUNT'; attrs: { containerPath: string; readOnly: boolean } })
  | (BaseEdge & { kind: 'PORT_MAPPING'; attrs: { containerPort: number; exposure: Exposure } })
  | (BaseEdge & { kind: 'PORT_OWNER'; attrs: Record<string, never> })
  | (BaseEdge & { kind: 'DOMAIN_ROUTE'; attrs: { upstream: string; proxy: string } })

export interface Topology {
  generatedAt: string
  sources: { docker: SourceState; prometheus: SourceState; host: SourceState }
  nodes: TopologyNode[]
  edges: TopologyEdge[]
}

export function nodesOf<K extends TopologyNode['kind']>(topology: Topology, kind: K) {
  return topology.nodes.filter((node): node is Extract<TopologyNode, { kind: K }> => node.kind === kind)
}

export function edgesOf<K extends TopologyEdge['kind']>(topology: Topology, kind: K) {
  return topology.edges.filter((edge): edge is Extract<TopologyEdge, { kind: K }> => edge.kind === kind)
}
