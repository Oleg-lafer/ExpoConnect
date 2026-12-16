package com.leadspotting.expoconnect.dao;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.leadspotting.expoconnect.db.Dao;
import com.leadspotting.expoconnect.db.Db;
import com.leadspotting.expoconnect.db.Rows;
import com.leadspotting.expoconnect.model.UserAccount;
import com.leadspotting.expoconnect.security.Crypto;

/** Table user_account. The two-step sign-in secret is stored encrypted. */
public class AccountDao extends Dao<UserAccount> {

	AccountDao() {
		super(UserAccount.class, "expo_AUTH_user_account");
	}

	@Override
	protected String[] columns() {
		return new String[] { "email", "password_hash", "google_subject", "display_name", "picture_url", "super_admin", "email_verified",
				"last_participant_id", "created_at", "last_login_at", "totp_secret", "totp_enabled", "recovery_codes", "terms_accepted_at",
				"marketing_opt_in" };
	}

	@Override
	protected Object[] values(UserAccount a) {
		return new Object[] { a.getEmail(), a.getPasswordHash(), a.getGoogleSubject(), a.getDisplayName(), a.getPictureUrl(), a.getSuperAdminValue(),
				a.getEmailVerifiedValue(), a.getLastParticipantId(), a.getCreatedAt(), a.getLastLoginAt(), a.getTotpSecret(), a.getTotpEnabledValue(),
				a.getRecoveryCodes(), a.getTermsAcceptedAt(), a.getMarketingOptInValue() };
	}

	@Override
	protected Set<String> encrypted() {
		return Set.of("totp_secret");
	}

	@Override
	protected UserAccount read(Rows r, Map<String, Long> refs) throws SQLException {
		UserAccount a = new UserAccount();
		a.setEmail(r.str("email"));
		a.setPasswordHash(r.str("password_hash"));
		a.setGoogleSubject(r.str("google_subject"));
		a.setDisplayName(r.str("display_name"));
		a.setPictureUrl(r.str("picture_url"));
		a.setSuperAdmin(r.bool("super_admin"));
		a.setEmailVerified(r.bool("email_verified"));
		a.setLastParticipantId(r.lng("last_participant_id"));
		a.setCreatedAt(r.instant("created_at"));
		a.setLastLoginAt(r.instant("last_login_at"));
		a.setTotpSecret(Crypto.decrypt(r.str("totp_secret")));
		a.setTotpEnabled(r.bool("totp_enabled"));
		a.setRecoveryCodes(r.str("recovery_codes"));
		a.setTermsAcceptedAt(r.instant("terms_accepted_at"));
		a.setMarketingOptIn(r.bool("marketing_opt_in"));
		return a;
	}

	public Optional<UserAccount> byEmail(String email) {
		return selectFirst("where email = ?", email);
	}

	public record DirectoryEntry(long accountId, String displayName, String email) {
	}

	/** Load only the fields needed by the member picker. */
	public List<DirectoryEntry> availableForEvent(long eventId, String query, String namePattern, int limit, long offset) {
		return Db.list("""
				select a.id, a.display_name, a.email
				from expo_AUTH_user_account a
				where (? = '' or lower(a.display_name) like ? escape '!' or a.email = ?)
				  and not exists (
					  select 1 from expo_DIRECTORY_participant p
					  where p.event_id = ? and (p.account_id = a.id or lower(p.email) = lower(a.email))
				  )
				order by lower(coalesce(nullif(trim(a.display_name), ''), a.email)), a.id
				limit ? offset ?
				""", r -> new DirectoryEntry(r.lng("id"), r.str("display_name"), r.str("email")),
				query, namePattern, query, eventId, limit, offset);
	}

	/** Membership changes take the account lock before locking the event. */
	public Optional<UserAccount> lock(Long id) {
		return Db.first("select id from expo_AUTH_user_account where id = ? for update", r -> r.lng(1), id).flatMap(this::get);
	}

	public Optional<UserAccount> byGoogleSubject(String subject) {
		return selectFirst("where google_subject = ?", subject);
	}
}
