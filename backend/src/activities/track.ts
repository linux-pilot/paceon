import type { ActivityDto, TrackPointDto } from '../dto.js';
import { escapeHtml } from '../auth/pages.js';

const POINT_KEYS: Record<string, true> = { time: true, lat: true, lon: true, alt: true, hAccuracy: true, vAccuracy: true, speed: true, segment: true };
const OPTIONAL = ['alt', 'hAccuracy', 'vAccuracy', 'speed'] as const;
const finite = (v: unknown): v is number => typeof v === 'number' && Number.isFinite(v);

/** Validates an uploaded track like an import; returns the first problem or null. */
export function checkTrack(points: unknown[]): string | null {
  let previous = -Infinity;
  for (let i = 0; i < points.length; i++) {
    const p = points[i] as Record<string, unknown>;
    if (typeof p !== 'object' || p === null || Array.isArray(p)) return `points[${i}] must be an object`;
    for (const key in p) if (!Object.hasOwn(POINT_KEYS, key)) return `points[${i}].${key} should not exist`;
    if (!Number.isSafeInteger(p.time) || (p.time as number) < 0) return `points[${i}].time must be epoch milliseconds`;
    if ((p.time as number) < previous) return `points[${i}].time goes backwards`;
    previous = p.time as number;
    if (!finite(p.lat) || p.lat < -90 || p.lat > 90) return `points[${i}].lat must be between -90 and 90`;
    if (!finite(p.lon) || p.lon < -180 || p.lon > 180) return `points[${i}].lon must be between -180 and 180`;
    for (const key of OPTIONAL) if (p[key] != null && !finite(p[key])) return `points[${i}].${key} must be a number`;
    if (!Number.isInteger(p.segment) || (p.segment as number) < 0) return `points[${i}].segment must be a non-negative integer`;
  }
  return null;
}

/** GPX 1.1 of a raw track; one `trkseg` per segment. */
export function toGpx(activity: ActivityDto, points: TrackPointDto[]): string {
  const out = [
    '<?xml version="1.0" encoding="UTF-8"?>',
    '<gpx version="1.1" creator="Paceon" xmlns="http://www.topografix.com/GPX/1/1">',
    `<metadata><name>${escapeHtml(activity.title)}</name><time>${new Date(activity.startTime).toISOString()}</time></metadata>`,
    `<trk><name>${escapeHtml(activity.title)}</name><type>${activity.type}</type>`,
  ];
  let segment: number | null = null;
  for (const p of points) {
    if (p.segment !== segment) {
      if (segment !== null) out.push('</trkseg>');
      out.push('<trkseg>');
      segment = p.segment;
    }
    const ele = p.alt == null ? '' : `<ele>${p.alt}</ele>`;
    out.push(`<trkpt lat="${p.lat}" lon="${p.lon}">${ele}<time>${new Date(p.time).toISOString()}</time></trkpt>`);
  }
  if (segment !== null) out.push('</trkseg>');
  out.push('</trk>', '</gpx>', '');
  return out.join('\n');
}
