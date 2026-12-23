package com.gtrack.obd

/**
 * Priorité de polling d'un PID, choisie pour protéger le bus CAN et limiter les
 * changements de header (`ATSH`).
 *
 * - [ONCE]   : interrogé une seule fois au démarrage (identification, VIN, PIDs supportés).
 * - [FAST]   : chaque cycle — capteurs dynamiques (régime, vitesse, papillon, rapport…).
 * - [MEDIUM] : tous les 3 cycles — températures, pressions, batterie, carburant.
 * - [SLOW]   : tous les 10 cycles — pneus (12 PIDs sur le header 745), cata, EGT.
 *
 * Un cycle cible ~1 s sur Android Auto : FAST ≈ 1 Hz, MEDIUM ≈ 0,33 Hz, SLOW ≈ 0,1 Hz.
 */
enum class ObdPollTier(
    val everyNCycles: Int,
    val label: String
) {
    ONCE(0, "startup"),
    FAST(1, "1 Hz"),
    MEDIUM(3, "1/3 Hz"),
    SLOW(10, "1/10 Hz");

    /** [cycleIndex] commence à 1. */
    fun isDue(cycleIndex: Int, firstCycle: Boolean): Boolean = when (this) {
        ONCE -> firstCycle
        else -> (cycleIndex - 1) % everyNCycles == 0
    }

    companion object {
        /** Les tiers exécutés à chaque session (ONCE est géré à part). */
        val RECURRING: List<ObdPollTier> = listOf(FAST, MEDIUM, SLOW)

        /** Ordre d'exécution dans un cycle (du plus dynamique au plus lent). */
        val EXECUTION_ORDER: List<ObdPollTier> = listOf(ONCE, FAST, MEDIUM, SLOW)
    }
}
