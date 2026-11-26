package app.paceon.feature.social

import android.graphics.BitmapFactory
import android.text.format.DateUtils
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import app.paceon.core.common.formatDistance
import app.paceon.core.common.formatDuration
import app.paceon.core.common.formatElevation
import app.paceon.core.common.formatPace
import app.paceon.core.common.formatSpeed
import app.paceon.core.data.AccountError
import app.paceon.core.data.AccountException
import app.paceon.core.data.SocialRepository
import app.paceon.core.data.zoneOf
import app.paceon.core.designsystem.EmptyState
import app.paceon.core.model.Metric
import app.paceon.core.model.metrics
import app.paceon.core.model.paceDistanceM
import app.paceon.core.network.ActivityDto
import app.paceon.core.network.FeedItem
import app.paceon.core.network.Page
import app.paceon.core.network.UserSummary
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import javax.inject.Inject

/** Cursor-paged list loaded in [scope]; [load] fetches the page after a cursor (null = first page). */
internal class Paged<T>(
    private val scope: CoroutineScope,
    private val key: (T) -> Any,
    private val load: suspend (cursor: String?) -> Page<T>,
) {
    /** Null until the first page arrives. */
    var items by mutableStateOf<List<T>?>(null)
        private set
    var loading by mutableStateOf(false)
        private set
    var refreshing by mutableStateOf(false)
        private set
    var error by mutableStateOf<AccountException?>(null)
        private set
    var hasMore by mutableStateOf(true)
        private set

    private var cursor: String? = null
    private var generation = 0
    private var job: Job? = null

    /** Reloads from the first page; [clear] drops the shown items first (e.g. another account). */
    fun refresh(clear: Boolean = false) {
        if (clear) items = null
        refreshing = items != null
        fetch(null)
    }

    fun loadMore() {
        if (!loading && hasMore && error == null && items != null) fetch(cursor)
    }

    fun retry() = if (items == null) refresh() else fetch(cursor)

    fun update(transform: (List<T>) -> List<T>) {
        items = items?.let(transform)
    }

    private fun fetch(after: String?) {
        job?.cancel()
        val current = ++generation
        loading = true
        error = null
        job = scope.launch {
            try {
                val page = load(after)
                if (current != generation) return@launch
                val known = if (after == null) emptyList() else items.orEmpty()
                val seen = known.mapTo(HashSet(), key)
                // Pages may overlap when items were added meanwhile; duplicate keys would crash the list.
                items = known + page.items.filter { key(it) !in seen }
                cursor = page.nextCursor
                hasMore = page.nextCursor != null
            } catch (e: AccountException) {
                if (current == generation) error = e
            } finally {
                if (current == generation) {
                    loading = false
                    refreshing = false
                }
            }
        }
    }
}

/** Gives or takes back kudos at once and reverts when the server refuses. */
internal fun Paged<FeedItem>.toggleKudos(item: FeedItem, social: SocialRepository, scope: CoroutineScope, onError: (AccountException) -> Unit) {
    val given = !item.kudoed
    val id = item.activity.id
    update { list -> list.map { if (it.activity.id == id) it.withKudos(given) else it } }
    scope.launch {
        try {
            social.setKudos(id, given)
        } catch (e: AccountException) {
            update { list -> list.map { if (it.activity.id == id) it.withKudos(!given) else it } }
            onError(e)
        }
    }
}

internal fun FeedItem.withKudos(given: Boolean) =
    if (given == kudoed) this else copy(kudoed = given, kudosCount = (kudosCount + if (given) 1 else -1).coerceAtLeast(0))

