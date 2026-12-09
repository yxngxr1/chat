# Sourced by the local commands, from the repository root.
set -euo pipefail

cluster=vtelegramme
context=k3d-vtelegramme
namespace=vtelegramme-local
release=chat
base=http://127.0.0.1:8081
credentials=chat-local-credentials

fail() { echo "$*" >&2; exit 1; }

use_cluster() {
  umask 077
  KUBECONFIG=$(mktemp)
  export KUBECONFIG
  trap 'rm -f "$KUBECONFIG"' EXIT
  k3d kubeconfig get "$cluster" > "$KUBECONFIG"
}
k() { kubectl --context "$context" -n "$namespace" "$@"; }
h() { helm "$@" --kube-context "$context" --namespace "$namespace"; }

wait_for_ingress() {
  for ((attempt=0; attempt<90; attempt++)); do
    if curl -fsS --max-time 3 "$base/v3/api-docs" 2>/dev/null | jq -e '.openapi' >/dev/null; then
      return
    fi
    sleep 2
  done
  fail "Ingress did not serve OpenAPI at $base"
}
