#!/usr/bin/env bash
set -euo pipefail

cd -- "$(dirname -- "${BASH_SOURCE[0]}")"

if [[ $# -gt 1 || ( $# -eq 1 && "$1" != "--local-only" ) ]]; then
  echo "Usage: $0 [--local-only]" >&2
  exit 2
fi
local_only=${1:-}

release_changes() {
  git status --porcelain --untracked-files=normal -- . ':!outputs/'
}

if [[ -z "$local_only" ]]; then
  for tool in gh node; do
    command -v "$tool" >/dev/null || { echo "Install $tool or run with --local-only." >&2; exit 1; }
  done
  if [[ -n "$(release_changes)" ]]; then
    echo "Commit release changes first or run with --local-only." >&2
    exit 1
  fi
  build_commit=$(git rev-parse HEAD)
fi

export JAVA_HOME="/Library/Java/JavaVirtualMachines/jdk-21.jdk/Contents/Home"
export PATH="$JAVA_HOME/bin:$PATH"

echo "Using JAVA_HOME=$JAVA_HOME"
java -version

./gradlew --stop
./gradlew clean packageDmg

if [[ -n "$local_only" ]]; then exit 0; fi

if [[ "$(git rev-parse HEAD)" != "$build_commit" || -n "$(release_changes)" ]]; then
  echo "Mac build succeeded, but source files or HEAD changed during the build; no draft was created." >&2
  exit 1
fi

repo=$(gh repo view --json nameWithOwner --jq .nameWithOwner)
remote_main=$(git ls-remote --heads "https://github.com/$repo.git" refs/heads/main)
if [[ "${remote_main%%$'\t'*}" != "$build_commit" ]]; then
  echo "Mac build succeeded, but this commit isn't the tip of GitHub's main. Push it before creating a draft." >&2
  exit 1
fi

release_dir=$(mktemp -d)
trap 'rm -f -- "$release_dir/release-notes.md" "$release_dir/metadata"; rmdir -- "$release_dir"' EXIT
GITHUB_OUTPUT="$release_dir/metadata" node tools/prepare-windows-release.mjs "$release_dir"
release_tag=$(sed -n 's/^tag=//p' "$release_dir/metadata")
node tools/windows-release-draft.mjs draft "$repo" "$build_commit" "$release_tag" "$release_dir"
