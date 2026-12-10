package online.velozen.spendvault.di

import android.content.Context
import online.velozen.spendvault.analytics.DebugAnalyticsManager
import online.velozen.spendvault.ai.AiPatternGenerator
import online.velozen.spendvault.ai.HeuristicPatternGenerator
import online.velozen.spendvault.ai.GatedMerchantResolver
import online.velozen.spendvault.ai.LayeredPatternGenerator
import online.velozen.spendvault.ai.MerchantResolver
import online.velozen.spendvault.ai.OpenRouterClient
import online.velozen.spendvault.ai.PatternGenerator
import online.velozen.spendvault.ai.PromotionalChecker
import online.velozen.spendvault.ai.SenderClassifier
import online.velozen.spendvault.ai.WebMerchantResolver
import online.velozen.spendvault.config.RemoteConfigManager
import online.velozen.spendvault.data.prefs.AiConfigStore
import online.velozen.spendvault.data.prefs.DebugAnalyticsStore
import online.velozen.spendvault.data.ReceiptStore
import online.velozen.spendvault.data.crypto.DatabaseKeyManager
import online.velozen.spendvault.data.db.AppDatabase
import online.velozen.spendvault.data.fx.FxProvider
import online.velozen.spendvault.data.fx.FxRepository
import online.velozen.spendvault.data.fx.WebFxProvider
import online.velozen.spendvault.data.prefs.PlanStore
import online.velozen.spendvault.data.prefs.SettingsStore
import online.velozen.spendvault.data.prefs.VelocityAlertStore
import online.velozen.spendvault.data.repository.BillRepository
import online.velozen.spendvault.data.repository.BudgetRepository
import online.velozen.spendvault.data.repository.CategoryRepository
import online.velozen.spendvault.data.repository.MerchantRepository
import online.velozen.spendvault.data.repository.PatternRepository
import online.velozen.spendvault.data.repository.SavingsGoalRepository
import online.velozen.spendvault.data.repository.TransactionRepository
import online.velozen.spendvault.sms.SmsImporter
import online.velozen.spendvault.sms.SmsProcessor

/**
 * Manual dependency container held by the Application. Keeps the object graph
 * explicit and review-friendly; swap for Hilt later if desired. docs/DESIGN.md §1.
 */
class AppContainer(context: Context) {

    val appContext: Context = context.applicationContext
    private val keyManager = DatabaseKeyManager(appContext)
    val database: AppDatabase by lazy { AppDatabase.create(appContext, keyManager) }

    /** Non-sensitive UI preferences (theme mode, dynamic colour). */
    val settingsStore by lazy { SettingsStore(appContext) }

    /** Free vs Premium plan — gates every AI call site via [aiConfigStore]. See docs/DESIGN.md §3.4. */
    val planStore by lazy { PlanStore(appContext) }

    /** AI flag, model slug and (encrypted) API-key override for the OpenRouter-backed flows. */
    val aiConfigStore by lazy { AiConfigStore(appContext, planStore) { settingsStore.aiParsingEnabled() } }

    /** Cache for the Premium AI monthly spending recap shown on the Dashboard. */
    val insightsStore by lazy { online.velozen.spendvault.data.prefs.InsightsStore(appContext) }

    /** OpenRouter client — single OpenAI-compatible endpoint reaching any configured model. */
    val openRouterClient by lazy { OpenRouterClient() }

    /** Per-category throttle for spending-velocity alerts (issue #3). */
    val velocityAlertStore by lazy { VelocityAlertStore(appContext) }

    /** Firebase pattern sync preferences and state. */
    val syncStore by lazy { online.velozen.spendvault.data.prefs.SyncStore(appContext) }

    /** Remote configuration manager. */
    val remoteConfig by lazy { RemoteConfigManager.getInstance() }

    /** Debug analytics storage and state. */
    val debugAnalyticsStore by lazy { DebugAnalyticsStore(appContext) }

    /** Debug analytics manager for syncing debug data to Firebase. */
    val debugAnalyticsManager by lazy { 
        DebugAnalyticsManager(
            context = appContext,
            remoteConfig = remoteConfig,
            analyticsStore = debugAnalyticsStore,
            patternRepository = patternRepository
        )
    }

