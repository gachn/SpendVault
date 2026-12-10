package online.velozen.spendvault.data.db

import androidx.room.Embedded

/** A transaction plus its category's display fields (query projection, not a table). */
data class TxnWithCategory(
    @Embedded val txn: TransactionEntity,
    val categoryName: String?,
    val categoryIcon: String?,
    /** ARGB, as stored in `categories.color`. */
    val categoryColor: Long?,
)
