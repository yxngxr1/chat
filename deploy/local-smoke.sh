source deploy/common.sh
use_cluster
wait_for_ingress

# Check the public route and the runtime configuration referenced by the page.
response=$(curl -fsS -w '\n%{http_code}' "$base/")
[[ "${response##*$'\n'}" == 200 ]] || fail "UI did not return HTTP 200"
page=${response%$'\n'*}
[[ "$page" == *"<app-root>"* ]] || fail "Angular root missing at $base/"
script=$(python3 -c '
from html.parser import HTMLParser
import sys
class Scripts(HTMLParser):
    def handle_starttag(self, tag, attrs):
        src = dict(attrs).get("src")
        if tag == "script" and src == "/runtime-config.js":
            print(src)
Scripts().feed(sys.stdin.read())
' <<< "$page")
[[ "$script" == /runtime-config.js ]] || fail "Angular runtime configuration script missing"
[[ $(curl -fsS "$base$script") == 'window.chatApiUrl = window.location.origin;' ]] || fail "Unexpected API origin"
curl -fsS "$base/ws/info" | jq -e '.websocket == true' >/dev/null
k rollout status deployment/chat-api --timeout=2m
k rollout status deployment/chat-web --timeout=2m
db_query() {
  k exec chat-db-0 -- sh -ec 'PGPASSWORD="$POSTGRES_PASSWORD" psql -h chat-postgres -U "$POSTGRES_USER" -d "$POSTGRES_DB" -Atqc "SELECT 1"'
}
[[ $(db_query) == 1 ]] || fail "PostgreSQL connection failed"

name=smoke$(openssl rand -hex 6)
payload=$(jq -nc --arg name "$name" --arg password "$(openssl rand -hex 16)" \
  '{username:$name,email:($name+"@example.test"),password:$password}')
token=$(curl -fsS -H 'Content-Type: application/json' -d "$payload" "$base/api/users" | jq -er .accessToken)
api() {
  curl -fsS -H "Authorization: Bearer $token" -H 'Content-Type: application/json' "$@"
}
chat_id=$(api -d '{"chatType":"SELF","userIds":[]}' "$base/api/chats" | jq -er .id)
messages="$base/api/messages/chat/$chat_id"
message_id=$(api -d "$(jq -nc --arg text "$name" '{content:$text}')" "$messages" | jq -er .id)
claim=data-chat-db-0
claim_uid=$(k get pvc "$claim" -o jsonpath='{.metadata.uid}')
pod_uid=$(k get pod chat-db-0 -o jsonpath='{.metadata.uid}')
revision() { h history "$release" -o json | jq -r 'last.revision'; }
before=$(revision)
h upgrade --install "$release" deploy/chart --reuse-values --wait --timeout 8m
k delete pod chat-db-0 --wait --timeout=2m
k rollout status statefulset/chat-db --timeout=3m
k wait --for=condition=Ready pod/chat-db-0 --timeout=3m
[[ $(k get pod chat-db-0 -o jsonpath='{.metadata.uid}') != "$pod_uid" ]] || fail "Database pod was not replaced"
[[ $(k get pvc "$claim" -o jsonpath='{.metadata.uid}') == "$claim_uid" ]] || fail "Database claim changed"
for ((attempt=0; attempt<30; attempt++)); do
  if [[ $(db_query) == 1 ]]; then break; fi
  sleep 2
done
[[ $attempt -lt 30 ]] || fail "Database service did not recover"
api "$messages/all" | jq -e --argjson id "$message_id" --arg text "$name" \
  'any(.[]; .id == $id and .content == $text)' >/dev/null
echo "PASS $base | Helm $before -> $(revision) | PVC $claim_uid | chat $chat_id | message $message_id ($name)"
