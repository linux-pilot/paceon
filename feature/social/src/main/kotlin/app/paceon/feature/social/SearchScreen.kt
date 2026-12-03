package app.paceon.feature.social

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.paceon.core.data.AccountException
import app.paceon.core.data.SocialRepository
import app.paceon.core.designsystem.BackTopBar
import app.paceon.core.designsystem.EmptyState
import app.paceon.core.designsystem.ErrorState
import app.paceon.core.network.UserSummary
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import javax.inject.Inject

private const val SEARCH_DEBOUNCE_MS = 300L

/** The server takes 2–30 characters after trimming. */
internal fun searchTerm(input: String): String? = input.trim().take(30).takeIf { it.length >= 2 }

@OptIn(FlowPreview::class)
@HiltViewModel
internal class SearchViewModel @Inject constructor(private val social: SocialRepository) : ViewModel() {
    var query by mutableStateOf("")
        private set

    /** Null until a term of at least two characters was searched. */
    var results by mutableStateOf<List<UserSummary>?>(null)
        private set
    var loading by mutableStateOf(false)
        private set
    var error by mutableStateOf<AccountException?>(null)
        private set
    private val terms = MutableStateFlow<String?>(null)

    init {
        viewModelScope.launch {
            terms.debounce(SEARCH_DEBOUNCE_MS).distinctUntilChanged().collectLatest(::search)
        }
    }

    fun onQueryChange(value: String) {
        query = value
        terms.value = searchTerm(value)
    }

    fun retry() {
        viewModelScope.launch { search(terms.value) }
    }

    private suspend fun search(term: String?) {
        error = null
        if (term == null) {
            results = null
            return
        }
        loading = true
        try {
            results = social.search(term)
        } catch (e: AccountException) {
            error = e
        } finally {
            loading = false
        }
    }
}

@Composable
internal fun SearchScreen(onBack: () -> Unit, onOpenUser: (String) -> Unit, viewModel: SearchViewModel = hiltViewModel()) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Scaffold(topBar = { BackTopBar(stringResource(R.string.search_title), onBack) }) { padding ->
        Column(Modifier.padding(padding)) {
            OutlinedTextField(
                value = viewModel.query,
                onValueChange = viewModel::onQueryChange,
                placeholder = { Text(stringResource(R.string.search_hint)) },
                leadingIcon = { Icon(painterResource(R.drawable.ic_search), null) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search, autoCorrectEnabled = false),
                modifier = Modifier.fillMaxWidth().padding(16.dp).focusRequester(focus),
            )
            if (viewModel.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            val results = viewModel.results
            val error = viewModel.error
            when {
                error != null -> ErrorState(error.text(), viewModel::retry, Modifier.fillMaxWidth())
                results == null -> Unit
                results.isEmpty() -> EmptyState(stringResource(R.string.search_empty_title), stringResource(R.string.search_empty_message))
                else -> LazyColumn {
                    items(results, key = { it.id }) { user ->
                        UserRow(user, onClick = { onOpenUser(user.id) })
                        HorizontalDivider()
                    }
                }
            }
        }
    }
}
