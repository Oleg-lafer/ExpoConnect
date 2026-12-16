package com.leadspotting.expoconnect.service;

import com.leadspotting.expoconnect.App;
import com.leadspotting.expoconnect.dao.Daos;
import com.leadspotting.expoconnect.db.Db;
import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;


import com.leadspotting.expoconnect.model.PushSubscription;

/**
 * Web Push (spec 10.1 "Push"): standard browser push with the server's own VAPID key pair — generated on first use
 * and kept in the database, so no outside account is needed. Pushes carry no data (so nothing has to be
 * encrypted): the browser's service worker wakes up and fetches the latest notification itself.
 */
public final class PushService {

	private PushService() {
	}


	private static final java.util.logging.Logger log = java.util.logging.Logger.getLogger(PushService.class.getName());
	private static final String PUBLIC = "vapid.public";
	private static final String PRIVATE = "vapid.private";

	private static final ExecutorService sender = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "web-push");
		t.setDaemon(true);
		return t;
	});
	private static volatile HttpClient http;
	private static volatile String publicKey;
	private static volatile PrivateKey privateKey;

	/** Who runs this server (VAPID 'sub'): EXPO_PUSH_CONTACT, a mailto: or https: address. */
	private static String contact() {
		return com.leadspotting.expoconnect.web.Config.get("expo.push-contact", "mailto:admin@expoconnect.invalid");
	}

	/** The application server key browsers subscribe with (uncompressed P-256 point, base64url). */
	public static synchronized String publicKey() {
		if (publicKey == null) {
			load();
		}
		return publicKey;
	}

	/** Wakes every browser this person subscribed (after the current transaction commits). */
	public static void notify(Long participantId) {
		List<PushSubscription> subs = Daos.pushSubscriptions.byParticipant(participantId);
		if (subs.isEmpty()) {
			return;
		}
		List<String> endpoints = subs.stream().map(PushSubscription::getEndpoint).toList();
		Db.afterCommit(() -> sender.submit(() -> endpoints.forEach(PushService::send)));
	}

	/** Sends one empty push. Gone subscriptions (404 / 410) are deleted. Returns the HTTP status (0 = failed). */
	public static int send(String endpoint) {
		try {
			URI uri = URI.create(endpoint);
			String audience = uri.getScheme() + "://" + uri.getHost() + (uri.getPort() > 0 ? ":" + uri.getPort() : "");
			HttpRequest req = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(10))
					.header("TTL", "86400").header("Urgency", "normal")
					.header("Authorization", "vapid t=" + jwt(audience) + ", k=" + publicKey())
					.POST(HttpRequest.BodyPublishers.noBody()).build();
			int status = client().send(req, HttpResponse.BodyHandlers.discarding()).statusCode();
			if (status == 404 || status == 410) {
				Db.tx(() -> Daos.pushSubscriptions.byEndpoint(endpoint).ifPresent(Daos.pushSubscriptions::delete));
			}
			return status;
		} catch (Exception e) {
			log.info("Web push to " + host(endpoint) + " failed: " + e.getMessage());
			return 0;
		}
	}

	/** VAPID JWT (RFC 8292): ES256 over {aud, exp, sub}. */
	static String jwt(String audience) throws Exception {
		if (privateKey == null) {
			publicKey();
		}
		Base64.Encoder b64 = Base64.getUrlEncoder().withoutPadding();
		String header = b64.encodeToString("{\"typ\":\"JWT\",\"alg\":\"ES256\"}".getBytes(StandardCharsets.UTF_8));
		long exp = App.now().plus(Duration.ofHours(12)).getEpochSecond();
		String claims = b64.encodeToString(("{\"aud\":\"" + audience + "\",\"exp\":" + exp + ",\"sub\":\"" + contact() + "\"}")
				.getBytes(StandardCharsets.UTF_8));
		Signature s = Signature.getInstance("SHA256withECDSA");
		s.initSign(privateKey);
		s.update((header + "." + claims).getBytes(StandardCharsets.US_ASCII));
		return header + "." + claims + "." + b64.encodeToString(derToJose(s.sign()));
	}

	private static void load() {
		try {
			String pub = Db.tx(() -> com.leadspotting.expoconnect.dao.Stores.setting(PUBLIC).orElse(null));
			String priv = Db.tx(() -> com.leadspotting.expoconnect.dao.Stores.setting(PRIVATE).orElse(null));
			if (pub == null || priv == null) {
				KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
				g.initialize(new ECGenParameterSpec("secp256r1"));
				KeyPair kp = g.generateKeyPair();
				pub = Base64.getUrlEncoder().withoutPadding().encodeToString(rawPublic((ECPublicKey) kp.getPublic()));
				priv = Base64.getEncoder().encodeToString(kp.getPrivate().getEncoded());
				String p1 = pub, p2 = priv;
				Db.tx(() -> {
					com.leadspotting.expoconnect.dao.Stores.saveSetting(PUBLIC, p1);
					com.leadspotting.expoconnect.dao.Stores.saveSetting(PRIVATE, p2);
				});
				log.info("Generated the server's Web Push (VAPID) keys");
			}
			privateKey = KeyFactory.getInstance("EC").generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(priv)));
			publicKey = pub;
		} catch (Exception e) {
			throw new IllegalStateException("VAPID keys", e);
		}
	}

	/** 0x04 || X || Y, 65 bytes. */
	static byte[] rawPublic(ECPublicKey key) {
		byte[] out = new byte[65];
		out[0] = 4;
		copy32(key.getW().getAffineX(), out, 1);
		copy32(key.getW().getAffineY(), out, 33);
		return out;
	}

	private static void copy32(BigInteger v, byte[] out, int offset) {
		byte[] b = v.toByteArray();
		int len = Math.min(32, b.length);
		System.arraycopy(b, b.length - len, out, offset + 32 - len, len);
	}

	/** Java signs ECDSA as DER; JWTs need the raw 64-byte R || S. */
	static byte[] derToJose(byte[] der) {
		int offset = 3;
		int rLen = der[offset];
		byte[] r = java.util.Arrays.copyOfRange(der, offset + 1, offset + 1 + rLen);
		offset += 1 + rLen + 1;
		int sLen = der[offset];
		byte[] s = java.util.Arrays.copyOfRange(der, offset + 1, offset + 1 + sLen);
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		byte[] rr = new byte[32];
		byte[] ss = new byte[32];
		copy32(new BigInteger(1, r), rr, 0);
		copy32(new BigInteger(1, s), ss, 0);
		out.writeBytes(rr);
		out.writeBytes(ss);
		return out.toByteArray();
	}

	private static HttpClient client() {
		if (http == null) {
			http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
		}
		return http;
	}

	private static String host(String endpoint) {
		try {
			return URI.create(endpoint).getHost();
		} catch (RuntimeException e) {
			return "?";
		}
	}
}
