#!/usr/bin/env bash
source deploy/common.sh

case "${PROFILE:-test}" in
  test|oidc) replicas=2 ;;
  local) replicas=1 ;;
  *) fail "Use PROFILE=test, PROFILE=oidc or PROFILE=local" ;;
esac
use_local_cluster
kube rollout status "deployment/$release-gateway" --timeout=2m
kube get deployment "$release-gateway" -o json |
  jq -er --argjson count "$replicas" '
    select(.status.readyReplicas == $count and .spec.replicas == $count) |
    .spec.template.spec.containers[0].image' || fail "Unexpected gateway deployment"
kube get pods -l "app=$release-gateway" -o json |
  jq -e 'all(.items[] | select(.metadata.deletionTimestamp == null) | .status.containerStatuses[];
    .ready and .restartCount == 0)' >/dev/null || fail "Gateway restarted or is not Ready"

# Compare the live paths to Services and count the ready endpoints behind them.
kube get ingress -o json > "$run_dir/ingresses.json"
check_paths() {
  jq -e --arg name "$1" --arg host "$2" --arg release "$release" '
    .items[] | select(.metadata.name == $name) | .spec.rules[] | select((.host // "") == $host) |
    (.http.paths | map({key:.path, value:.backend.service.name}) | from_entries) ==
      {"/":($release+"-web"), "/api":($release+"-gateway"), "/v3/api-docs":($release+"-gateway"),
       "/ws":($release+"-api"), "/ws/events":($release+"-gateway")}' "$run_dir/ingresses.json" >/dev/null
}
check_paths "$release" ""
check_paths "$release-tls" chat.localhost
kube get endpointslices -o json > "$run_dir/slices.json"
check_service() {
  jq -er --arg service "$release-$1" --argjson expected "$2" '
    [.items[] | select(.metadata.labels["kubernetes.io/service-name"] == $service) |
       .endpoints[] | select(.conditions.ready == true) | .targetRef.name] | unique |
    select(length == $expected) | "\($service): \(join(", "))"' "$run_dir/slices.json" ||
    fail "Unexpected number of ready endpoints for $1"
}
check_service gateway "$replicas"
if [[ ${PROFILE:-test} == oidc ]]; then
  check_service api 1
else
  check_service api "$replicas"
fi
check_service web 1
kube get secret "$release-gateway-tls" -o go-template='{{index .data "ca.crt" | base64decode}}' > "$run_dir/chat.crt"
if [[ $replicas == 2 ]]; then
  check_service delivery 2
  check_service redis 1
  check_service keycloak 1
  jq -e --arg service "$release-keycloak" '
    any(.items[].spec.rules[]; .host == "auth.localhost" and
      any(.http.paths[]; .path == "/" and .backend.service.name == $service))' "$run_dir/ingresses.json" >/dev/null
  kube get secret "$release-keycloak-tls" -o go-template='{{index .data "ca.crt" | base64decode}}' > "$run_dir/auth.crt"
else
  [[ -z "$(kube get service "$release-delivery" --ignore-not-found -o name)" ]] || fail "Delivery in local"
fi

node deploy/gateway-test/smoke.mjs "$run_dir" "${PROFILE:-test}"
local_helm history "$release" -o json | jq -r 'last | "PASS Helm \(.revision) \(.status)"'
