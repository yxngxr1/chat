#!/usr/bin/env bash
source deploy/common.sh
use_local_cluster
kube get ingress "$release-keycloak" >/dev/null || fail "Run make local-up AUTH=1 first."
kubectl --context "$context" -n kube-system port-forward --address 127.0.0.1 svc/traefik 8443:443
