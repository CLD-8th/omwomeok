variable "ecr_repository_name" {
  description = "4팀 앱의 ECR 저장소 이름"
  type        = string
  default     = "team04/omwomeok"

  validation {
    condition     = var.ecr_repository_name == "team04/omwomeok"
    error_message = "룰북에서 정한 ECR 경로는 team04/omwomeok입니다."
  }
}

variable "github_actions_subject_prefix" {
  description = "GitHub OIDC sub의 조직·저장소 이름 및 불변 ID 접두사. 뒤에 :ref:refs/heads/<branch>가 붙는다"
  type        = string
  default     = "repo:<github_org>@320804158/project3-team04-omwomeok-app@1468242900"

  validation {
    condition     = var.github_actions_subject_prefix == "repo:<github_org>@320804158/project3-team04-omwomeok-app@1468242900"
    error_message = "OIDC 접두사는 조직·저장소의 불변 ID가 포함된 4팀 앱 저장소 값으로 지정합니다. terraform.tfvars.example을 확인하세요."
  }
}

variable "github_actions_branch" {
  description = "OIDC를 허용할 브랜치. environment/PR/tag 토큰은 이 조건에서 허용하지 않음"
  type        = string
  default     = "main"

  validation {
    condition     = var.github_actions_branch == "main"
    error_message = "룰북에 따라 배포 역할은 main 브랜치만 사용할 수 있습니다."
  }
}

variable "aws_region" {
  description = "팀에서 사용하는 서울 리전"
  type        = string
  default     = "ap-northeast-2"

  validation {
    condition     = var.aws_region == "ap-northeast-2"
    error_message = "팀 설계의 리전은 ap-northeast-2입니다."
  }
}

variable "aws_account_id" {
  description = "실제 배포 대상 AWS 계정 ID. 다른 계정에 적용하는 실수를 막습니다."
  type        = string

  validation {
    condition     = can(regex("^[0-9]{12}$", var.aws_account_id))
    error_message = "12자리 AWS 계정 ID를 입력하세요."
  }
}

variable "owner_student_id" {
  description = "리소스 소유자 태그에 사용할 수강생 식별자"
  type        = string

  validation {
    condition     = can(regex("^[A-Za-z0-9][A-Za-z0-9_-]{0,63}$", var.owner_student_id)) && !startswith(var.owner_student_id, "REPLACE")
    error_message = "Owner에 확인된 식별자를 입력하세요."
  }
}

variable "permissions_boundary_arn" {
  description = "기존 <permissions_boundary> 정책의 실제 ARN (정책 경로 포함)"
  type        = string

  validation {
    condition     = can(regex("^arn:aws:iam::[0-9]{12}:policy/(.*/)?<permissions_boundary>$", var.permissions_boundary_arn))
    error_message = "<permissions_boundary> 정책 ARN을 입력하세요."
  }
}

variable "image_bucket_name" {
  description = "두 환경이 함께 쓰는 사진 버킷 이름 (ADR-004 B안, team04-<용도>-<만든 날짜>). EKS 앱에 읽기 · 쓰기 · 삭제를 준다. 준비 전에는 null."
  type        = string
  default     = null
}

variable "kubernetes_version" {
  description = "1.37 (EKS 기본 · 표준 지원 2027-12 · 온프레미스 kubeadm 과 같은 버전으로 맞춤, 12/01). 변경 시 지원 종료일과 애드온 호환성을 재확인합니다."
  type        = string
  default     = "1.37"

  validation {
    condition     = var.kubernetes_version == "1.37"
    error_message = "1.37 기준입니다 (온프레미스와 같은 버전). 다른 버전은 호환성 검토 후 코드와 함께 변경하세요."
  }
}

variable "addon_versions" {
  description = "서울 리전에서 Kubernetes 1.37 호환성을 확인한 애드온 버전 6개. 임의로 만들지 않습니다."
  type        = map(string)

  validation {
    condition = (
      toset(keys(var.addon_versions)) == toset([
        "vpc-cni", "coredns", "kube-proxy", "eks-pod-identity-agent", "aws-ebs-csi-driver", "metrics-server"
      ]) && alltrue([for version in values(var.addon_versions) : can(regex("^v[0-9]+\\.[0-9]+\\.[0-9]+-eksbuild\\.[0-9]+$", version))])
    )
    error_message = "필수 애드온 6개에 호환되는 vX.Y.Z-eksbuild.N 형식의 실제 버전을 모두 지정하세요."
  }
}

variable "node_desired_size" {
  description = "처음 만들 때의 노드 수 (min · desired). 그 뒤 desired 는 Cluster Autoscaler 가 바꾸고, 19시 정지 · 09시 시작은 런북 절차로 바꾼다 (ADR-012). 최대는 4대."
  type        = number
  default     = 3

  validation {
    condition     = contains([0, 2, 3, 4], var.node_desired_size)
    error_message = "노드 수는 0, 2, 3, 4 중 하나입니다."
  }
}

variable "team_access_entries" {
  description = "선택 입력: 추가 접속자의 IAM ARN과 승인된 EKS 정책. 처음에는 비워 두고 관리용 EC2로 접속하며, 팀원은 나중에 최대 4명까지 추가합니다."
  type = map(object({
    principal_arn = string
    policy_name   = string
  }))
  default  = {}
  nullable = false

  validation {
    condition = length(var.team_access_entries) <= 4 && length(distinct([
      for entry in values(var.team_access_entries) : entry.principal_arn
      ])) == length(var.team_access_entries) && alltrue([
      for entry in values(var.team_access_entries) :
      can(regex("^arn:aws:iam::[0-9]{12}:(user|role)/.+$", entry.principal_arn)) &&
      contains(["AmazonEKSClusterAdminPolicy", "AmazonEKSAdminPolicy", "AmazonEKSEditPolicy", "AmazonEKSViewPolicy"], entry.policy_name)
    ])
    error_message = "추가 접속자는 0~4명으로, 서로 다른 IAM user/role ARN과 허용된 EKS 정책을 지정하세요. STS 세션 ARN은 사용할 수 없습니다."
  }
}

variable "enable_app_data_access" {
  description = "앱 데이터 연동 단계에서만 true. 초기 클러스터 구축은 앱 비밀을 조회하거나 ESO/앱 데이터 권한을 부여하지 않습니다."
  type        = bool
  default     = false
  nullable    = false
}

variable "db_secret_kms_key_arn" {
  description = "DB 비밀이 고객 관리 KMS 키로 암호화된 경우만 키 ARN 입력. AWS 관리 키 사용 시 null."
  type        = string
  default     = null
  nullable    = true
}

variable "team_tag" {
  description = "과정에서 4팀에 배정한 Team 태그 값"
  type        = string
  nullable    = false

  validation {
    condition     = var.team_tag == "34"
    error_message = "룰북에서 정한 4팀 Team 태그 값은 34입니다."
  }
}
