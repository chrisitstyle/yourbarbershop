# YourBarbershop 💈

A comprehensive barbershop management application built as a Bachelor's Degree Thesis project. YourBarbershop streamlines daily operations for barbershop owners, from appointment scheduling to service management.

## ✨ Features

The application provides comprehensive management tools:

- **User Management** - Handle customer profiles and administrator accounts
- **Appointment System** - Schedule and manage customer visits efficiently
- **Service Catalog** - Manage prices, service durations and technical buffers
- **Order Processing** - Track service orders and customer history
- **Secure Authentication** - Short-lived JWT access tokens with refresh tokens stored in secure HttpOnly cookies and password hashing
- **Passwordless Email OTP Login** - Users can sign in with a short-lived one-time code delivered by email
- **Bot Protection** - Integrated Google reCAPTCHA v2 to secure registration and password recovery flows.
- **Role-Based Access Control** - Two roles: administrators and users (customers)
- **Photo Gallery** - Showcase barber portfolio and work examples stored in Supabase
- **Password Recovery** - Secure password reset functionality
- **Guest Orders** - Allow non-registered customers to book appointments
- **Stripe Online Payments & Refunds** - Secure online card and BLIK payments via Stripe Checkout, webhook-based payment confirmation, payment retry links, automated refunds for administrator-cancelled reservations, and refund status reconciliation
- **Payment Management** - Store payment method, payment status, Stripe Checkout Session ID, Payment Intent ID, amount, currency, and paid timestamp in a dedicated `payment` table
- **Refund History Dashboard** - View refund statistics, filter refund records, search by reservation ID, and inspect refund details
- **Email Notifications System** - Automated appointment notifications, payment links, login codes, and successful refund confirmations
- **Automated Database Migrations** - Robust schema management and versioning with **Flyway**.
- **Integration Testing** - Robust testing suite ensuring system reliability using **Testcontainers**.

## 📋 Roadmap

- [x] Password reset functionality
- [x] Email notifications system
- [x] reCAPTCHA Bot Protection
- [x] Passwordless email OTP login
- [x] Stripe Checkout online payments
- [ ] Customizable user avatars
- [ ] SMS appointment reminders
- [ ] Analytics dashboard

## 🛠️ Technologies

### Backend

- **Java 25** - LTS version
- **Spring Boot 4.0.6**
- **Flyway** - Database migrations and schema versioning
- **Valkey (Redis)** - Stores cached offers and orders, short-lived email login codes (hashes only), and request counters
- **OAuth2, JWT & Refresh Tokens** - Secure authentication with external providers, short-lived access tokens, and HttpOnly refresh-token cookies
- **Google reCAPTCHA API** - Server-side validation of user interactions
- **Stripe API** - Online card and BLIK payments with Stripe Checkout and webhook-based payment status updates
- **Gradle** - Build automation tool
- **MySQL** - Relational database management
- **Lombok** - Reduce boilerplate code

### Frontend

- **React** - Modern UI library
- **Bootstrap** - Responsive design framework
- **Vite** - Fast build tool and development server
- **Package Manager** - pnpm
- **State & Data Fetching** - TanStack Query, React Context
- **Testing** - Vitest & RTL
- **React Google reCAPTCHA** - Component for easy reCAPTCHA integration

### Infrastructure

- **Docker** - Containerization for easy deployment using custom multi-stage builds (_DockerFileBackend_, _DockerFileFrontend_)
- **Testcontainers** - Used for spinning up real Docker containers (MySQL, Redis/Valkey) during integration tests to ensure environment parity
- **WireMock** - Used for testing Stripe integration scenarios without calling the real Stripe API
- **Supabase** - Cloud storage for barber portfolio images and photo gallery
- **SonarQube Community Build** - Local static code analysis, security checks, test coverage, duplication detection and Quality Gate verification

## Date and Time Handling

