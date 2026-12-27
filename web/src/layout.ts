import { HOST_TARGET, type EntryKey, type Group, type Overview, type Role } from './overview'
import type { ContainerNode } from './topology'

export interface Box {
  x: number
  y: number
  w: number
  h: number
}
export interface CardBox extends Box {
  container: ContainerNode
}
export interface GroupBox extends Box {
  group: Group
  cards: CardBox[]
}
export interface EntryBox extends Box {
  key: EntryKey
}
export type LineTone = EntryKey | 'SHARED'
export interface Line {
  id: string
  tone: LineTone
  path: string
  label?: { text: string; x: number; y: number }
}
export interface Heading {
  text: string
  x: number
}
export interface DiagramLayout {
  width: number
  height: number
  headings: Heading[]
  entries: EntryBox[]
  groups: GroupBox[]
  host: Box | null
  lines: Line[]
}

const TOP = 36
const ENTRY_W = 170
const ENTRY_H = 62
const EDGE_W = 220
const SERVICE_W = 256
const SHARED_W = 236
const GAP = 24
const PAD = 12
const HEADER_H = 34
const DOMAIN_H = 18
const CARD_H = 44
const CARD_GAP = 8
/** 앞단은 카드 사이에 화살표가 지나간다. */
const EDGE_CARD_GAP = 30
const LANE = 26
const SLOT = 12
const LEFT_CHANNEL = 44

const bottom = (box: Box) => box.y + box.h
const middle = (box: Box) => box.y + box.h / 2

function placeColumn(groups: Group[], role: Role, x: number, w: number): GroupBox[] {
  const cardGap = role === 'edge' ? EDGE_CARD_GAP : CARD_GAP
  let y = TOP
  return groups
    .filter((group) => group.role === role)
    .map((group) => {
      const cardsTop = y + HEADER_H + group.domains.length * DOMAIN_H
      const cards = group.containers.map((container, index) => ({
        container,
        x: x + PAD,
        y: cardsTop + index * (CARD_H + cardGap),
        w: w - PAD * 2,
        h: CARD_H,
      }))
      const box = { group, cards, x, y, w, h: bottom(cards[cards.length - 1]) + PAD - y }
      y = bottom(box) + GAP
      return box
    })
}

interface Draft {
  id: string
  tone: LineTone
  from: { key: string; x: number; box: Box }
  to: { key: string; x: number; box: Box }
  column: 'edge' | 'service' | 'shared' | 'host'
  label?: string
}

