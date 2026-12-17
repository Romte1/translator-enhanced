package com.translator;

import net.runelite.client.util.Filepath;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.inject.Inject;
import javax.inject.Singleton;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Holds the loaded dictionaries and resolves {@code english -> translation}.
 *
 * <p>Dictionaries are downloaded lazily (only the ones the user enabled) and stored as
 * immutable maps, so the client thread can read them while a background thread reloads them.
 * A reload never mutates a map that is being read; it swaps the whole reference instead.</p>
 *
 * <p>Corrections are applied on top of the downloaded data in this order:</p>
 * <ol>
 *   <li>dictionaries from {@code github.com/iolave/osrs-translations} or the curated
 *       translation repository</li>
 *   <li>corrections bundled with the plugin ({@code /translations/overrides/<lang>.txt})</li>
 *   <li>the user's own corrections ({@code ~/.runelite/plugin-data/translator-enhanced/overrides/<lang>.txt})</li>
 * </ol>
 */
@Singleton
class TranslationStore
{
	private static final Logger log = LoggerFactory.getLogger(TranslationStore.class);

	private static final String BUNDLED_OVERRIDES = "/translations/overrides/%s.txt";
	private static final String BUNDLED_INTERFACE = "/translations/interface/%s.txt";
	private static final String BUNDLED_MENU_OPTION = "/translations/menu_entry_option_fallback/%s.txt";
	private static final String PATTERN_PREFIX = "re:";

	/**
	 * Start of the requirement annotation in a diary task, eg.
	 * {@code Catch a Mackerel at Catherby.<col=ffffff>(<col=800000>16 Fishing...}.
	 */
	private static final String ANNOTATION_PREFIX = "<col=ffffff>(";

	private static final Pattern TAG = Pattern.compile("<[^>]*>");
	private static final Pattern WHITESPACE = Pattern.compile("\\s+");
	private static final Pattern LEGACY_ESCAPED_TAG = Pattern.compile(
		"\\\\u003c(/?(?:col|br|str|img|lt|gt))([^\\\\]*?)\\\\u003e",
		Pattern.CASE_INSENSITIVE);

	private final TranslatorAPI api;
	private final TranslatorConfig config;

	private Filepath directory;

	private final Map<TranslationType, LoadedDictionary> loaded = new ConcurrentHashMap<>();
	private final Object stateLock = new Object();

	/**
	 * Immutable snapshot of one loaded dictionary and all its derived indexes. Replacing the
	 * snapshot atomically avoids readers seeing a new dictionary with old or empty indexes.
	 */
	private static final class LoadedDictionary
	{
		private final Map<String, String> dictionary;
		private final List<PatternTranslation> patterns;
		private final Map<String, String> reverse;
		private final Map<String, String> signatures;
		private final Map<String, String> annotated;
		private final Map<String, String> annotatedSignatures;
		private final Map<String, String> diaryFragments;
		private final Map<String, String> diaryFragmentOriginals;

		private LoadedDictionary(Map<String, String> dictionary, List<PatternTranslation> patterns)
		{
			this.dictionary = Collections.unmodifiableMap(new LinkedHashMap<>(dictionary));
			this.patterns = Collections.unmodifiableList(new ArrayList<>(patterns));
			this.reverse = Collections.unmodifiableMap(buildReverse(this.dictionary));
			this.signatures = Collections.unmodifiableMap(buildSignatures(this.dictionary));
			this.annotated = Collections.unmodifiableMap(buildAnnotated(this.dictionary));
			this.annotatedSignatures = Collections.unmodifiableMap(buildAnnotatedSignatures(this.dictionary));
			this.diaryFragments = Collections.unmodifiableMap(buildDiaryFragments(this.dictionary));
			this.diaryFragmentOriginals = Collections.unmodifiableMap(buildReverse(this.diaryFragments));
		}
	}

	/**
	 * Language the loaded dictionaries belong to. Bumped on every language change so a slow
	 * download of the previous language can not overwrite the new one.
	 */
	private volatile TranslatorConfig.Language language;

