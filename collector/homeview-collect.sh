#!/usr/bin/env bash
# homeview 수집기 (SPEC-HV-001 3.1, 7.3)
# 리스닝 TCP 포트, 실행 중인 systemd 서비스, Nginx 도메인 경로를 호스트 파일로 쓴다.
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
  systemctl list-units --type=service --state=running --output=json | jq '[.[] | {unit, active, sub, description}]'
}

# Nginx 설정(nginx -T)에서 "도메인<TAB>대상" 줄을 뽑는다. 설정 원문은 밖으로 내보내지 않는다.
nginx_routes() {
  awk '
    function resolve(target) {
      sub(/^https?:\/\//, "", target)
      sub(/\/.*$/, "", target)
      if (target in vars) target = vars[target]
      return target
    }
    { sub(/(^|[ \t])#.*$/, ""); text = text " " $0 }
    END {
      while (match(text, /[;{}]/)) {
        stmt = substr(text, 1, RSTART - 1)
        delim = substr(text, RSTART, 1)
        text = substr(text, RSTART + 1)
        gsub(/["\047]/, "", stmt)
        gsub(/^[ \t]+|[ \t]+$/, "", stmt)
        n = split(stmt, word, /[ \t]+/)
        if (delim == "{") {
          depth++
          if (stmt == "server") { server = depth; names = "" }
          if (word[1] == "upstream") { upstream = word[2]; upstream_depth = depth }
        } else if (delim == "}") {
          if (depth == server) {
            count = split(names, name, " ")
            for (i = 1; i <= count; i++)
              for (t = 1; t <= targets; t++) { routes++; domain[routes] = name[i]; dest[routes] = target[t] }
            server = 0
            targets = 0
            split("", vars)
          }
          if (depth == upstream_depth) upstream_depth = 0
          depth--
        } else if (server) {
          if (word[1] == "server_name")
            for (i = 2; i <= n; i++) if (word[i] != "_" && word[i] !~ /^~/) names = names " " word[i]
          if (word[1] == "set") vars[word[2]] = word[3]
          if (word[1] == "proxy_pass") target[++targets] = resolve(word[2])
        } else if (upstream_depth && word[1] == "server" && !(upstream in group)) {
          group[upstream] = word[2]
        }
      }
      for (r = 1; r <= routes; r++) {
        if (dest[r] in group) dest[r] = group[dest[r]]
        line = domain[r] "\t" dest[r]
        if (!(line in seen)) { seen[line] = 1; print line }
      }
    }'
}

# 실행 중인 Nginx 컨테이너마다 경로를 읽는다. Docker가 없거나 멈춰 있으면 빈 배열이다.
routes() {
  local name image domain upstream
  while IFS=$'\t' read -r name image; do
    [[ $image =~ (^|/)nginx(:|@|$) ]] || continue
    while IFS=$'\t' read -r domain upstream; do
      jq -cn --arg domain "$domain" --arg upstream "$upstream" --arg proxy "$name" \
        '{domain: $domain, upstream: $upstream, proxy: $proxy}'
    done < <(timeout 5 docker exec "$name" nginx -T 2>/dev/null </dev/null | nginx_routes)
  done < <(timeout 5 docker ps --format '{{.Names}}\t{{.Image}}' 2>/dev/null) | jq -s '.'
}

snapshot_at=$(date --iso-8601=seconds)
listeners_json=$(listeners)
services_json=$(services)
routes_json=$(routes)

# 같은 디렉터리의 임시 파일에 쓰고 mv로 바꾼다. 앱은 반쯤 쓴 파일을 읽지 않는다 (SPEC 2.2-4).
tmp=$(mktemp "$out_dir/.host.json.XXXXXX")
trap 'rm -f "$tmp"' EXIT
jq -n \
  --arg snapshotAt "$snapshot_at" \
  --arg hostname "$(hostname)" \
  --argjson listeners "$listeners_json" \
  --argjson services "$services_json" \
  --argjson routes "$routes_json" \
  '{snapshotAt: $snapshotAt, hostname: $hostname, listeners: $listeners, services: $services, routes: $routes}' > "$tmp"
chmod 0644 "$tmp"
mv -f "$tmp" "$out_file"
