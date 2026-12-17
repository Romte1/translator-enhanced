package com.translator;

import org.junit.Test;

import java.io.StringReader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class RegressionTest
{
	@Test
	public void parserPreservesFileOrderForPatterns() throws Exception
	{
		Map<String, String> parsed = TranslationStore.parse(new StringReader(
			"re:A;B\nre:B;C\n"));
		assertTrue(parsed instanceof LinkedHashMap);
		assertEquals(Arrays.asList("re:A", "re:B"), new ArrayList<>(parsed.keySet()));
	}

	@Test
	public void patternApplicationFollowsListOrderAndSurvivesBadReplacement() 
	{
		TranslationStore.PatternTranslation first =
			new TranslationStore.PatternTranslation("A", "B");
		TranslationStore.PatternTranslation second =
			new TranslationStore.PatternTranslation("B", "C");
		assertEquals("C", TranslationStore.applyPatterns(Arrays.asList(first, second), "A"));

		TranslationStore.PatternTranslation bad =
			new TranslationStore.PatternTranslation("A", "$2");
		assertNull(bad.apply("A"));
	}

	@Test
	public void reverseLookupIgnoresIdentityEntries()
	{
		Map<String, String> dictionary = new LinkedHashMap<>();
		dictionary.put("Same", "Same");
		dictionary.put("Other", "Otro");

		Map<String, String> reverse = TranslationStore.buildReverse(dictionary);

		assertNull(reverse.get("Same"));
		assertEquals("Other", reverse.get("Otro"));
	}

	@Test
	public void diaryFragmentsUseTranslatedRequirements()
	{
		String requirements = "<col=ffffff>(<col=800000>Started Quest<col=000080><col=ffffff>)";
		String translatedRequirements = "<col=ffffff>(<col=800000>Quest iniciada<col=000080><col=ffffff>)";
		Map<String, String> dictionary = new LinkedHashMap<>();
		dictionary.put(
			"<col=000000>Alpha beta gamma delta." + requirements,
			"<col=000000>Un deux trois quatre." + translatedRequirements);

		Map<String, String> fragments = TranslationStore.buildDiaryFragments(dictionary);
		String translated = fragments.get(TranslationStore.signature(
			"<col=000000>Alpha beta" + requirements));

		assertTrue(translated != null && translated.contains("Quest iniciada"));
		assertFalse(translated.contains("Started Quest"));
	}

	@Test
	public void diaryFragmentAlignmentKeepsSharedTokensTogether()
	{
		String requirements = "<col=ffffff>(<col=800000>16 Farming<col=000080><col=ffffff>)";
		Map<String, String> dictionary = new LinkedHashMap<>();
		dictionary.put(
			"<col=000000>Kill a swordchick in the Tower of Life." + requirements,
			"<col=000000>Mata a un swordchick en la Tower of Life." + requirements);

		Map<String, String> fragments = TranslationStore.buildDiaryFragments(dictionary);
		String translated = fragments.get(TranslationStore.signature(
			"<col=000000>Kill a swordchick"));

		assertTrue(translated != null && translated.contains("swordchick"));
	}

	@Test
	public void conflictingDiaryFragmentsAreLeftUntranslated()
	{
		Map<String, String> dictionary = new LinkedHashMap<>();
		dictionary.put(
			"<col=000000>Alpha beta one.<col=ffffff>(<col=800000>One<col=000080><col=ffffff>)",
			"<col=000000>Un deux un.<col=ffffff>(<col=800000>Un<col=000080><col=ffffff>)");
		dictionary.put(
			"<col=000000>Alpha beta two.<col=ffffff>(<col=800000>Two<col=000080><col=ffffff>)",
			"<col=000000>Quatre cinq deux.<col=ffffff>(<col=800000>Deux<col=000080><col=ffffff>)");

		Map<String, String> fragments = TranslationStore.buildDiaryFragments(dictionary);

		assertNull(fragments.get(TranslationStore.signature("Alpha beta")));
	}

	@Test
	public void captureRejectsTextsThatWouldCorruptTheContributionFormat()
	{
		assertTrue(InterfaceTextCapture.isSafeText("Hello there"));
		assertFalse(InterfaceTextCapture.isSafeText("Hello; there"));
		assertFalse(InterfaceTextCapture.isSafeText("Hello\nthere"));
		assertFalse(InterfaceTextCapture.isSafeText("# comment"));
	}

	@Test
	public void reflowSplitsLongWordsAndKeepsEmptyLines()
	{
		List<String> wrapped = WidgetReflow.wrap("abcdefghij", 5);
		for (String line : wrapped)
		{
			assertTrue("line too long: " + line,
				WidgetReflow.visibleLength(line) <= 5);
		}
		assertEquals(1, WidgetReflow.wrap("", 10).size());
		assertEquals("", WidgetReflow.wrap("", 10).get(0));
	}
}
