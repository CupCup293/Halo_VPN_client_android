package app.halo.vpn.core

enum class AppRoute(val title: String) { Vpn("VPN"), Rules("Правила"), Direct("Напрямую") }

data class AppRoutes(
    val default: AppRoute = AppRoute.Rules,
    val vpn: Set<String> = emptySet(),
    val rules: Set<String> = emptySet(),
    val direct: Set<String> = emptySet(),
) {
    fun route(pkg: String) = when (pkg) {
        in vpn -> AppRoute.Vpn
        in direct -> AppRoute.Direct
        in rules -> AppRoute.Rules
        else -> default
    }

    fun assign(packages: Set<String>, route: AppRoute): AppRoutes {
        fun update(old: Set<String>, target: AppRoute) =
            if (route == target && route != default) old + packages else old - packages
        return copy(vpn = update(vpn, AppRoute.Vpn), rules = update(rules, AppRoute.Rules),
            direct = update(direct, AppRoute.Direct))
    }

    fun allowed(blocked: Set<String>) = rules + vpn + blocked
    fun excluded(blocked: Set<String>) = direct - blocked

    companion object {
        // Old allowlisted apps used the global rules, not a forced VPN route.
        fun legacy(selected: Boolean, allowed: Set<String>, excluded: Set<String>) =
            if (selected) AppRoutes(default = AppRoute.Direct, rules = allowed)
            else AppRoutes(direct = excluded)
    }
}
