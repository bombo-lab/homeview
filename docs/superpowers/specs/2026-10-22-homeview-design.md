# Homeview 설계 (SPEC-HV-001)

- 작성일: 2026-10-22
- 상태: 승인됨 (2026-10-27)
- 작성 규칙: STE100 원칙을 한국어에 적용한다 (0절 참조).
- HTML 뷰: `docs/superpowers/specs/2026-10-22-homeview-design.html`
- 개정: 2026-12-27. 화면을 네트워크 개괄도로 바꾸고 도메인 경로를 추가했다 (3.1, 4, 5절).

## 0. 작성 규칙과 용어

### 0.1 작성 규칙

이 문서는 STE100 원칙을 따른다.

1. 문장 하나에 내용 하나만 쓴다.
2. 절차 문장은 20어절 이하로 쓴다. 설명 문장은 25어절 이하로 쓴다.
3. 능동태로 쓴다. 주어를 분명히 쓴다.
4. 절차는 번호 목록으로 쓴다. 단계 하나에 동작 하나만 쓴다.
5. 용어 하나에 뜻 하나만 쓴다. 0.2의 용어만 사용한다.
6. "등", "적절히", "필요 시" 같은 모호한 말은 쓰지 않는다.

### 0.2 용어

| 용어 | 뜻 |
|---|---|
| 홈서버 | bombo-server. Tailscale IP는 `<TAILNET_IP>`이다. |
| 앱 | `homeview-app` 컨테이너. 백엔드와 화면 파일을 포함한다. |
| 프록시 | `homeview-proxy` 컨테이너(Nginx). 앱이 쓰는 Docker 조회만 받고, 앱이 읽는 값만 돌려준다. |
| 수집기 | 홈서버의 systemd 타이머와 스크립트. 호스트 정보를 파일로 쓴다. |
| 출처 | 앱이 데이터를 읽는 곳. Docker, Prometheus, 호스트 파일의 세 개이다. |
| 호스트 파일 | 수집기가 쓰는 `/var/lib/homeview/host.json`. |
| 토폴로지 | 노드와 엣지로 된 그래프. 앱이 세 출처를 합쳐서 만든다. |
| 노드 | 토폴로지의 항목 하나. 예: 컨테이너, 네트워크, 포트. |
| 엣지 | 두 노드 사이의 관계 하나. 예: 컨테이너가 네트워크에 연결됨. |
| 노출 범위 | 포트에 접근할 수 있는 범위. 바인딩 주소로 판정한다. |
| 출처 상태 | 출처마다 하나씩 갖는 값. `OK`, `STALE`, `ERROR` 중 하나이다. |

## 1. 목적과 범위

### 1.1 목적

앱은 홈서버의 구성과 연결을 개괄도 한 장으로 보여준다. 앱은 홈서버에 연결된 인프라도 보여준다. 앱은 보기 전용이다.

### 1.2 범위에 포함

1. Docker 토폴로지: compose 프로젝트, 컨테이너, 네트워크, 볼륨, 포트와 그 관계.
2. 컨테이너 상태: 실행 상태(running, exited)와 health.
3. 메트릭: 컨테이너와 호스트의 CPU, 메모리, 디스크 현재 값.
4. 호스트 서비스: 실행 중인 systemd 서비스.
5. 리스닝 포트: 주소, 소유 프로세스, 노출 범위.
6. 도메인 경로: Nginx가 도메인 요청을 넘기는 컨테이너.

### 1.3 범위에서 제외

1. 제어 기능. 앱은 컨테이너를 시작, 중지, 재시작하지 않는다.
2. 로그 보기.
3. 앱 자체 인증. 도메인 앞단의 로그인이 접근을 막는다. 앱은 서버의 `127.0.0.1`에만 포트를 연다.
4. 메트릭 추이 그래프. 앱은 Grafana 링크만 준다.
5. Tailscale 피어 목록.
6. 노출 범위 레인 보기(시안 C). 10절의 후보이다.

## 2. 전체 구조

