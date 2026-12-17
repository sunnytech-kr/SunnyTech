#!/usr/bin/env bash
set -euo pipefail
export AWS_REGION=ap-southeast-2
cd "$(dirname "$0")"
account=$(aws sts get-caller-identity --query Account --output text)
[[ $account == 672201894648 ]]
existing=$(aws iam list-open-id-connect-providers --query "OpenIDConnectProviderList[?ends_with(Arn,'/token.actions.githubusercontent.com')].Arn" --output text)
create=no
if [[ -n $existing ]]; then
  owner=$(aws cloudformation list-stacks --query "StackSummaries[?StackName=='SunnyTechRelease' && StackStatus!='DELETE_COMPLETE'].StackName" --output text)
  if [[ -n $owner ]]; then
    create=$(aws cloudformation describe-stacks --stack-name SunnyTechRelease --query "Stacks[0].Parameters[?ParameterKey=='ExistingProvider'].ParameterValue" --output text)
  else
    create=yes
  fi
fi
file=$(mktemp)
trap 'rm -f "$file"' EXIT
python3 stack.py > "$file"
aws cloudformation deploy --stack-name SunnyTechRelease --template-file "$file" \
  --capabilities CAPABILITY_NAMED_IAM --no-fail-on-empty-changeset \
  --parameter-overrides AppRole=sunnytech-app-ec2 AiRole=sunnytech-ai-ec2 \
  AppInstance=i-0639d4338c37dc85c AiInstance=i-05e534d6d96757c6c ExistingProvider="$create"
