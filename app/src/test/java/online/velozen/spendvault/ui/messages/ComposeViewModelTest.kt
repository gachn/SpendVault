package online.velozen.spendvault.ui.messages

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import online.velozen.spendvault.messaging.ContactInfo
import online.velozen.spendvault.messaging.SimInfo
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ComposeViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val contacts = FakeContacts(book = listOf(ContactInfo("Asha Rao", "+919876543210"), ContactInfo("Ravi", "9988776655")))

    @Before fun setUp() { Dispatchers.setMain(dispatcher) }
    @After fun tearDown() { Dispatchers.resetMain() }

    @Test fun isDialable() {
        assertTrue(ComposeViewModel.isDialable("+91 98765-43210"))
        assertTrue(ComposeViewModel.isDialable("121"))
        assertFalse(ComposeViewModel.isDialable("12"))
        assertFalse(ComposeViewModel.isDialable("98+765"))
        assertFalse(ComposeViewModel.isDialable("asha"))
        assertFalse(ComposeViewModel.isDialable("1234567890123456"))
    }

    @Test fun search_isDebounced() = runTest(dispatcher) {
        val vm = ComposeViewModel(FakeSms(), contacts)
        runCurrent()
        val before = contacts.searches
        vm.onQueryChange("a")
        vm.onQueryChange("as")
        vm.onQueryChange("ash")
        advanceTimeBy(ComposeViewModel.SEARCH_DEBOUNCE_MS + 1)
        runCurrent()
        assertEquals(before + 1, contacts.searches)
        assertEquals(listOf("Asha Rao"), vm.state.value.suggestions.map { it.name })
    }

    @Test fun recipients_dedupeByLastTenDigits() = runTest(dispatcher) {
        val vm = ComposeViewModel(FakeSms(), contacts)
        vm.addContact(contacts.book[0])
        vm.addRaw("9876543210")
        vm.addRaw("9988776655")
        assertEquals(listOf("Asha Rao", "9988776655"), vm.state.value.recipients.map { it.label })
        vm.removeRecipient(vm.state.value.recipients[0])
        assertEquals(1, vm.state.value.recipients.size)
    }

    @Test fun trailingComma_commitsNumber() = runTest(dispatcher) {
        val vm = ComposeViewModel(FakeSms(), contacts)
        vm.onQueryChange("9988776655,")
        assertEquals(listOf("9988776655"), vm.state.value.recipients.map { it.address })
        assertEquals("", vm.state.value.query)
    }

    @Test fun singleRecipient_sendOpensThread() = runTest(dispatcher) {
        val sms = FakeSms().apply { threadFor = { 42L } }
        val vm = ComposeViewModel(sms, contacts)
        vm.addRaw("9988776655")
        vm.onBodyChange("hello")
        assertTrue(vm.state.value.canSend)
        vm.send()
        runCurrent()
        assertEquals(ComposeEvent.OpenThread(42L), vm.eventFlow.first())
        assertEquals(1, sms.sent.size)
    }

    @Test fun pendingTypedNumber_isAddedOnSend() = runTest(dispatcher) {
        val sms = FakeSms()
        val vm = ComposeViewModel(sms, contacts)
        vm.onBodyChange("hey")
        vm.onQueryChange("9988776655")
        vm.send()
        runCurrent()
        assertEquals("9988776655", sms.sent.single().first)
    }

    @Test fun multiRecipient_sendsEach_reportsPartialFailure() = runTest(dispatcher) {
        val sms = FakeSms().apply { failFor = setOf("111222333") }
        val vm = ComposeViewModel(sms, contacts)
        vm.addRaw("9988776655")
        vm.addRaw("111222333")
        vm.onBodyChange("party at 8")
        vm.send()
        runCurrent()
        assertEquals(2, sms.sent.size)
        assertTrue(vm.eventFlow.first() is ComposeEvent.Error)
        assertEquals(ComposeEvent.Done, vm.eventFlow.first())
        assertEquals("", vm.state.value.body)
    }

    @Test fun companionMode_handsOff() = runTest(dispatcher) {
        val sms = FakeSms(direct = false)
        val vm = ComposeViewModel(sms, contacts)
        vm.addRaw("9988776655")
        vm.onBodyChange("hi")
        vm.send()
        assertEquals(ComposeEvent.SendViaSystemApp(listOf("9988776655"), "hi"), vm.eventFlow.first())
        assertTrue(sms.sent.isEmpty())
    }

    @Test fun prefill_andSimDefaults() = runTest(dispatcher) {
        val sims = listOf(SimInfo(3, "Jio", 0), SimInfo(4, "Vi", 1))
        val vm = ComposeViewModel(FakeSms(sims = sims), contacts)
        vm.prefill(listOf("9988776655", "not-a-number"), "body")
        assertEquals(listOf("9988776655"), vm.state.value.recipients.map { it.address })
        assertEquals("body", vm.state.value.body)
        assertEquals(1, vm.state.value.segments)
        assertTrue(vm.state.value.showSimPicker)
        assertEquals(3, vm.state.value.selectedSubId)
        vm.selectSim(4)
        assertEquals(4, vm.state.value.selectedSubId)
    }

    @Test fun permissionGrant_refreshesSuggestions() = runTest(dispatcher) {
        contacts.granted = false
        val vm = ComposeViewModel(FakeSms(), contacts)
        runCurrent()
        assertFalse(vm.state.value.hasContactsPermission)
        contacts.granted = true
        vm.onContactsPermissionChanged(true)
        runCurrent()
        assertTrue(vm.state.value.hasContactsPermission)
        assertEquals(2, vm.state.value.suggestions.size)
    }
}
