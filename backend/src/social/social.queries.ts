import { DataSource, EntityManager } from 'typeorm';
import { epochUsSql, keysetPage } from '../common.js';
import { FollowStatus, NotificationType } from '../domain.js';
import { profileVisibleSql } from '../visibility.js';
import type { UserSummary, UserSummaryPage } from './social.dto.js';

// Queries the social services and the account (switching to a public profile) share.

type Db = DataSource | EntityManager;

export interface SummaryRow {
  user_id: string;
  username: string;
  display_name: string;
  has_photo: boolean;
  visible: boolean;
}

/** Columns of a `SummaryRow` of users row `u` as seen by `viewer` (a placeholder such as `$1`). */
export const summarySql = (u: string, viewer: string) =>
  `${u}.id AS user_id, ${u}.username, ${u}.display_name, ${u}.has_photo, ${profileVisibleSql(u, viewer)} AS visible`;

export const toSummary = (r: SummaryRow): UserSummary => ({
  id: r.user_id,
  username: r.username,
  displayName: r.visible ? r.display_name : '',
  hasPhoto: r.visible && r.has_photo,
});

/**
 * Newest-first page of users: `from` is `FROM … JOIN users u … WHERE …` with `$1` = viewer and
 * `params` from `$2`; `time` is the listing's timestamptz column and `key` the listed user's id column.
 */
export async function userPage(
  db: Db,
  viewer: string,
  from: string,
  params: unknown[],
  time: string,
  key: string,
  cursor: string | undefined,
  limit: number,
): Promise<UserSummaryPage> {
  const page = await keysetPage<SummaryRow & { us: string }>(
    db,
    `SELECT ${summarySql('u', '$1')}, ${epochUsSql(time)} AS us ${from}`,
    [viewer, ...params],
    { column: time, id: key, desc: true },
    cursor,
    limit,
    (r) => [Number(r.us), r.user_id],
  );
  return { items: page.rows.map(toSummary), nextCursor: page.nextCursor };
}

export async function notify(db: Db, recipientId: string, type: NotificationType, actorId: string, activityId: string | null = null, commentId: string | null = null): Promise<void> {
  if (recipientId === actorId) return;
  await db.query(`INSERT INTO notifications (recipient_id, type, actor_id, activity_id, comment_id) VALUES ($1, $2, $3, $4, $5)`, [
    recipientId,
    type,
    actorId,
    activityId,
    commentId,
  ]);
}

/**
 * Accepts the pending requests to `followeeId` (only `followerId`'s when given) in one statement:
 * FOLLOW_ACCEPTED to each requester, their FOLLOW_REQUEST notifications removed. Returns how many.
 */
export async function acceptRequests(db: Db, followeeId: string, followerId: string | null = null): Promise<number> {
  const rows: unknown[] = await db.query(
    `WITH accepted AS (
       UPDATE follows SET status = '${FollowStatus.ACCEPTED}', created_at = now()
       WHERE followee_id = $1 AND status = '${FollowStatus.PENDING}' AND ($2::uuid IS NULL OR follower_id = $2::uuid)
       RETURNING follower_id
     ), dropped AS (
       DELETE FROM notifications n USING accepted a
       WHERE n.type = '${NotificationType.FOLLOW_REQUEST}' AND n.recipient_id = $1 AND n.actor_id = a.follower_id
     )
     INSERT INTO notifications (recipient_id, type, actor_id)
     SELECT follower_id, '${NotificationType.FOLLOW_ACCEPTED}', $1 FROM accepted
     RETURNING id`,
    [followeeId, followerId],
  );
  return rows.length;
}

/** Deletes a follow (or only a pending one) and, if one went, the notifications it caused, in one statement. */
export async function removeFollow(db: Db, followerId: string, followeeId: string, pendingOnly: boolean): Promise<void> {
  await db.query(
    `WITH gone AS (
       DELETE FROM follows WHERE follower_id = $1 AND followee_id = $2 AND (NOT $3 OR status = '${FollowStatus.PENDING}') RETURNING 1
     )
     DELETE FROM notifications
     WHERE EXISTS (SELECT 1 FROM gone)
       AND ((type IN ('${NotificationType.FOLLOW}', '${NotificationType.FOLLOW_REQUEST}') AND actor_id = $1 AND recipient_id = $2)
         OR (type = '${NotificationType.FOLLOW_ACCEPTED}' AND actor_id = $2 AND recipient_id = $1))`,
    [followerId, followeeId, pendingOnly],
  );
}
