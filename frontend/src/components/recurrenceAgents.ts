/** Agente de un caso previo de reincidencia, tal como lo devuelve el servidor. */
export type AgentCase = {employeeId?: string | null; employeeName: string | null; identification?: string | null};
export type AgentSummary = {key: string; name: string; identification: string | null; count: number};

/** Clave del agente: su identificador; sin ficha, el nombre (todos los «Agente sin ficha» quedan juntos). */
export const agentKey = (c: AgentCase): string => c.employeeId ?? `sin-ficha:${c.employeeName ?? ''}`;

/**
 * Agentes distintos de una lista de casos, contados por identificador y no por nombre (dos homónimos son dos agentes),
 * con su cédula y cuántos casos tiene cada uno. Más casos primero; a igual número, por nombre.
 */
export function agentsOf(cases: readonly AgentCase[]): AgentSummary[] {
  const byKey = new Map<string, AgentSummary>();
  for (const c of cases) {
    const key = agentKey(c);
    const known = byKey.get(key);
    if (known) known.count++;
    else byKey.set(key, {key, name: c.employeeName ?? 'Agente sin ficha', identification: c.identification ?? null, count: 1});
  }
  return [...byKey.values()].sort((a, b) => b.count - a.count || a.name.localeCompare(b.name, 'es'));
}
