#!/usr/bin/env bash
# deploy/scripts/deploy-frontend.sh
#
# Manual production deploy for the frontend ONLY.
#   1. checks the EKS cluster and the live backend image
#   2. builds infoveri-frontend from the repo root with VITE_API_BASE_URL
#   3. pushes the image to Docker Hub (run `docker login` yourself first)
#   4. updates the prod Kustomize overlay image tags
#   5. applies deploy/k8s/overlays/prod, waits for rollout (rolls back on
#      failure) and smoke-tests /healthz through a port-forward
#
# No secrets in this file. Requires on PATH:
#   docker, kubectl, kustomize, curl, and aws (unless UPDATE_KUBECONFIG=false)
#
# Usage:
#   REGISTRY=<dockerhub-user-or-org> bash deploy/scripts/deploy-frontend.sh
#
# Optional environment overrides:
#   TAG                 immutable image tag (default: frontend-<UTC>-<sha>)
#   IMAGE_NAME          default infoveri-frontend
#   K8S_NAMESPACE       default webapps
#   AWS_REGION          default us-east-1
#   EKS_CLUSTER         default EKS-1
#   OVERLAY_DIR         default deploy/k8s/overlays/prod
#   DOCKERFILE          default deploy/docker/frontend.Dockerfile
#   VITE_API_BASE_URL   default /api (baked in at build time)
#   UPDATE_KUBECONFIG   default true; set false to use the current context
#   ROLLOUT_TIMEOUT     default 300s
#   HEALTH_PORT         default 18081 (local port-forward for the smoke test)

set -euo pipefail
set +x

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT_DIR="$(cd "$SCRIPT_DIR/../.." && pwd)"
cd "$ROOT_DIR"

REGISTRY="${REGISTRY:-CHANGE_ME_DOCKERHUB_USER}"
IMAGE_NAME="${IMAGE_NAME:-infoveri-frontend}"
K8S_NAMESPACE="${K8S_NAMESPACE:-webapps}"
AWS_REGION="${AWS_REGION:-us-east-1}"
EKS_CLUSTER="${EKS_CLUSTER:-EKS-1}"
OVERLAY_DIR="${OVERLAY_DIR:-deploy/k8s/overlays/prod}"
DOCKERFILE="${DOCKERFILE:-deploy/docker/frontend.Dockerfile}"
VITE_API_BASE_URL="${VITE_API_BASE_URL:-/api}"
UPDATE_KUBECONFIG="${UPDATE_KUBECONFIG:-true}"
ROLLOUT_TIMEOUT="${ROLLOUT_TIMEOUT:-300s}"
HEALTH_PORT="${HEALTH_PORT:-18081}"

if [ -z "$REGISTRY" ] || [ "${REGISTRY#CHANGE_ME}" != "$REGISTRY" ]; then
  echo "ERROR: set REGISTRY to your Docker Hub user or org, e.g.:" >&2
  echo "  REGISTRY=<dockerhub-user-or-org> bash deploy/scripts/deploy-frontend.sh" >&2
  exit 1
fi

# Default tag is immutable: UTC timestamp + short commit.
GIT_SHORT="$(git rev-parse --short=7 HEAD 2>/dev/null || echo nogit)"
TAG="${TAG:-frontend-$(date -u +%Y%m%d%H%M%S)-${GIT_SHORT}}"

if [ "$(printf '%s' "$TAG" | tr '[:upper:]' '[:lower:]')" = "latest" ]; then
  echo "ERROR: refusing to deploy the mutable tag 'latest'. Pass an immutable TAG." >&2
  exit 1
fi
if ! printf '%s' "$TAG" | grep -Eq '^[A-Za-z0-9_][A-Za-z0-9_.-]{0,127}$'; then
  echo "ERROR: invalid Docker tag: $TAG" >&2
  exit 1
fi

for tool in docker kubectl kustomize curl; do
  if ! command -v "$tool" >/dev/null 2>&1; then
    echo "ERROR: required tool '$tool' was not found on PATH." >&2
    exit 1
  fi
