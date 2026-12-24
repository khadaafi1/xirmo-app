package so.xirmo.auto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UssdErrorsTest {
    @Test
    fun rejectsInvalidNumberAndNegativeRepliesEvenIfTheyContainSuccessWords() {
        assertEquals("number", UssdErrors.explain("The number is invalid")?.kind)
        assertFalse(UssdErrors.isSuccessReply("Invalid number — bundle not sent", listOf("sent", "success")))
        assertFalse(UssdErrors.isSuccessReply("Your request was not completed", listOf("completed")))
    }

    @Test
    fun acceptsConfiguredPositiveReplyButLeavesUnknownRepliesUnconfirmed() {
        assertTrue(UssdErrors.isSuccessReply("You have sent the bundle", listOf("sent")))
        assertFalse(UssdErrors.isSuccessReply("Please check your request", listOf("sent", "success")))
    }
}
