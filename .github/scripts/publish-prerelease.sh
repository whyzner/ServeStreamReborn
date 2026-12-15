#!/usr/bin/env bash
# Adds an APK to a test pre-release (never "latest"); both apps' runs add to the
# same tag. usage: publish-prerelease.sh TAG TITLE NOTES_FILE APK [OLD_ASSET_PREFIX]
# An earlier APK of the same app (OLD_ASSET_PREFIX, e.g. "ServeStream-") and its
# notes section (the notes' first line) are replaced.
set -euo pipefail
fail() { printf 'Pre-release upload: %s\n' "$*" >&2; exit 1; }
[[ $# == 4 || $# == 5 ]] || fail 'Usage: publish-prerelease.sh TAG TITLE NOTES ASSET [OLD_ASSET_PREFIX]'
[[ ${GITHUB_ACTIONS:-} == true ]] || fail 'Run in GitHub Actions'
tag=$1 title=$2 notes=$3 asset=$4 prefix=${5:-}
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
    # this app's section (from its "### <app>" heading to the next heading) is replaced
    jq -r '.body // ""' <<<"$release" > /tmp/old-notes.md
    python3 - "$notes" <<'PY' > /tmp/merged-notes.md
import re, sys
new = open(sys.argv[1]).read().strip()
head = new.splitlines()[0].rsplit(' ', 1)[0]          # "### ServeStream Classic" without the version
old = open('/tmp/old-notes.md').read()
parts = re.split(r'(?m)^(?=### )', old)
kept = [p.strip() for p in parts if p.strip() and not p.startswith(head + ' ')]
print('\n\n'.join(kept + [new]))
PY
    gh api --method PATCH "$api/releases/$(jq -r .id <<<"$release")" -F body=@/tmp/merged-notes.md >/dev/null
    release=$(gh api "$api/releases/tags/$tag")
fi
release_id=$(jq -er '.id' <<<"$release")
[[ $(jq -r '.prerelease' <<<"$release") == true ]] || fail "$tag exists and is not a pre-release"
upload_url=$(jq -er '.upload_url' <<<"$release"); upload_base=${upload_url%%\{*}
# the same file, or an earlier version of the same app, is replaced
for id in $(jq -r --arg name "$name" --arg prefix "$prefix" \
        '.assets[]? | select(.name == $name or ($prefix != "" and (.name | startswith($prefix)))) | .id' <<<"$release"); do
    gh api --method DELETE "$api/releases/assets/$id" >/dev/null
done
uploaded=$(printf 'header = "Authorization: Bearer %s"\n' "$GH_TOKEN" |
    curl --config - --silent --show-error --fail-with-body \
        --header 'Accept: application/vnd.github+json' --header 'Content-Type: application/octet-stream' \
        --data-binary "@$asset" "$upload_base?name=$name") || fail "upload of $name rejected"
jq -e --arg name "$name" --argjson size "$(stat -c %s -- "$asset")" '.state == "uploaded" and .name == $name and .size == $size' \
    <<<"$uploaded" >/dev/null || fail 'GitHub did not confirm the asset'
printf 'Published %s (sha256 %s) on pre-release %s\n' "$name" "$(sha256sum "$asset" | cut -d' ' -f1)" "$tag"
