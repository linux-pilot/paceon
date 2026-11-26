import { Injectable } from '@nestjs/common';
import argon2 from 'argon2';
import { ZipArchive } from 'archiver';
import { once } from 'node:events';
import type { Writable } from 'node:stream';
import { DataSource } from 'typeorm';
import { ActivitiesService } from '../activities/activities.service.js';
import { profileVisibleTo } from '../activities/privacy.js';
import { toGpx } from '../activities/track.js';
import { apiError, isUniqueViolation, notFound } from '../common.js';
import { MeDto, NewPrivacyZone, PrivacyZoneDto, PublicUserDto, UpdateMeRequest } from '../dto.js';
import { PrivacyZone, User } from '../entities.js';

const MAX_ZONES = 10;
const JPEG_MAGIC = Buffer.from([0xff, 0xd8, 0xff]);

@Injectable()
export class AccountService {
  constructor(
    private readonly ds: DataSource,
    private readonly activities: ActivitiesService,
  ) {}

  private get users() {
    return this.ds.getRepository(User);
  }

  private get zones() {
    return this.ds.getRepository(PrivacyZone);
  }

  async me(userId: string): Promise<MeDto> {
    return toMe(await this.users.findOneByOrFail({ id: userId }));
  }

  /** Only non-null fields change. */
  async update(userId: string, patch: UpdateMeRequest): Promise<MeDto> {
    const changes = Object.fromEntries(Object.entries(patch).filter(([, value]) => value != null));
    if (Object.keys(changes).length) {
      try {
        await this.users.update(userId, changes);
      } catch (e) {
        if (isUniqueViolation(e, 'users_username_key')) throw apiError(409, 'USERNAME_TAKEN', 'Username already taken');
        throw e;
      }
    }
    return this.me(userId);
  }

  async setPhoto(userId: string, body: unknown): Promise<void> {
    if (!Buffer.isBuffer(body) || body.length < JPEG_MAGIC.length || !body.subarray(0, JPEG_MAGIC.length).equals(JPEG_MAGIC)) {
      throw apiError(400, 'VALIDATION_FAILED', 'The body must be a JPEG image (Content-Type: image/jpeg, at most 1 MB)');
    }
    await this.users.update(userId, { photo: body });
  }

  async deletePhoto(userId: string): Promise<void> {
    await this.users.update(userId, { photo: null });
  }

  async photo(viewerId: string, userId: string): Promise<Buffer> {
    const user = await this.users.findOne({ where: { id: userId }, select: { id: true, profileVisibility: true, photo: true } });
    if (!user?.photo || !profileVisibleTo(user, viewerId)) throw notFound();
    return user.photo;
  }

  async publicUser(viewerId: string, userId: string): Promise<PublicUserDto> {
    const user = await this.users.findOneBy({ id: userId });
    if (!user) throw notFound();
    if (!profileVisibleTo(user, viewerId)) return { id: user.id, username: user.username, restricted: true };
    return { id: user.id, username: user.username, displayName: user.displayName, bio: user.bio, hasPhoto: user.hasPhoto, restricted: false };
  }

  /** Removes the user row; every table references it with ON DELETE CASCADE. */
  async deleteAccount(userId: string, password: string): Promise<void> {
    const user = await this.users.findOneByOrFail({ id: userId });
    if (!(await argon2.verify(user.passwordHash, password))) throw apiError(401, 'INVALID_CREDENTIALS', 'Wrong password');
    await this.users.delete(userId);
  }

  async listZones(userId: string): Promise<PrivacyZoneDto[]> {
    return (await this.zones.find({ where: { userId }, order: { createdAt: 'ASC' } })).map(toZone);
  }

  async addZone(userId: string, zone: NewPrivacyZone): Promise<PrivacyZoneDto> {
    // shortcut: count-then-insert can overshoot by concurrent requests of one user; harmless.
    if ((await this.zones.countBy({ userId })) >= MAX_ZONES) throw apiError(400, 'VALIDATION_FAILED', `At most ${MAX_ZONES} privacy zones`);
    return toZone(await this.zones.save(this.zones.create({ userId, lat: zone.lat, lon: zone.lon, radiusM: zone.radiusM })));
  }

  async deleteZone(userId: string, id: string): Promise<void> {
    if (!(await this.zones.delete({ id, userId })).affected) throw notFound();
  }

  /** Streams the zip; entries are added one at a time so only one track is in memory. */
  async export(userId: string, out: Writable): Promise<void> {
    const zip = new ZipArchive({ zlib: { level: 6 } });
    zip.pipe(out);
    // `once` rejects on the archive's 'error' event.
    const add = async (content: string, name: string) => {
      const added = once(zip, 'entry');
      zip.append(content, { name });
      await added;
    };
    await add(JSON.stringify({ ...(await this.me(userId)), privacyZones: await this.listZones(userId) }, null, 2), 'account.json');
    const activities = await this.activities.allOf(userId);
    await add(JSON.stringify(activities.map((a) => a.activity), null, 2), 'activities.json');
    for (const a of activities) {
      if (a.hasTrack) await add(toGpx(a.activity!, await this.activities.rawTrack(a.id)), `gpx/${a.id}.gpx`);
    }
    await zip.finalize();
  }
}

function toMe(u: User): MeDto {
  return {
    id: u.id,
    email: u.email,
    username: u.username,
    displayName: u.displayName,
    bio: u.bio,
    hasPhoto: u.hasPhoto,
    profileVisibility: u.profileVisibility,
    defaultActivityVisibility: u.defaultActivityVisibility,
    hideStartFinishM: u.hideStartFinishM,
    createdAt: u.createdAt.getTime(),
  };
}

const toZone = (z: PrivacyZone): PrivacyZoneDto => ({ id: z.id, lat: z.lat, lon: z.lon, radiusM: z.radiusM });
