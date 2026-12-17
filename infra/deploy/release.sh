#!/usr/bin/env bash
set -euo pipefail
name=/sunnytech/release/ghcr
for digest in "$API" "$AI" "$BATCH"; do [[ $digest =~ ^sha256:[0-9a-f]{64}$ ]]; done
outputs=$(aws cloudformation describe-stacks --stack-name SunnyTechRelease --query 'Stacks[0].Outputs')
deploy() {
  local host=$1 digest=$2 instance id status
  instance=$(jq -er --arg key "${host}Instance" '.[]|select(.OutputKey==$key)|.OutputValue' <<< "$outputs")
  if [[ $host == Ai ]]; then
    local state
    state=$(aws ec2 describe-instances --instance-ids "$instance" --query 'Reservations[0].Instances[0].State.Name' --output text)
    if [[ $state == stopped ]]; then
      echo "::warning::AI instance stopped, rerun release after starting it"
      echo "AI skipped (stopped). Re-run this release after startup." >> "$GITHUB_STEP_SUMMARY"
      return 0
    fi
    [[ $state == running ]] || return 1
  fi
  id=$(aws ssm send-command --document-name "SunnyTech-Deploy$host" --timeout-seconds 90 \
    --instance-ids "$instance" --parameters "Digest=$digest,Batch=$BATCH,Actor=$GITHUB_ACTOR" \
    --query Command.CommandId --output text)
  echo "$host command $id"
  for ((i=0; i<140; i++)); do
    sleep 10
    status=$(aws ssm get-command-invocation --command-id "$id" --instance-id "$instance" \
      --query Status --output text) || continue
    case "$status" in
      Success) echo "$host healthy"; return 0 ;;
      Pending|InProgress|Delayed) ;;
      *) echo "::error::$host $status (inspect command $id in SSM)"; return 1 ;;
    esac
  done
  return 1
}
token_file=$(mktemp)
trap 'rm -f "$token_file"; aws ssm delete-parameter --name "$name"' EXIT
printf '%s' "$GH_TOKEN" > "$token_file"
aws ssm put-parameter --name "$name" --type SecureString --overwrite --value "file://$token_file"
rm -f "$token_file"
unset GH_TOKEN
deploy Ai "$AI"
deploy App "$API"
