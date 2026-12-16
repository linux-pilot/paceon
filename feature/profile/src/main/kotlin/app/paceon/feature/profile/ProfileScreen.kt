package app.paceon.feature.profile

import android.net.Uri
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.SavedStateHandleSaveableApi
import androidx.lifecycle.viewmodel.compose.saveable
import app.paceon.core.data.AccountException
import app.paceon.core.data.AccountRepository
import app.paceon.core.data.MAX_BIO_LENGTH
import app.paceon.core.data.MAX_DISPLAY_NAME_LENGTH
import app.paceon.core.data.SocialRepository
import app.paceon.core.data.SyncManager
import app.paceon.core.data.SyncStatus
import app.paceon.core.data.USERNAME_REGEX
import app.paceon.core.designsystem.Avatar
import app.paceon.core.designsystem.BackTopBar
import app.paceon.core.designsystem.ErrorState
import app.paceon.core.designsystem.Loading
import app.paceon.core.designsystem.NoticeEffect
import app.paceon.core.designsystem.CardSection
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import app.paceon.core.designsystem.PaceonCard
import app.paceon.core.designsystem.AccentButton
import app.paceon.core.designsystem.decodePhoto
import app.paceon.core.network.MeDto
import app.paceon.core.network.PublicUser
import app.paceon.core.network.UpdateMeRequest
import app.paceon.core.network.name
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.launch
import java.io.IOException
import java.time.LocalDate
import javax.inject.Inject
import app.paceon.core.data.R as DataR
import app.paceon.core.designsystem.R as DesignR

private const val USERNAME_KEY = "username"

@OptIn(SavedStateHandleSaveableApi::class)
@HiltViewModel
internal class ProfileViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val account: AccountRepository,
    private val syncManager: SyncManager,
    private val social: SocialRepository,
) : ViewModel() {
    val session = account.session
    val syncStatus = syncManager.status

    var me by mutableStateOf<MeDto?>(null)
        private set
    var loadError by mutableStateOf<AccountException?>(null)
        private set
    var photo by mutableStateOf<ImageBitmap?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var notice by mutableStateOf<Notice?>(null)
        private set

    /** A failed account deletion (e.g. wrong password), shown in the still-open dialog. */
    var deleteError by mutableStateOf<AccountException?>(null)
        private set

    /** The own profile as others see it, for follower counts; null until loaded. */
    var publicProfile by mutableStateOf<PublicUser?>(null)
        private set

    /** True when the edits below came back after process death: the first load must not overwrite them. */
    private var editsRestored = savedStateHandle.contains(USERNAME_KEY)

    // Edited profile text; filled from [me], kept in saved state so typed text survives process death.
    var username by savedStateHandle.saveable(USERNAME_KEY) { mutableStateOf("") }
    var displayName by savedStateHandle.saveable("displayName") { mutableStateOf("") }
    var bio by savedStateHandle.saveable("bio") { mutableStateOf("") }

    val hasChanges get() = me?.let { it.username != username || it.displayName != displayName || it.bio != bio } == true
    val canSave get() = hasChanges && USERNAME_REGEX.matches(username) &&
        displayName.length <= MAX_DISPLAY_NAME_LENGTH && bio.length <= MAX_BIO_LENGTH

    init {
        load()
    }

    fun load() {
        loadError = null
        viewModelScope.launch {
            try {
                show(account.me())
                loadPhoto()
            } catch (e: AccountException) {
                loadError = e
            }
        }
    }

    /** Also on every return to the screen: answering follow requests changes the counts. */
    fun loadCounts() {
        val userId = session.value?.userId ?: return
        viewModelScope.launch {
            try {
                publicProfile = social.user(userId)
            } catch (_: AccountException) {
                // counts are optional; the lists still open
            }
        }
    }

    fun save() = act {
        val current = me ?: return@act
        show(
            account.updateMe(
                UpdateMeRequest(
                    username = username.takeIf { it != current.username },
                    displayName = displayName.trim().takeIf { it != current.displayName },
                    bio = bio.trim().takeIf { it != current.bio },
                ),
            ),
        )
        notice = Notice(R.string.profile_saved)
    }

    fun uploadPhoto(uri: Uri) = act {
        account.uploadPhoto(uri)
        me = me?.copy(hasPhoto = true)
        loadPhoto()
    }

    fun deletePhoto() = act {
        account.deletePhoto()
        me = me?.copy(hasPhoto = false)
        photo = null
    }

    fun syncNow() = syncManager.requestSync()

    fun export(uri: Uri) = act {
        notice = try {
            account.export(uri)
            Notice(R.string.data_export_done)
        } catch (e: Exception) {
            if (e !is IOException && e !is SecurityException) throw e
            Notice(DesignR.string.export_failed)
        }
    }

    /** The screen leaves once the session is gone. */
    fun signOut() = act { account.logout() }

    /** A failure (e.g. a wrong password) lands in [deleteError] so the dialog can stay open; on success the session ends. */
    fun deleteAccount(password: String) {
        if (busy) return
        busy = true
        deleteError = null
        viewModelScope.launch {
            try {
                account.deleteAccount(password)
            } catch (e: AccountException) {
                deleteError = e
            } finally {
                busy = false
            }
        }
    }

    fun clearDeleteError() {
        deleteError = null
    }

    fun noticeShown() {
        notice = null
    }

    private fun show(loaded: MeDto) {
        me = loaded
        if (editsRestored) {
            editsRestored = false
            return
        }
        username = loaded.username
        displayName = loaded.displayName
        bio = loaded.bio
    }

    private suspend fun loadPhoto() {
        val bytes = me?.takeIf { it.hasPhoto }?.let { social.avatar(it.id) }
        photo = bytes?.let { decodePhoto(it) }
    }

    private fun act(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        viewModelScope.launch {
            try {
                block()
            } catch (e: AccountException) {
                notice = Notice(error = e)
            } finally {
                busy = false
            }
        }
    }
}

