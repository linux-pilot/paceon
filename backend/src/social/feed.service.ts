import { Injectable } from '@nestjs/common';
import { DataSource, EntityManager } from 'typeorm';
import { ActivitiesService } from '../activities/activities.service.js';
import { activityVisibleSql } from '../activities/privacy.js';
import { apiError, epochUsSql, keysetSql, nextCursor, notFound, usToMs } from '../common.js';
import { CommentDto, CommentPage, FeedItem, FeedPage, NotificationType, UserSummaryPage } from '../dto.js';
import { notify, SummaryRow, summarySql, toSummary, userPage } from './social.service.js';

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

  /** The caller's own activities and those of users they follow, newest first. */
  feed(viewerId: string, cursor: string | undefined, limit: number): Promise<FeedPage> {
    const where = `(a.user_id = $1 OR a.user_id IN (SELECT followee_id FROM follows WHERE follower_id = $1 AND status = 'ACCEPTED'))`;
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
      await m.query(`DELETE FROM notifications WHERE type = 'KUDOS' AND activity_id = $1 AND actor_id = $2`, [activityId, viewerId]);
    });
  }

  async kudos(viewerId: string, activityId: string, cursor: string | undefined, limit: number): Promise<UserSummaryPage> {
    await this.activities.visible(viewerId, activityId);
    return userPage(this.ds, viewerId, 'FROM kudos k JOIN users u ON u.id = k.user_id WHERE k.activity_id = $2', [activityId], 'k.created_at', 'k.user_id', cursor, limit);
  }

  /** Oldest first. */
  async comments(viewerId: string, activityId: string, cursor: string | undefined, limit: number): Promise<CommentPage> {
    const { activity } = await this.activities.visible(viewerId, activityId);
    const params: unknown[] = [viewerId, activityId];
    const after = keysetSql(cursor, params, 'c.created_at', 'c.id', '>');
    params.push(limit + 1);
    const rows: CommentRow[] = await this.ds.query(
      `SELECT c.id, c.text, ${epochUsSql('c.created_at')} AS us, ${summarySql('u', '$1')}
       FROM comments c JOIN users u ON u.id = c.user_id
       WHERE c.activity_id = $2 ${after}
       ORDER BY c.created_at, c.id
       LIMIT $${params.length}`,
      params,
    );
    return {
      items: rows.slice(0, limit).map((r) => toComment(r, activityId, r.user_id === viewerId || activity.userId === viewerId)),
      nextCursor: nextCursor(rows, limit, (r) => [Number(r.us), r.id]),
    };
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
      return toComment(row, activityId, true);
    });
  }

  /** Its notification goes with it (ON DELETE CASCADE). */
  async deleteComment(viewerId: string, activityId: string, commentId: string): Promise<void> {
    const { activity } = await this.activities.visible(viewerId, activityId);
    // TypeORM answers DELETE with [rows, affected].
    const [, affected]: [unknown[], number] = await this.ds.query('DELETE FROM comments WHERE id = $1 AND activity_id = $2 AND (user_id = $3 OR $4)', [
      commentId,
      activityId,
      viewerId,
      activity.userId === viewerId,
    ]);
    if (!affected) throw notFound();
  }

  /** Newest `startTime` first; `where` may use `$1` = viewer and the given `params` after it. */
  private async page(where: string, params: unknown[], cursor: string | undefined, limit: number): Promise<FeedPage> {
    const after = keysetSql(cursor, params, 'a.start_time', 'a.id', '<', false);
    params.push(limit + 1);
    const rows: ItemRow[] = await this.ds.query(`${itemSql(where)} ${after} ORDER BY a.start_time DESC, a.id DESC LIMIT $${params.length}`, params);
    return { items: await this.items(rows.slice(0, limit)), nextCursor: nextCursor(rows, limit, (r) => [Number(r.start_time), r.id]) };
  }

  private async items(rows: ItemRow[]): Promise<FeedItem[]> {
    const dtos = await this.activities.dtos(rows.map((r) => r.id));
    // An activity tombstoned between the two queries is skipped.
    return rows
      .filter((r) => dtos.has(r.id))
      .map((r) => ({ activity: dtos.get(r.id)!, owner: toSummary(r), hasTrack: r.has_track, kudosCount: r.kudos_count, commentCount: r.comment_count, kudoed: r.kudoed }));
  }
}

const toComment = (r: CommentRow, activityId: string, canDelete: boolean): CommentDto => ({
  id: r.id,
  activityId,
  author: toSummary(r),
  text: r.text,
  createdAt: usToMs(r.us),
  canDelete,
});
