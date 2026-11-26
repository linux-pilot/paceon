import { Injectable } from '@nestjs/common';
import { isUUID } from 'class-validator';
import { DataSource, EntityManager, In } from 'typeorm';
import { apiError, notFound } from '../common.js';
import { ActivityDto, ActivityPage, ChangesPage, PutActivityRequest, RemoteActivity, SyncResult, TrackPointDto } from '../dto.js';
import { Activity, GymSet, User } from '../entities.js';
import { activityVisibleTo, FILTERED_TRACK_SQL, PointRow, profileVisibleTo, RAW_TRACK_SQL, toPoint } from './privacy.js';
import { checkTrack } from './track.js';

const POINT_CHUNK = 10_000;
const NEXT_SEQ = () => "nextval('activity_change_seq')";

@Injectable()
export class ActivitiesService {
  constructor(private readonly ds: DataSource) {}

  async put(userId: string, id: string, body: PutActivityRequest): Promise<SyncResult> {
    const { activity, points } = body;
    if (activity.id !== id) throw apiError(400, 'VALIDATION_FAILED', 'activity.id must equal the id in the path');
    const setIndexes = new Set((activity.gymSets ?? []).map((s) => s.setIndex));
    if (setIndexes.size !== (activity.gymSets ?? []).length) throw apiError(400, 'VALIDATION_FAILED', 'gymSets must have distinct setIndex values');
    const problem = points ? checkTrack(points) : null;
    if (problem) throw apiError(400, 'VALIDATION_FAILED', problem);

    return this.ds.transaction(async (m) => {
      await lockUser(m, userId);
      const existing = await m.findOneBy(Activity, { id });
      if (!existing) {
        await m.insert(Activity, { id, userId, version: 1, hasTrack: !!points?.length, ...columns(activity) });
        await replaceSets(m, id, activity);
        if (points?.length) await insertPoints(m, id, points);
        return { id, version: 1 };
      }
      if (existing.userId !== userId) throw notFound();
      if (existing.deleted) throw apiError(410, 'ACTIVITY_DELETED', 'The activity was deleted');
      if (body.baseVersion !== existing.version) {
        const server = await this.remote(m, existing);
        // A retried request whose first attempt succeeded: same content, nothing to resolve.
        if (JSON.stringify(server.activity) === JSON.stringify(canonical(activity))) return { id, version: existing.version };
        throw apiError(409, 'VERSION_CONFLICT', 'The activity changed on the server', { server });
      }
      // A stored track is immutable; a track arriving later is stored once.
      const storeTrack = !existing.hasTrack && !!points?.length;
      if (storeTrack) await insertPoints(m, id, points!);
      const version = existing.version + 1;
      await m.update(Activity, id, { ...columns(activity), version, hasTrack: existing.hasTrack || storeTrack, changeSeq: NEXT_SEQ });
      await replaceSets(m, id, activity);
      return { id, version };
    });
  }

  /** Keeps a tombstone so other installations learn about the deletion. */
  async delete(userId: string, id: string): Promise<void> {
    await this.ds.transaction(async (m) => {
      await lockUser(m, userId);
      const existing = await m.findOneBy(Activity, { id });
      if (!existing || existing.userId !== userId) throw notFound();
      if (existing.deleted) return;
      await m.delete(GymSet, { activityId: id });
      await m.query('DELETE FROM track_points WHERE activity_id = $1', [id]);
      const cleared = Object.fromEntries(Object.keys(columns({} as ActivityDto)).map((k) => [k, null]));
      await m.update(Activity, id, { ...cleared, deleted: true, hasTrack: false, version: existing.version + 1, changeSeq: NEXT_SEQ });
    });
  }

  async get(viewerId: string, id: string): Promise<ActivityDto> {
    const { activity } = await this.visible(viewerId, id);
    const sets = await loadSets(this.ds.manager, [id]);
    return toDto(activity, sets.get(id));
  }

  async track(viewerId: string, id: string): Promise<TrackPointDto[]> {
    const { activity, owner } = await this.visible(viewerId, id);
    if (!activity.hasTrack) return [];
    if (owner.id === viewerId) return this.rawTrack(id);
    const rows: PointRow[] = await this.ds.query(FILTERED_TRACK_SQL, [id, owner.hideStartFinishM, owner.id]);
    return rows.map((r) => toPoint(r, false));
  }

