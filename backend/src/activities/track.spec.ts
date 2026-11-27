import { describe, expect, it } from '@jest/globals';
import { ActivitySource, ActivityType, Visibility } from '../entities.js';
import { checkTrack, toGpx } from './track.js';

const point = (time: number, extra: object = {}) => ({ time, lat: 52.5, lon: 13.4, segment: 0, ...extra });

describe('checkTrack', () => {
  it('accepts a valid track', () => {
    expect(checkTrack([point(1), point(1, { alt: 3, hAccuracy: null }), point(2, { segment: 1 })])).toBeNull();
  });

  it('rejects bad points', () => {
    expect(checkTrack([point(2), point(1)])).toMatch(/backwards/);
    expect(checkTrack([point(1, { lat: 91 })])).toMatch(/lat/);
    expect(checkTrack([point(1, { lon: -181 })])).toMatch(/lon/);
    expect(checkTrack([{ lat: 1, lon: 1, segment: 0 }])).toMatch(/time/);
    expect(checkTrack([point(1, { extra: 1 })])).toMatch(/extra should not exist/);
    expect(checkTrack([point(1, { speed: 'fast' })])).toMatch(/speed/);
    expect(checkTrack([point(1, { segment: -1 })])).toMatch(/segment/);
    expect(checkTrack([null])).toMatch(/object/);
    expect(checkTrack([point(8.64e15 + 1)])).toMatch(/time/);
    expect(checkTrack([point(1, { segment: 2 ** 31 })])).toMatch(/segment/);
    expect(checkTrack([point(1, { hAccuracy: -1 })])).toMatch(/hAccuracy/);
    expect(checkTrack([point(1, { vAccuracy: 1e39 })])).toMatch(/vAccuracy/);
    expect(checkTrack([point(8.64e15, { segment: 2 ** 31 - 1, speed: 3.4e38 })])).toBeNull();
  });
});

describe('toGpx', () => {
  it('writes one trkseg per segment and escapes the title', () => {
    const activity = {
      id: 'a', type: ActivityType.RUN, title: 'Run <&>', description: '', startTime: 0, zoneId: 'UTC',
      movingTimeS: 0, elapsedTimeS: 0, visibility: Visibility.PRIVATE, source: ActivitySource.RECORDED, updatedAt: 0,
    };
    const gpx = toGpx(activity, [point(0, { alt: 10 }), point(1000), point(2000, { segment: 1 })]);
    expect(gpx).toContain('<name>Run &lt;&amp;&gt;</name>');
    expect(gpx.match(/<trkseg>/g)).toHaveLength(2);
    expect(gpx).toContain('<trkpt lat="52.5" lon="13.4"><ele>10</ele><time>1970-01-01T00:00:00.000Z</time></trkpt>');
  });

  it('drops control characters XML forbids, so the file stays readable', () => {
    const activity = {
      id: 'a', type: ActivityType.RUN, title: 'Run\u0001\u000B\tlap', description: '', startTime: 0, zoneId: 'UTC',
      movingTimeS: 0, elapsedTimeS: 0, visibility: Visibility.PRIVATE, source: ActivitySource.RECORDED, updatedAt: 0,
    };
    expect(toGpx(activity, [point(0)])).toContain('<name>Run\tlap</name>');
  });
});
