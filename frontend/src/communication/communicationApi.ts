import { ApiError, binaryRequest, getUser, multipartRequest, request, type UatUser } from '../api';
import { identEnabled } from '../security/identAuth';
import {errorMessage as describeError} from '../lib/errors';

export type Option = { id: string; name: string; parentId: string | null };
export type Filters = { companies: Option[]; clients: Option[]; points: Option[]; posts: Option[] };
/** companyId vacío o ausente = todas las compañías del alcance del usuario (recipients, conversations y summary). */
export type Scope = { companyId?: string; clientId?: string; pointId?: string; postId?: string; from?: string; to?: string };
export type Mode = 'ONE_WAY' | 'TWO_WAY';
export type Access = { enabled: boolean; canSend: boolean; maxTextLength: number; broadcastRoomName: string; attachments: { maxFiles: number; maxImageBytes: number; maxFileBytes: number; imageTypes: string[]; fileTypes: string[] };
  /** Solo Presidencia y Gerencia General. Opcional mientras el ambiente no tenga el backend que lo envía. */
  canSendOneWay?: boolean; allowedModes?: Mode[];
  /** Compañía del usuario (o la única de su alcance); la pantalla abre con ella. null = todas. */
  defaultCompanyId?: string | null;
  /** Comunicado Oficial: solo Presidencia, Gerencia General y Director Nacional de Operaciones. Opcional con backend anterior. */
  canSendOfficial?: boolean };
export type Summary = { total: number; sent: number; read: number; readPct: number; newReplies: number; previousTotal: number; totalDeltaPct: number | null };
export type Recipient = { employeeId: string; fullName: string; role: string; supervisor: boolean; clientId: string | null; pointId: string | null; pointName: string | null; postId: string | null; postName: string | null; coordinationPostName: string | null; shiftStatus: string; shiftLabel: string; reachable: boolean; online: boolean | null;
  photoUrl?: string; hasPhoto?: boolean; companyId?: string | null; companyName?: string | null };
export type Conversation = { conversationId: string; employeeId: string; agentName: string; agentRole: string; pointName: string | null; postName: string | null; coordinationPostName: string | null; lastMessageAt: string | null; lastMessagePreview: string | null; lastMessageDirection: string; lastMessageKind: string; lastMessageStatus: string; unreadReplies: number; agentVisible: boolean; status: string;
  /** agentName llega como "Apellido. I • Cargo"; agentFullName es el nombre completo de DHO. */
  agentFullName?: string; photoUrl?: string; hasPhoto?: boolean; companyId?: string | null; companyName?: string | null;
  /**
   * Lado del usuario. OWNER: la inició (agentName es el agente). RECIPIENT: otro usuario se la envió (agentName es el
   * remitente; la dirección ya viene invertida: IN = lo que le llegó). BROADCAST: la sala Cajamarca, solo lectura.
   * Ausente con un backend anterior = OWNER.
   */
  side?: ConversationSide };
export type ConversationSide = 'OWNER' | 'RECIPIENT' | 'BROADCAST';
export type Detail = Pick<Conversation, 'conversationId' | 'employeeId' | 'agentName' | 'agentRole' | 'pointName' | 'postName' | 'coordinationPostName' | 'status' | 'agentVisible' | 'unreadReplies' | 'agentFullName' | 'photoUrl' | 'hasPhoto' | 'side'> & { shiftStatus: string | null; shiftLabel: string | null; online: boolean | null; reachable: boolean;
  /** false en la sala Cajamarca y en una conversación recibida que el remitente cerró. */
  canReply?: boolean };
export type Attachment = { attachmentId: string; clientAttachmentId: string; kind: string; contentType: string; size: number; originalName: string };
export type ChatMessage = { id: string; direction: string; kind: string; tag: string | null; text: string | null; sentAt: string; status: string; deliveredAt: string | null; readAt: string | null; authorName: string; failureReason: string | null; attachments: Attachment[];
  /** Comunicado Oficial y sus opciones (Bloqueante, Firma Digital). */
  official?: boolean; blocking?: boolean; signatureRequired?: boolean };
export type ChatPage = { items: ChatMessage[]; hasMore: boolean };
export type ConversationPage = { items: Conversation[]; nextCursor: string | null };
export type SendRequest = { clientRequestId: string; companyId: string; target: 'ALL' | 'FILTER' | 'AGENTS'; filter?: { clientId?: string; pointId?: string; postId?: string }; employeeIds?: string[]; mode: Mode; text: string; attachmentIds: string[];
  /**
   * Comunicado Oficial. Llegan a SGI Operador en el mensaje (official, blocking, signatureRequired, officialDocumentId):
   * blocking = la app queda bloqueada hasta abrir el PDF; signatureRequired = al abrir el PDF se firma digitalmente;
   * ambos = bloqueada hasta abrir el PDF y firmarlo. blocking y signatureRequired exigen un PDF adjunto.
   */
  official?: boolean; blocking?: boolean; signatureRequired?: boolean;
  /** Llenado automático: el PDF es la plantilla y cada destinatario recibe su copia con sus datos en estas posiciones. */
  pdfFields?: PdfField[] };
