import { useCallback, useEffect, useRef, useState } from 'react'
import type { Topology } from './topology'

const INTERVAL_MS = 15_000
const TIMEOUT_MS = 10_000

export interface TopologyFeed {
  topology: Topology | null
  receivedAt: number | null
  failed: boolean
  refresh: () => void
}

/** 화면이 보이는 동안 15초마다 읽는다. 실패하면 마지막 데이터를 유지한다 (SPEC 6.1, 6.3). */
export function useTopology(): TopologyFeed {
  const [data, setData] = useState<{ topology: Topology; receivedAt: number } | null>(null)
  const [failed, setFailed] = useState(false)
  const loadRef = useRef<() => void>(() => {})

  useEffect(() => {
    let disposed = false
    let controller: AbortController | null = null
    let interval: number | undefined

    const load = async () => {
      if (controller) return
      const current = new AbortController()
      controller = current
      const timeout = window.setTimeout(() => current.abort(), TIMEOUT_MS)
      try {
        const response = await fetch('/api/topology', { signal: current.signal })
        if (!response.ok) throw new Error(`HTTP ${response.status}`)
        const topology = (await response.json()) as Topology
        if (disposed) return
        setData({ topology, receivedAt: Date.now() })
        setFailed(false)
      } catch {
        if (!disposed) setFailed(true)
      } finally {
        window.clearTimeout(timeout)
        controller = null
      }
    }
    const stop = () => window.clearInterval(interval)
    const start = () => {
      stop()
      void load()
      interval = window.setInterval(() => void load(), INTERVAL_MS)
    }
    const onVisibility = () => (document.hidden ? stop() : start())

    loadRef.current = () => void load()
    if (!document.hidden) start()
    document.addEventListener('visibilitychange', onVisibility)
    return () => {
      disposed = true
      stop()
      controller?.abort()
      document.removeEventListener('visibilitychange', onVisibility)
    }
  }, [])

  const refresh = useCallback(() => loadRef.current(), [])
  return { topology: data?.topology ?? null, receivedAt: data?.receivedAt ?? null, failed, refresh }
}