    val patternRepository by lazy { PatternRepository(database.patternDao()) }
    val transactionRepository by lazy { TransactionRepository(database.transactionDao(), database.transactionSplitDao()) }
    val categoryRepository by lazy { CategoryRepository(database.categoryDao()) }
    val budgetRepository by lazy { BudgetRepository(database.budgetDao()) }
    val billRepository by lazy { BillRepository(database.billDao(), transactionRepository, categoryRepository) }
    val savingsGoalRepository by lazy { SavingsGoalRepository(database.savingsGoalDao(), transactionRepository) }

    /** Encrypted, offline backup/restore of the user's data (issue #13). */
    val backupManager by lazy { online.velozen.spendvault.data.backup.BackupManager(database) }
    val rawSmsDao get() = database.rawSmsDao()
    val cardBillDao get() = database.cardBillDao()
    val balanceSnapshotDao get() = database.balanceSnapshotDao()
    val senderClassificationDao get() = database.senderClassificationDao()
    val promotionalExclusionDao get() = database.promotionalExclusionDao()

    /** Inline cache check + background batch AI verifier for promotional SMS detection. */
    val promotionalChecker by lazy {
        PromotionalChecker(
            exclusionDao = promotionalExclusionDao,
            rawSmsDao = rawSmsDao,
            txnRepo = transactionRepository,
            client = openRouterClient,
            aiConfigStore = aiConfigStore,
        )
    }

    /** AI-backed sender classifier — classifies SMS senders as financial or non-financial. */
    val senderClassifier by lazy { SenderClassifier(openRouterClient, aiConfigStore) }

    /** Encrypted on-device store for receipt images attached to transactions. */
    val receiptStore by lazy { ReceiptStore(appContext) }

    /**
     * Pattern learner for unrecognised SMS formats. Premium tries the AI generator first (a
     * stronger model, see [AiConfig.PREMIUM_DEFAULT_MODEL]); Free (and any AI failure) falls back
     * to the on-device, no-network heuristic — see [LayeredPatternGenerator].
     */
    val patternGenerator: PatternGenerator by lazy {
        LayeredPatternGenerator(
            primary = AiPatternGenerator(openRouterClient, aiConfigStore),
            fallback = HeuristicPatternGenerator(),
        )
    }

    /**
     * Merchant-name resolver. The web-backed (Clearbit) resolver is gated behind the
     * "Predict merchant names" Settings toggle (off by default) because its company autocomplete
     * guessed brands with no reference in the SMS (e.g. "gaurav" → "Gaurav Photography"). When the
     * toggle is off the resolver is a no-op: the bundled [online.velozen.spendvault.data.MerchantDictionary]
     * still resolves popular brands and unknown merchants keep their normalized display name.
     */
    val merchantResolver: MerchantResolver =
        GatedMerchantResolver(WebMerchantResolver(), settingsStore::merchantPredictionEnabled)
    val merchantRepository by lazy { MerchantRepository(database.merchantDao(), merchantResolver) }

    /** FX rates for converting foreign-currency spend into the user's primary currency. */
    val fxProvider: FxProvider = WebFxProvider()
    val fxRepository by lazy { FxRepository(appContext, fxProvider) }

    val smsProcessor: SmsProcessor by lazy {
        SmsProcessor(
            rawDao = database.rawSmsDao(),
            txnRepo = transactionRepository,
            patternRepo = patternRepository,
            categoryRepo = categoryRepository,
            merchantRepo = merchantRepository,
            fxRepo = fxRepository,
            cardBillDao = cardBillDao,
            balanceSnapshotDao = balanceSnapshotDao,
            generator = patternGenerator,
            senderClassificationDao = senderClassificationDao,
            financialSendersOnly = settingsStore::financialSendersOnly,
            promotionalChecker = promotionalChecker,
            aiAlwaysUsable = aiConfigStore::isUsable,
            enqueueAiBatch = { online.velozen.spendvault.work.AiSmsBatchWorker.enqueue(appContext) },
            primaryCurrency = settingsStore::primaryCurrency,
        )
    }

