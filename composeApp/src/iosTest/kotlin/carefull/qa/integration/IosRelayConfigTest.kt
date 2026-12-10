package carefull.qa.integration

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** Review F2: the relay config needs only the URL; the install token is optional once a session exists. */
class IosRelayConfigTest {
    @Test
    fun onlyTheRelayUrlIsRequired() {
        val noInstallToken = assertNotNull(IosQaPlatform.relayConfig("https://relay.test", null, { "session-tok" }, {}))
        assertEquals("Bearer session-tok", noInstallToken.authorization())
        val blankInstallToken = assertNotNull(IosQaPlatform.relayConfig("https://relay.test", " ", { "session-tok" }, {}))
        assertEquals("Bearer session-tok", blankInstallToken.authorization())

        val neither = assertNotNull(IosQaPlatform.relayConfig("https://relay.test", null, { null }, {}))
        assertNull(neither.authorization(), "no token at all: config exists but no request is made")

        assertEquals("Bearer install", IosQaPlatform.relayConfig("https://relay.test", "install", { null }, {})?.authorization())
        assertNull(IosQaPlatform.relayConfig(null, "install", { "s" }, {}))
        assertNull(IosQaPlatform.relayConfig("", "install", { "s" }, {}))
        assertNull(IosQaPlatform.relayConfig("http://relay.test", "install", { "s" }, {}), "not HTTPS")
    }
}
