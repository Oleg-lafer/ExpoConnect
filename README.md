# ExpoConnect B2B — demo

B2B meeting platform for trade shows, built for LeadSpotting.

See the [setup guide](SETUP.md) for development and deployment.

- **Backend:** Java 17+ on **Tomcat 10.1** (`expoconnect-tomcat/`). A Java servlet serves `ExpoConnect.jsp?Command=…` and the Google callback. LSApi hosts both public JSP entry points. The backend contains the meeting, matching, reporting, and integration logic. [ExpoConnect developer guide](expoconnect-tomcat/README.md)
- **Gateway:** The [ExpoConnect gateway](gateway/README.md) contains the LSApi routes for ExpoConnect and runs on Tomcat 9.
- **Frontend:** static HTML pages (`expoconnect-tomcat/src/main/webapp/`). They work served by Tomcat, hosted elsewhere (S3, sent to a client as a link) or opened from disk. Each page has a small JavaScript file that calls the API and renders the JSON. No frameworks, no build step.
- **Database schema:** [MySQL baseline](expoconnect-tomcat/src/main/resources/db/mysql/V1__expoconnect.sql).
- **Branding:** LeadSpotting logos from go.leadspotting.com, palette (navy `#0B1D3A`, blue `#1B6EC2`, teal `#0F9D7A`, lime `#A8D431`), Poppins + Heebo fonts.
- **Languages:** English and Hebrew (full RTL). The toggle is in the header.
- **Phones:** on narrow screens the navigation moves to a bottom tab bar, dialogs open as bottom sheets, and tables turn into cards.

## Roles

| Role | Who | Can |
|---|---|---|
| Super-admin | emails in `EXPO_SUPER_ADMIN_EMAILS` (demo: Maya Levi) | create events and their sign-up links, open any event they created as its organizer, read the email outbox |
| Organizer | per event | event setup (settings, sectors, tables, people, companies, CSV import, invites), approve sign-ups, everything a coordinator can |
| Meeting coordinator | per event (demo: Tamar Klein) | Operations: book meetings for people, move tables, check-in, mark held / no-show, cancel with a reason, exports, reports, table QR cards |
| Company admin | per company in an event (the first person of a company; demo: Tom, Yael, Ravi) | add colleagues (approved right away, with an invite link), make other admins, see all of the company's meetings, leads and statistics |
| Participant | exhibitor, buyer, visitor, investor | their profile and company, discover, request / accept meetings, calendar, their own leads and statistics |

One account can join several events (each with its own profile); the account menu switches between them.

## Run

ExpoConnect uses the company MySQL schema `leadspot_main`. On Windows, the repository launcher uses the protected settings for your Windows account. Follow [SETUP.md](SETUP.md) to start the backend and LSApi.

