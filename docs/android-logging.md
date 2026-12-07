# Android logging and debugging

Zukan Android writes a structured log to Logcat: what the app does, the server calls, the
scanner and the errors. It is meant to be read live over ADB while reproducing a problem,
and to be attached to bug reports.

## Reading the log

The phone is connected over USB with USB debugging on. From Fish:

```fish
set PKG fr.zukan.app
# Everything the app writes, live
adb logcat --pid=(adb shell pidof -s $PKG) -v threadtime
# Only Zukan's own lines
adb logcat --pid=(adb shell pidof -s $PKG) -v threadtime | grep -E ' Zukan\.'
# Some parts only (any tags, any minimum level: V D I W E)
adb logcat --pid=(adb shell pidof -s $PKG) -v threadtime -s 'Zukan.API:D' 'Zukan.Error:W' 'Zukan.Sync:D'
# Save what happened, for a bug report
adb logcat -d -v threadtime | grep -E ' Zukan\.[A-Za-z]+ *:' > zukan-log.txt
```

`--pid` follows one process: after a crash or a restart of the app, run the command again.
The last command (`-d`) dumps what is in the phone's buffer, whatever the process.

## Architecture

All logging goes through one small package, `fr.zukan.app.log`:

| File | Role |
|---|---|
| `ZLog.kt` | `ZLog.v/d/i/w/e`, `ZLog.time { }` (duration of a block), the build policy, and `ZTag` (the tags). The only place that calls `android.util.Log`. |
| `Redact.kt` | Removes secrets and personal data from every message and stack trace, in every build. |
| `ImageCacheLog.kt` | Coil event listener: picture cache hits, misses and failures (dev builds). |

No dependency is added. The rest of the app never calls `android.util.Log` directly.

## Levels and builds

| Level | Dev builds (`debug` build type, version `…-dev`) | Release builds |
|---|---|---|
| VERBOSE | Written: per-frame and per-picture detail | Removed at compile time |
| DEBUG | Written: steps, durations, keys of loads | Removed at compile time |
| INFO | Written: notable events | Only the calls marked `release = true` (app start) |
| WARN | Written | Written |
| ERROR | Written | Written |

`ZLog.v`, `d` and `i` take the message as a lambda: it is only built when the line is
written. `ZLog.DEV` reads `BuildConfig.DEBUG`, a literal `false` in release builds, so the
compiler and R8 drop the dev-only lines, the HTTP call log, the cache listener and the
timings from release APKs. In release builds, the server-call log, the cache report and
the performance measurements are not installed at all.

## Tags

| Tag | What it records | Main sources |
|---|---|---|
| `Zukan.App` | Start (version, build, Android version, device, language), foreground and background, activities created and destroyed, memory pressure | `ZukanApp` |
| `Zukan.API` | Each server call: method, path, status, duration, size; for 4xx/5xx the start of the server's answer (never for the auth endpoints); cancelled calls; card pictures at VERBOSE | `ApiClient` interceptor |
| `Zukan.Auth` | Connection (scheme and server version only), login, SSO, token refresh, session expiry, logout, server client changes | `ApiClient`, `SessionViewModel`, `ZukanApp` |
| `Zukan.OCR` | Camera start and stop, text recognition per frame (VERBOSE), script found or lost, unsteady reading, identification sent and answered (what was read, candidates, best match) | `CameraPreview`, `TextAnalyzer`, `ScanViewModel` |
| `Zukan.Database` | The phone's own storage (DataStore): load, settings saved (which fields changed), session saved or cleared (never the tokens), Keystore problems | `SessionStore`, `TokenCipher` |
| `Zukan.Cache` | Card picture caches: source of each picture (VERBOSE), a summary every 25 pictures (memory / disk / network, cache fill), failed pictures | `ImageCacheLog` |
| `Zukan.Sync` | Screens loading server data: list pages (rows, total, time), home screen loads and the keys that started them, reloads when the app comes back, account refresh, stock changes followed | `ListPager`, `ListViewModels`, `AlbumScreen`, `OnReturnToApp`, `SessionViewModel` |
| `Zukan.Stock` | Collection changes: add or remove (printing, finish, condition, language), new quantity, undo | `ScanViewModel` |
| `Zukan.UI` | Screens opened, Back, inner pages (list, deck, binder), card pages, messages shown in the snackbar | `MainActivity`, `ScanViewModel` |
| `Zukan.Performance` | Durations: cold start, storage reads and writes, identification round trip, card picture encoding, text recognition (summary every 5 s), slow calls (over 2 s) and slow frames (over 1 s) as WARN | `ZLog.time`, interceptor, `TextAnalyzer` |
| `Zukan.Error` | Every error shown to the user (with its stack trace) and every crash | `userMessage`, uncaught exception handler |

New tags go in `ZTag`, start with `Zukan.` and stay within 23 characters.

## Privacy

Never written, in any build: passwords and credentials, access, refresh and identity tokens,
API keys, `Authorization` and `Cookie` headers, query strings (what the user typed in a
search), the server's address and e-mail addresses.

Two protections:
1. Callers only pass what is safe: paths without query strings, presence instead of
   values ("session=true"), field names instead of values for the server address.
2. `Redact` cleans every message and stack trace anyway: headers, `Bearer …`, JSON Web Tokens,
   `password=` / `"access_token": …` style pairs, URLs' hosts (`https://<server>`), query strings
   (`?<query>`), host names in network errors and e-mail addresses. `LoggingTest` covers it.

Card names, card ids and quantities do appear (they are what the log is about): read a
log before posting it publicly.

## Conventions

- One line per event, in the present: what happened, then `key=value` facts
  (`GET /api/collection → 200 took=39ms size=812`, `home load: client=… stock=0 reload=1`).
- Level by meaning: VERBOSE for per-frame or per-item detail, DEBUG for steps and timings,
  INFO for notable events, WARN for something wrong the app recovers from, ERROR for crashes.
- Errors shown to the user are logged once, where they become text (`Throwable.userMessage`),
  not at every caller.
- Repeated events are summed up (text recognition every 5 s, pictures every 25) instead of
  one DEBUG line each.
- Expected cancellations (a screen left, a newer request) are DEBUG, not warnings.
- Durations use `ZLog.time("what", slowMs) { … }` or `ZLog.nowMs()` (works in unit tests too).

## Reading a problem

- **A screen keeps loading**: `Zukan.Sync` shows each load and the keys that started it; the
  same keys loading again and again point to a restart loop, `Zukan.API` shows the calls and
  whether they were cancelled.
- **An error message on screen**: `Zukan.Error` has the message and its stack trace;
  `Zukan.API` just before has the failing call and the server's answer.
- **The scanner does not find a card**: `Zukan.OCR` has what was read and what the server
  answered; `Zukan.Performance` has recognition times.
- **Signed out unexpectedly**: `Zukan.Auth` shows the token refresh and why it failed.
