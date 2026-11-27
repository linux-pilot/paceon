package app.paceon.feature.social

import app.paceon.core.data.AccountError
import app.paceon.core.data.AccountException
import app.paceon.core.network.Page
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Test

class PagedTest {
    @Test fun retryAfterFailedRefreshReloadsFirstPage() {
        val requests = mutableListOf<String?>()
        var fail = false
        // Unconfined runs each load synchronously: the fake never suspends.
        val paged = Paged(CoroutineScope(Dispatchers.Unconfined), key = { it }) { cursor ->
            requests += cursor
            if (fail) throw AccountException(AccountError.NETWORK)
            Page(listOf("a", "b"), nextCursor = "c1")
        }
        paged.refresh()
        fail = true
        paged.refresh()
        fail = false
        paged.retry()

        assertEquals(listOf(null, null, null), requests)
        assertEquals(listOf("a", "b"), paged.items)
    }
}
