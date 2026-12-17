package com.translator;

import org.junit.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;

public class ConfigMigrationTest
{
	@Test
	public void mapsLegacyToggleNamesToCurrentKeys()
	{
		Map<String, String> mappings = new HashMap<>();
		for (ConfigMigration.Migration migration : ConfigMigration.MIGRATIONS)
		{
			mappings.put(migration.key(), migration.legacyKey());
		}

		assertEquals("translateWidgets", mappings.get("translateDialogues"));
		assertEquals("translateWidgetsOptions", mappings.get("translateDialogueOptions"));
		assertEquals("translateMenuEntries", mappings.get("translateMenuOptions"));
		assertEquals("translateQuestGuide", mappings.get("translateQuestGuide"));
	}
}