@Composable
internal fun ProfileScreen(
    onBack: () -> Unit,
    onPrivacy: () -> Unit,
    onSignedOut: () -> Unit,
    onOpenFollowers: (userId: String) -> Unit,
    onOpenFollowing: (userId: String) -> Unit,
    onOpenFollowRequests: () -> Unit,
    viewModel: ProfileViewModel = hiltViewModel(),
) {
    val session by viewModel.session.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    // Saved: a plain remember resets while Privacy or a list covers this screen, missing a sign-out meanwhile.
    var wasSignedIn by rememberSaveable { mutableStateOf(false) }
    // The server may end the session (revoked elsewhere, password reset): leave the screen.
    LaunchedEffect(session) {
        if (session != null) wasSignedIn = true else if (wasSignedIn) onSignedOut()
    }
    NoticeEffect(viewModel.notice?.text(), snackbar, viewModel::noticeShown)
    LifecycleResumeEffect(Unit) {
        viewModel.loadCounts()
        onPauseOrDispose {}
    }

    Scaffold(
        topBar = { BackTopBar(stringResource(R.string.profile_title), onBack) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        val me = viewModel.me
        val loadError = viewModel.loadError
        when {
            loadError != null -> ErrorState(loadError.describe(LocalContext.current), viewModel::load, Modifier.padding(padding).fillMaxSize())
            me == null -> Loading(Modifier.padding(padding))
            else -> Column(
                Modifier.padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ProfileHeader(viewModel, me)
                val counts = viewModel.publicProfile
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CountCard(
                        counts?.followerCount,
                        counts?.followerCount?.let { pluralStringResource(DesignR.plurals.follower_count, it, it) } ?: stringResource(R.string.followers),
                        stringResource(R.string.followers),
                        { onOpenFollowers(me.id) },
                        Modifier.weight(1f),
                    )
                    CountCard(
                        counts?.followingCount,
                        counts?.followingCount?.let { stringResource(DesignR.string.following_count, it) } ?: stringResource(DesignR.string.following),
                        stringResource(DesignR.string.following),
                        { onOpenFollowing(me.id) },
                        Modifier.weight(1f),
                    )
                }
                PaceonCard(Modifier.fillMaxWidth(), onClick = onOpenFollowRequests, shape = RoundedCornerShape(28.dp)) {
                    Text(stringResource(R.string.follow_requests), style = MaterialTheme.typography.titleMedium)
                }
                ProfileFields(viewModel)
                CardSection(stringResource(R.string.privacy_section)) {
                    Text(stringResource(R.string.privacy_summary), style = MaterialTheme.typography.bodyMedium)
                    OutlinedButton(onClick = onPrivacy) { Text(stringResource(R.string.privacy_open)) }
                }
                val status by viewModel.syncStatus.collectAsStateWithLifecycle()
                SyncSection(status, viewModel::syncNow)
                DataSection(viewModel)
            }
        }
    }
}

@Composable
private fun ProfileHeader(viewModel: ProfileViewModel, me: MeDto) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let(viewModel::uploadPhoto)
    }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Avatar(viewModel.photo, me.username, 112.dp, contentDescription = stringResource(R.string.profile_photo))
        Text(me.name, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
        Text(me.email, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row {
            TextButton(
                onClick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                enabled = !viewModel.busy,
            ) { Text(stringResource(R.string.change_photo)) }
            if (me.hasPhoto) {
                TextButton(onClick = viewModel::deletePhoto, enabled = !viewModel.busy) { Text(stringResource(R.string.remove_photo)) }
            }
        }
    }
}

