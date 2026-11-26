// Runs against a real PostgreSQL + PostGIS (DATABASE_URL), e.g. `docker compose up -d db`.
import { randomUUID } from 'node:crypto';
import { gzipSync } from 'node:zlib';
import { afterAll, beforeAll, describe, expect, it, jest } from '@jest/globals';
import type { NestExpressApplication } from '@nestjs/platform-express';
import { Test } from '@nestjs/testing';
import { ThrottlerGuard } from '@nestjs/throttler';
import AdmZip from 'adm-zip';
import request from 'supertest';
import { DataSource } from 'typeorm';
import { AppModule } from '../src/app.module.js';
import { Mail, MailService } from '../src/mail.service.js';
import { configureApp } from '../src/setup.js';

process.env.JWT_SECRET ||= 'e2e-secret-e2e-secret-e2e-secret-e2e-secret';
process.env.PUBLIC_BASE_URL ||= 'http://localhost:3000';
if (!process.env.DATABASE_URL) throw new Error('Set DATABASE_URL (see backend/README.md)');

let app: NestExpressApplication;
const mails: Mail[] = [];
const PASSWORD = 'correct horse battery';

beforeAll(async () => {
  const moduleRef = await Test.createTestingModule({ imports: [AppModule] })
    .overrideGuard(ThrottlerGuard)
    .useValue({ canActivate: () => true })
    .compile();
  app = moduleRef.createNestApplication<NestExpressApplication>({ bodyParser: false, logger: ['error'] });
  configureApp(app);
  await app.init();
  jest.spyOn(app.get(MailService), 'send').mockImplementation(async (mail: Mail) => {
    mails.push(mail);
  });
});

afterAll(() => app?.close());

const api = () => request(app.getHttpServer());
const bearer = (token: string) => ({ Authorization: `Bearer ${token}` });

/** Path + query of the link in the last mail to `to`. */
function mailLink(to: string): string {
  const mail = mails.findLast((m) => m.to === to);
  const url = new URL(/https?:\/\/\S+/.exec(mail!.text)![0]);
  return url.pathname + url.search;
}

interface Account {
  id: string;
  email: string;
  token: string;
  refreshToken: string;
}

async function signUp(): Promise<Account> {
  const n = randomUUID().slice(0, 8);
  const email = `u${n}@example.test`;
  await api().post('/api/v1/auth/register').send({ email, username: `u_${n}`, password: PASSWORD }).expect(201);
  await api().get(mailLink(email)).expect(200);
  const login = await api().post('/api/v1/auth/login').send({ email, password: PASSWORD }).expect(200);
  const me = await api().get('/api/v1/me').set(bearer(login.body.accessToken)).expect(200);
  return { id: me.body.id, email, token: login.body.accessToken, refreshToken: login.body.refreshToken };
}

function activity(over: Record<string, unknown> = {}) {
  return {
    id: randomUUID(),
    type: 'RUN',
    title: 'Morning run',
    description: '',
    startTime: 1_700_000_000_000,
    zoneId: 'Europe/Berlin',
    distanceM: 3300,
    movingTimeS: 1000,
    elapsedTimeS: 1100,
    visibility: 'PUBLIC',
    source: 'RECORDED',
    gymSets: [],
    updatedAt: 1,
    ...over,
  };
}

/** 30 points heading north, ~111 m apart. */
const line = (lon = 13) =>
  Array.from({ length: 30 }, (_, i) => ({ time: 1_700_000_000_000 + i * 1000, lat: 52 + i * 0.001, lon, alt: 30, hAccuracy: 4, vAccuracy: 6, speed: 3.5, segment: 0 }));

const put = (account: Account, body: { activity: { id: string } & Record<string, unknown> } & Record<string, unknown>) =>
  api().put(`/api/v1/activities/${body.activity.id}`).set(bearer(account.token)).send(body);

