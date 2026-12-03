import { Column, CreateDateColumn, Entity, PrimaryGeneratedColumn } from 'typeorm';
import { apiError, isUniqueViolation } from './common.js';
import { Visibility } from './domain.js';

// The account row every feature reads. Column defaults live in the migrations (synchronize is off).

@Entity('users')
export class User {
  @PrimaryGeneratedColumn('uuid') id: string;
  @Column('text') email: string;
  @Column('text') username: string;
  @Column({ name: 'password_hash', type: 'text' }) passwordHash: string;
  @Column({ name: 'email_verified_at', type: 'timestamptz', nullable: true }) emailVerifiedAt: Date | null;
  @Column({ name: 'display_name', type: 'text' }) displayName: string;
  @Column({ type: 'text' }) bio: string;
  @Column({ name: 'profile_visibility', type: 'text' }) profileVisibility: Visibility;
  @Column({ name: 'default_activity_visibility', type: 'text' }) defaultActivityVisibility: Visibility;
  @Column({ name: 'hide_start_finish_m', type: 'int' }) hideStartFinishM: number;
  @Column({ type: 'bytea', nullable: true, select: false }) photo: Buffer | null;
  /** Generated column `photo IS NOT NULL`. */
  @Column({ name: 'has_photo', type: 'boolean', insert: false, update: false }) hasPhoto: boolean;
  @CreateDateColumn({ name: 'created_at', type: 'timestamptz' }) createdAt: Date;
}

/** Rethrows a unique violation on the username as USERNAME_TAKEN. */
export function rethrowUsernameTaken(e: unknown): never {
  if (isUniqueViolation(e, 'users_username_key')) throw usernameTaken();
  throw e;
}

export const usernameTaken = () => apiError(409, 'USERNAME_TAKEN', 'Username already taken');
