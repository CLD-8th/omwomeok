#!/bin/bash
# 노드를 배정받지 못한 앱 Pod 수를 30초마다 CloudWatch 로 보냄 (team04/onprem · PendingPods)
# phase=Pending 전체를 세지 않음 : 비밀값 · 이미지 문제로 못 뜨는 Pod 도 Pending 이라 과부하로 오인해 전환됨
set -uo pipefail

PROM=${PROM:-http://prometheus-server.monitoring}
API=${API:-https://kubernetes.default.svc}
SA=/var/run/secrets/kubernetes.io/serviceaccount

# 대기 Pod 가 없으면 지표 자체가 없음 → kube-state-metrics 가 살아 있을 때만 0 으로 봄 (죽었으면 빈 값 → 예비 경로)
QUERY='sum(kube_pod_status_unschedulable{namespace="omwomeok",pod=~"omwomeok-api-.*"}) or 0 * count(kube_pod_info)'

from_prometheus() {
  curl -fsS -m 5 -G "$PROM/api/v1/query" --data-urlencode "query=$QUERY" |
    sed -nE 's/.*"value":\[[^,]+,"([0-9]+)"\].*/\1/p'
}

from_kubernetes() {
  local pods
  pods=$(curl -fsS -m 5 --cacert "$SA/ca.crt" -H "Authorization: Bearer $(<"$SA/token")" -G \
    "$API/api/v1/namespaces/omwomeok/pods" \
    --data-urlencode 'labelSelector=app.kubernetes.io/name=omwomeok-api' \
    --data-urlencode 'fieldSelector=spec.nodeName=,status.phase=Pending') || return
  grep -oE '"phase": ?"Pending"' <<<"$pods" | wc -l | tr -d ' '
}

while true; do
  source=prometheus
  n=$(from_prometheus)
  if [[ -z $n ]]; then
    source=kubernetes
    n=$(from_kubernetes)
  fi

  # 둘 다 실패하면 보내지 않음 : 0 을 보내면 정상으로 보임 · 값이 끊기면 Slack 으로 알림 (ADR-005)
  if [[ -z $n ]]; then
    echo "pending=unknown (not sent)"
  elif aws cloudwatch put-metric-data --namespace team04/onprem --metric-name PendingPods --unit Count --value "$n" \
    --cli-connect-timeout 5 --cli-read-timeout 10; then
    echo "pending=$n source=$source sent"
  else
    echo "pending=$n source=$source send failed"
  fi
  sleep 30
done