describe('auth', () => {
  it('registers, verifies, logs in, rotates refresh tokens, detects reuse and logs out', async () => {
    const n = randomUUID().slice(0, 8);
    const email = `a${n}@example.test`;
    await api().post('/api/v1/auth/register').send({ email, username: `a_${n}`, password: PASSWORD }).expect(201, {});
    expect((await api().post('/api/v1/auth/register').send({ email: email.toUpperCase(), username: `b_${n}`, password: PASSWORD }).expect(409)).body.code).toBe('EMAIL_TAKEN');
    expect((await api().post('/api/v1/auth/register').send({ email: `b${n}@example.test`, username: `a_${n}`, password: PASSWORD }).expect(409)).body.code).toBe('USERNAME_TAKEN');
    expect((await api().post('/api/v1/auth/register').send({ email: 'x@example.test', username: 'NO', password: 'short' }).expect(400)).body.code).toBe('VALIDATION_FAILED');

    expect((await api().post('/api/v1/auth/login').send({ email, password: PASSWORD }).expect(403)).body.code).toBe('EMAIL_NOT_VERIFIED');
    const link = mailLink(email);
    expect(link).toMatch(/^\/api\/v1\/auth\/verify-email\?token=/);
    const page = await api().get(link).expect(200);
    expect(page.headers['content-type']).toMatch(/text\/html/);
    expect(page.headers['referrer-policy']).toBe('no-referrer');
    await api().get(link).expect(400); // single use

    expect((await api().post('/api/v1/auth/login').send({ email, password: 'wrong password!' }).expect(401)).body.code).toBe('INVALID_CREDENTIALS');
    expect((await api().post('/api/v1/auth/login').send({ email: `nobody${n}@example.test`, password: PASSWORD }).expect(401)).body.code).toBe('INVALID_CREDENTIALS');
    const first = (await api().post('/api/v1/auth/login').send({ email, password: PASSWORD }).expect(200)).body;
    expect(first.accessExpiresAt).toBeGreaterThan(Date.now() + 14 * 60_000);
    await api().get('/api/v1/me').set(bearer(first.accessToken)).expect(200);
    await api().get('/api/v1/me').expect(401);

    const second = (await api().post('/api/v1/auth/refresh').send({ refreshToken: first.refreshToken }).expect(200)).body;
    expect(second.refreshToken).not.toBe(first.refreshToken);
    // A retry right after the rotation (its answer was lost) rotates again.
    const retried = (await api().post('/api/v1/auth/refresh').send({ refreshToken: first.refreshToken }).expect(200)).body;
    // After the grace period the rotated token counts as leaked: the family is revoked, including the tokens it issued.
    await app.get(DataSource).query(`UPDATE refresh_tokens SET used_at = now() - interval '1 hour' WHERE used_at IS NOT NULL AND user_id = (SELECT id FROM users WHERE email = $1)`, [email]);
    expect((await api().post('/api/v1/auth/refresh').send({ refreshToken: first.refreshToken }).expect(401)).body.code).toBe('INVALID_TOKEN');
    await api().post('/api/v1/auth/refresh').send({ refreshToken: second.refreshToken }).expect(401);
    await api().post('/api/v1/auth/refresh').send({ refreshToken: retried.refreshToken }).expect(401);

    const third = (await api().post('/api/v1/auth/login').send({ email, password: PASSWORD }).expect(200)).body;
    await api().post('/api/v1/auth/logout').send({ refreshToken: third.refreshToken }).expect(204);
    await api().post('/api/v1/auth/refresh').send({ refreshToken: third.refreshToken }).expect(401);
    await api().post('/api/v1/auth/verify-email/resend').send({ email: `nobody${n}@example.test` }).expect(202);
  });

  it('resets the password through the mailed form and signs out every session', async () => {
    const account = await signUp();
    await api().post('/api/v1/auth/password-reset').send({ email: 'nobody@example.test' }).expect(202);
    await api().post('/api/v1/auth/password-reset').send({ email: account.email }).expect(202);
    const link = mailLink(account.email);
    expect((await api().get(link).expect(200)).text).toContain('<form method="post">');
    await api().post(link).type('form').send({ password: 'short' }).expect(400);
    await api().post(link).type('form').send({ password: 'a brand new password' }).expect(200);
    await api().post(link).type('form').send({ password: 'a brand new password' }).expect(400);
    await api().post('/api/v1/auth/refresh').send({ refreshToken: account.refreshToken }).expect(401);
    await api().post('/api/v1/auth/login').send({ email: account.email, password: PASSWORD }).expect(401);
    await api().post('/api/v1/auth/login').send({ email: account.email, password: 'a brand new password' }).expect(200);
  });
});

