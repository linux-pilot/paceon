package app.paceon.feature.social

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.paceon.core.data.AccountError
import app.paceon.core.data.AccountException
import app.paceon.core.data.SocialRepository
import app.paceon.core.designsystem.ActivityStatRow
import app.paceon.core.designsystem.activityOverline
import app.paceon.core.network.FeedItem
import app.paceon.core.network.name
import kotlinx.coroutines.launch

/**
 * The activity opened from a list of [paged] cards: its kudos and comments may change in the detail
 * screen, so coming back reloads only that card and the scroll position and later pages stay.
 */
internal class OpenedCard(private val paged: Paged<FeedItem>, private val social: SocialRepository) {
    private var opened: String? = null

    fun open(activityId: String, navigate: (String) -> Unit) {
        opened = activityId
        navigate(activityId)
    }

    /** Call once on the list's screen. */
    @Composable
    fun RefreshOnReturn() {
        LifecycleResumeEffect(Unit) {
            refreshOpened()
            onPauseOrDispose {}
        }
    }

    private fun refreshOpened() {
        val id = opened ?: return
        opened = null
        paged.scope.launch {
            try {
                val fresh = social.feedItem(id)
                paged.update { items -> items.map { if (it.activity.id == id) fresh else it } }
            } catch (e: AccountException) {
                // Deleted or no longer shared meanwhile; other failures keep the card as it was.
                if (e.error == AccountError.NOT_FOUND) paged.update { items -> items.filterNot { it.activity.id == id } }
            }
        }
    }
}

/** Avatar, name and "type · start" of an activity's owner. */
@Composable
internal fun OwnerRow(item: FeedItem, onOpenUser: () -> Unit, avatarSize: Dp, nameStyle: TextStyle, lineStyle: TextStyle) {
    val a = item.activity
    Row(
        Modifier.clickable(onClick = onOpenUser).semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(item.owner.id, item.owner.username, item.owner.hasPhoto, size = avatarSize)
        Column {
            Text(item.owner.name, style = nameStyle)
            Text(activityOverline(a.type, a.startTime, a.zoneId), style = lineStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
internal fun FeedCard(item: FeedItem, isOwn: Boolean, onOpen: () -> Unit, onOpenUser: () -> Unit, onKudos: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        OwnerRow(item, onOpenUser, 40.dp, MaterialTheme.typography.titleSmall, MaterialTheme.typography.bodySmall)
        Text(item.activity.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        ActivityStatRow(item.activity, full = false)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            KudosButton(item, isOwn, onKudos)
            Row(
                Modifier.semantics(mergeDescendants = true) {},
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(painterResource(R.drawable.ic_comment), null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(pluralStringResource(R.plurals.comment_count, item.commentCount, item.commentCount), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

/** Toggle with its count; one's own activities cannot get kudos from oneself. */
@Composable
internal fun KudosButton(item: FeedItem, isOwn: Boolean, onToggle: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconToggleButton(checked = item.kudoed, onCheckedChange = { onToggle() }, enabled = !isOwn) {
            Icon(
                painterResource(if (item.kudoed) R.drawable.ic_kudos else R.drawable.ic_kudos_outline),
                stringResource(if (item.kudoed) R.string.kudos_remove else R.string.kudos_give),
            )
        }
        Text(pluralStringResource(R.plurals.kudos_count, item.kudosCount, item.kudosCount), style = MaterialTheme.typography.bodyMedium)
    }
}
