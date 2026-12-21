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
  local repository=$2
  local image="$repository:$sha"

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
    k3d cluster create "$cluster" --config deploy/k3d.yaml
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

check_chat_schema() {
  local pod="$release-db-0" state claim replicas pods
  local unavailable="Cannot verify the Chat database. Restore access to the existing PostgreSQL pod before upgrading (docs/operations/local.md)."
  state=$(kube get pod "$pod" --ignore-not-found -o name) || fail "$unavailable"
  if [[ -z "$state" ]]; then
    claim=$(kube get pvc "data-$pod" --ignore-not-found -o name) || fail "$unavailable"
    [[ -z "$claim" ]] || fail "$unavailable"
    return 0
  fi
  kube wait --for=condition=Ready "pod/$pod" --timeout=3m || fail "$unavailable"
  state=$(kube exec -i "$pod" -- sh -ec '
    psql -X -U "$POSTGRES_USER" -d "$POSTGRES_DB" -At -v ON_ERROR_STOP=1
  ' <<'SQL'
SELECT to_regclass('public.flyway_schema_history') IS NOT NULL AS managed \gset
\if :managed
SELECT CASE
    WHEN bool_or(NOT success OR version NOT IN ('1','2','3','4')) THEN 'unknown'
    WHEN bool_or(version = '4' AND success) THEN 'v4'
    WHEN bool_or(version = '3' AND success) THEN 'v3'
    WHEN bool_or(version = '2' AND success) THEN 'v2'
    WHEN bool_or(version = '1' AND success) THEN 'v1'
    ELSE 'unknown' END
FROM public.flyway_schema_history;
\else
SELECT CASE WHEN EXISTS (SELECT FROM pg_tables WHERE schemaname = 'public') THEN 'legacy' ELSE 'empty' END;
\endif
SQL
) || fail "$unavailable"
  case "$state" in
    empty|v4) return 0 ;;
    legacy) fail "Old Chat database. Keep this PVC and use a clean k3d cluster (see docs/operations/local.md)." ;;
    v1|v2|v3) ;;
    *) fail "$unavailable" ;;
  esac

  # Stop older writers and publishers before migrating the outbox payload format.
  # Check desired replicas as well as terminating pods. Do not scale the deployment here.
  replicas=$(kube get deployment "$release-api" --ignore-not-found -o jsonpath='{.spec.replicas}') || fail "$unavailable"
  pods=$(kube get pods -l "app=$release-api" -o name) || fail "$unavailable"
  if [[ -n "$pods" || ( -n "$replicas" && "$replicas" != 0 ) ]]; then
    fail "Migration to V4 requires stopped Chat writers and publishers. Scale $release-api to zero, wait for all pods to exit and back up the database (docs/operations/local.md)."
  fi
}

# Allow the upgrade check to be tested with stubbed Kubernetes and Helm commands.
[[ "${BASH_SOURCE[0]}" == "$0" ]] || return 0

check_tools
if [[ ${PROFILE:-} == oidc ]]; then
  [[ -n ${LOCAL_CLUSTER:-} ]] || fail "Set LOCAL_CLUSTER to a separate cluster for OIDC"
  AUTH=1
  values=(-f deploy/values-test.yaml -f deploy/values-oidc.yaml)
else
  values=(-f "${VALUES:-deploy/values-local.yaml}")
  case "${AUTH:-0}" in
    0) ;;
    1) values+=(-f deploy/values-auth.yaml) ;;
    *) fail "AUTH must be 0 or 1" ;;
  esac
fi
changes=$(git status --porcelain)
[[ -z "$changes" ]] || fail "Commit or stash local changes before building"
sha=$(git rev-parse HEAD)
chat_image=$(build_image backend/chat vtelegramme/chat-service)
web_image=$(build_image frontend/web vtelegramme/chat-web-ui)
gateway_image=$(build_image backend/gateway vtelegramme/gateway)
images=("$chat_image" "$web_image" "$gateway_image")
rendered=$(helm template "$release" deploy/chart "${values[@]}")
if grep -Fxq "  name: $release-delivery" <<< "$rendered"; then
  delivery_image=$(build_image backend/delivery vtelegramme/delivery)
  images+=("$delivery_image")
  values+=(--set-string delivery.image="$delivery_image")
fi

start_cluster
use_local_cluster
k3d image import "${images[@]}" -c "$cluster"
kube create namespace "$namespace" --dry-run=client -o yaml | kube apply -f - >/dev/null
claim=$(kube get pvc "data-$release-db-0" --ignore-not-found -o name)
if [[ -n "$claim" ]]; then
  issuer=$(kube get configmap "$release-config" -o jsonpath='{.data.CHAT_KEYCLOAK_ISSUER}')
  if [[ "$rendered" == *CHAT_KEYCLOAK_ISSUER:* && -z "$issuer" || "$rendered" != *CHAT_KEYCLOAK_ISSUER:* && -n "$issuer" ]]; then
    fail "Keep the existing Chat login mode. Use a separate LOCAL_CLUSTER for OIDC."
  fi
fi
ensure_credentials
check_chat_schema
source deploy/auth-secrets.sh
ensure_local_tls "$release-gateway-tls" chat.localhost
if [[ "${AUTH:-0}" == 1 ]]; then
  ensure_auth_secrets
  if [[ ${PROFILE:-} == oidc && -z "$(kube get secret "$release-deletion" --ignore-not-found -o name)" ]]; then
    [[ -z "$claim" ]] || fail "Restore the existing $release-deletion Secret"
    printf 'CHAT_KEYCLOAK_CLIENT_SECRET=%s\n' "$(openssl rand -hex 32)" |
      kube create secret generic "$release-deletion" --from-env-file=/dev/stdin
  fi
  if [[ -n "${delivery_image:-}" && -z "$(kube get secret "$release-redis" --ignore-not-found -o name)" ]]; then
    printf 'REDIS_PASSWORD=%s\n' "$(openssl rand -hex 32)" |
      kube create secret generic "$release-redis" --from-env-file=/dev/stdin
  fi
fi

# Wait for the workloads first, then verify the route used by the browser.
local_helm upgrade --install "$release" deploy/chart \
  "${values[@]}" \
  --set-string chat.image="$chat_image" --set-string web.image="$web_image" \
  --set-string gateway.image="$gateway_image" \
  --wait --timeout 8m
wait_for_ingress
echo "UI, REST and SockJS: http://localhost:8081"
echo "TLS: https://chat.localhost:8443 (run make local-tls on older clusters)"
if [[ "${AUTH:-0}" == 1 ]]; then
  echo "Keycloak: https://auth.localhost:8443"
fi
