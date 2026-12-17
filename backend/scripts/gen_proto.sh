#!/usr/bin/env bash
# Regenerates backend/internal/wire/*.pb.go from the shared schema in ../proto.
# Pins protoc 25.5 (matches protobuf-java 3.25.5 used by :core:proto) and protoc-gen-go v1.36.6,
# downloading both into a cache dir so the output is identical on every machine.
set -euo pipefail

PROTOC_VERSION="25.5"
PROTOC_GEN_GO_VERSION="v1.36.6"

here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
backend="$(cd "${here}/.." && pwd)"
repo="$(cd "${backend}/.." && pwd)"
cache="${AETHER_TOOL_CACHE:-${XDG_CACHE_HOME:-$HOME/.cache}/aether-tools}"
mkdir -p "${cache}"

case "$(uname -s)-$(uname -m)" in
  Linux-x86_64) platform="linux-x86_64" ;;
  Linux-aarch64) platform="linux-aarch_64" ;;
  Darwin-x86_64) platform="osx-x86_64" ;;
  Darwin-arm64) platform="osx-aarch_64" ;;
  *) echo "unsupported platform $(uname -s)-$(uname -m)" >&2; exit 1 ;;
esac

protoc_dir="${cache}/protoc-${PROTOC_VERSION}-${platform}"
if [[ ! -x "${protoc_dir}/bin/protoc" ]]; then
  tmp="$(mktemp -d)"
  trap 'rm -rf "${tmp}"' EXIT
  curl -sSfL -o "${tmp}/protoc.zip" \
    "https://github.com/protocolbuffers/protobuf/releases/download/v${PROTOC_VERSION}/protoc-${PROTOC_VERSION}-${platform}.zip"
  mkdir -p "${protoc_dir}"
  unzip -oq "${tmp}/protoc.zip" -d "${protoc_dir}"
fi

gobin="${cache}/go-bin-${PROTOC_GEN_GO_VERSION}"
if [[ ! -x "${gobin}/protoc-gen-go" ]]; then
  GOBIN="${gobin}" go install "google.golang.org/protobuf/cmd/protoc-gen-go@${PROTOC_GEN_GO_VERSION}"
fi

PATH="${gobin}:${PATH}" "${protoc_dir}/bin/protoc" \
  --proto_path="${repo}/proto" \
  --go_out="${backend}/internal/wire" \
  --go_opt=paths=source_relative \
  "${repo}/proto/aether_wire.proto"

echo "generated ${backend}/internal/wire/aether_wire.pb.go"
