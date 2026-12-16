package com.leadspotting.expoconnect.commands;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.leadspotting.expoconnect.auth.AccountService;
import com.leadspotting.expoconnect.model.Participant;
import com.leadspotting.expoconnect.model.Webhook;
import com.leadspotting.expoconnect.model.WebhookDelivery;
import com.leadspotting.expoconnect.service.ApiException;
import com.leadspotting.expoconnect.service.AuditService;
import com.leadspotting.expoconnect.service.WebhookService;
import com.leadspotting.expoconnect.web.Call;
import com.leadspotting.expoconnect.web.Links;

/** Webhooks for organizers (the event) and company admins (their company), spec 12.3. */
public final class WebhookCommands {

	/** Demo-only receiver: the last deliveries it got, to try webhooks without another server. */
	private static final Deque<Map<String, Object>> echo = new ArrayDeque<>();
	private static final int MAX_BODY = 4000;

	private WebhookCommands() {
	}

	public record CreateInput(String url, List<String> types) {
	}

	/** GetWebhooks: the event types, my webhooks, and (demo mode) the address of the built-in test receiver. */
	public static Object list(Call c) {
		Participant me = c.me();
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("types", WebhookService.types());
		out.put("items", WebhookService.mine(me).stream().filter(Webhook::isActive).map(w -> view(w, false)).toList());
		out.put("testReceiver", AccountService.demoLoginEnabled() ? Links.command("ReceiveWebhookEcho") : null);
		return out;
	}

	/** CreateWebhook, Data {url, types: ["meeting.*", "lead.created"…] or ["*"]}. The secret is answered once, here. */
	public static Object create(Call c) {
		Participant me = c.me();
		CreateInput body = c.data(CreateInput.class);
		Webhook w = WebhookService.create(me, body.url(), body.types());
		AuditService.log(me, "webhook.add", "webhook", w.getId(), w.getUrl(), w.getTypes());
		return view(w, true);
	}

	/** DeleteWebhook id. */
	public static Object delete(Call c) {
		Participant me = c.me();
		Long id = c.id("id");
		Webhook w = WebhookService.managed(me, id);
		WebhookService.delete(me, id);
		AuditService.log(me, "webhook.delete", "webhook", id, w.getUrl(), null);
		return null;
	}

	/** TestWebhook id: queues a "ping" delivery. */
	public static Object test(Call c) {
		WebhookDelivery d = WebhookService.ping(c.me(), c.id("id"));
		return Map.of("deliveryId", d.getId());
	}

	/** GetWebhookDeliveries id: the last deliveries (status, answer, payload). */
	public static Object deliveries(Call c) {
		Participant me = c.me();
		return WebhookService.deliveries(me, c.id("id")).stream().map(d -> {
			Map<String, Object> m = new LinkedHashMap<>();
			m.put("id", d.getId());
			m.put("type", d.getType());
			m.put("status", d.getStatus());
			m.put("attempts", d.getAttempts());
			m.put("responseCode", d.getResponseCode());
			m.put("error", d.getError());
			m.put("createdAt", ViewMapper.local(me.getEvent(), d.getCreatedAt()));
			m.put("sentAt", ViewMapper.local(me.getEvent(), d.getSentAt()));
			m.put("payload", d.getPayload());
			return m;
		}).toList();
	}

	private static Map<String, Object> view(Webhook w, boolean withSecret) {
		Map<String, Object> m = new LinkedHashMap<>();
		m.put("id", w.getId());
		m.put("scope", w.getScope());
		m.put("url", w.getUrl());
		m.put("types", List.of(w.getTypes().split(",")));
		m.put("company", w.getOrganization() == null ? null : w.getOrganization().getName());
		m.put("createdBy", w.getCreatedBy() == null ? null : w.getCreatedBy().getFullName());
		m.put("lastStatus", w.getLastStatus());
		m.put("lastAt", w.getLastAt() == null ? null : ViewMapper.local(w.getEvent(), w.getLastAt()));
		if (withSecret) {
			m.put("secret", w.getSecret());
		}
		return m;
	}

	// ---------------------------------------------------------------- demo receiver

	/**
	 * ReceiveWebhookEcho (public, demo mode only): the built-in test receiver. Webhook deliveries post their JSON body
	 * here (ExpoConnect.jsp?Command=ReceiveWebhookEcho); it keeps the last 20.
	 */
	public static Object receive(Call c) throws IOException {
		if (!AccountService.demoLoginEnabled()) {
			throw ApiException.notFound("Page");
		}
		String body = readBody(c);
		Map<String, Object> m = new LinkedHashMap<>();
		m.put("at", Instant.now().toString());
		m.put("type", c.request().getHeader("X-Expo-Event"));
		m.put("signature", c.request().getHeader("X-Expo-Signature"));
		m.put("body", body.length() > MAX_BODY ? body.substring(0, MAX_BODY) + "…" : body);
		synchronized (echo) {
			echo.addFirst(m);
			while (echo.size() > 20) {
				echo.removeLast();
			}
		}
		return Map.of("received", true);
	}

	/** GetWebhookEcho (demo mode only): what the test receiver got, newest first. */
	public static Object received(Call c) {
		c.me();
		if (!AccountService.demoLoginEnabled()) {
			throw ApiException.notFound("Page");
		}
		synchronized (echo) {
			return List.copyOf(echo);
		}
	}

	/** The raw request body (a JSON post, not a form), at most a little more than what is kept. */
	private static String readBody(Call c) throws IOException {
		String type = c.request().getContentType();
		if (type != null && type.toLowerCase().startsWith("application/x-www-form-urlencoded")) {
			String data = c.str("Data");
			return data == null ? "" : data; // a form post: the body was read as fields
		}
		try (InputStream in = c.request().getInputStream()) {
			byte[] bytes = in.readNBytes(MAX_BODY * 4 + 1);
			return new String(bytes, StandardCharsets.UTF_8);
		}
	}
}
