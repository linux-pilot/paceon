# Paceon backend

Optional, self-hostable server for Paceon: accounts, profiles, activity synchronization between a
user's installations, server-side privacy enforcement and the social layer (follows, feed, kudos,
comments, notifications). The Android app works fully without it.

NestJS 12 (TypeScript, ESM), TypeORM with migrations, PostgreSQL 16 + PostGIS 3. The API contract
is [`docs/API.md`](../docs/API.md); the generated OpenAPI document is served at `/api/docs`
(JSON at `/api/docs-json`) and committed as [`docs/openapi.json`](../docs/openapi.json).

## Requirements

- Docker with Compose v2 (self-hosting, and the database for development).
- Node.js 24 LTS and npm (development only).

The database image is `imresamu/postgis:16-3.5`, the docker-postgis maintainer's multi-arch build of
the same PostgreSQL 16 + PostGIS 3.5 image (`postgis/postgis` is amd64 only), so arm64 hosts
(Apple silicon, Raspberry Pi) run it natively. CI uses `postgis/postgis:16-3.5` on amd64.

## Self-hosting

```sh
cd backend
cp .env.example .env    # then edit .env: passwords, JWT_SECRET, PUBLIC_BASE_URL, SMTP
docker compose up -d --build
```

The `api` container waits until the database is healthy and applies pending migrations on every
start. Data lives in the named volume `paceon_db-data`. Update with `git pull && docker compose up -d --build`.

### Configuration (`.env`)

| Variable | Required | Meaning |
|---|---|---|
| `POSTGRES_USER`, `POSTGRES_PASSWORD`, `POSTGRES_DB` | yes (Compose) | Database credentials; Compose builds the API's `DATABASE_URL` from them. Use URL-safe characters. |
| `DATABASE_URL` | yes (outside Compose) | `postgres://user:password@host:5432/db`, used by `npm start` and the e2e tests. |
| `JWT_SECRET` | yes | Signs access tokens (HS256). At least 32 characters: `openssl rand -base64 48`; the server refuses to start with the `.env.example` placeholder. Changing it signs everyone out of their access tokens (refresh tokens stay valid). |
| `PUBLIC_BASE_URL` | yes | Public origin, e.g. `https://paceon.example.org`. Verification and reset links point here. |
| `PORT` | no | Listen port, default 3000 (fixed to 3000 inside Compose). |
| `TRUST_PROXY` | no | Express `trust proxy`: `false`, `true`, a hop count, or addresses/subnets. `.env.example` sets `1`: Compose publishes the API on 127.0.0.1 only, so exactly one reverse proxy sits in front, and the rate limiter must read the client IP from its `X-Forwarded-For`. With `false` every client shares the proxy's address and therefore one rate-limit counter, so a single client could lock everyone out of login. Use `false` (the default when unset) only when clients connect to the API directly; never trust more hops than you have, or clients can spoof their IP. |
| `REGISTRATION_OPEN` | no | `false` refuses new sign-ups (403 `REGISTRATION_CLOSED`); default `true`. Close it once everyone on your instance has an account: there are no per-user storage limits, so anyone who can register can fill the disk. |
| `SMTP_HOST` | no | SMTP server. Empty: mails are written to the log (`docker compose logs api`) instead of being sent, which is handy for a private instance. |
| `SMTP_PORT`, `SMTP_SECURE` | no | Default `587` and `false` (STARTTLS when offered). Use `465` with `SMTP_SECURE=true` for implicit TLS. |
| `SMTP_USER`, `SMTP_PASSWORD` | no | SMTP authentication; omitted when `SMTP_USER` is empty. |
| `MAIL_FROM` | no | Sender, e.g. `Paceon <no-reply@paceon.example.org>`. |
| `API_PORT`, `DB_PORT` | no | Host ports Compose publishes on 127.0.0.1 (default 3000 and 5432). |

### Behind an HTTPS reverse proxy

Both containers publish their ports on `127.0.0.1` only. Terminate TLS in a reverse proxy on the
host and forward to `127.0.0.1:3000`; keep `TRUST_PROXY=1` (one proxy hop) and set `PUBLIC_BASE_URL` to the HTTPS
origin. Allow request bodies of at least 50 MB (activity uploads with long tracks; the API accepts
them only from authenticated `PUT /api/v1/activities/{id}` requests and never decompresses them). Caddy:

