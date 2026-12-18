#!/usr/bin/env bash
# Downloads geoip.dat / geosite.dat bundled into the APK (used by routing rules
# like geosite:category-ru or geoip:ru in your Remnawave Xray JSON template).
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
DEST="$ROOT/app/src/main/assets"
repo=runetfreedom/russia-v2ray-rules-dat
BASE="${GEO_BASE_URL:-https://github.com/$repo/releases/latest/download}"

# A release can be marked latest before either asset is attached. Pick a complete
# pair from one published tag. Keep the explicit mirror and local curl-only builds.
if [[ -z "${GEO_BASE_URL:-}" ]] && command -v jq >/dev/null; then
  tag=$(curl -fsSL --max-time 15 "https://api.github.com/repos/$repo/releases?per_page=10" |
    jq -r 'first(.[] | select(.draft == false and .prerelease == false)
      | select([.assets[] | select(.state == "uploaded" and .size > 0) | .name]
        | contains(["geoip.dat", "geosite.dat"])) | .tag_name) // empty') || tag=""
  if [[ "$tag" =~ ^[0-9]{12}$ ]]; then
    BASE="https://github.com/$repo/releases/download/$tag"
    echo "Geo release: $tag"
  fi
fi

mkdir -p "$DEST"
for f in geoip.dat geosite.dat; do
  # GitHub's release downloads sometimes answer 504 for a minute: wait it out.
  curl -fL --retry 10 --retry-delay 30 --retry-all-errors -o "$DEST/$f" "$BASE/$f"
done
ls -lh "$DEST"/*.dat
