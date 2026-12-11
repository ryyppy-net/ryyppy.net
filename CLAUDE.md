# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Project Overview

Ryyppy.net tracks alcohol consumption: users join parties, log drinks, and see their
blood alcohol content (promilles) computed from weight, sex and drink timestamps.

Spring Boot 4 on Java 25, PostgreSQL, Thymeleaf views, Maven. Two front ends share
the backend: an AngularJS app (`public/app/`) and a classic jQuery UI (`party.html`,
`user.html` with scripts in `public/static/js/`). A change to shared behaviour must
work in both.

## Access rules

`docs/access-rules.md` states who can see and change users, parties and drinks.
An endpoint you add or change must enforce them, in both front ends.

## Commands

```bash
mvn spring-boot:run          # starts PostgreSQL via docker/docker-compose.yml, then the app on :8080
mvn test                     # unit tests
mvn test -Dtest=ClassName    # single test class
docker build -t ryyppynet .  # container image (see Container image)
mvn spring-boot:run -Dspring-boot.run.profiles=seed
                             # seeds an empty database with fake data (see docs/seed-data.md)
```

### Local traces

`mvn spring-boot:run` also starts Jaeger (`docker/docker-compose.yml`) and exports every
trace to it (`application.yml`): HTTP requests, security filter chain and JDBC
`query`/`connection` spans, service name `ryyppy.net`. The UI is http://localhost:16686.
Storage is in memory, so traces are gone when the app stops. To read them without a browser:

```bash
curl -s localhost:16686/api/v3/services     # lists ryyppy.net once spans have arrived (export batches ~5s)
curl -s "localhost:16686/api/v3/traces?query.service_name=ryyppy.net&query.start_time_min=$(date -u -d '-10 min' +%FT%TZ)&query.start_time_max=$(date -u -d '+1 min' +%FT%TZ)&query.search_depth=20"
```

The response is OTLP JSON (`result.resourceSpans[].scopeSpans[].spans[]`: `name`, `traceId`,
`parentSpanId`, `attributes`). When a change touches request handling, queries or
instrumentation, exercise it and look at its trace (slow or repeated `query` spans, N+1)
before calling it done. Jaeger v2 serves `/api/v3`; the v1 `/api/traces` paths 404.

`main` is the default and only long-lived branch; base every PR on it. Merge PRs with
the squash method on GitHub unless told otherwise. Releases are git tags on `main`
marking a milestone - see README.md.

## Database

Flyway owns the schema. A schema change is a new migration in
`src/main/resources/db/migration/`; Hibernate only validates (`ddl-auto: validate`),
so an entity that disagrees with the migrations fails startup.

The `production` profile disables Flyway; production migrates in Railway's
pre-deploy command (`.railway/railway.ts`), before the new version starts.

## Container image and Railway

The root `Dockerfile` builds the jar, extracts layers, and writes a CRaC checkpoint
(`checkpoint.sh`) that the `ENTRYPOINT` restores; with no checkpoint it boots
normally. Railway builds this Dockerfile and sleeps the service when idle, so every
wake is a restore - startup cost matters. The Railway service itself (pre-deploy
command, health check, domain) is code in `.railway/railway.ts`.

The checkpoint step boots against the real database via `SPRING_DATASOURCE_*` build
args; omit them locally and it is skipped. Two invariants:
- It stays read-only: the jar has no `flywayInitializer` bean, because `process-aot`
  builds under the `production` profile, which disables Flyway.
- It stays best-effort: an unreachable database cannot block a deploy.

## Things that are easy to get wrong

- Promilles are computed on each request from the user's last 7 days of drinks:
  `Promilles.of(...)` gives a `BloodAlcohol` that the DTOs read. Pass a whole party
  to `Promilles.of(Collection)` so it reads every participant's drinks in one query.
  The party page instead uses `Promilles.during(party, ...)`: only drinks logged within
  the party window, so members never see a party-mate's drinking outside it.
- Google sign-in only works on the hub domain registered with Google
  (`GOOGLE_AUTH_HUB_URL`, `https://ryyppy.net` in production). Other environments,
  such as PR previews, reach it through `authentication/relay/`, signed with
  `AUTH_RELAY_SECRET`.
