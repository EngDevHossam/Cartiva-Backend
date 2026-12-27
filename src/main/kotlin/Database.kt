import com.auth0.jwt.JWT
import com.auth0.jwt.algorithms.Algorithm
import com.google.gson.Gson
import com.zaxxer.hikari.HikariDataSource
import java.security.MessageDigest
import java.sql.*
import java.time.Instant
import java.util.UUID
import org.mindrot.jbcrypt.BCrypt

val gson = Gson()

fun env(key: String) = requireNotNull(System.getenv(key)) { "Set $key" }

val pool by lazy {
    HikariDataSource().apply {
        jdbcUrl = env("JDBC_URL")
        username = env("DB_USER")
        password = env("DB_PASSWORD")
        maximumPoolSize = 8
    }
}
val algorithm by lazy { Algorithm.HMAC256(env("JWT_SECRET").also { require(it.length >= 32) }) }

fun <T> transaction(block: Connection.() -> T): T =
    pool.connection.use { db ->
        db.autoCommit = false
        try {
            val value = db.block()
            db.commit()
            value
        } catch (t: Throwable) {
            db.rollback()
            throw t
        }
    }

fun Connection.statement(sql: String, args: Array<out Any>) =
    prepareStatement(sql).apply { args.forEachIndexed { index, arg -> setObject(index + 1, arg) } }

fun Connection.runSql(sql: String, vararg args: Any) =
    statement(sql, args).use { it.executeUpdate() }

fun <T> Connection.rows(sql: String, vararg args: Any, read: (ResultSet) -> T): List<T> =
    statement(sql, args).use {
        it.executeQuery().use { rs -> buildList { while (rs.next()) add(read(rs)) } }
    }

data class Product(
    val id: Int,
    val title: String,
    val category: String,
    val thumbnail: String,
    val description: String,
    val cents: Long,
)

data class Line(val item: Product, val count: Int)

data class Order(val reference: String, val lines: List<Line>, val method: String, val time: Long)

data class Basket(val lines: List<Line>, val saved: Set<Int>, val orders: List<Order>)

data class Credentials(val username: String, val password: String)

data class Tokens(val username: String, val access: String, val refresh: String)

class Problem(val status: Int, val reason: String) : RuntimeException(reason)

fun deny(): Nothing = throw Problem(401, "Sign in again")

fun tokenHash(token: String) = MessageDigest.getInstance("SHA-256").digest(token.toByteArray())

fun authorize(header: String?): String {
    if (header == null || !header.startsWith("Bearer ")) deny()
    return try {
        JWT.require(algorithm)
            .withIssuer("cartiva")
            .build()
            .verify(header.removePrefix("Bearer "))
            .subject ?: deny()
    } catch (e: com.auth0.jwt.exceptions.JWTVerificationException) {
        deny()
    }
}

fun Connection.tokens(user: String): Tokens {
    val refresh = UUID.randomUUID().toString() + UUID.randomUUID()
    runSql("insert into sessions values(?,?,now()+interval '30 days')", tokenHash(refresh), user)
    val access =
        JWT.create()
            .withIssuer("cartiva")
            .withSubject(user)
            .withExpiresAt(Instant.now().plusSeconds(900))
            .sign(algorithm)
    return Tokens(user, access, refresh)
}

fun Connection.authenticate(c: Credentials, register: Boolean): Tokens {
    val name = c.username.lowercase().trim()
    require(
        name.matches(Regex("[a-z0-9_]{3,32}")) &&
            name != "guest" &&
            c.password.length >= 8 &&
            c.password.toByteArray().size <= 72
    )
    if (register) {
        if (
            runSql(
                "insert into accounts values(?,?) on conflict do nothing",
                name,
                BCrypt.hashpw(c.password, BCrypt.gensalt(11)),
            ) == 0
        )
            throw Problem(409, "Username taken")
    } else {
        val hash =
            rows("select password from accounts where name=?", name) { it.getString(1) }
                .singleOrNull() ?: deny()
        if (!BCrypt.checkpw(c.password, hash)) deny()
    }
    return tokens(name)
}

fun Connection.rotate(token: String): Tokens {
    val user =
        rows(
                "delete from sessions where digest=? and expires>now() returning owner",
                tokenHash(token),
            ) {
                it.getString(1)
            }
            .singleOrNull() ?: deny()
    return tokens(user)
}

fun initialize() {
    algorithm
    transaction {
        createStatement().use {
            it.execute(
                """
 create table if not exists accounts(name text primary key,password text not null);
 create table if not exists sessions(digest bytea primary key,owner text references accounts,expires timestamptz not null);
 create table if not exists products(id int primary key,position int not null,document jsonb not null);
 create table if not exists carts(owner text references accounts,product int references products,qty int check(qty between 1 and 99),primary key(owner,product));
 create table if not exists favorites(owner text references accounts,product int references products,primary key(owner,product));
 create table if not exists receipts(owner text references accounts,ref text primary key,document jsonb not null,paid boolean not null);
 """
            )
        }
        val products =
            gson.fromJson(
                Product::class.java.getResource("/catalog.json")!!.readText(),
                Array<Product>::class.java,
            )
        products.forEachIndexed { i, p ->
            runSql(
                "insert into products values(?,?,?::jsonb) on conflict(id) do update set position=excluded.position,document=excluded.document",
                p.id,
                i,
                gson.toJson(p),
            )
        }
    }
}

fun ResultSet.product() = gson.fromJson(getString(1), Product::class.java)

fun Connection.basket(user: String) =
    Basket(
        rows(
            "select p.document,c.qty from carts c join products p on p.id=c.product where owner=? order by product",
            user,
        ) {
            Line(it.product(), it.getInt(2))
        },
        rows("select product from favorites where owner=?", user) { it.getInt(1) }.toSet(),
        rows(
            "select document from receipts where owner=? and paid order by (document->>'time')::bigint desc",
            user,
        ) {
            gson.fromJson(it.getString(1), Order::class.java)
        },
    )

fun Connection.lock(user: String) {
    rows("select name from accounts where name=? for update", user) { it.getString(1) }
}

fun Connection.replace(user: String, b: Basket) {
    lock(user)
    require(b.lines.size <= 100 && b.saved.size <= 100)
    runSql("delete from carts where owner=?", user)
    runSql("delete from favorites where owner=?", user)
    b.lines.forEach {
        require(it.count in 1..99)
        runSql("insert into carts values(?,?,?)", user, it.item.id, it.count)
    }
    b.saved.forEach { runSql("insert into favorites values(?,?)", user, it) }
}
