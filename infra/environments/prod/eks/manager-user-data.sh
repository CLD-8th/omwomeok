#!/bin/bash
set -euo pipefail

# NAT가 켜져 있어야 내려받을 수 있다. SSH 키나 비밀 값은 사용하지 않는다.
# AL2023 기본 curl-minimal을 사용한다. curl 전체 패키지를 추가하면 충돌한다.
dnf install -y git tar gzip
systemctl enable --now amazon-ssm-agent

work_dir=$(mktemp -d)
trap 'rm -rf "$work_dir"' EXIT
cd "$work_dir"
# 클러스터 (Kubernetes 1.37) 와 같은 마이너 버전 · kubectl 은 클러스터와 ±1 마이너까지만 지원
kubectl_version=v1.37.3
curl --fail --silent --show-error --location --retry 3 \
  "https://dl.k8s.io/release/${kubectl_version}/bin/linux/amd64/kubectl" -o kubectl
curl --fail --silent --show-error --location --retry 3 \
  "https://dl.k8s.io/release/${kubectl_version}/bin/linux/amd64/kubectl.sha256" -o kubectl.sha256
printf '%s  kubectl\n' "$(cat kubectl.sha256)" | sha256sum --check
install -m 0755 kubectl /usr/local/bin/kubectl
kubectl version --client
# AL2023에는 AWS CLI v2가 기본 포함된다. Session Manager 셸에서 aws --version 확인.