Open the app and use a company-approved account. See [Sign-in](#sign-in-and-access).

- **Database settings:** `EXPO_DB_URL`, `EXPO_DB_USER`, `EXPO_DB_PASSWORD`, and `EXPO_ENCRYPTION_KEY` are required.
- **Schema:** [MySQL Flyway migrations](expoconnect-tomcat/src/main/resources/db/mysql). ExpoConnect keeps its migration history in `expo_ACTIVITY_schema_history`.
- **Tests:** the default test run skips the database integration suite. See [the test setup](SETUP.md#2-run-automated-tests).

Tests (95), in `expoconnect-tomcat`: every DAO and the schema file against the migrations, arrivals (marked once by the event team, a second desk keeps the first time, undo, only approved people of the event), sign-in tokens kept in the database (only their hash; expiry, sign-out), suggested times only where a table is free (and accepting at the booth or online instead), registration opening day and deadline, choosing a package after sign-up (shown as bought in People), "open to meet" time, the extra demo events, access isolation between events and companies (every command), encryption, the matching snapshot (same scores, changes at once), metrics access, scheduling conflicts, a race between two parallel accepts, buffer and daily limit, reschedule flow, matching, SalesBrief mapping, sign-up → registration → approval over HTTP, the short sign-up, password lockout and reset, invites, Google account linking and redirect wiring, notifications and reminders, booking on someone's behalf, coordinator permissions, super-admin event creation, CSV import and export, the "new edition" restart, group meetings, "meet the company", the table waitlist, pending holds, lead privacy, QR check-in, company teams, chat rules (who may write, block, report, hide), participation packages, smart text matching, the calendar feed, webhook signing, notification choices, two-step sign-in (also over HTTP), consent, rejected registrations locked out of the event, privacy export / delete, rate limits, the audit log, paging and the command list.

```bash
cd expoconnect-tomcat
./mvnw test
```

**Load test** (not part of the normal run): one event with 2,000 people (or `-Dexpo.load.people=20000`, the spec's planning size); 40 signed-in users on 16 threads use Discover, Home, Calendar, the organizer's lists and a burst of meeting requests and accepts. It prints p50 / p95 / max per page and fails on any server error, double booking or a page slower than 5 s at p95.

```bash
./mvnw test -Dtest=LoadTest -DexcludedGroups=none -Dexpo.load.people=20000
```

On a laptop, 16 requests at a time (p95, milliseconds; measured on the first, Spring version. The Tomcat version passes the same test with 2,000 people):

| Page | 2,000 people | 20,000 people |
|---|---|---|
| Discover best matches (48) | 108 | 192 |
| Discover search | 86 | 155 |
| Home / Calendar / unread messages | < 35 | < 45 |
| Organizer: people (one page) | 175 | 415 |
| Organizer: report | 82 | 224 |
| Meeting-request burst / accept | 1,400 / 620 | 1,320 / 680 |

With sign-ins kept in the database (November 29), the 2,000-people run gave p95 131 ms / 114 ms for Discover, under 40 ms for Home, Calendar and messages, 206 ms for the organizer's people page and 80 ms for the report: each request now also reads its sign-in from the database, a few milliseconds; differences between runs on a laptop are larger than that.

No server errors, no double bookings. Requests and accepts queue on the event lock by design (that's what prevents double booking), so a burst of 200 at once waits its turn; single requests take tens of milliseconds.

Other checks before launch (spec 17.1 / 23.2), in the normal test run: **access isolation** (every command that takes an id is called from another event, from both its organizer and a participant, and must refuse; one company can't read or change another's notes, leads, meetings or saved searches) and **encryption** of stored secrets.

## Pages

| Page | What it does |
|---|---|
| `index.html` | Sign in (Google, email + password, forgot password), "Create your account", demo picker. `index.html?event=<slug>` is an event's sign-up link |
| `register.html` | Sign-up, one question per screen: name → email → password → company → LinkedIn (no terms checkbox). Then three optional questions (how you attend, sectors, goal), each skippable, and finally the event's **packages** to choose from (or "Not now") |
| `invite.html?code=…` | Invite link from an organizer: the profile exists, the person only picks Google or a password |
| `reset.html` | Forgot password / choose a new password from the emailed link |
| `home.html` | Next meetings, requests and invitations waiting for you, your activity (profile views, leads, follow-ups due), top matches |
| `discover.html` | Search with autocomplete (companies, people, sectors, products, countries); filters by type, sector, country, language, target market and "free on a day"; **favorites** (★) and **"not relevant"** (hidden from suggestions); **saved searches**; match score with reason and breakdown; LinkedIn brief; request a meeting with a person or **with anyone from their company**. People who skipped the optional sign-up questions get a "Get better suggestions" card here |
| `calendar.html` | Google-Calendar-style views; click or drag to create a meeting, block time, or mark time as **open to meet** (even outside your usual hours: others see those times highlighted when they request a meeting, and an "Open to meet" tag on your card in Discover). While inviting, people busy at that time are tagged "Busy"; picking one explains it and offers the nearest times you're both free |
| `meetings.html` | Upcoming / Pending / Cancelled / Past lists with actions; rate a meeting and keep notes; join or decline invitations to someone's meeting. In **Book a meeting**, choose one invitee and send from your own profile. |
| Meeting dialog | Details, clashes, history; **also in this meeting** (add a colleague or anyone free at that time; they must say yes); **my notes & lead**; **show on the venue map** |
| `leads.html` | My leads (and, for company admins, the company's): rating, interest, notes, next step, follow-up date, status, value, who follows up; export as CSV or as a **HubSpot / Salesforce import file** |
| `company.html` | My company: the team (add colleagues, make admins, invite links), all company meetings (admins), statistics for me or the whole company (profile views, requests, acceptance, held, leads, pipeline, who we met by country and sector), **Integrations** (admins: webhooks, CRM files) |
| `messages.html` | **Chat** with the people you meet: conversation list + thread, block, report a message. Phones show list or thread |
| `settings.html` | **Account & settings**: notification choices per kind (in app / email / browser), browser push on this device, **calendar subscription** for Outlook / Apple / Google, **two-step sign-in**, password, recent sign-ins, download my data, delete my account |
| `audit.html` | **Audit log** (organizer): who changed what and when, filter by kind, search, CSV export |
| `api.html` | **API documentation**: every command of `ExpoConnect.jsp`, who may call it and its options (from `ListCommands`) |
| `privacy.html` | Terms of use and privacy policy (plain-language placeholder for the operator's legal text) |
| `checkin.html?t=…` | Opened by scanning a table's QR code: checks you in to your meeting at that table, or tells you where your meeting is |
| `profile.html` | Edit your profile and your company (logo, description, products, sectors, booth), LinkedIn, meeting hours, blocked times, Google Calendar |
| `admin.html` | Operations (organizer, coordinator; a super-admin picks **which event** at the top): registrations to approve, **reported chat messages** (hide / keep), KPIs, charts, table grid, meetings (100 at a time, "show more"; with "waiting for a table"); **Book a meeting** sends a personal invitation; **Book for two attendees** makes a booking on their behalf; **Export** CSV and print / save as PDF |
| `reports.html` | Reports (organizer, coordinator): registrations and activity, profile completion, acceptance / decline / no-show rates, satisfaction, match quality, meetings by day, country, participant types, area and sector; CSV export. Ratings and leads are totals only. Links to the audit log and API docs |
| `event.html` | Event setup (organizer): settings + sign-up link + status + **registration opening day and deadline** + branding (logo, main color) + "a request holds the time" + **chat mode**, people (server-side search and paging; add, edit, roles, company admins, package, invite links, CSV import), **arrivals** (mark who physically arrived), companies, sectors, tables (print QR codes), **venue map**, **packages**, **integrations** (webhooks) |
| `qr.html` | Printable QR cards, one per table (staff) |
| `events.html` | Super-admin: my events side by side, new event, **system** (health, memory, counts, failed emails / webhooks), email outbox |
| Header | Notification bell (requests, answers, changes, reminders, approvals, invitations, table freed up, "how was it?", follow-ups due, new chat messages, daily summary), **messages** icon with unread count, account menu → Settings |

## The API (`ExpoConnect.jsp`)

Send a form POST to `ExpoConnect.jsp` with `Command=…`, the sign-in `Token` when required, `Lang=en|he` for messages, and the command fields. Send structured input as JSON in `Data`. The API returns `{"status":"ok","result":…}` or `{"status":"error","error":{"code","message"}}` with an HTTP error status. `ExpoConnect.jsp?Command=ListCommands` returns the commands, roles, and options shown on `api.html`. [ExpoConnect developer guide](expoconnect-tomcat/README.md)

**Long lists page on request:** the people search, the organizer's people list and the organizer's meetings take `page` and `size` and then answer `{items, total, page, size, hasMore}`.

A `409` means the time or table is taken, and the answer suggests free alternatives. A `409` with code `conflictConfirm` also lists `conflicts`: the time clashes with your own schedule and can be accepted only after you confirm.

Every meeting in an answer has `conflicts: [{code, level, text, meetingId}]`, worked out for the person viewing it. `level` is `BLOCK` (can't be accepted), `CONFIRM` (needs confirmation) or `INFO` (heads-up).

## Scheduling rules (spec §7)

- Pending requests are a *soft hold*: they don't block anyone until accepted. An organizer can switch on **"a request holds the time"**: then an open request blocks both people at that time until it is answered.
- On request **and again on accept**, inside one transaction holding a row lock on the event, the server checks: event days and hours, personal meeting hours, other meetings (plus the buffer), blocked time, Google busy times, and the daily limit. Two people accepting clashing meetings at the same moment can't double-book by accident; this is covered by a test.
- **Conflicts are marked, and accepting one needs confirmation.** Every meeting shows what clashes with it for the person viewing it: another meeting, the buffer, blocked time, Google busy time, or time outside their meeting hours. A request that clashes only with *your own* schedule can still be accepted, but only after you confirm in the "Accept anyway" dialog (`allowConflict`). The meeting is then marked as a conflict in both calendars and the history says "Accepted despite a conflict".
  - Can't be overridden: event days and hours, the daily limit, and the other person's schedule. Nobody gets double-booked without their own confirmation.
  - Another open request for the same time is shown as a grey heads-up only, because requests don't hold time.
- On confirmation a free B2B table big enough for everyone is assigned automatically (or the exhibitor's booth / online, by preference). **No table free?** The answer offers up to 4 other times when both people *and* a table are free (one click proposes one), meeting at the booth (when either company has one) or online instead, or "accept and wait for a table": the meeting is confirmed and gets the first table that frees up (cancellations, table moves, a job every minute); the people are told which table. When picking a time, free times with every table taken are marked (dotted, amber) in the request dialog and in the organizer's "Book a meeting"; other suggested times (after any clash) also only list times with a free table when the meeting needs one.
- **Group meetings:** either side can add people (a colleague, or anyone free at that time). A guest must say yes — only then is the time busy for them — and can leave later. If the meeting moves, guests confirm the new time again.
- **Meet the company:** a request to a company goes to the colleague who is free at that time and shares most sectors with you (then: fewest meetings that day).
- **Open to meet:** a person can mark a window as open to meet (Calendar → "Open to meet"), within the event's hours. Inside it they can be booked even outside their usual meeting hours or on a day they marked off; meetings and blocked time still win. Others see those slots highlighted in the request dialog and an "Open to meet" tag in Discover.
- Moving a meeting becomes a proposal the other side accepts or rejects. Rejecting keeps the original time.
- **Check-in:** a button in the app, or scanning the QR code on the table (from 30 minutes before until the end). Each person's arrival is recorded separately.
- Unanswered requests expire (default 48 h, or at the meeting time). Checked-in meetings complete automatically when they end.
- Every change is written to the meeting history.

## Sign-in and access

- **Ways in:** "Continue with Google" (when Google is configured), email + password, and the demo picker (fictional people only, while `EXPO_DEMO_LOGIN` is on). All three end with the same kind of sign-in token.
- **Sign-up is short:** only name, email (+ password, unless Google), company and LinkedIn, one question per screen. Type, sectors and goal are optional; people who skip them are asked again in Discover. New people join an existing company with the same name.
- **Approval:** with "New sign-ups need my approval" on (default), new people can look around but stay **hidden from others and can't book meetings until an organizer approves them**.
- **Rejected people see nothing of the event:** every page shows only the decision (with the reason), their other events, Settings and sign out. The server answers `403 registrationRejected` to everything about the event (people, companies, matches, meetings, calendar, chat, venue, notifications, reports), stops their notifications and reminders, and turns off their calendar feed. What stays is their account: sign-in, two-step sign-in, password, download my data and delete my account. It applies at once, also if they're signed in when the organizer rejects them.
- **Organizers add people:** one by one or by CSV import. Each gets an **invite link** (copy it, or email it); opening it, they only choose Google or a password — the profile is ready and approved. Signing in with a verified email (Google, or a confirmed email address) also picks up profiles an organizer created with that email.
- **Email + password accounts** get a confirmation email; "Forgot password?" sends a reset link (valid 2 hours, single use).
- **Super-admins and organizers by email:** `EXPO_SUPER_ADMIN_EMAILS` and `EXPO_ORGANIZER_EMAILS` (comma-separated).
- **No terms checkbox:** sign-up, invites and a Google account's first event no longer ask to accept terms. The privacy policy (`privacy.html`, a plain-language placeholder) stays linked from Settings, where news emails can be turned on or off (off by default).
- **Registration window:** in Event setup an organizer can set the day registration opens and the deadline (both optional, the deadline day itself still counts). Before / after them the sign-up link says "Registration opens on …" / "Registration closed on …" and the server refuses new sign-ups (`409 registrationNotYet` / `registrationEnded`); organizers can still add people. The sign-up page shows the deadline while registration is open.
- **Add existing members:** in Event setup → People, choose **Add people**. Search by name or full email, then select the members to add. They get immediate event access as approved Professional visitors. The organizer can change their role later in People.
- **Arrivals:** Event setup → Arrivals is for the entrance or registration desk. Search a name, company or email and click **Mark arrived**, or type a name and press Enter when it's the only match. The row shows the time and who marked it, with **Undo** for a mistake. Counts: arrived out of the approved participants, not arrived yet, arrived today, and per type; people waiting for approval aren't on the list until approved, and event staff aren't counted. Several desks can work at once: marking someone who is already marked keeps the first time and name, and the counts refresh every 20 seconds. Organizers and meeting coordinators can mark. Arrivals also show in People, in the participants CSV ("Arrived", "Arrival marked by") and in the audit log. A new edition of the demo event starts with nobody arrived.
- **Two-step sign-in (TOTP):** Settings → turn on, scan the QR code with any authenticator app (Google / Microsoft Authenticator, 1Password…), type the code; 10 one-time recovery codes are shown once. After that, the password or Google sign-in is followed by a code prompt. Codes can't be replayed; wrong codes count toward the lockout. In production, organizers and super-admins must turn it on before using admin functions (`EXPO_REQUIRE_2FA_FOR_ADMINS=true`; set it on a real server).
- **Protection:**
  - Passwords are stored with bcrypt; minimum 8 characters.
  - 5 wrong passwords lock that email for 5 minutes.
  - Rate limits per person / IP: 600 requests and 90 writes a minute, and 30 sign-in attempts per 5 minutes per IP (`429 rateLimited`).
  - Every sign-in gets a new random token; the database keeps only its SHA-256. It lasts 8 hours after its last use, or until "Sign out".
  - The page keeps the token in the browser's local storage and sends it as a form field. No cookies, so no CSRF.
- **Google takeover rule:** if a Google sign-in uses the same verified email as an earlier email + password account, the account is linked to Google and the old password is removed, since whoever typed that address never proved they own it.

| Setting | Default | |
|---|---|---|
| `EXPO_DEMO_LOGIN` | `false` | Keep demo sign-in disabled on the company database |
| `EXPO_ORGANIZER_EMAILS` | (empty) | emails that become organizers |
| `EXPO_SUPER_ADMIN_EMAILS` | (empty) | emails that become super-admins |
| `GOOGLE_CLIENT_ID`, `GOOGLE_CLIENT_SECRET` | (empty) | enable Google sign-in and calendar sync |

Accounts **and sign-ins** are saved in the database (table `login_session`) and survive restarts, so after a restart, or on a second server sharing the database, people stay signed in. Expired sign-ins are deleted every 10 minutes.

## Notifications and email

- Every meeting change creates an **in-app notification** (the bell) for the people affected, and an **email**: new request, accepted / declined, new time proposed / accepted / rejected, moved, cancelled, table changed, booked by the event team, request expired.
- A job sends **reminders 24 hours and 30 minutes** before confirmed meetings and warns 2 hours before an unanswered request expires. Organizers are told about new registrations; people are told when they're approved or rejected.
- Emails go through an **outbox** (a database table) and a background sender that retries. Without SMTP — and always for the fictional demo addresses (`*.example`, `*.test`) — mail stays in the outbox, which super-admins can read on "My events".
- To really send: `EXPO_MAIL_HOST`, `EXPO_MAIL_PORT`, `EXPO_MAIL_USERNAME`, `EXPO_MAIL_PASSWORD` (plus `EXPO_MAIL_STARTTLS=true` for most providers), `EXPO_MAIL_FROM`, and `EXPO_BASE_URL` (the public address used in links, default `http://localhost:8080/expoconnect`).
- Texts are in the recipient's language (the language they signed up in).
- **Choices:** in Settings each person picks, per kind (requests, answers, changes, reminders, chat messages, registrations, morning summary), whether it's also emailed and pushed to the browser. Chat messages aren't emailed by default.
- **Morning summary:** on each event day from 07:30 (event time): today's meetings, requests waiting for an answer and follow-ups due — in the app and by email.
- **Browser push (Web Push):** works without any outside account. The server makes its own VAPID keys on first start (stored in the database); "Turn on for this browser" in Settings subscribes the device. Pushes carry no content — the service worker fetches the newest notification and shows it. Set `EXPO_PUSH_CONTACT` (a `mailto:` or `https:` address) for the push services. While the page is open in a background tab without push, a desktop notification is shown instead.
- **Offline:** a service worker (`sw.js`) keeps the last copy of your pages and data (meetings, calendar, notifications, leads, venue). With weak venue Wi-Fi the app shows that copy, read only, with an "offline" banner. Signing out deletes it.

## Chat (spec 10.3)

- One-to-one messages between participants (`messages.html`, the speech-bubble icon in the header, "Message" on people and meetings).
- **Who may write** (organizer setting): *people with a meeting or request between them* (default), *everyone*, or *off*. The event team can always write, colleagues can always write to each other, and once someone wrote to you, you can answer.
- **Block** a person (they can't write to you; meetings are unaffected) and **report** a message. Reports appear on Operations; the team hides the message or keeps it, and that's in the audit log.
- Limits: 40 messages per 10 minutes and 20 new conversations a day per person. Messages are deleted 90 days after the event ends.

## Matching (spec 6)

Rule-based score 0–100 with the spec's weights (activity 30, business need 25, products 20, geography 10, availability 10, extras 5). The **business need** part reads text without an outside AI service: words are reduced to stems and grouped into business concepts in English and Hebrew (e.g. "compostable trays" ↔ "biodegradable packaging", "יבואן" ↔ "distributor"), weighted by how rare they are in the event (TF-IDF) and compared by cosine similarity. The reason shows the word that connected you ("Shares your focus on …" / "Related to your focus: "…" ↔ "…"").

**At scale (spec 18: 20,000 people):** what matching, filters and search need about everyone is worked out in advance into a per-event **snapshot** (`MatchIndex`): sectors as sorted id lists, markets, languages, each company's TF-IDF vector, everyone's free time and the search text. A Discover page only does arithmetic over the snapshot and loads the people it shows (48). When a profile, company, package or approval changes, those entries are redone on the next request after the change is saved (a rejected person disappears at once); the whole snapshot is rebuilt in the background every minute. The scores are exactly the same as scoring each pair directly (a test compares every pair of the demo).

## Integrations without outside accounts

- **Calendar subscription (Outlook, Apple, Google):** Settings gives a private `.ics` link with your confirmed meetings, plus one-click "Add to Outlook / Apple Calendar / Google Calendar". Calendar apps refresh it every few hours; changes, moves and cancellations follow. One-way (read only). "Make a new link" revokes the old one. Online calendars need the server on a public address.
- **Webhooks:** organizers (whole event) and company admins (their company) add a URL and pick events: `meeting.requested / confirmed / rescheduled / declined / cancelled / checked_in / completed / no_show`, `lead.created / updated`, `participant.registered / approved`. Each delivery is JSON with headers `X-Expo-Event`, `X-Expo-Timestamp` and `X-Expo-Signature: sha256=HMAC(secret, timestamp + "." + body)`; failures are retried after 1, 5, 30, 120 and 360 minutes; the last 30 deliveries are listed. Zapier, Make, n8n or your own server can take them. In demo mode a built-in test receiver shows what was sent. Contact details are only in payloads for confirmed meetings. Outside demo mode only public `https://` addresses are allowed.
- **CRM files:** leads export in the HubSpot and Salesforce import formats.

## Participation packages (billing without payments)

Organizers define packages (Event setup → Packages): how many meeting requests, how many meetings a day (instead of the event's limit), a price label, and "sponsor" (shown first in Discover with a Sponsor tag). People get a package in the People tab or with a `package` column in the CSV import, or **choose one themselves** as the last step of sign-up (`GET /packages`, `POST /me/package`); they see it, and how much of it they've used, on their profile. In People each person shows their package and whether they **bought** it (with the date and price) or the organizer **gave** it, or "No package"; buying is in the audit log. Payment itself stays outside the app.

## Audit log and operations

- **Audit log** (`audit.html`, organizers): event settings, approvals, people and companies, meetings booked / moved / cancelled by the team, tables, packages, exports, chat moderation and webhooks, with who, when, details and IP. Sign-ins and personal security changes are listed on each person's Settings page.
- **Health:** `GET ExpoConnect.jsp?Command=GetHealth` for a load balancer or uptime monitor.
- **Metrics:** `GET ExpoConnect.jsp?Command=GetMetrics` in Prometheus format, for Grafana / Prometheus / Datadog and alerts: counts and timings per command, errors by kind, meeting changes, e-mails waiting / failed, webhook failures. Readable only from the server itself, or with `Authorization: Bearer $EXPO_METRICS_TOKEN`.
- **Encryption of stored data** (AES-256-GCM, key `EXPO_ENCRYPTION_KEY`): two-step sign-in secrets, webhook secrets, Google Calendar tokens, the server's push key, private meeting notes, chat messages and e-mail bodies are encrypted in the database (`enc:v1:…`). Use the key already assigned to the database. Keep a separate copy of the key for restores. Passwords are bcrypt hashes and reset / invite links are stored hashed or are random lookup keys. Use encrypted storage for names, emails and profiles.
- **Backups:** use MySQL tools or managed snapshots and point-in-time restore. Keep a separate copy of the encryption key.
- **A real server:** set `EXPO_DEMO_LOGIN=false`, `EXPO_SEED=false`, `EXPO_REQUIRE_2FA_FOR_ADMINS=true`, `EXPO_BASE_URL`, `EXPO_DB_URL`, `EXPO_DB_USER`, `EXPO_DB_PASSWORD`, `EXPO_ENCRYPTION_KEY` and `EXPO_METRICS_TOKEN`. All settings: [expoconnect-tomcat/README.md](expoconnect-tomcat/README.md#settings).
- **Accessibility (WCAG 2.2 AA basics):** "Skip to content" link, visible keyboard focus, dialogs that keep focus inside and close with Escape, labelled buttons and fields, `dir="auto"` on user text, and reduced motion when the system asks for it.

## SalesBrief (LinkedIn data)

`GET <salesbrief-endpoint>?Command=GetSalesBriefInfo&UserId=…&LinkednUrl=https://www.linkedin.com/in/<username>/`

- Participants with a **LinkedIn username** (set on the profile page) are looked up live. Results are cached for 6 hours.
- The fictional demo people have no username, so they show generated **sample** data (clearly marked).
- The response's keys (some misspelled, e.g. `Company desription`) are mapped in `HttpSalesBriefClient`. Placeholders like `N/A` or `For VIP users only` are hidden.
- The meeting-prep fields (pain points, ice breaker, talking points, posts) appear as a "Meeting brief".
- The email is shown only to the person themself or to someone with an agreed meeting with them.

Set `SALESBRIEF_ENDPOINT` and `SALESBRIEF_USER_ID` for live lookups. Leave them unset or set `SALESBRIEF_ENABLED=false` to use sample data.

## Google sign-in and Calendar (optional)

Without configuration the app works normally: the Google sign-in button is shown greyed out and "Connect Google Calendar" is hidden.

1. In Google Cloud Console create an OAuth client (type *Web application*) with the redirect URI `<API address>/google-callback.jsp`, e.g. `http://localhost:8080/expoconnect/google-callback.jsp` (or set `GOOGLE_REDIRECT_URI`). It serves both sign-in and the calendar connection.
2. Enable the **Google Calendar API**. On the OAuth consent screen, add your testers while the app is in "Testing" mode.
3. Start with `GOOGLE_CLIENT_ID=… GOOGLE_CLIENT_SECRET=…`.
4. Sign-in asks only for name and email. Calendar access is asked separately when a participant clicks "Connect Google Calendar" on the Profile page. After that, their Google busy times block meeting slots, and confirmed meetings are added to (and removed from) their Google Calendar.

Calendar tokens are saved in the database, encrypted, with offline access, and refreshed automatically when they expire, so the connection survives restarts.

## Leads and privacy (spec §12)

- After (or before) a meeting each person keeps a **private note**: rating (once it started), interest, notes, interests discovered, next step, follow-up date, lead status (new, in progress, opportunity, closed, not relevant) and estimated value.
- Visible to its owner, the colleague it's assigned to, and the company's admins. **Never to the other side, and never to the organizer**: reports only show totals (number of leads, average rating).
- "How was it?" arrives when a meeting ends; "follow-up due" on the follow-up date.

## Not in the demo

These need outside accounts or infrastructure and are left for later:

- SMS and WhatsApp messages (a provider such as Twilio).
- Taking payments for packages (e.g. Stripe).
- Two-way Outlook / Microsoft 365 sync (a Microsoft Entra app; the one-way calendar subscription works already).
- Live CRM sync through the HubSpot / Salesforce APIs (webhooks and import files work already).
- AI matching with a language model (the built-in text matching works without one).
- A monitoring service with alerts (Grafana Cloud, Datadog, Sentry…): the metrics endpoint is ready for it.
- Hosting: a server, domain and HTTPS certificate (needed for Google sign-in, push on phones and online calendar subscriptions).

See spec §17 before production. For a real event, use the real-server settings above.

## Troubleshooting

If the local database fails to start, start Docker Desktop and run `docker compose up -d --wait` from `expoconnect-tomcat/`.