  async rawTrack(id: string): Promise<TrackPointDto[]> {
    const rows: PointRow[] = await this.ds.query(RAW_TRACK_SQL, [id]);
    return rows.map((r) => toPoint(r, true));
  }

  async changes(userId: string, cursor: string | undefined, limit: number): Promise<ChangesPage> {
    const after = cursor ? decodeSeq(cursor) : 0;
    const rows = await this.ds
      .getRepository(Activity)
      .createQueryBuilder('a')
      .where('a.user_id = :userId AND a.change_seq > :after', { userId, after })
      .orderBy('a.change_seq', 'ASC')
      .limit(limit + 1)
      .getMany();
    const page = rows.slice(0, limit);
    const sets = await loadSets(this.ds.manager, page.map((a) => a.id));
    return {
      items: page.map((a) => remoteOf(a, sets.get(a.id))),
      nextCursor: page.length ? encodeSeq(page[page.length - 1].changeSeq) : cursor || null,
      hasMore: rows.length > limit,
    };
  }

  /** Newest first; only what `viewerId` may see. */
  async listForUser(viewerId: string, ownerId: string, cursor: string | undefined, limit: number): Promise<ActivityPage> {
    const owner = await this.ds.manager.findOneBy(User, { id: ownerId });
    if (!owner) throw notFound();
    if (!profileVisibleTo(owner, viewerId)) return { items: [], nextCursor: null };
    const query = this.ds.getRepository(Activity).createQueryBuilder('a').where('a.user_id = :ownerId AND NOT a.deleted', { ownerId });
    if (ownerId !== viewerId) query.andWhere(`a.visibility = 'PUBLIC'`);
    if (cursor) {
      const [startTime, id] = decodeListCursor(cursor);
      query.andWhere('(a.start_time, a.id) < (:startTime, :id)', { startTime, id });
    }
    const rows = await query.orderBy('a.start_time', 'DESC').addOrderBy('a.id', 'DESC').limit(limit + 1).getMany();
    const page = rows.slice(0, limit);
    const sets = await loadSets(this.ds.manager, page.map((a) => a.id));
    const last = page[page.length - 1];
    return {
      items: page.map((a) => toDto(a, sets.get(a.id))),
      nextCursor: rows.length > limit ? Buffer.from(JSON.stringify([last.startTime, last.id])).toString('base64url') : null,
    };
  }

  /** Every live activity of a user with gym sets, for the data export. */
  async allOf(userId: string): Promise<RemoteActivity[]> {
    const rows = await this.ds.getRepository(Activity).find({ where: { userId, deleted: false }, order: { startTime: 'ASC' } });
    const sets = await loadSets(this.ds.manager, rows.map((a) => a.id));
    return rows.map((a) => remoteOf(a, sets.get(a.id)));
  }

  /** The activity when `viewerId` may see it; 404 exactly like a missing one otherwise. */
  private async visible(viewerId: string, id: string): Promise<{ activity: Activity; owner: User }> {
    const activity = await this.ds.manager.findOneBy(Activity, { id });
    if (!activity) throw notFound();
    const owner = await this.ds.manager.findOneByOrFail(User, { id: activity.userId });
    if (!activityVisibleTo(activity, owner, viewerId)) throw notFound();
    return { activity, owner };
  }

  private async remote(m: EntityManager, a: Activity): Promise<RemoteActivity> {
    return remoteOf(a, (await loadSets(m, [a.id])).get(a.id));
  }
}

/** Serializes one user's writes so change_seq order equals commit order for the change feed. */
async function lockUser(m: EntityManager, userId: string): Promise<void> {
  await m.query('SELECT pg_advisory_xact_lock(hashtextextended($1, 0))', [userId]);
}

