import { Column, CreateDateColumn, Entity, PrimaryColumn, PrimaryGeneratedColumn, ValueTransformer } from 'typeorm';

export enum ActivityType { RUN = 'RUN', RIDE = 'RIDE', WALK = 'WALK', HIKE = 'HIKE', SWIM = 'SWIM', INDOOR_RUN = 'INDOOR_RUN', INDOOR_RIDE = 'INDOOR_RIDE', GYM = 'GYM', CUSTOM = 'CUSTOM' }
export enum Visibility { PUBLIC = 'PUBLIC', FOLLOWERS = 'FOLLOWERS', PRIVATE = 'PRIVATE' }
export enum ActivitySource { RECORDED = 'RECORDED', MANUAL = 'MANUAL', IMPORTED = 'IMPORTED' }

// pg returns int8 as string; epoch ms and durations stay far below 2^53.
const int8: ValueTransformer = { to: (v) => v, from: (v) => (v == null ? null : Number(v)) };
const bigint = { type: 'bigint', transformer: int8 } as const;

@Entity('users')
export class User {
  @PrimaryGeneratedColumn('uuid') id: string;
  @Column('text') email: string;
  @Column('text') username: string;
  @Column({ name: 'password_hash', type: 'text' }) passwordHash: string;
  @Column({ name: 'email_verified_at', type: 'timestamptz', nullable: true }) emailVerifiedAt: Date | null;
  @Column({ name: 'display_name', type: 'text', default: '' }) displayName: string;
  @Column({ type: 'text', default: '' }) bio: string;
  @Column({ name: 'profile_visibility', type: 'text', default: Visibility.PUBLIC }) profileVisibility: Visibility;
  @Column({ name: 'default_activity_visibility', type: 'text', default: Visibility.PRIVATE }) defaultActivityVisibility: Visibility;
  @Column({ name: 'hide_start_finish_m', type: 'int', default: 200 }) hideStartFinishM: number;
  @Column({ type: 'bytea', nullable: true, select: false }) photo: Buffer | null;
  /** Generated column `photo IS NOT NULL`. */
  @Column({ name: 'has_photo', type: 'boolean', insert: false, update: false }) hasPhoto: boolean;
  @CreateDateColumn({ name: 'created_at', type: 'timestamptz' }) createdAt: Date;
}

@Entity('refresh_tokens')
export class RefreshToken {
  @PrimaryGeneratedColumn('uuid') id: string;
  @Column({ name: 'user_id', type: 'uuid' }) userId: string;
  @Column({ name: 'family_id', type: 'uuid' }) familyId: string;
  @Column({ name: 'token_hash', type: 'text' }) tokenHash: string;
  @Column({ name: 'expires_at', type: 'timestamptz' }) expiresAt: Date;
  @Column({ name: 'used_at', type: 'timestamptz', nullable: true }) usedAt: Date | null;
  @Column({ name: 'revoked_at', type: 'timestamptz', nullable: true }) revokedAt: Date | null;
}

export type EmailTokenPurpose = 'VERIFY' | 'RESET';

@Entity('email_tokens')
export class EmailToken {
  @PrimaryGeneratedColumn('uuid') id: string;
  @Column({ name: 'user_id', type: 'uuid' }) userId: string;
  @Column('text') purpose: EmailTokenPurpose;
  @Column({ name: 'token_hash', type: 'text' }) tokenHash: string;
  @Column({ name: 'expires_at', type: 'timestamptz' }) expiresAt: Date;
  @Column({ name: 'used_at', type: 'timestamptz', nullable: true }) usedAt: Date | null;
}

@Entity('privacy_zones')
export class PrivacyZone {
  @PrimaryGeneratedColumn('uuid') id: string;
  @Column({ name: 'user_id', type: 'uuid' }) userId: string;
  @Column('double precision') lat: number;
  @Column('double precision') lon: number;
  @Column({ name: 'radius_m', type: 'int' }) radiusM: number;
  @CreateDateColumn({ name: 'created_at', type: 'timestamptz' }) createdAt: Date;
}

/** Metadata columns are null on tombstones (`deleted`). */
@Entity('activities')
export class Activity {
  @PrimaryColumn('uuid') id: string;
  @Column({ name: 'user_id', type: 'uuid' }) userId: string;
  @Column('int') version: number;
  @Column({ type: 'boolean', default: false }) deleted: boolean;
  /** Position in the global change sequence; reassigned on every change. */
  @Column({ name: 'change_seq', ...bigint, insert: false }) changeSeq: number;
  @Column({ name: 'has_track', type: 'boolean', default: false }) hasTrack: boolean;
  @Column({ type: 'text', nullable: true }) type: ActivityType | null;
  @Column({ type: 'text', nullable: true }) title: string | null;
  @Column({ type: 'text', nullable: true }) description: string | null;
  @Column({ name: 'start_time', ...bigint, nullable: true }) startTime: number | null;
  @Column({ name: 'zone_id', type: 'text', nullable: true }) zoneId: string | null;
  @Column({ name: 'distance_m', type: 'double precision', nullable: true }) distanceM: number | null;
  @Column({ name: 'moving_time_s', ...bigint, nullable: true }) movingTimeS: number | null;
  @Column({ name: 'elapsed_time_s', ...bigint, nullable: true }) elapsedTimeS: number | null;
  @Column({ name: 'elev_gain_m', type: 'double precision', nullable: true }) elevGainM: number | null;
  @Column({ name: 'elev_loss_m', type: 'double precision', nullable: true }) elevLossM: number | null;
  @Column({ name: 'max_speed_mps', type: 'double precision', nullable: true }) maxSpeedMps: number | null;
  @Column({ type: 'text', nullable: true }) visibility: Visibility | null;
  @Column({ type: 'text', nullable: true }) source: ActivitySource | null;
  /** Client time of the last edit (epoch ms). */
  @Column({ name: 'updated_at', ...bigint, nullable: true }) updatedAt: number | null;
}

@Entity('gym_sets')
export class GymSet {
  @PrimaryColumn({ name: 'activity_id', type: 'uuid' }) activityId: string;
  @PrimaryColumn({ name: 'set_index', type: 'int' }) setIndex: number;
  @Column('text') exercise: string;
  @Column('int') reps: number;
  @Column({ name: 'weight_kg', type: 'double precision', nullable: true }) weightKg: number | null;
}

export const entities = [User, RefreshToken, EmailToken, PrivacyZone, Activity, GymSet];
