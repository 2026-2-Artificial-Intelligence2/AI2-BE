#!/usr/bin/env bash
# 진행 중인 판이 끝날 때까지 기다렸다가 새 이미지로 바꾼다(방은 게임 서버 메모리에만 있어서 다시 켜면 사라진다).
#   ./deploy.sh              점검 대기를 켜고(새 방·새 판 막기, 모두에게 공지) 진행 중인 판이 끝나면 전부 바꾼다
#   ./deploy.sh --web-only   화면(web)만 바꾼다. 판이 끊기지 않으므로 기다리지 않는다
#   ./deploy.sh --now        기다리지 않고 바로 바꾼다(진행 중인 판이 사라진다)
#   MAX_WAIT_MINUTES=30 ./deploy.sh   기다리는 최대 시간(기본 65분, 가장 긴 판이 60분). 넘으면 점검 대기를 풀고 그만둔다
#   MESSAGE="…" ./deploy.sh  공지 문구를 바꾼다
# .env의 ADMIN_TOKEN이 필요하다(관리자 API로 진행 중인 판 수를 본다).
set -euo pipefail
cd "$(dirname "$0")"

env_value() { grep -E "^$1=" .env 2>/dev/null | tail -1 | cut -d= -f2- | sed -e 's/^"//' -e 's/"$//'; }

mode=all
case "${1:-}" in
  --web-only) mode=web ;;
  --now) mode=now ;;
  "") ;;
  *) echo "모르는 옵션: $1 (--web-only, --now)"; exit 2 ;;
esac

if [ "$mode" = web ]; then
  docker compose pull web
  docker compose up -d web
  echo "화면만 바꿨어요."
  exit 0
fi

token="$(env_value ADMIN_TOKEN)"
site="$(env_value SITE_ADDRESS | cut -d, -f1 | tr -d ' ')"
case "$site" in
  ""|:*) base="http://localhost:$(env_value HTTP_PORT | grep . || echo 80)" ;;
  http://*|https://*) base="$site" ;;
  *) base="https://$site" ;;
esac

api() {  # api METHOD PATH [JSON] — 토큰이 명령줄(ps)에 보이지 않게 헤더를 파일 설명자로 넘긴다
  local method="$1" path="$2" body="${3:-}"
  if [ -n "$body" ]; then
    curl -fsS -X "$method" -H @<(printf 'Authorization: Bearer %s\n' "$token") \
      -H 'Content-Type: application/json' --data "$body" "$base$path"
  else
    curl -fsS -X "$method" -H @<(printf 'Authorization: Bearer %s\n' "$token") "$base$path"
  fi
}

playing() { api GET /admin/api/status | python3 -c 'import json,sys; print(json.load(sys.stdin)["playingRooms"])'; }

if [ "$mode" = all ]; then
  if [ -z "$token" ]; then
    echo ".env에 ADMIN_TOKEN이 없어 진행 중인 판을 확인할 수 없어요. 넣은 뒤 'docker compose up -d server'로 한 번 다시 띄우거나 --now로 바꾸세요."
    exit 1
  fi
  echo "새 이미지를 미리 받아요."
  docker compose pull
  message="${MESSAGE:-}"
  payload="$(python3 -c 'import json,sys; print(json.dumps({"on": True, "message": sys.argv[1] or None}))' "$message")"
  api POST /admin/api/maintenance "$payload" >/dev/null
  echo "점검 대기를 켰어요(새 방·새 판 막음, 접속한 모두에게 공지)."
  deadline=$(( $(date +%s) + ${MAX_WAIT_MINUTES:-65} * 60 ))
  while :; do
    count="$(playing)"
    [ "$count" = 0 ] && break
    if [ "$(date +%s)" -ge "$deadline" ]; then
      api POST /admin/api/maintenance '{"on": false}' >/dev/null
      echo "기다리는 시간이 지나 점검 대기를 풀고 그만뒀어요(진행 중인 판 ${count}개). 나중에 다시 하거나 --now를 쓰세요."
      exit 1
    fi
    echo "$(date +%H:%M:%S) 진행 중인 판 ${count}개가 끝나길 기다리는 중…"
    sleep 20
  done
  echo "진행 중인 판이 없어요. 서버를 바꿔요."
else
  docker compose pull
fi

docker compose up -d
for _ in $(seq 1 60); do
  if curl -fsS "$base/health" >/dev/null 2>&1; then
    # 이미지가 그대로여서 서버가 다시 켜지지 않았으면 점검 대기가 남아 있으므로 푼다.
    [ -n "$token" ] && api POST /admin/api/maintenance '{"on": false}' >/dev/null 2>&1 || true
    echo "새 서버가 켜졌어요. 점검 대기도 풀렸어요."
    exit 0
  fi
  sleep 3
done
echo "3분이 지나도 /health가 답하지 않아요. 'docker compose logs --tail 100 server'를 확인하세요."
exit 1