```caddyfile
paceon.example.org {
    request_body {
        max_size 55MB
    }
    reverse_proxy 127.0.0.1:3000
}
```

nginx:

```nginx
server {
    listen 443 ssl;
    server_name paceon.example.org;
    # ssl_certificate / ssl_certificate_key …
    client_max_body_size 55m;
    location / {
        proxy_pass http://127.0.0.1:3000;
        proxy_set_header Host $host;
        proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
        proxy_set_header X-Forwarded-Proto https;
    }
}
```

### Backup and restore

Back up with `pg_dump` in the custom format (includes PostGIS data, profile photos and tracks):

```sh
docker compose exec -T db sh -c 'pg_dump -U "$POSTGRES_USER" -d "$POSTGRES_DB" -Fc' > paceon-$(date +%F).dump
```

Restore into a fresh installation (empty volume): start only the database, restore, then start the API.

```sh
docker compose up -d db
docker compose exec -T db sh -c 'pg_restore -U "$POSTGRES_USER" -d "$POSTGRES_DB" --clean --if-exists --no-owner' < paceon-2026-11-26.dump
docker compose up -d
```

Test restores regularly. The dump contains personal data (emails, password hashes, GPS tracks):
store it encrypted.

## Development

```sh
cd backend
cp .env.example .env        # set POSTGRES_PASSWORD and the same password in DATABASE_URL
docker compose up -d db
npm ci
npm run start:dev           # http://localhost:3000/api/docs
```

| Command | Does |
|---|---|
| `npm run build` | Compiles to `dist/`. |
| `npm test` | Unit tests (Jest): privacy rules, token rotation, track validation, GPX. |
| `npm run test:e2e` | End-to-end tests (Jest + supertest) against the database in `DATABASE_URL` (read from `.env`); they create throwaway users. |
| `npm run openapi` | Regenerates `docs/openapi.json`; commit it with API changes (CI checks). |

Schema changes go into a new migration in `src/migrations/` (`npx typeorm migration:create src/migrations/Name`),
registered in `src/app.module.ts`. `synchronize` is never used.

## Design notes

- **Auth**: argon2id password hashes. Access tokens are 15-minute HS256 JWTs. Refresh tokens are
  random 256-bit values stored as SHA-256 hashes with a family id, valid 30 days and rotated on
  every use; presenting a rotated token again more than 2 minutes after its rotation revokes the
  whole family (within 2 minutes it is a retry whose answer was lost). Verification (24 h) and
  reset (1 h) tokens are random, stored hashed and single use; a reset revokes every session.
  `/auth/*` (except `refresh` and `logout`, which take an unguessable token) and `DELETE /me` (password check) are limited to 10 requests per minute per IP and route.
  Refresh-token rotation and revocation hold a per-family advisory lock, so a logout, reuse
  detection or password reset never misses a token issued concurrently.
- **Sync**: clients choose activity ids. Every change takes the next value of the global
  `activity_change_seq`; the change feed cursor encodes that position. Writes of one user are
  serialized with an advisory lock so sequence order equals commit order. Deleted activities keep a
  tombstone (no metadata, no track) so other installations learn about the deletion. A PUT whose
  content equals the stored copy succeeds without a new version, so retries are idempotent.
- **Privacy**: visibility is decided on the server only. For non-owners, tracks are filtered in SQL
  (`ST_DWithin` on `geography` points against the ends of the track and the privacy zones) and
  time, accuracy and speed are never selected. Every cut circle is shifted by a secret random offset
  (`privacy_azimuth`, `privacy_offset` on `users` and `privacy_zones`), so its edge does not point at the real spot.
- **Social**: the visibility rules exist twice, as TypeScript (`profileVisibleTo`/`activityVisibleTo`,
  single objects) and as SQL fragments (`profileVisibleSql`/`activityVisibleSql`) applied inside every
  feed, profile-list, follower-list and search query, so lists never filter after fetching; only
  accepted follows count. Social lists page by `(created_at, id)` with microsecond cursors. Kudos and
  comment writes lock the activity row `FOR SHARE` so tombstoning (which deletes them) cannot race them.
  Display names are only searched where the caller may see them.
- **Account deletion** deletes the user row; every table references it with `ON DELETE CASCADE`.
