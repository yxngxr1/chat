# Shared by the Bash commands invoked from the repository root.
set -euo pipefail

cluster=${LOCAL_CLUSTER:-vtelegramme}
namespace=vtelegramme-local
context="k3d-$cluster"
release=chat
base_url=http://127.0.0.1:8081
credentials=chat-local-credentials

fail() {
  echo "$*" >&2
  exit 1
}

use_local_cluster() {
  # Keep the user's default kubectl context intact.
  umask 077
  run_dir=$(mktemp -d)
  trap 'rm -rf "$run_dir"' EXIT
  export KUBECONFIG="$run_dir/kubeconfig"
  k3d kubeconfig get "$cluster" > "$KUBECONFIG"
}

kube() {
  kubectl --context "$context" --namespace "$namespace" "$@"
}

local_helm() {
  helm "$@" --kube-context "$context" --namespace "$namespace"
}

forward_tls() {
  if docker port "k3d-$cluster-serverlb" 443/tcp 2>/dev/null | grep -Fxq '127.0.0.1:8443'; then
    echo "TLS already available on 127.0.0.1:8443"
    return
  fi
  # Older clusters only mapped port 8081.
  kubectl --context "$context" -n kube-system port-forward --address 127.0.0.1 svc/traefik 8443:443
}

wait_for_ingress() {
  local attempt
  for ((attempt = 0; attempt < 90; attempt++)); do
    if curl -fsS --max-time 3 "$base_url/v3/api-docs" 2>/dev/null | jq -e '.openapi' >/dev/null; then
      return 0
    fi
    sleep 2
  done
  fail "Ingress did not serve OpenAPI at $base_url"
}
