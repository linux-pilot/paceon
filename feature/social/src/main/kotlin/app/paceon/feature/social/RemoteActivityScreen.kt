package app.paceon.feature.social

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import app.paceon.core.data.AccountException
import app.paceon.core.common.formatWeight
import app.paceon.core.data.SettingsRepository
import app.paceon.core.data.SocialRepository
import app.paceon.core.data.formatDateTime
import app.paceon.core.designsystem.BackTopBar
import app.paceon.core.designsystem.R as DesignR
import app.paceon.core.designsystem.ActivityStatRow
import app.paceon.core.designsystem.labelRes
import app.paceon.core.maps.RouteMap
import app.paceon.core.model.TrackPoint
import app.paceon.core.network.CommentDto
import app.paceon.core.network.FeedItem
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

private const val MAX_COMMENT_LENGTH = 1000

@HiltViewModel
internal class RemoteActivityViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val social: SocialRepository,
    settings: SettingsRepository,
) : ViewModel() {
    private val activityId = savedStateHandle.toRoute<RemoteActivityRoute>().activityId
    val ownUserId get() = social.session.value?.userId
    val mapStyleUrl: StateFlow<String?> = settings.mapStyleUrl.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** Null while loading or after [error]. */
    var item by mutableStateOf<FeedItem?>(null)
        private set
    var error by mutableStateOf<AccountException?>(null)
        private set

    /** The server's view: filtered start/finish and privacy zones for other users' activities. */
    var track by mutableStateOf<List<TrackPoint>>(emptyList())
        private set
    val kudos = Paged(viewModelScope, key = { it.id }) { social.kudos(activityId, it) }
    val comments = Paged(viewModelScope, key = { it.id }) { social.comments(activityId, it) }

    var commentText by mutableStateOf("")
    var posting by mutableStateOf(false)
        private set
    var notice by mutableStateOf<AccountException?>(null)
        private set

    init {
        load()
    }

    fun load() {
        error = null
        viewModelScope.launch {
            try {
                val loaded = social.feedItem(activityId)
                item = loaded
                if (loaded.hasTrack && track.isEmpty()) {
                    track = try {
                        social.track(activityId)
                    } catch (_: AccountException) {
                        emptyList() // the details stay useful without the map
                    }
                }
            } catch (e: AccountException) {
                error = e
            }
        }
        kudos.refresh()
        comments.refresh()
    }

    fun toggleKudos() {
        val current = item ?: return
        val given = !current.kudoed
        item = current.withKudos(given)
        viewModelScope.launch {
            try {
                social.setKudos(activityId, given)
                kudos.refresh()
            } catch (e: AccountException) {
                item = item?.withKudos(!given)
                notice = e
            }
        }
    }

    fun postComment() {
        val text = commentText
        if (posting || text.isBlank()) return
        posting = true
        viewModelScope.launch {
            try {
                val comment = social.addComment(activityId, text)
                // Comments are oldest first: the new one belongs at the end once every page is loaded.
                if (!comments.hasMore) comments.update { it + comment }
                item = item?.let { it.copy(commentCount = it.commentCount + 1) }
                // Text typed while the comment was sending stays.
                if (commentText == text) commentText = ""
            } catch (e: AccountException) {
                notice = e
            } finally {
                posting = false
            }
        }
    }

    fun deleteComment(comment: CommentDto) {
        viewModelScope.launch {
            try {
                social.deleteComment(activityId, comment.id)
                comments.update { list -> list.filterNot { it.id == comment.id } }
                item = item?.let { it.copy(commentCount = (it.commentCount - 1).coerceAtLeast(0)) }
            } catch (e: AccountException) {
                notice = e
            }
        }
    }

    fun noticeShown() {
        notice = null
    }
}

