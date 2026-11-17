import type { Recipient } from './communicationApi';

export const RECIPIENT_PAGE_SIZE = 10;
const normalize = (value: string) => value.normalize('NFD').replace(/[\u0300-\u036f]/g, '').toLocaleLowerCase();

export function searchRecipients(recipients: Recipient[], query: string): Recipient[] {
  const terms = normalize(query).trim().split(/\s+/).filter(Boolean);
  return recipients.filter(item => {
    const text = normalize([item.fullName, item.role, item.pointName, item.postName, item.coordinationPostName].filter(Boolean).join(' '));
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