describe('privacy', () => {
  let owner: Account;
  let other: Account;
  const publicRun = activity();
  const privateRun = activity({ visibility: 'PRIVATE', startTime: 1_700_000_100_000 });
  const followersRun = activity({ visibility: 'FOLLOWERS', startTime: 1_700_000_200_000 });

  beforeAll(async () => {
    owner = await signUp();
    other = await signUp();
    // Around point 15: points 14, 15 and 16 lie within 150 m.
    await api().post('/api/v1/me/privacy-zones').set(bearer(owner.token)).send({ lat: 52.015, lon: 13, radiusM: 150 }).expect(201);
    for (const a of [publicRun, privateRun, followersRun]) await put(owner, { activity: a, points: line() }).expect(200);
  });

  it('hides PRIVATE and FOLLOWERS activities from others', async () => {
    for (const a of [privateRun, followersRun]) {
      await api().get(`/api/v1/activities/${a.id}`).set(bearer(other.token)).expect(404);
      await api().get(`/api/v1/activities/${a.id}/track`).set(bearer(other.token)).expect(404);
    }
    await api().get(`/api/v1/activities/${randomUUID()}`).set(bearer(other.token)).expect(404);
    const list = await api().get(`/api/v1/users/${owner.id}/activities`).set(bearer(other.token)).expect(200);
    expect(list.body.items.map((a: { id: string }) => a.id)).toEqual([publicRun.id]);
    const own = await api().get(`/api/v1/users/${owner.id}/activities?limit=2`).set(bearer(owner.token)).expect(200);
    expect(own.body.items.map((a: { id: string }) => a.id)).toEqual([followersRun.id, privateRun.id]);
    const rest = await api().get(`/api/v1/users/${owner.id}/activities?limit=2&cursor=${own.body.nextCursor}`).set(bearer(owner.token)).expect(200);
    expect(rest.body).toEqual({ items: [expect.objectContaining({ id: publicRun.id })], nextCursor: null });
  });

  it('filters a PUBLIC track for others and returns the raw track to the owner', async () => {
    const raw = (await api().get(`/api/v1/activities/${publicRun.id}/track`).set(bearer(owner.token)).expect(200)).body;
    expect(raw).toHaveLength(30);
    expect(raw[0]).toMatchObject({ hAccuracy: 4, vAccuracy: 6, speed: 3.5, lat: 52 });

    const filtered = (await api().get(`/api/v1/activities/${publicRun.id}/track`).set(bearer(other.token)).expect(200)).body;
    // hideStartFinishM defaults to 200 m: points 0, 1 and 28, 29 go; the zone removes 14–16.
    const kept = [...Array(30).keys()].filter((i) => ![0, 1, 28, 29, 14, 15, 16].includes(i));
    expect(filtered.map((p: { lat: number }) => Math.round((p.lat - 52) * 1000))).toEqual(kept);
    for (const p of filtered) expect(Object.keys(p).sort()).toEqual(['alt', 'lat', 'lon', 'segment', 'time']);

    await api().patch('/api/v1/me').set(bearer(owner.token)).send({ hideStartFinishM: 0 }).expect(200);
    const zoneOnly = (await api().get(`/api/v1/activities/${publicRun.id}/track`).set(bearer(other.token)).expect(200)).body;
    expect(zoneOnly).toHaveLength(27);
  });

  it('serves profile photos and restricts private profiles', async () => {
    await api().put('/api/v1/me/photo').set(bearer(owner.token)).set('Content-Type', 'image/jpeg').send(Buffer.from([0x89, 0x50, 0x4e, 0x47])).expect(400);
    await api().put('/api/v1/me/photo').set(bearer(owner.token)).set('Content-Type', 'image/jpeg').send(Buffer.alloc(1024 * 1024 + 1)).expect(413);
    const jpeg = Buffer.concat([Buffer.from([0xff, 0xd8, 0xff, 0xe0]), Buffer.alloc(100)]);
    await api().put('/api/v1/me/photo').set(bearer(owner.token)).set('Content-Type', 'image/jpeg').send(jpeg).expect(204);
    const photo = await api().get(`/api/v1/users/${owner.id}/photo`).set(bearer(other.token)).expect(200);
    expect(photo.headers['content-type']).toBe('image/jpeg');
    expect(Buffer.compare(photo.body as Buffer, jpeg)).toBe(0);
    expect((await api().get(`/api/v1/users/${owner.id}`).set(bearer(other.token)).expect(200)).body).toMatchObject({ hasPhoto: true, restricted: false });

    const me = await api().patch('/api/v1/me').set(bearer(owner.token)).send({ profileVisibility: 'PRIVATE', displayName: 'Owner', bio: 'Hi' }).expect(200);
    expect(me.body).toMatchObject({ profileVisibility: 'PRIVATE', displayName: 'Owner', hasPhoto: true });
    const profile = (await api().get(`/api/v1/users/${owner.id}`).set(bearer(other.token)).expect(200)).body;
    expect(profile).toEqual({ id: owner.id, username: expect.any(String), restricted: true });
    await api().get(`/api/v1/users/${owner.id}/photo`).set(bearer(other.token)).expect(404);
    await api().get(`/api/v1/activities/${publicRun.id}`).set(bearer(other.token)).expect(404);
    await api().get(`/api/v1/activities/${publicRun.id}/track`).set(bearer(other.token)).expect(404);
    expect((await api().get(`/api/v1/users/${owner.id}/activities`).set(bearer(other.token)).expect(200)).body.items).toEqual([]);
    await api().get(`/api/v1/activities/${publicRun.id}`).set(bearer(owner.token)).expect(200);
  });
});

