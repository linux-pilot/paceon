import { Injectable } from '@nestjs/common';
import { DataSource, EntityManager } from 'typeorm';
import { ActivitiesService } from '../activities/activities.service.js';
import { apiError, epochUsSql, keysetPage, notFound, usToMs } from '../common.js';
import { FollowStatus, NotificationType } from '../domain.js';
import { activityVisibleSql } from '../visibility.js';
import { CommentDto, CommentPage, FeedItem, FeedPage, UserSummaryPage } from './social.dto.js';
import { notify, SummaryRow, summarySql, toSummary, userPage } from './social.queries.js';

interface ItemRow extends SummaryRow {
  id: string;
  start_time: string;
  has_track: boolean;
  kudos_count: number;
  comment_count: number;
  kudoed: boolean;
}

interface CommentRow extends SummaryRow {
  id: string;
  text: string;
  us: string;
}

/** Feed items visible to `$1` matching `where`; counts and `kudoed` as correlated subqueries (one round trip per page). */
const itemSql = (where: string) => `
  SELECT a.id, a.start_time, a.has_track, ${summarySql('u', '$1')},
    (SELECT count(*) FROM kudos k WHERE k.activity_id = a.id)::int AS kudos_count,
    (SELECT count(*) FROM comments c WHERE c.activity_id = a.id)::int AS comment_count,
    EXISTS (SELECT 1 FROM kudos k WHERE k.activity_id = a.id AND k.user_id = $1) AS kudoed
  FROM activities a JOIN users u ON u.id = a.user_id
  WHERE ${activityVisibleSql('a', 'u', '$1')} AND ${where}`;

/** Serializes with tombstoning (which updates the row first), so no kudos or comment outlives it. */
async function lockLive(m: EntityManager, activityId: string): Promise<void> {
  const rows: unknown[] = await m.query('SELECT 1 FROM activities WHERE id = $1 AND NOT deleted FOR SHARE', [activityId]);
  if (!rows.length) throw notFound();
}

@Injectable()
export class FeedService {
  constructor(
    private readonly ds: DataSource,
    private readonly activities: ActivitiesService,
  ) {}

  /**
   * The caller's own activities and those of users they follow, newest first. Selected by owner (`IN`), not as
   * "mine OR followed" per row: the planner then reads only those owners' activities via activities_list_idx
   * instead of every activity on the server.
   */
  feed(viewerId: string, cursor: string | undefined, limit: number): Promise<FeedPage> {
    const where = `a.user_id IN (SELECT $1::uuid UNION ALL SELECT followee_id FROM follows WHERE follower_id = $1 AND status = '${FollowStatus.ACCEPTED}')`;
    return this.page(where, [viewerId], cursor, limit);
  }

  /** Empty when the profile is not visible (the SQL rule hides all its activities). */
  async userActivities(viewerId: string, ownerId: string, cursor: string | undefined, limit: number): Promise<FeedPage> {
    if (!(await this.ds.query('SELECT 1 FROM users WHERE id = $1', [ownerId])).length) throw notFound();
    return this.page('a.user_id = $2', [viewerId, ownerId], cursor, limit);
  }

  async item(viewerId: string, activityId: string): Promise<FeedItem> {
    const rows: ItemRow[] = await this.ds.query(itemSql('a.id = $2'), [viewerId, activityId]);
    const [item] = await this.items(rows);
    if (!item) throw notFound();
    return item;
  }

  async giveKudos(viewerId: string, activityId: string): Promise<void> {
    const { activity } = await this.activities.visible(viewerId, activityId);
    if (activity.userId === viewerId) throw apiError(400, 'VALIDATION_FAILED', 'You cannot give kudos to your own activity');
    await this.ds.transaction(async (m) => {
      await lockLive(m, activityId);
      const inserted: unknown[] = await m.query('INSERT INTO kudos (activity_id, user_id) VALUES ($1, $2) ON CONFLICT DO NOTHING RETURNING 1', [activityId, viewerId]);
      if (inserted.length) await notify(m, activity.userId, NotificationType.KUDOS, viewerId, activityId);
    });
  }

  async removeKudos(viewerId: string, activityId: string): Promise<void> {
    await this.activities.visible(viewerId, activityId);
    await this.ds.transaction(async (m) => {
      await m.query('DELETE FROM kudos WHERE activity_id = $1 AND user_id = $2', [activityId, viewerId]);
      await m.query(`DELETE FROM notifications WHERE type = '${NotificationType.KUDOS}' AND activity_id = $1 AND actor_id = $2`, [activityId, viewerId]);
    });
  }

