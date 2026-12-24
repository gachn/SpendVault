package online.velozen.spendvault.ui.messages

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import online.velozen.spendvault.di.AppContainer
import online.velozen.spendvault.ui.nav.Dest
import online.velozen.spendvault.ui.otp.OtpInboxHost
import online.velozen.spendvault.ui.otp.OtpSettingsRoute
import online.velozen.spendvault.ui.txn.TransactionDetailRoute

/** Routes of the messaging screens (SPEC §6 screens 4–10). */
object MessagingRoutes {
    const val INBOX = "messages"
    /** OTP settings opened from Settings (SPEC §5.8). */
    const val OTP_SETTINGS = "msg/otp-settings"
    const val THREAD = "msg/thread/{threadId}?focus={focus}"
    /** Transaction Detail (SPEC FIN-3); finance screens can navigate here too via [transaction]. */
    const val TRANSACTION = "msg/txn/{txnId}"
    const val COMPOSE = "msg/compose?to={to}&body={body}"
    const val SEARCH = "msg/search"
    const val ARCHIVED = "msg/archived"
    const val SPAM = "msg/spam"

    fun thread(threadId: Long, focusMessageId: Long? = null) =
        if (focusMessageId == null) "msg/thread/$threadId" else "msg/thread/$threadId?focus=$focusMessageId"
    fun transaction(txnId: Long) = "msg/txn/$txnId"
    fun compose(to: List<String> = emptyList(), body: String = "") =
        "msg/compose?to=${Uri.encode(to.joinToString(","))}&body=${Uri.encode(body)}"

    /** Routes that draw their own LL2 top bar instead of the finance top bar. */
    fun isMessaging(route: String?): Boolean =
        route != null && (route == INBOX || route.startsWith("msg/"))
}

/**
 * Opens a notification tap or an `sms:` intent once the graph exists. [onOpenOtp] receives the OTP
 * id; the inbox selects its OTP tab and opens that OTP's detail sheet.
 */
fun NavController.openMessagingLaunch(launch: MessagingLaunch, onOpenOtp: (Long) -> Unit = {}) {
    when (launch) {
        is MessagingLaunch.OpenThread -> navigate(MessagingRoutes.thread(launch.threadId)) { launchSingleTop = true }
        is MessagingLaunch.OpenOtp -> {
            onOpenOtp(launch.otpId)
            if (keepsScreenOnOtpTap(currentDestination?.route)) {
                navigate(MessagingRoutes.INBOX) { launchSingleTop = true }
            } else {
                // The inbox is the start destination, so it is always below the tabs.
                popBackStack(MessagingRoutes.INBOX, inclusive = false)
            }
        }
        is MessagingLaunch.OpenTransaction ->
            navigate(MessagingRoutes.transaction(launch.transactionId)) { launchSingleTop = true }
        is MessagingLaunch.Compose -> navigate(MessagingRoutes.compose(launch.addresses, launch.body)) { launchSingleTop = true }
    }
}

/**
 * Whether the screen at [route] stays in the back stack when an OTP notification opens the inbox.
 * Tabs do not; any other screen may hold unsaved text (a draft, a manual entry), so Back returns to it.
 */
internal fun keepsScreenOnOtpTap(route: String?): Boolean = route != null && Dest.entries.none { it.route == route }

