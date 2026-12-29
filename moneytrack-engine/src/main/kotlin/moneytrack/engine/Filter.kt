package moneytrack.engine

/** Decides whether a message that passed the fraud check reports a payment that really happened. */
internal object Filter {
    private fun rx(p: String) = Regex(p, RegexOption.IGNORE_CASE)

    private val otp = rx("\\b(?:otp|one[ -]?time password|verification code)\\b[^.]{0,40}\\b(?:is|:)\\s*[0-9]{4,8}\\b|\\b[0-9]{4,8}\\b is (?:your|the) [^.]{0,30}\\b(?:otp|one[ -]?time password|code)\\b")
    private val failed = rx("\\b(?:failed|declined|unsuccessful|not (?:been )?(?:processed|completed|successful)|could not be|cancelled|insufficient (?:funds|balance))\\b")
    private val reversed = rx("\\b(?:reversed|reversal|refund(?:ed)?|credited back)\\b")
    private val request = rx("\\b(?:has requested|is requesting|requested (?:₹|rs|inr|money|payment)|requests? (?:₹|rs|inr|money)|payment request|collect request|request(?:ed)? from)\\b")
    private val reminder = rx("\\b(?:is due|due (?:on|date|by)|will be (?:debited|deducted|charged)|to be debited|upcoming|scheduled|minimum (?:amount )?due|min\\.? due|autopay (?:is )?set|mandate (?:is |has been )?(?:created|registered|set))\\b")
    private val offer = rx("\\b(?:offer|cashback|coupon|voucher|discount|loan|pre-?approved|win|won|earn|flat \\d+|up ?to (?:₹|rs))\\b")
    val action = rx("\\b(?:debited|credited|paid|sent|spent|received|withdrawn|deposited|transferred|purchase of|payment of|reversed|refunded|trf|deducted|payment (?:is )?(?:successful|done|complete\\w*))\\b")

    /** Null when the text reports a completed payment. */
    fun reasonToDrop(alert: RawAlert, text: String): DropReason? {
        val hasAmount = Text.amountPaise(text) != null
        val hasAction = action.containsMatchIn(text)
        val personal = alert.channel.family == Family.BANK_SMS && Senders.parse(alert.sender) !is Sender.Business
        return when {
            personal -> DropReason.PERSONAL
            otp.containsMatchIn(text) -> DropReason.OTP
            request.containsMatchIn(text) -> DropReason.PAYMENT_REQUEST
            failed.containsMatchIn(text) && !reversed.containsMatchIn(text) -> DropReason.FAILED
            reminder.containsMatchIn(text) -> DropReason.REMINDER
            offer.containsMatchIn(text) && !completed.containsMatchIn(text) -> DropReason.OFFER
            !hasAction && !hasAmount -> DropReason.NOT_A_PAYMENT
            !hasAction -> DropReason.NOT_A_PAYMENT
            else -> null
        }
    }

    /** Wording that only a finished payment uses, so a shop called "Loan Point" is not an offer. */
    private val completed = rx("\\b(?:debited|credited|spent|withdrawn|you paid|paid to|sent to|paid you|sent you|received from|payment (?:of|to)\\b.*\\bsuccessful)\\b|(?:₹|\\brs\\.? ?|\\binr ?)[0-9,.]+ (?:paid|sent|received)")
}
