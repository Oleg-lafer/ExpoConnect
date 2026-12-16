# ExpoConnect staging

## Deploy and configure

LSApi serves the two public JSP files in `WebContent/expoconnect/`. The private ExpoConnect app serves the same URL names through Java servlets.

1. Build the [backend WAR](../../SETUP.md) in `expoconnect-tomcat`. Deploy it to Tomcat 10.1 and configure it for the approved MySQL schema `leadspot_main`. Give the backend a private address that the gateway can reach.
2. Set the ExpoConnect settings below. Build `target/lsapi-expo.war` in the `gateway` directory and deploy it to Tomcat 9. Set `EXPOCONNECT_BACKEND_URL` there. Restart the gateway after changing its settings.
3. Use a disposable event, one organizer, and an approved participant. Use separate accounts for the organizer and the automated checks. Give the participant a staging password and leave two-step sign-in off for that account. Use a staging mailbox when confirming accounts.

| App | Setting | Value |
|---|---|---|
| LSApi | `EXPOCONNECT_BACKEND_URL` | Private ExpoConnect base URL ending in `/expoconnect/` for the standard backend deployment. |
| ExpoConnect | `EXPO_DB_URL`, `EXPO_DB_USER`, `EXPO_DB_PASSWORD` | Company MySQL schema `leadspot_main` and its login. Use `sslMode=VERIFY_IDENTITY` with the company database CA. |
| ExpoConnect | `EXPO_ENCRYPTION_KEY` | The existing key for the approved database. |
| ExpoConnect | `EXPO_DB_MIGRATE` | `false`. Deploy against a schema that has the required migrations. |
| ExpoConnect | `EXPO_API_URL` | Public LSApi HTTPS URL ending in `/expoconnect/ExpoConnect.jsp`, including the LSApi context path if present. |
| ExpoConnect | `EXPO_BASE_URL` | Staging frontend HTTPS URL, including its base path if present. |
| ExpoConnect | `EXPO_DEMO_LOGIN`, `EXPO_SEED` | `false` for each. |
| ExpoConnect | `EXPO_METRICS_TOKEN` | A staging secret, supplied only to the metrics collector. |
| ExpoConnect | `GOOGLE_CLIENT_ID`, `GOOGLE_CLIENT_SECRET` | Unset for this handover. |

At the staging entry point, resolve the client's IP and original HTTPS scheme through the trusted proxy chain. Set the request body ceiling to at least 20 MiB to match the default ExpoConnect form limit. The backend accepts decoded venue-map images up to 3 MiB.

## Configure request logs

Use method, path, status, and duration at the HTTPS entry point, LSApi, and the ExpoConnect backend. Omit query strings, request bodies, and referrers from these logs. Calendar links and Google callback URLs can contain credentials.

- **Gateway Tomcat and Apache.** Use `%m %U %H` in place of `%r` in access-log patterns. Reload the services after configuring the logs.
- **ExpoConnect Tomcat.** Set the active host's `AccessLogValve` pattern in `conf/server.xml` to `%h %l %u %t &quot;%m %U %H&quot; %s %b %D`. Replace any additional access-log format that records the full request.
- **Public ingress.** If it uses Nginx, use a format with `$request_method $uri $server_protocol $status $request_time`. Use that format for the staging access log. If a managed ingress can only log full URLs, use a staging ingress with that raw URL log disabled.

For a short performance check, set `EXPO_PERF_TRACE=true` in both Tomcat processes. In the browser's Network tab, read `X-Expo-Request-Id` from the API response. Match that ID in the `expo_perf gateway` and `expo_perf backend` log lines. The browser's Performance panel also shows `expo:` marks for sign-in, the first screens, People, and the picker.

The logs use microseconds. The gateway's time to upstream headers includes the backend's work. Backend checkout time includes any connection setup on the request thread. The connect field measures that setup within checkout time. SQL time covers JDBC calls and reading their results. Keep trace logging off outside the measurement window.

## Verify staging

Run this from a machine that can reach both the public staging API and the private backend. Supply the test participant's credentials through the process environment as `EXPOCONNECT_SMOKE_EMAIL` and `EXPOCONNECT_SMOKE_PASSWORD`.

```powershell
pwsh -File devtools/Test-ExpoConnectStaging.ps1 `
  -ApiUrl 'https://api.staging.example/expoconnect/ExpoConnect.jsp' `
  -BackendApiUrl 'http://expo-staging.internal:8080/expoconnect/ExpoConnect.jsp' `
  -FrontendOrigin 'https://expo.staging.example'
```

Replace the example URLs with the staging values. The script checks database health, command parity, browser preflight, sign-in, authenticated reads, and sign-out. It also checks the frontend origin header, an invalid token, and anonymous metrics access. Search the logs at every hop for the marker printed by the script. The request path should appear, and the query marker should be absent.

Open the frontend on its staging HTTPS origin and sign in as the organizer of the disposable event. In the browser Network panel, confirm that the API calls go through LSApi. Upload a valid PNG or JPEG between 2 MiB and 3 MiB as the venue map. Confirm that the form request exceeds 2 MiB, the upload succeeds, and the browser loads the image from the public LSApi URL returned in `mapUrl`. Remove the test map when done.

Use the public `GetHealth` command for an ExpoConnect-only staging probe. Keep the LSApi service health check independent. If the gateway deployment needs to be rolled back, restore the previous LSApi WAR and its staging configuration.

## Frontend handover

Use the verified staging LSApi URL ending in `/expoconnect/ExpoConnect.jsp`. Send a form POST with `Command`, `Token` for signed-in calls, and the command fields. When a command needs structured input, send a JSON string in the `Data` form field. Start with `SignIn` using the `email` and `password` fields. If `result.twoFactor` is true, send the pending `Token` and the user's `code` to `VerifyTwoFactor`. Use the completed sign-in token for `GetMe` and other signed-in calls. Send `SignOut` when the user signs out.

```http
POST /expoconnect/ExpoConnect.jsp
Content-Type: application/x-www-form-urlencoded

Command=GetMeetings&Token=EXAMPLE_TOKEN&tab=upcoming
```

```json
{
  "status": "ok",
  "result": {
    "counts": { "upcoming": 0, "pending": 0, "cancelled": 0, "past": 0 },
    "meetings": []
  }
}
```

Check the HTTP status and `error.code` for failures.

| HTTP status | Error code | What to do |
|---|---|---|
| `401` | `notLoggedIn` | Prompt the user to sign in again. |
| `429` | `rateLimited` | Wait for the time in the `Retry-After` header. |
| `502` | `expoBackendUnavailable` | Show that the service is unavailable. |
| `503` | `expoBackendBusy` | Show that the service is busy. |
| `503` | `expoBackendNotConfigured` | Check the LSApi backend URL setting. |
| `504` | `expoBackendTimeout` | Show that the request timed out. |

If a write request fails with a connection error or timeout, refresh its state before sending the action again.