/**
 * A pull-to-refresh list of [paged] below an optional [header], with load-more at the end and
 * loading, empty and error states in place of the items.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun <T> PagedList(
    paged: Paged<T>,
    key: (T) -> Any,
    emptyTitle: String,
    emptyMessage: String,
    modifier: Modifier = Modifier,
    onRefresh: () -> Unit = { paged.refresh() },
    header: (LazyListScope.() -> Unit)? = null,
    row: @Composable (T) -> Unit,
) {
    val items = paged.items
    val error = paged.error
    PullToRefreshBox(paged.refreshing, onRefresh = onRefresh, modifier = modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize()) {
            header?.invoke(this)
            // Without a header the state fills the screen; below one it follows it.
            when {
                items == null && error != null -> item {
                    ErrorState(error, paged::retry, if (header == null) Modifier.fillParentMaxSize() else Modifier.fillParentMaxWidth())
                }
                items == null -> item {
                    Box(
                        if (header == null) Modifier.fillParentMaxSize() else Modifier.fillParentMaxWidth().padding(32.dp),
                        contentAlignment = Alignment.Center,
                    ) { CircularProgressIndicator() }
                }
                items.isEmpty() -> item {
                    EmptyState(emptyTitle, emptyMessage, if (header == null) Modifier.fillParentMaxSize() else Modifier.fillParentMaxWidth())
                }
                else -> {
                    itemsIndexed(items, key = { _, it -> key(it) }) { index, it ->
                        if (index >= items.lastIndex - 2) LaunchedEffect(items.size) { paged.loadMore() }
                        row(it)
                        HorizontalDivider()
                    }
                    if (error != null) {
                        item { ErrorState(error, paged::retry, Modifier.fillParentMaxWidth()) }
                    } else if (paged.loading && !paged.refreshing) {
                        item {
                            Box(Modifier.fillParentMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun ErrorState(error: AccountException, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier.padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(error.text(), style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
        Button(onClick = onRetry) { Text(stringResource(R.string.retry)) }
    }
}

@Composable
internal fun Loading(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
}

@StringRes
private fun AccountError.messageRes(): Int = when (this) {
    AccountError.NETWORK -> R.string.error_network
    AccountError.NOT_FOUND -> R.string.error_not_found
    AccountError.SESSION_EXPIRED -> R.string.error_session_expired
    AccountError.RATE_LIMITED -> R.string.error_rate_limited
    else -> R.string.error_server
}

@Composable
internal fun AccountException.text(): String =
    message?.takeIf { error == AccountError.VALIDATION } ?: stringResource(error.messageRes())

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BackTopBar(title: String, onBack: () -> Unit) {
    TopAppBar(
        title = { Text(title) },
        navigationIcon = {
            IconButton(onClick = onBack) {
                Icon(painterResource(R.drawable.ic_arrow_back), stringResource(R.string.navigate_back))
            }
        },
    )
}

/** Loads profile photos through the cache of [SocialRepository]; one instance per screen. */
@HiltViewModel
internal class AvatarViewModel @Inject constructor(private val social: SocialRepository) : ViewModel() {
    suspend fun load(userId: String): ImageBitmap? {
        val bytes = try {
            social.avatar(userId)
        } catch (_: AccountException) {
            null // the initial stands in
        } ?: return null
        return withContext(Dispatchers.Default) { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }
    }
}

/** Decorative: always shown next to the name, which screen readers read instead. */
@Composable
internal fun Avatar(userId: String, username: String, hasPhoto: Boolean, size: Dp = 40.dp, viewModel: AvatarViewModel = hiltViewModel()) {
    val photo by produceState<ImageBitmap?>(null, userId, hasPhoto) { value = if (hasPhoto) viewModel.load(userId) else null }
    val current = photo
    if (current != null) {
        Image(current, null, Modifier.size(size).clip(CircleShape), contentScale = ContentScale.Crop)
    } else {
        Surface(Modifier.size(size), shape = CircleShape, color = MaterialTheme.colorScheme.surfaceVariant) {
            Box(contentAlignment = Alignment.Center) {
                Text(username.take(1).uppercase(), style = if (size >= 64.dp) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.titleMedium)
            }
        }
    }
}

internal val UserSummary.name get() = displayName.ifBlank { username }

@Composable
internal fun UserRow(user: UserSummary, onClick: () -> Unit, trailing: (@Composable () -> Unit)? = null) {
    ListItem(
        leadingContent = { Avatar(user.id, user.username, user.hasPhoto) },
        headlineContent = { Text(user.name) },
        supportingContent = { Text(stringResource(R.string.at_username, user.username)) },
        trailingContent = trailing,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
    )
}

/** Shown in the activity's own time zone, so a run abroad keeps its local start time. */
internal fun formatDateTime(epochMs: Long, zoneId: String): String =
    DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).format(Instant.ofEpochMilli(epochMs).atZone(zoneOf(zoneId)))

internal fun relativeTime(epochMs: Long): String =
    DateUtils.getRelativeTimeSpanString(epochMs, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()

/** Only metrics the type reports reliably and that were measured; [full] adds the detail-only ones. */
internal fun activityStats(a: ActivityDto, full: Boolean): List<Pair<Int, String>> {
    val metrics = a.type.metrics
    val average = a.distanceM?.takeIf { a.movingTimeS > 0 }?.div(a.movingTimeS)?.takeIf { it > 0 }
    return buildList {
        if (Metric.DISTANCE in metrics) a.distanceM?.let { add(R.string.stat_distance to formatDistance(it)) }
        add(R.string.stat_moving_time to formatDuration(a.movingTimeS))
        if (full && a.elapsedTimeS != a.movingTimeS) add(R.string.stat_elapsed_time to formatDuration(a.elapsedTimeS))
        if (Metric.PACE in metrics) average?.let { formatPace(it, a.type.paceDistanceM) }?.let { add(R.string.stat_avg_pace to it) }
        if (Metric.SPEED in metrics) average?.let { add(R.string.stat_avg_speed to formatSpeed(it)) }
        if (full && Metric.MAX_SPEED in metrics) a.maxSpeedMps?.let { add(R.string.stat_max_speed to formatSpeed(it)) }
        if (Metric.ELEVATION in metrics) {
            a.elevGainM?.let { add(R.string.stat_elev_gain to formatElevation(it)) }
            if (full) a.elevLossM?.let { add(R.string.stat_elev_loss to formatElevation(it)) }
        }
    }
}
