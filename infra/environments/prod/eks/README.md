# 4팀 EKS

이 루트는 `team04-prod-eks`, 관리형 노드 그룹, SSM 관리용 EC2, ECR 및 앱 CI 역할을 관리합니다. 공통 태그는 provider에서 관리합니다. `Team=34` · `Project=omwomeok` · `Environment=prod` · `Owner`는 루트 담당자 · `ManagedBy=terraform`입니다. EBS CSI가 생성하는 볼륨은 `ManagedBy=kubernetes`로 태그합니다.

- EKS Service CIDR은 `172.20.0.0/16`입니다.
- 관리용 EC2 역할은 `team04-prod-admin-ec2`, Pod Identity 역할은 `team04-prod-pod-<service_account>`입니다.
- CI 역할 `team04-prod-gha-ecr-push`는 `<github_org>/project3-team04-omwomeok-app`의 `main`에만 `team04/omwomeok` ECR push를 허용합니다.
- 기존 로컬 `terraform.tfvars`에 이름만 포함된 `github_actions_subject_prefix`가 있으면 예시 파일의 불변 ID가 포함된 값으로 바꿉니다. GitHub가 보내는 접두사는 `gh api repos/<github_org>/project3-team04-omwomeok-app/actions/oidc/customization/sub --jq .sub_claim_prefix`로 확인합니다.
- AWS Load Balancer Controller는 `team04-prod-tg-eks`의 대상과 EKS·앱 보안 그룹의 인바운드 규칙을 관리합니다. ALB와 리스너·대상 그룹은 hybrid 루트에서 생성합니다.

## AWS 리소스 생성 없이 검증

```sh
terraform fmt -check -recursive environments/prod/eks
terraform -chdir=environments/prod/eks init -backend=false -input=false
terraform -chdir=environments/prod/eks validate
```

## 구축 전 확인

- 과정에서 지정한 AWS 계정, 루트 담당자의 Owner 값, <permissions_boundary>와 Kubernetes 버전에 호환되는 애드온 버전을 입력합니다. state 버킷은 `<tfstate_bucket>`입니다 (12/01 EKS 담당이 CLI 로 생성 · 서울 · 버전 관리 · 암호화 · 공개 차단 · ManagedBy=manual, Notion 「직접 만든 리소스」에 기록). `backend.hcl.example`을 `backend.hcl`로 복사해 `terraform init -backend-config=backend.hcl`로 씁니다. state 키는 `prod/eks/terraform.tfstate`입니다.
- network 루트는 `team04-prod-vpc` (`10.214.0.0/16`), `team04-prod-private-app-a`와 `team04-prod-private-app-c`, `team04-prod-app-sg`를 제공합니다. EKS는 이름과 `Team=34` 태그가 일치하는 리소스를 조회합니다.
- Secrets Manager의 `team04/prod/db`, `team04/prod/omwomeok-api`, `team04/prod/jwt-signing-key`는 준비된 뒤 `enable_app_data_access`를 켭니다.
- 사진 버킷 `<s3_bucket>`은 두 환경이 함께 사용합니다 (ADR-004 B안). 기존 EKS의 `terraform.tfvars`에는 `image_bucket_name = "<s3_bucket>"`을 반영합니다. EKS 앱의 Pod Identity로 이 버킷의 객체만 읽고 쓰고 삭제할 수 있습니다.
- 노드는 3대로 시작해 최대 4대입니다 (ADR-012). 낮에는 Cluster Autoscaler (Pod Identity 역할 `team04-prod-pod-cluster-autoscaler`, 팀 노드 그룹의 Auto Scaling 그룹만 조절) 가 desired 를 바꾸고, Terraform 은 처음 만들 때만 min · desired 를 정합니다 (`ignore_changes`). 19시 정지 · 09시 시작은 런북 절차로 Autoscaler 를 끈 뒤 노드를 0 으로, 노드를 3 으로 올린 뒤 Autoscaler 를 켭니다.
