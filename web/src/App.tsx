import { useCallback, useMemo, useState } from 'react'
import { DetailPanel } from './DetailPanel'
import { Diagram } from './Diagram'
import { Freshness, Header } from './Header'
import { buildOverview } from './overview'
import { NetworkTable, PortTable, ServiceTable, VolumeTable } from './Tables'
import { nodesOf, type Topology } from './topology'
import { useTopology } from './useTopology'

export function App() {
  const { topology, receivedAt, failed, refresh } = useTopology()
  return (
    <main>
      <Freshness receivedAt={receivedAt} failed={failed} onRefresh={refresh} />
      {topology && <Dashboard topology={topology} />}
    </main>
  )
}

function Dashboard({ topology }: { topology: Topology }) {
  const [selectedId, setSelectedId] = useState<string | null>(null)
  const close = useCallback(() => setSelectedId(null), [])
  const overview = useMemo(() => buildOverview(topology), [topology])
  const selected = nodesOf(topology, 'CONTAINER').find((node) => node.id === selectedId)
  const { docker, host } = topology.sources
  return (
    <>
      <Header topology={topology} />
      {docker.status === 'ERROR' && (
        <p className="banner" role="alert">
          Docker 정보를 읽지 못해 컨테이너와 망을 표시할 수 없습니다. {docker.message}
        </p>
      )}
      {host.status === 'ERROR' && (
        <p className="banner" role="alert">
          서버 정보를 읽지 못해 도메인, 포트, 서비스를 표시할 수 없습니다. {host.message}
        </p>
      )}
      <Diagram
        overview={overview}
        hostname={nodesOf(topology, 'HOST')[0]?.label ?? null}
        selectedId={selectedId}
        onSelect={setSelectedId}
      />
      <p className="legend">
        <span className="key solid" /> 들어오는 요청 <span className="key dashed" /> 서비스와 공용 컨테이너가 같은 망에 있음.
        컨테이너를 누르면 상세 정보가 나옵니다.
      </p>
      <div className="tables">
        {host.status !== 'ERROR' && <PortTable overview={overview} total={nodesOf(topology, 'LISTEN_PORT').length} />}
        {docker.status !== 'ERROR' && <NetworkTable overview={overview} />}
        {docker.status !== 'ERROR' && <VolumeTable overview={overview} />}
        {host.status !== 'ERROR' && <ServiceTable overview={overview} />}
      </div>
      {selected && <DetailPanel topology={topology} container={selected} onClose={close} />}
    </>
  )
}