done
if [ "$UPDATE_KUBECONFIG" = "true" ] && ! command -v aws >/dev/null 2>&1; then
  echo "ERROR: 'aws' was not found on PATH (or set UPDATE_KUBECONFIG=false)." >&2
  exit 1
fi
if [ ! -f "$DOCKERFILE" ]; then
  echo "ERROR: Dockerfile not found: $ROOT_DIR/$DOCKERFILE" >&2
  exit 1
fi

OVERLAY_FILE="$OVERLAY_DIR/kustomization.yaml"
if [ ! -f "$OVERLAY_FILE" ]; then
  echo "ERROR: Kustomize overlay not found: $ROOT_DIR/$OVERLAY_FILE" >&2
  exit 1
fi

IMAGE_REF="${REGISTRY}/${IMAGE_NAME}:${TAG}"

# -------------------------------------------------------------------
# Failure cleanup: remove temp files/port-forward; restore the overlay
# file unless the deployment completed successfully.
# -------------------------------------------------------------------
BACKUP_FILE=""
DEPLOY_OK="false"
PF_PID=""
PF_LOG=""

cleanup() {
  if [ -n "$PF_PID" ]; then
    kill "$PF_PID" 2>/dev/null || true
    wait "$PF_PID" 2>/dev/null || true
  fi
  if [ -n "$PF_LOG" ]; then
    rm -f "$PF_LOG"
  fi
  if [ "$DEPLOY_OK" != "true" ] && [ -n "$BACKUP_FILE" ] && [ -f "$BACKUP_FILE" ]; then
    cp "$BACKUP_FILE" "$OVERLAY_FILE"
    echo "Restored $OVERLAY_FILE after the failed deploy." >&2
  fi
  if [ -n "$BACKUP_FILE" ]; then
    rm -f "$BACKUP_FILE"
  fi
}
trap cleanup EXIT

rollback_frontend() {
  echo "ERROR: frontend rollout failed; rolling back infoveri-frontend." >&2
  if kubectl -n "$K8S_NAMESPACE" rollout undo deployment/infoveri-frontend; then
    kubectl -n "$K8S_NAMESPACE" rollout status deployment/infoveri-frontend \
      --timeout="$ROLLOUT_TIMEOUT" || true
  else
    echo "WARNING: rollout undo failed (first deployment has no previous revision?)." >&2
  fi
}

smoke_test_frontend() {
  PF_LOG="$(mktemp)"
  kubectl -n "$K8S_NAMESPACE" port-forward svc/infoveri-frontend "${HEALTH_PORT}:80" \
    >"$PF_LOG" 2>&1 &
  PF_PID=$!

  local health=""
  local i=0
  while [ "$i" -lt 30 ]; do
    if ! kill -0 "$PF_PID" 2>/dev/null; then
      echo "ERROR: port-forward exited before the health check:" >&2
      sed 's/^/  /' "$PF_LOG" >&2 || true
      return 1
    fi
    if health="$(curl -fsS "http://127.0.0.1:${HEALTH_PORT}/healthz" 2>/dev/null)"; then
      break
    fi
    i=$((i + 1))
    sleep 1
  done

  if [ -z "$health" ]; then
    echo "ERROR: frontend /healthz did not respond. Port-forward log:" >&2
    sed 's/^/  /' "$PF_LOG" >&2 || true
    return 1
  fi

  health="$(printf '%s' "$health" | tr -d '\r\n')"
  echo "Frontend /healthz returned: $health"
  if [ "$health" != "ok" ]; then
    echo "ERROR: unexpected /healthz response." >&2
    return 1
  fi

  kill "$PF_PID" 2>/dev/null || true
  wait "$PF_PID" 2>/dev/null || true
  PF_PID=""
  rm -f "$PF_LOG"
  PF_LOG=""
  return 0
}

echo "== Infoveri frontend deploy =="
echo "Image:   $IMAGE_REF"
echo "Overlay: $OVERLAY_FILE"
echo "EKS:     cluster '$EKS_CLUSTER' in $AWS_REGION, namespace '$K8S_NAMESPACE'"

