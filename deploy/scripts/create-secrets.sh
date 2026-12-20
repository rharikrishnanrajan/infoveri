#!/usr/bin/env bash
# deploy/scripts/create-secrets.sh
#
# Creates or updates the Kubernetes Secret `infoveri-secrets` in namespace
# `webapps` from the repository-root .env file.
#
# Reads ONLY an explicit allow-list of secret key names. Never reads the whole
# file into the Secret and never prints or logs values. Values are passed to
# kubectl through a temporary file (mode 600) that is deleted on exit.
# Requires kubectl configured for the target EKS cluster.

set -euo pipefail
set +x

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT_DIR="$(cd "$SCRIPT_DIR/../.." && pwd)"
ENV_FILE="$ROOT_DIR/.env"

NAMESPACE="${K8S_NAMESPACE:-webapps}"
SECRET_NAME="${SECRET_NAME:-infoveri-secrets}"

# Explicit allow-list (names only). Add FILE_ENCRYPTION_KEY_<ID> entries when
# you add or rotate encryption keys.
ALLOW_LIST=(
  DB_URL
  DB_USERNAME
  DB_PASSWORD
  SUPABASE_SECRET_KEY
  JWT_SECRET
  FILE_ENCRYPTION_KEY_K1
  SMTP_HOST
  SMTP_PORT
  SMTP_USERNAME
  SMTP_PASSWORD
)

REQUIRED=(
  DB_URL
  DB_USERNAME
  DB_PASSWORD
  SUPABASE_SECRET_KEY
  JWT_SECRET
  FILE_ENCRYPTION_KEY_K1
)

if [[ ! -f "$ENV_FILE" ]]; then
  echo "ERROR: repository-root .env not found: $ENV_FILE" >&2
  exit 1
fi

TMP_FILE="$(mktemp)"
chmod 600 "$TMP_FILE"
cleanup() { rm -f "$TMP_FILE"; }
trap cleanup EXIT

# Read only allow-listed keys from .env, line by line, without echoing anything.
for key in "${ALLOW_LIST[@]}"; do
  line="$(grep -E "^${key}=" "$ENV_FILE" | tail -n 1 || true)"
  if [[ -z "$line" ]]; then
    continue
  fi
  value="${line#*=}"
  # Strip trailing CR (Windows CRLF line endings).
  value="${value%$'\r'}"
  # Strip optional matching surrounding quotes.
  if [[ ${#value} -ge 2 ]]; then
    first="${value:0:1}"
    last="${value: -1}"
    if [[ ( "$first" == '"' && "$last" == '"' ) || ( "$first" == "'" && "$last" == "'" ) ]]; then
      value="${value:1:${#value}-2}"
    fi
  fi
  if [[ -n "$value" ]]; then
    printf '%s=%s\n' "$key" "$value" >> "$TMP_FILE"
  fi
done

if [[ ! -s "$TMP_FILE" ]]; then
  echo "ERROR: no non-empty allow-listed secret keys found in .env" >&2
  exit 1
fi

# Warn about missing required keys by NAME only (never values).
missing=()
for key in "${REQUIRED[@]}"; do
  if ! grep -qE "^${key}=.+" "$TMP_FILE"; then
    missing+=("$key")
  fi
done
if (( ${#missing[@]} > 0 )); then
  echo "WARNING: missing or empty required keys in .env: ${missing[*]}" >&2
fi

# Build the Secret YAML on the fly and apply it; values are never echoed.
kubectl create secret generic "$SECRET_NAME" \
  --namespace "$NAMESPACE" \
  --from-env-file="$TMP_FILE" \
  --dry-run=client -o yaml \
  | kubectl apply -f -

echo "Secret '$SECRET_NAME' applied in namespace '$NAMESPACE'."
