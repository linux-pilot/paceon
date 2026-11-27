import type { TrackPointDto } from '../dto.js';
import { Visibility } from '../entities.js';

interface Owner {
  id: string;
  profileVisibility: Visibility;
}

/** `isFollower`: the viewer's follow of the owner is accepted. */
export function profileVisibleTo(owner: Owner, viewerId: string, isFollower: boolean): boolean {
  if (owner.id === viewerId) return true;
  return owner.profileVisibility === Visibility.PUBLIC || (owner.profileVisibility === Visibility.FOLLOWERS && isFollower);
}

export function activityVisibleTo(
  activity: { userId: string; deleted: boolean; visibility: Visibility | null },
  owner: Owner,
  viewerId: string,
  isFollower: boolean,
): boolean {
  if (activity.deleted) return false;
  if (activity.userId === viewerId) return true;
  if (!profileVisibleTo(owner, viewerId, isFollower)) return false;
  return activity.visibility === Visibility.PUBLIC || (activity.visibility === Visibility.FOLLOWERS && isFollower);
}

export async function isFollower(db: { query(sql: string, params: unknown[]): Promise<unknown[]> }, followerId: string, followeeId: string): Promise<boolean> {
  const rows = await db.query(`SELECT 1 FROM follows WHERE follower_id = $1 AND followee_id = $2 AND status = 'ACCEPTED'`, [followerId, followeeId]);
  return rows.length > 0;
}

// SQL twins of the rules above for list queries. `viewer` is a placeholder such as `$1`.
const followsSql = (viewer: string, ownerId: string) =>
  `EXISTS (SELECT 1 FROM follows vf WHERE vf.follower_id = ${viewer} AND vf.followee_id = ${ownerId} AND vf.status = 'ACCEPTED')`;

/** `profileVisibleTo` for the users row `u`. */
export const profileVisibleSql = (u: string, viewer: string) =>
  `(${u}.id = ${viewer} OR ${u}.profile_visibility = 'PUBLIC' OR (${u}.profile_visibility = 'FOLLOWERS' AND ${followsSql(viewer, `${u}.id`)}))`;

/** `activityVisibleTo` for the activities row `a` joined with its owner `u`. */
export const activityVisibleSql = (a: string, u: string, viewer: string) =>
  `(NOT ${a}.deleted AND (${a}.user_id = ${viewer} OR (${profileVisibleSql(u, viewer)} AND (${a}.visibility = 'PUBLIC' OR (${a}.visibility = 'FOLLOWERS' AND ${followsSql(viewer, `${a}.user_id`)})))))`;

export interface PointRow {
  time: string;
  lat: number;
  lon: number;
  alt: number | null;
  h_accuracy?: number | null;
  v_accuracy?: number | null;
  speed?: number | null;
  segment: number;
}

/** $1 = activity id. */
export const RAW_TRACK_SQL = `
  SELECT time, ST_Y(geog::geometry) AS lat, ST_X(geog::geometry) AS lon, alt, h_accuracy, v_accuracy, speed, segment
  FROM track_points WHERE activity_id = $1 ORDER BY seq`;

/**
 * A non-owner's view of a track: drops points within $2 m (the owner's hideStartFinishM, 0 = off) of
 * the first and of the last point and points inside any privacy zone of owner $3; never selects
 * accuracy or speed. $1 = activity id.
 * Every circle's centre is moved by its secret `privacy_azimuth`/`privacy_offset` (migration 1766…): a circle
 * centred on the real spot would give it away, since the first visible points lie on its edge. The radius grows
 * by the same shift, so the circle the user chose always lies inside the cut.
 * The start/finish shift is `privacy_offset` × START_FINISH_SHIFT_BASE_M, not × the chosen radius: a shift that
 * scaled with the radius would slide the centre along a line through the real spot when the user changes the
 * setting, and the two centres seen before and after would pinpoint it. (A zone's radius never changes: a new
 * radius is a new zone with its own secret.) The base equals the default radius, so its cut is unchanged.
 * The zone centres are MATERIALIZED: computed once per request, not once per track point.
 */
const START_FINISH_SHIFT_BASE_M = 200;
export const FILTERED_TRACK_SQL = `
  WITH ends AS (
    SELECT ST_Project((SELECT geog FROM track_points WHERE activity_id = $1 ORDER BY seq LIMIT 1), u.privacy_offset * ${START_FINISH_SHIFT_BASE_M}, u.privacy_azimuth) AS first,
           ST_Project((SELECT geog FROM track_points WHERE activity_id = $1 ORDER BY seq DESC LIMIT 1), u.privacy_offset * ${START_FINISH_SHIFT_BASE_M}, u.privacy_azimuth) AS last,
           $2::int + u.privacy_offset * ${START_FINISH_SHIFT_BASE_M} AS radius
    FROM users u WHERE u.id = $3
  ), zones AS MATERIALIZED (
    SELECT ST_Project(ST_SetSRID(ST_MakePoint(z.lon, z.lat), 4326)::geography, z.privacy_offset * z.radius_m, z.privacy_azimuth) AS centre,
           z.radius_m * (1 + z.privacy_offset) AS radius
    FROM privacy_zones z WHERE z.user_id = $3
  )
  SELECT p.time, ST_Y(p.geog::geometry) AS lat, ST_X(p.geog::geometry) AS lon, p.alt, p.segment
  FROM track_points p CROSS JOIN ends e
  WHERE p.activity_id = $1
    AND ($2::int = 0 OR NOT (ST_DWithin(p.geog, e.first, e.radius) OR ST_DWithin(p.geog, e.last, e.radius)))
    AND NOT EXISTS (SELECT 1 FROM zones z WHERE ST_DWithin(p.geog, z.centre, z.radius))
  ORDER BY p.seq`;

/** Accuracy and speed only ever reach the owner. */
export function toPoint(row: PointRow, owner: boolean): TrackPointDto {
  const point: TrackPointDto = { time: Number(row.time), lat: row.lat, lon: row.lon, alt: row.alt, segment: row.segment };
  if (owner) Object.assign(point, { hAccuracy: row.h_accuracy ?? null, vAccuracy: row.v_accuracy ?? null, speed: row.speed ?? null });
  return point;
}
