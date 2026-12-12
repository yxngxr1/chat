#!/usr/bin/env bash
source deploy/common.sh

check_web() {
  local http_status
  http_status=$(curl -fsS -o "$run_dir/index.html" -w '%{http_code}' "$base_url/")
  [[ "$http_status" == 200 ]] || fail "UI returned HTTP $http_status"
  python3 deploy/check-page.py "$run_dir/index.html"

  curl -fsS "$base_url/runtime-config.js" > "$run_dir/runtime-config.js"
  grep -Fxq 'window.chatApiUrl = window.location.origin;' "$run_dir/runtime-config.js" ||
    fail "The browser would use an unexpected API origin"
  curl -fsS "$base_url/ws/info" | jq -e '.websocket == true' >/dev/null
}

wait_for_database() {
  local attempt result
  # A Ready pod can appear before the Service starts routing SQL connections.
  for ((attempt = 0; attempt < 30; attempt++)); do
    if result=$(kube exec "$db_pod" -- sh -ec '
      export PGPASSWORD="$POSTGRES_PASSWORD"
      psql -h "$1" -U "$POSTGRES_USER" -d "$POSTGRES_DB" -Atqc "SELECT 1"
    ' sh "$release-postgres" 2>"$run_dir/postgres.log") && [[ "$result" == 1 ]]; then
      return 0
    fi
    sleep 2
  done
  cat "$run_dir/postgres.log" >&2
  fail "PostgreSQL did not accept connections through its Service"
}

api() {
  curl -fsS -H "Authorization: Bearer $token" -H 'Content-Type: application/json' "$@"
}

helm_revision() {
  local_helm history "$release" -o json | jq -er 'last.revision'
}

use_local_cluster
wait_for_ingress
check_web
kube rollout status "deployment/$release-api" --timeout=2m
kube rollout status "deployment/$release-web" --timeout=2m
db_pod="$release-db-0"
claim="data-$db_pod"
wait_for_database

# Give each run its own user and message so old data cannot make the check pass.
name="smoke$(openssl rand -hex 6)"
password=$(openssl rand -hex 16)
user_json=$(jq -nc --arg name "$name" --arg password "$password" \
  '{username:$name, email:($name+"@example.test"), password:$password}')
token=$(curl -fsS -H 'Content-Type: application/json' -d "$user_json" "$base_url/api/users" | jq -er '.accessToken')
chat_id=$(api -d '{"chatType":"SELF","userIds":[]}' "$base_url/api/chats" | jq -er '.id')
messages_url="$base_url/api/messages/chat/$chat_id"
message_json=$(jq -nc --arg text "$name" '{content:$text}')
message_id=$(api -d "$message_json" "$messages_url" | jq -er '.id')

# Capture identities before the upgrade. The pod must change and the PVC must survive.
before_revision=$(helm_revision)
before_claim=$(kube get pvc "$claim" -o jsonpath='{.metadata.uid}')
before_pod=$(kube get pod "$db_pod" -o jsonpath='{.metadata.uid}')
local_helm upgrade --install "$release" deploy/chart --reuse-values --wait --timeout 8m
kube delete pod "$db_pod" --wait --timeout=2m
kube rollout status "statefulset/$release-db" --timeout=3m
kube wait --for=condition=Ready "pod/$db_pod" --timeout=3m
after_pod=$(kube get pod "$db_pod" -o jsonpath='{.metadata.uid}')
after_claim=$(kube get pvc "$claim" -o jsonpath='{.metadata.uid}')
[[ "$after_pod" != "$before_pod" ]] || fail "Database pod was not replaced"
[[ "$after_claim" == "$before_claim" ]] || fail "Database volume changed"

wait_for_database
api "$messages_url/all" | jq -e --argjson id "$message_id" --arg text "$name" \
  'any(.[]; .id == $id and .content == $text)' >/dev/null
echo "PASS $base_url | Helm $before_revision -> $(helm_revision) | PVC $after_claim | chat $chat_id | message $message_id ($name)"