### 2.1 구성도

```
[홈서버]
 ├─ 수집기 (systemd 타이머, 30초 간격)
 │    ss -tlnp 결과와 systemctl 결과 → 호스트 파일
 │
 └─ compose 프로젝트 "homeview"
      ├─ 프록시 ── /var/run/docker.sock (읽기 전용)
      │    허용: 컨테이너 목록, 컨테이너 상태, 네트워크 목록 조회
      │    응답: 앱이 읽는 값만 남긴다
      │    차단: 그 외 모든 요청
      │    네트워크: homeview_internal만. 호스트 포트 없음.
      │
      └─ 앱 (Spring Boot + React 정적 파일)
           ├─ DockerSource     → 프록시
           ├─ MetricsSource    → prometheus:9090
           ├─ HostSource       → 호스트 파일 (읽기 전용 마운트)
           ├─ TopologyAssembler
           └─ GET /api/topology, 화면
           포트: 127.0.0.1:3001 → 8080
```

### 2.2 결정 사항

1. 앱은 서비스 전용 네트워크 `svc_homeview`에 외부 네트워크로 연결한다. `~/monitoring` compose가 Prometheus를 이 네트워크에 연결한다. 이 저장소는 `~/monitoring` 파일을 수정하지 않는다.
2. 보기 전용 경계는 두 곳에 둔다. 첫째, 프록시가 GET이 아닌 요청을 차단한다. 둘째, 앱 코드에는 GET 요청만 있다.
3. 컨테이너에 `pid: host` 권한을 주지 않는다. 수집기가 호스트에서 호스트 정보를 수집한다.
4. 수집기는 임시 파일에 먼저 쓴다. 그 다음 `mv`로 호스트 파일을 교체한다. 그래서 앱은 반쯤 쓴 파일을 읽지 않는다.
5. 코드 저장소는 GitHub `bombo-lab/homeview`이다. 홈서버의 러너가 저장소를 받아 이미지를 빌드하고 배포한다 (7.2 참조).
6. 프록시는 허용한 값만 새 응답에 옮긴다. 앱이 Docker의 새 값을 읽으려면, 프록시의 `FILTER_JS`에 그 값을 더한다. 프록시 설정은 `deploy/compose.yml` 안에 둔다. `deployctl`은 버전마다 이 파일만 보관한다.

## 3. 구성 요소

| 단위 | 책임 | 입력 | 출력 |
|---|---|---|---|
| `collector/homeview-collect.sh` | 호스트 정보를 수집한다. | `ss -tlnpH`, `systemctl list-units --type=service --state=running`, `docker ps`, `docker exec <Nginx 컨테이너> nginx -T` | 호스트 파일 |
| `collector/homeview-collector.{service,timer}` | 30초마다 스크립트를 실행한다. | — | — |
| `DockerSource` | 프록시에서 Docker 정보를 읽는다. | `GET /containers/json?all=1`, `/networks`, `/containers/{id}/json` (`State.StartedAt`만 사용) | `DockerSnapshot` 또는 실패 |
| `MetricsSource` | Prometheus에서 현재 메트릭을 읽는다. | PromQL instant query | `MetricsSnapshot` 또는 실패 |
| `HostSource` | 호스트 파일을 읽는다. | 호스트 파일 | `HostSnapshot`, STALE, 실패 중 하나 |
| `TopologyAssembler` | 세 스냅샷을 토폴로지 하나로 합친다. 순수 함수이다. | 스냅샷 세 개, 출처 상태 세 개 | `Topology` |
| `TopologyService` | 세 출처를 병렬로 조회한다. 결과를 5초 동안 캐시한다. | 출처 세 개 | `Topology` |
| `TopologyController` | `GET /api/topology`를 제공한다. | — | JSON |
| 화면 | 개괄도, 표, 상세 패널을 그린다. | `/api/topology` | 화면 |

### 3.1 호스트 파일 형식

