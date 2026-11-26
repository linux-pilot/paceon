import { MigrationInterface, QueryRunner } from 'typeorm';

export class Init1764000000000 implements MigrationInterface {
  name = 'Init1764000000000';

  async up(q: QueryRunner): Promise<void> {
    await q.query(`CREATE EXTENSION IF NOT EXISTS postgis`);
    await q.query(`
      CREATE TABLE users (
        id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
        email text NOT NULL CONSTRAINT users_email_key UNIQUE,
        username text NOT NULL CONSTRAINT users_username_key UNIQUE,
        password_hash text NOT NULL,
        email_verified_at timestamptz,
        display_name text NOT NULL DEFAULT '',
        bio text NOT NULL DEFAULT '',
        profile_visibility text NOT NULL DEFAULT 'PUBLIC' CHECK (profile_visibility IN ('PUBLIC', 'FOLLOWERS', 'PRIVATE')),
        default_activity_visibility text NOT NULL DEFAULT 'PRIVATE' CHECK (default_activity_visibility IN ('PUBLIC', 'FOLLOWERS', 'PRIVATE')),
        hide_start_finish_m integer NOT NULL DEFAULT 200 CHECK (hide_start_finish_m BETWEEN 0 AND 1000),
        photo bytea,
        has_photo boolean GENERATED ALWAYS AS (photo IS NOT NULL) STORED,
        created_at timestamptz NOT NULL DEFAULT now()
      )`);
    await q.query(`
      CREATE TABLE refresh_tokens (
        id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
        user_id uuid NOT NULL REFERENCES users (id) ON DELETE CASCADE,
        family_id uuid NOT NULL,
        token_hash text NOT NULL UNIQUE,
        created_at timestamptz NOT NULL DEFAULT now(),
        expires_at timestamptz NOT NULL,
        used_at timestamptz,
        revoked_at timestamptz
      )`);
    await q.query(`CREATE INDEX refresh_tokens_family_idx ON refresh_tokens (family_id)`);
    await q.query(`CREATE INDEX refresh_tokens_user_idx ON refresh_tokens (user_id)`);
    await q.query(`
      CREATE TABLE email_tokens (
        id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
        user_id uuid NOT NULL REFERENCES users (id) ON DELETE CASCADE,
        purpose text NOT NULL CHECK (purpose IN ('VERIFY', 'RESET')),
        token_hash text NOT NULL UNIQUE,
        expires_at timestamptz NOT NULL,
        used_at timestamptz
      )`);
    await q.query(`CREATE INDEX email_tokens_user_idx ON email_tokens (user_id)`);
    await q.query(`
      CREATE TABLE privacy_zones (
        id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
        user_id uuid NOT NULL REFERENCES users (id) ON DELETE CASCADE,
        lat double precision NOT NULL CHECK (lat BETWEEN -90 AND 90),
        lon double precision NOT NULL CHECK (lon BETWEEN -180 AND 180),
        radius_m integer NOT NULL CHECK (radius_m BETWEEN 100 AND 2000),
        created_at timestamptz NOT NULL DEFAULT now()
      )`);
    await q.query(`CREATE INDEX privacy_zones_user_idx ON privacy_zones (user_id)`);
    await q.query(`CREATE SEQUENCE activity_change_seq`);
    await q.query(`
      CREATE TABLE activities (
        id uuid PRIMARY KEY,
        user_id uuid NOT NULL REFERENCES users (id) ON DELETE CASCADE,
        version integer NOT NULL,
        deleted boolean NOT NULL DEFAULT false,
        change_seq bigint NOT NULL DEFAULT nextval('activity_change_seq'),
        has_track boolean NOT NULL DEFAULT false,
        type text,
        title text,
        description text,
        start_time bigint,
        zone_id text,
        distance_m double precision,
        moving_time_s bigint,
        elapsed_time_s bigint,
        elev_gain_m double precision,
        elev_loss_m double precision,
        max_speed_mps double precision,
        visibility text,
        source text,
        updated_at bigint
      )`);
    await q.query(`CREATE INDEX activities_changes_idx ON activities (user_id, change_seq)`);
    await q.query(`CREATE INDEX activities_list_idx ON activities (user_id, start_time DESC, id DESC) WHERE NOT deleted`);
    await q.query(`
      CREATE TABLE gym_sets (
        activity_id uuid NOT NULL REFERENCES activities (id) ON DELETE CASCADE,
        set_index integer NOT NULL,
        exercise text NOT NULL,
        reps integer NOT NULL,
        weight_kg double precision,
        PRIMARY KEY (activity_id, set_index)
      )`);
    await q.query(`
      CREATE TABLE track_points (
        activity_id uuid NOT NULL REFERENCES activities (id) ON DELETE CASCADE,
        seq integer NOT NULL,
        time bigint NOT NULL,
        geog geography(Point, 4326) NOT NULL,
        alt double precision,
        h_accuracy real,
        v_accuracy real,
        speed real,
        segment integer NOT NULL,
        PRIMARY KEY (activity_id, seq)
      )`);
  }

  async down(q: QueryRunner): Promise<void> {
    for (const table of ['track_points', 'gym_sets', 'activities', 'privacy_zones', 'email_tokens', 'refresh_tokens', 'users']) {
      await q.query(`DROP TABLE ${table}`);
    }
    await q.query(`DROP SEQUENCE activity_change_seq`);
  }
}
