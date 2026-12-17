#!/usr/bin/env bash
# Run host script against disposable files and fake Docker/systemd commands.
set -euo pipefail
cd "$(dirname "$0")"
root=$(mktemp -d)
trap 'rm -rf "$root"' EXIT
export root PATH="$root/bin:$PATH"
mkdir -p "$root"/{bin,opt/sunnytech/production,etc/sunnytech,run}
conf=$root/etc/sunnytech
touch "$root"/opt/sunnytech/production/{app,ai}.yaml "$conf/check-tls.sh"
echo test > "$conf/rds.p12"
echo API_DIGEST=old > "$conf/app.env"
echo AI_DIGEST=old > "$conf/ai.env"
echo BATCH_IMAGE=old > "$conf/batch-image.env"
sed -e "s|/etc/sunnytech|$conf|g" -e "s|/opt/sunnytech|$root/opt/sunnytech|g" -e "s|/run/|$root/run/|g" host.sh > "$root/host"
cat > "$root/bin/mock" <<'MOCK'
#!/usr/bin/env bash
echo "${0##*/} $*" >> "$root/calls"
case "${0##*/} $*" in
  'aws '*) echo dummy ;;
  'docker '*' login '*) cat >/dev/null ;;
  'docker '*' pull '*) [[ $scenario != pull_failure ]] ;;
  'docker compose '*' up '*)
    if [[ $scenario == unhealthy ]] && grep -q sha256 "$root/etc/sunnytech/app.env"; then exit 1; fi ;;
  'docker inspect '*|'docker image inspect '*) echo image ;;
  'systemctl cat '*) echo /app/rds.p12 ;;
  'systemctl show '*) echo inactive ;;
  'systemctl is-active '*) [[ $scenario != paused ]] ;;
esac
MOCK
chmod +x "$root/bin/mock"
for cmd in docker systemctl aws flock; do ln -s mock "$root/bin/$cmd"; done
digest=sha256:$(printf '%064d' 1)
run() { scenario=$1 bash "$root/host" "$2" "$digest" "$digest" test; }
for failure in pull_failure unhealthy; do
  if run "$failure" app; then exit 1; fi
  grep -qx API_DIGEST=old "$conf/app.env"
  grep -qx BATCH_IMAGE=old "$conf/batch-image.env"
done
grep -q 'systemctl start sunnytech-batch.timer' "$root/calls"
: > "$root/calls"
run paused app
if grep -q 'systemctl start' "$root/calls"; then exit 1; fi
grep -qx "API_DIGEST=$digest" "$conf/app.env"
grep -q "batch@$digest" "$conf/batch-image.env"
run healthy ai
grep -qx "AI_DIGEST=$digest" "$conf/ai.env"
echo 'Deployment smoke tests passed'

# Exercise the runner separately, without contacting AWS.
cat > "$root/bin/aws-fake" <<'MOCK'
#!/usr/bin/env bash
echo "$1 $2" >> "$root/aws-calls"
case "$2" in
  describe-stacks) echo '[{"OutputKey":"AiInstance","OutputValue":"i-ai"},{"OutputKey":"AppInstance","OutputValue":"i-app"}]' ;;
  describe-instances) echo stopped ;;
  send-command) [[ $* == *SunnyTech-DeployApp* ]] || exit 1; echo example ;;
  get-command-invocation) echo "$result" ;;
  put-parameter|delete-parameter) ;;
  *) exit 1 ;;
esac
MOCK
chmod +x "$root/bin/aws-fake"
ln -sf aws-fake "$root/bin/aws"
ln -s mock "$root/bin/sleep"
export GITHUB_ACTOR=example GH_TOKEN=dummy GITHUB_STEP_SUMMARY="$root/summary"
export AI=$digest API=$digest BATCH=$digest
for result in Success Failed; do
  export result
  : > "$root/aws-calls"
  if bash release.sh > "$root/runner-log" 2>&1; then
    [[ $result == Success ]]
  else
    [[ $result == Failed ]]
  fi
  grep -q 'AI skipped' "$root/summary"
  [[ $(grep -c 'ssm send-command' "$root/aws-calls") == 1 ]]
  [[ $(tail -1 "$root/aws-calls") == 'ssm delete-parameter' ]]
done
echo 'Release and credential cleanup tests passed'
