package app.paceon.core.designsystem

import androidx.annotation.StringRes
import app.paceon.core.model.ActivityType
import app.paceon.core.model.Visibility

@StringRes
fun ActivityType.labelRes(): Int = when (this) {
    ActivityType.RUN -> R.string.type_run
    ActivityType.RIDE -> R.string.type_ride
    ActivityType.WALK -> R.string.type_walk
    ActivityType.HIKE -> R.string.type_hike
    ActivityType.SWIM -> R.string.type_swim
    ActivityType.INDOOR_RUN -> R.string.type_indoor_run
    ActivityType.INDOOR_RIDE -> R.string.type_indoor_ride
    ActivityType.GYM -> R.string.type_gym
    ActivityType.CUSTOM -> R.string.type_custom
}

@StringRes
fun Visibility.labelRes(): Int = when (this) {
    Visibility.PUBLIC -> R.string.visibility_public
    Visibility.FOLLOWERS -> R.string.visibility_followers
    Visibility.PRIVATE -> R.string.visibility_private
}
