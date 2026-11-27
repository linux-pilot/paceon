package app.paceon.feature.social

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.paceon.core.data.AccountError
import app.paceon.core.data.AccountException
import app.paceon.core.data.SocialRepository
import app.paceon.core.data.formatDateTime
import app.paceon.core.designsystem.ActivityStatRow
import app.paceon.core.designsystem.labelRes
import app.paceon.core.network.FeedItem
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

private const val UNREAD_POLL_MS = 60_000L

@HiltViewModel
internal class FeedViewModel @Inject constructor(private val social: SocialRepository) : ViewModel() {
    val session = social.session
    val feed = Paged(viewModelScope, key = { it.activity.id }) { social.feed(it) }
    var notice by mutableStateOf<AccountException?>(null)
        private set

    init {
        viewModelScope.launch {
            // Loads after signing in, and never shows one account's feed to another.
            session.map { it?.userId }.distinctUntilChanged().collect { if (it != null) feed.refresh(clear = true) }
        }
    }

    fun toggleKudos(item: FeedItem) = feed.toggleKudos(item, social, viewModelScope) { notice = it }

    /** The activity opened from the feed; its kudos and comments may change in the detail screen. */
    private var opened: String? = null

    fun onOpen(activityId: String) {
        opened = activityId
    }

    /** Back from the detail screen: reloads only that card, so the scroll position and later pages stay. */
    fun refreshOpened() {
        val id = opened ?: return
        opened = null
        viewModelScope.launch {
            try {
                val fresh = social.feedItem(id)
                feed.update { items -> items.map { if (it.activity.id == id) fresh else it } }
            } catch (e: AccountException) {
                // Deleted or no longer shared meanwhile; other failures keep the card as it was.
                if (e.error == AccountError.NOT_FOUND) feed.update { items -> items.filterNot { it.activity.id == id } }
            }
        }
    }

    fun noticeShown() {
        notice = null
    }
}

/**
 * Content of Home's Feed tab: the caller's and followed users' activities, or a sign-in prompt.
 * Every activity, one's own included, opens the server's view of it.
 */
@Composable
fun FeedTab(onOpenActivity: (String) -> Unit, onOpenUser: (String) -> Unit, onSignIn: () -> Unit) {
    val viewModel: FeedViewModel = hiltViewModel()
    val session by viewModel.session.collectAsStateWithLifecycle()
    val ownId = session?.userId
    if (ownId == null) {
        Column(
            Modifier.fillMaxSize().padding(32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(stringResource(R.string.feed_signed_out_title), style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
            Text(
                stringResource(R.string.feed_signed_out_message),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Button(onClick = onSignIn) { Text(stringResource(R.string.sign_in)) }
        }
        return
    }
    val snackbar = remember { SnackbarHostState() }
    NoticeEffect(viewModel.notice, snackbar, viewModel::noticeShown)
    LifecycleResumeEffect(Unit) {
        viewModel.refreshOpened()
        onPauseOrDispose {}
    }
    Box {
        PagedList(
            viewModel.feed,
            key = { it.activity.id },
            emptyTitle = stringResource(R.string.feed_empty_title),
            emptyMessage = stringResource(R.string.feed_empty_message),
        ) { item ->
            FeedCard(
                item,
                isOwn = item.owner.id == ownId,
                onOpen = {
                    viewModel.onOpen(item.activity.id)
                    onOpenActivity(item.activity.id)
                },
                onOpenUser = { onOpenUser(item.owner.id) },
                onKudos = { viewModel.toggleKudos(item) },
            )
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
    }
}

@Composable
internal fun FeedCard(item: FeedItem, isOwn: Boolean, onOpen: () -> Unit, onOpenUser: () -> Unit, onKudos: () -> Unit) {
    val a = item.activity
    Column(
        Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            Modifier.clickable(onClick = onOpenUser).semantics(mergeDescendants = true) {},
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Avatar(item.owner.id, item.owner.username, item.owner.hasPhoto)
            Column {
                Text(item.owner.name, style = MaterialTheme.typography.titleSmall)
                Text(
                    "${stringResource(a.type.labelRes())} · ${formatDateTime(a.startTime, a.zoneId)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Text(a.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        ActivityStatRow(a.type, a.distanceM, a.movingTimeS, a.elapsedTimeS, a.maxSpeedMps, a.elevGainM, a.elevLossM, full = false)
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

@HiltViewModel
internal class UnreadViewModel @Inject constructor(private val social: SocialRepository) : ViewModel() {
    val signedIn: StateFlow<Boolean> = social.session.map { it != null }.stateIn(viewModelScope, SharingStarted.Eagerly, social.session.value != null)

    /** Polled only while collected (Home visible) and signed in; restarts with an immediate fetch on return. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val unread: StateFlow<Int> = social.session.map { it?.userId }.distinctUntilChanged().flatMapLatest { userId ->
        if (userId == null) {
            flowOf(0)
        } else {
            flow {
                while (true) {
                    try {
                        emit(social.unreadCount())
                    } catch (_: AccountException) {
                        // keep the last count; the next poll retries
                    }
                    delay(UNREAD_POLL_MS)
                }
            }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(), 0)
}

/** Home's top-bar actions: search and notifications with an unread badge; nothing while signed out. */
@Composable
fun RowScope.SocialHomeActions(onSearch: () -> Unit, onNotifications: () -> Unit) {
    val viewModel: UnreadViewModel = hiltViewModel()
    val signedIn by viewModel.signedIn.collectAsStateWithLifecycle()
    if (!signedIn) return
    val unread by viewModel.unread.collectAsStateWithLifecycle()
    IconButton(onClick = onSearch) {
        Icon(painterResource(R.drawable.ic_search), stringResource(R.string.search_title))
    }
    IconButton(onClick = onNotifications) {
        val description = if (unread > 0) {
            pluralStringResource(R.plurals.notifications_unread, unread, unread)
        } else {
            stringResource(R.string.notifications_title)
        }
        val badgeColors = MaterialTheme.colorScheme
        BadgedBox(
            badge = {
                if (unread > 0) {
                    Badge(containerColor = badgeColors.primary, contentColor = badgeColors.onPrimary) {
                        Text(if (unread > 99) "99+" else unread.toString())
                    }
                }
            },
        ) {
            Icon(painterResource(R.drawable.ic_notifications), description)
        }
    }
}

/** Shows [error] once in [snackbar], then [onShown]. */
@Composable
internal fun NoticeEffect(error: AccountException?, snackbar: SnackbarHostState, onShown: () -> Unit) {
    val text = error?.text()
    LaunchedEffect(error) {
        if (text == null) return@LaunchedEffect
        snackbar.showSnackbar(text)
        onShown()
    }
}
