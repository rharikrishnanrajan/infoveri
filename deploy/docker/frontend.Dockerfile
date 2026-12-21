# ===================================================================
# Infoveri Frontend Dockerfile (multi-stage)
# Built with the repository root as context:
#   docker build -f deploy/docker/frontend.Dockerfile .
# Build argument: VITE_API_BASE_URL (default /api -> same-origin in prod)
# ===================================================================

# -------------------------------------------------------------------
# Build stage: pinned Node LTS. Install deps, copy legal pages into
# frontend/public/legal/, then build with VITE_API_BASE_URL.
# -------------------------------------------------------------------
FROM node:26-alpine AS builder
WORKDIR /build

ARG VITE_API_BASE_URL=/api
ENV VITE_API_BASE_URL=$VITE_API_BASE_URL

# Install dependencies first (cache layer).
COPY frontend/package.json frontend/package-lock.json ./
RUN npm ci

# Copy app sources.
COPY frontend/ .

# Copy legal pages to the repo-root location that the frontend's
# sync-legal script reads from (../legal relative to frontend/), so the
# prebuild step copies them into public/legal/ (Terms/Privacy pages).
COPY legal/ /legal/

# Production build (prebuild runs sync-legal, then vite build).
RUN npm run build

# -------------------------------------------------------------------
# Runtime stage: pinned nginxinc/nginx-unprivileged (non-root, port 8080).
# -------------------------------------------------------------------
FROM nginxinc/nginx-unprivileged:1.25-alpine

# Serve the built SPA.
COPY --from=builder /build/dist /usr/share/nginx/html

# Custom nginx config: SPA fallback, caching, security headers, /healthz.
COPY deploy/docker/nginx.conf /etc/nginx/conf.d/default.conf

EXPOSE 8080

# /healthz must return 200.
HEALTHCHECK --interval=30s --timeout=10s --start-period=10s --retries=3 \
  CMD wget --spider -q http://localhost:8080/healthz || exit 1
