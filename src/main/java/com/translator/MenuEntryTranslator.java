package com.translator;

import net.runelite.api.MenuAction;
import net.runelite.api.MenuEntry;
import net.runelite.api.events.MenuOptionClicked;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;

import javax.inject.Inject;
import java.util.IdentityHashMap;
import java.util.Map;

/**
 * Translates right click menu entries.
 *
 * <p>Two independent things can be translated, each with its own toggle:</p>
 * <ul>
 *   <li>the option (verb): {@code Talk-to} -&gt; {@code Hablar con}</li>
 *   <li>the target (name): {@code Goblin} -&gt; {@code Duende}</li>
 * </ul>
 *
 * <p>Entries are only modified right before the menu is rendered, never when they are added.
 * Other plugins (Menu Entry Swapper is the classic example) decide what to swap and in which
 * order by reading the option and target text, so translating earlier makes their text
 * matching fail and the menu ends up in the wrong order.</p>
 *
 * <p>Names are resolved against the downloaded dictionaries by their english name, never by
 * id: the dictionaries are indexed by name.</p>
 */
class MenuEntryTranslator
{
	/**
	 * Interface groups whose menu entries are item ops even when the client does not report an
	 * item id (worn equipment).
	 */
	private static final int EQUIPMENT_GROUP = InterfaceID.Equipment.UNIVERSE >>> 16;
	private static final int EQUIPMENT_SIDE_GROUP = InterfaceID.EquipmentSide.ITEMS >>> 16;

	private final TranslatorConfig config;
	private final TranslationStore store;
	private final TranslatorAPI api;
	private final TranslationSettings settings;

	/**
	 * Cached result of {@link TranslationSettings#anyMenuTranslationEnabled()}, updated on
	 * configuration changes, so the hot path (every menu entry of every frame) is a single
	 * field read when menus are not translated at all.
	 */
	private volatile boolean enabled;

	/**
	 * Text this plugin already applied to each entry, by object identity.
	 *
	 * <p>The menu is not rebuilt on every frame, so the same {@link MenuEntry} objects are
	 * rendered again and again. Without this, a translated text would be translated a second
	 * time on the next frame and, because a few upstream entries are indexed by an already
	 * translated string, {@code Use} turned into {@code Usar} and then into {@code usar}.</p>
	 */
	private Map<MenuEntry, EntryState> states = new IdentityHashMap<>();

	private static final class EntryState
	{
		private String originalOption;
		private String translatedOption;
		private String originalTarget;
		private String translatedTarget;
	}

	@Inject
	MenuEntryTranslator(TranslatorConfig config, TranslationStore store, TranslatorAPI api,
		TranslationSettings settings)
	{
		this.config = config;
		this.store = store;
		this.api = api;
		this.settings = settings;
	}

	void setEnabled(boolean enabled)
	{
		this.enabled = enabled;
	}

	/**
	 * Forgets what was applied, eg. after a language change or a reload.
	 */
	void reset()
	{
		restoreOpenEntries();
		states.clear();
	}

	private void restoreOpenEntries()
	{
		for (Map.Entry<MenuEntry, EntryState> entry : states.entrySet())
		{
			MenuEntry menuEntry = entry.getKey();
			EntryState state = entry.getValue();
			if (state.translatedOption != null
				&& equals(menuEntry.getOption(), state.translatedOption)
				&& state.originalOption != null)
			{
				menuEntry.setOption(state.originalOption);
			}
			if (state.translatedTarget != null
				&& equals(menuEntry.getTarget(), state.translatedTarget)
				&& state.originalTarget != null)
			{
				menuEntry.setTarget(state.originalTarget);
			}
		}
	}

	// Other plugins match English options on click.
	void restoreMenuOption(MenuOptionClicked event)
	{
		if (!config.translateMenuOptions())
		{
			return;
		}

		MenuEntry entry = event.getMenuEntry();
		if (entry == null)
		{
			return;
		}

		String option = entry.getOption();
		EntryState state = states.get(entry);
		String original = state != null && state.originalOption != null
			&& equals(option, state.translatedOption)
			? state.originalOption
			: store.lookupOriginal(TranslationType.MENU_OPTION, option);
		String translatedLookup = store.lookup(TranslationType.MENU_OPTION, "Lookup");
		if (entry.getType() == MenuAction.RUNELITE_PLAYER
			&& translatedLookup != null && translatedLookup.equals(option))
		{
			original = "Lookup";
		}
		if (original != null && !original.equals(option))
		{
			entry.setOption(original);
		}
	}

