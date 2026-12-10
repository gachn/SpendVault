package online.velozen.spendvault.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import online.velozen.spendvault.data.crypto.DatabaseKeyManager
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

/**
 * The encrypted on-device database. Opened through SQLCipher with a Keystore-backed
 * passphrase (see [DatabaseKeyManager]); data is AES-256 encrypted at rest.
 */
@Database(
    entities = [
        RawSmsEntity::class,
        TransactionEntity::class,
        SmsPatternEntity::class,
        CategoryEntity::class,
        CategoryRuleEntity::class,
        MerchantAliasEntity::class,
        BudgetEntity::class,
        BillEntity::class,
        CardBillEntity::class,
        TransactionSplitEntity::class,
        SavingsGoalEntity::class,
        SenderClassificationEntity::class,
        PromotionalExclusionEntity::class,
        BalanceSnapshotEntity::class,
        MessageEntity::class,
        ConversationEntity::class,
        MessageFtsEntity::class,
        OtpEntity::class,
    ],
    version = 25,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun rawSmsDao(): RawSmsDao
    abstract fun transactionDao(): TransactionDao
    abstract fun patternDao(): PatternDao
    abstract fun categoryDao(): CategoryDao
    abstract fun merchantDao(): MerchantDao
    abstract fun balanceSnapshotDao(): BalanceSnapshotDao
    abstract fun budgetDao(): BudgetDao
    abstract fun billDao(): BillDao
    abstract fun cardBillDao(): CardBillDao
    abstract fun transactionSplitDao(): TransactionSplitDao
    abstract fun savingsGoalDao(): SavingsGoalDao
    abstract fun senderClassificationDao(): SenderClassificationDao
    abstract fun promotionalExclusionDao(): PromotionalExclusionDao
    abstract fun messageDao(): MessageDao
    abstract fun conversationDao(): ConversationDao
    abstract fun otpDao(): OtpDao

    companion object {
        private const val DB_NAME = "spendlens.db"

        /** v1 → v2: add the excludedFromExpense flag (self-transfers, salary, user-excluded). */
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE transactions ADD COLUMN excludedFromExpense INTEGER NOT NULL DEFAULT 0",
                )
            }
        }

        /** v2 → v3: add the merchant-alias cache table. */
        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS merchant_aliases (" +
                        "rawKey TEXT NOT NULL PRIMARY KEY, displayName TEXT NOT NULL, source TEXT NOT NULL)",
                )
            }
        }

        /** v3 → v4: add amountBaseMinor; backfill existing rows assuming they were INR. */
        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE transactions ADD COLUMN amountBaseMinor INTEGER NOT NULL DEFAULT 0")
                db.execSQL("UPDATE transactions SET amountBaseMinor = amountMinor")
            }
        }

        /**
         * v4 → v5: transaction note/tags/receipt columns, plus the budgets and recurring-bills
         * tables. All additive — existing rows keep their data.
         */
        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE transactions ADD COLUMN note TEXT")
                db.execSQL("ALTER TABLE transactions ADD COLUMN tags TEXT")
                db.execSQL("ALTER TABLE transactions ADD COLUMN receiptUri TEXT")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS budgets (" +
                        "categoryId INTEGER NOT NULL PRIMARY KEY, monthlyLimitMinor INTEGER NOT NULL)",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS bills (" +
                        "id INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT, counterparty TEXT NOT NULL, " +
                        "typicalAmountMinor INTEGER NOT NULL, dayOfMonth INTEGER NOT NULL, " +
                        "categoryId INTEGER, lastPaidAt INTEGER NOT NULL, reminderEnabled INTEGER NOT NULL)",
                )
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_bills_counterparty ON bills(counterparty)")
            }
        }

        /** v5 → v6: add the card_bills table (latest credit-card statement per card). Additive. */
        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS card_bills (" +
                        "cardKey TEXT NOT NULL PRIMARY KEY, totalDueMinor INTEGER NOT NULL, " +
                        "minDueMinor INTEGER, currency TEXT NOT NULL, dueDate INTEGER, " +
                        "statementAt INTEGER NOT NULL, rawSmsId INTEGER NOT NULL, updatedAt INTEGER NOT NULL)",
                )
            }
        }

        /** v6 → v7: remember user tags per merchant so future parsed transactions inherit them. */
        private val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE merchant_aliases ADD COLUMN tags TEXT")
            }
        }

        /**
         * v7 → v8: make transactions.rawSmsId nullable so manually-entered rows can have no
         * backing SMS. SQLite cannot drop a NOT NULL constraint via ALTER, so this is an explicit
         * table rebuild: create the new table with rawSmsId nullable, copy every row, drop the old
         * table, rename, and recreate the four indices. The statements live in [MIGRATION_7_8_SQL]
         * so the migration test can replay the identical SQL.
         */
        internal val MIGRATION_7_8_SQL: List<String> = listOf(
            "CREATE TABLE transactions_new (" +
                "id INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT, " +
                "rawSmsId INTEGER, " +
                "amountMinor INTEGER NOT NULL, " +
                "currency TEXT NOT NULL, " +
                "amountBaseMinor INTEGER NOT NULL DEFAULT 0, " +
                "direction TEXT NOT NULL, " +
                "accountKey TEXT NOT NULL, " +
                "counterparty TEXT NOT NULL, " +
                "balanceMinor INTEGER, " +
                "referenceId TEXT, " +
                "occurredAt INTEGER NOT NULL, " +
                "channel TEXT NOT NULL, " +
                "categoryId INTEGER, " +
                "dupGroupId TEXT, " +
                "isDuplicate INTEGER NOT NULL DEFAULT 0, " +
                "userVerified INTEGER NOT NULL DEFAULT 0, " +
                "excludedFromExpense INTEGER NOT NULL DEFAULT 0, " +
                "note TEXT, " +
                "tags TEXT, " +
                "receiptUri TEXT)",
            "INSERT INTO transactions_new (" +
                "id, rawSmsId, amountMinor, currency, amountBaseMinor, direction, accountKey, " +
                "counterparty, balanceMinor, referenceId, occurredAt, channel, categoryId, " +
                "dupGroupId, isDuplicate, userVerified, excludedFromExpense, note, tags, receiptUri) " +
                "SELECT id, rawSmsId, amountMinor, currency, amountBaseMinor, direction, accountKey, " +
                "counterparty, balanceMinor, referenceId, occurredAt, channel, categoryId, " +
                "dupGroupId, isDuplicate, userVerified, excludedFromExpense, note, tags, receiptUri " +
                "FROM transactions",
            "DROP TABLE transactions",
            "ALTER TABLE transactions_new RENAME TO transactions",
            "CREATE INDEX index_transactions_rawSmsId ON transactions(rawSmsId)",
            "CREATE INDEX index_transactions_amountMinor_accountKey_direction " +
                "ON transactions(amountMinor, accountKey, direction)",
            "CREATE INDEX index_transactions_occurredAt ON transactions(occurredAt)",
            "CREATE INDEX index_transactions_dupGroupId ON transactions(dupGroupId)",
        )

        private val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MIGRATION_7_8_SQL.forEach(db::execSQL)
            }
        }

        /** v8 → v9: add logoEmoji column to merchant_aliases cache table. */
        private val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE merchant_aliases ADD COLUMN logoEmoji TEXT")
            }
        }

        /** v9 → v10: remember a per-merchant expense-exclusion flag, applied to future transactions. */
        private val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE merchant_aliases ADD COLUMN excludedFromExpense INTEGER NOT NULL DEFAULT 0",
                )
            }
        }

        /** v10 → v11: per-budget rollover toggle — carry unspent limit into next month. Additive. */
        private val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE budgets ADD COLUMN rolloverEnabled INTEGER NOT NULL DEFAULT 0",
                )
            }
        }

        /**
         * v11 → v12: split a transaction across categories (issue #11). Adds the isSplit flag and
         * the transaction_splits child table. Additive — existing rows keep their data.
         */
        private val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE transactions ADD COLUMN isSplit INTEGER NOT NULL DEFAULT 0")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS transaction_splits (" +
                        "id INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT, parentId INTEGER NOT NULL, " +
                        "categoryId INTEGER, amountMinor INTEGER NOT NULL, amountBaseMinor INTEGER NOT NULL)",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS index_transaction_splits_parentId ON transaction_splits(parentId)")
            }
        }

        /** v12 → v13: add the savings_goals table (issue #12). Additive. */
        private val MIGRATION_12_13 = object : Migration(12, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS savings_goals (" +
                        "id INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, " +
                        "targetAmountMinor INTEGER NOT NULL, deadline INTEGER, linkedAccountKey TEXT, " +
                        "createdAt INTEGER NOT NULL, savedManualMinor INTEGER NOT NULL DEFAULT 0, " +
                        "notifiedReached INTEGER NOT NULL DEFAULT 0)",
                )
            }
        }

        /**
         * v13 → v14: add the aiCategorizeAttempted flag — guards the AI auto-categoriser so an
         * uncategorised transaction the AI couldn't classify is not re-sent on every sync. Additive.
         */
        private val MIGRATION_13_14 = object : Migration(13, 14) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE transactions ADD COLUMN aiCategorizeAttempted INTEGER NOT NULL DEFAULT 0",
                )
            }
        }

        /**
         * v14 → v15: add the sender_classifications cache so SMS senders are classified as
         * financial or non-financial once (via static filter or AI) and the result is reused on
         * every subsequent SMS from that sender, avoiding repeat AI calls.
         */
        private val MIGRATION_14_15 = object : Migration(14, 15) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS sender_classifications (" +
                        "sender TEXT NOT NULL PRIMARY KEY, " +
                        "isFinancial INTEGER NOT NULL, " +
                        "source TEXT NOT NULL, " +
                        "classifiedAt INTEGER NOT NULL)",
                )
            }
        }

        /**
         * v15 → v16: add the promotional_exclusions table. Body-regex patterns saved when the AI
         * confirms a message is promotional (e.g. a loan offer). Future messages matching these
         * patterns are discarded without a network call.
         */
        /**
         * v16 → v17: add promoChecked flag to raw_sms. Set to 0 (false) for all existing rows
         * so PromotionalCheckWorker re-evaluates the backlog once on upgrade.
         */
        private val MIGRATION_16_17 = object : Migration(16, 17) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE raw_sms ADD COLUMN promoChecked INTEGER NOT NULL DEFAULT 0",
                )
            }
        }

        /**
         * v17 → v18: add statement-cycle, payment tracking to card_bills; add balance_snapshots
         * table for standalone balance-notification SMS.
         */
        private val MIGRATION_17_18 = object : Migration(17, 18) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE card_bills ADD COLUMN statementCycleDay INTEGER")
                db.execSQL("ALTER TABLE card_bills ADD COLUMN paidAt INTEGER")
                db.execSQL("ALTER TABLE card_bills ADD COLUMN paidAmountMinor INTEGER")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS balance_snapshots (" +
                        "accountKey TEXT NOT NULL PRIMARY KEY, " +
                        "balanceMinor INTEGER NOT NULL, " +
                        "isCard INTEGER NOT NULL DEFAULT 0, " +
                        "currency TEXT NOT NULL, " +
                        "observedAt INTEGER NOT NULL)",
                )
            }
        }

