package com.leadspotting.expoconnect.integration;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;

import com.leadspotting.expoconnect.web.Config;
import com.leadspotting.expoconnect.web.Json;

import tools.jackson.databind.JsonNode;

/**
 * Google sign-in and calendar access (OAuth 2.0 authorization code flow), with plain HTTP calls. Active when
 * GOOGLE_CLIENT_ID and GOOGLE_CLIENT_SECRET are set. In the Google Cloud console, the OAuth client's authorized redirect
 * URI is the API's google-callback.jsp, e.g. https://api.example.com/expoconnect/google-callback.jsp.
 */
public final class GoogleOAuth {

	public static final String SIGN_IN_SCOPES = "openid email profile";
	public static final String CALENDAR_SCOPES = "openid email https://www.googleapis.com/auth/calendar.events https://www.googleapis.com/auth/calendar.freebusy";
	private static final String AUTH = "https://accounts.google.com/o/oauth2/v2/auth";
	private static final String TOKEN = "https://oauth2.googleapis.com/token";
	private static final String USERINFO = "https://openidconnect.googleapis.com/v1/userinfo";
	private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

	private GoogleOAuth() {
	}

	public static boolean enabled() {
		return clientId() != null && clientSecret() != null;
	}

	private static String clientId() {
		return Config.get("google.client-id", null);
	}

	private static String clientSecret() {
		return Config.get("google.client-secret", null);
	}

	/**
	 * Google's consent page; {@code offline}: also a refresh token (calendar access keeps working). {@code codeVerifier}:
	 * PKCE (RFC 7636) — its SHA-256 goes to Google now, the verifier itself with the code exchange.
	 */
	public static String authorizationUrl(String redirectUri, String scopes, String state, String codeVerifier, boolean offline) {
		Map<String, String> q = new LinkedHashMap<>();
		q.put("client_id", clientId());
		q.put("redirect_uri", redirectUri);
		q.put("response_type", "code");
		q.put("scope", scopes);
		q.put("state", state);
		q.put("code_challenge", codeChallenge(codeVerifier));
		q.put("code_challenge_method", "S256");
		if (offline) {
			q.put("access_type", "offline");
			q.put("prompt", "consent");
		} else {
			q.put("prompt", "select_account");
		}
		return AUTH + "?" + form(q);
	}

	/** The tokens Google gives for a code (or a refresh). */
	public record Tokens(String accessToken, String refreshToken, long expiresInSeconds, String scope) {
	}

	/** Who signed in (OpenID Connect user info). */
	public record User(String subject, String email, boolean emailVerified, String name, String picture) {
	}

	public static Tokens exchange(String code, String redirectUri, String codeVerifier) throws IOException {
		Map<String, String> f = new LinkedHashMap<>();
		f.put("code", code);
		f.put("client_id", clientId());
		f.put("client_secret", clientSecret());
		f.put("redirect_uri", redirectUri);
		f.put("grant_type", "authorization_code");
		if (codeVerifier != null) {
			f.put("code_verifier", codeVerifier);
		}
		return tokens(post(TOKEN, f));
	}

	/** PKCE S256: base64url(SHA-256(verifier)), no padding. */
	public static String codeChallenge(String codeVerifier) {
		try {
			byte[] d = java.security.MessageDigest.getInstance("SHA-256").digest(codeVerifier.getBytes(StandardCharsets.US_ASCII));
			return java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(d);
		} catch (java.security.NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}

	public static Tokens refresh(String refreshToken) throws IOException {
		Map<String, String> f = new LinkedHashMap<>();
		f.put("refresh_token", refreshToken);
		f.put("client_id", clientId());
		f.put("client_secret", clientSecret());
		f.put("grant_type", "refresh_token");
		return tokens(post(TOKEN, f));
	}

	public static User user(String accessToken) throws IOException {
		JsonNode j = send(HttpRequest.newBuilder(URI.create(USERINFO)).header("Authorization", "Bearer " + accessToken).GET());
		JsonNode verified = j.path("email_verified");
		return new User(j.path("sub").asString(null), j.path("email").asString(null),
				verified.asBoolean(false) || "true".equals(verified.asString("")), j.path("name").asString(null), j.path("picture").asString(null));
	}

	private static Tokens tokens(JsonNode j) {
		return new Tokens(j.path("access_token").asString(null), j.path("refresh_token").asString(null), j.path("expires_in").asLong(3600),
				j.path("scope").asString(null));
	}

	private static JsonNode post(String url, Map<String, String> form) throws IOException {
		return send(HttpRequest.newBuilder(URI.create(url)).header("Content-Type", "application/x-www-form-urlencoded")
				.POST(HttpRequest.BodyPublishers.ofString(form(form))));
	}

	/** One call to Google; JSON in, JSON out. Throws IOException for a failed call (HTTP 4xx / 5xx). */
	static JsonNode send(HttpRequest.Builder request) throws IOException {
		try {
			HttpResponse<String> r = HTTP.send(request.timeout(Duration.ofSeconds(20)).build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
			if (r.statusCode() / 100 != 2) {
				throw new IOException("Google answered HTTP " + r.statusCode() + ": " + r.body().substring(0, Math.min(200, r.body().length())));
			}
			return r.body().isBlank() ? Json.tree("{}") : Json.tree(r.body());
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new IOException(e);
		}
	}

	static String form(Map<String, String> values) {
		return values.entrySet().stream().map(e -> URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8) + "="
				+ URLEncoder.encode(e.getValue() == null ? "" : e.getValue(), StandardCharsets.UTF_8)).collect(Collectors.joining("&"));
	}
}
