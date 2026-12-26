# YourBarbershop frontend

The frontend uses React 19, Vite, pnpm, Vitest with React Testing Library, and ESLint. Use Node.js 24 and pnpm 12.29.0 (see `package.json`). The local SonarScanner for NPM requires Node.js 22.12.0 or newer.

## Setup

Run these commands from `frontend/` in Git Bash or a POSIX shell.

```bash
cp -n .env_example .env
pnpm install --frozen-lockfile
```

Configure the public API, Supabase and reCAPTCHA settings in `.env` as described in the [project README](../README.md). Vite exposes `VITE_*` values to browser code. Keep secrets out of these variables. Only use a public Supabase client key. Never put a service role key, a signing secret or a server credential in a Vite setting.

Local Vite reads `frontend/.env`. The root Make targets `frontend-dev` and `frontend-build` pass only the five public project overrides from the shell. They do not load the root `.env`. If you previously relied on that file, configure the public values in `frontend/.env`. `make frontend-install` passes no application settings. Docker Compose resolves the same five names from the root `.env` or exported shell variables and passes them to the running Vite server. The image build excludes local environment files. The browser uses `VITE_API_URL` for the backend and `VITE_RECAPTCHA_SITE_KEY` for reCAPTCHA. Gallery access uses `VITE_SUPABASE_PROJECTURL`, `VITE_SUPABASE_PUBLICAPIKEY` and `VITE_SUPABASE_CDNURL`. Keep the server-side settings for `api/keepalive.js` in the function's deployment environment.