    val smsImporter: SmsImporter by lazy { SmsImporter(appContext, smsProcessor) }

    // ---- SpendVault 2.0 messaging (docs/revamp/SPEC.md §8) ----

    /** Default-SMS-role state (Full / Companion / None). Refresh on every Activity resume. */
    val smsRoleManager by lazy { online.velozen.spendvault.sms.role.DefaultSmsRoleManager(appContext) }

    val messageRepository by lazy { online.velozen.spendvault.messaging.MessageRepository(database) }

    val messagingSyncStore by lazy { online.velozen.spendvault.sms.sync.MessagingSyncStore(appContext) }

    /** Watches content://sms → incremental TelephonySyncWorker. Registered by SpendVaultApp. */
    val smsContentObserver by lazy { online.velozen.spendvault.sms.sync.SmsContentObserver(appContext) }

    val telephonyProviderWriter by lazy { online.velozen.spendvault.sms.deliver.TelephonyProviderWriter(appContext) }

    val smsSender by lazy {
        online.velozen.spendvault.sms.send.SmsSender(appContext, messageRepository, telephonyProviderWriter, smsRoleManager)
    }

    // ---- OTP vault (docs/revamp/SPEC.md §5.3) ----

    val otpSettingsStore by lazy { online.velozen.spendvault.otp.OtpSettingsStore(appContext) }
    val otpRepository by lazy { online.velozen.spendvault.otp.OtpRepository(database.otpDao()) }
    val otpClipboard by lazy { online.velozen.spendvault.otp.OtpClipboard(appContext) }
    val otpNotifier by lazy { online.velozen.spendvault.otp.OtpNotifier(appContext, otpClipboard) }
    val otpSmsDeleter: online.velozen.spendvault.otp.OtpSmsDeleter by lazy {
        online.velozen.spendvault.otp.TelephonyOtpSmsDeleter(appContext) { smsRoleManager.mode.value }
    }

    /** Detect → store → heads-up / auto-copy; shared by the SMS hook and the notification listener. */
    val otpIngestor by lazy {
        online.velozen.spendvault.otp.OtpIngestor(
            repository = otpRepository,
            alerts = otpNotifier,
            settings = otpSettingsStore::current,
        )
    }

    /** OTP step of the incoming pipeline: [online.velozen.spendvault.otp.OtpDetector]-backed. */
    val otpMessageHook: online.velozen.spendvault.messaging.OtpMessageHook by lazy {
        online.velozen.spendvault.otp.OtpDetectorHook(otpIngestor)
    }

    /**
     * Smart-inbox step of the incoming pipeline. HOOK POINT for the inbox/ package: replace NONE
     * with the InboxClassifier-backed [online.velozen.spendvault.messaging.InboxClassifierHook].
     */
    val inboxClassifierHook: online.velozen.spendvault.messaging.InboxClassifierHook by lazy { inboxClassifierAdapter }

    /** User sender rules ("Always show X in Offers", SPEC INB-4). */
    val senderRuleStore by lazy { online.velozen.spendvault.messaging.SenderRuleStore(appContext) }

    /** Phonebook lookups (names, isContact, compose picker). No-op without READ_CONTACTS. */
    val contactResolver by lazy { online.velozen.spendvault.messaging.ContactResolver(appContext) }

    /** InboxClassifier behind the classifier hook (SPEC §5.2). */
    val inboxClassifierAdapter by lazy {
        online.velozen.spendvault.messaging.InboxClassifierAdapter(
            rules = senderRuleStore::current,
            isContact = contactResolver::isContact,
        )
    }

    /** Classifies imported / backfilled messages (category IS NULL) and resolves thread names. */
    val categoryBackfill by lazy {
        online.velozen.spendvault.messaging.CategoryBackfill(
            repository = messageRepository,
            classifier = inboxClassifierAdapter,
            contactName = { contactResolver.lookup(it)?.name },
        )
    }

    /** Message notifications: per-category channels, inline reply, mark read (SPEC MSG-8). */
    val messageNotifier by lazy { online.velozen.spendvault.messaging.MessageNotifier(appContext, messageRepository) }