/** 개괄도의 좌표를 계산한다. 순수 함수이다. 같은 입력이면 항상 같은 그림이다 (SPEC 5.3). */
export function layoutDiagram(overview: Overview): DiagramLayout {
  const { groups, entryLinks, routes, sharedLinks } = overview
  const roleOf = new Map(groups.flatMap((g) => g.containers.map((c) => [c.id, g.role] as const)))
  const edgeX = ENTRY_W + LEFT_CHANNEL

  // 통로 폭은 지나가는 선의 수로 정한다. 그래서 상자 위치보다 먼저 센다.
  const incoming = [
    ...entryLinks.filter((link) => roleOf.get(link.target) !== 'edge'),
    ...routes.filter((link) => roleOf.get(link.target) !== 'edge'),
  ]
  const toShared = incoming.filter((link) => roleOf.get(link.target) === 'shared')
  const serviceX = edgeX + EDGE_W + SLOT * (incoming.length + 3)
  const sharedX = serviceX + SERVICE_W + SLOT * (sharedLinks.length + toShared.length + 3)

  const edgeColumn = placeColumn(groups, 'edge', edgeX, EDGE_W)
  const serviceColumn = placeColumn(groups, 'service', serviceX, SERVICE_W)
  const sharedColumn = placeColumn(groups, 'shared', sharedX, SHARED_W)
  const groupBoxes = [...edgeColumn, ...serviceColumn, ...sharedColumn]
  const cardOf = new Map(groupBoxes.flatMap((g) => g.cards.map((card) => [card.container.id, { card, group: g }] as const)))

  const entries: EntryBox[] = []
  const tunnel = entryLinks.find((link) => link.entry === 'INTERNET')
  const tunnelCard = tunnel && cardOf.get(tunnel.target)?.card
  if (tunnelCard) {
    entries.push({ key: 'INTERNET', x: 0, y: middle(tunnelCard) - ENTRY_H / 2, w: ENTRY_W, h: ENTRY_H })
  }
  let entryY = Math.max(TOP - GAP, ...edgeColumn.map(bottom), ...entries.map(bottom)) + GAP + 8
  for (const key of ['TAILNET', 'OTHER', 'PUBLIC'] as const) {
    const count = entryLinks.filter((link) => link.entry === key).length
    if (count === 0) continue
    const h = Math.max(ENTRY_H, LANE * count + 12)
    entries.push({ key, x: 0, y: entryY, w: ENTRY_W, h })
    entryY += h + GAP
  }

  const lanesTop = Math.max(TOP, ...serviceColumn.map(bottom)) + 16
  const contentBottom = Math.max(lanesTop + toShared.length * SLOT, ...sharedColumn.map((box) => bottom(box) + GAP))
  const publicEntry = entries.find((entry) => entry.key === 'PUBLIC')
  const hostLinked = entryLinks.some((link) => link.target === HOST_TARGET)
  const host: Box | null = hostLinked
    ? { x: serviceX, y: Math.max(contentBottom, publicEntry?.y ?? 0), w: sharedX + SHARED_W - serviceX, h: ENTRY_H }
    : null

  const drafts: Draft[] = []
  const connect = (
    id: string,
    tone: LineTone,
    from: { key: string; right: number; box: Box },
    target: string,
    label?: string,
  ) => {
    const source = { key: from.key, x: from.right, box: from.box }
    if (target === HOST_TARGET) {
      if (host) drafts.push({ id, tone, from: source, to: { key: `in:${target}`, x: host.x, box: host }, column: 'host', label })
      return
    }
    const hit = cardOf.get(target)
    if (!hit) return
    const to = { key: `in:${target}`, x: hit.group.x, box: hit.card }
    drafts.push({ id, tone, from: source, to, column: hit.group.group.role, label })
  }

  const lines: Line[] = []
  for (const { source, target } of routes) {
    const from = cardOf.get(source)
    const to = cardOf.get(target)
    if (!from || !to) continue
    if (to.group.group.role === 'edge') {
      // 앞단 안에서는 바로 아래 카드로만 내려간다.
      const x = from.card.x + from.card.w / 2
      if (to.card.y > from.card.y) {
        lines.push({ id: `${source}>${target}`, tone: 'INTERNET', path: `M${x} ${bottom(from.card)}V${to.card.y}` })
      }
      continue
    }
    connect(`${source}>${target}`, 'INTERNET', { key: `out:${source}`, right: from.group.x + from.group.w, box: from.card }, target)
  }
  for (const link of entryLinks) {
    const entry = entries.find((box) => box.key === link.entry)
    if (!entry) continue
    connect(
      `${link.entry}>${link.target}>${link.label}`,
      link.entry,
      { key: `out:${link.entry}`, right: entry.x + entry.w, box: entry },
      link.target,
      link.label,
    )
  }
  for (const { source, target } of sharedLinks) {
    const from = cardOf.get(source)
    if (!from) continue
    connect(`${source}~${target}`, 'SHARED', { key: `out:${source}`, right: from.group.x + from.group.w, box: from.card }, target)
  }

  // 한 상자에 여러 선이 붙으면 세로로 나눈다.
  const spread = (side: 'from' | 'to') => {
    const byKey = new Map<string, Draft[]>()
    for (const draft of drafts) byKey.set(draft[side].key, [...(byKey.get(draft[side].key) ?? []), draft])
    const ys = new Map<Draft, number>()
    for (const [key, members] of byKey) {
      const step = key in ENTRY_KEYS ? LANE : Math.min(SLOT, CARD_H / members.length)
      members.forEach((draft, i) => ys.set(draft, middle(draft[side].box) + (i - (members.length - 1) / 2) * step))
    }
    return ys
  }
  const fromY = spread('from')
  const toY = spread('to')

  // 아래로 내려가는 선은 먼 곳으로 갈수록 왼쪽 칸을 쓴다. 그래야 서로 덜 겹친다.
  const isRight = (draft: Draft) => draft.tone === 'SHARED'
  const main = drafts
    .filter((draft) => !isRight(draft) && draft.column !== 'edge')
    .sort((a, b) => Number(a.tone !== 'INTERNET') - Number(b.tone !== 'INTERNET') || toY.get(b)! - toY.get(a)!)
  const right = [...drafts.filter((d) => !isRight(d) && d.column === 'shared'), ...drafts.filter(isRight)]
  const mainX = (draft: Draft) => edgeX + EDGE_W + SLOT * (main.indexOf(draft) + 1)
  const rightX = (draft: Draft) => serviceX + SERVICE_W + SLOT * (right.indexOf(draft) + 1)
  const leftX = (index: number) => ENTRY_W + 10 + (index % 3) * 8

  drafts.forEach((draft, index) => {
    const y1 = fromY.get(draft)!
    const y2 = toY.get(draft)!
    const start = `M${draft.from.x} ${y1}`
    let path: string
    if (isRight(draft)) path = `${start}H${rightX(draft)}V${y2}H${draft.to.x}`
    else if (draft.column === 'edge') path = y1 === y2 ? `${start}H${draft.to.x}` : `${start}H${leftX(index)}V${y2}H${draft.to.x}`
    else if (draft.column === 'shared') {
      const laneY = lanesTop + right.indexOf(draft) * SLOT
      path = `${start}H${mainX(draft)}V${laneY}H${rightX(draft)}V${y2}H${draft.to.x}`
    } else path = `${start}H${mainX(draft)}V${y2}H${draft.to.x}`
    lines.push({
      id: draft.id,
      tone: draft.tone,
      path,
      label: draft.label ? { text: draft.label, x: draft.from.x + 14, y: y1 - 6 } : undefined,
    })
  })

  const width = sharedColumn.length > 0 || host ? sharedX + SHARED_W : serviceX + SERVICE_W
  return {
    width,
    height: Math.max(contentBottom, host ? bottom(host) : 0, ...entries.map(bottom)) + 8,
    headings: [
      ...(entries.length > 0 ? [{ text: '들어오는 길', x: 0 }] : []),
      ...(edgeColumn.length > 0 ? [{ text: '앞단 (DMZ)', x: edgeX }] : []),
      ...(serviceColumn.length > 0 ? [{ text: '서비스', x: serviceX }] : []),
      ...(sharedColumn.length > 0 ? [{ text: '공용', x: sharedX }] : []),
    ],
    entries,
    groups: groupBoxes,
    host,
    lines,
  }
}

const ENTRY_KEYS: Record<string, true> = { 'out:INTERNET': true, 'out:TAILNET': true, 'out:OTHER': true, 'out:PUBLIC': true }