	/**
	 * Translates every entry of the menu about to be rendered, at most once per field state.
	 * Fields are tracked independently so another plugin changing only the target does not
	 * cause the already translated option to be translated a second time.
	 */
	void translateMenu(MenuEntry[] entries)
	{
		if (!enabled || entries == null || entries.length == 0)
		{
			if (!states.isEmpty())
			{
				restoreOpenEntries();
				states.clear();
			}
			return;
		}

		Map<MenuEntry, EntryState> previous = states;
		Map<MenuEntry, EntryState> current = new IdentityHashMap<>(entries.length);

		for (MenuEntry entry : entries)
		{
			if (entry == null)
			{
				continue;
			}

			EntryState state = previous.get(entry);
			if (state == null)
			{
				state = new EntryState();
				state.originalOption = entry.getOption();
				state.originalTarget = entry.getTarget();
			}
			else
			{
				String option = entry.getOption();
				if (state.translatedOption != null
					&& !equals(option, state.translatedOption)
					&& !equals(option, state.originalOption))
				{
					state.originalOption = option;
					state.translatedOption = null;
				}
				String target = entry.getTarget();
				if (state.translatedTarget != null
					&& !equals(target, state.translatedTarget)
					&& !equals(target, state.originalTarget))
				{
					state.originalTarget = target;
					state.translatedTarget = null;
				}
			}

			translateOption(entry, state);
			translateTarget(entry, state);
			current.put(entry, state);
		}

		// replacing the map also drops entries that are no longer in the menu
		states = current;
	}

	private static boolean equals(String a, String b)
	{
		return a == null ? b == null : a.equals(b);
	}

	void collect(MenuEntry entry)
	{
		if (entry == null || !config.enableTextCapture()
			|| !store.isLoaded(TranslationType.MENU_OPTION))
		{
			return;
		}

		String option = entry.getOption();
		if (option != null && !option.isEmpty())
		{
			api.collect(TranslationType.MENU_OPTION, option);
		}
	}

	private void translateOption(MenuEntry entry, EntryState state)
	{
		if (!config.translateMenuOptions())
		{
			if (state.translatedOption != null
				&& equals(entry.getOption(), state.translatedOption)
				&& state.originalOption != null)
			{
				entry.setOption(state.originalOption);
			}
			state.translatedOption = null;
			return;
		}

		String option = entry.getOption();
		if (option == null || option.isEmpty())
		{
			state.translatedOption = option;
			return;
		}
		if (state.translatedOption != null && equals(option, state.translatedOption))
		{
			return;
		}
		if (state.originalOption == null || !equals(option, state.originalOption))
		{
			state.originalOption = option;
		}

		String translated = store.lookup(TranslationType.MENU_OPTION, option);
		if (translated == null || translated.equals(option))
		{
			state.translatedOption = option;
			return;
		}

		entry.setOption(translated);
		state.translatedOption = translated;
	}

	private void translateTarget(MenuEntry entry, EntryState state)
	{
		TranslationType type = typeFor(entry);
		if (type == null || !isEnabled(type))
		{
			if (state.translatedTarget != null
				&& equals(entry.getTarget(), state.translatedTarget)
				&& state.originalTarget != null)
			{
				entry.setTarget(state.originalTarget);
			}
			state.translatedTarget = null;
			return;
		}

		String rawTarget = entry.getTarget();
		if (rawTarget == null || rawTarget.isEmpty())
		{
			state.translatedTarget = rawTarget;
			return;
		}
		if (state.translatedTarget != null && equals(rawTarget, state.translatedTarget))
		{
			return;
		}
		if (state.originalTarget == null || !equals(rawTarget, state.originalTarget))
		{
			state.originalTarget = rawTarget;
		}

		MenuTarget target = MenuTarget.parse(rawTarget);
		if (target == null)
		{
			state.translatedTarget = rawTarget;
			return;
		}

		// always try the full name first: "Clue scroll (easy)" is a name, not a suffix
		String translated = lookup(type, target.getName());
		if (translated == null || translated.equals(target.getName()))
		{
			// fall back only to a trailing stack/level amount, not any parenthesized name
			String core = target.getCoreName();
			if (core == null)
			{
				state.translatedTarget = rawTarget;
				return;
			}
			translated = lookup(type, core);
			if (translated == null || translated.equals(core))
			{
				state.translatedTarget = rawTarget;
				return;
			}
			translated = translated + target.getCoreSuffix();
		}

		if (translated.equals(rawTarget))
		{
			state.translatedTarget = rawTarget;
			return;
		}
		entry.setTarget(target.withName(translated));
		state.translatedTarget = entry.getTarget();
	}

