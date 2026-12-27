import { memo, type KeyboardEvent } from 'react'
import { containerState, formatBytes, formatPercent, truncate } from './format'
import { layoutDiagram, type CardBox, type EntryBox, type LineTone } from './layout'
import type { EntryKey, Overview } from './overview'

const ENTRY_TEXT: Record<EntryKey, { title: string; detail: string }> = {
  INTERNET: { title: '인터넷', detail: 'Cloudflare 터널 경유' },
  TAILNET: { title: 'Tailscale', detail: '연결된 기기만' },
  OTHER: { title: '특정 주소', detail: '집 네트워크 등' },
  PUBLIC: { title: '서버 제한 없음', detail: '공유기 차단은 알 수 없음' },
}
const TONES: LineTone[] = ['INTERNET', 'TAILNET', 'OTHER', 'PUBLIC']

interface Props {
  overview: Overview
  hostname: string | null
  selectedId: string | null
  onSelect: (id: string) => void
}

export const Diagram = memo(function Diagram({ overview, hostname, selectedId, onSelect }: Props) {
  const layout = layoutDiagram(overview)
  return (
    <div className="diagram">
      <svg viewBox={`-1 0 ${layout.width + 2} ${layout.height}`} role="group" aria-label="홈서버 네트워크 개괄도">
        <defs>
          {TONES.map((tone) => (
            <marker key={tone} id={`arrow-${tone}`} viewBox="0 0 8 8" refX="7" refY="4" markerWidth="8" markerHeight="8" markerUnits="userSpaceOnUse" orient="auto">
              <path d="M0 0L8 4L0 8Z" className={`arrow tone-${tone}`} />
            </marker>
          ))}
        </defs>
        {layout.headings.map((heading) => (
          <text key={heading.text} x={heading.x} y={18} className="heading">
            {heading.text}
          </text>
        ))}
        {layout.groups.map((box) => (
          <g key={box.group.id} data-role={box.group.role}>
            <rect x={box.x} y={box.y} width={box.w} height={box.h} rx={10} className={`group ${box.group.role}`} />
            <text x={box.x + 12} y={box.y + 22} className="title">
              {truncate(box.group.label, 28)}
            </text>
            {box.group.domains.map((domain, index) => (
              <text key={domain} x={box.x + 12} y={box.y + 41 + index * 18} className="domain">
                {truncate(domain, 34)}
              </text>
            ))}
          </g>
        ))}
        {layout.host && (
          <g>
            <rect x={layout.host.x} y={layout.host.y} width={layout.host.w} height={layout.host.h} rx={10} className="group" />
            <text x={layout.host.x + 14} y={layout.host.y + 26} className="title">
              서버 자체
            </text>
            <text x={layout.host.x + 14} y={layout.host.y + 45} className="sub">
              {hostname} · 컨테이너가 아니라 서버에서 바로 실행
            </text>
          </g>
        )}
        {layout.lines.map((line) => (
          <path
            key={line.id}
            d={line.path}
            className={`line tone-${line.tone}`}
            markerEnd={line.tone === 'SHARED' ? undefined : `url(#arrow-${line.tone})`}
          />
        ))}
        {layout.lines.map(
          (line) =>
            line.label && (
              <text key={line.id} x={line.label.x} y={line.label.y} className="line-label">
                {truncate(line.label.text, 34)}
              </text>
            ),
        )}
        {layout.entries.map((entry) => (
          <Entry key={entry.key} entry={entry} />
        ))}
        {layout.groups.flatMap((box) =>
          box.cards.map((card) => (
            <Card key={card.container.id} card={card} selected={card.container.id === selectedId} onSelect={onSelect} />
          )),
        )}
      </svg>
    </div>
  )
})

function Entry({ entry }: { entry: EntryBox }) {
  const { title, detail } = ENTRY_TEXT[entry.key]
  const center = entry.y + entry.h / 2
  return (
    <g>
      <rect x={entry.x} y={entry.y} width={entry.w} height={entry.h} rx={10} className={`entry tone-${entry.key}`} />
      <text x={entry.x + 14} y={center - 4} className="title">
        {title}
      </text>
      <text x={entry.x + 14} y={center + 15} className="sub">
        {detail}
      </text>
    </g>
  )
}

function Card({ card, selected, onSelect }: { card: CardBox; selected: boolean; onSelect: (id: string) => void }) {
  const { container } = card
  const state = containerState(container)
  const usage =
    container.status === 'RUNNING'
      ? ` · ${formatPercent(container.metrics?.cpuPercent)} · ${formatBytes(container.metrics?.memBytes)}`
      : ''
  const onKeyDown = (event: KeyboardEvent) => {
    if (event.key !== 'Enter' && event.key !== ' ') return
    event.preventDefault()
    onSelect(container.id)
  }
  return (
    <g
      className={`card ${selected ? 'selected' : ''}`}
      role="button"
      tabIndex={0}
      aria-pressed={selected}
      aria-label={`${container.label}, ${state.label}`}
      onClick={() => onSelect(container.id)}
      onKeyDown={onKeyDown}
    >
      <title>{container.label}</title>
      <rect x={card.x} y={card.y} width={card.w} height={card.h} rx={7} />
      <text x={card.x + 10} y={card.y + 18} className="name">
        {truncate(container.label, 27)}
      </text>
      <circle cx={card.x + 14} cy={card.y + 32} r={3.5} className={`dot ${state.tone}`} />
      <text x={card.x + 23} y={card.y + 36} className="sub">
        {state.label}
        {usage}
      </text>
    </g>
  )
}
