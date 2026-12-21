#!/usr/bin/env bash
# No cluster or Docker access. Exercise the same gate as make local-up.
source deploy/local-up.sh

kube() {
  case "$1 $2" in
    'get pod') [[ "$db" == missing ]] || echo pod/chat-db-0 ;;
    'get pvc') [[ "$pvc" == absent ]] || echo persistentvolumeclaim/data-chat-db-0 ;;
    'wait --for=condition=Ready') [[ "$db" != unready ]] ;;
    'exec -i') [[ "$db" != inaccessible ]] || return 1; echo "$db" ;;
    'get deployment') echo "$desired" ;;
    'get pods')
      [[ "$4" == app=chat-api ]] || return 1
      [[ "$api_pod" == none ]] || echo "pod/$api_pod"
      ;;
    *) fail "Unexpected kube call: $*" ;;
  esac
}

local_helm() {
  echo "HELM $*"
}

check() {
  local expected=$1 db=$2 pvc=$3 desired=$4 api_pod=$5 result
  if result=$(check_chat_schema 2>&1 && local_helm upgrade --install "$release" deploy/chart); then
    [[ "$expected" == allow && "$result" == 'HELM upgrade --install chat deploy/chart' ]] ||
      fail "Unexpected upgrade for $*: $result"
  else
    [[ "$expected" == deny && "$result" != *HELM* && "$result" == *docs/operations/local.md* ]] ||
      fail "Unexpected refusal for $*: $result"
  fi
  echo "PASS $*"
}

check allow missing absent '' none
check allow empty present 0 none
check deny legacy present 0 none
check deny unknown present 0 none
check deny missing present 0 none
check deny unready present 0 none
check deny inaccessible present 0 none
check deny v1 present 1 running
check deny v1 present 2 running
check deny v1 present 1 none
check deny v1 present 0 terminating
check allow v1 present 0 none
check deny v2 present 2 running
check deny v2 present 1 none
check deny v2 present 0 terminating
check allow v2 present 0 none
check deny v3 present 2 running
check deny v3 present 0 terminating
check allow v3 present 0 none
check allow v4 present 2 running
