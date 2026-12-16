package com.leadspotting.expoconnect;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.leadspotting.expoconnect.model.ParticipantType;

class EventAssetApiTest {
	static final byte[] PNG = Base64.getDecoder()
			.decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==");
	static final byte[] SVG = "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"20\" height=\"10\"/>".getBytes(java.nio.charset.StandardCharsets.UTF_8);
	private static final HttpClient HTTP = HttpClient.newHttpClient();

	@Test
	void servesExistingImagesWithPublicUrls() throws Exception {
		ApiClient buyer = new ApiClient().demo("Tom Becker");
		var event = buyer.ok("GetMe").path("event");
		assertImage(event.path("logoUrl").asString(), "image/svg+xml", null);
		var venue = buyer.ok("GetVenue");
		assertImage(venue.path("mapUrl").asString(), "image/svg+xml", null);
		assertThat(venue.path("tables")).anySatisfy(table -> {
			assertThat(table.path("x").isNumber()).isTrue();
			assertThat(table.path("y").isNumber()).isTrue();
		});
	}

	@Test
	void organizerCanUploadReplaceAndRemoveLogo() throws Exception {
		imageLifecycle("GetEventLogo", "UploadEventLogo", "RemoveEventLogo", "logoUrl");
	}

	@Test
	void organizerCanUploadReplaceAndRemoveMap() throws Exception {
		imageLifecycle("GetVenueMap", "UploadVenueMap", "RemoveVenueMap", "mapUrl");
	}

	private static void imageLifecycle(String get, String upload, String remove, String field) throws Exception {
		var world = TestFixture.create(5, 6, 1);
		var otherEvent = TestFixture.create(5, 6, 1);
		long eventId = world.event().getId();
		ApiClient organizer = TestFixture.client(TestFixture.staff(world, ParticipantType.ORGANIZER, "Image Organizer"));
		ApiClient buyer = TestFixture.client(world.buyer());
		var png = data("image/png", PNG);
		var svg = data("image/svg+xml", SVG);

		assertThat(get(imageUrl(get, eventId)).statusCode()).isEqualTo(404);
		assertThat(buyer.post(upload, "Data", png).status()).isEqualTo(403);
		String firstUrl = organizer.ok(upload, "Data", png).path(field).asString();
		assertImage(firstUrl, "image/png", PNG);
		String replacementUrl = organizer.ok(upload, "Data", svg).path(field).asString();
		assertThat(replacementUrl).isNotEqualTo(firstUrl);
		assertImage(replacementUrl, "image/svg+xml", SVG);
		assertThat(buyer.ok("GetEvent", "id", eventId).path(field).asString()).isEqualTo(replacementUrl);
		assertThat(get(imageUrl(get, otherEvent.event().getId())).statusCode()).isEqualTo(404);

		if ("mapUrl".equals(field)) {
			long tableId = buyer.ok("GetVenue").path("tables").get(0).path("id").asLong();
			organizer.ok("SaveVenuePins", "Data", List.of(Map.of("kind", "TABLE", "id", tableId, "x", 25, "y", 50)));
			var venue = buyer.ok("GetVenue");
			assertThat(venue.path("mapUrl").asString()).isEqualTo(replacementUrl);
			assertThat(venue.path("tables").get(0).path("x").asDouble()).isEqualTo(25);
			assertThat(venue.path("tables").get(0).path("y").asDouble()).isEqualTo(50);
		}

		assertThat(buyer.post(remove).status()).isEqualTo(403);
		assertImage(replacementUrl, "image/svg+xml", SVG);
		assertThat(organizer.ok(remove).path("removed").asBoolean()).isTrue();
		assertThat(get(replacementUrl).statusCode()).isEqualTo(404);
		assertThat(buyer.ok("GetEvent", "id", eventId).path(field).isNull()).isTrue();
	}

	private static Map<String, String> data(String type, byte[] bytes) {
		return Map.of("dataUrl", "data:" + type + ";base64," + Base64.getEncoder().encodeToString(bytes));
	}

	private static String imageUrl(String command, long eventId) {
		return TestServer.apiUrl() + "?Command=" + command + "&Id=" + eventId;
	}

	private static HttpResponse<byte[]> get(String url) throws IOException, InterruptedException {
		return HTTP.send(HttpRequest.newBuilder(URI.create(url)).GET().build(), HttpResponse.BodyHandlers.ofByteArray());
	}

	private static void assertImage(String url, String type, byte[] expected) throws IOException, InterruptedException {
		assertThat(url).isNotBlank();
		var response = get(url);
		assertThat(response.statusCode()).isEqualTo(200);
		assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(value -> assertThat(value).startsWith(type));
		assertThat(response.headers().firstValue("X-Content-Type-Options")).contains("nosniff");
		assertThat(response.headers().firstValue("Content-Security-Policy")).hasValueSatisfying(value -> assertThat(value).contains("sandbox"));
		if (expected == null) {
			assertThat(response.body()).isNotEmpty();
		} else {
			assertThat(response.body()).isEqualTo(expected);
		}
	}
}
