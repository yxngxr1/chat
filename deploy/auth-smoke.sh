#!/usr/bin/env bash
source deploy/common.sh
[[ $# == 0 || ( $# == 1 && ( "$1" == --restart || "$1" == --delivery || "$1" == --web ) ) ]] || fail "Usage: bash deploy/auth-smoke.sh [--restart|--delivery|--web]"
for tool in node certutil curl jq; do
  command -v "$tool" >/dev/null || fail "Missing command: $tool (see docs/operations/local.md)"
done
use_local_cluster

issuer=https://auth.localhost:8443/realms/vtelegramme
internal="http://$release-keycloak:8080/realms/vtelegramme"
discovery=.well-known/openid-configuration
protocol=protocol/openid-connect
kube get secret "$release-keycloak-tls" -o json | jq -er '.data["ca.crt"] | @base64d' > "$run_dir/ca.crt"
public_get() {
  curl --cacert "$run_dir/ca.crt" --max-time 10 -fsS "$@"
}

public_get "$issuer/$discovery" > "$run_dir/external.json"
jq -e --arg issuer "$issuer" --arg base "$issuer/$protocol" '
  .issuer == $issuer and .authorization_endpoint == ($base + "/auth") and
  .token_endpoint == ($base + "/token") and .jwks_uri == ($base + "/certs")
' "$run_dir/external.json" >/dev/null
public_get "$(jq -er .jwks_uri "$run_dir/external.json")" > "$run_dir/public-keys.json"
public_get -H 'X-Forwarded-Host: invalid.test' -H 'X-Forwarded-Proto: http' \
  -H 'X-Forwarded-Port: 81' "$issuer/$discovery" |
  jq -e --slurpfile expected "$run_dir/external.json" '. == $expected[0]' >/dev/null
for path in health/ready metrics; do
  status=$(curl --cacert "$run_dir/ca.crt" -sS -o /dev/null -w '%{http_code}' "https://auth.localhost:8443/$path")
  [[ "$status" == 404 ]] || fail "Unexpected response for /$path: $status"
done

# Reuse the local Alpine image for busybox wget. No credentials in the probe pod.
probe="auth-probe-$(openssl rand -hex 5)"
image=$(kube get deployment "$release-web" -o jsonpath='{.spec.template.spec.containers[0].image}')
kube run "$probe" --image="$image" --image-pull-policy=Never --restart=Never \
  --overrides='{"spec":{"automountServiceAccountToken":false}}' --command -- sleep 120
trap 'kube delete pod "$probe" --ignore-not-found --wait=false || true; rm -rf "$run_dir"' EXIT
kube wait --for=condition=Ready "pod/$probe" --timeout=45s
kube exec "$probe" -- wget -qO- "$internal/$discovery" > "$run_dir/internal.json"
keys_url=$(jq -er --arg issuer "$issuer" --arg keys "$internal/$protocol/certs" \
  'select(.issuer == $issuer and .jwks_uri == $keys) | .jwks_uri' "$run_dir/internal.json")
kube exec "$probe" -- wget -qO- "$keys_url" > "$run_dir/internal-keys.json"
jq -e --slurpfile public "$run_dir/public-keys.json" '
  (.keys | length > 0) and (.keys | sort_by(.kid)) == ($public[0].keys | sort_by(.kid))
' "$run_dir/internal-keys.json" >/dev/null
echo "PASS TLS, proxy, discovery, JWKS: $issuer"
kube delete pod "$probe" --wait=false
trap 'rm -rf "$run_dir"' EXIT

# Only this temporary Firefox profile trusts the test CA.
mkdir "$run_dir/firefox"
certutil -N -d "sql:$run_dir/firefox" --empty-password
certutil -A -d "sql:$run_dir/firefox" -n auth-local -t 'C,,' -i "$run_dir/ca.crt"
if [[ ${1:-} == --web ]]; then
  kube get configmap "$release-web" -o json | jq -e '.data["runtime-config.js"] | contains("window.chatOidc")' >/dev/null ||
    fail "Use the isolated PROFILE=oidc cluster"
  kube get secret "$release-gateway-tls" -o go-template='{{index .data "ca.crt" | base64decode}}' > "$run_dir/chat.crt"
  certutil -A -d "sql:$run_dir/firefox" -n chat-local -t 'C,,' -i "$run_dir/chat.crt"
  node deploy/auth-test/sessions.mjs "$run_dir" --web </dev/null
  exit
fi
if [[ ${1:-} == --delivery ]]; then
  kube get deployment "$release-gateway" -o json | jq -e --arg dest "ws://$release-delivery:8080" '
    any(.spec.template.spec.containers[0].env[]; .name == "EVENTS_URI" and .value == $dest)' >/dev/null
  kube get secret "$release-gateway-tls" -o go-template='{{index .data "ca.crt" | base64decode}}' > "$run_dir/chat.crt"
  node deploy/auth-test/sessions.mjs "$run_dir" --delivery </dev/null
  exit
fi
kube get secret "$release-keycloak-admin" -o json |
  jq -er '.data.KC_BOOTSTRAP_ADMIN_PASSWORD | @base64d' |
  node deploy/auth-test/sessions.mjs "$run_dir" "$@"