  async kudos(viewerId: string, activityId: string, cursor: string | undefined, limit: number): Promise<UserSummaryPage> {
    await this.activities.visible(viewerId, activityId);
    return userPage(this.ds, viewerId, 'FROM kudos k JOIN users u ON u.id = k.user_id WHERE k.activity_id = $2', [activityId], 'k.created_at', 'k.user_id', cursor, limit);
  }

  async comments(viewerId: string, activityId: string, cursor: string | undefined, limit: number): Promise<CommentPage> {
    const { activity } = await this.activities.visible(viewerId, activityId);
    const page = await keysetPage<CommentRow>(
      this.ds,
      `SELECT c.id, c.text, ${epochUsSql('c.created_at')} AS us, ${summarySql('u', '$1')}
       FROM comments c JOIN users u ON u.id = c.user_id
       WHERE c.activity_id = $2`,
      [viewerId, activityId],
      { column: 'c.created_at', id: 'c.id', desc: false },
      cursor,
      limit,
      (r) => [Number(r.us), r.id],
    );
    return { items: page.rows.map((r) => toComment(r, activityId, canDeleteComment(r.user_id, activity.userId, viewerId))), nextCursor: page.nextCursor };
  }

  async addComment(viewerId: string, activityId: string, text: string): Promise<CommentDto> {
    const { activity } = await this.activities.visible(viewerId, activityId);
    return this.ds.transaction(async (m) => {
      await lockLive(m, activityId);
      const [row]: CommentRow[] = await m.query(
        `WITH c AS (INSERT INTO comments (activity_id, user_id, text) VALUES ($2, $1, $3) RETURNING id, text, created_at, user_id)
         SELECT c.id, c.text, ${epochUsSql('c.created_at')} AS us, ${summarySql('u', '$1')} FROM c JOIN users u ON u.id = c.user_id`,
        [viewerId, activityId, text],
      );
      await notify(m, activity.userId, NotificationType.COMMENT, viewerId, activityId, row.id);
      return toComment(row, activityId, canDeleteComment(viewerId, activity.userId, viewerId));
    });
  }

  /** Its notification goes with it (ON DELETE CASCADE). */
  async deleteComment(viewerId: string, activityId: string, commentId: string): Promise<void> {
    const { activity } = await this.activities.visible(viewerId, activityId);
    const [comment] = await this.ds.query('SELECT user_id FROM comments WHERE id = $1 AND activity_id = $2', [commentId, activityId]);
    if (!comment || !canDeleteComment(comment.user_id, activity.userId, viewerId)) throw notFound();
    await this.ds.query('DELETE FROM comments WHERE id = $1', [commentId]);
  }

  /** Newest `startTime` first; `where` may use `$1` = viewer and the given `params` after it. */
  private async page(where: string, params: unknown[], cursor: string | undefined, limit: number): Promise<FeedPage> {
    const page = await keysetPage<ItemRow>(
      this.ds,
      itemSql(where),
      params,
      { column: 'a.start_time', id: 'a.id', desc: true, bigint: true },
      cursor,
      limit,
      (r) => [Number(r.start_time), r.id],
    );
    return { items: await this.items(page.rows), nextCursor: page.nextCursor };
  }

  private async items(rows: ItemRow[]): Promise<FeedItem[]> {
    const dtos = await this.activities.dtos(rows.map((r) => r.id));
    // An activity tombstoned between the two queries is skipped.
    return rows
      .filter((r) => dtos.has(r.id))
      .map((r) => ({ activity: dtos.get(r.id)!, owner: toSummary(r), hasTrack: r.has_track, kudosCount: r.kudos_count, commentCount: r.comment_count, kudoed: r.kudoed }));
  }
}

/** The author may delete a comment, and so may the owner of the activity it is on. */
const canDeleteComment = (authorId: string, activityOwnerId: string, viewerId: string) => authorId === viewerId || activityOwnerId === viewerId;

const toComment = (r: CommentRow, activityId: string, canDelete: boolean): CommentDto => ({
  id: r.id,
  activityId,
  author: toSummary(r),
  text: r.text,
  createdAt: usToMs(r.us),
  canDelete,
});
