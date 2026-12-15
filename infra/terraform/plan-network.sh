#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
export PATH="$PWD/../../.tools/bin:$PATH"
export AWS_PROFILE=sunnytech-4648 AWS_REGION=ap-southeast-2 AWS_DEFAULT_REGION=ap-southeast-2
terraform fmt -check -recursive
terraform -chdir=network init -input=false -lockfile=readonly
terraform -chdir=network validate
terraform -chdir=network test
printf 'AWS Settings에서 확인한 대상 프로젝트 계정 ID 12자리: '
read -r expected
[[ "$expected" =~ ^[0-9]{8}4648$ ]] || { echo '대상 계정 번호를 확인하세요.' >&2; exit 1; }
actual=$(aws sts get-caller-identity --profile "$AWS_PROFILE" --query Account --output text)
[[ "$actual" == "$expected" ]] || { echo 'AWS 계정 불일치' >&2; exit 1; }
aws ec2 describe-availability-zones --region "$AWS_REGION" --query 'AvailabilityZones[].ZoneName' --output text
terraform -chdir=network plan -input=false -var="allowed_account_id=$expected"