	/**
	 * Incremented whenever the dictionaries are invalidated, so a download that finishes
	 * after a language change or a reload is discarded instead of published.
	 */
	private final AtomicInteger generation = new AtomicInteger();

	@Inject
	TranslationStore(TranslatorAPI api, TranslatorConfig config)
	{
		this.api = api;
		this.config = config;
	}

	void setLanguage(TranslatorConfig.Language language)
	{
		synchronized (stateLock)
		{
			this.language = language;
			generation.incrementAndGet();
			loaded.clear();
		}
	}

	void setDirectory(Filepath directory)
	{
		this.directory = directory;
	}

	boolean isLoaded(TranslationType type)
	{
		return loaded.containsKey(type);
	}

	/**
	 * Forgets every dictionary so the next {@link #load(TranslationType)} downloads them again.
	 */
	void clear()
	{
		synchronized (stateLock)
		{
			generation.incrementAndGet();
			loaded.clear();
		}
	}

	/**
	 * Downloads one dictionary, applies the corrections and publishes it.
	 *
	 * @throws IOException when the download fails
	 */
	void load(TranslationType type) throws IOException
	{
		TranslatorConfig.Language language;
		int generation;
		synchronized (stateLock)
		{
			language = this.language;
			generation = this.generation.get();
		}

		Map<String, String> merged = new LinkedHashMap<>();
		Filepath cache = cachePath(type, language);

		if (type.isCurated())
		{
			boolean online = type == TranslationType.MENU_OPTION
				? config.useOnlineMenuTranslations()
				: type == TranslationType.DIALOGUE
					? config.useOnlineDialogueTranslations()
					: config.useOnlineInterfaceTranslations();

			if (type == TranslationType.DIALOGUE && online)
			{
				try
				{
					merged.putAll(api.download(type, language));
				}
				catch (IOException e)
				{
					log.debug("failed to download legacy dialogue translations", e);
				}
			}

			if (type.isBundled())
			{
				String resource = type == TranslationType.MENU_OPTION
					? BUNDLED_MENU_OPTION
					: BUNDLED_INTERFACE;
				readOverrides(
					merged,
					TranslationStore.class.getResourceAsStream(String.format(resource, language)),
					"bundled " + type.fileName() + " " + language);
			}

			if (online)
			{
				try
				{
					merged.putAll(api.downloadCurated(type, language, cache));
				}
				catch (IOException e)
				{
					log.debug("failed to download {} translations, using the cached copy",
						type.fileName(), e);
					readCache(cache, merged);
				}
			}
			else
			{
				readCache(cache, merged);
			}
		}
		else
		{
			try
			{
				merged = new LinkedHashMap<>(api.download(type, language));
				writeCache(cache, merged);
			}
			catch (IOException e)
			{
				readCache(cache, merged);
				if (merged.isEmpty())
				{
					throw e;
				}
			}
		}

		int overrides = applyOverrides(merged, language);
		addTrimmedAliases(merged);
		addColourCloseAliases(merged);
		if (merged.isEmpty())
		{
			throw new IOException("no translations available for " + language + "/" + type.fileName());
		}
		Map<String, String> cacheEntries = type == TranslationType.DIALOGUE
			? new LinkedHashMap<>(merged)
			: null;
		List<PatternTranslation> compiled = extractPatterns(merged, type);
		LoadedDictionary state = new LoadedDictionary(merged, compiled);

		synchronized (stateLock)
		{
			if (language != this.language || generation != this.generation.get())
			{
				log.debug("discarding {} translations for {}: the language changed while loading",
					merged.size(), type.fileName());
				return;
			}

			if (type == TranslationType.DIALOGUE)
			{
				writeCache(cache, cacheEntries);
			}
			loaded.put(type, state);
		}

		log.info("loaded {} translations for {}/{} ({} corrections applied, {} patterns)",
			merged.size(), language, type.fileName(), overrides, compiled.size());
	}

