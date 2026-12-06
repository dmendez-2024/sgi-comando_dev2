package com.cajamarca.sgi.comando.draw;

import static org.junit.jupiter.api.Assertions.*;

import java.util.*;
import org.junit.jupiter.api.Test;

class DrawMatcherTest {
    private static boolean[][] all(int n) {
        boolean[][] m = new boolean[n][n];
        for (boolean[] row : m) Arrays.fill(row, true);
        return m;
    }

    @Test void everyAgentGetsADistinctSlot() {
        int[] match = DrawMatcher.match(all(6), new Random(1)).orElseThrow();
        assertEquals(6, Arrays.stream(match).distinct().count());
    }

    @Test void respectsCompatibility() {
        boolean[][] c = new boolean[3][3];
        c[0][1] = true; c[1][2] = true; c[2][0] = true;      // única distribución válida
        assertArrayEquals(new int[] {1, 2, 0}, DrawMatcher.match(c, new Random(5)).orElseThrow());
    }

    @Test void noValidDistributionReturnsEmpty() {
        boolean[][] c = new boolean[2][2];
        c[0][0] = true; c[1][0] = true;                       // los dos solo caben en la plaza 0
        assertTrue(DrawMatcher.match(c, new Random(3)).isEmpty());
    }

    @Test void anAgentCanKeepTheirOwnPostByChance() {
        Set<Integer> staysCount = new HashSet<>();
        for (long seed = 0; seed < 200; seed++) {
            int[] m = DrawMatcher.match(all(3), new Random(seed)).orElseThrow();
            int stays = 0; for (int i = 0; i < 3; i++) if (m[i] == i) stays++;
            staysCount.add(stays);
        }
        assertTrue(staysCount.contains(1) || staysCount.contains(3) || staysCount.contains(0));
        assertTrue(staysCount.stream().anyMatch(s -> s > 0), "alguna corrida debe conservar un puesto");
    }

    @Test void withTheDiagonalExcludedNobodyKeepsTheirPost() {
        boolean[][] c = all(4);
        for (int i = 0; i < 4; i++) c[i][i] = false;
        for (long seed = 0; seed < 200; seed++) {
            int[] m = DrawMatcher.match(c, new Random(seed)).orElseThrow();
            for (int i = 0; i < 4; i++) assertNotEquals(i, m[i]);
        }
    }

    @Test void resultIsNotAlwaysTheSamePermutation() {
        Set<String> seen = new HashSet<>();
        for (long seed = 0; seed < 100; seed++) seen.add(Arrays.toString(DrawMatcher.match(all(4), new Random(seed)).orElseThrow()));
        assertTrue(seen.size() > 5);
    }
}
