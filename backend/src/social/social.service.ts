import { Injectable } from '@nestjs/common';
import { DataSource, EntityManager } from 'typeorm';
import { isFollower, profileVisibleSql, profileVisibleTo } from '../activities/privacy.js';
import { apiError, epochUsSql, keysetSql, nextCursor, notFound, usToMs } from '../common.js';
import {
  FollowResult,
  FollowStatus,
  NotificationPage,
  NotificationType,
  PublicUserDto,
  UnreadCount,
  UserSummary,
  UserSummaryList,
  UserSummaryPage,
} from '../dto.js';
import { User, Visibility } from '../entities.js';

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
  const all = [viewer, ...params];
  const after = keysetSql(cursor, all, time, key, '<');
  all.push(limit + 1);
  const rows: (SummaryRow & { us: string })[] = await db.query(
    `SELECT ${summarySql('u', '$1')}, ${epochUsSql(time)} AS us ${from} ${after} ORDER BY ${time} DESC, ${key} DESC LIMIT $${all.length}`,
    all,
  );
  return { items: rows.slice(0, limit).map(toSummary), nextCursor: nextCursor(rows, limit, (r) => [Number(r.us), r.user_id]) };
}

/** Notifications go to the affected user, never to the actor themself. */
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
       UPDATE follows SET status = 'ACCEPTED', created_at = now()
       WHERE followee_id = $1 AND status = 'PENDING' AND ($2::uuid IS NULL OR follower_id = $2::uuid)
       RETURNING follower_id
     ), dropped AS (
       DELETE FROM notifications n USING accepted a
       WHERE n.type = 'FOLLOW_REQUEST' AND n.recipient_id = $1 AND n.actor_id = a.follower_id
     )
     INSERT INTO notifications (recipient_id, type, actor_id)
     SELECT follower_id, 'FOLLOW_ACCEPTED', $1 FROM accepted
     RETURNING id`,
    [followeeId, followerId],
  );
  return rows.length;
}

/** Deletes a follow (or only a pending one) and, if one went, the notifications it caused, in one statement. */
async function removeFollow(db: Db, followerId: string, followeeId: string, pendingOnly: boolean): Promise<void> {
  await db.query(
    `WITH gone AS (
       DELETE FROM follows WHERE follower_id = $1 AND followee_id = $2 AND (NOT $3 OR status = 'PENDING') RETURNING 1
     )
     DELETE FROM notifications
     WHERE EXISTS (SELECT 1 FROM gone)
       AND ((type IN ('FOLLOW', 'FOLLOW_REQUEST') AND actor_id = $1 AND recipient_id = $2)
         OR (type = 'FOLLOW_ACCEPTED' AND actor_id = $2 AND recipient_id = $1))`,
    [followerId, followeeId, pendingOnly],
  );
}

@Injectable()
export class SocialService {
  constructor(private readonly ds: DataSource) {}

  async search(viewerId: string, rawQuery: string | undefined, limit: number): Promise<UserSummaryList> {
    const query = (rawQuery ?? '').trim();
    if (query.length < 2 || query.length > 30) throw apiError(400, 'VALIDATION_FAILED', 'query must be 2–30 characters');
    const escaped = query.toLowerCase().replace(/[\\%_]/g, '\\$&');
    // Display names are matched only where the caller may see them; usernames are public.
    // shortcut: the display-name ILIKE scans users; add a pg_trgm index if instances grow large.
    const rows: SummaryRow[] = await this.ds.query(
      `SELECT ${summarySql('u', '$1')} FROM users u
       WHERE u.id <> $1 AND u.email_verified_at IS NOT NULL AND (u.username LIKE $2 OR (u.display_name ILIKE $3 AND ${profileVisibleSql('u', '$1')}))
       ORDER BY u.username LIKE $2 DESC, u.username
       LIMIT $4`,
      [viewerId, `${escaped}%`, `%${escaped}%`, limit],
    );
    return { items: rows.map(toSummary) };
  }

  async publicUser(viewerId: string, userId: string): Promise<PublicUserDto> {
    const [row] = await this.ds.query(
      `SELECT u.id, u.username, u.display_name, u.bio, u.has_photo, u.profile_visibility,
         (SELECT status FROM follows WHERE follower_id = $1 AND followee_id = u.id) AS follow_status,
         EXISTS (SELECT 1 FROM follows WHERE follower_id = u.id AND followee_id = $1 AND status = 'ACCEPTED') AS follows_you,
         (SELECT count(*) FROM follows WHERE followee_id = u.id AND status = 'ACCEPTED')::int AS follower_count,
         (SELECT count(*) FROM follows WHERE follower_id = u.id AND status = 'ACCEPTED')::int AS following_count
       FROM users u WHERE u.id = $2`,
      [viewerId, userId],
    );
    if (!row) throw notFound();
    const followStatus: FollowStatus = row.follow_status ?? FollowStatus.NONE;
    const base = { id: row.id, username: row.username, followStatus, followsYou: row.follows_you };
    if (!profileVisibleTo({ id: row.id, profileVisibility: row.profile_visibility }, viewerId, followStatus === FollowStatus.ACCEPTED)) {
      return { ...base, restricted: true };
    }
    return {
      ...base,
      restricted: false,
      displayName: row.display_name,
      bio: row.bio,
      hasPhoto: row.has_photo,
      followerCount: row.follower_count,
      followingCount: row.following_count,
    };
  }

  async follow(viewerId: string, userId: string): Promise<FollowResult> {
    if (viewerId === userId) throw apiError(400, 'VALIDATION_FAILED', 'You cannot follow yourself');
    return this.ds.transaction(async (m) => {
      // FOR SHARE waits for a concurrent switch to PUBLIC, which accepts pending requests when it commits.
      const [user] = await m.query('SELECT profile_visibility FROM users WHERE id = $1 FOR SHARE', [userId]);
      if (!user) throw notFound();
      const status = user.profile_visibility === Visibility.PUBLIC ? FollowStatus.ACCEPTED : FollowStatus.PENDING;
      const inserted: unknown[] = await m.query(
        'INSERT INTO follows (follower_id, followee_id, status) VALUES ($1, $2, $3) ON CONFLICT DO NOTHING RETURNING 1',
        [viewerId, userId, status],
      );
      if (!inserted.length) {
        const [existing] = await m.query('SELECT status FROM follows WHERE follower_id = $1 AND followee_id = $2', [viewerId, userId]);
        // A concurrent unfollow may have removed the row between the insert and this read.
        return { status: existing?.status ?? FollowStatus.NONE };
      }
      await notify(m, userId, status === FollowStatus.ACCEPTED ? NotificationType.FOLLOW : NotificationType.FOLLOW_REQUEST, viewerId);
      return { status };
    });
  }

  /** Unfollows or withdraws a request. */
  unfollow(viewerId: string, userId: string): Promise<void> {
    return removeFollow(this.ds, viewerId, userId, false);
  }

  async followers(viewerId: string, userId: string, cursor: string | undefined, limit: number): Promise<UserSummaryPage> {
    return this.followList(viewerId, userId, 'follower_id', 'followee_id', cursor, limit);
  }

  async following(viewerId: string, userId: string, cursor: string | undefined, limit: number): Promise<UserSummaryPage> {
    return this.followList(viewerId, userId, 'followee_id', 'follower_id', cursor, limit);
  }

  private async followList(viewerId: string, userId: string, listed: string, of: string, cursor: string | undefined, limit: number): Promise<UserSummaryPage> {
    const owner = await this.ds.manager.findOneBy(User, { id: userId });
    if (!owner) throw notFound();
    if (!profileVisibleTo(owner, viewerId, await isFollower(this.ds, viewerId, userId))) return { items: [], nextCursor: null };
    const from = `FROM follows f JOIN users u ON u.id = f.${listed} WHERE f.${of} = $2 AND f.status = 'ACCEPTED'`;
    return userPage(this.ds, viewerId, from, [userId], 'f.created_at', `f.${listed}`, cursor, limit);
  }

  requests(viewerId: string, cursor: string | undefined, limit: number): Promise<UserSummaryPage> {
    const from = `FROM follows f JOIN users u ON u.id = f.follower_id WHERE f.followee_id = $1 AND f.status = 'PENDING'`;
    return userPage(this.ds, viewerId, from, [], 'f.created_at', 'f.follower_id', cursor, limit);
  }

  async accept(viewerId: string, userId: string): Promise<void> {
    if (!(await acceptRequests(this.ds, viewerId, userId))) throw notFound();
  }

  decline(viewerId: string, userId: string): Promise<void> {
    return removeFollow(this.ds, userId, viewerId, true);
  }

  removeFollower(viewerId: string, userId: string): Promise<void> {
    return removeFollow(this.ds, userId, viewerId, false);
  }

  async notifications(viewerId: string, cursor: string | undefined, limit: number): Promise<NotificationPage> {
    const params: unknown[] = [viewerId];
    const after = keysetSql(cursor, params, 'n.created_at', 'n.id', '<');
    params.push(limit + 1);
    const rows: (SummaryRow & { id: string; type: NotificationType; activity_id: string | null; read: boolean; us: string })[] = await this.ds.query(
      `SELECT n.id, n.type, n.activity_id, n.read_at IS NOT NULL AS read, ${epochUsSql('n.created_at')} AS us, ${summarySql('u', '$1')}
       FROM notifications n JOIN users u ON u.id = n.actor_id
       WHERE n.recipient_id = $1 ${after}
       ORDER BY n.created_at DESC, n.id DESC
       LIMIT $${params.length}`,
      params,
    );
    return {
      items: rows.slice(0, limit).map((r) => ({ id: r.id, type: r.type, actor: toSummary(r), activityId: r.activity_id, createdAt: usToMs(r.us), read: r.read })),
      nextCursor: nextCursor(rows, limit, (r) => [Number(r.us), r.id]),
    };
  }

  async unreadCount(viewerId: string): Promise<UnreadCount> {
    const [row] = await this.ds.query('SELECT count(*)::int AS count FROM notifications WHERE recipient_id = $1 AND read_at IS NULL', [viewerId]);
    return { count: row.count };
  }

  async markAllRead(viewerId: string): Promise<void> {
    await this.ds.query('UPDATE notifications SET read_at = now() WHERE recipient_id = $1 AND read_at IS NULL', [viewerId]);
  }

  /** `social.json` of the data export. */
  async exportData(userId: string): Promise<{ following: string[]; followers: string[]; comments: { activityId: string; text: string; createdAt: number }[] }> {
    const usernames = async (listed: string, of: string) =>
      (
        await this.ds.query(
          `SELECT u.username FROM follows f JOIN users u ON u.id = f.${listed} WHERE f.${of} = $1 AND f.status = 'ACCEPTED' ORDER BY f.created_at, u.username`,
          [userId],
        )
      ).map((r: { username: string }) => r.username);
    const comments: { activity_id: string; text: string; us: string }[] = await this.ds.query(
      `SELECT activity_id, text, ${epochUsSql('created_at')} AS us FROM comments WHERE user_id = $1 ORDER BY created_at, id`,
      [userId],
    );
    return {
      following: await usernames('followee_id', 'follower_id'),
      followers: await usernames('follower_id', 'followee_id'),
      comments: comments.map((c) => ({ activityId: c.activity_id, text: c.text, createdAt: usToMs(c.us) })),
    };
  }
}
