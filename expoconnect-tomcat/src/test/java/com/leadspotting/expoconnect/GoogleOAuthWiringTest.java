package com.leadspotting.expoconnect;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.leadspotting.expoconnect.ApiClient.Answer;
import com.leadspotting.expoconnect.db.Db;
import com.leadspotting.expoconnect.integration.GoogleOAuth;
import com.leadspotting.expoconnect.web.Config;

import tools.jackson.databind.JsonNode;

/**
 * With Google credentials set: the sign-in and calendar buttons send the browser to Google with the right scopes
 * (GoogleCommands through the callback servlet). Google itself isn't called: the tests
 * check the redirect, the state (in oauth_state and a cookie for the browser), PKCE, and that the callback refuses a
 * missing, unknown or other-browser state.
 */
class GoogleOAuthWiringTest {

	private static final HttpClient HTTP = HttpClient.newHttpClient(); // never follows redirects
	private static final Pattern STATE_COOKIE = Pattern.compile("expo_google_state=([^;]*)");

	private String idBefore;
	private String secretBefore;

	@BeforeAll
	static void server() {
		TestServer.start();
	}

	@BeforeEach
	void googleOn() {
		idBefore = Config.get("google.client-id", null);
		secretBefore = Config.get("google.client-secret", null);
		Config.set("google.client-id", "test-client-id");
		Config.set("google.client-secret", "test-client-secret");
	}

	@AfterEach
	void restore() {
		Config.set("google.client-id", idBefore);
		Config.set("google.client-secret", secretBefore);
	}

	private static HttpResponse<String> get(String url, String cookie) {
		HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(url)).GET();
		if (cookie != null) {
			b.header("Cookie", cookie);
		}
		try {
			return HTTP.send(b.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
		} catch (IOException e) {
			throw new IllegalStateException(e);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException(e);
		}
	}

	private static String location(HttpResponse<String> r) {
		assertThat(r.statusCode()).as("a redirect").isEqualTo(302);
		return URLDecoder.decode(r.headers().firstValue("Location").orElseThrow(), StandardCharsets.UTF_8);
	}

	private static String param(String url, String name) {
		Matcher m = Pattern.compile("[?&]" + name + "=([^&#]*)").matcher(url);
		return m.find() ? m.group(1) : null;
	}

	private static String callback() {
		return TestServer.baseUrl() + "google-callback.jsp";
	}

	private static long states(String state) {
		return Db.number("select count(*) from expo_INTEGRATION_oauth_state where state = ?", state);
	}

	@Test
	void signInWithGoogle_asksOnlyForIdentity() {
		JsonNode options = new ApiClient().get("Command=GetAuthOptions").result();
		assertThat(options.path("google").asBoolean()).isTrue();
		String googleUrl = options.path("googleUrl").asString();
		assertThat(googleUrl).endsWith("/expoconnect/ExpoConnect.jsp?Command=SignInWithGoogle&return=index.html");

		HttpResponse<String> start = get(googleUrl, null);
		String url = location(start);
		assertThat(url).startsWith("https://accounts.google.com/o/oauth2/v2/auth")
				.contains("client_id=test-client-id")
				.contains("scope=openid email profile")
				.contains("code_challenge_method=S256")
				.contains("redirect_uri=" + callback())
				.doesNotContain("calendar");
		assertThat(param(url, "code_challenge")).hasSize(43);
		// the state is kept on the server and tied to this browser with a short cookie
		String setCookie = start.headers().allValues("Set-Cookie").stream().filter(h -> h.startsWith("expo_google_state=")).findFirst().orElseThrow();
		assertThat(setCookie).contains("HttpOnly").contains("SameSite=Lax");
		Matcher m = STATE_COOKIE.matcher(setCookie);
		assertThat(m.find()).isTrue();
		String state = m.group(1);
		assertThat(param(url, "state")).isEqualTo(state);
		assertThat(states(state)).isEqualTo(1);
		assertThat(Db.first("select data from expo_INTEGRATION_oauth_state where state = ?", r -> r.str("data"), state).orElseThrow())
				.as("the PKCE verifier stays on the server").doesNotContain(param(url, "code_challenge")).contains("\"verifier\"");

		// the callback refuses a missing or unknown state ("#error=google" with no message: nothing was tried)
		assertThat(location(get(callback() + "?code=abc", null))).endsWith("/index.html#error=google");
		assertThat(location(get(callback() + "?state=unknown-state&code=abc", "expo_google_state=unknown-state"))).endsWith("/index.html#error=google");
		// …and the right state from another browser (no cookie): refused, and the state is used up
		assertThat(location(get(callback() + "?state=" + enc(state) + "&code=abc", null))).endsWith("/index.html#error=google");
		assertThat(states(state)).isZero();

		// a fresh start from this browser: the state check passes; Google answered "access_denied", so the page gets a message
		HttpResponse<String> again = get(googleUrl, null);
		Matcher m2 = STATE_COOKIE.matcher(again.headers().allValues("Set-Cookie").get(0));
		assertThat(m2.find()).isTrue();
		String state2 = m2.group(1);
		String back = location(get(callback() + "?state=" + enc(state2) + "&error=access_denied", "expo_google_state=" + state2));
		assertThat(back).contains("/index.html#error=google&message=");
		assertThat(states(state2)).as("a state works once").isZero();

		// the config switch: without the Google credentials there is no Google button, and the address says so
		Config.set("google.client-id", "");
		assertThat(GoogleOAuth.enabled()).isFalse();
		JsonNode off = new ApiClient().get("Command=GetAuthOptions").result();
		assertThat(off.path("google").asBoolean()).isFalse();
		assertThat(off.path("googleUrl").isNull()).isTrue();
		assertThat(location(get(googleUrl, null))).contains("/index.html#error=googleNotConfigured");
	}

	@Test
	void connectCalendar_needsSignIn_thenAsksForCalendarAccess() {
		// without a sign-in: the page's call gets 401; a browser navigation goes back to the page with the error, not to Google
		Answer post = new ApiClient().post("ConnectGoogleCalendar");
		assertThat(post.status()).isEqualTo(401);
		assertThat(post.errorCode()).isEqualTo("notLoggedIn");
		String refused = location(get(TestServer.apiUrl() + "?Command=ConnectGoogleCalendar", null));
		assertThat(refused).contains("/profile.html#google=error&error=notLoggedIn").doesNotContain("accounts.google.com");

		ApiClient tom = new ApiClient().demo("Tom Becker");
		String connectUrl = tom.ok("GetGoogleStatus").path("connectUrl").asString();
		assertThat(connectUrl).endsWith("/expoconnect/ExpoConnect.jsp?Command=ConnectGoogleCalendar");

		HttpResponse<String> start = get(connectUrl + "&Token=" + enc(tom.token()) + "&return=profile.html", null);
		String url = location(start);
		assertThat(url).startsWith("https://accounts.google.com/o/oauth2/v2/auth")
				.contains("https://www.googleapis.com/auth/calendar.events")
				.contains("https://www.googleapis.com/auth/calendar.freebusy")
				.contains("access_type=offline")
				.contains("code_challenge_method=S256")
				.contains("redirect_uri=" + callback());

		// the end of the round trip from another browser is refused
		String state = param(url, "state");
		assertThat(location(get(callback() + "?state=" + enc(state) + "&code=abc", null))).endsWith("/profile.html#google=error&error=google");
	}

	private static String enc(String s) {
		return URLEncoder.encode(s, StandardCharsets.UTF_8);
	}
}
