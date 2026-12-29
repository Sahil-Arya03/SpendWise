package moneytrack.engine

enum class Signal(val weight: Int, val message: String) {
    BLOCKED_SENDER(100, "You blocked this sender."),
    ASKS_FOR_SECRET(100, "It asks for an OTP, PIN, CVV or password."),
    PIN_TO_RECEIVE(100, "It says to approve or enter a PIN to receive money. Receiving never needs a PIN."),
    INSTALL_APP(100, "It asks you to install an app or a file."),
    LOOKALIKE_SENDER(100, "The sender name imitates a real bank sender."),
    PERSONAL_NUMBER(70, "It claims to be a bank or payment alert but came from an ordinary phone number."),
    ASKS_FOR_MONEY_BACK(60, "It asks you to send money back."),
    UNKNOWN_LINK(40, "It has a link that is not an official bank site."),
    ACT_ON_LINK(20, "It tells you to cancel, verify, submit or claim something through that link."),
    PROMO_SENDER(40, "It reports a payment but came from an advertising sender."),
    THREAT(30, "It threatens to block your account or asks for a KYC update."),
    UNKNOWN_NUMBER(30, "It asks you to contact an ordinary number that is not a known bank helpline."),
    UNKNOWN_BANK_SENDER(30, "It names your bank, but this sender has not been confirmed yet."),
    INCOMPLETE_CREDIT(30, "It reports money received without an account or reference number."),
    PRIZE(30, "It offers a prize, reward or cashback to claim."),
    URGENT(20, "It pushes you to act quickly."),
}

enum class Verdict { CLEAN, SUSPICIOUS, FRAUD }

data class FraudReport(val signals: Set<Signal>) {
    val score: Int get() = signals.sumOf { it.weight }
    val verdict: Verdict
        get() = when {
            score >= FRAUD_AT -> Verdict.FRAUD
            score >= SUSPICIOUS_AT -> Verdict.SUSPICIOUS
            else -> Verdict.CLEAN
        }
    val reasons: List<String> get() = signals.sortedByDescending { it.weight }.map { it.message }

    companion object {
        const val FRAUD_AT = 60
        const val SUSPICIOUS_AT = 30
        val CLEAN = FraudReport(emptySet())
    }
}

/**
 * Runs before anything else looks at an alert, so a fake message never reaches the reader or the
 * matcher. It judges the message, not the person or shop being paid, and it works from the text and
 * sender alone. A forged message that copies a real one perfectly will pass this check. That is why
 * money received also needs a second source.
 */
class FraudCheck(private val settings: Settings) {
    private fun rx(p: String) = Regex(p, RegexOption.IGNORE_CASE)

    private val secret = "(?:otp|one[ -]?time password|u?pin|mpin|atm pin|cvv|password|passcode)"
    private val askSecret = rx("\\b(?:share|send|tell|give|provide|reply with|submit|confirm|verify|update|enter)\\b(?: \\w+){0,4}? $secret\\b")
    private val warning = rx("(?:\\bnever|\\bnot|n't|\\bdont|\\bavoid|\\bwithout)\\b[^.!]{0,40}$")
    private val pinToReceive = rx("(?:\\bpin\\b|\\bapprove\\b|\\baccept\\b)[^.]{0,50}\\b(?:to|and) (?:receive|get|claim|collect)\\b|\\bscan\\b[^.]{0,50}\\bto receive\\b|\\b(?:to|for) (?:receiv\\w*|get|claim|collect)\\b[^.]{0,50}(?:\\bpin\\b|\\bapprove\\b|\\bscan\\b)")
    private val install = rx("\\.apk\\b|\\b(?:anydesk|teamviewer|quick ?support|rustdesk|airdroid)\\b|\\b(?:install|download)\\b[^.]{0,30}\\b(?:app|apk|file)\\b[^.]{0,40}\\b(?:kyc|verify|unblock|receive|refund|complain\\w*|support)\\b")
    private val moneyBack = rx("\\b(?:by mistake|wrongly|mistakenly|accidentally|in error)\\b[^.]*[.,]?[^.]*\\b(?:return|refund|send|pay|transfer)\\b|\\b(?:return|send|pay|transfer)\\b (?:it|this|that|the money|the amount|money|amount|(?:₹|rs\\.?|inr) ?[0-9,.]+)(?: \\w+)? back\\b|\\bkindly (?:return|refund)\\b")
    private val link = rx("(?:https?://|www\\.)[^\\s]+|\\b[a-z0-9-]+(?:\\.[a-z0-9-]+)*\\.(?:com|in|co|net|org|info|xyz|top|online|site|club|link|live|app|ly|me|cc|gl|sbi|shop|vip|icu)(?:/[^\\s]*)?\\b")
    private val threat = rx("\\b(?:account|a/c|card|yono|net ?banking|upi|sim|wallet|services?)\\b[^.]{0,50}\\b(?:block(?:ed)?|suspend(?:ed)?|deactivat\\w+|clos(?:ed|ure)|frozen|freeze|expir\\w+|restrict\\w+)\\b|\\bkyc\\b|\\b(?:update|link|verify)\\b[^.]{0,20}\\b(?:pan|aadhaar|aadhar)\\b")
    private val blockHelp = rx("\\bto block\\b|\\bblock ?(?:upi|mb|card)\\b")
    private val call = rx("\\b(?:call|contact|whatsapp|dial|ring|sms|msg|message|helpline|customer care)\\b[^0-9+]{0,40}(\\+?[0-9][0-9 -]{6,14}[0-9])")
    private val prize = rx("\\b(?:lottery|jackpot|you(?:'ve| have)? won|winner|prize|lucky draw)\\b|\\b(?:claim|redeem)\\b[^.]{0,40}\\b(?:reward\\w*|cashback|points|gift|bonus)\\b")
    private val urgent = rx("\\b(?:immediately|urgent(?:ly)?|within \\d+ ?(?:min\\w*|hours?|hrs?)|today only|expires? (?:today|tonight)|last warning|act now)\\b")
    private val actOnLink = rx("\\b(?:click|tap|cancel|submit|verify|claim|unblock|reactivate)\\b")
    private val bankish = rx("\\b(?:dear (?:customer|user|consumer)|electricity|a/c|acct?|account|bank|upi|kyc|credited|debited|sbi|yono|canara|paytm|google pay|gpay)\\b")
    private val claimsMyBank = rx("^dear (?:sbi|yono|canara)\\b|\\b(?:state bank of india|canara bank)\\b|[-–] ?(?:sbi|canara(?: bank)?)\\b\\.?")
    private val moved = rx("\\b(?:credited|debited|received|deposited)\\b")
    private val credited = rx("\\b(?:credited|received|deposited)\\b")
    private val debitedFirst = rx("\\b(?:debited|spent|paid|withdrawn)\\b")
    private val accountHint = rx("\\b(?:a/c|acct?|account|card)\\b[^0-9]{0,20}[0-9]{3,}|[x*]{1,}[0-9]{3,}")
    private val reference = rx("\\b(?:ref(?:erence)?|utr|rrn|txn|imps|neft|upi)\\b[^0-9]{0,15}[0-9]{6,}")

