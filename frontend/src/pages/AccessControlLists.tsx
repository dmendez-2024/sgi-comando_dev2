import '@fontsource-variable/inter';
import '../ui/base.css';
import '../ui/OperationalPage.css';
import '../ui/RemainingPages.css';
import {DialogSurface} from '../ui/DialogSurface';
import SearchableSelect from '../components/SearchableSelect';
import { useEffect, useMemo, useRef, useState } from "react";
import {
  ArrowLeft,
  Download,
  Edit3,
  FileSpreadsheet,
  KeyRound,
  Plus,
  RefreshCcw,
  Search,
  ShieldAlert,
  ShieldCheck,
  Upload,
  UserPlus,
  X,
  Check,
  CheckCircle2,
  ChevronDown,
  ImagePlus,
  CalendarPlus,
  ShieldX,
} from "lucide-react";
import { api, ApiError } from "../api";
import TablePagination, {PAGE_SIZE} from "../components/TablePagination";
import { ImageCarousel } from "../components/ImageCarousel";

type Point = { id: string; code: string; name: string };
type Entry = {
  id: string;
  clientId: string;
  listType: "WHITE" | "BLACK";
  objectType: string;
  identification: string;
  lastNames: string;
  firstNames: string;
  accreditation: string;
  organizationalReference?: string;
  validFrom: string;
  validUntil: string;
  status: "ACTIVE" | "INACTIVE";
  effectiveStatus: "VALID" | "EXPIRING" | "EXPIRED" | "SCHEDULED" | "INACTIVE";
  observations?: string;
  hasPhoto: boolean;
  hasQr: boolean;
  pointIds: string[];
  revocations: {pointId:string;revokedAt:string;revokedBy:string;reason:string}[];
  points: Point[];
};
type PointContext = {
  pointId: string;
  pointName: string;
  clientId: string;
  clientName: string;
};
type Draft = {
  id?: string;
  identification: string;
  lastNames: string;
  firstNames: string;
  accreditation: string;
  organizationalReference: string;
  validFrom: string;
  validUntil: string;
  status: "ACTIVE" | "INACTIVE";
  observations: string;
  pointIds: string[];
  photoBase64?: string;
  photoContentType?: string;
  photoFilename?: string;
};
const today = () => new Intl.DateTimeFormat("en-CA", { timeZone: "America/Guayaquil", year: "numeric", month: "2-digit", day: "2-digit" }).format(new Date());
const dayAfter = (value: string) => {
  const date = new Date(`${value}T00:00:00Z`);
  date.setUTCDate(date.getUTCDate() + 1);
  return date.toISOString().slice(0, 10);
};
const empty = (pointId: string): Draft => ({
  identification: "",
  lastNames: "",
  firstNames: "",
  accreditation: "Visitante",
  organizationalReference: "",
  validFrom: today(),
  validUntil: "",
  status: "ACTIVE",
  observations: "",
  pointIds: [pointId],
});
const labels: Record<Entry["effectiveStatus"], string> = {
  VALID: "Vigente",
  EXPIRING: "Por vencer",
  EXPIRED: "Vencida",
  SCHEDULED: "Programada",
  INACTIVE: "Inactiva",
};
const importErrorMessage = (error: unknown, fallback: string) => {
  if (!(error instanceof ApiError)) return fallback;
  try {
    const body = JSON.parse(error.body);
    return body.message || body.details || body.error || fallback;
  } catch {
    return error.body && !error.body.trim().startsWith("<") ? error.body : fallback;
  }
};

