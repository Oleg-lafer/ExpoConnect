package com.leadspotting.expoconnect.db;

import java.sql.SQLException;
import java.util.HashSet;
import java.util.Set;

import javax.sql.DataSource;

import org.flywaydb.core.Flyway;

/** Keeps ExpoConnect's migration history separate inside a shared MySQL database. */
public final class MySqlSchema {
	public static final String COMPANY_SCHEMA = "leadspot_main";
	public static final String HISTORY_TABLE = "expo_ACTIVITY_schema_history";

	private MySqlSchema() {
	}

	public static void prepare(DataSource source, boolean migrate, String requiredSchema) {
		String schema;
		Set<String> objects = new HashSet<>();
		try (var connection = source.getConnection()) {
			try (var statement = connection.createStatement();
					var settings = statement.executeQuery("select database(), @@lower_case_table_names")) {
				settings.next();
				schema = settings.getString(1);
				if (requiredSchema != null && !requiredSchema.equals(schema)) {
					throw new IllegalStateException("ExpoConnect requires the " + requiredSchema + " company schema");
				}
				if (schema == null || settings.getInt(2) != 0) {
					throw new IllegalStateException("Select a MySQL database with lower_case_table_names=0");
				}
			}
			try (var statement = connection.prepareStatement("""
					select table_name from information_schema.tables
					where table_schema = ? and left(lower(table_name), 5) = 'expo_'
					""")) {
				statement.setString(1, schema);
				try (var tables = statement.executeQuery()) {
					while (tables.next()) {
						objects.add(tables.getString(1));
					}
				}
			}
		} catch (SQLException e) {
			throw new DbException("Could not check ExpoConnect's MySQL schema", e);
		}

		boolean installed = objects.contains(HISTORY_TABLE);
		if (!installed && (!migrate || !objects.isEmpty())) {
			throw new IllegalStateException(migrate ? "ExpoConnect table names already exist without its migration history"
					: "ExpoConnect's MySQL schema has not been installed");
		}

		Flyway flyway = Flyway.configure(MySqlSchema.class.getClassLoader())
				.dataSource(source).defaultSchema(schema).schemas(schema).createSchemas(false)
				.locations("classpath:db/mysql").table(HISTORY_TABLE).cleanDisabled(true)
				.baselineOnMigrate(!installed).baselineVersion("0").load();
		if (migrate) {
			flyway.migrate();
		} else {
			flyway.validate();
			if (flyway.info().pending().length > 0) {
				throw new IllegalStateException("Apply ExpoConnect's pending MySQL migrations before starting");
			}
		}
	}
}
