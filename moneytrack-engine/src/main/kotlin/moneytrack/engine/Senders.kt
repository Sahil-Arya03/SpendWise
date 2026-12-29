package moneytrack.engine

/** Who an SMS claims to be from. A header can be forged, so a known one is a hint and not proof. */
internal sealed interface Sender {
    data class Business(val name: String, val suffix: Char?) : Sender
    data class PhoneNumber(val digits: String) : Sender
    data class Unknown(val raw: String) : Sender
}

internal object Senders {
    const val GOOGLE_PAY = "com.google.android.apps.nbu.paisa.user"
    const val PAYTM = "net.one97.paytm"

    /** SBI senders named in published guides. Canara's is added when the user confirms it. */
    val known: Map<String, Bank> = mapOf("SBIINB" to Bank.SBI, "SBIPSG" to Bank.SBI, "SBIYNO" to Bank.SBI)

    /** Numbers that genuine SBI and Canara Bank alerts ask you to contact. */
    val officialNumbers = setOf(
        "1800111109", "1930", "1909", // SBI and national helplines
        "18001030", "18004250018", "9901771222", "7799735705", // Canara Bank
    )

    val officialSites = listOf("bank.in", "sbi.co.in", "onlinesbi.sbi", "yono.sbi", "canarabank.com", "paytm.com", "google.com", "npci.org.in")

    fun parse(raw: String): Sender {
        val s = raw.trim()
        val digits = s.filter { it.isDigit() }
        if (s.matches(Regex("\\+?[0-9 ()-]{8,}")) && digits.length >= 8) return Sender.PhoneNumber(digits.takeLast(10))
        val m = Regex("(?:[A-Za-z]{2}-)?([A-Za-z0-9]{3,11})(?:-([PSTG]))?").matchEntire(s)
            ?: return Sender.Unknown(s)
        return Sender.Business(m.groupValues[1], m.groupValues[2].firstOrNull())
    }

    fun name(raw: String): String = (parse(raw) as? Sender.Business)?.name ?: raw.trim()

    private fun fold(s: String) = s.uppercase().filter { it.isLetterOrDigit() }
        .replace('0', 'O').replace('1', 'I').replace('L', 'I').replace('5', 'S').replace('8', 'B')

    /** The genuine sender that [raw] imitates, such as SBIINB for SBI1NB, or null. */
    fun imitates(raw: String, trusted: Set<String>): String? {
        val core = raw.trim().replace(Regex("^[A-Za-z]{2}-"), "").replace(Regex("-[PSTG]$"), "")
        val real = known.keys + trusted
        if (core in real) return null
        return real.firstOrNull { fold(it) == fold(core) }
    }
}
