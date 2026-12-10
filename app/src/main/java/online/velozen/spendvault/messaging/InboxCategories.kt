package online.velozen.spendvault.messaging

import online.velozen.spendvault.inbox.InboxCategory

/** Maps the classifier's [InboxCategory] to the stored [MessageCategory] strings and back. */
object InboxCategories {

    fun toStored(category: InboxCategory): String = when (category) {
        InboxCategory.PERSONAL -> MessageCategory.PERSONAL
        InboxCategory.TRANSACTION -> MessageCategory.TRANSACTIONS
        InboxCategory.OTP -> MessageCategory.OTP
        InboxCategory.OFFER -> MessageCategory.OFFERS
        InboxCategory.BILL_UPDATE -> MessageCategory.BILLS
        InboxCategory.SPAM -> MessageCategory.SPAM
    }

    fun fromStored(category: String?): InboxCategory? = when (category) {
        MessageCategory.PERSONAL -> InboxCategory.PERSONAL
        MessageCategory.TRANSACTIONS -> InboxCategory.TRANSACTION
        MessageCategory.OTP -> InboxCategory.OTP
        MessageCategory.OFFERS -> InboxCategory.OFFER
        MessageCategory.BILLS -> InboxCategory.BILL_UPDATE
        MessageCategory.SPAM -> InboxCategory.SPAM
        else -> null
    }

    /** Human label of a stored category (tabs, "Move to…" sheet). */
    fun label(category: String?): String = when (category) {
        MessageCategory.PERSONAL -> "Personal"
        MessageCategory.TRANSACTIONS -> "Transactions"
        MessageCategory.OTP -> "OTP"
        MessageCategory.OFFERS -> "Offers"
        MessageCategory.BILLS -> "Bills & Updates"
        MessageCategory.SPAM -> "Spam"
        else -> "Uncategorised"
    }
}
