import {
  edgesOf,
  nodesOf,
  type ContainerNode,
  type Exposure,
  type NetworkNode,
  type PortNode,
  type ServiceNode,
  type Topology,
  type VolumeNode,
} from './topology'

/** edge: 앞단(DMZ), service: 서비스, shared: 여러 서비스가 함께 쓰는 것 (SPEC 5.2). */
export type Role = 'edge' | 'service' | 'shared'
export type EntryKey = 'INTERNET' | 'TAILNET' | 'OTHER' | 'PUBLIC'
export const HOST_TARGET = 'host'

export interface Group {
  id: string
  label: string
  role: Role
  domains: string[]
  containers: ContainerNode[]
}

/** 바깥에서 들어오는 길에서 컨테이너나 서버로 가는 요청. */
export interface EntryLink {
  entry: EntryKey
  target: string
  label: string
}

export interface ContainerLink {
  source: string
  target: string
}

export interface PortRow {
  key: string
  exposure: Exposure
  port: number
  addresses: string[]
  target: string
  note: string | null
}

export interface Overview {
  groups: Group[]
  entryLinks: EntryLink[]
  /** 앞단 안의 흐름과 도메인 경로. */
  routes: ContainerLink[]
  /** 서비스 컨테이너와 공용 컨테이너가 같은 망에 있는 관계. */
  sharedLinks: ContainerLink[]
  ports: PortRow[]
  networks: { network: NetworkNode; members: string[] }[]
  volumes: { volume: VolumeNode; users: { name: string; path: string; readOnly: boolean }[] }[]
  services: { service: ServiceNode; ports: number[] }[]
}

const EXPOSURE_ORDER: Exposure[] = ['PUBLIC', 'OTHER', 'TAILNET', 'LOCALHOST', 'INTERNAL']
const ENTRY_EXPOSURES = ['TAILNET', 'OTHER', 'PUBLIC'] as const
const TAILSCALE_UNIT = 'tailscaled.service'

const KNOWN_UNITS: Record<string, string> = {
  'ssh.service': 'SSH (서버 원격 접속)',
  'sshd.service': 'SSH (서버 원격 접속)',
  'systemd-resolved.service': '이름 찾기 (DNS)',
  'containerd.service': 'containerd (컨테이너 실행)',
  [TAILSCALE_UNIT]: 'Tailscale 자체 통신',
}

const isTunnel = (container: ContainerNode) => /(^|\/)cloudflared(:|@|$)/.test(container.attrs.image)

export function buildOverview(topology: Topology): Overview {
  const containers = nodesOf(topology, 'CONTAINER')
  const containerById = new Map(containers.map((container) => [container.id, container]))
  const domains = nodesOf(topology, 'DOMAIN')
  const proxies = new Set(domains.map((domain) => domain.attrs.proxy))
  const isProxy = (container: ContainerNode) => proxies.has(container.label)
  const attachments = edgesOf(topology, 'NETWORK_ATTACH')
  const domainRoutes = edgesOf(topology, 'DOMAIN_ROUTE')

  const networksOf = new Map<string, string[]>()
  const membersOf = new Map<string, string[]>()
  for (const { source, target } of attachments) {
    networksOf.set(source, [...(networksOf.get(source) ?? []), target])
    membersOf.set(target, [...(membersOf.get(target) ?? []), source])
  }
  const shareNetwork = (a: string, b: string) =>
    (networksOf.get(a) ?? []).some((network) => networksOf.get(b)?.includes(network))

  const groupIdOf = (container: ContainerNode) => container.parent ?? container.id
  const byGroup = new Map<string, ContainerNode[]>()
  for (const container of containers) {
    const id = groupIdOf(container)
    byGroup.set(id, [...(byGroup.get(id) ?? []), container])
  }
  const edgeGroups = new Set(
    containers.filter((container) => isTunnel(container) || isProxy(container)).map(groupIdOf),
  )

  /** 앞단이 아닌 다른 그룹과 만나는 망이 둘 이상이면 여러 서비스가 함께 쓰는 컨테이너이다. */
  const isShared = (container: ContainerNode) =>
    (networksOf.get(container.id) ?? []).filter((network) =>
      (membersOf.get(network) ?? []).some((memberId) => {
        const member = containerById.get(memberId)
        if (!member) return false
        const group = groupIdOf(member)
        return group !== groupIdOf(container) && !edgeGroups.has(group)
      }),
    ).length >= 2

  const roleOf = (id: string, members: ContainerNode[]): Role => {
    if (edgeGroups.has(id)) return 'edge'
    return members.some(isShared) ? 'shared' : 'service'
  }
  const projectLabels = new Map(nodesOf(topology, 'COMPOSE_PROJECT').map((project) => [project.id, project.label]))
  const domainLabels = new Map(domains.map((domain) => [domain.id, domain.label]))
  const rank = (container: ContainerNode) => (isTunnel(container) ? 0 : isProxy(container) ? 1 : 2)

  const groups = [...byGroup].map(([id, members]): Group => {
    const ids = new Set(members.map((member) => member.id))
    return {
      id,
      label: projectLabels.get(id) ?? members[0].label,
      role: roleOf(id, members),
      domains: [
        ...new Set(domainRoutes.filter((route) => ids.has(route.target)).map((route) => domainLabels.get(route.source)!)),
      ],
      containers: [...members].sort((a, b) => rank(a) - rank(b) || a.id.localeCompare(b.id)),
    }
  })
  groups.sort((a, b) => a.label.localeCompare(b.label))

  const roleByContainer = new Map(
    groups.flatMap((group) => group.containers.map((container) => [container.id, group.role] as const)),
  )
  const withRole = (role: Role) => containers.filter((container) => roleByContainer.get(container.id) === role)

  const tunnels = containers.filter(isTunnel)
  const proxyContainers = containers.filter(isProxy)
  const routes: ContainerLink[] = [
    ...tunnels.flatMap((tunnel) =>
      proxyContainers
        .filter((proxy) => shareNetwork(tunnel.id, proxy.id))
        .map((proxy) => ({ source: tunnel.id, target: proxy.id })),
    ),
    ...domainRoutes.flatMap((route) => {
      const proxy = proxyContainers.find((container) => container.label === route.attrs.proxy)
      return proxy ? [{ source: proxy.id, target: route.target }] : []
    }),
  ]

  const sharedContainers = withRole('shared')
  const sharedLinks = withRole('service').flatMap((service) =>
    sharedContainers
      .filter((shared) => shareNetwork(service.id, shared.id))
      .map((shared) => ({ source: service.id, target: shared.id })),
  )

  const ports = nodesOf(topology, 'LISTEN_PORT')
  const mappings = edgesOf(topology, 'PORT_MAPPING')
  const mappedTo = (port: PortNode) => {
    const mapping = mappings.find((edge) => edge.source === port.id)
    return mapping ? containerById.get(mapping.target) : undefined
  }
  const hasDomain = new Set(domainRoutes.map((route) => route.target))

  return {
    groups,
    entryLinks: [
      ...tunnels.map((tunnel): EntryLink => ({ entry: 'INTERNET', target: tunnel.id, label: '' })),
      ...entryLinks(ports, mappedTo),
    ],
    routes: uniqueBy(routes, (link) => `${link.source}>${link.target}`),
    sharedLinks,
    ports: portRows(ports, mappedTo, hasDomain),
    networks: nodesOf(topology, 'NETWORK').map((network) => ({
      network,
      members: (membersOf.get(network.id) ?? []).map((id) => containerById.get(id)?.label ?? id).sort(),
    })),
    volumes: nodesOf(topology, 'VOLUME').map((volume) => ({
      volume,
      users: edgesOf(topology, 'MOUNT')
        .filter((mount) => mount.target === volume.id)
        .map((mount) => ({
          name: containerById.get(mount.source)?.label ?? mount.source,
          path: mount.attrs.containerPath,
          readOnly: mount.attrs.readOnly,
        })),
    })),
    services: nodesOf(topology, 'HOST_SERVICE').map((service) => ({
      service,
      ports: [
        ...new Set(ports.filter((port) => port.attrs.unit === service.label && !mappedTo(port)).map((p) => p.attrs.port)),
      ].sort((a, b) => a - b),
    })),
  }
}

