# Translations: GitHub ⇄ Tolgee

Zukan's interface texts are translated by the community on [Tolgee](https://tolgee.io)
(Tolgee Cloud, free plan), in two projects:

| Project | Tolgee | Holds |
|---|---|---|
| Zukan Server | [project 37115](https://app.tolgee.io/projects/37115) | web interface (`web/src/locales`), maintenance page (`backend/app/locales/maintenance`, namespace `maintenance`) |
| Zukan App | [project 37116](https://app.tolgee.io/projects/37116) | Android app (`android/app/src/main/res/values*/`) |

Tolgee is a **development tool only**. The applications never call it: translations are
files in this repository, bundled into the Docker image and the APK as before. No Tolgee
SDK, no Tolgee credentials in any build. If Tolgee is down, nothing but the sync stops.

Contributor guide (how to translate): [CONTRIBUTING.md → Translating Zukan](../../CONTRIBUTING.md#translating-zukan).

## How it works

```
 developers ── English keys/texts ──► dev ──(tolgee-push.yml)──► Tolgee: new keys, English
                                                                    │
                       community suggestions, maintainers review ◄──┘
                                                                    │
 dev ◄── pull request automation/tolgee-<project> ◄─(tolgee-pull.yml, weekly)── REVIEWED only
          checked by translations-check.yml, merged by a maintainer
```

**GitHub owns** keys, English texts, file layout and the translations of releases.
**Tolgee owns** the work on translations: suggestions, reviews, corrections.

| Workflow | When | Key | What |
|---|---|---|---|
| `translations-check.yml` | pull requests touching texts; started on Tolgee pull requests | none | tool tests, `check-i18n`, `sync.py validate` |
| `tolgee-push.yml` | push to `dev` changing English sources; by hand | write | creates new keys, updates changed English texts |
| `tolgee-pull.yml` | Mondays 04:17 UTC; by hand | read | reviewed translations → pull request into `dev` |
| `tolgee-bootstrap.yml` | by hand only | read (dry run) / write | first import of the repository's translations |

Rules the tool keeps:

- **Push** sends English only. It never sends or changes a translation and never deletes a
  key: keys gone from the code are listed as *obsolete* (delete them on Tolgee by hand
  when you are sure). A changed English text makes Tolgee flag its translations as
  *outdated* for reviewers. Nothing is sent when nothing changed. It refuses to run if
  Tolgee's automatic machine translation is on.
- **Pull** takes only translations in state **Reviewed** (Tolgee's export filter
  `filterState: ["REVIEWED"]`; suggestions are never exported). It never writes English,
  skips keys the repository does not have, keeps translations Tolgee does not export,
  refuses translations with wrong placeholders, checks every file before writing, and
  writes files deterministically (existing order and formatting kept).
- **Conflicts**: `state/<project>.lock.json` holds a fingerprint of each translation as
  last pulled. If a translation was changed in the repository since then and Tolgee has
  a different reviewed one, the pull keeps the repository's and lists the conflict in the
  pull request. See [Resolving conflicts](#resolving-conflicts).
- **Bootstrap** never overwrites a translation that exists on Tolgee.

### Formats

Tolgee stores ICU messages; the tool converts both ways (`icu.py`), so translators see
the same placeholders in both projects:

| Repository | On Tolgee |
|---|---|
| web `Hello {{name}}` | `Hello {name}` |
| web plural `key_one` / `key_other` (`{{count}}`) | `{count, plural, one {# card} other {# cards}}` |
| Android `%1$s`, `%2$d` | `{0}`, `{1}` |
| Android `<plurals>` (count `%1$d`) | `{0, plural, one {# card} other {# cards}}` |
| Android `\'`, `\"`, `\n`, `&amp;` | `'`, `"`, line break, `&` |

Android strings with `translatable="false"`, with markup (`<b>`, `<xliff:g>`), and
string arrays are not synchronized (they stay as they are). Plural forms other than
English's (French `many`…) are accepted: i18next and Android use them when present,
`other` otherwise.

### Files

```
scripts/translations/
  sync.py              command line (validate, push, pull, bootstrap)
  config/server.toml   project settings (files, languages, environment variable names)
  config/app.toml
  state/*.lock.json    fingerprints of the last pull (written by the pull pull requests)
  client.py            Tolgee REST client (retries, rate limits, timeouts)
  icu.py               ICU ⇄ i18next / Android conversions
  resources.py         the three file kinds: i18next, flat-json, android
  android_xml.py       Android resource scanning, escaping, in-place edits
  archive.py           safe reading of Tolgee export archives (in memory)
  push.py pull.py bootstrap.py validate.py
  publish_pr.sh        automation branch and pull request (tolgee-pull.yml)
  tests/               unit tests, Tolgee mocked
```

Python 3.11+, standard library only.

## Commands

Run from the repository root. Without credentials only `validate` works.

```sh
python3 scripts/translations/sync.py validate --project all            # offline checks
python3 scripts/translations/sync.py validate --project all --base-ref origin/dev
python3 -m unittest discover -s scripts/translations/tests             # tool tests (mocked)

# Need TOLGEE_<PROJECT>_PROJECT_ID and TOLGEE_<PROJECT>_API_KEY in the environment
export TOLGEE_SERVER_PROJECT_ID=37115 TOLGEE_SERVER_API_KEY=…            # never commit it
python3 scripts/translations/sync.py push --project server --dry-run
python3 scripts/translations/sync.py pull --project server --dry-run
python3 scripts/translations/sync.py bootstrap --project server         # dry run
```

`--project all` runs both projects one after the other; an error in one does not stop
the other. `--report FILE` appends a Markdown summary. Exit codes: `0` ok, `1` blocking
problems, `2` configuration, `3` missing credentials, `4` Tolgee API or network error.
`TOLGEE_API_URL` defaults to `https://app.tolgee.io`.

**Blocking** (exit 1, fails the check): invalid JSON/XML, not UTF-8, BOM, duplicate keys,
keys that are not English texts any more, empty translations, unknown or wrongly typed
placeholders, plurals without `other`, unescaped `'`/`"` or leading `@`/`?` in Android,
`translatable="false"` strings translated, Android strings missing from `values/`,
translations deleted compared with `--base-ref`. **Warnings**: texts not translated yet
(shown in English), unused placeholders, plural forms a language lacks.

## Developer workflow

1. Add or change English texts as usual: `t('…')` in the web code (and `en.json` for
   plurals), `res/values/*.xml` in Android, `backend/app/locales/maintenance/en.json`.
2. You may add translations yourself, or leave them out: missing translations are only
   warnings, the English text is shown until translators provide one.
3. After the merge into `dev`, `tolgee-push.yml` sends the English texts to Tolgee.
4. Reviewed translations come back in the weekly `Translations from Tolgee (…)` pull
   requests. Do not edit those branches by hand (the bot stops updating a branch someone
   else committed to); fix translations on Tolgee instead.

Adding a language: add it on Tolgee, to `languages` in `config/*.toml`, and in the apps
(`LANGUAGES` in `web/src/i18n/index.ts` with a loader, `localeFilters` in
`android/app/build.gradle.kts`, `LANGUAGES` in `backend/app/services/maintenance_page.py`).

## Setup (maintainer, once)

### 1. Tolgee projects

Both projects already exist, are open to community translation (suggestions on) and have
the languages `en` (base), `fr`, `de`, `es`. Check in each project's settings:

- **Zukan Server → Project settings → Advanced → Use namespaces: on** (the maintenance
  page texts are in namespace `maintenance`). Push refuses to run until it is on.
- **Machine translation → Auto translation: off** (no machine translation of new
  texts; push refuses to run otherwise). Translation memory may stay on.
- **Translation protection: "Protect reviewed"** (current setting, recommended): only
  reviewers change a reviewed translation; community members suggest.
- ICU placeholders: on (current setting).
- Zukan App's community guidelines mention `%1$s` / `%d`: on Tolgee they appear as
  `{0}`, `{1}` and `#` (the count); worth updating the guidelines.

### 2. API keys

Create **project API keys** (not personal access tokens): in each project, *Integrate →
API keys → Create* (or your user menu → *Project API keys*), with no expiration or a
reminder to renew them.

| Key | Project | Scopes |
|---|---|---|
| Server read | Zukan Server | `translations.view` |
| Server write | Zukan Server | `keys.view`, `keys.create`, `translations.view`, `translations.edit`, `translations.state-edit` |
| App read | Zukan App | `translations.view` |
| App write | Zukan App | `keys.view`, `keys.create`, `translations.view`, `translations.edit`, `translations.state-edit` |

Not needed and better left out: `keys.delete`, `languages.edit`, `project.edit`,
`translations.batch-machine`, admin scopes. (`translations.state-edit` is used by the
bootstrap only, to mark imported translations Reviewed; remove it afterwards if you like
and bootstrap with state `TRANSLATED` later.) Push uses the write key; pull and the
bootstrap dry run use the read key.

### 3. GitHub

*Settings → Secrets and variables → Actions*:

| Secrets | Variables |
|---|---|
| `TOLGEE_SERVER_READ_API_KEY` | `TOLGEE_API_URL` = `https://app.tolgee.io` |
| `TOLGEE_SERVER_WRITE_API_KEY` | `TOLGEE_SERVER_PROJECT_ID` = `37115` |
| `TOLGEE_APP_READ_API_KEY` | `TOLGEE_APP_PROJECT_ID` = `37116` |
| `TOLGEE_APP_WRITE_API_KEY` | |
| `TOLGEE_PR_TOKEN` (optional, see below) | |

A project whose `…_PROJECT_ID` variable is not set is skipped by push and pull, so the
workflows can be merged before the setup.

*Settings → Actions → General → Workflow permissions*: tick **Allow GitHub Actions to
create and approve pull requests** (create only: nothing approves or merges them).
Pull requests opened with `GITHUB_TOKEN` do not start `pull_request` workflows, so the
pull workflow starts `translations-check` on the branch itself; the full *PR checks* do
not run on those pull requests. To get them too, add a `TOLGEE_PR_TOKEN` secret: a
fine-grained token or GitHub App token limited to this repository with *Contents*,
*Pull requests* and *Actions* read/write. It is then used instead of `GITHUB_TOKEN`.
Closing and reopening a pull request by hand also starts the checks.

The schedule of `tolgee-pull.yml` runs from `main`: it starts after the next release.
Until then run it by hand from `dev`.

### 4. First import

1. *Actions → Tolgee bootstrap → Run workflow* from `dev`, project `server`, mode
   `dry-run`. Read the summary: keys to create, translations to fill, conflicts, word
   count.
2. Same with mode `apply` and `server` typed in *confirm*. Translations are imported as
   **Reviewed** (they are the released ones).
3. Same for `app`.
4. Run *Tolgee push* (all) then *Tolgee pull* (all) by hand: the push should find nothing
   to do, the pull opens pull requests that only add `state/*.lock.json` (the baseline).
   Merge them.

The bootstrap can be run again at any time: it only adds what is missing.

## Resolving conflicts

A conflict means a translation was changed in the repository after the last pull, and a
reviewer accepted another one on Tolgee. The pull keeps the repository's. Either:

- the repository is right: set the same text on Tolgee (or decline the suggestion); the
  next pull records it;
- Tolgee is right: run `sync.py pull --project <p> --accept-remote` locally (or delete
  the translation in the repository) and open a pull request.

## Troubleshooting and recovery

| Symptom | Fix |
|---|---|
| exit 3, "set TOLGEE_…" | secret or variable missing; names above |
| "refused the API key" (401) | key deleted, expired or of another project: create a new one, update the secret |
| "may not do this … needs the scopes" (403) | key lacks a scope: create one with the scopes above |
| "enable namespaces" | Zukan Server settings → Use namespaces |
| "machine translation runs automatically" | turn off auto translation (machine translation) |
| "languages missing on Tolgee" | add the language in Project settings → Languages |
| rate limit / network errors (exit 4) | retried automatically; run again later. Requests are spaced (~4/s) |
| "refused export" | unexpected archive from Tolgee: nothing was written; run again, report it if it lasts |
| "Translations refused (fix them on Tolgee)" | the translation has wrong placeholders or plural syntax: fix it on Tolgee |
| bot pull request not updated, warning "commits by someone else" | merge or close it and delete the branch `automation/tolgee-<p>` |
| pull request not opened, permission error | tick "Allow GitHub Actions to create … pull requests" or set `TOLGEE_PR_TOKEN` |
| wrong translations merged | revert the merge commit; fix them on Tolgee; the next pull brings them back |
| lock file damaged | `git checkout origin/dev -- scripts/translations/state/` |
| key renamed in the code | push creates the new key and lists the old one as obsolete; copy translations on Tolgee (or rerun the bootstrap, which fills the new key from the repository) and delete the old key |

Nothing the tool does on Tolgee deletes data. To start a project over, delete its keys on
Tolgee and run the bootstrap again.

## Free plan and quotas

Everything uses features of Tolgee Cloud Free: REST API with project API keys, review
states, community translation and suggestions, exports. Not used: webhooks, branching,
content delivery (CDN), tasks, machine translation, granular permissions.

Free plan limits (2026-12): 3 seats, **30,000 hosted words** for the organization (both
projects together), 10,000 machine translation credits a month (unused here). Community
contributors do not use seats. The repository's texts in four languages are about
17,000 words for Zukan Server and 13,000 for Zukan App, so **about the whole free
quota**; the bootstrap dry run prints its estimate. Tolgee offers free plans for
open-source projects (see [pricing](https://tolgee.io/pricing), "Free for open-source"):
worth asking before importing both projects. Watch usage in *Organization settings →
Subscriptions / Usage*.

Requests stay low: a push without changes is one page of keys per 250 (about 6
requests), a pull one export per namespace, both spaced and retried on rate limits.
