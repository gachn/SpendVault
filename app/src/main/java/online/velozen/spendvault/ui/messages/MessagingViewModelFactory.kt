package online.velozen.spendvault.ui.messages

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import online.velozen.spendvault.di.AppContainer
import online.velozen.spendvault.ui.offers.OffersViewModel
import online.velozen.spendvault.ui.txn.RoomSmartTxnStore

/** Builds the messaging ViewModels from [AppContainer]; thread / folder arguments per instance. */
class MessagingViewModelFactory(
    private val container: AppContainer,
    private val threadId: Long = 0L,
    private val folder: InboxFolder = InboxFolder.INBOX,
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T = when {
        modelClass.isAssignableFrom(InboxViewModel::class.java) -> InboxViewModel(container.conversationStore, folder)
        modelClass.isAssignableFrom(ConversationViewModel::class.java) ->
            ConversationViewModel(
                threadId, container.conversationStore, container.smsGateway,
                RoomSmartTxnStore(container.database),
            )
        modelClass.isAssignableFrom(ComposeViewModel::class.java) -> ComposeViewModel(container.smsGateway, container.contactsGateway)
        modelClass.isAssignableFrom(SearchViewModel::class.java) -> SearchViewModel(container.conversationStore, container.contactsGateway)
        modelClass.isAssignableFrom(OffersViewModel::class.java) -> OffersViewModel(container.conversationStore)
        else -> error("Unknown ViewModel: ${modelClass.name}")
    } as T
}
