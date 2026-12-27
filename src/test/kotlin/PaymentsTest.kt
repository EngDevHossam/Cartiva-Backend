import com.google.gson.JsonObject
import org.junit.Assert.*
import org.junit.Test

class PaymentsTest {
    private fun session() =
        gson.fromJson(
            """{"payment_status":"paid","livemode":false,"currency":"usd","amount_total":7999}""",
            JsonObject::class.java,
        )

    @Test
    fun acceptsExactTestPayment() {
        assertTrue(confirmed(session(), 7999))
    }

    @Test
    fun rejectsWrongPrice() {
        assertFalse(confirmed(session(), 1))
    }

    @Test
    fun ignoresUnpaidCheckout() {
        assertFalse(confirmed(session().apply { addProperty("payment_status", "unpaid") }, 7999))
    }

    @Test
    fun rejectsLiveCharges() {
        assertFalse(confirmed(session().apply { addProperty("livemode", true) }, 7999))
    }

    @Test
    fun rejectsIncorrectCurrency() {
        assertFalse(confirmed(session().apply { addProperty("currency", "eur") }, 7999))
    }

    @Test
    fun rejectsMissingFields() {
        assertFalse(confirmed(JsonObject(), 7999))
    }
}
