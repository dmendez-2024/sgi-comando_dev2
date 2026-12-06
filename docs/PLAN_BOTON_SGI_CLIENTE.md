# Botón "Abrir en SGI Cliente" en Servicios → Operación (paso a paso)

**Estado:** propuesta, sin implementar · **Fecha:** 2026-12-02

**Objetivo.** En SGI Comando, pantalla **Servicios → Operación**, agregar junto al botón **Actualizar** un botón que abra SGI Cliente (SGI_CCC) en **otra pestaña**, con la sesión ya iniciada y el **cliente del punto que se está viendo** ya seleccionado.

| Pieza | Dónde |
|---|---|
| Pantalla de Comando | `frontend/src/pages/OperationPage.tsx`, línea 151 (`opr-title`, botón `Actualizar`) |
| Quién abre la pantalla | `frontend/src/pages/Services.tsx:1238` (`<OperationPage point={selectedPoint} …>`; `selectedPoint` ya trae `clientId`) |
| Login del CCC | `SGI-CLIENT-JT/repo/frontend/src/auth/ident.ts` (OIDC Authorization Code + PKCE contra IDENT) |
| Entrada del CCC | `SGI-CLIENT-JT/repo/frontend/src/data/loader.ts`, `enterApp()`, que ya atiende el enlace `puntos/<pointId>/comando` |
| Selección de cliente del CCC | `SGI-CLIENT-JT/repo/frontend/src/views/puntos/ppState.ts`, `filterByClient(id)` |

---

## 1. Cómo funciona (y por qué no se pasa ningún token)

```
Comando (pestaña 1)                         SGI Cliente (pestaña 2)                         IDENT
───────────────────                         ──────────────────────                         ─────
[Abrir en SGI Cliente] ──abre──▶ https://…/ccc/clientes/<clientId>?punto=<pointId>
                                  bootstrap(): sin token en memoria
                                  login() guarda la ruta (ccc.return) ──/oauth2/authorize──▶ ya hay sesión SSO
                                                                       ◀──── code ──────── (no pide clave)
                                  /auth/callback → canjea el code → vuelve a clientes/<clientId>
                                  enterApp(): selecciona el cliente
```

- **"Ya logueado" sale del SSO de IDENT, no de Comando.** Comando y SGI Cliente usan el **mismo IDENT** (mismo `issuer`). Si el usuario entró a Comando con IDENT, el navegador ya tiene la sesión de IDENT y, cuando el CCC lo manda a `/oauth2/authorize`, IDENT entrega el código sin mostrar el login. El usuario no ve ninguna pantalla intermedia, apenas un parpadeo de redirección.
- **Nunca se pone el token de Comando en la URL** ni se comparte entre pestañas. Además el token de Comando tiene `aud=SGI_COM` y el CCC necesita uno con `aud=SGI_CLT`, así que tampoco serviría.
- La ruta destino sobrevive al login: `login()` del CCC guarda `location.pathname + location.search` en `sessionStorage` (`ccc.return`) y `handleCallback()` vuelve a ella. No hay que tocar nada del login del CCC.
- **El `clientId` es el mismo en los dos sistemas.** El CCC arma sus clientes con el `client.id` que le entrega Comando en IF02 (`ComandoMapper`), que es `service.client_id` de Comando.

### Ya existe un enlace profundo por punto

El CCC ya acepta `<base>puntos/<pointId>/comando` (`loader.ts`, `enterApp`): abre el punto en la vista Comando y deja seleccionado su cliente. Con eso solo:

- **Opción A, sin cambios en el CCC:** el botón abre `…/ccc/puntos/<pointId>/comando`. Se ve el punto y su cliente queda seleccionado.
- **Opción B, la que se pidió:** el botón abre `…/ccc/clientes/<clientId>`. El CCC entra a **Puntos** filtrado por ese cliente. Requiere un cambio pequeño en el CCC (paso 4).

Este instructivo implementa **B** y deja **A** como respaldo: si el cliente no está en el alcance del usuario en el CCC, pero el punto sí, se usa el punto (paso 4).

