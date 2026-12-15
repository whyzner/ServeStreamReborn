#!/usr/bin/env bash
set -euo pipefail

fail() {
    printf 'Release upload: %s\n' "$*" >&2
    exit 1
}

[[ $# == 5 ]] || fail 'Usage: publish-release.sh TAG TITLE NOTES ASSET MAKE_LATEST'
[[ ${GITHUB_ACTIONS:-} == true ]] || fail 'Run the release upload in GitHub Actions'
tag=$1 title=$2 notes=$3 asset=$4 make_latest=$5
repo=${GITHUB_REPOSITORY:?Set GITHUB_REPOSITORY}
commit=${GITHUB_SHA:?Set GITHUB_SHA}
: "${GH_TOKEN:?Use the GitHub Actions GITHUB_TOKEN}"

name=$(basename -- "$asset")
[[ $tag =~ ^(classic-)?v[0-9]+\.[0-9]+\.[0-9]+$ ]] || fail "Invalid version tag: $tag"
[[ $name =~ ^[A-Za-z0-9._-]+\.(apk|zip)$ && -s $asset ]] || fail 'Expected a non-empty APK or ZIP'
[[ -f $notes && ( $make_latest == true || $make_latest == false ) ]] || fail 'Invalid release notes or latest option'

api="repos/$repo"
# A public repository publishes only from a manual run that asked for it
# (publish_release); a push alone never puts a release in front of everyone.
if [[ $(gh api "$api" --jq '.private and .visibility == "private"') != true &&
      ${PUBLIC_RELEASE_APPROVED:-false} != true ]]; then
    fail 'The repository is public: publish a release only from a manual run with publish_release'
fi

# Check the exact tag in case an existing tag would override target_commitish.
tag_ref="refs/tags/$tag"
tag_exists=$(gh api "$api/git/matching-refs/tags/$tag" \
    --jq "any(.[]; .ref == \"$tag_ref\")")
if [[ $tag_exists == true ]]; then
    encoded_ref=$(jq -rn --arg ref "$tag_ref" '$ref | @uri')
    tagged_commit=$(gh api "$api/commits/$encoded_ref" --jq '.sha')
    [[ $tagged_commit == "$commit" ]] || fail "$tag points to a different build commit"
fi

# The write-scoped token can see drafts, including drafts from an interrupted run.
release=$(gh api --paginate "$api/releases?per_page=100" \
    --jq ".[] | select(.tag_name == \"$tag\")" |
    jq -cs 'if length > 1 then error("Multiple releases for the version tag") else .[0] end')
if [[ $release == null ]]; then
    release=$(gh api --method POST "$api/releases" \
        -f tag_name="$tag" -f target_commitish="$commit" -f name="$title" \
        -F body="@$notes" -F draft=true)
elif [[ $tag_exists == false ]]; then
    jq -e --arg commit "$commit" '.draft and .target_commitish == $commit' <<<"$release" >/dev/null ||
        fail "$tag release is associated with a different build commit"
fi

release_id=$(jq -er '.id | select(type == "number" and . > 0 and floor == .)' <<<"$release")
upload_url=$(jq -er '.upload_url | select(type == "string")' <<<"$release")
upload_base=${upload_url%%\{*}
expected_base="https://uploads.github.com/repos/$repo/releases/$release_id/assets"
[[ ${upload_base,,} == "${expected_base,,}" ]] || fail 'GitHub returned an unexpected asset upload URL'

existing=$(jq -c --arg name "$name" 'first(.assets[]? | select(.name == $name)) // null' <<<"$release")
digest="sha256:$(sha256sum -- "$asset" | cut -d ' ' -f 1)"
if [[ $existing == null ]]; then
    # Pass the token through stdin so it does not appear in the curl argument list.
    if ! uploaded=$(printf 'header = "Authorization: Bearer %s"\n' "$GH_TOKEN" |
        curl --config - --silent --show-error --fail-with-body \
            --header 'Accept: application/vnd.github+json' \
            --header 'X-GitHub-Api-Version: 2022-11-28' \
            --header 'Content-Type: application/octet-stream' \
            --data-binary "@$asset" "$upload_base?name=$name"); then
        jq -r '.message // empty' <<<"$uploaded" >&2 || true
        fail "GitHub rejected $name for release $release_id"
    fi
    jq -e --arg name "$name" --argjson size "$(stat -c %s -- "$asset")" \
        --arg digest "$digest" \
        '.state == "uploaded" and .name == $name and .size == $size and ((.digest // $digest) == $digest)' \
        <<<"$uploaded" >/dev/null || fail 'GitHub did not confirm the expected asset'
else
    jq -e --arg digest "$digest" '.state == "uploaded" and .digest == $digest' <<<"$existing" >/dev/null ||
        fail "$name already exists with different or unverified content"
fi

if [[ $(jq -r '.draft' <<<"$release") == true ]]; then
    gh api --method PATCH "$api/releases/$release_id" -F draft=false -f make_latest="$make_latest" >/dev/null
fi
printf 'Verified %s on release %s (ID %s)\n' "$name" "$tag" "$release_id"
