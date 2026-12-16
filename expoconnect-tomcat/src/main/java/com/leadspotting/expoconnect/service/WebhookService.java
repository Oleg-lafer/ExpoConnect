package com.leadspotting.expoconnect.service;

import com.leadspotting.expoconnect.App;
import com.leadspotting.expoconnect.dao.Daos;
import com.leadspotting.expoconnect.db.Db;
import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;


import com.leadspotting.expoconnect.model.Event;
import com.leadspotting.expoconnect.model.Meeting;
import com.leadspotting.expoconnect.model.MeetingNote;
import com.leadspotting.expoconnect.model.MeetingStatus;
import com.leadspotting.expoconnect.model.Participant;
import com.leadspotting.expoconnect.model.Webhook;
import com.leadspotting.expoconnect.model.WebhookDelivery;

/**
 * Outgoing webhooks (spec 12.3). Each change becomes a JSON POST, signed with the webhook's secret:
 * {@code X-Expo-Signature: sha256=HMAC(secret, timestamp + "." + body)} and {@code X-Expo-Timestamp}. Failed
 * deliveries are retried after 1, 5, 30 minutes, 2 and 6 hours. Organizer webhooks never receive leads (those
 * are private to companies, spec 12.2).
 */
public final class WebhookService {

	private WebhookService() {
	}


	private static final java.util.logging.Logger log = java.util.logging.Logger.getLogger(WebhookService.class.getName());
	public static final Set<String> TYPES = Set.of("meeting.requested", "meeting.confirmed", "meeting.rescheduled", "meeting.declined",
			"meeting.cancelled", "meeting.checked_in", "meeting.completed", "meeting.no_show", "lead.created", "lead.updated",
			"participant.registered", "participant.approved", "ping");
	private static final long[] BACKOFF_MINUTES = { 1, 5, 30, 120, 360 };
	private static final SecureRandom RANDOM = new SecureRandom();

	private static volatile HttpClient http;

	/** Demo mode allows http and private addresses (local testing); a real server only public https addresses. */
	private static boolean demo() {
		return com.leadspotting.expoconnect.web.Config.flag("expo.demo-login", true);
	}

	// ---------------------------------------------------------------- set up
	public static Webhook create(Participant me, String url, List<String> types) {
		boolean organizer = me.getType() == com.leadspotting.expoconnect.model.ParticipantType.ORGANIZER && me.isApproved();
		if (!organizer) {
			LeadService.requireCompanyAdmin(me);
		}
		String u = checkUrl(url);
		List<String> t = types == null || types.isEmpty() ? List.of("*") : types.stream().map(String::trim)
				.filter(x -> x.equals("*") || TYPES.contains(x) || x.equals("meeting.*") || x.equals("lead.*") || x.equals("participant.*")).toList();
		if (t.isEmpty()) {
			throw ApiException.badRequest("validation");
		}
		byte[] key = new byte[24];
		RANDOM.nextBytes(key);
		return Daos.webhooks.save(new Webhook(me.getEvent(), organizer ? Webhook.EVENT : Webhook.COMPANY, organizer ? null : me.getOrganization(), me, u,
				"whsec_" + HexFormat.of().formatHex(key), String.join(",", t), App.now()));
	}

	/** Webhooks I may manage: the event's (organizers) or my company's (company admins). */
	public static List<Webhook> mine(Participant me) {
		return Daos.webhooks.byEvent(me.getEvent().getId()).stream().filter(w -> canManage(me, w)).toList();
	}

	public static boolean canManage(Participant me, Webhook w) {
		if (!w.getEvent().getId().equals(me.getEvent().getId())) {
			return false;
		}
		if (Webhook.EVENT.equals(w.getScope())) {
			return me.getType() == com.leadspotting.expoconnect.model.ParticipantType.ORGANIZER && me.isApproved();
		}
		return me.isCompanyAdmin() && w.getOrganization() != null && w.getOrganization().getId().equals(me.getOrganization().getId());
	}

	public static Webhook managed(Participant me, Long id) {
		return Daos.webhooks.get(id).filter(w -> canManage(me, w)).orElseThrow(() -> ApiException.notFound("Webhook"));
	}
	public static void delete(Participant me, Long id) {
		Webhook w = managed(me, id);
		w.setActive(false);
		w.setTypes("");
		Daos.webhooks.update(w);
	}

	public static List<WebhookDelivery> deliveries(Participant me, Long id) {
		return Daos.deliveries.byWebhook(managed(me, id).getId(), 30);
	}
	public static WebhookDelivery ping(Participant me, Long id) {
		Webhook w = managed(me, id);
		Map<String, Object> data = new LinkedHashMap<>();
		data.put("message", "Hello from ExpoConnect");
		data.put("by", me.getFullName());
		return Daos.deliveries.save(new WebhookDelivery(w, "ping", envelope("ping", w.getEvent(), data), App.now()));
	}

