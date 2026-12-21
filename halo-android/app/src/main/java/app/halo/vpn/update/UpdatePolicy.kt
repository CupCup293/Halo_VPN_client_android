package app.halo.vpn.update

import java.util.concurrent.TimeUnit

internal const val CHECK_HOURS = 6L

internal fun checkDue(now: Long, checked: Long): Boolean =
    checked <= 0L || now < checked || now - checked >= TimeUnit.HOURS.toMillis(CHECK_HOURS)

internal fun offerReady(automatic: Boolean, code: Long, shown: Long): Boolean =
    automatic && code > 0L && code != shown
