import { MigrationInterface, QueryRunner } from 'typeorm';

/**
 * Secret random shift of the circles cut out of tracks shown to others. Without it the cut is centred on
 * the real start or zone centre, and the first visible points of two runs reveal that spot.
 * `privacy_offset` is a fraction of the radius (0.25–0.5); the cut grows by the same fraction, so the circle the
 * user chose stays fully hidden.
 * A volatile default gives every existing row its own value.
 */
export class PrivacyOffset1766000000000 implements MigrationInterface {
  name = 'PrivacyOffset1766000000000';

  async up(q: QueryRunner): Promise<void> {
    for (const table of ['users', 'privacy_zones']) {
      await q.query(`ALTER TABLE ${table} ADD COLUMN privacy_azimuth double precision NOT NULL DEFAULT random() * 2 * pi()`);
      await q.query(`ALTER TABLE ${table} ADD COLUMN privacy_offset double precision NOT NULL DEFAULT 0.25 + random() * 0.25`);
    }
  }

  async down(q: QueryRunner): Promise<void> {
    for (const table of ['users', 'privacy_zones']) {
      await q.query(`ALTER TABLE ${table} DROP COLUMN privacy_azimuth, DROP COLUMN privacy_offset`);
    }
  }
}
