import { describe, expect, it } from '@jest/globals';
import { Visibility } from '../entities.js';
import { activityVisibleTo, FILTERED_TRACK_SQL, profileVisibleTo, toPoint } from './privacy.js';

const owner = (profileVisibility: Visibility) => ({ id: 'owner', profileVisibility });
const activity = (visibility: Visibility, deleted = false) => ({ userId: 'owner', visibility, deleted });

describe('privacy rules', () => {
  it('shows only PUBLIC activities of PUBLIC profiles to others', () => {
    expect(activityVisibleTo(activity(Visibility.PUBLIC), owner(Visibility.PUBLIC), 'other')).toBe(true);
    expect(activityVisibleTo(activity(Visibility.FOLLOWERS), owner(Visibility.PUBLIC), 'other')).toBe(false);
    expect(activityVisibleTo(activity(Visibility.PRIVATE), owner(Visibility.PUBLIC), 'other')).toBe(false);
    expect(activityVisibleTo(activity(Visibility.PUBLIC), owner(Visibility.FOLLOWERS), 'other')).toBe(false);
    expect(activityVisibleTo(activity(Visibility.PUBLIC), owner(Visibility.PRIVATE), 'other')).toBe(false);
  });

  it('shows the owner everything but tombstones', () => {
    for (const v of Object.values(Visibility)) {
      expect(activityVisibleTo(activity(v), owner(Visibility.PRIVATE), 'owner')).toBe(true);
      expect(activityVisibleTo(activity(v, true), owner(Visibility.PUBLIC), 'owner')).toBe(false);
    }
  });

  it('restricts non-public profiles', () => {
    expect(profileVisibleTo(owner(Visibility.PUBLIC), 'other')).toBe(true);
    expect(profileVisibleTo(owner(Visibility.FOLLOWERS), 'other')).toBe(false);
    expect(profileVisibleTo(owner(Visibility.PRIVATE), 'other')).toBe(false);
    expect(profileVisibleTo(owner(Visibility.PRIVATE), 'owner')).toBe(true);
  });
});

describe('track filter', () => {
  const row = { time: '1700000000000', lat: 52.5, lon: 13.4, alt: 34, h_accuracy: 4, v_accuracy: 6, speed: 3, segment: 0 };

  it('drops accuracy and speed for non-owners', () => {
    expect(toPoint(row, false)).toEqual({ time: 1700000000000, lat: 52.5, lon: 13.4, alt: 34, segment: 0 });
  });

  it('keeps the raw point for the owner', () => {
    expect(toPoint(row, true)).toEqual({ time: 1700000000000, lat: 52.5, lon: 13.4, alt: 34, hAccuracy: 4, vAccuracy: 6, speed: 3, segment: 0 });
  });

  it('never selects accuracy or speed in the SQL filter (its geometry is covered by the e2e tests)', () => {
    expect(FILTERED_TRACK_SQL).not.toMatch(/accuracy|speed/);
  });
});