---

## 2. Requisitos previos (IDENT y ambiente)

1. **Mismo IDENT en los dos sistemas.** Comando resuelve IDENT por CORE (`SGI_COM_IDENT_0001_v001`) y el CCC lo lee de su `config.json` (`ident.issuer`). Los dos deben apuntar al mismo emisor en cada ambiente. En local los dos usan `http://localhost:5173`.
2. **El usuario tiene acceso al CCC en IDENT.** Debe tener un perfil del programa `SGI_CLT` (cliente web `sgi-clt-web`: `PRESIDENCIA`, `DIRECTOR_NACIONAL`, `DIRECTOR_ZONA`, `COORDINADOR_COMPANIA` o `ASISTENTE_OPERACIONES`). Sin ese perfil, el SSO funciona pero el CCC responde "sin alcance". Lo da el equipo de IDENT, no Comando.
3. **Redirect URI del CCC** registrado en IDENT para `sgi-clt-web`: `<url del CCC>auth/callback` (ya está, porque el CCC hoy inicia sesión así).
4. **El fallback de SPA del CCC** ya responde rutas profundas. Verificado en local: `/ccc/clientes/abc` y `/ccc/puntos/abc/comando` responden `200`.
5. **Nada en OpenBao.** No se agrega ningún secreto: el botón es solo un enlace.

---

## 3. Cambios en SGI Comando

### Paso 1. URL del CCC por ambiente (backend)

La URL no se compila en el frontend, porque el mismo build sirve para DEV, UAT y PROD. Comando la entrega en tiempo de ejecución, igual que hoy entrega la configuración de IDENT (`IdentConfigResource`, `/api/v1/auth/ident-config`).

`backend/src/main/resources/application.properties`:

```properties
# Botón "Abrir en SGI Cliente" (Servicios → Operación). URL pública del CCC con la barra final.
# Vacía = el botón no se muestra.
sgi.ccc.web-url=${SGI_CCC_WEB_URL:}
```

Endpoint nuevo, `backend/src/main/java/com/cajamarca/sgi/comando/settings/ExternalLinksResource.java`:

```java
@Path("/api/v1/config/external-links")
@Authenticated
@Produces(MediaType.APPLICATION_JSON)
public class ExternalLinksResource {
    public record ExternalLinks(String cccUrl) {}

    @ConfigProperty(name = "sgi.ccc.web-url") Optional<String> cccUrl;

    @GET
    public ExternalLinks get() {
        String url = cccUrl.map(String::trim).filter(u -> !u.isEmpty()).orElse(null);
        if (url != null && !url.endsWith("/")) url = url + "/";
        return new ExternalLinks(url);
    }
}
```

- Debe ir autenticado (`@Authenticated`): solo lo pide la web ya logueada.
- Si se prefiere no crear un endpoint, se puede agregar `cccUrl` a la respuesta de `/api/v1/auth/ident-config`. Es más corto, pero mezcla configuración de login con enlaces.

Variables por ambiente:

| Archivo | Variable | Valor |
|---|---|---|
| `docker-compose.ident-core-local.yml` (servicio `backend`) | `SGI_CCC_WEB_URL` | `http://localhost:8090/ccc/` |
| `.env.openbao` / `.env.openbaoSGI` de DEV y UAT (no van a Git) | `SGI_CCC_WEB_URL` | La URL pública del CCC de ese ambiente, por ejemplo `https://apps.cajamarca.ec/dev.ccc/`. Confírmala con el equipo del CCC (`CCC_BASE_PATH`). |
| `docker-compose.servidor.yml` (servicio `backend`, `environment`) | `SGI_CCC_WEB_URL: ${SGI_CCC_WEB_URL:-}` | Opcional: vacía oculta el botón |

### Paso 2. Cliente API del frontend

En `frontend/src/api` (o donde estén las demás llamadas, junto a `operationExecutions`):