- Appointment times (`visitDate`) are local to the salon in `Europe/Warsaw` (`TimeConfig.BUSINESS_ZONE`). Send and display them without an offset, for example `2026-12-15T11:30:00`. Creation requires a time strictly after the salon's current local time. New and rescheduled visits for customers, guests and administrators are allowed through December 31 of the next calendar year, inclusive. The horizon advances at midnight on January 1 in Warsaw. Existing appointments beyond it can still be viewed, edited without changing their start, or cancelled under the usual rules.
- JSON request bodies accept only the documented text formats: `yyyy-MM-ddTHH:mm` with optional seconds and fraction for local times and `yyyy-MM-dd` for dates. A `Z` suffix, an offset, a zone name, an array, a number, surrounding spaces or a date with a time where only a date is expected returns HTTP 400 and changes nothing. Blank text counts as a missing value. Booking rules, such as the time grid, are checked separately. The rules are defined in `DateTimeJacksonConfig`.
- Dates in URL parameters use only `yyyy-MM-dd`, and the month of monthly availability uses `yyyy-MM`, regardless of `Accept-Language` or the server's default locale. A localized date such as `05.02.2026` or `2/5/26`, a `Z` suffix, an offset, a time, surrounding spaces or a nonexistent date returns HTTP 400 that names the parameter. Earlier versions accepted localized dates when previewing a move, and ignored `Z` and offsets in the other date parameters.
- **Compatibility:** earlier versions ignored a `Z` suffix, so `11:00:00Z` was booked as 11:00 in Warsaw, and also accepted arrays. In new requests, convert such values to Warsaw time and send them without an offset. Retrying an older request that contained `Z` or an array returns HTTP 400 instead of the stored result. To repeat that request, keep its `Idempotency-Key`, the local time that was booked and all other data: `11:00:00Z` becomes `11:00:00`, without converting the hour. A different local time or other changed data is a different request and returns HTTP 409. The result of a repeated request depends on the operation, as described in [Idempotency of bookings and moves](#idempotency-of-bookings-and-moves).
- Use the injected UTC `Clock` for the current instant. Convert it to the salon zone for local comparisons and presentation. Payment deadlines, retry windows, refunds and token expiry use instants or elapsed durations. Payment emails display deadlines in Warsaw time.
- Hibernate binds local appointment, order, payment and idempotency timestamps directly as `LocalDateTime` to MySQL `DATETIME` or `DATETIME(6)`. This preserves local fields even during a daylight saving gap in the server's default zone. Existing rows are read as stored. Verify their original time convention before any migration.
- A local time alone cannot distinguish the two occurrences of a repeated hour. The future check compares local values and does not check whether a time exists during a clock change.

The frontend uses the same Warsaw calendar for the earliest booking day, elapsed slots and opening hours. It preserves offset-free order and visit fields, including during a daylight saving transition in the browser's zone. It displays instants (payment deadlines, refunds, incidents and audit events) in Warsaw time. Audit entries also show the zone and the UTC offset at the event. The payment countdown uses the difference between the server time and the stored deadline. See the [frontend time-zone tests](frontend/README.md#date-and-time-handling).

To reproduce the JVM daylight saving gap regression, run `./gradlew test --tests '*TimeConfigTest' --tests '*LocalDateTimePersistenceIntegrationTest'` from `backend` with `JAVA_TOOL_OPTIONS=-Duser.timezone=America/New_York` scoped to that invocation. Repeat with `UTC`, `Europe/Warsaw` and `Asia/Tokyo`.

### Salon opening hours

The backend reads `salon.opening-hours.days.<day>` from `backend/src/main/resources/application.properties` in Warsaw local time. Monday through Friday run from 09:00 to 20:00, Saturday from 10:00 to 18:00 and Sunday is closed.

Configure all seven days by English name. Set both `open` and `close` in `HH:mm` on five-minute boundaries, with opening before closing. For a closed day set only `closed=true`. The application rejects incomplete or inconsistent schedules at startup.

`SalonOpeningHoursService.hoursFor(date)` returns the schedule for a local date. `isWithinOpeningHours(start, end)` checks a positive interval including any technical buffer. It may start at opening and end exactly at closing. This internal check is independent of slot occupancy and the current time. Reservation writes and availability use this service; frontend opening hours remain unchanged.

## 🚀 Getting Started

### Prerequisites

- Java 25 JDK
- Node.js
- MySQL 8.0+
- Valkey server (Docker files provide)
- Supabase account (for photo storage)
- Google reCAPTCHA Keys (Site Key and Secret Key)
- Stripe account and test API keys
- Stripe CLI (recommended for local webhook testing)
- Docker (optional)

### Installation

**1. Clone the repository**

```bash
git clone https://github.com/chrisitstyle/yourbarbershop.git
cd yourbarbershop
```

**2. Database Initialization**

YourBarbershop uses **Flyway** for automatic database setup. You no longer need to manually import SQL dumps.

- **Fresh Docker environment:** Configure the root `.env` from `.env_example` and run `docker compose up -d --build`. On an empty MySQL volume, the image creates the database selected by `MYSQL_DATABASE` (default `yourbarbershop`). Flyway creates the tables and the dev profile loads sample data.

- **Manual:** Create an empty database named `yourbarbershop`. On application startup, Flyway will detect the empty database and run all migrations found in `src/main/resources/db/migration`.

```bash
# Create MySQL database
mysql -u root -p
CREATE DATABASE yourbarbershop;
```

> **Note**: The SQL dump includes sample users for testing:
>
> - **Admin**: `admin@test.com` / `test1234`
> - **User (Customer)**: `johndoe@example.com` / `test1234`

Only the `dev` profile adds repeatable migrations from `db/dev-migration` to populate sample users and orders. Keep local and production databases separate. See [Spring Boot configuration](#spring-boot-configuration) for migration and profile defaults.

**3. Configure Supabase**

```bash
# Create a Supabase project at https://supabase.com
# Create a storage bucket for portfolio images
# Copy your Supabase Project URL, Public API Key, and CDN URL from storage
```

**4. Configure OAuth2 Providers (Google & GitHub)**

To enable social login, you need to create OAuth applications on both platforms and get your Client IDs and Secrets:

**For Google OAuth:**

- Go to the [Google Cloud Console](https://console.cloud.google.com).

- Create a new project and navigate to APIs & Services > Credentials.

- Click Create Credentials > OAuth client ID (Choose "Web application").

- Add the following to Authorized redirect URIs: `http://localhost:8080/login/oauth2/code/google`

- Copy the generated Client ID and Client Secret.

**For GitHub OAuth:**

- Go to your GitHub account Settings > Developer settings > OAuth Apps.

- Click New OAuth App.

- Set the Homepage URL to your frontend (e.g., `http://localhost:3000`).

- Set the Authorization callback URL to: `http://localhost:8080/login/oauth2/code/github`

- Copy the Client ID and generate a Client Secret. <br> <br>

**5. Configure Google reCAPTCHA v2**

To enable bot protection, you need to generate API keys from Google:

- Go to [Google reCAPTCHA Admin Console](https://www.google.com/recaptcha/admin).
- Register a new site, select **reCAPTCHA v2** ("I'm not a robot" checkbox).
- Add _localhost_ to the list of allowed domains.
- Copy your **Site Key** and **Secret Key**.

**6. Configure Stripe Payments**

To enable online card and BLIK payments, create or use a Stripe account in test mode and copy your test **Secret key** from the Stripe Dashboard.

Enable BLIK under **Settings → Payments → Payment methods** for the relevant sandbox account and configuration. Configure the event destination for `POST /stripe/webhook` to send `checkout.session.completed`, `checkout.session.expired`, `payment_intent.succeeded`, `payment_intent.payment_failed`, `refund.created`, `refund.updated` and `refund.failed`. Configure API v1 snapshot events and use the signing secret for that destination. For a matched local payment the handler requires `data.object.payment_method_types` to contain its single configured method. BLIK confirms immediately, so the delayed-method Checkout events are unnecessary. [BLIK in Checkout](https://docs.stripe.com/payments/blik/accept-a-payment?payment-ui=checkout) · [Checkout fulfillment](https://docs.stripe.com/checkout/fulfillment)

For a local sandbox, follow [Local Stripe CLI](#local-stripe-cli) to configure the listener signing secret before starting the backend. The Make listener masks secrets.

**7. Configure environment variables**

**Backend configuration** - For local Gradle or IntelliJ runs, copy [backend/.env_example](backend/.env_example) to `backend/.env` and fill in the required values. Docker Compose uses the [root template](.env_example) instead. Keep credentials out of version control, command arguments, browser variables and logs.

### Spring Boot configuration

Spring Boot loads `application.properties` and applies the active profile's overrides. Activate exactly one environment. The executable application accepts `dev` or `prod`. Missing, unknown and combined profiles are rejected, including `dev,prod` in either order. Setting `spring.profiles.default` alone does not select an active profile.

**JPA and HTTP responses** - Open Session in View is disabled (`spring.jpa.open-in-view=false`) in both runtime and test configuration. Services must prepare DTOs with all data needed for serialization. Fetch required lazy associations in the repository query or map them within the service transaction. Pass IDs or independent values to asynchronous listeners. Keep Stripe HTTP calls outside database transactions.

**Startup checks** - The application entry point registers an `ApplicationContextInitializer`. It checks effective settings after Config Data, OS variables and command-line overrides have been applied. Failures in these checks stop the backend before it creates a database pool, runs Flyway, initializes Hibernate or starts scheduled jobs. The Docker entry point still waits for the database TCP port before launching Java.

- In `dev` and `prod`, startup checks the active profile, required credentials, JWT key encoding and length, Stripe API key mode and the constraints on `JwtProperties`, `RefreshTokenProperties` and `PaymentLinkProperties`. These include positive lifetimes, refresh cookie compatibility and a non-blank payment link URL.
- In `prod`, the initializer also enforces the production safeguards and URL rules below.
- Other constraints, including checkout reconciliation intervals and batch sizes, are checked when Spring creates the corresponding configuration beans. These errors can surface after Flyway has run. Startup checks do not verify external credentials or service availability.

Only the test classpath registers the test initializer through `META-INF/spring.factories`. It accepts `test` or `integration-test` and checks configured Stripe API keys. The executable JAR rejects both test profiles. Use Gradle for tests.

| Environment | SQL output | OpenAPI and Swagger UI | Flyway locations | Refresh cookie Secure / SameSite | Checkout / refund jobs |
| --- | --- | --- | --- | --- | --- |
| `dev` | On | On | Core + sample data | false / Lax | On / On |
| `prod` | Off | Off | Core | true / None | On / Off |
| `test` | Off | Off | Core | true / None | Off / Off |
| `integration-test` | On | On | Core | true / None | Off / Off |

Core migrations live in `db/migration`. Runtime profiles use Flyway baseline-on-migrate and Hibernate validation. Compose overrides Hibernate DDL mode to `none`. Test resources shadow the runtime `application.properties` on the test classpath. They select `test` by default, disable baseline and SQL scripts, and use isolated JWT settings. Integration tests select `integration-test`, load fixtures with `@Sql` and exercise Swagger and OpenAPI over HTTP. Testcontainers provides MySQL and Valkey, and WireMock tests override the local Stripe endpoint. Individual reconciliation tests enable their jobs explicitly.

**Required runtime settings**

| Service | Variables and setup |
| --- | --- |
| MySQL | Set `MYSQL_USERNAME` and `MYSQL_PASSWORD` locally. Compose uses `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD` and `MYSQL_ROOT_PASSWORD`. Use credentials for an existing database account. |
| JWT | Set `JWT_SECRET_KEY` to a Base64-encoded key with at least 256 bits of random material. |
| Gmail SMTP | Set `MAIL_USERNAME` and `MAIL_PASSWORD` using a [Google App Password](https://myaccount.google.com/apppasswords). The backend uses port 587 and STARTTLS. |
| Google and GitHub | Set `GOOGLE_CLIENT_ID`, `GOOGLE_CLIENT_SECRET`, `GITHUB_CLIENT_ID` and `GITHUB_CLIENT_SECRET`. |
| reCAPTCHA | Set `GOOGLE_RECAPTCHA_SECRET` on the backend. |
| Stripe | Set `STRIPE_SECRET_KEY` and the separate signing secret `STRIPE_WEBHOOK_SECRET`. Use test credentials for local development. |
| Payment retries | Set `PAYMENT_LINK_SECRET` to a separate, long random value. |

**Stripe key modes**

| Environment | Accepted API keys |
| --- | --- |
| `dev`, `test`, `integration-test` | Test secret or restricted keys with the `sk_test_` or `rk_test_` prefix. A test slice without Stripe can omit the key. |
| `prod` | Live keys with the `sk_live_` or `rk_live_` prefix. To verify a deployment with a test key, explicitly set `STRIPE_ALLOW_TEST_KEYS=true` and remove it after verification. |

Production uses `https://api.stripe.com`. Startup checks the key format locally without making a Stripe request. The webhook signing secret is separate and must match the configured endpoint. Keep payment data for test and live modes in separate databases.

**Production safeguards**

- Keep `REFRESH_COOKIE_SECURE=true` and `REFRESH_COOKIE_SAME_SITE=None` for cross-site HTTPS refresh requests. The cookie remains HttpOnly and scoped to `/auth`.
- Leave Swagger UI, OpenAPI and SQL output disabled. Enable Flyway with only `classpath:db/migration`. Use `validate` or `none` for Hibernate DDL mode and remove native schema generation overrides.
- Public URLs must be absolute HTTPS URLs with a host and no embedded credentials. Startup rejects localhost, loopback and unspecified addresses and ambiguous IP literals. Private IP ranges are allowed. The checks do not resolve DNS or verify public reachability. Internal MySQL and Valkey hosts can still use localhost.

**Production URLs**

- In `prod`, set `PUBLIC_BACKEND_URL` to the public HTTPS backend base without a trailing slash. Register `${PUBLIC_BACKEND_URL}/login/oauth2/code/google` and `${PUBLIC_BACKEND_URL}/login/oauth2/code/github` with the respective providers. Local callbacks use the request base URL.
- Set `FRONTEND_URL` to the HTTPS payment frontend base without a trailing slash, or supply all three complete URLs below. Only `dev` defaults to `http://localhost:3000`. In production a supplied base is always checked, even if all three URLs are overridden. Omit query strings, fragments and trailing slashes from base URLs, including `PAYMENT_LINK_URL`. These settings do not grant browser trust or change OAuth2 redirects to the frontend.

| Override | Default relative to `FRONTEND_URL` |
| --- | --- |
| `STRIPE_SUCCESS_URL` | `/payment/success` |
| `STRIPE_CANCEL_URL` | `/payment/cancel` |
| `PAYMENT_LINK_URL` | `/payment` (the backend appends the signed token) |

**Client address and reverse proxy**

Request limits and stored refresh tokens use the client address reported by Tomcat. By default (`FORWARD_HEADERS_STRATEGY=none`) this is the address of the TCP connection, and `X-Forwarded-For`, `X-Forwarded-Proto`, `X-Forwarded-Host` and similar headers are ignored in every profile, including on cloud platforms that Spring Boot detects.

| Deployment | Settings |
| --- | --- |
| Clients connect directly to the backend | None. Keep the defaults. |
| Behind a trusted reverse proxy or load balancer | `FORWARD_HEADERS_STRATEGY=native` and `TRUSTED_PROXY_CIDRS` with the addresses from which the proxies connect to the backend |

```properties
FORWARD_HEADERS_STRATEGY=native
TRUSTED_PROXY_CIDRS=192.0.2.10/32,2001:db8::10/128
```

The addresses above are examples. The variables set `server.forward-headers-strategy` and `server.tomcat.remoteip.internal-proxies`. Separate entries with commas and write a single address as `/32` (IPv4) or `/128` (IPv6). No network is trusted by default, not even a private one. In every profile, startup rejects `native` without a valid list: empty lists or entries, host names, regular expressions, addresses without a prefix length and `/0` ranges. List only the proxies: every host in a wider range can choose its own client address. With several proxies in a row, list all of them.

Requirements for the proxy:

- Append the address of the connecting client to `X-Forwarded-For`, or replace the header with it. Never pass on the client's value unchanged.
- Set `X-Forwarded-Proto` and `X-Forwarded-Host` itself, and `X-Forwarded-Port` if the public port is not 80 or 443. Remove these headers from client requests if the proxy does not set them.
- Allow access to the backend port only from the proxy.

For Nginx:

```nginx
proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
proxy_set_header X-Forwarded-Proto $scheme;
proxy_set_header X-Forwarded-Host $host;
proxy_set_header X-Forwarded-Port $server_port;
```

**If the backend is behind a proxy and these settings are missing or list the wrong address, all clients share the proxy's address and therefore one request limit**, for example five logins per five minutes for everybody. After a deployment, log in from two networks and check that `refresh_token.ip_address` contains the two public addresses. Docker can have the same effect without a proxy: depending on the host's networking, a published port can report the Docker gateway as the client.

With `native`, `X-Forwarded-Proto: https` also marks requests as secure: `Location` headers contain the public HTTPS address, the OAuth2 session cookie is `Secure`, and responses include `Strict-Transport-Security`. With `none` behind an HTTPS proxy, `Location` contains the address used by the proxy. Refresh cookies, production OAuth2 callbacks, CORS and CSRF checks depend only on their own settings.

In `prod`, startup also rejects:

- a strategy other than `none` or `native`, including `framework`, which trusts every sender, and an empty value;
- `server.tomcat.remoteip` proxy or header settings without `native`.

**JWT, refresh tokens and payment links**

In `dev` and `prod`, omit a lifetime setting to use its default. Each configured lifetime must be a positive Spring Boot duration. Bare numbers use the units below. Explicit units such as `30m` and ISO-8601 durations such as `PT1H` are also supported.

| Variable | Spring property | Default |
| --- | --- | --- |
| `JWT_ACCESS_EXPIRATION_MINUTES` | `application.security.jwt.access-token-lifetime` | 15 minutes |
| `JWT_EXPIRATION_HOURS` (legacy) | `application.security.jwt.token-lifetime` | 8 hours |
| `REFRESH_TOKEN_DAYS` | `application.security.refresh-token-days` | 14 days |
| `PAYMENT_LINK_VALIDITY_HOURS` | `payment.link-validity-hours` | 24 hours |

`REFRESH_COOKIE_SECURE` and `REFRESH_COOKIE_SAME_SITE` override the profile defaults. SameSite accepts `Strict`, `Lax` or `None` (case-insensitive). `None` requires Secure. Production requires both Secure and `None`. Refresh cookies are HttpOnly and scoped to `/auth`.

**Optional settings**

- `MYSQL_DATABASE` defaults to `yourbarbershop`. Use `SPRING_DATASOURCE_URL` to override the complete JDBC URL. For IntelliJ IDEA, Gradle and `make backend-run`, the `dev` profile defaults to `127.0.0.1` for MySQL and Valkey. This avoids connecting to `::1` first on Windows. The production defaults are unchanged. `VALKEY_HOST` and `VALKEY_PORT` configure Valkey (default port 6379).
- All repositories use JPA. Both runtime and test configuration set `spring.data.redis.repositories.enabled=false` to skip Redis repository scanning. Spring Cache still uses `RedisCacheManager` for offers (24 hours) and orders (5 minutes). Email login codes, cooldowns and counters use `StringRedisTemplate`. For request limits and OTP verification attempts, `FixedWindowCounter` uses Lua to increment the counter and set its expiration atomically. Further attempts do not extend the window. If a counter has no TTL, the next increment starts a full window without resetting the count.
- `CHECKOUT_RECONCILIATION_ENABLED` controls checkout recovery. Defaults are `CHECKOUT_RECONCILIATION_INTERVAL=1m`, `CHECKOUT_HOLD=15m`, `CHECKOUT_BATCH_SIZE=50`, `CHECKOUT_MAX_ATTEMPTS=6`, `CHECKOUT_RETRY_DELAY=2m` and `CHECKOUT_INTERVENTION_TIME=1h`.
- `REFUND_RECONCILIATION_ENABLED` controls refund polling. When enabled, the initial and fixed delays are five minutes and the minimum refund age is two minutes.

**Troubleshooting**

- For profile errors, check `SPRING_PROFILES_ACTIVE`, IntelliJ active profiles, `spring.profiles.include` and command-line arguments. Remove conflicting settings.
- For a missing credential, set the named property through the corresponding deployment variable. Use a valid Base64 JWT key and keep webhook and API credentials separate.
- For a lifetime error, check the effective Spring property and the corresponding environment variable. Remove an empty override to restore the default. Blank, malformed, zero and negative durations stop startup.
- For a forwarded header or proxy error, check `FORWARD_HEADERS_STRATEGY` and `TRUSTED_PROXY_CIDRS`. Remove both if clients connect directly.
- For an invalid redirect, check the payment base and individual URL overrides. Restore the Google and GitHub callback properties to the paths derived from `PUBLIC_BACKEND_URL`.
- Spring Boot does not load `.env` automatically. Check the active profile and working directory if variables are missing. OS environment variables override Config Data, including imported files. Java system properties and command-line overrides can take precedence over OS variables. Check the effective overrides if cookies, redirects or scheduler settings differ from the table. Never print the environment to diagnose configuration.

**Frontend configuration** - Create `frontend/.env` file:

```properties
VITE_SUPABASE_PROJECTURL=YourProjectURL
VITE_SUPABASE_PUBLICAPIKEY=ValueOfAPIKEY
VITE_SUPABASE_CDNURL=CDNURL_FROM_STORAGE
VITE_API_URL=Spring_URL
VITE_RECAPTCHA_SITE_KEY=your-recaptcha-site-key
```

### Authentication features

YourBarbershop supports multiple authentication flows:

- **Email and password login** - traditional login with a hashed password, a short-lived access token response, and a refresh token stored in an HttpOnly cookie.
- **OAuth2 login** - social login through Google and GitHub. OAuth2 no longer exposes tokens in the redirect URL; it sets the refresh cookie and redirects the frontend to `/oauth2/redirect`.
- **Passwordless email OTP login** - users can request a one-time login code delivered to their email address and receive the same access-token plus refresh-cookie session after successful verification.

Access token and refresh token model:

1. Standard login, registration, email OTP login, and OAuth2 login create a session.
2. The backend returns a short-lived JWT `accessToken` in the JSON response.
3. The backend also sets an opaque `refresh_token` as an HttpOnly cookie. The raw refresh token is never stored in localStorage and is not exposed to JavaScript.
4. The frontend keeps the access token in memory and sends it in the `Authorization: Bearer <accessToken>` header.
5. When the access token expires, the frontend calls `POST /auth/refresh` with credentials included. The backend validates the refresh cookie, rotates/reissues the session, and returns a new access token.
6. `POST /auth/logout` revokes the refresh token and clears the refresh cookie.

Public refresh-token endpoints:

```http
POST /auth/refresh
POST /auth/logout
```

### Password recovery

`POST /forgot-password` verifies reCAPTCHA and allows three requests per 15 minutes. A valid request receives the same response whether or not the account exists. For a registered email, the backend replaces the previous token and stores only its SHA-256 hash. The email listener sends the reset link asynchronously after the transaction commits.

`TrustedFrontend` selects the destination for the active profile. The frontend reads the single URL-encoded `token` query parameter on `/resetpassword`.

| Profile | Reset page |
| --- | --- |
| `dev` | `http://localhost:3000/resetpassword` |
| `prod` | `https://yourbarbershop.vercel.app/resetpassword` |

The link is independent of payment settings such as `FRONTEND_URL` and request headers such as `Host`, `Origin`, `Referer`, `Forwarded` and `X-Forwarded-Host`. The token expires after 30 minutes. A successful `POST /reset-password` consumes it. Keep full links and raw tokens out of logs and reports.

### Password rules

`POST /register`, `POST /reset-password` and `POST /users` apply the same rules to a new password:

| Rule | Response to an invalid password |
| --- | --- |
| At least 15 characters, counted as Unicode code points, and not only whitespace | HTTP 400 with a map of field errors |
| At most 72 bytes in UTF-8, the most that BCrypt can hash | HTTP 400 with an `ErrorDTO` |

There is no maximum number of characters and no required character types. Spaces and all Unicode characters are allowed. Polish letters with diacritics take two bytes and most emoji take at least four, so a password made only of emoji usually fits no more than 18 of them. The password is never shortened, trimmed or normalized, so the same letter entered in a different Unicode form does not match.

A password rejected during a reset does not consume the token, so the same link can be used again until it expires.

`POST /login` does not apply the minimum length. Passwords set under earlier rules still work if they fit in 72 bytes. A longer password gets the same HTTP 401 response as a wrong one, whether or not the account exists. Earlier versions could save a longer password but hashed only its first 72 bytes. Owners of such accounts must use the password reset. Stored hashes are not migrated and no other account needs a reset.

### Browser authentication and CSRF

The backend uses one trusted origin for credentialed CORS, authentication requests and OAuth2 success and failure redirects.

| Active Spring profiles | Trusted browser origin |
| --- | --- |
| `dev` (including local Docker Compose) | `http://localhost:3000` |
| `prod`, `test`, `integration-test` | `https://yourbarbershop.vercel.app` |

Localhost is blocked without `dev`, even when `FRONTEND_URL` points to localhost. That variable supplies payment URLs and cannot extend browser trust. Preview domains are not trusted.

Besides the basic response headers that browsers always allow, JavaScript of the trusted frontend can read two more, set for all endpoints in `WebConfig`:

- `X-Total-Count` is the number of matching items on all pages. It is sent by `GET /admin/checkout-incidents`.
- `Retry-After` is the number of seconds to wait after one of the request limits listed below is exceeded. HTTP 429 from the calendar stream does not include it.

Other headers, such as `Location`, are sent but cannot be read by cross-origin JavaScript.

The following POST requests require a single trusted `Origin` header, or a valid `Referer` from that origin when `Origin` is absent.

- `/login`, `/register` and `/login/email-code/verify` issue a refresh cookie.
- `/auth/refresh` rotates an existing refresh cookie. A missing cookie still returns HTTP 401.
- `/auth/logout` clears the cookie even when no cookie was sent. The framework's separate `/logout` endpoint is disabled.

Missing source information, an untrusted source or a literal `null` origin returns HTTP 403 for protected requests. The browser sets these headers automatically. Clients such as HTTP test tools must send a trusted source explicitly. A trusted source does not replace authentication. The backend checks the exact scheme, host and port and allows trusted CORS preflights.

Google and GitHub use GET redirects with session-bound `state`. Spring Security also requires a CSRF token for unsafe methods such as POST on `/oauth2/**` and `/login/oauth2/**` to protect pending authorization requests. Protected API calls require bearer tokens. Neither an OAuth2 session nor a refresh cookie grants API access. A missing bearer token returns HTTP 401. An authenticated user without the required role receives HTTP 403, so the client can avoid an unnecessary token refresh. Spring MVC and Spring Security use the default `PathPatternParser` settings in all profiles. Stripe webhook requests require a valid timestamped signature and do not require browser headers.

Errors that no exception handler maps, such as malformed JSON, a missing parameter or a Stripe outage during checkout creation, keep their HTTP status. Their JSON body contains only `timestamp`, `status` and `error`. It never includes the request path, exception messages or stack traces. A rejected bearer token returns HTTP 401 with the same body, while a missing token returns an empty HTTP 401. Business errors (`ErrorDTO`) are always sent as `application/json`, regardless of the `Accept` header. Likewise, a wrong email or password at `/login` always returns HTTP 401 with the same message as `text/plain;charset=UTF-8`. Unmapped errors and validation messages keep their status, but need an `Accept` header that allows JSON: for `text/html` alone the body is an HTML page, for other formats it is empty. If creating a booking returns HTTP 500, the booking may already be saved. Retry it with the same `Idempotency-Key`. A direct request to `/error` requires authentication.

A path or query parameter that cannot be read, such as text instead of a number or an unknown enum value, returns HTTP 400 and an `ErrorDTO` that names only the parameter. The rejected value and implementation details are never returned:

```json
{"message": "Nieprawidłowa wartość parametru: reservationId", "status": "BAD_REQUEST", "timestamp": "2027-08-10T12:00:00"}
```

The email OTP login flow uses two public endpoints:

```http
POST /login/email-code/request
POST /login/email-code/verify
```

How it works:

1. The user enters their email address on the login page and requests a code.
2. The backend generates a 6-digit one-time code and sends it by email.
3. Only a hashed version of the code is stored in Valkey/Redis with a short TTL.
4. The user enters the code in the login form.
5. After successful verification, the backend deletes the code, returns an `AuthResponse` containing `accessToken`, `id`, and `role`, and sets the refresh token in an HttpOnly cookie.

The OTP flow also includes request cooldowns and verification attempt limits to reduce abuse. The request endpoint returns a generic success message so it does not reveal whether an email address exists in the database.

These limits apply to an email address:

- A code is valid for 10 minutes and works once. A new code replaces the previous one and resets its attempt count.
- After a request, further requests for the same address within 60 seconds send no code. The response is the same generic message.
- A code allows five verification attempts. The sixth removes the code. Every failed verification returns the same HTTP 401.

Separately, the backend limits HTTP requests per client address and endpoint, whatever email address they contain. Behind a reverse proxy this requires the [trusted proxy settings](#spring-boot-configuration):

| Endpoint | Limit |
| --- | --- |
| `POST /register` | 3 per hour |
| `POST /login` | 5 per 5 minutes |
| `POST /login/email-code/request` | 3 per 15 minutes |
| `POST /login/email-code/verify` | 5 per 15 minutes |
| `POST /forgot-password` | 3 per 15 minutes |
| `POST /reset-password` | 5 per 15 minutes |

Successful requests count too, and percent-encoded forms of a path share the counter of their endpoint. A request over the limit returns HTTP 429 with a `text/plain` message and the remaining time in seconds in the `Retry-After` header.

### Swagger UI

When springdoc is enabled, as in `dev`, Swagger UI is available at `/swagger-ui.html` and the OpenAPI document at `/v3/api-docs`, for example at `http://localhost:8080/swagger-ui.html`. Both are disabled in `prod`.

Swagger UI sends requests from its own origin. The sign-in and session endpoints listed in [Browser authentication and CSRF](#browser-authentication-and-csrf) accept them only when that origin is the trusted one for the active profile. Otherwise they return HTTP 403. With the default `dev` settings the trusted origin is the frontend at `http://localhost:3000`, so Swagger UI served by the backend on port 8080 cannot sign in. In that case, get an access token with a client that sends the trusted `Origin`:

```bash
curl -X POST http://localhost:8080/login \
  -H 'Origin: http://localhost:3000' \
  -H 'Content-Type: application/json' \
  -d '{"email":"<email>","password":"<password>"}'
```

Select **Authorize** in Swagger UI and paste the `accessToken` value without the `Bearer` prefix. Requests sent from Swagger UI change real data in the configured database.

### Administrator email

ADMIN users can submit one plain-text message synchronously through `POST /send-email`.
All three fields are required. Limits count Unicode code points. `to` accepts a single email address
(up to 254), `subject` a single line (up to 120), and `message` a multiline body (up to 1200).
Recipient and subject cannot contain CR, LF or NUL.

HTTP 200 confirms submission to the mail transport. It does not guarantee inbox delivery.
HTTP 400 returns field errors for invalid input or an `ErrorDTO` for a blocked recipient.
Missing authentication returns 401 and insufficient privileges return 403.
HTTP 502 returns an `ErrorDTO` when the transport cannot confirm submission. The application
does not automatically retry, since a failed confirmation can leave delivery uncertain.
The admin dialog keeps the recipient read-only and counts Unicode code points without truncating
input. It prevents duplicate submissions and closing while a request is pending. A 30-second
timeout, network failure or HTTP 502 leaves the draft open with a warning about duplicate delivery.
Only an authentication rejection (401) can trigger the existing single refresh and resubmission.
A timed-out message is never retried when the shared refresh completes. Other requests can still resume.
Automatic system notifications retain their existing best-effort behavior.
Mail diagnostics use operation labels, failure categories, exception type names and, where
available, numeric payment or refund IDs. Application mail logs omit recipients, message content,
links, credentials and exception chains. This does not change business audit records.
Keep SMTP protocol debugging and verbose request logging disabled when handling real data.

### Order list queries and regression tests

The administrator endpoints `GET /orders` and `GET /guestorders` return unpaged arrays. Both the full lists and the optional `orderStatus` filters fetch their to-one associations in one query. A left fetch join includes orders without a payment and prevents Hibernate from looking up each inverse one-to-one association separately. The response still uses the name and price captured in `BookedOffer`. Open Session in View remains disabled.

An omitted or empty `orderStatus` returns all orders. `GET /orders` ignores the letter case of the status, so `nowe` and `NOWE` are equivalent. `GET /guestorders` accepts only the exact value, such as `NOWE`. Both return HTTP 400 for an unknown status, but only `GET /orders` lists the available statuses in the message.

Run the regression tests from `backend` with JDK 25 and Docker available.

```bash
./gradlew test --tests '*PersistenceReadIntegrationTest' --tests '*OrderRepositoryTest'
```

The tests use MySQL and Valkey through Testcontainers. They commit fixtures and clear the persistence context before sending synchronous MockMvc requests with an administrator JWT. A thread-local Hibernate statement inspector measures the request through JSON serialization. Each uncached list requires one authentication query and one order query for 0, 1, 5, 20 or 100 returned orders. A hit in the registered order cache leaves only the authentication query. The tests also check partial filters, missing payments and historical offer data.

### Stripe payment flow

YourBarbershop supports online card and BLIK payments for registered user orders and guest orders through Stripe Checkout.

Payment-related data is stored in a dedicated `payment` table instead of directly inside `user_order` or `guest_order`. Each payment is connected to either a registered user order or a guest order.

Supported payment methods:

- `GOTOWKA` - cash payment on site
- `KARTA_NA_MIEJSCU` - card payment on site
- `KARTA_ONLINE` - online card payment through Stripe Checkout
- `BLIK_ONLINE` - BLIK through Stripe Checkout

Supported payment statuses:

- `OCZEKUJE_NA_PLATNOSC` - payment is pending
- `OPLACONA` - payment has been successfully completed
- `NIEUDANA` - payment failed
- `WYGASLA` - Stripe Checkout Session expired
- `ZWROCONA` - payment was refunded
- `NIE_WYMAGANA` - payment is not required for a given case

Online payment flow:

1. The customer selects a service, visit date, and payment method.
2. For either online method, the backend creates an order and a related payment record.
3. The backend creates a Stripe Checkout Session and returns `checkoutUrl` to the frontend.
4. The frontend redirects the customer to Stripe Checkout.
5. Stripe sends webhook events to `POST /stripe/webhook`.
6. The signed webhook must identify the local online payment and match its amount and PLN currency. A `paid` Checkout Session or a `succeeded` PaymentIntent settles a pending payment and sets `paid_at`. Returning to the success page only displays instructions.
7. Expiry cancels the active reservation and releases its slot once. For a late capture on a closed reservation, staff can find the payment and Stripe intent IDs, amount, and previous statuses under `PAYMENT_CAPTURE_REQUIRES_REVIEW` in the admin audit log. The payment and audit entry commit together. Administrators can verify and refund the capture using the late payment incident API described below. It never reopens a slot or sends a booking confirmation. An expired payment keeps its terminal status.

Payment retry flow:

1. For online payments, the backend generates a signed, time-limited payment link.
2. The link is sent to the customer by email after the order is created.
3. The customer opens `/payment/{token}` and explicitly chooses to continue the payment.
4. The backend validates the signed token and verifies the current order and payment state.
5. If the existing Stripe Checkout Session is still open, its URL is reused.
6. Invalid, expired, cancelled, or already paid payment links are rejected.
7. A retry or signed payment link returns a Checkout URL only during the persisted local payment hold. If the response was lost, the backend can replay the original request within the safe window described below.
8. Failed card or BLIK attempts do not mark the entire payment as failed, allowing the customer to retry while the Checkout Session remains available.

#### Abandoned online reservations

Both card and BLIK reservations have a persisted UTC payment deadline. Before contacting Stripe, the backend commits the original POST parameters (including both redirects), the complete idempotency key and the attempt start time. All instances sharing the database must use the same Stripe account and mode and synchronized clocks. During the V12 cutover, drain older backend instances before accepting bookings with the new version. V12 gives existing pending sessions a 24-hour grace period and routes missing legacy session IDs to review because their original request is unavailable.

| Environment variable               | Default | Operational effect                                                                                                                                                                                                                                                                                                                                                                                  |
| ---------------------------------- | ------- | --------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `CHECKOUT_RECONCILIATION_ENABLED`  | `true`  | Enables scheduled recovery. With it disabled, local deadlines still deny links, but abandoned bookings can retain slots until the worker resumes.                                                                                                                                                                                                                                                   |
| `CHECKOUT_RECONCILIATION_INTERVAL` | `1m`    | Poll after the previous batch completes. A short interval keeps expiry close to the deadline.                                                                                                                                                                                                                                                                                                       |
| `CHECKOUT_HOLD`                    | `15m`   | Time to pay a new online booking. Guest and customer forms show the configured duration for BLIK and online cards. The email includes the booking deadline in Warsaw time. The signed payment page counts down from the stored deadline using server time and checks payment status again at expiry. The deadline is fixed at creation so later configuration changes do not extend existing holds. |
| `CHECKOUT_BATCH_SIZE`              | `50`    | Limits work per pass and database load.                                                                                                                                                                                                                                                                                                                                                             |
| `CHECKOUT_MAX_ATTEMPTS`            | `6`     | Bounds automatic recovery when the provider is unavailable.                                                                                                                                                                                                                                                                                                                                         |
| `CHECKOUT_RETRY_DELAY`             | `2m`    | Spaces retries and permits another instance to reclaim interrupted work.                                                                                                                                                                                                                                                                                                                            |
| `CHECKOUT_INTERVENTION_TIME`       | `1h`    | Time from escalation to required operator investigation. Monitor the incident endpoint for approaching or overdue deadlines.                                                                                                                                                                                                                                                                        |

A worker first claims a payment under a database lock, commits, then calls Stripe. Replays use the stored request for up to 23 hours from the first attempt, leaving an hour of margin before Stripe can prune the key. A cached Stripe error can recur on every replay. The application preserves the slot on inconclusive results. [Stripe idempotent requests](https://docs.stripe.com/api/idempotent_requests)

After the deadline, a booking whose creation attempt never started can expire under the lock. Otherwise the worker recovers or retrieves the session, checks ownership, amount, PLN currency and payment method, expires an open session and reads its final state. A matching `expired/unpaid` session releases the slot. A matching `complete/paid` session settles through the same transition as the webhook. A previously delivered Stripe URL may remain payable between the local deadline and remote expiry. A payment that wins that race retains its booking. A capture on a previously cancelled booking creates a `PAYMENT_CAPTURE_REQUIRES_REVIEW` audit entry. [Checkout Sessions](https://docs.stripe.com/api/checkout/sessions) · [Expire a session](https://docs.stripe.com/api/checkout/sessions/expire)

**Operator procedure** (administrator bearer token, available in OpenAPI)

1. Read `GET /admin/checkout-incidents?page=0&size=50`. Investigate by `checkoutReviewDueAt`. Compare the local payment ID with Stripe metadata, request logs, the payment intent and any charges in the correct account and mode.
2. With a matching session ID, submit `POST /admin/checkout-incidents/{id}/verify-session` with `{"sessionId":"cs_..."}` after the hold. The backend checks the session directly in Stripe before expiring or settling it. A response of `UNKNOWN` leaves the incident open.
3. When no session ID can be recovered, obtain and retain **Stripe Support confirmation that no payable session, pending payment or captured charge exists** for the original request. After 48 hours from the first attempt (or V12 cutover for a legacy payment), submit `POST /admin/checkout-incidents/{id}/confirm-absence` with `{"stripeSupportCase":"<support case reference>"}`. The time bound covers even the last permitted replay and a full remote session lifetime. The backend checks local state under lock and records the operator, time and case reference. This operation relies on the operator's verification of the case. A missing ID, a timeout or an empty Dashboard search is insufficient evidence. [Stripe session lifetime](https://docs.stripe.com/api/checkout/sessions/create)

#### Payments in the administrator panel

Open **Payments** under `/adminpanel` using an administrator account. The existing navigation mounts one view at a time.

| View               | What an administrator can do                                                                                                                                                                                               |
| ------------------ | -------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Refund history     | Search and filter the existing paginated history, see global refund statistics and open refund details. A late capture refund links to its incident. Older refunds without an incident ID appear as booking cancellations. |
| Bookings to review | Find open cases by booking ID or payment method, ordered by intervention deadline. Open details for the hold deadline, attempt count, Stripe identifiers and available operations. Overdue cases are marked explicitly.    |
| Late payments      | Filter by handling status, payment method, booking type and booking ID. Details distinguish the booking, payment, refund and incident statuses and link back to the existing refund details.                               |

**Investigating Checkout.** Compare the payment with the matching Stripe records. Enter the Checkout Session ID and select **Verify Stripe session**. Verification can expire an open unpaid session after the payment deadline. The panel reads the incident again so a terminal response can be distinguished as collection or expiry, even after the case disappears from the open list. An inconclusive response needs further investigation. To confirm absence, follow the evidence procedure above, enter the Stripe Support case reference, tick the evidence declaration and explicitly confirm release. The backend checks eligibility again under lock.

The existing Checkout list accepts optional `reservationId` and `paymentMethod` filters alongside zero-based `page` and `size`. Its response remains a JSON array. The `X-Total-Count` header counts matching open incidents across all pages. `GET /admin/checkout-incidents/{id}` returns the current snapshot of a payment previously escalated to review. Here `id` is the payment ID. Flyway V14 records the detection timestamp for new escalations. Earlier cases display a dash for the unknown detection time.

**Handling a late payment.** Open the incident and review the booking, amount, currency and payment method. **Refund payment** asks for confirmation of a full refund. The cancelled booking stays cancelled. **Recheck refund** separately asks for confirmation before checking a previous decision. It can recover a submitted refund, import a verified Dashboard refund or replay the previously reserved operation. Both actions use the server's eligibility flags. On a conflict or unavailable Stripe verification, read the refreshed details and review reason before acting again.

| Incident status     | Meaning                                                                    |
| ------------------- | -------------------------------------------------------------------------- |
| `AWAITING_DECISION` | An administrator can review and initiate a refund.                         |
| `INITIATED`         | The refund is reserved or being submitted.                                 |
| `PROCESSING`        | Stripe is processing the refund. A BLIK refund can take up to 120 minutes. |
| `RESOLVED`          | The backend confirmed the successful full refund.                          |
| `NEEDS_REVIEW`      | Examine the review reason and use recheck when offered.                    |

The active late payments view polls the backend every 30 seconds while a displayed refund is requested, submitting or pending. Polling only reads status. After an operation, the panel refreshes the incident, lists and applicable refund, booking and audit caches. The total shown in each incident list applies to its server-side filters.

#### Administrator refunds for late captures

A late capture occurs when Stripe confirms collection after the booking closed. The webhook records the capture and an immutable `PAYMENT_CAPTURE_REQUIRES_REVIEW` audit entry in one transaction. Its audit ID identifies the incident, including captures recorded before migration V13. Only an administrator can decide to initiate a full refund. The operation never changes the booking or its appointment slot.

**API** (administrator bearer token)

| Request                                                     | Result                                                                                                                                                                                                                                                                                                 |
| ----------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------ |
| `GET /admin/payment-incidents/late-payments?page=0&size=50` | Newest incidents first. Combine optional `handlingStatus`, `paymentMethod`, `reservationType` (`ORDER` or `GUEST_ORDER`) and `reservationId` filters. For example, append `&handlingStatus=NEEDS_REVIEW&paymentMethod=BLIK_ONLINE`. Page size 1–100. Returns `items`, `page`, `size`, `totalElements`. |
| `GET /admin/payment-incidents/late-payments/42`             | Current local evidence and refund outcome for audit incident 42.                                                                                                                                                                                                                                       |
| `POST /admin/payment-incidents/late-payments/42/refund`     | Explicit decision to verify, initiate, import or recheck the full refund. Send an empty request with no query parameters. The response is the current incident.                                                                                                                                        |

Example detail after Stripe accepts a BLIK refund:

```json
{
  "incidentId": 42,
  "paymentId": 17,
  "reservationId": "8",
  "reservationType": "GUEST_ORDER",
  "paymentMethod": "BLIK_ONLINE",
  "amount": 120.0,
  "currency": "PLN",
  "paymentIntentId": "pi_example",
  "detectedAt": "2026-12-10T09:30:00Z",
  "paymentStatus": "WYGASLA",
  "reservationStatus": "ANULOWANE",
  "handlingStatus": "PROCESSING",
  "refundId": 21,
  "refundStatus": "PENDING",
  "stripeRefundId": "re_example",
  "refundAvailable": false,
  "recheckAvailable": false,
  "unavailableReason": "REFUND_PENDING",
  "reviewReason": null
}
```

The backend compares the original audit evidence with the current payment and cancelled booking. It verifies the PaymentIntent metadata, selected method, actual captured charge, PLN amount, dispute flag and refund history directly with Stripe. The payment lock serializes local reservations. V13 links a single `payment_refund` to an incident and retains the original submission key. The server submits the exact full amount. If a Dashboard refund wins the race, Stripe enforces the remaining refundable balance. [PaymentIntents](https://docs.stripe.com/api/payment_intents) · [Charges](https://docs.stripe.com/api/charges) · [Create a refund](https://docs.stripe.com/api/refunds/create)

| Handling status     | Operator or UI action                                                                                                                                                                                        |
| ------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------ |
| `AWAITING_DECISION` | Show the refund action when `refundAvailable` is true.                                                                                                                                                       |
| `INITIATED`         | A local refund has been reserved or claimed. Poll the detail endpoint.                                                                                                                                       |
| `PROCESSING`        | Stripe reports `pending`. BLIK refunds can take up to 120 minutes.                                                                                                                                           |
| `RESOLVED`          | Stripe confirmed a full successful refund. Payment becomes `ZWROCONA`. The after-commit listener sends the refund email and the booking remains cancelled.                                                   |
| `NEEDS_REVIEW`      | Inspect `refundStatus`, `unavailableReason` and `reviewReason`. A 409 indicates a qualification or evidence conflict. A 502 indicates that preflight was unavailable. Refresh details after either response. |

For a single independently issued full refund the API can import the verified Stripe object. It tracks pending and requires-action outcomes and closes the incident only on success. A partial refund, multiple refund records, mismatching metadata or inconsistent balances require investigation in Dashboard. The application does not issue the difference. Failed and cancelled local refunds remain visible for follow-up. For BLIK, also check the provider's 730-day submission limit. [Stripe refunds](https://docs.stripe.com/refunds) · [BLIK refunds](https://docs.stripe.com/payments/blik)

After a crash or a lost HTTP response, signed refund webhooks and the existing Refund Reconciliation job can recover a submitted refund. Enable `REFUND_RECONCILIATION_ENABLED` for background polling. The scheduler only reads Stripe. An administrator can repeat the incident POST when `recheckAvailable` is true. When Stripe shows no previous refund, the same reserved operation can be replayed after a two-minute guard and within 23 hours of its first claim. After this window, reconcile existing evidence with Stripe Support. No fresh key is issued. Existing history endpoints include the optional `lateCaptureIncidentId`. [Idempotent requests](https://docs.stripe.com/api/idempotent_requests) · [Stripe refund events](https://docs.stripe.com/api/refunds) · [Signed webhooks](https://docs.stripe.com/webhooks)

#### Administrative cancellation and Stripe refunds

YourBarbershop allows administrators to cancel eligible reservations
for both registered customers and guests.

Reservation cancellation is handled through dedicated endpoints rather
than standard order update requests.

**Administrator endpoints:**

```http
POST /admin/orders/{orderId}/cancel?expectedVersion={version}
POST /admin/guest-orders/{guestOrderId}/cancel?expectedVersion={version}
```

`expectedVersion` is the version of the reservation shown to the administrator.
A missing value returns HTTP 400. An outdated one returns HTTP 409 with
`code: APPOINTMENT_STALE` and changes nothing.

**Cancellation behavior:**

1. The administrator selects an eligible reservation and confirms
   its cancellation.
2. The order service locks the payment first, then the reservation.
3. For both order types, `OrderCancellationCoordinator` checks eligibility
   and records a full refund request in MySQL for a paid online booking.
   Unpaid on-site bookings require no refund.
4. The coordinator releases the appointment slot. The service marks
   the order as `ANULOWANE` and publishes the update with the previous status.
   These changes and any refund request commit or roll back together.
5. After commit, `OrderCancellationService` submits any reserved refund
   to Stripe. A submission failure leaves the cancellation in place.

Standard order update endpoints cannot be used to set the
`ANULOWANE` status.

**Refund processing:**

Refund statuses are synchronized using Stripe webhooks and
background reconciliation. A full BLIK refund can take up to 120 minutes. While Stripe reports `pending` the payment stays paid. Only `succeeded` marks it refunded and triggers the confirmation email. On `failed`, review the refund in the administrator dashboard. [BLIK refund timing](https://docs.stripe.com/payments/blik) · [Refund events](https://docs.stripe.com/api/refunds)

Supported refund statuses:

| Status                    | Description                                       |
| ------------------------- | ------------------------------------------------- |
| `REQUESTED`               | Refund request has been recorded                  |
| `SUBMITTING`              | Refund submission is in progress                  |
| `PENDING`                 | Stripe is processing the refund                   |
| `SUCCEEDED`               | Stripe has successfully processed the refund      |
| `FAILED`                  | Refund processing failed                          |
| `CANCELED`                | The refund was cancelled                          |
| `REQUIRES_ACTION`         | Additional action may be required                 |
| `RECONCILIATION_REQUIRED` | Refund status requires reconciliation with Stripe |

The backend uses database locking and Stripe idempotency to protect
refund operations against concurrent requests and accidental
duplicate submissions.

**Refund history:**

Administrators can access a dedicated refund history dashboard
with summary statistics, filtering, searching, and pagination.

```http
GET /admin/refunds?page=0&size=20
GET /admin/refunds?status=FAILED&page=0&size=20
GET /admin/refunds?reservationId=18&page=0&size=20
GET /admin/refunds/{refundId}
```

The dashboard displays:

- Completed refunds
- Refunds in progress
- Refunds requiring attention
- Associated reservation identifiers and types
- Refund amounts, statuses, and processing dates
- Detailed Stripe refund information

Administrators can also open refund details directly from
cancelled online reservations.

**Refund history queries and regression tests**

The administrator history uses a scalar projection with one row per refund. A payment belongs to either a registered order or a guest order. The query left joins both reservation types and reads their IDs without loading the entities or triggering inverse payment lookups. The same numeric reservation ID can match both types. The page and its optional count share the same status and reservation filters. Results are ordered by request time and then refund ID, both descending.

The three dashboard totals always cover all refunds. With an administrator JWT, a history request issues one authentication query, one page query, three summary queries and, when Spring Data cannot infer the total, one count query. This gives five or six statements regardless of how many refunds are returned.

Run the following command from `backend` with Docker available to check the projection, pagination, JSON response and query counts against MySQL, including the order list regression tests.

```bash
./gradlew test --tests '*AdminRefundHistoryItemDTOTest' --tests '*AdminRefundControllerIntegrationTest' --tests '*PaymentRefundIntegrationTest' --tests '*PersistenceReadIntegrationTest'
```

**Refund email notifications:**

When a refund transitions to `SUCCEEDED`, the backend sends
a confirmation email to the customer.

Notifications support registered customers and guest reservations.

Emails are sent asynchronously after the refund transaction is
committed, using the existing email configuration.

Repeated processing of an unchanged `SUCCEEDED` status does not
trigger additional confirmation emails.

Email delivery is best-effort. Notification failures do not affect
refund processing, and failed email deliveries are not automatically
retried.

**Security:**

Cancellation and refund management endpoints require the
`ADMIN` authority.

See [Local Stripe CLI](#local-stripe-cli) to start the listener and trigger a sample `checkout.session.completed` event.

This is useful for checking whether the webhook endpoint accepts Stripe events. A triggered sample event may not update a specific local `payment` row unless its metadata contains a matching `paymentId`.

To test BLIK, create a registered or guest reservation in the sandbox with a price between **2.00 and 999,999.99 PLN**. Choose BLIK and enter any six-digit test code on Stripe's hosted page. To simulate a declined attempt, enter a sandbox email ending in `insufficient_funds@example.com` on Checkout. After returning, check the webhook-driven status and email. Retry from the signed link in the pending-payment email. The application never handles the BLIK code. [Stripe sandbox scenarios](https://docs.stripe.com/payments/blik/accept-a-payment?payment-ui=checkout)

Use Stripe's test card for local testing:

```text
4242 4242 4242 4242
```

**8. Run the application**

```bash
# Using Makefile (recommended)
make up

# Or rebuild without Docker cache
make up-nc

# Manual backend from the repository root
cd backend
./gradlew bootRun --args='--spring.profiles.active=dev --spring.config.import=optional:file:.env[.properties]'
```

**Windows PowerShell** - From `backend`, run:

```powershell
.\gradlew.bat bootRun --args="--spring.profiles.active=dev --spring.config.import=optional:file:.env[.properties]"
```

**IntelliJ IDEA** - Open the run configuration for `BarbershopApplication`, set **Active profiles** to `dev` and load `backend/.env` as an environment file.

**Make** — Run `make backend-run` from the repository root with Node.js 24, JDK 25 and `sh` on PATH (Git for Windows on Windows). The launcher selects `dev` and keeps Spring's `optional:file:.env[.properties]` import. For the documented backend settings the order is as follows.

1. Explicit backend environment variables allowed by Make.
2. Entries in `backend/.env`. An explicitly empty value stays empty and the existing startup checks apply.
3. For missing credentials only, the launcher reads `JWT_SECRET_KEY`, `MAIL_PASSWORD`, `GOOGLE_CLIENT_SECRET`, `GITHUB_CLIENT_SECRET`, `GOOGLE_RECAPTCHA_SECRET`, `STRIPE_SECRET_KEY`, `STRIPE_WEBHOOK_SECRET` and `PAYMENT_LINK_SECRET` from the root `.env` as needed. They are passed in memory to this Gradle invocation.
4. Existing Spring Boot defaults for optional settings.

Keep local JDBC, MySQL and Valkey settings in `backend/.env` or the explicit environment. Compose addresses, root credentials, account names, OAuth client IDs and payment URLs are never filled from the root file by this launcher. For direct Gradle and IntelliJ runs provide every required setting locally. No automatic migration or credential rotation is needed.

Use one literal `NAME=value` per line. Spring reads the local file as Java properties, where quotes are literal and backslashes escape characters. For the root file use single quotes around literal values containing spaces, `$`, `#`, `=` or double quotes. The Node launchers use the dotenv parser without shell execution or variable expansion. Avoid constructing shared secrets from references to other variables.

**Production JAR** - From `backend`, build the executable JAR and supply the production variables through the deployment environment. Use the actual versioned filename in `build/libs`. Select `prod` with the argument below or set `SPRING_PROFILES_ACTIVE=prod`.

```bash
./gradlew bootJar
java -jar build/libs/barbershop-0.0.1-SNAPSHOT.jar --spring.profiles.active=prod
```

**9. Install and run the frontend**

Use Node.js 24 and Corepack to select the pnpm version pinned in frontend/package.json.
On Vercel, set the root directory to frontend and enable Corepack with ENABLE_EXPERIMENTAL_COREPACK=1.

```bash
cd frontend
corepack enable pnpm
pnpm install --frozen-lockfile
pnpm start

# Alternatively, start the same local Vite server
pnpm run dev
```

The application should now be running:

- Frontend: `http://localhost:3000`
- Backend API: `http://localhost:8080`

### Docker Deployment

#### Configuration boundaries

Run Compose from the repository root. For a first installation, copy `.env_example` to `.env` only if the file is absent (`cp -n .env_example .env` in Git Bash). Fill in the required settings listed under [Spring Boot configuration](#spring-boot-configuration) and the five public frontend settings. Use test credentials for local payments. Existing installations can keep their root file and credentials.

Compose reads the root `.env` for interpolation and for the named keys under each service's `environment`. Exported shell variables take precedence when running Compose directly. An unresolved bare key stays unset, preserving Spring defaults. An explicit empty string can override a default or fail validation. Leave unused optional entries commented out. For literal values containing spaces, `#`, `$` or `=`, use Compose's single-quoted dotenv syntax. Make leaves interpolation to Compose. The Compose client can read the root file even when a particular service only receives a subset.

| Recipient | Project settings |
| --- | --- |
| Frontend | Only `VITE_SUPABASE_PROJECTURL`, `VITE_SUPABASE_PUBLICAPIKEY`, `VITE_SUPABASE_CDNURL`, `VITE_API_URL` and `VITE_RECAPTCHA_SITE_KEY`. Treat all five as public. |
| Backend | JDBC credentials and URL, Valkey client settings, JWT and refresh settings, OAuth2, SMTP, reCAPTCHA, Stripe API and webhook credentials, payment links, redirects and reconciliation settings. Compose fixes the profile to `dev` and Hibernate DDL mode to `none`. |
| MySQL | `MYSQL_DATABASE` and `MYSQL_ROOT_PASSWORD` for initialization and the existing healthcheck. Compose also uses the database name to construct the backend JDBC URL. Changing variable visibility does not change JDBC account privileges. |
| Valkey | No application environment variables. |
| Local tools | `STRIPE_FORWARD_URL` belongs to the host listener. Keep SonarQube credentials in the separate [SonarQube files](#local-sonarqube). |

Local IDE/Gradle and Vite runs use `backend/.env` and `frontend/.env` respectively. The Compose services have no project directory bind mounts. Both image builds use the repository root and its `.dockerignore`. Keep credentials out of build arguments, Dockerfile instructions, public assets and source trees.

When introducing a setting, identify its consumer, document it in the appropriate template, add it only to that service's allowlist and extend the isolation check. Adding a name to `.env` alone does not grant containers access. Keep production-only settings in the deployment environment.

#### Start and verify the stack

Compose explicitly selects `dev`, uses MySQL on `database` and Valkey on `valkey`. The MySQL image initializes `MYSQL_DATABASE` on an empty volume. An explicit `SPRING_DATASOURCE_URL` overrides the generated JDBC URL.

Compose waits for MySQL to authenticate as `root` over TCP on `127.0.0.1:3306` and run `SELECT 1` in `MYSQL_DATABASE`. The temporary socket-only server used during initialization cannot pass this check. Flyway creates the tables after the backend starts. The probe passes client options through an anonymous pipe, so it leaves no password file behind even if Docker kills it.

If first-time setup fails before MySQL opens port 3306, check the image initialization logs. The MySQL 8.0 entrypoint can fail to initialize a password containing an unescaped double quote even when the probe can read it. If MySQL stays unhealthy on a subsequent start, check that the database exists and the configured root password matches the existing volume. Changing initialization variables does not update an initialized database. Check the backend JDBC URL and credentials separately if MySQL is healthy but the backend cannot connect. The backend image also uses `dockerize` to wait for `database:3306` before launching Java.

Vite binds to localhost by default for local runs. The frontend image binds to `0.0.0.0` inside the container and Compose publishes port 3000. See the [frontend setup](frontend/README.md#setup) for local network access.

Validate the configuration with `docker compose config --quiet`. For local Stripe webhooks, keep port 8080 accessible and run `make stripe-listen` on the host. See [Spring Boot configuration](#spring-boot-configuration) for all backend settings.

Then run:

```bash
docker compose up -d --build
```

#### Apply IPv4 loopback bindings to an existing installation

Compose publishes MySQL on `127.0.0.1:3306` and Valkey on `127.0.0.1:6379`. Local clients should use TCP and the numeric IPv4 address, for example `mysql --protocol=TCP -h 127.0.0.1 -P 3306 -u YOUR_USER -p` (replace `YOUR_USER`) and `valkey-cli -h 127.0.0.1 -p 6379 ping`. If your IDE or local environment explicitly sets `localhost`, use the IPv4 address when the client resolves it to IPv6. Keep the Compose backend on `database:3306` and `valkey:6379`.

Changing the Compose file leaves running containers on their existing bindings. Schedule downtime, verify your backup, check the project name and named volume mounts, and pause all writers, including any IDE or Gradle backend. From the original project directory, with the original Compose project name and environment, use the following commands for a running Compose stack.

```bash
docker compose config --quiet
docker compose ps
docker compose stop backend
docker compose up -d --no-deps --wait database valkey
docker compose port database 3306
docker compose port valkey 6379
docker compose ps
```

Before resuming the backend, check that both services are healthy, the original volumes are attached and the only published addresses for these services are `127.0.0.1:3306` and `127.0.0.1:6379`. Only after these checks pass, run `docker compose start backend`. For a host backend, omit the Compose backend commands and restart your local process. If a check fails, keep writers stopped and verify the project and mounts. Do not initialize a new database or remove volumes. To roll back the binding change, restore the previous Compose mappings and repeat the same procedure with the original volumes. This reopens the previous network exposure.

#### Refresh application environment variables

For application-only configuration changes with healthy MySQL and Valkey, keep the same project directory, project name and named volumes. Rebuild and recreate just the application containers to replace their old environments. A restart alone retains the old environment.

```bash
docker compose config --quiet
docker compose ps
docker compose up -d --no-deps --build --force-recreate backend frontend
docker compose ps
```

If the infrastructure is stopped, start it first with `docker compose up -d --wait database valkey`. Avoid volume removal and cleanup targets. Use `config --quiet`, `ps` and health status for diagnostics. Expanded Compose output, environment dumps, raw inspections and verbose logs can disclose credentials.

#### Verify container isolation

From the repository root, use Node.js 24 and Docker Compose with support for `!reset` and `!override`. The full check also needs Git, tar, a local Docker Engine with BuildKit and access to build dependencies or a warm cache.

```bash
node scripts/verify-environment-isolation.mjs --static
node scripts/verify-environment-isolation.mjs --all
```

The static check resolves synthetic configurations and verifies the exact MySQL and Valkey port bindings before any test overrides, without starting containers. The full check uses tracked build inputs, synthetic credentials, a unique Compose project, isolated volumes and dynamic loopback ports. It creates a synthetic SQL file at the archive path in the disposable project and checks that Docker excludes it from the build context and image layers. It checks the build context, image layers, service environments, health and actual Docker port bindings. A separate test bridge lets the host check the MySQL greeting and Valkey PONG while the backend and frontend remain on the internal network. It starts MySQL and Valkey without application credentials and verifies that the backend rejects an empty required credential.

The check then starts DEV, verifies the Flyway history and sample data in the isolated database, examines startup logs, calls the public offers endpoint from the frontend container and verifies the cache and Vite output including source maps. The API request uses the existing trusted development origin. The check removes its own resources on completion. Run it directly from the shell without loading private files.

#### Make command environments

Run `make help` without any credentials. Make filters inherited names per goal and never includes the root dotenv file as makefile syntax. Use a private file or a process environment for project configuration. Make command-line assignments can enter subprocess arguments and recursive flags and are rejected for project settings. Multiple goals run in separate recursive Make invocations. Run Stripe separately from application, build and analysis targets.

| Targets | Settings available to the tool |
| --- | --- |
| Compose startup | Explicit overrides for the requested services. Compose reads the root file itself. Management, build-only and shell commands receive no application overrides. |
| `backend-run` | Local backend settings and the limited fallback described above. |
| `backend-test`, `backend-build` | Java, Gradle, Docker and Testcontainers settings. Test workers also filter runtime credentials on direct wrapper runs. |
| `frontend-install`, `frontend-dev`, `frontend-build` | pnpm tooling. Dev and build also accept the five public Vite overrides and use `frontend/.env`. |
| `sonar-*` | Server commands use the separate database settings. Scans select the matching project token. Vitest runs before the scanner receives its token. |
| `act-*`, `stripe-*` | Dedicated inputs described below. |

Host settings such as PATH, home directories, locale, proxies and tool options remain available where needed. Keep secrets out of JVM flags, Node options, shell tracing and command arguments. Filtering the environment does not limit filesystem access by local processes. When adding an override, update the consuming goal's allowlist and tests.

Run `node scripts/verify-environment-isolation.mjs --make` for offline Make tests. These use a disposable directory and local stand-ins for Docker, Gradle, pnpm and act, including cleanup targets. The full `--all` check also exercises Stripe with a stub and the isolated Compose stack. Never use cleanup targets to test the live installation.

**Using Makefile** — Common commands follow.

```bash
# Build and start all containers
make up

# Build and start all containers WITHOUT using cache (fresh build)
make up-nc

# Stop the stack and keep its named volumes
make down

# Start the local Stripe webhook listener
make stripe-listen

# Trigger a sample Stripe Checkout completion event
make stripe-trigger
```

The `make up` command rebuilds and starts the stack with its named volumes preserved. Use `make up-nc` when you want to force Docker to ignore cached layers and build everything from scratch.

## Local Stripe CLI

Use Node.js 24, GNU Make and a trusted Stripe CLI on `PATH` (tested against the CLI flags in 1.55.8). On Windows use the native executable, including the Scoop shim. Run the Make targets from the repository root in PowerShell or Git Bash.

### First-time webhook signing secret

1. Set `STRIPE_SECRET_KEY` in the ignored root `.env` with a private editor. Use the same sandbox account as the running backend. Use only a test secret or restricted test key with the permissions needed by the CLI.
2. In a private, unrecorded terminal, use the Stripe CLI's [native authentication](https://docs.stripe.com/cli/api_keys) for that same sandbox. Check that the selected profile and any existing `STRIPE_API_KEY` belong to the intended test account. Avoid shell tracing, screen sharing and terminal transcripts. Never put a key in command arguments.
3. Only for this manual setup, run the following [Stripe CLI command](https://docs.stripe.com/cli/listen). It intentionally displays the listener's signing secret and exits. Do not pipe, redirect, log or share its output.

   ```bash
   stripe listen --print-secret
   ```

4. Store the result as `STRIPE_WEBHOOK_SECRET` in the private file used by the backend (root `.env` for Compose or `backend/.env` for local runs). Keep the signing secret for a hosted webhook destination separate. Close the private terminal and clear any sensitive clipboard history.
5. Start the backend. If it is already running, restart the local JVM or recreate the Compose backend with `docker compose up -d --no-deps --force-recreate backend` while MySQL and Valkey are healthy. If the current signing secret already matches the listener, keep it.

### Listen and trigger

Start the listener in one terminal and leave it running.

```bash
make stripe-listen
```

The listener forwards snapshot events to `http://localhost:8080/stripe/webhook`. To change the local endpoint, set `STRIPE_FORWARD_URL` to an HTTP(S) URL on `localhost`, `127.0.0.1` or `[::1]` with a plain path. Credentials, query parameters and fragments are rejected. Use Ctrl+C to stop the listener.

In a second terminal, optionally trigger a sample `checkout.session.completed` event. This contacts the Stripe sandbox and creates test data.

```bash
make stripe-trigger
```

The launcher reads the requested names from the process environment first, then the root `.env` using Node's dotenv parser. Use literal single-line values without variable substitution. An empty override is an error. The launcher requires a test key even if the CLI has a saved login. It passes the selected key as `STRIPE_API_KEY` only to the CLI and masks API keys and webhook signing secrets in both output streams. Keep API keys out of Make arguments. Run Stripe separately from application, build and analysis targets.

If authentication fails, check the test account, restricted-key permissions and environment overrides without printing values. Check the local endpoint and the matching CLI signing secret for signature failures. The launcher preserves CLI exit codes. GNU Make reports a failed recipe with its own nonzero status.

### Offline Stripe launcher checks

```bash
node scripts/verify-environment-isolation.mjs --stripe
```

This runs the Make targets against a local stub using synthetic credentials in a temporary directory. No Stripe account, Docker or network connection is required. The full `--all` check includes these tests and the Docker isolation checks.

## Local SonarQube

Use SonarQube Community Build to review issues, security hotspots, test coverage and duplicated code locally. Normal builds, tests and CI do not require SonarQube or analysis tokens.

### Start the server

Use Docker with Compose v2 or newer, GNU Make and a POSIX shell with `sed` (Git Bash on Windows). Run the following commands at the repository root. Scanning the backend also requires JDK 25 and Docker for Testcontainers. For the frontend use Node.js 24 and pnpm 12.29.0 as pinned in `frontend/package.json`. Install frontend dependencies once with `(cd frontend && pnpm install --frozen-lockfile)`.

The separate `docker-compose.sonar.yml` stack runs SonarQube and PostgreSQL 17 on their own network. Only the dashboard port is published, on `127.0.0.1:9000`. The application stack and MySQL are independent.

1. Create the local files only if they do not already exist.

   ```bash
   cp -n .env.sonar_example .env.sonar
   cp -n .env.sonar.tokens_example .env.sonar.tokens
   ```

2. Set `SONAR_DB_PASSWORD` in `.env.sonar` using a local editor. Use a unique password for a new database. Keep the existing password when reusing an initialized database.
3. Run `make sonar-up` and check `make sonar-status`. Wait for [the system status](http://localhost:9000/api/system/status) to report `UP` before scanning.
4. Sign in to [SonarQube](http://localhost:9000). On first use, follow the server's initial administrator password change prompt. Create the following local projects if they do not already exist. Set the main branch to `main` for each one.

| Project name            | Project key               | Token name                      | Project token variable |
| ----------------------- | ------------------------- | ------------------------------- | ---------------------- |
| YourBarbershop Backend  | `yourbarbershop-backend`  | `yourbarbershop-backend-local`  | `SONAR_BACKEND_TOKEN`  |
| YourBarbershop Frontend | `yourbarbershop-frontend` | `yourbarbershop-frontend-local` | `SONAR_FRONTEND_TOKEN` |

### Configure analysis credentials

In **My Account → Security**, generate one **Project Analysis Token** for each project using the recommended token names listed above. Select the matching project and choose an expiration period (90 days is recommended). Save each generated token directly in its corresponding entry in `.env.sonar.tokens`.

Use one unquoted `NAME=value` per line. A nonempty environment variable of the same name takes precedence. Make passes the selected credential to the scanner as `SONAR_TOKEN`.

Tokens only need to be generated during initial setup or when they expire, are revoked or require rotation. Restarting SonarQube does not require generating new tokens.

Keep the database password and tokens in their separate Git-ignored files. If migrating an existing setup, move both token entries out of the root `.env` before starting the application. Only the dedicated scanner targets should receive project tokens. Never use `VITE_*` for secrets, pass tokens on the command line or paste them into logs. Avoid shell tracing, Gradle debug output, environment dumps and expanded Compose output. Validate the server configuration with `docker compose --env-file .env.sonar -f docker-compose.sonar.yml config --quiet`.

### Run and review analyses

| Command               | Purpose                                                                    |
| --------------------- | -------------------------------------------------------------------------- |
| `make sonar-up`       | Start the local server and its database.                                   |
| `make sonar-status`   | Show container state and database health.                                  |
| `make sonar-logs`     | Follow the server log. Press Ctrl+C to exit.                               |
| `make sonar-backend`  | Run Gradle tests and JaCoCo as needed, scan and wait for the Quality Gate. |
| `make sonar-frontend` | Run Vitest with coverage, scan and wait for the Quality Gate.              |
| `make sonar-all`      | Run backend then frontend, stopping on the first failure.                  |
| `make sonar-down`     | Remove the stack's containers and network while keeping named volumes.     |

The Gradle scanner uses compiled classes and `backend/build/reports/jacoco/test/jacocoTestReport.xml`. After `(cd backend && sh ./gradlew check)`, Gradle can reuse up-to-date test and report tasks. The local npm scanner reads `frontend/coverage/lcov.info`. Let the frontend Make target run the full Vitest suite once. If you already generated fresh coverage, see the [frontend instructions](frontend/README.md#sonarqube) for scanning without repeating the tests.

Both scanners wait for server processing and the Quality Gate. A report upload alone does not confirm a pass. Check **Background Tasks** for processing failures or timeouts. Open the [backend](http://localhost:9000/dashboard?id=yourbarbershop-backend) or [frontend](http://localhost:9000/dashboard?id=yourbarbershop-frontend) dashboard to review **Quality Gate**, **Issues** and **Security Hotspots**. Under **Measures**, compare coverage and duplications for **Overall Code** and **New Code** against the previous analysis.

Community Build uses one main branch per project. Scans from different working branches update the same project history. Check your working tree before submitting a report. For optional [SonarQube for IDE Connected Mode](https://docs.sonarsource.com/sonarqube-community-build/user-guide/connected-mode), connect to the local server through the IDE, authenticate with a user account and bind each module to its project key. Keep IDE credentials in the IDE's secure storage.

### Troubleshooting and persistence

- If the server is unavailable, check Docker, port 9000, database health and `make sonar-logs`. Container startup can finish before the server is ready.
- For authentication errors, check the project key, token scope and expiration, including any environment override. Never print the token.
- For missing coverage, verify that tests passed and the XML or LCOV report matches the current sources. Check the scanner output for unresolved paths. For Testcontainers failures, confirm that the Gradle process can reach Docker.
- Named volumes preserve PostgreSQL data, SonarQube data, extensions and logs between runs. Keep the Compose project name and volumes unchanged. Never use `down -v` or prune these volumes if you need the analysis history.

## Local GitHub Actions Testing with act

GitHub Actions workflows can be tested locally with [`act`](https://github.com/nektos/act). This is useful for checking workflow syntax and common CI steps before pushing changes to GitHub.

Use the Make targets from the repository root. Direct `act` commands can read the application `.env` by default.

```powershell
make act-frontend
make act-backend
make act-db
make act-security
```

The recipes explicitly select `scripts/empty.env` for unused environment, variable, input and secret files. Keep this tracked file empty. They respect Git ignore rules and disable workspace bind mounting. Run only trusted workflows and review any personal act configuration.

Backend integration tests use **Testcontainers**. When running the backend workflow locally with `act`, create a local `.env.act` file in the project root:

```env
TESTCONTAINERS_RYUK_DISABLED=true
TESTCONTAINERS_HOST_OVERRIDE=host.docker.internal
```

Only `make act-backend` uses this ignored file. Its Node.js preflight accepts the two Testcontainers settings shown above, blank lines and standalone comments. Use unquoted values. Missing, empty or unexpected configuration stops the command before act starts.

> **Note**: The `.env.act` file is only needed for local `act` runs. The real GitHub Actions environment should run the workflow without this local workaround.

## 📁 Project Structure

```
yourbarbershop/
├── backend/
│   ├── src/main/java/                 # Backend Java source code
│   ├── src/main/resources/
│   │   ├── data/                      # Database dump files
│   │   ├── db/migration/              # Core Flyway migrations
│   │   ├── db/dev-migration/          # Development sample data
│   │   ├── application.properties     # Shared runtime settings
│   │   ├── application-dev.properties # Local development overrides
│   │   └── application-prod.properties # Production callbacks and Stripe policy
│   ├── src/test/resources/            # Isolated test profiles
│   ├── .env                           # Backend environment variables (not in git)
│   └── build.gradle                   # Gradle build configuration
├── frontend/
│   ├── src/                           # React application source
│   ├── .env                           # Frontend environment variables (not in git)
│   └── package.json                   # Frontend dependencies and npm scripts
├── DockerFileBackend                  # Custom Dockerfile for Spring Boot backend
├── DockerFileFrontend                 # Custom Dockerfile for React frontend
├── docker-compose.yml                 # Docker orchestration configuration
├── .env                               # Docker environment variables (not in git)
└── Makefile                           # Docker shortcuts and commands
```

## 🧪 Frontend Testing

Frontend unit tests are written using **Vitest** and **React Testing Library (RTL)**.

To run the frontend tests, navigate to the `frontend` directory and execute:

- `pnpm test` - runs tests in watch mode.
- `pnpm test:run` - runs all tests once.
- `pnpm run test:coverage` - runs tests once and generates HTML and LCOV reports. See the [frontend README](frontend/README.md).

## 🗄️ Database Management (Flyway)

The database schema is managed through versioned migration files.

### Development SQL archive

`backend/dev/database/yourbarbershop_dump.sql` is a historical development and testing archive. Treat its contents as potentially sensitive. The file stays in Git, outside the Spring runtime resources and Flyway locations. Docker excludes its directory from the build context. The commented database mount in Compose is inactive. Standard startup uses Flyway alone, including the repeatable sample data migrations in DEV. No import or volume reset is required.

To verify fresh Gradle artifacts from the repository root with JDK 25, Node.js 24 and Git Bash or a POSIX shell, run:

```bash
(cd backend && sh ./gradlew clean jar bootJar --no-build-cache)
node scripts/verify-environment-isolation.mjs --artifacts
```

This checks the processed resources and every JAR in `backend/build/libs`, including the executable bootJar. The clean build removes previous Gradle reports as well. Run it before generating test coverage. Use the [full isolation check](#verify-container-isolation) for the Docker and DEV startup checks.

### Migration types

- **Versioned Migrations (V\_\_):** Used for permanent schema changes (tables, columns).

- **Repeatable Migrations (R\_\_):** Used for sample data and views, ensuring the dev environment is always up-to-date without version conflicts. <br><br>

The application uses MySQL with the following main tables:

- **user** - User accounts with roles (ADMIN, USER)
- **offer** - Available barbershop services
- **user_order** - Orders placed by registered users
- **guest_order** - Orders placed by guest customers
- **payment** - Payment records connected to user or guest orders, including payment method, payment status, Stripe Checkout Session ID, Payment Intent ID, amount, currency, and paid timestamp
- **payment_refund** - Stripe refund records, including associated payment, refund status, amount, currency, Stripe refund ID, processing timestamps, and failure details
- **password_reset_token** - Password recovery tokens
- **refresh_token** - Hashed refresh tokens used for session renewal, rotation, revocation, and logout

Email login OTP codes are stored in Valkey/Redis with TTL and are not persisted in MySQL. Refresh tokens are stored in MySQL only as hashes; the raw refresh token is sent to the browser in an HttpOnly cookie. Each row also stores the client address and the `User-Agent` header, shortened to 512 characters. A value longer than 64 characters cannot be an IP address and is not stored.

Portfolio images are stored in Supabase cloud storage.

## 🤝 Contributing

Contributions are welcome! Please feel free to submit a Pull Request.

## 📧 Contact

**GitHub**: [@chrisitstyle](https://github.com/chrisitstyle)

---

⭐ If you find this project useful, please consider giving it a star!

## Service duration and technical buffer

Public `GET /offers` and `GET /offers/{idOffer}` return both `durationMinutes` and `bufferMinutes`.
Creating, editing and deleting offers still require administrator access.
Offer names must be nonblank and contain at most 45 Unicode code points.
Prices must be between 0.01 and 999.99 PLN inclusive and representable exactly in grosze.
For example, `12.340` is accepted and `12.345` is rejected without rounding.
Online payment methods may have separate minimum amounts.

POST and PUT under `/offers` accept both fields. Duration is 5–180 minutes and buffer is 0–30 minutes,
both in five-minute increments. Legacy creates default to 30/0 and updates retain omitted values.
The admin form starts with a 30-minute duration and a zero-minute buffer. Editing loads the saved
values. Both fields must be filled in before saving. Total occupancy is shown only when both values are valid.
The form accepts a decimal point or comma and trailing zeros, but no scientific notation.
It sends prices with a decimal point without rounding.

Both types of order capture name, price and times when booked or when switching services.
The profile and order APIs share `BookedOfferDTO`, including both historical times and `totalMinutes`.
Customer views show only service time. Administrator views also show buffer and total occupancy. Offer and order cache keys use the `v2:` prefix with unchanged TTLs.
V15 contains only schema changes. It adds timing columns with 30/0 defaults and MySQL constraints
for both ranges and steps. A fresh database using only versioned migrations starts with an empty catalogue.
Appointment locks cover the half-open interval `[start, start + duration + buffer)` in five-minute units.
A unique time index prevents overlapping bookings across registered and guest orders. Each unit has exactly
one owner; foreign keys cascade deletion when an order is deleted. The database would also cascade from a user,
but `DELETE /users/{idUser}` returns HTTP 409 for a user with any order or password reset token, and HTTP 403 for
the administrator's own account. Order creation persists the
owner before its units in the same transaction. Updates retain common units, claim additions in ascending
order and release obsolete units. A conflict rolls back the complete transaction. Status-only changes do
not revalidate historical dates. Payment/order/slot lock ordering is preserved. MySQL deadlock victims
are retried once around database transactions only, after rollback; Stripe I/O is outside this retry.
Pending payments keep the full interval until authoritative cancellation or expiry reconciliation.

### Appointment availability API

Public and administrator availability use the same booking horizon. An out-of-range day or month, new booking or changed start returns HTTP 400 with the inclusive cutoff in `ErrorDTO.message`. Nearest-start searches cover at most 90 days including the first day and stop at the horizon. For a half-open range, the exclusive end may be January 1 immediately after the final bookable December.

`GET /appointments/availability?offerId=3&date=YYYY-MM-DD` is public and uncached. It returns `offerId`,
`date`, `timeZone` (`Europe/Warsaw`), `intervalMinutes` (15), `closed`, and `slots` containing `time`
and `available`. All starts within opening hours are listed; elapsed, occupied and overrunning intervals
are unavailable. Closed days return an empty list. Invalid parameters or past dates return 400, an
unknown offer 404. One offer lookup and one covering indexed range scan suffice for an open day,
regardless of occupancy. Tests verify this query plan on MySQL 8.0. Reservation details and buffer length are
absent from this response.

`GET /appointments/availability/monthly?offerId=3&month=YYYY-MM` is also public. It returns every day of the
month with `availableStartCount` and a `status`:

| Status | Meaning |
| --- | --- |
| `PAST` | The day is before today |
| `CLOSED` | The salon is closed |
| `FULL` | No start is available |
| `LIMITED` | One or two separate visits fit |
| `AVAILABLE` | At least three separate visits fit |

`availableStartCount` counts all available starts, including overlapping alternatives, so it can exceed the
number of visits that fit. Optional `includeNext=true` adds `nextAvailability` with the nearest available start
within 90 days including today. It is accepted only for the current salon month. A past month, a month beyond
the booking horizon or `includeNext` for another month returns 400.

New booking writes independently validate a future quarter-hour start and the complete occupied interval.
`POST /orders` and `POST /guestorders` retain their existing request and idempotency contracts.
Slot uniqueness conflicts return HTTP 409 with `code: APPOINTMENT_SLOT_TAKEN`; unrelated integrity
failures are not relabeled as slot conflicts.

### Idempotency of bookings and moves

These operations require an `Idempotency-Key` header. Keys do not expire, ignore letter case and are separate for
each operation. Repeating a request with the same key and data has a different result for each operation:

| Operation | Result of a repeated request | Key after a rejected request |
| --- | --- | --- |
| `POST /orders`, `POST /guestorders` | 201 with the original order ID and checkout URL. An unfinished online checkout is resumed. 409 if the online payment can no longer be completed | Free if the booking was rejected before it was saved |
| `POST /admin/appointments` | 201 with the current state of the booking, including later moves or cancellation. 404 if it was deleted | Bound to the submitted data |
| `POST /admin/appointments/{type}/{id}/reschedule` | 200 with the original result, even if the appointment has changed since | Bound to the submitted data |

The same key with different data returns 409. So does the same key sent by another user, except for guest
bookings, which have no user. After an uncertain result, such as a timeout or HTTP 500, retry with the same key
and data. To change the data after a rejected administrator request, use a new key.

### V16 migration and recovery

Run migrations with application writers stopped. V16 validates old slot/order correspondence, future or
ongoing intervals, five-minute alignment, default salon hours and overlaps before switching tables.
Finished visits remain in `appointment_slot_archive_v15`; their records and original IDs are preserved.
Valid future starts on a five-minute grid survive even when they are not quarter-hour starts.
V16 constructs and verifies a private staging table, then atomically renames both tables. Original start
IDs are retained for migrated visits. No real appointment is automatically moved or cancelled.

MySQL DDL is not fully transactional: inspect any reported data conflict before correcting it and using
Flyway repair. The source survives pre-switch failure. A retry rebuilds only the private staging table;
an interrupted history write after the rename recognizes the completed switch. Keep the archive until
its retention and removal are explicitly approved. V16 checks the default weekly schedule documented
above; deployments with customized hours must review legacy intervals before upgrading.

Tests on MySQL 8.0 verify the actual two-FK table, owner CHECK rejection, foreign key rejection and
DELETE CASCADE through both order types and the user. Recheck these tests on a MySQL upgrade.

### DEV fixtures

Only DEV loads the repeatable scripts from `db/dev-migration`. On an empty DEV database,
`R__sample_data.sql` creates 16 services and 42 orders with explicit times. When upgrading an earlier
DEV seed, it fills default timing values from the sample catalogue by service name, using the booked
name for historical orders even if the original offer was deleted. Unknown names retain 30/0.
The sample scripts require MySQL
temporary table and routine privileges. The data script identifies a legacy seed via Flyway history,
matches original orders and moves only unchanged examples to corrected dates. A first seed on a
populated database without that history stops. Ambiguous matches and conflicting appointments fail
the transaction. Inspect the reported conflict before retrying. Never reset a shared database.
The DEV-only `dev_sample_order` table links the independent payment seed to those orders.
Foreign keys remove links when orders are deleted. Re-running the scripts preserves edits and existing
payments. Only missing sample cash payments are created from booked prices. No Stripe requests are made.

Before V16 on DEV only, `DevAppointmentMigrationCallback` reuses `R__sample_data.sql` to correct
recognized old fixtures before versioned migrations run. Empty databases are skipped. The script supports
both the V15 single-start schema and the final owned-unit schema; no catalogue data is embedded in V16.
The callback uses the MySQL parser from the pinned Flyway 12.3.0 dependency; migration regression tests
must accompany Flyway upgrades. Original V14 scripts and stage-one scripts are preserved as test fixtures.
Repeatable seeds insert missing units only for their registered owner and stop on a conflicting owner.


### Administrative appointment calendar

Open **Appointment calendar** in the administrator panel at `/adminpanel/calendar`. The `view` (day, week, month) and `date` (YYYY-MM-DD) URL parameters can be bookmarked. Times and opening hours use Europe/Warsaw. The toolbar shows the live connection state and supports manual refresh.

**Live updates require one backend instance.** Set `CALENDAR_SSE_ENABLED=false` before scaling out and restart all backend instances. The default is `true`. With SSE disabled, the authorized stream endpoint returns HTTP 204 and the calendar uses 60-second polling until reopened. The emitter registry is local to the JVM. Multiple instances would need a shared event broker such as Valkey Pub/Sub.

The active tab opens `GET /admin/appointments/calendar/stream` using an ADMIN bearer token in the Authorization header. Keep this route out of response caches and disable proxy buffering and compression for it (e.g. Nginx `proxy_buffering off`, `gzip off`, `proxy_read_timeout 60s`). Forward Authorization and allow the configured frontend origin. Prefer HTTP/2. Check that the first `ready` arrives immediately and idle heartbeats arrive every 15 seconds. The limit is five streams per administrator and 256 per instance. Roles are checked in one batch every 30 seconds. A connection ends by JWT expiry. Logout closes the client stream and revokes the refresh cookie under the existing authentication policy.

After commit, `appointment-changed` carries a typed appointment ID, version, change type and applicable old/new Warsaw intervals. It only invalidates REST snapshots. Event IDs support deduplication within a tab, without durable replay. Reconnection, visibility changes and `resync` reconcile active calendar, details and availability queries. A healthy stream gets a five-minute safety refresh. With no heartbeat for 45 seconds the client reconnects with backoff and falls back to 60-second polling. Hidden and offline tabs pause automatic updates. To verify, open two independent admin sessions, create a test booking, change its date and check both ranges. Repeat with the stream blocked and then restored.

`GET /admin/appointments/calendar?from=2026-12-28&to=2027-01-04` requires ADMIN and accepts up to 42 calendar days in a half-open range. It returns weekly opening hours and scheduled or completed visits, using the booked offer snapshot for service duration and buffer. Older visits can have the V15 defaults of 30 minutes and no buffer. Cancelled visits remain available in the existing administration tables.

On narrow screens the week scrolls within the calendar with the hour labels pinned, and the month shows appointment counts. Expand the appointment list to read the complete information for compact cards. Hatched intervals indicate the booked buffer in day and week views.

Calendar filters apply to all views and the grouped appointment list. The service filter uses the names stored at booking within the current date range. Show cancelled appointments to include them in the results. They appear in a separate row above the timed grid and never block availability.

`POST /admin/appointments/calendar/search` accepts the same date bounds in JSON with optional search text and filters. Search text stays in the request body. Results contain compact appointments and the service options for the range. Opening an appointment fetches `GET /admin/appointments/calendar/{type}/{id}`, where the type is `order` or `guest-order`. The details panel displays the booked price, duration and buffer, and any contact and payment information on record. Both endpoints require ADMIN and return `Cache-Control: no-store`.


Use **Add appointment** or select a free time in the day or week grid to book on behalf of a registered customer or guest. An empty date cell in the month grid prefills the date. Admin starts use five-minute increments. Customer starts still use fifteen minutes. Both use the same reservations for service time and buffer. The calendar collects cash-at-salon bookings. Guests need a phone number and can omit their email. A confirmation can be sent after commit when an address is available.

The ADMIN-only creation endpoint is `POST /admin/appointments` with an `Idempotency-Key`. A key belongs to one administrator and one payload, including the customer type. `GET /admin/appointments/availability` and `POST /admin/appointments/customers/search` supply the form. Availability comes from the salon schedule and occupied time units, independently of calendar filters. Flyway V18 allows a null guest email, while public booking still requires one. An existing guest email cannot be removed when editing a booking. The API accepts up to 45 Unicode code points each for the guest's first name, last name and phone number. Flyway V20 expands user and guest email addresses to 254 Unicode code points. This storage limit is independent of SMTP octet limits. The frontend checks the same code point limits before submission and displays inline errors in Polish or English without truncating pasted input. Admin-created accounts also require a valid email format. Existing addresses are preserved.

### Rescheduling appointments

ADMIN can move a future scheduled appointment by dragging it or by opening its details. The compact month uses the day and list shortcuts. The salon clock is Europe/Warsaw. The service snapshot and payment are retained. Cash and on-site card require `NIE_WYMAGANA`, online payments require `OPLACONA`. A refund record or a missing payment blocks a move. A move that these rules block returns HTTP 409 with `APPOINTMENT_NOT_FUTURE_OR_PLANNED` or `PAYMENT_NOT_ELIGIBLE` in `code`, like the availability preview. A missing appointment returns HTTP 404.

- `GET /admin/appointments/{type}/{id}/reschedule/availability` takes `date` or a half-open `from` and `to` range of up to 42 days. The result includes available local starts, the version and snapshot durations. Optional `includeNext=true` searches up to 90 days within the booking horizon. The current start is excluded.
- `POST /admin/appointments/{type}/{id}/reschedule` requires `Idempotency-Key` and a JSON body with `newStart`, `expectedVersion` and `sendNotification`. Retry an uncertain result with the identical key and body. A version conflict requires a new review. Email is dispatched after commit when requested and an address exists.
- Flyway V19 adds order versions and durable replay results. Update the admin frontend together with the backend. Existing order PUTs require `expectedVersion` in JSON and admin cancellation POSTs require the query parameter of that name. Read the version from the reservation originally shown to the administrator.



Flyway V17 adds a non-unique visit_date index to each reservation table so the calendar can use date range scans as appointment history grows.

For local verification use the DEV profile with a disposable MySQL database and Valkey, then verify the calendar after placing and cancelling a fictional pay-at-salon reservation.