@Composable
internal fun RemoteActivityScreen(
    onBack: () -> Unit,
    onOpenUser: (String) -> Unit,
    viewModel: RemoteActivityViewModel = hiltViewModel(),
) {
    val snackbar = remember { SnackbarHostState() }
    var confirmDelete by remember { mutableStateOf<CommentDto?>(null) }
    NoticeEffect(viewModel.notice, snackbar, viewModel::noticeShown)
    val loaded = viewModel.item
    val error = viewModel.error
    Scaffold(
        topBar = { BackTopBar("", onBack) },
        bottomBar = { if (loaded != null) CommentInput(viewModel) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        when {
            loaded == null && error != null -> ErrorState(error, viewModel::load, Modifier.padding(padding))
            loaded == null -> Loading(Modifier.padding(padding))
            // The map stays out of the lazy list: scrolling the header away would destroy and reload it.
            else -> Column(Modifier.padding(padding)) {
                TrackMap(viewModel)
                PagedList(
                    viewModel.comments,
                    key = { it.id },
                    emptyTitle = stringResource(R.string.comments_empty_title),
                    emptyMessage = stringResource(R.string.comments_empty_message),
                    modifier = Modifier.weight(1f),
                    onRefresh = viewModel::load,
                    header = { item(key = "details") { Details(viewModel, loaded, onOpenUser) } },
                ) { comment ->
                    CommentRow(comment, onOpenUser = { onOpenUser(comment.author.id) }, onDelete = { confirmDelete = comment })
                }
            }
        }
    }
    confirmDelete?.let { comment ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text(stringResource(R.string.comment_delete_title)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = null
                    viewModel.deleteComment(comment)
                }) { Text(stringResource(R.string.delete)) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun TrackMap(viewModel: RemoteActivityViewModel) {
    val styleUrl by viewModel.mapStyleUrl.collectAsStateWithLifecycle()
    styleUrl?.takeIf { viewModel.track.isNotEmpty() }?.let {
        RouteMap(it, viewModel.track, Modifier.fillMaxWidth().height(240.dp))
    }
}

@Composable
private fun Details(viewModel: RemoteActivityViewModel, item: FeedItem, onOpenUser: (String) -> Unit) {
    val a = item.activity
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Row(
            Modifier.clickable { onOpenUser(item.owner.id) }.semantics(mergeDescendants = true) {},
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Avatar(item.owner.id, item.owner.username, item.owner.hasPhoto, size = 48.dp)
            Column {
                Text(item.owner.name, style = MaterialTheme.typography.titleMedium)
                Text(
                    "${stringResource(a.type.labelRes())} · ${formatDateTime(a.startTime, a.zoneId)}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Text(a.title, style = MaterialTheme.typography.headlineSmall)
        if (a.description.isNotBlank()) Text(a.description, style = MaterialTheme.typography.bodyLarge)
        ActivityStatRow(a.type, a.distanceM, a.movingTimeS, a.elapsedTimeS, a.maxSpeedMps, a.elevGainM, a.elevLossM)
        if (a.gymSets.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.gym_sets), style = MaterialTheme.typography.titleMedium)
                a.gymSets.forEach { set ->
                    Text(
                        set.weightKg?.let { stringResource(R.string.gym_set_weighted, set.exercise, set.reps, formatWeight(it)) }
                            ?: stringResource(R.string.gym_set, set.exercise, set.reps),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
            }
        }
        KudosButton(item, isOwn = item.owner.id == viewModel.ownUserId, onToggle = viewModel::toggleKudos)
        val givers = viewModel.kudos.items.orEmpty()
        if (givers.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                givers.forEach { user ->
                    Box(Modifier.clickable { onOpenUser(user.id) }.semantics(mergeDescendants = true) { contentDescription = user.name }) {
                        Avatar(user.id, user.username, user.hasPhoto, size = 36.dp)
                    }
                }
                if (viewModel.kudos.hasMore) {
                    TextButton(onClick = viewModel.kudos::loadMore) { Text(stringResource(R.string.show_more)) }
                }
            }
        }
        Text(stringResource(R.string.comments_title), style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun CommentRow(comment: CommentDto, onOpenUser: () -> Unit, onDelete: () -> Unit) {
    ListItem(
        leadingContent = { Box(Modifier.clickable(onClick = onOpenUser)) { Avatar(comment.author.id, comment.author.username, comment.author.hasPhoto) } },
        overlineContent = { Text("${comment.author.name} · ${relativeTime(comment.createdAt)}") },
        headlineContent = { Text(comment.text) },
        trailingContent = if (comment.canDelete) {
            {
                IconButton(onClick = onDelete) {
                    Icon(painterResource(DesignR.drawable.ic_delete), stringResource(R.string.comment_delete))
                }
            }
        } else {
            null
        },
    )
}

@Composable
private fun CommentInput(viewModel: RemoteActivityViewModel) {
    Surface(tonalElevation = 2.dp) {
        Row(Modifier.fillMaxWidth().imePadding().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = viewModel.commentText,
                onValueChange = { viewModel.commentText = it.take(MAX_COMMENT_LENGTH) },
                placeholder = { Text(stringResource(R.string.comment_hint)) },
                maxLines = 4,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = viewModel::postComment, enabled = viewModel.commentText.isNotBlank() && !viewModel.posting) {
                Icon(painterResource(R.drawable.ic_send), stringResource(R.string.comment_send))
            }
        }
    }
}
