#!/usr/bin/env bash
source deploy/common.sh
use_local_cluster
kube get ingress "$release-keycloak" >/dev/null || fail "Run make local-up AUTH=1 first."
forward_tls