export default function AccessControlLists({
  point,
  listType,
  onBack,
}: {
  point: PointContext;
  listType: "WHITE" | "BLACK";
  onBack: () => void;
}) {
  const white = listType === "WHITE";
  const [rows, setRows] = useState<Entry[]>([]),
    [points, setPoints] = useState<Point[]>([]),
    [loading, setLoading] = useState(true),
    [error, setError] = useState(""),
    [notice, setNotice] = useState("");
  const [q, setQ] = useState(""),
    [pointFilter, setPointFilter] = useState(""),
    [statusFilter, setStatusFilter] = useState("");
  const [accreditationFilter, setAccreditationFilter] = useState("");
  const [createdFrom, setCreatedFrom] = useState("");
  const [createdUntil, setCreatedUntil] = useState("");
  const [accreditations, setAccreditations] = useState<string[]>([]);
  const [sharedPoints, setSharedPoints] = useState<Point[]>([]);
  const [total, setTotal] = useState(0);
  const [page, setPage] = useState(0);
  const [pageSize,setPageSize] = useState(PAGE_SIZE);
  const loadRevision = useRef(0);
  const [applied, setApplied] = useState<Record<string,string>>({});
  const [searchedPointFilter, setSearchedPointFilter] = useState("");
  const [downloadingPdf, setDownloadingPdf] = useState(false);
  const [drawer, setDrawer] = useState(false),
    [mode, setMode] = useState<"individual" | "file">("individual"),
    [draft, setDraft] = useState<Draft>(() => empty(point.pointId)),
    [saving, setSaving] = useState(false),
    [formError, setFormError] = useState(""),
    [pointsOpen, setPointsOpen] = useState(false);
  const [revoking, setRevoking] = useState<Entry | null>(null);
  const [importFile, setImportFile] = useState<File | null>(null);
  const [importPhotos, setImportPhotos] = useState<File[]>([]);
  const [importPhotoPreviews, setImportPhotoPreviews] = useState<{name:string;url:string}[]>([]);
  const [existingPhotoUrl, setExistingPhotoUrl] = useState("");
  const [photoViewer, setPhotoViewer] = useState(false);
  const [revocationReason, setRevocationReason] = useState("");
  const [revocationError, setRevocationError] = useState("");
  const [submittingRevocation, setSubmittingRevocation] = useState(false);
  const title = white ? "Lista Blanca" : "Lista Negra";
  useEffect(() => {
    const previews = importPhotos.slice(0, 6).map(file => ({name:file.name,url:URL.createObjectURL(file)}));
    setImportPhotoPreviews(previews);
    return () => previews.forEach(item => URL.revokeObjectURL(item.url));
  }, [importPhotos]);
  const load = async (filters: Record<string,string> = applied, requestedPage = page, requestedSize = pageSize):Promise<void> => {
    const revision=++loadRevision.current;
    setLoading(true);
    setError("");
    try {
      const [entries, available, names, shared] = await Promise.all([
        api.accessControlEntries(point.clientId, listType, {
          pointId: point.pointId,
          ...filters,
          page: String(requestedPage),
          size: String(requestedSize),
        }),
        api.accessControlPoints(point.clientId),
        api.accessControlAccreditations(point.clientId, listType, point.pointId),
        api.accessControlSharedPoints(point.clientId, listType, point.pointId),
      ]);
      if(revision!==loadRevision.current)return;
      const last=Math.max(0,Math.ceil(entries.total/requestedSize)-1);
      if(requestedPage>last){await load(filters,last,requestedSize);return}
      setRows(entries.items);
      setTotal(entries.total);
      setPage(entries.page);
      setPoints(available);
      setAccreditations(names);
      setSharedPoints(shared);
    } catch (e) {
      if(revision!==loadRevision.current)return;
      setError(
        e instanceof ApiError ? e.body : "No fue posible consultar la lista.",
      );
    } finally {
      if(revision===loadRevision.current)setLoading(false);
    }
  };
  useEffect(() => {
    void load({}, 0);
    return()=>{loadRevision.current++};
  }, [listType, point.clientId, point.pointId]);
  useEffect(() => {
    const row=draft.id?rows.find(item=>item.id===draft.id):null;
    if(!drawer||!row?.hasPhoto){setExistingPhotoUrl("");return;}
    let cancelled=false;let url="";setExistingPhotoUrl("");
    api.accessControlPhoto(row.id).then(blob=>{if(cancelled)return;url=URL.createObjectURL(blob);setExistingPhotoUrl(url)}).catch(()=>{if(!cancelled)setExistingPhotoUrl("")});
    return ()=>{cancelled=true;if(url)URL.revokeObjectURL(url)};
  },[drawer,draft.id,rows]);
  // El visor pertenece al formulario abierto: se cierra junto con el panel.
  useEffect(()=>{if(!drawer)setPhotoViewer(false)},[drawer]);
  const photoSrc = draft.photoBase64 || existingPhotoUrl;
  const search = () => {
    if (createdFrom && createdUntil && createdUntil < createdFrom) {
      setError("La fecha final no puede ser anterior a la inicial.");
      return;
    }
    const filters = {q:q.trim(),status:statusFilter,accreditation:accreditationFilter,createdFrom,createdUntil,sharedPointId:pointFilter};
    setApplied(filters);
    setSearchedPointFilter(pointFilter);
    void load(filters, 0);
  };
  const downloadPdf = async () => {
    if (downloadingPdf) return;
    setDownloadingPdf(true);setError("");
    try {
      const blob=await api.accessControlQrPdf(point.clientId,point.pointId,{...applied,sharedPointId:searchedPointFilter});
      const url=URL.createObjectURL(blob);
      const anchor=document.createElement("a");anchor.href=url;anchor.download=`QR-lista-blanca-${point.pointName}-${today()}.pdf`;anchor.click();
      URL.revokeObjectURL(url);
    } catch(e) {
      setError(e instanceof ApiError ? e.body : "No fue posible descargar los códigos QR.");
    } finally {setDownloadingPdf(false);}
  };
  const openNew = () => {
    setNotice("");
    setDraft(empty(point.pointId));
    setFormError("");
    setPointsOpen(false);
    setMode("individual");
    setImportFile(null);setImportPhotos([]);
    setDrawer(true);
  };
  const edit = (row: Entry) => {
    setNotice("");
    setFormError("");
    setPointsOpen(false);
    setDraft({
      id: row.id,
      identification: row.identification,
      lastNames: row.lastNames,
      firstNames: row.firstNames,
      accreditation: row.accreditation,
      organizationalReference: row.organizationalReference ?? "",
      validFrom: row.validFrom,
      validUntil: row.validUntil,
      status: row.status,
      observations: row.observations ?? "",
      pointIds: row.pointIds,
    });
    setMode("individual");
    setDrawer(true);
  };
  const renew = (row: Entry) => {
    setNotice("");
    setFormError("");
    setPointsOpen(false);
    setDraft({
      identification: row.identification,
      lastNames: row.lastNames,
      firstNames: row.firstNames,
      accreditation: row.accreditation,
      organizationalReference: row.organizationalReference ?? "",
      validFrom: row.validUntil >= today() ? dayAfter(row.validUntil) : today(),
      validUntil: "",
      status: "ACTIVE",
      observations: "",
      pointIds: row.revocations?.some(item => item.pointId === point.pointId) ? [...row.pointIds, point.pointId] : row.pointIds,
    });
    setMode("individual");
    setDrawer(true);
  };
  const revokePoint = async () => {
    if (!revoking || !revocationReason.trim() || submittingRevocation) return;
    setSubmittingRevocation(true);
    setRevocationError("");
    try {
      await api.revokeAccessControlPoint(revoking.id, point.pointId, revocationReason.trim());
      setNotice(`Se retiró la autorización de ${revoking.firstNames} ${revoking.lastNames} en ${point.pointName}.`);
      setRevoking(null);
      setRevocationReason("");
      await load();
    } catch (e) {
      setRevocationError(e instanceof ApiError ? e.body : "No fue posible retirar la autorización.");
    } finally {
      setSubmittingRevocation(false);
    }
  };
  const valid = useMemo(
    () =>
      draft.identification.trim() &&
      draft.lastNames.trim() &&
      draft.firstNames.trim() &&
      draft.accreditation.trim() &&
      draft.validFrom &&
      draft.validUntil &&
      draft.pointIds.length > 0,
    [draft],
  );
  const save = async () => {
    if (!valid || saving) return;
    setSaving(true);
    setFormError("");
    try {
      const body = {
        ...draft,
        clientId: point.clientId,
        listType,
        objectType: "PAX",
      };
      const saved = draft.id
        ? await api.updateAccessControlEntry(draft.id, body)
        : await api.createAccessControlEntry(body);
      setDrawer(false);
      setNotice(
        `${saved.firstNames} ${saved.lastNames} se guardó correctamente en ${title}.`,
      );
      await load();
    } catch (e) {
      setFormError(
        e instanceof ApiError ? e.body : "No fue posible guardar el registro.",
      );
    } finally {
      setSaving(false);
    }
  };
  const photo = (file?: File) => {
    if (!file) return;
    if (file.size > 5 * 1024 * 1024) {
      setFormError("La fotografía no puede superar 5 MB.");
      return;
    }
    if (!["image/jpeg", "image/png", "image/webp"].includes(file.type)) {
      setFormError("Seleccione una fotografía JPG, PNG o WebP.");
      return;
    }
    setFormError("");
    const reader = new FileReader();
    reader.onload = () =>
      setDraft((current) => ({
        ...current,
        photoBase64: String(reader.result),
        photoContentType: file.type,
        photoFilename: file.name,
      }));
    reader.readAsDataURL(file);
  };
  const downloadTemplate = async () => {
    setFormError("");
    try{
      const blob=await api.accessControlTemplate(point.clientId,listType,point.pointId);
      const url=URL.createObjectURL(blob);const link=document.createElement("a");link.href=url;
      link.download=`plantilla-${white?"lista-blanca":"lista-negra"}.xlsx`;link.click();URL.revokeObjectURL(url);
    }catch(e){setFormError(importErrorMessage(e,"No fue posible descargar la plantilla."))}
  };
  const selectImportFile = (file: File | null) => {
    setFormError("");
    if (file && (!file.name.toLowerCase().endsWith(".xlsx") || file.size > 2 * 1024 * 1024)) {
      setImportFile(null);
      setFormError("Seleccione un archivo Excel .xlsx de máximo 2 MB.");
      return;
    }
    setImportFile(file);
  };
  const selectImportPhotos = (files: File[]) => {
    setFormError("");
    if (files.length > 500 || files.some(file => !["image/jpeg","image/png","image/webp"].includes(file.type) || file.size > 5 * 1024 * 1024) || files.reduce((sum,file) => sum + file.size,0) > 25 * 1024 * 1024) {
      setImportPhotos([]);
      setFormError("Adjunte hasta 500 fotos JPG, PNG o WebP; máximo 5 MB por foto y 25 MB en total.");
      return;
    }
    const identities = files.map(file => file.name.replace(/\.[^.]+$/,"").replace(/[^A-Za-z0-9]/g,"").toUpperCase());
    if (new Set(identities).size !== identities.length || identities.some(value => !value)) {
      setImportPhotos([]);
      setFormError("Cada foto debe llamarse con la identificación de una persona y no puede haber dos fotos para la misma identificación.");
      return;
    }
    setImportPhotos(files);
  };
  const importEntries = async () => {
    if(!importFile||saving)return;
    setSaving(true);setFormError("");
    try{
      const result=await api.accessControlImport(point.clientId,listType,point.pointId,importFile,importPhotos);
      setDrawer(false);setNotice(`${result.imported} ${result.imported===1?"persona importada":"personas importadas"} correctamente en ${title}.`);
      await load();
    }catch(e){setFormError(importErrorMessage(e,"No fue posible importar el archivo. Revise las filas de la plantilla."))}
    finally{setSaving(false)}
  };
  const downloadQr = async (row: Entry) => {
    try {
      const blob = await api.accessControlQr(row.id);
      const url = URL.createObjectURL(blob);
      const link = document.createElement("a");
      link.href = url;
      link.download = `QR-${row.identification}.png`;
      link.click();
      URL.revokeObjectURL(url);
    } catch (e) {
      setError(
        e instanceof ApiError ? e.body : "No fue posible descargar el QR.",
      );
    }
  };
  const togglePoint = (id: string) =>
    setDraft((current) => ({
      ...current,
      pointIds: current.pointIds.includes(id)
        ? current.pointIds.filter((value) => value !== id)
        : [...current.pointIds, id],
    }));
  const selectedPoints = points.filter((item) =>
    draft.pointIds.includes(item.id),
  );
  useEffect(() => {
    if (
      pointFilter &&
      !sharedPoints.some((item) => item.id === pointFilter)
    ) {
      setPointFilter("");
    }
  }, [pointFilter, sharedPoints]);
  return (
    <div className="acl-page nov-page cj-pilot ux-remaining-pilot">
      <div className="acl-breadcrumb">
        <button type="button" onClick={onBack}>
          <ArrowLeft size={15} />
          Control de Accesos
        </button>
        <span>/</span>
        <b>{title}</b>
      </div>
      <header className="acl-header">
        <span className={white ? "white" : "black"}>
          {white ? <ShieldCheck /> : <ShieldAlert />}
        </span>
        <div>
          <h2>{title}</h2>
          <p>
            {white
              ? "Personas autorizadas para el acceso."
              : "Personas con acceso restringido o sujetas a revisión."}
          </p>
        </div>
        <div className="acl-header-actions">
          <button type="button"
            className="ghost"
            onClick={() => {
              openNew();
              setMode("file");
            }}
          >
            <Upload size={16} />
            Importar
          </button>
          <button type="button" className="primary" onClick={openNew}>
            <Plus size={16} />
            {white ? "Nueva autorización" : "Nueva restricción"}
          </button>
        </div>
      </header>
      {!white && (
        <div className="acl-error">
          Los puntos seleccionados definen exactamente dónde la persona tiene
          prohibido el ingreso. Ante coincidencia, la Lista Negra prevalece
          sobre la Lista Blanca.
        </div>
      )}
      {notice && (
        <div className="posts-notice">
          <CheckCircle2 size={15} />
          <span>{notice}</span>
        </div>
      )}
      {error && <div className="acl-error">{error}</div>}
      <section className="acl-filters">
        <label>
          <Search size={17} />
          <input
            value={q}
            onChange={(e) => setQ(e.target.value)}
            placeholder="Buscar por identificación o nombre…"
          />
        </label>
        <SearchableSelect className="nov-field" ariaLabel={"Puntos autorizados"} value={String((pointFilter)??'')} onChange={selectedValue=>setPointFilter(selectedValue)} showSearch={true} options={[({value:String(""),label:["Todos los accesos de ",(point.pointName)].join('')}),...(sharedPoints.map((item) => (
            ({value:String(item.id),label:["También con acceso a ",(item.name)].join('')})
          )))]}/>
        <SearchableSelect className="nov-field" ariaLabel={"Estado"} value={String((statusFilter)??'')} onChange={selectedValue=>setStatusFilter(selectedValue)} showSearch={false} options={[({value:String(""),label:"Todos los estados"}),({value:String("ACTIVE"),label:"Activos"}),({value:String("INACTIVE"),label:"Inactivos"})]}/>
        {white && <SearchableSelect className="nov-field" ariaLabel={"Acreditación"} value={String((accreditationFilter)??'')} onChange={selectedValue=>setAccreditationFilter(selectedValue)} showSearch={true} options={[({value:String(""),label:"Todas las acreditaciones"}),...(accreditations.map(name=>({value:String(name),label:(name)})))]}/>}
        {white && <div className="acl-date-filter">
          <span>Fecha de creación</span>
          <label>Desde<input aria-label="Fecha de creación desde" type="date" value={createdFrom} onChange={e=>setCreatedFrom(e.target.value)} /></label>
          <label>Hasta<input aria-label="Fecha de creación hasta" type="date" min={createdFrom} value={createdUntil} onChange={e=>setCreatedUntil(e.target.value)} /></label>
        </div>}
        <button type="button" onClick={search}>
          <RefreshCcw size={16} />
          Buscar
        </button>
        {white && <button type="button" className="acl-pdf-button" disabled={loading||downloadingPdf} onClick={()=>void downloadPdf()}>
          <Download size={16}/>{downloadingPdf?"Generando PDF…":"Descargar QR en PDF"}
        </button>}
      </section>
      <section className="acl-table-card">
        <h3>
          {white ? "Autorizaciones" : "Restricciones"} ({total})
        </h3>
        <div className="acl-table-wrap">
          <table><caption className="sr-only">{white?'Autorizaciones de la lista blanca':'Restricciones de la lista negra'}</caption>
            <thead>
              <tr>
                <th>Identificación</th>
                <th>Apellidos y nombres</th>
                <th>Acreditación</th>
                <th>Puntos</th>
                <th>Vigencia</th>
                <th>Estado</th>
                {white && <th>QR</th>}
                <th>Acciones</th>
              </tr>
            </thead>
            <tbody>
              {!loading &&
                rows.map((row) => (
                  <tr key={row.id}>
                    <td>
                      <b>{row.identification}</b>
                    </td>
                    <td>
                      {row.lastNames} {row.firstNames}
                    </td>
                    <td>{row.accreditation}</td>
                    <td>
                      <div className="acl-tags">
                        {row.points.map((item) => (
                          <span key={item.id}>{item.name}</span>
                        ))}
                        {row.revocations?.filter(item => item.pointId === point.pointId).map(item => (
                          <span key={item.pointId} title={`Retirada el ${new Date(item.revokedAt).toLocaleString("es-EC", {timeZone:"America/Guayaquil"})} por ${item.revokedBy}. Motivo: ${item.reason}`}>Retirada de {point.pointName}</span>
                        ))}
                      </div>
                    </td>
                    <td>
                      {row.validFrom} — {row.validUntil}
                    </td>
                    <td>
                      <span
                        className={`acl-state ${row.effectiveStatus.toLowerCase()}`}
                      >
                        {row.revocations?.some(item => item.pointId === point.pointId) ? "Retirada" : labels[row.effectiveStatus]}
                      </span>
                    </td>
                    {white && (
                      <td>
                        {row.hasQr && !row.revocations?.some(item => item.pointId === point.pointId) ? (
                          <button type="button"
                            className="icon"
                            title="Descargar QR"
                            onClick={() => void downloadQr(row)}
                          >
                            <Download size={16} />
                          </button>
                        ) : (
                          "—"
                        )}
                      </td>
                    )}
                    <td>
                      <button type="button"
                        className="icon"
                        title="Editar"
                        onClick={() => edit(row)}
                      >
                        <Edit3 size={16} />
                      </button>
                      <button type="button"
                        className="icon"
                        title="Crear una nueva vigencia"
                        onClick={() => renew(row)}
                      >
                        <CalendarPlus size={16} />
                      </button>
                      {white && row.pointIds.includes(point.pointId) && (
                        <button type="button"
                          className="icon acl-revoke-action"
                          title={`Retirar autorización de ${point.pointName}`}
                          aria-label={`Retirar autorización de ${point.pointName} a ${row.firstNames} ${row.lastNames}`}
                          onClick={() => { setRevoking(row); setRevocationReason(""); setRevocationError(""); }}
                        >
                          <ShieldX size={16} /> Retirar autorización
                        </button>
                      )}
                    </td>
                  </tr>
                ))}
            </tbody>
          </table>
          {loading && <div className="acl-empty">Consultando registros…</div>}
          {!loading && !rows.length && (
            <div className="acl-empty">
              No hay registros con los filtros aplicados.
            </div>
          )}
        </div>
        <TablePagination total={total} page={page} size={pageSize} loading={loading} onChange={(next) => void load(applied, next)} onSizeChange={size=>{setPageSize(size);setPage(0);void load(applied,0,size)}} />
      </section>
      {revoking && (
        <>
          <div className="acl-overlay" onClick={() => !submittingRevocation && setRevoking(null)} />
          <DialogSurface as="section" className="acl-revoke-dialog" aria-labelledby="acl-revoke-title" onClose={()=>{if(!submittingRevocation)setRevoking(null)}}>
            <h2 id="acl-revoke-title">Retirar autorización</h2>
            <p>Se retirará el acceso de <strong>{revoking.firstNames} {revoking.lastNames}</strong> únicamente a <strong>{point.pointName}</strong>. Los demás puntos conservarán su autorización y el QR de la persona no se revocará.</p>
            <label>Motivo del retiro *
              <textarea maxLength={500} value={revocationReason} onChange={e => setRevocationReason(e.target.value)} placeholder="Indique por qué se retira la autorización en este punto" />
            </label>
            {revocationError && <div className="acl-form-error" role="alert">{revocationError}</div>}
            <footer>
              <button type="button" className="ghost" disabled={submittingRevocation} onClick={() => setRevoking(null)}>Cancelar</button>
              <button type="button" className="primary" disabled={!revocationReason.trim() || submittingRevocation} onClick={() => void revokePoint()}>{submittingRevocation ? "Retirando…" : "Retirar autorización"}</button>
            </footer>
          </DialogSurface>
        </>
      )}
      {drawer && (
        <>
          <div
            className="acl-overlay"
            onClick={() => !saving && setDrawer(false)}
          />
          <DialogSurface as="aside" className="acl-drawer" label={draft.id?"Editar registro":white?"Nueva autorización":"Nueva restricción"} onClose={()=>{if(!saving)setDrawer(false)}}>
            <header>
              <div>
                <h2>
                  {draft.id
                    ? "Editar"
                    : white
                      ? "Nueva autorización"
                      : "Nueva restricción"}
                </h2>
                <p>
                  {white
                    ? "Registra una persona en Lista Blanca."
                    : "Registra una persona en Lista Negra."}
                </p>
              </div>
              <button type="button" className="icon" aria-label="Cerrar registro de acceso" disabled={saving} onClick={() => setDrawer(false)}>
                <X />
              </button>
            </header>
            <div className="acl-tabs">
              <button type="button"
                className={mode === "individual" ? "active" : ""}
                onClick={() => setMode("individual")}
              >
                <UserPlus size={16} />
                Registro individual
              </button>
              <button type="button"
                className={mode === "file" ? "active" : ""}
                onClick={() => setMode("file")}
              >
                <FileSpreadsheet size={16} />
                Carga por archivo
              </button>
            </div>
            {mode === "file" ? (
              <div className="acl-import">
                <h3>Importar personas</h3>
                <p>Complete el Excel y adjúntelo aquí. Puede importar hasta 500 personas de una vez.</p>
                <div className="acl-import-step">
                  <strong><span>1</span> Prepara el Excel</strong>
                  <p>Descargue la plantilla y complete las columnas marcadas con *. <b>Observaciones es opcional.</b> {white?<>Los registros se asignarán automáticamente a <b>{point.pointName}</b>; no tendrás que escribir el Punto en el Excel.</>:<>Si dejas «Puntos permitidos» vacío, se usará {point.pointName}.</>} Todos los registros se crearán <b>activos</b>.</p>
                  <button type="button" onClick={()=>void downloadTemplate()}><Download size={16}/>Descargar plantilla Excel</button>
                </div>
                <div className="acl-import-step">
                  <strong><span>2</span> Seleccione el archivo</strong>
                  <label className="acl-import-file"><FileSpreadsheet size={17}/><span>{importFile?"Cambiar archivo Excel":"Elegir archivo Excel .xlsx"}</span><input type="file" accept=".xlsx,application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" onChange={e=>selectImportFile(e.target.files?.[0]??null)}/></label>
                  {importFile&&<div className="acl-import-selected"><FileSpreadsheet size={19}/><span title={importFile.name}>{importFile.name}<small>{(importFile.size/1024).toFixed(0)} KB</small></span><button type="button" aria-label="Quitar archivo Excel" onClick={()=>setImportFile(null)}><X size={15}/></button></div>}
                </div>
                <div className="acl-import-step">
                  <strong><span>3</span> Añade fotos <em>(opcional)</em></strong>
                  <p>Nombra cada imagen con la identificación de la persona. Por ejemplo, para la identificación <b>0912345678</b>, seleccione <b>0912345678.jpg</b>. El sistema la asociará automáticamente.</p>
                  <label className="acl-import-file"><ImagePlus size={17}/><span>{importPhotos.length?"Cambiar fotografías":"Elegir fotografías"}</span><input type="file" multiple accept="image/jpeg,image/png,image/webp" onChange={e=>selectImportPhotos(Array.from(e.target.files??[]))}/></label>
                  {importPhotos.length>0&&<><div className="acl-import-photo-count"><Check size={15}/>{importPhotos.length} foto{importPhotos.length===1?"":"s"} seleccionada{importPhotos.length===1?"":"s"}<button type="button" onClick={()=>setImportPhotos([])}>Quitar todas</button></div><div className="acl-import-previews">{importPhotoPreviews.map(item=><div key={item.name}><img src={item.url} alt={`Vista previa de ${item.name}`}/><span title={item.name}>{item.name}</span></div>)}</div>{importPhotos.length>6&&<small>Y {importPhotos.length-6} fotos más.</small>}</>}
                </div>
              </div>
            ) : (
              <div className="acl-form">
                <div className="two">
                  <label>
                    Identificación *
                    <input
                      value={draft.identification}
                      disabled={Boolean(draft.id)}
                      title={draft.id ? "La identificación no puede modificarse" : undefined}
                      onChange={(e) =>
                        setDraft({ ...draft, identification: e.target.value })
                      }
                    />
                  </label>
                  <label>
                    Acreditación *
                    <input
                      value={draft.accreditation}
                      onChange={(e) =>
                        setDraft({ ...draft, accreditation: e.target.value })
                      }
                    />
                  </label>
                </div>
                <label>
                  Organización / área / cargo (opcional)
                  <input
                    placeholder="Ej. Finanzas, Analista de Seguridad o Proveedor S.A."
                    value={draft.organizationalReference}
                    onChange={(e) =>
                      setDraft({
                        ...draft,
                        organizationalReference: e.target.value,
                      })
                    }
                  />
                </label>
                <div className="two">
                  <label>
                    Apellidos *
                    <input
                      value={draft.lastNames}
                      onChange={(e) =>
                        setDraft({ ...draft, lastNames: e.target.value })
                      }
                    />
                  </label>
                  <label>
                    Nombres *
                    <input
                      value={draft.firstNames}
                      onChange={(e) =>
                        setDraft({ ...draft, firstNames: e.target.value })
                      }
                    />
                  </label>
                </div>
                <div className="acl-point-picker">
                  <span>{white ? "Puntos permitidos" : "Puntos restringidos"} *</span>
                  <button
                    type="button"
                    className="acl-point-trigger"
                    aria-expanded={pointsOpen}
                    onClick={() => setPointsOpen((current) => !current)}
                  >
                    <span>
                      {selectedPoints.length
                        ? `${selectedPoints.length} punto${selectedPoints.length === 1 ? "" : "s"} seleccionado${selectedPoints.length === 1 ? "" : "s"}`
                        : "Seleccione uno o varios puntos"}
                    </span>
                    <ChevronDown size={16} />
                  </button>
                  {selectedPoints.length > 0 && (
                    <div className="acl-selected-points">
                      {selectedPoints.map((item) => (
                        <span key={item.id}>
                          {item.name}
                          <button
                            type="button"
                            title={`Quitar ${item.name}`}
                            onClick={() => togglePoint(item.id)}
                          >
                            <X size={12} />
                          </button>
                        </span>
                      ))}
                    </div>
                  )}
                  {pointsOpen && (
                    <div className="acl-point-options">
                      {points.map((item) => {
                        const selected = draft.pointIds.includes(item.id);
                        return (
                          <button
                            type="button"
                            className={selected ? "selected" : ""}
                            key={item.id}
                            onClick={() => togglePoint(item.id)}
                          >
                            <span className="acl-option-check">
                              {selected && <Check size={13} />}
                            </span>
                            <span>{item.name}</span>
                          </button>
                        );
                      })}
                    </div>
                  )}
                </div>
                <div className="two">
                  <label>
                    Inicio de vigencia *
                    <input
                      type="date"
                      value={draft.validFrom}
                      onChange={(e) =>
                        setDraft({ ...draft, validFrom: e.target.value })
                      }
                    />
                  </label>
                  <label>
                    Fin de vigencia *
                    <input
                      type="date"
                      min={draft.validFrom}
                      value={draft.validUntil}
                      onChange={(e) =>
                        setDraft({ ...draft, validUntil: e.target.value })
                      }
                    />
                  </label>
                </div>
                <div className="two">
                  <label>
                    Estado *
                    <SearchableSelect className="nov-field" ariaLabel={"Estado del registro"} value={String((draft.status)??'')} onChange={selectedValue=>setDraft({
                          ...draft,
                          status: selectedValue as Draft["status"],
                        })} showSearch={false} options={[({value:String("ACTIVE"),label:"Activo"}),({value:String("INACTIVE"),label:"Inactivo"})]}/>
                  </label>
                  <label>
                    Fotografía (opcional)
                    <span className={`acl-photo-with-preview${white?" acl-photo-wide":""}`}><span className="acl-photo-picker">
                      <input
                        type="file"
                        accept="image/jpeg,image/png,image/webp"
                        onChange={(e) => photo(e.target.files?.[0])}
                      />
                      <ImagePlus size={18} />
                      <span>
                        <b>{draft.photoFilename || "Seleccionar fotografía"}</b>
                        <small>JPG, PNG o WebP · máximo 5 MB</small>
                      </span>
                    </span>{photoSrc?<button type="button" className="acl-photo-preview acl-photo-preview-button" aria-label="Ver fotografía" aria-haspopup="dialog" onClick={e=>{e.preventDefault();setPhotoViewer(true)}}><img src={photoSrc} alt="Vista previa de la fotografía"/></button>:<span className="acl-photo-preview empty"><ImagePlus size={20}/></span>}</span>
                  </label>
                </div>
                <label>
                  Observaciones
                  <textarea
                    maxLength={1000}
                    value={draft.observations}
                    onChange={(e) =>
                      setDraft({ ...draft, observations: e.target.value })
                    }
                  />
                  <small>{draft.observations.length}/1000</small>
                </label>
                {white && (
                  <div className="acl-qr-note">
                    <KeyRound size={19} />
                    <span>
                      Al crear el registro se generará un QR individual,
                      revocable y sin datos personales visibles.
                    </span>
                  </div>
                )}
                {formError && (
                  <div className="acl-form-error" role="alert">
                    {formError}
                  </div>
                )}
              </div>
            )}
            {mode === "file" && formError && <div className="acl-import-feedback" role="alert"><ShieldAlert size={18}/><span>{formError}</span></div>}
            <footer>
              <button type="button" className="ghost" onClick={() => setDrawer(false)}>
                Cancelar
              </button>
              {mode === "individual" && (
                <button type="button"
                  className="primary"
                  disabled={!valid || saving}
                  onClick={() => void save()}
                >
                  {saving ? "Guardando…" : "Guardar registro"}
                </button>
              )}
              {mode === "file" && <button type="button" className="primary" disabled={!importFile||saving} onClick={()=>void importEntries()}>{saving?"Importando…":"Importar registros"}</button>}
            </footer>
          </DialogSurface>
          {photoViewer && photoSrc && (
            <ImageCarousel
              images={[{ id: "acl-photo", src: photoSrc, mime: draft.photoContentType, fit: "contain", label: [draft.firstNames, draft.lastNames].filter(Boolean).join(" ") || "Fotografía" }]}
              index={0}
              onIndexChange={() => undefined}
              onClose={() => setPhotoViewer(false)}
              title="Fotografía del registro"
            />
          )}
        </>
      )}
    </div>
  );
}
