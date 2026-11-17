import { ApiError, binaryRequest, multipartRequest, request } from '../api';

export type Option = { id: string; name: string; parentId: string | null };
export type Filters = { companies: Option[]; clients: Option[]; points: Option[]; posts: Option[] };
export type Scope = { companyId: string; clientId?: string; pointId?: string; postId?: string; from?: string; to?: string };
export type Access = { enabled: boolean; canSend: boolean; maxTextLength: number; broadcastRoomName: string; attachments: { maxFiles: number; maxImageBytes: number; maxFileBytes: number; imageTypes: string[]; fileTypes: string[] } };
export type Summary = { total: number; sent: number; read: number; readPct: number; newReplies: number; previousTotal: number; totalDeltaPct: number | null };
export type Recipient = { employeeId: string; fullName: string; role: string; supervisor: boolean; clientId: string | null; pointId: string | null; pointName: string | null; postId: string | null; postName: string | null; coordinationPostName: string | null; shiftStatus: string; shiftLabel: string; reachable: boolean; online: boolean | null };
export type Conversation = { conversationId: string; employeeId: string; agentName: string; agentRole: string; pointName: string | null; postName: string | null; coordinationPostName: string | null; lastMessageAt: string | null; lastMessagePreview: string | null; lastMessageDirection: string; lastMessageKind: string; lastMessageStatus: string; unreadReplies: number; agentVisible: boolean; status: string };
export type Detail = Pick<Conversation, 'conversationId' | 'employeeId' | 'agentName' | 'agentRole' | 'pointName' | 'postName' | 'coordinationPostName' | 'status' | 'agentVisible' | 'unreadReplies'> & { shiftStatus: string; shiftLabel: string; online: boolean | null; reachable: boolean };
export type Attachment = { attachmentId: string; clientAttachmentId: string; kind: string; contentType: string; size: number; originalName: string };
export type ChatMessage = { id: string; direction: string; kind: string; tag: string | null; text: string | null; sentAt: string; status: string; deliveredAt: string | null; readAt: string | null; authorName: string; failureReason: string | null; attachments: Attachment[] };
export type ChatPage = { items: ChatMessage[]; hasMore: boolean };
export type ConversationPage = { items: Conversation[]; nextCursor: string | null };
export type SendRequest = { clientRequestId: string; companyId: string; target: 'ALL' | 'FILTER' | 'AGENTS'; filter?: { clientId?: string; pointId?: string; postId?: string }; employeeIds?: string[]; mode: 'ONE_WAY' | 'TWO_WAY'; text: string; attachmentIds: string[] };
export type SendResult = { messageId: string; mode: string; recipientsTotal: number; unreachable: { employeeId: string; fullName: string; reason: string }[]; conversations: { conversationId: string; employeeId: string }[] };
export type MessageDetail = { messageId: string; mode: string; target: string; text: string | null; deliveryStatus: string; counts: { total: number; sent: number; delivered: number; read: number; failed: number }; recipients: { chatMessageId: string; conversationId: string; fullName: string; status: string; failureReason: string | null }[]; attachments: Attachment[] };

const root = '/api/communication';
const query = (values: object) => {
  const params = new URLSearchParams();
  Object.entries(values).forEach(([key, value]) => { if (value !== undefined && value !== null && value !== '') params.set(key, String(value)); });
  return params.size ? `?${params}` : '';
};
const post = <T,>(path: string, body: object, key?: string) => request<T>(`${root}${path}`, { method: 'POST', body: JSON.stringify(body), headers: key ? { 'Idempotency-Key': key } : undefined });
export const communicationApi = {
  access: () => request<Access>(`${root}/access`),
  filters: (companyId?: string) => request<Filters>(`${root}/filters${query({ companyId })}`),
  summary: (scope: Scope) => request<Summary>(`${root}/summary${query(scope)}`),
  recipients: (scope: Scope, q?: string, shift = 'ALL') => request<Recipient[]>(`${root}/recipients${query({ ...scope, q, shift })}`),
  send: (body: SendRequest) => post<SendResult>('/messages', body, body.clientRequestId),
  conversations: (scope: Scope, q?: string, cursor?: string) => request<ConversationPage>(`${root}/conversations${query({ ...scope, q, cursor, limit: 10 })}`),
  conversation: (id: string) => request<Detail>(`${root}/conversations/${encodeURIComponent(id)}`),
  messages: (id: string, before?: string) => request<ChatPage>(`${root}/conversations/${encodeURIComponent(id)}/messages${query({ before, limit: 50 })}`),
  write: (id: string, body: { clientRequestId: string; text: string; attachmentIds: string[] }) => post<ChatMessage>(`/conversations/${encodeURIComponent(id)}/messages`, body, body.clientRequestId),
  read: (id: string, upTo: string) => post<{ marked: number; unreadReplies: number }>(`/conversations/${encodeURIComponent(id)}/read`, { upTo }),
  content: (id: string) => binaryRequest(`${root}/attachments/${encodeURIComponent(id)}/content?download=true`),
  message: (id: string) => request<MessageDetail>(`${root}/messages/${encodeURIComponent(id)}`),
  changes: (cursor?: string) => request<{ cursor: string; conversationIds: string[]; newReplies: number }>(`${root}/changes${query({ cursor })}`),
  close: (id: string) => post<Detail>(`/conversations/${encodeURIComponent(id)}/close`, {}),
  upload: async (companyId: string, files: File[], uploadBatchId: string, clientIds: string[]) => {
    const items = await Promise.all(files.map(async (file, index) => {
      const digest = await crypto.subtle.digest('SHA-256', await file.arrayBuffer());
      return { clientAttachmentId: clientIds[index], originalName: file.name, sha256: Array.from(new Uint8Array(digest), byte => byte.toString(16).padStart(2, '0')).join('') };
    }));
    const form = new FormData();
    form.append('metadata', JSON.stringify({ companyId, uploadBatchId, items }));
    files.forEach((file, index) => form.append('files', file, `${clientIds[index]}.${file.name.split('.').at(-1)}`));
    return multipartRequest<Attachment[]>(`${root}/attachments`, form, { idempotencyKey: uploadBatchId });
  },
};

export function communicationError(error: unknown): string {
  if (error instanceof ApiError) {
    if (error.status === 403) return 'Tu perfil no tiene acceso a Comunicación.';
    if (error.status === 404) return 'El servicio o recurso de Comunicación no está disponible en este ambiente.';
    if (error.status === 503) return 'El servicio está temporalmente no disponible. Puedes reintentar.';
    try { const body = JSON.parse(error.body); return body.message || body.error || 'No se pudo completar la operación.'; } catch { return error.body || 'No se pudo completar la operación.'; }
  }
  return error instanceof Error ? error.message : 'No se pudo contactar al servicio de Comunicación.';
}
