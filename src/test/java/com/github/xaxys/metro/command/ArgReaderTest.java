package com.github.xaxys.metro.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.Collections;

import org.junit.jupiter.api.Test;

class ArgReaderTest {

    @Test
    void parsesQuotedMultiWordStationNamesEscapesAndHashIndexSelectors() {
        ArgReader.ParseResult res = ArgReader.parse(
                new String[] {"remove", "station", "Red", "\"Central", "Street\"", "P1", "verbose"});
        assertTrue(res.isSuccess());
        assertEquals(
                Arrays.asList("remove", "station", "Red", "Central Street", "P1", "verbose"),
                res.tokens());

        ArgReader.ParseResult hashIndex = ArgReader.parse(
                new String[] {"remove", "station", "Red", "#2", "verbose"});
        assertTrue(hashIndex.isSuccess());
        assertEquals(Arrays.asList("remove", "station", "Red", "#2", "verbose"), hashIndex.tokens());

        ArgReader.ParseResult escaped = ArgReader.parse(
                new String[] {"remove", "station", "Red", "\"North", "\\\"Hub\\\"\""});
        assertTrue(escaped.isSuccess());
        assertEquals(Arrays.asList("remove", "station", "Red", "North \"Hub\""), escaped.tokens());

        ArgReader.ParseResult singleQuoted = ArgReader.parse(
                new String[] {"remove", "station", "Red", "'East", "Gate'"});
        assertTrue(singleQuoted.isSuccess());
        assertEquals(Arrays.asList("remove", "station", "Red", "East Gate"), singleQuoted.tokens());

        assertEquals(Collections.emptyList(), ArgReader.parse(new String[0]).tokens());
        assertEquals(Collections.emptyList(), ArgReader.parse(null).tokens());
    }

    @Test
    void rejectsUnclosedQuotesAndOnlyRecognizesPlainVerboseWord() {
        ArgReader.ParseResult unclosed = ArgReader.parse(
                new String[] {"remove", "station", "Red", "\"Central", "Street"});
        assertFalse(unclosed.isSuccess());
        assertEquals("command.error.unclosed-quote", unclosed.errorKey());

        assertTrue(ArgReader.isVerboseWord("verbose"));
        assertTrue(ArgReader.isVerboseWord("VERBOSE"));
        assertFalse(ArgReader.isVerboseWord("--verbose"));
        assertFalse(ArgReader.isVerboseWord("-v"));
        assertFalse(ArgReader.isVerboseWord("force"));
        assertFalse(ArgReader.isVerboseWord(null));
    }

    @Test
    void parsesIncompleteQuotedMultiWordTokensForTabCompletion() {
        // After space: ready for new token at index 3
        ArgReader.TabParse emptyAt3 = ArgReader.parseForTabComplete(
                new String[] {"remove", "station", "Red", ""});
        assertEquals(Arrays.asList("remove", "station", "Red"), emptyAt3.completedTokens());
        assertEquals(3, emptyAt3.activeIndex());
        assertEquals("", emptyAt3.lastRawToken());
        assertFalse(emptyAt3.isInsideMultiWordQuote());

        // Inside first word of quote: ["remove", "station", "Red", "\"Cen"]
        ArgReader.TabParse startQuote = ArgReader.parseForTabComplete(
                new String[] {"remove", "station", "Red", "\"Cen"});
        assertEquals(3, startQuote.activeIndex());
        assertEquals('"', startQuote.activeQuoteChar());
        assertEquals("Cen", startQuote.activeLogicalPrefix());
        assertFalse(startQuote.isInsideMultiWordQuote());

        // Inside second word of quote: ["remove", "station", "Red", "\"Central", "Str"]
        ArgReader.TabParse midQuote = ArgReader.parseForTabComplete(
                new String[] {"remove", "station", "Red", "\"Central", "Str"});
        assertEquals(Arrays.asList("remove", "station", "Red"), midQuote.completedTokens());
        assertEquals(3, midQuote.activeIndex());
        assertTrue(midQuote.isInsideMultiWordQuote());
        assertEquals('"', midQuote.activeQuoteChar());
        assertEquals("\"Central ", midQuote.activeQuotedPrefixBeforeLastRaw());
        assertEquals("Str", midQuote.lastRawToken());
        assertEquals("Central Str", midQuote.activeLogicalPrefix());

        // After closing quote + space: token 3 is complete ("Central Street"), now completing index 4
        ArgReader.TabParse afterQuote = ArgReader.parseForTabComplete(
                new String[] {"remove", "station", "Red", "\"Central", "Street\"", ""});
        assertEquals(Arrays.asList("remove", "station", "Red", "Central Street"), afterQuote.completedTokens());
        assertEquals(4, afterQuote.activeIndex());
        assertFalse(afterQuote.isInsideMultiWordQuote());
    }

    @Test
    void quotesValuesContainingSpacesOrQuotesOnlyWhenNeeded() {
        assertEquals("Alpha", ArgReader.quoteIfNeeded("Alpha"));
        assertEquals("\"Central Street\"", ArgReader.quoteIfNeeded("Central Street"));
        assertEquals("\"Say \\\"Hi\\\"\"", ArgReader.quoteIfNeeded("Say \"Hi\""));
    }
}
