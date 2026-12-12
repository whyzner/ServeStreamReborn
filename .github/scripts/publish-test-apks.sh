#!/usr/bin/env bash
set -euo pipefail

fail() {
    printf 'Test APK release: %s\n' "$*" >&2
    exit 1
}

[[ $# == 3 ]] || fail 'Expected release notes and two APKs'
[[ ${GITHUB_ACTIONS:-} == true ]] || fail 'Run publication in GitHub Actions'
repo=${GITHUB_REPOSITORY:?}
tag=${RELEASE_TAG:?}
commit=${REBORN_COMMIT:?}
: "${GH_TOKEN:?Use the GitHub Actions GITHUB_TOKEN}"
[[ $repo == whyzner/ServeStreamReborn && $tag == apk-test-20261212 ]] ||
    fail 'This workflow publishes the approved test release'
notes=$1
shift
for asset in "$@"; do
    name=$(basename -- "$asset")
    [[ $name =~ ^[A-Za-z0-9._-]+\.apk$ && -s $asset ]] || fail 'Invalid APK asset'
done

api="repos/$repo"
tag_ref="refs/tags/$tag"
tag_exists=$(gh api "$api/git/matching-refs/tags/$tag" --jq "any(.[]; .ref == \"$tag_ref\")")
if [[ $tag_exists == true ]]; then
    encoded_ref=$(jq -rn --arg ref "$tag_ref" '$ref | @uri')
    tagged_commit=$(gh api "$api/commits/$encoded_ref" --jq '.sha')
    [[ $tagged_commit == "$commit" ]] || fail "$tag points to a different commit"
fi

release=$(gh api --paginate "$api/releases?per_page=100" --jq ".[] | select(.tag_name == \"$tag\")" |
    jq -cs 'if length > 1 then error("Multiple releases for the test tag") else .[0] end')
if [[ $release == null ]]; then
    release=$(gh api --method POST "$api/releases" -f tag_name="$tag" -f target_commitish="$commit" \
        -f name='ServeStream 2.12.9 / Classic 1.0.8 Android 시험 배포' -F body="@$notes" \
        -F draft=true -F prerelease=true)
else
    jq -e '.prerelease' <<<"$release" >/dev/null || fail 'The release is not marked as a prerelease'
    if [[ $tag_exists == false ]]; then
        jq -e --arg sha "$commit" '.draft and .target_commitish == $sha' <<<"$release" >/dev/null ||
            fail "$tag release targets a different commit"
    fi
fi

release_id=$(jq -er '.id | select(type == "number" and . > 0 and floor == .)' <<<"$release")
upload_url=$(jq -er '.upload_url | select(type == "string")' <<<"$release")
upload_base=${upload_url%%\{*}
expected_base="https://uploads.github.com/repos/$repo/releases/$release_id/assets"
[[ ${upload_base,,} == "${expected_base,,}" ]] || fail 'Unexpected GitHub asset upload URL'

for asset in "$@"; do
    name=$(basename -- "$asset")
    digest="sha256:$(sha256sum -- "$asset" | cut -d ' ' -f 1)"
    existing=$(jq -c --arg name "$name" 'first(.assets[]? | select(.name == $name)) // null' <<<"$release")
    if [[ $existing == null ]]; then
        if ! uploaded=$(printf 'header = "Authorization: Bearer %s"\n' "$GH_TOKEN" |
            curl --config - --silent --show-error --fail-with-body \
                --header 'Accept: application/vnd.github+json' \
                --header 'X-GitHub-Api-Version: 2022-11-28' \
                --header 'Content-Type: application/vnd.android.package-archive' \
                --data-binary "@$asset" "$upload_base?name=$name"); then
            jq -r '.message // empty' <<<"$uploaded" >&2 || true
            fail "GitHub rejected $name for release $release_id"
        fi
        existing=$uploaded
    fi
    jq -e --arg name "$name" --argjson size "$(stat -c %s -- "$asset")" --arg digest "$digest" \
        '.name == $name and .state == "uploaded" and .size == $size and .digest == $digest' \
        <<<"$existing" >/dev/null || fail "$name has different or unverified content"
    printf 'Verified %s (%s)\n' "$name" "$digest"
done

if [[ $(jq -r '.draft' <<<"$release") == true ]]; then
    gh api --method PATCH "$api/releases/$release_id" -F draft=false -F prerelease=true -f make_latest=false \
        --jq '.html_url'
else
    jq -r '.html_url' <<<"$release"
fi
