#!/usr/bin/env bash
set -euo pipefail

bash deploy/test-local-up.sh

helm lint deploy/chart
for values in deploy/values-local.yaml deploy/values-test.yaml; do
  for enabled in 0 1; do
    args=(-f "$values")
    if [[ $enabled == 1 ]]; then
      args+=(-f deploy/values-auth.yaml)
    fi
    helm lint deploy/chart "${args[@]}"
    rendered=$(helm template chat deploy/chart "${args[@]}")
    if [[ $enabled == 1 ]]; then
      grep -Fq 'name: chat-keycloak-db' <<< "$rendered"
      grep -Fq 'host: auth.localhost' <<< "$rendered"
      grep -Fq 'vtelegramme-realm.json:' <<< "$rendered"
    elif grep -q 'keycloak' <<< "$rendered"; then
      echo "Keycloak rendered without AUTH for $values" >&2
      exit 1
    fi
  done
done

jq -e '
  .realm == "vtelegramme" and (.users // [] | length == 0) and
  (.clients | length == 1) and (.clients[0] |
    .clientId == "chat-web" and .publicClient and (has("secret") | not) and
    .standardFlowEnabled and (.directAccessGrantsEnabled or .implicitFlowEnabled or .serviceAccountsEnabled | not) and
    .attributes["pkce.code.challenge.method"] == "S256" and
    .redirectUris == ["http://localhost:8081/"] and .webOrigins == ["http://localhost:8081"] and
    (.optionalClientScopes | index("offline_access") == null)
  )
' deploy/chart/vtelegramme-realm.json >/dev/null
