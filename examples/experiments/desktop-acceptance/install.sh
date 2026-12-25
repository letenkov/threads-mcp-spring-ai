#!/usr/bin/env bash
# Install only the local offline P5 build in the selected Codex profile.
set -euo pipefail
cd "$(dirname "$0")/target"
archive=threads-p5-test-0.1.0.zip
if command -v shasum >/dev/null; then
    shasum -a 256 -c "$archive.sha256"
else
    sha256sum -c "$archive.sha256"
fi
root="$HOME/.local/share/threads-p5-local"
mkdir -p "$HOME/.local/share"
mkdir "$root"
mkdir -p "$root/.agents/plugins" "$root/plugins/threads-p5-test"
unzip -q "$archive" -d "$root/plugins/threads-p5-test"
cat > "$root/.agents/plugins/marketplace.json" <<'JSON'
{"name":"threads-p5-local","plugins":[{"name":"threads-p5-test","source":{"source":"local","path":"./plugins/threads-p5-test"},"policy":{"installation":"AVAILABLE","authentication":"ON_USE"},"category":"Developer Tools"}]}
JSON
codex plugin marketplace add "$root"
codex plugin add threads-p5-test@threads-p5-local
