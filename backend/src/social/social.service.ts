import { Injectable } from '@nestjs/common';
import { DataSource } from 'typeorm';
import { User } from '../users.js';
import { apiError, epochUsSql, keysetPage, notFound, usToMs } from '../common.js';
import { FollowStatus, NotificationType, Visibility } from '../domain.js';
import { followsSql, profileVisible, profileVisibleSql, profileVisibleTo } from '../visibility.js';
import { FollowResult, NotificationPage, PublicUserDto, SEARCH_QUERY_LENGTH, UnreadCount, UserSummaryList, UserSummaryPage } from './social.dto.js';
import { acceptRequests, notify, removeFollow, SummaryRow, summarySql, toSummary, userPage } from './social.queries.js';


@Injectable()
export class SocialService {
  constructor(private readonly ds: DataSource) {}

  async search(viewerId: string, rawQuery: string | undefined, limit: number): Promise<UserSummaryList> {
    const query = (rawQuery ?? '').trim();
    if (query.length < SEARCH_QUERY_LENGTH.min || query.length > SEARCH_QUERY_LENGTH.max) {
      throw apiError(400, 'VALIDATION_FAILED', `query must be ${SEARCH_QUERY_LENGTH.min}–${SEARCH_QUERY_LENGTH.max} characters`);
    }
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
         ${followsSql('u.id', '$1')} AS follows_you,
         (SELECT count(*) FROM follows WHERE followee_id = u.id AND status = '${FollowStatus.ACCEPTED}')::int AS follower_count,
         (SELECT count(*) FROM follows WHERE follower_id = u.id AND status = '${FollowStatus.ACCEPTED}')::int AS following_count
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
    if (!(await profileVisible(this.ds, viewerId, owner))) return { items: [], nextCursor: null };
    const from = `FROM follows f JOIN users u ON u.id = f.${listed} WHERE f.${of} = $2 AND f.status = '${FollowStatus.ACCEPTED}'`;
    return userPage(this.ds, viewerId, from, [userId], 'f.created_at', `f.${listed}`, cursor, limit);
  }

  requests(viewerId: string, cursor: string | undefined, limit: number): Promise<UserSummaryPage> {
    const from = `FROM follows f JOIN users u ON u.id = f.follower_id WHERE f.followee_id = $1 AND f.status = '${FollowStatus.PENDING}'`;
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
    const page = await keysetPage<SummaryRow & { id: string; type: NotificationType; activity_id: string | null; read: boolean; us: string }>(
      this.ds,
      `SELECT n.id, n.type, n.activity_id, n.read_at IS NOT NULL AS read, ${epochUsSql('n.created_at')} AS us, ${summarySql('u', '$1')}
       FROM notifications n JOIN users u ON u.id = n.actor_id
       WHERE n.recipient_id = $1`,
      [viewerId],
      { column: 'n.created_at', id: 'n.id', desc: true },
      cursor,
      limit,
      (r) => [Number(r.us), r.id],
    );
    return {
      items: page.rows.map((r) => ({ id: r.id, type: r.type, actor: toSummary(r), activityId: r.activity_id, createdAt: usToMs(r.us), read: r.read })),
      nextCursor: page.nextCursor,
    };
  }

  async unreadCount(viewerId: string): Promise<UnreadCount> {
    const [row] = await this.ds.query('SELECT count(*)::int AS count FROM notifications WHERE recipient_id = $1 AND read_at IS NULL', [viewerId]);
    return { count: row.count };
  }

  async markAllRead(viewerId: string): Promise<void> {
    await this.ds.query('UPDATE notifications SET read_at = now() WHERE recipient_id = $1 AND read_at IS NULL', [viewerId]);
  }

  async exportData(userId: string): Promise<{ following: string[]; followers: string[]; comments: { activityId: string; text: string; createdAt: number }[] }> {
    const usernames = async (listed: string, of: string) =>
      (
        await this.ds.query(
          `SELECT u.username FROM follows f JOIN users u ON u.id = f.${listed} WHERE f.${of} = $1 AND f.status = '${FollowStatus.ACCEPTED}' ORDER BY f.created_at, u.username`,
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
