import { EMPTY, EXPOSURE_LABELS } from './format'
import type { Overview } from './overview'

export function PortTable({ overview, total }: { overview: Overview; total: number }) {
  return (
    <section>
      <h2>열린 포트 {total}개</h2>
      <p className="hint">서버가 어디서 온 접속을 받는지에 따라 묶었습니다. "서버 제한 없음"이어도 공유기나 방화벽이 막고 있을 수 있습니다. 막는지는 여기서 알 수 없습니다.</p>
      <div className="scroll">
        <table>
          <thead>
            <tr>
              <th>서버가 받는 범위</th>
              <th>포트</th>
              <th>연결되는 곳</th>
              <th>주소</th>
            </tr>
          </thead>
          <tbody>
            {overview.ports.map((row) => (
              <tr key={row.key}>
                <td>
                  <span className={`badge exposure-${row.exposure}`}>{EXPOSURE_LABELS[row.exposure]}</span>
                </td>
                <td className="mono">{row.port}</td>
                <td>
                  {row.target}
                  {row.note && <small>{row.note}</small>}
                </td>
                <td className="mono">{row.addresses.join(', ')}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
    </section>
  )
}

export function NetworkTable({ overview }: { overview: Overview }) {
  return (
    <section>
      <h2>망 {overview.networks.length}개</h2>
      <p className="hint">같은 줄에 있는 컨테이너끼리만 직접 통신할 수 있습니다.</p>
      <div className="scroll">
        <table>
          <thead>
            <tr>
              <th>망</th>
              <th>들어 있는 컨테이너</th>
              <th>주소 범위</th>
            </tr>
          </thead>
          <tbody>
            {overview.networks.map(({ network, members }) => (
              <tr key={network.id}>
                <td className="mono">{network.label}</td>
                <td>{members.join(', ')}</td>
                <td className="mono">{network.attrs.subnet ?? EMPTY}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
    </section>
  )
}

export function VolumeTable({ overview }: { overview: Overview }) {
  return (
    <details>
      <summary>저장 위치 {overview.volumes.length}개</summary>
      <div className="scroll">
        <table>
          <thead>
            <tr>
              <th>서버의 위치</th>
              <th>쓰는 컨테이너</th>
            </tr>
          </thead>
          <tbody>
            {overview.volumes.map(({ volume, users }) => (
              <tr key={volume.id}>
                <td className="mono">
                  {volume.label}
                  {volume.attrs.type === 'named' && <small>Docker 볼륨</small>}
                </td>
                <td>
                  {users.map((user) => (
                    <div key={`${user.name}:${user.path}`}>
                      {user.name}
                      {user.readOnly && ' (읽기 전용)'}
                    </div>
                  ))}
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
    </details>
  )
}

export function ServiceTable({ overview }: { overview: Overview }) {
  return (
    <details>
      <summary>서버에서 바로 실행 중인 서비스 {overview.services.length}개</summary>
      <div className="scroll">
        <table>
          <thead>
            <tr>
              <th>서비스</th>
              <th>설명</th>
              <th>포트</th>
            </tr>
          </thead>
          <tbody>
            {overview.services.map(({ service, ports }) => (
              <tr key={service.id}>
                <td className="mono">{service.label.replace(/\.service$/, '')}</td>
                <td>{service.attrs.description ?? EMPTY}</td>
                <td className="mono">{ports.join(', ')}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
    </details>
  )
}
