import com.google.gson.JsonObject
import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.cio.*
import io.ktor.server.engine.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import java.sql.Connection
import kotlinx.coroutines.*

fun main() {
    initialize()
    embeddedServer(CIO, host = "0.0.0.0", port = 8090) {
            routing {
                get("/health") { call.respondText("ok") }
                get("/return") { call.respondText("Return to Cartiva and tap Verify payment.") }
                get("/products") {
                    val params = call.request.queryParameters
                    val skip = params["offset"]?.toIntOrNull()?.coerceAtLeast(0) ?: 0
                    val size = params["limit"]?.toIntOrNull()?.coerceIn(1, 50) ?: 12
                    val q = params["q"].orEmpty()
                    val cat = params["category"].orEmpty()
                    call.json {
                        rows(
                            "select document from products where document->>'title' ilike ? and (?='' or document->>'category'=?) order by position limit ? offset ?",
                            "%$q%",
                            cat,
                            cat,
                            size,
                            skip,
                        ) {
                            it.product()
                        }
                    }
                }
                for (op in listOf("register", "login")) post("/auth/$op") {
                    val body = call.receiveText()
                    call.json {
                        authenticate(gson.fromJson(body, Credentials::class.java), op == "register")
                    }
                }
                post("/auth/refresh") {
                    val body = call.receiveText()
                    call.json {
                        rotate(gson.fromJson(body, JsonObject::class.java)["refresh"].asString)
                    }
                }
                post("/auth/logout") {
                    val body = call.receiveText()
                    call.json {
                        runSql(
                            "delete from sessions where digest=?",
                            tokenHash(
                                gson.fromJson(body, JsonObject::class.java)["refresh"].asString
                            ),
                        )
                        mapOf("ok" to true)
                    }
                }
                get("/basket") { call.account { basket(it) } }
                put("/basket") {
                    val body = call.receiveText()
                    call.account {
                        replace(it, gson.fromJson(body, Basket::class.java))
                        basket(it)
                    }
                }
                get("/orders") { call.account { basket(it).orders } }
                post("/orders/demo") { call.account { begin(it, true) } }
                post("/checkout") { call.account { begin(it, false) } }
                get("/status/{id}") {
                    val id = call.parameters["id"].orEmpty()
                    call.account { verify(it, id) }
                }
            }
        }
        .start(wait = true)
}

private suspend fun ApplicationCall.account(block: Connection.(String) -> Any) {
    val bearer = request.headers["Authorization"]
    json { block(authorize(bearer)) }
}

private suspend fun ApplicationCall.json(block: Connection.() -> Any) {
    try {
        val answer = withContext(Dispatchers.IO) { gson.toJson(transaction(block)) }
        respondText(answer, ContentType.Application.Json)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Problem) {
        respondText(e.reason, status = HttpStatusCode.fromValue(e.status))
    } catch (e: Exception) {
        val code =
            if (e is java.io.IOException || e is java.sql.SQLTransientException)
                HttpStatusCode.ServiceUnavailable
            else HttpStatusCode.BadRequest
        application.environment.log.warn("Request failed: " + e.javaClass.simpleName)
        respondText("Request failed", status = code)
    }
}