# -------------------------------------------------------------------
# 1. Connect and check the cluster / live backend
# -------------------------------------------------------------------
echo "[1/6] Connecting to the cluster ..."
if [ "$UPDATE_KUBECONFIG" = "true" ]; then
  aws eks update-kubeconfig --region "$AWS_REGION" --name "$EKS_CLUSTER" >/dev/null
else
  echo "UPDATE_KUBECONFIG=false: using the current kubectl context."
fi
kubectl get namespace "$K8S_NAMESPACE" >/dev/null

# The prod overlay is shared with the backend. Preserve the live backend
# image so applying it for a frontend deploy never rolls the backend back
# to an old/placeholder tag.
BACKEND_DEPLOYMENT="$(kubectl -n "$K8S_NAMESPACE" get deployment infoveri-backend \
  --ignore-not-found -o name)"
if [ -z "$BACKEND_DEPLOYMENT" ]; then
  echo "ERROR: deployment/infoveri-backend was not found in namespace '$K8S_NAMESPACE'." >&2
  echo "Deploy the backend first (Jenkins pipeline) so the shared overlay is safe to apply." >&2
  exit 1
fi
LIVE_BACKEND_IMAGE="$(kubectl -n "$K8S_NAMESPACE" get deployment infoveri-backend \
  -o jsonpath='{.spec.template.spec.containers[?(@.name=="backend")].image}')"
if [ -z "$LIVE_BACKEND_IMAGE" ]; then
  echo "ERROR: could not read the live backend image from deployment/infoveri-backend." >&2
  exit 1
fi
echo "Preserving live backend image: $LIVE_BACKEND_IMAGE"

# -------------------------------------------------------------------
# 2. Build from the repository root (same context as Compose/Jenkins)
# -------------------------------------------------------------------
echo "[2/6] Building $IMAGE_REF ..."
DOCKER_BUILDKIT=1 docker build \
  -f "$DOCKERFILE" \
  --build-arg "VITE_API_BASE_URL=${VITE_API_BASE_URL}" \
  -t "$IMAGE_REF" \
  "$ROOT_DIR"

# -------------------------------------------------------------------
# 3. Push (uses the local Docker login; never put credentials here)
# -------------------------------------------------------------------
echo "[3/6] Pushing $IMAGE_REF ..."
docker push "$IMAGE_REF"

# -------------------------------------------------------------------
# 4. Update the prod overlay tags
# -------------------------------------------------------------------
BACKUP_FILE="$(mktemp)"
cp "$OVERLAY_FILE" "$BACKUP_FILE"

echo "[4/6] Updating $OVERLAY_FILE ..."
(
  cd "$OVERLAY_DIR"
  kustomize edit set image "infoveri-backend=${LIVE_BACKEND_IMAGE}"
  kustomize edit set image "infoveri-frontend=${IMAGE_REF}"
)

# -------------------------------------------------------------------
# 5. Apply and wait for the rollout; roll back on failure
# -------------------------------------------------------------------
echo "[5/6] Applying $OVERLAY_DIR ..."
kubectl apply -k "$OVERLAY_DIR"

if ! kubectl -n "$K8S_NAMESPACE" rollout status deployment/infoveri-frontend \
  --timeout="$ROLLOUT_TIMEOUT"; then
  rollback_frontend
  exit 1
fi

# -------------------------------------------------------------------
# 6. Smoke test /healthz through a port-forward
# -------------------------------------------------------------------
echo "[6/6] Smoke-testing frontend /healthz ..."
if ! smoke_test_frontend; then
  rollback_frontend
  exit 1
fi

DEPLOY_OK="true"
echo "Frontend deployed: $IMAGE_REF"
echo "Rollout: deployment/infoveri-frontend in namespace '$K8S_NAMESPACE' is available."
echo "Note: $OVERLAY_FILE now records the deployed tags; commit it if you want Git to reflect them."
