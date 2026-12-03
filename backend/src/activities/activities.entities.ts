import { Column, Entity, PrimaryColumn, ValueTransformer } from 'typeorm';
import { ActivitySource, ActivityType, Visibility } from '../domain.js';

// pg returns int8 as string; epoch ms and durations stay far below 2^53.
const int8: ValueTransformer = { to: (v) => v, from: (v) => (v == null ? null : Number(v)) };
const bigint = { type: 'bigint', transformer: int8 } as const;

/** Metadata columns are null on tombstones (`deleted`). */
@Entity('activities')
export class Activity {
  @PrimaryColumn('uuid') id: string;
  @Column({ name: 'user_id', type: 'uuid' }) userId: string;
  @Column('int') version: number;
  @Column({ type: 'boolean' }) deleted: boolean;
  /** Position in the global change sequence; reassigned on every change. */
  @Column({ name: 'change_seq', ...bigint, insert: false }) changeSeq: number;
  @Column({ name: 'has_track', type: 'boolean' }) hasTrack: boolean;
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