	/**
	 * Resolves a text.
	 *
	 * @param type dictionary to use
	 * @param text english text, as it appears in game
	 * @return the translation, or {@code null} when the dictionary has no entry for it
	 */
	String lookup(TranslationType type, String text)
	{
		if (text == null || text.isEmpty())
		{
			return null;
		}

		LoadedDictionary state = loaded.get(type);
		if (state == null)
		{
			return null;
		}

		Map<String, String> dictionary = state.dictionary;
		String translated = dictionary.get(text);
		if (translated == null)
		{
			// some downloads contain names with leading/trailing spaces
			String trimmed = text.trim();
			if (!trimmed.equals(text))
			{
				translated = dictionary.get(trimmed);
			}
		}

		if (translated != null)
		{
			return translated;
		}

		Map<String, String> index = state.signatures;
		translated = index.get(signature(text));
		if (translated != null)
		{
			return translated;
		}

		return applyPatterns(state.patterns, text);
	}

	/**
	 * Applies the {@code re:} entries, in file order. A text can match several patterns, eg. a
	 * single widget with several level requirements.
	 *
	 * @return the translated text, or {@code null} when nothing matched
	 */
	static String applyPatterns(List<PatternTranslation> patterns, String text)
	{
		if (patterns == null || patterns.isEmpty() || text == null)
		{
			return null;
		}

		String result = text;
		boolean changed = false;

		for (PatternTranslation pattern : patterns)
		{
			String applied = pattern.apply(result);
			if (applied != null)
			{
				result = applied;
				changed = true;
			}
		}

		return changed && !result.equals(text) ? result : null;
	}

	/**
	 * Removes the {@code re:} entries from a dictionary and compiles them.
	 */
	private static List<PatternTranslation> extractPatterns(Map<String, String> dictionary, TranslationType type)
	{
		List<PatternTranslation> compiled = new ArrayList<>();

		Iterator<Map.Entry<String, String>> iterator = dictionary.entrySet().iterator();
		while (iterator.hasNext())
		{
			Map.Entry<String, String> entry = iterator.next();
			if (!entry.getKey().startsWith(PATTERN_PREFIX))
			{
				continue;
			}

			iterator.remove();

			try
			{
				compiled.add(new PatternTranslation(
					entry.getKey().substring(PATTERN_PREFIX.length()),
					entry.getValue()));
			}
			catch (PatternSyntaxException e)
			{
				log.warn("invalid {} pattern in {}: {}", PATTERN_PREFIX, type.fileName(), entry.getKey(), e);
			}
		}

		return compiled;
	}

	/**
	 * A regex translation. The replacement can use {@code $1}, {@code $2}... to keep the
	 * dynamic parts (numbers, levels) of the original text.
	 */
	static final class PatternTranslation
	{
		private final Pattern pattern;
		private final String replacement;

		PatternTranslation(String regex, String replacement)
		{
			this.pattern = Pattern.compile(regex);
			this.replacement = replacement;
		}

		String apply(String text)
		{
			Matcher matcher = pattern.matcher(text);
			if (!matcher.find())
			{
				return null;
			}
			try
			{
				return matcher.replaceAll(replacement);
			}
			catch (RuntimeException e)
			{
				log.warn("invalid replacement in pattern {}: {}", pattern.pattern(), replacement, e);
				return null;
			}
		}
	}

	private Filepath cachePath(TranslationType type, TranslatorConfig.Language language)
	{
		return directory == null ? null : directory.join(type.fileName()).join(language + ".txt");
	}

	private static void readCache(Filepath file, Map<String, String> dictionary)
	{
		if (file == null || !file.isFile())
		{
			return;
		}

		try (InputStream in = file.openInputStream();
			 Reader reader = new InputStreamReader(in, StandardCharsets.UTF_8))
		{
			dictionary.putAll(parse(reader));
		}
		catch (IOException e)
		{
			log.debug("failed to read cached translations from {}", file, e);
		}
	}

