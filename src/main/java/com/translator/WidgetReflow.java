package com.translator;

import java.util.ArrayList;
import java.util.List;

final class WidgetReflow
{
	private WidgetReflow()
	{
	}

	/**
	 * Splits a text into lines of at most {@code budget} visible characters, keeping tags
	 * attached to their word.
	 */
	static List<String> wrap(String text, int budget)
	{
		List<String> lines = new ArrayList<>();
		if (text == null || text.isEmpty())
		{
			lines.add("");
			return lines;
		}
		StringBuilder line = new StringBuilder();
		int visible = 0;

		for (String word : text.split(" ", -1))
		{
			int wordLength = visibleLength(word);
			if (line.length() > 0 && visible + 1 + wordLength > budget)
			{
				lines.add(line.toString());
				line.setLength(0);
				visible = 0;
			}

			if (wordLength > budget)
			{
				List<String> pieces = splitLongWord(word, budget);
				for (int i = 0; i < pieces.size(); i++)
				{
					if (i > 0)
					{
						lines.add(line.toString());
						line.setLength(0);
						visible = 0;
					}
					line.append(pieces.get(i));
					visible = visibleLength(pieces.get(i));
				}
				continue;
			}

			if (line.length() > 0)
			{
				line.append(' ');
				visible++;
			}
			line.append(word);
			visible += wordLength;
		}

		if (line.length() > 0)
		{
			lines.add(line.toString());
		}
		return lines;
	}

	private static List<String> splitLongWord(String word, int budget)
	{
		List<String> pieces = new ArrayList<>();
		StringBuilder piece = new StringBuilder();
		int visible = 0;
		boolean inTag = false;

		for (int i = 0; i < word.length(); i++)
		{
			char c = word.charAt(i);
			if (c == '<')
			{
				inTag = true;
			}
			else if (c == '>')
			{
				inTag = false;
			}

			if (!inTag && c != '>' && visible >= budget && piece.length() > 0)
			{
				pieces.add(piece.toString());
				piece.setLength(0);
				visible = 0;
			}

			piece.append(c);
			if (!inTag && c != '<' && c != '>')
			{
				visible++;
			}
		}

		if (piece.length() > 0)
		{
			pieces.add(piece.toString());
		}
		return pieces;
	}

	/**
	 * @return the characters that are actually drawn, ignoring colour tags
	 */
	static int visibleLength(String text)
	{
		int length = 0;
		boolean inTag = false;

		for (int i = 0; i < text.length(); i++)
		{
			char c = text.charAt(i);

			if (c == '<')
			{
				inTag = true;
			}
			else if (c == '>')
			{
				inTag = false;
			}
			else if (!inTag)
			{
				length++;
			}
		}

		return length;
	}

	/** @return the text without tags, trimmed */
	static String visibleText(String text)
	{
		if (text == null)
		{
			return "";
		}

		StringBuilder result = new StringBuilder(text.length());
		boolean inTag = false;

		for (int i = 0; i < text.length(); i++)
		{
			char c = text.charAt(i);

			if (c == '<')
			{
				inTag = true;
			}
			else if (c == '>')
			{
				inTag = false;
			}
			else if (!inTag)
			{
				result.append(c);
			}
		}

		return result.toString().trim();
	}
}
