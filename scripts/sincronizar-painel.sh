#!/usr/bin/env bash
# Leva para o painel a política e o SQL que o sistema usa de verdade.
# Rode sempre que mudar opa/policy.rego ou postgres-init/01-init-rls.sql.
set -euo pipefail
cd "$(dirname "$0")/.."

destino=tenantcore/src/main/resources/static/painel/regras
temporario=$(mktemp -d)
trap 'rm -rf "$temporario"' EXIT

# Normaliza a quebra de linha para a cópia ser igual em qualquer sistema.
for origem in opa/policy.rego postgres-init/01-init-rls.sql; do
  tr -d "\r" < "$origem" > "$destino/$(basename "$origem")"
done
opa build -t wasm -e nexus/authz opa/policy.rego -o "$temporario/bundle.tar.gz"
tar -xzf "$temporario/bundle.tar.gz" -C "$temporario" /policy.wasm
cp "$temporario/policy.wasm" "$destino/policy.wasm"