	private static void writeCache(Filepath file, Map<String, String> entries)
	{
		if (file == null)
		{
			return;
		}

		StringBuilder builder = new StringBuilder();
		entries.forEach((key, value) -> builder.append(key).append(';').append(value).append('\n'));

		try
		{
			file.getParent().createDirectories();
			Filepath temporary = file.getParent().createTempFile("translations-", ".tmp");
			try
			{
				temporary.write(builder.toString());
				temporary.moveTo(file, StandardCopyOption.REPLACE_EXISTING);
			}
			finally
			{
				temporary.deleteIfExists();
			}
		}
		catch (IOException e)
		{
			log.debug("failed to cache translations at {}", file, e);
		}
	}

	private int applyOverrides(Map<String, String> dictionary, TranslatorConfig.Language language)
	{
		if (!config.useLocalCorrections())
		{
			return 0;
		}

		int applied = readOverrides(
			dictionary,
			TranslationStore.class.getResourceAsStream(String.format(BUNDLED_OVERRIDES, language)),
			"bundled " + language);

		Filepath userFile = directory == null ? null : directory.join("overrides").join(language + ".txt");
		if (userFile != null && userFile.isFile())
		{
			try (InputStream in = userFile.openInputStream())
			{
				applied += readOverrides(dictionary, in, userFile.toString());
			}
			catch (IOException e)
			{
				log.warn("failed to read user corrections from {}", userFile, e);
			}
		}

		return applied;
	}