/** A follower or following count; opens the list. [label] is the whole phrase for screen readers. */
@Composable
private fun CountCard(count: Int?, label: String, caption: String, onClick: () -> Unit, modifier: Modifier) {
    PaceonCard(
        modifier.semantics(mergeDescendants = true) { contentDescription = label },
        onClick = onClick,
        shape = RoundedCornerShape(24.dp),
    ) {
        if (count != null) Text(count.toString(), style = MaterialTheme.typography.headlineLarge)
        Text(caption, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ProfileFields(viewModel: ProfileViewModel) {
    CardSection(stringResource(R.string.profile_section)) {
        val usernameValid = USERNAME_REGEX.matches(viewModel.username)
        OutlinedTextField(
            value = viewModel.username,
            onValueChange = { viewModel.username = it },
            label = { Text(stringResource(DesignR.string.username)) },
            isError = !usernameValid,
            supportingText = { Text(stringResource(DataR.string.username_rule)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Next, autoCorrectEnabled = false),
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = viewModel.displayName,
            onValueChange = { viewModel.displayName = it },
            label = { Text(stringResource(R.string.display_name)) },
            isError = viewModel.displayName.length > MAX_DISPLAY_NAME_LENGTH,
            supportingText = { Text("${viewModel.displayName.length} / $MAX_DISPLAY_NAME_LENGTH") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = viewModel.bio,
            onValueChange = { viewModel.bio = it },
            label = { Text(stringResource(R.string.bio)) },
            isError = viewModel.bio.length > MAX_BIO_LENGTH,
            supportingText = { Text("${viewModel.bio.length} / $MAX_BIO_LENGTH") },
            minLines = 3,
            modifier = Modifier.fillMaxWidth(),
        )
        AccentButton(stringResource(DesignR.string.save), viewModel::save, enabled = viewModel.canSave && !viewModel.busy, height = 48.dp)
    }
}

@Composable
private fun SyncSection(status: SyncStatus, onSyncNow: () -> Unit) {
    val context = LocalContext.current
    CardSection(stringResource(R.string.sync_section)) {
        val lastSuccessAt = status.lastSuccessAt
        val text = when {
            status.running -> stringResource(R.string.sync_running)
            lastSuccessAt != null -> stringResource(
                R.string.sync_last_success,
                DateUtils.formatDateTime(context, lastSuccessAt, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME),
            )
            else -> stringResource(R.string.sync_never)
        }
        Text(text, style = MaterialTheme.typography.bodyMedium)
        status.lastError?.let {
            Text(stringResource(R.string.sync_last_error, it), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        }
        OutlinedButton(onClick = onSyncNow, enabled = !status.running) { Text(stringResource(R.string.sync_now)) }
    }
}

@Composable
private fun DataSection(viewModel: ProfileViewModel) {
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        uri?.let(viewModel::export)
    }
    CardSection(stringResource(DesignR.string.account_section)) {
        Text(stringResource(R.string.export_hint), style = MaterialTheme.typography.bodyMedium)
        OutlinedButton(onClick = { exporter.launch("paceon-export-${LocalDate.now()}.zip") }, enabled = !viewModel.busy) {
            Text(stringResource(R.string.export_data))
        }
        Text(stringResource(R.string.sign_out_hint), style = MaterialTheme.typography.bodyMedium)
        OutlinedButton(onClick = viewModel::signOut, enabled = !viewModel.busy) { Text(stringResource(R.string.sign_out)) }
        TextButton(
            onClick = { confirmDelete = true },
            enabled = !viewModel.busy,
            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
        ) { Text(stringResource(R.string.delete_account)) }
    }
    if (confirmDelete) {
        DeleteAccountDialog(viewModel, onDismiss = { confirmDelete = false })
    }
}

@Composable
private fun DeleteAccountDialog(viewModel: ProfileViewModel, onDismiss: () -> Unit) {
    var password by remember { mutableStateOf("") } // never in saved state
    val error = viewModel.deleteError
    AlertDialog(
        onDismissRequest = {
            if (!viewModel.busy) {
                viewModel.clearDeleteError()
                onDismiss()
            }
        },
        title = { Text(stringResource(R.string.delete_account_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.delete_account_warning))
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it; viewModel.clearDeleteError() },
                    label = { Text(stringResource(DesignR.string.password)) },
                    isError = error != null,
                    supportingText = error?.let { { Text(it.describe(LocalContext.current)) } },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { viewModel.deleteAccount(password) },
                enabled = password.isNotEmpty() && !viewModel.busy,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) { Text(stringResource(R.string.delete_account_confirm)) }
        },
        dismissButton = {
            TextButton(onClick = { viewModel.clearDeleteError(); onDismiss() }, enabled = !viewModel.busy) { Text(stringResource(DesignR.string.cancel)) }
        },
    )
}
