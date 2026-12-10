#!/usr/bin/env sh
# Build the shadesql image.
#
#   ./build.sh [--tag TAG] [--platform PLATFORM] [--timescaledb EDITION]
#
# --tag         image tag, default "latest"
# --platform    docker platform, default the host architecture (linux/amd64 on x86_64)
# --timescaledb TimescaleDB edition: apache (default) or community
#
# IMAGE overrides the image name (default "shadesql").
set -eu

tag="latest"
platform="linux/$(uname -m | sed 's|x86_64|amd64|; s|aarch64|arm64|; s|armv7l|arm/v7|')"
timescaledb="apache"
while [ $# -gt 0 ]; do
  case "$1" in
    --tag) tag="$2"; shift 2 ;;
    --tag=*) tag="${1#*=}"; shift ;;
    --platform) platform="$2"; shift 2 ;;
    --platform=*) platform="${1#*=}"; shift ;;
    --timescaledb) timescaledb="$2"; shift 2 ;;
    --timescaledb=*) timescaledb="${1#*=}"; shift ;;
    -h|--help) sed -n '2,10p' "$0"; exit 0 ;;
    *)
      echo "unknown argument: $1 (use --tag TAG, --platform PLATFORM and --timescaledb EDITION)" >&2
      exit 2
      ;;
  esac
done
case "$timescaledb" in
  apache|community) ;;
  *) echo "unknown TimescaleDB edition: $timescaledb (use apache or community)" >&2; exit 2 ;;
esac
image="${IMAGE:-shadesql}"

cd "$(dirname "$0")"
version=$(sed -n '/<artifactId>shadesql<\/artifactId>/{n;s|.*<version>\(.*\)</version>.*|\1|p;q;}' pom.xml)
commit=$(git describe --always --dirty 2>/dev/null || echo unknown)
echo "Building $image:$tag for $platform ($version, $commit, timescaledb $timescaledb)"
docker build --platform "$platform" \
  --build-arg "VERSION=$version" \
  --build-arg "COMMIT=$commit" \
  --build-arg "TIMESCALEDB=$timescaledb" \
  -t "$image:$tag" .
