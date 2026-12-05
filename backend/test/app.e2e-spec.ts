// Runs against a real PostgreSQL + PostGIS (DATABASE_URL), e.g. `docker compose up -d db`.
import { randomUUID } from 'node:crypto';
import { gzipSync } from 'node:zlib';
import { afterAll, beforeAll, describe, expect, it, jest } from '@jest/globals';
import type { NestExpressApplication } from '@nestjs/platform-express';
import { JwtService } from '@nestjs/jwt';
import { Test } from '@nestjs/testing';
import { ThrottlerGuard } from '@nestjs/throttler';
import AdmZip from 'adm-zip';
import request from 'supertest';
import { DataSource } from 'typeorm';
import { ActivitiesService } from '../src/activities/activities.service.js';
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
  username: string;
  email: string;
  token: string;
  refreshToken: string;
}

async function signUp(username?: string): Promise<Account> {
  const n = randomUUID().slice(0, 8);
  const email = `u${n}@example.test`;
  username ??= `u_${n}`;
  await api().post('/api/v1/auth/register').send({ email, username, password: PASSWORD }).expect(201);
  await api().get(mailLink(email)).expect(200);
  const login = await api().post('/api/v1/auth/login').send({ email, password: PASSWORD }).expect(200);
  const me = await api().get('/api/v1/me').set(bearer(login.body.accessToken)).expect(200);
  return { id: me.body.id, username, email, token: login.body.accessToken, refreshToken: login.body.refreshToken };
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

const by = (account: Account) => ({
  get: (path: string) => api().get(`/api/v1${path}`).set(bearer(account.token)),
  put: (path: string) => api().put(`/api/v1${path}`).set(bearer(account.token)),
  post: (path: string) => api().post(`/api/v1${path}`).set(bearer(account.token)),
  patch: (path: string) => api().patch(`/api/v1${path}`).set(bearer(account.token)),
  del: (path: string) => api().delete(`/api/v1${path}`).set(bearer(account.token)),
});

const itemIds = (res: { body: { items: { activity: { id: string } }[] } }) => res.body.items.map((i) => i.activity.id);

async function exportZip(account: Account): Promise<AdmZip> {
  const res = await api()
    .get('/api/v1/me/export')
    .set(bearer(account.token))
    .buffer(true)
    .parse((r, done) => {
      const chunks: Buffer[] = [];
      r.on('data', (c: Buffer) => chunks.push(c));
      r.on('end', () => done(null, Buffer.concat(chunks)));
    })
    .expect(200);
  expect(res.headers['content-type']).toBe('application/zip');
  return new AdmZip(res.body as Buffer);
}

describe('auth', () => {
  it('registers, verifies, logs in, rotates refresh tokens, detects reuse and logs out', async () => {
    const n = randomUUID().slice(0, 8);
    const email = `a${n}@example.test`;
    await api().post('/api/v1/auth/register').send({ email, username: `a_${n}`, password: PASSWORD }).expect(201, {});
    const link = mailLink(email);
    // A taken email answers like a new sign-up; only the owner learns about it, by mail.
    await api().post('/api/v1/auth/register').send({ email: email.toUpperCase(), username: `b_${n}`, password: PASSWORD }).expect(201, {});
    expect(mails.at(-1)).toMatchObject({ to: email, subject: 'Your Paceon account' });
    expect((await app.get(DataSource).query('SELECT 1 FROM users WHERE username = $1', [`b_${n}`])).length).toBe(0);
    expect((await api().post('/api/v1/auth/register').send({ email: `b${n}@example.test`, username: `a_${n}`, password: PASSWORD }).expect(409)).body.code).toBe('USERNAME_TAKEN');
    expect((await api().post('/api/v1/auth/register').send({ email: 'x@example.test', username: 'NO', password: 'short' }).expect(400)).body.code).toBe('VALIDATION_FAILED');

    expect((await api().post('/api/v1/auth/login').send({ email, password: PASSWORD }).expect(403)).body.code).toBe('EMAIL_NOT_VERIFIED');
    expect(link).toMatch(/^\/api\/v1\/auth\/verify-email\?token=/);
    const page = await api().get(link).expect(200);
    expect(page.headers['content-type']).toMatch(/text\/html/);
    expect(page.headers['referrer-policy']).toBe('no-referrer');
    await api().get(link).expect(400); // single use
    await api().get('/api/v1/auth/verify-email?token=a&token=b').expect(400); // repeated parameter, not a 500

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
    const ageUsedTokens = () =>
      app.get(DataSource).query(`UPDATE refresh_tokens SET used_at = now() - interval '1 hour' WHERE used_at IS NOT NULL AND user_id = (SELECT id FROM users WHERE email = $1)`, [email]);
    // After the grace period, while no later token was used, both answers were lost (the phone stayed offline):
    // it rotates once more and the unused later tokens stop working.
    await ageUsedTokens();
    const recovered = (await api().post('/api/v1/auth/refresh').send({ refreshToken: first.refreshToken }).expect(200)).body;
    // A revoked later token showing up means it reached a client, so that "retry" was a thief with the old token:
    // the whole family is revoked, including the pair the retry issued.
    expect((await api().post('/api/v1/auth/refresh').send({ refreshToken: second.refreshToken }).expect(401)).body.code).toBe('INVALID_TOKEN');
    await api().post('/api/v1/auth/refresh').send({ refreshToken: recovered.refreshToken }).expect(401);
    await api().post('/api/v1/auth/refresh').send({ refreshToken: retried.refreshToken }).expect(401);

    // Once a later token was used, the old one presented after the grace period counts as leaked: the family is revoked.
    const fresh = (await api().post('/api/v1/auth/login').send({ email, password: PASSWORD }).expect(200)).body;
    const rotated = (await api().post('/api/v1/auth/refresh').send({ refreshToken: fresh.refreshToken }).expect(200)).body;
    const latest = (await api().post('/api/v1/auth/refresh').send({ refreshToken: rotated.refreshToken }).expect(200)).body;
    await ageUsedTokens();
    expect((await api().post('/api/v1/auth/refresh').send({ refreshToken: fresh.refreshToken }).expect(401)).body.code).toBe('INVALID_TOKEN');
    await api().post('/api/v1/auth/refresh').send({ refreshToken: latest.refreshToken }).expect(401);

    const third = (await api().post('/api/v1/auth/login').send({ email, password: PASSWORD }).expect(200)).body;
    await api().post('/api/v1/auth/logout').send({ refreshToken: third.refreshToken }).expect(204);
    await api().post('/api/v1/auth/refresh').send({ refreshToken: third.refreshToken }).expect(401);
    await api().post('/api/v1/auth/verify-email/resend').send({ email: `nobody${n}@example.test` }).expect(202);
  });

  it('refuses sign-ups while REGISTRATION_OPEN=false', async () => {
    const n = randomUUID().slice(0, 8);
    process.env.REGISTRATION_OPEN = 'false';
    try {
      const res = await api().post('/api/v1/auth/register').send({ email: `closed${n}@example.test`, username: `closed_${n}`, password: PASSWORD }).expect(403);
      expect(res.body.code).toBe('REGISTRATION_CLOSED');
    } finally {
      delete process.env.REGISTRATION_OPEN;
    }
    await api().post('/api/v1/auth/register').send({ email: `closed${n}@example.test`, username: `closed_${n}`, password: PASSWORD }).expect(201);
  });

  it('frees the email and username of an unverified sign-up whose link expired', async () => {
    const n = randomUUID().slice(0, 8);
    const email = `stale${n}@example.test`;
    await api().post('/api/v1/auth/register').send({ email, username: `stale_${n}`, password: PASSWORD }).expect(201);
    await api().post('/api/v1/auth/register').send({ email: `other${n}@example.test`, username: `stale_${n}`, password: PASSWORD }).expect(409);
    await app.get(DataSource).query(`UPDATE users SET created_at = now() - interval '25 hours' WHERE email = $1`, [email]);
    await api().post('/api/v1/auth/register').send({ email, username: `stale_${n}`, password: PASSWORD }).expect(201);
    expect(mailLink(email)).toMatch(/^\/api\/v1\/auth\/verify-email\?token=/); // a new account, not the "already registered" notice
  });

  it('verifies the email of an unverified account through a password reset', async () => {
    const n = randomUUID().slice(0, 8);
    const email = `r${n}@example.test`;
    await api().post('/api/v1/auth/register').send({ email, username: `r_${n}`, password: PASSWORD }).expect(201);
    await api().post('/api/v1/auth/password-reset').send({ email }).expect(202);
    await api().post(mailLink(email)).type('form').send({ password: 'a brand new password' }).expect(200);
    await api().post('/api/v1/auth/login').send({ email, password: 'a brand new password' }).expect(200);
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
    await api().post('/api/v1/me/privacy-zones').set(bearer(owner.token)).send({ lat: 52.015, lon: 13, radiusM: 150 }).expect(201);
    for (const a of [publicRun, privateRun, followersRun]) await put(owner, { activity: a, points: line() }).expect(200);
  });

  it('gives every new user and zone a secret offset of a quarter to half the radius', async () => {
    const ds = app.get(DataSource);
    for (const table of ['users', 'privacy_zones']) {
      const [row] = await ds.query(`SELECT privacy_offset, privacy_azimuth FROM ${table} WHERE ${table === 'users' ? 'id' : 'user_id'} = $1`, [owner.id]);
      expect(row.privacy_offset).toBeGreaterThanOrEqual(0.25);
      expect(row.privacy_offset).toBeLessThanOrEqual(0.5);
      expect(row.privacy_azimuth).toBeGreaterThanOrEqual(0);
      expect(row.privacy_azimuth).toBeLessThan(2 * Math.PI);
    }
  });

  it('hides PRIVATE and FOLLOWERS activities from others', async () => {
    for (const a of [privateRun, followersRun]) {
      await api().get(`/api/v1/activities/${a.id}`).set(bearer(other.token)).expect(404);
      await api().get(`/api/v1/activities/${a.id}/track`).set(bearer(other.token)).expect(404);
    }
    await api().get(`/api/v1/activities/${randomUUID()}`).set(bearer(other.token)).expect(404);
    const list = await api().get(`/api/v1/users/${owner.id}/activities`).set(bearer(other.token)).expect(200);
    expect(itemIds(list)).toEqual([publicRun.id]);
    expect(list.body.items[0]).toMatchObject({ owner: { id: owner.id }, hasTrack: true, kudosCount: 0, commentCount: 0, kudoed: false });
    const own = await api().get(`/api/v1/users/${owner.id}/activities?limit=2`).set(bearer(owner.token)).expect(200);
    expect(itemIds(own)).toEqual([followersRun.id, privateRun.id]);
    const rest = await api().get(`/api/v1/users/${owner.id}/activities?limit=2&cursor=${own.body.nextCursor}`).set(bearer(owner.token)).expect(200);
    expect(rest.body).toEqual({ items: [expect.objectContaining({ activity: expect.objectContaining({ id: publicRun.id }) })], nextCursor: null });
  });

  it('filters a PUBLIC track for others and returns the raw track to the owner', async () => {
    const raw = (await api().get(`/api/v1/activities/${publicRun.id}/track`).set(bearer(owner.token)).expect(200)).body;
    expect(raw).toHaveLength(30);
    expect(raw[0]).toMatchObject({ hAccuracy: 4, vAccuracy: 6, speed: 3.5, lat: 52 });

    // Pin the secret offsets: start/finish circles 100 m south of the first/last point, the zone 60 m north.
    const ds = app.get(DataSource);
    await ds.query('UPDATE users SET privacy_azimuth = pi(), privacy_offset = 0.5 WHERE id = $1', [owner.id]);
    await ds.query('UPDATE privacy_zones SET privacy_azimuth = 0, privacy_offset = 0.4 WHERE user_id = $1', [owner.id]);
    const filtered = (await api().get(`/api/v1/activities/${publicRun.id}/track`).set(bearer(other.token)).expect(200)).body;
    // hideStartFinishM defaults to 200 m; shifted 100 m south, the cut grows to 300 m. At the start it takes 0 and
    // 1 (211 m away; 111 m from the real start, so it must stay hidden) but not 2 (322 m); at the end 26–29.
    // The zone (150 m around point 15), centred 60 m north and grown to 210 m, takes 14–17.
    // Unshifted it would be 0, 1, 28, 29, 14–16: every one of those stays hidden.
    const kept = [...Array(30).keys()].filter((i) => ![0, 1, 26, 27, 28, 29, 14, 15, 16, 17].includes(i));
    expect(filtered.map((p: { lat: number }) => Math.round((p.lat - 52) * 1000))).toEqual(kept);
    // No time: with startTime and elapsedTimeS it would tell how far the first and last visible points are from the real spots.
    for (const p of filtered) expect(Object.keys(p).sort()).toEqual(['alt', 'lat', 'lon', 'segment']);

    // A larger radius keeps the same centres (still 100 m south), so the centres seen before and after the change
    // cannot pinpoint the real spot; the cut grows to 600 m. Start: 0–4 (4 is 544 m away, 5 is 655 m). End: 23–29
    // (23 is 566 m from the shifted centre). A shift scaled to 500 m (250 m) would have cut 21–29 at the end.
    // Unshifted 500 m circles would take 0–4 and 25–29: all hidden.
    await api().patch('/api/v1/me').set(bearer(owner.token)).send({ hideStartFinishM: 500 }).expect(200);
    const wider = (await api().get(`/api/v1/activities/${publicRun.id}/track`).set(bearer(other.token)).expect(200)).body;
    const keptWider = [...Array(30).keys()].filter((i) => !(i <= 4 || i >= 23 || (i >= 14 && i <= 17)));
    expect(wider.map((p: { lat: number }) => Math.round((p.lat - 52) * 1000))).toEqual(keptWider);

    await api().patch('/api/v1/me').set(bearer(owner.token)).send({ hideStartFinishM: 0 }).expect(200);
    const zoneOnly = (await api().get(`/api/v1/activities/${publicRun.id}/track`).set(bearer(other.token)).expect(200)).body;
    expect(zoneOnly).toHaveLength(26);
  });

  it('cuts at the ends of the track body when a lone stray fix comes first', async () => {
    // Offsets pinned by the previous test: start/finish circles 100 m south, 300 m with the default 200 m setting.
    await api().patch('/api/v1/me').set(bearer(owner.token)).send({ hideStartFinishM: 200 }).expect(200);
    const run = activity({ startTime: 1_700_000_300_000 });
    // A cold-start fix 1.1 km south, alone in its segment, then the real run from its start (lon 14: no privacy zone).
    const stray = { time: 1_699_999_990_000, lat: 51.99, lon: 14, alt: 30, segment: 0 };
    await put(owner, { activity: run, points: [stray, ...line(14).map((p) => ({ ...p, segment: 1 }))] }).expect(200);
    const filtered = (await api().get(`/api/v1/activities/${run.id}/track`).set(bearer(other.token)).expect(200)).body;
    // Cut only around the stray, the real start (points 0 and 1) would be visible.
    const kept = [...Array(30).keys()].filter((i) => i >= 2 && i <= 25);
    expect(filtered.map((p: { lat: number }) => Math.round((p.lat - 52) * 1000))).toEqual(kept);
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
    expect(profile).toEqual({ id: owner.id, username: expect.any(String), restricted: true, followStatus: 'NONE', followsYou: false });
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
    expect(track).toHaveLength(30);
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
    // Without a valid token the request is refused before the body is read, as 401 so clients refresh.
    await api().put(path).set('Content-Type', 'application/json').send(body).expect(401);
    await api().put(path).set('Authorization', 'Bearer not-a-jwt').set('Content-Type', 'application/json').send(body).expect(401);
    const expired = app.get(JwtService).sign({ sub: owner.id, exp: Math.floor(Date.now() / 1000) - 60 });
    await api().put(path).set(bearer(expired)).set('Content-Type', 'application/json').send(body).expect(401);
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
    const jpeg = Buffer.concat([Buffer.from([0xff, 0xd8, 0xff, 0xe0]), Buffer.alloc(100)]);
    await api().put('/api/v1/me/photo').set(bearer(user.token)).set('Content-Type', 'image/jpeg').send(jpeg).expect(204);

    const zip = await exportZip(user);
    expect(zip.getEntries().map((e) => e.entryName).sort()).toEqual(['account.json', 'activities.json', `gpx/${run.id}.gpx`, 'photo.jpg', 'social.json']);
    expect(zip.readFile('photo.jpg')).toEqual(jpeg);
    expect(JSON.parse(zip.readAsText('social.json'))).toEqual({ following: [], followers: [], comments: [] });
    const account = JSON.parse(zip.readAsText('account.json'));
    expect(account).toMatchObject({ id: user.id, email: user.email, privacyZones: [{ lat: 52, lon: 13, radiusM: 500 }] });
    const activities = JSON.parse(zip.readAsText('activities.json'));
    expect(activities.map((a: { id: string }) => a.id).sort()).toEqual([run.id, gym.id].sort());
    expect(activities.find((a: { id: string }) => a.id === gym.id).gymSets).toEqual([{ setIndex: 0, exercise: 'Row', reps: 10, weightKg: null }]);
    expect(zip.readAsText(`gpx/${run.id}.gpx`).match(/<trkpt /g)).toHaveLength(30);
  });

  it('fails the download instead of ending a truncated zip cleanly when the export breaks midway', async () => {
    const user = await signUp();
    await put(user, { activity: activity(), points: line() }).expect(200);
    const rawTrack = jest.spyOn(app.get(ActivitiesService), 'rawTrack').mockRejectedValueOnce(new Error('database went away'));
    try {
      const outcome = await new Promise<{ status?: number; complete: boolean }>((resolve) => {
        api()
          .get('/api/v1/me/export')
          .set(bearer(user.token))
          .buffer(true)
          .parse((r, done) => {
            r.on('data', () => undefined);
            r.on('error', () => undefined);
            r.on('close', () => done(null, (r as unknown as { complete: boolean }).complete));
          })
          .end((err, res) => resolve({ status: res?.status, complete: !err && res?.body === true }));
      });
      expect(rawTrack).toHaveBeenCalled();
      // The track is read after the zip started streaming, so the 200 is already sent: only the abort is left.
      expect(outcome.complete).toBe(false);
    } finally {
      rawTrack.mockRestore();
    }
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

describe('social', () => {
  type Item = { type: string; actor: { id: string }; activityId: string | null; read: boolean };
  const notifications = async (account: Account): Promise<Item[]> => (await by(account).get('/notifications').expect(200)).body.items;
  const unread = async (account: Account): Promise<number> => (await by(account).get('/notifications/unread-count').expect(200)).body.count;
  const userIds = (res: { body: { items: { id: string }[] } }) => res.body.items.map((u) => u.id);
  const setProfile = (account: Account, profileVisibility: string) => by(account).patch('/me').send({ profileVisibility }).expect(200);

  it('follows a PUBLIC profile at once, notifies, and unfollowing removes the notification', async () => {
    const alice = await signUp();
    const bob = await signUp();
    expect((await by(bob).put(`/users/${alice.id}/follow`).expect(200)).body).toEqual({ status: 'ACCEPTED' });
    expect((await by(bob).put(`/users/${alice.id}/follow`).expect(200)).body).toEqual({ status: 'ACCEPTED' });
    expect((await by(bob).put(`/users/${bob.id}/follow`).expect(400)).body.code).toBe('VALIDATION_FAILED');
    await by(bob).put(`/users/${randomUUID()}/follow`).expect(404);

    expect(await unread(alice)).toBe(1);
    expect(await notifications(alice)).toEqual([
      { id: expect.any(String), type: 'FOLLOW', actor: { id: bob.id, username: bob.username, displayName: '', hasPhoto: false }, activityId: null, createdAt: expect.any(Number), read: false },
    ]);
    expect(await notifications(bob)).toEqual([]);

    expect((await by(bob).get(`/users/${alice.id}`).expect(200)).body).toEqual({
      id: alice.id, username: alice.username, restricted: false, followStatus: 'ACCEPTED', followsYou: false,
      displayName: '', bio: '', hasPhoto: false, followerCount: 1, followingCount: 0,
    });
    expect((await by(alice).get(`/users/${bob.id}`).expect(200)).body).toMatchObject({ followStatus: 'NONE', followsYou: true, followingCount: 1 });
    expect((await by(alice).get(`/users/${alice.id}`).expect(200)).body).toMatchObject({ followStatus: 'NONE', followsYou: false, restricted: false });
    const carol = await signUp();
    expect(userIds(await by(carol).get(`/users/${alice.id}/followers`).expect(200))).toEqual([bob.id]);
    expect((await by(carol).get(`/users/${bob.id}/following`).expect(200)).body).toEqual({
      items: [{ id: alice.id, username: alice.username, displayName: '', hasPhoto: false }], nextCursor: null,
    });

    await by(bob).del(`/users/${alice.id}/follow`).expect(204);
    await by(bob).del(`/users/${alice.id}/follow`).expect(204);
    expect(await unread(alice)).toBe(0);
    expect(userIds(await by(carol).get(`/users/${alice.id}/followers`).expect(200))).toEqual([]);

    // Toggling never piles notifications up; read-all marks them read.
    for (let i = 0; i < 3; i++) {
      await by(bob).put(`/users/${alice.id}/follow`).expect(200);
      await by(bob).del(`/users/${alice.id}/follow`).expect(204);
    }
    await by(bob).put(`/users/${alice.id}/follow`).expect(200);
    await by(carol).put(`/users/${alice.id}/follow`).expect(200);
    expect(await unread(alice)).toBe(2);
    await by(alice).post('/notifications/read').expect(204);
    expect(await unread(alice)).toBe(0);
    expect((await notifications(alice)).map((n) => [n.actor.id, n.read])).toEqual([[carol.id, true], [bob.id, true]]);

    const first = (await by(alice).get('/notifications?limit=1').expect(200)).body;
    const second = (await by(alice).get(`/notifications?limit=1&cursor=${first.nextCursor}`).expect(200)).body;
    expect([first.items[0].actor.id, second.items[0].actor.id, second.nextCursor]).toEqual([carol.id, bob.id, null]);
    const followers = (await by(alice).get(`/users/${alice.id}/followers?limit=1`).expect(200)).body;
    expect(followers.items.map((u: { id: string }) => u.id)).toEqual([carol.id]);
    expect(userIds(await by(alice).get(`/users/${alice.id}/followers?limit=1&cursor=${followers.nextCursor}`).expect(200))).toEqual([bob.id]);
    await by(alice).get('/notifications?cursor=garbage').expect(400);
    await by(alice).get(`/users/${alice.id}/followers?cursor=${Buffer.from(JSON.stringify([1.5, randomUUID()])).toString('base64url')}`).expect(400);
  });

  it('requests to follow a FOLLOWERS profile; only accepted followers see FOLLOWERS activities, nobody else PRIVATE ones', async () => {
    const owner = await signUp();
    const fan = await signUp();
    const stranger = await signUp();
    await setProfile(owner, 'FOLLOWERS');
    const pub = activity({ startTime: 1_000 });
    const fol = activity({ visibility: 'FOLLOWERS', startTime: 3_000 });
    const priv = activity({ visibility: 'PRIVATE', startTime: 5_000 });
    for (const a of [pub, fol, priv]) await put(owner, { activity: a, points: line() }).expect(200);
    const fanRun = activity({ visibility: 'PRIVATE', startTime: 2_000 });
    await put(fan, { activity: fanRun }).expect(200);

    expect((await by(fan).put(`/users/${owner.id}/follow`).expect(200)).body).toEqual({ status: 'PENDING' });
    expect((await notifications(owner)).map((n) => [n.type, n.actor.id])).toEqual([['FOLLOW_REQUEST', fan.id]]);
    expect(userIds(await by(owner).get('/me/follow-requests').expect(200))).toEqual([fan.id]);
    expect((await by(fan).get(`/users/${owner.id}`).expect(200)).body).toEqual({ id: owner.id, username: owner.username, restricted: true, followStatus: 'PENDING', followsYou: false });

    for (const viewer of [fan, stranger]) {
      for (const a of [pub, fol, priv]) {
        await by(viewer).get(`/activities/${a.id}`).expect(404);
        await by(viewer).get(`/feed/${a.id}`).expect(404);
      }
      expect((await by(viewer).get(`/users/${owner.id}/activities`).expect(200)).body).toEqual({ items: [], nextCursor: null });
      expect((await by(viewer).get(`/users/${owner.id}/followers`).expect(200)).body).toEqual({ items: [], nextCursor: null });
    }
    expect(itemIds(await by(fan).get('/feed').expect(200))).toEqual([fanRun.id]);

    await by(owner).post(`/me/follow-requests/${fan.id}/accept`).expect(204);
    await by(owner).post(`/me/follow-requests/${fan.id}/accept`).expect(404);
    await by(owner).post(`/me/follow-requests/${stranger.id}/accept`).expect(404);
    expect(await notifications(owner)).toEqual([]);
    expect((await notifications(fan)).map((n) => [n.type, n.actor.id])).toEqual([['FOLLOW_ACCEPTED', owner.id]]);
    expect(userIds(await by(owner).get('/me/follow-requests').expect(200))).toEqual([]);

    expect((await by(fan).get(`/users/${owner.id}`).expect(200)).body).toMatchObject({ restricted: false, followStatus: 'ACCEPTED', followerCount: 1 });
    await by(fan).get(`/activities/${fol.id}`).expect(200);
    expect((await by(fan).get(`/activities/${fol.id}/track`).expect(200)).body.length).toBeGreaterThan(0);
    await by(fan).get(`/activities/${priv.id}`).expect(404);
    await by(fan).get(`/feed/${priv.id}`).expect(404);
    expect(itemIds(await by(fan).get(`/users/${owner.id}/activities`).expect(200))).toEqual([fol.id, pub.id]);
    expect(itemIds(await by(fan).get('/feed').expect(200))).toEqual([fol.id, fanRun.id, pub.id]);
    expect((await by(fan).get(`/feed/${fol.id}`).expect(200)).body).toMatchObject({ activity: { id: fol.id, visibility: 'FOLLOWERS' }, owner: { id: owner.id }, hasTrack: true });
    expect(userIds(await by(stranger).get(`/users/${owner.id}/followers`).expect(200))).toEqual([]);
    expect(userIds(await by(fan).get(`/users/${owner.id}/followers`).expect(200))).toEqual([fan.id]);
    for (const a of [pub, fol]) await by(stranger).get(`/activities/${a.id}`).expect(404);

    // Removing the follower takes it all back, including the acceptance notification.
    await by(owner).del(`/me/followers/${fan.id}`).expect(204);
    await by(owner).del(`/me/followers/${fan.id}`).expect(204);
    await by(fan).get(`/activities/${fol.id}`).expect(404);
    expect(itemIds(await by(fan).get('/feed').expect(200))).toEqual([fanRun.id]);
    expect(await notifications(fan)).toEqual([]);
  });

  it('declines and withdraws requests; becoming PUBLIC accepts the pending ones', async () => {
    const owner = await signUp();
    const [a, b, c] = [await signUp(), await signUp(), await signUp()];
    await setProfile(owner, 'FOLLOWERS');
    for (const u of [a, b, c]) expect((await by(u).put(`/users/${owner.id}/follow`).expect(200)).body.status).toBe('PENDING');
    expect(userIds(await by(owner).get('/me/follow-requests').expect(200))).toEqual([c.id, b.id, a.id]);

    await by(owner).del(`/me/follow-requests/${a.id}`).expect(204);
    await by(owner).del(`/me/follow-requests/${a.id}`).expect(204);
    await by(b).del(`/users/${owner.id}/follow`).expect(204);
    expect((await notifications(owner)).map((n) => n.actor.id)).toEqual([c.id]);
    expect((await by(a).get(`/users/${owner.id}`).expect(200)).body.followStatus).toBe('NONE');

    await setProfile(owner, 'PUBLIC');
    expect((await by(c).get(`/users/${owner.id}`).expect(200)).body).toMatchObject({ followStatus: 'ACCEPTED', restricted: false });
    expect((await notifications(c)).map((n) => [n.type, n.actor.id])).toEqual([['FOLLOW_ACCEPTED', owner.id]]);
    expect(await notifications(owner)).toEqual([]);
    expect(userIds(await by(owner).get('/me/follow-requests').expect(200))).toEqual([]);
    expect(userIds(await by(owner).get(`/users/${owner.id}/followers`).expect(200))).toEqual([c.id]);
  });

  it('never shows a PRIVATE profile, not even to followers', async () => {
    const owner = await signUp();
    const follower = await signUp();
    const run = activity();
    await put(owner, { activity: run }).expect(200);
    await by(follower).put(`/users/${owner.id}/follow`).expect(200);
    await by(owner).patch('/me').send({ profileVisibility: 'PRIVATE', displayName: 'Hidden Name' }).expect(200);
    expect((await by(follower).get(`/users/${owner.id}`).expect(200)).body).toEqual({ id: owner.id, username: owner.username, restricted: true, followStatus: 'ACCEPTED', followsYou: false });
    await by(follower).get(`/activities/${run.id}`).expect(404);
    await by(follower).get(`/feed/${run.id}`).expect(404);
    await by(follower).put(`/activities/${run.id}/kudos`).expect(404);
    expect(itemIds(await by(follower).get('/feed').expect(200))).toEqual([]);
    expect(itemIds(await by(follower).get(`/users/${owner.id}/activities`).expect(200))).toEqual([]);
    expect(userIds(await by(follower).get(`/users/${follower.id}/following`).expect(200))).toEqual([owner.id]);
    expect((await by(follower).get(`/users/${follower.id}/following`).expect(200)).body.items[0].displayName).toBe('');
    expect((await by(follower).get(`/users/${owner.id}/following`).expect(200)).body.items).toEqual([]);
  });

  it('pages the feed by start time, including own activities, without unfollowed users', async () => {
    const me = await signUp();
    const friend = await signUp();
    const stranger = await signUp();
    await by(me).put(`/users/${friend.id}/follow`).expect(200);
    const runs = [10, 20, 30, 40, 50].map((t) => activity({ startTime: t * 1000, visibility: t % 20 ? 'PUBLIC' : 'PRIVATE' }));
    for (const r of runs) await put(r.startTime % 20_000 ? friend : me, { activity: r }).expect(200);
    await put(friend, { activity: activity({ startTime: 60_000, visibility: 'PRIVATE' }) }).expect(200);
    await put(stranger, { activity: activity({ startTime: 45_000 }) }).expect(200);

    const seen: string[] = [];
    let cursor: string | null = null;
    let pages = 0;
    do {
      const page: { body: { items: { activity: { id: string } }[]; nextCursor: string | null } } = await by(me).get(`/feed?limit=2${cursor ? `&cursor=${cursor}` : ''}`).expect(200);
      seen.push(...itemIds(page));
      cursor = page.body.nextCursor;
      pages++;
    } while (cursor);
    expect(seen).toEqual([...runs].reverse().map((r) => r.id));
    expect(pages).toBe(3);
    await by(me).get('/feed?cursor=nonsense').expect(400);
    await by(me).get('/feed?limit=51').expect(400);
  });

  it('gives kudos idempotently and counts them in feed items', async () => {
    const owner = await signUp();
    const fan = await signUp();
    const run = activity();
    const hidden = activity({ visibility: 'PRIVATE' });
    await put(owner, { activity: run }).expect(200);
    await put(owner, { activity: hidden }).expect(200);

    await by(fan).put(`/activities/${run.id}/kudos`).expect(204);
    await by(fan).put(`/activities/${run.id}/kudos`).expect(204);
    expect((await by(owner).put(`/activities/${run.id}/kudos`).expect(400)).body.code).toBe('VALIDATION_FAILED');
    await by(fan).put(`/activities/${hidden.id}/kudos`).expect(404);
    await by(fan).del(`/activities/${hidden.id}/kudos`).expect(404);
    await by(fan).get(`/activities/${hidden.id}/kudos`).expect(404);
    await by(fan).put(`/activities/${randomUUID()}/kudos`).expect(404);

    expect((await notifications(owner)).map((n) => [n.type, n.actor.id, n.activityId])).toEqual([['KUDOS', fan.id, run.id]]);
    expect((await by(fan).get(`/feed/${run.id}`).expect(200)).body).toMatchObject({ kudosCount: 1, kudoed: true, commentCount: 0 });
    expect((await by(owner).get(`/feed/${run.id}`).expect(200)).body).toMatchObject({ kudosCount: 1, kudoed: false });
    expect((await by(owner).get('/feed').expect(200)).body.items.find((i: { activity: { id: string } }) => i.activity.id === run.id)).toMatchObject({ kudosCount: 1 });
    expect(userIds(await by(owner).get(`/activities/${run.id}/kudos`).expect(200))).toEqual([fan.id]);

    await by(fan).del(`/activities/${run.id}/kudos`).expect(204);
    await by(fan).del(`/activities/${run.id}/kudos`).expect(204);
    expect(await notifications(owner)).toEqual([]);
    expect((await by(fan).get(`/feed/${run.id}`).expect(200)).body).toMatchObject({ kudosCount: 0, kudoed: false });
  });

  it('creates, lists and deletes comments with author and owner permissions', async () => {
    const owner = await signUp();
    const fan = await signUp();
    const stranger = await signUp();
    const run = activity();
    const hidden = activity({ visibility: 'FOLLOWERS' });
    await put(owner, { activity: run }).expect(200);
    await put(owner, { activity: hidden }).expect(200);

    const first = (await by(fan).post(`/activities/${run.id}/comments`).send({ text: '  Nice run  ' }).expect(201)).body;
    expect(first).toEqual({
      id: expect.any(String), activityId: run.id, text: 'Nice run', createdAt: expect.any(Number), canDelete: true,
      author: { id: fan.id, username: fan.username, displayName: '', hasPhoto: false },
    });
    for (const text of ['   ', 'x'.repeat(1001), 42]) {
      expect((await by(fan).post(`/activities/${run.id}/comments`).send({ text }).expect(400)).body.code).toBe('VALIDATION_FAILED');
    }
    await by(fan).post(`/activities/${hidden.id}/comments`).send({ text: 'Hi' }).expect(404);
    await by(fan).get(`/activities/${hidden.id}/comments`).expect(404);
    const second = (await by(stranger).post(`/activities/${run.id}/comments`).send({ text: 'x'.repeat(1000) }).expect(201)).body;
    await by(owner).post(`/activities/${run.id}/comments`).send({ text: 'Thanks' }).expect(201);
    expect((await notifications(owner)).map((n) => [n.type, n.actor.id])).toEqual([['COMMENT', stranger.id], ['COMMENT', fan.id]]);

    const list = (await by(stranger).get(`/activities/${run.id}/comments`).expect(200)).body;
    expect(list.items.map((c: { id: string; canDelete: boolean }) => [c.id, c.canDelete])).toEqual([[first.id, false], [second.id, true], [expect.any(String), false]]);
    expect((await by(owner).get(`/activities/${run.id}/comments`).expect(200)).body.items.every((c: { canDelete: boolean }) => c.canDelete)).toBe(true);
    const page = (await by(fan).get(`/activities/${run.id}/comments?limit=2`).expect(200)).body;
    const rest = (await by(fan).get(`/activities/${run.id}/comments?limit=2&cursor=${page.nextCursor}`).expect(200)).body;
    expect([...page.items, ...rest.items].map((c: { id: string }) => c.id)).toEqual(list.items.map((c: { id: string }) => c.id));
    expect(rest.nextCursor).toBeNull();
    expect((await by(fan).get(`/feed/${run.id}`).expect(200)).body.commentCount).toBe(3);

    await by(stranger).del(`/activities/${run.id}/comments/${first.id}`).expect(404);
    await by(fan).del(`/activities/${hidden.id}/comments/${first.id}`).expect(404);
    await by(owner).del(`/activities/${run.id}/comments/${first.id}`).expect(204);
    await by(owner).del(`/activities/${run.id}/comments/${first.id}`).expect(404);
    await by(stranger).del(`/activities/${run.id}/comments/${second.id}`).expect(204);
    expect(await notifications(owner)).toEqual([]);
    expect((await by(fan).get(`/feed/${run.id}`).expect(200)).body.commentCount).toBe(1);
  });

  it('limits comments to 30 a minute per account, not per IP', async () => {
    const owner = await signUp();
    const spammer = await signUp();
    const fan = await signUp();
    const run = activity();
    await put(owner, { activity: run }).expect(200);

    for (let i = 0; i < 30; i++) await by(spammer).post(`/activities/${run.id}/comments`).send({ text: `Spam ${i}` }).expect(201);
    await by(spammer).post(`/activities/${run.id}/comments`).send({ text: 'One more' }).expect(429);
    // Same test client, so the same IP: its own counter.
    await by(fan).post(`/activities/${run.id}/comments`).send({ text: 'Nice run' }).expect(201);
  });

  it('removes kudos, comments and their notifications when an activity is tombstoned', async () => {
    const owner = await signUp();
    const fan = await signUp();
    const run = activity();
    await put(owner, { activity: run }).expect(200);
    await by(fan).put(`/activities/${run.id}/kudos`).expect(204);
    await by(fan).post(`/activities/${run.id}/comments`).send({ text: 'Great' }).expect(201);
    await by(owner).del(`/activities/${run.id}`).expect(204);

    const [counts] = await app.get(DataSource).query(
      `SELECT (SELECT count(*) FROM kudos WHERE activity_id = $1)::int AS kudos,
              (SELECT count(*) FROM comments WHERE activity_id = $1)::int AS comments,
              (SELECT count(*) FROM notifications WHERE recipient_id = $2)::int AS notifications`,
      [run.id, owner.id],
    );
    expect(counts).toEqual({ kudos: 0, comments: 0, notifications: 0 });
    await by(fan).get(`/feed/${run.id}`).expect(404);
    await by(fan).put(`/activities/${run.id}/kudos`).expect(404);
    await by(fan).get(`/activities/${run.id}/comments`).expect(404);
  });

  it('searches usernames by prefix and visible display names', async () => {
    const tag = randomUUID().replace(/-/g, '').slice(0, 8);
    const searcher = await signUp();
    const beta = await signUp(`s${tag}_beta`);
    const alpha = await signUp(`s${tag}_alpha`);
    const prefixed = await signUp(`q${tag}_d`);
    const named = await signUp();
    await by(named).patch('/me').send({ displayName: `Zed Q${tag.toUpperCase()} Lee` }).expect(200);

    const search = async (query: string, account = searcher) => (await by(account).get('/users').query({ query }).expect(200)).body.items;
    expect(await search(`S${tag}`)).toEqual([
      { id: alpha.id, username: alpha.username, displayName: '', hasPhoto: false },
      { id: beta.id, username: beta.username, displayName: '', hasPhoto: false },
    ]);
    expect((await search(`  s${tag}_a  `)).map((u: { id: string }) => u.id)).toEqual([alpha.id]);
    expect((await search(`s${tag}`, alpha)).map((u: { id: string }) => u.id)).toEqual([beta.id]);
    expect((await search(`q${tag}`)).map((u: { id: string }) => u.id)).toEqual([prefixed.id, named.id]);
    expect((await by(searcher).get('/users').query({ query: `s${tag}`, limit: 1 }).expect(200)).body.items).toHaveLength(1);
    // LIKE wildcards are literal.
    expect(await search(`s${tag}%`)).toEqual([]);
    expect(await search(`s${tag.slice(0, 6)}__`)).toEqual([]);

    await setProfile(named, 'PRIVATE');
    expect((await search(`q${tag}`)).map((u: { id: string }) => u.id)).toEqual([prefixed.id]);
    await setProfile(prefixed, 'FOLLOWERS');
    expect(await search(`q${tag}_`)).toEqual([{ id: prefixed.id, username: prefixed.username, displayName: '', hasPhoto: false }]);

    for (const query of ['a', ' a ', 'x'.repeat(31), '']) {
      expect((await by(searcher).get('/users').query({ query }).expect(400)).body.code).toBe('VALIDATION_FAILED');
    }
    await by(searcher).get('/users').expect(400);
  });

  it('exports social.json and deletes follows, kudos, comments and notifications with the account', async () => {
    const user = await signUp();
    const followed = await signUp();
    const fan = await signUp();
    const pending = await signUp();
    await setProfile(pending, 'FOLLOWERS');
    const theirs = activity();
    const mine = activity();
    await put(followed, { activity: theirs }).expect(200);
    await put(user, { activity: mine }).expect(200);
    await by(user).put(`/users/${followed.id}/follow`).expect(200);
    await by(user).put(`/users/${pending.id}/follow`).expect(200);
    await by(fan).put(`/users/${user.id}/follow`).expect(200);
    await by(user).put(`/activities/${theirs.id}/kudos`).expect(204);
    const comment = (await by(user).post(`/activities/${theirs.id}/comments`).send({ text: 'Mine' }).expect(201)).body;
    await by(fan).put(`/activities/${mine.id}/kudos`).expect(204);
    await by(fan).post(`/activities/${mine.id}/comments`).send({ text: 'Yours' }).expect(201);

    const zip = await exportZip(user);
    expect(JSON.parse(zip.readAsText('social.json'))).toEqual({
      following: [followed.username],
      followers: [fan.username],
      comments: [{ activityId: theirs.id, text: 'Mine', createdAt: comment.createdAt }],
    });

    await by(user).del('/me').send({ password: PASSWORD }).expect(204);
    const [counts] = await app.get(DataSource).query(
      `SELECT (SELECT count(*) FROM follows WHERE follower_id = $1 OR followee_id = $1)::int AS follows,
              (SELECT count(*) FROM kudos WHERE user_id = $1 OR activity_id = $2)::int AS kudos,
              (SELECT count(*) FROM comments WHERE user_id = $1 OR activity_id = $2)::int AS comments,
              (SELECT count(*) FROM notifications WHERE recipient_id = $1 OR actor_id = $1)::int AS notifications`,
      [user.id, mine.id],
    );
    expect(counts).toEqual({ follows: 0, kudos: 0, comments: 0, notifications: 0 });
    expect((await by(followed).get(`/feed/${theirs.id}`).expect(200)).body).toMatchObject({ kudosCount: 0, commentCount: 0 });
  });
});
