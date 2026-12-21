package app.halo.vpn.update

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.TimeUnit

class UpdatePolicyTest {
    @Test fun firstLaunchIntervalAndClockRollback() {
        val start = 100L
        val next = start + TimeUnit.HOURS.toMillis(6)
        assertTrue(checkDue(start, 0))
        assertFalse(checkDue(next - 1, start))
        assertTrue(checkDue(next, start))
        assertTrue(checkDue(start - 1, start))
    }

    @Test fun promptOnlyOncePerReadyBuildWhenEnabled() {
        assertFalse(offerReady(false, 14, 0))
        assertFalse(offerReady(true, 0, 0))
        assertFalse(offerReady(true, 14, 14))
        assertTrue(offerReady(true, 15, 14))
    }
}
