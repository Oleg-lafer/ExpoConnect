package com.leadspotting.expoconnect;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;

import javax.crypto.SecretKey;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.leadspotting.expoconnect.ApiClient.Answer;
import com.leadspotting.expoconnect.dao.Daos;
import com.leadspotting.expoconnect.db.Db;
import com.leadspotting.expoconnect.model.MeetingNote;
import com.leadspotting.expoconnect.security.Crypto;
import com.leadspotting.expoconnect.security.EncryptionKeys;
import com.leadspotting.expoconnect.security.FieldCipher;
import com.leadspotting.expoconnect.service.PushService;
import com.leadspotting.expoconnect.web.Config;

import tools.jackson.databind.JsonNode;

/**
 * Spec 17.1 / 23.2 before launch: secrets and private texts are encrypted in the database, and the metrics aren't
 * public. Backups are PostgreSQL's own now (pg_dump, managed snapshots): the app says so instead of making H2 files.
 */
class SecurityOperationsTest {

	private static final HttpClient HTTP = HttpClient.newHttpClient();

	@BeforeAll
	static void server() {
		TestServer.start();
	}

	@Test
	void secretsAndPrivateTexts_areEncryptedInTheDatabase() {
		PushService.publicKey(); // makes the server's push keys (a secret in app_setting)
		long encrypted = 0;
		for (String[] c : List.of(new String[] { "expo_COMMUNICATION_app_setting", "setting_value" },
				new String[] { "expo_MEETING_note", "notes" }, new String[] { "expo_MEETING_note", "discovered_interests" },
				new String[] { "expo_MEETING_note", "follow_up" }, new String[] { "expo_COMMUNICATION_email_message", "body" },
				new String[] { "expo_COMMUNICATION_chat_message", "body" }, new String[] { "expo_INTEGRATION_webhook", "secret" },
				new String[] { "expo_AUTH_user_account", "totp_secret" }, new String[] { "expo_INTEGRATION_google_token", "access_token" },
				new String[] { "expo_INTEGRATION_google_token", "refresh_token" })) {
			long plain = Db.number("select count(*) from " + c[0] + " where " + c[1] + " is not null and " + c[1] + " not like 'enc:v1:%'");
			assertThat(plain).as(c[0] + "." + c[1] + " stored in plain text").isZero();
			encrypted += Db.number("select count(*) from " + c[0] + " where " + c[1] + " like 'enc:v1:%'");
		}
		assertThat(encrypted).as("encrypted values in the demo data").isGreaterThan(0);

		// A value saved before encryption existed is still read. The old app re-encrypted such values at start-up
		// (EncryptExistingData); the new one has always written them encrypted, and encrypts one when it is saved again.
		MeetingNote note = Db.tx(() -> Daos.notes.all().stream().filter(n -> n.getNotes() != null).findFirst().orElseThrow());
		Long id = note.getId();
		String original = note.getNotes();
		try {
			Db.update("update expo_MEETING_note set notes = ? where id = ?", "Old plain note", id);
			assertThat(Db.tx(() -> Daos.notes.find(id).getNotes())).isEqualTo("Old plain note");
			Db.tx(() -> {
				MeetingNote n = Daos.notes.find(id);
				n.setNotes(n.getNotes() + " (edited)");
				Daos.notes.update(n);
			});
			String stored = Db.first("select notes from expo_MEETING_note where id = ?", r -> r.str("notes"), id).orElseThrow();
			assertThat(stored).startsWith("enc:v1:").doesNotContain("Old plain note");
			assertThat(Db.tx(() -> Daos.notes.find(id).getNotes())).isEqualTo("Old plain note (edited)");
		} finally {
			Db.tx(() -> {
				MeetingNote n = Daos.notes.find(id);
				n.setNotes(original);
				Daos.notes.update(n);
			});
		}
	}

