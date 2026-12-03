import { Column, CreateDateColumn, Entity, PrimaryGeneratedColumn } from 'typeorm';

@Entity('privacy_zones')
export class PrivacyZone {
  @PrimaryGeneratedColumn('uuid') id: string;
  @Column({ name: 'user_id', type: 'uuid' }) userId: string;
  @Column('double precision') lat: number;
  @Column('double precision') lon: number;
  @Column({ name: 'radius_m', type: 'int' }) radiusM: number;
  @CreateDateColumn({ name: 'created_at', type: 'timestamptz' }) createdAt: Date;
}
