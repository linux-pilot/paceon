import { DataSource, EntityManager } from 'typeorm';
import { FollowStatus, Visibility } from './domain.js';

// Who may see a profile or an activity. Each rule exists twice: in TypeScript for one loaded row, and as SQL
// for list queries; change both together. `viewer` in the SQL is a placeholder such as `$1`.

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

/** `follower`'s follow of `followee` is accepted; both are SQL expressions. */
export const followsSql = (follower: string, followee: string) =>
  `EXISTS (SELECT 1 FROM follows vf WHERE vf.follower_id = ${follower} AND vf.followee_id = ${followee} AND vf.status = '${FollowStatus.ACCEPTED}')`;

async function isFollower(db: DataSource | EntityManager, followerId: string, followeeId: string): Promise<boolean> {
  const [row] = await db.query(`SELECT ${followsSql('$1', '$2')} AS follows`, [followerId, followeeId]);
  return row.follows;
}

/** `profileVisibleTo`, looking up the follow. */
export async function profileVisible(db: DataSource | EntityManager, viewerId: string, owner: Owner): Promise<boolean> {
  return profileVisibleTo(owner, viewerId, await isFollower(db, viewerId, owner.id));
}

/** `activityVisibleTo`, looking up the follow. */
export async function activityVisible(db: DataSource | EntityManager, viewerId: string, activity: Parameters<typeof activityVisibleTo>[0], owner: Owner): Promise<boolean> {
  return activityVisibleTo(activity, owner, viewerId, await isFollower(db, viewerId, owner.id));
}

/** `profileVisibleTo` for the users row `u`. */
export const profileVisibleSql = (u: string, viewer: string) =>
  `(${u}.id = ${viewer} OR ${u}.profile_visibility = '${Visibility.PUBLIC}' OR (${u}.profile_visibility = '${Visibility.FOLLOWERS}' AND ${followsSql(viewer, `${u}.id`)}))`;

/** `activityVisibleTo` for the activities row `a` joined with its owner `u`. */
export const activityVisibleSql = (a: string, u: string, viewer: string) =>
  `(NOT ${a}.deleted AND (${a}.user_id = ${viewer} OR (${profileVisibleSql(u, viewer)} AND (${a}.visibility = '${Visibility.PUBLIC}' OR (${a}.visibility = '${Visibility.FOLLOWERS}' AND ${followsSql(viewer, `${a}.user_id`)})))))`;
