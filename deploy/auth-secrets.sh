# Sourced after use_local_cluster. No credentials in argv, chart values or the checkout.
ensure_auth_secrets() {
  local db="$release-keycloak-db" admin="$release-keycloak-admin" tls="$release-keycloak-tls"
  local claim keys postgres_password keycloak_password admin_password
  claim=$(kube get pvc "data-$db-0" --ignore-not-found -o name)
  keys=$(kube get secret "$db" --ignore-not-found -o json |
    jq -r '.data | to_entries[] | select(.value | length > 0) | .key')
  if [[ -z "$keys" ]]; then
    [[ -z "$claim" ]] || fail "Keycloak PVC exists. Restore Secret $db before upgrading."
    postgres_password=$(openssl rand -hex 32)
    keycloak_password=$(openssl rand -hex 32)
    printf 'POSTGRES_PASSWORD=%s\nKC_DB_PASSWORD=%s\n' "$postgres_password" "$keycloak_password" |
      kube create secret generic "$db" --from-env-file=/dev/stdin
  elif ! grep -Fxq KC_DB_PASSWORD <<< "$keys" || ! grep -Fxq POSTGRES_PASSWORD <<< "$keys"; then
    fail "Incomplete Keycloak database Secret. Restore $db before upgrading."
  fi

  if [[ -z "$(kube get secret "$admin" --ignore-not-found -o name)" ]]; then
    [[ -z "$claim" ]] || fail "Restore $admin. Creating a new Secret cannot reset a Keycloak account."
    admin_password=$(openssl rand -hex 24)
    printf 'KC_BOOTSTRAP_ADMIN_PASSWORD=%s\n' "$admin_password" |
      kube create secret generic "$admin" --from-env-file=/dev/stdin
  fi
  if [[ -z "$(kube get secret "$tls" --ignore-not-found -o name)" ]]; then
    create_auth_tls "$tls"
  fi
}

create_auth_tls() {
  local ca="$run_dir/ca" leaf="$run_dir/tls"
  openssl req -new -x509 -newkey rsa:3072 -nodes -days 365 -sha256 \
    -subj '/CN=VTelegramme local test CA' -keyout "$ca.key" -out "$ca.crt" \
    -addext "basicConstraints=critical,CA:TRUE,pathlen:0" -addext "keyUsage=critical,keyCertSign" 2>"$run_dir/ca.log"
  openssl req -new -newkey rsa:2048 -nodes -subj '/CN=auth.localhost' \
    -keyout "$leaf.key" -out "$leaf.csr" 2>"$run_dir/leaf.log"
  printf '%s\n' 'subjectAltName=DNS:auth.localhost' 'basicConstraints=critical,CA:FALSE' \
    'extendedKeyUsage=serverAuth' > "$leaf.ext"
  openssl x509 -req -in "$leaf.csr" -CA "$ca.crt" -CAkey "$ca.key" -CAcreateserial \
    -extfile "$leaf.ext" -days 364 -sha256 -out "$leaf.crt"
  kube create secret generic "$1" --type=kubernetes.io/tls \
    --from-file="$leaf.key" --from-file="$leaf.crt" --from-file="$ca.crt"
}
