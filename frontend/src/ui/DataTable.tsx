import {useLayoutEffect, useRef, type ReactNode} from 'react';
import FeedbackNotice, {type FeedbackAction} from './FeedbackNotice';
import './DataTable.css';

export type DataTableColumn<Row> = {
  id: string;
  header: ReactNode;
  cell: (row: Row, index: number) => ReactNode;
  className?: string;
  mobileLabel?: string;
  align?: 'end';
  rowHeader?: boolean;
  sortDirection?: 'ascending' | 'descending';
};

type Props<Row> = {
  caption: string;
  columns: readonly DataTableColumn<Row>[];
  rows: readonly Row[];
  getRowId: (row: Row, index: number) => string | number;
  emptyMessage: string;
  emptyAction?: FeedbackAction;
  loadingMessage?: string;
  error?: string;
  onRetry?: () => void;
  onRowClick?: (row: Row, element: HTMLTableRowElement) => void;
  rowClassName?: (row: Row) => string | undefined;
  className?: string;
};

/** Contenedor, estados y semántica comunes. La página controla filtros y paginación. */
export default function DataTable<Row>({caption, columns, rows, getRowId, emptyMessage, emptyAction, loadingMessage, error, onRetry, onRowClick, rowClassName, className}: Props<Row>) {
  const scrollRef = useRef<HTMLDivElement>(null);
  const firstHeader = useRef<HTMLTableCellElement>(null);
  const hasTable = rows.length > 0 && !loadingMessage && !error;
  useLayoutEffect(() => {
    const scroll = scrollRef.current;
    const header = firstHeader.current;
    if (!scroll || !header) return;
    const measure = () => scroll.style.setProperty('--cj-table-sticky-w', `${Math.ceil(header.getBoundingClientRect().width)}px`);
    measure();
    if (typeof ResizeObserver === 'undefined') return;
    const observer = new ResizeObserver(measure);
    observer.observe(header);
    return () => observer.disconnect();
  }, [hasTable]);

  if (!hasTable) {
    return <div className="cj-data-table__feedback">
      {error
        ? <FeedbackNotice tone="error" message={error} action={onRetry ? {label: 'Reintentar', onClick: onRetry} : undefined}/>
        : <FeedbackNotice tone="info" message={loadingMessage || emptyMessage} action={loadingMessage ? undefined : emptyAction}/>}
    </div>;
  }

  return <div ref={scrollRef} className="cj-data-table__scroll" role="region" aria-label={`Tabla de ${caption}`} tabIndex={0}>
    <table className={`cj-data-table ${className ?? ''}`}>
      <caption className="sr-only">{caption}</caption>
      <thead><tr>{columns.map((column, index) => (
        <th key={column.id} ref={index === 0 ? firstHeader : undefined} scope="col"
          className={column.className} data-align={column.align} aria-sort={column.sortDirection}>{column.header}</th>
      ))}</tr></thead>
      <tbody>{rows.map((row, index) => (
        <tr key={getRowId(row, index)} className={rowClassName?.(row)} data-clickable={onRowClick ? '' : undefined} onClick={onRowClick ? event => {
          if (event.target instanceof Element && event.target.closest('button, a, input, select, textarea, label, summary')) return;
          onRowClick(row, event.currentTarget);
        } : undefined}>{columns.map(column => {
          const Cell = column.rowHeader ? 'th' : 'td';
          return <Cell key={column.id} className={column.className} scope={column.rowHeader ? 'row' : undefined}
            data-align={column.align} data-label={column.mobileLabel}>{column.cell(row, index)}</Cell>;
        })}</tr>
      ))}</tbody>
    </table>
  </div>;
}
