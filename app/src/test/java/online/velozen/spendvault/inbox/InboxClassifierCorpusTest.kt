package online.velozen.spendvault.inbox

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

/** One JUnit case per labelled corpus message. */
@RunWith(Parameterized::class)
class InboxClassifierCorpusTest(private val sample: InboxCorpus.Sample) {

    @Test
    fun classifiesAsLabelled() {
        val result = classifier.classify(sample.sender, sample.body, sample.isContact)
        assertEquals("${sample.body} [reason=${result.reason}]", sample.expected, result.category)
    }

    companion object {
        private val classifier = InboxClassifier()

        @JvmStatic
        @Parameterized.Parameters(name = "{index}: {0}")
        fun data(): List<Array<Any>> = InboxCorpus.samples.map { arrayOf<Any>(it) }
    }
}
