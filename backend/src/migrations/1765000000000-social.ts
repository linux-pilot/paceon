import { MigrationInterface, QueryRunner } from 'typeorm';

export class Social1765000000000 implements MigrationInterface {
  name = 'Social1765000000000';

  async up(q: QueryRunner): Promise<void> {
    await q.query(`
      CREATE TABLE follows (
        follower_id uuid NOT NULL REFERENCES users (id) ON DELETE CASCADE,
        followee_id uuid NOT NULL REFERENCES users (id) ON DELETE CASCADE,
        status text NOT NULL CHECK (status IN ('ACCEPTED', 'PENDING')),
        created_at timestamptz NOT NULL DEFAULT now(),
        PRIMARY KEY (follower_id, followee_id),
        CHECK (follower_id <> followee_id)
      )`);
    await q.query(`CREATE INDEX follows_followee_idx ON follows (followee_id, status, created_at DESC, follower_id DESC)`);
    await q.query(`
      CREATE TABLE kudos (
        activity_id uuid NOT NULL REFERENCES activities (id) ON DELETE CASCADE,
        user_id uuid NOT NULL REFERENCES users (id) ON DELETE CASCADE,
        created_at timestamptz NOT NULL DEFAULT now(),
        PRIMARY KEY (activity_id, user_id)
      )`);
    await q.query(`CREATE INDEX kudos_user_idx ON kudos (user_id)`);
    await q.query(`
      CREATE TABLE comments (
        id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
        activity_id uuid NOT NULL REFERENCES activities (id) ON DELETE CASCADE,
        user_id uuid NOT NULL REFERENCES users (id) ON DELETE CASCADE,
        text text NOT NULL,
        created_at timestamptz NOT NULL DEFAULT now()
      )`);
    await q.query(`CREATE INDEX comments_activity_idx ON comments (activity_id, created_at, id)`);
    await q.query(`CREATE INDEX comments_user_idx ON comments (user_id)`);
    await q.query(`
      CREATE TABLE notifications (
        id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
        recipient_id uuid NOT NULL REFERENCES users (id) ON DELETE CASCADE,
        type text NOT NULL CHECK (type IN ('FOLLOW', 'FOLLOW_REQUEST', 'FOLLOW_ACCEPTED', 'KUDOS', 'COMMENT')),
        actor_id uuid NOT NULL REFERENCES users (id) ON DELETE CASCADE,
        activity_id uuid REFERENCES activities (id) ON DELETE CASCADE,
        comment_id uuid REFERENCES comments (id) ON DELETE CASCADE,
        created_at timestamptz NOT NULL DEFAULT now(),
        read_at timestamptz
      )`);
    await q.query(`CREATE INDEX notifications_recipient_idx ON notifications (recipient_id, created_at DESC, id DESC)`);
    // Indexes for the cascades and undo deletes.
    await q.query(`CREATE INDEX notifications_actor_idx ON notifications (actor_id)`);
    await q.query(`CREATE INDEX notifications_activity_idx ON notifications (activity_id) WHERE activity_id IS NOT NULL`);
    await q.query(`CREATE INDEX notifications_comment_idx ON notifications (comment_id) WHERE comment_id IS NOT NULL`);
    await q.query(`CREATE INDEX users_username_prefix_idx ON users (username text_pattern_ops)`);
  }

  async down(q: QueryRunner): Promise<void> {
    await q.query(`DROP INDEX users_username_prefix_idx`);
    for (const table of ['notifications', 'comments', 'kudos', 'follows']) await q.query(`DROP TABLE ${table}`);
  }
}
