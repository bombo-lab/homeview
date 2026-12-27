import { describe, expect, it } from 'vitest'
import { layoutDiagram, type Box } from './layout'
import { buildOverview } from './overview'
import { container, sampleTopology } from './testData'

const overlaps = (a: Box, b: Box) => a.x < b.x + b.w && b.x < a.x + a.w && a.y < b.y + b.h && b.y < a.y + a.h

/** H와 V만 쓰는 경로를 선분으로 나눈다. */
function segments(path: string): Box[] {
  const [start, ...moves] = path.match(/[MHV][^MHV]*/g)!
  let [x, y] = start.slice(1).split(' ').map(Number)
  return moves.map((move) => {
    const value = Number(move.slice(1))
    const [nextX, nextY] = move[0] === 'H' ? [value, y] : [x, value]
    const box = { x: Math.min(x, nextX), y: Math.min(y, nextY), w: Math.abs(nextX - x), h: Math.abs(nextY - y) }
    x = nextX
    y = nextY
    return box
  })
}

describe('layoutDiagram', () => {
  const layout = layoutDiagram(buildOverview(sampleTopology()))
  const boxes: Box[] = [...layout.entries, ...layout.groups, ...(layout.host ? [layout.host] : [])]

  it('들어오는 길, 앞단, 서비스, 공용을 왼쪽에서 오른쪽으로 놓는다', () => {
    expect(layout.headings.map((heading) => heading.text)).toEqual(['들어오는 길', '앞단 (DMZ)', '서비스', '공용'])
    const xs = layout.headings.map((heading) => heading.x)
    expect(xs).toEqual([...xs].sort((a, b) => a - b))
  })

  it('상자끼리 겹치지 않고 그림 안에 들어온다', () => {
    boxes.forEach((a, i) => boxes.slice(i + 1).forEach((b) => expect(overlaps(a, b)).toBe(false)))
    boxes.forEach((box) => {
      expect(box.x + box.w).toBeLessThanOrEqual(layout.width)
      expect(box.y + box.h).toBeLessThanOrEqual(layout.height)
    })
  })

  it('상자 사이를 잇는 선은 다른 상자를 지나가지 않는다', () => {
    const between = layout.lines.filter((line) => line.path.includes('H'))
    expect(between).toHaveLength(6)
    for (const line of between) {
      for (const segment of segments(line.path)) {
        expect(boxes.filter((box) => overlaps(segment, box))).toEqual([])
      }
    }
  })

  it('같은 입력이면 같은 그림이다', () => {
    expect(layoutDiagram(buildOverview(sampleTopology()))).toEqual(layout)
  })

  it('서비스를 추가하면 서비스 칸에 상자가 하나 늘어난다', () => {
    const topology = sampleTopology()
    topology.nodes.push(container('sample-new', null))
    const added = layoutDiagram(buildOverview(topology)).groups.find((box) => box.group.label === 'sample-new')
    expect(added?.group.role).toBe('service')
  })

  it('컨테이너와 포트가 없어도 그린다', () => {
    const topology = { ...sampleTopology(), nodes: [], edges: [] }
    expect(layoutDiagram(buildOverview(topology))).toMatchObject({ groups: [], entries: [], lines: [], host: null })
  })
})