```json
{
  "snapshotAt": "2026-10-22T10:00:00+09:00",
  "hostname": "bombo-server",
  "listeners": [
    { "proto": "tcp", "address": "0.0.0.0", "port": 22, "process": "sshd", "pid": 1234, "unit": "ssh.service" }
  ],
  "services": [
    { "unit": "tailscaled.service", "active": "active", "sub": "running", "description": "Tailscale node agent" }
  ],
  "routes": [
    { "domain": "web.example.com", "upstream": "sample-web:8080", "proxy": "sample-nginx" }
  ]
}
```

`routes`의 규칙:

1. 수집기는 이미지 이름이 `nginx`인 실행 중 컨테이너마다 `nginx -T`를 실행한다.
2. 수집기는 `server` 블록의 `server_name`과 `proxy_pass`만 쓴다. 설정 원문은 파일에 쓰지 않는다.
3. `proxy_pass`의 대상이 `set` 변수나 `upstream` 이름이면, 수집기는 실제 값으로 바꾼다. `upstream`에 서버가 여러 개이면 첫째 서버만 쓴다.
4. `server_name`이 `_`이거나 정규식이면 건너뛴다.
5. Docker가 응답하지 않으면 `routes`는 빈 배열이다. 다른 항목은 계속 쓴다.
6. 앱은 `routes`와 `description`이 없는 이전 형식의 파일도 읽는다.

### 3.2 PromQL

| 값 | 쿼리 |
|---|---|
| 컨테이너 CPU % | `sum by (name) (rate(container_cpu_usage_seconds_total{name!=""}[1m])) * 100` |
| 컨테이너 메모리 | `container_memory_working_set_bytes{name!=""}` |
| 컨테이너 메모리 제한 | `container_spec_memory_limit_bytes{name!=""}` |
| 호스트 CPU % | `100 - avg(rate(node_cpu_seconds_total{mode="idle"}[1m])) * 100` |
| 호스트 메모리 | `node_memory_MemTotal_bytes`, `node_memory_MemAvailable_bytes` |
| 호스트 디스크 `/` | `node_filesystem_size_bytes{mountpoint="/"}`, `node_filesystem_avail_bytes{mountpoint="/"}` |
| 가동 시간 | `time() - node_boot_time_seconds` |

## 4. 데이터 모델

### 4.1 노드

| kind | id 형식 | 출처 | 주요 속성 |
|---|---|---|---|
| `HOST` | `host:<hostname>` | 호스트 파일, node-exporter | 가동 시간, CPU, 메모리, 디스크 |
| `COMPOSE_PROJECT` | `compose:<project>` | 라벨 `com.docker.compose.project` | compose 파일 경로, 실행 수, 전체 수 |
| `CONTAINER` | `container:<name>` | Docker, cAdvisor | 이미지, 상태, health, 가동 시간, CPU %, 메모리, 메모리 제한 |
| `NETWORK` | `network:<name>` | Docker | 드라이버, 서브넷 |
| `VOLUME` | `volume:<name>` 또는 `bind:<host path>` | Docker | named 또는 bind |
| `HOST_SERVICE` | `service:<unit>` | 호스트 파일 | active 값, sub 값, 설명 |
| `LISTEN_PORT` | `port:<proto>:<address>:<port>` | 호스트 파일 | 소유 프로세스, 노출 범위 |
| `DOMAIN` | `domain:<domain>` | 호스트 파일 | proxy 컨테이너 이름, upstream |

규칙:

1. `CONTAINER` 노드의 `parent`는 소속 compose 노드이다. 소속이 없으면 `parent`는 null이다.
2. 앱은 `host` 네트워크와 `none` 네트워크를 표시하지 않는다.
3. 앱은 연결된 컨테이너가 없는 네트워크를 표시하지 않는다.
4. 노드 id는 새로고침 후에도 바뀌지 않는다.
5. 앱은 마운트한 컨테이너가 없는 볼륨을 표시하지 않는다.
6. 앱은 컨테이너 쪽 네트워크 정보(`NetworkSettings.Networks`)로 네트워크 연결을 판정한다. `/networks` 응답은 드라이버와 서브넷에만 쓴다.