fun NavGraphBuilder.messagingGraph(
    nav: NavController,
    container: AppContainer,
    onOpenSettings: () -> Unit,
    pendingOtpId: () -> Long? = { null },
    onPendingOtpConsumed: () -> Unit = {},
) {
    composable(MessagingRoutes.INBOX) {
        val vm = viewModel<InboxViewModel>(key = "inbox", factory = MessagingViewModelFactory(container, folder = InboxFolder.INBOX))
        var isDefault by remember { mutableStateOf(container.smsRoleManager.isRoleHeld()) }
        val roleLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            isDefault = container.smsRoleManager.isRoleHeld()
        }
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        LaunchedEffect(lifecycle) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { isDefault = container.smsRoleManager.isRoleHeld() }
        }
        val inbox by vm.state.collectAsStateWithLifecycle()
        OtpInboxHost(
            container = container,
            otpTabSelected = inbox.selectedTab == InboxTab.OTP,
            openOtpId = pendingOtpId(),
            onOpenOtpConsumed = { vm.selectTab(InboxTab.OTP); onPendingOtpConsumed() },
            onOpenConversation = { nav.navigate(MessagingRoutes.thread(it)) },
        ) { activeOtps ->
            InboxScreen(
                vm = vm,
                isDefaultSmsApp = isDefault,
                onOpenThread = { nav.navigate(MessagingRoutes.thread(it)) },
                onCompose = { nav.navigate(MessagingRoutes.compose()) },
                onSearch = { nav.navigate(MessagingRoutes.SEARCH) },
                onArchived = { nav.navigate(MessagingRoutes.ARCHIVED) },
                onSpamBlocked = { nav.navigate(MessagingRoutes.SPAM) },
                onSettings = onOpenSettings,
                onMakeDefault = { container.smsRoleManager.createRequestRoleIntent()?.let(roleLauncher::launch) },
                onOpenTransaction = { nav.navigate(MessagingRoutes.transaction(it)) { launchSingleTop = true } },
                activeOtps = activeOtps,
                onOpenMessage = { threadId, messageId -> nav.navigate(MessagingRoutes.thread(threadId, messageId)) },
            )
        }
    }
    composable(MessagingRoutes.OTP_SETTINGS) {
        Box(Modifier.fillMaxSize().statusBarsPadding()) {
            OtpSettingsRoute(onExit = { nav.popBackStack() })
        }
    }
    composable(
        MessagingRoutes.THREAD,
        arguments = listOf(
            navArgument("threadId") { type = NavType.LongType },
            navArgument("focus") { type = NavType.LongType; defaultValue = -1L },
        ),
    ) { entry ->
        val threadId = entry.arguments?.getLong("threadId") ?: 0L
        val focus = entry.arguments?.getLong("focus")?.takeIf { it > 0 }
        val vm = viewModel<ConversationViewModel>(
            key = "thread-$threadId",
            factory = MessagingViewModelFactory(container, threadId = threadId),
        )
        ConversationScreen(
            vm = vm,
            onBack = { nav.popBackStack() },
            onOpenTransaction = { nav.navigate(MessagingRoutes.transaction(it)) },
            focusMessageId = focus,
        )
    }
    composable(
        MessagingRoutes.TRANSACTION,
        arguments = listOf(navArgument("txnId") { type = NavType.LongType }),
    ) { entry ->
        val txnId = entry.arguments?.getLong("txnId") ?: 0L
        TransactionDetailRoute(
            container = container,
            transactionId = txnId,
            onBack = { nav.popBackStack() },
            onOpenMessage = { threadId, messageId ->
                // Came from that thread: just go back to it; otherwise open it focused on the SMS.
                val prev = nav.previousBackStackEntry
                if (prev?.destination?.route == MessagingRoutes.THREAD && prev.arguments?.getLong("threadId") == threadId) {
                    nav.popBackStack()
                } else {
                    nav.navigate(MessagingRoutes.thread(threadId, messageId))
                }
            },
        )
    }
    composable(
        MessagingRoutes.COMPOSE,
        arguments = listOf(
            navArgument("to") { type = NavType.StringType; defaultValue = "" },
            navArgument("body") { type = NavType.StringType; defaultValue = "" },
        ),
    ) { entry ->
        val vm = viewModel<ComposeViewModel>(factory = MessagingViewModelFactory(container))
        val to = entry.arguments?.getString("to").orEmpty()
        val body = entry.arguments?.getString("body").orEmpty()
        LaunchedEffect(to, body) {
            if (to.isNotEmpty() || body.isNotEmpty()) vm.prefill(to.split(',').filter { it.isNotBlank() }, body)
        }
        ComposeScreen(
            vm = vm,
            onBack = { nav.popBackStack() },
            onOpenThread = { threadId ->
                nav.navigate(MessagingRoutes.thread(threadId)) {
                    popUpTo(MessagingRoutes.COMPOSE) { inclusive = true }
                }
            },
        )
    }
    composable(MessagingRoutes.SEARCH) {
        val vm = viewModel<SearchViewModel>(factory = MessagingViewModelFactory(container))
        SearchScreen(
            vm = vm,
            onBack = { nav.popBackStack() },
            onOpenThread = { nav.navigate(MessagingRoutes.thread(it)) },
            onComposeTo = { nav.navigate(MessagingRoutes.compose(listOf(it))) },
        )
    }
    composable(MessagingRoutes.ARCHIVED) {
        val vm = viewModel<InboxViewModel>(key = "archived", factory = MessagingViewModelFactory(container, folder = InboxFolder.ARCHIVED))
        ArchivedScreen(vm = vm, onBack = { nav.popBackStack() }, onOpenThread = { nav.navigate(MessagingRoutes.thread(it)) })
    }
    composable(MessagingRoutes.SPAM) {
        val vm = viewModel<InboxViewModel>(key = "spam", factory = MessagingViewModelFactory(container, folder = InboxFolder.SPAM_BLOCKED))
        SpamBlockedScreen(vm = vm, onBack = { nav.popBackStack() }, onOpenThread = { nav.navigate(MessagingRoutes.thread(it)) })
    }
}
