package com.translator;

import net.runelite.client.config.ConfigManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.inject.Inject;
import javax.inject.Singleton;

/**
 * Copies the settings that the original Translator plugin stored under {@code translator.*}
 * into the group used by this plugin. The migration runs once and only replaces values that
 * are still at their default, so a user who already configured the new group keeps it.
 */
@Singleton
class ConfigMigration
{
	private static final Logger log = LoggerFactory.getLogger(ConfigMigration.class);

	static final String LEGACY_GROUP = "translator";
	static final String CONFIG_GROUP = "translator-enhanced";
	static final String MARKER = "migratedFromTranslatorConfig";

	// legacy key -> current key. The original plugin used very different names for the
	// dialogue/menu toggles; keep the mapping explicit so upgrades do not silently reset
	// the user's choices.
	static final Migration[] MIGRATIONS =
	{
		new Migration("SelectLanguage", "SelectLanguage", "spanish"),
		new Migration("enableOSRSTextCollection", "enableOSRSTextCollection", "false"),
		new Migration("translateWidgets", "translateDialogues", "true"),
		new Migration("translateWidgetsOptions", "translateDialogueOptions", "false"),
		new Migration("translateMenuEntries", "translateMenuOptions", "true"),
		new Migration("translateQuestGuide", "translateQuestGuide", "true"),
	};

	private final ConfigManager configManager;

	@Inject
	ConfigMigration(ConfigManager configManager)
	{
		this.configManager = configManager;
	}

	void migrate()
	{
		if ("true".equals(configManager.getConfiguration(CONFIG_GROUP, MARKER)))
		{
			return;
		}

		int migrated = 0;

		for (Migration migration : MIGRATIONS)
		{
			String legacy = configManager.getConfiguration(LEGACY_GROUP, migration.legacyKey);
			if (legacy == null)
			{
				continue;
			}

			String current = configManager.getConfiguration(CONFIG_GROUP, migration.key);
			if (current != null && !current.equalsIgnoreCase(migration.defaultValue))
			{
				continue;
			}

			configManager.setConfiguration(CONFIG_GROUP, migration.key, legacy);
			migrated++;
		}

		configManager.setConfiguration(CONFIG_GROUP, MARKER, "true");
		if (migrated > 0)
		{
			log.debug("migrated {} settings from the legacy translator config", migrated);
		}
	}

	static final class Migration
	{
		private final String legacyKey;
		private final String key;
		private final String defaultValue;

		private Migration(String legacyKey, String key, String defaultValue)
		{
			this.legacyKey = legacyKey;
			this.key = key;
			this.defaultValue = defaultValue;
		}

		String legacyKey()
		{
			return legacyKey;
		}

		String key()
		{
			return key;
		}
	}
}
