package com.leadspotting.expoconnect.service;

import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.logging.Logger;

import com.leadspotting.expoconnect.App;
import com.leadspotting.expoconnect.dao.Daos;
import com.leadspotting.expoconnect.db.Db;
import com.leadspotting.expoconnect.model.EmailMessage;
import com.leadspotting.expoconnect.web.Config;

import jakarta.mail.Authenticator;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.PasswordAuthentication;
import jakarta.mail.Session;
import jakarta.mail.Transport;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;

/**
 * Email outbox. {@link #queue} only stores the message (inside the caller's transaction, so nothing is sent for a
 * change that rolls back); {@link #dispatch} sends queued mail every few seconds when SMTP is set up
 * (EXPO_MAIL_HOST, EXPO_MAIL_PORT, EXPO_MAIL_USERNAME, EXPO_MAIL_PASSWORD). Without SMTP, or for the fictional demo
 * addresses (*.example, *.test), mail stays in the outbox, which super-admins can read in the app.
 */
public final class EmailService {

	private static final Logger log = Logger.getLogger(EmailService.class.getName());
	private static final int MAX_ATTEMPTS = 5;

	/** Tests: replaces sending (receives each message instead of an SMTP server). */
	public interface Sender {
		void send(EmailMessage m) throws MessagingException;
	}

	private static volatile Sender testSender;

	private EmailService() {
	}

	public static void setTestSender(Sender s) {
		testSender = s;
	}

	/** Absolute link to a page, e.g. link("/reset.html?token=…"): EXPO_BASE_URL is where the pages are. */
	public static String link(String path) {
		String base = Config.get("expo.base-url", "http://localhost:8080/expoconnect");
		return (base.endsWith("/") ? base.substring(0, base.length() - 1) : base) + path;
	}

	public static boolean smtpConfigured() {
		return testSender != null || Config.get("expo.mail.host", null) != null;
	}

	public static EmailMessage queue(String to, String subject, String body, Long eventId) {
		return Daos.emails.insert(new EmailMessage(to, subject, body, eventId, App.now()));
	}

	/** Sends (or parks) queued mail. Failures are retried a few times, so a short SMTP outage loses nothing. */
	public static void dispatch() {
		Db.tx(() -> {
			List<EmailMessage> batch = Daos.emails.byStatus(EmailMessage.Status.QUEUED, 50);
			Session session = batch.isEmpty() ? null : session();
			for (EmailMessage m : batch) {
				if (isDemoAddress(m.getToAddress())) {
					m.setStatus(EmailMessage.Status.NOT_SENT);
					m.setNote("Demo address: kept in the outbox only");
				} else if (session == null && testSender == null) {
					m.setStatus(EmailMessage.Status.NOT_SENT);
					m.setNote("SMTP not configured: kept in the outbox only");
				} else {
					try {
						if (testSender != null) {
							testSender.send(m);
						} else {
							send(session, m);
						}
						m.setStatus(EmailMessage.Status.SENT);
						m.setSentAt(App.now());
						m.setNote(null);
					} catch (MessagingException | RuntimeException e) {
						m.setAttempts(m.getAttempts() + 1);
						m.setNote(e.getMessage());
						if (m.getAttempts() >= MAX_ATTEMPTS) {
							m.setStatus(EmailMessage.Status.FAILED);
						}
						log.warning("Email to " + m.getToAddress() + " failed (attempt " + m.getAttempts() + "): " + e.getMessage());
					}
				}
				Daos.emails.update(m);
			}
		});
	}

	/** The SMTP session from the settings, or null when no SMTP server is set. */
	private static Session session() {
		String host = Config.get("expo.mail.host", null);
		if (host == null) {
			return null;
		}
		int port = Config.number("expo.mail.port", 587);
		String user = Config.get("expo.mail.username", null);
		String password = Config.get("expo.mail.password", null);
		Properties p = new Properties();
		p.put("mail.smtp.host", host);
		p.put("mail.smtp.port", String.valueOf(port));
		p.put("mail.smtp.connectiontimeout", "10000");
		p.put("mail.smtp.timeout", "20000");
		p.put("mail.smtp.writetimeout", "20000");
		if (port == 465) {
			p.put("mail.smtp.ssl.enable", "true");
		} else if (Config.flag("expo.mail.starttls", true)) {
			p.put("mail.smtp.starttls.enable", "true");
		}
		if (user != null) {
			p.put("mail.smtp.auth", "true");
			return Session.getInstance(p, new Authenticator() {
				@Override
				protected PasswordAuthentication getPasswordAuthentication() {
					return new PasswordAuthentication(user, password);
				}
			});
		}
		return Session.getInstance(p);
	}

	private static void send(Session session, EmailMessage m) throws MessagingException {
		MimeMessage mail = new MimeMessage(session);
		try {
			mail.setFrom(new InternetAddress(Config.get("expo.mail-from", "ExpoConnect B2B <no-reply@leadspotting.com>")));
		} catch (MessagingException e) {
			mail.setFrom(new InternetAddress("no-reply@leadspotting.com"));
		}
		mail.setRecipients(Message.RecipientType.TO, InternetAddress.parse(m.getToAddress()));
		mail.setSubject(m.getSubject(), "UTF-8");
		mail.setText(m.getBody(), "UTF-8");
		Transport.send(mail);
	}

	static boolean isDemoAddress(String to) {
		String t = to == null ? "" : to.toLowerCase(Locale.ROOT).trim();
		return t.isEmpty() || t.endsWith(".example") || t.endsWith(".test") || t.endsWith(".invalid") || t.endsWith(".localhost");
	}
}
