package com.leadspotting.expoconnect.dao;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.leadspotting.expoconnect.db.Dao;
import com.leadspotting.expoconnect.db.Db;
import com.leadspotting.expoconnect.db.Rows;
import com.leadspotting.expoconnect.model.Category;
import com.leadspotting.expoconnect.model.OrgType;
import com.leadspotting.expoconnect.model.Organization;
import com.leadspotting.expoconnect.service.MatchIndex;

/** Table organization (companies), with their sectors in organization_category. */
public class OrganizationDao extends Dao<Organization> {

	OrganizationDao() {
		super(Organization.class, "expo_DIRECTORY_organization");
	}

	public record Logo(byte[] bytes, String contentType) {
	}

	@Override
	protected String[] columns() {
		return new String[] { "name", "country", "city", "website", "description", "type", "employee_range", "booth", "target_markets",
				"linkedin_url", "color", "founded_year", "logo_version", "products", "mapx", "mapy" };
	}

	@Override
	protected Object[] values(Organization o) {
		return new Object[] { o.getName(), o.getCountry(), o.getCity(), o.getWebsite(), o.getDescription(), o.getType(), o.getEmployeeRange(),
				o.getBooth(), o.getTargetMarkets(), o.getLinkedinUrl(), o.getColor(), o.getFoundedYear(), o.getLogoVersion(), o.getProducts(),
				o.getMapX(), o.getMapY() };
	}

	@Override
	protected List<Organization> select(String tail, Object... params) {
		return query("select id, " + String.join(", ", columns()) + " from expo_DIRECTORY_organization " + tail, params);
	}

	@Override
	protected Organization read(Rows r, Map<String, Long> refs) throws SQLException {
		Organization o = new Organization();
		o.setName(r.str("name"));
		o.setCountry(r.str("country"));
		o.setCity(r.str("city"));
		o.setWebsite(r.str("website"));
		o.setDescription(r.str("description"));
		o.setType(r.enumOf(OrgType.class, "type"));
		o.setEmployeeRange(r.str("employee_range"));
		o.setBooth(r.str("booth"));
		o.setTargetMarkets(r.str("target_markets"));
		o.setLinkedinUrl(r.str("linkedin_url"));
		o.setColor(r.str("color"));
		o.setFoundedYear(r.integer("founded_year"));
		o.setLogoVersion(r.lng("logo_version"));
		o.setProducts(r.str("products"));
		o.setMapX(r.dbl("mapx"));
		o.setMapY(r.dbl("mapy"));
		return o;
	}

	/** The sectors of all these companies in one query. */
	@Override
	protected void link(List<Fresh<Organization>> fresh) {
		Map<Long, List<Long>> catIds = new HashMap<>();
		List<Long> all = new ArrayList<>();
		Db.list("select organization_id, categories_id from expo_DISCOVERY_organization_category where organization_id in (?) order by categories_id", r -> {
			catIds.computeIfAbsent(r.lng("organization_id"), k -> new ArrayList<>()).add(r.lng("categories_id"));
			all.add(r.lng("categories_id"));
			return null;
		}, ids(fresh));
		Map<Long, Category> cats = Daos.categories.byIds(all);
		for (Fresh<Organization> f : fresh) {
			for (Long id : catIds.getOrDefault(f.object().getId(), List.of())) {
				Category c = cats.get(id);
				if (c != null) {
					f.object().getCategories().add(c);
				}
			}
		}
	}

	public List<Organization> byNameIgnoreCase(String name) {
		return select("where lower(name) = lower(?) order by id", name);
	}

	public Optional<Logo> logo(Long organizationId) {
		return Db.first("select logo_bytes, logo_content_type from expo_DIRECTORY_organization where id = ? and logo_bytes is not null",
				r -> new Logo(r.bytes("logo_bytes"), r.str("logo_content_type")), organizationId);
	}

	public long saveLogo(Long organizationId, byte[] bytes, String contentType, long now) {
		return Db.tx(() -> {
			Db.update("update expo_DIRECTORY_organization set logo_bytes = ?, logo_content_type = ?,"
					+ " logo_version = greatest(?, coalesce(logo_version + 1, ?)) where id = ?", bytes, contentType, now, now, organizationId);
			long version = Db.first("select logo_version from expo_DIRECTORY_organization where id = ?", r -> r.lng(1), organizationId).orElseThrow();
			MatchIndex.organizationChanged(organizationId);
			return version;
		});
	}

	public void removeLogo(Long organizationId) {
		Db.update("update expo_DIRECTORY_organization set logo_bytes = null, logo_content_type = null, logo_version = null where id = ?", organizationId);
		MatchIndex.organizationChanged(organizationId);
	}

	/** Inserts the company and its sectors. */
	@Override
	public Organization insert(Organization o) {
		super.insert(o);
		saveCategories(o);
		return o;
	}

	@Override
	public Organization update(Organization o) {
		super.update(o);
		MatchIndex.organizationChanged(o.getId());
		return o;
	}

	/** Replaces the company's sectors with {@code o.getCategories()}. */
	public void saveCategories(Organization o) {
		Db.update("delete from expo_DISCOVERY_organization_category where organization_id = ?", o.getId());
		for (Category c : o.getCategories()) {
			Db.update("insert into expo_DISCOVERY_organization_category (organization_id, categories_id) values (?, ?)", o.getId(), c.getId());
		}
		MatchIndex.organizationChanged(o.getId());
	}

	@Override
	public void delete(Organization o) {
		Db.update("delete from expo_DISCOVERY_organization_category where organization_id = ?", o.getId());
		super.delete(o);
		MatchIndex.organizationChanged(o.getId());
	}
}
