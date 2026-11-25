import {useLayoutEffect, useRef, type ReactNode} from 'react';
import FeedbackNotice from './FeedbackNotice';
import './DataTable.css';

export type DataTableColumn<Row> = {
  id: string;
  header: string;
  cell: (row: Row) => ReactNode;
  align?: 'end';
  rowHeader?: boolean;
};

type Props<Row> = {
  caption: string;
  columns: readonly DataTableColumn<Row>[];
  rows: readonly Row[];
  getRowId: (row: Row) => string;
  emptyMessage: string;
  loadingMessage?: string;
  error?: string;
  onRetry?: () => void;
  onRowClick?: (row: Row, element: HTMLTableRowElement) => void;
  className?: string;
};

/** Contenedor, estados y semántica comunes. La página controla filtros y paginación. */
export default function DataTable<Row>({caption, columns, rows, getRowId, emptyMessage, loadingMessage, error, onRetry, onRowClick, className}: Props<Row>) {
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
        : <FeedbackNotice tone="info" message={loadingMessage || emptyMessage}/>}
    </div>;
  }

  return <div ref={scrollRef} className="cj-data-table__scroll" role="region" aria-label={`Tabla de ${caption}`} tabIndex={0}>
    <table className={`cj-data-table ${className ?? ''}`}>
      <caption className="sr-only">{caption}</caption>
      <thead><tr>{columns.map((column, index) => (
        <th key={column.id} ref={index === 0 ? firstHeader : undefined} scope="col" data-align={column.align}>{column.header}</th>
      ))}</tr></thead>
      <tbody>{rows.map(row => (
        <tr key={getRowId(row)} data-clickable={onRowClick ? '' : undefined} onClick={onRowClick ? event => {
          if (event.target instanceof Element && event.target.closest('button, a, input, select, textarea, label')) return;
          onRowClick(row, event.currentTarget);
        } : undefined}>{columns.map(column => {
          const Cell = column.rowHeader ? 'th' : 'td';
          return <Cell key={column.id} scope={column.rowHeader ? 'row' : undefined} data-align={column.align}>{column.cell(row)}</Cell>;
        })}</tr>
      ))}</tbody>
    </table>
  </div>;
}
