#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
export PATH="$PWD/../../.tools/bin:$PATH"
export AWS_PROFILE=sunnytech-4648 AWS_REGION=ap-southeast-2
printf 'AWS Settings에서 확인한 대상 계정 ID 12자리: '
read -r TF_VAR_allowed_account_id
[[ "$TF_VAR_allowed_account_id" =~ ^[0-9]{8}4648$ ]] || exit 1
export TF_VAR_allowed_account_id
actual=$(aws sts get-caller-identity --query Account --output text)
[[ "$actual" == "$TF_VAR_allowed_account_id" ]] || { echo 'AWS 계정 불일치'; exit 1; }
terraform init -input=false -lockfile=readonly
terraform fmt -check -recursive
terraform validate
terraform plan -no-color -input=false -detailed-exitcode -var="allowed_account_id=$actual"
if result=$(terraform plan -no-color -input=false -var=allowed_account_id=000000000000 2>&1); then
  echo '허용 목록 외 계정 차단 실패'
  exit 1
fi
grep -Eiq 'not allowed|not in (the )?allowed|forbidden account|not a permitted account' <<<"$result" || { printf '%s\n' "$result"; exit 1; }
echo '계정 제한 검증 완료'