    // ---- Messaging UI gateways (P0-b) ----

    val conversationStore: online.velozen.spendvault.messaging.ConversationStore by lazy {
        online.velozen.spendvault.messaging.RoomConversationStore(
            repository = messageRepository,
            providerWriter = telephonyProviderWriter,
            roleManager = smsRoleManager,
            senderRules = senderRuleStore,
            notifier = messageNotifier,
        )
    }

    val smsGateway: online.velozen.spendvault.messaging.SmsGateway by lazy {
        online.velozen.spendvault.messaging.AndroidSmsGateway(appContext, smsSender, telephonyProviderWriter, smsRoleManager)
    }

    val contactsGateway: online.velozen.spendvault.messaging.ContactsGateway by lazy {
        online.velozen.spendvault.messaging.AndroidContactsGateway(contactResolver)
    }

    /** SMS_DELIVER / SMS_RECEIVED → provider → messages → OTP → classifier → SmsProcessor. */
    val incomingMessagePipeline by lazy {
        online.velozen.spendvault.messaging.IncomingMessagePipeline(
            repository = messageRepository,
            providerWriter = telephonyProviderWriter,
            otpHook = { otpMessageHook },
            classifierHook = { inboxClassifierHook },
            enqueueFinance = { address, body, ts ->
                online.velozen.spendvault.work.SmsSyncWorker.enqueueSingle(appContext, address, body, ts)
            },
            notify = { message, otpHandled -> messageNotifier.notifyThread(message.threadId, otpHandled) },
        )
    }

    /**
     * Starts the Telephony mirror when SMS access exists: registers the content observer and runs
     * the initial import once (later launches run an incremental catch-up). Safe to call
     * repeatedly — e.g. on app start and whenever [smsRoleManager] reports a mode change.
     */
    fun startMessagingSync() {
        if (!online.velozen.spendvault.sms.sync.TelephonySyncWorker.hasReadSms(appContext)) return
        smsContentObserver.register()
        if (messagingSyncStore.isInitialSyncDone()) {
            online.velozen.spendvault.sms.sync.TelephonySyncWorker.enqueueIncremental(appContext)
        } else {
            online.velozen.spendvault.sms.sync.TelephonySyncWorker.enqueueFull(appContext)
        }
    }

    /** AI fallback that categorises transactions no keyword rule could classify. */
    val aiCategorizer: online.velozen.spendvault.ai.AiCategorizer by lazy { online.velozen.spendvault.ai.AiCategorizer(this) }

    /** Seeds built-in patterns and categories, and loads persisted promotional exclusions. Safe to call repeatedly. */
    suspend fun seed() {
        patternRepository.seedIfEmpty()
        categoryRepository.seedIfEmpty()
        categoryRepository.ensureCardPaymentCategory()
        promotionalChecker.loadExclusions()
        refreshPrimaryCurrency()
    }

    /**
     * Keeps the resolved primary currency in sync with actual usage, and every transaction's
     * [online.velozen.spendvault.data.db.TransactionEntity.amountBaseMinor] consistent with it. Two things
     * can make the resolved currency drift with no explicit user action: the device locale is
     * often wrong/generic (many phones report "English (US)" regardless of country), and the
     * majority currency across the user's own transactions can only be known once some exist —
     * so the very first resolution (before any SMS is parsed) may later turn out to be wrong once
     * real data arrives. Call after SMS import/processing and at app startup; cheap no-op when
     * nothing has changed since the last call.
     */
    suspend fun refreshPrimaryCurrency() {
        if (settingsStore.currency.value.primaryCurrencyOverride == null) {
            transactionRepository.mostFrequentCurrency()?.let { settingsStore.setDetectedCurrency(it) }
        }
        val resolved = settingsStore.primaryCurrency()
        if (settingsStore.lastAppliedCurrency() != resolved) {
            transactionRepository.recomputeBaseAmounts { amount, currency ->
                fxRepository.convert(amount, currency, resolved)
            }
            settingsStore.setLastAppliedCurrency(resolved)
        }
    }

    fun wipeAllData() {
        appContext.deleteDatabase("spendlens.db")
        keyManager.clear()
    }
}