### 4.2 엣지

| kind | 시작 → 끝 | 속성 |
|---|---|---|
| `NETWORK_ATTACH` | CONTAINER → NETWORK | IP, alias |
| `MOUNT` | CONTAINER → VOLUME | 컨테이너 경로, 읽기 전용 여부 |
| `PORT_MAPPING` | LISTEN_PORT → CONTAINER | 컨테이너 포트, 노출 범위 |
| `PORT_OWNER` | LISTEN_PORT → HOST_SERVICE | — |
| `DOMAIN_ROUTE` | DOMAIN → CONTAINER | upstream, proxy |

### 4.3 노출 범위

| 값 | 판정 기준 | 표시 색 |
|---|---|---|
| `PUBLIC` | `0.0.0.0`, `::`, `*` | 빨강 |
| `TAILNET` | `100.64.0.0/10`, `fd7a:115c:a1e0::/48` | 파랑 |
| `LOCALHOST` | `127.0.0.0/8`, `::1`. zone 표기(`127.0.0.53%lo`)를 포함한다. | 보라 |
| `INTERNAL` | 호스트 포트가 없다. 컨테이너가 포트를 노출만 한다. | 회색 |
| `OTHER` | 위 네 개에 해당하지 않는 주소. 예: LAN IP. | 주황 |

`INTERNAL` 포트는 포트 노드를 만들지 않는다. 앱은 `INTERNAL` 포트를 컨테이너 노드의 `attrs.ports`에 넣는다.

### 4.4 포트 연결 규칙

1. 소유 프로세스가 `docker-proxy`이면, 앱은 Docker 포트 매핑에서 같은 `(HostIp, PublicPort)`를 찾는다. 앱은 그 컨테이너에 `PORT_MAPPING` 엣지를 만든다.
2. 리스너에 `unit` 값이 있고 소유 프로세스가 `docker-proxy`가 아니면, 앱은 그 서비스에 `PORT_OWNER` 엣지를 만든다.
3. 소유 프로세스를 모르면, 앱은 `owner`를 `"UNKNOWN"`으로 설정한다. 화면은 "미확인"을 표시한다.
4. 앱은 두 끝 노드가 모두 있을 때만 엣지를 만든다.

### 4.5 도메인 연결 규칙

앱은 upstream의 호스트 부분을 컨테이너 이름, 네트워크 alias와 비교한다. 같으면 앱은 `DOMAIN_ROUTE` 엣지를 만든다. 같은 컨테이너가 없으면 `DOMAIN` 노드만 만든다.

### 4.6 응답 예시

```json
{
  "generatedAt": "2026-10-22T10:00:05+09:00",
  "sources": {
    "docker":     { "status": "OK" },
    "prometheus": { "status": "OK" },
    "host":       { "status": "STALE", "snapshotAt": "2026-10-22T09:58:00+09:00", "message": "호스트 정보가 2분 전 것입니다" }
  },
  "nodes": [
    { "id": "container:grafana", "kind": "CONTAINER", "parent": "compose:monitoring", "label": "grafana",
      "status": "RUNNING",
      "attrs": { "image": "grafana/grafana:latest", "health": null, "startedAt": "2026-08-15T..." },
      "metrics": { "cpuPercent": 0.4, "memBytes": 120000000, "memLimitBytes": 1073741824 } }
  ],
  "edges": [
    { "id": "PORT_MAPPING:port:tcp:<TAILNET_IP>:3000->container:grafana", "kind": "PORT_MAPPING",
      "source": "port:tcp:<TAILNET_IP>:3000", "target": "container:grafana",
      "attrs": { "containerPort": 3000, "exposure": "TAILNET" } }
  ]
}
```

## 5. 화면 (네트워크 개괄도)

2026-12-27에 시안 A(종류별 카드 그래프)를 이 절의 개괄도로 바꿨다. 목적은 서버의 연결 구조를 한눈에 보는 것이다. 읽는 사람은 리눅스를 조금 아는 서버 개발자이다.

