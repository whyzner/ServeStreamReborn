#!/usr/bin/env bash
# Adds an APK to a test pre-release (never "latest"); both apps' runs add to the
# same tag. usage: publish-prerelease.sh TAG TITLE NOTES_FILE APK
set -euo pipefail
fail() { printf 'Pre-release upload: %s\n' "$*" >&2; exit 1; }
[[ $# == 4 ]] || fail 'Usage: publish-prerelease.sh TAG TITLE NOTES ASSET'
[[ ${GITHUB_ACTIONS:-} == true ]] || fail 'Run in GitHub Actions'
tag=$1 title=$2 notes=$3 asset=$4
repo=${GITHUB_REPOSITORY:?} commit=${GITHUB_SHA:?}
: "${GH_TOKEN:?}"
[[ $tag =~ ^apk-test-[0-9]{8}$ ]] || fail "Invalid test tag: $tag"
name=$(basename -- "$asset")
[[ $name =~ ^[A-Za-z0-9._-]+\.apk$ && -s $asset ]] || fail 'Expected a non-empty APK'
api="repos/$repo"
release=$(gh api "$api/releases/tags/$tag" 2>/dev/null || true)
if ! jq -e '.id' <<<"$release" >/dev/null 2>&1; then
    release=$(gh api --method POST "$api/releases" -f tag_name="$tag" -f target_commitish="$commit" \
        -f name="$title" -F body="@$notes" -F prerelease=true -f make_latest=false 2>/dev/null) ||
        release=$(gh api "$api/releases/tags/$tag")   # the other app's run created it meanwhile
else
    # second app: add its notes below the first one's
    body=$(jq -r '.body // ""' <<<"$release")
    if ! grep -qF "$(head -1 "$notes")" <<<"$body"; then
        printf '%s\n\n%s\n' "$body" "$(cat "$notes")" > /tmp/merged-notes.md
        gh api --method PATCH "$api/releases/$(jq -r .id <<<"$release")" -F body=@/tmp/merged-notes.md >/dev/null
    fi
fi
release_id=$(jq -er '.id' <<<"$release")
[[ $(jq -r '.prerelease' <<<"$release") == true ]] || fail "$tag exists and is not a pre-release"
upload_url=$(jq -er '.upload_url' <<<"$release"); upload_base=${upload_url%%\{*}
existing=$(jq -c --arg name "$name" 'first(.assets[]? | select(.name == $name)) // null' <<<"$release")
if [[ $existing != null ]]; then
    gh api --method DELETE "$api/releases/assets/$(jq -r .id <<<"$existing")" >/dev/null
fi
uploaded=$(printf 'header = "Authorization: Bearer %s"\n' "$GH_TOKEN" |
    curl --config - --silent --show-error --fail-with-body \
        --header 'Accept: application/vnd.github+json' --header 'Content-Type: application/octet-stream' \
        --data-binary "@$asset" "$upload_base?name=$name") || fail "upload of $name rejected"
jq -e --arg name "$name" --argjson size "$(stat -c %s -- "$asset")" '.state == "uploaded" and .name == $name and .size == $size' \
    <<<"$uploaded" >/dev/null || fail 'GitHub did not confirm the asset'
printf 'Published %s (sha256 %s) on pre-release %s\n' "$name" "$(sha256sum "$asset" | cut -d' ' -f1)" "$tag"
