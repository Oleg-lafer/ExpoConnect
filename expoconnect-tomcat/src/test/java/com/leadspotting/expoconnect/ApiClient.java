package com.leadspotting.expoconnect;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;

import tools.jackson.databind.JsonNode;
import com.leadspotting.expoconnect.web.Json;

/** Calls ExpoConnect.jsp the way the pages do: form posts with Command, Token, Lang, fields and Data. */
public final class ApiClient {

	private static final HttpClient HTTP = HttpClient.newHttpClient();

	private String token;
	private String lang = "en";

	public ApiClient() {
	}

	public ApiClient lang(String l) {
		this.lang = l;
		return this;
	}

	public String token() {
		return token;
	}

	public ApiClient token(String t) {
		this.token = t;
		return this;
	}

	/** One answer: HTTP status, headers and the JSON body. */
	public record Answer(int status, JsonNode body, HttpResponse<String> raw) {

		public JsonNode result() {
			return body.get("result");
		}

		public String errorCode() {
			JsonNode e = body.get("error");
			return e == null ? null : e.path("code").asString(null);
		}

		public String message() {
			return body.path("error").path("message").asString(null);
		}

		public boolean ok() {
			return status == 200 && "ok".equals(body.path("status").asString());
		}
	}

	/** POST Command with fields given as name, value, name, value… */
	public Answer post(String command, Object... fields) {
		Map<String, String> form = new LinkedHashMap<>();
		form.put("Command", command);
		form.put("Lang", lang);
		if (token != null) {
			form.put("Token", token);
		}
		for (int i = 0; i + 1 < fields.length; i += 2) {
			Object v = fields[i + 1];
			if (v != null) {
				form.put(String.valueOf(fields[i]), v instanceof String s ? s : v instanceof Number || v instanceof Boolean ? String.valueOf(v) : Json.write(v));
			}
		}
		String body = form.entrySet().stream().map(e -> enc(e.getKey()) + "=" + enc(e.getValue())).collect(Collectors.joining("&"));
		return send(HttpRequest.newBuilder(URI.create(TestServer.apiUrl())).header("Content-Type", "application/x-www-form-urlencoded")
				.POST(HttpRequest.BodyPublishers.ofString(body)).build());
	}

	/** POST and expect success; returns the result. */
	public JsonNode ok(String command, Object... fields) {
		Answer a = post(command, fields);
		if (!a.ok()) {
			throw new AssertionError(command + " failed: HTTP " + a.status() + " " + a.body());
		}
		return a.result();
	}

	/** GET ExpoConnect.jsp?Command=… (public commands). */
	public Answer get(String query) {
		return send(HttpRequest.newBuilder(URI.create(TestServer.apiUrl() + "?" + query)).GET().build());
	}

	/** Signs in as a demo person (by full name) and keeps the token. */
	public ApiClient demo(String fullName) {
		JsonNode users = ok("GetDemoUsers");
		Long id = null;
		for (JsonNode f : users.get("featured")) {
			if (fullName.equals(f.path("person").path("fullName").asString())) {
				id = f.path("person").path("id").asLong();
			}
		}
		for (JsonNode p : users.get("others")) {
			if (fullName.equals(p.path("fullName").asString())) {
				id = p.path("id").asLong();
			}
		}
		if (id == null) {
			throw new AssertionError("No demo person " + fullName);
		}
		token = ok("DemoSignIn", "participantId", id).get("token").asString();
		return this;
	}

	private static Answer send(HttpRequest request) {
		try {
			HttpResponse<String> r = HTTP.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
			JsonNode body = r.body().isBlank() || !r.headers().firstValue("Content-Type").orElse("").contains("json") ? Json.tree("{}")
					: Json.tree(r.body());
			return new Answer(r.statusCode(), body, r);
		} catch (IOException e) {
			throw new IllegalStateException(e);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException(e);
		}
	}

	private static String enc(String s) {
		return URLEncoder.encode(s, StandardCharsets.UTF_8);
	}
}