Vite embeds public settings during a production build. Rebuild after changing them. For the Docker development server, recreate the frontend container after changing its environment. When adding a public setting, update both templates, the Compose frontend allowlist and the [isolation check](../README.md#verify-container-isolation). Run `node scripts/verify-environment-isolation.mjs --all` from the repository root to verify the bundle and source maps using synthetic inputs.

Both `pnpm start` and `pnpm run dev` listen on [localhost:3000](http://localhost:3000) by default. To allow access from other devices on a trusted network, run `pnpm run dev --host 0.0.0.0` explicitly. The Docker image supplies this flag inside the container so the published port and HMR work from the host. Vite reads the development port from `vite.config.mjs` in both environments.

## Build and test

| Command | Result |
| --- | --- |
| `pnpm run build` | Create the production bundle in `build/`. |
| `pnpm run lint` | Run ESLint. |
| `pnpm test` | Start Vitest in watch mode locally. |
| `pnpm run test:run` | Run all tests once. |
| `pnpm run test:coverage` | Run the suite with V8 coverage and write text, HTML and LCOV reports. |

Open `coverage/index.html` to inspect coverage. The report includes untested JS and JSX sources. Test files, test helpers and the Vitest setup file are excluded from coverage.

## Date and Time Handling

- Keep `visitDate` and `orderDate` as local calendar fields. Submit visits as `YYYY-MM-DDTHH:mm:ss` without an offset. Local sorting preserves fractional seconds. Searches still match the original ISO text.
- The booking form compares slots with the device clock expressed in `Europe/Warsaw`. It refreshes on minute boundaries and visibility changes and checks again on submission. An elapsed day or time is cleared without removing the other form fields. Administrative edits allow historical dates. The backend decides whether the slot is available.
- Use the UI language for formatting and the Warsaw zone for displaying instants. Audit logs include the offset at each event to distinguish repeated hours. The payment countdown uses `holdUntil - serverTime` and elapsed monotonic time, including across clock changes.

Run the time-related tests from `frontend/` in separate processes. The test suite checks the actual time zone inside the Vitest worker against `EXPECTED_TZ`.

```bash
for zone in UTC Europe/Warsaw America/New_York Asia/Tokyo; do
  TZ="$zone" EXPECTED_TZ="$zone" pnpm run test:run src/api/dataParser.test.js src/components/__tests__/BookingDateTimePicker.test.jsx || exit 1
done
```

In PowerShell, restore the original process environment after the run.

```powershell
$previousZone = $env:TZ
$previousExpected = $env:EXPECTED_TZ
try {
    foreach ($zone in 'UTC', 'Europe/Warsaw', 'America/New_York', 'Asia/Tokyo') {
        $env:TZ = $zone
        $env:EXPECTED_TZ = $zone
        pnpm.cmd run test:run src/api/dataParser.test.js src/components/__tests__/BookingDateTimePicker.test.jsx
        if ($LASTEXITCODE -ne 0) { throw "Vitest failed in $zone" }
    }
} finally {
    $env:TZ = $previousZone
    $env:EXPECTED_TZ = $previousExpected
}
```

## SonarQube

Follow the [local SonarQube setup](../README.md#local-sonarqube) and run `make sonar-frontend` from the repository root. Make runs Vitest coverage without scanner credentials, then passes only the selected frontend token as `SONAR_TOKEN` to the local scanner. No global scanner installation is needed.

For direct use from `frontend/`, provide `SONAR_FRONTEND_TOKEN` through a secure shell environment. The pnpm scripts do not load the repository's token file.

- With a current `coverage/lcov.info`, use `SONAR_TOKEN="$SONAR_FRONTEND_TOKEN" pnpm run sonar` to scan without rerunning tests.
- `pnpm run sonar:full` runs coverage and then scans. It requires `SONAR_TOKEN` in the process environment for the entire script. Prefer the Make target to keep the scanner credential out of Vitest.

Both scans wait for the Quality Gate. Builds, lint and tests work independently of the server.

## Offer timing

The catalogue, booking form and profile display service minutes. The profile uses the booked snapshot.
Customers and administrators share `GET /offers` and the `["offers"]` query key.
The API returns both times. Only administrator views display the buffer and total occupancy.
Both offer forms require an explicit duration (5–180 minutes) and a technical buffer (0–30, initially zero)
in five-minute increments. Total occupancy is the sum of both inputs. Administrative order tables use the
historical values. These fields do not change the appointment picker or salon opening hours.


### Live appointment availability

The shared guest/customer BookingForm uses service, Warsaw date, then time. The service field uses Radix Select with local CSS. Options expose name, price and duration, and keyboard typeahead matches the name. The selected name wraps in the trigger, with price and duration beneath it. The public
`GET /appointments/availability?offerId=...&date=...` response supplies every start and its
availability; the client does not calculate service/buffer occupancy or opening hours.
`useAppointmentAvailability` keys requests by `["appointmentAvailability", offerId, date]`,
passes AbortSignal, polls every 60 seconds in an active tab and refreshes on visibility/focus
and reconnection. Parameter changes clear the selection. Elapsed and unavailable times are
blocked, with live status messages and keyboard-operable Bootstrap buttons.

Submitting rechecks availability. A lost booking response retains the idempotency key and
allows retrying the identical payload even if its own reservation now occupies the time.
Choosing another service/date/time resets the attempt. Only HTTP 409 with
`APPOINTMENT_SLOT_TAKEN` clears the time and refreshes availability. Successful bookings
invalidate availability for that day across all services before checkout redirection.
An unavailable backend blocks booking; static demonstration content remains available.

## Customer availability calendar

Both customer forms share `BookingDateTimePicker`. The current salon month uses `includeNext=true` on the monthly availability GET to include the first free start in the next 90 Warsaw calendar days. Viewing another month keeps this proposal and loads the displayed month separately. Selecting the shortcut verifies the exact time with a fresh daily GET and reuses that response for the list of times; the booking still requires explicit submission. `BookingForm` shows the appointment summary for a valid selection using the loaded offer price and service duration. The displayed end time excludes the booking buffer. The inline, Monday-first DayPicker calendar displays the four, five or six weeks that intersect the displayed month. Local CSS uses the existing theme tokens; no Tailwind or additional UI system is required. DayPicker is pinned to `@daypicker/react` 10.0.3. The pnpm 12 lockfile contains **two YAML documents**: the package-manager lock followed by the application lock. Preserve both; use the declared pnpm version and `pnpm install --frozen-lockfile`.

- `GET /appointments/availability/monthly?offerId=3&month=2030-09` returns `offerId`, `month`, `timeZone` and every calendar day's `{date, status, availableStartCount}`. Status is `PAST`, `CLOSED`, `FULL`, `LIMITED` or `AVAILABLE`; malformed/past months return 400, an unknown service returns 404. Only this exact GET and the existing daily GET are public.
- Counts are available **start times**, which may overlap. The `LIMITED` indicator means at most two nonoverlapping service-plus-buffer intervals fit, calculated greedily from the same starts used by the daily endpoint. `LIMITED_CAPACITY` in `AppointmentAvailabilityService` controls the threshold. No reservation owner or technical buffer is returned.
- One offer read and one indexed `appointment_slot.visit_date` range read cover the month. Computation shares the daily rules and uses the injected Warsaw clock. It does not impose a new booking horizon, introduce a holiday calendar, or alter reservation writes, locks or payments.
- Monthly query key: `["appointmentMonthlyAvailability", offerId, "YYYY-MM"]`; stale time 60 seconds, collection after 10 minutes, active polling every 120 seconds, no background polling. Focus/reconnection and Warsaw date rollover refresh availability. The daily query policy is unchanged. Booking success or slot conflict invalidates the affected day and month across all services. Remote cancellations become visible through refresh and the existing pre-submit check.
- Nonempty Morning / Afternoon / Evening tabs show every available start in the active period. Keyboard arrows and Home/End change tabs. The active period survives date changes when still available; switching away clears an invisible selected time. Calendar month changes clear date/time but preserve customer/payment data.
- An uncertain write retains its original payload and idempotency key in component memory. Calendar navigation and selection changes cannot discard it. “Check previous booking” retries the original request independently of current calendar availability, with duplicate clicks coalesced. Different payloads use different keys. This recovery is scoped to the mounted booking form; it is not persisted in browser storage.
- Monthly indicators are advisory. A daily refresh precedes a new submission, and the backend remains authoritative. Errors/offline show unconfirmed availability rather than a full month.

Run the booking/calendar/hook Vitest tests before the complete frontend suite, then `pnpm run lint` and `pnpm run build`. Backend regression covers `MonthlyAppointmentAvailabilityIntegrationTest`, existing availability/conflict tests, cancellation and registered/guest idempotency tests in isolated MySQL/Valkey Testcontainers. SQL measurements assert two Hibernate reads and a covering indexed range scan. Browser checks should include PL/EN, both forms, widths 320/375/390/430/768/desktop, six-week months, loading/error states, keyboard focus and reduced motion. Do not use real Stripe payments or a non-test database for verification.
