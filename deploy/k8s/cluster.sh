#!/usr/bin/env bash
# The whole system on a local Kubernetes cluster (kind). Needs Docker running, kind, kubectl, JDK 25 via Gradle.
#   deploy/k8s/cluster.sh up            create the cluster, build images, deploy everything
#   deploy/k8s/cluster.sh images [tag]  build the images (default tag: dev) and load them into the cluster
#   deploy/k8s/cluster.sh down          delete the cluster INCLUDING its data
# The Compose containers must be stopped: both together do not fit in Docker's memory.
set -euo pipefail
cd "$(dirname "$0")/../.."
CLUSTER=bms
SERVICES="api-gateway catalog-service booking-service payment-service"
COMPOSE="docker compose -f deploy/compose/docker-compose.yml --profile observability"
k() { kubectl --context "kind-$CLUSTER" "$@"; }   # always this cluster, whatever kubectl points at
put() { k -n bms create "$@" --dry-run=client -o yaml | k apply -f -; }   # create, or update if it already exists

load() { # copies images from Docker into the cluster's node; one platform only, which "kind load" cannot do
  docker save --platform "linux/$(docker version -f '{{.Server.Arch}}')" "$@" \
    | docker exec -i "$CLUSTER-control-plane" ctr --namespace k8s.io images import - >/dev/null
}

load_infra() { # the image tags come from the manifests; what the node already has is skipped, so a re-run is quick
  local all i missing=()
  all=$(kubectl kustomize deploy/k8s/infra | awk '$1 == "image:" {print $2}')
  for i in $all; do
    docker exec "$CLUSTER-control-plane" crictl inspecti "$i" >/dev/null 2>&1 && continue
    docker image inspect "$i" >/dev/null 2>&1 || docker pull -q "$i"
    missing+=("$i")
  done
  [ ${#missing[@]} -eq 0 ] || load "${missing[@]}"
}

images() {
  local tag=${1:-dev} s names=()
  ./gradlew -q --no-daemon bootJar   # a Gradle daemon would keep ~1 GB this Mac needs for the cluster
  for s in $SERVICES; do
    docker build -q -f deploy/docker/Dockerfile -t "bms/$s:$tag" "services/$s/build/libs" >/dev/null
    names+=("bms/$s:$tag")
  done
  load "${names[@]}"
}

up() {
  if [ -n "$($COMPOSE ps -q)" ]; then   # lists running containers only
    echo "Stop the Compose containers first: $COMPOSE stop" >&2; exit 1
  fi
  kind get clusters 2>/dev/null | grep -qx "$CLUSTER" || kind create cluster --config deploy/k8s/kind/cluster.yaml --wait 120s
  load_infra
  images

  k apply -f deploy/k8s/infra/namespace.yaml
  # Same init script as Compose. Local-only passwords; a real cluster would get these from a secret store.
  put configmap postgres-init --from-file=deploy/compose/postgres/init
  put secret generic postgres-admin --from-literal=password=postgres
  for s in catalog booking payment; do
    put secret generic "$s-service-db" --from-literal=password="${s}_svc"
  done
  k apply -k deploy/k8s/metrics-server
  k -n kube-system scale deployment/coredns --replicas=1   # one is enough for one node
  k apply -k deploy/k8s/infra
  k -n bms rollout status statefulset/postgres statefulset/kafka --timeout=180s
  k apply -k deploy/k8s/kind
  for s in $SERVICES; do k -n bms rollout status "deployment/$s" --timeout=240s; done
  echo "Ready: http://localhost:8088"
}

case "${1:-}" in
  up) up ;;
  images) images "${2:-}" ;;
  down) kind delete cluster --name "$CLUSTER" ;;
  *) sed -n '2,6p' "$0"; exit 2 ;;
esac