	private static int readOverrides(Map<String, String> dictionary, InputStream in, String source)
	{
		if (in == null)
		{
			return 0;
		}

		try (InputStream stream = in;
			 Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8))
		{
			Map<String, String> corrections = parse(reader);
			dictionary.putAll(corrections);
			log.debug("applied {} corrections from {}", corrections.size(), source);
			return corrections.size();
		}
		catch (IOException e)
		{
			log.warn("failed to read corrections from {}", source, e);
			return 0;
		}
	}

	/**
	 * Adds aliases so a name can be found with or without surrounding spaces: a few upstream
	 * entries are stored with a leading space ({@code " Sneaky undead fowl"}).
	 */
	static void addTrimmedAliases(Map<String, String> dictionary)
	{
		Map<String, String> aliases = new LinkedHashMap<>();
		for (Map.Entry<String, String> entry : dictionary.entrySet())
		{
			String key = entry.getKey();
			String trimmed = key.trim();
			if (!trimmed.equals(key) && !dictionary.containsKey(trimmed))
			{
				aliases.put(trimmed, entry.getValue());
			}
		}
		dictionary.putAll(aliases);
	}

	/**
	 * Adds the variant without the requirement annotation.
	 *
	 * <p>A diary task appears twice in game: with its requirements in the detail view
	 * ({@code Catch a Mackerel...<col=ffffff>(<col=800000>16 Fishing...}) and without them in the
	 * list. Both must resolve to the same translation.</p>
	 */
	static void addAnnotationAliases(Map<String, String> dictionary)
	{
		Map<String, String> aliases = new HashMap<>();

		for (Map.Entry<String, String> entry : dictionary.entrySet())
		{
			String key = entry.getKey();
			int annotation = key.indexOf(ANNOTATION_PREFIX);
			if (annotation <= 0)
			{
				continue;
			}

			String bareKey = key.substring(0, annotation);
			if (bareKey.isEmpty())
			{
				continue;
			}

			String value = entry.getValue();
			int valueAnnotation = value.indexOf(ANNOTATION_PREFIX);
			String bareValue = valueAnnotation >= 0 ? value.substring(0, valueAnnotation) : value;

			if (!dictionary.containsKey(bareKey) && !bareValue.trim().isEmpty())
			{
				aliases.put(bareKey, bareValue);
			}
		}

		dictionary.putAll(aliases);
	}

	/**
	 * Finds the english text a translation came from.
	 *
	 * <p>Needed for widgets that already contain a translation, eg. because the plugin was
	 * updated while the interface was open: the stored text is not a key, so a normal lookup
	 * would miss it and the panel would keep an outdated translation.</p>
	 *
	 * @return the original text, or {@code null} when the text is not a known translation
	 */
	String lookupOriginal(TranslationType type, String text)
	{
		if (text == null || text.isEmpty())
		{
			return null;
		}

		LoadedDictionary state = loaded.get(type);
		if (state == null)
		{
			return null;
		}
		Map<String, String> map = state.reverse;

		String original = map.get(text);
		if (original == null)
		{
			original = map.get(withoutBreaks(text));
		}
		if (original == null)
		{
			original = map.get(signature(text));
		}
		return original;
	}

	/** @return the translation of a bare task that includes its requirements, or {@code null} */
	String lookupAnnotated(TranslationType type, String text)
	{
		if (text == null || text.isEmpty())
		{
			return null;
		}

		LoadedDictionary state = loaded.get(type);
		if (state == null)
		{
			return null;
		}
		String value = state.annotated.get(text);
		if (value != null)
		{
			return value;
		}
		return state.annotatedSignatures.get(signature(text));
	}

	/**
	 * @return the translation of one of the widgets RuneLite created when it split a long
	 * diary task, or {@code null}
	 */
	String lookupDiaryFragment(TranslationType type, String text)
	{
		if (text == null || text.isEmpty())
		{
			return null;
		}

		LoadedDictionary state = loaded.get(type);
		return state == null ? null : state.diaryFragments.get(signature(text));
	}

	/**
	 * @return the original English fragment for a translated diary fragment, or {@code null}
	 */
	String lookupDiaryFragmentOriginal(TranslationType type, String text)
	{
		if (text == null || text.isEmpty())
		{
			return null;
		}

		LoadedDictionary state = loaded.get(type);
		return state == null ? null : state.diaryFragmentOriginals.get(signature(text));
	}

	/**
	 * @return the text without line breaks or tags, used as a last resort when comparing
	 */
	static String signature(String text)
	{
		return WHITESPACE.matcher(TAG.matcher(text).replaceAll("")).replaceAll("");
	}

	/**
	 * @return the text with the line breaks this plugin inserts replaced by spaces
	 */
	static String withoutBreaks(String text)
	{
		return text.replace("<br>", " ").replaceAll("\\s{2,}", " ").trim();
	}

	static Map<String, String> buildReverse(Map<String, String> dictionary)
	{
		Map<String, String> reversed = new LinkedHashMap<>();

		for (Map.Entry<String, String> entry : dictionary.entrySet())
		{
			String key = entry.getKey();
			if (key.startsWith(PATTERN_PREFIX))
			{
				continue;
			}

			String value = entry.getValue();
			if (value != null && !value.isEmpty() && !value.equals(key))
			{
				reversed.putIfAbsent(value, key);
			}
		}

		for (Map.Entry<String, String> entry : dictionary.entrySet())
		{
			String key = entry.getKey();
			String value = entry.getValue();
			if (!key.startsWith(PATTERN_PREFIX) && value != null && !value.isEmpty()
				&& !value.equals(key))
			{
				reversed.putIfAbsent(signature(value), key);
			}
		}

		return reversed;
	}

	private static Map<String, String> buildSignatures(Map<String, String> dictionary)
	{
		Map<String, String> index = new LinkedHashMap<>();

		for (Map.Entry<String, String> entry : dictionary.entrySet())
		{
			if (!entry.getKey().startsWith(PATTERN_PREFIX) && entry.getValue() != null)
			{
				index.putIfAbsent(signature(entry.getKey()), entry.getValue());
			}
		}

		return index;
	}

	static Map<String, String> buildAnnotated(Map<String, String> dictionary)
	{
		Map<String, String> index = new LinkedHashMap<>();

		for (Map.Entry<String, String> entry : dictionary.entrySet())
		{
			String key = entry.getKey();
			int annotation = key.indexOf(ANNOTATION_PREFIX);

			if (annotation > 0 && entry.getValue() != null)
			{
				index.putIfAbsent(key.substring(0, annotation), entry.getValue());
			}
		}

		return index;
	}

	/**
	 * Builds translations for the pieces RuneLite creates when it splits a long diary task
	 * over several widgets. These pieces are deliberately not part of the normal dictionary:
	 * they are only used by the diary translator after the native requirement block exists.
	 */
	static Map<String, String> buildDiaryFragments(Map<String, String> dictionary)
	{
		Map<String, String> index = new LinkedHashMap<>();
		Set<String> ambiguous = new HashSet<>();

		for (Map.Entry<String, String> entry : dictionary.entrySet())
		{
			String key = entry.getKey();
			String value = entry.getValue();
			int annotation = key.indexOf(ANNOTATION_PREFIX);
			int valueAnnotation = value == null ? -1 : value.indexOf(ANNOTATION_PREFIX);

			if (annotation <= 0 || valueAnnotation <= 0)
			{
				continue;
			}

			String source = WidgetReflow.visibleText(key.substring(0, annotation));
			String target = WidgetReflow.visibleText(value.substring(0, valueAnnotation));
			String[] sourceWords = source.split("\\s+");
			String[] targetWords = target.split("\\s+");
			if (sourceWords.length < 2 || targetWords.length < 2)
			{
				continue;
			}

			String requirements = key.substring(annotation);
			String targetRequirements = value.substring(valueAnnotation);
			int[] boundaries = alignBoundaries(sourceWords, targetWords);
			for (int start = 0; start < sourceWords.length; start++)
			{
				for (int end = start + 1; end <= sourceWords.length; end++)
				{
					if (start == 0 && end == sourceWords.length)
					{
						continue;
					}

					int targetStart = boundaries[start];
					int targetEnd = boundaries[end];
					if (targetStart >= targetEnd)
					{
						continue;
					}

					String sourcePart = joinWords(sourceWords, start, end);
					String targetPart = joinWords(targetWords, targetStart, targetEnd);
					addDiaryFragment(index, ambiguous, sourcePart, "<col=000000>" + targetPart);
					addDiaryFragment(index, ambiguous, sourcePart + requirements,
						"<col=000000>" + targetPart + targetRequirements);
				}
			}
		}

		return index;
	}

	private static void addDiaryFragment(Map<String, String> index, Set<String> ambiguous,
		String source, String target)
	{
		if (WidgetReflow.visibleText(source).length() < 8)
		{
			return;
		}

		String key = signature(source);
		if (ambiguous.contains(key))
		{
			return;
		}
		String existing = index.get(key);
		if (existing == null)
		{
			index.put(key, target);
		}
		else if (!existing.equals(target))
		{
			// Conflicting fragments from different tasks cannot be resolved safely; leave
			// them untranslated instead of picking an arbitrary HashMap winner.
			index.remove(key);
			ambiguous.add(key);
		}
	}

	private static int[] alignBoundaries(String[] source, String[] target)
	{
		int[] boundaries = new int[source.length + 1];
		for (int i = 0; i < boundaries.length; i++)
		{
			boundaries[i] = -1;
		}
		boundaries[0] = 0;
		boundaries[source.length] = target.length;

		int nextTarget = 0;
		for (int i = 0; i < source.length; i++)
		{
			String token = normalizeToken(source[i]);
			if (token.isEmpty())
			{
				continue;
			}
			for (int j = nextTarget; j < target.length; j++)
			{
				if (token.equals(normalizeToken(target[j])))
				{
					if (boundaries[i] < 0)
					{
						boundaries[i] = j;
					}
					boundaries[i + 1] = j + 1;
					nextTarget = j + 1;
					break;
				}
			}
		}

		int previous = -1;
		for (int i = 0; i < boundaries.length; i++)
		{
			if (boundaries[i] < 0)
			{
				continue;
			}
			if (previous >= 0)
			{
				for (int k = previous + 1; k < i; k++)
				{
					boundaries[k] = boundaries[previous]
						+ (int) Math.round((double) (boundaries[i] - boundaries[previous])
							* (k - previous) / (i - previous));
				}
			}
			previous = i;
		}

		// With no shared token at all, fall back to proportional word alignment.
		if (previous < 0)
		{
			for (int i = 0; i < boundaries.length; i++)
			{
				boundaries[i] = (int) Math.round((double) i / source.length * target.length);
			}
		}
		return boundaries;
	}

	private static String normalizeToken(String token)
	{
		return token.toLowerCase(java.util.Locale.ROOT)
			.replaceAll("[^\\p{L}\\p{N}']", "");
	}

	private static String joinWords(String[] words, int from, int to)
	{
		StringBuilder result = new StringBuilder();
		for (int i = from; i < to; i++)
		{
			if (result.length() > 0)
			{
				result.append(' ');
			}
			result.append(words[i]);
		}
		return result.toString();
	}

	static Map<String, String> buildAnnotatedSignatures(Map<String, String> dictionary)
	{
		Map<String, String> index = new LinkedHashMap<>();

		for (Map.Entry<String, String> entry : dictionary.entrySet())
		{
			String key = entry.getKey();
			int annotation = key.indexOf(ANNOTATION_PREFIX);

			if (annotation > 0 && entry.getValue() != null)
			{
				index.putIfAbsent(signature(key.substring(0, annotation)), entry.getValue());
			}
		}

		return index;
	}

	/**
	 * Adds the variant with a trailing {@code </col>}.
	 *
	 * <p>Some interface texts end with {@code </col>} and others do not, depending on the
	 * widget. The same translation has to answer for both.</p>
	 */
	static void addColourCloseAliases(Map<String, String> dictionary)
	{
		Map<String, String> aliases = new LinkedHashMap<>();

		for (Map.Entry<String, String> entry : dictionary.entrySet())
		{
			String key = entry.getKey();
			String value = entry.getValue();

			if (key.startsWith(PATTERN_PREFIX)
				|| key.contains("</col>") || value == null || !value.contains("<col="))
			{
				continue;
			}

			aliases.put(key + "</col>", value + "</col>");
		}

		dictionary.putAll(aliases);
	}

	/**
	 * Parses a translation file.
	 *
	 * <p>The format is {@code original;translation}, one per line. Everything after the first
	 * {@code ;} is the translation, because translations themselves may contain semicolons
	 * (614 dialogue lines in the Spanish file do). Lines starting with {@code #} and empty lines
	 * are ignored. Keys are not trimmed on purpose: a few names in the upstream files have a
	 * meaningful leading space.</p>
	 *
	 * @param reader the file contents
	 * @return a mutable map of {@code english -> translation}
	 */
	static Map<String, String> parse(Reader reader) throws IOException
	{
		Map<String, String> dictionary = new LinkedHashMap<>();
		BufferedReader bufferedReader = new BufferedReader(reader);
		String line;
		while ((line = bufferedReader.readLine()) != null)
		{
			if (line.isEmpty() || line.charAt(0) == '#')
			{
				continue;
			}

			int separator = line.indexOf(';');
			if (separator <= 0 || separator >= line.length() - 1)
			{
				continue;
			}

			String key = normalizePlaceholders(unescapeLegacyTags(line.substring(0, separator)));
			String value = normalizePlaceholders(unescapeLegacyTags(line.substring(separator + 1)));
			dictionary.put(key, value);
		}

		return dictionary;
	}

	/**
	 * Legacy iolave dialogue used a Spanish placeholder token. Normalise it to the
	 * placeholder this plugin replaces with the local player's name.
	 */
	static String normalizePlaceholders(String text)
	{
		if (text == null)
		{
			return null;
		}

		return text
			.replace("[JUGADOR_NOMBRE]", "[PLAYER_NAME]")
			.replace("[NOMBRE_JUGADOR]", "[PLAYER_NAME]")
			.replace("[nombre del jugador]", "[PLAYER_NAME]");
	}

	static String unescapeLegacyTags(String text)
	{
		if (text.indexOf('\\') < 0)
		{
			return text;
		}

		return LEGACY_ESCAPED_TAG.matcher(text).replaceAll("<$1$2>");
	}
}