### 5.1 화면 구성

화면은 한 장이다. 줌과 이동 기능은 없다. 화면은 위에서 아래로 다음 항목을 표시한다.

1. 요약: 호스트 이름, CPU, 메모리, 디스크, 가동 시간, 실행 중인 컨테이너 수, 확인이 필요한 컨테이너, 출처 상태 배지 세 개.
2. 마지막 갱신 시각("n초 전")과 새로고침 버튼.
3. 개괄도 (5.2, 5.3).
4. 열린 포트 표. 노출 범위가 넓은 순서이다. 같은 포트의 IPv4와 IPv6는 한 줄로 합친다.
5. 망 표. 망마다 들어 있는 컨테이너를 표시한다.
6. 저장 위치 표와 호스트 서비스 표. 두 표는 접혀 있다.

노출 범위는 뜻으로 표시한다.

| 노출 범위 | 화면 표시 |
|---|---|
| `PUBLIC` | 서버 제한 없음 |
| `OTHER` | 특정 주소 |
| `TAILNET` | Tailscale 기기 |
| `LOCALHOST` | 서버 안에서만 |
| `INTERNAL` | 컨테이너끼리만 |

`PUBLIC`은 서버가 접속을 제한하지 않는다는 뜻이다. 앱은 공유기와 방화벽을 읽지 않는다. 그래서 화면은 인터넷에 열려 있다고 표시하지 않는다.

### 5.2 개괄도의 구역

개괄도는 왼쪽이 바깥이고 오른쪽이 안쪽이다. 화면은 데이터로 구역을 판정한다. 서비스 이름을 코드에 쓰지 않는다.

| 구역 | 판정 기준 |
|---|---|
| 들어오는 길 | 인터넷은 `cloudflared` 이미지의 컨테이너가 있을 때 표시한다. 나머지는 `TAILNET`, `OTHER`, `PUBLIC` 포트가 있을 때 표시한다. |
| 앞단 (DMZ) | `cloudflared` 이미지의 컨테이너 또는 `DOMAIN`의 `proxy` 컨테이너를 포함하는 compose 프로젝트. |
| 공용 | 앞단이 아닌 다른 프로젝트와 만나는 망이 2개 이상인 컨테이너를 포함하는 프로젝트. |
| 서비스 | 나머지 프로젝트. 소속이 없는 컨테이너는 혼자 상자 하나가 된다. |
| 서버 자체 | 컨테이너가 아닌 프로그램이 연 포트의 대상. |

선은 두 종류이다.

1. 실선 화살표는 들어오는 요청이다. 색은 들어오는 길을 뜻한다. 화면은 Tailscale 자체 포트를 그리지 않고 포트 표에만 표시한다.
2. 점선은 서비스 컨테이너와 공용 컨테이너가 같은 망에 있다는 뜻이다. 앞단과 공용 사이의 관계는 망 표에서 확인한다.

### 5.3 배치

1. 화면은 SVG로 직접 그린다. 그래프 라이브러리와 배치 라이브러리는 사용하지 않는다.
2. 좌표 계산은 순수 함수 `layoutDiagram`이 한다. 같은 데이터는 항상 같은 그림이 된다.
3. 상자는 compose 프로젝트 하나이다. 상자는 이름, 도메인, 컨테이너 카드를 담는다. 상자는 이름 순서로 쌓는다.
4. 선은 가로와 세로로만 간다. 선은 상자를 지나가지 않는다. 선마다 통로의 다른 칸을 쓴다.
5. 컨테이너 카드는 이름, 상태, CPU, 메모리를 표시한다. 상태는 색과 글자로 함께 표시한다.
6. 화면은 시스템의 밝은 테마와 어두운 테마를 따른다.
7. 화면 폭이 좁으면 개괄도만 가로로 스크롤한다.

### 5.4 상세 패널

