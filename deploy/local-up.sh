source deploy/common.sh

for tool in docker k3d kubectl helm jq openssl curl git; do
  command -v "$tool" >/dev/null || fail "Missing command: $tool"
done
k3d version | grep -q '^k3d version v5\.8\.3$' || fail "Install k3d v5.8.3"
helm version --short
kubectl version --client
docker info >/dev/null
git submodule update --init --recursive

build_image() {
  local dir=$1
  [[ -z $(git -C "$dir" status --porcelain) ]] || fail "Commit or stash local changes in $dir before building a SHA-tagged image"
  local sha
  sha=$(git -C "$dir" rev-parse HEAD)
  local tag="vtelegramme/$dir:$sha"
  docker build -t "$tag" "$dir" >&2 || return 1
  echo "$tag"
}
chat_image=$(build_image chat-service)
web_image=$(build_image chat-web-ui)

clusters=$(k3d cluster list -o json)
if jq -e --arg name "$cluster" 'any(.[]; .name == $name)' <<< "$clusters" >/dev/null; then
  k3d cluster start "$cluster"
else
  k3d cluster create --config deploy/k3d.yaml
fi
expected_image=$(awk '$1 == "image:" {print $2}' deploy/k3d.yaml)
actual_image=$(docker inspect --format '{{.Config.Image}}' "k3d-$cluster-server-0")
[[ "$actual_image" == "$expected_image" ]] || fail "Cluster uses $actual_image; expected $expected_image"
use_cluster
k3d image import "$chat_image" "$web_image" -c "$cluster"
kubectl --context "$context" create namespace "$namespace" --dry-run=client -o yaml | kubectl --context "$context" apply -f - >/dev/null
if [[ -z $(k get secret "$credentials" --ignore-not-found -o name) ]]; then
  [[ -z $(k get pvc "data-$release-db-0" --ignore-not-found -o name) ]] || fail "Existing database has no credentials Secret; restore it before upgrading"
  {
    echo "POSTGRES_PASSWORD=$(openssl rand -hex 24)"
    echo "JWT_SECRET_KEY=$(openssl rand -hex 32)"
  } | k create secret generic "$credentials" --from-env-file=/dev/stdin
fi
h upgrade --install "$release" deploy/chart -f "${VALUES:-deploy/values-local.yaml}" \
  --set-string chat.image="$chat_image" --set-string web.image="$web_image" --wait --timeout 8m
wait_for_ingress
echo "UI, REST and SockJS: http://localhost:8081"
