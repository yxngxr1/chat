#!/usr/bin/env bash
source deploy/common.sh
use_local_cluster
kube get ingress "$release-tls" >/dev/null || fail "Run make local-up first."
forward_tls