1. 사용자가 컨테이너를 누르면, 오른쪽 패널이 상세 정보를 표시한다. 키보드의 Enter와 Space도 같은 동작을 한다.
2. 패널은 상태, 시작 시각, CPU, 메모리, 이미지, compose 파일, 도메인, 망과 IP, 포트, 저장 위치를 표시한다.
3. 패널에는 Grafana 링크가 있다. 화면은 Grafana 컨테이너에 연결된 `TAILNET` 포트에서 주소를 만든다. 그런 포트가 없으면 링크를 표시하지 않는다.
4. "닫기" 버튼과 Escape 키는 패널을 닫는다.
5. 데이터가 갱신되어도 컨테이너가 남아 있으면, 화면은 선택을 유지한다.
6. 화면 폭이 640px 이하이면, 패널은 화면 아래쪽에 붙는다.

## 6. 갱신과 오류 처리

### 6.1 갱신 주기

| 주체 | 동작 | 주기 |
|---|---|---|
| 수집기 | 호스트 파일을 다시 쓴다. | 30초 |
| Prometheus | 메트릭을 수집한다 (기존 설정). | 15초 |
| 화면 | `/api/topology`를 요청한다. | 15초 |
| 앱 | 결과를 캐시한다. | 5초 |
| 앱 | 호스트 파일의 나이를 검사한다. | 요청마다 |

규칙:

1. 탭이 숨겨지면, 화면은 요청을 멈춘다.
2. 탭이 다시 보이면, 화면은 즉시 한 번 요청한다.
3. 앱은 세 출처를 병렬로 조회한다.
4. 출처마다 조회 제한 시간은 3초이다. 이 제한은 출처 안의 HTTP 요청 각각과 출처 조회 전체에 모두 적용한다.

### 6.2 출처 상태 판정

1. 앱이 출처를 조회한다.
2. 출처가 3초 안에 응답하지 않으면, 출처 상태는 `ERROR`이다.
3. 응답을 해석하지 못하면, 출처 상태는 `ERROR`이다.
4. 호스트 파일의 `snapshotAt`이 90초보다 오래되었으면, 출처 상태는 `STALE`이다. 앱은 그 데이터를 계속 사용한다.
5. 그 외에는 출처 상태가 `OK`이다.

### 6.3 실패 시 동작

| 상황 | 앱의 동작 | 화면의 동작 |
|---|---|---|
| 프록시 실패 | `docker`를 `ERROR`로 설정한다. Docker 노드를 만들지 않는다. | 빨간 배너를 표시한다. 포트 표와 호스트 서비스 표는 계속 표시한다. |
| Prometheus 실패 | `prometheus`를 `ERROR`로 설정한다. metrics를 null로 설정한다. | 수치 자리에 "—"를 표시한다. |
| 호스트 파일이 오래됨 | `host`를 `STALE`로 설정한다. | 노란 배지에 "n분 전"을 표시한다. |
| 호스트 파일이 없거나 깨짐 | `host`를 `ERROR`로 설정한다. 호스트 노드, 서비스 노드, 포트 노드를 만들지 않는다. | 빨간 배지를 표시한다. 위쪽 바의 호스트 수치 자리에 "—"를 표시한다. |
| API 실패 | — | 마지막 화면을 유지한다. "연결 끊김 · n초 전 데이터"와 "페이지 다시 열기" 버튼을 표시한다. 로그인이 만료되어도 이 상태가 된다. |

Prometheus 값이 `NaN`이거나 무한대이면, 앱은 그 값을 null로 설정한다.

## 7. 배포

### 7.1 설정 값

