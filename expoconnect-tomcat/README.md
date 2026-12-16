# ExpoConnect: Java API on Tomcat + static HTML pages

- **The API** is a Java servlet on Tomcat 10.1. It serves `ExpoConnect.jsp` with a `Command` and `google-callback.jsp` for Google. In the shared deployment, LSApi owns the public JSP files and forwards requests to this servlet.
- **The pages** are static HTML files. They work:
  - served by Tomcat;
  - hosted anywhere else (for example S3, sent to a client as a link);
  - opened straight from disk.
- **The database** is the company MySQL 8.0 schema `leadspot_main`. See [the Flyway baseline](src/main/resources/db/mysql/V1__expoconnect.sql).
- **No framework:** plain Java classes, JDBC with hand-written SQL, Flyway for the schema. Java 17 or newer.

## Run it in Eclipse

1. Install **Eclipse IDE for Enterprise Java and Web Developers**, a **JDK 17+**, and **Apache Tomcat 10.1**.
2. Set the approved company MySQL connection and existing encryption key in the Tomcat launch environment. For workstation runs, set `EXPO_DB_MIGRATE=false`, `EXPO_SEED=false`, `EXPO_DEMO_LOGIN=false`, and `EXPO_JOBS=false`. See [SETUP.md](../SETUP.md#1-run-from-the-source-code).
3. In Eclipse, **File → Import → Maven → Existing Maven Projects**, then pick this folder (`expoconnect-tomcat`).
4. Add Tomcat to Eclipse:
   - Open **Window → Show View → Servers**.
   - Choose **New → Server → Apache → Tomcat v10.1**.
   - Point it at the Tomcat folder and pick the JDK.
5. Right-click the project and choose **Run As → Run on Server → Tomcat v10.1**.
6. Open **http://localhost:8080/expoconnect/** and sign in with a company-approved account.

Supply `EXPO_DB_URL`, `EXPO_DB_USER`, `EXPO_DB_PASSWORD`, and `EXPO_ENCRYPTION_KEY` through the Tomcat environment. For RDS use `sslMode=VERIFY_IDENTITY` and a Java trust store with the RDS root CA. Enable `EXPO_DB_MIGRATE` only during an approved installation or upgrade. Flyway validates the migration history in `expo_ACTIVITY_schema_history` at startup.

**Without Eclipse**, build the WAR with `mvnw -DskipTests package` after the automated tests pass. Copy `target/expoconnect.war` into Tomcat's `webapps` folder.

## Send the pages to a client (S3 or any web host)

```
powershell -File build-client-pages.ps1 -Api https://api.leadspotting.com/expoconnect/ExpoConnect.jsp
```

- This copies the pages (HTML, `js/`, `css/`, `i18n/`, `assets/`) into `client-pages/` and sets the API address in `client-pages/js/config.js`.
- Upload the folder as it is, for example to the same S3 bucket as the other client pages.
- **The link for a client:** `…/client-pages/index.html?event=<the event's sign-up link name>` (`?Event=` works too). The sign-up link name is set in Event setup. Without it, the sign-in page shows the demo picker (if demo sign-in is on).
- **The API side:** use the public LSApi HTTPS address for `ExpoConnect.jsp`. Set `EXPO_API_URL` to that address and `EXPO_BASE_URL` to where the pages are hosted. ExpoConnect uses these settings for emails and Google sign-in.

## Open the pages from disk

- Double-click `src/main/webapp/index.html`. The pages call the LSApi gateway at `http://localhost:8080/lsapi-expo/expoconnect/ExpoConnect.jsp`, set in [`js/config.js`](src/main/webapp/js/config.js).
- The static pages also accept `?Api=<LSApi address>`.
  - Only `http://localhost` and `https://*.leadspotting.com` addresses are accepted.
  - The browser remembers the address.
- **Only from a web address:** Google sign-in (the browser can't return to a file after the Google login), notifications and the offline copy.

## The API

Every call is a form post to `ExpoConnect.jsp`:

```
POST ExpoConnect.jsp
  Command=GetMe            the command
  Token=…                  the sign-in token (from SignIn / DemoSignIn)
  Lang=he                  language of messages: en or he
  id=12, eventId=3 …       simple fields
  Data={"reason":"…"}      structured input, as JSON
```

Answers:

```
{"status":"ok","result":{…}}
{"status":"error","error":{"code":"notLoggedIn","message":"…"}}   with an HTTP error status
{"status":"error","errorCode":"UNSUPPORTED_COMMAND",…}            an unknown command
```

- **No preflight.** Form posts reach another site without a CORS preflight, and the API answers `Access-Control-Allow-Origin: *`. That's why the pages work from any address.
- **Sign-in tokens.**
  - A token is valid for 8 hours after its last use.
  - The database keeps only its SHA-256 (table `login_session`).
  - A page keeps the token in the browser's local storage. No cookies, so no CSRF.
- **Public reads** (marked `Api.GET`) also work as GET, for example `ExpoConnect.jsp?Command=GetAuthOptions`, logos (`?Command=GetLogo&Id=…`) and the personal calendar feed (`?Command=GetCalendarFeed&token=…`).
- **Files** (CSV exports, `.ics`, the personal data export) come back as downloads with a file name; the pages save them.
- **The command list:** `ExpoConnect.jsp?Command=ListCommands` lists every command with its role and options. The page `api.html` shows it.
- **Limits:** 600 calls and 90 changes per minute per person (or address), 30 sign-in attempts per 5 minutes per address. Form posts up to 20 MB (logos and venue maps are sent as data URLs); Tomcat's own 2 MB form limit doesn't apply because the API reads the body itself.

### Where things are

| Path | What |
|---|---|
| `…/web/ExpoConnectEndpointServlet.java` | Registers the commands and handles the Google return after sign-in or calendar setup. |
| `…/commands/` | The commands: read the fields, call the services, return the answer (`MeetingCommands`, `DiscoverCommands`, `EventSetupCommands`, …). |
| `…/web/Api.java`, `Call.java` | Runs a command: roles, transaction, rate limits, JSON answer, errors. `Call` has the fields and who is signed in. |
| `…/web/AppListener.java` | Start-up: settings, database pool, schema, demo data, background jobs. |
| `…/service/`, `…/auth/`, `…/integration/` | The business logic, Google and SalesBrief. |
| `…/model/` | One class per table. |
| `…/dao/` | One data access class per table, with plain SQL. |
| `…/db/Db.java` | Transactions and queries. Each command runs in one transaction. |
| `src/main/resources/db/mysql/` | MySQL Flyway migrations. Add a new versioned script for future schema changes. |
| `src/main/webapp/*.html`, `js/`, `css/`, `i18n/` | The pages. `js/app.js` has `api(command, fields, data)` and `download(…)`. |

### Adding a command

1. Write a static method in a class under `commands/`. It takes a `Call` and returns the answer: a record, a Map or a List.
2. Register it in `ExpoConnectEndpointServlet.java`.
   ```java
   .command("GetSomething", Role.PARTICIPANT, SomethingCommands::get)
   ```
3. Call it from a page:
   ```js
   const r = await api('GetSomething', { id: 5 });
   ```

**Saving changes.** There is no automatic "dirty checking": after changing an object that was read from the database, call its DAO's `update` (for example `Daos.participants.update(p)`). With `EXPO_UNSAVED_CHANGES=warn` (the default) a forgotten save is logged; the tests run with `fail`.

### Background jobs

Started with the application (switch off with `EXPO_JOBS=false`): sending queued emails and webhooks (every 5 s), meeting housekeeping and reminders (every minute), daily summaries and expired sign-ins (every 10 minutes), chat retention (nightly).

## Windows launcher and tests

The [Windows launcher](../SETUP.md#1-run-from-the-source-code) starts Tomcat at http://localhost:8081/expoconnect/ with `leadspot_main`. The pages use the LSApi URL from the company launcher.

The [default test run](../SETUP.md#2-run-automated-tests) skips the database integration suite. That suite requires its own test database credentials.

## Settings

Each setting can be an environment variable (as listed), a `<Parameter>` in context.xml (`expo.db.url` style), or a Java `-D` property.

| Setting | Default | What |
|---|---|---|
| `EXPO_DB_URL`, `EXPO_DB_USER`, `EXPO_DB_PASSWORD` | Required | The company MySQL schema `leadspot_main` and its login. The JDBC driver verifies the server identity by default. |
| `EXPO_DB_MIGRATE` | false | Apply the ExpoConnect Flyway migrations at startup |
| `EXPO_DB_READ_ONLY` | false | Open MySQL runtime connections in read-only mode |
| `EXPO_DB_POOL_SIZE` | 20 | Database connections |
| `EXPO_SEED` | false | Create the demo events and people in an empty database |
| `EXPO_DEMO_LOGIN` | false | The "pick a demo person" sign-in (`false` on a real server) |
| `EXPO_BASE_URL` | http://localhost:8080/expoconnect | Where the pages are: links in emails, the return address after Google |
| `EXPO_API_URL` | from the request | The API's public address, used in links it hands out (images, calendar feed). Set it behind a proxy. |
| `EXPO_ORGANIZER_EMAILS`, `EXPO_SUPER_ADMIN_EMAILS` | | Comma-separated emails that become organizers / super-admins |
| `EXPO_ENCRYPTION_KEY` | Required | The key already used by the database for encrypted fields. |
| `EXPO_REQUIRE_2FA_FOR_ADMINS` | false | Organizers and admins must use two-step sign-in |
| `EXPO_MAIL_HOST`, `EXPO_MAIL_PORT`, `EXPO_MAIL_USERNAME`, `EXPO_MAIL_PASSWORD`, `EXPO_MAIL_STARTTLS`, `EXPO_MAIL_FROM` | not set | SMTP for emails. Without it, emails stay in the outbox (super-admins see it). |
| `GOOGLE_CLIENT_ID`, `GOOGLE_CLIENT_SECRET` | not set | Google sign-in and calendar. Register `<API address>/google-callback.jsp` as the redirect address in the Google console (or set `GOOGLE_REDIRECT_URI`). |
| `SALESBRIEF_ENABLED`, `SALESBRIEF_ENDPOINT`, `SALESBRIEF_USER_ID` | | LinkedIn briefs from SalesBrief |
| `EXPO_PUSH_CONTACT` | | Contact address sent with web push |
| `EXPO_METRICS_TOKEN` | | When set, `GetMetrics` (Prometheus text) needs `Authorization: Bearer <token>` |
| `EXPO_RATE_LIMIT_ENABLED` | true | The rate limits above |
| `EXPO_MAX_POST_BYTES` | 20971520 | Largest form post |
| `EXPO_UNSAVED_CHANGES` | warn | `warn`, `fail` or `off`: what to do when a changed object wasn't saved |
| `EXPO_JOBS` | true | The background jobs |

**Backups:** use MySQL backups, such as managed snapshots or `mysqldump` for the ExpoConnect tables.
