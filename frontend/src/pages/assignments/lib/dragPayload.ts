import type {DragPayload} from '../types';

type TransferPayload = Pick<DataTransfer, 'getData' | 'setData'> & {effectAllowed: DataTransfer['effectAllowed']};

function isDragPayload(value: unknown): value is DragPayload {
  if (!value || typeof value !== 'object') return false;
  const payload = value as Record<string, unknown>;
  return typeof payload.employeeId === 'string' && payload.employeeId.trim().length > 0 &&
    (payload.sourceAssignmentId === undefined ||
      (typeof payload.sourceAssignmentId === 'string' && payload.sourceAssignmentId.trim().length > 0));
}

export function writeDragPayload(payload: DragPayload, dataTransfer: TransferPayload): void {
  const serialized = JSON.stringify(payload);
  dataTransfer.effectAllowed = 'copy';
  dataTransfer.setData('application/json', serialized);
  dataTransfer.setData('text/plain', serialized);
}

export function readDragPayload(localPayload: DragPayload | null, dataTransfer: Pick<DataTransfer, 'getData'>): DragPayload {
  if (isDragPayload(localPayload)) return localPayload;

  for (const type of ['application/json', 'text/plain']) {
    try {
      const raw = dataTransfer.getData(type);
      if (!raw) continue;
      const parsed: unknown = JSON.parse(raw);
      if (isDragPayload(parsed)) return parsed;
    } catch {
      // Prueba el siguiente formato; el manejador del Drop presenta un único mensaje si ambos fallan.
    }
  }

  throw new Error('El arrastre no contiene un colaborador válido.');
}
