package io.github.notifytv.security

import io.github.notifytv.FakePresenter
import io.github.notifytv.FakeRegistry
import io.github.notifytv.security.PairingManager.ConfirmResult
import io.github.notifytv.security.PairingManager.StartResult
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PairingManagerTest {
    private val presenter = FakePresenter()
    private val registry = FakeRegistry()
    private var allowed = true

    private fun TestScope.manager() = PairingManager(
        scope = backgroundScope,
        presenter = presenter,
        clients = registry,
        isPairingAllowed = { allowed },
        clock = { currentTime },
    )

    private fun started(r: StartResult) = r as StartResult.Started

    @Test
    fun `successful pairing returns token and stores only its hash`() = runTest {
        val m = manager()
        val s = started(m.start("Home Assistant"))
        assertEquals(120, s.expiresInSeconds)
        val prompt = presenter.prompts.single()
        assertEquals(s.requestId, prompt.requestId)
        assertEquals("Home Assistant", prompt.clientName)
        assertTrue(prompt.pin.matches(Regex("\\d{6}")))

        val ok = m.confirm(s.requestId, prompt.pin) as ConfirmResult.Success
        assertTrue(ok.token.startsWith("ntv_"))
        assertEquals(PairingManager.hashToken(ok.token), registry.clients.single().tokenHash)
        assertTrue(registry.clients.single().tokenHash.matches(Regex("[0-9a-f]{64}")))
        assertEquals(listOf(s.requestId), presenter.hiddenPrompts)
        // request is consumed
        assertEquals(ConfirmResult.UnknownRequest, m.confirm(s.requestId, prompt.pin))
    }

    @Test
    fun `wrong pin counts down then locks out`() = runTest {
        val m = manager()
        val s = started(m.start("x"))
        val pin = presenter.prompts.single().pin
        val wrong = if (pin == "000000") "000001" else "000000"
        for (left in 4 downTo 0) {
            assertEquals(ConfirmResult.WrongPin(left), m.confirm(s.requestId, wrong))
        }
        assertEquals(ConfirmResult.UnknownRequest, m.confirm(s.requestId, pin))
        assertEquals(listOf(s.requestId), presenter.hiddenPrompts)
        assertTrue(registry.clients.isEmpty())
    }

    @Test
    fun `request expires after 120 seconds`() = runTest {
        val m = manager()
        val s = started(m.start("x"))
        val pin = presenter.prompts.single().pin
        advanceTimeBy(119_000)
        assertTrue(presenter.hiddenPrompts.isEmpty())
        advanceTimeBy(1_001)
        assertEquals(listOf(s.requestId), presenter.hiddenPrompts)
        assertEquals(ConfirmResult.UnknownRequest, m.confirm(s.requestId, pin))
    }

    @Test
    fun `new request replaces the pending one`() = runTest {
        val m = manager()
        val first = started(m.start("a"))
        val second = started(m.start("b"))
        assertEquals(listOf(first.requestId), presenter.hiddenPrompts)
        assertEquals(ConfirmResult.UnknownRequest, m.confirm(first.requestId, presenter.prompts[0].pin))
        assertTrue(m.confirm(second.requestId, presenter.prompts[1].pin) is ConfirmResult.Success)
        assertEquals("b", registry.clients.single().name)
    }

    @Test
    fun `at most five requests per minute`() = runTest {
        val m = manager()
        repeat(5) { started(m.start("x")) }
        assertEquals(StartResult.RateLimited, m.start("x"))
        advanceTimeBy(60_001)
        started(m.start("x"))
    }

    @Test
    fun `pairing disabled`() = runTest {
        val m = manager()
        allowed = false
        assertEquals(StartResult.Disabled, m.start("x"))
        assertTrue(presenter.prompts.isEmpty())
    }

    @Test
    fun `authenticate accepts valid token, rejects unknown and revoked, throttles touch`() = runTest {
        val m = manager()
        val s = started(m.start("HA"))
        val token = (m.confirm(s.requestId, presenter.prompts.single().pin) as ConfirmResult.Success).token

        assertNotNull(m.authenticate(token))
        assertNotNull(m.authenticate(token))
        assertEquals(1, registry.touches.size)
        advanceTimeBy(61_000)
        assertNotNull(m.authenticate(token))
        assertEquals(2, registry.touches.size)

        assertNull(m.authenticate("ntv_bogus"))
        registry.revokeAll()
        assertNull(m.authenticate(token))
    }
}
