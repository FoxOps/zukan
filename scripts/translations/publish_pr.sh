#!/usr/bin/env bash
# Commit the translations pulled from Tolgee to automation/tolgee-PROJECT and open or update
# its pull request into dev (called by .github/workflows/tolgee-pull.yml after sync.py pull).
#
#   scripts/translations/publish_pr.sh PROJECT REPORT.md
#
# - No change: nothing is committed, no pull request is opened.
# - The branch is rebuilt from dev each time, but only when every commit on it (not yet in
#   dev) was made by this bot: a branch someone else committed to is left alone (warning).
# - Pushes use --force-with-lease on the commit seen, so a concurrent change is never lost.
# - Afterwards, translations-check runs on the branch (pull requests opened with
#   GITHUB_TOKEN do not start pull_request workflows).
set -euo pipefail

project=${1:?project}
report=${2:?report}
case "$project" in
    server) title="Zukan Server" ;;
    app) title="Zukan App" ;;
    *) echo "::error::Unknown project '$project'"; exit 2 ;;
esac
branch="automation/tolgee-$project"
bot_name="github-actions[bot]"
bot_email="41898282+github-actions[bot]@users.noreply.github.com"
paths=(web/src/locales backend/app/locales android/app/src/main/res scripts/translations/state)

if [ -z "$(git status --porcelain -- "${paths[@]}")" ]; then
    echo "$title: no translation change, nothing to publish."
    exit 0
fi
other=$(git status --porcelain | grep -vE " ($(IFS='|'; echo "${paths[*]}"))/" || true)
if [ -n "$other" ]; then
    echo "::error::Unexpected changes outside the translation files:"
    echo "$other"
    exit 1
fi

remote_sha=""
if git ls-remote --exit-code --heads origin "$branch" > /dev/null; then
    git fetch --no-tags --quiet origin "refs/heads/$branch"
    remote_sha=$(git rev-parse FETCH_HEAD)
    authors=$(git log --format='%ae' "origin/dev..$remote_sha" | grep -vxF "$bot_email" || true)
    if [ -n "$authors" ]; then
        echo "::warning::$branch has commits by someone else ($(sort -u <<< "$authors" | tr '\n' ' ')): not updated. Merge or close its pull request, or delete the branch, to get the new translations."
        exit 0
    fi
fi

git checkout --quiet -B "$branch"
for path in "${paths[@]}"; do
    if [ -e "$path" ] || git ls-files --error-unmatch "$path" > /dev/null 2>&1; then git add -A -- "$path"; fi
done
git -c user.name="$bot_name" -c user.email="$bot_email" commit --quiet \
    -m "Translations from Tolgee ($title)" \
    -m "Reviewed translations pulled by .github/workflows/tolgee-pull.yml."

if [ -n "$remote_sha" ] && git diff --quiet "$remote_sha" HEAD; then
    echo "$branch already has these translations."
else
    git push --quiet --force-with-lease="refs/heads/$branch:$remote_sha" origin "HEAD:refs/heads/$branch"
fi

body=$(mktemp)
{
    echo "Reviewed translations from the Tolgee project **$title**, pulled by the weekly"
    echo "[Tolgee pull](${GITHUB_SERVER_URL:-https://github.com}/${GITHUB_REPOSITORY:-FoxOps/zukan}/actions/workflows/tolgee-pull.yml) workflow."
    echo
    echo "- Only translations marked *Reviewed* on Tolgee are included; English texts are never changed."
    echo "- **Conflicts** below were not applied: the repository's translation was kept."
    echo "- This branch is rebuilt by the bot. If you push to it, the bot stops updating it."
    echo "- Review the changes, then merge into \`dev\`. Nothing is merged automatically."
    echo
    head -c 60000 "$report" || true
} > "$body"

number=$(gh pr list --head "$branch" --base dev --state open --json number --jq '.[0].number // empty')
if [ -z "$number" ]; then
    gh pr create --base dev --head "$branch" --title "Translations from Tolgee ($title)" --body-file "$body"
else
    gh pr edit "$number" --body-file "$body"
    echo "Updated pull request #$number."
fi
rm -f "$body"

if ! gh workflow run translations-check.yml --ref "$branch" -f base=dev; then
    echo "::warning::Could not start translations-check on $branch: run it by hand (Actions → Translations check → Run workflow)."
fi
