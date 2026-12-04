import type { TrackPointDto } from './activities.dto.js';

/** A row of RAW_TRACK_SQL. */
export interface PointRow {
  time: string;
  lat: number;
  lon: number;
  alt: number | null;
  h_accuracy: number | null;
  v_accuracy: number | null;
  speed: number | null;
  segment: number;
}

/** $1 = activity id. */
export const RAW_TRACK_SQL = `
  SELECT time, ST_Y(geog::geometry) AS lat, ST_X(geog::geometry) AS lon, alt, h_accuracy, v_accuracy, speed, segment
  FROM track_points WHERE activity_id = $1 ORDER BY seq`;

/**
 * A non-owner's view of a track: drops points within the owner's hideStartFinishM (0 = off) of its ends and points
 * inside any privacy zone of owner $2; never selects time, accuracy or speed. $1 = activity id.
 * Times would undo the cut: the activity's startTime and elapsedTimeS give the real start and finish times, so the
 * time to the first (or from the last) visible point times the average speed says how far away the real spot is,
 * and a few activities leaving in different directions pinpoint it.
 * The ends are the first and last point, and also the first and last point of the segments with more than one
 * point: a lone stray fix at the very start or end (a cold-start GPS fix, a wrong Wi-Fi position) would otherwise
 * move the cut away from the real start or finish.
 * Every circle's centre is moved by its secret `privacy_azimuth`/`privacy_offset` (migration 1766…): a circle
 * centred on the real spot would give it away, since the first visible points lie on its edge. The radius grows
 * by the same shift, so the circle the user chose always lies inside the cut.
 * The start/finish shift is `privacy_offset` × START_FINISH_SHIFT_BASE_M, not × the chosen radius: a shift that
 * scaled with the radius would slide the centre along a line through the real spot when the user changes the
 * setting, and the two centres seen before and after would pinpoint it. (A zone's radius never changes: a new
 * radius is a new zone with its own secret.) The base equals the default radius, so its cut is unchanged.
 * The circles are MATERIALIZED: computed once per request, not once per track point.
 */
const START_FINISH_SHIFT_BASE_M = 200;
export const FILTERED_TRACK_SQL = `
  WITH ends AS (
    SELECT unnest(ARRAY[min(seq), max(seq)]) AS seq FROM track_points WHERE activity_id = $1
    UNION
    SELECT unnest(ARRAY[min(seq), max(seq)]) FROM track_points
    WHERE activity_id = $1 AND segment IN (SELECT segment FROM track_points WHERE activity_id = $1 GROUP BY segment HAVING count(*) > 1)
  ), cuts AS MATERIALIZED (
    SELECT ST_Project(p.geog, u.privacy_offset * ${START_FINISH_SHIFT_BASE_M}, u.privacy_azimuth) AS centre,
           u.hide_start_finish_m + u.privacy_offset * ${START_FINISH_SHIFT_BASE_M} AS radius
    FROM ends e JOIN track_points p ON p.activity_id = $1 AND p.seq = e.seq JOIN users u ON u.id = $2
    WHERE u.hide_start_finish_m > 0
    UNION ALL
    SELECT ST_Project(ST_SetSRID(ST_MakePoint(z.lon, z.lat), 4326)::geography, z.privacy_offset * z.radius_m, z.privacy_azimuth),
           z.radius_m * (1 + z.privacy_offset)
    FROM privacy_zones z WHERE z.user_id = $2
  )
  SELECT ST_Y(p.geog::geometry) AS lat, ST_X(p.geog::geometry) AS lon, p.alt, p.segment
  FROM track_points p
  WHERE p.activity_id = $1
    AND NOT EXISTS (SELECT 1 FROM cuts c WHERE ST_DWithin(p.geog, c.centre, c.radius))
  ORDER BY p.seq`;

export function toPoint(row: PointRow): TrackPointDto {
  return {
    time: Number(row.time),
    lat: row.lat,
    lon: row.lon,
    alt: row.alt,
    hAccuracy: row.h_accuracy,
    vAccuracy: row.v_accuracy,
    speed: row.speed,
    segment: row.segment,
  };
}