- CSRF protection is on for the session-cookie chain (`csrf.spa()`): the `XSRF-TOKEN` cookie must come
  back as `X-XSRF-TOKEN` on every unsafe request. `$.ajaxSetup` in `common.js` and AngularJS's `$http` do
  this; forms use `th:action`. State changes are never GET, and logout is a POST. `/API/passphrase/**`,
  `/api/auth/google/one-tap` (Google's own `g_csrf_token` cookie/field check instead) and the
  bearer-token `/mcp` chain are exempt.
- UI text goes in both `messages_fi.properties` and `messages_en.properties`;
  Finnish is the default locale.
- Drink sounds: adding a clip means dropping an `.ogg` + `.mp3` pair with the same
  stem into `public/static/sounds/`; `SoundManifest` finds them. The sound plays on
  the click that starts a drink.
- A drink is saved on that click. The overlay that follows offers undo and edit
  for 5s, which delete or change the saved drink, in both front ends.
- Use constructor injection in new code.
- PostHog (`drinkcounter/posthog/`) does error tracking, feature flags and traces.
  Read a flag by injecting `PostHogInterface` and calling
  `evaluateFlags(Integer.toString(userId)).isEnabled(key)`; the user id is the
  distinct id errors are reported under. `PostHogErrorAttributes` reports every
  exception that ends in a 5xx, so don't add a handler for that. Without
  `POSTHOG_PROJECT_TOKEN` the client is a no-op and every flag is off, so local
  runs and tests need nothing. Traces are exported only under the `production`
  profile; `management.opentelemetry.map-environment-variables` stays `false`
  because Railway's build sets `OTEL_*` for its own collector.

## Comments

Write for someone opening the file for the first time, not for a reviewer of your
change. The test: would this comment be word-for-word the same if the code had
always been here? If not, it is narrating a change - cut it.

- State the standing fact that forces the code - our deployment, our domain, our
  data. Not the framework mechanism behind it: Spring internals are documented
  elsewhere, "Railway terminates TLS at its edge" is not.
- No symptoms, no incident, no ticket archaeology. That belongs in the commit
  message and the PR body, which is where someone goes looking for it.
- Don't defend where the code lives or why the alternative was rejected.
- Don't restate what the line does.
- One or two lines in config, up to four in code. Longer needs a reason you could
  defend in review.

The `forward-headers-strategy` comment in `application-production.yml` is the
model. Existing long comments are not precedent - match the rule, not the
neighbours.

The same holds for names: no issue or ticket numbers in class, method or test names.
The code must explain itself without GitHub.

## Testing

Unit tests use JUnit 5 and Mockito and run without a datasource.

Controllers take the signed-in user as `@LoggedInUserId int` (the id, from the principal) or
`@LoggedInUser User` (the entity, loaded through `UserAccounts`). Such a controller is tested
through MockMvc in a test annotated `@ControllerWebTest` (see `ProfileApiControllerWebTest`).
All such tests share one Spring context, so add mocks to that annotation rather than a
`@MockitoBean` in the test; stub `UserAccounts.get` for the signed-in id when a handler
takes `@LoggedInUser User`. Sign tests in with `@WithDrinkcounterUser`, not `@WithMockUser`:
the app's principal is `DrinkcounterUserDetails`, and both annotations fail the request with
any other principal.

Access rules are `@PreAuthorize` meta-annotations in `authentication/`: `@PartyMember` reads the
handler's `partyId` parameter, `@OwnUser` and `@OwnUserOrPartyMate` its numeric `userId`; `@PartyMemberAndOwnUserOrPartyMate` requires both
`@PartyMember` and `@OwnUserOrPartyMate`. A failed rule is a 403. `AccessAnnotationsTest` covers the rules themselves; in a web test, stub
`PartyRepository.countUserParticipations` (or `countSharedParties`; `PartyRepository` is a shared mock) and assert an outsider gets 403 with no
service side effect.

### End-to-end tests (Playwright)

A Playwright suite in `e2e/` drives the real app through a browser, covering both
front ends. Run it, and see it pass, before you call a change under `src/main/` done
or open a PR for it; `mvn test` alone is not enough. If you could not run it, say so
and why instead of reporting the change as finished.

The app's Postgres runs in Docker. If `docker info` cannot connect, the daemon is
stopped, not missing: start it with `nohup dockerd >/tmp/dockerd.log 2>&1 &`. If
Playwright asks for `npx playwright install`, set `PLAYWRIGHT_CHROMIUM_EXECUTABLE`
instead (see below).

```bash
cd e2e
npm install
npx playwright install chromium   # first run only
npm test                           # starts the app for you if it isn't already running
```

See `e2e/README.md` for details, including `PLAYWRIGHT_CHROMIUM_EXECUTABLE`/`SKIP_WEBSERVER` for sandboxed dev containers that pre-install their own Chromium build. When iterating, run one test at a time with `npx playwright test -g "<test name>"` and confirm it's green before moving to the next, rather than batching changes across the whole suite.