describe('activity sync', () => {
  let owner: Account;
  let other: Account;

  beforeAll(async () => {
    owner = await signUp();
    other = await signUp();
  });

  it('creates, retries idempotently, conflicts, keeps the track immutable and tombstones', async () => {
    const run = activity({ gymSets: [] });
    expect((await put(owner, { activity: run, points: line() }).expect(200)).body).toEqual({ id: run.id, version: 1 });
    expect((await put(owner, { activity: run, points: line() }).expect(200)).body).toEqual({ id: run.id, version: 1 });

    const edited = { ...run, title: 'Evening run', updatedAt: 2 };
    const conflict = (await put(owner, { activity: edited }).expect(409)).body;
    expect(conflict.code).toBe('VERSION_CONFLICT');
    expect(conflict.server).toMatchObject({ id: run.id, version: 1, deleted: false, hasTrack: true, activity: { title: 'Morning run', updatedAt: 1 } });
    await put(owner, { activity: edited, baseVersion: 7 }).expect(409);

    expect((await put(owner, { activity: edited, baseVersion: 1, points: line(14) }).expect(200)).body).toEqual({ id: run.id, version: 2 });
    const track = (await api().get(`/api/v1/activities/${run.id}/track`).set(bearer(owner.token)).expect(200)).body;
    expect(track.every((p: { lon: number }) => p.lon === 13)).toBe(true);
    expect((await api().get(`/api/v1/activities/${run.id}`).set(bearer(owner.token)).expect(200)).body).toMatchObject({ title: 'Evening run', updatedAt: 2 });

    await put(other, { activity: edited, baseVersion: 2 }).expect(404);
    await api().delete(`/api/v1/activities/${run.id}`).set(bearer(other.token)).expect(404);

    await api().delete(`/api/v1/activities/${run.id}`).set(bearer(owner.token)).expect(204);
    await api().delete(`/api/v1/activities/${run.id}`).set(bearer(owner.token)).expect(204);
    expect((await put(owner, { activity: edited, baseVersion: 3 }).expect(410)).body.code).toBe('ACTIVITY_DELETED');
    await api().get(`/api/v1/activities/${run.id}`).set(bearer(owner.token)).expect(404);
    await api().delete(`/api/v1/activities/${randomUUID()}`).set(bearer(owner.token)).expect(404);
  });

  it('stores a track sent after an untracked create, gym sets and rejects invalid bodies', async () => {
    const gym = activity({ type: 'GYM', distanceM: null, gymSets: [{ setIndex: 1, exercise: 'Squat', reps: 5, weightKg: 100 }, { setIndex: 0, exercise: 'Bench', reps: 8 }] });
    await put(owner, { activity: gym }).expect(200);
    const stored = (await api().get(`/api/v1/activities/${gym.id}`).set(bearer(owner.token)).expect(200)).body;
    expect(stored.gymSets).toEqual([{ setIndex: 0, exercise: 'Bench', reps: 8, weightKg: null }, { setIndex: 1, exercise: 'Squat', reps: 5, weightKg: 100 }]);
    await put(owner, { activity: gym }).expect(200); // same content: idempotent

    const late = activity();
    await put(owner, { activity: late }).expect(200);
    await put(owner, { activity: late, baseVersion: 1, points: line() }).expect(200);
    expect((await api().get(`/api/v1/activities/${late.id}/track`).set(bearer(owner.token)).expect(200)).body).toHaveLength(30);

    const bad = activity();
    const fail = async (body: Record<string, unknown>, path = bad.id) =>
      expect((await api().put(`/api/v1/activities/${path}`).set(bearer(owner.token)).send(body).expect(400)).body.code).toBe('VALIDATION_FAILED');
    await fail({ activity: bad }, randomUUID());
    await fail({ activity: { ...bad, extra: 1 } });
    await fail({ activity: { ...bad, type: 'FLY' } });
    await fail({ activity: bad, points: [{ ...line()[0], lat: 91 }] });
    await fail({ activity: bad, points: [line()[1], line()[0]] });
    await fail({ activity: bad, points: [{ ...line()[0], secret: true }] });
    // Out of range for Date, Postgres integer or real.
    await fail({ activity: { ...bad, startTime: 8.64e15 + 1 } });
    await fail({ activity: { ...bad, updatedAt: Number.MAX_SAFE_INTEGER } });
    await fail({ activity: { ...bad, movingTimeS: 2 ** 60 } });
    await fail({ activity: { ...bad, gymSets: [{ setIndex: 0, exercise: 'Row', reps: 2 ** 31 }] } });
    await fail({ activity: bad, baseVersion: 2 ** 31 });
    await fail({ activity: bad, points: [{ ...line()[0], time: 8.64e15 + 1 }] });
    await fail({ activity: bad, points: [{ ...line()[0], segment: 2 ** 31 }] });
    await fail({ activity: bad, points: [{ ...line()[0], hAccuracy: -1 }] });
    await fail({ activity: bad, points: [{ ...line()[0], speed: 1e39 }] });
    await api().get(`/api/v1/users/${owner.id}/activities`).query({ cursor: Buffer.from(JSON.stringify([1, 'x'.repeat(36)])).toString('base64url') }).set(bearer(owner.token)).expect(400);
  });

  it('parses large uploads only for authenticated PUTs and never inflates them', async () => {
    const run = activity();
    const points = Array.from({ length: 3000 }, (_, i) => ({ time: 1_700_000_000_000 + i * 1000, lat: 52 + i * 1e-5, lon: 13, alt: 30, hAccuracy: 4, vAccuracy: 6, speed: 3.5, segment: 0 }));
    const body = JSON.stringify({ activity: run, points });
    expect(body.length).toBeGreaterThan(200_000);
    const path = `/api/v1/activities/${run.id}`;
    // Without a valid token the 100 kB parser rejects the body before reading it in full.
    await api().put(path).set('Content-Type', 'application/json').send(body).expect(413);
    await api().put(path).set('Authorization', 'Bearer not-a-jwt').set('Content-Type', 'application/json').send(body).expect(413);
    await api().put(path).set(bearer(owner.token)).set('Content-Type', 'application/json').set('Content-Encoding', 'gzip').send(gzipSync(body)).expect(415);
    await api().put(path).set(bearer(owner.token)).set('Content-Type', 'application/json').send(body).expect(200);
    expect((await api().get(`${path}/track`).set(bearer(owner.token)).expect(200)).body).toHaveLength(3000);
  });

  it('pages the change feed with an opaque cursor', async () => {
    const user = await signUp();
    const runs = Array.from({ length: 5 }, (_, i) => activity({ title: `Run ${i}` }));
    for (const run of runs) await put(user, { activity: run }).expect(200);
    await api().delete(`/api/v1/activities/${runs[1].id}`).set(bearer(user.token)).expect(204);
    await put(user, { activity: { ...runs[3], title: 'Edited', updatedAt: 5 }, baseVersion: 1 }).expect(200);

    const changes = (cursor?: string, limit = 2) =>
      api().get('/api/v1/sync/changes').query(cursor ? { cursor, limit } : { limit }).set(bearer(user.token)).expect(200);
    const items: { id: string; version: number; deleted: boolean; activity: { title: string } | null }[] = [];
    let cursor: string | undefined;
    const pages: boolean[] = [];
    for (;;) {
      const page = (await changes(cursor)).body;
      items.push(...page.items);
      pages.push(page.hasMore);
      cursor = page.nextCursor;
      if (!page.hasMore) break;
    }
    expect(pages).toEqual([true, true, false]);
    expect(items.map((i) => i.id)).toEqual([runs[0], runs[2], runs[4], runs[1], runs[3]].map((r) => r.id));
    expect(items[3]).toEqual({ id: runs[1].id, version: 2, deleted: true, hasTrack: false, activity: null });
    expect(items[4]).toMatchObject({ version: 2, activity: { title: 'Edited' } });

    expect((await changes(cursor)).body).toEqual({ items: [], nextCursor: cursor, hasMore: false });
    await put(user, { activity: { ...runs[0], title: 'Again', updatedAt: 9 }, baseVersion: 1 }).expect(200);
    expect((await changes(cursor)).body.items.map((i: { id: string }) => i.id)).toEqual([runs[0].id]);
    expect((await changes(undefined, 500)).body.items).toHaveLength(5);
    await api().get('/api/v1/sync/changes?cursor=nonsense').set(bearer(user.token)).expect(400);
    await api().get('/api/v1/sync/changes?limit=501').set(bearer(user.token)).expect(400);
  });
});

