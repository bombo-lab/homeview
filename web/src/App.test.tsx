import { act, cleanup, fireEvent, render, screen, within } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { App } from './App'
import { sampleTopology } from './testData'
import type { Topology } from './topology'

const fetchMock = vi.fn()
const respond = (topology: Topology) =>
  fetchMock.mockImplementation(() => Promise.resolve(new Response(JSON.stringify(topology), { status: 200 })))
const fail = () => fetchMock.mockImplementation(() => Promise.resolve(new Response('', { status: 503 })))
const advance = (ms: number) => act(() => vi.advanceTimersByTimeAsync(ms))

async function renderApp() {
  render(<App />)
  await advance(0)
}

function setHidden(hidden: boolean) {
  Object.defineProperty(document, 'hidden', { configurable: true, value: hidden })
  act(() => void document.dispatchEvent(new Event('visibilitychange')))
}

beforeEach(() => {
  vi.useFakeTimers()
  vi.stubGlobal('fetch', fetchMock)
  respond(sampleTopology())
})

afterEach(() => {
  cleanup()
  Reflect.deleteProperty(document, 'hidden')
  fetchMock.mockReset()
  vi.unstubAllGlobals()
  vi.useRealTimers()
})

describe('App', () => {
  it('서버 요약, 컨테이너, 도메인을 표시한다', async () => {
    await renderApp()

    expect(screen.getByRole('heading', { name: 'sample-server' })).toBeTruthy()
    expect(screen.getByText('5 / 5 실행 중')).toBeTruthy()
    expect(screen.getByRole('button', { name: 'sample-web, 정상' })).toBeTruthy()
    expect(screen.getByText('web.example.com')).toBeTruthy()
    expect(screen.getAllByText('서버 제한 없음')).toHaveLength(2)
    expect(screen.getByText('공유기 차단은 알 수 없음')).toBeTruthy()
    expect(screen.queryByText('모든 주소')).toBeNull()
  })

  it('컨테이너를 누르면 상세 정보를 열고 Escape로 닫는다', async () => {
    await renderApp()

    fireEvent.click(screen.getByRole('button', { name: 'sample-web, 정상' }))
    const panel = within(screen.getByRole('complementary'))
    expect(panel.getByText('128MB / 최대 512MB')).toBeTruthy()
    expect(panel.getByText('svc_web')).toBeTruthy()
    expect(panel.getByText('/srv/web/compose.yml')).toBeTruthy()

    fireEvent.keyDown(window, { key: 'Escape' })
    expect(screen.queryByRole('complementary')).toBeNull()
  })

  it('키보드로도 상세 정보를 열고, 갱신 뒤에도 선택을 유지한다', async () => {
    await renderApp()

    fireEvent.keyDown(screen.getByRole('button', { name: 'sample-db, 정상' }), { key: 'Enter' })
    await advance(15_000)

    expect(screen.getByRole('complementary', { name: 'sample-db 상세 정보' })).toBeTruthy()
  })

  it('이상이 있는 컨테이너를 위쪽에 알린다', async () => {
    const topology = sampleTopology()
    topology.nodes = topology.nodes.map((node) => (node.id === 'container:sample-web' ? { ...node, status: 'EXITED' } : node))
    respond(topology)

    await renderApp()

    expect(screen.getByText('확인 필요: sample-web')).toBeTruthy()
    expect(screen.getByText('4 / 5 실행 중')).toBeTruthy()
  })

  it('Docker가 실패하면 배너를 띄우고 포트 표는 유지한다', async () => {
    const topology = sampleTopology()
    topology.sources.docker = { status: 'ERROR', message: '응답 없음' }
    topology.nodes = topology.nodes.filter((node) => ['HOST', 'HOST_SERVICE', 'LISTEN_PORT'].includes(node.kind))
    topology.edges = []
    respond(topology)

    await renderApp()

    expect(screen.getByRole('alert').textContent).toContain('Docker 정보를 읽지 못해')
    expect(screen.getByRole('heading', { name: '열린 포트 5개' })).toBeTruthy()
  })

  it('호스트 정보가 오래되면 얼마나 지났는지 표시한다', async () => {
    const topology = sampleTopology()
    topology.sources.host = { status: 'STALE', snapshotAt: '2026-11-06T18:58:00+09:00' }
    respond(topology)

    await renderApp()

    expect(screen.getByText('서버 정보 지연 (2분 전)')).toBeTruthy()
  })
})

describe('갱신', () => {
  it('15초마다 읽고, 실패하면 마지막 화면을 유지한 채 끊김을 알린다', async () => {
    await renderApp()
    fail()

    await advance(15_000)

    expect(fetchMock).toHaveBeenCalledTimes(2)
    expect(screen.getByRole('alert').textContent).toContain('연결 끊김 · 15초 전 데이터')
    expect(screen.getByRole('button', { name: 'sample-web, 정상' })).toBeTruthy()
  })

  it('탭이 숨겨지면 멈추고, 다시 보이면 바로 읽는다', async () => {
    await renderApp()

    setHidden(true)
    await advance(60_000)
    expect(fetchMock).toHaveBeenCalledTimes(1)

    setHidden(false)
    await advance(0)
    expect(fetchMock).toHaveBeenCalledTimes(2)
  })
})
