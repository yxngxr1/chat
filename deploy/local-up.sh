#!/usr/bin/env bash
source deploy/common.sh

check_tools() {
  local tool
  for tool in docker k3d kubectl helm jq openssl curl git; do
    command -v "$tool" >/dev/null || fail "Missing command: $tool"
  done
  k3d version | grep -Fx 'k3d version v5.8.3' || fail "Install k3d v5.8.3"
  helm version --short
  kubectl version --client
  docker info >/dev/null
}

build_image() {
  local dir=$1
  local sha image changes
  changes=$(git -C "$dir" status --porcelain) || return 1
  [[ -z "$changes" ]] || fail "Commit or stash local changes in $dir before building"
  sha=$(git -C "$dir" rev-parse HEAD) || return 1
  image="vtelegramme/$dir:$sha"

  # The caller captures the tag on stdout. Keep Docker's build log on stderr.
  docker build -t "$image" "$dir" >&2 || return 1
  echo "$image"
}

start_cluster() {
  local clusters expected_image actual_image
  clusters=$(k3d cluster list -o json)
  if jq -e --arg name "$cluster" 'any(.[]; .name == $name)' <<< "$clusters" >/dev/null; then
    k3d cluster start "$cluster"
  else
    k3d cluster create --config deploy/k3d.yaml
  fi

  expected_image=$(awk '$1 == "image:" {print $2}' deploy/k3d.yaml)
  actual_image=$(docker inspect --format '{{.Config.Image}}' "k3d-$cluster-server-0")
  [[ "$actual_image" == "$expected_image" ]] || fail "Cluster uses $actual_image; expected $expected_image"
}

ensure_credentials() {
  local existing_secret existing_claim db_password jwt_key
  existing_secret=$(kube get secret "$credentials" --ignore-not-found -o name)
  if [[ -n "$existing_secret" ]]; then
    return 0
  fi

  # PostgreSQL keeps its original password on the volume. Replacing just the
  # Secret would lock the application out of an existing database.
  existing_claim=$(kube get pvc "data-$release-db-0" --ignore-not-found -o name)
  [[ -z "$existing_claim" ]] || fail "Database volume exists. Restore its credentials Secret before upgrading."
  db_password=$(openssl rand -hex 24)
  jwt_key=$(openssl rand -hex 32)
  printf 'POSTGRES_PASSWORD=%s\nJWT_SECRET_KEY=%s\n' "$db_password" "$jwt_key" |
    kube create secret generic "$credentials" --from-env-file=/dev/stdin
}

check_tools
git submodule update --init --recursive
chat_image=$(build_image chat-service)
web_image=$(build_image chat-web-ui)

start_cluster
use_local_cluster
k3d image import "$chat_image" "$web_image" -c "$cluster"
kube create namespace "$namespace" --dry-run=client -o yaml | kube apply -f - >/dev/null
ensure_credentials

# Wait for the workloads first, then verify the route used by the browser.
local_helm upgrade --install "$release" deploy/chart \
  -f "${VALUES:-deploy/values-local.yaml}" \
  --set-string chat.image="$chat_image" --set-string web.image="$web_image" \
  --wait --timeout 8m
wait_for_ingress
echo "UI, REST and SockJS: http://localhost:8081"
