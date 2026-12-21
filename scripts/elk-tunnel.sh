#!/usr/bin/env bash
set -euo pipefail
export AWS_PROFILE=sunnytech-prod AWS_REGION=ap-southeast-2 AWS_PAGER=''
id=$(aws cloudformation describe-stacks --stack-name sunnytech-elk-prod --query "Stacks[0].Outputs[?OutputKey=='InstanceId'].OutputValue | [0]" --output text)
[[ $id =~ ^i-[0-9a-f]+$ ]] || exit 1
port=${1:-15601}
[[ $port =~ ^[1-9][0-9]{3,4}$ ]] && ((port >= 1024 && port <= 65535)) || exit 2
echo "Kibana https://127.0.0.1:$port"
exec aws ssm start-session --target "$id" --document-name AWS-StartPortForwardingSession --parameters "portNumber=5601,localPortNumber=$port"
