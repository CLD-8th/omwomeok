#!/bin/bash
# 허브 EC2 (Ubuntu 24.04) — WireGuard 설치 · IP 전달 · 허브 키 생성 · wg0 기동
# Peer([Peer] 블록)는 여기서 넣지 않는다 → Session Manager 로 접속해 추가 (README "Peer 추가")
set -euxo pipefail

# EIP 가 붙는 동안 잠깐 네트워크가 흔들릴 수 있어 재시도
for i in $(seq 1 10); do
  apt-get update && break
  sleep 10
done
DEBIAN_FRONTEND=noninteractive apt-get install -y wireguard

# 자기 주소가 아닌 패킷을 전달 (ALB → 온프레미스 Node, 온프레미스 → RDS)
cat > /etc/sysctl.d/90-wg-hub.conf <<'EOF'
net.ipv4.ip_forward = 1
EOF
sysctl --system

# 허브 개인 키 — 이 인스턴스 안에서만 만들고 밖으로 내보내지 않는다
install -d -m 700 /etc/wireguard
if [ ! -f /etc/wireguard/hub.key ]; then
  (umask 077 && wg genkey > /etc/wireguard/hub.key)
  wg pubkey < /etc/wireguard/hub.key > /etc/wireguard/hub.pub
fi

# 개인 키는 설정 파일에 적지 않고 PostUp 으로 읽는다
if [ ! -f /etc/wireguard/wg0.conf ]; then
  (umask 077 && cat > /etc/wireguard/wg0.conf <<'EOF'
[Interface]
Address = ${hub_tunnel_address}
ListenPort = ${listen_port}
PostUp = wg set %i private-key /etc/wireguard/hub.key

# ── Peer 는 아래에 추가 (Node 마다 하나 · AllowedIPs 는 그 Node 의 터널 주소 /32) ──
EOF
  )
fi

systemctl enable --now wg-quick@wg0
