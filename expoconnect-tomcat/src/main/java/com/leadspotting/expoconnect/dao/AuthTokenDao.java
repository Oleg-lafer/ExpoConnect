package com.leadspotting.expoconnect.dao;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.leadspotting.expoconnect.db.Dao;
import com.leadspotting.expoconnect.db.Rows;
import com.leadspotting.expoconnect.model.AuthToken;
import com.leadspotting.expoconnect.model.UserAccount;

/** Table auth_token: one-time email links (password reset, email verification). */
public class AuthTokenDao extends Dao<AuthToken> {

	AuthTokenDao() {
		super(AuthToken.class, "expo_AUTH_token");
	}

	@Override
	protected String[] columns() {
		return new String[] { "token_hash", "purpose", "account_id", "expires_at", "used_at" };
	}

	@Override
	protected Object[] values(AuthToken t) {
		return new Object[] { t.getTokenHash(), t.getPurpose(), id(t.getAccount()), t.getExpiresAt(), t.getUsedAt() };
	}

	@Override
	protected AuthToken read(Rows r, Map<String, Long> refs) throws SQLException {
		AuthToken t = new AuthToken();
		t.setTokenHash(r.str("token_hash"));
		t.setPurpose(r.enumOf(AuthToken.Purpose.class, "purpose"));
		refs.put("account_id", r.lng("account_id"));
		t.setExpiresAt(r.instant("expires_at"));
		t.setUsedAt(r.instant("used_at"));
		return t;
	}

	@Override
	protected void link(List<Fresh<AuthToken>> fresh) {
		Map<Long, UserAccount> accounts = Daos.accounts.byIds(refIds(fresh, "account_id"));
		for (Fresh<AuthToken> f : fresh) {
			f.object().setAccount(accounts.get(f.ref("account_id")));
		}
	}

	public Optional<AuthToken> byTokenHash(String hash) {
		return selectFirst("where token_hash = ?", hash);
	}

	public List<AuthToken> byAccount(Long accountId) {
		return select("where account_id = ? order by id", accountId);
	}
}
