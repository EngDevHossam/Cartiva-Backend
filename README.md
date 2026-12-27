# Cartiva API

[Android app and screenshots](https://github.com/EngDevHossam/Cartiva) · [Backend CI](https://github.com/EngDevHossam/Cartiva-Backend/actions)

Kotlin · Ktor CIO · PostgreSQL 16 · HikariCP · Stripe Checkout (test only)

This is a local development service for the Cartiva Android app. Sample product names, descriptions, prices and image URLs come from [DummyJSON](https://dummyjson.com/products). All prices use integer USD cents. The database seeds 23 products on startup.

## Start

Install Docker with Compose and OpenSSL. From this directory run:

```sh
sh dev.sh
curl http://localhost:8090/health
python3 smoke.py
```

The script creates a private .env if missing, generates separate random secrets, builds the server and starts PostgreSQL on an internal network. Wait for health to return ok before running the tests. Stop with `docker compose down`. The named volume keeps data between runs. The smoke suite creates disposable users and demo orders, so run it against a development database only.

For a direct JVM build use JDK 17 and `./gradlew clean build installDist`. With an empty PostgreSQL database ready, export JDBC_URL, DB_USER, DB_PASSWORD and a random JWT_SECRET of at least 32 characters and run `./gradlew run`. The direct process listens on all interfaces on port 8090. The Compose configuration publishes only to host loopback.

## HTTP contract

Send JSON. Protected routes require an Authorization header with a Bearer access token.

| Method and path | Purpose |
| --- | --- |
| GET /products?offset=0&limit=8&q=nike&category=shoes | Public paginated catalog, optional filters, limit 1–50 |
| POST /auth/register or /auth/login | username and password → username, access, refresh |
| POST /auth/refresh | Rotate a refresh token atomically |
| POST /auth/logout | Revoke a refresh token |
| GET /basket | Current lines, saved IDs and confirmed orders |
| PUT /basket | Atomically replace lines and saved IDs. Product IDs and quantities are used. Prices and orders in the body are ignored. |
| POST /orders/demo | Create a marked demo receipt from the persisted cart |
| GET /orders | Confirmed receipts for this account |
| POST /checkout | Create a hosted Stripe test session for the current cart |
| GET /status/{id} | Verify the user's session and record a paid test receipt once |

Example PUT body:

```json
{"lines":[{"item":{"id":88},"count":1}],"saved":[93],"orders":[]}
```

Passwords use bcrypt. Access tokens expire after 15 minutes. Refresh tokens are stored as digests and expire after 30 days. Signing out revokes refresh access. An existing access JWT remains valid until expiry.

## Stripe sandbox

Set STRIPE_SECRET_KEY to an sk_test_ key in .env and rerun `sh dev.sh`. Never commit it. The API rejects live keys. CHECKOUT_RETURN defaults to the emulator's host alias. In the app, sign in, add products, create checkout, open Stripe and return to verify. The server checks session ownership, amount, currency and payment status. The demo checkout needs no key.

## Scope

This is a development sandbox. No real payments, shipping or inventory reservation. Verification runs on demand. A production deployment needs HTTPS, restricted network access, request limits, monitoring, durable payment reconciliation via signed webhooks, and a migration policy. Cart writes replace the entire snapshot, so the latest successful write wins across devices.

## Local latency sample

With PostgreSQL 16.2 and the JVM service running on the same Linux host, `python3 benchmark.py` measured a median of 5.01 ms and p95 of 16.42 ms. Each of 100 sequential HTTP requests fetched and decoded the first eight products after ten warm-ups. This result describes one loopback run only. It excludes external network latency, concurrent traffic and Android rendering.