	@Test
	void fieldCipher_detectsTampering_andAWrongKey() {
		SecretKey key = Crypto.keys().fields();
		String e = FieldCipher.encrypt(key, "secret ✓ סוד");
		assertThat(e).startsWith(FieldCipher.PREFIX);
		assertThat(FieldCipher.decrypt(key, e)).isEqualTo("secret ✓ סוד");
		assertThat(FieldCipher.encrypt(key, "same")).isNotEqualTo(FieldCipher.encrypt(key, "same")); // random nonce
		char[] t = e.toCharArray();
		t[t.length - 5] = t[t.length - 5] == 'A' ? 'B' : 'A';
		assertThatThrownBy(() -> FieldCipher.decrypt(key, new String(t))).isInstanceOf(IllegalStateException.class);
		// was: the backup key; there is no backup key any more, so another server's key
		byte[] other = new byte[32];
		new SecureRandom().nextBytes(other);
		SecretKey wrong = new EncryptionKeys(Base64.getEncoder().encodeToString(other)).fields();
		assertThatThrownBy(() -> FieldCipher.decrypt(wrong, e)).isInstanceOf(IllegalStateException.class);
	}

	/** Was backupFiles_areEncrypted_inPieces_andRefuseChanges: the app makes no backup files (H2 only); it answers 409. */
	@Test
	void backupFiles_areNotMadeByTheApp() {
		ApiClient maya = new ApiClient().demo("Maya Levi"); // super-admin
		Answer backup = maya.post("CreateBackup");
		assertThat(backup.status()).isEqualTo(409);
		assertThat(backup.errorCode()).isEqualTo("backupUnsupported");
		JsonNode status = maya.ok("GetSystemStatus");
		assertThat(status.path("backupsSupported").asBoolean()).isFalse();
		assertThat(status.path("backupDirectory").isNull()).isTrue();
		assertThat(status.path("backups").size()).isZero();
		assertThat(status.path("encryptionKey").asString()).isEqualTo("environment");
		Answer tom = new ApiClient().demo("Tom Becker").post("CreateBackup");
		assertThat(tom.status()).isEqualTo(403);
		assertThat(tom.errorCode()).isEqualTo("superAdminOnly");
	}

	/** Was backup_isEncrypted_andTheRestoreDrillOpensIt: the restore drill likewise answers 409 (and touches no file). */
	@Test
	void backup_restoreDrill_isNotOfferedEither() {
		ApiClient maya = new ApiClient().demo("Maya Levi");
		for (String name : List.of("backup-2026-01-01.zip.enc", "../../etc/passwd")) {
			Answer verify = maya.post("VerifyBackup", "name", name);
			assertThat(verify.status()).isEqualTo(409);
			assertThat(verify.errorCode()).isEqualTo("backupUnsupported");
		}
		assertThat(new ApiClient().post("VerifyBackup", "name", "x").status()).isEqualTo(401);
	}

	@Test
	void metrics_onlyForThisMachine_orWithTheToken() {
		String metrics = TestServer.apiUrl() + "?Command=GetMetrics";
		// through a proxy (another machine): not without the token
		HttpResponse<String> proxied = get(metrics, "X-Forwarded-For", "203.0.113.9");
		assertThat(proxied.statusCode()).isEqualTo(401);
		assertThat(proxied.headers().firstValue("WWW-Authenticate")).contains("Bearer");
		HttpResponse<String> local = get(metrics);
		assertThat(local.statusCode()).isNotEqualTo(401).isEqualTo(200);
		assertThat(local.headers().firstValue("Content-Type").orElse("")).startsWith("text/plain");

		String before = Config.get("expo.metrics-token", null);
		String token = "metrics-" + System.nanoTime();
		Config.set("expo.metrics-token", token);
		try {
			assertThat(get(metrics).statusCode()).as("with a token set, even this machine needs it").isEqualTo(401);
			assertThat(get(metrics, "Authorization", "Bearer wrong").statusCode()).isEqualTo(401);
			assertThat(get(metrics, "Authorization", "Bearer " + token, "X-Forwarded-For", "203.0.113.9").statusCode()).isEqualTo(200);
		} finally {
			Config.set("expo.metrics-token", before);
		}
		// "is it up" (was /actuator/health) stays public
		assertThat(get(TestServer.apiUrl() + "?Command=ListCommands", "X-Forwarded-For", "203.0.113.9").statusCode()).isEqualTo(200);
	}

	private static HttpResponse<String> get(String url, String... headers) {
		HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(url)).GET();
		for (int i = 0; i + 1 < headers.length; i += 2) {
			b.header(headers[i], headers[i + 1]);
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
}