    fun check(alert: RawAlert): FraudReport {
        if (alert.channel == Channel.STATEMENT || alert.channel == Channel.MANUAL) return FraudReport.CLEAN
        val text = Text.clean(alert.text)
        val found = mutableSetOf<Signal>()
        val isSms = alert.channel.family == Family.BANK_SMS
        val name = Senders.name(alert.sender)
        val trusted = name in settings.trustedSenders || name in Senders.known

        if (name in settings.blockedSenders) found += Signal.BLOCKED_SENDER
        if (askSecret.findAll(text).any { !(alert.channel == Channel.PAYMENT_APP && it.value.startsWith("enter", true)) && !warning.containsMatchIn(text.substring(0, it.range.first)) }) found += Signal.ASKS_FOR_SECRET
        if (pinToReceive.findAll(text).any { !warning.containsMatchIn(text.substring(0, it.range.first)) }) found += Signal.PIN_TO_RECEIVE
        if (install.containsMatchIn(text)) found += Signal.INSTALL_APP
        if (moneyBack.containsMatchIn(text)) found += Signal.ASKS_FOR_MONEY_BACK
        if (link.findAll(text).any { !isOfficial(text, it) }) found += Signal.UNKNOWN_LINK
        // Ordinary advertising also says "click", so advertising senders are left to the filter.
        val advert = isSms && (Senders.parse(alert.sender) as? Sender.Business)?.suffix == 'P'
        if (Signal.UNKNOWN_LINK in found && !advert && actOnLink.containsMatchIn(text)) found += Signal.ACT_ON_LINK
        if (threat.containsMatchIn(text) && !blockHelp.containsMatchIn(text)) found += Signal.THREAT
        if (call.findAll(text).any { m -> !isKnownNumber(m.groupValues[1].filter { it.isDigit() }) }) found += Signal.UNKNOWN_NUMBER
        if (prize.containsMatchIn(text)) found += Signal.PRIZE
        if (urgent.containsMatchIn(text)) found += Signal.URGENT

        if (isSms) {
            if (Senders.imitates(alert.sender, settings.trustedSenders) != null) found += Signal.LOOKALIKE_SENDER
            when (val sender = Senders.parse(alert.sender)) {
                is Sender.Business -> {
                    if (sender.suffix == 'P' && moved.containsMatchIn(text) && Text.amountPaise(text) != null) found += Signal.PROMO_SENDER
                    if (!trusted && claimsMyBank.containsMatchIn(text)) found += Signal.UNKNOWN_BANK_SENDER
                }
                else -> if (!trusted && bankish.containsMatchIn(text)) found += Signal.PERSONAL_NUMBER
            }
            val firstCredit = credited.find(text)?.range?.first
            val firstDebit = debitedFirst.find(text)?.range?.first
            val saysCredit = firstCredit != null && (firstDebit == null || firstCredit < firstDebit)
            if (saysCredit && !accountHint.containsMatchIn(text) && !reference.containsMatchIn(text)) found += Signal.INCOMPLETE_CREDIT
        }
        return FraudReport(found)
    }

    /** A personal chat message should never be stored, even as "suspicious". */
    fun looksPersonal(alert: RawAlert): Boolean =
        alert.channel.family == Family.BANK_SMS &&
            Senders.parse(alert.sender) !is Sender.Business &&
            Senders.name(alert.sender) !in settings.trustedSenders &&
            !bankish.containsMatchIn(Text.clean(alert.text))

    /** Toll-free numbers are common in genuine alerts from every bank, so only ordinary numbers count. */
    private fun isKnownNumber(n: String) =
        n in Senders.officialNumbers || n in settings.trustedNumbers || n.startsWith("1800") || n.startsWith("1860")

    private fun isOfficial(text: String, m: MatchResult): Boolean {
        // "name@okaxis.com"-style UPI IDs and email addresses are not links.
        if (m.range.first > 0 && text[m.range.first - 1] == '@') return true
        val host = m.value.lowercase().removePrefix("https://").removePrefix("http://").removePrefix("www.")
            .substringBefore('/').substringBefore('?').substringAfterLast('@').substringBefore(':').trimEnd('.', ',', ')')
        return Senders.officialSites.any { host == it || host.endsWith(".$it") }
    }
}
