import type { TrackPointDto } from '../dto.js';
import { Visibility } from '../entities.js';

interface Owner {
  id: string;
  profileVisibility: Visibility;
}

/** FOLLOWERS behaves like PRIVATE until follows exist (Phase 6). */
export function profileVisibleTo(owner: Owner, viewerId: string): boolean {
  return owner.id === viewerId || owner.profileVisibility === Visibility.PUBLIC;
}

export function activityVisibleTo(activity: { userId: string; deleted: boolean; visibility: Visibility | null }, owner: Owner, viewerId: string): boolean {
  if (activity.deleted) return false;
  return activity.userId === viewerId || (profileVisibleTo(owner, viewerId) && activity.visibility === Visibility.PUBLIC);
}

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
 */
export const FILTERED_TRACK_SQL = `
  WITH ends AS (
    SELECT (SELECT geog FROM track_points WHERE activity_id = $1 ORDER BY seq LIMIT 1) AS first,
           (SELECT geog FROM track_points WHERE activity_id = $1 ORDER BY seq DESC LIMIT 1) AS last
  )
  SELECT p.time, ST_Y(p.geog::geometry) AS lat, ST_X(p.geog::geometry) AS lon, p.alt, p.segment
  FROM track_points p CROSS JOIN ends e
  WHERE p.activity_id = $1
    AND ($2::int = 0 OR NOT (ST_DWithin(p.geog, e.first, $2::int) OR ST_DWithin(p.geog, e.last, $2::int)))
    AND NOT EXISTS (
      SELECT 1 FROM privacy_zones z
      WHERE z.user_id = $3 AND ST_DWithin(p.geog, ST_SetSRID(ST_MakePoint(z.lon, z.lat), 4326)::geography, z.radius_m)
    )
  ORDER BY p.seq`;

/** Accuracy and speed only ever reach the owner. */
export function toPoint(row: PointRow, owner: boolean): TrackPointDto {
  const point: TrackPointDto = { time: Number(row.time), lat: row.lat, lon: row.lon, alt: row.alt, segment: row.segment };
  if (owner) Object.assign(point, { hAccuracy: row.h_accuracy ?? null, vAccuracy: row.v_accuracy ?? null, speed: row.speed ?? null });
  return point;
}
