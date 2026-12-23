#!/usr/bin/env bash
# 전환 점검 · 발표 녹화용 /version 감시
#   1초마다 ALB 의 /version 을 불러 시각 · 응답 환경 · 버전을 한 줄씩 찍는다.
#   응답 환경이 바뀌면 (onprem -> eks 등) 표시하고, T0 부터 몇 초 걸렸는지 보여 준다.
#   장애를 내는 순간 이 창에서 Enter 를 누르면 그 시각이 T0 이 된다.
#
# 사용: AWS_PROFILE=team04 scripts/watch-version.sh            (ALB 로 바로)
#       AWS_PROFILE=team04 EDGE=1 scripts/watch-version.sh     (CloudFront 로, 사용자와 같은 길)
#   주소를 직접 주려면: URL=https://도메인/version scripts/watch-version.sh
#   CloudFront 로 볼 때 원본이 5xx 면 점검 페이지가 오므로 "점검 페이지" 로 따로 표시한다.
# 화면에는 주소를 찍지 않는다 (녹화에 ALB 주소가 남지 않게). 기록은 ./watch-version-<시각>.log

set -u

if [ -z "${URL:-}" ] && [ -n "${EDGE:-}" ]; then
  site=$(terraform -chdir="$(dirname "$0")/../environments/prod/edge" output -raw site_url 2>/dev/null) \
    || { echo "CloudFront 주소를 못 가져옴 (edge 루트 terraform init · AWS_PROFILE=team04 확인)"; exit 1; }
  URL="$site/version"
  # 터널이 끊기면 ALB 가 죽은 대상에 연결을 시도하다 약 10초 뒤 5xx 를 주고, 그때 CloudFront 가 점검 페이지로 바꾼다
  MAXT=${MAXT:-15}
fi
MAXT=${MAXT:-2}
if [ -z "${URL:-}" ]; then
  dns=$(aws elbv2 describe-load-balancers --region ap-northeast-2 --names team04-prod-alb \
        --query 'LoadBalancers[0].DNSName' --output text) || { echo "ALB 주소를 못 가져옴 (AWS_PROFILE=team04 확인)"; exit 1; }
  URL="http://$dns/version"
fi

log="watch-version-$(date +%Y%m%d-%H%M%S).log"
green=$'\e[32m'; yellow=$'\e[33m'; red=$'\e[31m'; magenta=$'\e[35m'; bold=$'\e[1m'; off=$'\e[0m'

t0=""; last_env=""; last_change=""
echo "감시 시작 $(date +%H:%M:%S) · Enter = T0 (장애 시각) 표시 · Ctrl+C = 끝 · 기록: $log" | tee -a "$log"

while :; do
  now=$(date +%s); clock=$(date +%H:%M:%S)
  out=$(curl -s -m "$MAXT" -w $'\n%{http_code} %{time_total}' "$URL")
  code=$(tail -n1 <<<"$out" | cut -d' ' -f1)
  ms=$(tail -n1 <<<"$out" | awk '{printf "%d", $2*1000}')
  body=$(sed '$d' <<<"$out")

  if grep -q '점검 중' <<<"$body"; then
    state="점검페이지"; line="${magenta}점검 페이지 (사용자 화면) HTTP ${code}${off} ${ms}ms"
  elif [ "$code" = "200" ]; then
    env=$(sed -n 's/.*"servedEnv":"\([^"]*\)".*/\1/p' <<<"$body")
    ver=$(sed -n 's/.*"version":"\([^"]*\)".*/\1/p' <<<"$body")
    [ "$env" = "onprem" ] && c=$green || c=$yellow
    state="$env"; line="${c}${env}${off} ${ver} ${ms}ms"
  elif [ "$code" = "000" ]; then
    state="응답없음"; line="${red}응답 없음 (연결 실패 또는 ${MAXT}초 초과)${off}"
  else
    state="HTTP$code"; line="${red}HTTP ${code}${off} ${ms}ms"
  fi

  since=""; [ -n "$t0" ] && since=" T0+$((now - t0))s"
  printf '%s%s  %s\n' "$clock" "$since" "$line"
  printf '%s%s  %s %s %s\n' "$clock" "$since" "$state" "${ver:-}" "$code" >> "$log"

  if [ -n "$last_env" ] && [ "$state" != "$last_env" ]; then
    msg="---- 변경: $last_env -> $state ($clock"
    [ -n "$t0" ] && msg="$msg · T0 부터 $((now - t0))초"
    [ -n "$last_change" ] && msg="$msg · 이전 변경부터 $((now - last_change))초"
    msg="$msg)"
    echo "${bold}${msg}${off}"; echo "$msg" >> "$log"
    last_change=$now
  fi
  last_env=$state; ver=""

  # 1초 기다리는 동안 Enter 가 들어오면 T0 표시
  #   (입력이 끝난 경우 read 가 바로 돌아오므로 그때는 1초 쉰다)
  read -r -t 1 _; rc=$?
  if [ $rc -eq 0 ]; then
    t0=$(date +%s); msg="==== T0 표시 $(date +%H:%M:%S)"
    echo "${bold}${msg}${off}"; echo "$msg" >> "$log"
  elif [ $rc -le 128 ]; then
    sleep 1
  fi
done
