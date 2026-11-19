import type { Recipient } from './communicationApi';

export const RECIPIENT_PAGE_SIZE = 10;
const normalize = (value: string) => value.normalize('NFD').replace(/[\u0300-\u036f]/g, '').toLocaleLowerCase();

export function searchRecipients(recipients: Recipient[], query: string): Recipient[] {
  const terms = normalize(query).trim().split(/\s+/).filter(Boolean);
  return recipients.filter(item => {
    const text = normalize([item.fullName, item.role, item.pointName, item.postName, item.coordinationPostName, item.companyName].filter(Boolean).join(' '));
    return terms.every(term => text.includes(term));
  });
}

export function recipientPage<T>(items: T[], requestedPage: number) {
  const pages = Math.max(1, Math.ceil(items.length / RECIPIENT_PAGE_SIZE));
  const page = Math.min(Math.max(1, requestedPage), pages);
  const offset = (page - 1) * RECIPIENT_PAGE_SIZE;
  return { items: items.slice(offset, offset + RECIPIENT_PAGE_SIZE), page, pages, start: items.length ? offset + 1 : 0, end: Math.min(offset + RECIPIENT_PAGE_SIZE, items.length) };
}

/** Toggle the complete search result, preserving selections outside that search and across pages. */
export function toggleRecipients(selected: string[], ids: string[], checked: boolean): string[] {
  const changes = new Set(ids);
  return checked ? [...new Set([...selected, ...ids])] : selected.filter(id => !changes.has(id));
}

export function recipientTarget(audience: 'ALL' | 'FILTER', recipients: Recipient[], selected: string[]): { target: 'ALL' | 'AGENTS'; employeeIds?: string[] } {
  if (audience === 'ALL') return { target: 'ALL' };
  const selectedIds = new Set(selected);
  return { target: 'AGENTS', employeeIds: recipients.filter(item => selectedIds.has(item.employeeId)).map(item => item.employeeId) };
}

export type SendGroup = { companyId: string; companyName: string | null; target: 'ALL' | 'AGENTS'; employeeIds?: string[]; count: number };

/**
 * Un envío por compañía: POST /messages exige companyId. Con una compañía elegida sale un solo grupo; con "Todas las
 * compañías" se agrupa por la compañía de cada destinatario. ALL envía a toda la compañía; AGENTS, solo a los elegidos.
 */
export function sendGroups(audience: 'ALL' | 'FILTER', recipients: Recipient[], selected: string[], companyId?: string): SendGroup[] {
  const selectedIds = new Set(selected);
  const chosen = audience === 'ALL' ? recipients : recipients.filter(item => selectedIds.has(item.employeeId));
  const groups = new Map<string, SendGroup>();
  for (const item of chosen) {
    const id = item.companyId || companyId;
    if (!id) continue;
    const group = groups.get(id) ?? { companyId: id, companyName: item.companyName ?? null, target: audience === 'ALL' ? 'ALL' : 'AGENTS', employeeIds: audience === 'ALL' ? undefined : [], count: 0 };
    group.count++;
    group.employeeIds?.push(item.employeeId);
    groups.set(id, group);
  }
  return [...groups.values()];
}
