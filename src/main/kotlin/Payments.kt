import com.google.gson.JsonObject
import java.net.URI
import java.net.URLEncoder
import java.net.http.*
import java.sql.Connection
import java.time.Duration
import java.util.UUID

private val client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build()

private fun encode(s: String) = URLEncoder.encode(s, Charsets.UTF_8)

private fun stripe(path: String, fields: Map<String, String>? = null): JsonObject {
    val key =
        System.getenv("STRIPE_SECRET_KEY")?.takeIf { it.startsWith("sk_test_") }
            ?: throw Problem(503, "Stripe sandbox not configured")
    val request =
        HttpRequest.newBuilder(URI.create("https://api.stripe.com/v1/checkout/sessions" + path))
            .timeout(Duration.ofSeconds(15))
            .header("Authorization", "Bearer $key")
    if (fields != null)
        request
            .header("Content-Type", "application/x-www-form-urlencoded")
            .POST(
                HttpRequest.BodyPublishers.ofString(
                    fields.entries.joinToString("&") { encode(it.key) + "=" + encode(it.value) }
                )
            )
    val result = client.send(request.build(), HttpResponse.BodyHandlers.ofString())
    if (result.statusCode() != 200) throw Problem(502, "Stripe unavailable")
    return gson.fromJson(result.body(), JsonObject::class.java)
}

fun Connection.begin(user: String, demo: Boolean): Any {
    lock(user)
    val lines = basket(user).lines
    require(lines.isNotEmpty())
    if (demo) {
        val order = Order(UUID.randomUUID().toString(), lines, "Demo", System.currentTimeMillis())
        runSql(
            "insert into receipts values(?,?,?::jsonb,true)",
            user,
            order.reference,
            gson.toJson(order),
        )
        runSql("delete from carts where owner=?", user)
        return basket(user)
    }
    val back = System.getenv("CHECKOUT_RETURN") ?: "http://10.0.2.2:8090/return"
    val values =
        mutableMapOf(
            "mode" to "payment",
            "success_url" to back,
            "cancel_url" to back,
            "payment_method_types[0]" to "card",
        )
    lines.forEachIndexed { index, line ->
        val prefix = "line_items[$index]"
        values["$prefix[quantity]"] = line.count.toString()
        values["$prefix[price_data][unit_amount]"] = line.item.cents.toString()
        values["$prefix[price_data][currency]"] = "usd"
        values["$prefix[price_data][product_data][name]"] = line.item.title
    }
    val response = stripe("", values)
    val id = response["id"].asString
    val order = Order(id, lines, "Stripe test", System.currentTimeMillis())
    runSql("insert into receipts values(?,?,?::jsonb,false)", user, id, gson.toJson(order))
    return mapOf("id" to id, "url" to response["url"].asString)
}

fun Connection.verify(user: String, id: String): Any {
    lock(user)
    val (order, already) =
        rows("select document,paid from receipts where owner=? and ref=? for update", user, id) {
                gson.fromJson(it.getString(1), Order::class.java) to it.getBoolean(2)
            }
            .singleOrNull() ?: throw Problem(404, "Unknown checkout")
    val amount = order.lines.sumOf { it.count * it.item.cents }
    if (!already) {
        val response = stripe("/$id")
        val paid = confirmed(response, amount)
        if (!paid) return mapOf("paid" to false, "amount" to amount)
        runSql("update receipts set paid=true where ref=?", id)
        if (basket(user).lines == order.lines) runSql("delete from carts where owner=?", user)
    }
    return mapOf("paid" to true, "amount" to amount)
}

internal fun confirmed(response: JsonObject, amount: Long): Boolean =
    response["livemode"]?.asBoolean == false &&
        response["currency"]?.asString == "usd" &&
        response["payment_status"]?.asString == "paid" &&
        response["amount_total"]?.asLong == amount