describe('account', () => {
  it('exports account.json, activities.json and raw GPX tracks', async () => {
    const user = await signUp();
    const run = activity();
    const gym = activity({ type: 'GYM', gymSets: [{ setIndex: 0, exercise: 'Row', reps: 10 }] });
    await put(user, { activity: run, points: line() }).expect(200);
    await put(user, { activity: gym }).expect(200);
    await api().post('/api/v1/me/privacy-zones').set(bearer(user.token)).send({ lat: 52, lon: 13, radiusM: 500 }).expect(201);

    const res = await api()
      .get('/api/v1/me/export')
      .set(bearer(user.token))
      .buffer(true)
      .parse((r, done) => {
        const chunks: Buffer[] = [];
        r.on('data', (c: Buffer) => chunks.push(c));
        r.on('end', () => done(null, Buffer.concat(chunks)));
      })
      .expect(200);
    expect(res.headers['content-type']).toBe('application/zip');
    const zip = new AdmZip(res.body as Buffer);
    expect(zip.getEntries().map((e) => e.entryName).sort()).toEqual(['account.json', 'activities.json', `gpx/${run.id}.gpx`]);
    const account = JSON.parse(zip.readAsText('account.json'));
    expect(account).toMatchObject({ id: user.id, email: user.email, privacyZones: [{ lat: 52, lon: 13, radiusM: 500 }] });
    const activities = JSON.parse(zip.readAsText('activities.json'));
    expect(activities.map((a: { id: string }) => a.id).sort()).toEqual([run.id, gym.id].sort());
    expect(activities.find((a: { id: string }) => a.id === gym.id).gymSets).toEqual([{ setIndex: 0, exercise: 'Row', reps: 10, weightKg: null }]);
    expect(zip.readAsText(`gpx/${run.id}.gpx`).match(/<trkpt /g)).toHaveLength(30);
  });

  it('deletes the account and all its data', async () => {
    const user = await signUp();
    const run = activity();
    await put(user, { activity: run, points: line() }).expect(200);
    await api().post('/api/v1/me/privacy-zones').set(bearer(user.token)).send({ lat: 52, lon: 13, radiusM: 500 }).expect(201);

    expect((await api().delete('/api/v1/me').set(bearer(user.token)).send({ password: 'not my password' }).expect(401)).body.code).toBe('INVALID_CREDENTIALS');
    await api().delete('/api/v1/me').set(bearer(user.token)).send({ password: PASSWORD }).expect(204);

    const ds = app.get(DataSource);
    const [counts] = await ds.query(
      `SELECT (SELECT count(*) FROM users WHERE id = $1)::int AS users,
              (SELECT count(*) FROM activities WHERE user_id = $1)::int AS activities,
              (SELECT count(*) FROM track_points WHERE activity_id = $2)::int AS points,
              (SELECT count(*) FROM privacy_zones WHERE user_id = $1)::int AS zones,
              (SELECT count(*) FROM refresh_tokens WHERE user_id = $1)::int AS tokens,
              (SELECT count(*) FROM email_tokens WHERE user_id = $1)::int AS mails`,
      [user.id, run.id],
    );
    expect(counts).toEqual({ users: 0, activities: 0, points: 0, zones: 0, tokens: 0, mails: 0 });
    await api().get('/api/v1/me').set(bearer(user.token)).expect(401);
    await api().post('/api/v1/auth/login').send({ email: user.email, password: PASSWORD }).expect(401);
  });
});