/** Datos del colaborador que Comando puede escribir en el PDF del Comunicado Oficial. */
export type PdfFieldKey = 'FULL_NAME' | 'IDENTIFICATION' | 'ROLE' | 'EMPLOYMENT_START' | 'COMPANY' | 'ISSUE_DATE' | 'SIGNATURE';
/** page desde 0; x, y: esquina superior izquierda del texto como fracción (0 a 1) de la página; size: puntos.
 *  SIGNATURE no se escribe en el PDF: x, y son el centro de la firma y viajan a SGI Operador (signaturePosition). */
export type PdfField = { field: PdfFieldKey; page: number; x: number; y: number; size: number };
export type SendResult = { messageId: string; mode: string; recipientsTotal: number; unreachable: { employeeId: string; fullName: string; reason: string }[]; conversations: { conversationId: string; employeeId: string }[] };
export type MessageDetail = { messageId: string; mode: string; target: string; text: string | null; deliveryStatus: string; counts: { total: number; sent: number; delivered: number; read: number; failed: number }; recipients: { chatMessageId: string; conversationId: string; fullName: string; status: string; failureReason: string | null}[]; attachments: Attachment[] };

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
  /** photoUrl ya es relativo a la base de la API; exige token, por eso va con binaryRequest y no con img src. */
  photo: (photoUrl: string) => binaryRequest(photoUrl),
  message: (id: string) => request<MessageDetail>(`${root}/messages/${encodeURIComponent(id)}`),
  changes: (cursor?: string) => request<{ cursor: string; conversationIds: string[]; newReplies: number }>(`${root}/changes${query({ cursor })}`),
  close: (id: string) => post<Detail>(`/conversations/${encodeURIComponent(id)}/close`, {}),
  /** Visor de «Configurar campos»: páginas del PDF subido, cada una como imagen, y la vista previa personalizada. */
  pdfPages: (id: string) => request<{ pages: number }>(`${root}/attachments/${encodeURIComponent(id)}/pages`),
  pdfPage: (id: string, page: number) => binaryRequest(`${root}/attachments/${encodeURIComponent(id)}/pages/${page}`),
  pdfPreview: (id: string, body: { fields: PdfField[]; employeeId?: string }) => binaryRequest(`${root}/attachments/${encodeURIComponent(id)}/preview`,
    { method: 'POST', body: JSON.stringify(body), headers: { 'Content-Type': 'application/json' } }),
  upload: async (companyId: string | undefined, files: File[], uploadBatchId: string, clientIds: string[]) => {
    const items = await Promise.all(files.map(async (file, index) => {
      const digest = await crypto.subtle.digest('SHA-256', await file.arrayBuffer());
      return { clientAttachmentId: clientIds[index], originalName: file.name, sha256: Array.from(new Uint8Array(digest), byte => byte.toString(16).padStart(2, '0')).join('') };
    }));
    const form = new FormData();
    form.append('metadata', JSON.stringify(companyId ? { companyId, uploadBatchId, items } : { uploadBatchId, items }));
    files.forEach((file, index) => form.append('files', file, `${clientIds[index]}.${file.name.split('.').at(-1)}`));
    return multipartRequest<Attachment[]>(`${root}/attachments`, form, { idempotencyKey: uploadBatchId });
  },
};

export function communicationError(error: unknown): string {
  return describeError(error, {
    forbidden: 'Su perfil no tiene acceso a Comunicación.',
    notFound: 'El servicio o recurso de Comunicación no está disponible en este ambiente.',
    unavailable: 'El servicio está temporalmente no disponible. Puede reintentar.',
    network: 'No se pudo contactar al servicio de Comunicación.',
  });
}

/** Modos que el usuario puede enviar. Sin allowedModes (backend anterior) se muestran los dos. Bidireccional primero. */
export function sendModes(access: Pick<Access, 'canSendOneWay' | 'allowedModes'> | null): Mode[] {
  const allowed = access?.allowedModes ?? (access?.canSendOneWay === false ? ['TWO_WAY'] : ['TWO_WAY', 'ONE_WAY']);
  return (['TWO_WAY', 'ONE_WAY'] as const).filter(mode => allowed.includes(mode));
}

/** Usuarios del selector UAT (sin IDENT) que pueden enviar un Comunicado Oficial: Presidente, Gerente General y Director Nacional de Operaciones. */
export const OFFICIAL_SENDERS: readonly UatUser[] = ['presidente', 'ggeneral', 'don'];

/**
 * El botón «Comunicado Oficial» se muestra solo si el backend lo permite (access.canSendOfficial, según el Rol de IDENT).
 * Con IDENT (usuarios de DHO) decide el backend; sin IDENT, además el usuario UAT debe ser uno de OFFICIAL_SENDERS.
 */
export function canSendOfficial(access: Pick<Access, 'canSendOfficial'> | null, ident: boolean = identEnabled(), user: UatUser = getUser()): boolean {
  return !!access?.canSendOfficial && (ident || OFFICIAL_SENDERS.includes(user));
}

/** Iniciales del avatar desde el nombre completo; agentName ya viene como "Apellido. I • Cargo". */
export function initials(name: string | null | undefined): string {
  return (name || '').split(/[\s.•]+/).filter(part => /\p{L}/u.test(part)).slice(0, 2).map(part => part[0].toLocaleUpperCase()).join('');
}