| 항목 | 값 |
|---|---|
| compose 프로젝트 이름 | `homeview` |
| 배포 작업 디렉터리 | 러너 작업 디렉터리. compose 프로젝트 이름으로 구분한다. |
| 네트워크 | `homeview_internal` (프록시, 앱), `svc_homeview` (external. 이 저장소의 서비스 중 앱만 연결한다. Prometheus도 연결되어 있다.) |
| 포트 | `127.0.0.1:3001:8080`. 서버 안에서 점검할 때만 쓴다. 사용자는 로그인을 거치는 도메인으로 접속한다. |
| 마운트 | `/var/lib/homeview:/data:ro`. 앱은 `/data/host.json`을 읽는다. |
| 메모리 제한 | 앱 `512m`, 프록시 `64m` |
| 앱 설정 | `homeview.docker-url` `http://proxy:2375`, `homeview.prometheus-url` `http://prometheus:9090`, `homeview.host-file` `/data/host.json`, `homeview.source-timeout` `3s`, `homeview.host-stale-after` `90s`, `homeview.cache-ttl` `5s` |

앱은 호스트 파일이 아니라 디렉터리를 마운트한다. 수집기는 `mv`로 파일을 교체한다. 파일 하나만 마운트하면, 컨테이너는 교체 전 파일을 계속 읽는다.

### 7.2 이미지 배포 절차

배포는 GitHub Actions `cd` 워크플로가 한다. 홈서버의 조직 러너(라벨 `homeserver`)가 실행한다.

1. 사용자가 `cd` 워크플로를 수동 실행한다. 입력 `server`에서 서버를, `service`에서 서비스를 고른다. `expected_sha`를 넣으면, 커밋이 다를 때 배포를 멈춘다.
2. 러너가 `docker/Dockerfile`의 `build` 스테이지를 실행한다. 이 스테이지는 화면 검사와 `gradle build`를 포함한다.
3. 러너가 `runtime` 이미지를 커밋 SHA 태그와 `latest` 태그로 빌드한다.
4. 러너가 서버의 `deployctl deploy`를 실행한다. 새 컨테이너가 180초 안에 정상이 되지 않으면 `deployctl`이 직전 버전으로 되돌린다.

레지스트리는 사용하지 않는다. 롤백은 서버의 `~/deploy/bin/deployctl rollback homeview-app --version <이전 커밋 SHA>`로 한다. `deployctl`은 최근 5개 버전을 보관한다.

### 7.3 수집기 설치 절차

1. 스크립트를 `/usr/local/bin/homeview-collect.sh`에 복사한다.
2. 유닛 파일을 `/etc/systemd/system/homeview-collector.service`와 `.timer`에 복사한다.
3. `systemctl daemon-reload`를 실행한다.
4. `systemctl enable --now homeview-collector.timer`를 실행한다.

수집기는 root로 실행한다. 다른 사용자의 포트 소유 프로세스를 보려면 `ss -p`에 root 권한이 필요하다. 호스트 파일의 권한은 `0644`이다.

## 8. 테스트

### 8.1 규칙

테스트 코드는 `kotlin-junit5-test.md`를 따른다.

1. 식별자는 ASCII로 쓴다.
2. 한글은 `@DisplayName`에만 쓴다.
3. 분기는 `@Nested inner class`로 나눈다.

### 8.2 대상과 방식

| 대상 | 방식 | 검증 항목 |
|---|---|---|
| `TopologyAssembler` | 순수 단위 테스트 | 그룹, 엣지, docker-proxy 포트 연결, 노출 범위, 미확인 포트, 출처 부분 실패 |
| `DockerSource`, `MetricsSource` | MockWebServer. fixture는 홈서버에서 받은 실제 JSON이다. fixture의 tailnet IP는 `100.64.0.10`, `fd7a:115c:a1e0::10`으로 바꾼다. 컨테이너 목록 fixture는 앱이 읽는 필드만 남긴다. Prometheus fixture의 라벨은 `name`만 남긴다. 다른 서비스의 이름, Id, 커밋 SHA, 경로, 내부 IP는 가짜 값으로 바꾼다. inspect fixture는 `Id`, `Name`, `State.Status`, `State.StartedAt`만 남긴다. | 파싱, 제한 시간 |
| `TopologyService` | 가짜 출처와 바꿀 수 있는 `Clock` | 5초 캐시, 출처별 제한 시간, 출처 부분 실패 |
| `HostSource` | 임시 디렉터리 | 정상, 파일 없음, 깨진 JSON, STALE |
| `TopologyController` | `@WebMvcTest` 슬라이스 | 응답 형태 |
| 프록시 | CI의 `deploy/proxy_test.py`. 임시 프록시와 시험용 컨테이너를 띄운다. | 허용한 값, 허용하지 않은 경로와 메서드 |
| 수집기 | CI의 `shellcheck`(`koalaman/shellcheck:v0.11.0`), 홈서버에서 1회 실행 | 문법, 출력 형식 |
| 화면 | Vitest, Testing Library | 구역 판정, 배지, 배너, 상세 패널, 갱신 주기, API 실패 시 마지막 화면 유지 |
| 배치 함수 | Vitest 순수 단위 테스트 | 구역 순서, 상자 겹침 없음, 선이 상자를 지나지 않음, 같은 입력에 같은 좌표 |

