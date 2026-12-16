package app.paceon.feature.social

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.offset
import app.paceon.core.designsystem.CircleIconButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.paceon.core.data.AccountException
import app.paceon.core.data.SocialRepository
import app.paceon.core.designsystem.EmptyState
import app.paceon.core.designsystem.NoticeEffect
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
import app.paceon.core.designsystem.R as DesignR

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

    val cards = OpenedCard(feed, social)

    fun toggleKudos(item: FeedItem) = feed.toggleKudos(item, social) { notice = it }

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
        EmptyState(stringResource(R.string.feed_signed_out_title), stringResource(R.string.feed_signed_out_message)) {
            Button(onClick = onSignIn) { Text(stringResource(DesignR.string.sign_in)) }
        }
        return
    }
    val snackbar = remember { SnackbarHostState() }
    NoticeEffect(viewModel.notice?.text(), snackbar, viewModel::noticeShown)
    viewModel.cards.RefreshOnReturn()
    Box {
        PagedList(
            viewModel.feed,
            emptyTitle = stringResource(R.string.feed_empty_title),
            emptyMessage = stringResource(R.string.feed_empty_message),
        ) { item ->
            FeedCard(
                item,
                isOwn = item.owner.id == ownId,
                onOpen = { viewModel.cards.open(item.activity.id, onOpenActivity) },
                onOpenUser = { onOpenUser(item.owner.id) },
                onKudos = { viewModel.toggleKudos(item) },
            )
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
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

@Composable
fun RowScope.SocialHomeActions(onSearch: () -> Unit, onNotifications: () -> Unit) {
    val viewModel: UnreadViewModel = hiltViewModel()
    val signedIn by viewModel.signedIn.collectAsStateWithLifecycle()
    if (!signedIn) return
    val unread by viewModel.unread.collectAsStateWithLifecycle()
    CircleIconButton(painterResource(R.drawable.ic_search), stringResource(R.string.search_title), onSearch)
    val description = if (unread > 0) {
        pluralStringResource(R.plurals.notifications_unread, unread, unread)
    } else {
        stringResource(R.string.notifications_title)
    }
    BadgedBox(
        badge = {
            if (unread > 0) {
                Badge(
                    Modifier.offset(x = (-10).dp, y = 8.dp),
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                ) { Text(if (unread > 99) "99+" else unread.toString()) }
            }
        },
    ) {
        CircleIconButton(painterResource(R.drawable.ic_notifications), description, onNotifications)
    }
}
