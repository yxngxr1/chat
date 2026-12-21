#!/usr/bin/env bash
set -euo pipefail

bash deploy/test-local-up.sh

helm lint deploy/chart -f deploy/values-oidc.yaml
if helm template chat deploy/chart >/dev/null 2>&1; then
  echo 'OIDC must require a referenced service Secret' >&2
  exit 1
fi
oidc=$(helm template chat deploy/chart -f deploy/values-oidc.yaml)
grep -Fq 'key: CHAT_KEYCLOAK_CLIENT_SECRET' <<< "$oidc"
grep -Fq 'CHAT_KEYCLOAK_SERVER: "http://chat-keycloak:8080"' <<< "$oidc"
grep -Fq 'window.chatOidc = { issuer: "https://auth.localhost:8443/realms/vtelegramme", origin: "https://chat.localhost:8443" };' <<< "$oidc"
if grep -Eq 'JWT_SECRET_KEY|legacy-auth|CHAT_DEMO_' <<< "$oidc"; then exit 1; fi
ruby deploy/check-gateway.rb chat default 1 <<< "$oidc"
publisher=(-f deploy/values-test.yaml -f deploy/values-oidc.yaml)
helm template chat deploy/chart "${publisher[@]}" | ruby deploy/check-gateway.rb chat oidc 1
if helm template chat deploy/chart "${publisher[@]}" --set chat.replicas=2 >/dev/null 2>&1; then
  echo 'Only one outbox publisher is supported' >&2
  exit 1
fi
helm template chat deploy/chart --set chat.legacyAuth=true | ruby deploy/check-gateway.rb chat default 0
for values in deploy/values-local.yaml deploy/values-test.yaml; do
  profile=${values#deploy/values-}
  for enabled in 0 1; do
    args=(-f "$values")
    if [[ $enabled == 1 ]]; then
      args+=(-f deploy/values-auth.yaml)
    fi
    helm lint deploy/chart "${args[@]}"
    rendered=$(helm template chat deploy/chart "${args[@]}")
    grep -Fq 'SPRING_PROFILES_ACTIVE: "dev,legacy-auth"' <<< "$rendered"
    if grep -Fq 'window.chatOidc' <<< "$rendered"; then exit 1; fi
    grep -Fq 'CHAT_CLIENT_ORIGINS: "http://localhost:8081,https://chat.localhost:8443"' <<< "$rendered"
    grep -Fq 'type: Recreate' <<< "$rendered"
    ruby deploy/check-gateway.rb chat "${profile%.yaml}" "$enabled" <<< "$rendered"
    helm template other deploy/chart "${args[@]}" | ruby deploy/check-gateway.rb other "${profile%.yaml}" "$enabled"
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
  (.clients | length == 2) and (.clients[1] |
    .clientId == "chat-deletion" and .serviceAccountsEnabled and (has("secret") | not) and
    (.enabled or .publicClient or .standardFlowEnabled or .directAccessGrantsEnabled or
      .implicitFlowEnabled or .fullScopeAllowed | not) and
    .defaultClientScopes == ["basic","roles"] and .optionalClientScopes == ["kc-admin-api"]
  ) and (.clients[0] |
    .clientId == "chat-web" and .publicClient and (has("secret") | not) and
    .standardFlowEnabled and (.directAccessGrantsEnabled or .implicitFlowEnabled or .serviceAccountsEnabled | not) and
    .attributes["pkce.code.challenge.method"] == "S256" and
    .webOrigins == ["http://localhost:8081","https://chat.localhost:8443"] and
    .redirectUris == (.webOrigins | map(. + "/")) and
    .attributes["post.logout.redirect.uris"] == (.redirectUris | join("##")) and
    (.optionalClientScopes | length == 0)
  )
' deploy/chart/vtelegramme-realm.json >/dev/null