픽셀 단위 렌더링 결과는 테스트하지 않는다.

### 8.3 품질 게이트

1. `./gradlew build`를 실행한다. 이 명령은 테스트와 kotlinter를 포함한다.
2. `npm run typecheck`를 실행한다.
3. `npm run lint`를 실행한다.
4. `npm run test`를 실행한다.
5. `npm run build`를 실행한다.

## 9. 인수 기준 (EARS)

- **AC-01**: 사용자가 로그인을 거쳐 앱의 도메인을 열면, 앱은 compose 프로젝트별로 컨테이너를 묶은 개괄도를 표시해야 한다.
- **AC-02**: 앱은 각 컨테이너 노드에 실행 상태와 health를 표시해야 한다.
- **AC-03**: 앱은 컨테이너마다 연결된 네트워크와 마운트된 볼륨을 표시해야 한다.
- **AC-04**: 호스트 포트가 컨테이너에 매핑되어 있으면, 앱은 그 포트의 대상 컨테이너와 노출 범위를 표시해야 한다.
- **AC-05**: 앱은 실행 중인 systemd 서비스와 그 서비스의 리스닝 포트를 표시해야 한다.
- **AC-06**: Prometheus가 응답하면, 앱은 컨테이너별 CPU %와 메모리를 표시해야 한다. 앱은 호스트 CPU, 메모리, 디스크 사용률도 표시해야 한다.
- **AC-07**: 사용자가 컨테이너를 선택하면, 앱은 상세 패널에 그 컨테이너의 속성과 연결 관계를 표시해야 한다.
- **AC-08**: 화면이 보이는 동안, 앱은 15초마다 데이터를 갱신해야 한다. 앱은 마지막 갱신 시각을 표시해야 한다.
- **AC-09**: 출처 하나가 실패하면, 앱은 나머지 출처의 정보를 계속 표시해야 한다. 앱은 실패한 출처를 배지로 표시해야 한다.
- **AC-10**: 호스트 파일이 90초보다 오래되면, 앱은 호스트 출처를 `STALE`로 표시해야 한다.
- **AC-11**: 앱은 Docker 상태를 바꾸는 요청을 보내지 않아야 한다. 프록시는 GET이 아닌 요청에 403을 반환해야 한다.
- **AC-12**: 서버 밖의 기기는 앱의 호스트 포트에 직접 접근할 수 없어야 한다. tailnet 기기도 같다.
- **AC-13**: Nginx가 도메인 요청을 컨테이너로 넘기면, 앱은 그 도메인과 대상 컨테이너를 잇는 경로를 표시해야 한다.
- **AC-14**: 프록시는 앱이 쓰는 조회 세 가지만 받아야 한다. 프록시는 앱이 읽는 값만 돌려주고, 나머지 조회에 403을 반환해야 한다.

## 10. 후보 (이번 범위 아님)

1. 노출 범위 레인 보기 (시안 C).
2. Tailscale 피어 표시.
3. 이상 상태 알림. 예: 컨테이너가 exited로 바뀜, 새 PUBLIC 포트가 생김.
