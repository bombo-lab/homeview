#!/usr/bin/env bash
# homeview 수집기 (SPEC-HV-001 3.1, 7.3)
# 리스닝 TCP 포트와 실행 중인 systemd 서비스를 호스트 파일로 쓴다.
# root로 실행해야 다른 사용자 프로세스의 포트 소유자가 보인다.
set -euo pipefail

out_dir=${HOMEVIEW_OUT_DIR:-/var/lib/homeview}
out_file="$out_dir/host.json"
owner_pattern='\(\("([^"]+)",pid=([0-9]+)'

# ss -tlnpH 한 줄: State Recv-Q Send-Q Local Peer Process
listeners() {
  local local_addr process address port name pid unit
  while read -r _ _ _ local_addr _ process; do
    address=${local_addr%:*}
    port=${local_addr##*:}
    # IPv6 대괄호를 뗀다. zone 표기가 붙으면 "[fe80::1]%eth0" 형식이다.
    address=${address//[\[\]]/}
    name=""
    pid=""
    if [[ ${process:-} =~ $owner_pattern ]]; then
      name=${BASH_REMATCH[1]}
      pid=${BASH_REMATCH[2]}
    fi
    unit=""
    if [[ -n $pid ]]; then
      unit=$(ps -o unit= -p "$pid" | tr -d '[:space:]') || unit=""
    fi
    jq -cn --arg address "$address" --argjson port "$port" --arg name "$name" --arg pid "$pid" --arg unit "$unit" '{
      proto: "tcp",
      address: $address,
      port: $port,
      process: (if $name == "" then null else $name end),
      pid: (if $pid == "" then null else ($pid | tonumber) end),
      unit: (if $unit == "" or $unit == "-" then null else $unit end)
    }'
  done < <(ss -tlnpH) | jq -s '.'
}

services() {
  systemctl list-units --type=service --state=running --output=json | jq '[.[] | {unit, active, sub}]'
}

snapshot_at=$(date --iso-8601=seconds)
listeners_json=$(listeners)
services_json=$(services)

# 같은 디렉터리의 임시 파일에 쓰고 mv로 바꾼다. 앱은 반쯤 쓴 파일을 읽지 않는다 (SPEC 2.2-4).
tmp=$(mktemp "$out_dir/.host.json.XXXXXX")
trap 'rm -f "$tmp"' EXIT
jq -n \
  --arg snapshotAt "$snapshot_at" \
  --arg hostname "$(hostname)" \
  --argjson listeners "$listeners_json" \
  --argjson services "$services_json" \
  '{snapshotAt: $snapshotAt, hostname: $hostname, listeners: $listeners, services: $services}' > "$tmp"
chmod 0644 "$tmp"
mv -f "$tmp" "$out_file"
