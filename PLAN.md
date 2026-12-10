# Zukan (図鑑, "illustrated encyclopedia") — Plan

Self-hosted TCG collection manager. Named Zukan on 2026-10-13 (was "TCG MGMT").
Product name, CLI (`zukan`), Python package and plugin entry point group
(`zukan.games`) use the new name. Configuration identifiers keep their short `TCG`
prefix (`TCG_*` environment variables, `tcg_*` cookies, `tcg` database), so existing
`.env` files keep working.

## Context
User want one tool to manage TCG collections (MTG, Pokémon, Sorcery), with new games added later via plugins. Need card name, colors, price (Cardmarket), stock, image, set; cards have multiple printings across sets. Android app scans cards by OCR, shows info, then adds/removes stock. Greenfield: `/home/pierre/Projets/TCG_MGMT` is empty.

Decisions from Q&A:
- Self-hosted web app (Docker), multi-user, separate collection per user.
- Prices: from APIs only (Scryfall → Cardmarket EUR for MTG, TCGdex → Cardmarket for Pokémon), Cardmarket's public price guide files for Sorcery (since 2026-10-13), manual override everywhere. No scraping (agreed exceptions: Konami card database for Yu-Gi-Oh!, pokemon-card.com for Japanese Pokémon pictures).
- Stock detail: printing + finish + condition + language.
- Android: online only, continuous scan + confirm.
- Languages: EU (EN/FR/DE/IT/ES/PT), JA, ZH, KO.
- Extras: price history + collection value, CSV import/export. Start fresh (no import from other app).
- Images cached locally.
- Login: local accounts + SSO via OpenID Connect (Keycloak, Authentik, Authelia, any OIDC IdP).

## Tech stack
- **Backend**: Python 3.14 (since 0.23.0), FastAPI, SQLAlchemy 2 + Alembic, PostgreSQL 17 with `pg_trgm` (fuzzy OCR name match). Background jobs: separate `worker` process with APScheduler (catalog sync, daily price snapshot, image cache). httpx for API calls.
- **Web UI**: React + TypeScript (7 since 0.23.0) + Vite, TanStack Query/Table, typed client generated from FastAPI OpenAPI (`openapi-typescript`, in `web/tools/openapi` with its own TypeScript 5).
- **Styling**: Tailwind CSS v4 (`@tailwindcss/vite`), no custom CSS framework. Plugins loaded with `@plugin` in `web/src/index.css`:
  - `daisyui` (v5): components (navbar, drawer, card, table, modal, badge, stat), custom themes `zukan` (light) / `zukan-dark` from the Zukan identity (since 0.15.0)
  - `@tailwindcss/typography`: `prose` for card rules text / docs pages
  - `@tailwindcss/forms`: form resets for filters, stock edit, CSV mapping (`strategy: "class"` to avoid clashing with daisyUI inputs)
  - `tailwindcss-animate`: enter/exit animations for modals, toasts, scan feedback
  - `tailwindcss-3d`: card flip / tilt on card detail (front/back for double-faced cards)
  - Plugins `tailwindcss-animate` and `tailwindcss-3d` are Tailwind v3 JS plugins; load via v4 `@plugin` compat. If one breaks on v4, swap to `tw-animate-css` (drop-in v4 replacement) or a few `@utility` rules for 3D — check at phase 5 start.
  - Game colors (MTG WUBRG, Pokémon energies, Sorcery elements) defined once as theme tokens (`@theme`) and rendered as daisyUI badges.
- **Android**: Kotlin, Jetpack Compose, CameraX, ML Kit Text Recognition v2 (Latin, Japanese, Chinese, Korean models), Retrofit + kotlinx.serialization, DataStore for token/server URL.
- **Deploy**: `docker compose` (postgres, api, worker, web served by Caddy). Data in bind mounts next to the compose file (`./data/postgres`, `./data/images`; dev: `./data-dev`). Remote access via Tailscale/VPN, not public exposure.

## Repo layout
```
backend/
  app/
    core/            config, db, security (app JWT + argon2), oidc (PyJWT + httpx)
    models/          game, set, card, printing, card_name, price, collection, transaction, user
    games/           plugin system
      base.py        GameProvider protocol + registry
      mtg/           Scryfall provider
      pokemon/       TCGdex provider
      sorcery/       Sorcery provider
    services/        catalog_sync, pricing, identify (OCR match), images, csv_io
    api/             routers: auth, users, games, cards, collection, scan, prices, import_export
    worker.py        scheduler entry
  alembic/
  tests/
web/                 React app
android/             Kotlin app
docker-compose.yml
```

## Branches (since 2026-11-20)
Two permanent branches (CONTRIBUTING.md, "Branches and releases"):
- `main`: release branch, current stable release. Stays the GitHub default branch (what visitors see).
- `dev`: integration branch, changes for the next release.
- Work branches (`DATE-NUMBER-NAME`) start from `origin/dev`; pull requests go into `dev`; delete the
  branch once merged. Both permanent branches are protected (pull request required).
- Release: pull request `dev` -> `main`, merged with a merge commit (never squash / rebase), then
  Docker prod / Android prod from `main` with the version; the Release workflow tags `server-vX.Y.Z` /
  `android-vX.Y.Z`. `dev` stays for the next cycle.
- CI: PR checks and CodeQL run on pull requests into `dev` and `main`; Dependabot version updates
  target `dev` (security updates target `main`: change their base to `dev`).

## Game plugin system (modularity core)
`backend/app/games/base.py`:
```python
class GameProvider(Protocol):
    id: str                      # "mtg", "pokemon", "sorcery"
    name: str
    color_vocab: list[ColorDef]  # MTG WUBRG/C, Pokémon energy types, Sorcery elements
    finishes: list[str]          # nonfoil/foil/etched | normal/holo/reverse | standard/foil/rainbow
    languages: list[str]
    async def sync_catalog(self, session) -> SyncReport       # sets, cards, printings, localized names
    async def fetch_prices(self, session) -> list[PriceQuote]  # empty for sorcery
    def image_url(self, printing) -> str | None
    def parse_ocr(self, lines: list[str]) -> OcrHints          # name, set code, collector number, lang
```
Registry via Python entry points (`zukan.games`), so new game = new package implementing protocol, no core change. Web/Android read game metadata (colors, finishes, languages) from `GET /games` — no hardcoded game logic in clients.

## Data model (generic + JSONB for game-specific)
- `game` (id, name)
- `set` (game, code, name, release_date, total, icon)
- `card` — oracle-level (game, canonical_name, colors[] normalized, attributes JSONB: types, cost, elements, HP...)
- `printing` — card in a set (set, collector_number, rarity, artist, available finishes[], available languages[], external ids JSONB, image_path)
- `card_name` (card/printing, lang, name) + trigram index — multilingual OCR lookup
- `price_snapshot` (printing, finish, date, source, currency, trend, low, avg) — daily; history + value chart
- `user` (username, email, password hash nullable, role admin/user, disabled)
- `user_identity` (user, issuer, subject) unique on (issuer, subject) — links SSO accounts
- `collection_item` (user, printing, finish, condition, language, quantity, manual_price nullable, notes) unique on (user, printing, finish, condition, language)
- `stock_transaction` (user, item, delta, source web/scan/import, timestamp) — audit + undo

Price resolution for an item: manual_price > latest snapshot for (printing, finish) > none. API prices are not per condition/language — UI shows that explicitly.

## Authentication (local + SSO)
Standard OpenID Connect only, so Keycloak, Authentik, Authelia, Zitadel, Google etc. all work with no IdP-specific code.
- **Config** (`.env` only): `TCG_LOCAL_LOGIN_ENABLED`, `TCG_OIDC_PROVIDERS` (JSON list of names), each provider set by `TCG_OIDC_<NAME>_*`: `name`, `display_name`, `issuer` (discovery via `/.well-known/openid-configuration`), `client_id`, `client_secret`, `scopes` (`openid profile email groups`), `groups_claim`, `admin_groups`, `allowed_groups`, `auto_create_users`.
- **Web flow**: backend is confidential client. `GET /auth/oidc/{provider}/login` → IdP (authorization code + PKCE + state + nonce) → `GET /auth/oidc/{provider}/callback` → validate ID token (JWKS, iss, aud, nonce, exp) → find/create user by (issuer, sub) → issue app session (httpOnly secure cookie with short-lived access JWT + rotating refresh token).
- **Android flow**: AppAuth-Android, public client, authorization code + PKCE, redirect via app custom scheme / app link. App sends IdP ID token to `POST /auth/oidc/{provider}/exchange`; backend validates same way and returns app access + refresh token. App never holds client secret. `GET /auth/providers` tells app/web which login buttons to show.
- **Provisioning**: first SSO login auto-creates user if allowed (username from `preferred_username`, email). Role from group claim on each login (member of a group linked to the Administrators group → admin; since 0.26.0 set in Admin › Groups, `ADMIN_GROUPS` only seeds it). Not in `allowed_groups` → refused. Local and SSO accounts are separate (since 0.19.0; linking from settings removed), never matched by email (avoids account takeover); the IdP manages SSO users' email and password.
- **Logout**: revoke app refresh token; optional RP-initiated logout via IdP `end_session_endpoint`.
- Local accounts stay available (bootstrap admin, fallback if IdP down); admin can disable local login once SSO works.
- Docs: IdP setup (Keycloak, Authentik, Authelia: redirect URIs, group claim mapping) in the GitHub wiki, page Single-sign-on.

## Providers
- **MTG / Scryfall**: daily bulk `all_cards` (all languages, large; stream-parse with `ijson`) for printings + localized `printed_name`; prices from `prices.eur`/`eur_foil` (Cardmarket trend). Respect 50–100 ms between requests and User-Agent header.
- **Pokémon / TCGdex**: per-language endpoints (`/v2/{lang}/sets`, `/cards`); EN and JA set lists differ — treat JA sets as own sets, linked by name when possible. Prices from `pricing.cardmarket` (trend, avg, low, holo variants).
- **Sorcery**: `GET /api/cards` (30 req/min, one call is enough), printings with finishes Standard/Foil/Rainbow; images from public image folder; English only; no prices (manual).
- **Riftbound** (since 0.9.0): Riot content API (approved key) or Riftcodex, plus Riot's card gallery (newest set, Simplified Chinese); Cardmarket game 22 and TCGplayer (tcgcsv) prices.
- **Gap sources** (since 0.9.0, `app/sources/`): tcgcsv, tcg-api.eu, apitcg fill what the game's own sources lack, for every game they cover.
- **Yu-Gi-Oh!** (since 0.10.0): YGOPRODeck (TCG cards, sets, printings per code + rarity, EU names, TCGplayer prices), YGOJSON (Asian names, OCG sets), Konami database (newer cards, budgeted); Cardmarket game 3.
- **Lorcana** (since 0.10.0): LorcanaJSON (en/fr/de/it, Cardmarket + TCGplayer ids); Cardmarket game 19, TCGplayer via tcgcsv 71.

## OCR identification (`services/identify.py`, `POST /scan/identify`)
Phone sends OCR text lines + bounding boxes + chosen game (or auto). Server:
1. Provider `parse_ocr` extracts collector number + set code (bottom line, language-independent — key for JA/ZH/KO) and name (top line).
2. Exact match on (set code, collector number) → printing.
3. Fallback: trigram fuzzy match on `card_name` across languages, rank candidates.
   No printed language (old cards): the language of the closest `card_name` (since 0.24.0).
   No set code (old Magic frames): printings of the best card ordered by set symbol (phone's
   grayscale picture around the text vs. rasterized set icons, `services/set_symbols.py`),
   then by set size equal to the printed total ("273/301").
4. Return top candidates with image, set, colors, price, and user's current owned quantity per finish/condition/lang.
Phone shows best match; user can swipe other printings, choose finish/condition/language, tap Add / Remove. Endpoint `POST /collection/adjust` (delta), returns new quantity; undo via transaction.

## Android app
Package `fr.zukan.app`, app name "Zukan", SSO redirect `fr.zukan.app:/oauth2redirect`.
Screens (tabs since 0.13.0: Collection first and home, Scan, Search, Settings; strings EN/FR/DE/ES): Login (server URL, then local credentials or SSO buttons from `/auth/providers` via AppAuth), Scan (CameraX preview + ML Kit analyzer, throttle, stability check: same parse over N frames before query), Result sheet (candidates, info, price, owned, Add/Remove, quantity stepper), Collection search (read-only light view), Settings (game, default condition/lang/finish, scan model language). ML Kit script models bundled for Latin + JA + ZH + KO; pick per user setting or run Latin + selected script.
Release APK: arm64-v8a only since 0.17.0 (32-bit ARM dropped), fonts subset to Latin scripts, the few Material
icons used copied as vector drawables (no material-icons-extended).

## Web UI
Collection browser per game (filters: set, color, finish, condition, lang, owned/missing), card detail with all printings + price history chart, stock edit, collection value dashboard (total + over time), manual price entry, CSV import/export (generic format: game, set_code, collector_number, lang, finish, condition, quantity, price), admin: users, sync status, trigger sync.
Optional modules (0.25.0, `app/modules.py`): extra features on top of plain Zukan. Access per module (0.26.0,
Admin › Groups, `GET/PUT /api/admin/modules` `[{id, mode, groups}]`): **off** (hidden, routes refused 403,
`AppSetting` `modules_disabled`), **everyone** (each user turns it on in Settings, `User.modules`,
`PATCH /api/auth/me {modules}`), **groups** (on for members of the chosen groups, hidden for the others, no
user toggle; `AppSetting` `modules_access`). Administrators can always use a module that is not off. Users'
own choices are kept whatever the access. `MeOut.modules` (effective) / `available_modules` (toggleable) /
`managed_modules` (given by a group) / `groups`. Web only so far (the app ignores them).
User groups (0.26.0, `user_group`, `user_group_member`, `app/services/groups.py`, `/api/admin/groups`): a group
may list identity provider groups; SSO users' membership of such a group follows the groups claim at each
sign-in (not editable by hand), local users are added by hand, groups without links are manual for everyone.
Built-in Administrators group (`builtin="admins"`, created on first use, seeded from the providers'
`ADMIN_GROUPS`): no member rows, its members are the users with the admin role (role stays the one check);
cannot be renamed/deleted, an admin cannot remove themself. With several providers, its IdP groups apply to all.
- Binder (first module, `binder_set`, `/api/binder`): sets a user follows (optional language / finish
  filter), one checklist row per printing in collector number order. Progress is read from the collection
  (no copy of data), so cards added anywhere count. Ticking a row opens the stock dialog (filters
  preselected); unticking asks, then removes one copy (undo toast). Followed sets are never deleted with the
  catalog: reset and empty set pruning skip them, FK `RESTRICT`; the sync fills them again (same source id).
- Decks (experimental, branch `experiment-decks`, `deck` / `deck_card` / `deck_allocation`, `/api/decks`):
  Magic (paper formats with Scryfall legalities: Commander, Standard, Modern... `deck_rules.FORMATS`) and
  Pokémon, all three markets (`pokemon_standard` / `_expanded` / `_unlimited` / `_glc`, `deck_rules.GAMES`;
  legality from TCGdex `legal` per international printing, Pokémon catalog version 11) and Lorcana
  (`lorcana_core` / `_infinity` / `_unrestricted`, legality and copy limits from LorcanaJSON, Lorcana
  catalog version 3). Decklist by card, a line per printing asked for or any (`deck_card.printing_id`,
  rules and allocations count a card's lines together), sections commander / main / sideboard
  (Pokémon, Lorcana: main only); text export per game (`services/deck_export.py`);
  rules in `services/deck_rules.py` from card attributes (`legalities` from Scryfall since this branch,
  "not verified" until the next MtG catalog sync). Text import (`services/deck_import.py`): preview, then
  import of the cards picked. Allocation (`services/decks.py`): owned copies of a collection item set aside
  for one deck, owned quantity unchanged; allocations grow only under a row lock on the collection items;
  collection decreases (adjust, set quantity, undo, item delete, catalog printing merge) trim allocations,
  latest first. Cards in decks are never pruned with the catalog.

## Progress
- [x] Phase 0 — plan copied, git init (2026-10-12)
- [x] Phase 1 — backend skeleton, local auth + OIDC SSO, plugin registry, compose (2026-10-12).
  34 tests pass; verified live against Keycloak dev realm (`deploy/keycloak`).
  Deviations: OIDC done with PyJWT + httpx instead of Authlib (fewer deps, easy JWKS mocking);
  single `TCG_PUBLIC_URL`, API mounted under `/api`, web UI same origin;
  Keycloak groups claim via client mapper (no `groups` scope). SSO setup notes in `docs/sso.md`.
- [x] Phase 2 — Sorcery provider, catalog sync, image cache (2026-10-12). 45 tests pass;
  live sync: 6 sets, 1100 cards, 1601 printings in ~3 s, idempotent.
  Changes to the design:
  - Providers no longer touch the DB: `fetch_catalog(http)` yields normalized
    `CatalogBatch` data, `services/catalog.py` does all upserts (arrays of finishes and
    languages are merged). `fetch_prices(http)` yields `PriceQuote` keyed by external ids.
  - Sorcery API lists one printing per finish; grouped per set + card + product.
    Images are not available from the API (CDN use forbidden): import the public Google
    Drive folder (files named after printing slugs) via `zukan import-images` or admin endpoint.
  - Images cached on demand (`/api/printings/{id}/image`) plus worker pre-fetch of owned
    printings; caching every MTG printing would be ~10 GB.
  - Worker is a plain asyncio loop (no APScheduler); `sync_run` table records job history and
    a partial unique index blocks overlapping runs. Admin endpoints: `/api/admin/jobs`.
  - Catalog read API added: `/api/cards` (multilingual name search, set, colors), `/api/cards/{id}`,
    `/api/games/{game}/sets`.
- [x] Phase 3 — MTG + Pokémon providers, multilingual names, price snapshots (2026-10-13).
  53 tests pass (tests now refuse real network access). Live runs:
  MTG 997 sets, 37.9k cards, 109k printings, ~450k localized names, 7 min (idempotent);
  Pokémon EN+FR 223 sets, 37k printings, 2.5 min; MTG daily price job 48 s.
  Changes to the design:
  - MTG uses Scryfall `all_cards` gzipped JSON Lines (streamed, no ijson). One printing per
    set + collector number; English objects are full data, other languages partial.
    Prices: `default_cards` (smaller) for the daily job. `TCG_MTG_CATALOG_BULK` switch.
  - Pokémon: TCGdex has no bulk export and its GraphQL lacks prices/pagination; REST card
    details fetched with 8 concurrent requests. Translations of international sets are
    partial data; JA/KO/ZH-only sets are separate sets with their own cards (cards grouped
    by name per language). `TCG_POKEMON_LANGUAGES` limits languages.
  - `CardData.partial`: secondary sources only fill missing fields (merge-safe in any order).
  - `CatalogBatch.prices`: catalog syncs also store a price snapshot. Daily price job
    (`fetch_prices(http, owned)`): MTG all printings, Pokémon only owned printings.
  - History kept only for printings in a collection; others keep their latest snapshot.
  - Catalog refresh weekly (`TCG_CATALOG_INTERVAL_HOURS`), prices/images daily.
- [x] Phase 4 — Collection API (items, adjust, transactions, value), CSV import/export
  (2026-10-13). 61 tests pass. Live check on full MTG data: card with 870 printings in 0.2 s.
  - `POST /api/collection/adjust` (delta, source web|scan): atomic upsert for additions,
    guarded UPDATE for removals (Postgres checks CHECK constraints on the proposed insert
    row, so `ON CONFLICT` cannot be used for negative deltas). Concurrent scans tested.
  - Items list with filters/sort and resolved prices, `PATCH` (quantity recorded as a
    transaction, manual price, notes), `DELETE`, transactions list + undo.
  - `/api/collection/value` per game, `/value/history` (current holdings priced per day).
  - Card detail returns latest prices per finish and the user's owned copies;
    `/api/printings/{id}/prices` for history charts. Name search ranks exact > prefix.
  - CSV: generic format, all-or-nothing validation, add/set modes, dry run, `,`/`;`/tab.
- [x] Phase 5 — Web UI (Tailwind v4 + daisyUI + plugins) (2026-10-13). 63 backend tests
  pass; UI checked in a browser on live data (login, catalog, card detail with 3D flip,
  add/undo, collection, dashboard, admin sync, dark mode, 400 px width).
  - React 19 + Vite 8 + TypeScript 5.9, react-router 7 (lazy routes), TanStack Query,
    openapi-fetch with types generated from FastAPI (`npm run gen:api`), recharts.
  - `tailwindcss-3d` fails on Tailwind v4 (`addDefaults` v3 API): dropped, v4 core 3D
    utilities (`transform-3d`, `rotate-y-180`, `backface-hidden`, `perspective-*`) used.
    `tailwindcss-animate` works through `@plugin`. daisyUI 5 classes (`fieldset`, `tabs-box`).
  - Cookie session with silent refresh on 401 and CSRF header on every request.
  - Game colors, finishes, languages and card attributes rendered from plugin metadata
    (no per-game UI code).
  - FastAPI serves the built SPA (`TCG_WEB_DIR`) with index fallback; one root
    multi-stage `Dockerfile` builds web + backend; compose builds from repo root.
    No Caddy needed.
- [x] Phase 6 — Identify endpoint + OCR parsers per game (2026-10-13). 71 tests pass
  (OCR dumps for EN/FR/JA MTG, FR/JA/SV-era Pokémon, Sorcery). Live on the full catalog:
  50–180 ms per scan without a game filter, ~50 ms with one.
  - `POST /api/scan/identify` {game?, lines[{text, left?, top?, width?, height?}]}:
    candidates {score, match: set_number | number_name | name, card, printings[]} with
    prices and owned copies (same printing shape as card detail).
  - `parse_ocr(lines: list[OcrLine]) -> OcrHints(name, other_names, set_code,
    collector_number, lang, recognized)`. MTG: "DOM • FR" + "168/269" or new "0280 L";
    power/toughness ignored (set size ≥ 20, left side). Pokémon: "136/189", "TG05/TG30",
    "G PAL EN 063/193", Asian "SV1a 001/073", stage/HP labels stripped in 6+ languages,
    FR/DE from "PV"/"KP". Sorcery: name only.
  - Matching: set code + number (zero padding ignored), else number + name similarity,
    else pg_trgm similarity over all localized names (each face of "A // B" names).
    Games whose markers appear in the text (copyright lines) are tried first and win
    ties; a printing-level match there stops the search.
- [x] Phase 7 — Android app (2026-10-13). 8 JVM unit tests (server URL rules, scan
  stabilizer, token refresh with MockWebServer); debug and R8 release builds; Android lint
  clean. Driven on an API 36 emulator against the dev server: connect, local login,
  multilingual search, card panel with authenticated images, Add, Undo, settings.
  The camera scan itself needs a real phone (emulator camera shows a test pattern).
  - AGP 9.4 (built-in Kotlin), Kotlin 2.4, compileSdk/targetSdk 37, minSdk 26, Compose
    BOM 2026.09, CameraX 1.6 (TextureView preview), ML Kit 16 bundled models (Latin,
    Japanese, Chinese, Korean), Retrofit 3 + kotlinx.serialization, OkHttp 5, AppAuth
    0.11, Coil 3 (images through the authenticated OkHttp client), DataStore.
  - Token mode auth: bearer interceptor + OkHttp Authenticator rotating the refresh
    token once (not for login/refresh/exchange endpoints); expired session -> login.
  - SSO: AppAuth discovery + code/PKCE with `mobile_client_id`, ID token + nonce sent to
    `/api/auth/oidc/{provider}/exchange`; HTTP identity providers allowed.
  - Scan: ML Kit lines normalized to the text bounding box (approximates the card), sent
    once the word set is stable over 3 frames and different from the last card sent.
  - Found while testing: kotlinx.serialization skipped default values (scan source was
    recorded as "web") -> `encodeDefaults`; TCGdex includes the digital Pokémon TCG Pocket
    sets (series `tcgp`) -> skipped by the Pokémon provider.
- [x] CI pipelines (2026-10-13): manual GitHub Actions `docker-dev`, `docker-prod`,
  `android-dev`, `android-prod` (dev: chosen non-main branch, smoke checks, dev image/APK;
  prod: main + version, full lint/tests, multi-arch image, signed APK). `release.yml`
  runs on successful prod builds (workflow_run) and publishes GitHub Release
  `server-vX.Y.Z` or `android-vX.Y.Z` from the files the prod build handed over (server
  and app versioned independently). Shared: `_checks.yml`, `_docker-image.yml`.
  `docker-compose.yml` now runs GHCR images; `docker-compose-dev.yml` builds locally.
  `pytest -m smoke` marks 15 critical-path tests. Dev Android build = separate app
  `fr.zukan.app.dev` (own SSO redirect). Release keystore kept outside the repo,
  stored in `ANDROID_KEYSTORE_*` secrets.
- [x] First start (2026-10-13): nobody could sign in on a fresh deployment. The API now
  creates the administrator `admin` / `changeme` on start while the user table is empty
  (`TCG_DEFAULT_ADMIN_USERNAME` / `TCG_DEFAULT_ADMIN_PASSWORD`, empty password disables).
  Compose data moved from named volumes to `./data` (dev `./data-dev`); the image
  entrypoint starts as root, chowns `/data/images` (Docker creates missing bind mount
  folders as root) and drops to `tcg` with `setpriv`.
  `.env` is now the only configuration entry point: `auth.yaml` dropped, SSO providers
  come from `TCG_OIDC_PROVIDERS` + `TCG_OIDC_<NAME>_*`, host port from `ZUKAN_PORT`.
  `.env.example` documents every variable; only `POSTGRES_PASSWORD` and `TCG_SECRET_KEY`
  are left uncommented.
- [x] Languages and UX batch (2026-10-13). 86 backend tests pass; checked in a browser on a
  live Sorcery sync (1601 printings, 2710 Cardmarket price snapshots).
  - Web UI in English (default) and French with i18next + react-i18next (natural
    language keys, `web/src/locales/*.json`, browser language detector, `check:i18n`
    script in CI), language menu in the header and on the login page, saved on the user
    (`PATCH /api/auth/me`), dates/money/language names follow it.
  - Images per language: `printing.image_urls` / `image_paths` (JSONB, lang -> url/path),
    replacing `image_url` / `image_path`. Shown in the user's language, else English, else
    Japanese, else any. Scryfall placeholder scans skipped; TCGdex translated listings add
    their scans. Image links carry `?lang=` so a language change is not hidden by caches.
  - Name search ignores case and accents: generated `card_name.search_name`
    (`lower(f_unaccent(name))`, IMMUTABLE wrapper of `unaccent`) with a trigram index.
  - User settings: `language`, `catalog_games` (null = all) filter the catalog.
  - Card detail: owned printings first, set filter box; Sorcery set list uses "-".
  - Sorcery images: URLs the sorcerytcg.com gallery uses (`{slug}.png`), downloaded once
    by the image job for every printing (`cache_all_images`, 2 at a time), scans > 1 MB
    stored as WebP (Pillow). The API's rule is not to serve images from its CDN; clients
    only get the local copy.
  - Sorcery prices: Cardmarket's public daily `products_singles_25.json` and
    `price_guide_25.json` (game 25); matched by expansion (known ids, unknown ones by
    shared names) and normalized card name; trend falls back to avg7/avg30/avg/low.
    ~97 % of printings priced (tokens and box toppers named differently are not).
  - Color symbols (`ColorDef.icon_url` / `icon_box`), downloaded once on API start to
    `images/symbols/`: Scryfall mana SVGs, pokemon.com energy sprite (cut with Pillow),
    Sorcery element PNGs of the sorcerytcg.com gallery (build-hashed names: on a 404 the
    UI shows badges and the next start retries). `GET /api/games/{game}/colors/{code}/icon`.
  - Cardmarket everywhere (`app/games/cardmarket.py`): lowest offer (`low`) shown next to
    the trend; MTG gets low/avg from Cardmarket's `price_guide_1.json` by Scryfall's
    `cardmarket_id`. Card summaries carry `price_min` / `price_max`, card detail shows the
    cheapest / most expensive version and lowest offer. Printings expose `cardmarket_id`
    (Sorcery: from the product match), games `cardmarket` (URL segment): links go to
    `cardmarket.com/{lang}/{game}/Products?idProduct=`, which redirects to the product.
  - Scan name matching uses `search_name` too (accent and case free).
  - Conditions use Cardmarket's badge colors; special finishes (foil, holo, reverse,
    etched, rainbow, 1st edition) get their own badge styles; no images in the
    collection list.
  - Pokémon: TCGdex set ids are URL-encoded (`SM1+` returned 404).
- [x] Feedback batch 2 (2026-10-14), branch `feedback-batch-2`: server 0.4.0, Android 0.3.0.
  93 backend tests, 15 Android JVM tests; checked in a browser on a live Sorcery sync and
  a live Pokémon ja + ko sync (SV4K 078 = ドゴーム, one Japanese set, Korean name and
  languages added, 0 cards without printings); Android driven on the API 36 emulator.
  - Sorcery images missing after the 0.3 upgrade: the image job only picks printings with
    an image URL, which came with the next (weekly) catalog sync. Providers now have a
    `catalog_version`; the worker syncs a catalog at once when the stored one is older,
    and images when the catalog is newer than the last image run. Printings without
    any image source are reported as `missing`.
  - Catalog syncs delete cards left without printings; search skips them.
  - Pokémon: TCGdex lists the same set ids in Japanese, Korean and Chinese. Each was
    fetched in full and the last language took the printings (mixed image/title/text,
    1163 empty cards). Now one base language per set id (en, eu languages, ja, ko,
    zh-tw, zh-cn); other listings add names and images only.
  - Pokémon species names (PokeAPI, bundled `species_names.json`, regenerate with
    `scripts/pokemon_species.py`) name cards made of species names + suffixes in every
    language ("ルギアV" = "Lugia V"); Asian printings join the English card.
  - Card names follow the interface language, else English, else Japanese, else the
    canonical name (`services/names.py`). Whole-catalog listings (> 5000 cards) are
    sorted by canonical name: the per-card name lookup costs ~0.5 s for 40k cards.
  - Catalog search by code: `[game] set [number]` (`pkm ssp 181`, `mtg j25 158`,
    `sorcery ALP`); providers' `short_names`, Sorcery `set_aliases`.
  - Base finish named "Standard" everywhere; collection sort by price (manual price, else
    latest trend).
  - Web: flag icons (`flag-icons`, 11 SVGs bundled) for languages; add dialog offers the
    printing's languages only; pagination with page numbers and go-to-page.
  - Catalog search by printed language (`lang`). Code search uses card id subqueries
    (an OR of correlated EXISTS took 43 s on 50k Pokémon cards; now ~35 ms).
  - OCR: MTG old frames (number at the end of the copyright line or on the right, years
    ignored), Pokémon labels touching Japanese names, set code box on its own line,
    number matches ordered by detected language.
  - Dropped: condition of the lowest offer (Cardmarket's public price guide has a single
    `low` per product, no condition, seller or country).
  - Android: Collection tab (value, search, game/condition/language filters, sorts incl.
    price, quick +1/-1 with undo); search with game chips, set picker, color and
    printed-language filters, load more; card sheet is a `ModalBottomSheet` (swipe
    down to just look) with OCR reading (name, flag, set/number), prices + lowest offer,
    Cardmarket link, owned badges, searchable printing picker; Cardmarket condition colors
    and emoji flags (same maps as the web); "After adding copies: stay / scan next".
  - Android OCR "Automatic" (new default, new DataStore key `ocr_script`): Latin reads
    every frame; the frame sent is also read by the Japanese, Korean and Chinese models
    and the one that found its own script wins (`ScriptPicker`). Needs a real phone
    check with Japanese and old-frame cards.

