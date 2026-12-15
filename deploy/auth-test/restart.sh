#!/usr/bin/env bash
# Called only by auth-smoke.sh --restart, with its private k3d kubeconfig.
source deploy/common.sh
use_local_cluster
db="$release-keycloak-db-0"
claim="data-$db"
uid=$(kube get pvc "$claim" -o jsonpath='{.metadata.uid}')
old_db=$(kube get pod "$db" -o jsonpath='{.metadata.uid}')
kube delete pod "$db" --timeout=2m
kube rollout status "statefulset/$release-keycloak-db" --timeout=3m
kube wait --for=condition=Ready "pod/$db" --timeout=3m
[[ $(kube get pod "$db" -o jsonpath='{.metadata.uid}') != "$old_db" ]]
[[ $(kube get pvc "$claim" -o jsonpath='{.metadata.uid}') == "$uid" ]]

wait_for_database_check() {
  local pod attempt
  pod=$(kube get pods -l "app=$release-keycloak" -o jsonpath='{.items[0].metadata.name}')
  for ((attempt=0; attempt<60; attempt++)); do
    if kube get --raw "/api/v1/namespaces/$namespace/pods/$pod:9000/proxy/health/ready" |
      jq -e '.status == "UP" and any(.checks[]; (.name | contains("database connections")) and .status == "UP")' >/dev/null; then
      return 0
    fi
    sleep 2
  done
  fail "Keycloak database health check failed"
}

wait_for_database_check
kube rollout restart "deployment/$release-keycloak"
kube rollout status "deployment/$release-keycloak" --timeout=5m
wait_for_database_check
echo "PASS Keycloak and PostgreSQL restart, database health UP, PVC $uid"
