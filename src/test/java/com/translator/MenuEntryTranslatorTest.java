package com.translator;

import net.runelite.api.Client;
import net.runelite.api.Menu;
import net.runelite.api.MenuEntry;
import net.runelite.api.events.BeforeMenuRender;
import net.runelite.api.events.MenuOpened;
import net.runelite.api.events.MenuOptionClicked;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.util.Filepath;
import org.junit.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;

public class MenuEntryTranslatorTest
{
	@Test
	public void changingOnlyTheTargetDoesNotRetranslateTheOption()
	{
		Map<String, String> entries = new LinkedHashMap<>();
		entries.put("Use", "Usar");
		entries.put("Usar", "usar");
		MenuEntryTranslator translator = translator(entries);
		MenuEntry entry = entry("Use", "Goblin");
		MenuEntry[] menu = {entry};

		translator.translateMenu(menu);
		assertEquals("Usar", entry.getOption());

		entry.setTarget("Otro");
		translator.translateMenu(menu);
		assertEquals("Usar", entry.getOption());
	}

	@Test
	public void resetRestoresARegisteredMenuOption()
	{
		Map<String, String> entries = new LinkedHashMap<>();
		entries.put("re:^Buy (\\d+)$", "Comprar $1");
		MenuEntryTranslator translator = translator(entries);
		MenuEntry entry = entry("Buy 10", "Arrow");
		MenuEntry[] menu = {entry};

		translator.translateMenu(menu);
		assertEquals("Comprar 10", entry.getOption());

		translator.reset();
		assertEquals("Buy 10", entry.getOption());
	}

	@Test
	public void translatesOnlyWhenTheMenuOpensAfterOtherPlugins() throws Exception
	{
		Map<String, String> entries = new LinkedHashMap<>();
		entries.put("re:^Buy (\\d+)$", "Comprar $1");
		MenuEntry entry = entry("Buy 10", "Arrow");
		Menu menu = stub(Menu.class, "getMenuEntries", new MenuEntry[]{entry});
		TranslatorPlugin plugin = new TranslatorPlugin();
		inject(plugin, "client", stub(Client.class, "getMenu", menu));
		inject(plugin, "menuTranslator", translator(entries));

		EventBus bus = new EventBus(e ->
		{
			throw new AssertionError(e);
		});
		String[] seenByOtherPlugin = new String[1];
		bus.register(plugin);
		bus.register(MenuOpened.class, e -> seenByOtherPlugin[0] = entry.getOption(), -100f);

		MenuOpened opened = new MenuOpened();
		opened.setMenuEntries(new MenuEntry[0]); // snapshot taken before the entry was added
		bus.post(opened);
		assertEquals("Buy 10", seenByOtherPlugin[0]);
		assertEquals("Comprar 10", entry.getOption());

		bus.post(new MenuOptionClicked(entry));
		assertEquals("Buy 10", entry.getOption());

		// Text changed after the menu was sized must not be translated.
		bus.post(new BeforeMenuRender());
		assertEquals("Buy 10", entry.getOption());
	}

	private static <T> T stub(Class<T> type, String method, Object result)
	{
		return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
			(proxy, m, args) -> m.getName().equals(method) ? result : null));
	}

	private static void inject(Object target, String name, Object value) throws Exception
	{
		Field field = target.getClass().getDeclaredField(name);
		field.setAccessible(true);
		field.set(target, value);
	}

	private static MenuEntryTranslator translator(Map<String, String> entries)
	{
		TranslatorConfig config = config();
		TranslatorAPI api = new FakeApi(entries);
		TranslationStore store = new TranslationStore(api, config);
		try
		{
			store.load(TranslationType.MENU_OPTION);
		}
		catch (Exception e)
		{
			throw new AssertionError(e);
		}
		MenuEntryTranslator translator = new MenuEntryTranslator(
			config, store, api, new TranslationSettings(config));
		translator.setEnabled(true);
		return translator;
	}

	private static TranslatorConfig config()
	{
		return (TranslatorConfig) Proxy.newProxyInstance(
			TranslatorConfig.class.getClassLoader(),
			new Class<?>[]{TranslatorConfig.class},
			(proxy, method, args) ->
			{
				switch (method.getName())
				{
					case "useOnlineMenuTranslations":
					case "translateMenuOptions":
						return true;
					case "useLocalCorrections":
					case "enableTextCapture":
						return false;
					case "selectLanguage":
						return TranslatorConfig.Language.spanish;
					default:
						Class<?> type = method.getReturnType();
						if (type == boolean.class) return false;
						if (type == int.class) return 0;
						return null;
				}
			});
	}

	private static MenuEntry entry(String initialOption, String initialTarget)
	{
		String[] option = {initialOption};
		String[] target = {initialTarget};
		return (MenuEntry) Proxy.newProxyInstance(
			MenuEntry.class.getClassLoader(),
			new Class<?>[]{MenuEntry.class},
			(proxy, method, args) ->
			{
				switch (method.getName())
				{
					case "getOption":
						return option[0];
					case "setOption":
						option[0] = (String) args[0];
						return proxy;
					case "getTarget":
						return target[0];
					case "setTarget":
						target[0] = (String) args[0];
						return proxy;
					case "getType":
					case "getNpc":
					case "getPlayer":
					case "getWidget":
						return null;
					case "getItemId":
					case "getIdentifier":
						return 0;
					default:
						Class<?> type = method.getReturnType();
						if (type == boolean.class) return false;
						if (type == int.class) return 0;
						return null;
				}
			});
	}

	private static final class FakeApi extends TranslatorAPI
	{
		private final Map<String, String> entries;

		private FakeApi(Map<String, String> entries)
		{
			this.entries = entries;
		}

		@Override
		Map<String, String> downloadCurated(TranslationType type,
			TranslatorConfig.Language lang, Filepath cache)
		{
			return new LinkedHashMap<>(entries);
		}
	}
}

