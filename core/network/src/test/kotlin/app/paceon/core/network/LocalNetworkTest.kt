package app.paceon.core.network

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalNetworkTest {
    @Test
    fun privateLinkLocalAndMdnsHostsNeedThePermission_publicOnesDoNot() {
        listOf("10.0.2.2", "192.168.1.10", "172.20.0.5", "169.254.3.4", "fd12:3456::1", "fe80::1", "nas.local").forEach {
            assertTrue(it, isLocalNetworkHost(it))
        }
        // Loopback stays on the device; 172.32.x is outside 172.16/12.
        listOf("8.8.8.8", "127.0.0.1", "172.32.0.1", "2001:db8::1").forEach { assertFalse(it, isLocalNetworkHost(it)) }
    }
}