	/**
	 * Resolves a name, falling back to the sibling dictionary: a few item ops are reported as
	 * object ops and vice versa.
	 */
	private String lookup(TranslationType type, String name)
	{
		String translated = store.lookup(type, name);
		if (translated != null)
		{
			return translated;
		}

		TranslationType alternative = type == TranslationType.ITEM ? TranslationType.OBJECT
			: type == TranslationType.OBJECT ? TranslationType.ITEM
			: null;

		return alternative == null || !isEnabled(alternative) ? null : store.lookup(alternative, name);
	}

	/**
	 * Classifies an entry to know which dictionary to use. Returns {@code null} for entries
	 * that do not have a translatable target (players, widgets, RuneLite's own entries...).
	 */
	private static TranslationType typeFor(MenuEntry entry)
	{
		if (entry.getNpc() != null)
		{
			return TranslationType.NPC;
		}

		// player names must never be translated
		if (entry.getPlayer() != null)
		{
			return null;
		}

		if (entry.getItemId() > 0)
		{
			return TranslationType.ITEM;
		}

		MenuAction action = entry.getType();
		if (isGroundItemAction(action))
		{
			return TranslationType.ITEM;
		}

		Widget widget = entry.getWidget();
		if (widget != null)
		{
			// worn equipment: item ops on a widget, often without an item id
			return isEquipmentWidget(widget.getId()) ? TranslationType.ITEM : null;
		}

		if (isIgnoredAction(action))
		{
			return null;
		}

		return entry.getIdentifier() > 0 ? TranslationType.OBJECT : null;
	}

	private static boolean isEquipmentWidget(int widgetId)
	{
		int group = widgetId >>> 16;
		return group == EQUIPMENT_GROUP || group == EQUIPMENT_SIDE_GROUP;
	}

	private static boolean isGroundItemAction(MenuAction action)
	{
		if (action == null)
		{
			return false;
		}

		switch (action)
		{
			case GROUND_ITEM_FIRST_OPTION:
			case GROUND_ITEM_SECOND_OPTION:
			case GROUND_ITEM_THIRD_OPTION:
			case GROUND_ITEM_FOURTH_OPTION:
			case GROUND_ITEM_FIFTH_OPTION:
			case ITEM_USE_ON_GROUND_ITEM:
			case WIDGET_TARGET_ON_GROUND_ITEM:
			case EXAMINE_ITEM_GROUND:
				return true;
			default:
				return false;
		}
	}

	/**
	 * Actions whose identifier is not a game object id.
	 */
	private static boolean isIgnoredAction(MenuAction action)
	{
		if (action == null)
		{
			return true;
		}

		switch (action)
		{
			case WALK:
			case CC_OP:
			case CC_OP_LOW_PRIORITY:
			case RUNELITE:
			case RUNELITE_HIGH_PRIORITY:
			case RUNELITE_LOW_PRIORITY:
			case RUNELITE_WIDGET:
			case RUNELITE_OVERLAY:
			case RUNELITE_OVERLAY_CONFIG:
			case RUNELITE_PLAYER:
			case RUNELITE_INFOBOX:
				return true;
			default:
				return false;
		}
	}

	private boolean isEnabled(TranslationType type)
	{
		return type == TranslationType.NPC || type == TranslationType.ITEM || type == TranslationType.OBJECT
			? settings.isEnabled(type)
			: false;
	}
}
