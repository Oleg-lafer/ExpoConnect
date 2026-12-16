package com.leadspotting.expoconnect;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import org.junit.jupiter.api.Test;

/** The application starts in Tomcat and serves commands with the demo schema and data. */
class ExpoconnectApplicationTests {

	@Test
	void contextLoads() {
		ApiClient.Answer a = new ApiClient().get("Command=GetAuthOptions");
		assertThat(a.ok()).isTrue();
		assertThat(new ApiClient().ok("ListCommands").size()).isGreaterThan(150);
	}

	@Test
	void preservesHeadAndOptionsAtTheApiAddress() throws Exception {
		URI address = URI.create(TestServer.apiUrl() + "?Command=GetAuthOptions");
		HttpClient http = HttpClient.newHttpClient();
		var head = http.send(HttpRequest.newBuilder(address).method("HEAD", HttpRequest.BodyPublishers.noBody()).build(),
				HttpResponse.BodyHandlers.ofString());
		assertThat(head.statusCode()).isEqualTo(200);
		assertThat(head.headers().firstValue("Content-Type").orElse("")).startsWith("application/json");
		assertThat(head.body()).isEmpty();

		var options = http.send(HttpRequest.newBuilder(address).method("OPTIONS", HttpRequest.BodyPublishers.noBody()).build(),
				HttpResponse.BodyHandlers.ofString());
		assertThat(options.statusCode()).isEqualTo(200);
		assertThat(options.headers().firstValue("Allow")).contains("GET, HEAD, POST, OPTIONS");
	}
}