	/** Only http(s). Outside demo mode only https to public addresses (no SSRF into the private network). */
	static String checkUrl(String url) {
		URI uri;
		try {
			uri = URI.create(url == null ? "" : url.trim());
		} catch (IllegalArgumentException e) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "webhookUrl");
		}
		String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase();
		if (uri.getHost() == null || !(scheme.equals("https") || scheme.equals("http")) || uri.toString().length() > 500) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "webhookUrl");
		}
		if (!demo()) {
			if (!scheme.equals("https")) {
				throw new ApiException(HttpStatus.BAD_REQUEST, "webhookUrl");
			}
			try {
				for (InetAddress a : InetAddress.getAllByName(uri.getHost())) {
					if (a.isLoopbackAddress() || a.isSiteLocalAddress() || a.isLinkLocalAddress() || a.isAnyLocalAddress() || a.isMulticastAddress()) {
						throw new ApiException(HttpStatus.BAD_REQUEST, "webhookUrl");
					}
				}
			} catch (java.net.UnknownHostException e) {
				throw new ApiException(HttpStatus.BAD_REQUEST, "webhookUrl");
			}
		}
		return uri.toString();
	}

	// ---------------------------------------------------------------- what happened

	public static void meeting(String type, Meeting m) {
		List<Webhook> targets = Daos.webhooks.byEvent(m.getEvent().getId()).stream().filter(w -> w.wants(type))
				.filter(w -> Webhook.EVENT.equals(w.getScope()) || companyIn(w, m)).toList();
		for (Webhook w : targets) {
			boolean company = Webhook.COMPANY.equals(w.getScope());
			Map<String, Object> data = new LinkedHashMap<>();
			data.put("id", m.getId());
			data.put("status", m.getStatus().name());
			data.put("start", m.getStartAt().toString());
			data.put("end", m.getEndAt().toString());
			data.put("startLocal", EventTime.local(m.getEvent(), m.getStartAt()).toLocalDateTime().toString());
			data.put("subject", m.getSubject());
			data.put("location", m.getResource() != null ? "Table " + m.getResource().getCode() + " · " + m.getResource().getZone()
					: m.getLocationLabel() != null ? "Booth " + m.getLocationLabel() : m.isTableWaitlisted() ? "Waiting for a table" : null);
			boolean agreed = m.occupiesSlot() || m.getStatus() == MeetingStatus.COMPLETED || m.getStatus() == MeetingStatus.NO_SHOW;
			data.put("requester", person(m.getRequester(), company && agreed));
			data.put("recipient", person(m.getRecipient(), company && agreed));
			data.put("guests", m.getGuests().stream().map(g -> person(g.getParticipant(), false)).toList());
			data.put("bookedByEventTeam", m.getBookedBy() != null);
			data.put("cancelReason", m.getCancelReason());
			Daos.deliveries.save(new WebhookDelivery(w, type, envelope(type, m.getEvent(), data), App.now()));
		}
	}

	public static void lead(String type, MeetingNote n) {
		Meeting m = n.getMeeting();
		Participant owner = n.getOwner();
		for (Webhook w : Daos.webhooks.byEvent(m.getEvent().getId())) {
			if (!Webhook.COMPANY.equals(w.getScope()) || !w.wants(type) || !w.getOrganization().getId().equals(owner.getOrganization().getId())) {
				continue;
			}
			Participant other = m.involves(owner) ? m.counterpartOf(owner) : owner.isColleagueOf(m.getRequester()) ? m.getRecipient() : m.getRequester();
			Map<String, Object> data = new LinkedHashMap<>();
			data.put("id", n.getId());
			data.put("meetingId", m.getId());
			data.put("meetingStart", m.getStartAt().toString());
			data.put("owner", person(owner, true));
			data.put("assignee", person(n.getAssignee(), true));
			data.put("contact", person(other, true));
			data.put("rating", n.getRating());
			data.put("interest", n.getInterest() == null ? null : n.getInterest().name());
			data.put("status", n.getLeadStatus().name());
			data.put("notes", n.getNotes());
			data.put("interestsDiscovered", n.getDiscoveredInterests());
			data.put("nextStep", n.getFollowUp());
			data.put("followUpDate", n.getFollowUpDate() == null ? null : n.getFollowUpDate().toString());
			data.put("estimatedValue", n.getEstimatedValue());
			data.put("currency", n.getCurrency());
			Daos.deliveries.save(new WebhookDelivery(w, type, envelope(type, m.getEvent(), data), App.now()));
		}
	}

	public static void participant(String type, Participant p) {
		for (Webhook w : Daos.webhooks.byEvent(p.getEvent().getId())) {
			if (Webhook.EVENT.equals(w.getScope()) && w.wants(type)) {
				Map<String, Object> data = person(p, true);
				data.put("approval", p.getApproval().name());
				Daos.deliveries.save(new WebhookDelivery(w, type, envelope(type, p.getEvent(), data), App.now()));
			}
		}
	}

	private static boolean companyIn(Webhook w, Meeting m) {
		Long org = w.getOrganization() == null ? null : w.getOrganization().getId();
		if (org == null) {
			return false;
		}
		if (m.getRequester().getOrganization().getId().equals(org) || m.getRecipient().getOrganization().getId().equals(org)) {
			return true;
		}
		return m.getGuests().stream().anyMatch(g -> g.getParticipant().getOrganization().getId().equals(org));
	}

	/** Contact details only where the platform would show them too (an agreed meeting, or your own people). */
	private static Map<String, Object> person(Participant p, boolean withEmail) {
		Map<String, Object> m = new LinkedHashMap<>();
		m.put("id", p.getId());
		m.put("name", p.getFullName());
		m.put("title", p.getTitle());
		m.put("company", p.getOrganization().getName());
		m.put("country", p.getCountry());
		m.put("type", p.getType().name());
		m.put("linkedin", p.linkedinUrl());
		if (withEmail) {
			m.put("email", p.getEmail());
		}
		return m;
	}

	private static String envelope(String type, Event e, Map<String, Object> data) {
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("type", type);
		out.put("occurredAt", App.now().toString());
		out.put("event", Map.of("id", e.getId(), "name", e.getName()));
		out.put("data", data);
		return Json.write(out);
	}

	// ---------------------------------------------------------------- delivery

	/** Every 5 seconds: send what is due (oldest first), each in its own short transaction. */
	public static void dispatch() {
		Instant now = App.now();
		List<Long> ids = Db.tx(() -> Daos.deliveries.due(now, 30).stream().map(WebhookDelivery::getId).toList());
		for (Long id : ids) {
			Db.tx(() -> Daos.deliveries.get(id).filter(d -> WebhookDelivery.PENDING.equals(d.getStatus()))
					.ifPresent(d -> deliver(d, App.now())));
		}
	}

	static void deliver(WebhookDelivery d, Instant now) {
		Webhook w = d.getWebhook();
		d.setAttempts(d.getAttempts() + 1);
		int status = 0;
		String error = null;
		try {
			String ts = String.valueOf(now.getEpochSecond());
			HttpRequest req = HttpRequest.newBuilder(URI.create(w.getUrl())).timeout(Duration.ofSeconds(10))
					.header("Content-Type", "application/json; charset=utf-8")
					.header("User-Agent", "ExpoConnect-Webhooks/1.0")
					.header("X-Expo-Event", d.getType())
					.header("X-Expo-Delivery", String.valueOf(d.getId()))
					.header("X-Expo-Timestamp", ts)
					.header("X-Expo-Signature", "sha256=" + sign(w.getSecret(), ts + "." + d.getPayload()))
					.POST(HttpRequest.BodyPublishers.ofString(d.getPayload(), StandardCharsets.UTF_8)).build();
			status = client().send(req, HttpResponse.BodyHandlers.discarding()).statusCode();
		} catch (Exception e) {
			error = e.getClass().getSimpleName() + (e.getMessage() == null ? "" : ": " + e.getMessage());
		}
		d.setResponseCode(status == 0 ? null : status);
		w.setLastAt(now);
		w.setLastStatus(status);
		if (status >= 200 && status < 300) {
			d.setStatus(WebhookDelivery.SENT);
			d.setSentAt(now);
			d.setError(null);
		} else {
			d.setError(error != null ? error.substring(0, Math.min(300, error.length())) : "HTTP " + status);
			if (d.getAttempts() > BACKOFF_MINUTES.length) {
				d.setStatus(WebhookDelivery.FAILED);
				log.info("Webhook " + w.getId() + " delivery " + d.getId() + " failed for good: " + d.getError());
			} else {
				d.setNextAttemptAt(now.plus(Duration.ofMinutes(BACKOFF_MINUTES[d.getAttempts() - 1])));
			}
		}
		Daos.deliveries.update(d);
		Daos.webhooks.update(w);
	}

	public static String sign(String secret, String data) {
		try {
			Mac mac = Mac.getInstance("HmacSHA256");
			mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
			return HexFormat.of().formatHex(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
		} catch (java.security.GeneralSecurityException e) {
			throw new IllegalStateException(e);
		}
	}

	private static HttpClient client() {
		if (http == null) {
			http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NEVER).build();
		}
		return http;
	}

	/** For the system page: deliveries that failed in the last day. */
	public static long failedLastDay() {
		return Daos.deliveries.failedSince(App.now().minus(Duration.ofDays(1)));
	}

	public static List<String> types() {
		List<String> out = new ArrayList<>(TYPES);
		out.remove("ping");
		out.sort(String::compareTo);
		return out;
	}
}