- [x] Feedback batch 3 (2026-10-14), branch `feedback-batch-3`: server 0.5.0,
  Android 0.4.0. Plan below; phases ticked as they land.
  - [x] A quick fixes: version (`ZUKAN_VERSION` build arg in images, else package
    version) in `/api/health`, web sidebar, Android settings; `Select` component
    (searchable from 11 options); card page printings sort; catalog image follows set;
    scroll to top on page change; FR "versions".
  - [x] B jobs: progress heartbeat (HTTP answers + stored batches), 15 min stall and
    per-kind time limits, restart reaping by owner, manual takes over auto (cancel flag
    polled every 5 s), worker schedule from auto runs only, complete job reports.
  - [x] C last_seen_at on card/printing, `services/refresh.py` stale rule (missed by last
    successful catalog sync + 24 h, or no image source / no attributes; prices left
    out: many printings are legitimately unpriced), provider `fetch_cards` (Scryfall
    `oracleid:` search, TCGdex per printing + missing-image languages, Sorcery cached
    catalog), refresh on card view (BackgroundTasks, once an hour), `refresh` job (48 h).
  - [x] D price sources: `zukan.prices` plugins (`app/prices`: Cardmarket EUR,
    TCGplayer USD from Scryfall `usd*` and TCGdex `pricing.tcgplayer`), quotes tagged with
    `source`, `attributes.market_ids`, sources with their own API (`fetch`, called by the
    prices job after the provider). Deviation: one prices job per game (not per source):
    provider data carries several sources in one download. User `price_source` (fallback:
    game's first source); per-currency values, never added up; card page shows every
    source + links; `TCG_APITOKEN_*` helper (`api_token`). Docs: `docs/price-sources.md`.
  - [x] E secondary catalog sources (`secondary_sources` on providers, `CatalogSource`
    protocol, `services/crosscheck.py` run by the catalog job after the primary):
    MTGJSON CSV files (market ids, rarity/artist gaps; name, rarity, set name, release
    date compared) and the Pokémon TCG API **data files on GitHub** (the pokemontcg.io API
    answered 500, it is being replaced by the paid Scrydex; same data, no key): English
    images, rarity/artist gaps; set matched by id/ptcgoCode/name+date. Secondary writes
    do not touch `last_seen_at`; market ids merge key by key. `catalog_discrepancy`
    table, `GET /api/admin/discrepancies`, web "Data checks" page. A failing secondary
    never fails the catalog job.
  - [x] F advanced search: provider `filters` (`FilterDef`: card attribute or printing
    rarity). MTG `types`/`subtypes` parsed from the type line (catalog_version 2), Pokémon
    category / trainer type / stage, Sorcery category / type / subtypes, rarity
    everywhere. `GET /api/games/{id}/filters` (distinct values, 1 h cache),
    `/api/cards?attr=key:value` (`@>` on a GIN `jsonb_path_ops` index), catalog
    "Advanced search" panel.
  - [x] G local assets: `images.cached_asset` (download once to `stem.<ext>`, SVG allowed,
    failures retried after an hour), MTG back faces `/api/printings/{id}/image?face=back`
    (`PrintingOut.back_image`), set icons `/api/sets/{id}/icon` (`SetOut.icon`, raw URL no
    longer in the API), both prefetched by the images job; SVG served with
    `Content-Security-Policy: default-src 'none'` (color icons too).
  - [x] H scan + Android 0.4.0: server `printing_count` on candidates,
    `GET /api/cards/{id}/printings?q=`, unknown-card lookup (`services/lookup.py`,
    provider `lookup`: Scryfall set/number or fuzzy name, TCGdex set/number with English
    listing first, Sorcery exact name; misses cached 1 h; `IdentifyOut.fetched`), CJK
    name containment scoring + Asian label skipping. App: picker searches the server past
    the 30 loaded printings, version in settings, price source setting, prices per
    market with currency (`Format.kt`), market links, OCR: CJK character pairs in the
    stabilizer, AUTO mode reads every 3rd frame with one Asian model (own stabilizer),
    recognition errors logged. Real-phone check of JA/KO/ZH cards still needed.
  - Live check (2026-10-14, API from the venv on port 8010, fresh database): Sorcery 1601
    printings + 1516 images; Pokémon EN 21k printings, pokemontcg data 165/176 sets
    matched, 20k printings cross-checked; MTG 530k printings, MTGJSON 103k cross-checked.
    Discrepancies after spelling-insensitive comparison: MTG 2, Pokémon 1126 (mostly
    rarity vocabularies: "Secret Rare" vs "Rare Rainbow"; real finds such as BLK 060).
    Browser: version, searchable selects, advanced search, scroll on page change, FR
    "versions", printings sort, jobs reports, data checks. "eigh" on Forest (870
    printings) finds the 8 Eighth Edition ones in 51 ms. Links from the server open only
    when http(s) (web and app).

## Feedback batch 3 plan

### Context
User feedback list (server + Android). Every item studied for feasibility. All can be done
except **CardNexus** (API keys need manual approval by CardNexus) — **dropped by user**, may come
back later; the price source plugin system below makes it a drop-in addition.
Decisions from Q&A:
- Secondary catalog sources: **MTGJSON** (MTG), **pokemontcg.io** (Pokémon). Sorcery: none exists.
  Secondaries fill missing fields; disagreements logged for admins; primary wins.
- Manual sync **cancels** a running auto run of same game + kind, starts at once; manual runs never shift worker schedule.
- Preferred price source: **per-user setting** (default Cardmarket); card page shows all sources.
- Stale = card missed by last successful full catalog sync (checked once that sync finished + 24 h), or missing image / price / attributes.

Second price source (proves modularity without CardNexus): **TCGplayer (USD)**, already present
in data we download (Scryfall `prices.usd*` + `tcgplayer_id`, TCGdex `pricing.tcgplayer`,
pokemontcg.io `tcgplayer`). No new API.

Branch `feedback-batch-3` off `main`. Keep `PLAN.md` progress section updated (memory rule).

### Phase A — quick fixes (web + small server)
1. **Catalog page change scrolls to top**: `web/src/lib/hooks.ts` `useUrlState.set` — add scroll
   option; Catalog.tsx:95 and Collection.tsx:158 pass it (`window.scrollTo({top:0})`, check
   drawer scroll container in browser).
2. **i18n FR "Versions"**: `web/src/locales/fr.json` every "impression(s)" meaning printing →
   "version(s)" (`{{count}} printings_*`, Jobs image import message, ImportExport text, any other
   hit from `grep -i impression`); same in `android/app/src/main/res/values-fr/strings.xml`.
3. **App version**: single source = `backend/pyproject.toml`. `app/__init__.py`
   `__version__ = importlib.metadata.version("zukan")`; `user_agent` default built from it
   (`core/config.py:43`); `FastAPI(version=...)`; `/api/health` returns `{"status","version"}`.
   Web: `useHealth()` query, Layout.tsx aside becomes `flex flex-col`, version `mt-auto` bottom-left
   (`v0.5.0`, small muted text). Android: `BuildConfig.VERSION_NAME` line in SettingsScreen.kt
   (+ server version from `/api/health` beneath).
4. **Searchable selects, n = 10**: >10 options is where scanning a list gets slow (Hick's law,
   common combobox threshold); all small lists here (conditions 7, sorts, roles, ≤10 languages)
   stay native. New `web/src/components/Select.tsx`: same props as a select (`value, onChange,
   options[{value,label}]`); ≤10 → daisyUI `<select>`; >10 → daisyUI dropdown with filter input
   (accent-insensitive, reuse `normalize()` from CardDetail.tsx:40), keyboard ↑↓/Enter/Esc. Replace
   all selects in pages (list in exploration: Filters.tsx `SetSelect`, Collection, Dashboard,
   ImportExport, Settings, admin) so the rule applies everywhere automatically.
5. **Card page printings sort**: CardDetail.tsx — select (uses `Select`) next to set filter box,
   client-side on `c.printings`: Owned first (default, current order), Newest, Oldest, Set name,
   Collector number, Price high→low, Price low→high. In URL `?sort=`. New labels added to
   `DYNAMIC` in `web/scripts/check-i18n.mjs` + fr.json.
6. **Catalog images follow selected set**: `api/catalog.py:279-293` — when `set_id` given, prefer
   printings of that set in image choice. Web: `useQuery` with `placeholderData: keepPreviousData`
   so grid stays and only images swap.

### Phase B — jobs: timeout, manual vs auto, empty reports
Migration on `sync_run`: `trigger` (`auto`|`manual`), `heartbeat_at`, `cancel_requested bool`.
1. **Heartbeat + timeout** (`services/jobs.py`): job runner passes a `JobContext` to services;
   `services/catalog.py`, `prices.py`, `images.py` call `ctx.tick()` per batch → updates
   `heartbeat_at`, raises `JobCancelled` if `cancel_requested`. Watchdog: run with no heartbeat
   for 15 min → `failed`, error "Stuck: no progress for 15 min". Hard limit per kind via
   `asyncio.timeout` (catalog 6 h, prices 2 h, images 6 h, refresh 2 h) → `failed` "Timed out".
   Watchdog runs on API start, worker start, each worker tick and in `start_job` (replaces lazy
   6 h `STALE_AFTER`).
2. **Manual cancels auto**: `POST /api/admin/jobs/{game}/{kind}` → if an `auto` run is running,
   set `cancel_requested`, wait ≤ 60 s for it to stop (poll), else mark it failed "Cancelled by
   manual run"; then start manual run. Manual vs manual still 409. Worker `is_due`/`RETRY_AFTER`
   (`worker.py:53-80`) read only `trigger='auto'` runs; manual runs ignore intervals and retry
   delay (already true), only provider rate limits apply. Cancelled auto run status `cancelled`
   (new enum value), retried at next tick.
3. **"failed 0 · stored 0 · missing 0"**: from images job when nothing to do (cached printings not
   counted, `images.py:190-194`) and prices job edge cases. Fix: `ImageReport` adds `cached`,
   `refused`; `PriceReport` adds `targets`, `unmatched`; admin endpoint refuses price job for a game
   without price source (400). Web Jobs.tsx: translated labels per key, "Nothing to do" when
   all counters 0.

### Phase C — last seen, staleness, on-demand + periodic refresh
1. Migration: `card.last_seen_at`, `printing.last_seen_at`, `card.refresh_attempted_at`
   (timestamptz, indexed on `(game_id, last_seen_at)`). Catalog upsert (`services/catalog.py`
   all `ON CONFLICT` sets) writes `now()` — every row a sync touches gets it, changed or not.
   Backfill: set to last successful catalog run start.
2. `services/staleness.py`: `stale_cards(game)` query = `last_seen_at < start of last successful
   full catalog sync` AND now > that sync's `finished_at + 24 h`, OR no printing with an image
   URL, OR empty card attributes, OR (game has prices) no price snapshot. Internal only, not in
   API schemas.
3. Provider protocol (`games/base.py`): optional `fetch_cards(http, refs) -> AsyncIterator[CatalogBatch]`
   (refs = card + printing external ids/attributes). MTG: Scryfall `POST /cards/collection` by
   `scryfall_id`, 75 per call, 100 ms spacing. Pokémon: TCGdex `/{lang}/cards/{id}` (existing
   `_cards`). Sorcery: whole `/api/cards` (single call, cached in memory 1 h) filtered.
4. **Card page refresh**: `GET /api/cards/{id}` — if card stale and `refresh_attempted_at` older
   than 1 h, set it and schedule refresh in `BackgroundTasks`; response gets `refreshing: true`;
   web refetches once after ~5 s.
5. **Stale job every 48 h**: new job kind `refresh` in worker (`TCG_REFRESH_INTERVAL_HOURS=48`),
   chunks of stale cards through `fetch_cards`; report `checked, updated, not_found`. Admin page
   gets the button too.

### Phase D — modular price sources
1. New plugin type, entry point group `zukan.prices` (pyproject.toml). `app/prices/base.py`:
   `PriceSource` protocol: `id`, `name`, `currency`, `games: set[str]`, `link(printing) -> str|None`,
   `fetch(http, game_id, targets) -> AsyncIterator[list[PriceQuote]]`; optional `token` via
   helper below. Same features as Cardmarket today: trend, low, avg, history, min/max, links.
2. `app/prices/cardmarket.py`: move `games/cardmarket.py` + per-game Cardmarket code out of
   providers (MTG guide by `cardmarket_id`, Pokémon TCGdex `pricing.cardmarket`, Sorcery product
   matching). `app/prices/tcgplayer.py`: Scryfall `usd/usd_foil/usd_etched`, TCGdex/pokemontcg.io
   `tcgplayer` (market/low/mid → trend/low/avg). Providers keep yielding raw source data in
   `CatalogBatch.prices` tagged with source id.
3. Generic market ids: `printing.attributes["market_ids"] = {"cardmarket": id, "tcgplayer": id}`
   (migration moves `cardmarket_id`). API: `PrintingOut.links[{source,name,url}]`,
   `PriceOut.source, currency`; `GameOut.price_sources[]` replaces `cardmarket`/`has_prices`.
4. Price data: snapshot `source` values normalized to `cardmarket` / `tcgplayer` (migration).
   `services/collection.py:169` `latest_prices` filters by source (fixes arbitrary pick between
   sources). Jobs: `sync_run.source` column, price jobs per (game, source).
5. User setting `price_source` (default `cardmarket`, `PATCH /api/auth/me`, Settings page,
   Android settings). Values, min/max, sort and collection totals use it; no currency mixing —
   items without a price in that source count as unpriced. Card detail shows every source
   (table per source with currency). Web `format.ts` money uses price currency; Android same.
6. **API tokens**: `core/config.py` helper `api_token(kind, name, category=None)` reading
   `TCG_APITOKEN_{KIND}_[{CATEGORY}_]{NAME}` (e.g. `TCG_APITOKEN_GAMES_PKM_POKEMONTCG`,
   `TCG_APITOKEN_PRICES_CARDNEXUS` later). Category for games = short game code (MTG, PKM, SOR).
   `.env.example` new "API keys" section documenting the rule and each used variable. Token sent
   only by the source that owns it.

### Phase E — secondary catalog sources + cross-check
1. Protocol: game package exposes optional `secondary_sources: list[CatalogSource]`
   (`id`, `fetch(http, ids) -> AsyncIterator[CatalogBatch]` with `partial=True` data keyed on
   primary external ids). Catalog job runs primary, then each secondary (report per source).
   Existing partial merge (`services/catalog.py:65-134`) fills gaps only.
2. **MTGJSON** (`games/mtg/mtgjson.py`): `AllPrintingsCSVFiles` (cards.csv, cardIdentifiers.csv,
   cardForeignData.csv, sets.csv) streamed; join on `scryfallId`. Fills foreign names, missing
   `cardmarket`/`tcgplayer` ids, rarity, artist.
3. **pokemontcg.io** (`games/pokemon/pokemontcg.py`): `/v2/sets`, `/v2/cards?pageSize=250`,
   optional key `TCG_APITOKEN_GAMES_PKM_POKEMONTCG` (header `X-Api-Key`; without key lower limits).
   Set mapping to TCGdex by `ptcgoCode`/name + release date, card by collector number. Fills
   images (EN), rarity, artist, tcgplayer prices/ids.
4. **Cross-check**: table `catalog_discrepancy` (game, printing/card/set id, field, primary value,
   secondary value, source, first_seen, last_seen; unique per entity+field+source). Compared:
   name, rarity, collector number, set total, release date. Admin page "Data checks" (list + filter
   by game/source). Primary value kept.
5. Recorded fixtures for both sources (tests refuse network).

### Phase F — advanced catalog search per game
1. Provider declares `filters: list[FilterDef(key, label, field)]`, `field` = `rarity` (printing
   column) or card attribute key (string or list).
   - MTG: `types` (new card attribute parsed from `type_line`: supertypes + types, e.g.
     Legendary, Creature), `subtypes`, rarity. `catalog_version` 2 → resync at once.
   - Pokémon: `category`, `trainerType`, rarity. Sorcery: `type`, `subtypes`, rarity.
2. `GET /api/games/{id}/filters` → distinct values per filter (cached in memory, cleared after
   catalog sync). `/api/cards` accepts `attr=key:value` (repeatable, AND) and `rarity`; GIN
   `jsonb_path_ops` index on `card.attributes`.
3. Web Catalog: "Advanced" collapsible panel under game tabs (colors + these filters with
   `Select`), state in URL, cleared on game change. Labels translated.

### Phase G — local visual assets
Card front images already proxied + cached. Remaining external:
- MTG back face (`attributes.back_image_url`, loaded directly by CardDetail.tsx:103): served by
  `/api/printings/{id}/image?face=back`, cached same way (`images.py`).
- Set icons (`CardSet.icon_url`, Scryfall SVG / TCGdex PNG): cached by images job into
  `images/sets/`, served `/api/sets/{id}/icon`; `SetOut.icon` local link (raw URL removed from API).
  Shown next to set names on card page and set select.
- Color symbols: already local. Flags: bundled.

### Phase H — Android
1. **Printing search beyond 30**: identify response gains `printing_count`. New
   `GET /api/cards/{id}/printings?q=&limit=50` (server-side filter on set name/code, number,
   year; reuse `_escape_like`, `f_unaccent` from catalog.py:105-116; same printing shape).
   PrintingPicker.kt: local filter first; when `printing_count > loaded` and query ≥ 2 chars,
   debounced (300 ms) server query, results merged. Counter shows "x / 870".
2. **Unknown card fallback** (server side; app holds no external keys): identify with no
   candidates but recognized hints → optional provider `lookup(http, hints)`:
   MTG Scryfall `/cards/{set}/{number}/{lang}` else `/cards/named?fuzzy=`; Pokémon TCGdex
   `/v2/{lang}/sets/{set}/{number}` else name search; Sorcery cached full catalog + name match.
   Found → upsert via catalog service, re-run identify, response `fetched: true`. Negative
   results cached 1 h per hint set (no API hammering). App: toast "Card added from {source}".
3. **App version** in settings (Phase A3).
4. **OCR JA/KO/ZH** (Pokémon tested, all CJK affected):
   - `ScanStabilizer.words()`: CJK runs split into character bigrams so one misread glyph does
     not break stability (today whole line = one token).
   - AUTO mode: today CJK models run only after Latin model is stable — never on CJK cards.
     Add second stabilizer fed every 3rd frame by the CJK model last picked by `ScriptPicker`
     (round-robin JA/KO/ZH until one finds its script); first stabilizer to fire wins.
   - `TextAnalyzer.kt:72`: log exceptions instead of swallowing.
   - Server `pokemon/provider.py` `_SKIP`: Asian trainer/energy labels (サポート, グッズ,
     トレーナーズ, スタジアム, エネルギー, 서포트, 아이템, 支援者, 物品…).
   - `identify.py` CJK names: pg_trgm weak on 2-5 glyph names → for CJK queries add substring
     match (`search_name LIKE`) and `word_similarity`, lower threshold. Check prod `SHOW lc_ctype`.
   - Fixtures: KO + ZH Pokémon cards, JA name-only test.
   Needs real-phone check by user (emulator camera can't).

### Order and versions
A → B → C → D → E → F → G → H (H1/H3 can go early). Server 0.5.0 (pyproject), Android 0.4.0
(build.gradle.kts default). After each phase: tests, PLAN.md progress line, commit.

### Verification
- `cd backend && pytest` (new tests: heartbeat/watchdog/timeout, manual cancels auto, reports,
  last_seen + stale query, fetch_cards per provider with fixtures, price sources + user
  preference + no currency mixing, MTGJSON/pokemontcg.io merge + discrepancies, attribute
  filters, set icon cache, printings endpoint, identify lookup fallback, CJK name matching).
- `cd web && npm run gen:api && npm run build && npm run lint && npm run check:i18n`.
- Browser (dev compose, Playwright): catalog scroll on page change, set → images swap, advanced
  filters per game, searchable set select (>10) vs native (≤10), card page sort, FR "Versions",
  version bottom-left, admin jobs: manual during auto run, report labels, Data checks page,
  price source switch in Settings.
- Live syncs: MTG + MTGJSON, Pokémon + pokemontcg.io; check discrepancy counts sane, refresh job.
- Android: `./gradlew testDebugUnitTest lint assembleDebug`; emulator: settings version, picker
  server search ("eigh" on Forest finds Eighth Edition). Real phone (user): JA/KO/ZH Pokémon scan.


## Catalog GUI rework (script-aware names and images, one page per printing)
Mockups approved by the user 2026-10-14 (long catalog names wrap, never truncated).
- [x] Server (`services/scripts.py`, `services/display.py`, `api/catalog.py`):
  - Non-Latin = ja, ko, zh-*, th, ru, uk, el, ar, he… A card is non-Latin only if every
    printing is in a non-Latin set (set lang; sets without a lang, e.g. MTG: every printing
    language non-Latin). First available language order: en fr de it es pt ja ko zh-hant
    zh-hans th ru, then alphabetical.
  - Latin/mixed: image lang UI > en > first available; name UI > en > first available.
  - Non-Latin: image lang UI if non-Latin > set lang > first non-Latin > en > first available;
    name "Name (Translation)": name UI if non-Latin > set lang > first non-Latin, translation
    UI if Latin > en > first Latin (dropped when missing or identical).
  - Language first, then printing: latest set > first > any (undated last); refused
    downloads (empty path) skipped; no image: placeholder.
  - Set filter / code search: the card is shown as printed in that set (script, set lang,
    images); falls back to all printings when that set has no image.
  - Printings are named as printed in their own set. New fields (additive):
    `CardSummaryOut.translation/printing_id`, `CardOut.translation/default_printing_id`,
    `PrintingOut.name/translation`.
- [x] Web: `/cards/:cardId/:printingId` (one page per printing; `/cards/:cardId` redirects to
  `default_printing_id`), table rows navigate (sort kept), finish selector (`?finish=`,
  default cheapest) drives "This version" stat and price history chart; catalog tiles link
  to their printing and wrap long names; collection links open the printing.
- [x] Same naming everywhere: collection items, stock transactions (dashboard) and scan
  candidates are named as printed in their own set (`show_printing`/`show_card`), with
  `translation`; item images use the chosen language. Web shows it through `ShownName`.
- [x] Android 0.5.0 (no card screen: the scan sheet `ResultPanel` is the card view):
  Search and Collection rows show Name (Translation); Search opens the catalog's printing
  (`printing_id`, else `default_printing_id`); sheet title is the printing's name; finish
  chips drive This version, plus Cheapest / Most expensive / Lowest offer when every
  printing is loaded (`PriceStats.kt`). No price chart. New fields optional (old servers OK).
- [x] Versions: server 0.6.0 (`pyproject.toml`, README, `.env.example`), Android 0.5.0
  (`build.gradle.kts`, README). 119 backend tests, 23 Android unit tests, debug build and
  lint pass (JDK 27 locally).
- [ ] Check on the real catalog: done by the user (Pokémon has 205 sets without a language,
  MTG has no set languages: the printing's languages decide; Russian MTG printings).


## Backlog 2026-10-14 (server 0.7.0, Android 0.6.0)
User list from the 0.6.0 test deployment. Root causes found on its data (read-only).
- [x] Sync / data quality: TCGdex reuses set ids across language families (JA `neo2`
  遺跡をこえて is not EN `neo2` Neo Discovery) so JA cards landed in EN sets and got English
  images through pokemontcg.io number matching ("030" = "30"). Asian sets colliding with a
  European id become `asia:<id>`; pokemontcg only touches printings with `en`; bad TCGdex JA
  names ("a", "Smeargle") fixed from `dexId` species names; names replaced on full data;
  changed image URLs re-downloaded; pokemontcg task cleanup + transport retries; TCGdex set
  symbols from the language path (`/univ/` returns 400). Admin "Reset catalog" per game keeps
  owned printings.
- [x] MTG lowest offer: catalog job overwrote the prices job's `low`/`avg` with NULL
  (`store_quotes`): keep existing values.
- [x] Several price sources per user (`price_sources`, first = primary for totals); card page,
  price history, links and Android show only the selected ones.
- [x] Catalog: set select width bug (`Select.tsx` regex ate `sm:` prefix); advanced filters
  always shown.
- [x] Jobs page: live chrono, server-computed elapsed time.
- [x] HTTP errors: JSON 500s, translated client messages, themed error / 404 pages.
- [x] Android: identify `status` (`not_found` / `not_a_card`), shown in the scan pill.
- [x] CI: dev builds publish pre-releases `server-dev-<branch>` / `android-dev-<branch>`.
- [x] Versions server 0.7.0, Android 0.6.0. 124 backend tests, 26 Android unit tests, lint, builds.
- [x] Live check on a separate 0.7.0 stack (fresh data, Pokémon en+ja): neo1-4 Japanese sets stored as
  `asia:neo*`, Unown A named アンノーンA without English image, Japanese Smeargle joined the English card,
  pokemontcg cross-checked 20 265 printings (no failure), 128 set icons cached (21 missing upstream).
  Playwright: catalog row layout, filters shown, live job chrono, one / two price sources on card page, 404.
- [ ] To do by the user: Reset catalog on the 8000 test service (Pokémon), MTG lowest offer after a prices
  job, real-phone scan check.


## Backlog 2026-10-15 (server 0.8.0, Android 0.7.0)
Branch `2026-10-15-000-feedback-batch-4` (branch names from now on: `DATE-NUMBER-NAME`).
Progress (plan below):
- [x] Versions: server 0.8.0, Android 0.7.0.
- [x] A session: `/api/auth/me` refreshes like any request (only login/refresh/logout/oidc are
  excluded), rotated refresh tokens accepted again for 60 s while the family is alive
  (`refresh_token.rotated_at`), access 1 h / refresh 90 days sliding, login loads `me` before
  leaving the page and older requests can no longer end the new session (`markSignedIn`).
- [x] B catalog GUI: grayed images = Chrome keeping the dimmed paint of `backface-hidden`
  layers after the grid's `opacity-60` was removed (computed opacity was 1, a hover repainted):
  no more grid dimming (spinner next to the count), no per-tile fade-in, `backface-hidden`
  only on double-faced cards. Search ✕ button + Esc (and follows the URL). Sort by card number
  or name inside a set (`sort`, `order`; natural number key `number_sort_key`, also used by the
  collection). Set, sort, colors and advanced filters in one box; `color_mode=exact`. Flip
  button (`FlipIcon`) on every double-faced picture, catalog tiles flip in place
  (`CardSummaryOut.back_image`, `ItemOut.back_image`), back loaded on first flip.
- [x] C account email: `POST /api/auth/email` (current password when the account has one,
  `null` removes), Settings "Change" form; admin Users "Set email".
- [x] D stock dialog: "Version" select (searchable over 10) listing every printing of the card,
  newest first, default the page's printing; finish/language kept when the new version has them.
- [x] E collection: `ItemOut.trends` (`d1/d7/d30` direction + change, ±2 % = stable, from the
  user's price source history, `services/collection.price_trends`), Trend column between Qty
  and Unit (`TrendIcons`: arrow in a circle). Views registry `web/src/pages/collection/views.tsx`
  (List default, Images grid with flip/qty/trend), `?view=` + localStorage; colors "exactly" too.
- [x] F admin: worker schedule moved to `services/schedule.py` (`next_run`), `GET
  /api/admin/schedule`, Jobs page "Next run: in 3 hours (date)". Data checks tabs: Source
  differences (Open / Arbitrated, per row Keep main / Use second / Edit, Reopen; per field rule
  "always main / always second", `catalog_field_rule`) and Stale cards (`GET /api/admin/stale`
  with reasons, `POST /api/admin/cards/{id}/refresh`, Refresh all = refresh job). Chosen values
  are written at once and again after every catalog sync and card refresh
  (`crosscheck.apply_resolutions`).
- [x] G Pokémon (`catalog_version` 4): TCGdex `th` and `id` (Asian family; default languages
  en fr de it es pt ja zh-tw th id). Korean from type-null/PTCG-database `data_ko` (repo
  archive, ~33 MB, 20k cards) and Simplified Chinese from duanxr/PTCG-CHS-Datasets (~10 MB,
  232 products) in `games/pokemon/asia.py`: a set id TCGdex has (Korean M2 = Japanese M2) gets
  names/images by collector number, others become sets (`lang` ko / zh-hans); Pokémon join the
  English card through species names (Chinese: species found in the name, `find_species`).
  Chinese foil versions ("C★", "C★★") = reverse / holo finishes of one printing; Korean decks
  reusing a number get `number~ko_id`. Downloaded at every catalog sync (cards must be seen;
  deviation from the plan's "skip when unchanged"). Empty sets pruned after each sync.
  Live data parsed: KO 263 sets / 20 029 cards (13 731 named in English), CN 232 / 14 162
  (9 888). Existing deployments: Reset catalog (Pokémon) drops the old TCGdex ko/zh-cn data.
- [x] H OCR. Server: `status: other_game` + `detected_game` when a game is chosen and another
  game's markers are read (`identify.other_game`); name-only reads of 4+ lines count as
  `not_found` (Sorcery prints no set code); Simplified/Traditional variants of Chinese names
  (`opencc-python-reimplemented`, `ocr.chinese_variants`), `script_language` by conversion;
  Pokémon `1阶进化` / `进化自` labels. App 0.7.0: `CardTurn` — sideways lines (ML Kit `angle`)
  or 6 weak frames: the frame is read at 0/90/270° and the best turn kept (landscape cards);
  pill "This is a {game} card" + Switch; AUTO: a model that found its script reads every frame
  (3 misses to stop), the Japanese model reading only Han hands over to the Chinese one.
  Real-phone check by the user: Sorcery sites, MTG card with Pokémon chosen, Chinese cards.
- [x] Tests: 134 backend, 29 Android unit tests, Android lint + debug build, web build/lint/i18n
  (351 texts), migration on a fresh database + `alembic check` (no drift).
- [x] Live check (2026-10-15, API from the venv on port 8010, fresh database, access token 60 s):
  - Session: access expired, two tabs reloading at once both refreshed (second through the
    grace period) and stayed signed in.
  - Sorcery 1601 printings; MTG (default_cards) 109 505 printings, MTGJSON 103k cross-checked.
  - Pokémon en+ja+th + datasets: 787 sets, 71 408 printings (en 21 290, ja 13 006,
    ko 20 029, zh-hans 14 162, th 2 921), 54 empty sets pruned, pokemontcg 1 126 differences.
    Korean M2 001 is the `ko` language of the Japanese M2 printing; Chinese 151C Pikachu joined
    the English Pikachu card. Found and fixed: a 330-character illustrator list (promo
    collage) failed the insert; boxes reusing a number for other cards were merged as foils;
    mainland Chinese set codes ("151C", "CS5aC", "CS4.5C") were not read by the OCR parser.
  - Browser: flip button on catalog tile (fixed: the hover lift moved the button under the
    pointer and the click opened the card page) and card page; stock dialog switched INR 457 to
    DBL 47; trend column (+24.6 % / 0 % / −33.5 % from test history) and image view; sort by name
    and number in a set; "exactly these colors" 241 → 201 Sorcery water cards; clear search;
    email change; Jobs next run; arbitration ("Use second" renamed Imposter Professor Oak,
    card count rule resolved 20) ; identify: MTG card with Pokémon chosen = `other_game`,
    噴火龍 finds 喷火龙V, 151C 025 exact.
  - Known TCGdex data issue (not ours): some Thai listings number cards differently from the
    Japanese set, so a few Thai names land on another card (SV2a Pikachu got "วาไนเดอร์").
- [ ] User: real-phone OCR checks; Reset catalog (Pokémon) on deployments to drop the old
  TCGdex ko / zh-cn data; check `TCG_POKEMON_LANGUAGES` in `.env` (old lists keep ko/zh-cn).

### Context
User backlog after 0.7.0 / 0.6.0: 13 server items (session, email, collection trend + views,
catalog GUI, admin jobs/checks/arbitration, Pokémon Asian sync) and 3 Android OCR items.
Exploration found root causes for the session complaints and the Pokémon gaps (below).

Decisions (Q&A 2026-10-15):
- Mainland China Pokémon: TCGdex is unusable (every `…C` zh-cn set has `cards: []`, no 151C,
  zh-cn cards with data are copies of zh-tw sets without images). Use GitHub dataset
  **duanxr/PTCG-CHS-Datasets** (`ptcg_chs_infos.json`, 232 products incl. 151C/CSV9C, images
  in `img/<id>/<n>.png`, updated monthly; licence non-commercial/no redistribution — the
  self-hosted server downloads it itself, we ship nothing).
- Korean: type-null/PTCG-database `data_ko` (MIT). Thai / Indonesian: TCGdex only, no scraping.
- Arbitration: per row + bulk (field × source), **sticky** (stored, re-applied after syncs).

Branch `2026-10-15-000-feedback-batch-4` off `main` (format DATE-NUMBER-NAME). Versions: server
0.7.0 → **0.8.0** (`backend/pyproject.toml`, README, `.env.example`), Android 0.6.0 → **0.7.0**
(`android/app/build.gradle.kts` default `versionName`, README `gh workflow run` lines). PLAN.md:
new section "Backlog 2026-10-15 (server 0.8.0, Android 0.7.0)" with this plan, ticked per phase;
commit per phase.

### Phase A — session (bugs first)
Root causes:
1. `web/src/api/client.ts:47-60` never refreshes for `/api/auth/*`, so `/api/auth/me` 401 after
   the 15 min access token = sent to login although the 30-day refresh cookie is valid.
2. `security.py:rotate_refresh_token`: a refresh token presented again after rotation revokes the
   whole family. Two tabs (or a reload during a refresh) both refreshing → family revoked → logout.
3. Login race: `Login.tsx:26-39` only invalidates `['me']`; a request that started before login
   can fail its refresh afterwards and fire `onSessionExpired` (`Layout.tsx:46-53`) → back to login.

Fixes:
- client.ts: refresh on 401 for every path except `/api/auth/login|refresh|logout|oidc/*`.
- Refresh grace: `refresh_token.replaced_at`; reuse within 60 s of rotation issues another token in
  the same family instead of revoking it (migration adds column). Revocation still on later reuse.
- Lifetimes: access 15 min → 1 h, refresh 30 → 90 days, sliding (each rotation renews). Env vars
  `TCG_ACCESS_TOKEN_TTL_SECONDS` / `TCG_REFRESH_TOKEN_TTL_SECONDS` documented in `.env.example`.
- Login: `client.setQueryData(['me'], user)` from the login response, then navigate. client.ts keeps a
  `sessionEpoch` bumped on login; `onSessionExpired` ignored for requests started in an older epoch;
  Layout listener does nothing when already on `/login`.
- Tests: refresh reuse within grace OK / after grace revokes family; web build.

### Phase B — catalog GUI (`web/src/pages/Catalog.tsx`, `web/src/components/Filters.tsx`)
1. **Grayed images**: suspects `opacity-60` on `isPlaceholderData` (:77) + `animate-in fade-in` tiles
   (:82) leaving a stale composited layer (hover transform repaints it). Reproduce with Playwright
   first (systematic debugging), then fix: drop per-tile `animate-in`, dim with a `transition-opacity`
   only while fetching, never on settled data.
2. **Clear search**: `SearchInput` gets an ✕ button (daisyUI `input` with `join`) + Esc, clears URL `q`
   at once; local state re-syncs when URL `q` changes (current bug: init once).
3. **Sort when game + set selected**: `/api/cards` `sort=name|number` + `order=asc|desc` (only honoured
   with `set_id`; natural collector-number order — reuse collection set sort expression in
   `api/collection.py:289-296`). Select next to the set, in URL.
4. **Sets + colors in the advanced box**: `SetSelect` and `ColorFilter` move into the `bg-base-200`
   panel (shown when a game is selected). Color mode select: "Including these colors" (default,
   today's `colors @> sel`) / "Exactly these colors" (`@>` and `<@`). `/api/cards?color_mode=include|exact`
   (`api/catalog.py:398`), same param on `/api/collection` for free.

5. **Double-faced cards made visible** (added 2026-10-15): today `CardImage.tsx` flips on a click
   anywhere with only a hover `title` and pointer cursor, so the feature is invisible (and
   impossible on touch / keyboard). Fix:
   - Flip **button** overlaid bottom-right of the image (`btn btn-circle btn-sm` on a translucent
     `bg-base-100/80` backdrop, shadow): inline SVG "flip" icon (two circular arrows around a card,
     like the user's reference; lucide `refresh-cw`-style arrows + card outline). `aria-label`
     and tooltip "Show back" / "Show front", keyboard focusable, icon rotates 180° with the card.
     Shown whenever `back` exists, on every `CardImage`.
   - Card page: clicking the image still flips too.
   - **Catalog tiles and collection image view flip as well**: same button on the tile; its click
     does `preventDefault` + `stopPropagation` so it flips in place instead of following the tile
     link (clicking the rest of the tile still opens the card page). Server adds
     `back_image: str | None` (local link `/api/printings/{printing_id}/image?face=back`, as
     `PrintingOut.back_image`) to `CardSummaryOut` and `ItemOut` when the shown printing has
     `attributes.back_image_url`. Back image `loading="lazy"`, fetched only after the first flip
     (no extra downloads for a page of tiles).
   - i18n EN/FR.

### Phase C — account email
- `SettingsIn` (`api/schemas.py:45`) gains `email` (+ `current_password`, required when the user has a
  password). Validate format (pydantic `EmailStr` if `email-validator` present, else regex), `null`
  clears. Handler `api/auth.py:187`. SSO: `services/sso.py` keeps not overwriting an edited email.
- Settings.tsx account card: editable email field + password confirm. Admin Users page: edit email in
  the row (endpoint already supports it). i18n EN/FR.

### Phase D — card page stock dialog printing switch
`web/src/components/StockDialog.tsx`: optional `printings` prop (CardDetail passes `c.printings`) →
`Select` (searchable > 10) "Version" at top, default the page's printing; switching updates finishes
and languages and keeps quantity/condition. Over the loaded list: `GET /api/cards/{id}/printings?q=`.

### Phase E — collection trend column + views
1. **Trend**: `services/collection.py` `price_trends(keys, source)`: latest trend vs the snapshot
   nearest on/before today − 1/7/30 days (`DISTINCT ON`), per (printing, finish) of the page.
   Direction with ±2 % neutral band (constant). `ItemOut.trends: {d1,d7,d30: {dir, pct} | null}`
   (null = no history; manual price items still show the market trend).
   Web column between Qty and Unit: `24h ◔ | 7d ◔ | 30d ◔`; new `TrendIcon` (inline SVG, circle with
   zig-zag arrow up / flat line / arrow down — lucide `trending-up/-down/minus` shapes, `text-success /
   text-base-content/50 / text-error`), tooltip with %.
2. **Views**: `web/src/pages/collection/views.tsx` registry `{id, label, icon, component}`;
   `ListView` = current table (default), `ImageView` = grid like Catalog (`CardImage`, qty badge,
   −/+ buttons, trend, total). Toggle in the toolbar, `?view=` in URL + localStorage. New view = one
   entry. Collection.tsx keeps data/filters, views receive items + handlers.

### Phase F — admin
1. **Next run on Jobs page**: `worker.py` pure `next_run(game, kind, now)` reusing `interval`,
   `_outdated`, `RETRY_AFTER` (due now → next tick, ≤ 5 min). `GET /api/admin/jobs` adds
   `schedule[{game, kind, next_run_at, enabled}]` (refresh only when `can_refresh`). Jobs.tsx shows
   "Next run: in 3 h (15:20)" per kind.
2. **Stale cards** (Data checks tab): `GET /api/admin/stale?game&page` from `services/refresh.py`
   `stale_condition` with reason (not seen / no image / no attributes); `POST /api/admin/cards/{id}/refresh`
   runs `_refresh_card` now (timeout 60 s) and returns the result; "Refresh all" starts the `refresh` job.
3. **Arbitration** (sticky):
   - Migration: `catalog_discrepancy.resolution` (`primary|secondary|custom`), `resolved_value`,
     `resolved_by`, `resolved_at`; table `catalog_field_rule (game, source, field, prefer)` for bulk.
   - `POST /api/admin/discrepancies/{id}/resolve {choice, value?}`; `POST /api/admin/discrepancies/rules`
     `{game, source, field, prefer}` (+ DELETE) resolves every open row of that field and future ones.
   - `services/crosscheck.py`: after primary + secondaries, apply `secondary`/`custom` resolutions to the
     entity (name/rarity/number/set name/total/release date/artist), rule-matched new discrepancies
     resolved automatically. Primary sync no longer undoes them.
   - Checks.tsx: filter Open / Resolved, per-row "Keep / Use second / Edit", bulk on the counts table.

### Phase G — Pokémon Asian data (`backend/app/games/pokemon/`)
Root causes: `th` and `id` absent from `LANGUAGES`/`BASE_ORDER`/`ASIAN` (provider.py:61-76;
`fetch_catalog` ignores others, env can't enable them); zh-cn and ko = TCGdex gaps (ko: 239 cards,
no image); empty sets never pruned.
Sources per language (decided 2026-10-15): ja/zh-tw/th/id = TCGdex; zh-hans = PTCG-CHS-Datasets;
ko = **type-null/PTCG-database** `data_ko` (MIT, 20 323 cards / 264 sets, read from Pokémon Korea's
official site, official image URLs, `pokedex_number`); th/id = **TCGdex only** (no scraping; gaps
stay until TCGdex fills them — documented).
1. Add `th`, `id` (Asian family; TCGdex reuses ja ids → names/images join existing Asian sets; Thai-only
   ids SV7s… become own sets). `services/scripts.py` order gets `id`. `.env.example` list.
1b. **Korean** `ko_data.py`: drop TCGdex `ko` from defaults. Skip when the last commit touching
   `data_ko` (`GET /repos/type-null/PTCG-database/commits?path=data_ko&per_page=1`) is unchanged;
   else stream the repo tarball (`codeload.github.com/.../tar.gz/<sha>`) and read only
   `data_ko/<set>/<n>.json` (no full checkout on disk). Set `set_name` (M2…) = Asian set id: joins the
   existing ja set as language `ko` by number (name, `img` image URL), Korean-only ids become sets
   with `lang=ko`, `set_full_name`, `set_total`, `set_img` icon. Card join via `pokedex_number` +
   species names (as ja `dexId`); rarity, `author`, hp, stage, types attributes. Images downloaded by
   the image job from `cards.image.pokemonkorea.co.kr` (served locally as always). `TCG_POKEMON_KO_DATA`
   (default on). Recorded fixture tarball with 3 cards.
2. Drop TCGdex `zh-cn` from defaults. New `ptcg_chs.py`: download `ptcg_chs_infos.json` (skip when the
   GitHub commit sha is unchanged), each product → set `zh-hans` lang (Asian family, `asia:` collision
   rule), cards → printings (number from `collectionNumber`, rarityText, illustrator, hp/type/evolve
   attributes), images `raw.githubusercontent.com/.../img/<id>/<n>.png` via image job. Cards join the
   English card through `species_names.json` zh-hans names (same as Asian TCGdex). `TCG_POKEMON_CHS`
   (default on). `catalog_version` bump → resync. Recorded fixture subset for tests.
3. Catalog sync prunes sets left with 0 printings (not owned).

### Phase H — Android OCR (`android/app/src/main/java/fr/zukan/app/scan/`) + identify
1. **Landscape cards**: `TextAnalyzer.kt:71` — when ML Kit lines have median `angle` near ±90° (or the
   Latin read is weak for 6 frames), read the frame again with `rotationDegrees ± 90` and keep the
   orientation that wins (remembered until it stops working). Sorcery Site fixture on the server.
2. **Other-game card**: `services/identify.py:189` — with a game selected and no candidate, run the
   other providers' `parse_ocr`; recognized → `status: "other_game"`, `detected_game`. Also Sorcery
   name-only reads count as `not_found` (`api/scan.py:119-124`). App pill: "Looks like a {game} card"
   + "Switch" action; strings EN/FR.
3. **Chinese**: server `opencc-python-reimplemented` — identify tries simplified + traditional variants of
   CJK queries; `script_language` (`games/ocr.py:24`) uses conversion difference instead of 6 chars;
   Pokémon `_SKIP`/`_STAGE` add `进化`/`進化` forms. App AUTO: when the Latin read is weak (few Latin
   letters), Asian model every frame and stick to the last winning one. zh-hans data from Phase G helps.

### Verification
- `cd backend && pytest` (new: refresh grace/reuse, email change, color_mode exact, number sort,
  trends, next_run, stale list + refresh endpoint, resolve/rules re-applied after sync, th/id grouping,
  CHS fixture import + empty set prune, other_game status, zh variants).
- `cd web && npm run gen:api && npm run build && npm run lint && npm run check:i18n`.
- Playwright on dev stack: login → wait access expiry (set TTL 60 s in dev) → no logout, two tabs;
  catalog clear ✕, sort, advanced box + exact colors, grayed image repro gone, MTG double-faced
  card (e.g. Delver of Secrets): flip button on card page and on its catalog tile (flips without
  navigating; tile body still opens the card page); collection trend column +
  image view; stock dialog version switch; email change; Jobs next run; Data checks stale + arbitration.
- Live Pokémon sync (separate stack): Thai names on SV2a, Thai-only sets, Indonesian names, Korean M2
  printings with images, CHS 151C / CSV9C with images.
- Android: `./gradlew testDebugUnitTest lint assembleDebug`; real phone by user: Sorcery Site, MTG card
  with Pokémon selected, Chinese cards.


## Backlog 2026-10-16 (server 0.9.0, Android unchanged 0.7.0)
Branch `2026-10-16-000-riftbound-new-sources`. User list: MTG art series shown as
double-faced; new sources apitcg.com, tcg-api.eu, tcgcsv.com (English, texts + USD prices);
new game Riftbound (Riot API, card gallery), then Riftcodex added. Android: nothing.
API keys given for tests are only used from the environment, never committed.

Decisions (Q&A 2026-10-16):
- Riftbound main source: Riot content API when `TCG_APITOKEN_GAMES_RFB_RIOT` is set, else
  Riftcodex (open API, added by the user after the Q&A). The given Riot key is a
  development key: valid (LoL status 200) but refused on `riftbound/content/v1` (403, every
  region) — Riftbound needs a product key approved by Riot. The Riot parser follows the
  published schema, untested live. Riot's official card gallery (`__NEXT_DATA__` JSON of
  `playriftbound.com/{en-us,zh-cn}/card-gallery/`, one page each per sync: exception to "no
  scraping", Riot's own published data) adds cards the APIs lack (Radiance, not in
  Riftcodex yet) and Simplified Chinese names/pictures (other locales show English cards).
- apitcg, tcg-api.eu, tcgcsv: every game each one covers, **only to fill missing data**,
  current games first, generic so a future game is one mapping entry.

Probed data (2026-10-16): Riftcodex 1451 cards / 8 sets (ids not unique: Metal prints share
the plain card's id, Vendetta listed twice with and without TCGplayer id, some Vendetta
legends named by title only); gallery 1408 cards (`-star-` = `*` in ids); Cardmarket
Riftbound = game 22; tcgcsv categories Magic 1, Pokémon 3, Sorcery 77, Riftbound 89 (Sorcery
products have no number); apitcg 16 games (TCGplayer data, 1000 requests/month); tcg-api.eu
Pokémon / Magic / Lorcana / One Piece (10k/day, 100/min, no prices).

Progress:
- [x] MTG `art_series`: no `back_image_url` (two fronts), migration drops stored ones.
- [x] Riftbound (`games/riftbound/`): card = name + subtitle ("Ahri, Alluring"), printing =
  Riftbound id (`ogn-066a-298`; shared ids get `~variant`), variants (Alternate Art,
  Signature, Metal...) as printing attributes, domains as colors (Riot CDN symbols, plus
  colorless), finishes guessed from rarity (common/uncommon normal + foil, others foil) until
  TCGplayer's versions confirm them (`finishes_confirmed`), `zh-hans` names and pictures,
  Riot symbol codes spelled out in rules text (`:rb_energy_2::rb_rune_chaos:` = "2 Chaos"),
  OCR of the collector line (`OGN • 066a/298`), `lookup` / `fetch_cards` from the cached
  catalog, `legal_notice` (Riot §6 text, `GameOut.legal_notice`, web footer).
- [x] Cardmarket name matching shared by Sorcery and Riftbound (`cardmarket.match_products`):
  expansions known from Riftcodex (promo expansions spanning PR / JDG / OPP), others by the
  largest name overlap first (a starter deck no longer takes a set from its expansion).
- [x] Gap sources (`app/sources/`, entry points `zukan.sources`): `printing_gaps` (English
  picture, rarity, artist, TCGplayer id, guessed finishes) per set; set matching by code
  ("sv01" = "sv1", aliases), name + date, name; printing pairing by TCGplayer id, number,
  name (Sorcery). Partial fills only; differences on name, rarity (words) and rules text
  (`text_attribute`: MTG `oracle_text`, Sorcery `rules`, Riftbound `text`; reminder text
  in parentheses ignored, same words = same text). A gap source only clears earlier
  differences of the sets it checked (`SecondaryBatch.checked_sets`). The index is rebuilt
  before each source. Order: tcgcsv (free), tcg-api.eu, apitcg (smallest quota last).
- [x] Quotas: `api_usage` (requests per source and day / month, counted before sending),
  `RequestBudget` (+ pace per minute), `gap_check` (a quota source skips a set whose gap
  count did not change for 30 days). `TCG_APITCG_MONTHLY_REQUESTS=900`,
  `TCG_TCGAPI_EU_DAILY_REQUESTS=9000`; keys `TCG_APITOKEN_GAMES_APITCG` /
  `_TCGAPIEU`, skipped without.
- [x] TCGplayer prices from tcgcsv for printings no other source priced today
  (`MarketTarget.quoted`), only the groups of those sets. Sorcery and Riftbound now list
  TCGplayer as a price source.
- [x] Web: legal notice footer, Data checks source names, Riftbound texts in French.
- [x] Versions: server 0.9.0. Tests: 147 backend (Riftbound fixtures trimmed from real data,
  no keys), web build / lint / i18n (361 texts), migration on a fresh database + `alembic
  check`.
- [x] Live check (2026-10-16, fresh database, CLI jobs from the venv, API on port 8011,
  keys from the environment only):
  - Riftbound: Riot key refused (403, logged) → Riftcodex; 9 sets / 1114 cards / 1593
    printings (Radiance 219 from the gallery, 1416 with Simplified Chinese), 45 s. Cardmarket
    matched 1468 printings (Ahri Alluring €0.55, alternate art €5.59), TCGplayer from tcgcsv
    1487 ($0.76 / $5.95). tcgcsv confirmed finishes; apitcg filled what was left (15
    requests), next run 0 requests (sets with unchanged gaps skipped).
  - Sorcery: tcgcsv gave 1474 / 1601 printings their TCGplayer id by name, 1469 USD prices.
  - Pokémon: tcg-api.eu 141 requests (10 231 printings checked), apitcg 161; tcgcsv priced 39
    groups of printings TCGdex had no TCGplayer price for. MTG (all_cards, 17 min): tcgcsv 70
    sets with gaps, tcg-api.eu 89 requests, apitcg 146. Month total apitcg 322 / 900.
  - Found and fixed on live data: differences cleared for sets a gap source did not
    re-check; discrepancy rows dated before the run start (transaction began with the
    index) deleted at once; noise (MTG: 38 258 differences on 25 138 printings → 113):
    TCGplayer rarity letters (C/U/R/M/L) and categories (promo, token, Unconfirmed — never
    filled), MTG oracle vs printed text (MTG text not compared), names of double-faced cards
    and Universes Beyond ("Bag End - Horizon Canopy"), tokens sharing a card's number
    (pairing by number now needs a matching name), Riftcodex plain text without line
    breaks (rich text used), Riot symbol codes. Left as real differences: Riftbound
    "Showcase" vs "Rare" on alternate arts, TCGplayer typos ("DEATKNELL"), Pokémon rarity
    vocabularies ("Holo Rare V" / "Ultra Rare": a field rule silences them).
  - MTG art series: 2655 printings, none with a back face; the migration SQL removed
    injected ones. Transform cards keep theirs.
  - Browser: Riftbound catalog (domain symbols, Type / Supertype / Tag / Rarity filters,
    prices), card page (3 printings, Cardmarket links, price history), Riot notice in the
    footer; internal attributes (`finishes_guessed`, `finishes_confirmed`, `domains`) hidden.
- [ ] User: a Riot product key for Riftbound (developer portal application), then check the
  Riot path; keys for tcg-api.eu / apitcg in `.env` on deployments.


## Backlog 2026-10-16 #2 (server 0.10.0, Android 0.8.0)
Branch `2026-10-16-001-ygo-lorcana-rarity-icons`. User list: rarity pictograms for every
game (Cardmarket's or other sources) next to the rarity text; Riftbound landscape pictures
turned to fit; own Riftbound colorless symbol; Catalog list view (images stay default);
"Name (Translation)" for every non-Latin script, not only Japanese; new games Yu-Gi-Oh!
(YGOPRODeck, Konami database) and Lorcana (best of lorcana-api.com, api-lorcana.com,
Lorcast, LorcanaJSON); Android on par with the server (games, visual cues); `.env.example`
up to date. API keys given for tests: environment only, never committed.

Decisions (Q&A 2026-10-16):
- Rarity pictograms: Cardmarket's inline SVGs (product lists, "Rarity" column), collected
  once from a browser and shipped in `backend/app/games/<game>/rarities/<code>.svg`
  (`scripts/install_rarity_icons.py`); own SVG only where Cardmarket has none. Cloudflare
  refuses scripted requests (403) and rate-limits browsers hard (429 after ~3 pages, blocks
  of 10+ minutes): pages were opened one at a time, minutes apart.
- Yu-Gi-Oh!: YGOPRODeck main; YGOJSON (MIT, frozen 2026-04) for translations and OCG sets;
  Konami database (scraping agreed: the publisher's own data) only for newer cards,
  budgeted. Printing = set code + rarity; finishes = editions (Unlimited / 1st / Limited).
- Rotation: Riftbound only (printing attribute `orientation`).
- Lorcana: LorcanaJSON (official Ravensburger data in 4 languages with Cardmarket and
  TCGplayer ids; Lorcast is English only, the others have less). No Japanese/Chinese data
  anywhere yet.

Probed (2026-10-16): YGOPRODeck `cardinfo.php` 21 MB, 14 615 cards, 44 667 TCG printings,
142 set codes reused by several sets (tins) → sets keyed on their name (migration widens
`card_set.external_id` to 128, `printing.rarity` to 64, rarities up to 39 characters);
YGOJSON `individual.zip` 57 MB, read entry by entry (3.4 s, 146 MB peak), 2080 OCG sets /
82 878 printings; Konami card pages give the Japanese/Korean name and every pack line
(date, `YAC1-JP071`, pack, rarity code). Cardmarket Yu-Gi-Oh! = game 3 (87 390 products,
no numbers), Lorcana = 19; tcgcsv Yu-Gi-Oh! 2, Lorcana 71.
Translation gaps (test service DB): 2 387 Japanese and 1 131 Simplified Chinese Pokémon
cards without any Latin name: Trainers/Energies (no source pairs them with English names),
regional / Mega / Radiant forms, owner forms ("ナツメのゴース"), fan names in old TCGdex
Japanese listings.

Progress:
- [x] Display: any name shown in a non-Latin script gets its Latin translation, whatever
  chose it (UI language zh/ja/ko on a Latin card, Riftbound Simplified Chinese).
- [x] Pokémon names: form words derived to English (Galarian/Alolan/Hisuian/Paldean, Mega
  X/Y ex, Radiant, Shining, Dark, Single/Rapid Strike, δ), species found without dex id;
  after every catalog sync (any game) a card without Latin name copies those of the only
  card of the same category sharing one of its names (zh-hans ↔ zh-hant via opencc), report
  `translations`. Owner forms and Trainers without a paired card stay untranslated.
- [x] Riftbound: `orientation` on `PrintingOut` / `CardSummaryOut` / `ItemOut`, web
  `CardImage landscape` (picture turned a quarter, not cropped); colorless = gray diamond
  SVG shipped (`ColorDef.icon_file`).
- [x] Rarities: `RarityDef` per game (code, name, aliases of every source's spelling),
  `rarity_of`, `GameOut.rarities` with icon links, `GET /api/games/{id}/rarities/{code}/icon`,
  `rarity_code` on printings, summaries and items, rarity filter ordered by rarity. Web
  `RarityBadge` (pictogram + text): card page header and printings table, collection list
  and images, item dialog, catalog tiles and list.
- [x] Catalog list view (`pages/catalog/`: images default, list with picture, name, version,
  rarity, colors, price), shared `ViewToggle` / `useView` (`lib/views.tsx`) with Collection;
  `CardSummaryOut.set` / `collector_number` of the shown printing.
- [x] Yu-Gi-Oh! (`games/yugioh/`): colors = attributes (YGOPRODeck icons) + Spell / Trap;
  Cardmarket matched by expansion name overlap (97 % of TCG printings, 4.5 s), several
  rarities of a name paired in rarity order; TCGplayer from `set_price`; OCR of the set
  code (region letters give the language, European codes stored under the English one).
- [x] Lorcana (`games/lorcana/`): card = full name, printing = LorcanaJSON id, promos in a
  set per promo group, variants a/b/c, finishes from foil types, symbols written out in texts
  (⬡ Ink, ◊ Lore, ⟳ [Exert]...), OCR of the collector line.
- [x] Android 0.8.0: rarity pictogram + text, color symbols (SVG via `coil-svg`), landscape
  pictures turned, flip button for double-faced cards, collection price trends (24h/7d/30d);
  games come from the server (Yu-Gi-Oh!, Lorcana need no app change).
- [x] `.env.example`: `TCG_YUGIOH_LANGUAGES`, `TCG_YUGIOH_KONAMI_DAILY_REQUESTS`, source notes.
- [x] Rarity pictograms: Cardmarket's for Lorcana (8) and Riftbound (5); Cloudflare then
  blocked this address for hours, so the others are drawn for Zukan
  (`scripts/draw_rarity_icons.py`, only where no file exists): Pokémon's printed shapes
  (● ◆ ★, black / silver / gold, one to three stars), colored gems per tier for MTG, Sorcery,
  Yu-Gi-Oh!, Lorcana Special and Riftbound Promo; dark shapes have a light outline for the
  dark theme. Collecting Cardmarket's later: `install_rarity_icons.py` overwrites them.
- [x] Gap sources: a code's several rarities pair by rarity (`rarity_in_printing` for
  Yu-Gi-Oh!), rarity spellings of one game rarity are no difference ("Short Print" = Common),
  TCGplayer editions map to Yu-Gi-Oh! finishes; Yu-Gi-Oh! texts not compared (errata).
- [x] Web: card page keeps its picture column when the price stats are wide; Yu-Gi-Oh!
  `konami_id` / `frame` hidden; French texts of the new games (383 texts).
- [x] Tests: 161 backend, web build / lint / i18n, Android 32 unit tests + lint + debug APK,
  migration on a fresh database + `alembic check`.
- [x] Live check (2026-10-16, fresh database `zukan_live`, CLI jobs, API on port 8011):
  - Lorcana: 20 s, 28 sets / 2785 cards / 3556 printings, 5893 Cardmarket prices; tcgcsv
    differences 57 → 18 after writing symbols out (left: TCGplayer typos, "Quest" rarity).
  - Yu-Gi-Oh!: 6–9 min, 2577 sets (1036 TCG, 885 ja, 518 ko, 120 zh-hans, 18 zh-hant) /
    14 869 cards / 124 625 printings / 84 995 prices (Cardmarket + TCGplayer); Konami pages
    added newer packs (LPST-JP / LPST-KR); 1420 pages wanted at first (≈5 days at 300 a day).
    tcgcsv differences 11 045 → 1 045 (texts no longer compared, rarity pairing).
  - Riftbound: battlefields upright in the frame, colorless diamond; browser: Lorcana catalog
    images + list views with rarity pictograms, Dark Magician page (10 languages, OCG sets).
- [ ] User: Chinese UI check on real Pokémon data after the next catalog sync (translations
  copied are counted in the job report); Cardmarket pictograms for Pokémon, MTG, Sorcery,
  Yu-Gi-Oh! if wanted (browser, a page every few minutes).


## Backlog 2026-10-17 (server 0.11.0, Android unchanged 0.8.0)
Branch `2026-10-17-000-ygo-tcg-ocg-languages`. User list: Yu-Gi-Oh! catalog job "Stuck: no
progress for 15 min"; languages missing on Magic and Yu-Gi-Oh! (priority); Lorcana ink,
Sorcery colorless, Yu-Gi-Oh! Spell / Trap pictograms; trademark notices on an "À propos"
page; a richer dashboard; Yu-Gi-Oh! TCG / OCG sets. Android: nothing.

Findings:
- Stuck job: from the worker container every Konami database request timed out in the TLS
  handshake (30 s). Timeouts never reach the response hook that reports progress, so 30 of
  them made the 15 minutes; failed requests also used the day's budget and were asked
  again every run. Cause: the host goes through WireGuard (MTU 1420), Docker's bridge
  used 1500 and Imperva's large handshake packets were lost (same request: 30 s timeout
  on the default bridge, 200 in 1.4 s on a 1420 network).
- Languages: no stored data was lost. Card pages opened on the newest printing with a
  picture in the UI language, often an English-only Secret Lair / promo (≈ 6 000 Magic
  cards, 1 500 Yu-Gi-Oh!), and the header listed that printing's names only. Yu-Gi-Oh!
  had a real bug since 0.10.0: YGOJSON rarity slugs (starlight, platinumsecret...) never
  equalled YGOPRODeck's names, so 2 300 printings kept English only.

Decisions (Q&A 2026-10-17):
- Magic (every game): a card shows a printing sold in several languages before a newer
  single-language one; the header lists the card's names over every printing.
- Yu-Gi-Oh!: one rule for every region. A TCG set ("Burst of Destiny (TCG)") holds every
  language printed with its code: BETB-EN/FR/DE/IT/PT/SP/KR/SC/TC024 are languages of
  BETB-EN024 when it is the same card and rarity, else their own printing in that set.
  Japanese sets are the OCG ones, named in Japanese ("… (OCG)"). A code no TCG set has
  (Korean-only products) keeps a set of its own, original name + " (TCG)".
- Dashboard: value by game, most valuable cards, price movers, data sync status (admins).
- Notices: one short line on every page + "À propos" page with each publisher's notice.

Progress:
- [x] Stuck job: `konami.fill` reports progress after every attempt, gives the budget back
  on network errors (`RequestBudget.refund`), stops after 5 network errors in a row; YGOJSON
  download reports progress per MB. Compose networks on `TCG_NETWORK_MTU` (default 1420).
- [x] Yu-Gi-Oh! languages: `yugioh/codes.py` (`rarity_key`, `number_key` without region,
  "LOB-001" = "LOB-EN001", old one-letter regions E / F / G / I / P / S / K),
  `YgoJson.european_of` (code + rarity, or code alone when YGOJSON has one rarity).
- [x] `display.pick_image`: multi-language printings first. `CardOut.names`: every name.
- [x] Yu-Gi-Oh! TCG / OCG (`catalog_version` 2): `_Placer` puts Korean / Chinese printings
  (YGOJSON, Konami) in the TCG set of their code; printing attribute `numbers` (printed
  code per language, shown under the collector number). Generic `CatalogBatch.moved`
  (`PrintingMove`): owned copies move to the new printing (merged with an existing line,
  history kept), the old printing is deleted (report `moved`). Cardmarket matching skips
  printings with no European language. Gap sources also match sets on their external id
  (plain YGOPRODeck name).
- [x] Printed codes of any region: provider `code_lookup` used by the catalog search
  ("BETB-FR024", "BETB-KR024") and scan identification.
- [x] Pictograms drawn for Zukan (`scripts/draw_color_symbols.py`): Lorcana ink hexagons,
  Sorcery colorless (cards without element, `catalog_version` 3), Yu-Gi-Oh! Spell / Trap.
- [x] Notices for Magic (Wizards Fan Content Policy), Pokémon, Sorcery; Riftbound data
  credit. Web `/about` page, footer line + link on every page, sidebar link.
- [x] Dashboard: `GET /api/collection/movers` (value change × quantity), `GET
  /api/admin/overview` (latest run per game and kind, quotas); widgets value by game,
  most valuable cards, movers 24h / 7d / 30d, data sync (admins).
- [x] Yu-Gi-Oh! sets YGOJSON (frozen 2026-04) lists in no English / European locale
  (BETB, MAMO, RA05...): their TCG printings get the six European languages, flagged
  `languages_guessed` (hidden in the web UI). Sets YGOJSON lists in English only (North
  America "na" locale) stay English. Set names unescaped ("Legendary 5D's Decks").
- [x] Versions: server 0.11.0. Tests: 169 backend, web build / lint / i18n (401 texts),
  `alembic check` (no schema change).
- [x] Live check (2026-10-17, copy of the 0.10.0 database `zukan_live` as `zukan_check`,
  CLI from the worktree, API on port 8011):
  - Konami from a 1420-MTU Docker network: 200 in 1.4 s (default bridge: 30 s timeout).
  - Yu-Gi-Oh! sync 13 min (5 min without new data): 15 207 Korean / Chinese printings
    moved into TCG sets; owned copies followed (DUNE-KR001 → Duelist Nexus (TCG)
    DUNE-EN001 with ko + zh-hans, MRD-K001 → Metal Raiders MRD-001, BP2-KR001 kept in its
    Korean set "비기너즈팩2 (TCG)"). Sets: 1031 TCG, 885 OCG (Japanese names), 464
    Korean / Chinese-only. English-only TCG printings 5 717 → 4 267; Mosaic 0, Platinum
    Secret 1, Starfoil 9 left English-only. No card lost (`pruned_cards` 400 as in 0.10.0).
  - Search: DUNE-EN001 / -FR001 / -KR001 / MRD-K001 / BETB-DE024 find the TCG card,
    DUNE-JP001 the OCG printing.
  - Browser: dashboard widgets, About page, footer, card page (regional codes under the
    collector number, every language's name in the header).
- [ ] User: keep `TCG_NETWORK_MTU` at 1420 (lower for tunnels with less room), then
  `docker compose down && docker compose up -d` so the network is recreated; check the
  stock dialog languages on Magic cards after deploying.


## Backlog 2026-10-18 (server 0.12.0, Android unchanged 0.8.0)
Branch `2026-10-18-000-image-folders` (on top of 0.11.0's branch, not merged yet). User
asked where to put their own rarity pictograms (they were only shipped inside the app, so
not possible), and for the image folder reorganized per game.

Progress:
- [x] Layout (`services/layout.py`): `data/images/<game>/cards/<set id>/`,
  `<game>/sets/`, `<game>/symbols/`, `<game>/rarity/` (`<game>` = game id); `cache/`
  stays at the root (source caches).
- [x] Own pictures: `<game>/rarity/<code>.<svg|png|webp>` and `<game>/symbols/<code>...`
  win over the shipped ones (`rarity_icon_file`, `symbol_file`; `shipped_rarity_icon` for
  the scripts). Icon links carry `?v=<file time>`, so a replaced file shows at once
  (browsers keep icons a month). README lists the rarity and color codes per game.
- [x] Migration `e4a7c2d9b815`: moves the old folders (`<game>/<set id>/`,
  `sets/<game>/`, `symbols/<game>/`, idempotent, an interrupted move is finished) and
  rewrites `printing.image_paths`; downgrade moves them back. Runs before the API starts
  (`alembic upgrade head` in the image command).
- [x] Tests: 172 backend (move and back, stored paths, own rarity / symbol served with
  their own type). Live: `zukan_check` + its image folder upgraded (42 files, 50 stored
  paths), downgraded and upgraded again, `alembic check` clean.
- [x] Yu-Gi-Oh! Spell / Trap: the official 魔 / 罠 symbols (the ones the user pointed to
  on the Yu-Gi-Oh! Fandom wiki, whose pages and CDN answer 403 to scripts and browsers
  here) downloaded from Konami's card database
  (`…/external/image/parts/attribute/attribute_icon_{spell,trap}.png`) like the other
  attributes; the drawn ones stay as fallback. A downloaded symbol now wins over a shipped
  one (`ensure_symbols` downloads whenever the game folder has none).
- [ ] User: after deploying, check `data/images` has one folder per game; put own
  rarity pictograms in `data/images/<game>/rarity/`.


## Backlog 2026-10-19 (server 0.13.0, Android unchanged 0.8.0)
Branch `2026-10-19-000-lorcana-quest-promo` (on top of 0.12.0's branch). User list:
Lorcana's "Special" rarity mixes Illumineer's Quest cards and promos; Pokémon needs a
symbol for cards without type.

Progress:
- [x] Lorcana (`catalog_version` 2): LorcanaJSON's "Special" split by `_rarity`: sets of
  type "quest" (Q1–Q3) → Quest, a `promoGrouping` → Promo (every Special card is one of
  them: 104 Quest, 215 Promo). Rarities `quest` ("Illumineer's Quest") and `promo`
  replace `special`. Pictograms: the official promo symbol (link given by the user,
  shipped as `rarities/promo.png`; shipped pictograms may now be PNG / WebP), a drawn
  lantern for Quest (the Illumineer's Quest logo is on Fandom, which answers 403 to
  every request from here: the user can drop it in `data/images/lorcana/rarity/quest.*`).
- [x] Pokémon (`catalog_version` 5): color `none` ("No type", drawn: gray disc with ∅,
  Colorless being a type) for Trainers and Energies without type, in TCGdex, Korean and
  Chinese data (`pokemon/types.card_colors`); a Pokémon without type stays without (data
  gap).
- [x] Tests: 173 backend, i18n 402 texts. Live (`zukan_check`): Abu - Cheeky Phantasm
  (Palace Heist 15) Quest, Baymax - Armored Companion (Promos C1) Promo, no Special left.
- [ ] User: Illumineer's Quest logo into `data/images/lorcana/rarity/quest.webp` if wanted.

Release note (2026-10-19): the 0.11.0, 0.12.0 and 0.13.0 images were all built from
a14bbae (main after #11 only: #12 and #13 had been merged into their base branches, then
brought to main by #14 / #15), so their images were deleted and their tags still point at
a14bbae. Server 0.13.1 is the first release with everything (same code as 0.13.0 on
main); Android unchanged 0.8.0.


## Backlog 2026-10-21 (server 0.14.0, Android unchanged 0.8.0)
Branch `2026-10-21-000-security-audit-dashboard-ptcg-removal` (from main after 0.13.1).
User report on 0.13.x + fixes from `docs/security-audit-2026-10-19.md`. Android: no
change (tokens are opaque to it, it already refreshes on 401).

Progress:
- [x] MTU comment shortened (`.env.example`, `docker-compose.yml`): "VPN tunnel".
- [x] Shipped pictures copied to `data/images/default/<game>/rarity|symbols/` on every API
  start (`layout.install_defaults`, `games.base.shipped_folders`): changed files rewritten,
  files no longer shipped removed. Lookup: own / downloaded file in `<game>/...` → copy in
  `default/` → package file. `default/` is skipped by the folder migrations. README.
- [x] Pokémon TCG API removed (`games/pokemon/pokemontcg.py`): Pokémon has no own secondary
  source left (gap sources still fill). Migration `f1c8d3a5b207` deletes its catalog
  checks and field rules and the `images.pokemontcg.io` picture URLs with their cached
  files; `catalog_version` 6 makes the worker resync Pokémon so TCGdex / gap sources refill.
  Live: 1 185 checks and 641 picture URLs removed on the test instance; after the resync
  614 came back from other sources (751 English printings without picture, 724 in 0.13.1).
- [x] Dashboard: value by game back as stat tiles in the top bar; most valuable cards
  (6) on one line (`sm:grid-cols-6`); price movers and data sync each on their own line.
- [x] Collection and Catalog: visible "Sort by" label before the sort list.
- [x] Audit S01: `user.auth_version` (migration `a6e2b9d4c713`); access tokens carry `ver` and
  `sid` (refresh family). `current_user` refuses a token whose version changed or whose
  session is logged out / expired. Password change (own: the browser gets a new session),
  admin reset, disable and `zukan create-admin` reset end every session
  (`security.end_all_sessions`). Pre-0.14.0 access tokens are refused once, clients refresh.
- [x] Audit S02: in-memory sliding windows (`core/ratelimit.py`, one API process): failed
  password sign-ins per account name (10) and per address (50) within 15 min → 429 +
  Retry-After; refresh / SSO requests 60 a minute per address. `TCG_LOGIN_*`,
  `TCG_AUTH_REQUESTS_PER_MINUTE`. Login fields length-limited.
- [x] Audit S03: CSV export puts `'` before text starting with = + - @ (after blanks) or
  tab / CR; import removes it (exact round trip).
- [x] Audit B01: CSV prices must be finite, 0 ≤ price < 10¹⁰, 2 decimals; quantity ≤ 100 000,
  notes ≤ 1000, no NUL (also refused by the item edit API, was a 500), malformed CSV is an
  import error. Found on the way: the sniffed CSV dialect lost doubled quotes, so exported
  notes with `"` could not be imported back; only the delimiter is guessed now.
- [x] Audit D01: npm override `postcss-selector-parser` ^7.1.6 (typography 0.5.20 is the
  latest and pins 6.0.10); prose CSS identical; `npm audit` in CI.
- [x] Hardening: `X-Frame-Options: DENY`, CSP `frame-ancestors 'none'` (added to the SVG
  routes' own policy), `nosniff`, `Referrer-Policy: same-origin` on every answer
  (`core/middleware.SecurityHeaders`); request bodies over `TCG_MAX_REQUEST_BYTES` (6 MB)
  refused with 413 before parsing (`BodyLimit`); forwarded headers only from
  `TCG_FORWARDED_ALLOW_IPS` (default 127.0.0.1, was `*`); card / asset downloads streamed
  and cut at 15 MB (`http.get_limited`).
- [x] Tests: 192 backend. Live (test instance on 0.14.0): password change / admin reset /
  logout end old tokens, 12 bad sign-ins → 10×401 then 429, CSV `NaN` → row error, 7 MB
  upload → 413, headers on `/login`. Browser: dashboard and sort labels.
- Deferred: S04 (bootstrap `admin` / `changeme`) until just before 1.0, by user decision;
  Android cleartext / Keystore tokens; Python lockfile and image digest pinning.
- [ ] User: behind a reverse proxy, set `TCG_FORWARDED_ALLOW_IPS`; drop own pictures in
  `data/images/<game>/...`, not in `default/`.


## Backlog 2026-10-23 (server 0.15.0, Android 0.9.0)
Branch `2026-10-23-000-visual-identity-android-tls` (from main after 0.14.0).
User report on 0.14.0: move the GUI to the new Zukan visual identity (pack "Zukan
Identité visuelle v1.0": owl logo, palette, Nunito / Inter); Android cannot connect to an
FQDN, only error "certificate?" (nginx / NPM on 443 with TLS, 80 → 301; works in Chrome).

Android connection:
- Cause in the app: every `SSLException` became `error_ssl` and the real reason was dropped.
  With the user's setup the likely cause is a proxy sending the leaf without its
  intermediate: Chrome fetches it (AIA), OkHttp refuses.
- [x] `data/Tls.kt`: `SSLException.sslKind()` → HOSTNAME (`SSLPeerUnverifiedException`),
  UNTRUSTED (`CertPathValidatorException` / `CertificateException` in the cause chain),
  PLAIN (TLS sent to a plain HTTP port), OTHER; `sslDetail()` = issuer of the last
  certificate sent (shows the missing intermediate) or the innermost message.
  `userMessage` maps each to its own EN / FR string, detail in brackets.
- [x] `connect()`: `ApiClient.redirectedBaseUrl()` follows a proxy redirect on
  `api/health` (http → https) and keeps the final base URL, so POSTs are not turned into
  GETs by a 301; https → http redirects are ignored (`ServerUrl.redirectedBase`).
- [x] `ServerUrl.normalize`: typed scheme case-insensitive (`HTTPS://x` → `https://x/`).
- [x] Tests (`TlsTest`, `okhttp-tls` test dependency): real local TLS servers — full chain
  works, missing intermediate → UNTRUSTED, other name → HOSTNAME, plain port → PLAIN,
  301 to another base followed. `ServerUrlTest` scheme case + redirect rules.
- [x] README "HTTPS with a reverse proxy": full chain, NPM intermediate field, nginx
  example, `openssl s_client` check, no `:8000` with https.
- [ ] User: install the 0.9.0 APK, connect; the message now names the cause. Most likely
  fix on the proxy: serve `fullchain.pem`.

Visual identity:
- [x] Web: daisyUI themes `zukan` / `zukan-dark` (replace built-in light / dark; stored
  `tcg.theme` values unchanged, `lib/theme.ts` maps them and applies the saved theme before
  the first render so the login page follows it). Radii 12 / 16 px, no depth / noise.
  Gold is a fill (buttons, active menu item); text on cream uses chocolate or green: the
  dashboard total, card page links and catalog tile hover no longer use `text-primary`.
- [x] Web: Nunito 800 headings (unlayered rule, beats `font-semibold`), Inter body; Latin
  woff2 subsets (Inter `opsz` pinned at 14: 132 KB, Nunito 64 KB) + OFL licences in
  `web/src/assets/fonts/`.
- [x] Web: chocolate sidebar with the cream-lettering logo and gold active item, mascot +
  "Zukan" in the mobile navbar, logo on the login page (light / dark variant, `Logo`
  component), mascot on About. Favicons (ico, 16 / 32 / 48), apple-touch-icon,
  `manifest.webmanifest` (192 / 512), `theme-color`; old `favicon.svg` removed.
- [x] Android: `ui/Theme.kt` palette (light `primary` chocolate so text buttons stay
  readable, gold `primaryContainer`; dark `primary` gold), Nunito / Inter variable fonts
  (`res/font/`), shapes 12 / 16 / 20; gold call-to-action buttons (`ctaColors()`); login
  logo (`drawable-nodpi` / `drawable-night-nodpi/zukan_logo.webp`); window background
  cream / night; adaptive launcher icon: gold background, mascot foreground and
  monochrome (themed icons) per density; OFL licences in `assets/licenses/`.
- Domain colours unchanged: rarity gradients, conditions, game colours, price trend.
- [x] Versions: server 0.15.0 (`pyproject.toml`, README, `.env.example` comment), Android
  0.9.0. No new variable.
- [x] Checks: web build, oxlint, i18n; Android `testDebugUnitTest lint assembleDebug`
  (39 unit tests); browser (Vite against the 0.14.0 test API): login, dashboard, catalog,
  card page, light / dark, 390 px width, no console errors, manifest / icons served.

## Backlog 2026-10-23 (server 0.16.0, Android 0.10.0)
Branch `2026-10-23-001-search-finance-cardnexus-pokecardex` (from main after 0.15.0).
User report on 0.15.0 / 0.9.0: card pages need a catalog search to add cards; typing on a
page with a search bar should go to it; a Finance page (whole collection and per game);
CardNexus API as a source (key given for tests only, never committed); Pokémon pictures
and rarity pictograms from Pokécardex (EN FR DE ES JP ZH) and pokemon-card.com, polite
scraping allowed; Android: Mega Pokémon ex not scanned (MEG 22 / 94 / 100, CRI 48); no
confirmation after adding a scanned card (or hidden under the card tray).
Decisions (Q&A): Finance = market value only (no purchase price); card search = typeahead
list; CardNexus = prices + gap source (pictures, missing printings); rarity pictograms per
language.

Scanner:
- Server found these cards on clean text; noisy OCR broke it. `games/pokemon/provider.py`:
  - [x] O / I / l read for 0 / 1 in the number ("O22/132", "1O0/l32"); letter prefixes
    ("TG05") kept.
  - [x] Regulation mark glued to the set code ("IMEG EN" → MEG) or to code and language
    ("ICRIEN 048/122" → CRI, en).
  - [x] "Mega" read as a line of its own joined to the next one.
- [x] `services/identify.py`: number + name similarity ≥ 0.5 scores 0.9 + 0.09 × sim, above
  any name-only match ("M Camerupt ex" + 022 is Mega Camerupt ex, not old M Camerupt-EX).
- [x] Lookup of a card missing from the catalog: `OcrHints.set_external_id` from the stored
  set with the printed code, so TCGdex is asked `/sets/me01`, not `/sets/MEG` (404).
- [x] Android `ScanStabilizer`: the same collector number in two frames counts as the same
  card (holo glare changes the other words), also against the card just sent.
- Checked against the live test catalog: 8 noisy variants of MEG 022 / 094 / 100 and CRI
  048 (EN, FR, split "Mega", glued marks, O for 0) all give the right card first.

Android, add confirmation:
- Cause: the card tray is a `ModalBottomSheet`, a window of its own above the screen's
  snackbar ("Added …", Undo, errors).
- [x] `ScanScreen` gets the app's `SnackbarHostState` and shows a `SnackbarHost` inside the
  tray too (bottom of the sheet).

Web:
- [x] `CatalogSearch` (card page, next to the breadcrumbs): typeahead of 10 cards of the
  card's game (toggle "All games"), picture, set + number, price; ↑ / ↓ / Enter opens,
  Shift+Enter or "+" opens the stock dialog for that card (its versions listed).
- [x] Type to search (`lib/typeToSearch.ts`, in `Layout`): a printable key with no field
  focused and no dialog open goes to the page's search field (`data-type-to-search`:
  Collection, Catalog, card page); "/" only focuses.
- [x] Finance page `/finance` (menu after Catalog): game tabs; value, cards / versions,
  average and median card, priced share; change over 1 / 7 / 30 / 90 / 365 days (amount,
  %, arrow, "no history that far back"); value over time (30 / 90 / 365 d); shares by game,
  card price band, set (top 15), rarity, condition, language, finish (bars + amounts, one
  hue); 10 most valuable cards and their share; movers. Games priced in another currency
  are left out of "All games" and named.
- [x] API `GET /api/collection/finance?game=` (`services/collection.finance`, reuses
  `user_prices`, `value_history`, `unit_price`); test `test_finance`.

CardNexus (`sources/cardnexus.py`, `prices/cardnexus.py`):
- API checked with the key: `GET /v1/feeds/{game}` (bearer, 60 / min) gives presigned
  gzip NDJSON files: catalog (Cardmarket / TCGplayer ids per finish), expansions, prices
  (Cardmarket EUR, TCGplayer USD, CardNexus listings). Checksum = SHA-256 of the
  uncompressed file. Games: mtg, pokemon + pokemon-japan, ygo, sorcery, lorcana, riftbound.
- [x] `Feeds`: one API request per game and run (`RequestBudget`, 50 / min,
  `TCG_CARDNEXUS_DAILY_REQUESTS` 1000), files kept in `<image dir>/cache/cardnexus/`,
  downloaded again only when their checksum changes (400 MB cap).
- [x] Price source `cardnexus` (EUR, lowest listing; link `cardnexus.com/<lang>/explore/…`):
  matched by CardNexus id, else Cardmarket / TCGplayer id; also yields `cardmarket` /
  `tcgplayer` quotes for printings no source priced today; prices over 30 days old skipped.
  Live dry run: Pokémon 35k Cardmarket + 35k TCGplayer + 25k CardNexus quotes, Sorcery,
  Riftbound, Lorcana all priced.
- [x] Gap source (order 15): fills pictures, rarities, artists, TCGplayer / Cardmarket /
  CardNexus ids; adds printings a set lacks (card of that name already stored, set keyed
  on collector numbers, number written like the set's, ≥ 80 % of the set paired — "SV"
  promos vs Supreme Victors otherwise matched wrongly).
- [x] Key `TCG_APITOKEN_PRICES_CARDNEXUS` (skipped without); tests `test_cardnexus.py`
  (respx, no key).

Pokémon pictures and pictograms:
- Pokécardex: page data is encrypted (`__INITIAL_DATA_ENCRYPTED__`) and card scans answer
  403 to scripts (hotlink protection): not used for pictures (no circumvention). Its
  rarity pictograms are plain files of its pages.
- [x] `scripts/install_pokecardex_rarity_icons.py` (ids read from its set pages per zone):
  international pictograms replace Zukan's drawn SVGs (`<code>.png`), Japanese and Chinese
  letter pictograms ("RR", "SAR", "CHR") as `<code>.ja.png` / `<code>.zh.png`; 37 files.
- [x] `rarity_icon_file(game, code, lang)`: `<code>.<lang>`, `<code>.<base lang>`, then
  `<code>` (own folder, then shipped); `RarityOut.icons` {lang: url}, `…/icon?lang=`. Web
  `RarityBadge lang=` (set language, or the copy's), black pictograms inverted on the dark
  theme; Android `RarityBadge(lang =)` tinted with the text colour.
- [x] `games/pokemon/official_jp.py`: pokemon-card.com (official, JSON `resultAPI.php`,
  robots allows) for Japanese printings without a Japanese picture (9 124 of 13 006 on the
  test catalog: every M-era set). Card list kept in `cache/pokemon-card-jp.json` (603
  pages, read once, then only new pages a day), matched by set code (= picture folder) +
  name; same-name cards by the number on their card page (read once). One request a
  second, `TCG_POKEMON_OFFICIAL_JP_DAILY_REQUESTS` 300; `TCG_POKEMON_OFFICIAL_JP`.
  Live run: 388 pictures from the first 20 pages.
- [ ] User: after the next catalog sync, check M-era Japanese printings get pictures over
  a few days (first fill of the list takes ~3 days at 300 requests).

- [x] Versions: server 0.16.0 (`pyproject.toml`, README, `.env.example` comment), Android
  0.10.0. New variables: `TCG_APITOKEN_PRICES_CARDNEXUS`, `TCG_CARDNEXUS_DAILY_REQUESTS`,
  `TCG_POKEMON_OFFICIAL_JP`, `TCG_POKEMON_OFFICIAL_JP_DAILY_REQUESTS`.
- [x] Checks: backend 202 tests (10 new), ruff; web build, oxlint, i18n (428 texts);
  Android `testDebugUnitTest compileDebugKotlin lintDebug`; browser (this branch on :8100
  against the test database): type-to-search on a card page, typeahead, Shift+Enter →
  stock dialog → added, Finance page (light, dark, 390 px, no overflow), Japanese "UR"
  pictogram on a M1L printing in dark mode, no console errors. Key not in the tree.
- [ ] User: put the CardNexus key in `.env` (`TCG_APITOKEN_PRICES_CARDNEXUS`), install the
  0.10.0 APK, scan MEG 22 / 94 / 100, CRI 48, add one: "Added …" shows on the tray.


## Regional sub-games (server 0.17.0, Android unchanged 0.10.0)
Branch `2026-10-23-002-regional-sub-games`. User report (server 0.15.0 / app 0.9.0): one
Pokémon and one Yu-Gi-Oh! game mixing Western and Asian products confused users. Split by
publisher and market, separate in catalog and collection:
- `pokemon` Pokémon TCG (TPCi): en, fr, de, it, es, pt
- `pokemon-asia` Pokémon TCG Asia (TPC Japan): ja, ko, zh-hant, th, id
- `pokemon-china` Pokémon TCG China (TPC China): zh-hans
- `yugioh` Yu-Gi-Oh! TCG: en, fr, de, it, es, pt
- `yugioh-ocg` Yu-Gi-Oh! OCG: ja, ko, zh-hans, zh-hant, en (Asian English, "-AE" codes)

GUI (five mockups shown, user chose option 2, 2026-10-23): game tabs unchanged per family,
a market control under the Pokémon / Yu-Gi-Oh! tab (International | Asia | China, TCG |
OCG), names only (no language codes, no flags: user request).

- [x] Providers: one game id each (entry points), shared code. `PokemonProvider(region)`
  (`REGIONS`), `games/pokemon/shared.py` memoizes the international set ids (Asian sets
  reusing one keep `asia:<id>`) and English card keys; China = mainland dataset only,
  never merged into Japanese sets; `official_jp` on the Asia game. `YugiohProvider(region)`:
  `build_tcg` (European languages only, `_Placer` gone) and `build_ocg` (every Asian and
  "-AE" printing in the set of its prefix, id `<code>~<rarity>`); `games/yugioh/shared.py`
  downloads YGOPRODeck cards and YGOJSON once for both (1 h); Konami feeds the OCG game,
  one daily budget. "(TCG)"/"(OCG)" set name suffixes dropped. `catalog_version` pokemon 7,
  yugioh 3.
- [x] Prices: Asia keeps Cardmarket + TCGplayer from TCGdex (Japanese cards have Cardmarket
  prices there) and CardNexus "pokemon-japan"; China and OCG have none.
- [x] Scan: `parse_ocr.recognized` per market (Pokémon: "…C" China set codes, writing;
  Yu-Gi-Oh!: printed region), so `other_game` points to the right sibling. Thai script
  detected. Search shortcuts: pkmasia/pkmjp, pkmcn, ocg/ygocg.
- [x] Migration `b3d5e7f9a124` (`services/split.py`, no download): Asian / Chinese sets move
  to their game with their printings (ids kept: copies, prices, history, manual prices
  stay); cards follow (copied when printed in both); languages of another market on a
  printing (zh-hans on Japanese printings, ko/zh on YGO TCG printings) become a printing
  of the other game with their copies; pictures move; discrepancies, gap checks, field
  rules, `catalog_games` follow. Not reversible. Safety net `catalog.adopt_orphans`:
  after a sync, owned printings not seen move to the seen printing of the same set code,
  number (and rarity for Yu-Gi-Oh!).
- [x] API: `GameOut.group`, `group_name`, `region`, `region_label`. Symbols and rarity
  pictures per group folder (`picture_game`). Worker: `TCG_WORKER_GAMES` "pokemon" alone
  means the family. CSV import: an old `pokemon` / `yugioh` row found in a sibling game.
- [x] Settings: `TCG_POKEMON_ASIA_LANGUAGES`, `TCG_YUGIOH_OCG_LANGUAGES` (fallback: Asian
  languages of the old single lists).
- [x] Web: `GameTabs` groups + market `join` (last market remembered per family), Settings
  games grouped, Import/Export lists game column values. Android: no change (games list
  from the server, new fields ignored).
- [x] Versions: server 0.17.0, Android unchanged.
- [x] Checks: backend 209 tests, ruff; web build, oxlint, i18n; migration on a copy of the
  test database (2 min 38 s, 1 707 sets moved, 15 131 printings split, owned copies equal
  before/after, no empty printing left), then real YGOPRODeck / YGOJSON syncs of both
  Yu-Gi-Oh! games on it: every TCG printing seen again (ids predicted right), OCG unseen
  only the Konami ones (Konami off for the test); browser on :8010 against that copy
  (Catalog, Collection, Settings, 390 px, no overflow).
- [ ] User: after upgrading, let the worker sync the new games (or run their catalog jobs);
  check Collection under each market.

## Pokémon Asia official sources (server 0.18.0, Android unchanged 0.10.0)
Branch `2026-10-24-000-pokemon-asia-sources-flags-i18n` (from main after 0.17.0). User report
(server 0.17.0 / app 0.9.0): CardNexus and Cardmarket prices for Pokémon China and the
other Asian languages; long Finance lists; Korean cards filling the first "All games"
catalog page; Thai flag missing; official Asian card searches as sources; translated
names "()" for every Asian language; disambiguation flags only on language-exclusive
sets; collection pictures in the copy's language; German and Spanish interface; a better
card placeholder (user chose the "card back frame" mockup, 2026-10-24).

- [x] Prices: CardNexus has no Pokémon China, Korean, Thai or Indonesian game (checked
  with the user's key, test only: `/v1/games`, `feeds/pokemon-china` empty,
  `pokemon-japan` = 33.6k cards all `ja`). Cardmarket's price guide is per product, not
  per language: Asian-language printings share their product's price. New: Cardmarket
  price source `fetch` for providers with `cardmarket_guide` (Pokémon, Pokémon Asia:
  game 6) prices printings with a Cardmarket id TCGdex left unpriced
  (`cardmarket_suffixes`, shared with TCGdex prices). China: no source.
- [x] Sources (`games/pokemon/official_asia.py`): asia.pokemon-card.com (th, id, tw →
  zh-hant: product list, 20-card list pages, card pages with name, number, Pokédex number,
  HP, type, illustrator) and pokemoncard.co.kr (`/v2/ajax2_dev2` list, 30 a page, needs
  `X-Requested-With`; picture path holds the Japanese code and number, so listed cards
  join before their page is read; card pages give the name). One request a second,
  `TCG_POKEMON_OFFICIAL_ASIA_DAILY_REQUESTS` (500) a day per language, cache
  `<image dir>/cache/pokemon-official-<lang>.json` (product lists again after 14 days;
  each product's cards read right after its list). Read in the Asia game's catalog sync
  after TCGdex and the datasets, through `join_asian_set`: zh-hant and ko join the
  Japanese printing of the same code and number (language, name, picture, so the card
  keeps its English translation); th and id never join a set of another language with
  their code (own numbering) but share one set (`sea:<code>` when a Japanese set has the
  code). English names: Pokédex number + species names (Thai: species, known form words
  and suffixes only; Indonesian prints English species names). `catalog_version` 8.
- [x] Flags: `SetOut.exclusive_lang` = the one language of a regional set's printings
  (none for international sets or sets printed in several languages); card page printing
  rows and the set filter use it. Thai and Indonesian flags added (web).
- [x] Finance: By set / By rarity no longer cut at 15; every breakdown shows 10 rows a page
  with the shared `Pagination` (bars keep the whole list's scale).
- [x] Collection pictures: in the copy's language, else the game's `image_fallback`
  (international games English, Pokémon Asia and Yu-Gi-Oh! OCG Japanese), else the
  card's usual picture; Pokémon China: placeholder.
- [x] Placeholder: `CardPlaceholder`, card back in the game family's color, Zukan mark,
  name, set · number, "No picture" (text hidden on small thumbnails, right-aligned
  clear of the quantity badge).
- [x] Interface: German and Spanish (`locales/de.json`, `es.json`, 447 texts each), API
  `UiLanguage` en/fr/de/es.
- [ ] Later (user): "All games" catalog order (raw `Card.name` sort above 5 000 rows,
  Hangul before Latin in `en_US.utf8`).
- [ ] Found, not done: CardNexus has a `ygo-ocg` game (37k cards, Cardmarket ids) that
  could price Yu-Gi-Oh! OCG (needs set code `LOCR-JP` ↔ `LOCR`, number `LOCR-JP023` ↔
  `LOCR-023` mapping); Android flags lack Thai and Indonesian too (`ui/Badges.kt`).
- [x] Versions: server 0.18.0, Android unchanged.
- [x] Checks: backend 221 tests, ruff; web tsc, oxlint, i18n, build, gen:api; live crawl
  (40 requests per language: zh-hant M6a, th/id MA6, ko 1 200 cards listed); browser on
  :8018 against a copy of the test database (Finance pages, Korean / China copies with
  the placeholder, German interface, 390 px no overflow).
- [ ] User: after upgrading, the worker re-syncs Pokémon Asia (catalog version 8); the
  official searches take a few days to fill (about 500 requests a day per language).

## Asian card names translated (server 0.18.1, Android unchanged 0.10.0)
Branch `2026-10-25-000-pokemon-korean-names` (from main after 0.18.0). User report
(server 0.18.0 / app 0.9.0): many Pokémon Korean cards still untranslated; names should
read "Korean (interface language)". `pick_name` already shows that, but Asian cards only
had Latin names from species names: Trainers, Energies and Pokémon named with other words
("로켓단의 뮤츠 ex", "찬란한 개굴닌자", "오거폰 벽록의 가면 ex") had none, and Korean printings
joined to a Japanese printing took the Japanese card's (untranslated) names. Measured on
type-null/PTCG-database `data_ko` (20 800 cards): 72.7% translated before. User chose a
Bulbapedia-built table for Trainers and real interface-language names from TCGdex
(fingerprint matching by illustrator + effect numbers was tried: ~25% wrong, rejected).

- [x] `card_names.json` (`games/pokemon/`, ja 1 217 / ko 1 122 / zh-hant 720 names, only
  names species cannot translate), regenerated by `scripts/pokemon_card_names.py` (run
  from `backend/` with `uv run python ../scripts/pokemon_card_names.py`, ~200 requests at
  one a second; `DEBUG=<n>` lists ambiguous names). Sources, by vote (a name kept when one
  English name has ≥ 80% of its printings):
  - Bulbapedia (MediaWiki API, CC BY-NC-SA; official English names): Japanese expansion
    list → set pages (`Setlist/header|entry`, older `nmheader|nmentry`; pages of sets
    merged into an English set hold one list per set, paired sets share a row/page), joined
    to the dataset's `print_key` (`asia:<code>-<n>`). A set list is used for a language
    when ≥ 90% of its species-translatable names agree (merged English numberings out).
  - Korean / Traditional Chinese printings take the English name of the Japanese printing
    of the same code and number when their signature matches (illustrators, HP, Pokédex
    number, numbers of the rules text without "1", Trainers: text length within ×1.35 of
    the language's usual proportion). Korean sets with codes of their own (bw1b, sm7...)
    are aligned to the Japanese set whose Pokémon match; Korean Trainers ordered their own
    way pair with the one Japanese Trainer of the set with the same signature.
  - Dataset `card_key` (Pokémon fingerprint shared with `data_en`) when it names one
    English card; PokeAPI item names for Item cards left ("きずぐすり" = Potion, kana folded).
  - English spellings merged (case, "Nidoran Female" = "Nidoran♀"); Basic Energies by type
    word in `species.basic_energy` ("기본 불꽃 에너지" → "Fire Energy", the TCGdex name).
- [x] `species.card_translations`: species names for Pokémon, else the table (ja, ko,
  zh-hant, any category). Used by TCGdex `parse_card`, Korean dataset `korean_card`,
  official `to_card` (ko / zh-hant). Korean / Chinese printings joining a Japanese printing
  pass their translations to the card (`join_asian_set`).
- [x] Interface language: `shared.International.latin_names` from TCGdex `/{fr,de,it,es,pt}/cards`
  listings (same card id as `/en/cards`, cached 6 h with the rest); `translate_latin`
  adds them to every Asian / China batch card with an English name ("보스의 지령 (Ordres du
  Boss)" in French; English when the card never had an international print).
  Asian Trainers with an English name now join the English card key (`join_english`):
  printings move to that card on resync, owned copies follow their printing.
- [x] `catalog_version` 9 (Pokémon Asia and China resync).
- [x] Coverage: `data_ko` 72.7% → 94.3% translated (Pokémon 99%, Trainers 78%, Energies
  82%); TCGdex Japanese SV2a, SV4a, SV8a, M2, S12a, SM12a, SV9 (1 499 cards) 99.5%; 97% of
  the Korean table names reach a French name. Left: Supporters of old Korean sets, a few
  special Energies, ties between neighbouring cards of one illustrator.
- [x] Versions: server 0.18.1, Android unchanged (no Android report). `.env.example`:
  user agent example 0.18.1, no new variable.
- [x] Checks: backend 229 tests (8 new in `test_pokemon_names.py`), ruff; live TCGdex
  listings (4 221 English cards with international names).
- [ ] User: after upgrading, the worker re-syncs Pokémon Asia and China (catalog version 9).
- [ ] Later: rerun `scripts/pokemon_card_names.py` after new Japanese / Korean sets.

## Price trends and All games sort (server 0.18.2, Android unchanged 0.10.0)
Branch `2026-10-26-000-trends-catalog-sort` (from main after 0.18.1). User report (server
0.18.0 / app 0.9.0): collection trend arrows and the finance "1 day" change always "=";
catalog "All games" sorted by raw `Card.name` above `SORT_BY_SHOWN_NAME_MAX` (5 000), so
untranslated Korean cards (Hangul sorts before Latin in en_US.utf8) filled the first pages.

- [x] Trends: `price_trends` and `finance` compared with calendar `today` (UTC). Prices
  sync once every 24 h at a drifting hour (local test server: Pokémon ~13:55 UTC,
  Yu-Gi-Oh ~19:30 UTC); until a game's sync of the day, its latest price is yesterday's
  and "1 day ago" was that same snapshot: 24 h arrow missing, finance 1 day "=",
  movers d1 empty. Reproduced on the local 0.18.1 server (1 day: 1.84 → 1.84).
  - `collection.past_prices`: each (printing, finish) compared with its price `days`
    before its own latest price date (`user_prices(on=…)` per distinct latest date).
    Used by `price_trends`, so collection arrows and movers.
  - `finance`: changes counted from the latest price day of the holdings (capped at
    today); history fetched from that day minus 365 days, chart still the last 366 days.
- [x] All games sort: `Card.sort_name` (migration `c4e6f8a0b235`, backfilled): the card's
  name in a Latin-script language (`scripts.NON_LATIN` excluded), `LANG_ORDER` first
  (English), card-wide before per-printing names; NULL for cards known only by non-Latin
  names. `names.update_sort_names` keeps it current: `CatalogWriter` (sync, refresh,
  lookup, cross-check) for the cards of each batch, game-wide after `fill_translations`,
  and the cross-check name override. `search_cards` above 5 000 results orders by
  `sort_name NULLS LAST` (both directions), `name`, `id`; indexes `ix_card_sort_name`
  and `ix_card_sort_name_desc`. Local catalog copy (82 194 cards, 3 004 without a Latin
  name): backfill 5.5 s, first page 0.5 ms ascending, 0.9 ms descending.
- [x] Versions: server 0.18.2, Android unchanged (no Android report). `.env.example`:
  user agent example 0.18.2, no new variable.
- [x] Checks: backend 231 tests (2 new: trends before today's prices, Latin sort), ruff,
  Alembic upgrade / `alembic check` / downgrade on an empty database.
- [ ] User: check the 24 h arrows and finance 1 day after upgrading; if they still stay
  "=" late in the UTC day (after every game's price sync), report it: the cause found only
  explains the hours before each game's daily sync.

## Report 2026-10-27 (server 0.19.0, Android 0.11.0)
Branch `2026-10-27-000-sso-schedule-app-update` (from main after 0.18.2). User report on
server 0.18.2 / app 0.10.0: sync at set times (cron-like), download the latest APK from
the web UI, SSO-only login straight to the provider, OIDC email missing in user and admin
settings, no "Single sign-on" card for users, password and email changed at the IdP;
Android: auto-update, "Log in" instead of "Sign in with <provider>".
Decisions (Q&A): schedule edited on the admin Data sync page and stored in the database,
with a visual editor (no cron syntax: too technical); the app asks before downloading an
update (Android always asks before installing an app installed outside a store); local
and SSO accounts are separate, never mixed.

- [x] Sync schedule: `app_setting` table (migration `d7a9c1e3f546`), key `sync_schedule`
  = time zone + one `ScheduleRule` per job kind: every N hours since the last run
  (default, from `TCG_*_INTERVAL_HOURS`), or at set times every day / on chosen weekdays
  / on one day of the month (zoneinfo, DST-safe, several times a day allowed). Set times
  passed before the schedule was saved are not caught up. Worker loads it once per tick,
  tick 300 s → 60 s. Admin API `GET/PUT/DELETE /api/admin/sync-schedule`,
  `POST /api/admin/sync-schedule/preview` (next 3 times). New env
  `TCG_SCHEDULE_TIMEZONE` (default UTC).
- [x] Web "Automatic updates" card on Data sync (`admin/ScheduleEditor.tsx`): frequency
  select, hour presets, time pickers (+ add a time), weekday toggles, day of month,
  searchable time zone with "use mine", live "Next: …" preview, Save / Cancel / Back to
  defaults. Hard-coded schedule sentence removed.
- [x] Android APK download: `services/app_release.py` lists GitHub releases of
  `TCG_ANDROID_RELEASE_REPO` (default `FoxOps/zukan`, empty: off), newest
  `android-vX.Y.Z` non-prerelease with a `zukan-*.apk` asset (server releases share the
  repo), cached 1 h (failures 5 min); `GET /api/app/android` (signed-in users). Web:
  sidebar "Android app X.Y.Z" link, About page card (size, date, release notes).
- [x] SSO-only auto-redirect: login page goes to the single provider when local login is
  off, not after `?error=` nor after logout without an IdP logout endpoint
  (`/login?logged_out=1`, avoids signing straight back in). Button reads "Log in".
  Found while testing: an unreachable IdP gave a 500 (httpx errors not mapped) → now a
  login error ("SSO provider unreachable").
- [x] OIDC email bug: `User.email` was only set on auto-create; an email with
  `email_verified=false` (Keycloak admin-created users) was dropped; userinfo was not
  read when only the email was missing. Now every SSO login copies the IdP email to the
  account (display/contact only, never used for matching), userinfo fetched when email
  is missing, migration backfills empty emails from the latest identity. `UserOut.sso`
  → admin list shows an SSO badge.
- [x] Local and SSO accounts separate: link (`?link=true`) and unlink
  (`DELETE /api/auth/identities/{id}`) removed; SSO accounts never get a Zukan password
  (self-service and admin "Set password" refused, 409); "Single sign-on" card removed.
- [x] Password and email at the IdP: `TCG_OIDC_<NAME>_ACCOUNT_URL` (guessed for Keycloak
  `<issuer>/account` and Authentik `/if/user/#/settings`), in `/api/auth/providers` and
  `MeOut.sso_account`. Settings for SSO users: read-only email, "Password and email" card
  with "Manage my account at <provider>"; `POST /api/auth/email` and admin "Set email"
  refused for SSO users.
- [x] Android auto-update: `UpdateViewModel` checks `GET /api/app/android` once a day
  after sign-in and from Settings ("Check for updates"); dialog "Zukan X available (you
  have Y). Download it now (size)?" Download / Later / Skip this version; download only
  after the user accepts (own OkHttp client: no token sent to GitHub), progress + cancel,
  SHA-256 checked against GitHub's asset digest; then FileProvider + system installer
  (`REQUEST_INSTALL_PACKAGES`, opens "Install unknown apps" when not allowed yet). Dev
  builds (`fr.zukan.app.dev`) don't check (a release APK cannot update them).
- [x] Android login label: one SSO provider without local form → "Log in"; with the local
  form → "Log in with SSO"; several providers keep their names.
- [x] Versions: server 0.19.0, Android 0.11.0. `.env.example`: `TCG_OIDC_HOME_ACCOUNT_URL`,
  `TCG_SCHEDULE_TIMEZONE`, `TCG_ANDROID_RELEASE_REPO`, user agent 0.19.0, local/SSO
  separation and schedule notes. `docs/sso.md`, README updated.
- [x] Checks: backend tests (new `test_schedule.py`, `test_app_release.py`, SSO email /
  separation / unreachable IdP in `test_oidc.py`), ruff, Alembic upgrade / check /
  downgrade on an empty database + backfill on sample rows; web tsc, check:i18n, oxlint,
  vite build, gen:api; browser: schedule editor (weekly Mon + Sat 03:00 / 12:00 →
  correct next times in Europe/Paris, saved, reloaded), SSO-only redirect and error path;
  Android 45 unit tests (new `UpdatesTest`), lint debug + release, debug build.
- [ ] User: local accounts linked to SSO before 0.19.0 now count as SSO accounts (email
  from the IdP, settings link to it); they keep their old local password for local login.
- [ ] User: Authelia / Zitadel / others: set `TCG_OIDC_<NAME>_ACCOUNT_URL` to show the
  account button.

## Report 2026-10-27 #2 (server 0.20.0, Android unchanged 0.11.0)
Report against server 0.19.0 / app 0.11.0. Branch `2026-10-27-001-sso-roles-maintenance-settings`.
- [x] SSO role lock: when the provider sets `TCG_OIDC_<NAME>_ADMIN_GROUPS`, the role is
  synced at every SSO login, so the admin console can no longer change it.
  `UserOut.role_managed_by_sso`; `PATCH /api/users/{id}` with a different role → 409
  "This user's role is managed by single sign-on"; role select disabled with tooltip.
  Providers without admin groups: Zukan admins still set roles (else no SSO user could
  become admin).
- [x] Local login off (`TCG_LOCAL_LOGIN_ENABLED=false`): `POST /api/users` → 403 "Local
  accounts are disabled"; Users page keeps the "New user" card greyed out (disabled
  fieldset) with an info alert.
- [x] Manual runs in the worker: Data sync "Run" and catalog reset now queue the run
  (`JobStatus.queued`, partial unique index `uq_sync_run_queued`, migration
  `e2f4a6b8c013`) instead of running it in the API process (FastAPI BackgroundTasks).
  The worker checks the queue every 3 s next to its schedule loop (`run_queued`, one task
  per run), takes over a running auto run of the same job, skips scheduled runs that have
  a queued manual one. A queued run not picked up in 5 min is failed ("is the worker
  running?"). Jobs page: "queued" badge, polls while queued.
- [x] Catalog refresh slowdown, measured (copy of the live DB: MTG 109 505 printings,
  Pokémon 59 733; API + worker from this branch on a desktop machine; probe every ~2 s):

  | endpoint | idle p50 / p95 | during MTG catalog refresh (worker) p50 / p95 / max |
  |---|---|---|
  | `/api/health` | 2 / 3 ms | 2 / 9 / 47 ms |
  | collection list | 10 / 14 ms | 11 / 24 / 51 ms |
  | card search `q=dragon` | 62 / 75 ms | 234 / 603 / 3762 ms |
  | catalog browse (page 40, by name) | 101 / 153 ms | 518 / 1358 / 4026 ms |

  The API process itself stays responsive (health, collection); catalog queries slow
  4-5x (database contention on the card tables being rewritten). Smaller servers will see
  more. Before this version a manual run also ran inside the API process (its CPU-bound
  parsing blocked the API: in the worker it delayed the queue loop by ~30 s while the
  Sorcery sync parsed).
- [x] Maintenance mode (`app/services/load.py`): the API samples every 2 s (event loop
  delay + database round trip, and the median time of the API requests answered since
  the last sample). Median of the last 10 samples over `TCG_MAINTENANCE_LATENCY_MS`
  (default 500) while a catalog job runs → maintenance; leaves after 15 fast samples in a
  row or when no catalog job runs. `/api/health` → `maintenance: {since, game_id}`;
  non-admin API calls → 503 + Retry-After (auth routes stay open); web: users get a
  maintenance page (health polled every 15 s, 503 → health refetch, no error toasts,
  queries reloaded after), admins a warning banner linking to Data sync. Off with
  `TCG_MAINTENANCE_ENABLED=false`. Checked live: limit 300 ms during the MTG refresh →
  maintenance started (median 330 ms), user page + admin banner, ended by itself.
- [x] Settings page width: no `max-w-2xl`; three equal-height cards in one row (xl):
  Account (name, email, role + password form or SSO account link), Preferences
  (language, price sources, main source), Games shown in the catalog. lg: two cards, games
  full width in two columns below; phones: stacked. (A first try with separate account /
  password cards and a three-column Preferences card looked unbalanced: reworked.)
- [x] Versions: server 0.20.0, Android unchanged 0.11.0 (no Android report).
  `.env.example`: `TCG_MAINTENANCE_ENABLED`, `TCG_MAINTENANCE_LATENCY_MS`, local login
  note, user agent 0.20.0. `docs/sso.md`: role lock, no local accounts with local login
  off.
- [x] Checks: backend 250 tests (new `test_maintenance.py`; queue, takeover, stale queue,
  worker skip in `test_catalog.py`; role lock and local-off creation in `test_oidc.py`),
  ruff, Alembic upgrade / check / downgrade / upgrade; web tsc, check:i18n, oxlint, vite
  build, gen:api; browser: maintenance page (user), banner (admin), Settings at 1440 and
  390 px, Users page with local login off.
- [ ] User: tune `TCG_MAINTENANCE_LATENCY_MS` to the server (500 ms = catalog pages
  taking ~5x their idle time on a fast machine).

## Report 2026-10-27 #3 (server 0.20.1, Android unchanged 0.11.0)
Report against server 0.20.0 / app 0.11.0. Branch `2026-10-27-002-sso-edit-profile-button`.
- [x] Settings, SSO accounts: no more "Password and email" section ("You sign in with
  <provider>…", "Manage my account at <provider>"): users don't know what an SSO provider
  is. The account card shows only an "Edit my profile" button to the provider's account
  page (`sso_account.account_url`); nothing when no account page is known. Applies to
  every SSO account (local login on or off: SSO accounts never have a Zukan password).
  Local accounts unchanged. Old strings removed from fr / de / es.
- [x] Versions: server 0.20.1 (UI fix), Android unchanged 0.11.0 (no Android report).
  `.env.example`: user agent 0.20.1, `ACCOUNT_URL` comment names the button; no new
  variables. `docs/sso.md` wording.
- [x] Checks: web tsc, check:i18n, oxlint, vite build; backend tests + ruff; browser:
  Settings as SSO user (button only) and local user (password form).

## Report 2026-10-29 (server unchanged 0.20.1, Android 0.12.0)
Report against server 0.20.1 / app 0.11.0. Branch `2026-10-29-000-android-new-ui-health-fix`.
- [x] Bug, settings server version "?": not the version format ("0.1.2" vs "0.1"). Since
  server 0.20.0 `/api/health` returns `maintenance: null | {since, game_id}`; the app decoded
  the answer as `Map<String, String>`, so decoding failed and the version fell back to "?".
  The same call runs when connecting to a server (not caught there): app 0.11.0 could not
  connect to a 0.20+ server from the login screen. Now `HealthOut` (`status`, `version`,
  `maintenance`) in `data/Models.kt`; `HealthTest` covers the old shape, `null` and an object.
- [x] New UI/UX from the maquettes (`Zukan GUI/Android GUI`, light + dark, theme-map.json):
  - Theme: card / sheet / nav surface paper (light) and chocolate (dark) via
    `surfaceContainerLow`.
  - Assets: design line icons as VectorDrawables (`res/drawable/ic_*.xml`), mascot
    `drawable-nodpi/zukan_mascot.webp`, search empty-state illustration.
  - `ui/Components.kt`: screen header with mascot, pill search field + filter button (dot when
    filters apply), gold / outlined pill chips, game chips with "…" past two games, section
    labels, settings groups and rows, picker rows, choice rows, quantity stepper, gold button,
    bottom sheet with reset / apply footer, message card. 48 dp touch targets.
  - Navigation bar: four destinations kept, design icons, gold pill on the current tab.
  - Collection: gold value card (per currency, main price source, copies), search + filter
    button, game chips, title + sort shortcut, item cards (condition tag, language · finish,
    rarity, trends, stepper, price or "—"). Filter sheet: game, language, condition (with
    Cardmarket name), sort; applied together. Loading, empty and error (retry) states.
  - Search: header, empty state card + "Scan a card" (opens Scan) + how it works; result
    cards; filter sheet (game, set, colors, language); no-result and error states.
  - Settings: profile card, groups Scan and add (text recognition, after add, default
    values), Prices and markets (sources, main source), App and account (sheet: app and
    server versions, update check, change server, log out); footer "Zukan · version".
  - Login, Scan, card panel, dialogs: not in the maquettes, only the new theme and nav.
  - Strings EN + FR; `app_version`, `signed_in_as`, `collection_value` removed.
- [x] Versions: Android 0.12.0 (new UI), server unchanged 0.20.1. `.env.example`: no new
  variables.
- [x] Checks: `./gradlew testDebugUnitTest lint assembleDebug` (48 unit tests, lint clean
  apart from the existing dependency / SDK warnings); emulator against the local test service
  (0.18.1 image): connect + log in, Collection, filter sheet, Search (intro + results),
  Settings, App sheet with server version, dark mode, font scale 1.3.
- [ ] User: check the App sheet against a 0.20+ server (local test service runs 0.18.1).

## Report 2026-10-29 #2 (server 0.20.2, Android 0.13.0)
Report against server 0.20.1 / app 0.12.0. Branch `2026-10-29-001-project-files-codeql-scanner-ui`.
- [x] Project files: README from `Zukan DOC/read-me/README.md` (+ License section; web and
  Android both EN/FR/DE/ES). LICENSE (CeCILL 2.1), CONTRIBUTING.md, SECURITY.md,
  CODE_OF_CONDUCT.md (noreply contact replaced by a `<CONTACT ADDRESS>` placeholder + GitHub
  report-abuse link), `.github/ISSUE_TEMPLATE/` (bug report, feature request, `config.yml` with
  wiki + private security report links), `.github/pull_request_template.md`.
- [x] Documentation moved to the GitHub wiki: `docs/` removed; `.env.example` links point to
  the wiki (Single-sign-on, Supported-games-and-sources). `deploy/keycloak` (dev realm only)
  and the `sso-dev` Keycloak service of `docker-compose-dev.yml` removed: test SSO against your
  own IdP. Older entries below still name `docs/*.md` / `deploy/keycloak` as history.
- [x] GitHub Pages: new site (`Zukan GUI/WEB PUB GUI`) committed to `gh-pages` (`f4df406`), aligned
  with the new README in EN/FR/DE/ES: CardNexus prices, web + Android languages, Android 8.0+,
  "Install Zukan" to wiki Docker-installation (README quick start gone), documentation link,
  CONTRIBUTING and LICENSE links, own prices in the collection feature.
- [x] CodeQL (5 open alerts, default setup):
  - py/url-redirection (`api/auth.py` SSO callback): `_safe_next` drops backslashes and refuses
    any scheme or host (`urlparse`); applied when storing `next` and again at the redirect.
  - py/cookie-injection (`api/auth.py`): `tcg_sso_provider` cookie holds the configured
    provider name, not the URL segment.
  - py/path-injection (`api/games.py` color / rarity icons, `services/layout.py`): game,
    color, rarity and `lang` resolved from the registry before building paths (unknown `lang`
    gets the plain pictogram); `own_picture` refuses codes with `/`, `\\`, `..` and resolved
    paths (links included) outside their folder.
  - Tests: open-redirect variants, provider cookie, unknown `lang`, `own_picture` escapes.
- [x] Android, Collection is the main screen: first tab and start tab; back from another tab
  returns to it; the camera is only asked for on the Scan tab.
- [x] Android scanner in the 0.12.0 design, for less technical users: paper header (title,
  torch when the phone has one, game pills + "…" sheet), card-shaped frame over a dimmed
  camera (gold, pulsing while looking up, green on result, red on failure), one status card
  with icon, plain title + what to do, a single gold button (Try again / Switch to <game>) and
  "Search by name instead". Camera permission: message card with mascot and why (only the
  read text leaves the phone); "Open settings" once refused for good; re-checked on resume.
  Result sheet: "Card found" header, pills for candidates / finish / language (flag + name),
  grading tags 48 dp, quantity stepper, gold "Add to my collection", "Remove from my
  collection" (only when owned), "Scan next card".
- [x] Android i18n: German and Spanish added (`values-de`, `values-es`, every string, wording
  from the web locales); `localeFilters` en/fr/de/es; tab labels on one line (ellipsis) on big
  fonts. Unused `add`, `remove`, `switch_game` strings removed.
- [x] Versions: server 0.20.2 (security fixes), Android 0.13.0 (home screen, scanner,
  languages). `.env.example`: user agent 0.20.2, wiki links; no new variables.
- [x] Checks: backend 251 tests + ruff (fresh venv: the shared one had stale game entry
  points); `./gradlew testDebugUnitTest lint assembleDebug` (48 tests, lint: only the existing
  dependency / SDK warnings); emulator against the local test service: opens on Collection,
  permission card, refusal then Open settings, scanner after granting, back to Collection,
  German + dark + font scale 1.3. Pages: Playwright in 4 languages, phone width, no console
  errors.
- [x] Fix (branch `2026-10-29-002-regen-api-schema`): Docker prod failed in `checks / Full
  tests`, "src/api/schema.d.ts is out of date": the rarity icon docstring (OpenAPI description)
  changed without `npm run gen:api`. Schema regenerated; no code change, server stays 0.20.2
  (its image was never published).
- [ ] User: replace `<CONTACT ADDRESS>` in CODE_OF_CONDUCT.md (forwarding alias such as
  SimpleLogin / addy.io / Proton / Firefox Relay, or own-domain forwarding).
- [ ] User: enable Private vulnerability reporting (Settings → Code security) for SECURITY.md.
- [ ] User: check CodeQL closes the 5 alerts after merge; real-phone scan (failure states,
  torch) not testable on the emulator camera.

## Report 2026-10-30 (server 0.21.0, Android 0.14.0)
Report against server 0.20.2 / app 0.13.0. Branch `2026-10-30-000-resources-android-parity-scan-fixes`.
- [x] CodeQL: advanced setup `.github/workflows/codeql.yml` (actions, javascript-typescript,
  python, java-kotlin built with `compileDebugKotlin`): pull requests to main + weekly scan of
  main on Mondays (closes fixed alerts, PR baseline), none on merge; manual run possible.
- [x] Scanner (server):
  - The weakness "x2" line (bottom quarter, above the code line) was read as the set code and
    hid the real one ("TWM FR", "151C", "SV6a"): `x2` never a code, and a more telling code form
    ("CODE LANG", "CODE number") wins over a lone code whatever the line order. Cause of TWM 106
    FR wrong language / set, 151C seen as Taiwan (a set code + Chinese meant Asia), part of ASR,
    SV6a.
  - Simplified / Traditional by majority of script-specific characters (`ocr.chinese_script`),
    not "one character changes"; China codes case-insensitive ("151c" → "151C").
  - Asian codes with the regulation mark glued ("HSV6a", "JM6a": identify retries without it) or
    glued to the number ("SV6a041/064").
  - Collector number searched in every line when the bottom quarter has none (background text
    stretches the text box); printed count kept (`OcrHints.printed_total`): numbered printings
    of sets too small for it ("063/189") score lower.
  - Language from "PV"/"KP" in any case, then weakness / resistance / retreat words (fr, de, it,
    es, pt, en) for cards without a printed language code (Sword & Shield).
  - `TCG_SCAN_DEBUG_LOG=true`: text received from the app and what was read / found, logged.
  - Replay of simulated readings against the local catalog (read only): ASR 063, JTG 032,
    SSP 187 (not ASC 200), TWM 106 FR, SV6a 041 (with "HSV6a" and "SV6a041/064"), M6a 149,
    151C 030 (China game, also with every game).
- [x] Scanner (app): frames where glare hides the collector number neither count nor break the
  run; another number means another card; a steady card waits up to 3 frames for its number;
  the number line of a recent frame is added when the sent frame lacks it; an Asian set code
  read by the Latin model starts the Asian models; after 2 cards not found the tips mention
  tilting holo cards and the torch (when there is one, off). JTG 032 FR reverse "not detected
  at all": most likely the old run rule (3 similar frames in a row) never met under reverse
  holo glare; to check on a phone.
- [x] Experimental finish guess (setting, off by default): share of near-white pixels in the art
  window vs the rest of the card over the last 8 frames (`scan/GlareMeter`, Y plane, 48x48
  grid); holo / reverse pre-selected with "guessed (experimental): check it". Last finish
  added is pre-selected for the next card of a batch.
- [x] Server resources:
  - Images: every JPEG / PNG stored as WebP (≤745 px, q85; kept as sent when Pillow cannot read
    it); `?size=thumb` 400 px WebP thumbnails made once next to the image (web lists, grids,
    dashboard, finance, search; Android lists and grid); image job loads printings 500 at a
    time and removes files of printings gone from the catalog and `.tmp` older than an hour.
    Cache-Control stays 7 days, not immutable: a fallback-language picture can be replaced
    under the same link.
  - One shared HTTP client for card pictures, back faces and set icons fetched by the API.
  - Gzip for JSON, CSV and web files (not pictures): `TextCompression` middleware.
  - CardNexus feeds streamed to disk and checked from the file (no 400 MB in RAM).
  - Indexes (migration `f3a5c7e9b124`): redundant `ix_price_snapshot_printing_id` (15 MB on the
    test service), `ix_printing_set_id`, `ix_collection_item_user_id` dropped (their unique
    indexes start with the column); GIN `ix_printing_languages` for the language filter.
  - `TCG_DB_POOL_SIZE` / `TCG_DB_MAX_OVERFLOW` (5 / 5, overflow was 10).
  - Image: `UVICORN_ACCESS_LOG=false` (one log line per request gone; settable in .env).
  - Compose: json-file log rotation (3 × 10 MB) on every service, API healthcheck on
    `/api/health` (120 s start period for migrations), worker waits for a healthy API,
    commented `mem_limit` examples.
  - Web: only the active locale is downloaded (fr/de/es chunks, ~11 kB gzip each).
  - Not done: unowned prices updated in place (charts read dated rows, little gain with
    Postgres MVCC); slower worker / load polling (one small query every few seconds; the
    maintenance window tests rely on the sampling); Postgres tuning (defaults fit a small host).
- [x] Android bugs: language flag back on collection rows (and grid tiles); a copy opened from
  the collection shows its picture in its language and pre-selects its language and finish
  (the result panel picture also follows the language picked).
- [x] Android resources: image memory (15 %) and disk (100 MB) caches kept across logins,
  thumbnails in lists; release APK ARM only (arm64-v8a, armeabi-v7a); no camera behind a card
  opened from the collection or search; OCR at most ~6 frames a second; no turned re-reads
  when nothing is in view; Asian models loaded one by one when first needed; ±1 and undo
  update the row in place; real paging (next page appended, no 500-row cap); unused
  navigation-compose removed.
- [x] Android parity (chosen scope): collection filters set / finish / colors (at least one /
  exactly), picture grid (remembered), CSV export through the share sheet; settings "Games
  shown" (search and scanner) and interface language, both stored on the account (shared with
  the web UI, read again when the app comes back to the front); signed in, the app always shows
  the account's language, never the phone's. EN/FR/DE/ES strings.
- [x] Versions: server 0.21.0 (migration, scanner, resources), Android 0.14.0. `.env.example`:
  `TCG_DB_POOL_SIZE`, `TCG_DB_MAX_OVERFLOW`, `TCG_SCAN_DEBUG_LOG`, `UVICORN_ACCESS_LOG`, user
  agent 0.21.0. Web API types regenerated.
- [ ] User: switch CodeQL "default setup" off (Settings → Code security), or the advanced
  workflow fails to upload; real-phone scans of the reported cards (with
  `TCG_SCAN_DEBUG_LOG=true` for the ones that still fail); finish guess on holo / reverse holo.

## Report 2026-11-01 (server 0.22.0, Android 0.15.0)
Report against server 0.21.0 / app 0.14.0. Branch `2026-11-01-000-china-prices-scan-fixes`.
- [x] `.github/workflows/codeql0.yml` removed (copy of `codeql.yml` GitHub required to switch
  the default setup off).
- [x] Pokémon China prices (none at all): pricing was off for the game and its dataset
  printings carry no market ids. Cardmarket's public product list has neither collector
  numbers nor expansion names (expansion id + English name with attacks in brackets), so
  `services/cardmarket_links.py` pairs them by English card name in the price job (daily, new
  expansions linked without a resync): `match_products` with `pokemon_name_key` (brackets
  dropped), candidates = expansions no `pokemon` / `pokemon-asia` printing uses and first
  listed from 2024, a set takes an expansion holding ≥ 80% of its names, ≥ 5 names and ≥ 15%
  of the expansion's names; a name is paired only when the expansion has as many products of
  it as the set has printings (Pikachu 151C 025 vs four promo products: left out, no guessed
  913 € price). `market_ids.cardmarket` stored on the printings; `cardmarket_guide = 6` for
  China, so `CardmarketSource` prices them (normal / reverse / holo) and card pages link to
  Cardmarket. Replay on live data + test catalog: 8 095 of 14 343 printings linked over ~85
  sets (151C ↔ 6099, CSV1C–CSV10C, CS*, CBB*, 30thC…), 151C 030 Nidorina → 819096.
- [x] Pokémon China names (user: translate like Asia, official names first, community for the
  rest): `card_names.json` gains a "zh-hans" section (771 names), made by
  `scripts/pokemon_china_names.py` (only that section; ~100 requests): Traditional table after
  OpenCC s2t (official Taiwan names), PokeAPI item names, 52poke (`<name>（TCG）` pages,
  `{{N|…|English}}`, CC BY-NC-SA), then owner / form names from parts ("火箭队的超梦ex" = "Team
  Rocket's Mewtwo ex"). `asia.chinese_card` uses `card_translations` (table + Basic Energy
  words, was species only). Untranslated China printings 3 926 → ~880 (215 names left: tag
  teams, "船长 皮卡丘", Rotom forms…), which also lets more of them get Cardmarket prices.
  `catalog_version` 10 (resync).
- [x] Android scan screen: header and status panels square (their rounded corners showed the
  undimmed camera).
- [x] Android scan, JTG 032 FR reverse holo never sent (nothing reached the server):
  - collector numbers read in the raw lines (`(?<!\d)\d{1,3}\s*/\s*\d{2,3}(?!\d)`): glued to the
    code ("JTGFR032/159") or spaced ("032 / 159") they were never a number, so glare-tolerant
    rules never applied;
  - a frame is the same card when similar to any of the last 4 frames, not only the previous
    one (glare flicker reset the run to 1 forever);
  - an Asian-model failure in AUTO mode sends the Latin reading instead of losing a frame
    already counted as sent;
  - "Scan now" button after 4 s of text in view without a send: identifies the latest frame
    as is (always reaches the server, so `TCG_SCAN_DEBUG_LOG=true` shows what was read).
- [x] CI `npm audit`: minimatch < 11.0.1 (GHSA-g3hv-75wg-m249, published 2026-10-30, no 5.x
  fix) through openapi-typescript → @redocly/openapi-core; `overrides.minimatch` ^11.0.3
  (redocly's only minimatch call is an unused exported helper; `gen:api` output unchanged).
  Remove the override once redocly depends on minimatch ≥ 11.0.1.
- [x] CI: Python dependency audit (`pip-audit` 2.9.0, `--skip-editable`) after the backend lint
  in `_checks.yml`, beside the web `npm audit`.
- [x] `.github/dependabot.yml`: weekly (Monday) version updates for backend pip, web npm,
  Android Gradle (version catalog), Dockerfile base images and GitHub Actions; minor / patch
  grouped per ecosystem, majors one by one.
- [ ] User: Settings -> Code security: enable Dependabot alerts and security updates.
- [x] Versions: server 0.22.0, Android 0.15.0. `.env.example`: user agent 0.22.0, China
  Cardmarket note (no new variable). API schema unchanged.
- [ ] User: after upgrading, the worker resyncs Pokémon (catalog version 10), then the next
  price run links and prices China; spot-check a few China sets against Cardmarket. Scan JTG
  032 FR on the phone (with `TCG_SCAN_DEBUG_LOG=true`), "Scan now" if it still does not send.
- [ ] Later: rerun `scripts/pokemon_china_names.py` after new mainland sets.

## Report 2026-11-02 (server 0.23.0, Android 0.15.1)
Report against server 0.22.0 / app 0.15.0. Branch `2026-11-02-000-maintenance-i18n-dependabot`.
- [x] HIGH: language switch did nothing (pages stayed English, no request) since the lazy
  locales of 0.21.0: i18next resolves the language to the first one with translations
  loaded, and the `languageChanged` handler loaded `i18n.resolvedLanguage` (still `en`), so
  fr/de/es were never downloaded. `setLanguage()` (`web/src/i18n/index.ts`) loads the
  requested language, then switches; used at startup (detected language), by the menu,
  Settings and the server language. Checked in the browser: EN → FR → DE → ES, login page
  choice kept after sign-in, saved on the account.
- [x] Dependabot PRs retargeted to this branch and merged into it (#34-#40 merged; the
  npm ones conflicted on package-lock, regenerated once for all four in 388391d):
  - #40 Python 3.14-slim image (CI and README 3.14 too; 258 tests pass on 3.14).
  - #34 Node 26-slim (CI Node 26). #35 Android group (AGP 9.5.0, Gradle 9.8.2, datastore
    1.3.0, serialization 1.12.0, okhttp 5.5.1; unit tests, build, lint pass).
  - #36 web group, #38 @types/node 26, #39 react-router 8.5.1 (no code change needed:
    type check, build and navigation fine).
  - #37 TypeScript 7.0 (failed `npm ci`: ERESOLVE): openapi-typescript 7.13.0 (latest)
    peers `typescript@^5` and builds the schema with the TypeScript 5 compiler API
    (`ts.factory`), gone from TypeScript 7 (`Cannot read properties of undefined`). The
    generator moved to `web/tools/openapi` (own package and lock, TypeScript 5,
    minimatch override moved there); `gen:api` runs it from there, CI installs and audits
    it, Dependabot watches it and keeps TypeScript 5 there. The app type checks with
    TypeScript 7; `schema.d.ts` output unchanged. Back to one package once openapi-typescript
    supports TypeScript 7.
- [x] Maintenance came and went during a sync (left after 30 s of fast answers, or when the
  catalog row ended while prices/images/next game followed). Entry unchanged (median over
  `TCG_MAINTENANCE_LATENCY_MS` during a catalog refresh); once in, it lasts while any job
  runs and ends after 30 s without one (`services/load.py`, `IDLE`).
- [x] Maintenance page cuts the service: web pages answer a self-contained page (503,
  `Retry-After: 60`, `no-store`) made from the Zukan 502 error page
  (`backend/app/static/maintenance.html`, logo-dark inline, `services/maintenance_page.py`),
  in en/fr/de/es: language saved on the signed-in user, else the one last used in the
  browser (`tcg.ui-language`), else Accept-Language. It polls `/api/health` and reloads when
  maintenance ends. Administrators keep the interface (an expired page cookie is refreshed
  once by the page), `/login` stays reachable, static files and `/api` unchanged (users get
  JSON 503 there, Android unchanged). The web interface reloads a user into the page when
  maintenance starts; the old in-page screen is gone.
- [x] Data sync page: Next run lines blinked during a run (schedule query keyed on the poll
  time, so a new empty query every 3 s); keyed on the runs' statuses with the previous
  answer kept.
- [x] Worker stayed at 700+ MB after a sync: catalog caches in module variables
  (Yu-Gi-Oh! TCG batch, YGOPRODeck / YGOJSON data, Riftbound, Sorcery, Pokémon names) lived
  forever, and glibc kept the freed pages in per-thread arenas. `app/core/memory.py`:
  modules register their cache clearer, the worker calls `release()` when no job runs any
  more (end of a scheduled check, last queued run done): caches emptied, `gc.collect()`,
  `malloc_trim(0)`, RSS before/after logged. Image: `MALLOC_ARENA_MAX=2`.
- [x] Zukan names (`app/core/naming.py`, dependency `setproctitle`): processes `zukan-api`,
  `zukan-worker`, `zukan-cli` (title and main thread), executor threads `zukan-<role>_N`
  (seen by `top -H` with Python 3.14); log lines show `process/thread`; the API logs Zukan's
  own INFO messages (maintenance start/end). uvloop's DNS threads keep libuv's
  `libuv-worker` name. `sync_run.owner` unchanged (restart reaping matches it).
- [x] Versions: server 0.23.0, Android 0.15.1 (dependency updates only). `.env.example`:
  user agent 0.23.0, maintenance text, `MALLOC_ARENA_MAX`. API schema unchanged.
- [ ] User: watch the next data sync: maintenance page stays until the end, worker log
  "memory released: X MB -> Y MB", `docker stats` of the worker back down afterwards.

## Report 2026-11-03 (server 0.24.0, Android 0.16.0)
Report against server 0.23.0 / app 0.15.1 (Xiaomi Redmi Note 5, MIUI 12.5.6). Branch
`2026-11-03-000-scan-language-symbol`.
- [x] Auto mode: French cards detected as Japanese or Russian; Latin mode: Portuguese.
  - Japanese: the Japanese model reads Latin letters as look-alike katakana (ロ for O, エ
    for I, ー for -). `ScriptPicker` took 2 kana as Japanese and the server
    (`script_language`) a single one. Both now also need the script to be 20% of the
    reading's letters (phone: of that model's reading).
  - Russian / Portuguese: old Magic cards print no "DOM • FR", so no language was read and
    the result panel took the printing's first language (order of the merged catalog rows).
    Server: the language of the card name the read name is closest to
    (`identify._name_language`, `card_name.lang`, unclear when two languages are within
    0.05), and Magic type words per language (`TYPE_WORDS`: Créature/Kreatur/Creatura/
    Criatura/Feitiço…, accents ignored). Phone: English before the printing's first
    language when nothing else fits.
  - Asian path (auto mode): the Japanese model handing over to the Chinese one needs 2
    kanji-only frames in a row (one blurred frame lost the kana); the model starts over
    with Japanese once the card is taken away (6 frames without text). "Scan now" sends the
    last reading of an Asian model that found its script (2 s), not always the Latin one.
- [x] Server answered, app showed nothing: the phone gave up after 30 s (OkHttp read
  timeout) while the server fetched a missing card from its sources (20 s per source,
  several when scanning any game). Identify requests get 90 s. One identify at a time
  ("Scan now" and a steady frame together sent two, and the later failure replaced the shown
  card); an answer to an older request or after leaving is dropped; candidates without
  printings are dropped (empty sheet). ML Kit waits are bounded (10 s) so a hung model loses
  a frame, not the scanner. Scan debug log: symbol scores, picture sent, lookup ran, ms.
- [x] Old Magic cards (no set code, e.g. SHM 273 Leechridden Swamp, "273/301"):
  - The printed total is read (`printed_total`); printings whose set size equals it come
    first.
  - Set symbol: the phone sends a grayscale JPEG of the text area plus a margin (25% wide,
    6% high, at most 640x900, Magic or any game) and where it lies in the lines' frame
    (`image`, `image_box` in `POST /scan/identify`). The server finds the type line,
    crops right of it, keeps the largest dark shape not touching the sides (holes filled,
    32x32), and compares it with the sets' cached SVG icons rendered by `resvg-py`
    (intersection over union). The clearly best set (≥ 0.45, 0.08 ahead of the next) goes
    first among the best card's printings; matched-by-number printings stay ahead. Never
    finds a card on its own. Checked on Scryfall's SHM 273 scan at full and half size: SHM
    0.68/0.72 vs. next M10 0.55/0.60. `TCG_SCAN_SYMBOL_MATCH` (default on).
- [x] Versions: server 0.24.0 (new request fields, dependency `resvg-py`), Android 0.16.0.
  `.env.example`: user agent 0.24.0, `TCG_SCAN_SYMBOL_MATCH`. API schema regenerated
  (`IdentifyIn.image`, `image_box`).
- [ ] User: scan SHM 273 and a few other old-frame cards with reprints (debug log on:
  `symbol=` scores); French cards in auto and Latin modes on the Redmi Note 5 (language
  shown); a card missing from the catalog on slow network (result shown after the fetch).

## Report 2026-11-10 (server 0.24.1, Android 0.16.1)
Report against server 0.24.0 / app 0.16.0. Branch `2026-11-10-000-asia-sync-mtg-scan-fixes`.
- [x] Dependabot #43 (web: react-query, i18next, react-i18next, tailwindcss, vite,
  plugin-react, oxlint) and #44 (AGP 9.5.0 → 9.5.1) retargeted to the branch and merged.
  #44's CodeQL java-kotlin failure was a transient `HTTP 504` downloading Gradle. Web build,
  lint, i18n check and Android `testDebugUnitTest lint assembleDebug` pass.
- [x] Pokémon Asia catalog sync failing in a loop (`ON CONFLICT DO UPDATE command cannot
  affect row a second time`, `INSERT INTO printing`): printings were merged per card only,
  so two cards of one batch with the same (set, number), e.g. two cards of one number under
  different names on an official Asian site, put the row twice in one statement. The
  writer now merges them across the batch (`catalog._dedupe_shared_printings`): the row of
  full data keeps its card, otherwise the first, fields merged; a warning lists the clashing
  (set, number: card ids). Checked without DB: TCGdex and the Korean / Chinese datasets
  give no such batch, so the official site searches do (the warning names the set).
  - Names of a printing from partial data (localized rows) only add to the stored ones;
    full data replaces them. The name loop read a stale `partial` (the last card's), so
    which one happened depended on the batch order.
- [x] MtG SPM 183 (FR) scanned wrong: the collector line was misread. `SPM • FR` came as
  `SPM AFR` (dot read as a letter) and `L 0183` as `LO183` (rarity stuck, zero read as O).
  `_SET_LANG` accepts one letter stuck to the language, `_NUMBER_RARITY` a stuck rarity and
  a leading O, so the card is found by code and number again.
- [x] SPM 183 French name: Scryfall (`printed_name`), MTGJSON `foreignData` (from Scryfall)
  and Gatherer's FR text all give "Manoir sauvage"; the printed card, Gatherer's picture and
  Cardmarket's French page say "Manoir Kravinoff". Cardmarket's French names are only on its
  site (scripts refused) or its partner API (MKM v2 `localization`, credentials needed); the
  downloadable product list is English only. User choice: a correction table,
  `mtg.provider.PRINTED_NAME_ERRATA` ((set, number, language) → name), sent as full printing
  data so the wrong stored name is replaced at the next sync. New reported errors: one line.
- [x] Versions: server 0.24.1 (fixes), Android 0.16.1 (AGP update only). `.env.example`: user
  agent 0.24.1, no new variables. API schema unchanged.
- [ ] User: after upgrading, the Pokémon Asia sync completes; look for "claimed by several
  cards" in the worker log (which set and numbers) and report it if the cards look wrong.
  Scan SPM 183 FR again (expected: SPM 183, "Manoir Kravinoff" after the next Magic sync).

## Report 2026-11-10 #2 (server 0.25.0, Android 0.17.0)
Report against server 0.24.1 / app 0.16.1. Branch `2026-11-10-001-binder-modules-cleanup`.
- [x] Dependabot: no open pull request (#43 and #44 merged in the previous report).
- [x] Optional modules (see Web UI): per-user `User.modules`, server-wide switch
  (`modules_disabled` app setting, admin `GET/PUT /api/admin/modules`), `require_module()`
  dependency (403). Settings page: "Modules" card with a toggle per module, and for
  administrators "Turned off for every user". Default stays plain Zukan.
- [x] Binder module (first one; name chosen by the user over "Set completion"): follow sets of any
  game (Binder page, "Follow a set": game, set, optional language / finish), progress bar per set,
  checklist table per printing (All / Missing / Owned tabs, search, filters editable). Completion
  comes from the collection; ticking opens the stock dialog, unticking confirms and removes one copy.
  `binder_set` table (migration `a7c9e1f3b256`). Nav entry only for users with the module.
  - Catalog reset / empty set pruning keep followed sets (they would have been deleted with their
    binders: a reset only kept sets with owned printings); FK `RESTRICT` so no other path
    deletes them silently. Test: reset, binder kept, set refilled by the sync under the same id.
- [x] House cleaning.
  - Docker: `uvicorn[standard]` replaced by `uvicorn` + `uvloop` + `httptools` (no watchfiles,
    websockets, PyYAML); `.dockerignore` leaves out docs, CI, scripts, OpenAPI tooling, test output.
    No source maps in the web build (Vite default, checked). Image 268 MB -> 262 MB.
  - Android: release APK arm64-v8a only (armeabi-v7a dropped), `compose-ui-tooling-preview` and
    `material-icons-extended` removed (5 icons as vector drawables), library license/version files
    excluded, Inter / Nunito subset to Latin scripts and symbols (variable weight kept;
    635 + 277 KB -> 409 + 184 KB). Unsigned release APK 24.7 MB -> 17.7 MB.
- [x] Releases: Android prod and Docker prod release notes now include a changelog
  (`scripts/ci/changelog.sh`): commits touching the component's files since its previous release
  tag (`git describe --match <component>-v*`), merges left out, compare link; checkout with full
  history. Also in the build summary.
- [x] Versions: server 0.25.0 (new API, new table, dependency change), Android 0.17.0 (ABI drop,
  dependencies). `.env.example`: user agent 0.25.0, no new variables. API schema regenerated.
- [ ] User: Settings > Modules > Binder, follow a set, tick a missing card (stock dialog), untick
  (one copy removed), turn the module off server-wide (nav entry gone). Android 0.17.0 on a 32-bit
  phone no longer installs (expected); check the scan screen's flip and trend icons, and the market
  link icon.

## Report 2026-11-10 #3 (server 0.25.1, Android 0.17.0)
Report against server 0.25.0 / app 0.17.0. Branch `2026-11-10-002-mtg-scan-missing-language`.
- [x] Dependabot: no open pull request.
- [x] MtG TDM 269 FR (Chutes de Boisépine) gave Melt Terrain. Three causes, all fixed:
  - Name read as two pieces on one row ("Chutes de" + "Boisépine"): `parse_ocr` joins the first
    name line with the next lines of its row to its right (bare first piece kept as other name).
  - Collector line "TDM FRALEXANDER OSTROWSKI" (and "CMMFRAMES PAICK"): language stuck to the
    artist name. Fallback regex on all-capital bottom lines starting with code + language.
  - Set code read without its number: name matches now put the printing of that set first (and
    skip the set symbol comparison when the code already picks one).
- [x] MtG CMM 408 / 417 FR (and other CMM cards): the card was found, but French was not offered.
  Why: Scryfall has no French object for them (French for 613 of 1067 CMM printings, 203-283
  missing among others) and MTGJSON has no French `foreignData` either; both come from Gatherer.
  The set was printed in French. Fix (user's choice "offer + learn"):
  - Scan: when the language read is missing on a printing but other cards of its set have it,
    the scan result lists it in that printing's `languages` (app 0.17.0 picks it up as is).
  - Adding a copy in such a language (`collection.adjust`, so scan, web, Android, CSV) records it
    on the printing; catalog syncs merge languages, so it stays (a catalog reset forgets it).
  - The French name shown comes from the card's other printings ("Griffe faucheuse").
- [x] Releases: changelog now has each commit's full message (title, then its body indented,
  trailers dropped), cut at 120,000 characters. Workflows unchanged (same script).
- [x] House cleaning: stray line removed from `.dockerignore`. Checked, nothing more to drop:
  image deps layer is runtime libraries only (removing pip saves nothing, it is in the base
  layer); Android lint finds no unused resources. ML Kit Asian models stay bundled (user's choice:
  offline and phones without Google Play services).
- [x] Versions: server 0.25.1 (fixes), Android unchanged (no app change). `.env.example`: user
  agent 0.25.1, no new variables. API schema unchanged.
- [ ] User: scan TDM 269 FR (expected Thornwood Falls TDM 269, French), CMM 408 / 417 FR (French
  offered in the language choice; once added, the printing shows French in search).

## Report 2026-11-16 (server 0.26.0, Android 0.17.0)
- [x] Server: catalog sync jobs shown "never run" after ~24h / after an update. Runs were never lost: the
  Data sync page looked up each job's last run among the 50 newest runs of every game, which a weekly catalog
  run leaves within a day (faster with hourly retries of a failing job, or jobs queued again after a
  redeploy). It now falls back to `/api/admin/overview` (latest run per game and kind, DISTINCT ON), whose
  runs carry the full job fields (`trigger`, `elapsed_seconds`, ...). Test `test_overview_keeps_old_runs`.
- [x] Server: access rights for optional modules by groups (local auth and IdP/SSO alike).
  - Groups (`user_group`, `user_group_member`, migration `b8d0f2a4c367`), Admin › Groups page: create,
    rename, delete, members, linked identity provider groups (SSO members synced at each sign-in, read-only),
    module access section (Off / Everyone / Groups).
  - Admins and users on the same level: built-in Administrators group; `ADMIN_GROUPS` env seeds its IdP
    groups once, then the UI is the source of truth (env deprecated, `.env.example`).
  - Groups mode: no toggle for users, members get the module automatically, others don't see it (routes 403
    for direct API calls). Admins always allowed. Everyone mode keeps the previous behaviour.
  - Settings: toggles only for modules open to everyone, "Given by your group" badge; admin switch moved to
    Admin › Groups. Users page: groups column.
- [x] Versions: server 0.26.0 (new tables, new API, changed `/api/admin/modules` shape), Android unchanged
  0.17.0 (ignores modules, unknown JSON fields ignored).
- [x] Dependabot: no open PR.
- [ ] User: Admin › Groups on a real IdP — link a group to an IdP group, sign in with an SSO user, check
  membership and Binder access; check the Administrators group shows the former `ADMIN_GROUPS` values.
- [ ] User: Data sync page shows the last catalog run a few days after it ran.

## Report 2026-11-20 (branching workflow, versions unchanged)
Branch `2026-11-20-000-dev-branch-workflow` from `origin/dev`, pull request into `dev`.
- [x] CONTRIBUTING.md: "Branches and releases" (`main` release, `dev` integration, work branches from
  `dev`, release pull request merged with a merge commit, existing version tags); pull requests against `dev`.
- [x] CI: `pr-checks.yml` and `codeql.yml` also run on pull requests into `dev`; `dependabot.yml`
  `target-branch: dev` for version updates. No change needed in `guard.sh`, `release.yml`,
  `changelog.sh`, `release.sh` (prod stays main-only; `dev` dev builds are `dev-dev`).
- [x] Repository: `dev` protected like `main`; default branch stays `main`.
- [x] Wiki Development page: pointer to CONTRIBUTING "Branches and releases".
- [ ] User: merge the pull request into `dev`, then the `dev` -> `main` pull request with a merge commit
  (no new version: no server or Android files changed) so visitors see the new CONTRIBUTING.md.
- [ ] User: retarget Dependabot security pull requests (they open against `main`) to `dev`.

## Report 2026-11-19 — experimental Decks module (server unreleased, Android unchanged 0.17.0)
Branch `experiment-decks` (name chosen by the user), from main at 0.25.1. No version bump, no changelog.
- [x] Module `decks` (user setting, server switch as for Binder). Web: `/decks` list + new deck (game
  selector with Magic only, format Commander / Standard), `/decks/:id` editor: rename, format change,
  delete, catalog search to add a card to a section, quantity steppers, groups by type (Commander,
  Creature, Planeswalker, Battle, Instant, Sorcery, Artifact, Enchantment, Land, Other, Sideboard), totals.
- [x] Rules (never block saving): Standard 60+ main, sideboard 15 max, 4 copies across main and sideboard;
  Commander exactly 100 with commanders, singleton, sideboard not counted (info), commander legendary
  creature or "can be your commander", two commanders with Partner / Partner—X / Partner with /
  Friends forever / Choose a Background + Background / Doctor's companion (rules text), color identity.
  Basic lands and "any number of cards named" unlimited, "up to seven / nine" limits. Legality from
  Scryfall `legalities` (banned / not legal / restricted); cards without data listed as not verified.
- [x] Import: "4 Lightning Bolt", "4x", "(SET) 123", "[SET]", "*CMDR*", tags, headers Commander / Deck /
  Main / Sideboard / Companion (to sideboard) / Maybeboard (skipped), "SB:" lines, comments. Names: full,
  front face, other languages (`card_name`), case and accents ignored; tokens and art cards left out;
  ambiguous names list their cards, unknown ones close names (trigram). Add or replace the list.
- [x] Allocation per card: requested, owned, available (owned minus every deck's allocations), allocated
  here, in other decks, missing; status missing / owned / allocated. Allocate / release one, or per
  collection item ("Choose copies"). Refused beyond the deck's request or the free copies (concurrent
  requests serialized by `SELECT ... FOR UPDATE` on the items; test with 4 parallel requests).
- [x] Verified: 289 backend tests (9 new), web build, lint, i18n (EN/FR/DE/ES). Live (isolated DB, port
  8010, Playwright): import with ambiguous and unknown lines, Commander checks, Bolt shared by a
  Commander and a Standard deck, over-allocation refused, collection 3 to 1 trimmed both decks.
- Gaps: legality needs a new MtG catalog sync; companions, Partner variants beyond keywords, banned as
  commander only, restricted lists, other formats not modelled; MTGO blank-line sideboard not read (needs
  a header); allocation counted per card over all sections (a Commander sideboard asks for copies too);
  web only (Android ignores decks); allocations are not shown on collection pages yet.

## Report 2026-11-19 (2) — Decks on 0.26.0, user report (server unreleased, Android unchanged 0.17.0)
- [x] Branch on main 0.26.0: `origin/main` merged (branch was cut at 0.25.1 before PR #48). Decks follows
  the 0.26.0 module access (off / everyone / groups, Admin > Groups). Decks migration had the same revision
  id as the groups migration (`b8d0f2a4c367`): now `c4e7a19d5b20`, after groups. Test server repaired
  (stamp `a7c9e1f3b256`, upgrade `b8d0f2a4c367`, stamp `c4e7a19d5b20`: deck tables and data kept).
- [x] "⋯" row menu clipped in the commander block (table in `overflow-x-auto`): popover menu (top
  layer, CSS anchor positioning), closed after each action.
- [x] "Allocate" with several collection items of the card (printing / finish / condition / language)
  with free copies (`DeckEntryOut.free_items`) opens the copies chooser instead of picking one; one item:
  allocates directly. API `item_id` stays optional.
- [x] Card page: owned copies list the decks holding them (`OwnedOut.decks`, link to the deck) and the
  free count; only for users with the Decks module.
- [x] Formats: every Scryfall legality key played outside MTG Arena (user: no Arena-only formats):
  Commander, Standard, Pioneer, Modern, Legacy, Vintage, Pauper, Premodern, Old School, Penny Dreadful
  (60+, 15 sideboard, 4 copies, restricted = 1), Duel Commander, PreDH (as Commander), Pauper Commander
  (any creature leads, commander rarity not checked, commanders skip the legality check), Oathbreaker
  (60, a planeswalker, two with partner, one signature instant / sorcery each in the commander section,
  color identity). Left out: Historic, Timeless, Alchemy, Gladiator, Brawl, Standard Brawl, Competitive
  Brawl (Arena), `future` (Standard preview), `tlr` (unknown key).
- Gaps: collection pages still do not show allocations; format-specific ban lists come from Scryfall.

## Report 2026-11-19 (3) — Decks: user report, Pokémon TCG (server unreleased, Android unchanged 0.17.0)
- [x] Long selects (filter box, `SearchableSelect`) clipped inside dialogs (daisyUI `.modal-box` scrolls):
  the list is a popover (top layer), placed under the button with `position: fixed` (above it without room
  below), follows scroll and resize. Fixes every searchable select, the New deck Format one included. New
  deck: changing the game picks its first format.
- [x] Deck card picture: the allocated copy's (the collection item most allocated copies come from, its
  language as in the collection, `copy_image`), else the card's; the copies chooser shows each copy's.
- [x] Deck page List / Images toggle (`useView`, `tcg.deckView`, `?view=`): images grid by section and
  group, quantity, copy state, here / requested, stepper, Allocate / Release and the "⋯" menu.
- [x] Pokémon decks (user: Standard, Expanded, Unlimited, Gym Leader Challenge; legality stored from
  TCGdex; all three markets). 60 cards exactly, 4 copies by name (one catalog card per name and language),
  basic Energy unlimited, at least one Basic Pokémon, 1 ACE SPEC (rarity), 1 Radiant (name or rarity),
  Prism Star 1 per name, legal when any printing is (reprints). GLC: singleton, one shared type (off-type
  Pokémon listed), no Rule Box Pokémon (name / stage), no ACE SPEC. Groups Pokémon / Supporter / Item /
  Pokémon Tool / Stadium / Trainer / Energy (`DeckDetailOut.groups`). Import reads Pokémon TCG Live and
  Limitless lists ("Pokémon: 12", "4 Charmander PAF 7", "Basic {R} Energy", "Total Cards"). Format must be
  of the deck's game (422).
- Gaps: legality is "not verified" until the next Pokémon catalog sync (version 11, full resync); Asian and
  Chinese cards have no legality (TCGdex marks them all not legal), Japanese Standard not modelled; GLC
  ban list not checked; a French-only card and its English card are different cards for the copy count.

## Report 2026-11-19 (4) — Decks: search, printings, export, Lorcana (server unreleased, Android unchanged 0.17.0)
User report: search like Catalog / Collection; one card from several sets; export; Lorcana. Choices
(user): optional printing per deck line, catalog-style panel, text export, Lorcana Core + Infinity +
Unrestricted.
- [x] Several sets of one card: before, allocations already took copies of any printing (2 Bolt M10 +
  2 Bolt 2XM worked) but the deck could not say which printing it wants. Now `deck_card.printing_id`
  (nullable, `SET NULL` when the printing leaves the catalog; unique with NULLS NOT DISTINCT, migration
  `d5f8b2c6e731`): several lines per card and section. Rules and stock sum a card's lines. Lines of a
  printing take its allocated copies first (`decks.line_allocations`); "Allocate" fills the printings
  lines ask for first. `POST /api/decks/{id}/cards/move` (whole line or one copy split off),
  `GET .../cards/{card}/printings` (owned first). Catalog merges move lines (`decks.move_lines`), reset
  keeps printings deck lines ask for. Import keeps "(M10) 146", "[M10]", Pokémon "PAF 7" (set aliases,
  leading zeros); unknown printing: any. Web: printing badge per row (chooser with pictures, owned / free),
  "Choose the printing…" / "Split off one copy…", per-line allocated count, Images view one tile per line,
  copies chooser marks printings asked for.
- [x] Add cards panel (`pages/decks/AddCards.tsx`, replaces the 10-result dropdown): name in any language,
  set, colors (include / exact), game filters, "Owned cards only" (`/api/cards?owned=`, new
  `CardSummaryOut.owned_copies`), List / Images, pages of 24, section; a chosen set adds that printing.
- [x] Export (`GET /api/decks/{id}/export?sets=`, dialog: copy, .txt): Magic Moxfield / MTGO blocks with
  "(SET) 123", Pokémon TCG Live blocks + "Total Cards", Lorcana Dreamborn "4 Elsa - Snow Queen". Lines of
  any printing use their allocated copies' printings (Pokémon: newest printing for the rest). Read back by
  the import (tested).
- [x] Lorcana: LorcanaJSON `allowedInFormats` (Core, Infinity: legal / not legal / banned; a card is
  legal when one printing is, banned when any is) and `maxCopiesInDeck` (99, 2, any) in card attributes
  (`catalog_version` 3). Rules: 60+, 4 per full name (or the card's limit), at most 2 inks (dual-ink
  cards bring both; off-ink cards listed), legality per format. Groups Character / Action / Song / Item /
  Location, type line with classifications and ink cost.
- [x] Verified: 308 backend tests (12 new deck / Lorcana tests), ruff, web build, oxlint, i18n (EN/FR/DE/ES).
  Migration up / down / up. Live (copy of a full catalog DB, Lorcana synced, port 8011, Playwright):
  printing lines and allocation preference, chooser move, owned filter, Magic and Lorcana export,
  Lorcana Core deck with ink, legality and size errors.
- Test server: `alembic upgrade head`, then a Lorcana catalog sync (full, version 3) for legality.
- Gaps: Magic lines without printing and no allocated copy export without set; Lorcana Format Coconut
  not offered; per-line "missing" not shown (card level only).

## Report 2026-11-20 — Decks: Riftbound, Yu-Gi-Oh!, Sorcery, Beta (server unreleased, Android unchanged 0.17.0)
Branch `experiment-decks` rebased on `dev` (merge of main dropped, decks migration kept as `c4e7a19d5b20`).
- [x] MtG "X // Land" cards grouped by their front face (`api.decks._front_types`).
- [x] Neutral module text, "Beta" badge instead of "Experimental".
- [x] Sections per format (`Format.sections` / `counted`, `DeckFormatOut.sections`, `DeckOut.counts`);
  web blocks, move menu, add and import section pickers built from them. `PUT /cards` without a
  section (`add: true` from the search) sends runes, sites, Extra Deck monsters... to their section.
- [x] Riftbound Constructed (legend, chosen champion with the legend's tag, 40+ main, 3 copies by name,
  12 runes, 3 battlefields of different names, sideboard 8, domains, 3 Signature cards).
- [x] Yu-Gi-Oh! Advanced / Traditional / Unrestricted for TCG and OCG: 40-60 main, Extra 15, Side 15,
  ban list from YGOPRODeck `banlist_info` (catalog_version 4: re-sync both games), Extra Deck kinds,
  YDK import by password.
- [x] Sorcery Constructed: avatar, atlas 30+ sites, spellbook 60+, collection 10 (warning), copies by
  rarity. No separate Limited rules in the rulebook, so no Limited format.
- [x] Verified: 315 backend tests (7 new), ruff, web tsc / lint / i18n / build.
- [ ] Live browser check of the new games not done (usage limit); a Yu-Gi-Oh! catalog sync was started
  on the `tcg_decks_live` test database.
- Gaps: Riftbound and Sorcery ban lists not in the data; Signature cards' champion tag not checked.

## Report 2026-11-20 #2 (server 0.27.0, Android 0.17.1)
Report from server 0.26.0 + Android 0.17.0. Branch `2026-11-20-001-modules-export-symbols-game-filter` from
`dev`, pull request into `dev`.
- [x] Project: `experiment-decks` merged into `dev` (PR #54, merge commit) and deleted; its CodeQL failure
  fixed first (3 polynomial ReDoS in `deck_import`: lines matched with whitespace collapsed, single optional
  spaces in the regexes). Decks ship with this release (Beta).
- [x] Dependabot #49 (i18next 27), #50 (react-i18next 18, failed alone: needs i18next 27), #51 (web group:
  react-query, tailwind vite, plugin-react, daisyUI 5.8, oxlint, vite), #52 (kotlinx-serialization 1.13,
  Gradle 9.9.1) retargeted to this branch and merged. react-i18next 18 breaking changes checked: no `Trans`,
  `escapeValue: false` kept, `i18n.language` reads still right. Web build and Android test / lint / assemble pass.
- [x] Import / export with modules. `GET /api/collection/export?parts=cards|binder|decks|all&game=`: cards
  alone = the CSV (as `export.csv`, kept for Android); with other parts a zip (`services/export_bundle.py`):
  `manifest.json` (format `zukan-export` v1, Zukan version, parts), `cards.csv`, `binder_sets.csv` (set,
  language, finish), `decks.csv` (bundle-local deck ref, game, name, format), `deck_cards.csv` (card source
  id, section, quantity, optional printing), `deck_allocations.csv` (collection item key, copies). Rows use
  the sources' ids, never database ids, so bundles move between servers. Cards CSV gains optional `set_id` /
  `printing_id` columns (sources' ids), used first on import (old files still import). `POST /import`
  takes a CSV or a zip: names allowlisted, sizes counted on the bytes read (zip bombs), newer bundle
  versions refused, parts of modules the user has not enabled refused (export: 403). All files checked
  before writing; one transaction (cards, followed sets, decks, allocations re-linked to the collection
  and capped by owned copies). `add` adds quantities and deck lines; `set` replaces quantities and the
  decks of the same game and name. Web: Cards (always) + Followed sets + Decks checkboxes for enabled
  modules, "Download zip", per-file counts and a File column in problems. Deck line writer moved to
  `services.decks.set_line`.
- [x] Card text symbols as pictograms. `SymbolDef` (token, name, downloaded `icon_url`, shipped `icon_file`
  or a game `color`), provider `symbols`, `GameOut.symbols`, `GET /api/games/{id}/symbols/{key}/icon`,
  downloaded by `ensure_symbols` like colors. Magic: Scryfall's 84 symbols (`games/mtg/text_symbols.py`,
  `{2}{R}`, `{T}`, hybrids, Phyrexian...) in mana costs, rules texts, faces. Lorcana and Riftbound kept
  words in `text` (search, TCGplayer cross-check) and now also store `text_symbols` with tokens (Lorcana
  `{I}{S}{W}{L}{E}{IW}`; Riftbound `{0}`-`{12}` energy, domain runes = domain symbols, `{rainbow}`,
  `{exhaust}`, `{might}`); pictograms drawn by `scripts/draw_color_symbols.py`; catalog versions Lorcana 4,
  Riftbound 2 (full re-sync). Pokémon attack costs (type names in any card language) and Sorcery
  thresholds shown with the game's color symbols. Yu-Gi-Oh!: no codes. Web `SymbolText`, `Attributes`
  (`<attr>_symbols` shown in place of `<attr>`), deck list mana costs. Android shows no card text: unchanged.
- [x] Game setting on every page: `useShownGames()`; `GameTabs` always follows it (Catalog, Collection,
  Finance); Dashboard "Value over time", Import / export game select, Binder (list and follow dialog),
  Decks (list and New deck). Server: collection list, value, value history, movers, finance leave hidden
  games out without a `game` parameter; export "All games" stays a full backup. Hidden decks / binders:
  "N more in games hidden in Settings" note. Settings card "Games shown". Admin pages, About, Settings keep
  every game. Android: Collection screen follows it (Scan / Search already did).
- [x] Decks page grouped by game (sections in the server's game order, regional games named with their
  market, count per game).
- [x] Dev images show `dev-<pyproject version>+<short commit>` (e.g. `dev-0.27.0+126800e`) instead of
  `dev-<branch>` (`dev-dev` on the `dev` branch). Image tags: `dev-<branch>` (latest build of the branch,
  for compose) and `dev-<pyproject version>-<short commit>` (was `dev-<branch>-<sha>`; Docker tags have no
  "+"). `server-dev-<branch>` pre-releases unchanged; the version is in their notes. Prod keeps `X.Y.Z`.
- [x] Versions: server 0.27.0 (new API, zip import, symbols, Decks), Android 0.17.1 (collection filter,
  dependencies). `.env.example`: user agent example, import size comment. No new variable, no migration.
- [x] Verified: 321+ backend tests (new: export bundles x4, symbols route / download, Lorcana and
  Riftbound tokens, collection game filter), ruff, web tsc / oxlint / i18n (EN/FR/DE/ES) / build, Android
  test / lint / assemble. Live (copy of a full catalog DB, port 8012, Lorcana and Riftbound re-synced,
  Playwright): MtG / Lorcana / Riftbound pictograms inline, Pokémon costs, Sorcery thresholds, decks by
  game, Lorcana hidden (decks note, collection tabs), zip export, dry run and `set` import round trip.
- [ ] Test server: Lorcana and Riftbound catalog syncs run on their own (catalog versions) to fill
  `text_symbols`; Magic symbols download on the first start.
- Gaps: Riftbound energy above 12 stays a number; Lorcana / Riftbound symbols are Zukan drawings; deck
  type lines ("3 ink") stay text; Android has no import or bundle export (CSV export unchanged).

## Build phases
0. Copy this plan to `/home/pierre/Projets/TCG_MGMT/PLAN.md`; `git init`; keep PLAN.md updated as phases complete.
1. Backend skeleton: config, DB, Alembic, local auth + OIDC SSO, users, plugin registry, docker-compose.
2. Sorcery provider (smallest) + catalog sync + image cache — validates plugin design.
3. MTG + Pokémon providers, multilingual names, price snapshots.
4. Collection API (items, adjust, transactions, value), CSV import/export.
5. Web UI (Tailwind v4 + daisyUI + plugins).
6. Identify endpoint + OCR parsers per game (test with fixture OCR text).
7. Android app.

## Verification
- `pytest` backend: provider parsers with recorded API fixtures (no live calls), OCR `parse_ocr` on sample text dumps (EN/FR/JA cards), identify ranking, collection adjust/unique constraint, CSV round-trip.
- Auth tests: OIDC callback/exchange against mocked IdP (signed test JWKS): bad nonce/aud/iss rejected, group → role mapping, disallowed group refused, (issuer, sub) linking.
- Manual SSO check: against your own IdP (Keycloak, Authentik or Authelia, see wiki Single-sign-on); log in on web and Android.
- `docker compose up`, run sync for each game, check card/printings counts and images on disk.
- Web: add/remove items, check value + history chart after two snapshot runs.
- Android: run on device against LAN server, scan real cards in EN/FR/JA for each game, confirm correct printing and stock change visible in web UI.

## Report 2026-11-21 (server 0.28.0, Android 0.17.1)
Report from server 0.27.0 + Android 0.17.1 with the security audit of 2026-11-20 (production server,
findings ZK-01 to ZK-07). Branch `2026-11-21-000-security-audit-fixes` from `dev`, pull request into `dev`.
Decisions (user, 2026-11-21): SSO absolute lifetime + IdP recheck, DB role split + loopback port, CSP
enforced with a switch, random bootstrap password skipped without local login, no forced SSO sign-out on
upgrade (sessions backfilled).
- [x] Dependabot #60 (web group: react-query 5.108, i18next 27.1.5, languagedetector 8.3.1,
  react-i18next 18.0.2, daisyUI 5.8.1, oxlint 1.94) retargeted to this branch and merged; build, lint pass.
- [x] Settings › Modules: only modules users turn on themselves (access "everyone") are listed; no card
  when none (all off or given by groups / SSO). "Given by your group" and "No module…" texts dropped.
- [x] ZK-01 SSO sessions: table `sso_session` (family, provider, started_at, checked_at, IdP refresh token
  Fernet-encrypted with a key derived from `TCG_SECRET_KEY`). `TCG_SSO_SESSION_MAX_AGE_SECONDS` (30 days)
  ends SSO sessions (web and app) after sign-in whatever the activity. `TCG_SSO_RECHECK_SECONDS` (900): on
  a Zukan refresh, web sessions do a refresh_token grant at the IdP (`OidcClient.refresh`, row-locked so
  concurrent tabs use it once): refused = session revoked; accepted = `resolve_sso_user` again (allowed
  groups, disabled, linked groups and admin role). IdP down (network, 5xx, 429, `OidcUnavailable`) keeps
  the session. Needs `offline_access` on Authentik. Migration backfills open SSO families with their first
  token's `created_at` (rows never deleted): no forced sign-out, older than 30 days end at next refresh.
- [x] ZK-02 single-use app exchange: table `used_id_token` (sha256, expiry); a second exchange of the
  same ID token is 401, one session family per token. No Android change.
- [x] ZK-03 database roles: `zukan db-roles [--print-sql]` (`services/db_roles.py`) creates / updates
  `zukan_app` (NOSUPERUSER, DML on all tables, sequences, default privileges). Compose: one-shot
  `migrate` service (owner role: `alembic upgrade head && zukan db-roles`), api / worker on `zukan_app`
  (`TCG_DB_APP_PASSWORD`), api waits for migrate. CI smoke test runs the API with the runtime role.
- [x] ZK-04 port published on `${ZUKAN_BIND:-127.0.0.1}`.
- [x] ZK-05 `Cache-Control: private, no-store` on exports and on every `/api/` answer without its own.
- [x] ZK-06 CSP on the web UI (`default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline';
  img-src 'self' data: blob: https:; ... object-src 'none'; base-uri 'self'; form-action 'self'`),
  `TCG_CSP_MODE=enforce|report|off`.
- [x] ZK-07 login page: spinner until the providers answer (never the local form by default), error +
  retry when they fail.
- [x] Bootstrap admin: no preset password, not created with local login off. Random password written to
  `TCG_ADMIN_PASSWORD_FILE` (`./data/init/initial-admin-password`, 0600; api mounts `./data/init` (new
  folder for anything the first start generates; database folder never mounted), entrypoint chowns it), deleted when that admin changes its password. Not logged (CodeQL
  `py/clear-text-logging-sensitive-data`, user choice 2026-11-21).
- [x] `zukan db-roles --print-sql` never prints the password: psql variable `:'app_password'`
  (`psql -v app_password=...`).
- [x] Referrer: live `strict-origin-when-cross-origin` comes from the operator's Caddy; documented.
- [x] Docs: `UPGRADING.md` (step-by-step 0.28.0 upgrade), `.env.example` (`TCG_DB_APP_PASSWORD`,
  `ZUKAN_BIND`, `TCG_SSO_*`, `TCG_CSP_MODE`, admin password, offline_access), README link.
- [x] Versions: server 0.28.0 (migration, deployment change). Android unchanged (0.17.1).
- [x] Verified: 333 backend tests (new: single-use exchange, SSO lifetime web + app, recheck resync /
  refuse / IdP down, allowed groups on recheck, logout, cache headers, CSP modes, bootstrap admin, runtime
  role rights), ruff, alembic check, migration backfill on seeded data, web build / oxlint / i18n. Live
  (API as `zukan_app`, port 8023, Playwright): every page without CSP violation, Modules card hidden when
  group-managed, no login form flash.
- [ ] Operator: follow `UPGRADING.md` on the production server (password, compose, Authentik offline_access).

## Report 2026-11-21 b (server 0.28.0, Android 0.17.1)
Branch `2026-11-21-001-maintenance-mode-deck-ui` from `dev`, pull request into `dev`. No Dependabot pull
request open. Decisions (user, 2026-11-21): the duplicate deck switch is the Add cards one; manual
maintenance on a new Admin › Server page; `maintenance.game_id` nullable with Android 0.17.2.
- [x] `UPGRADING.md` removed (not needed any more), README link dropped.
- [x] Decks: one List / Images switch (above the deck cards); the Add cards search results follow it
  (their own switch removed).
- [x] Decks: format check moved from the side card into the deck header, under the existing count /
  status badge (no second badge): issues in two columns on wide screens, "Not verified (n)" folded,
  "never blocks saving" as hover text; deck cards use the full width.
- [x] Friendly page instead of "Something went wrong": `MaintenanceScreen` (same texts as the server
  maintenance page) for route errors (except 404 and "new version"), `me` failures other than
  401/403, and a health check without answer (0, 502, 503, 504: server restarting or stopped). No
  toast for those statuses. Comes back by itself once the server answers after being seen down
  (no reload loop when it never stopped). Plain 500 on one request keeps its toast. A page whose
  code fails to load checks the server first: unreachable = maintenance page (was "A new version is
  available" during a restart), reachable = new version.
- [x] Server maintenance page served even when the database is unreachable (anonymous language).
- [x] Admin › Server: start / stop maintenance by hand (confirm dialog). Setting `maintenance`
  (`{"since", "by"}`) in `app_setting`: survives restarts, read by every API process at each 2 s
  sample, before the automatic one. `GET/PUT /api/admin/maintenance`. `MaintenanceOut` gains
  `reason` ("sync" / "admin") and `by`; `game_id` nullable. Admin banner per reason. 503 message
  generic. `TCG_MAINTENANCE_ENABLED=false` now only turns the automatic mode off.
- [x] Data sync: "Automatic updates" schedule collapsible, closed by default, remembered per browser
  (`tcg.scheduleOpen`), kept open with unsaved edits ("Not saved" badge).
- [x] Android: `MaintenanceOut.gameId` nullable, `reason`, `by` (HealthTest), 0.17.2.
- [x] Versions: server 0.29.0 (new admin feature, API fields). Android 0.17.2.
- [x] `.env.example`: `TCG_MAINTENANCE_ENABLED` note. No new variable.
- [x] Verified: 336 backend tests (new: admin start/stop + precedence + reload from DB, page without
  database), ruff, alembic check, web build / oxlint / i18n, Android HealthTest (4/4). Live (API on
  port 8023, Playwright): Server page start / stop with banner, users 503 + maintenance page, admin
  maintenance kept across an API restart, API stopped mid-session = maintenance screen then back by
  itself, schedule folded, deck header and single view switch.
- [ ] User: try Admin › Server maintenance on the next dev image; release Android 0.17.2 with server 0.29.0.

### Magic companions in the format check (user, 2026-11-21)
Branch `2026-11-21-002-mtg-companion-check` from `dev`. Same unreleased server 0.29.0 (no bump), no
Android change.
- [x] Companion section for Magic decks (user's choice over "any companion in the sideboard", which
  flagged a Lurrus boarded in as a plain card): one card, outside the deck; constructed: counted in
  the sideboard's 15 and in copy limits; commander formats: outside the 100, within the commanders'
  color identity; its legality checked. Import "Companion" header (MTG Arena) goes there, export
  writes a "Companion" block. Companion cards in the main deck or sideboard are ordinary cards.
  Errors `companion_count` (more than one), `not_companion`. No migration (section is text).
- [x] `deck_rules._check_companions`: the companion (the 10 Ikoria ones, by front face name) in the
  Companion section must have its condition met by the starting deck (main deck + commanders): Gyruda even /
  Obosh odd / Keruga 3+ mana values of nonland cards, Lurrus permanents 2 or less, Jegantha no repeated
  mana symbol, Kaheera creature types (changeling passes), Lutri singleton, Umori one shared card
  type, Yorion 20 over the minimum (never in exact-size formats), Zirda permanents with an activated
  ability (rules text, basic land types pass; noted as text-based). Modal double-faced / transforming / adventure cards use the front face, split cards both
  halves. Unknown "Companion —" cards and missing mana values go to "Not verified".
- [x] Issue `companion` (params `rule`, `names`, `size`), web text per rule in fr/de/es; the
  "not_modelled" note now only names other special deck rules.
- [x] Verified: 337 backend tests (new `test_companions`, companion export / import round trip),
  ruff, web build / oxlint / i18n. Not tried live (no Magic catalog on the test database).

### Decks: double-faced cards turn over (user, 2026-11-21)
Branch `2026-11-21-003-deck-card-backs` from `dev`. Same unreleased server 0.29.0, no Android change.
- [x] `DeckEntryOut.back_image` (back of the printing whose picture is shown: allocated copy's, else
  the card's) and `DeckLineOut.back_image` (the line's printing), from `catalog.back_image_link`.
- [x] Deck images view and Add cards image results get the flip button of `CardImage`, as in
  Collection and Catalog. The Add cards tile is a clickable div (role button, Enter / Space) instead
  of a `<button>`, so the flip button can sit inside without adding the card. List views keep their
  small thumbnails without flip.
- [x] Verified: deck tests (new `test_double_faced_cards_show_their_back`), ruff, web build / oxlint
  / i18n. Not tried live (no Magic catalog on the test database).

### Decks: "Not verified" only about the deck (user, 2026-11-21)
User: notes like "Not checked: cards with other special deck rules" are useless when nothing is wrong.
Branch `2026-11-21-004-deck-check-notes` from `dev`. Rule: a note must be about cards in the deck or
a check the format's data cannot make (and could hide a real problem).
- [x] Removed: `not_modelled` on every Magic deck, `special_rules` (Pokémon, Yu-Gi-Oh!), the
  "checked from rules text" notes (`pair_by_text`, `zirda_by_text`), and the notes repeating an
  issue already shown (`color_identity_unchecked` next to "Choose a commander" / oathbreaker,
  `domains_unchecked` next to the missing Riftbound legend).
- [x] `not_modelled` now only when the deck holds Attraction / Contraption cards, naming them.
- [x] Kept: legality / stage / mana value unknown (named cards), unknown companion, ban lists not in
  the data (Riftbound, Sorcery, GLC), Pauper Commander rarity.
- [x] Verified: deck tests (a sound Standard deck has no note), ruff, web build / oxlint / i18n.


### Report server 0.29.0 + Android 0.17.2: deck ownership, shopping lists, phone language (user, 2026-11-21)
Branch `2026-11-21-006-deck-shopping-lists` from `dev`. Server 0.30.0 (new tables, API, dependency
`fpdf2`), Android 0.18.0 (new tab). No Dependabot pull request open.
Decisions (Q&A 2026-11-21): badges count copies other decks hold as missing; missing cards to the
Collection with a "Without price" filter; shopping lists stored on the server per user, deleted only
from the app, never automatically; PDF made on the server (`fpdf2`).
- [x] Decks: `DeckOut.copies` / `owned` (allocated to the deck or free in the collection) /
  `allocated`; badges "X/Y cards owned" and "X/Y cards in the deck" on deck cards and header.
  `services.decks.stocks` computes every deck of the list in two queries (`stock` uses it).
- [x] Shopping list: `GET /api/decks/{id}/shopping` (preview) and `/shopping/download?format=txt|md|pdf`
  (check list in the user's language; `decks.line_missing` splits a card's missing copies by line,
  printing first). PDF with built-in fonts: Latin-1 only, other scripts become "?" (English names and
  fr/de/es translations are fine).
- [x] Send to the app: `POST /api/decks/{id}/shopping-list` copies the missing cards into
  `shopping_list` / `shopping_item` (migration `f7b1d4e8a953`; list kept when the deck is deleted).
  `/api/shopping-lists`: list, detail, `PATCH .../items/{id}` `{bought}`, `DELETE` (app only, no web
  button). Ticking only marks bought. Items keep `card_id` / `printing_id` so ticking could add the
  card to the collection later (user: decide after trying it).
- [x] Android: "Lists" tab (Decks module only): lists with bought / copies and "Complete", detail
  with check boxes (optimistic, back to the old state on error), delete after a confirmation.
- [x] Deck rename: input + Save joined, Cancel apart as a ghost button (the plain Cancel button had
  the card's color, so Save looked square on the right).
- [x] Set symbols: `SetIcon` component; Magic's black Scryfall symbols get `zukan-ink` (inverted on
  the dark theme, chosen or system) in Binder, binder page and card printings. Other games' colored
  symbols keep the white backing on card printings.
- [x] Finance: `GET /api/collection?no_price=true` (same price as the sort: manual, else the user's
  source); Collection "Without price" toggle (`?noprice=1`); "N without price" on Finance and the
  Dashboard links there (with the game).
- [x] Language: `user.language_chosen` (migration: true for accounts not in English; English ones
  cannot be told from the default). Not chosen, the server sets the account's language (user:
  "OS language if available in Zukan, else English"): `auth.ui_language` takes the first language
  of the request's `Accept-Language` (by weight) the interface has, else "en", on `GET` / `PATCH
  /api/auth/me`. Browsers send it; the Android app sends the phone's system locales (interceptor,
  `acceptLanguage`, five at most). Clients apply the account's language; Android clears its
  per-app language when not chosen. `PATCH {language_chosen:false}` forgets the choice.
  Settings: "Phone language" (Android) / "Browser language" (web).
  Root cause: since Android 0.14.0 the account's `language` (default "en") was always applied.
- [x] Not done: shopping lists in export bundles (lists are short-lived, the bundle import would need them too).
- [x] Versions: server 0.30.0, Android 0.18.0. `.env.example`: user agent 0.30.0 (was 0.28.0). No new variable.
- [x] Verified: 345 backend tests (new `test_shopping`: badges with another deck's allocation, files,
  list CRUD + other user, nothing to buy; `test_language`: Accept-Language parsing and choice;
  `no_price` in `test_finance`), ruff,
  alembic upgrade / check / downgrade, pip-audit; web tsc / oxlint / build / i18n / API types / npm
  audit; Android unit tests (new `ShoppingTest`, `LanguageTest`), assembleDebug, lintDebug. Not
  tried live.
- [ ] User: try on the next dev image (Magic catalog needed for symbols and decks); release Android
  0.18.0 with server 0.30.0 (older apps ignore `language_chosen` and keep the account's language).


### Report server 0.30.0 + Android 0.18.0: deck value, one box per copy, other languages (user, 2026-11-22)
Branch `2026-11-22-000-deck-value-shopping-copies` from `dev`. Server 0.31.0 (migration, API),
Android 0.19.0. No Dependabot pull request open.
Decisions (Q&A 2026-11-22): deck value as 3 numbers (allocated copies at their price + the other
copies at the cheapest price = total); Scryfall languages gaps handled by an "Other language…"
choice in the pickers.
- [x] Decks: `DeckOut.value` (`services/deck_value.py`): `allocated` = allocated copies at their
  item's price (manual, else its printing and finish, as the collection value; never more per card
  than the deck asks for), `rest` = the other copies at the cheapest finish of the line's printing,
  or of any printing of the card for lines of any printing, `total`, `unpriced` copies, `currency`
  of the user's source for the game. List: one price query for all decks. Web: value badge in
  `DeckCount` (list and header), "Deck value / Allocated / To get (cheapest)" line on the deck page.
  Android has no deck screens: nothing there.
- [x] Shopping lists, one box per copy: `shopping_item.bought` is now the number of copies bought
  (migration `a8c2e5f9b064`, ticked lines become all copies; check 0 ≤ bought ≤ quantity).
  `PATCH .../items/{id}` takes `{bought_count}` (clamped), or `{bought}` (all / none) from older
  apps; items send `bought_count` and `bought` (all copies). Files: `[x][ ][ ] 3 Card Name` in
  .txt, PDF draws a box per copy (10 per row, then wraps). Markdown (user, after review): one
  task per copy, `- [x] Card Name · SET 1 (1/3)`, so Markdown apps (Obsidian, GitHub) keep real
  boxes to tick; a single copy has no `(1/1)`.
- [x] Android: list page rows `[x][ ][ ] 3 Card Name` (4 boxes per row, then wraps); a box ticks
  the copies up to it or unticks from it, the row ticks all / none; progress counts copies. The
  app sends `bought` too, for servers before 0.31.
- [x] Android: no mascot on a shopping list's page (`ScreenHeader(mascot = false)`); the Lists
  tab keeps it.
- [x] Magic languages: Scryfall has no French record for any INR card (Captivating Vampire INR 374
  is English only, at 100, 374 and 484), so the set rule of `learn_language` / scan offers could
  not help. Web `StockDialog` and Android `ResultPanel`: "Other language…" shows every language of
  the game. The server already stored any game language on the copy; the printing still learns a
  language only when its set has it (unchanged, avoids one user's mistake showing to everyone).
- [x] Versions: server 0.31.0, Android 0.19.0. `.env.example`: user agent 0.31.0. No new variable.
- [x] Verified: 347 backend tests (new `test_deck_value`; `test_shopping`: copy boxes in files,
  `bought_count` clamp, legacy `bought`), ruff, alembic upgrade / downgrade / upgrade / check; web
  tsc / oxlint / i18n / API types; Android assembleDebug + unit tests (`ShoppingTest`: copies, old
  servers). Not tried live.
- [ ] User: try on the next dev image; release Android 0.19.0 with server 0.31.0 (Android 0.18.0
  still ticks whole lines on 0.31.0).


### Report server 0.31.0 + Android 0.19.0: dark badges, deck value, frontend audit (user, 2026-11-22)
Branch `2026-11-22-001-dark-badges-frontend-audit` from `dev`. Server 0.32.0 (move API, behavior
fixes), Android unchanged (0.19.0). No Dependabot pull request open.
Audit: `zukan-server-frontend-audit-2026-11-22.md` (15 findings, F01–F15, source `25352cd`), all
confirmed against the code and fixed.
- [x] Dark theme badges: `.badge-ghost` / `.badge-neutral` (base-200 / chocolate on base-100) and
  the plain badge's border were near invisible. `index.css`, dark theme only: filled with base-300,
  plain badge border base-300; outline, dash and soft badges unchanged.
- [x] Decks: value badge `badge-info` (blue) on `/decks`; on a deck page `DeckCount showValue={false}`,
  the "Deck value / Allocated / To get" line alone shows it.
- [x] F01 health loop: a failed health check no longer invalidates itself; other failures share
  one check (`cancelRefetch: false`). Health every 15 s, after failures 30 s then 60 s (±20 %);
  maintenance page polls one at a time, 5 s up to 30 s. Live: 1 health request in 2.5 s on 503
  (audit: 380).
- [x] F02 search: pending search uses the latest callback, dropped on unmount or URL change;
  `useUrlState.set` builds from the current URL. Game change keeps the typed text.
- [x] F03 logout: checks the answer; failure (not 401) shows "Logging out failed: you are still
  signed in" and keeps the session; button disabled while pending.
- [x] F04 refresh: only 401/403 from `/api/auth/refresh` end the session; 429/5xx return that
  status, no answer is a network error (maintenance check), user stays signed in.
- [x] F05 images: `layout.write_atomic` / `copy_atomic` (unique `mkstemp` names ending `.tmp`, mode
  0644; images, symbols, default pictures); per-key in-process lock for card downloads, assets and
  thumbnails (one download / encode per key); write errors logged, no 500.
- [x] F06 `CardImage`: failures remembered per link (front and back apart); new card: front up.
- [x] F07 catalog, collection, quick search and deck search pass React Query's abort signal.
- [x] F08 `GET /games/{id}/sets`: languages aggregated for regional sets only; `useSets` gcTime.
- [x] F09 `Select`: labels normalized once, options rendered 100 at a time (more on scroll or
  keyboard).
- [x] F10 recharts in `PriceChartLines` (lazy): no data, no chart library; dashboard with only zero
  values has no data.
- [x] F11 flipped thumbnails ask `face=back&size=thumb`; the API thumbnails backs (not SVG);
  `asset_file` never returns `<stem>.thumb.webp` as the full back.
- [x] F12 `lib/storage.ts` (`readStored`, `store`): theme, regions, stock language, views,
  schedule editor work with storage refused.
- [x] F13 decks / binder pages: formats, deck and binder queries only with the module.
- [x] F14 card page sort: own keys only (`Object.hasOwn`). Live: `?sort=__proto__` renders.
- [x] F15 `POST /decks/{id}/cards/move`: `to_section` (copies to another section, one transaction,
  allocations kept, merged; copies past the line maximum stay); `to_printing_id` left out = same
  printing (null: any). Web section moves use it (was two PUTs).
- [x] Versions: server 0.32.0. `.env.example`: user agent 0.32.0. No new variable.
- [x] Verified: 348 backend tests (section move, concurrent writers, back thumbnail), ruff; web tsc,
  oxlint, i18n (792), build (chart in its own lazy chunk); headless Chromium on vite dev against
  the local 0.31.0 server: dark badge colors, F01 count, F02 URL, F14.
- [ ] User: try on the next dev image (dark badges, deck page, moving cards to the sideboard).


### Report server 0.32.0 + Android 0.19.0: Android audit (user, 2026-11-23)
Branch `2026-11-23-000-android-audit-fixes` from `dev`. Server unchanged (0.32.0), Android 0.20.0.
No Dependabot pull request open.
Audit: `zukan-android-audit-2026-11-23.md` (18 findings, A01–A18, source `25352cd`), all confirmed
against the code (Android unchanged since).
Decisions (Q&A 2026-11-23): card details as a sheet over the current tab (no jump to Scan); shopping
boxes 48 dp, one per copy up to 8, then a stepper; HTTPS by default and a warning for an HTTP identity
provider; tokens encrypted with an Android Keystore key (no permission, nothing asked); Collection
and Search keep their state in ViewModels.
- [x] A01/A02/A04 sessions: tokens belong to a session generation; old clients never read a newer
  session's tokens, calls of an ended session are cancelled; a refresh saves only if its session and
  refresh token are still current; only 401/403 from the refresh endpoint end the session.
- [x] Keystore: access/refresh tokens AES-GCM encrypted in DataStore (plain ones migrated).
- [x] A09 settings updated inside one DataStore transaction.
- [x] A03/A10 scanner reset on logout / server change; identify and card jobs cancelled, late
  answers dropped.
- [x] A05/A06 card details sheet over Collection / Search: copy's condition, language and finish;
  Remove follows the selected variant; no camera permission needed.
- [x] A07 Collection / Search ViewModels: one query key, pages committed after success, state kept
  across tabs; collection refreshed on resume; value 0 for a game without cards.
- [x] A08/A15 shopping: per-item ordered writes, rollback of the failed item only; 48 dp boxes up to
  8 copies, stepper above; TalkBack states.
- [x] A11/A12 camera and OCR: guarded camera start (front camera fallback, error with retry), frames
  kept open until ML Kit finishes; camera off after 10 s on a result, torch off, viewfinder
  animation only while identifying.
- [x] A13 updates: HTTPS only, byte cap, temp file, prompt cancel, APK package / version / signature
  checked before install.
- [x] A14 contrast, A15 condition radio state, A16 camera text (en/fr/de/es), A17 Guava 33.8.0 (advisory fixed in 33.7.2),
  A18 SSO after process death; HTTPS default; HTTP identity provider warning; thumbnails in Search
  and printing picker; providers and health loaded together.
- [x] CI: `android-dependencies.yml` submits the resolved release runtime graph (Gradle dependency
  submission) on `main` and weekly, so Dependabot alerts cover transitive Android dependencies.
- [x] Versions: Android 0.20.0. Server unchanged; `.env.example` unchanged (no new variable).
- [x] Verified: Android lintRelease (0 errors; PluralsCandidate, ObsoleteSdkInt and the ScanScreen
  safe call fixed; left: newer library versions for Dependabot, AppBundleLocaleChanges and
  ChromeOsAbiSupport as before), 84 unit tests (68 before; new `ApiClientSessionTest` session races,
  `ListPagerTest`, `SettingsPrefsTest`, shopping item merge, update size caps / HTTPS, ServerUrl
  HTTPS), assembleDebug, assembleRelease (unsigned, 17.7 MB); Guava 33.8.0 resolved. Not tried on a
  phone.
- [ ] User, on a phone: card from the collection (Played copy, Remove takes the PL one) and from
  search with camera refused; account / server change while scanning (no old result or Undo);
  camera busy in another app; TalkBack on conditions and shopping boxes; an update download
  (signature check); an HTTP server now needs `http://` typed.
- [ ] User: release Android 0.20.0 (works with server ≥ 0.31; older stored tokens are encrypted at
  the first start, nobody is logged out).

### Report server 0.32.0 + Android 0.20.0: Field Journal UI rework (user, 2026-11-23)
Design direction "01 Field Journal" chosen by the owner (review package of 2026-11-23, brief
IMPLEMENTATION-PROMPT + SPECIFICATION + FUNCTION-PRESERVATION.csv). Every existing function is kept;
controls may move. Checklist: `docs/ui-rework/function-preservation.md`.
Decisions (Q&A 2026-11-23): one branch and one PR; Catalog filter column keeps the real catalog
filters only (no condition/finish/language there, no backend change); "Dashboard" renamed
"Overview" (route `/` unchanged); full redesign of every page, inner workflows unchanged; bundled
Nunito/Inter and original logos (already identical to the design assets).
- [x] Shell: 240px chocolate sidebar, 180px signature, groups Collection / Workspace /
  Administration (admin only, modules gated as before), paper top bar with a labelled catalog
  search, language, theme, account; mobile drawer + bottom bar (Overview, Collection, Catalog,
  More); shared PageHeader / Panel / Metric / FilterColumn / EmptyState.
- [x] Catalog and Collection: persistent filter column (sheet on mobile, values kept in the URL),
  search with result count, game attributes in a labelled expandable group, auto-fill image grid,
  Add copies from catalog tiles, quick +/- separate from Edit.
- [x] Card page: breadcrumb, artwork, identity and pricing, one stock action, tabs Printings /
  Prices / Details; stock and item dialogs restyled, logic unchanged.
- [x] Overview: three metrics, two-column panels (top cards, games, value history, recent changes
  with undo, movers, admin sync status); one empty-state panel for a new account. Finance panels.
- [x] Binder, Decks, Import / export, Settings, admin pages, Login, About, errors restyled.
- [x] Versions: server stays 0.32.0 (not released to main yet), Android unchanged 0.20.0;
  `.env.example` unchanged (no new variable).
- [x] User requests mid-way: the sidebar never scrolls away on large screens. It is as high as
  the screen and stays in place: logo band on the top bar's line, whole menu (36px items on
  large screens, 44px on phones), Android app / version / About at the bottom. A menu too long
  for a short screen scrolls by itself, no scrollbar shown.
- [x] User request mid-way (a user's idea): card page links the previous and next card of the
  set (PBL 042 → PBL 041 / PBL 043), names in the user's language, open tab kept. New
  `GET /api/printings/{id}/neighbors` (printed collector-number order, ties by id; set pages of
  the catalog search stop at 200 cards, too few for large sets); `tests/test_neighbors.py`.
- [x] User report: card pages lose their own catalog search (the top bar's search is on every
  page; adding copies stays on the card page and on catalog tiles); legality shown as format
  badges: green ✓ legal, orange ! restricted / limited / semi-limited, red ✕ banned /
  forbidden and red ✕ when not legal there (Magic and Lorcana `legalities`, Pokémon `legal`, Yu-Gi-Oh!
  `banlist` with TCG / OCG / GOAT); Overview in two independent columns (no panel stretched
  next to a long recent-changes list).
- [x] Settings: Appearance (light/dark) shares the top bar's saved theme (`lib/theme.ts` store).
  Light `warning` darkened to #8f5f00 (5.1:1 as text); no gold text on cream.
- [x] Verified: web build, oxlint, i18n check (882 texts, en/fr/de/es), backend 348 tests. Local
  deploy (branch image `local-field-journal`) with admin and a disposable user (created, then
  deleted): the user sees no admin group and is sent home from `/admin/*`, modules off hide
  Binder/Decks, new-account overview panel; catalog Add copies → stock dialog → add, overview
  shows it, Undo restores; import Check file reports a bad row and imports nothing; logout/login.
  Desktop 1440 and phone 390: drawer and filter sheet close with Escape, focus goes back, no
  page-wide horizontal scroll. Light and dark.
- [ ] User: review on the local deploy; 200% zoom and a screen-reader pass were not done.

### Docker prod 0.32.0 warnings (user, 2026-11-23)
Two oxlint `react(only-export-components)` warnings in the CI checks of the Docker prod run
(component files also exporting a constant or a hook, which breaks fast refresh).
- [x] `LEGALITY_KEYS` moved from `components/Legality.tsx` to `lib/attributes.ts`;
  `useTopItems` from `pages/dashboard/Widgets.tsx` to `pages/dashboard/queries.ts`.
- [x] oxlint 0 warnings, tsc, i18n check, build. No behavior change, no version bump (goes with
  the next version).
### Report server 0.32.0 + Android 0.20.0: connecting fails with NetworkOnMainThreadException (user, 2026-11-23)
Branch `2026-11-23-003-android-connect-main-thread` from `dev`, pull request into `dev`.
- [x] HIGH: connecting to a server crashed with `android.os.NetworkOnMainThreadException` (since 0.20.0).
  Cause: `SessionViewModel.connect` replaces the client after the redirect check; `ApiClient.close()`
  then ran `connectionPool.evictAll()` on the main thread, and closing the pooled TLS connection
  writes to the network (close_notify). Same path on logout, expiry, disconnection and server change.
  Fix: `close()` still ends the session and cancels calls at once, the pool closes on OkHttp's
  background threads. Test `closeShutsPooledConnectionsInTheBackground`.
- [x] Dependabot #79 (android group: Gradle 9.9.2, Compose BOM 2026.11.01, CameraX 1.7.0, AGP 9.5.2)
  and #78 (web group: react-query 5.108.1, i18next 27.2.2, react-i18next 18.0.3, react-router 8.5.2,
  recharts 3.11.0) retargeted to this branch and merged. Compose 1.13 (BOM 2026.11.01) needs the
  37.1+ APIs: compileSdk 37.2 (`release(37) { minorApiLevel = 2 }`, targetSdk stays 37), CI workflows
  install `platforms;android-37.2`.
- [x] Versions: Android 0.20.1, server 0.32.1 (web dependencies ship in the server image);
  `.env.example`: only the `TCG_USER_AGENT` example follows the version (no new variable).
- [x] Verified: Android unit tests, lintRelease, assembleDebug (not on a phone: the crash needs an
  HTTPS server); web build (tsc + vite), i18n check
  (887 texts), oxlint 0 warnings (with #77 merged in).
- [ ] User: try connect / login / logout / server change on a phone, then release Android 0.20.1.

### Report server 0.32.0 + Android 0.20.0: undo speed, Finance singles, shopping lists for everyone (user, 2026-11-25)
Branch `2026-11-25-000-shopping-lists-core` from `dev`, pull request into `dev`. No Dependabot PR open.
- [x] Overview "Last modifications": Undo waited for every panel of the page to load again
  (value, value history, movers, top cards) before the row changed and the buttons came back.
  The server undo was already fast (one item). Now the row is struck out at once (optimistic,
  rolled back on error), the panels refresh in the background, only the row being undone is busy.
- [x] Finance: "Most expensive cards" ranks by the price of one copy (singles), no longer by
  the item's total value. New "Most valuable multiples": printings owned in 2+ copies (any
  finish, condition, language), by the value of all their copies (`FinanceOut.stacks`, top 10).
- [x] Shopping lists, a core feature (spec `zukan-shopping-list-prompt.md`). User choices: a
  list stays as a standalone list when its deck is deleted or its set unfollowed; cards are
  added from the list page and from the card page; Finance multiples grouped per printing; on
  refresh, fewer copies missing removes ticked copies first.
  - Every signed-in user, no module: `Shopping list` in the web menu next to Catalog, `/api/
    shopping-lists` on `CurrentUser`, Android Lists tab always shown. Owner checks on every
    route (404 for others' lists, items and files).
  - Standalone lists: `POST /api/shopping-lists {name, game_id}` (may stay empty), rename,
    add a card (`POST …/items {card_id, quantity, printing_ids}`), change copies / editions /
    ticks (`PATCH …/items/{id}`), remove (`DELETE …/items/{id}`), delete the list.
  - Editions: new `shopping_edition` table (accepted printings with their set and number kept);
    none = any edition. "2 Lightning Bolt from A or B" = two copies in any mix.
  - Linked lists: one per owner and source (partial unique indexes on `(user_id, deck_id)` /
    `(user_id, binder_id)`; a second request at the same time waits on the index then updates).
    `POST /api/decks/{id}/shopping-list` (Decks module) and new `POST /api/binder/{id}/shopping-list`
    (Binder module) answer `{status: created|updated|deleted|nothing, list}`:
    no list + nothing missing → "Nothing to buy", no list; no list → made and opened on the web;
    list + missing → rebuilt, same id and name; list + nothing missing → deleted.
    `DeckDetailOut` / `BinderDetailOut.shopping_list_id` pick Create list / Update list.
  - Deck lines: Decks' own `line_missing` result (states, printing lines, allocations across
    decks stay in Decks). Followed set lines: the whole Missing checklist, one copy per printing
    with no matching copy, with the set's language and finish (`shopping_item.language/finish`).
  - Refresh (`services.shopping.refresh`): same requirement (card, editions, language, finish)
    keeps its ticks; `source_quantity` (asked at the last refresh) lowered by n removes n ticked
    copies first; new copies unticked; manual extras removed; refreshing again changes nothing.
  - Exports of any saved list: `GET /api/shopping-lists/{id}/download?format=txt|md|pdf`, with
    editions, language / finish, copies and ticks, one box per copy (one Markdown task per copy).
    The deck's preview / download endpoints and its dialog are gone (one button now).
  - Migration `b3d7f1a9c206`: ids, items and ticks kept; each item's printing becomes its
    edition; a deck with several lists (ambiguous source) → all of them standalone. Downgrade
    puts the first edition back.
  - API compatibility with released Android (0.19–0.20): `printing_id`, `set_code`,
    `collector_number`, `bought`, `bought_count` still sent (several editions: `set_code` holds
    "M10 146 / 2X2 117"); the app ignores the new fields.
  - Web: `/shopping` (lists with progress and source), `/shopping/:id` (rename, catalog search,
    copies −/+, edition picker, a box per copy, Update list, .txt/.md/.pdf, delete); deck page and
    followed set page: one Create list / Update list button; card page: Add to shopping list
    (existing list of the game or a new one, copies, editions, default the printing shown).
  - Android: Lists tab for every account; editions, language / finish and source shown; an open
    list reloads on resume and closes when gone on the server.
- [x] Versions: server 0.33.0, Android 0.21.0 (0.32.1 / 0.20.1 already on main);
  `.env.example`: only the `TCG_USER_AGENT` example follows the version.
- [x] Verified: backend tests (incl. new `test_shopping.py`: acceptance checks 1–4, concurrent
  double sync, isolation, 403 without module; Finance singles / multiples), Alembic upgrade →
  `alembic check` → downgrade → upgrade on legacy rows; web tsc + build, oxlint, i18n check
  (917 texts, en/fr/de/es); Android unit tests. Local run (branch server + built web, seeded
  catalog, French UI, no module): new list, add from search and from the card page, two editions,
  one ticked copy in .md/.txt; deck Create list → opens it, Update list keeps it, all owned →
  list removed and back to the lists; Overview Undo strikes the row at once.
- [ ] User: try on the local deploy and a phone; Android older than 0.21 without the Decks module
  still hides the Lists tab (the server now allows it).

### Report server 0.33.0 + Android 0.21.0: Japanese Pikachu names, web UI audit (user, 2026-11-25)
Branch `2026-11-25-001-pokemon-jp-names-web-audit` from `dev`, pull request into `dev`. Server 0.34.0,
Android unchanged (0.21.0). No Dependabot pull request open.
Audit: `zukan-web-ui-audit-2026-11-25.md` (source `b595318`, F1–F3, P1–P4, translation table).
- [x] Japanese Pikachu read "ピカチュウ (Salamèche)" in French. Cause: Korean / Traditional Chinese /
  Thai / Indonesian cards joined stored printings by set code + number only; promo sets (`sea:M-P`,
  M-P, SV-P…) number differently per source, so another species' Latin names landed on the stored
  card (local data: `en:fuecoco` had fr "Pikachu", `en:bulbasaur` "Germignon"). Partial syncs only
  add names, and `load_names` kept an arbitrary one of several. Fix: `provider.same_card` refuses a
  join by number when both cards have English names that differ (spelling aside); `load_names`
  keeps the first stored name of a language (as `names.display_name`).
- [x] Cleanup: migration `c4e8a2d6f317` drops card-level Latin names (en/fr/de/it/es/pt) of
  `pokemon-asia` / `pokemon-china` cards; Pokémon `catalog_version` 12 runs the next sync of each
  Pokémon game in full and writes them again, joins checked. Until that sync, Asian cards show no
  Latin translation (Japanese / Chinese names unchanged).
- [x] S10b 028 had a Japanese picture but no `ja`: TCGdex lists no Japanese cards for S10b, its
  printings come from Traditional Chinese data. pokemon-card.com pictures (`official_jp`) now add
  `ja` to the printing's languages.
- [x] F1 decks: entries get `held_elsewhere` (missing copies owned but held by other decks) and
  `to_get` (not owned at all). Deck rows / tiles: "To get n" (red) and "In other decks n" (orange)
  instead of "Missing n"; header "Deck requirement · Assigned here · Still needed" + "Held in other
  decks"; count badge "Assigned here: x/y"; Add cards counts shown on phones too.
- [x] F3 decks: `DeckLineOut.held` (copies set aside per printing they really are,
  `decks.line_held`): a line asking for M10 189 holding DOM 168 shows "Set aside: DOM 168".
- [x] F2 import: `RowError` / `ImportErrorOut` gain `code` + `params` (every CSV / bundle check, stock
  errors via `StockError.code`); web translates them (`pages/importErrors.ts`), English `message` as
  fallback. Summary "Problems found: n · Rows checked: n" (no shared plural).
- [x] P1 images: `size=small` (120 px WebP, `.small.webp`) for list rows (catalog list, Finance, binder,
  shopping, deck rows, copies dialog, Add cards list); `size=thumb` (400 px) kept for grids and
  Android. Icons (`/api/sets/{id}/icon`, rarity, color, text symbols) take `size=small` (64 px copy of
  bitmaps, SVG unchanged). Live: 6 kB instead of 35–40 kB per list thumbnail.
- [x] P2 search: Enter searches at once (live: fetch 75 ms after the key instead of 250–300 ms),
  debounce 250 ms, spinner while text is pending; catalog pages fresh 30 s, stock changes refresh
  them (`cards` added to `useInvalidateStock`). `/api/cards` sends `Server-Timing` (filters, count,
  page, prices, names, shown, set_languages, owned). Local copy of the test data, "pikachu", warm:
  count 2–5 ms, page 34–37 ms (printings of 50 cards), prices 13–17 ms, rest ≤ 8 ms each, ~75 ms
  total: no single stage to fix, no index change.
- [x] P3 collection edit: the row takes the PATCH answer at once, other views refresh in the
  background.
- [x] P4 startup: Overview's 30-day change comes from the chart's history (all games, ≥ 30 days),
  one request less; Android release asked once the browser is idle. Fonts and chart library not
  changed (open: needs measuring).
- [x] Translation table: all rows applied (deck header / badge, "En collection", shopping empty state
  fr/es/de with the button's name in quotes, "Copies bought: x/y", import summary and rows, missing page).
- [x] Versions: server 0.34.0 (API additions), Android unchanged; `.env.example`: only the
  `TCG_USER_AGENT` example follows the version.
- [x] Verified: backend 357 tests, ruff; Alembic upgrade → check → downgrade → upgrade (legacy rows:
  Asian Latin names dropped, international kept); web tsc, oxlint, i18n (956 texts), build. Branch
  server on a copy of the local test data (French UI): two decks one copy (To get 1 / In other decks
  1), M10-style line holding another printing, French import error, list `size=small`, Enter search,
  deck page at 390 px without horizontal scroll.
- [ ] User: after deploy, let the Pokémon Asia sync run (forced by `catalog_version`), then check S10b
  028 (French: `ピカチュウ (Pikachu)`, `ja` listed).

### Report server 0.34.0 + Android 0.21.0: Lists line wrap, Android parity with the web (user, 2026-12-03)
Branch `2026-12-04-000-android-parity-lists-wrap` from `dev`, pull request into `dev`. Server 0.34.1
(dependency updates only), Android 0.22.0. Dependabot #86 (AGP 9.5.3), #87 (web group, 9 updates) and
#88 (minimatch 11.0.10 in `web/tools/openapi`, security, was on `main`) retargeted to the branch and merged.
Gap study: Android called 25 endpoints, the web ~95. User choices: Shopping lists full, Search filters,
Card page, Decks, Binder, Overview / Finance, Account settings; **not** Collection editing (item dialog,
CSV / zip import, bundle export) and **not** admin pages. Navigation: a side menu (☰) like the web sidebar,
bottom bar unchanged.
- [x] Lists: long card names wrapped one letter per line ("Lugia VSTAR", "Champion of Dusk"): the copy
  boxes (up to 4 × 48 dp) and the edition column ("N'importe quelle édition") took the row's width
  first. Now name, translation, edition and language / finish use the whole width, boxes below.
- [x] Side menu (`ModalNavigationDrawer`, ☰ on each tab's header): Overview, Collection, Finance, Decks,
  Binder (with the module), Lists, Settings. Lists, decks and followed sets open each other (a deck's
  list, a list's deck or set). `ui/Env.kt` carries what these screens share.
- [x] Shopping lists: new list (name, game), rename, add cards by catalog search, copies −/+ and
  accepted editions, remove a card (⋮ per line), download .txt / .md / .pdf (share sheet), open the
  source deck or set, Update list; "Add to shopping list" on the card page (existing list of the game
  or a new one, copies, any edition or only this one).
- [x] Card page (under the card's tray): previous / next card of the set, decks holding the copies,
  price history per finish of the main market (30 d / 90 d / 1 y / all, Compose `Canvas` chart), card
  text and attributes with the game's symbols (`GameOut.symbols`), legality badges, artist.
- [x] Search: exact colors, game attribute filters (`GameOut.filters` + `/api/games/{g}/filters`,
  labels translated), order inside a set (best match, number, name), owned cards only.
- [x] Overview: value and its 30-day change, other currencies not added, cards with a price, most valuable
  cards, value over time (game, 30 / 90 / 365 d), price movers (24 h / 7 d / 30 d), games, recent changes
  with Undo. Finance: value, average / median, priced share, changes, value over time, breakdowns by game,
  card price, set, rarity, condition, language, finish, most expensive singles, most valuable multiples.
- [x] Binder: followed sets with progress, follow a set (language / finish), checklist (All / Missing /
  Owned, search), tick opens the card to add a copy, untick removes one after a confirm, filters,
  stop following, Create / Update shopping list.
- [x] Decks: decks per game, new deck (game, format), rename, format, delete; cards by section and type
  with To get / In other decks / Owned / Allocated badges, copies per line, set aside / give back /
  choose copies, printing and split off a copy, move to a section or make commander, add cards (section,
  owned only, "n in deck" / "Owned n"), import (preview, pick a card or leave out, section, replace) and
  export (set codes, copy or share .txt), deck value, format check with the ~55 rule messages in the
  app's language (`ui/DeckIssues.kt`; English server text for unknown codes).
- [x] Settings: optional modules (`available_modules`), email and password for local accounts only (SSO:
  provider's address and "Edit my profile", the IdP owns them), theme System / Light / Dark (stored on the
  phone), About (versions, data sources, trademark notices per game).
- [x] Texts: 387 new strings + 4 plurals in en / fr / de / es (`strings_parity.xml`, `plurals_parity.xml`),
  taken from the web's translations; French says "version" for a printing as the rest of the app.
  Server words (sections, card type groups, inks, domains) translated by `ui/Terms.kt`.
- [x] Versions: server 0.34.1, Android 0.22.0 (0.34.0 / 0.21.0 already on main); `.env.example`: only the
  `TCG_USER_AGENT` example follows the version (no new variable). No server code change.
- [x] Verified: Android 100 unit tests (new `ParityHelpersTest`, `ParityApiTest`), lintRelease (32 → 13
  warnings, the rest dependency notices and three two-count strings), assembleDebug; backend 357 tests;
  web tsc + vite build, oxlint 0 warnings, i18n check (956 texts) with the Dependabot updates;
  `web/tools/openapi` installs with minimatch 11.0.10. Not run on a phone or emulator (no local server
  with a catalog at hand).
- [x] Dev builds update the installed app (user: "Zukan dev" was blocked by the SSO): same id `fr.zukan.app`,
  name and SSO redirect as releases, release key in CI, version code just under the coming release
  (0.22.0 dev: 2199 > 0.21.0's 2100, < 0.22.0's 2200; dev builds of one version share it, so they
  update each other). Dev builds are downloaded from their GitHub pre-release and installed by hand;
  since 2026-12-07 their updater (automatic and from the settings) offers the release of their
  version or a later one (was release builds only, see the 2026-12-07 report).
  The old "Zukan dev" app can be uninstalled.
- [ ] User: try the app on a phone: Lists with long names, side menu, each new screen; French texts.

### Report server 0.34.0 + Android 0.22.0-dev: L'Album design for Android (user, 2026-12-05)
Branch `2026-12-05-000-android-album-design` from `dev` (PR #89 merged: the designer kit was built on
its tip `10b8980`), pull request into `dev`. Designer kit "Zukan GUI/Android GUI v2" (28 screens, 12 state
variants, light / dark, Compose starter and patch). User choices: every screen group; keep the side menu
(☰ opens it) and add the More tab. Presentation only: ViewModels, API calls and stock / reservation /
purchase writes unchanged. Versions stay server 0.34.1 / Android 0.22.0 (unreleased); `.env.example`
unchanged (no server change).
- [x] Starter applied as delivered (`AlbumComponents.kt`, `AlbumScreen.kt`, signatures, album strings,
  patch on MainActivity / Components / Search / Binder / ResultPanel).
- [x] Shared frame, built once: `PageTopRow` ("‹ Back" + ☰) and `ScreenHeader` (Nunito 32 sp, subtitle),
  `BackRow` on inner pages; 12 / 16 / 20 dp shapes; bordered `SettingsGroup` + `SettingsRow` (icon tile),
  `AlbumValueRow` ("label … value ›"), `AlbumStatusPill`, `OutlineAction`, `groupSegment` (one panel
  across lazy rows), `MessageCard` / `ErrorCard` / `Loading` restyled as the states page; 16 dp margins.
- [x] Navigation (`Navigation.kt`): Album / Catalogue / Purchases / More; More and the drawer share
  three groups gated by modules; Back goes to the parent (More or Album) then the Album.
- [x] Album home (ref. 01): hero panel with the latest cards and gold Scan, shelf of 3 + View all, decks /
  binder buttons by module, "Estimated value · source · currency ›" to Finance (other currencies under it),
  empty collection "Scan my first card".
- [x] Collection: count subtitle, search, "Filter by game" (names the game) + Gallery / List, "My copies"
  with sort and export, rows in one panel (reference · finish · language, −/+ and price kept); empty
  collection vs. empty filter told apart. Catalogue: same frame, results in one panel with "from" price.
- [x] Card page / add sheet (refs. 03, 08, 09, 32): identity panel, "My copies", "Prices by finish"
  (missing price: "Unavailable"), market links; printing / finish / language / condition as value rows
  opening pickers; quantity 1–99; "Estimated value of the addition" (unit trend × copies); Add / Remove.
- [x] Scan (refs. 04–06): page frame, game filter button and torch, camera in a 20 dp panel, compact
  status line, "Search by name" always shown; permission and camera error pages in the same frame.
- [x] Finance (refs. 12–15): one breakdown at a time ("Show: By game ›" picker), Rankings group opening
  Most expensive / Multiples / Price movers pages (Back closes them first). Overview inherits the panels.
- [x] Decks: bordered deck cards with "n of m cards set aside" progress; deck page with "game · format",
  format row, rules status pill, progress panel, Manage the deck (add, import, export, list). Binder:
  bordered set cards, set page with progress panel and the checklist in one panel. Purchases: lists with
  bought progress, list page with its progress panel and item cards.
- [x] Settings (ref. 24): Display first, label / value rows opening the existing sheets, App and About as
  navigation rows. Sign-in (ref. 26): theme's signature, "Sign in", gold action, outlined Change server.
- [x] Texts: 21 strings + 2 plurals in en / fr / de / es (`album_strings.xml`); 13 strings and 4 drawables
  no longer used removed (old logo, mascot, search picture, tagline…).
- [x] Verified: assembleDebug, 105 unit tests (new `AlbumTest`: tabs, module groups, Back, progress
  bounds, value of an addition), lintDebug (no new warning). Emulator: sign-in page in light and dark.
  Signed-in screens not captured: the local test server's Docker port forwarding answers nothing on
  this host (the API answers inside its container).
- [x] Album stuck on its spinner on the user's phone (2026-12-06, screenshot: no shelf, no value). The
  server answers both calls fast (checked on the test server); not reproduced here (no signed-in emulator).
  Shelf and value now load apart, each call ends after 20 s with "Try again" and its error text, and what
  was shown stays while reloading. If it happens again, the error text names the cause.
- [x] Home tab renamed (user, 2026-12-06: "Album" did not sound right): Home / Accueil / Start / Inicio in
  the bottom bar, side menu and More page (code names stay `album_*`).
- [x] Home spinner, root cause (2026-12-06, found with the new debug log on the emulator): Retrofit's
  `api` proxy is not equal to itself (equals goes to its handler). Screens key `LaunchedEffect` /
  `remember` on `api` (14 places, 9 screens): each redraw restarted the load and cancelled the call in
  flight; the home screen also dropped what it had loaded, so on a phone it never finished. `api` is now
  a plain delegating object (`object : ZukanApi by retrofit(http)`); test `ApiClientTest.apiEqualsItself`.
  The 20 s limit now really ends in "Try again" (a timeout is a cancellation: `withTimeoutOrNull`).
- [x] Logging system (user's spec, 2026-12-06), replacing the first `DebugLog.kt`: package
  `fr.zukan.app.log` (`ZLog` levels V/D/I/W/E with lazy messages and `time {}`, `ZTag`, `Redact`,
  `ImageCacheLog`); no direct `android.util.Log` left. Tags `Zukan.App/API/Auth/OCR/Database/Cache/Sync/
  Stock/UI/Performance/Error`. Dev builds: all levels; release: WARN/ERROR plus the start line, dev-only
  code removed (checked in the release dex: dev strings absent, warnings and errors present). Central
  redaction (headers, bearer, JWT, secret pairs, server host, query strings, e-mails), `LoggingTest`.
  New coverage: DataStore (settings diff, session saved/cleared, Keystore), picture cache summaries,
  list pages, OCR frame times (5 s summaries, slow frames), camera, cold start, slow calls, snackbar
  messages, crashes in every build. Doc: `docs/android-logging.md` (Fish commands, tags, levels, privacy).
- [x] Found with it on the emulator: each screen's first load ran twice (Compose replays ON_RESUME when a
  screen appears, the "reload on return" restarted the load just begun, cancelling it). `OnReturnToApp`
  (Common.kt) skips that first event; 9 screens use it. One load per visit, a reload on coming back.
- [x] Card page (user's screenshot, 2026-12-06): "This version" took half a two-column grid and the other
  half stayed empty (cheapest / dearest need every printing loaded: 1 of 57 here); a gold fill too.
  Now one row per figure in a bordered group like "Prices by finish". Value rows ("Finish … Holo ›")
  had their values starting mid-row: right-aligned now (label takes the rest, value up to 200 dp).
- [ ] User: on a phone, compare with the kit's references (320 / 390 dp, light / dark), text at 200 %,
  TalkBack, theme change with a sheet open; walk the RECETTE cases (add and undo two Foil, release one of
  four set-aside copies, tick a purchase, binder +1 for a new reference only, missing price, currencies).

### Report server 0.34.0 + Android 0.22.0-dev: maintenance, cleanup and refactor (user, 2026-12-06)
Branch `2026-12-06-000-maintenance-cleanup-refactor` from `dev`, pull request into `dev`. No Dependabot
PR open (#86–#88 already merged). Versions stay server 0.34.1 / Android 0.22.0 (unreleased);
`.env.example` unchanged (every setting already listed). User chose all tiers and Python 3.14.
- [x] Server: `core/values.py` (`parse_date` for 9 copies, `to_price` for 3), `core/cache.py` `TtlCache`
  for 5 catalog caches, `sources/base.check_gap_sets` shared by apitcg / tcg-api.eu, `api/deps.conflict`,
  one Pokémon `number_key`; deck detail / export / shopping group lines once (was cards × lines),
  deck and bundle import write lines in one upsert, `release_excess` and CSV set mode, catalog merges
  and bundle follows read once. Removed `display_names`, `SLUGS`, duplicate Yu-Gi-Oh! language list;
  `HTTP_413_CONTENT_TOO_LARGE`; Python 3.14 target (ruff py314). Kept: MTG `_plain` (lower vs casefold),
  MTG / Pokémon `_decimal` (keep zero prices), admin quota reads (3 sources).
- [x] Web: `Modal` / `ConfirmDialog` for 14 dialogs, global mutation error toast (39 copies), `cardQuery`
  / `usersQuery` / `meQuery.queryKey`, `formatChange` / `formatNumber` / cached `formatShare`, condition
  text colours in `CONDITIONS`, `FoldButton`, deck line dialogs in `pages/decks/LineDialogs.tsx` +
  `lines.ts`. Removed `@tailwindcss/forms`, `favicon-48.png`, unused exports. Not shared: the two "New …"
  dialogs (little left in common after `Modal`).
- [x] Android: `runCatchingCancellable` for 10 network calls (leaving a screen no longer shows an error),
  `LocalClipboard`, remembered `Env` / `imageUrl`, card extras load in parallel, `rememberReload` (8
  screens), `Loading()`, `OutlineBadge`, `shortDate`, `shareRows`, 8 duplicate string keys merged, 3
  unused strings and 6 unused declarations, ~170 unused imports; `DeckSheets.kt`, `ShoppingSheets.kt`,
  shared panels in `Components.kt`.
- [x] Verified: backend ruff + 379 tests; web tsc, oxlint, i18n check, build; Android compiles.
- [ ] Android `testDebugUnitTest lintDebug assembleDebug` run to finish; phone check (leave Shopping
  while loading: no error).

### Report server 0.34.1 + Android 0.22.0: dev builds update to releases, Dependabot, cleanup (user, 2026-12-07)
Branch `2026-12-07-000-dev-build-updates-dependabot` from `dev`, pull request into `dev`. Versions stay
server 0.34.1 / Android 0.22.0 (unreleased: main has 0.34.0 / 0.21.0); `.env.example` unchanged (no
server change).
- [x] Android: dev builds check for updates too (daily and Settings › "Check for updates"; the
  `!BuildConfig.DEBUG` gate is gone, with its "install by hand" note). `Versions.isDev`: a dev build
  (`0.22.0-dev`) is offered the release of its own version (`0.22.0`, version code 2200 > 2199) or a
  later one; the server only gives releases, so dev builds are never offered other dev builds. The
  installer check (same package, version, signing key) is unchanged: CI dev builds carry the release key,
  local debug-key builds get "invalid update". Test `devBuildsAreOfferedTheirRelease`.
- [x] Dependabot: #93 (web: i18next 27.2.10, recharts 3.11.3, plugin-react 6.3.1, oxlint 1.96.0,
  vite 8.4.1) and #94 (Gradle 9.9.3, Compose BOM 2026.12.00) merged through this branch. Kotlin held at
  2.4.21: CodeQL rejects 2.5.0 ("supports versions below 2.4.30"); `dependabot.yml` ignores Kotlin
  minor / major updates until CodeQL supports 2.5 (then remove the rule).
- [x] Cleanup sweep (after #91 little was left): web card page link `itemLink` shared by the dashboard
  widgets and Finance (was copied 5 times). No unused strings / declarations / exports, no deprecated
  APIs found in backend, web or Android.
- [x] Verified: Android 115 unit tests, lintDebug, assembleDebug; web oxlint, i18n check, tsc + build.
- [ ] User: install the next dev APK, Settings › Check for updates says up to date (0.21.0 is older);
  once 0.22.0 is released the dev build offers it.

### Report server 0.34.1 + Android 0.22.0: next scan slow after an add, SHM 250 read as BRR (user, 2026-12-10)
Branch `2026-12-10-000-scan-next-card-shm` from `dev`, pull request into `dev`. Server 0.34.2,
Android 0.22.1 (0.34.1 / 0.22.0 already on main); `.env.example`: user agent 0.34.2 only. No
Dependabot pull request open.
- [x] Android scanner, "next scan only starts once the Added message is gone": the user's screen
  recording showed the first card slow too (~9 s, "Scan now" offered), so the message was not the
  cause. Modern Magic cards (2023+, "0237 U", no "/" number) were only found steady by whole-text word
  overlap (≥ 0.6), which small rules text read differently each frame rarely reaches.
  `ScanStabilizer`: frames whose top lines (name, type line; lines now sorted by `top`) match are the
  same card too. "Already sent" compares the collector number, else those top lines (not the shared
  set code / © / rarity small print), and is forgotten once nothing is in view for `FORGET_EMPTY`
  frames. `restart()` on each return to the camera: the previous card's run no longer sends the next
  one on its first half-read frame.
- [x] Android: frames read before a result are dropped on return to the camera. The recording showed
  Faucon estafette read as "TLA 251", the number line borrowed (`withNumberLine`) from the previous
  card (Esprit errant, VOW 251), so the wrong card (Renforts du Lotus blanc, TLA 251) came back.
- [x] Android "Scan now": the next frame with text is sent with its picture (set symbol compare for
  Magic), falling back to the latest reading after 1 s. Dev-build log `frames held: …` / `sent` each
  time the stabilizer's reason changes.
- [x] Server, SHM 250 (Elsewhere Flask) shown as BRR 15 / 78: name-only match ordered printings newest
  first; the printed total only counted when equal to the catalog's (Shadowmoor is 302 with its promo
  for the printed 301). Printings now rank by how closely their set's size fits the printed total
  (`_total_distance`: equal, then fewest extra cards, then unknown, then too small). MTG parser reads
  "250/301" glued to the © line ("Inc250/301") and the total's 1 / 0 misread as l, I, |, O.
- [x] Tests: Android `ScanStabilizerTest` (same-set next card, same card kept, card taken away,
  noisy modern card, next card's own run); backend `test_old_frame_printing_by_printed_total`
  (fails on the old code with BRR 15).
- [ ] User: rescan the video's cards (VOW / TLA / ECL) and SHM 250 with the dev build.
