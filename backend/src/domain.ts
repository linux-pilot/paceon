// Values every feature shares, and the clients mirror (core/model and core/network on Android; docs/API.md).

export enum ActivityType { RUN = 'RUN', RIDE = 'RIDE', WALK = 'WALK', HIKE = 'HIKE', SWIM = 'SWIM', INDOOR_RUN = 'INDOOR_RUN', INDOOR_RIDE = 'INDOOR_RIDE', GYM = 'GYM', CUSTOM = 'CUSTOM' }
export enum Visibility { PUBLIC = 'PUBLIC', FOLLOWERS = 'FOLLOWERS', PRIVATE = 'PRIVATE' }
export enum ActivitySource { RECORDED = 'RECORDED', MANUAL = 'MANUAL', IMPORTED = 'IMPORTED' }
export enum FollowStatus { NONE = 'NONE', PENDING = 'PENDING', ACCEPTED = 'ACCEPTED' }
export enum NotificationType { FOLLOW = 'FOLLOW', FOLLOW_REQUEST = 'FOLLOW_REQUEST', FOLLOW_ACCEPTED = 'FOLLOW_ACCEPTED', KUDOS = 'KUDOS', COMMENT = 'COMMENT' }

export const USERNAME = /^[a-z0-9_]{3,30}$/;
export const MAX_EMAIL_LENGTH = 254;
export const PASSWORD_LENGTH = { min: 10, max: 128 } as const;
