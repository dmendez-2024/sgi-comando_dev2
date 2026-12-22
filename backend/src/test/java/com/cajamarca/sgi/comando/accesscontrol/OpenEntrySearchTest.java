package com.cajamarca.sgi.comando.accesscontrol;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class OpenEntrySearchTest {
    @Test void ignoresAccentsCaseAndPunctuation() {
        assertEquals(List.of("jose", "nunez"), OpenEntrySearch.words("  José  NÚÑEZ "));
        assertEquals(List.of("abc", "1234"), OpenEntrySearch.words("ABC-1234"));
        assertEquals(List.of("1710034065"), OpenEntrySearch.words("1710034065"));
    }

    @Test void shortOrEmptySearchesFindNothing() {
        assertTrue(OpenEntrySearch.words(null).isEmpty());
        assertTrue(OpenEntrySearch.words(" % _ ").isEmpty());
        assertTrue(OpenEntrySearch.words("ab").isEmpty());
    }

    @Test void everyWordHasItsParameter() {
        String sql = OpenEntrySearch.sql(2);
        assertTrue(sql.contains(":word0") && sql.contains(":word1") && !sql.contains(":word2") && sql.contains(":compact"));
    }
}
