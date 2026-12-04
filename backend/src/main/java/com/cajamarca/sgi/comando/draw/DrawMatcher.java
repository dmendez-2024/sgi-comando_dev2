package com.cajamarca.sgi.comando.draw;

import java.util.*;

/**
 * Reparto aleatorio: agente i recibe la plaza match[i] con compat[i][match[i]] verdadero y sin repetir plazas.
 * Retroceso con orden aleatorio y tope de pasos; sin solución dentro del tope devuelve vacío.
 */
final class DrawMatcher {
    private static final int MAX_STEPS = 200_000;
    private DrawMatcher() {}

    static Optional<int[]> match(boolean[][] compat, Random random) {
        int n = compat.length;
        int[] result = new int[n];
        Arrays.fill(result, -1);
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < n; i++) order.add(i);
        Collections.shuffle(order, random);
        // Agentes con menos opciones primero reduce el retroceso sin sesgar qué plaza reciben.
        order.sort(Comparator.comparingInt(i -> options(compat[i])));
        int[] steps = {0};
        return place(0, order, compat, new boolean[n], result, random, steps) ? Optional.of(result) : Optional.empty();
    }

    private static int options(boolean[] row) { int c = 0; for (boolean b : row) if (b) c++; return c; }

    private static boolean place(int idx, List<Integer> order, boolean[][] compat, boolean[] used, int[] result, Random random, int[] steps) {
        if (idx == order.size()) return true;
        if (++steps[0] > MAX_STEPS) return false;
        int agent = order.get(idx);
        List<Integer> slots = new ArrayList<>();
        for (int s = 0; s < compat.length; s++) if (!used[s] && compat[agent][s]) slots.add(s);
        Collections.shuffle(slots, random);
        for (int s : slots) {
            used[s] = true; result[agent] = s;
            if (place(idx + 1, order, compat, used, result, random, steps)) return true;
            used[s] = false; result[agent] = -1;
        }
        return false;
    }
}
