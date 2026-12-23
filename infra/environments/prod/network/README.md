# 4팀 VPC

서울 리전에서 `team04-prod-vpc`(`10.214.0.0/16`)를 구성합니다. EKS 루트는 VPC와 앱 서브넷의 `Name` 태그 및 앱 보안 그룹의 이름을 `Team=34` 조건과 함께 조회합니다. 공통 태그의 담당자는 `<owner_id>`입니다.

| 가용 영역 | 퍼블릭 | 프라이빗 앱 | 프라이빗 데이터 |
|---|---|---|---|
| `ap-northeast-2a` | `team04-prod-public-a` · `10.214.1.0/24` | `team04-prod-private-app-a` · `10.214.16.0/20` | `team04-prod-private-data-a` · `10.214.64.0/24` |
| `ap-northeast-2c` | `team04-prod-public-c` · `10.214.2.0/24` | `team04-prod-private-app-c` · `10.214.32.0/20` | `team04-prod-private-data-c` · `10.214.65.0/24` |

퍼블릭과 앱 서브넷은 각각 라우팅 테이블을 공유합니다. `2a`의 NAT 하나가 두 앱 서브넷의 인터넷 트래픽을 처리합니다. 두 AZ가 NAT 한 개를 공유하므로 `2a`에 문제가 생기면 `2c`도 인터넷 연결을 잃습니다. 퍼블릭 서브넷에는 인스턴스 공인 IP를 자동 할당하지 않습니다. 하이브리드 루트에서 VPN 허브에 EIP를 붙이고 `team04-prod-public-rt`에 WireGuard 대역 경로를 추가합니다.

`team04-prod-app-sg`는 앱 노드에 연결합니다. 수신 규칙은 TargetGroupBinding과 연결 대상별 구성에서 관리합니다.

RDS용 서브넷은 인터넷 기본 경로가 없는 `team04-prod-private-data-rt`를 공유합니다. 처음엔 Redis도 여기 둘 계획이었지만 캐시를 두지 않기로 바꿔서 만들지 않았습니다 (ADR-007). network 루트를 적용한 뒤 hybrid 루트에서 이 라우팅 테이블의 온프레미스 대역 응답 경로를 적용합니다.

## 검토 및 적용

```bash
cd environments/prod/network
cp backend.hcl.example backend.hcl
export AWS_PROFILE=team04
# 팀에 배정된 AWS 계정 ID 입력
read -r TF_VAR_aws_account_id
export TF_VAR_aws_account_id
terraform init -backend-config=backend.hcl
terraform plan -out=tfplan
```

팀 채널에 작업 시작을 알리고, PR의 plan을 팀원 1명 이상에게 확인받은 뒤 운영 시간(09~19시)에 `terraform apply tfplan`을 실행합니다. 적용 뒤에는 [EKS 루트](../eks/README.md)의 plan에서 VPC, 앱 서브넷 두 개, 앱 보안 그룹이 조회되는지 확인합니다.

## NAT 운영

19시 종료 시 EKS 노드를 내린 뒤 `terraform plan -var=nat_enabled=false -out=tfplan`으로 검토합니다. NAT가 켜진 상태라면 앱의 기본 경로, NAT 게이트웨이, NAT용 EIP 3개가 삭제 대상으로 표시됩니다. 적용하면 VPC 및 서브넷을 유지하면서 NAT 요금을 중단할 수 있습니다. 09시 시작 시에는 `terraform plan -var=nat_enabled=true -out=tfplan`으로 같은 3개를 생성하는지 검토하고 적용한 다음 노드를 올립니다. 재생성 시 NAT 공인 IP가 바뀝니다.
