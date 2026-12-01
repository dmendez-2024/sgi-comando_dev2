import '@fontsource-variable/inter';
import React from 'react';import{createRoot}from'react-dom/client';import App from'./App';import'./styles.css';
import {ensureIdentLogin} from './security/identAuth';
import './ui/SessionPresentation.css';
import './ui/ThemedSurfaces.css';
import {errorMessage as describeError} from './lib/errors';
// Con IDENT encendido en el backend, SGI solo se muestra despues del login de IDENT; si no, sigue el selector "Usuario UAT".
const root=createRoot(document.getElementById('root')!);
ensureIdentLogin().then(ready=>{if(ready)root.render(<React.StrictMode><App/></React.StrictMode>)})
 .catch(e=>root.render(
   <main className="cj-pilot cj-session-start">
     <div className="cj-session-card">
       <h2>No se pudo iniciar sesión</h2>
       <p>{describeError(e, { fallback: 'No se pudo iniciar sesión.' })}</p>
       <button type="button" className="cj-session-button cj-session-button--primary" onClick={()=>location.reload()}>Reintentar</button>
     </div>
   </main>
 ));
