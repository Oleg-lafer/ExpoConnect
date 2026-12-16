package com.leadspotting.expoconnect;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Base64;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.leadspotting.expoconnect.model.ParticipantType;

class OrganizationLogoTest {
	private static final byte[] PNG = EventAssetApiTest.PNG;
	private static final byte[] SVG = EventAssetApiTest.SVG;
	private static final HttpClient HTTP = HttpClient.newHttpClient();

	@Test
	void companyAndOrganizerCanManageLogos() throws Exception {
		var world = TestFixture.create(5, 6, 1);
		var otherEvent = TestFixture.create(5, 6, 1);
		long companyId = world.buyer().getOrganization().getId();
		ApiClient participant = TestFixture.client(world.buyer());
		ApiClient organizer = TestFixture.client(TestFixture.staff(world, ParticipantType.ORGANIZER, "Logo Organizer"));
		ApiClient outsider = TestFixture.client(TestFixture.staff(otherEvent, ParticipantType.ORGANIZER, "Other Organizer"));

		assertThat(get(logoUrl(companyId)).statusCode()).isEqualTo(404);
		String firstUrl = participant.ok("UploadCompanyLogo", "Data", data("image/png", PNG)).path("logoUrl").asString();
		assertImage(firstUrl, "image/png", PNG);
		assertThat(outsider.post("UploadEventCompanyLogo", "id", companyId, "Data", data("image/svg+xml", SVG)).status()).isEqualTo(404);
		assertImage(firstUrl, "image/png", PNG);
		String replacement = organizer.ok("UploadEventCompanyLogo", "id", companyId, "Data", data("image/svg+xml", SVG))
				.path("logoUrl").asString();
		assertThat(replacement).isNotEqualTo(firstUrl);
		assertImage(replacement, "image/svg+xml", SVG);
		assertThat(participant.ok("SaveCompany", "Data", Map.of("description", "New company description")).path("logoUrl").asString())
				.isEqualTo(replacement);
		assertThat(participant.ok("GetCompany").path("company").path("logoUrl").asString()).isEqualTo(replacement);
		assertImage(replacement, "image/svg+xml", SVG);

		participant.ok("RemoveCompanyLogo");
		assertThat(get(replacement).statusCode()).isEqualTo(404);
		assertThat(participant.ok("GetCompany").path("company").path("logoUrl").isNull()).isTrue();
	}

	private static String logoUrl(long companyId) {
		return TestServer.apiUrl() + "?Command=GetLogo&Id=" + companyId;
	}

	private static Map<String, String> data(String type, byte[] image) {
		return Map.of("dataUrl", "data:" + type + ";base64," + Base64.getEncoder().encodeToString(image));
	}

	private static HttpResponse<byte[]> get(String url) throws IOException, InterruptedException {
		return HTTP.send(HttpRequest.newBuilder(URI.create(url)).GET().build(), HttpResponse.BodyHandlers.ofByteArray());
	}

	private static void assertImage(String url, String contentType, byte[] bytes) throws IOException, InterruptedException {
		var response = get(url);
		assertThat(response.statusCode()).isEqualTo(200);
		assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(value -> assertThat(value).startsWith(contentType));
		assertThat(response.headers().firstValue("X-Content-Type-Options")).contains("nosniff");
		assertThat(response.body()).isEqualTo(bytes);
	}
}