/**
         * v18 → v19: add aiPrompt/aiResponse debug columns to raw_sms — the exact prompt sent and
         * response received for the AI call (if any) that classified/parsed this SMS. Nullable,
         * no default: existing rows simply have no debug data. Surfaced in the transaction detail
         * "Show debug info" section.
         */
        private val MIGRATION_18_19 = object : Migration(18, 19) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE raw_sms ADD COLUMN aiPrompt TEXT")
                db.execSQL("ALTER TABLE raw_sms ADD COLUMN aiResponse TEXT")
            }
        }

        /**
         * v19 → v20: add consolidationCheckedAt to merchant_aliases. Left NULL for existing rows so
         * the first run of [online.velozen.spendvault.work.MerchantConsolidationWorker] treats every
         * pre-existing merchant as "new" once, then stamps them so later runs only see genuinely
         * new merchants.
         */
        private val MIGRATION_19_20 = object : Migration(19, 20) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE merchant_aliases ADD COLUMN consolidationCheckedAt INTEGER")
            }
        }

        /**
         * v20 → v21: add cardPaymentKey to transactions for credit-card payment tracking.
         */
        private val MIGRATION_20_21 = object : Migration(20, 21) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE transactions ADD COLUMN cardPaymentKey TEXT")
            }
        }

        /**
         * v21 → v22 (SpendVault 2.0, SPEC §8.2): messaging tables `messages`, `conversations` and
         * the `message_fts` FTS4 index (external content over `messages`, kept in sync by the four
         * triggers Room generates for it), then a backfill of every existing `raw_sms` row into
         * `messages` so 1.x history shows up in the inbox:
         *  - linked back via rawSmsId (and transactionId when that SMS produced a transaction);
         *  - marked read (it is history) with status RECEIVED, direction IN;
         *  - threadId is a synthetic negative id per sender, -(1e12 + first raw id), kept clear of
         *    [MessageKeys.syntheticThreadId]'s range; TelephonySyncWorker later moves the rows to
         *    the real provider thread by matching dedupeKey;
         *  - dedupeKey mirrors [MessageKeys.dedupeKey]: sender|receivedAt/1000|contentHash.
         * Lives in [MIGRATION_21_22_SQL] so the JVM migration test replays the identical SQL.
         * CREATE statements must stay byte-compatible with Room's generated schema.
         */
        internal val MIGRATION_21_22_SQL: List<String> = listOf(
            "CREATE TABLE IF NOT EXISTS `messages` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`providerId` INTEGER, `threadId` INTEGER NOT NULL, `address` TEXT NOT NULL, " +
                "`displayName` TEXT, `body` TEXT NOT NULL, `timestamp` INTEGER NOT NULL, " +
                "`dateSent` INTEGER NOT NULL, `direction` TEXT NOT NULL, `status` TEXT NOT NULL, " +
                "`subId` INTEGER NOT NULL, `category` TEXT, `isRead` INTEGER NOT NULL, " +
                "`isStarred` INTEGER NOT NULL, `rawSmsId` INTEGER, `transactionId` INTEGER, " +
                "`otpId` INTEGER, `contentHash` TEXT NOT NULL, `dedupeKey` TEXT NOT NULL)",
            "CREATE UNIQUE INDEX IF NOT EXISTS `index_messages_providerId` ON `messages` (`providerId`)",
            "CREATE UNIQUE INDEX IF NOT EXISTS `index_messages_dedupeKey` ON `messages` (`dedupeKey`)",
            "CREATE INDEX IF NOT EXISTS `index_messages_threadId_timestamp` ON `messages` (`threadId`, `timestamp`)",
            "CREATE INDEX IF NOT EXISTS `index_messages_rawSmsId` ON `messages` (`rawSmsId`)",
            "CREATE INDEX IF NOT EXISTS `index_messages_contentHash` ON `messages` (`contentHash`)",
            "CREATE TABLE IF NOT EXISTS `conversations` (`threadId` INTEGER NOT NULL, " +
                "`addresses` TEXT NOT NULL, `displayName` TEXT, `category` TEXT, " +
                "`isPinned` INTEGER NOT NULL, `isMuted` INTEGER NOT NULL, `isArchived` INTEGER NOT NULL, " +
                "`isBlocked` INTEGER NOT NULL, `lastMessageAt` INTEGER NOT NULL, `snippet` TEXT, " +
                "`unreadCount` INTEGER NOT NULL, `bankBrandKey` TEXT, PRIMARY KEY(`threadId`))",
            "CREATE INDEX IF NOT EXISTS `index_conversations_lastMessageAt` ON `conversations` (`lastMessageAt`)",
            "CREATE VIRTUAL TABLE IF NOT EXISTS `message_fts` USING FTS4(" +
                "`body` TEXT NOT NULL, `address` TEXT NOT NULL, `displayName` TEXT, content=`messages`)",
            "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_message_fts_BEFORE_UPDATE " +
                "BEFORE UPDATE ON `messages` BEGIN DELETE FROM `message_fts` WHERE `docid`=OLD.`rowid`; END",
            "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_message_fts_BEFORE_DELETE " +
                "BEFORE DELETE ON `messages` BEGIN DELETE FROM `message_fts` WHERE `docid`=OLD.`rowid`; END",
            "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_message_fts_AFTER_UPDATE " +
                "AFTER UPDATE ON `messages` BEGIN INSERT INTO `message_fts`(`docid`, `body`, `address`, " +
                "`displayName`) VALUES (NEW.`rowid`, NEW.`body`, NEW.`address`, NEW.`displayName`); END",
            "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_message_fts_AFTER_INSERT " +
                "AFTER INSERT ON `messages` BEGIN INSERT INTO `message_fts`(`docid`, `body`, `address`, " +
                "`displayName`) VALUES (NEW.`rowid`, NEW.`body`, NEW.`address`, NEW.`displayName`); END",
            // Backfill raw_sms → messages (AFTER_INSERT trigger fills message_fts as rows land).
            "INSERT OR IGNORE INTO messages (providerId, threadId, address, displayName, body, timestamp, " +
                "dateSent, direction, status, subId, category, isRead, isStarred, rawSmsId, transactionId, " +
                "otpId, contentHash, dedupeKey) " +
                "SELECT NULL, " +
                "-(1000000000000 + (SELECT MIN(r2.id) FROM raw_sms r2 WHERE r2.sender = r.sender)), " +
                "r.sender, NULL, r.body, r.receivedAt, 0, 'IN', 'RECEIVED', -1, NULL, 1, 0, r.id, " +
                "(SELECT t.id FROM transactions t WHERE t.rawSmsId = r.id ORDER BY t.id LIMIT 1), " +
                "NULL, r.contentHash, r.sender || '|' || (r.receivedAt / 1000) || '|' || r.contentHash " +
                "FROM raw_sms r ORDER BY r.receivedAt, r.id",
            "INSERT OR IGNORE INTO conversations (threadId, addresses, displayName, category, isPinned, " +
                "isMuted, isArchived, isBlocked, lastMessageAt, snippet, unreadCount, bankBrandKey) " +
                "SELECT m.threadId, MIN(m.address), NULL, NULL, 0, 0, 0, 0, MAX(m.timestamp), " +
                "(SELECT m2.body FROM messages m2 WHERE m2.threadId = m.threadId " +
                "ORDER BY m2.timestamp DESC, m2.id DESC LIMIT 1), 0, NULL " +
                "FROM messages m GROUP BY m.threadId",
        )

        private val MIGRATION_21_22 = object : Migration(21, 22) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MIGRATION_21_22_SQL.forEach(db::execSQL)
            }
        }

        /**
         * v23 (SpendVault 2.0 P0-c): OTP Vault table (SPEC §5.3 / §8.2). Additive only; no
         * backfill — 1.x never stored OTPs. Lives in [MIGRATION_22_23_SQL] so the JVM migration
         * test replays the identical SQL; must stay byte-compatible with Room's generated schema.
         */
        internal val MIGRATION_22_23_SQL: List<String> = listOf(
            "CREATE TABLE IF NOT EXISTS `otps` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`code` TEXT NOT NULL, `issuer` TEXT, `purpose` TEXT NOT NULL, `amountMinor` INTEGER, " +
                "`currency` TEXT, `merchant` TEXT, `source` TEXT NOT NULL, `sourcePackage` TEXT, " +
                "`sender` TEXT NOT NULL, `messageId` INTEGER, `receivedAt` INTEGER NOT NULL, " +
                "`expiresAt` INTEGER NOT NULL, `copiedAt` INTEGER, `deletedAt` INTEGER)",
            "CREATE INDEX IF NOT EXISTS `index_otps_receivedAt` ON `otps` (`receivedAt`)",
            "CREATE INDEX IF NOT EXISTS `index_otps_expiresAt` ON `otps` (`expiresAt`)",
            "CREATE INDEX IF NOT EXISTS `index_otps_messageId` ON `otps` (`messageId`)",
        )

        private val MIGRATION_22_23 = object : Migration(22, 23) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MIGRATION_22_23_SQL.forEach(db::execSQL)
            }
        }

        /**
         * v24: recurring-bills rework. `bills` is purely derived data (re-detected from transactions
         * on the next sync / when the Bills screen opens), and the old detector filled it with
         * false positives — so the table is rebuilt rather than migrated row by row. Must stay
         * byte-compatible with Room's generated schema (see Migration23to24Test).
         */
        internal val MIGRATION_23_24_SQL: List<String> = listOf(
            "DROP TABLE IF EXISTS `bills`",
            "CREATE TABLE IF NOT EXISTS `bills` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`seriesKey` TEXT NOT NULL, `counterparty` TEXT NOT NULL, `typicalAmountMinor` INTEGER NOT NULL, " +
                "`fixedAmount` INTEGER NOT NULL, `kind` TEXT NOT NULL, `cadence` TEXT NOT NULL, " +
                "`dayOfMonth` INTEGER NOT NULL, `categoryId` INTEGER, `firstPaidAt` INTEGER NOT NULL, " +
                "`lastPaidAt` INTEGER NOT NULL, `occurrences` INTEGER NOT NULL, `reminderEnabled` INTEGER NOT NULL, " +
                "`dismissed` INTEGER NOT NULL, `lastRemindedDueAt` INTEGER)",
            "CREATE UNIQUE INDEX IF NOT EXISTS `index_bills_seriesKey` ON `bills` (`seriesKey`)",
        )

        private val MIGRATION_23_24 = object : Migration(23, 24) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MIGRATION_23_24_SQL.forEach(db::execSQL)
            }
        }

        /** v25: learned patterns keep their masked template and DLT sender key (shareable patterns). */
        internal val MIGRATION_24_25_SQL: List<String> = listOf(
            "ALTER TABLE `sms_patterns` ADD COLUMN `template` TEXT",
            "ALTER TABLE `sms_patterns` ADD COLUMN `fieldMapJson` TEXT",
            "ALTER TABLE `sms_patterns` ADD COLUMN `senderKey` TEXT",
            "ALTER TABLE `sms_patterns` ADD COLUMN `cloudVersion` INTEGER",
            "CREATE INDEX IF NOT EXISTS `index_sms_patterns_senderKey` ON `sms_patterns` (`senderKey`)",
        )

        private val MIGRATION_24_25 = object : Migration(24, 25) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MIGRATION_24_25_SQL.forEach(db::execSQL)
            }
        }

        private val MIGRATION_15_16 = object : Migration(15, 16) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS promotional_exclusions (" +
                        "id INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT, " +
                        "bodyRegex TEXT NOT NULL, " +
                        "sampleSms TEXT, " +
                        "createdAt INTEGER NOT NULL)",
                )
            }
        }

        fun create(context: Context, keyManager: DatabaseKeyManager): AppDatabase {
            // Load SQLCipher native libs. The SupportOpenHelperFactory also triggers this;
            // guarded so a double-load (or already-linked lib) can't crash startup.
            runCatching { System.loadLibrary("sqlcipher") }
            val factory = SupportOpenHelperFactory(keyManager.getOrCreatePassphrase())
            return Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, DB_NAME)
                .openHelperFactory(factory)
                .addMigrations(
                    MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7,
                    MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11, MIGRATION_11_12,
                    MIGRATION_12_13, MIGRATION_13_14, MIGRATION_14_15, MIGRATION_15_16, MIGRATION_16_17,
                    MIGRATION_17_18, MIGRATION_18_19, MIGRATION_19_20, MIGRATION_20_21,
                    MIGRATION_21_22, MIGRATION_22_23, MIGRATION_23_24, MIGRATION_24_25,
                )
                // No destructive fallback: every version 1..25 has an explicit migration, and a
                // failed 2.0 upgrade must never silently wipe the user's messages/transactions.
                .build()
        }
    }
}
