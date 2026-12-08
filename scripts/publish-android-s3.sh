#!/usr/bin/env bash
# Puts a build's APKs into Yandex Object Storage (S3-compatible) for the in-app updater
# (the app's side: app/src/main/java/com/titanvps/app/data/UpdateManifest.kt).
#   release: android/<versionCode>/titan-vps-{arm64,armv7,universal}.apk, then android/latest.json,
#            written last: until it is, apps keep seeing the previous version;
#   test:    android-test/<versionCode>/titan-vps-*.apk and no manifest (never offered by the app).
# Then it reads back what apps will download, as they will (public, no credentials), and lists
# the links in the job summary.
#
# Env: BUCKET, VERSION_CODE, VERSION_NAME; AWS_ACCESS_KEY_ID and AWS_SECRET_ACCESS_KEY (only aws
# reads them, nothing prints them); APK_DIR (default out/release); S3_ENDPOINT only to try it
# against another S3-compatible storage.
# Usage: scripts/publish-android-s3.sh release|test
set -euo pipefail

ENDPOINT=${S3_ENDPOINT:-https://storage.yandexcloud.net}
ABIS=(arm64 armv7 universal)
export AWS_DEFAULT_REGION=${AWS_DEFAULT_REGION:-ru-central1}
# Newer AWS CLIs add CRC checksums that S3-compatible storages may refuse.
export AWS_REQUEST_CHECKSUM_CALCULATION=${AWS_REQUEST_CHECKSUM_CALCULATION:-when_required}
export AWS_RESPONSE_CHECKSUM_VALIDATION=${AWS_RESPONSE_CHECKSUM_VALIDATION:-when_required}

mode=${1:-}
case "$mode" in
  release) prefix=android ;;
  test) prefix=android-test ;;
  *) echo "usage: $0 release|test" >&2; exit 2 ;;
esac
: "${BUCKET:?}" "${VERSION_CODE:?}" "${VERSION_NAME:?}"
apk_dir=${APK_DIR:-out/release}
[[ $BUCKET =~ ^[a-z0-9][a-z0-9.-]{1,61}[a-z0-9]$ ]] || { echo "::error::YC_S3_BUCKET is not a bucket name"; exit 1; }
[[ $VERSION_CODE =~ ^[1-9][0-9]{0,8}$ ]] || { echo "::error::VERSION_CODE is not a version code: $VERSION_CODE"; exit 1; }
for abi in "${ABIS[@]}"; do
  [ -s "$apk_dir/titan-vps-$abi.apk" ] || { echo "::error::no $apk_dir/titan-vps-$abi.apk"; exit 1; }
done
public=$ENDPOINT/$BUCKET
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT

# One PUT per file (s3api, not s3 cp: cp's multipart uploads have been reported to ignore the
# checksum settings above).
put() { # key file content-type [cache-control]
  local args=(s3api put-object --endpoint-url "$ENDPOINT" --bucket "$BUCKET" --key "$1" --body "$2" --content-type "$3")
  [ -z "${4:-}" ] || args+=(--cache-control "$4")
  aws "${args[@]}" > /dev/null
  echo "uploaded $1"
}

# The object as anyone gets it: true when it has [size] bytes, or (with [file]) the same bytes.
public_ok() { # url size [file]
  local attempt got
  for attempt in 1 2 3; do
    if [ -n "${3:-}" ]; then
      curl -fsS -H 'Cache-Control: no-cache' -o "$tmp/public" "$1" && cmp -s "$tmp/public" "$3" && return 0
    else
      got=$(curl -fsSI "$1" | tr -d '\r' | awk 'tolower($1) == "content-length:" { n = $2 } END { print n }') || got=
      [ "$got" = "$2" ] && return 0
    fi
    [ "$attempt" = 3 ] || sleep 5
  done
  return 1
}

for abi in "${ABIS[@]}"; do
  put "$prefix/$VERSION_CODE/titan-vps-$abi.apk" "$apk_dir/titan-vps-$abi.apk" application/vnd.android.package-archive
done

manifest=
if [ "$mode" = release ]; then
  apks='{}'
  for abi in "${ABIS[@]}"; do
    f=$apk_dir/titan-vps-$abi.apk
    sha=$(sha256sum "$f" | cut -d' ' -f1)
    [[ $sha =~ ^[0-9a-f]{64}$ ]] || { echo "::error::no SHA-256 of $f"; exit 1; }
    apks=$(jq -c --arg abi "$abi" --arg file "$VERSION_CODE/titan-vps-$abi.apk" --arg sha "$sha" \
      --argjson size "$(stat -c %s "$f")" '.[$abi] = {file: $file, sha256: $sha, size: $size}' <<< "$apks")
  done
  jq -n --argjson code "$VERSION_CODE" --arg name "$VERSION_NAME" --argjson apks "$apks" \
    '{versionCode: $code, versionName: $name, apks: $apks}' > "$tmp/latest.json"
  # A newer release is already out (this is a re-run of an older one): it stays the latest.
  current=$(curl -fsS -H 'Cache-Control: no-cache' "$public/$prefix/latest.json" 2>/dev/null |
    jq -r '.versionCode // 0' 2>/dev/null) || current=0
  if [[ $current =~ ^[0-9]+$ ]] && [ "$current" -gt "$VERSION_CODE" ]; then
    echo "::warning::$prefix/latest.json already has version $current, newer than $VERSION_CODE: left as it is"
  else
    put "$prefix/latest.json" "$tmp/latest.json" application/json no-cache
    manifest=$tmp/latest.json
  fi
fi

unreadable=()
for abi in "${ABIS[@]}"; do
  key=$prefix/$VERSION_CODE/titan-vps-$abi.apk
  public_ok "$public/$key" "$(stat -c %s "$apk_dir/titan-vps-$abi.apk")" || unreadable+=("$key")
done
if [ -n "$manifest" ]; then
  public_ok "$public/$prefix/latest.json" 0 "$manifest" || unreadable+=("$prefix/latest.json")
fi

if [ -n "${GITHUB_STEP_SUMMARY:-}" ]; then
  {
    if [ "$mode" = release ]; then echo "### Titan VPS $VERSION_NAME: Yandex Object Storage"; else echo "### Titan VPS тест $VERSION_NAME: Yandex Object Storage"; fi
    echo
    for abi in "${ABIS[@]}"; do echo "- [titan-vps-$abi.apk]($public/$prefix/$VERSION_CODE/titan-vps-$abi.apk)"; done
    [ -z "$manifest" ] || echo "- [latest.json]($public/$prefix/latest.json)"
  } >> "$GITHUB_STEP_SUMMARY"
fi

if [ ${#unreadable[@]} -gt 0 ]; then
  message="uploaded, but not publicly readable as uploaded (is public read on for the bucket's objects?): ${unreadable[*]}"
  # A release apps can't download is no release: the GitHub release after this step doesn't happen.
  if [ "$mode" = release ]; then echo "::error::$message"; exit 1; fi
  echo "::warning::$message"
fi