```ts
export type ExternalLinks = { cccUrl: string | null };
// …
externalLinks: (): Promise<ExternalLinks> => get('/api/v1/config/external-links'),
```

Guárdalo en caché en memoria (un `let` del módulo o un `useRef`): no cambia durante la sesión.

### Paso 3. El botón en `OperationPage.tsx`

1. **Agrega `clientId` al tipo del punto** (línea 19). `Services.tsx` ya pasa un `PointRow`, que lo trae:

   ```ts
   type Point={pointId:string;pointName:string;clientId:string;clientName:string;companyName:string};
   ```

2. **Pide la URL del CCC** al montar la pantalla:

   ```ts
   const [cccUrl,setCccUrl]=useState<string|null>(null);
   useEffect(()=>{api.externalLinks().then(l=>setCccUrl(l.cccUrl)).catch(()=>setCccUrl(null));},[]);
   const cccHref=cccUrl&&point.clientId
     ?`${cccUrl}clientes/${encodeURIComponent(point.clientId)}?punto=${encodeURIComponent(point.pointId)}`
     :null;
   ```

3. **Pon el botón junto a Actualizar** (línea 151). Envuelve los dos en un contenedor para que queden juntos a la derecha:

   ```tsx
   <div className="opr-title">
     <div><h2>Operación · {point.pointName}</h2><span>…</span></div>
     <div className="opr-title-actions">
       {cccHref&&<a className="opr-title-link" href={cccHref} target="_blank" rel="noopener noreferrer"
                    title={`Abrir ${point.clientName} en SGI Cliente (nueva pestaña)`}>
         <ExternalLink size={14}/>Abrir en SGI Cliente</a>}
       <button onClick={()=>void load()}><RefreshCw size={14}/>Actualizar</button>
     </div>
   </div>
   ```

   - Agrega `ExternalLink` al `import` de `lucide-react` (línea 6).
   - Es un **`<a target="_blank">`**, no un `window.open` dentro de un `onClick`: el navegador no lo bloquea como ventana emergente, el usuario puede usar clic derecho → "Abrir en otra pestaña" y el lector de pantalla lo anuncia como enlace.
   - `rel="noopener noreferrer"` impide que la pestaña del CCC pueda manejar la de Comando (`window.opener`) y no envía la URL de Comando como `Referer`.
   - Si `SGI_CCC_WEB_URL` está vacía o el punto no tiene cliente, el botón no aparece.

4. **Estilos.** En la hoja de estilos de la página (busca `.opr-title` en `frontend/src`), agrega:

   ```css
   .opr-title-actions{display:flex;gap:8px;align-items:center}
   .opr-title-link{/* mismo aspecto que el botón Actualizar de .opr-title button */
     display:inline-flex;align-items:center;gap:6px;text-decoration:none}
   ```

   Copia las mismas propiedades de `.opr-title button` (borde, radio, alto, color) para que los dos se vean iguales. En pantallas angostas deben quedar uno al lado del otro sin desbordar.

5. **(Opcional) Restringir por rol.** Si solo algunos roles de Comando tienen acceso al CCC, oculta el botón con los roles del usuario (los mismos que ya usa el menú). Si no se restringe, el CCC muestra "sin alcance" a quien no tenga perfil, y también está bien.

---

## 4. Cambios en SGI Cliente (`E:\SGI NUEVO\SGI-CLIENT-JT\repo`)

Solo hay que tocar `frontend/src/data/loader.ts`, en `enterApp()`, debajo del enlace `puntos/<pointId>/comando` que ya existe:

```ts
// Enlace profundo desde SGI: Comando (Servicios → Operación): <base>clientes/<clientId>?punto=<pointId>
const mc = /^clientes\/([^/]+)\/?$/.exec(rel);
if (mc) {
  const cid = decodeURIComponent(mc[1]);
  const pid = new URLSearchParams(location.search).get('punto');
  if (CLIENTS.some((c) => c.id === cid) && user().clients.includes(cid)) {
    S.pf = { ...S.pf, cli: cid, pt: '' };
    go({ view: 'puntos', clientId: cid, pointId: pid && POINTS[pid]?.clientId === cid ? pid : null });
  } else if (pid && POINTS[pid]) {
    // El cliente no está entre los del perfil, pero el punto sí: se abre el punto (mismo efecto que puntos/<id>/comando).
    go({ view: 'comando', clientId: POINTS[pid].clientId, pointId: pid, tab: 'comando', zoom: 1, zc: [500, 260] });
  } else {
    toast('El cliente no existe o no está en tu alcance.');
  }
  history.replaceState(null, '', import.meta.env.BASE_URL); // la URL vuelve a la base
}
```

- `user()` y `toast` ya se usan en esos módulos. Importa `user` desde donde lo usa `ppState.ts`.
- `filterByClient(id)` de `ppState.ts` hace lo mismo para la lista. Se puede llamar en lugar de asignar `S.pf` a mano si se prefiere, pero solo después del `go()`, porque llama a `ppRender()`.
- **No hay que tocar `auth/ident.ts`:** el login ya conserva la ruta y el `search` (`?punto=`).
- Registra el enlace en la documentación del CCC (`docs/` y `README.md`), junto al de `puntos/<pointId>/comando`.

---

## 5. Prueba local (con los contenedores que ya están arriba)

| Servicio | URL |
|---|---|
| IDENT | `http://localhost:5173` (backend en `:8080`) |
| CORE | `http://localhost:18080` (web en `:5174`) |
| SGI Comando | `http://localhost:5175/dev.comando/` (backend en `:9080`) |
| SGI Cliente | `http://localhost:8090/ccc/` |

1. Agrega `SGI_CCC_WEB_URL: http://localhost:8090/ccc/` al servicio `backend` de `docker-compose.ident-core-local.yml` y reconstruye Comando:

   ```powershell
   docker compose -p sgi-comando-local -f docker-compose.yml -f docker-compose.dev-local.yml -f docker-compose.ident-core-local.yml up -d --build backend frontend
   ```

2. Reconstruye el frontend del CCC con el cambio del paso 4, con su propio compose, en `E:\SGI NUEVO\SGI-CLIENT-JT\repo`.
3. Entra a Comando con un usuario de IDENT que **también** tenga perfil en el CCC.
4. Ve a **Servicios → Operación** de un punto con compañía asignada. Debe verse **Abrir en SGI Cliente** junto a **Actualizar**.
5. Haz clic. Se abre otra pestaña y, **sin pedir usuario ni clave**, el CCC entra a Puntos con el cliente de ese punto seleccionado.
6. Casos a revisar:
   - Cierra la sesión de IDENT y repite: debe pedir login y, al terminar, quedar en el cliente correcto.
   - Usuario sin perfil en el CCC: el CCC muestra "sin alcance" y Comando no se ve afectado.
   - Un cliente fuera del alcance del perfil del CCC: aparece el aviso o se abre el punto (respaldo A).
   - `SGI_CCC_WEB_URL` vacía: el botón no aparece.
   - La pestaña de Comando sigue funcionando; en la consola del CCC, `window.opener` es `null`.

---

## 6. Lista de verificación

| # | Quién | Tarea | Hecho |
|---|---|---|---|
| 1 | IDENT | Comando y CCC usan el mismo emisor en cada ambiente; los usuarios de Comando que usarán el botón tienen perfil `SGI_CLT` | ☐ |
| 2 | Comando backend | `sgi.ccc.web-url` + `ExternalLinksResource` | ☐ |
| 3 | Comando frontend | `clientId` en el tipo `Point`, llamada `externalLinks`, botón y estilos en `OperationPage.tsx` | ☐ |
| 4 | Comando infra | `SGI_CCC_WEB_URL` en local, DEV, UAT y PROD | ☐ |
| 5 | SGI Cliente | Enlace `clientes/<clientId>?punto=` en `enterApp()` y su documentación | ☐ |
| 6 | QA | Pruebas del paso 5 | ☐ |
