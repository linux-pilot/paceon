import { describe, expect, it } from '@jest/globals';
import { Visibility } from '../entities.js';
import { activityVisibleTo, FILTERED_TRACK_SQL, profileVisibleTo, toPoint } from './privacy.js';

const owner = (profileVisibility: Visibility) => ({ id: 'owner', profileVisibility });
const activity = (visibility: Visibility, deleted = false) => ({ userId: 'owner', visibility, deleted });

describe('privacy rules', () => {
  it('shows strangers only PUBLIC activities of PUBLIC profiles', () => {
    expect(activityVisibleTo(activity(Visibility.PUBLIC), owner(Visibility.PUBLIC), 'other', false)).toBe(true);
    expect(activityVisibleTo(activity(Visibility.FOLLOWERS), owner(Visibility.PUBLIC), 'other', false)).toBe(false);
    expect(activityVisibleTo(activity(Visibility.PRIVATE), owner(Visibility.PUBLIC), 'other', false)).toBe(false);
    expect(activityVisibleTo(activity(Visibility.PUBLIC), owner(Visibility.FOLLOWERS), 'other', false)).toBe(false);
    expect(activityVisibleTo(activity(Visibility.PUBLIC), owner(Visibility.PRIVATE), 'other', false)).toBe(false);
  });

  it('shows followers PUBLIC and FOLLOWERS activities of PUBLIC and FOLLOWERS profiles, never PRIVATE ones', () => {
    for (const profile of [Visibility.PUBLIC, Visibility.FOLLOWERS]) {
      expect(activityVisibleTo(activity(Visibility.PUBLIC), owner(profile), 'other', true)).toBe(true);
      expect(activityVisibleTo(activity(Visibility.FOLLOWERS), owner(profile), 'other', true)).toBe(true);
      expect(activityVisibleTo(activity(Visibility.PRIVATE), owner(profile), 'other', true)).toBe(false);
      expect(activityVisibleTo(activity(Visibility.FOLLOWERS, true), owner(profile), 'other', true)).toBe(false);
    }
    for (const v of Object.values(Visibility)) expect(activityVisibleTo(activity(v), owner(Visibility.PRIVATE), 'other', true)).toBe(false);
  });

  it('shows the owner everything but tombstones', () => {
    for (const v of Object.values(Visibility)) {
      expect(activityVisibleTo(activity(v), owner(Visibility.PRIVATE), 'owner', false)).toBe(true);
      expect(activityVisibleTo(activity(v, true), owner(Visibility.PUBLIC), 'owner', false)).toBe(false);
    }
  });

  it('restricts non-public profiles', () => {
    expect(profileVisibleTo(owner(Visibility.PUBLIC), 'other', false)).toBe(true);
    expect(profileVisibleTo(owner(Visibility.FOLLOWERS), 'other', false)).toBe(false);
    expect(profileVisibleTo(owner(Visibility.FOLLOWERS), 'other', true)).toBe(true);
    expect(profileVisibleTo(owner(Visibility.PRIVATE), 'other', true)).toBe(false);
    expect(profileVisibleTo(owner(Visibility.PRIVATE), 'owner', false)).toBe(true);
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