function columns(a: ActivityDto) {
  return {
    type: a.type,
    title: a.title,
    description: a.description,
    startTime: a.startTime,
    zoneId: a.zoneId,
    distanceM: a.distanceM ?? null,
    movingTimeS: a.movingTimeS,
    elapsedTimeS: a.elapsedTimeS,
    elevGainM: a.elevGainM ?? null,
    elevLossM: a.elevLossM ?? null,
    maxSpeedMps: a.maxSpeedMps ?? null,
    visibility: a.visibility,
    source: a.source,
    updatedAt: a.updatedAt,
  };
}

/** The one JSON shape of an activity; also used to recognise retried requests. */
function canonical(a: ActivityDto): ActivityDto {
  const gymSets = [...(a.gymSets ?? [])]
    .sort((x, y) => x.setIndex - y.setIndex)
    .map((s) => ({ setIndex: s.setIndex, exercise: s.exercise, reps: s.reps, weightKg: s.weightKg ?? null }));
  return { id: a.id, ...columns(a), gymSets };
}

const toDto = (a: Activity, sets: GymSet[] = []) => canonical({ ...(a as unknown as ActivityDto), gymSets: sets });

function remoteOf(a: Activity, sets?: GymSet[]): RemoteActivity {
  return { id: a.id, version: a.version, deleted: a.deleted, hasTrack: a.hasTrack, activity: a.deleted ? null : toDto(a, sets) };
}

async function loadSets(m: EntityManager, ids: string[]): Promise<Map<string, GymSet[]>> {
  const byActivity = new Map<string, GymSet[]>();
  if (!ids.length) return byActivity;
  for (const set of await m.find(GymSet, { where: { activityId: In(ids) }, order: { setIndex: 'ASC' } })) {
    byActivity.set(set.activityId, [...(byActivity.get(set.activityId) ?? []), set]);
  }
  return byActivity;
}

async function replaceSets(m: EntityManager, id: string, a: ActivityDto): Promise<void> {
  await m.delete(GymSet, { activityId: id });
  const sets = (a.gymSets ?? []).map((s) => ({ activityId: id, setIndex: s.setIndex, exercise: s.exercise, reps: s.reps, weightKg: s.weightKg ?? null }));
  if (sets.length) await m.insert(GymSet, sets);
}

async function insertPoints(m: EntityManager, id: string, points: TrackPointDto[]): Promise<void> {
  for (let start = 0; start < points.length; start += POINT_CHUNK) {
    const chunk = points.slice(start, start + POINT_CHUNK);
    await m.query(
      `INSERT INTO track_points (activity_id, seq, time, geog, alt, h_accuracy, v_accuracy, speed, segment)
       SELECT $1, s, t, ST_SetSRID(ST_MakePoint(lo, la), 4326)::geography, a, h, v, sp, sg
       FROM unnest($2::int[], $3::bigint[], $4::float8[], $5::float8[], $6::float8[], $7::real[], $8::real[], $9::real[], $10::int[])
         AS u(s, t, la, lo, a, h, v, sp, sg)`,
      [
        id,
        chunk.map((_, i) => start + i),
        chunk.map((p) => p.time),
        chunk.map((p) => p.lat),
        chunk.map((p) => p.lon),
        chunk.map((p) => p.alt ?? null),
        chunk.map((p) => p.hAccuracy ?? null),
        chunk.map((p) => p.vAccuracy ?? null),
        chunk.map((p) => p.speed ?? null),
        chunk.map((p) => p.segment),
      ],
    );
  }
}

const encodeSeq = (seq: number) => Buffer.from(`s${seq}`).toString('base64url');
function decodeSeq(cursor: string): number {
  const match = /^s(\d{1,15})$/.exec(Buffer.from(cursor, 'base64url').toString());
  if (!match) throw apiError(400, 'VALIDATION_FAILED', 'Invalid cursor');
  return Number(match[1]);
}

function decodeListCursor(cursor: string): [number, string] {
  try {
    const [startTime, id] = JSON.parse(Buffer.from(cursor, 'base64url').toString()) as unknown[];
    if (Number.isSafeInteger(startTime) && typeof id === 'string' && isUUID(id)) return [startTime as number, id];
  } catch {
    // fall through
  }
  throw apiError(400, 'VALIDATION_FAILED', 'Invalid cursor');
}
