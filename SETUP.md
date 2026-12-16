# ExpoConnect B2B: setup guide

The app is a Java API on Tomcat 10.1 (`ExpoConnect.jsp?Command=…`) plus static HTML pages. The pages can be served by the same Tomcat, hosted anywhere else (for example S3, sent to a client as a link) or opened from disk. No Node.js, no front-end build. The code is in `expoconnect-tomcat/`, and its [README](expoconnect-tomcat/README.md) has the API, every setting and how to add a command.

The [handover section](#4-handover-what-the-backend-engineer-needs) lists access, tools, and work for the backend engineer.


## What's needed to set it up

**To develop**, use Java JDK 17 or newer and access to the company MySQL 8.0 schema `leadspot_main`. Use Tomcat 9 for LSApi. The first build downloads the libraries.

**For a real event:**

- **A server with Tomcat 10.1** and Java 17+. A Linux virtual machine at AWS, Azure or Google Cloud, or the company's existing Tomcat (`api.example.com`). 2 CPUs and 4 GB RAM are enough for a pilot.
- **MySQL 8.0** on the approved company database server.
- **HTTPS addresses** for the API and the pages, e.g. `https://api.example.com/expoconnect/ExpoConnect.jsp` and the pages on S3. Google sign-in, push on phones, calendar subscriptions and table QR codes need public `https://` addresses.
- **An email service (SMTP)**: SendGrid, Amazon SES, Mailgun, Microsoft 365 or Google Workspace, a sender address such as `no-reply@leadspotting.com`, and the SPF, DKIM and DMARC DNS records the provider gives (otherwise mail lands in spam).
- **The existing ExpoConnect encryption key**, stored in the company secrets manager.
- **Optional SalesBrief.** Set an authorized endpoint and user ID for live LinkedIn details. The default uses sample data.
- **Optional:** a Google OAuth client (sign in with Google, Google Calendar), a monitoring service.


## 1. Run from the source code

Load the approved database settings and existing encryption key into the process environment. Keep the settings files and trust store outside Git.

From the ExpoConnect repository root, prepare and start the backend.

```powershell
cd expoconnect-tomcat
.\mvnw.cmd test-compile dependency:build-classpath "-Dmdep.outputFile=target/classpath.txt" "-Dmdep.includeScope=test"
$env:EXPO_API_URL = 'http://localhost:8080/lsapi-expo/expoconnect/ExpoConnect.jsp'
$env:EXPO_BASE_URL = 'http://localhost:8081/expoconnect'
$dependencies = (Get-Content target/classpath.txt -Raw).Trim()
java -cp "target/classes;target/test-classes;$dependencies" com.leadspotting.expoconnect.DevServer 8081
```

Tomcat starts at http://localhost:8081/expoconnect/. The runner validates `leadspot_main` and its migration history. It disables migrations, demo data, demo sign-in, and background jobs. Set `EXPO_DB_READ_ONLY=true` to open connections in read-only mode. On a company workstation with the protected launcher already installed, you can also use `dev-server.ps1`.

In a second terminal, go to the `gateway` directory in this repository. Set `CATALINA_HOME` to Tomcat 9, then prepare and start the gateway.

```powershell
mvn -DskipTests package
.\devtools\Start-ExpoConnectGateway.ps1
```

Open [ExpoConnect](http://localhost:8081/expoconnect/). The pages use LSApi at port 8080. [GetHealth through LSApi](http://localhost:8080/lsapi-expo/expoconnect/ExpoConnect.jsp?Command=GetHealth) must return HTTP 200 with `result.status` set to `UP`.

For a separate Tomcat installation, see the [Eclipse setup](expoconnect-tomcat/README.md#run-it-in-eclipse).

## 2. Run automated tests

From `expoconnect-tomcat`, run the unit tests.

```powershell
.\mvnw.cmd test
```

The database integration tests skip unless you supply separate test database settings. They create and drop a test schema. Use the LSApi health check to verify the company connection.

### Source files

- `src/main/java/com/leadspotting/expoconnect/web/ExpoConnectEndpointServlet.java` registers each command with its name, role, and Java method.
- `src/main/java/com/leadspotting/expoconnect/`: `commands/` the commands, `service/` scheduling, matching, email, `dao/` and `model/` the tables with plain SQL, `auth/` sign-in, `integration/` SalesBrief and Google, `seed/` the demo data, `web/` running a command (roles, transactions, rate limits).
- `src/main/webapp/`: the web pages (HTML, CSS, plain JavaScript), `i18n/en.js` and `he.js` the texts.
- `src/main/resources/db/mysql/`: the active MySQL schema and Flyway migrations.
- The API documentation is in the app itself: `api.html`.


## 3. Deploy to Tomcat

### a. The database

Use the company MySQL schema `leadspot_main`. Verify that the server uses `lower_case_table_names=0` and the schema has both `expo_EVENT_event` and `expo_ACTIVITY_schema_history`. Check the application user's grants. With `EXPO_DB_MIGRATE=false`, startup checks the Flyway history and stops if a migration is missing or incompatible. Use the approved database change process for schema updates.

### b. Keys

```bash
openssl rand -hex 24        # EXPO_METRICS_TOKEN
```

Supply the existing database encryption key as `EXPO_ENCRYPTION_KEY`. Keep a separate copy in the company secrets manager so encrypted fields can be read after a restore.

### c. Settings (environment variables for Tomcat)

```bash
EXPO_DEMO_LOGIN=false                        # no demo picker
EXPO_SEED=false                              # no demo event and people
EXPO_REQUIRE_2FA_FOR_ADMINS=true             # two-step sign-in for organizers and admins
EXPO_BASE_URL=https://expo.example.com  # where the pages are (used in emails, invite links, QR codes)
EXPO_API_URL=https://api.example.com/expoconnect/ExpoConnect.jsp   # behind a proxy
EXPO_DB_URL=jdbc:mysql://<company-host>:3306/leadspot_main?sslMode=VERIFY_IDENTITY
EXPO_DB_USER=database-user
EXPO_DB_PASSWORD=<database password>
EXPO_DB_MIGRATE=false
EXPO_ENCRYPTION_KEY=<existing encryption key>
EXPO_METRICS_TOKEN=<metrics token>
EXPO_SUPER_ADMIN_EMAILS=admin@example.com
EXPO_ORGANIZER_EMAILS=organizer@example.com

EXPO_MAIL_HOST=<smtp host>
EXPO_MAIL_PORT=587
EXPO_MAIL_USERNAME=<SMTP user>
EXPO_MAIL_PASSWORD=<SMTP password>
EXPO_MAIL_STARTTLS=true
EXPO_MAIL_FROM=ExpoConnect B2B <no-reply@leadspotting.com>
EXPO_PUSH_CONTACT=mailto:support@leadspotting.com

# SalesBrief is optional. Set SALESBRIEF_ENDPOINT and SALESBRIEF_USER_ID only for live lookups.
GOOGLE_CLIENT_ID=<Google client ID>
GOOGLE_CLIENT_SECRET=<Google client secret>
```

On Linux, put them in Tomcat's `bin/setenv.sh` (`export NAME=value`), readable only by the Tomcat user. They can also be `<Parameter>` entries in the app's `context.xml` (`expo.db.url` style). The full list is in [expoconnect-tomcat/README.md](expoconnect-tomcat/README.md#settings).

### d. Deploy

1. After the automated tests pass, run `mvnw -DskipTests package` in `expoconnect-tomcat` to build `target/expoconnect.war`.
2. Copy it to Tomcat's `webapps/` folder. The API is then at `https://<server>/expoconnect/ExpoConnect.jsp`, and Tomcat serves the pages next to it.
3. **Pages for clients (S3):** `powershell -File build-client-pages.ps1 -Api https://<server>/expoconnect/ExpoConnect.jsp` writes `client-pages/` with that API address. Upload the folder; a client's link is `…/index.html?event=<the event's sign-up link name>`.

### e. HTTPS

Put HTTPS in front of Tomcat: the company's existing setup for `api.example.com`, a load balancer, or a web server such as Caddy or nginx forwarding to Tomcat's port. Set `EXPO_API_URL` to the public API address, so the links the API hands out (images, calendar feed) use it.

For staging through LSApi, deploy ExpoConnect on a private address that LSApi can reach. Set
`EXPO_API_URL` to the public LSApi JSP URL and `EXPO_BASE_URL` to the staging frontend URL.
Use the company MySQL schema `leadspot_main` and set `EXPO_DEMO_LOGIN=false` and `EXPO_SEED=false`.
Keep Google credentials unset for the password-only staging handover.

At the public entry point and in both apps, log the request path without the query string or
referrer. Calendar links and Google callbacks can carry credentials in the query string. In the
backend Tomcat's active `conf/server.xml`, use this `AccessLogValve` pattern at the host level:

```xml
pattern="%h %l %u %t &quot;%m %U %H&quot; %s %b %D"
```

See the [gateway staging checks](gateway/docs/staging.md).

### f. First sign-in

1. Open the address, choose **Create your account** with one of the `EXPO_SUPER_ADMIN_EMAILS` and confirm the email.
2. Turn on two-step sign-in when asked (required for admins).
3. **My events → New event**: set the dates, hours, tables, sectors and packages, then share the event's sign-up link or import people from CSV and send invite links.

### g. Google sign-in and Calendar (optional)

In Google Cloud Console create an OAuth client (Web application) with the redirect address `https://<server>/expoconnect/google-callback.jsp` (or set `GOOGLE_REDIRECT_URI`), enable the Google Calendar API and fill in the consent screen.

Until Google verifies the app, only test users added on the consent screen can connect their calendar. Google sign-in works only from pages on a web address, not opened from disk.

### h. Running it

- **Health check** for the load balancer or an uptime monitor: `GET ExpoConnect.jsp?Command=GetHealth`.
- **Metrics** for Prometheus / Grafana / Datadog: `GET ExpoConnect.jsp?Command=GetMetrics` with `Authorization: Bearer <EXPO_METRICS_TOKEN>`.
- **Backups:** use the database provider's managed backups and point-in-time restore. Store the encryption key separately from the backups.
- **Updating:** use the approved process for database changes. Replace the WAR after the schema is ready. Tomcat checks the schema during startup.
- **Before the first real event:** replace the placeholder text in `privacy.html` with the real terms and privacy policy, and check the libraries for known vulnerabilities (for example with OWASP Dependency-Check or the OSV scanner).


## 4. Handover

One backend engineer who is comfortable with Java on Tomcat and basic server work can run the whole thing. There's no separate front-end project: the pages are plain HTML and JavaScript next to the API.

### Skills

- **Java 17+, Servlets / JSP on Tomcat 10.1**, JDBC with plain SQL, database migrations with Flyway. No Spring or Hibernate.
- **MySQL**: managed databases, backups and restores.
- **Servers**: Tomcat, HTTPS in front of it, DNS, S3 for the client pages.
- **Email delivery**: an SMTP service and the SPF, DKIM and DMARC records.
- **Monitoring**: health checks, metrics and alerts (the API already provides them).
- **Plain JavaScript and HTML**, enough to change the pages (`expoconnect-tomcat/src/main/webapp/`).

### Access

Arrange access to the hosting account, database, file storage, secret store, DNS, email service, and administrator accounts. Google sign-in and monitoring each need their own settings if enabled.

### Tools on their computer

JDK 17+, Git, a Java IDE, and Docker for the automated tests. Maven comes with the code (the `mvnw` wrapper).

### First steps to get it live

1. Put the code in the Git repository and set up automatic tests on every change (`mvnw test`; there is no CI yet).
2. Set up two environments, staging and production, as the spec asks.
3. Follow the [Tomcat deployment steps](#3-deploy-to-tomcat).
4. Email: set it up and check that mail really arrives (sign-up confirmation, password reset, meeting request).
5. To verify live SalesBrief, supply approved settings and use an authorized test profile.
6. Monitoring: an uptime check on `GetHealth`, the metrics, alerts, and somewhere to keep the logs.
7. Backups: the database's own automatic backups, and one trial restore. Keep the encryption key in a separate safe place.
8. Before the first event: the real privacy and terms text, the dependency check, and the load test on staging:
   `mvnw test -Dtest=LoadTest -DexcludedGroups=none`

### Day to day

- **Updates:** back up, replace the WAR. People stay signed in (sign-ins are in the database), but the API is down for the seconds Tomcat takes to redeploy, so update outside event hours (or run two servers and update them one at a time).
- **Watching:** errors, response times, emails waiting or failed, failed webhooks (all in `GetMetrics`).
- **Supporting organizers:** imports, approvals, tables. The audit log (`audit.html`) shows who did what and when.
- **Regular care:** monthly library updates, keeping the encryption key safe, reviewing who has admin access.

### Before running more than one server

The app runs as one server. That's fine for a pilot. Two or more copies (for uptime or load) need these changes first:

- **Sign-ins: done.** They're kept in the database, so every copy recognizes them and a restart doesn't sign anyone out. No sticky sessions needed.
- **Background jobs run inside each copy:** sending emails, reminders, expiring requests, seating meetings waiting for a table, webhooks. Add a shared lock (for example a lock row in the database) so each job runs once, or switch the jobs off on all but one copy (`EXPO_JOBS=false`).
- **Some limits and caches are per server:** request rate limits, the login lockout, used two-step codes, and the SalesBrief and Google busy-time caches. Move them to a shared store, or accept per-server limits.
- **The matching snapshot is per server** and rebuilt every minute, so a change made on another copy can take up to a minute to show in Discover.
- **Double booking is already safe across copies:** every booking locks the event's row in the database.

Also not there yet: a container image (Dockerfile) and CI.

### What to read first

- `expoconnect-tomcat/README.md`: running it, the API, adding a command, every setting.
- `README.md`: every feature and the business rules.
- This guide and the [gateway README](gateway/README.md).
- `ExpoConnect.jsp?Command=ListCommands` returns the command list shown on `api.html`.
- The tests in `expoconnect-tomcat/src/test/java`: 95 tests that show how each rule (scheduling, tables, access between events and companies, encryption) is meant to behave.

The first version (Spring Boot) is archived in `dist/ExpoConnect-spring-backend-2026-12-01.zip`.
