#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
export PATH="$PWD/../../.tools/bin:$PATH"
export AWS_PROFILE=sunnytech-4648 AWS_REGION=ap-southeast-2 AWS_DEFAULT_REGION=ap-southeast-2
terraform fmt -check -recursive
printf 'AWS Settings에서 확인한 대상 프로젝트 계정 ID 12자리: '
read -r expected
[[ "$expected" =~ ^[0-9]{8}4648$ ]] || { echo '대상 계정 번호를 확인하세요.' >&2; exit 1; }
actual=$(aws sts get-caller-identity --profile "$AWS_PROFILE" --query Account --output text)
[[ "$actual" == "$expected" ]] || { echo 'AWS 계정 불일치' >&2; exit 1; }
export TF_WORKSPACE=default
bucket=sunnytech-network-state-f2b63944d1d95df5
aws s3api head-object --bucket "$bucket" --expected-bucket-owner "$expected" \
  --key network/terraform.tfstate >/dev/null
terraform -chdir=network init -input=false -lockfile=readonly \
  -backend-config="bucket=$bucket" -backend-config="allowed_account_ids=[\"$expected\"]"
terraform -chdir=network state list | grep -Fx 'aws_vpc.main' >/dev/null || {
  echo '기존 VPC 상태를 찾을 수 없습니다. 작업을 중단합니다.' >&2
  exit 1
}
terraform -chdir=network validate
terraform -chdir=network test
aws ec2 describe-availability-zones --region "$AWS_REGION" --query 'AvailabilityZones[].ZoneName' --output text
terraform -chdir=network plan -input=false -detailed-exitcode -var="allowed_account_id=$expected"