type MappedTo = (port: PortNode) => ContainerNode | undefined

function entryLinks(ports: PortNode[], mappedTo: MappedTo): EntryLink[] {
  const links = ENTRY_EXPOSURES.flatMap((entry) =>
    ports
      .filter((port) => port.attrs.exposure === entry && port.attrs.unit !== TAILSCALE_UNIT)
      .sort((a, b) => a.attrs.port - b.attrs.port)
      .map((port): EntryLink => {
        const container = mappedTo(port)
        return { entry, target: container?.id ?? HOST_TARGET, label: `:${port.attrs.port} ${shortOwner(port, container)}` }
      }),
  )
  return uniqueBy(links, (link) => `${link.entry}>${link.target}>${link.label}`)
}

function shortOwner(port: PortNode, container: ContainerNode | undefined): string {
  if (container) return container.label
  return ownerLabel(port).split(' (')[0]
}

function ownerLabel(port: PortNode): string {
  const { unit, owner } = port.attrs
  if (unit) return KNOWN_UNITS[unit] ?? unit
  return owner === 'UNKNOWN' ? '미확인 프로그램' : owner
}

/** 같은 포트를 IPv4와 IPv6로 함께 열면 한 줄로 합친다. */
function portRows(ports: PortNode[], mappedTo: MappedTo, hasDomain: Set<string>): PortRow[] {
  const rows = new Map<string, PortRow>()
  for (const port of ports) {
    const container = mappedTo(port)
    const target = container?.label ?? ownerLabel(port)
    const { exposure } = port.attrs
    const key = `${exposure}:${port.attrs.port}:${target}`
    const row = rows.get(key)
    if (row) {
      row.addresses.push(port.attrs.address)
      continue
    }
    const bypass = container && hasDomain.has(container.id) && exposure !== 'LOCALHOST'
    rows.set(key, {
      key,
      exposure,
      port: port.attrs.port,
      addresses: [port.attrs.address],
      target,
      note: bypass ? '도메인을 거치지 않고 바로 열림' : null,
    })
  }
  return [...rows.values()].sort(
    (a, b) => EXPOSURE_ORDER.indexOf(a.exposure) - EXPOSURE_ORDER.indexOf(b.exposure) || a.port - b.port,
  )
}

/** Grafana 컨테이너에 연결된 Tailscale 포트에서 주소를 찾는다. 공개 저장소에 IP를 쓰지 않는다. */
export function grafanaUrl(topology: Topology): string | null {
  const grafana = nodesOf(topology, 'CONTAINER').find((node) => /(^|\/)grafana(:|@|$)/.test(node.attrs.image))
  const mapping = edgesOf(topology, 'PORT_MAPPING').find(
    (edge) => edge.target === grafana?.id && edge.attrs.exposure === 'TAILNET',
  )
  const port = nodesOf(topology, 'LISTEN_PORT').find((node) => node.id === mapping?.source)
  if (!port) return null
  const address = port.attrs.address.split('%')[0]
  return `http://${address.includes(':') ? `[${address}]` : address}:${port.attrs.port}`
}

function uniqueBy<T>(items: T[], key: (item: T) => string): T[] {
  return [...new Map(items.map((item) => [key(item), item])).values()]
}
